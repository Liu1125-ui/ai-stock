"""P1: refit and freeze the three Phase-7 candidates on fixed fit/cal windows."""
from __future__ import annotations

import hashlib
import json
import subprocess
import sys
import time
from pathlib import Path

import numpy as np
import pandas as pd

import fwlib as F
import modeling as M

MODEL_ROOT = M.MODEL_ROOT
MANIFEST_PATH = M.MANIFEST_PATH
LOCK_PATH = M.LOCK_PATH
RELOAD_REPORT = F.OUT / "models" / "reload_reproduction_report.json"

FIT_START, FIT_END = "2010-01-01", "2024-12-31"
CAL_START, CAL_END = "2025-01-01", "2025-06-30"
INTERVAL_RIDGE_ALPHA = 100.0
INTERVAL_LGB_PARAMS = dict(
    objective="quantile", n_estimators=140, learning_rate=0.05, num_leaves=31,
    min_child_samples=80, colsample_bytree=0.8, subsample=1.0, reg_lambda=1.0,
    random_state=42, deterministic=True, force_col_wise=True, n_jobs=8, verbosity=-1,
)
PROB_C = 1e-4


def _hash_array(*arrs):
    h = hashlib.sha256()
    for a in arrs:
        h.update(np.round(np.asarray(a, dtype=np.float64), 12).tobytes())
    return h.hexdigest()


def _sha_bundle(root: Path, paths: list[Path]):
    lines = []
    for p in sorted(paths):
        rel = str(p.relative_to(root)).replace("\\", "/")
        lines.append(f"{rel}:{F.sha256_file(p)}")
    return F.sha256_text("\n".join(lines))


def _load_daily():
    with np.load(F.R6_DEV_DAILY, allow_pickle=False) as z:
        d = {k: z[k] for k in z.files}
    d["y_ratio"] = d["y_ratio"].astype(np.float64)
    d["sigma"] = d["sigma"].astype(np.float64)
    for k in ("stocks", "origins", "labelEnds", "windowStarts", "industries"):
        d[k] = d[k].astype(str)
    return d


def _load_weekly():
    with np.load(F.R5_DEV_WINDOW, allow_pickle=False) as z:
        d = {k: z[k] for k in z.files}
    d["y_ratio"] = d["y_ratio"].astype(np.float64)
    d["sigma"] = d["sigma"].astype(np.float64)
    for k in ("stocks", "origins", "labelEnds", "windowStarts"):
        d[k] = d[k].astype(str)
    return d


def _market_return(origins, labelEnds, index_close):
    out = np.full(len(origins), np.nan, dtype=np.float64)
    for i, (o, e) in enumerate(zip(origins, labelEnds)):
        if o in index_close and e in index_close and index_close[o] > 0:
            out[i] = np.log(index_close[e] / index_close[o])
    if not np.isfinite(out).all():
        raise ValueError(f"missing CSI300 returns for {int(np.isnan(out).sum())} windows")
    return out


def _code_hashes():
    return {p.name: F.sha256_file(p) for p in sorted(F.CODE_ROOT.glob("*.py"))}


def _git_info():
    try:
        commit = subprocess.run(["git", "-C", str(F.STOCK_SYSTEM), "rev-parse", "HEAD"],
                                capture_output=True, text=True, timeout=20).stdout.strip()
        status = subprocess.run(["git", "-C", str(F.STOCK_SYSTEM), "status", "--porcelain"],
                                capture_output=True, text=True, timeout=20).stdout
        return {"commit": commit or "UNKNOWN", "dirtyWorkingTree": bool(status.strip()),
                "statusHash": F.sha256_text(status)}
    except Exception as exc:
        return {"commit": "UNKNOWN", "error": type(exc).__name__}


