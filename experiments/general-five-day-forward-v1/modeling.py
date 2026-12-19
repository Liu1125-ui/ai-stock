"""Frozen model package loader/inference for Phase-7 forward-v1."""
from __future__ import annotations

import json
import sys
from pathlib import Path

import numpy as np

import fwlib as F

MODEL_ROOT = F.OUT / "models" / "frozen-v1"
MANIFEST_PATH = F.OUT / "models" / "model_manifest.json"
LOCK_PATH = F.OUT / "models" / "model_lock.json"

# import read-only frozen round-6 neural network class
_R6_SCRIPTS = str(F.R6 / "scripts")
if _R6_SCRIPTS not in sys.path:
    sys.path.insert(0, _R6_SCRIPTS)
import r6neural as N  # noqa: E402


def sigmoid(z):
    z = np.clip(np.asarray(z, dtype=np.float64), -40.0, 40.0)
    return 1.0 / (1.0 + np.exp(-z))


def load_manifest():
    manifest = F.read_json(MANIFEST_PATH)
    lock = F.read_json(LOCK_PATH)
    if F.sha256_file(MANIFEST_PATH) != lock["modelManifestSha256"]:
        raise RuntimeError("FROZEN_MODEL_HASH_MISMATCH: model_manifest.json changed after lock")
    for cap, meta in manifest["capabilities"].items():
        for rel, expected in meta["bundleFiles"].items():
            p = manifest["modelRoot"] if False else MODEL_ROOT / rel
            p = MODEL_ROOT / rel
            if not p.exists():
                raise RuntimeError(f"missing frozen model file {p}")
            if F.sha256_file(p) != expected:
                raise RuntimeError(f"FROZEN_MODEL_HASH_MISMATCH: {rel}")
        if meta["modelHash"] != lock["capabilityModelHashes"][cap]:
            raise RuntimeError(f"FROZEN_MODEL_HASH_MISMATCH: capability {cap}")
    return manifest, lock


def _interval_model_dir(manifest):
    return MODEL_ROOT / manifest["capabilities"]["interval80"]["dir"]


def predict_interval_batch(X24: np.ndarray, sigma: np.ndarray, manifest=None):
    import lightgbm as lgb
    if manifest is None:
        manifest, _ = load_manifest()
    d = _interval_model_dir(manifest)
    m = manifest["capabilities"]["interval80"]
    p = F.read_json(d / "params.json")
    X24 = np.asarray(X24, dtype=np.float64)
    sigma = np.maximum(np.asarray(sigma, dtype=np.float64), 1e-8)
    lo_model = lgb.Booster(model_str=(d / m["files"]["lowerModel"]).read_text(encoding="utf-8"))
    hi_model = lgb.Booster(model_str=(d / m["files"]["upperModel"]).read_text(encoding="utf-8"))
    lo_raw = lo_model.predict(X24)
    hi_raw = hi_model.predict(X24)
    lo = lo_raw - p["qLoConformal"] * sigma
    hi = hi_raw + p["qHiConformal"] * sigma
    bad = lo > hi
    if np.any(bad):
        mid = 0.5 * (lo + hi)
        half = np.abs(hi - lo) / 2.0
        lo = np.where(bad, mid - half, lo)
        hi = np.where(bad, mid + half, hi)
    # optional auxiliary Ridge center on base24 (frozen for plan provenance; not used in conformal bounds)
    center = None
    ridge_path = d / m["files"].get("ridgeCenter", "")
    if m["files"].get("ridgeCenter") and ridge_path.exists():
        r = np.load(ridge_path, allow_pickle=False)
        Z = np.clip((X24 - r["mean"]) / r["std"], -10.0, 10.0)
        center = (Z - r["xm_z"]) @ r["W"] + r["ym"]
    return {"loLog": lo, "hiLog": hi, "loRaw": lo_raw, "hiRaw": hi_raw,
            "centerLog": center, "baselineLo": float(p["baseLo"]), "baselineHi": float(p["baseHi"]),
            "badWidthRows": int(bad.sum())}


def predict_probability_batch(X30: np.ndarray, manifest=None):
    if manifest is None:
        manifest, _ = load_manifest()
    d = MODEL_ROOT / manifest["capabilities"]["upProbability"]["dir"]
    p = F.read_json(d / "params.json")
    X = np.asarray(X30, dtype=np.float64)
    Z = np.clip((X - np.asarray(p["mean"], dtype=np.float64)) / np.asarray(p["std"], dtype=np.float64), -10.0, 10.0)
    z = Z @ np.asarray(p["coef"], dtype=np.float64) + float(p["intercept"])
    return {"probability": sigmoid(z), "baselineProb": float(p["baseProb"])}


def _load_torch_ckpt(path: Path):
    import torch
    return torch.load(str(path), map_location="cpu", weights_only=False)


def predict_rank_seed(window60x10: np.ndarray, seed: int, manifest=None):
    if manifest is None:
        manifest, _ = load_manifest()
    d = MODEL_ROOT / manifest["capabilities"]["relativeStrength"]["dir"]
    ck = _load_torch_ckpt(d / f"seed_{seed}.pt")
    return N.predict_transformer_scalar(ck, np.asarray(window60x10, dtype=np.float32))


def predict_rank_batch(window60x10: np.ndarray, manifest=None):
    if manifest is None:
        manifest, _ = load_manifest()
    W = np.asarray(window60x10, dtype=np.float32)
    seed_scores = {}
    arrs = []
    for seed in F.SEEDS:
        s = predict_rank_seed(W, seed, manifest)
        seed_scores[str(seed)] = s.astype(np.float64)
        arrs.append(s.astype(np.float64))
    mean = np.mean(np.stack(arrs, axis=0), axis=0)
    return {"score": mean, "seedScores": seed_scores}


def model_info():
    manifest, lock = load_manifest()
    return {
        "modelManifestSha256": lock["modelManifestSha256"],
        "modelLockSha256": F.sha256_file(LOCK_PATH),
        "modelVersion": {k: v["modelVersion"] for k, v in manifest["capabilities"].items()},
        "modelHash": lock["capabilityModelHashes"],
    }