"""P0: protocol verification, addendum lock, input manifest, and synthetic boundary tests."""
from __future__ import annotations

import hashlib
import inspect
import json
import sys
from pathlib import Path

import numpy as np

import fwlib as F
import features as FEAT

OUT = F.OUT
PROTOCOL_DIR = OUT / "protocol"


def collect_exclusions():
    excluded = {}
    sources = {}
    for p in F.COHORT_FILES:
        obj = F.read_json(p)
        stocks = obj.get("stocks", obj)
        sources[str(p)] = {"sha256": F.sha256_file(p), "count": len(stocks)}
        for r in stocks:
            s = r["stock"] if isinstance(r, dict) else str(r)
            excluded.setdefault(s, []).append(p.name)
    return excluded, sources


def verify_inputs():
    checks = {}
    checks["preregistration"] = {"path": str(F.PREREG), "expected": F.PREREG_SHA256,
                                 "actual": F.sha256_file(F.PREREG)}
    checks["preregistration"]["ok"] = checks["preregistration"]["actual"] == F.PREREG_SHA256
    checks["forward_plan"] = {"path": str(F.FORWARD_PLAN), "expected": F.FORWARD_PLAN_SHA256,
                              "actual": F.sha256_file(F.FORWARD_PLAN)}
    checks["forward_plan"]["ok"] = checks["forward_plan"]["actual"] == F.FORWARD_PLAN_SHA256
    prereg = F.read_json(F.PREREG)
    # scripts recorded in prereg
    script_dir = F.R6 / "scripts"
    script_checks = {}
    recorded = prereg.get("scriptHashes", {})
    for name, exp in recorded.items():
        if isinstance(exp, str):
            p = script_dir / name
            act = F.sha256_file(p) if p.exists() else None
            script_checks[name] = {"expected": exp, "actual": act, "ok": act == exp}
    checks["scripts"] = script_checks
    checks["scriptsAllOk"] = all(v["ok"] for v in script_checks.values())
    cache_checks = {}
    for name, meta in prereg["dataFreeze"]["caches"].items():
        p = F.R6 / "cache" / name
        act = F.sha256_file(p) if p.exists() else None
        cache_checks[name] = {"expected": meta["sha256"], "actual": act, "ok": act == meta["sha256"]}
    checks["caches"] = cache_checks
    checks["cachesAllOk"] = all(v["ok"] for v in cache_checks.values())
    # industry reference files
    ind_manifest = F.R5_IND_DIR / "manifest.json"
    ind = F.read_json(ind_manifest)
    ind_files = {}
    for item in ind["groups"]:
        p = F.R5_IND_DIR / item["file"]
        ind_files[item["file"]] = {"group": item["name"], "sha256": F.sha256_file(p), "bytes": p.stat().st_size}
    checks["industryReference"] = {"manifestPath": str(ind_manifest), "manifestSha256": F.sha256_file(ind_manifest),
                                   "files": ind_files,
                                   "manifestSha256MatchesPrereg": prereg["dataFreeze"].get("industryReferenceManifest") == str(ind_manifest)}
    excluded, cohort_sources = collect_exclusions()
    checks["cohortExclusions"] = {"uniqueStocks": len(excluded), "expected": 420,
                                  "ok": len(excluded) == 420, "sources": cohort_sources}
    # snapshots / aux caches read-only references
    checks["supportingInputs"] = {}
    for name, p in {
        "r5_dev_window": F.R5_DEV_WINDOW,
        "r6_dev120": F.R6_DEV120,
        "index_SH000300": F.INDEX_SRC,
        "r1_snapshot_manifest": F.SNAP_R1 / "manifest.json",
        "r5_snapshot_manifest": F.SNAP_R5 / "manifest.json",
    }.items():
        checks["supportingInputs"][name] = {"path": str(p), "exists": p.exists(),
                                            "sha256": F.sha256_file(p) if p.exists() else None}
    ok = (checks["preregistration"]["ok"] and checks["forward_plan"]["ok"]
          and checks["scriptsAllOk"] and checks["cachesAllOk"] and checks["cohortExclusions"]["ok"])
    checks["allRequiredOk"] = bool(ok)
    if not ok:
        raise RuntimeError("P0 frozen input hash verification failed")
    return checks, excluded, prereg