def freeze_interval(dev_fit, dev_cal, sample_idx):
    import lightgbm as lgb
    d = MODEL_ROOT / "interval80"
    d.mkdir(parents=True, exist_ok=True)
    Xf = dev_fit["X"][:, :24].astype(np.float64)
    Xc = dev_cal["X"][:, :24].astype(np.float64)
    yf = np.log(dev_fit["y_ratio"][:, 4].astype(np.float64))
    yc = np.log(dev_cal["y_ratio"][:, 4].astype(np.float64))
    sig_c = np.maximum(dev_cal["sigma"].astype(np.float64), 1e-8)
    # fixed sample from calibration rows for deterministic repeat check
    Xs = Xc[sample_idx]
    sig_s = sig_c[sample_idx]

    def fit_once():
        lo = lgb.LGBMRegressor(alpha=0.10, **INTERVAL_LGB_PARAMS).fit(Xf, yf)
        hi = lgb.LGBMRegressor(alpha=0.90, **INTERVAL_LGB_PARAMS).fit(Xf, yf)
        return lo, hi

    t0 = time.time()
    lo1, hi1 = fit_once()
    p_lo1 = lo1.predict(Xs); p_hi1 = hi1.predict(Xs)
    h1 = _hash_array(p_lo1, p_hi1)
    lo2, hi2 = fit_once()
    p_lo2 = lo2.predict(Xs); p_hi2 = hi2.predict(Xs)
    h2 = _hash_array(p_lo2, p_hi2)
    if h1 != h2:
        raise RuntimeError(f"LightGBM deterministic repeat mismatch {h1} != {h2}")
    # use first fit as frozen model
    # use model_to_string + Python UTF-8 write because LightGBM C++ file IO fails on non-ASCII Windows paths
    F.write_text(d / "lower_q10.txt", lo1.booster_.model_to_string())
    F.write_text(d / "upper_q90.txt", hi1.booster_.model_to_string())
    lo_c_raw = lo1.predict(Xc); hi_c_raw = hi1.predict(Xc)
    score_lo = (lo_c_raw - yc) / sig_c
    score_hi = (yc - hi_c_raw) / sig_c
    q_lo = float(np.quantile(score_lo, 0.90))
    q_hi = float(np.quantile(score_hi, 0.90))
    base_lo, base_hi = np.quantile(yf, [0.10, 0.90])
    sample_lo = p_lo1 - q_lo * sig_s
    sample_hi = p_hi1 + q_hi * sig_s
    bad_s = sample_lo > sample_hi
    if np.any(bad_s):
        mid = 0.5 * (sample_lo + sample_hi)
        half = np.abs(sample_hi - sample_lo) / 2.0
        sample_lo = np.where(bad_s, mid - half, sample_lo)
        sample_hi = np.where(bad_s, mid + half, sample_hi)
    sample_hash = _hash_array(sample_lo, sample_hi)
    # auxiliary ridge center (base24, alpha=100, clipped z standardization)
    mean = Xf.mean(axis=0, dtype=np.float64)
    std = np.maximum(Xf.std(axis=0, dtype=np.float64), 1e-6)
    Zf = np.clip((Xf - mean) / std, -10.0, 10.0)
    xm_z = Zf.mean(axis=0); ym = yf.mean(); XcZ = Zf - xm_z
    A = XcZ.T @ XcZ; A.flat[::A.shape[0] + 1] += INTERVAL_RIDGE_ALPHA
    W = np.linalg.solve(A, XcZ.T @ (yf - ym))
    np.savez_compressed(d / "ridge_center_aux.npz", mean=mean, std=std, xm_z=xm_z, W=W, ym=np.asarray(ym))
    params = {
        "candidateId": "G_quantileConformal_base24",
        "modelVersion": F.MODEL_VERSION_INTERVAL,
        "features": F.SUMMARY_NAMES,
        "featureCount": 24,
        "nominalCoverage": 0.80, "alpha": 0.20,
        "lowerLightGBM": {**INTERVAL_LGB_PARAMS, "alpha": 0.10},
        "upperLightGBM": {**INTERVAL_LGB_PARAMS, "alpha": 0.90},
        "qLoConformal": q_lo, "qHiConformal": q_hi,
        "baseLo": float(base_lo), "baseHi": float(base_hi),
        "ridgeCenterAuxiliary": {"alpha": INTERVAL_RIDGE_ALPHA, "clipZ": 10.0,
                                 "role": "saved per phase-7 plan text; selected round-6 G interval bounds use LightGBM quantiles + conformal tail correction exactly as 03_interval_experiments.py"},
        "fitRows": int(len(Xf)), "calRows": int(len(Xc)),
        "fitWindow": [FIT_START, FIT_END], "calWindow": [CAL_START, CAL_END],
        "fitOriginMin": str(min(dev_fit["origins"].tolist())), "fitOriginMax": str(max(dev_fit["origins"].tolist())),
        "fitLabelEndMax": str(max(dev_fit["labelEnds"].tolist())),
        "calOriginMin": str(min(dev_cal["origins"].tolist())), "calOriginMax": str(max(dev_cal["origins"].tolist())),
        "calLabelEndMax": str(max(dev_cal["labelEnds"].tolist())),
        "formula": "lo_raw=LGBM_q10(X_base24); hi_raw=LGBM_q90(X_base24); lo=lo_raw-qLoConformal*sigma; hi=hi_raw+qHiConformal*sigma; symmetric repair if lo>hi",
    }
    F.write_json(d / "params.json", params)
    files = ["lower_q10.txt", "upper_q90.txt", "params.json", "ridge_center_aux.npz"]
    return {"dir": "interval80", "modelVersion": F.MODEL_VERSION_INTERVAL, "files": {
                "lowerModel": "lower_q10.txt", "upperModel": "upper_q90.txt",
                "params": "params.json", "ridgeCenter": "ridge_center_aux.npz"},
            "fileHashes": {f: F.sha256_file(d / f) for f in files},
            "deterministicRepeat": {"fitCount": 2, "sampleRows": int(len(sample_idx)),
                                    "predictionHash1": h1, "predictionHash2": h2, "identical": h1 == h2},
            "samplePredictionHash": sample_hash, "elapsedSec": round(time.time() - t0, 2)}, {}


