"""P4: deterministic staging, pre-open ledger commit, five-day label maturity and reconciliation."""
from __future__ import annotations

import csv
import hashlib
import io
import json
import math
import os
import shutil
from pathlib import Path

import numpy as np
import pandas as pd

import fwlib as F
import features as FEAT
import ledger as L
import modeling as M
import store as ST

PRECOMMIT_DEADLINE = (9, 0)  # Asia/Shanghai, before A-share open/call auction


def _anchor_state_path(store: ST.ForwardStore) -> Path:
    return store.data / "ranking_anchor_state.json"


def _is_anchor(store: ST.ForwardStore, origin: str, open_days: list[str]):
    p = _anchor_state_path(store)
    if not p.exists():
        return True, {"firstOrigin": None, "isAnchor": True, "anchorIndex": 0}
    st = F.read_json(p)
    first = st["firstOrigin"]
    if first not in open_days or origin not in open_days:
        return False, {"firstOrigin": first, "isAnchor": False, "error": "DATE_NOT_IN_CALENDAR"}
    diff = open_days.index(origin) - open_days.index(first)
    return (diff >= 0 and diff % 5 == 0), {"firstOrigin": first, "isAnchor": bool(diff >= 0 and diff % 5 == 0),
                                          "anchorIndex": diff // 5 if diff >= 0 else None}


def _init_anchor_state(store: ST.ForwardStore, origin: str, open_days: list[str]):
    p = _anchor_state_path(store)
    if p.exists():
        return F.read_json(p)
    idx = open_days.index(origin)
    anchors = [open_days[i] for i in range(idx, len(open_days), 5)]
    st = {"firstOrigin": origin, "anchorStepTradingDays": 5, "anchorDates": anchors,
          "createdAt": F.now_iso(), "rule": "calendar-fixed every fifth trading session from first archived origin; never shifts for missing stock"}
    F.write_json(p, st)
    return st


def _make_record(*, capability, model_version, model_hash, stock, origin, label_end, prediction,
                 baseline, baseline_ref, batch_id, mode, snapshot_hash, industry_hash,
                 data_snapshot_last_date, seed_details_ref, extra=None):
    now = F.now_iso()
    rec = {
        "recordId": L.record_id(capability, model_version, stock, origin),
        "generatedAt": now,
        "predictionGeneratedAt": now,
        "experimentVersion": F.EXPERIMENT_VERSION,
        "modelVersion": model_version,
        "modelHash": model_hash,
        "capability": capability,
        "stock": stock,
        "origin": origin,
        "labelEnd": label_end,
        "inputDataCutoff": origin,
        "prediction": prediction,
        "baseline": baseline,
        "baselineRef": baseline_ref,
        "labelStatus": "PENDING",
        "dataSnapshotHash": snapshot_hash,
        "industryReferenceHash": industry_hash,
        "dataSnapshotLastDate": data_snapshot_last_date,
        "seedDetailsRef": seed_details_ref,
        "batchId": batch_id,
        "mode": mode,
    }
    if extra:
        rec.update(extra)
    rec["contentHash"] = L.content_hash(rec)
    return rec


def _hash_file(path: Path):
    return F.sha256_file(path) if path.exists() else None


def label_semantic_hash(rec: dict) -> str:
    """Hash only label meaning (not snapshot provenance/timestamps) for idempotent re-checks."""
    core = {k: rec.get(k) for k in ("recordId", "capability", "stock", "origin", "labelEnd", "labelStatus", "label")}
    return F.sha256_text(F.canonical_json(core))


def stage_day(store: ST.ForwardStore, snapshot_id: str, *, write_anchor_state=True):
    """Compute deterministic daily + anchor-day predictions into staging; never writes main ledger."""
    t0 = __import__("time").time()
    stage_dir = store.staging / snapshot_id
    if stage_dir.exists() and (stage_dir / "stage_manifest.json").exists():
        man = F.read_json(stage_dir / "stage_manifest.json")
        # verify immutable stage files
        for rel, exp in man["fileHashes"].items():
            if _hash_file(stage_dir / rel) != exp:
                raise RuntimeError(f"STAGE_INTEGRITY_FAILURE {snapshot_id}/{rel}")
        return {"status": "STAGE_EXISTS_IDEMPOTENT", "origin": snapshot_id, "stageHash": man["stageHash"]}
    # gates
    F.ensure_pre_reg_unchanged()
    model_manifest, model_lock = M.load_manifest()
    model_manifest_sha = model_lock["modelManifestSha256"]
    snap = store.load_snapshot_manifest(snapshot_id)
    inputs = ST.load_snapshot_inputs(store, snapshot_id)
    open_days = inputs["open_days"]
    origin = snap["dataAsOf"]
    if snap["mode"] == "official" and not (origin > F.BACKFILL_ORIGIN_STRICTLY_AFTER):
        raise RuntimeError("OFFICIAL_ORIGIN_NOT_STRICTLY_AFTER_CUTOFF")
    if snap["mode"] == "bootstrap":
        raise RuntimeError("BOOTSTRAP_SNAPSHOT_NOT_PREDICTION_ELIGIBLE")
    if origin not in open_days:
        raise RuntimeError("ORIGIN_NOT_IN_CALENDAR")
    label_end = F.trading_day_offset(origin, open_days, 5)
    if label_end is None:
        raise RuntimeError("LABEL_END_NOT_IN_CALENDAR")
    anchor_flag, anchor_meta = _is_anchor(store, origin, open_days)
    if snap["mode"] == "official" and origin <= F.BACKFILL_ORIGIN_STRICTLY_AFTER:
        raise RuntimeError("OFFICIAL_ORIGIN_NOT_AFTER_CUTOFF")
    # acceptance metadata
    univ = F.read_json(F.OUT / "universe" / "accepted_stocks.json")
    meta_by_stock = {r["stock"]: r for r in univ["stocks"]}
    quality = F.read_json(store.snapshot_dir(snapshot_id) / "quality.json")
    if not quality.get("industryCoversAsOf", False):
        raise RuntimeError("INDUSTRY_REFERENCE_STALE_NO_STAGE")
    if not quality.get("indexCoversAsOf", False):
        raise RuntimeError("INDEX_STALE_NO_STAGE")
    if not quality.get("maxDateLeakCheck", True):
        raise RuntimeError("FUTURE_DATA_LEAK_GATE_FAILED")
    qstocks = quality.get("stocks", {})
    valid_rows = []
    skipped = []
    features = {}
    for stock in sorted(meta_by_stock):
        meta = meta_by_stock[stock]
        q = qstocks.get(stock, {})
        reason = None
        if not q:
            reason = "MISSING_QUALITY_RECORD"
        elif q.get("quarantined"):
            reason = "QUARANTINED_FACTOR_ANOMALY"
        elif q.get("status") != "OK" or not q.get("originPresent"):
            reason = "ORIGIN_MISSING_OR_SUSPENDED"
        elif not q.get("calendarAlignedLast120"):
            reason = "CALENDAR_ALIGNMENT_MISSING"
        elif not q.get("validLast120"):
            reason = "INVALID_OR_SUSPENDED_IN_120D_LOOKBACK"
        if reason:
            skipped.append({"capability": "daily", "stock": stock, "origin": origin, "reason": reason})
            continue
        csv_path = store.snapshot_dir(snapshot_id) / "acceptance" / f"{stock}.csv"
        r = FEAT.origin_features_for_stock(stock, meta["industry_group"], csv_path.read_bytes(), origin,
                                           inputs["index_frame"], inputs["industry_frames"])
        if not r.get("ok"):
            skipped.append({"capability": "daily", "stock": stock, "origin": origin, "reason": r.get("reason")})
            continue
        features[stock] = r
        valid_rows.append(stock)
    staged_at = F.now_iso()
    batch_id = f"fwd1-{snap['mode']}-{origin}"
    records = []
    if valid_rows:
        X30 = np.stack([features[s]["X30"] for s in valid_rows], axis=0)
        X24 = X30[:, :24]
        sigma = np.asarray([features[s]["sigma"] for s in valid_rows], dtype=np.float64)
        ints = M.predict_interval_batch(X24, sigma, model_manifest)
        probs = M.predict_probability_batch(X30, model_manifest)
        for i, s in enumerate(valid_rows):
            lo = float(ints["loLog"][i]); hi = float(ints["hiLog"][i])
            center = None if ints["centerLog"] is None else float(ints["centerLog"][i])
            blo = float(ints["baselineLo"]); bhi = float(ints["baselineHi"])
            records.append(_make_record(
                capability="interval80", model_version=model_manifest["capabilities"]["interval80"]["modelVersion"],
                model_hash=model_lock["capabilityModelHashes"]["interval80"], stock=s, origin=origin,
                label_end=label_end,
                prediction={"loLogReturn": lo, "hiLogReturn": hi, "centerLogReturn": center,
                            "loSimpleReturn": float(math.exp(lo) - 1.0), "hiSimpleReturn": float(math.exp(hi) - 1.0),
                            "intervalWidthLog": hi - lo},
                baseline={"loLogReturn": blo, "hiLogReturn": bhi,
                          "loSimpleReturn": float(math.exp(blo) - 1.0), "hiSimpleReturn": float(math.exp(bhi) - 1.0)},
                baseline_ref="round6_fixed_constant_interval_q10_q90",
                batch_id=batch_id, mode=snap["mode"], snapshot_hash=snap["snapshotHash"],
                industry_hash=snap["industryManifestSha256"], data_snapshot_last_date=origin,
                seed_details_ref=None,
                extra={"sigma": float(sigma[i])},
            ))
            records.append(_make_record(
                capability="upProbability",
                model_version=model_manifest["capabilities"]["upProbability"]["modelVersion"],
                model_hash=model_lock["capabilityModelHashes"]["upProbability"], stock=s, origin=origin,
                label_end=label_end,
                prediction={"upProbability": float(probs["probability"][i])},
                baseline={"constantProbability": float(probs["baselineProb"])},
                baseline_ref="calibration_period_up_frequency_constant",
                batch_id=batch_id, mode=snap["mode"], snapshot_hash=snap["snapshotHash"],
                industry_hash=snap["industryManifestSha256"], data_snapshot_last_date=origin,
                seed_details_ref=None,
            ))
    # weekly rank on anchor dates
    ranking_status = "NOT_ANCHOR_DAY"
    ranking_window_count = 0
    if anchor_flag:
        if len(valid_rows) < F.MIN_RANK_CROSS_SECTION:
            ranking_status = "SKIPPED_CROSS_SECTION_TOO_SMALL"
            skipped.append({"capability": "relativeStrength", "stock": "*", "origin": origin,
                            "reason": f"CROSS_SECTION_VALID={len(valid_rows)}_LT_{F.MIN_RANK_CROSS_SECTION}"})
        else:
            W = np.stack([features[s]["window"] for s in valid_rows], axis=0).astype(np.float32)
            rank_out = M.predict_rank_batch(W, model_manifest)
            rank_ver = model_manifest["capabilities"]["relativeStrength"]["modelVersion"]
            rank_hash = model_lock["capabilityModelHashes"]["relativeStrength"]
            cross_section_hash = F.sha256_text("\n".join(valid_rows))
            for i, s in enumerate(valid_rows):
                seed_scores = {k: float(v[i]) for k, v in rank_out["seedScores"].items()}
                records.append(_make_record(
                    capability="relativeStrength", model_version=rank_ver, model_hash=rank_hash,
                    stock=s, origin=origin, label_end=label_end,
                    prediction={"score": float(rank_out["score"][i]), "seedScores": seed_scores},
                    baseline={"momentum20": float(features[s]["momentum20"])},
                    baseline_ref="same_cross_section_20d_momentum_baseline",
                    batch_id=batch_id, mode=snap["mode"], snapshot_hash=snap["snapshotHash"],
                    industry_hash=snap["industryManifestSha256"], data_snapshot_last_date=origin,
                    seed_details_ref="models/frozen-v1/relativeStrength/config.json#seedsInfo",
                    extra={"crossSectionSize": len(valid_rows), "crossSectionStocksHash": cross_section_hash,
                           "anchorIndex": anchor_meta.get("anchorIndex")},
                ))
            ranking_status = "OK"
            ranking_window_count = len(valid_rows)
    records.sort(key=lambda r: (r["capability"], r["stock"], r["origin"]))
    # write temp stage atomically
    tmp_dir = store.staging / f".tmp_{snapshot_id}_{os.getpid()}"
    if tmp_dir.exists():
        shutil.rmtree(tmp_dir)
    tmp_dir.mkdir(parents=True)
    pred_path = tmp_dir / "predictions.jsonl"
    with pred_path.open("w", encoding="utf-8", newline="\n") as fh:
        for rec in records:
            fh.write(F.canonical_json(rec) + "\n")
    F.write_json(tmp_dir / "skipped.json", {"origin": origin, "count": len(skipped), "items": skipped,
                                            "rankingPeriodStatus": ranking_status})
    # feature snapshot for audit (deterministic origin input state)
    if valid_rows:
        np.savez_compressed(tmp_dir / "features.npz",
                            stocks=np.asarray(valid_rows),
                            X30=np.stack([features[s]["X30"] for s in valid_rows]),
                            R28=np.stack([features[s]["R28"] for s in valid_rows]),
                            sigma=np.asarray([features[s]["sigma"] for s in valid_rows]),
                            window=np.stack([features[s]["window"] for s in valid_rows]),
                            momentum20=np.asarray([features[s]["momentum20"] for s in valid_rows]))
    else:
        np.savez_compressed(tmp_dir / "features.npz", stocks=np.asarray([], dtype="U16"))
    # deterministic per-capability counts
    counts = {}
    for r in records:
        counts[r["capability"]] = counts.get(r["capability"], 0) + 1
    file_hashes = {f: F.sha256_file(tmp_dir / f) for f in ("predictions.jsonl", "skipped.json", "features.npz")}
    stage_manifest = {
        "schemaVersion": 1, "origin": origin, "labelEnd": label_end,
        "batchId": batch_id, "mode": snap["mode"], "stagedAt": staged_at,
        "experimentVersion": F.EXPERIMENT_VERSION,
        "preregistrationSha256": F.PREREG_SHA256,
        "modelManifestSha256": model_manifest_sha,
        "modelLockSha256": F.sha256_file(M.LOCK_PATH),
        "dataSnapshotId": snapshot_id, "dataSnapshotHash": snap["snapshotHash"],
        "industryReferenceHash": snap["industryManifestSha256"],
        "anchorFlag": bool(anchor_flag), "anchorMeta": anchor_meta,
        "rankingPeriodStatus": ranking_status, "rankingWindowCount": ranking_window_count,
        "validDailyStocks": len(valid_rows), "skippedCount": len(skipped),
        "recordCount": len(records), "capabilityCounts": counts,
        "fileHashes": file_hashes,
        "stageCommitWindow": {"nextTradingDayDeadline": "09:00", "timezone": "Asia/Shanghai",
                              "note": "must commit on next trading day before 09:00; later is MISSED, no backfill"},
    }
    stage_manifest["stageHash"] = F.sha256_text(F.canonical_json(stage_manifest))
    F.write_json(tmp_dir / "stage_manifest.json", stage_manifest)
    os.replace(tmp_dir, stage_dir)
    if write_anchor_state:
        _init_anchor_state(store, origin, open_days)
    F.write_json(store.audit / "stage_status.json", {
        "status": "STAGED", "origin": origin, "stageHash": stage_manifest["stageHash"],
        "recordCount": len(records), "capabilityCounts": counts, "skippedCount": len(skipped),
        "rankingPeriodStatus": ranking_status, "at": staged_at, "elapsedSec": round(__import__("time").time() - t0, 2),
    })
    return {"status": "STAGED", "origin": origin, "stageHash": stage_manifest["stageHash"],
            "recordCount": len(records), "capabilityCounts": counts, "skippedCount": len(skipped),
            "rankingPeriodStatus": ranking_status, "validDailyStocks": len(valid_rows),
            "labelEnd": label_end, "elapsedSec": round(__import__("time").time() - t0, 2)}


def commit_stage(store: ST.ForwardStore, origin: str, *, enforce_deadline=True):
    stage_dir = store.staging / origin
    meta_path = stage_dir / "stage_manifest.json"
    if not meta_path.exists():
        return {"status": "NO_STAGE", "origin": origin}
    man = F.read_json(meta_path)
    for rel, exp in man["fileHashes"].items():
        if _hash_file(stage_dir / rel) != exp:
            raise RuntimeError(f"STAGE_INTEGRITY_FAILURE {origin}/{rel}")
    # verify stage manifest itself
    mcopy = dict(man); sh = mcopy.pop("stageHash")
    if F.sha256_text(F.canonical_json(mcopy)) != sh:
        raise RuntimeError("STAGE_MANIFEST_HASH_MISMATCH")
    committed_status = stage_dir / "STATUS_COMMITTED.json"
    if committed_status.exists():
        return F.read_json(committed_status)
    missed_status = stage_dir / "STATUS_MISSED.json"
    if missed_status.exists():
        return F.read_json(missed_status)
    # strict hash gates: prereg + current frozen model manifest/lock
    F.ensure_pre_reg_unchanged()
    _, lock_now = M.load_manifest()
    if lock_now["modelManifestSha256"] != man["modelManifestSha256"]:
        raise RuntimeError("FROZEN_MODEL_HASH_MISMATCH_AT_COMMIT")
    if F.sha256_file(M.LOCK_PATH) != man["modelLockSha256"]:
        raise RuntimeError("FROZEN_MODEL_LOCK_HASH_MISMATCH_AT_COMMIT")
    if man["preregistrationSha256"] != F.PREREG_SHA256:
        raise RuntimeError("PREREG_HASH_MISMATCH_AT_COMMIT")
    snap = store.load_snapshot_manifest(man["dataSnapshotId"])
    if snap["snapshotHash"] != man["dataSnapshotHash"]:
        raise RuntimeError("SNAPSHOT_HASH_MISMATCH_AT_COMMIT")
    now = F.now()
    open_days = store.trading_days()
    if origin not in open_days:
        raise RuntimeError("ORIGIN_NOT_IN_CALENDAR")
    oi = open_days.index(origin)
    if oi + 1 >= len(open_days):
        raise RuntimeError("NEXT_TRADING_DAY_UNKNOWN")
    next_td = open_days[oi + 1]
    next_date = pd.Timestamp(next_td).date()
    deadline_hm = PRECOMMIT_DEADLINE
    if enforce_deadline:
        if now.date() < next_date:
            return {"status": "WAIT_PREOPEN", "origin": origin, "nextTradingDay": next_td,
                    "reason": f"commit only on {next_td} before 09:00; current={now.isoformat()}"}
        if now.date() > next_date or (now.date() == next_date and (now.hour, now.minute) >= deadline_hm):
            missed = {"status": "MISSED", "origin": origin, "nextTradingDay": next_td, "detectedAt": now.isoformat(),
                      "reason": "commit deadline 09:00 passed; no backfill permitted", "stageHash": man["stageHash"]}
            F.write_json(missed_status, missed)
            F.write_json(store.audit / f"commit_missed_{origin}.json", missed)
            return missed
    # read staged records
    staged_records = []
    with (stage_dir / "predictions.jsonl").open("r", encoding="utf-8") as fh:
        for line in fh:
            if line.strip():
                staged_records.append(json.loads(line))
    commit_time = now.isoformat(timespec="seconds")
    for rec in staged_records:
        rec["committedAt"] = commit_time
        # contentHash computed at staging excludes committedAt
    res = L.append_records(store.main_ledger_path, staged_records, fault_dir=store.ledger_faults)
    status = {"status": "COMMITTED", "origin": origin, "committedAt": commit_time,
              "nextTradingDay": next_td, "stageHash": man["stageHash"],
              "recordCount": len(staged_records), "ledgerResult": res,
              "mainLedgerPath": str(store.main_ledger_path),
              "mainLedgerSha256After": F.sha256_file(store.main_ledger_path)}
    F.write_json(committed_status, status)
    F.write_json(store.audit / f"commit_{origin}.json", status)
    return status


def mature_labels(store: ST.ForwardStore, snapshot_id: str, *, enforce_due=True):
    """Append labels for all committed records whose labelEnd <= snapshot dataAsOf; never alters predictions."""
    snap = store.load_snapshot_manifest(snapshot_id)
    as_of = snap["dataAsOf"]
    inputs = ST.load_snapshot_inputs(store, snapshot_id)
    open_days = inputs["open_days"]
    if not store.main_ledger_path.exists():
        return {"status": "NO_MAIN_LEDGER", "asOf": as_of, "newLabels": 0}
    forecasts = L.read_ledger_strict(store.main_ledger_path, store.ledger_faults)
    existing = L.read_ledger_strict(store.label_ledger, store.ledger_faults)
    existing_by_id = {r.get("recordId") or r.get("labelId"): r for r in existing}
    due = [r for r in forecasts if str(r["labelEnd"]) <= as_of]
    if not enforce_due:
        due = forecasts
    # load stock histories from snapshot once
    stock_data = {}
    needed_stocks = {r["stock"] for r in due}
    for stock in sorted(needed_stocks):
        p = store.snapshot_dir(snapshot_id) / "acceptance" / f"{stock}.csv"
        if not p.exists():
            stock_data[stock] = None
            continue
        dates, base, _targets, valid = FEAT.parse_canonical_csv(p.read_bytes())
        mp = {}
        for i, d in enumerate(dates.tolist()):
            mp[str(d)] = (float(base[i, 3]) if valid[i] and np.isfinite(base[i, 3]) else None, bool(valid[i]))
        stock_data[stock] = mp
    idx = inputs["index_frame"]["close"].to_dict()
    now_iso = F.now_iso()
    new_records = []
    already = 0
    conflicts = 0
    invalid_count = 0
    valid_count = 0
    for rec in due:
        rid = rec["recordId"]
        stock = rec["stock"]; origin = rec["origin"]; label_end = rec["labelEnd"]; cap = rec["capability"]
        lib_id = F.sha256_text(f"LABEL|{rid}|{label_end}")
        sessions = [d for d in open_days if origin < d <= label_end]
        missing_dates = []
        calendar_ok = (len(sessions) == 5 and sessions[-1] == label_end)
        status = "VALID"
        label_obj = {}
        if not calendar_ok:
            status = "INVALID_NO_CONTINUOUS_5D"
            label_obj = {"reason": "CALENDAR_SESSION_COUNT_NOT_5", "sessions": sessions}
        else:
            mp = stock_data.get(stock)
            if mp is None:
                status = "INVALID_NO_CONTINUOUS_5D"; label_obj = {"reason": "STOCK_FILE_MISSING"}
            else:
                o = mp.get(origin); e = mp.get(label_end)
                missing = [d for d in [origin] + sessions if d not in mp or mp[d][0] is None]
                if o is None or e is None or missing:
                    status = "INVALID_NO_CONTINUOUS_5D"
                    label_obj = {"reason": "MISSING_OR_SUSPENDED_IN_LABEL_WINDOW", "missingDates": missing}
                else:
                    stock_ret = float(math.log(e[0] / o[0]))
                    simple = float(math.exp(stock_ret) - 1.0)
                    if cap == "interval80":
                        label_obj = {"logReturn": stock_ret, "simpleReturn": simple}
                    elif cap == "upProbability":
                        label_obj = {"up": int(e[0] > o[0]), "stockLogReturn": stock_ret}
                    elif cap == "relativeStrength":
                        mo = idx.get(origin); me = idx.get(label_end)
                        if mo is None or me is None or not (np.isfinite(mo) and np.isfinite(me)) or mo <= 0 or me <= 0:
                            status = "INVALID_INDEX_MISSING"; label_obj = {"reason": "INDEX_MISSING_ORIGIN_OR_LABEL_END"}
                        else:
                            mret = float(math.log(me / mo))
                            label_obj = {"stockLogReturn": stock_ret, "marketLogReturn": mret,
                                         "relativeLogReturn": stock_ret - mret, "simpleReturn": simple}
                    else:
                        raise RuntimeError(f"unknown capability {cap}")
        label_rec = {
            "labelId": lib_id, "recordId": rid, "capability": cap, "stock": stock,
            "origin": origin, "labelEnd": label_end, "labelStatus": status, "label": label_obj,
            "observedAt": now_iso, "labelGeneratedAt": now_iso,
            "source": "Baostock paired raw+backward-adjusted canonical snapshot",
            "dataSnapshotId": snapshot_id, "dataSnapshotHash": snap["snapshotHash"],
            "industryReferenceHash": snap["industryManifestSha256"],
            "inputDataCutoff": as_of,
        }
        label_rec["contentHash"] = L.content_hash(label_rec)
        if rid in existing_by_id:
            old = existing_by_id[rid]
            old_sem = label_semantic_hash(old)
            new_sem = label_semantic_hash(label_rec)
            if old_sem == new_sem:
                already += 1
            else:
                conflicts += 1
                existing_revs = []
                if store.label_revisions.exists():
                    for _line in store.label_revisions.read_text(encoding="utf-8").splitlines():
                        if _line.strip():
                            try:
                                existing_revs.append(json.loads(_line))
                            except Exception:
                                pass
                if not any(rv.get("recordId") == rid and rv.get("newSemanticHash") == new_sem for rv in existing_revs):
                    rev = {"recordId": rid, "old": old, "new": label_rec, "detectedAt": now_iso,
                           "oldSemanticHash": old_sem, "newSemanticHash": new_sem,
                           "kind": "LABEL_REVISION_DOES_NOT_OVERWRITE_ORIGINAL"}
                    with L.ledger_lock(store.label_revisions, retry_seconds=10):
                        ST.append_jsonl_raw(store.label_revisions, [rev])
            continue
        if status == "VALID":
            valid_count += 1
        else:
            invalid_count += 1
        new_records.append(label_rec)
    # append missing labels via strict ledger
    append_res = None
    if new_records:
        append_res = L.append_records(store.label_ledger, new_records, fault_dir=store.ledger_faults)
    # check for label revisions (existing label same recordId with different contentHash)
    if existing:
        existing_now = {r.get("recordId"): r for r in L.read_ledger_strict(store.label_ledger, store.ledger_faults)}
        # recompute current labels only for existing due to detect revisions
        for rec in due:
            old = existing_now.get(rec["recordId"])
            if not old or old.get("labelStatus") != "VALID":
                continue
            # use snapshot label recomputation via same logic is in new_records only for new; skip expensive recompute:
            # revision detection is done when mature_labels is called on a later snapshot by comparing precomputed? Implement below helper later.
    out = {"status": "LABELS_PROCESSED", "asOf": as_of, "dueCount": len(due),
           "newLabels": len(new_records), "validLabels": valid_count, "invalidLabels": invalid_count,
           "alreadyPresent": already, "labelConflicts": conflicts,
           "labelLedgerResult": append_res, "labelLedgerPath": str(store.label_ledger),
           "labelLedgerSha256After": F.sha256_file(store.label_ledger) if store.label_ledger.exists() else None}
    F.write_json(store.audit / "label_status.json", out)
    return out


def update_progress(store: ST.ForwardStore, as_of: str | None = None, extra: dict | None = None):
    """Reconciliation & operational progress only; never includes model scores/metrics."""
    forecasts = L.read_ledger_strict(store.main_ledger_path, store.ledger_faults) if store.main_ledger_path.exists() else []
    labels = L.read_ledger_strict(store.label_ledger, store.ledger_faults) if store.label_ledger.exists() else []
    label_by = {r["recordId"]: r for r in labels if "recordId" in r}
    origins = sorted({r["origin"] for r in forecasts})
    stocks = sorted({r["stock"] for r in forecasts})
    caps = {}
    for cap in ("interval80", "upProbability", "relativeStrength"):
        rs = [r for r in forecasts if r["capability"] == cap]
        caps[cap] = {"records": len(rs), "distinctOrigins": len({r["origin"] for r in rs}),
                     "distinctStocks": len({r["stock"] for r in rs}),
                     "matured": sum(1 for r in rs if r["recordId"] in label_by),
                     "unmatured": sum(1 for r in rs if r["recordId"] not in label_by)}
    weekly_dates = sorted({r["origin"] for r in forecasts if r["capability"] == "relativeStrength"})
    daily_windows = len({(r["stock"], r["origin"]) for r in forecasts if r["capability"] in ("interval80", "upProbability")})
    # latest staged/ snapshot operational summary (counts and skip reasons only; never scores)
    latest_valid_stocks = None
    latest_skipped_reasons = {}
    latest_stage_origin = None
    staged_dirs = sorted([d for d in store.staging.iterdir() if d.is_dir() and (d / "stage_manifest.json").exists()],
                         key=lambda d: d.name)
    if staged_dirs:
        latest_stage_origin = staged_dirs[-1].name
        sman = F.read_json(staged_dirs[-1] / "stage_manifest.json")
        latest_valid_stocks = sman.get("validDailyStocks")
        skp = staged_dirs[-1] / "skipped.json"
        if skp.exists():
            for item in F.read_json(skp).get("items", []):
                reason = item.get("reason", "UNKNOWN")
                latest_skipped_reasons[reason] = latest_skipped_reasons.get(reason, 0) + 1
    if latest_valid_stocks is None:
        bsnap = store.snapshot_dir("bootstrap-2026-12-19") / "quality.json"
        if not bsnap.exists():
            snaps = sorted(store.snapshots.glob("*/quality.json"))
            bsnap = snaps[-1] if snaps else None
        if bsnap is not None and Path(bsnap).exists():
            latest_valid_stocks = F.read_json(bsnap).get("summary", {}).get("validLast120Count")
    sched = store.audit / "scheduler_status.json"
    sched_obj = F.read_json(sched) if sched.exists() else {}
    last_success = sched_obj.get("at") if sched_obj.get("status") == "OK" else None
    health = "ERROR" if sched_obj.get("status") == "ERROR" else "OK"
    progress = {
        "schemaVersion": 1, "generatedAt": F.now_iso(), "experimentVersion": F.EXPERIMENT_VERSION,
        "asOf": as_of, "health": health,
        "frozenVersions": {"interval80": F.MODEL_VERSION_INTERVAL, "upProbability": F.MODEL_VERSION_PROB,
                           "relativeStrength": F.MODEL_VERSION_RANK},
        "lastSuccessAt": last_success or F.now_iso(),
        "latestValidStocks": latest_valid_stocks,
        "latestSkippedReasons": latest_skipped_reasons,
        "counts": {
            "forecastRecords": len(forecasts), "distinctStocksWithForecast": len(stocks),
            "uniqueTradingOrigins": len(origins), "dailyWindows": daily_windows,
            "weeklyTransformerWindows": caps["relativeStrength"]["records"],
            "weeklyAnchorDates": len(weekly_dates), "labelRecords": len(labels),
            "validLabels": sum(1 for r in labels if r.get("labelStatus") == "VALID"),
            "invalidLabels": sum(1 for r in labels if r.get("labelStatus") != "VALID"),
        },
        "byCapability": caps,
        "thresholds": {
            "brandNewStocksMin": F.MIN_BRAND_NEW_STOCKS, "uniqueTradingOriginsMin": F.MIN_UNIQUE_TRADING_ORIGINS,
            "dailyWindowsMin": F.MIN_DAILY_WINDOWS, "weeklyTransformerWindowsMin": F.MIN_WEEKLY_WINDOWS,
        },
        "progressPct": {
            "uniqueTradingOrigins": round(100.0 * len(origins) / F.MIN_UNIQUE_TRADING_ORIGINS, 2),
            "dailyWindows": round(100.0 * daily_windows / F.MIN_DAILY_WINDOWS, 2),
            "weeklyTransformerWindows": round(100.0 * caps["relativeStrength"]["records"] / F.MIN_WEEKLY_WINDOWS, 2),
        },
        "firstOrigin": origins[0] if origins else None, "lastOrigin": origins[-1] if origins else None,
        "lastForecastAt": max((r.get("committedAt") or r.get("generatedAt") for r in forecasts), default=None),
        "ops": extra or {},
        "noModelScoresInMonitor": True,
    }
    F.write_json(store.monitor / "progress.json", progress)
    try:
        import monitor as MON
        MON.write_monitor(store.monitor / "progress.json")
    except Exception:
        pass
    # reconciliation: expected vs saved/skipped today
    reconcile = {
        "generatedAt": F.now_iso(), "asOf": as_of,
        "expectedAcceptanceStocks": 80,
        "ledgerRecordsTotal": len(forecasts), "labelsTotal": len(labels),
        "stageStatus": F.read_json(store.audit / "stage_status.json") if (store.audit / "stage_status.json").exists() else None,
        "collectStatus": F.read_json(store.audit / "collect_status.json") if (store.audit / "collect_status.json").exists() else None,
        "labelStatus": F.read_json(store.audit / "label_status.json") if (store.audit / "label_status.json").exists() else None,
        "progress": progress["counts"],
    }
    F.write_json(store.audit / "reconciliation.json", reconcile)
    return progress