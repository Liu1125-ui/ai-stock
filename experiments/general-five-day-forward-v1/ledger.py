"""Single-writer JSONL ledger with deterministic record IDs and corruption guards."""
from __future__ import annotations

import hashlib
import json
import os
import time
from contextlib import contextmanager
from pathlib import Path

import fwlib as F


def record_id(capability: str, model_version: str, stock: str, origin: str) -> str:
    return F.sha256_text(f"{F.EXPERIMENT_VERSION}|{capability}|{model_version}|{stock}|{origin}")


def content_hash(record: dict) -> str:
    exclude = {"generatedAt", "committedAt", "stagedAt", "contentHash", "ledgerLine", "labelGeneratedAt", "observedAt"}
    core = {k: v for k, v in record.items() if k not in exclude}
    return F.sha256_text(F.canonical_json(core))


def _lock_path(ledger_path: Path) -> Path:
    return Path(str(ledger_path) + ".lock")


@contextmanager
def ledger_lock(ledger_path: Path, retry_seconds: float = 30.0):
    lock = _lock_path(ledger_path)
    lock.parent.mkdir(parents=True, exist_ok=True)
    deadline = time.time() + retry_seconds
    acquired = False
    while time.time() < deadline:
        try:
            fd = os.open(str(lock), os.O_CREAT | os.O_EXCL | os.O_WRONLY)
            os.write(fd, json.dumps({"pid": os.getpid(), "createdAt": F.now_iso()}).encode("utf-8"))
            os.close(fd)
            acquired = True
            break
        except FileExistsError:
            time.sleep(0.15)
    if not acquired:
        raise RuntimeError(f"LEDGER_LOCKED: {ledger_path}")
    try:
        yield
    finally:
        try:
            lock.unlink()
        except FileNotFoundError:
            pass


def read_ledger_strict(ledger_path: Path, fault_dir: Path | None = None):
    """Read JSONL strictly; on corruption preserve evidence in fault_dir and raise."""
    ledger_path = Path(ledger_path)
    if not ledger_path.exists():
        return []
    raw = ledger_path.read_bytes()
    if raw and not raw.endswith(b"\n"):
        if fault_dir is not None:
            fault_dir.mkdir(parents=True, exist_ok=True)
            dst = fault_dir / f"{ledger_path.name}.half_line.{F.now().strftime('%Y%m%dT%H%M%S')}.bin"
            dst.write_bytes(raw)
        raise RuntimeError(f"LEDGER_CORRUPT_HALF_LINE: {ledger_path} bytes={len(raw)}")
    records = []
    seen = set()
    try:
        text = raw.decode("utf-8")
    except UnicodeDecodeError as exc:
        raise RuntimeError(f"LEDGER_CORRUPT_ENCODING: {ledger_path}: {exc}")
    for i, line in enumerate(text.splitlines(), 1):
        if not line.strip():
            continue
        try:
            rec = json.loads(line)
        except Exception as exc:
            if fault_dir is not None:
                fault_dir.mkdir(parents=True, exist_ok=True)
                dst = fault_dir / f"{ledger_path.name}.line{i}.{F.now().strftime('%Y%m%dT%H%M%S')}.bin"
                dst.write_text(line, encoding="utf-8")
            raise RuntimeError(f"LEDGER_CORRUPT_JSON_LINE: {ledger_path}:{i}: {type(exc).__name__}")
        if not isinstance(rec, dict):
            raise RuntimeError(f"LEDGER_CORRUPT_NOT_OBJECT: {ledger_path}:{i}")
        rid = rec.get("recordId") or rec.get("labelId")
        if rid:
            if rid in seen:
                raise RuntimeError(f"LEDGER_DUPLICATE_ID: {ledger_path}:{i}: {rid}")
            seen.add(rid)
        records.append(rec)
    return records


def append_records(ledger_path: Path, records: list[dict], *, fault_dir: Path | None = None, retry_seconds=30.0):
    """Append deterministic-ID records. Same ID+same content is skipped; different content quarantined."""
    ledger_path = Path(ledger_path)
    ledger_path.parent.mkdir(parents=True, exist_ok=True)
    if fault_dir is None:
        fault_dir = ledger_path.parent / "faults"
    with ledger_lock(ledger_path, retry_seconds=retry_seconds):
        existing = read_ledger_strict(ledger_path, fault_dir)
        by_id = {r.get("recordId") or r.get("labelId"): r for r in existing}
        to_append = []
        skipped = 0
        conflicts = []
        batch_ids = set()
        for rec in records:
            rid = rec.get("recordId") or rec.get("labelId")
            if not rid:
                raise ValueError("record missing recordId/labelId")
            if rid in batch_ids:
                conflicts.append({"recordId": rid, "reason": "DUPLICATE_IN_BATCH"})
                continue
            batch_ids.add(rid)
            if rid in by_id:
                old = by_id[rid]
                old_h = old.get("contentHash") or content_hash(old)
                new_h = rec.get("contentHash") or content_hash(rec)
                if old_h == new_h:
                    skipped += 1
                    continue
                conflicts.append({"recordId": rid, "reason": "DIFFERENT_CONTENT", "old": old, "new": rec})
                conflict_dir = ledger_path.parent / "conflicts"
                conflict_dir.mkdir(parents=True, exist_ok=True)
                (conflict_dir / f"{F.now().strftime('%Y%m%dT%H%M%S')}_{rid}.json").write_text(
                    F.pretty_json(conflicts[-1]), encoding="utf-8")
                continue
            to_append.append(rec)
            by_id[rid] = rec
        if conflicts:
            raise RuntimeError(f"LEDGER_RECORD_CONFLICT count={len(conflicts)} sample={conflicts[0]['recordId']}")
        if to_append:
            with ledger_path.open("a", encoding="utf-8", newline="\n") as fh:
                for rec in to_append:
                    fh.write(F.canonical_json(rec) + "\n")
                fh.flush()
                os.fsync(fh.fileno())
            # re-read to prove file remains valid & no duplicates
            after = read_ledger_strict(ledger_path, fault_dir)
            if len(after) != len(existing) + len(to_append):
                raise RuntimeError("LEDGER_POST_WRITE_COUNT_MISMATCH")
            ids = [r.get("recordId") or r.get("labelId") for r in after]
            if len(ids) != len(set(ids)):
                raise RuntimeError("LEDGER_POST_WRITE_DUPLICATE")
        return {"appended": len(to_append), "skippedSameContent": skipped, "total": len(existing) + len(to_append)}