def freeze_probability(dev_fit, dev_cal, sample_idx):
    from sklearn.linear_model import LogisticRegression
    d = MODEL_ROOT / "upProbability"
    d.mkdir(parents=True, exist_ok=True)
    Xf = dev_fit["X"].astype(np.float64); Xc = dev_cal["X"].astype(np.float64)
    yf = (dev_fit["y_ratio"][:, 4] > 1.0).astype(np.int64)
    yc = (dev_cal["y_ratio"][:, 4] > 1.0).astype(np.float64)
    mean = Xf.mean(axis=0, dtype=np.float64)
    std = np.maximum(Xf.std(axis=0, dtype=np.float64), 1e-6)
    Zf = np.clip((Xf - mean) / std, -10.0, 10.0)
    Zc = np.clip((Xc - mean) / std, -10.0, 10.0)
    Zs = Zc[sample_idx]

    def fit_once():
        clf = LogisticRegression(C=PROB_C, max_iter=1000, solver="lbfgs")
        clf.fit(Zf, yf)
        return clf

    t0 = time.time()
    c1 = fit_once(); p1 = c1.predict_proba(Zs)[:, 1]
    h1 = _hash_array(p1)
    c2 = fit_once(); p2 = c2.predict_proba(Zs)[:, 1]
    h2 = _hash_array(p2)
    if h1 != h2:
        raise RuntimeError("Logistic deterministic repeat mismatch")
    # exact manual probability reproduction
    p1_manual = M.sigmoid(Zs @ c1.coef_[0] + c1.intercept_[0])
    manual_diff = float(np.max(np.abs(p1 - p1_manual)))
    prob_sample_hash = _hash_array(p1_manual)
    base_prob = float(yc.mean())
    params = {
        "candidateId": "logistic_none", "modelVersion": F.MODEL_VERSION_PROB,
        "features": F.FEATURE_NAMES_ALL, "featureCount": 30,
        "mean": mean.tolist(), "std": std.tolist(),
        "coef": c1.coef_[0].astype(float).tolist(), "intercept": float(c1.intercept_[0]),
        "C": PROB_C, "solver": "lbfgs", "maxIter": 1000, "clipZ": 10.0,
        "noAdditionalCalibration": True, "delta": 0.0,
        "baseProb": base_prob, "baseline": "calibration-period up frequency constant probability",
        "fitRows": int(len(Xf)), "calRows": int(len(Xc)), "fitUpRate": float(yf.mean()),
        "fitWindow": [FIT_START, FIT_END], "calWindow": [CAL_START, CAL_END],
        "fitOriginMin": str(min(dev_fit["origins"].tolist())), "fitOriginMax": str(max(dev_fit["origins"].tolist())),
        "fitLabelEndMax": str(max(dev_fit["labelEnds"].tolist())),
        "calOriginMin": str(min(dev_cal["origins"].tolist())), "calOriginMax": str(max(dev_cal["origins"].tolist())),
        "calLabelEndMax": str(max(dev_cal["labelEnds"].tolist())),
    }
    F.write_json(d / "params.json", params)
    files = ["params.json"]
    return {"dir": "upProbability", "modelVersion": F.MODEL_VERSION_PROB,
            "files": {"params": "params.json"},
            "fileHashes": {f: F.sha256_file(d / f) for f in files},
            "deterministicRepeat": {"fitCount": 2, "sampleRows": int(len(sample_idx)),
                                    "predictionHash1": h1, "predictionHash2": h2, "identical": h1 == h2},
            "manualReproductionMaxAbsDiff": manual_diff,
            "samplePredictionHash": prob_sample_hash, "elapsedSec": round(time.time() - t0, 2)}, {}


