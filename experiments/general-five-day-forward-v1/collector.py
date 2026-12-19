"""P3: Baostock daily collection, quality checks, immutable snapshots and replay snapshots."""
from __future__ import annotations

import csv
import io
import json
import os
import shutil
import subprocess
import sys
import time
from concurrent.futures import ThreadPoolExecutor, as_completed
from pathlib import Path

import numpy as np
import pandas as pd

import fwlib as F
import features as FEAT
import store as ST

CODE_ROOT = F.CODE_ROOT
WORKER = CODE_ROOT / "bs_worker.py"
UNIV_DIR = F.OUT / "universe"
BOOTSTRAP_AS_OF = "2026-12-18"
BOOTSTRAP_ID = "bootstrap-2026-12-19"
INDUSTRY_FETCH_START = "2026-11-01"
INDEX_SRC = F.INDEX_SRC
EXPECTED_ACCEPTANCE = 80
EXPECTED_INDUSTRY = 90


def _run_worker(args: list[str], timeout=240):
    cp = subprocess.run([sys.executable, str(WORKER), *args], capture_output=True, text=True,
                        cwd=str(CODE_ROOT), timeout=timeout)
    lines = (cp.stdout or "").strip().splitlines()
    if not lines:
        return {"ok": False, "error": f"no output rc={cp.returncode} stderr={cp.stderr[-300:]}"}
    try:
        return json.loads(lines[-1])
    except Exception:
        return {"ok": False, "error": f"bad worker output rc={cp.returncode} {lines[-1][:200]}"}


def fetch_stock_to_file(stock: str, start: str, end: str, out: Path, retries=3):
    out = Path(out)
    if out.exists() and out.stat().st_size > 100:
        try:
            d, _, _, _ = FEAT.parse_canonical_csv(out.read_bytes())
            if len(d) and str(d[-1]) <= end and str(d[0]) <= start:
                return {"ok": True, "stock": stock, "cached": True, "rows": int(len(d)),
                        "first": str(d[0]), "last": str(d[-1]), "sha256": F.sha256_file(out)}
        except Exception:
            pass
    last = None
    for attempt in range(retries):
        res = _run_worker(["stock", stock, start, end, str(out)])
        if res.get("ok"):
            res["cached"] = False
            return res
        last = res
        time.sleep(1.5 + attempt * 2.0)
    return last or {"ok": False, "stock": stock, "error": "unknown"}


