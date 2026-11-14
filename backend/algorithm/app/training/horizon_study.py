"""Offline 10- and 20-session Transformer research on a frozen rolling snapshot."""

import argparse
import json
import math
from pathlib import Path
from types import SimpleNamespace

import numpy as np
import torch

from app.inference.artifacts import CONFIG
from app.inference.vendor.model import Model
from .five_day import forecast, load_samples, train
from .snapshot import checked_read

SPLITS = {
    "train": ("2024-07-01", "2026-03-31", "training_stock"),
    "validation": ("2026-04-01", "2026-06-30", "training_stock"),
    "calibration": ("2026-07-01", "2026-09-30", "training_stock"),
    "holdout": ("2026-10-01", "2026-11-13", "heldout_stock"),
}
LONG_HOLDOUT_SPLITS = {
    "train": ("2024-07-01", "2025-12-31", "training_stock"),
    "validation": ("2026-01-01", "2026-03-31", "training_stock"),
    "calibration": ("2026-04-01", "2026-06-30", "training_stock"),
    "holdout": ("2026-07-01", "2026-11-13", "heldout_stock"),
}
COVERAGE = 0.8


def calibrate(errors, coverage):
    residuals = np.asarray(errors)
    if (residuals.ndim != 2 or not np.isfinite(residuals).all()
            or np.any(residuals < 0) or not 0 < coverage < 1):
        raise ValueError("Invalid calibration residuals or requested coverage")
    rank = math.ceil((len(residuals) + 1) * coverage)
    if rank > len(residuals):
        raise ValueError("Too few observations for requested empirical quantile")
    return np.partition(residuals, rank - 1, axis=0)[rank - 1]


def predict(checkpoint, features):
    config = checkpoint["config"]
    mean = np.asarray(checkpoint["mean"], dtype=np.float32)
    scale = np.asarray(checkpoint["std"], dtype=np.float32)
    normalized = torch.from_numpy(np.clip((features - mean) / scale, -10, 10))
    model = Model(SimpleNamespace(**config))
    model.load_state_dict(checkpoint["state_dict"], strict=True)
    model.eval()
    with torch.inference_mode():
        predictions = torch.cat([forecast(model, block, config=config) for block in normalized.split(64)]).numpy()
    if not np.isfinite(predictions).all() or np.any(predictions <= 0):
        raise ValueError("Invalid prediction ratios")
    return predictions


def metrics(actual, predicted):
    errors = predicted - actual
    directional = np.sign(np.round(predicted - 1, 6)) == np.sign(np.round(actual - 1, 6))
    return {"mae": float(np.abs(errors).mean()),
            "rmse": float(np.sqrt(np.mean(errors ** 2))),
            "direction": float(directional.mean())}


def assess(checkpoint, rows):
    calibration_x, calibration_y = rows["calibration"]
    radii = calibrate(np.abs(predict(checkpoint, calibration_x) - calibration_y), COVERAGE)
    inputs, actual = rows["holdout"]
    predicted = predict(checkpoint, inputs)
    low = np.maximum(predicted - radii, 0)
    high = predicted + radii
    included = (actual >= low) & (actual <= high)
    return {"path": metrics(actual, predicted),
            "finalDay": metrics(actual[:, -1], predicted[:, -1]),
            "baselinePath": metrics(actual, np.ones_like(actual)),
            "baselineFinalDay": metrics(actual[:, -1], np.ones(len(actual), dtype=actual.dtype)),
            "interval": {"targetMarginalCoverage": COVERAGE,
                         "coverageByDay": included.mean(axis=0).tolist(),
                         "pooledCoverage": float(included.mean()),
                         "entirePathCoverage": float(included.all(axis=1).mean()),
                         "meanWidthByDay": (high - low).mean(axis=0).tolist(),
                         "radiusByDay": radii.tolist()}}


def run(root, manifest_hash, seeds, *, splits=SPLITS):
    manifest = root / "manifest.json"
    metadata = json.loads(checked_read(manifest, 65536, manifest_hash))
    if metadata.get("schemaVersion") != 2:
        raise ValueError("The experiment requires a verified rolling snapshot")
    shared = load_samples(root, manifest, manifest_hash, splits=splits, horizon=20)
    experiments = []
    for horizon in (10, 20):
        config = CONFIG | {"pred_len": horizon}
        rows = {name: (inputs, labels[:, :horizon].copy())
                for name, (inputs, labels) in shared.items()}
        for seed in seeds:
            checkpoint, history, _ = train(
                {name: rows[name] for name in ("train", "validation")}, seed, 3,
                cutoff=splits["train"][1], config=config)
            experiments.append({"horizon": horizon, "seed": seed,
                                "selectedEpoch": checkpoint["epoch"], "validationHistory": history,
                                **assess(checkpoint, rows)})
    return {"datasetHash": manifest_hash, "asOf": metadata["asOf"], "splits": splits,
            "windows": {name: len(inputs) for name, (inputs, _) in shared.items()},
            "experiments": experiments}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source", type=Path, required=True)
    parser.add_argument("--dataset-sha256", required=True)
    parser.add_argument("--long-holdout", action="store_true")
    args = parser.parse_args()
    result = run(args.source, args.dataset_sha256, (42, 43),
                 splits=LONG_HOLDOUT_SPLITS if args.long_holdout else SPLITS)
    print(json.dumps(result, allow_nan=False, indent=2))


if __name__ == "__main__":
    main()
