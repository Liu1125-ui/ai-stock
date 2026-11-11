"""Durable execution receipts on the algorithm worker's persistent volume."""
import hashlib
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import threading
from contextlib import contextmanager
from typing import Annotated
import uuid

from pydantic import BaseModel, ConfigDict, StringConstraints, ValidationError

Id = Annotated[str, StringConstraints(pattern=r"^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$")]
Digest = Annotated[str, StringConstraints(pattern=r"^[a-f0-9]{64}$")]
ConfigurationId = Annotated[str, StringConstraints(pattern=r"^[a-z0-9][a-z0-9-]{0,63}$")]


class TrainingClaim(BaseModel):
    model_config = ConfigDict(extra="forbid", strict=True)
    taskId: Id
    token: Id
    configurationId: ConfigurationId
    configurationHash: Digest
    datasetHash: Digest


class Preset(BaseModel):
    model_config = ConfigDict(extra="forbid", strict=True)
    configurationId: ConfigurationId
    datasetHash: Digest
    seed: int
    epochs: int


class TrainingError(Exception):
    def __init__(self, code, status):
        super().__init__(code)
        self.code = code
        self.status = status


class TrainingExecution:
    def __init__(self, root: Path, source: Path, manifest: Path, preset_file: Path):
        self.root = root.resolve(strict=True)
        self.source = source.resolve(strict=True)
        self.manifest = manifest.resolve(strict=True)
        self.preset_path = preset_file.resolve(strict=True)
        self.preset_directory = self.preset_path.is_dir()
        if not self.preset_directory and not self.preset_path.is_file():
            raise ValueError("Invalid training preset path")
        if not self.root.is_dir() or self.root.is_relative_to(self.source):
            raise ValueError("Invalid training output directory")

    def _load(self, task_id):
        try:
            with (self.root / (task_id + ".json")).open("rb") as stream:
                return json.loads(stream.read(8193))
        except FileNotFoundError:
            return None

    def _save(self, receipt):
        with tempfile.NamedTemporaryFile(dir=self.root, delete=False) as stream:
            temporary = Path(stream.name)
            try:
                stream.write(json.dumps(receipt, separators=(",", ":")).encode())
                stream.flush()
                os.fsync(stream.fileno())
                stream.close()
                os.replace(temporary, self.root / (receipt["taskId"] + ".json"))
                fd = os.open(self.root, os.O_DIRECTORY)
                try:
                    os.fsync(fd)
                finally:
                    os.close(fd)
            finally:
                temporary.unlink(missing_ok=True)

    @contextmanager
    def _slot(self):
        import fcntl
        with (self.root / ".training.lock").open("ab") as stream:
            try:
                fcntl.flock(stream, fcntl.LOCK_EX | fcntl.LOCK_NB)
            except BlockingIOError:
                yield None
            else:
                # Closing the descriptor releases the lock when the child also exits.
                yield stream

    def _preset(self, claim):
        try:
            path = self.preset_path
            if self.preset_directory:
                path = (path / (claim.configurationHash + ".json")).resolve(strict=True)
                if path.parent != self.preset_path or not path.is_file():
                    raise ValueError("Invalid training preset file")
            with path.open("rb") as stream:
                raw = stream.read(4097)
        except (OSError, ValueError, RuntimeError):
            raise TrainingError("TRAINING_PRESET_UNAVAILABLE", 409) from None
        if len(raw) > 4096 or hashlib.sha256(raw).hexdigest() != claim.configurationHash:
            raise TrainingError("TRAINING_PRESET_UNAVAILABLE", 409)
        try:
            preset = Preset.model_validate_json(raw)
        except ValidationError:
            raise TrainingError("TRAINING_PRESET_UNAVAILABLE", 409) from None
        if (preset.configurationId != claim.configurationId or preset.datasetHash != claim.datasetHash
                or preset.seed not in (42, 43, 44) or not 1 <= preset.epochs <= 6):
            raise TrainingError("TRAINING_PRESET_UNAVAILABLE", 409)
        return preset

    def submit(self, claim):
        existing = self._load(claim.taskId)
        if existing is not None:
            if any(existing.get(k) != v for k, v in claim.model_dump().items()):
                raise TrainingError("TRAINING_EXECUTION_CONFLICT", 409)
            return self.lookup(claim.taskId)
        with self._slot() as slot:
            if slot is None:
                raise TrainingError("TRAINING_WORKER_BUSY", 503)
            existing = self._load(claim.taskId)
            if existing is not None:
                if any(existing.get(k) != v for k, v in claim.model_dump().items()):
                    raise TrainingError("TRAINING_EXECUTION_CONFLICT", 409)
                return self._read_terminal(existing)
            receipt = {**claim.model_dump(), "state": "RUNNING", "checkpointHash": None}
            try:
                preset = self._preset(claim)
            except TrainingError:
                receipt["state"] = "FAILED"
                self._save(receipt)
                return receipt
            self._save(receipt)
            inherited = os.dup(slot.fileno())
            thread = threading.Thread(target=self._run, args=(receipt, preset, inherited), daemon=True)
            try:
                thread.start()
            except BaseException:
                os.close(inherited)
                self._read_terminal(receipt)
                raise
            return receipt

    def lookup(self, task_id):
        if str(uuid.UUID(task_id)) != task_id:
            raise TrainingError("TRAINING_EXECUTION_NOT_FOUND", 404)
        receipt = self._load(task_id)
        if receipt is None:
            raise TrainingError("TRAINING_EXECUTION_NOT_FOUND", 404)
        if receipt["state"] == "RUNNING":
            with self._slot() as slot:
                if slot is not None:
                    return self._read_terminal(self._load(task_id))
        return receipt

    def _read_terminal(self, receipt):
        if receipt["state"] != "RUNNING":
            return receipt
        result = dict(receipt, state="FAILED")
        try:
            candidate = self.root / receipt["taskId"]
            with (candidate / "evaluation.json").open("rb") as stream:
                evaluation = json.loads(stream.read(65537))
            with (candidate / "checkpoint.pt").open("rb") as stream:
                digest = hashlib.file_digest(stream, "sha256").hexdigest()
            if (evaluation["status"] == "EXPERIMENT_COMPLETED"
                    and evaluation["datasetHash"] == receipt["datasetHash"] and evaluation["checkpointHash"] == digest):
                result.update(state="SUCCEEDED", checkpointHash=digest)
        except (OSError, ValueError, KeyError, TypeError):
            pass
        self._save(result)
        return result

    def _run(self, receipt, preset, slot_fd):
        try:
            try:
                subprocess.run([
                    sys.executable, "-m", "app.training.five_day",
                    "--source", str(self.source), "--manifest", str(self.manifest),
                    "--dataset-sha256", receipt["datasetHash"], "--seed", str(preset.seed),
                    "--epochs", str(preset.epochs), "--output", str(self.root / receipt["taskId"]),
                ], pass_fds=(slot_fd,), check=False, timeout=900,
                    stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
            except (OSError, subprocess.TimeoutExpired):
                pass
            self._read_terminal(receipt)
        finally:
            os.close(slot_fd)