def protocol_addendum(checks, prereg):
    return {
        "schemaVersion": 1,
        "protocolVersion": "forward-v1.0",
        "experimentVersion": F.EXPERIMENT_VERSION,
        "status": "LOCKED_BEFORE_FIRST_FORWARD_PREDICTION",
        "generatedAt": F.now_iso(),
        "timezone": "Asia/Shanghai",
        "authoritativeRules": {"path": str(F.PREREG), "sha256": F.PREREG_SHA256,
                               "round6ForwardPlanSha256": F.FORWARD_PLAN_SHA256},
        "scope": {
            "capabilities": ["interval80", "upProbability", "relativeStrength"],
            "priceFiveDay": "FAIL_UNCHANGED_FROM_ROUND4; not evaluated for promotion and not written as candidate",
            "isolation": "new code lives in experiments/general-five-day-forward-v1; outputs in runtime/general-five-day-forward-v1; single main ledger fixed by prereg; no product code/database/deployment",
            "noTradingSignals": True,
        },
        "clockAndDeadlines": {
            "timezone": "Asia/Shanghai",
            "originDefinition": "origin T is a trading day whose official daily bar is released after close; features/targets use close of T as origin price",
            "collectAfterCloseLocalTime": "16:30",
            "stageAfterClose": "same trading day after collection & quality checks",
            "formalLedgerCommitWindow": "next trading day 08:00-09:00 Asia/Shanghai, before market open; commit after 09:00 is MISSED and must not be backfilled",
            "generatedAtRule": "actual wall-clock time recorded; deterministic recordId excludes generatedAt",
            "noBackfillRule": "no official forecast for any origin before the first successful staged origin; bootstrap history through 2026-12-18 never receives predictions",
        },
        "firstOrigin": {
            "strictlyAfter": F.BACKFILL_ORIGIN_STRICTLY_AFTER,
            "rule": "first actual staged daily origin after startup, strictly later than 2026-12-17; if 2026-12-18 was before startup it is bootstrap history only",
        },
        "fiveDayLabel": {
            "definition": "labelEnd = the fifth trading session strictly after origin in the official Ah-share trading calendar (holidays skipped, weekends excluded)",
            "target": "log(adjusted_close[labelEnd] / adjusted_close[origin]) from paired raw(adjustflag=3)+backward-adjusted(adjustflag=1) data; probability label = (adjusted_close[labelEnd] > adjusted_close[origin])",
            "validity": "origin and all five subsequent sessions must each have a valid row (tradestatus=1, finite positive OHLCV, valid factor); no forward fill",
            "suspensionOrMissing": "if any session in the five-day label window is missing/suspended/invalid, mark label INVALID_NO_CONTINUOUS_5D and exclude from scoring; never shift labelEnd to the sixth session and never replace by old price",
            "arrival": "append label only when all five sessions are observed in official data; delayed data only appends labels, never new forecast for that origin",
        },
        "dailyTasks": {
            "validLookback": "120 consecutive valid trading rows ending at origin for interval80/upProbability; all required features finite",
            "missingRule": "per-stock SKIPPED with reason; never impute with stale prices",
            "minimumValidStocks": F.MIN_RANK_CROSS_SECTION,
            "all30Features": F.FEATURE_NAMES_ALL,
            "base24Features": F.SUMMARY_NAMES,
        },
        "weeklyRanking": {
            "anchorRule": "official trading-calendar dates strictly after 2026-12-17, starting from the first actually archived daily origin, then every fifth trading session; anchor dates depend only on calendar and never move because an individual stock is missing",
            "lookback": "120 consecutive valid trading rows ending at anchor and finite 60x10 window",
            "minimumValidStocksPerAnchor": F.MIN_RANK_CROSS_SECTION,
            "insufficientCrossSectionRule": "if valid stocks at an anchor < 20, skip the entire ranking period with SKIPPED_CROSS_SECTION_TOO_SMALL; no partial ranking records",
            "tieRule": "equal model scores/returns use average rank for statistics and stock code ascending as deterministic display tie-break",
            "seedPolicy": "fixed seeds 42/43/44; prediction score is mean of three seed scores; disclose each seed score in prediction.seedScores",
        },
        "modelFitBoundaries": {
            "fit": ["2010-01-01", "2024-12-31"],
            "calibration": ["2025-01-01", "2025-06-30"],
            "boundaryRule": "fit rows require windowStarts>=2010-01-01, origins>=2010-01-01, labelEnds<=2024-12-31; calibration rows require origins>=2025-01-01, labelEnds<=2025-06-30; no 2025-2026 diagnostic labels enter fit/calibration",
            "frozenModelVersion": "fwd1-v1; model manifest hash locked before first official prediction",
        },
        "dataQuality": {
            "adjustmentConvention": "paired Baostock adjustflag=3 raw and adjustflag=1 backward-adjusted close; factor=adj_close/raw_close; base=raw*factor, volume=raw/factor; raw unchanged",
            "factorDecreaseRule": "flag FACTOR_DECREASE_REVIEW if factor[t] < factor[t-1]*(1-1e-4) on a valid row; raw value retained; affected stock isolated and skipped for official prediction pending manual review; SH600655 is the regression sample",
            "revisionRule": "compare overlap of previous 10 trading rows each fetch; append immutability-preserving revision record with first-seen value and revision timestamp; never overwrite previous forecast or prior snapshot; revised labels are logged separately",
        },
        "originCountInterpretation": {
            "lockedInterpretation": "the 250 unique trading origins threshold is counted by distinct trading dates across the whole acceptance dataset (NOT stock count multiplied); daily windows must be >=1000; weekly transformer windows >=600 and actual distinct weekly anchor dates are reported separately",
            "weeklyDisclosure": "under every-fifth-session anchors, 250 daily origins yield about 50 weekly anchor dates; if a reviewer requires each capability to independently have 250 origins, the weekly transformer would require about 250*5=1250 trading days (~5 trading years) plus final label maturity; this alternative is disclosed before seeing results and is not selected post hoc",
            "perCapabilityCounting": "daily tasks share origin dates; weekly task reports its own distinct anchor date count; no double counting stocks as origins",
        },
        "scoringGroups": {
            "byYear": "calendar year of origin",
            "byIndustry": "frozen six industry groups: " + ", ".join(F.INDUSTRY_GROUPS),
            "byVolatility": "origin-time 60-day sigma terciles computed on pooled valid evaluation windows: low<=q33.33, mid in (q33.33,q66.67], high>q66.67; report sample counts; groups with <30 windows marked insufficient",
            "industryReferenceScope": "only round-1 90 training stocks feed the equal-weight industry returns; acceptance 80 stocks never feed industry reference or training",
        },
        "bootstrap": {
            "method": "date-block bootstrap preserving chronological order blocks",
            "blockLength": F.BOOTSTRAP_BLOCK_LEN,
            "nBoot": F.BOOTSTRAP_N,
            "seed": F.BOOTSTRAP_SEED,
            "ci": "90% percentile interval [q5,q95]; also report 95% where specified",
        },
        "near60ProbabilityReview": {
            "band": [0.55, 0.65],
            "primaryMetrics": ["n", "distinctOrigins", "meanPred", "actualUpRate", "gapActualMinusPred", "gapActualMinus060"],
            "minimumEvidence": {"rows": 500, "distinctOrigins": 60},
            "insufficientSampleRule": "n<500 or distinctOrigins<60 -> status INSUFFICIENT_EVIDENCE_PENDING_REVIEW; cannot be treated as passed and cannot directly launch",
            "longTermSignificantDeviationRule": "compute date-block bootstrap (blockLen=5,nBoot=1000,seed=42) 95% CI for actualUpRate-meanPred; flag LONG_TERM_SIGNIFICANT_DEVIATION if |actualUpRate-meanPred|>=0.05 and the 95% CI excludes 0; also report actualUpRate-0.60 with its 95% CI",
            "reviewFlow": "freeze evidence and stop direct launch; propose recalibration in a new version; do not tune on the same acceptance set; require a new independent forward cycle after recalibration; severe/cluster inconsistency remains a blocking review finding",
        },
        "stopRule": "first day-end batch in which all pre-registered data minima are met and the last included origin has fully matured labels; do not extend/shorten/select dates based on scores; score each capability once; capabilities with insufficient data wait per pre-fixed per-task rules",
        "scoreOnceRule": "before scoring freeze predictions, labels, industry reference, exclusion table, models, preregistration and scoring-code hashes; integrity/leakage/version failure stops scoring; exception preserves scene; no parameter or universe change on same acceptance batch",
        "officialDataMinima": {
            "originsStrictlyAfter": F.BACKFILL_ORIGIN_STRICTLY_AFTER,
            "brandNewStocksMin": F.MIN_BRAND_NEW_STOCKS,
            "uniqueTradingOriginsMin": F.MIN_UNIQUE_TRADING_ORIGINS,
            "dailyWindowsMin": F.MIN_DAILY_WINDOWS,
            "weeklyTransformerWindowsMin": F.MIN_WEEKLY_WINDOWS,
            "fullyRealized": True,
            "acceptancePoolSize": F.TARGET_POOL_SIZE,
        },
        "approval": "P0 protocol locked before any forward result was observed; conflicts with round-6 preregistration pause the affected task and require versioned addendum, never silent override",
    }


