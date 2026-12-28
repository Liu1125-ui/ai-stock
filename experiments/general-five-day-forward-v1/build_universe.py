"""P2: freeze a brand-new 80-stock acceptance universe from the visible SH/SZ A-share directory."""
from __future__ import annotations

import collections
import csv
import hashlib
import json
import math
import os
import subprocess
import sys
import time
from concurrent.futures import ThreadPoolExecutor, as_completed
from pathlib import Path

import numpy as np

import fwlib as F
import features as FEAT

SALT = "general-five-day-forward-v1-universe-2026-12-19"
AS_OF = "2026-12-18"
FREEZE_DATE = "2026-12-19"
IPO_MAX = "2023-12-31"
FRAME_TARGET = 420
FINAL_N = 80
FETCH_START = "2026-06-01"
FINAL_FETCH_START = "2025-01-01"
UNIV_DIR = F.OUT / "universe"
FRAME_DIR = UNIV_DIR / "frame_data"
FINAL_DIR = UNIV_DIR / "final_data"
RAW_DIR = UNIV_DIR / "raw"
WORKER = F.CODE_ROOT / "bs_worker.py"
A_SHARE_RE = __import__("re").compile(r"^(SH60\d{4}|SH68\d{4}|SZ00\d{4}|SZ30\d{4})$")


def sha(text: str) -> str:
    return hashlib.sha256(text.encode("utf-8")).hexdigest()


def collect_excluded():
    excluded = {}
    sources = {}
    for p in F.COHORT_FILES:
        obj = F.read_json(p)
        stocks = obj.get("stocks", obj)
        sources[str(p)] = {"sha256": F.sha256_file(p), "count": len(stocks), "asOf": obj.get("asOf")}
        for r in stocks:
            s = r["stock"] if isinstance(r, dict) else str(r)
            excluded.setdefault(s, []).append({"file": p.name, "role": r.get("role") if isinstance(r, dict) else None})
    if len(excluded) != 420:
        raise RuntimeError(f"expected 420 prior unique stocks, got {len(excluded)}")
    return excluded, sources


def _bs_login():
    import baostock as bs
    lg = bs.login()
    if lg.error_code != "0":
        raise RuntimeError(f"baostock login failed {lg.error_code} {lg.error_msg}")
    return bs


def fetch_reference_lists():
    RAW_DIR.mkdir(parents=True, exist_ok=True)
    basic_path = RAW_DIR / "stock_basic_20261219.json"
    ind_path = RAW_DIR / "stock_industry_20261219.json"
    if basic_path.exists() and ind_path.exists():
        b = F.read_json(basic_path)
        i = F.read_json(ind_path)
        if b.get("rows") and i.get("rows"):
            return b["rows"], i["rows"]
    import baostock as bs

    def query_all(kind, max_retries=3):
        last = None
        for attempt in range(max_retries):
            lg = bs.login()
            if lg.error_code != "0":
                last = f"login {lg.error_code} {lg.error_msg}"; time.sleep(3); continue
            try:
                rs = bs.query_stock_basic() if kind == "basic" else bs.query_stock_industry()
                fields = list(rs.fields or [])
                rows = []
                while rs.next():
                    rows.append(dict(zip(fields, rs.get_row_data())))
                err = str(rs.error_code)
                if err == "0" and rows and fields:
                    return fields, rows
                last = f"{kind} err={err} msg={rs.error_msg} rows={len(rows)} fields={fields}"
            except Exception as exc:
                last = f"{kind} exception {type(exc).__name__}: {exc}"
            finally:
                try:
                    bs.logout()
                except Exception:
                    pass
            time.sleep(3 + attempt * 2)
        raise RuntimeError(f"baostock reference fetch failed: {last}")

    basic_fields, basic = query_all("basic")
    ind_fields, ind_rows = query_all("industry")
    F.write_json(RAW_DIR / "stock_basic_20261219.json", {"fetchedAt": F.now_iso(), "fields": basic_fields, "rows": basic})
    F.write_json(RAW_DIR / "stock_industry_20261219.json", {"fetchedAt": F.now_iso(), "fields": ind_fields, "rows": ind_rows})
    return basic, ind_rows