def freeze_ranking(weekly, index_close, sample_idx):
    import torch
    d = MODEL_ROOT / "relativeStrength"
    d.mkdir(parents=True, exist_ok=True)
    yrel = np.log(weekly["y_ratio"][:, 4]) - _market_return(weekly["origins"], weekly["labelEnds"], index_close)
    Xtr = weekly["X"].astype(np.float32); Xva = weekly["X"].astype(np.float32)
    seeds_info = {}
    preds = []
    for seed in F.SEEDS:
        ck = M.N.train_transformer_scalar(
            Xtr, yrel, Xva, yrel, task="regression", seed=seed, max_epochs=6, patience=2,
            batch_size=256, lr=1e-3, weight_decay=1e-4, threads=8,
            d_model=16, d_heads=2, d_ff=32, layers=1, dropout=0.1)
        torch.save(ck, d / f"seed_{seed}.pt")
        pred = M.N.predict_transformer_scalar(ck, Xva[sample_idx])
        preds.append(pred)
        seeds_info[str(seed)] = {
            "bestEpoch": ck["bestEpoch"], "epochsRun": ck["epochsRun"],
            "bestValScore": ck["bestValScore"], "elapsedSec": ck["elapsedSec"],
            "inMean": ck["inMean"], "inStd": ck["inStd"],
            "targetMu": ck["targetMu"], "targetSd": ck["targetSd"],
        }
        print(f"[rank freeze] seed={seed} bestEpoch={ck['bestEpoch']} valMse={ck['bestValScore']:.6f} sec={ck['elapsedSec']}", flush=True)
    mean_pred = np.mean(np.stack(preds, axis=0), axis=0)
    config = {
        "candidateId": "transformerRank_3seed", "modelVersion": F.MODEL_VERSION_RANK,
        "seeds": list(F.SEEDS), "scoreRule": "mean of three seed scores",
        "features": F.WINDOW_FEATURE_NAMES, "windowLength": 60, "stride": 5,
        "anchorRule": "every fifth official trading session from first archived daily origin, calendar-fixed",
        "model": {"dModel": 16, "dHeads": 2, "dFf": 32, "layers": 1, "dropout": 0.1,
                  "task": "regression", "loss": "MSE", "maxEpochs": 6, "patience": 2,
                  "batchSize": 256, "lr": 1e-3, "weightDecay": 1e-4, "threads": 8},
        "target": "log(stock_5d_ratio) - CSI300_5d_log_return",
        "baseline": "20-day simple return momentum on exact same valid stocks and anchor dates",
        "fitRows": int(len(yrel)), "fitOriginMin": str(min(weekly["origins"].tolist())),
        "fitOriginMax": str(max(weekly["origins"].tolist())),
        "fitLabelEndMax": str(max(weekly["labelEnds"].tolist())),
        "seedsInfo": seeds_info,
        "samplePredictionHash": _hash_array(mean_pred),
        "modelSchemaVersion": 1,
    }
    F.write_json(d / "config.json", config)
    files = [f"seed_{s}.pt" for s in F.SEEDS] + ["config.json"]
    return {"dir": "relativeStrength", "modelVersion": F.MODEL_VERSION_RANK,
            "files": {f"seed_{s}": f"seed_{s}.pt" for s in F.SEEDS} | {"config": "config.json"},
            "fileHashes": {f: F.sha256_file(d / f) for f in files},
            "seedDetails": seeds_info, "samplePredictionHash": _hash_array(mean_pred)}, {"sampleMeanScores": mean_pred.tolist()}