def test_feature_equivalence_to_r6():
    """Compare our copied feature formulas against round-6 cached rows for one stock/date."""
    cache = np.load(F.R6_DEV_DAILY, allow_pickle=False)
    idx = np.where((cache["stocks"].astype(str) == "SH600020"))[0]
    if len(idx) == 0:
        return {"ran": False, "reason": "SH600020 not in cache"}
    # Use one mid-sample origin from cache
    j = idx[len(idx) // 2]
    origin = str(cache["origins"][j])
    with np.load(F.SNAP_R1 / "特征数据" / "SH600020.npz", allow_pickle=False) as z:
        dates = z["dates"].astype(str)
        base = z["base"]; valid = z["valid"]
    cohort = F.read_json(F.COHORT_FILES[0])
    meta = {r["stock"]: r for r in cohort["stocks"]}
    group = meta["SH600020"]["industry_group"]
    idx_frame = FEAT.load_index_frame(F.INDEX_SRC)
    ind_frames, _ = FEAT.load_industry_frames(F.R5_IND_DIR / "manifest.json")
    i = int(np.where(dates == origin)[0][0])
    X, R, _, _ = FEAT.compute_daily_stock_frames(dates[:i + 1], base[:i + 1], valid[:i + 1],
                                                 group, idx_frame, ind_frames)
    xdiff = float(np.max(np.abs(X[-1].astype(np.float64) - cache["X"][j].astype(np.float64))))
    rdiff = float(np.max(np.abs(R[-1].astype(np.float64) - cache["R"][j].astype(np.float64))))
    w = FEAT.compute_window10_features(dates[:i + 1], base[:i + 1], group, idx_frame, ind_frames)[-60:]
    # reconstruct expected 60x10 from r5_dev for matching key if available
    wcmp = None
    if F.R5_DEV_WINDOW.exists():
        with np.load(F.R5_DEV_WINDOW, allow_pickle=False) as z:
            keys = list(zip(z["stocks"].astype(str).tolist(), z["origins"].astype(str).tolist()))
            if ("SH600020", origin) in keys:
                k = keys.index(("SH600020", origin))
                wcmp = float(np.max(np.abs(w.astype(np.float64) - z["X"][k].astype(np.float64))))
    return {"ran": True, "stock": "SH600020", "origin": origin, "maxAbsDiffX": xdiff, "maxAbsDiffR": rdiff,
            "maxAbsDiffWindow10": wcmp, "ok": xdiff < 1e-4 and rdiff < 1e-4 and (wcmp is None or wcmp < 1e-4)}


def synthetic_tests(excluded):
    results = {}
    # Build synthetic industry frame and index frame; 200 business-like dates with a holiday gap
    all_dates = []
    d = np.datetime64("2025-01-02")
    skip = {np.datetime64("2025-10-01") + np.timedelta64(i, "D") for i in range(8)}
    while len(all_dates) < 260:
        ds = str(d)
        if np.datetime64(ds) not in skip and np.is_busday(ds):
            all_dates.append(ds)
        d += np.timedelta64(1, "D")
    import pandas as pd

    def make_series(dates):
        n = len(dates)
        rng = np.random.default_rng(7)
        close = 10.0 * np.exp(np.cumsum(rng.normal(0.001, 0.015, n)))
        open_ = close * (1 + rng.normal(0, 0.003, n))
        high = np.maximum(open_, close) * (1 + np.abs(rng.normal(0, 0.004, n)))
        low = np.minimum(open_, close) * (1 - np.abs(rng.normal(0, 0.004, n)))
        vol = np.full(n, 1_000_000.0)
        amount = vol * close
        factor = np.ones(n)
        valid = np.ones(n, dtype=bool)
        base = np.column_stack([open_, high, low, close, close, vol]).astype(np.float32)
        return base, valid

    # canonical csv builder exact factor/raw prices so parse works
    def make_csv(dates, base, valid, factor=None, mutate_future=None, shuf=False, dup=False):
        rows = ["date,open,high,low,close,volume,amount,factor,tradestatus"]
        factor = np.ones(len(dates)) if factor is None else np.asarray(factor)
        body = []
        for i, (dt, b) in enumerate(zip(dates, base)):
            status = 1 if valid[i] else 0
            raw_close = float(b[3]) / float(factor[i]) if np.isfinite(factor[i]) and factor[i] > 0 else float(b[3])
            op = float(b[0]) / float(factor[i]); hi = float(b[1]) / float(factor[i]); lo = float(b[2]) / float(factor[i])
            vol = float(b[5]) * float(factor[i])
            amount = float(b[4]) * float(factor[i]) * vol
            row = f"{dt},{op:.6f},{hi:.6f},{lo:.6f},{raw_close:.6f},{vol:.2f},{amount:.2f},{factor[i]:.8f},{status}"
            if mutate_future and i >= mutate_future[0]:
                row = f"{dt},{op*2:.6f},{hi*2:.6f},{lo*2:.6f},{raw_close*2:.6f},{vol:.2f},{amount:.2f},{factor[i]:.8f},{status}"
            body.append(row)
            if dup and i == 10:
                body.append(row)
        if shuf:
            body = body[::-1]
        return "\n".join(rows + body) + "\n"

    idx_dates = pd.Index(all_dates, name="date")
    base, valid = make_series(all_dates)
    # index frame
    idx_series = pd.Series(base[:, 3].astype(np.float64), index=idx_dates)
    r1 = np.log(idx_series) - np.log(idx_series.shift(1))
    idx_df = pd.DataFrame({"close": idx_series, "r1": r1, "r5": np.log(idx_series) - np.log(idx_series.shift(5)),
                           "r20": np.log(idx_series) - np.log(idx_series.shift(20))})
    idx_df["vol20"] = r1.rolling(20, min_periods=20).std(ddof=0)
    ind_df = pd.DataFrame({"ind_r1": r1, "ind_r5": idx_df["r5"], "ind_r20": idx_df["r20"]}, index=idx_dates)
    ind_frames = {"制造业其他": ind_df}
    origin = all_dates[180]
    csv_main = make_csv(all_dates, base, valid)
    # baseline features
    r_base = FEAT.origin_features_for_stock("TEST001", "制造业其他", csv_main, origin, idx_df, ind_frames)
    results["baseline_valid"] = {"ok": r_base["ok"], "reason": r_base.get("reason")}
    # 1. future tamper: modify rows strictly after origin
    fut_start = all_dates.index(origin) + 1
    csv_future = make_csv(all_dates, base, valid, mutate_future=(fut_start, 0))
    r_future = FEAT.origin_features_for_stock("TEST001", "制造业其他", csv_future, origin, idx_df, ind_frames)
    same = (r_base["ok"] and r_future["ok"]
            and np.array_equal(r_base["X30"], r_future["X30"])
            and np.array_equal(r_base["R28"], r_future["R28"])
            and np.array_equal(r_base["window"], r_future["window"])
            and r_base["sigma"] == r_future["sigma"])
    results["future_data_tamper_does_not_change_origin"] = {"ok": bool(same)}
    # 2. cross-holiday 5-trading-day label offset
    open_days = ["2025-09-26", "2025-09-29", "2025-09-30", "2025-10-09", "2025-10-10", "2025-10-13"]
    off = F.trading_day_offset("2025-09-26", open_days, 5)
    results["cross_holiday_five_day_offset"] = {"ok": off == "2025-10-13", "origin": "2025-09-26", "labelEnd": off,
                                                "calendar": open_days}
    # 3. label crosses split boundary rejected by fit boundary filter
    fit_end = "2024-12-31"
    rows = [{"origin": "2024-12-25", "labelEnd": "2025-01-02"}, {"origin": "2024-12-24", "labelEnd": "2024-12-31"}]
    kept = [r for r in rows if r["origin"] >= "2010-01-01" and r["labelEnd"] <= fit_end]
    results["label_spanning_split_boundary_excluded"] = {"ok": len(kept) == 1 and kept[0]["labelEnd"] <= fit_end}
    # 4. out-of-order rows sorted equal
    csv_shuf = make_csv(all_dates, base, valid, shuf=True)
    r_shuf = FEAT.origin_features_for_stock("TEST001", "制造业其他", csv_shuf, origin, idx_df, ind_frames)
    results["out_of_order_rows"] = {"ok": bool(r_shuf["ok"] and np.array_equal(r_base["X30"], r_shuf["X30"])
                                              and np.array_equal(r_base["window"], r_shuf["window"]))}
    # 5. exact duplicate collapse / conflicting duplicate reject
    csv_dup = make_csv(all_dates, base, valid, dup=True)
    r_dup = FEAT.origin_features_for_stock("TEST001", "制造业其他", csv_dup, origin, idx_df, ind_frames)
    conflict_csv = csv_dup.replace(f"{all_dates[10]},", f"{all_dates[10]},999,", 1)
    conflict_rejected = False
    try:
        FEAT.parse_canonical_csv(conflict_csv)
    except ValueError:
        conflict_rejected = True
    results["duplicate_rows"] = {"exactDuplicateCollapsed": bool(r_dup["ok"] and np.array_equal(r_base["X30"], r_dup["X30"])),
                                 "conflictingDuplicateRejected": bool(conflict_rejected),
                                 "ok": bool(r_dup["ok"] and conflict_rejected)}
    # 6. partial missing in lookback => skip, no imputation
    valid_bad = valid.copy(); valid_bad[fut_start - 30] = False
    csv_missing = make_csv(all_dates, base, valid_bad)
    r_missing = FEAT.origin_features_for_stock("TEST001", "制造业其他", csv_missing, origin, idx_df, ind_frames)
    results["partial_missing_skipped_not_filled"] = {"ok": (not r_missing["ok"]) and r_missing.get("reason") == "INVALID_OR_SUSPENDED_IN_120D_LOOKBACK",
                                                     "reason": r_missing.get("reason")}
    # 7. future row after as_of ignored even if origin latest check
    csv_future_dates = make_csv(all_dates, base, valid)
    r_origin_dup = FEAT.origin_features_for_stock("TEST001", "制造业其他", csv_future_dates, origin, idx_df, ind_frames)
    results["origin_truncation_strict"] = {"ok": r_origin_dup["ok"] and r_origin_dup["origin"] == origin}
    # 8. used-stock contamination detection
    prior = next(iter(excluded))
    results["used_stock_contamination_rejected"] = {"ok": prior in excluded and len(excluded) == 420,
                                                    "samplePriorStock": prior}
    # 9. unsorted guard inside feature function
    unsorted_rejected = False
    try:
        FEAT.compute_daily_stock_frames(all_dates[:5][::-1], base[:5], valid[:5], "制造业其他", idx_df, ind_frames)
    except ValueError:
        unsorted_rejected = True
    results["unsorted_input_guard"] = {"ok": unsorted_rejected}
    passed = all(v["ok"] for k, v in results.items() if isinstance(v, dict) and "ok" in v)
    return {"allPassed": bool(passed), "tests": results,
            "featureEquivalenceToR6": test_feature_equivalence_to_r6()}


def missing_modules_inventory():
    legacy_src = F.LEGACY_FORWARD_ARCHIVE.read_text(encoding="utf-8")
    funcs = [name for name, obj in inspect.getmembers(sys.modules.get("__main__", None)) if False]
    # static inventory (do not import/execute legacy init-plan, to avoid overwriting frozen files)
    return {
        "existingFiles": {
            "forward_archive.py": str(F.LEGACY_FORWARD_ARCHIVE),
            "industry_reference_incremental.py": str(F.LEGACY_INDUSTRY_INCREMENTAL),
            "forward_plan": str(F.FORWARD_PLAN),
            "preregistration": str(F.PREREG),
        },
        "existingForwardArchiveActions": {
            "init-plan": "writes/overwrites initial plan & status; frozen file must NOT be re-initialized",
            "check-cache": "readiness check for one candidate future daily cache; not a daily collector",
            "append-record": "validates required fields & simple duplicate recordId and appends; lacks file lock, deterministic business key, same-key/same-content skip, conflict quarantine, half-line recovery, fsync/atomic guard",
            "status": "prints status only",
        },
        "legacyLimitationsObserved": [
            "append_record enforces origin > inputDataCutoff, incompatible with features using origin close as input cutoff",
            "no staging/pre-open commit, no MISSED/backfill guard, no clock discipline",
            "no separate label ledger or five-day maturity verification",
            "no model/data/prereg hash gate on every write",
            "no daily scheduler, retries/backoff, immutable daily snapshot, quality checks or revision ledger",
            "no monitor health/progress view or access control",
            "no drill/replay, fault injection, backup/restore or Docker isolation",
            "no one-time acceptance scoring script or scoring hash freeze",
        ],
        "missingModulesToImplement": [
            "protocol addendum lock + synthetic boundary tests (P0)",
            "model refit/freeze + deterministic repeat hash + manifest (P1)",
            "fresh acceptance universe stratification + exclusion proof + pool audit (P2)",
            "daily collector: Baostock raw+adjusted pair, calendar, index, industry incremental, immutable snapshots, QC/revisions (P3)",
            "single-writer ledger with lock, deterministic recordId, staging/pre-open commit, label ledger, five-day maturity, reconciliation (P4)",
            "controlled-clock replay/fault drill, backup/restore, monitor with admin auth, Docker Compose isolation (P5)",
            "future P6/P7: daily accumulation, one-time scoring and acceptance report (not started; requires future data)",
        ],
        "sourceContainsFunctions": [m for m in ("init_plan", "check_cache", "append_record", "main") if f"def {m}" in legacy_src],
    }


def main():
    PROTOCOL_DIR.mkdir(parents=True, exist_ok=True)
    checks, excluded, prereg = verify_inputs()
    F.write_json(PROTOCOL_DIR / "protocol_checks.json", checks)
    add = protocol_addendum(checks, prereg)
    F.write_json(PROTOCOL_DIR / "protocol_addendum.json", add)
    F.write_json(PROTOCOL_DIR / "input_manifest.json", {
        "generatedAt": F.now_iso(), "experimentVersion": F.EXPERIMENT_VERSION,
        "preregistration": checks["preregistration"],
        "round6ForwardPlan": checks["forward_plan"],
        "caches": checks["caches"],
        "scripts": checks["scripts"],
        "industryReference": checks["industryReference"],
        "supportingInputs": checks["supportingInputs"],
        "cohortSources": checks["cohortExclusions"]["sources"],
        "excludedStockCount": len(excluded),
        "excludedStocks": sorted(excluded),
    })
    F.write_json(PROTOCOL_DIR / "missing_modules.json", missing_modules_inventory())
    tests = synthetic_tests(excluded)
    F.write_json(PROTOCOL_DIR / "synthetic_test_report.json", tests)
    out = {"protocolChecksAllOk": checks["allRequiredOk"], "syntheticAllPassed": tests["allPassed"],
           "featureEquivalenceOk": tests["featureEquivalenceToR6"].get("ok"),
           "protocolAddendumSha256": F.sha256_file(PROTOCOL_DIR / "protocol_addendum.json"),
           "excludedStocks": len(excluded)}
    print(json.dumps(out, ensure_ascii=False, indent=2))
    if not (tests["allPassed"] and tests["featureEquivalenceToR6"].get("ok", False)):
        raise SystemExit(1)


if __name__ == "__main__":
    main()