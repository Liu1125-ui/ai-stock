"""Evaluate a verified AKShare artifact against an immutable market input."""

from decimal import Decimal, ROUND_HALF_UP
from uuid import UUID

import numpy as np
import torch

from .akshare_admission import _load_evaluation
from .artifact_contract import DIGEST
from .artifacts import InferenceError
from .contracts import day, input_digest, number
from .expansion_artifacts import STOCK_ID, matches
from .publication import read_business, fetch_publication
from .akshare_review_artifacts import REVIEW_ID, ReviewArtifactStore


def _canonical_uuid(value):
    try:
        return isinstance(value, str) and str(UUID(value)) == value
    except ValueError:
        return False


def evaluate_fixed_input(root, market_url, descriptor, instrument, input_id, candidate_id, source_hash):
    """Return a validation-only result from a version owned by the market service."""
    window = _fetch_input(market_url, instrument, input_id, candidate_id, source_hash)
    admission, model, mean, std = _load_evaluation(root, descriptor, window)
    points, digest = _predict(window, admission["targetDates"], model, mean, std)
    return {**admission, "inputVersionId": input_id, "candidateVersionId": candidate_id,
            "tensorInputHash": digest, "points": points}


def infer_published_akshare(root, market_url, body):
    if not matches(REVIEW_ID, body["artifactId"]):
        raise InferenceError("MODEL_INPUT_INCOMPATIBLE")
    publication = fetch_publication(body)
    stock, input_id = body["instrumentId"], body["inputVersionId"]
    candidate_id, source_hash = body["akshareCandidateVersionId"], body["sourcePayloadHash"]
    window = _fetch_input(market_url, stock, input_id, candidate_id, source_hash)
    current = read_business(market_url,
        f"/internal/v1/market/akshare-forecast-candidates/current?instrumentId={stock}",
        "MODEL_INPUT_UNAVAILABLE", "MODEL_INPUT_NOT_CURRENT")
    if current.get("versionId") != candidate_id or current.get("sourcePayloadHash") != source_hash:
        raise InferenceError("MODEL_INPUT_NOT_CURRENT")
    from app.forecast.akshare_pilot import verified_akshare_payload
    try:
        verified_akshare_payload(window)
    except ValueError as invalid:
        raise InferenceError("MODEL_INPUT_INVALID") from invalid
    manifest, model, mean, std = ReviewArtifactStore(root).load(body["artifactId"], body["manifestHash"])
    if manifest["checkpointHash"] != publication["checkpointHash"]:
        raise InferenceError("MODEL_PUBLICATION_MISMATCH")
    if stock not in manifest["instruments"] or window["definition"] != manifest["sourceDefinition"]:
        raise InferenceError("MODEL_INPUT_INCOMPATIBLE")
    targets = window["targetDates"]
    if len(window["bars"]) != 60 or len(targets) != 5:
        raise InferenceError("MODEL_INPUT_INVALID")
    points, digest = _predict(window, targets, model, mean, std)
    last = window["bars"][-1]["raw"]
    close = number(last["close"], 20, 6)
    for point in points:
        price = (close * Decimal(point["ratio"])).quantize(Decimal(".000001"), rounding=ROUND_HALF_UP)
        point["referencePrice"] = format(price, "f")
        number(point["referencePrice"], 20, 6)
        point["displayReferencePrice"] = format(price.quantize(Decimal(".01"), rounding=ROUND_HALF_UP), "f")
    if fetch_publication(body) != publication:
        raise InferenceError("MODEL_PUBLICATION_MISMATCH")
    return {**publication, "formalInference": True, "validationOnly": False, "freshness": "FRESH",
            "instrumentId": stock, "inputVersionId": input_id, "akshareCandidateVersionId": candidate_id,
            "sourcePayloadHash": source_hash, "originDate": last["date"], "originRawClose": last["close"],
            "tensorInputHash": digest, "referenceBasis": "ORIGIN_SHARE_BASIS", "points": points}


def _fetch_input(market_url, instrument, input_id, candidate_id, source_hash):
    if (not matches(STOCK_ID, instrument) or not _canonical_uuid(input_id)
            or not _canonical_uuid(candidate_id) or input_id == candidate_id or not matches(DIGEST, source_hash)):
        raise InferenceError("MODEL_REQUEST_INVALID")
    path = f"/internal/v1/market/akshare-forecast-candidates/inputs/{input_id}?instrumentId={instrument}"
    registered = read_business(market_url, path, "MODEL_INPUT_UNAVAILABLE")
    candidate = registered.get("candidate")
    if (registered.get("inputVersionId") != input_id or not isinstance(candidate, dict)
            or candidate.get("versionId") != candidate_id or candidate.get("instrumentId") != instrument
            or candidate.get("sourcePayloadHash") != source_hash):
        raise InferenceError("MODEL_INPUT_INCOMPATIBLE")
    window = candidate.get("window")
    if (not isinstance(window, dict) or window.get("instrumentId") != instrument
            or window.get("sourcePayloadHash") != source_hash):
        raise InferenceError("MODEL_INPUT_INCOMPATIBLE")

    return window


def _predict(window, targets, model, mean, std):
    features = []
    previous = None
    for row in window["bars"]:
        raw = row["raw"]
        trade_date = day(raw.get("date"))
        if previous is not None and trade_date <= previous:
            raise InferenceError("MODEL_INPUT_INVALID")
        previous = trade_date
        opening, high, low, close = [number(raw.get(key), 20, 6) for key in ("open", "high", "low", "close")]
        volume = number(raw.get("volumeShares"), 20, 4)
        amount = number(raw.get("amountYuan"), 24, 6)
        factor = float(number(row.get("backwardClose"), 24, 10) / close)
        features.append([float(price) * factor for price in (opening, high, low, close)] +
                        [float(amount) / float(volume) * factor, float(volume) / factor])
    for target in targets:
        target_day = day(target)
        if target_day <= previous:
            raise InferenceError("MODEL_INPUT_INVALID")
        previous = target_day

    scaled = (np.asarray(features, dtype=np.float32) - mean) / std
    if not np.isfinite(scaled).all():
        raise InferenceError("MODEL_INPUT_INVALID")
    values = np.clip(scaled, -10, 10).astype(np.float32)
    torch.set_num_threads(2)
    encoder = torch.from_numpy(values[None])
    decoder = torch.cat((encoder[:, -30:, :], torch.zeros(1, 5, 6)), dim=1)
    with torch.inference_mode():
        output = model(encoder, None, decoder, None).numpy()
    if output.shape != (1, 5, 1) or not np.isfinite(output).all() or not (output > 0).all():
        raise InferenceError("MODEL_OUTPUT_INVALID")
    points = []
    for step, (target, value) in enumerate(zip(targets, output[0, :, 0], strict=True), 1):
        ratio = Decimal(str(float(value))).quantize(Decimal(".000000000001"), rounding=ROUND_HALF_UP)
        if ratio <= 0:
            raise InferenceError("MODEL_OUTPUT_INVALID")
        points.append(dict(step=step, targetDate=target, ratio=format(ratio, "f")))
    return points, input_digest(values, targets)