def code_to_stock(code: str) -> str:
    return code.replace(".", "").upper()


def fetch_batch(stocks: list[str], start: str, end: str, out_dir: Path, n_workers=5):
    """Fetch many stocks with one login per worker process; reuse valid cached files."""
    out_dir.mkdir(parents=True, exist_ok=True)
    cached, todo = [], []
    for s in stocks:
        p = out_dir / f"{s}.csv"
        ok = False
        if p.exists() and p.stat().st_size > 100:
            try:
                dates, _, _, valid = FEAT.parse_canonical_csv(p.read_bytes())
                if len(dates) and str(dates[-1]) <= end and str(dates[0]) <= start and int(valid[-min(len(valid), 130):].sum()) >= 100:
                    ok = True
                    cached.append({"ok": True, "stock": s, "cached": True, "rows": int(len(dates)),
                                   "first": str(dates[0]), "last": str(dates[-1]), "sha256": F.sha256_file(p)})
            except Exception:
                ok = False
        if not ok:
            todo.append(s)
    logs = list(cached)
    if todo:
        chunks = [todo[i::n_workers] for i in range(n_workers)]
        work = UNIV_DIR / "batch_lists"
        work.mkdir(parents=True, exist_ok=True)
        stamp = f"{start}_{end}_{os.getpid()}"
        procs = []
        for i, chunk in enumerate(chunks):
            if not chunk:
                continue
            lp = work / f"{stamp}_{i}.txt"
            lp.write_text("\n".join(chunk) + "\n", encoding="utf-8")
            procs.append((subprocess.Popen([sys.executable, str(WORKER), "batch", str(lp), start, end, str(out_dir)],
                                           stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True,
                                           cwd=str(F.CODE_ROOT)), chunk))
        for proc, chunk in procs:
            try:
                out, err = proc.communicate(timeout=900)
            except subprocess.TimeoutExpired:
                proc.kill()
                out, err = proc.communicate()
            parsed = None
            for line in reversed((out or "").strip().splitlines()):
                try:
                    parsed = json.loads(line); break
                except Exception:
                    continue
            if parsed and isinstance(parsed.get("results"), list):
                logs.extend(parsed["results"])
            else:
                for s in chunk:
                    logs.append({"ok": False, "stock": s, "error": f"batch worker failed rc={proc.returncode} {err[-200:]}"})
    return logs


def fetch_one(stock: str, start: str, end: str, out_dir: Path):
    out = out_dir / f"{stock}.csv"
    if out.exists() and out.stat().st_size > 200:
        try:
            dates, _, _, valid = FEAT.parse_canonical_csv(out.read_bytes())
            if len(dates) > 0 and str(dates[-1]) <= end:
                return {"ok": True, "stock": stock, "cached": True, "rows": int(len(dates)),
                        "last": str(dates[-1]), "sha256": F.sha256_file(out)}
        except Exception:
            pass
    last = None
    for attempt in range(3):
        cp = subprocess.run([sys.executable, str(WORKER), "stock", stock, start, end, str(out)],
                            capture_output=True, text=True, cwd=str(F.CODE_ROOT), timeout=240)
        line = (cp.stdout or "").strip().splitlines()
        if line:
            try:
                obj = json.loads(line[-1])
                if obj.get("ok"):
                    obj["cached"] = False
                    return obj
                last = obj
            except Exception:
                last = {"ok": False, "returncode": cp.returncode, "stdout": cp.stdout[-300:], "stderr": cp.stderr[-300:]}
        else:
            last = {"ok": False, "returncode": cp.returncode, "stderr": cp.stderr[-300:]}
        time.sleep(2.0 + attempt * 2.0)
    return last or {"ok": False, "stock": stock, "error": "unknown"}