def fetch_stocks_batch(stocks: list[str], start: str, end: str, out_dir: Path, timeout=900):
    """Fetch many stocks through ONE Baostock session (batch worker); per-stock result files survive timeout."""
    out_dir = Path(out_dir)
    out_dir.mkdir(parents=True, exist_ok=True)
    results_dir = out_dir / "_batch_results"
    results_dir.mkdir(parents=True, exist_ok=True)
    todo = []
    for stock in stocks:
        p = out_dir / f"{stock}.csv"
        ok = False
        if p.exists() and p.stat().st_size > 100:
            try:
                d, _, _, _ = FEAT.parse_canonical_csv(p.read_bytes())
                start_tol = (pd.Timestamp(start) + pd.Timedelta(days=10)).strftime("%Y-%m-%d")
                if len(d) and str(d[-1]) <= end and str(d[0]) <= start_tol:
                    ok = True
                    (results_dir / f"{stock}.json").write_text(json.dumps(
                        {"ok": True, "stock": stock, "cached": True, "rows": int(len(d)),
                         "first": str(d[0]), "last": str(d[-1]), "sha256": F.sha256_file(p)}, ensure_ascii=False), encoding="utf-8")
            except Exception:
                ok = False
        if not ok:
            todo.append(stock)
    timed_out = False
    worker_err = ""
    pending = list(todo)
    for round_i in range(2):
        if not pending:
            break
        lp = out_dir / f"_batch_list_{start}_{end}_{round_i}.txt"
        lp.write_text("\n".join(pending) + "\n", encoding="utf-8")
        timed_out = False
        try:
            cp = subprocess.run([sys.executable, str(WORKER), "batch", str(lp), start, end, str(out_dir)],
                                capture_output=True, text=True, cwd=str(CODE_ROOT), timeout=timeout)
            worker_err = (cp.stderr or "")[-300:]
        except subprocess.TimeoutExpired:
            timed_out = True
            worker_err = f"BATCH_TIMEOUT {timeout}s"
        failed_round = []
        for stock in pending:
            rp = results_dir / f"{stock}.json"
            if rp.exists():
                try:
                    res = json.loads(rp.read_text(encoding="utf-8"))
                    if res.get("ok"):
                        continue
                    failed_round.append(stock)
                except Exception:
                    failed_round.append(stock)
            else:
                failed_round.append(stock)
        # Retry only transient failures once; clear their stale failure marker first.
        if round_i == 0:
            for stock in failed_round:
                (results_dir / f"{stock}.json").unlink(missing_ok=True)
        pending = failed_round
    out = {}
    for stock in stocks:
        rp = results_dir / f"{stock}.json"
        if rp.exists():
            try:
                out[stock] = json.loads(rp.read_text(encoding="utf-8"))
                continue
            except Exception:
                pass
        p = out_dir / f"{stock}.csv"
        if p.exists():
            try:
                d, _, _, _ = FEAT.parse_canonical_csv(p.read_bytes())
                out[stock] = {"ok": bool(len(d)), "stock": stock, "rows": int(len(d)),
                              "first": str(d[0]) if len(d) else None, "last": str(d[-1]) if len(d) else None,
                              "sha256": F.sha256_file(p), "recoveredFromFile": True}
                continue
            except Exception:
                pass
        out[stock] = {"ok": False, "stock": stock,
                      "error": ("BATCH_TIMEOUT_RECOVERED_PARTIAL" if timed_out else "NO_RESULT_FROM_BATCH") + f" {worker_err if todo else ''}"}
    return out


def fetch_index_to_file(start: str, end: str, out: Path, retries=3):
    out = Path(out)
    if out.exists() and out.stat().st_size > 50:
        try:
            df = pd.read_csv(out, dtype={"date": str})
            if len(df) and str(df["date"].iloc[-1]) <= end:
                return {"ok": True, "cached": True, "rows": int(len(df)), "last": str(df["date"].iloc[-1])}
        except Exception:
            pass
    last = None
    for attempt in range(retries):
        res = _run_worker(["index", start, end, str(out)])
        if res.get("ok"):
            res["cached"] = False
            return res
        last = res
        time.sleep(1.5 + attempt * 2.0)
    return last or {"ok": False, "error": "unknown"}


def fetch_calendar_to_file(start: str, end: str, out: Path, retries=3):
    last = None
    for attempt in range(retries):
        res = _run_worker(["calendar", start, end, str(out)])
        if res.get("ok"):
            return res
        last = res
        time.sleep(1.5 + attempt * 2.0)
    return last or {"ok": False, "error": "unknown"}


def accepted_stocks():
    obj = F.read_json(UNIV_DIR / "accepted_stocks.json")
    if len(obj["stocks"]) != EXPECTED_ACCEPTANCE:
        raise RuntimeError(f"accepted pool must be {EXPECTED_ACCEPTANCE}")
    return obj["stocks"]


def industry_reference_stocks():
    c1 = F.read_json(F.COHORT_FILES[0])
    refs = [r for r in c1["stocks"] if r.get("role") == "training_stock"]
    if len(refs) != EXPECTED_INDUSTRY:
        raise RuntimeError(f"industry reference must be {EXPECTED_INDUSTRY}")
    return refs


def _copy_if_missing_or_same(src: Path, dst: Path):
    dst.parent.mkdir(parents=True, exist_ok=True)
    if dst.exists():
        if F.sha256_file(dst) != F.sha256_file(src):
            raise RuntimeError(f"IMMUTABLE_HISTORY_CONFLICT {dst}")
        return
    tmp = dst.with_suffix(".tmp")
    shutil.copyfile(src, tmp)
    os.replace(tmp, dst)


