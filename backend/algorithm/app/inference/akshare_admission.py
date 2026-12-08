"""Bind an AKShare pilot window to an existing verified checkpoint for evaluation."""

from hashlib import sha256

from app.forecast.akshare_pilot import DEFINITION, HORIZON, PROVIDER, WINDOW_SIZE, verified_akshare_payload

from .artifact_contract import DIGEST
from .artifacts import InferenceError
from .expansion_artifacts import STOCK_ID, encoded, matches
from .pool_artifacts import PoolArtifactStore, valid_artifact_id


def admit_evaluation(root, descriptor, window):
    """Return the source-bound evaluation record for a trusted collector window."""
    record, _, _, _ = _load_evaluation(root, descriptor, window)
    return record


def _load_evaluation(root, descriptor, window):
    fields = {"status", "parentArtifactId", "parentManifestHash", "checkpointHash",
              "provider", "sourceDefinition", "instruments"}
    if (not isinstance(descriptor, dict) or set(descriptor) != fields
            or descriptor["status"] != "EVALUATION_ONLY"
            or not valid_artifact_id(descriptor["parentArtifactId"])
            or not matches(DIGEST, descriptor["parentManifestHash"])
            or not matches(DIGEST, descriptor["checkpointHash"])):
        raise InferenceError("MODEL_REQUEST_INVALID")

    instruments = descriptor["instruments"]
    if (not isinstance(instruments, list) or not 1 <= len(instruments) <= 50
            or any(not matches(STOCK_ID, instrument) for instrument in instruments)
            or len(set(instruments)) != len(instruments)):
        raise InferenceError("MODEL_REQUEST_INVALID")
    if (descriptor["provider"], descriptor["sourceDefinition"]) != (PROVIDER, DEFINITION):
        raise InferenceError("MODEL_INPUT_INCOMPATIBLE")
    try:
        payload = verified_akshare_payload(window)
        bars, targets = payload["bars"], payload["targetDates"]
        if not isinstance(bars, list) or len(bars) != WINDOW_SIZE:
            raise ValueError("Invalid AKShare input length")
        if not isinstance(targets, list) or len(targets) != HORIZON:
            raise ValueError("Invalid AKShare forecast horizon")
        origin = bars[-1]["raw"]["date"]
    except (KeyError, TypeError, ValueError) as invalid:
        raise InferenceError("MODEL_INPUT_INVALID") from invalid
    if payload["instrumentId"] not in instruments:
        raise InferenceError("MODEL_INPUT_INCOMPATIBLE")

    artifact_id, manifest_hash = descriptor["parentArtifactId"], descriptor["parentManifestHash"]
    parent, model, mean, std = PoolArtifactStore(root).load(artifact_id, manifest_hash)
    if parent["checkpointHash"] != descriptor["checkpointHash"]:
        raise InferenceError("MODEL_CHECKPOINT_HASH_MISMATCH")
    if not set(instruments).issubset(parent["instruments"]):
        raise InferenceError("MODEL_INPUT_INCOMPATIBLE")

    record = dict(
        validationOnly=True, parentArtifactId=artifact_id, parentManifestHash=manifest_hash,
        checkpointHash=parent["checkpointHash"], provider=PROVIDER, sourceDefinition=DEFINITION,
        instruments=sorted(instruments), instrumentId=payload["instrumentId"],
        inputSourceHash=window["sourcePayloadHash"], originDate=origin, targetDates=list(targets),
    )
    return {**record, "admissionHash": sha256(encoded(record)).hexdigest()}, model, mean, std