def main():
    t0 = time.time()
    MODEL_ROOT.mkdir(parents=True, exist_ok=True)
    F.ensure_pre_reg_unchanged()
    protocol_path = F.OUT / "protocol" / "protocol_addendum.json"
    addendum_sha = F.sha256_file(protocol_path)
    dev = _load_daily()
    weekly = _load_weekly()
    # daily masks
    fit_m = ((dev["origins"] >= FIT_START) & (dev["labelEnds"] <= FIT_END) & (dev["windowStarts"] >= FIT_START))
    cal_m = (dev["origins"] >= CAL_START) & (dev["labelEnds"] <= CAL_END)
    dev_fit = {k: dev[k][fit_m] for k in ("X", "R", "y_ratio", "sigma", "stocks", "origins", "labelEnds", "windowStarts", "industries")}
    dev_cal = {k: dev[k][cal_m] for k in ("X", "R", "y_ratio", "sigma", "stocks", "origins", "labelEnds", "windowStarts", "industries")}
    # weekly masks
    wfit_m = ((weekly["origins"] >= FIT_START) & (weekly["labelEnds"] <= FIT_END) & (weekly["windowStarts"] >= FIT_START))
    wcal_m = (weekly["origins"] >= CAL_START) & (weekly["labelEnds"] <= CAL_END)
    weekly_fit = {k: weekly[k][wfit_m] for k in ("X", "y_ratio", "sigma", "stocks", "origins", "labelEnds", "windowStarts")}
    weekly_cal = {k: weekly[k][wcal_m] for k in ("X", "y_ratio", "sigma", "stocks", "origins", "labelEnds", "windowStarts")}
    if len(dev_fit["y_ratio"]) == 0 or len(dev_cal["y_ratio"]) == 0 or len(weekly_fit["y_ratio"]) == 0 or len(weekly_cal["y_ratio"]) == 0:
        raise RuntimeError("empty fit/cal window")
    # sample indices deterministic from calibration
    cal_idx = np.arange(0, len(dev_cal["y_ratio"]), max(1, len(dev_cal["y_ratio"]) // 512))[:512]
    wcal_idx = np.arange(0, len(weekly_cal["y_ratio"]), max(1, len(weekly_cal["y_ratio"]) // 512))[:512]
    # Note: freeze_ranking receives full weekly arrays + masks handled inside? pass subset with mask by slicing below
    # Build ranking training/validation separately here to keep exact masks.
    meta_i, _ = freeze_interval(dev_fit, dev_cal, cal_idx)
    meta_p, _ = freeze_probability(dev_fit, dev_cal, cal_idx)
    idx_df = pd.read_csv(F.INDEX_SRC, dtype={"date": str})
    idx_close = dict(zip(idx_df["date"].astype(str).tolist(), idx_df["close"].astype(float).tolist()))
    # temporary weekly object for ranking: fit/cal combined is not used; implement dedicated training with masks
    import torch
    d_rank = MODEL_ROOT / "relativeStrength"; d_rank.mkdir(parents=True, exist_ok=True)
    yrel_all = np.log(weekly["y_ratio"][:, 4]) - _market_return(weekly["origins"], weekly["labelEnds"], idx_close)
    Xtr = weekly["X"][wfit_m].astype(np.float32); ytr = yrel_all[wfit_m]
    Xva = weekly["X"][wcal_m].astype(np.float32); yva = yrel_all[wcal_m]
    seeds_info = {}; preds = []
    for seed in F.SEEDS:
        ck = M.N.train_transformer_scalar(Xtr, ytr, Xva, yva, task="regression", seed=seed, max_epochs=6, patience=2,
                                          batch_size=256, lr=1e-3, weight_decay=1e-4, threads=8,
                                          d_model=16, d_heads=2, d_ff=32, layers=1, dropout=0.1)
        torch.save(ck, d_rank / f"seed_{seed}.pt")
        pred = M.N.predict_transformer_scalar(ck, Xva[wcal_idx])
        preds.append(pred); seeds_info[str(seed)] = {"bestEpoch": ck["bestEpoch"], "epochsRun": ck["epochsRun"],
                                                     "bestValScore": ck["bestValScore"], "elapsedSec": ck["elapsedSec"]}
        print(f"[rank freeze] seed={seed} bestEpoch={ck['bestEpoch']} valMse={ck['bestValScore']:.6f} sec={ck['elapsedSec']}", flush=True)
    mean_pred = np.mean(np.stack(preds, axis=0), axis=0)
    rank_hash = _hash_array(mean_pred)
    rank_config = {
        "candidateId": "transformerRank_3seed", "modelVersion": F.MODEL_VERSION_RANK,
        "seeds": list(F.SEEDS), "scoreRule": "mean of three seed scores",
        "features": F.WINDOW_FEATURE_NAMES, "windowLength": 60, "stride": 5,
        "anchorRule": "every fifth official trading session from first archived daily origin, calendar-fixed",
        "model": {"dModel": 16, "dHeads": 2, "dFf": 32, "layers": 1, "dropout": 0.1,
                  "task": "regression", "loss": "MSE", "maxEpochs": 6, "patience": 2,
                  "batchSize": 256, "lr": 1e-3, "weightDecay": 1e-4, "threads": 8},
        "target": "log(stock_5d_ratio) - CSI300_5d_log_return",
        "baseline": "20-day simple return momentum on exact same valid stocks and anchor dates",
        "fitRows": int(len(ytr)), "calRows": int(len(yva)),
        "fitOriginMin": str(min(weekly["origins"][wfit_m].tolist())), "fitOriginMax": str(max(weekly["origins"][wfit_m].tolist())),
        "fitLabelEndMax": str(max(weekly["labelEnds"][wfit_m].tolist())),
        "calOriginMin": str(min(weekly["origins"][wcal_m].tolist())), "calOriginMax": str(max(weekly["origins"][wcal_m].tolist())),
        "calLabelEndMax": str(max(weekly["labelEnds"][wcal_m].tolist())),
        "seedsInfo": seeds_info, "samplePredictionHash": rank_hash, "modelSchemaVersion": 1,
        "fitWindow": [FIT_START, FIT_END], "calWindow": [CAL_START, CAL_END],
    }
    F.write_json(d_rank / "config.json", rank_config)
    rank_files = [f"seed_{s}.pt" for s in F.SEEDS] + ["config.json"]
    rank_bundle_hash = _sha_bundle(MODEL_ROOT, [d_rank / f for f in rank_files])
    rank_meta = {"dir": "relativeStrength", "modelVersion": F.MODEL_VERSION_RANK,
                 "files": {f"seed_{s}": f"seed_{s}.pt" for s in F.SEEDS} | {"config": "config.json"},
                 "fileHashes": {f: F.sha256_file(d_rank / f) for f in rank_files},
                 "seedDetails": seeds_info, "samplePredictionHash": rank_hash}

    metadata = {"interval80": meta_i, "upProbability": meta_p, "relativeStrength": rank_meta}
    # root-relative paths & bundle hashes
    for cap, meta in metadata.items():
        d = MODEL_ROOT / meta["dir"]
        files = list(meta["files"].values())
        meta["bundleFiles"] = {f"{meta['dir']}/{f}": F.sha256_file(d / f) for f in files}
        meta["modelHash"] = meta.pop("bundleHash", None) or F.sha256_text("\n".join(f"{k}:{v}" for k, v in sorted(meta["bundleFiles"].items())))
    manifest = {
        "schemaVersion": 1, "experimentVersion": F.EXPERIMENT_VERSION,
        "generatedAt": F.now_iso(), "modelRoot": str(MODEL_ROOT),
        "status": "FROZEN_BEFORE_FIRST_OFFICIAL_FORWARD_PREDICTION",
        "preregistration": {"path": str(F.PREREG), "sha256": F.PREREG_SHA256},
        "protocolAddendumSha256": addendum_sha,
        "fitWindow": [FIT_START, FIT_END], "calWindow": [CAL_START, CAL_END],
        "trainingData": {
            "r6_dev_daily": {"path": str(F.R6_DEV_DAILY), "sha256": F.sha256_file(F.R6_DEV_DAILY)},
            "r5_dev_window": {"path": str(F.R5_DEV_WINDOW), "sha256": F.sha256_file(F.R5_DEV_WINDOW)},
            "index_SH000300": {"path": str(F.INDEX_SRC), "sha256": F.sha256_file(F.INDEX_SRC)},
        },
        "rowCounts": {
            "dailyFit": int(len(dev_fit["y_ratio"])), "dailyCal": int(len(dev_cal["y_ratio"])),
            "weeklyFit": int(len(weekly_fit["y_ratio"])), "weeklyCal": int(len(weekly_cal["y_ratio"])),
        },
        "codeHashes": _code_hashes(), "git": _git_info(),
        "dependencyVersions": _dep_versions(),
        "capabilities": metadata,
        "seedAndReproducibility": {
            "deterministicModels": ["interval80", "upProbability"],
            "randomModel": {"name": "relativeStrength", "seeds": list(F.SEEDS), "scoreRule": "mean of three seed scores"},
        },
    }
    F.write_json(MANIFEST_PATH, manifest)
    lock = {
        "lockedAt": F.now_iso(),
        "modelManifestPath": str(MANIFEST_PATH),
        "modelManifestSha256": F.sha256_file(MANIFEST_PATH),
        "capabilityModelHashes": {cap: m["modelHash"] for cap, m in metadata.items()},
        "modelVersions": {cap: m["modelVersion"] for cap, m in metadata.items()},
        "rule": "any mismatch stops all new official ledger writes",
    }
    F.write_json(LOCK_PATH, lock)
    # reload/reproduction verification using frozen loader
    loaded, lock_loaded = M.load_manifest()
    Xs_daily = dev_cal["X"][cal_idx]
    out_i = M.predict_interval_batch(Xs_daily[:, :24], dev_cal["sigma"][cal_idx], loaded)
    ih = _hash_array(out_i["loLog"], out_i["hiLog"])
    out_p = M.predict_probability_batch(Xs_daily, loaded)
    ph = _hash_array(out_p["probability"])
    # reload rank
    r_scores = M.predict_rank_batch(Xva[wcal_idx], loaded)
    rank_seed_hashes = {}
    max_seed_reload_diff = 0.0
    for si, seed in enumerate(F.SEEDS):
        ck_path = d_rank / f"seed_{seed}.pt"
        reloaded = M.predict_rank_seed(Xva[wcal_idx], seed, loaded)
        in_mem = preds[si]
        max_seed_reload_diff = max(max_seed_reload_diff, float(np.max(np.abs(reloaded - in_mem))))
        rank_seed_hashes[str(seed)] = _hash_array(reloaded)
    rh = _hash_array(r_scores["score"])
    reload_report = {
        "generatedAt": F.now_iso(), "modelManifestSha256": F.sha256_file(MANIFEST_PATH),
        "interval80": {"offlineHash": meta_i["samplePredictionHash"], "reloadHash": ih,
                       "equal": ih == meta_i["samplePredictionHash"]},
        "upProbability": {"offlineHash": meta_p["samplePredictionHash"], "reloadHash": ph,
                          "equal": ph == meta_p["samplePredictionHash"],
                          "manualMaxAbsDiff": meta_p["manualReproductionMaxAbsDiff"]},
        "relativeStrength": {"offlineHash": rank_hash, "reloadHash": rh,
                             "equal": max_seed_reload_diff < 1e-7,
                             "maxSeedReloadAbsDiff": max_seed_reload_diff,
                             "seedHashes": rank_seed_hashes},
        "allPassed": (ih == meta_i["samplePredictionHash"] and ph == meta_p["samplePredictionHash"]
                      and max_seed_reload_diff < 1e-7),
    }
    F.write_json(RELOAD_REPORT, reload_report)
    summary = {"allReproduced": reload_report["allPassed"], "modelManifestSha256": lock["modelManifestSha256"],
               "capabilityModelHashes": lock["capabilityModelHashes"],
               "rowCounts": manifest["rowCounts"], "elapsedSec": round(time.time() - t0, 2)}
    print(json.dumps(summary, ensure_ascii=False, indent=2))
    if not reload_report["allPassed"]:
        raise SystemExit(1)


def _dep_versions():
    import platform
    out = {"python": platform.python_version()}
    for name in ("numpy", "pandas", "scipy", "sklearn", "lightgbm", "torch", "baostock", "joblib"):
        try:
            mod = __import__(name)
            out[name] = getattr(mod, "__version__", "unknown")
        except Exception:
            out[name] = None
    return out


if __name__ == "__main__":
    main()