def refresh_calendar(store: ST.ForwardStore, start="2025-01-01", end="2027-12-31", tag=None):
    tag = tag or F.today_str().replace("-", "")
    tmp = store.calendar_dir / f".calendar_{tag}.json"
    res = fetch_calendar_to_file(start, end, tmp)
    if not res.get("ok"):
        raise RuntimeError(f"CALENDAR_FETCH_FAILED {res}")
    entries = json.loads(tmp.read_text(encoding="utf-8"))
    dates = [r["date"] for r in entries]
    if dates != sorted(set(dates)):
        raise RuntimeError("CALENDAR_SORT_OR_DUPLICATE_FAILURE")
    out = store.calendar_dir / f"calendar_{tag}.json"
    if out.exists() and F.sha256_file(out) != F.sha256_file(tmp):
        out = store.calendar_dir / f"calendar_{tag}_{F.sha256_file(tmp)[:8]}.json"
    if not out.exists():
        os.replace(tmp, out)
    else:
        tmp.unlink(missing_ok=True)
    ptr = {"file": out.name, "sha256": F.sha256_file(out), "fetchedAt": F.now_iso(),
           "firstDate": dates[0], "lastDate": dates[-1], "openDays": sum(1 for r in entries if r.get("open"))}
    F.write_json(store.calendar_latest, ptr)
    return ptr


def seed_industry_base(store: ST.ForwardStore):
    base_dir = store.industry_dir / "base_r5"
    if not (base_dir / "manifest.json").exists():
        base_dir.mkdir(parents=True, exist_ok=True)
        src_manifest = F.R5_IND_DIR / "manifest.json"
        man = F.read_json(src_manifest)
        for item in man["groups"]:
            shutil.copyfile(F.R5_IND_DIR / item["file"], base_dir / item["file"])
        F.write_json(base_dir / "manifest.json", {
            "schemaVersion": 1, "generatedAt": F.now_iso(), "source": str(F.R5_IND_DIR),
            "description": "Copied round-5 extended industry reference through 2026-12-17 (immutable base)",
            "groups": man["groups"], "lastDate": "2026-12-17", "asOf": "2026-12-17",
        })
    man_sha = F.sha256_file(base_dir / "manifest.json")
    if not store.industry_latest.exists():
        F.write_json(store.industry_latest, {"activeDir": "base_r5", "version": "base_r5", "lastDate": "2026-12-17",
                                             "manifestPath": str(base_dir / "manifest.json"),
                                             "manifestSha256": man_sha, "updatedAt": F.now_iso()})


def update_index_history(store: ST.ForwardStore, as_of: str, *, fetched_csv: Path):
    src = pd.read_csv(INDEX_SRC, dtype={"date": str})
    src["date"] = src["date"].astype(str)
    src["close"] = src["close"].astype(float)
    if not store.index_csv.exists():
        src.to_csv(store.index_csv, index=False)
    cur = pd.read_csv(store.index_csv, dtype={"date": str})
    cur["date"] = cur["date"].astype(str); cur["close"] = cur["close"].astype(float)
    f = pd.read_csv(fetched_csv, dtype={"date": str})
    f["date"] = f["date"].astype(str); f["close"] = f["close"].astype(float)
    f = f[f["date"] <= as_of].sort_values("date").drop_duplicates("date", keep="last")
    common = cur.set_index("date").index.intersection(f.set_index("date").index)
    if len(common):
        diff = (cur.set_index("date").loc[common, "close"] - f.set_index("date").loc[common, "close"]).abs()
        maxdiff = float(diff.max())
        if maxdiff > 1e-6:
            raise RuntimeError(f"INDEX_OVERLAP_MISMATCH maxdiff={maxdiff}")
    merged = pd.concat([cur, f], ignore_index=True).drop_duplicates("date", keep="last").sort_values("date")
    merged = merged[merged["date"] <= as_of]
    # verify calendar open days from 2025-01-01 through as_of are present in index (if calendar covers)
    if store.calendar_latest.exists():
        cal_open = [d for d in store.trading_days() if d <= as_of and d >= "2025-01-01"]
        missing = [d for d in cal_open if d not in set(merged["date"])]
        if missing:
            raise RuntimeError(f"INDEX_MISSING_CALENDAR_DATES {missing[-5:]}")
    F.write_text(store.index_csv, merged.to_csv(index=False).replace("\r\n", "\n"))
    return {"rows": int(len(merged)), "last": str(merged["date"].iloc[-1]),
            "overlapRows": int(len(common)), "overlapMaxAbsDiff": maxdiff if len(common) else None}


