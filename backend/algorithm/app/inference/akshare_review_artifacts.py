"""Immutable retrospective AKShare evidence for model review."""

from datetime import date
from decimal import Decimal, ROUND_HALF_UP
from hashlib import sha256

from app.forecast.akshare_pilot import DEFINITION

from .artifact_contract import DIGEST, valid_artifact_id as valid_parent_id
from .artifacts import InferenceError, digest_file
from .expansion_artifacts import EVIDENCE_LIMIT, STOCK_ID, encoded, matches, parse
from .pool_artifacts import PoolArtifactStore, valid_artifact_id as valid_existing_id

REVIEW_ID = r"transformer-s3-akshare-review-[a-f0-9]{16}"
FEATURE = "akshare-sina-six-price-volume-v1"


def valid_artifact_id(value):
    return valid_existing_id(value) or matches(REVIEW_ID, value)


def _metric(value, limit):
    if type(value) not in (int, float):
        raise ValueError("Invalid replay metric")
    result = Decimal(str(value))
    if not result.is_finite() or not 0 <= result <= limit:
        raise ValueError("Replay metric out of range")
    return format((result / 100).quantize(Decimal(".000000000001"), rounding=ROUND_HALF_UP), "f")


def assemble_review(parent_id, parent_hash, parent, evidence):
    report = parse(evidence)
    if report["artifact"] != parent_id:
        raise ValueError("Replay checkpoint does not match")
    first, last = (date.fromisoformat(report[key]) for key in ("start", "end"))
    fit_through = parent.get("trainingData", {}).get("validation", {}).get("through", parent["trainingCutoff"])
    if not date.fromisoformat(fit_through) < first <= last:
        raise ValueError("Replay dates overlap fitted data")
    stocks = []
    for stock in report["stocks"]:
        instrument = stock["instrument"]
        stats = stock["all"]
        count = stats["origins"]
        if (not matches(STOCK_ID, instrument) or instrument not in parent["instruments"]
                or type(count) is not int or not 1 <= count <= 2000):
            raise ValueError("Invalid replay stock or window count")
        baseline = _metric(stats["unchanged"]["maePctPoints"], 1000)
        if not Decimal(baseline):
            raise ValueError("Missing baseline error")
        stocks.append({"instrumentId": instrument, "from": first.isoformat(), "through": last.isoformat(),
                       "windows": count, "baselineMae": baseline, "mae": _metric(stats["akshare"]["maePctPoints"], 1000),
                       "directionAccuracy": _metric(stats["akshare"]["directionPct"], 100)})
    stocks.sort(key=lambda item: item["instrumentId"])
    instruments = [item["instrumentId"] for item in stocks]
    if not 1 <= len(stocks) <= 50 or len(set(instruments)) != len(stocks):
        raise ValueError("Invalid review coverage")
    binding = dict(parentArtifactId=parent_id, parentManifestHash=parent_hash, evidenceHash=sha256(evidence).hexdigest(),
                   stocks=stocks)
    review_hash = sha256(encoded(binding)).hexdigest()
    return {**parent, "schemaVersion": 5, "artifactId": f"transformer-s3-akshare-review-{review_hash[:16]}",
            "instruments": instruments, "sourceDefinition": DEFINITION, "featureDefinition": FEATURE,
            "akshareReview": {**binding, "reviewHash": review_hash}}


class ReviewArtifactStore(PoolArtifactStore):
    def load(self, artifact_id, manifest_hash):
        if not matches(REVIEW_ID, artifact_id):
            return super().load(artifact_id, manifest_hash)
        if not matches(DIGEST, manifest_hash):
            raise InferenceError("MODEL_REQUEST_INVALID")
        folder = self.root / artifact_id
        if folder.is_symlink():
            raise InferenceError("MODEL_ARTIFACT_INVALID")
        manifest_file = self.bounded(folder, "manifest.json", 131072)
        if digest_file(manifest_file) != manifest_hash:
            raise InferenceError("MODEL_MANIFEST_HASH_MISMATCH")
        try:
            manifest = parse(manifest_file.read_bytes())
            reference = manifest["akshareReview"]
            parent_id, parent_hash = reference["parentArtifactId"], reference["parentManifestHash"]
            if not valid_parent_id(parent_id) or not matches(DIGEST, parent_hash):
                raise ValueError("Invalid review parent")
            evidence = self.bounded(folder, "evidence.json", EVIDENCE_LIMIT).read_bytes()
            parent, model, mean, std = super().load(parent_id, parent_hash)
            expected = assemble_review(parent_id, parent_hash, parent, evidence)
            if expected["artifactId"] != artifact_id or encoded(manifest) != encoded(expected):
                raise ValueError("Review evidence mismatch")
        except (ValueError, TypeError, KeyError, AttributeError, ArithmeticError, OSError, RecursionError):
            raise InferenceError("MODEL_MANIFEST_INVALID") from None
        return manifest, model, mean, std