def stratified_alloc(counts: dict, total: int):
    sum_counts = sum(counts.values())
    raw = {k: total * v / sum_counts for k, v in counts.items()}
    alloc = {k: int(math.floor(raw[k])) for k in counts}
    rest = total - sum(alloc.values())
    for k in sorted(counts, key=lambda k: (-(raw[k] - alloc[k]), k))[:rest]:
        alloc[k] += 1
    return alloc


def main():
    t0 = time.time()
    UNIV_DIR.mkdir(parents=True, exist_ok=True)
    FRAME_DIR.mkdir(parents=True, exist_ok=True)
    excluded, cohort_sources = collect_excluded()
    basic, ind_rows = fetch_reference_lists()
    # basic map & name identity check
    basic_by_stock = {}
    for r in basic:
        s = code_to_stock(r["code"])
        basic_by_stock[s] = r
    ind_by_stock = {}
    for r in ind_rows:
        s = code_to_stock(r["code"])
        # keep latest updateDate if duplicates
        if s not in ind_by_stock or str(r.get("updateDate", "")) >= str(ind_by_stock[s].get("updateDate", "")):
            ind_by_stock[s] = r
    # industry reference 90 training stocks (round1 role=training_stock)
    c1 = F.read_json(F.COHORT_FILES[0])
    industry_ref_stocks = [r for r in c1["stocks"] if r.get("role") == "training_stock"]
    industry_ref_codes = {r["stock"] for r in industry_ref_stocks}
    if len(industry_ref_codes) != 90:
        raise RuntimeError(f"expected 90 industry reference stocks, got {len(industry_ref_codes)}")
    if not industry_ref_codes.issubset(set(excluded)):
        raise RuntimeError("industry reference set not subset of excluded hull")
    # verify no active candidate overlaps excluded/refs
    eligible = []
    rejection_counts = collections.Counter()
    for s, r in basic_by_stock.items():
        if s in excluded:
            continue
        if r.get("type") != "1":
            rejection_counts["not_stock_type"] += 1; continue
        if r.get("status") != "1":
            rejection_counts["not_listed_status"] += 1; continue
        if not A_SHARE_RE.match(s):
            rejection_counts["not_sh_sz_a_share_code"] += 1; continue
        ipo = r.get("ipoDate") or ""
        if ipo in ("", "NULL") or ipo > IPO_MAX:
            rejection_counts["ipo_after_cutoff_or_missing"] += 1; continue
        ir = ind_by_stock.get(s)
        if not ir or not str(ir.get("industry", "")).strip():
            rejection_counts["missing_industry"] += 1; continue
        raw_ind = str(ir.get("industry", "")).strip()
        code = raw_ind[:3].strip()
        name_ind = raw_ind[3:].strip() if len(raw_ind) > 3 else ""
        if code in ("", "NULL"):
            rejection_counts["missing_industry"] += 1; continue
        eligible.append({
            "stock": s, "name": r.get("code_name", ""), "market": s[:2],
            "ipo_date": ipo, "industry_code": code, "industry_name": name_ind,
            "industry_group": F.industry_group(code, name_ind),
            "age_bucket": F.age_bucket(ipo),
        })
    eligible.sort(key=lambda x: x["stock"])
    dir_counts = collections.Counter((x["market"], x["industry_group"]) for x in eligible)
    alloc_dir = stratified_alloc(dir_counts, FRAME_TARGET)
    # frame sample per market x group by deterministic hash
    frame = []
    for cell, quota in sorted(alloc_dir.items()):
        pool = [x for x in eligible if (x["market"], x["industry_group"]) == cell]
        pool.sort(key=lambda x: sha(f"{SALT}:frame:{x['stock']}"))
        frame.extend(pool[:quota])
    frame.sort(key=lambda x: x["stock"])
    # fetch canonical data for frame in batched workers (one login per worker)
    # Single Baostock session in one batch worker: concurrent sessions are throttled/stall by the vendor.
    frame_logs = fetch_batch([x["stock"] for x in frame], FETCH_START, AS_OF, FRAME_DIR, n_workers=1)
    log_by_stock = {r.get("stock"): r for r in frame_logs}
    # evaluate availability and visible liquidity/volatility on frame
    avail = []
    unavailable = []
    for x in frame:
        p = FRAME_DIR / f"{x['stock']}.csv"
        if not p.exists():
            unavailable.append({"stock": x["stock"], "reason": "FETCH_FAILED", "detail": log_by_stock.get(x["stock"])})
            continue
        try:
            dates, base, _targets, valid = FEAT.parse_canonical_csv(p.read_bytes())
        except Exception as exc:
            unavailable.append({"stock": x["stock"], "reason": "PARSE_FAILED", "detail": type(exc).__name__})
            continue
        if len(dates) < 125 or not str(dates[-1]) >= "2026-12-01":
            unavailable.append({"stock": x["stock"], "reason": "INSUFFICIENT_OR_STALE_HISTORY",
                                "rows": int(len(dates)), "last": str(dates[-1]) if len(dates) else None})
            continue
        last_n = min(len(dates), 130)
        if int(valid[-last_n:].sum()) < 120:
            unavailable.append({"stock": x["stock"], "reason": "INSUFFICIENT_VALID_ROWS_IN_RECENT_130",
                                "valid": int(valid[-last_n:].sum()), "rows": int(last_n)})
            continue
        # visible liquidity: mean raw amount of valid rows in last 120 rows; visible volatility: log adj close returns
        with p.open("r", encoding="utf-8", newline="") as fh:
            rows = list(csv.DictReader(fh))
        rows = rows[-120:]
        amts = []
        closes = []
        for row in rows:
            try:
                if row["tradestatus"] == "1" and row["amount"] not in ("", "nan") and row["factor"] not in ("", "nan"):
                    amts.append(float(row["amount"]))
                    closes.append(float(row["close"]) * float(row["factor"]))
            except Exception:
                pass
        if len(amts) < 100 or len(closes) < 100:
            unavailable.append({"stock": x["stock"], "reason": "TOO_FEW_TRADED_ROWS_120D",
                                "traded": len(amts)})
            continue
        logret = np.diff(np.log(np.asarray(closes, dtype=np.float64)))
        rec = dict(x)
        rec.update({
            "avg_amount_120d": float(np.mean(amts)),
            "volatility_120d": float(np.std(logret, ddof=1)),
            "traded_rows_120d": int(len(amts)),
            "last_date": str(dates[-1]),
            "fetch_rows": int(len(dates)),
            "source_file": f"frame_data/{x['stock']}.csv",
            "source_sha256": F.sha256_file(p),
        })
        avail.append(rec)
    if len(avail) < FINAL_N:
        raise RuntimeError(f"only {len(avail)} available frame stocks < {FINAL_N}")
    liq_values = np.asarray([r["avg_amount_120d"] for r in avail])
    vol_values = np.asarray([r["volatility_120d"] for r in avail])
    q_liq = [float(np.quantile(liq_values, 1 / 3)), float(np.quantile(liq_values, 2 / 3))]
    q_vol = [float(np.quantile(vol_values, 1 / 3)), float(np.quantile(vol_values, 2 / 3))]
    for r in avail:
        r["liquidity_bucket"] = "低流动性" if r["avg_amount_120d"] <= q_liq[0] else ("中流动性" if r["avg_amount_120d"] <= q_liq[1] else "高流动性")
        r["volatility_bucket"] = "低波动" if r["volatility_120d"] <= q_vol[0] else ("中波动" if r["volatility_120d"] <= q_vol[1] else "高波动")
    # final allocation proportional to full eligible directory counts (all visible directory)
    alloc_final = stratified_alloc(dir_counts, FINAL_N)
    avail_by_cell = collections.defaultdict(list)
    for r in avail:
        avail_by_cell[(r["market"], r["industry_group"])].append(r)
    # deterministic ordering within bucket
    picks = []
    leftovers = []
    for cell in sorted(dir_counts):
        quota = alloc_final.get(cell, 0)
        pool = sorted(avail_by_cell[(cell[0], cell[1])], key=lambda r: sha(f"{SALT}:select:{r['stock']}"))
        buckets = collections.defaultdict(list)
        for r in pool:
            buckets[(r["age_bucket"], r["liquidity_bucket"], r["volatility_bucket"])].append(r)
        keys = sorted(buckets)
        cursor = collections.Counter()
        taken = []
        while len(taken) < quota:
            progressed = False
            for key in keys:
                if len(taken) >= quota:
                    break
                if cursor[key] < len(buckets[key]):
                    item = buckets[key][cursor[key]]
                    cursor[key] += 1
                    item["selection_bucket"] = "|".join(key)
                    item["selection_cell"] = f"{cell[0]}|{cell[1]}"
                    taken.append(item)
                    progressed = True
            if not progressed:
                break
        picks.extend(taken)
        if len(taken) < quota:
            leftover_candidates = [r for r in pool if r not in taken]
            leftovers.extend((cell, r) for r in leftover_candidates)
    # redistribute any unfilled quota deterministically across cells by remaining pool size
    need = FINAL_N - len(picks)
    if need > 0:
        chosen_ids = {r["stock"] for r in picks}
        remaining_pool = []
        for cell in sorted(dir_counts):
            for r in sorted(avail_by_cell[cell], key=lambda r: sha(f"{SALT}:select:{r['stock']}")):
                if r["stock"] not in chosen_ids:
                    remaining_pool.append(r)
        # round-robin across cells, buckets respected by iteration order
        remaining_pool.sort(key=lambda r: (r["market"], r["industry_group"], sha(f"{SALT}:select:{r['stock']}")))
        picks.extend(remaining_pool[:need])
    if len(picks) != FINAL_N or len({r["stock"] for r in picks}) != FINAL_N:
        raise RuntimeError(f"final pool invalid size {len(picks)}")
    for r in picks:
        r.setdefault("selection_bucket", "redistributed")
        r.setdefault("selection_cell", f"{r['market']}|{r['industry_group']}")
        r["role"] = "fresh_acceptance_stock"
        r["designRole"] = "forward_v1_acceptance_stock"
        r["suspended_days_120d"] = int(120 - r["traded_rows_120d"])
    picks.sort(key=lambda r: r["stock"])
    # fetch full 2025-01-02..2026-12-18 histories for the frozen 80 only (frame screen used 2026-06-01..)
    FINAL_DIR.mkdir(parents=True, exist_ok=True)
    import shutil as _sh
    final_todo = []
    for r in picks:
        frame_file = FRAME_DIR / f"{r['stock']}.csv"
        dst = FINAL_DIR / f"{r['stock']}.csv"
        if dst.exists():
            continue
        reused = False
        if frame_file.exists():
            try:
                d0, _, _, v0 = FEAT.parse_canonical_csv(frame_file.read_bytes())
                if len(d0) >= 400 and str(d0[0]) <= "2025-01-10" and int(v0[-min(len(v0), 130):].sum()) >= 100:
                    _sh.copyfile(frame_file, dst)
                    reused = True
            except Exception:
                pass
        if not reused:
            final_todo.append(r["stock"])
    final_logs = fetch_batch(final_todo, FINAL_FETCH_START, AS_OF, FINAL_DIR, n_workers=1) if final_todo else []
    for r in picks:
        fp = FINAL_DIR / f"{r['stock']}.csv"
        if not fp.exists():
            raise RuntimeError(f"final full history fetch failed {r['stock']}")
        dates_f, _, _, valid_f = FEAT.parse_canonical_csv(fp.read_bytes())
        if len(dates_f) < 400 or int(valid_f[-130:].sum()) < 120:
            raise RuntimeError(f"final history incomplete {r['stock']} rows={len(dates_f)}")
        r["source_file"] = f"final_data/{r['stock']}.csv"
        r["source_sha256"] = F.sha256_file(fp)
        r["fetch_rows_full"] = int(len(dates_f))
        r["fetch_first_full"] = str(dates_f[0])
        r["fetch_last_full"] = str(dates_f[-1])
    # identity + exclusion double check
    assert not ({r["stock"] for r in picks} & set(excluded))
    assert not ({r["stock"] for r in picks} & industry_ref_codes)
    # write universe.csv
    cols = ["stock", "name", "market", "ipo_date", "industry_code", "industry_name", "industry_group",
            "age_bucket", "avg_amount_120d", "volatility_120d", "traded_rows_120d", "suspended_days_120d",
            "liquidity_bucket", "volatility_bucket", "last_date", "fetch_rows", "source_file",
            "source_sha256", "selection_cell", "selection_bucket", "role", "designRole"]
    with (UNIV_DIR / "universe.csv").open("w", encoding="utf-8", newline="") as fh:
        w = csv.DictWriter(fh, fieldnames=cols)
        w.writeheader()
        for r in picks:
            w.writerow({k: r.get(k, "") for k in cols})
    # exclusions.json: code + name identity verification, prior 420 and indirect participants
    prior_records = []
    for s in sorted(excluded):
        br = basic_by_stock.get(s)
        prior_records.append({"stock": s, "name": (br.get("code_name", "") if br else ""),
                              "identity": f"{s}|{br.get('code_name', '') if br else ''}",
                              "sources": excluded[s]})
    identity_text = "\n".join(sorted(r["identity"] for r in prior_records))
    code_text = "\n".join(sorted(excluded))
    exclusions = {
        "schemaVersion": 1, "generatedAt": F.now_iso(), "asOf": AS_OF,
        "priorRoundExcludedCount": len(prior_records),
        "priorRoundExcluded": prior_records,
        "excludedCodeSetSha256": F.sha256_text(code_text),
        "excludedIdentitySetSha256": F.sha256_text(identity_text),
        "identityDoubleCheck": "code and code_name joined from stock_basic; active and delisted names included where available",
        "indirectParticipants": {
            "industryReferenceTrainingStocks": sorted(industry_ref_codes),
            "count": len(industry_ref_codes),
            "subsetOfPriorRoundExcluded": True,
            "note": "90 round-1 training stocks that build industry reference; all are inside the 420 prior stocks and never reused as acceptance stocks",
        },
        "finalPoolIntersectionWithExcluded": [],
        "finalPoolIntersectionWithIndustryReference": [],
        "cohortSources": cohort_sources,
    }
    F.write_json(UNIV_DIR / "exclusions.json", exclusions)
    # industry reference scope
    F.write_json(UNIV_DIR / "industry_reference_scope.json", {
        "frozenAt": F.now_iso(), "asOf": AS_OF,
        "scope": "round-1 90 training stocks only; equal-weight industry group returns; acceptance stocks never flow back",
        "referenceStockCount": len(industry_ref_codes),
        "referenceStocks": sorted(industry_ref_codes),
        "referenceSourceCohortSha256": F.sha256_file(F.COHORT_FILES[0]),
        "r5IndustryManifestSha256": F.sha256_file(F.R5_IND_DIR / "manifest.json"),
        "overlapWithFinalPool": [],
        "acceptanceStocksFeedIndustryReference": False,
    })
    # frame availability audit
    with (UNIV_DIR / "frame_availability.csv").open("w", encoding="utf-8", newline="") as fh:
        w = csv.writer(fh)
        w.writerow(["stock", "status", "reason", "rows", "last_date", "avg_amount_120d", "volatility_120d"])
        for r in avail:
            w.writerow([r["stock"], "available", "", r["fetch_rows"], r["last_date"], r["avg_amount_120d"], r["volatility_120d"]])
        for r in unavailable:
            w.writerow([r["stock"], "unavailable", r["reason"], r.get("rows", ""), r.get("last", ""), "", ""])
    # accepted_stocks.json
    F.write_json(UNIV_DIR / "accepted_stocks.json", {
        "schemaVersion": 1, "generatedAt": F.now_iso(), "asOf": AS_OF, "salt": SALT,
        "universeSha256": F.sha256_file(UNIV_DIR / "universe.csv"),
        "stocks": picks,
    })
    # pool audit
    audit = {
        "schemaVersion": 1, "generatedAt": F.now_iso(), "asOf": AS_OF, "freezeDate": FREEZE_DATE,
        "salt": SALT, "samplingMethod": "full visible SH/SZ A-share directory -> exclude 420 prior & 90 industry refs -> deterministic frame (5x) -> input availability check -> proportional market x industry_group allocation -> round-robin over age x liquidity x volatility buckets using sha256 ordering",
        "directoryCounts": {
            "totalBaostockBasicRows": len(basic),
            "activeAStockAfterExclusionsBeforeIpoCut": sum(1 for s, r in basic_by_stock.items() if s not in excluded and r.get("type") == "1" and r.get("status") == "1" and A_SHARE_RE.match(s)),
            "eligibleFullDirectory": len(eligible),
            "ipoMax": IPO_MAX,
            "rejectionCounts": dict(rejection_counts),
            "byMarket": dict(collections.Counter(x["market"] for x in eligible)),
            "byIndustryGroup": dict(collections.Counter(x["industry_group"] for x in eligible)),
        },
        "frame": {
            "target": FRAME_TARGET, "sampled": len(frame),
            "fetchWindow": [FETCH_START, AS_OF],
            "fetchedSuccess": sum(1 for r in frame_logs if r.get("ok")),
            "available": len(avail), "unavailable": len(unavailable),
            "unavailableReasons": dict(collections.Counter(r["reason"] for r in unavailable)),
            "direction": "availability screen uses only history up to as-of; never future returns",
            "finalPoolFullFetchWindow": [FINAL_FETCH_START, AS_OF],
            "finalPoolFullFetchExtraLogs": final_logs,
        },
        "thresholds": {"liquidityTerciles": q_liq, "volatilityTerciles": q_vol,
                       "liquidityMetric": "mean raw amount over last 120 rows", "volatilityMetric": "std of daily log adjusted-close returns over last 120 rows"},
        "finalPool": {
            "count": len(picks),
            "byMarket": dict(collections.Counter(r["market"] for r in picks)),
            "byIndustryGroup": dict(collections.Counter(r["industry_group"] for r in picks)),
            "byAgeBucket": dict(collections.Counter(r["age_bucket"] for r in picks)),
            "byLiquidityBucket": dict(collections.Counter(r["liquidity_bucket"] for r in picks)),
            "byVolatilityBucket": dict(collections.Counter(r["volatility_bucket"] for r in picks)),
            "bySelectionBucket": dict(collections.Counter(r["selection_bucket"] for r in picks)),
            "suspendedStocksIn120dWindow": sum(1 for r in picks if r["suspended_days_120d"] > 0),
        },
        "exclusionProof": {
            "priorExcluded": 420, "industryReference": 90, "overlapFinalWithExcluded": 0,
            "excludedCodeSetSha256": exclusions["excludedCodeSetSha256"],
            "excludedIdentitySetSha256": exclusions["excludedIdentitySetSha256"],
            "universeSha256": F.sha256_file(UNIV_DIR / "universe.csv"),
        },
        "noPerformanceScreening": True,
        "rules": {
            "noSwappingByPerformance": True, "suspensionOrMissKeepsStock": True,
            "delistingRecordedNotReplaced": True, "onlyInputAvailabilityChecked": True,
        },
        "fetchLogSummary": {"results": frame_logs, "elapsedSec": round(time.time() - t0, 2)},
    }
    F.write_json(UNIV_DIR / "pool_audit.json", audit)
    print(json.dumps({"count": len(picks), "byMarket": audit["finalPool"]["byMarket"],
                      "byIndustryGroup": audit["finalPool"]["byIndustryGroup"],
                      "byLiquidity": audit["finalPool"]["byLiquidityBucket"],
                      "byVolatility": audit["finalPool"]["byVolatilityBucket"],
                      "firstStocks": [r["stock"] for r in picks[:5]],
                      "elapsedSec": round(time.time() - t0, 2)}, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()