def _canonical_rows_by_date(text):
    reader = csv.DictReader(io.StringIO(text))
    return {r["date"]: r for r in reader}


def assess_quality(store: ST.ForwardStore, as_of: str, *, acceptance_stocks_list, open_days, collection_info):
    """Quality checks on store histories after merge; returns dict, does not modify histories."""
    quality = {
        "asOf": as_of, "checkedAt": F.now_iso(), "stockCount": len(acceptance_stocks_list),
        "stocks": {}, "factorAnomalies": [], "quarantinedStocks": [],
        "missingOriginStocks": [], "invalidOrSuspendedStocks": [], "calendarAlignmentFailures": [],
        "maxDateLeakCheck": True, "warnings": [],
    }
    expected_120 = [d for d in open_days if d <= as_of][-120:]
    for meta in acceptance_stocks_list:
        stock = meta["stock"]
        p = store.history_acc / f"{stock}.csv"
        if not p.exists():
            quality["stocks"][stock] = {"status": "MISSING_FILE"}
            continue
        raw = p.read_bytes()
        try:
            dates, base, _targets, valid = FEAT.parse_canonical_csv(raw)
        except Exception as exc:
            quality["stocks"][stock] = {"status": "PARSE_ERROR", "error": type(exc).__name__}
            continue
        dates_l = [str(x) for x in dates.tolist()]
        if dates_l and dates_l[-1] > as_of:
            quality["maxDateLeakCheck"] = False
            raise RuntimeError(f"FUTURE_DATE_IN_HISTORY {stock} {dates_l[-1]} > {as_of}")
        # factor anomaly scan on all loaded rows (2025+), record latest decreases; quarantine if in recent 250 rows
        rows = list(csv.DictReader(io.StringIO(raw.decode("utf-8"))))
        last_f = None
        anomalies = []
        for i, row in enumerate(rows):
            try:
                f = float(row["factor"]) if row["factor"] not in ("", "nan") else None
            except Exception:
                f = None
            if f is not None and f > 0:
                if last_f is not None and f < last_f * (1.0 - 1e-4):
                    anomalies.append({"stock": stock, "date": row["date"], "prevFactor": last_f, "factor": f,
                                      "rowIndex": i, "rawClose": row["close"], "tradestatus": row["tradestatus"]})
                last_f = f
        recent_anoms = [a for a in anomalies if a["rowIndex"] >= len(rows) - 250]
        for a in anomalies:
            a["withinLast250Rows"] = a["rowIndex"] >= len(rows) - 250
        quality["factorAnomalies"].extend(anomalies)
        quarantined = bool(recent_anoms)
        if quarantined:
            quality["quarantinedStocks"].append(stock)
        last_date = dates_l[-1] if dates_l else None
        origin_present = last_date == as_of
        if not origin_present:
            quality["missingOriginStocks"].append(stock)
        aligned = False
        valid120 = False
        if origin_present and len(expected_120) == 120 and len(dates_l) >= 120:
            # require last 120 stock dates exactly equal last 120 market open dates and all valid
            stock_tail = dates_l[-120:]
            aligned = stock_tail == expected_120
            valid120 = aligned and bool(valid[-120:].all())
            if aligned and not valid120:
                quality["invalidOrSuspendedStocks"].append(stock)
            if not aligned:
                quality["calendarAlignmentFailures"].append(stock)
        elif origin_present:
            quality["invalidOrSuspendedStocks"].append(stock)
        quality["stocks"][stock] = {
            "status": "OK" if origin_present else "MISSING_ORIGIN",
            "rows": int(len(dates_l)), "firstDate": dates_l[0] if dates_l else None, "lastDate": last_date,
            "originPresent": bool(origin_present), "validLast120": bool(valid120),
            "calendarAlignedLast120": bool(aligned), "factorAnomalyCount": len(anomalies),
            "quarantined": quarantined,
        }
    # index/calendar check
    idx = pd.read_csv(store.index_csv, dtype={"date": str})
    quality["indexLastDate"] = str(idx["date"].iloc[-1])
    quality["indexCoversAsOf"] = bool(str(idx["date"].iloc[-1]) == as_of)
    ind_mp = store.industry_manifest_path()
    ind_man = F.read_json(ind_mp)
    ind_last = min(max(pd.read_csv(ind_mp.parent / item["file"], dtype={"date": str})["date"].astype(str)) for item in ind_man["groups"])
    quality["industryLastDate"] = str(ind_last)
    quality["industryCoversAsOf"] = bool(str(ind_last) >= as_of)
    quality["summary"] = {
        "originPresentCount": sum(1 for v in quality["stocks"].values() if v.get("originPresent")),
        "validLast120Count": sum(1 for v in quality["stocks"].values() if v.get("validLast120")),
        "missingOriginCount": len(quality["missingOriginStocks"]),
        "calendarAlignmentFailureCount": len(quality["calendarAlignmentFailures"]),
        "invalidOrSuspendedCount": len(quality["invalidOrSuspendedStocks"]),
        "factorAnomalyCount": len(quality["factorAnomalies"]),
        "quarantinedCount": len(quality["quarantinedStocks"]),
    }
    return quality


def bootstrap_production(store: ST.ForwardStore | None = None):
    store = store or ST.ForwardStore(F.OUT)
    t0 = time.time()
    acc = accepted_stocks()
    refs = industry_reference_stocks()
    # 1) copy final 80 canonical histories (frame data already fetched through 2026-12-18)
    for meta in acc:
        src = UNIV_DIR / meta["source_file"]
        if not src.exists():
            raise RuntimeError(f"frame source missing {src}")
        if F.sha256_file(src) != meta["source_sha256"]:
            raise RuntimeError(f"frame source hash mismatch {meta['stock']}")
        _copy_if_missing_or_same(src, store.history_acc / f"{meta['stock']}.csv")
    # 2) calendar
    cal_ptr = refresh_calendar(store)
    open_days = store.trading_days()
    if BOOTSTRAP_AS_OF not in open_days:
        raise RuntimeError("bootstrap asOf not in calendar open days")
    # 3) fetch industry reference stocks 2026-11-01..2026-12-18
    ind_cache = store.fetch_cache / "bootstrap" / "industry"
    ind_map = fetch_stocks_batch([r["stock"] for r in refs], INDUSTRY_FETCH_START, BOOTSTRAP_AS_OF, ind_cache, timeout=600)
    logs = list(ind_map.values())
    failed = [x for x in logs if not x.get("ok")]
    if failed:
        raise RuntimeError(f"INDUSTRY_BOOTSTRAP_FETCH_FAILED {len(failed)} sample={failed[:3]}")
    for r in refs:
        _copy_if_missing_or_same(ind_cache / f"{r['stock']}.csv", store.history_ind / f"{r['stock']}.csv")
    # 4) industry base + update to 2026-12-18
    seed_industry_base(store)
    ind_update = ST.build_industry_version_from_histories(store, BOOTSTRAP_AS_OF, industry_ref=refs, observed_at=F.now_iso())
    # 5) index seed + update
    idx_fetch = store.fetch_cache / "bootstrap" / "index_SH000300.csv"
    idx_res = fetch_index_to_file("2026-12-01", BOOTSTRAP_AS_OF, idx_fetch)
    if not idx_res.get("ok"):
        raise RuntimeError(f"INDEX_BOOTSTRAP_FETCH_FAILED {idx_res}")
    idx_update = update_index_history(store, BOOTSTRAP_AS_OF, fetched_csv=idx_fetch)
    collection = {
        "collectionId": BOOTSTRAP_ID, "mode": "bootstrap", "asOf": BOOTSTRAP_AS_OF, "collectedAt": F.now_iso(),
        "note": "bootstrap data through 2026-12-18; no predictions are produced for 2026-12-18",
        "calendar": cal_ptr, "industryFetch": {"failed": 0, "stocks": len(refs)}, "industryUpdate": ind_update,
        "indexUpdate": idx_update,
    }
    quality = assess_quality(store, BOOTSTRAP_AS_OF, acceptance_stocks_list=acc,
                             open_days=open_days, collection_info=collection)
    man = ST.write_snapshot(store, BOOTSTRAP_ID, as_of=BOOTSTRAP_AS_OF, mode="bootstrap",
                            collection=collection, quality=quality)
    report = {"status": "BOOTSTRAP_OK", "snapshotId": BOOTSTRAP_ID, "snapshotHash": man["snapshotHash"],
              "qualitySummary": quality["summary"], "industryUpdate": ind_update,
              "indexUpdate": idx_update, "calendar": cal_ptr, "elapsedSec": round(time.time() - t0, 2)}
    F.write_json(store.audit / "bootstrap_report.json", report)
    return report


def collect_official_day(store: ST.ForwardStore, as_of: str):
    """Fetch/append data through as_of, run QC, write immutable snapshot (no predictions)."""
    t0 = time.time()
    existing_dir = store.snapshot_dir(as_of)
    if existing_dir.exists():
        man = store.load_snapshot_manifest(as_of)
        return {"status": "SNAPSHOT_EXISTS_IDEMPOTENT", "snapshotId": as_of, "dataAsOf": as_of,
                "snapshotHash": man["snapshotHash"], "elapsedSec": 0.0}
    if not store.calendar_latest.exists():
        refresh_calendar(store)
    open_days = store.trading_days()
    if as_of not in open_days:
        status = {"status": "SKIPPED_NON_TRADING_DAY", "asOf": as_of, "at": F.now_iso()}
        F.write_json(store.audit / "collect_status.json", status)
        return status
    acc = accepted_stocks()
    refs = industry_reference_stocks()
    observed_at = F.now_iso()
    fetch_root = store.fetch_cache / as_of
    acc_cache = fetch_root / "acceptance"
    ind_cache = fetch_root / "industry"
    acc_logs, ind_logs = [], []
    # choose overlap start: 25 calendar days before last history date (or bootstrap start)
    first_acc = acc[0]["stock"]
    last_acc = str(FEAT.parse_canonical_csv((store.history_acc / f"{first_acc}.csv").read_bytes())[0][-1])
    acc_start = (pd.Timestamp(last_acc) - pd.Timedelta(days=25)).strftime("%Y-%m-%d")
    first_ind = refs[0]["stock"]
    last_ind = str(FEAT.parse_canonical_csv((store.history_ind / f"{first_ind}.csv").read_bytes())[0][-1])
    ind_start = max(INDUSTRY_FETCH_START, (pd.Timestamp(last_ind) - pd.Timedelta(days=25)).strftime("%Y-%m-%d"))
    acc_map = fetch_stocks_batch([meta["stock"] for meta in acc], acc_start, as_of, acc_cache, timeout=600)
    ind_map = fetch_stocks_batch([r["stock"] for r in refs], ind_start, as_of, ind_cache, timeout=600)
    acc_logs = list(acc_map.values())
    ind_logs = list(ind_map.values())
    acc_fail = [x for x in acc_logs if not x.get("ok")]
    ind_fail = [x for x in ind_logs if not x.get("ok")]
    collection = {
        "collectionId": as_of, "mode": "official", "asOf": as_of, "collectedAt": observed_at,
        "acceptanceFetch": {"requested": len(acc), "failed": len(acc_fail), "failures": acc_fail[:20],
                            "rowsFetched": sum(int(x.get("rows", 0)) for x in acc_logs if x.get("ok"))},
        "industryFetch": {"requested": len(refs), "failed": len(ind_fail), "failures": ind_fail[:20]},
    }
    if len(ind_fail) > 5:
        raise RuntimeError(f"INDUSTRY_FETCH_INSUFFICIENT failed={len(ind_fail)}")
    if len(acc_fail) > 5:
        status = {"status": "ACCEPTANCE_FETCH_FAILED_RETRYABLE", "asOf": as_of,
                  "failed": len(acc_fail), "total": len(acc), "at": F.now_iso(),
                  "note": "no snapshot or prediction written; retry next tick, never substitute stale prices"}
        F.write_json(store.audit / "collect_status.json", status)
        raise RuntimeError(f"ACCEPTANCE_FETCH_FAILED_RETRYABLE failed={len(acc_fail)}/{len(acc)}")
    # merge acceptance (only successful fetches; failures keep old history so origin missing -> skipped)
    acc_revisions = 0
    for meta in acc:
        stock = meta["stock"]
        fp = acc_cache / f"{stock}.csv"
        if not fp.exists():
            continue
        old_path = store.history_acc / f"{stock}.csv"
        old_text = old_path.read_text(encoding="utf-8")
        merged, info = ST.merge_canonical_history(old_text, fp.read_text(encoding="utf-8"), stock=stock,
                                                   observed_at=observed_at, revisions_path=store.revisions)
        if merged != old_text:
            F.write_text(old_path, merged)
        acc_revisions += info["revisionCount"]
    # merge industry histories
    ind_revisions = 0
    for r in refs:
        stock = r["stock"]; fp = ind_cache / f"{stock}.csv"
        if not fp.exists():
            continue
        old_path = store.history_ind / f"{stock}.csv"
        old_text = old_path.read_text(encoding="utf-8")
        merged, info = ST.merge_canonical_history(old_text, fp.read_text(encoding="utf-8"), stock=stock,
                                                   observed_at=observed_at, revisions_path=store.revisions)
        if merged != old_text:
            F.write_text(old_path, merged)
        ind_revisions += info["revisionCount"]
    collection["acceptanceRevisions"] = acc_revisions
    collection["industryRevisions"] = ind_revisions
    # industry frames
    try:
        ind_update = ST.build_industry_version_from_histories(store, as_of, industry_ref=refs, observed_at=observed_at)
    except Exception as exc:
        collection["industryUpdateError"] = str(exc)
        F.write_json(store.audit / "collect_status.json", {"status": "INDUSTRY_UPDATE_FAILED", "asOf": as_of,
                                                           "error": str(exc), "at": F.now_iso()})
        raise
    collection["industryUpdate"] = ind_update
    # index fetch + update
    idx_path = fetch_root / "index_SH000300.csv"
    idx_res = fetch_index_to_file((pd.Timestamp(last_acc) - pd.Timedelta(days=25)).strftime("%Y-%m-%d"), as_of, idx_path)
    if not idx_res.get("ok"):
        collection["indexFetchError"] = idx_res
        F.write_json(store.audit / "collect_status.json", {"status": "INDEX_FETCH_FAILED", "asOf": as_of,
                                                           "error": idx_res, "at": F.now_iso()})
        raise RuntimeError(f"INDEX_FETCH_FAILED {idx_res}")
    try:
        idx_update = update_index_history(store, as_of, fetched_csv=idx_path)
    except Exception as exc:
        F.write_json(store.audit / "collect_status.json", {"status": "INDEX_UPDATE_FAILED", "asOf": as_of,
                                                           "error": str(exc), "at": F.now_iso()})
        raise
    collection["indexUpdate"] = idx_update
    quality = assess_quality(store, as_of, acceptance_stocks_list=acc, open_days=open_days, collection_info=collection)
    if not quality["indexCoversAsOf"]:
        raise RuntimeError("INDEX_NOT_READY_FOR_ASOF")
    if not quality["industryCoversAsOf"]:
        raise RuntimeError("INDUSTRY_NOT_READY_FOR_ASOF")
    man = ST.write_snapshot(store, as_of, as_of=as_of, mode="official", collection=collection, quality=quality)
    status = {"status": "COLLECTED", "snapshotId": as_of, "dataAsOf": as_of,
              "snapshotHash": man["snapshotHash"], "qualitySummary": quality["summary"],
              "acceptanceFetchFailed": len(acc_fail), "industryFetchFailed": len(ind_fail),
              "collectedAt": F.now_iso(), "elapsedSec": round(time.time() - t0, 2)}
    F.write_json(store.audit / "collect_status.json", status)
    return status


def create_replay_snapshot(drill_store: ST.ForwardStore, source_store: ST.ForwardStore, as_of: str):
    """Create an isolated replay snapshot from production read-only histories, slicing all data <= as_of."""
    if drill_store.snapshot_dir(as_of).exists():
        return drill_store.load_snapshot_manifest(as_of)
    # calendar copy from source (schedule includes future but no market values; prediction only uses <=origin)
    cal_src = source_store.calendar_file()
    dst_cal = drill_store.calendar_dir / f"calendar_replay_{as_of}.json"
    shutil.copyfile(cal_src, dst_cal)
    F.write_json(drill_store.calendar_latest, {"file": dst_cal.name, "sha256": F.sha256_file(dst_cal),
                                               "fetchedAt": F.now_iso(), "firstDate": "2025-01-01",
                                               "lastDate": "2027-12-31"})
    open_days = drill_store.trading_days()
    if as_of not in open_days:
        return {"status": "SKIPPED_NON_TRADING_DAY", "asOf": as_of}
    acc = accepted_stocks()
    for meta in acc:
        stock = meta["stock"]
        src = source_store.history_acc / f"{stock}.csv"
        text = src.read_text(encoding="utf-8")
        reader = csv.DictReader(io.StringIO(text))
        rows = [r for r in reader if r["date"] <= as_of]
        out = io.StringIO(newline="")
        w = csv.DictWriter(out, fieldnames=["date", "open", "high", "low", "close", "volume", "amount", "factor", "tradestatus"], lineterminator="\n")
        w.writeheader(); w.writerows(rows)
        F.write_text(drill_store.history_acc / f"{stock}.csv", out.getvalue())
    # slice industry frames from source latest to <= as_of, create version dir
    src_ind_mp = source_store.industry_manifest_path()
    src_ind_man = F.read_json(src_ind_mp)
    ver_dir = drill_store.industry_dir / as_of
    ver_dir.mkdir(parents=True, exist_ok=True)
    groups = []
    for item in src_ind_man["groups"]:
        df = pd.read_csv(src_ind_mp.parent / item["file"], dtype={"date": str})
        df = df[df["date"] <= as_of].reset_index(drop=True)
        fname = item["file"]
        df.to_csv(ver_dir / fname, index=False)
        groups.append({"name": item["name"], "file": fname})
    F.write_json(ver_dir / "manifest.json", {"schemaVersion": 1, "generatedAt": F.now_iso(), "asOf": as_of,
                                             "groups": groups, "source": "replay_slice"})
    F.write_json(drill_store.industry_latest, {"activeDir": as_of, "version": as_of, "lastDate": as_of,
                                               "manifestSha256": F.sha256_file(ver_dir / "manifest.json"),
                                               "updatedAt": F.now_iso()})
    # slice index
    idx = pd.read_csv(source_store.index_csv, dtype={"date": str})
    idx = idx[idx["date"] <= as_of].reset_index(drop=True)
    F.write_text(drill_store.index_csv, idx.to_csv(index=False).replace("\r\n", "\n"))
    collection = {"collectionId": f"replay-{as_of}", "mode": "replay_isolated", "asOf": as_of,
                  "collectedAt": F.now_iso(), "note": "controlled-clock historical replay; isolated from official ledger"}
    quality = assess_quality(drill_store, as_of, acceptance_stocks_list=acc, open_days=open_days, collection_info=collection)
    if not quality["indexCoversAsOf"]:
        # index archive may lack some holiday? for replay choose dates covered; fail explicitly
        raise RuntimeError(f"REPLAY_INDEX_NOT_COVERING {as_of} last={quality['indexLastDate']}")
    man = ST.write_snapshot(drill_store, as_of, as_of=as_of, mode="replay_isolated",
                            collection=collection, quality=quality)
    return man