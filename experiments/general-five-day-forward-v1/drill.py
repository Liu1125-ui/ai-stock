"""P5: controlled-clock replay, fault injection, backup/restore and monitor auth tests.

All replay data and ledgers stay under runtime/general-five-day-forward-v1/drill;
the official pre-registered ledger is verified unchanged.
"""
from __future__ import annotations

import base64
import csv
import hashlib
import io
import json
import os
import shutil
import subprocess
import sys
import threading
import time
import urllib.error
import urllib.request
from http.server import ThreadingHTTPServer
from pathlib import Path

import numpy as np
import pandas as pd

import fwlib as F
import store as ST
import collector as COL
import pipeline as PL
import ledger as L
import modeling as M
import monitor as MON

DRILL_ROOT = F.OUT / "drill" / "forward_v1_drill_20260921_20261120"
REPLAY_START = "2026-09-21"
REPLAY_END = "2026-11-20"


def set_clock(iso: str):
    os.environ["FW_NOW"] = iso


def clear_clock():
    os.environ.pop("FW_NOW", None)


def _file_hash_or_none(path: Path):
    return F.sha256_file(path) if path.exists() else None


def run_replay():
    prod = ST.ForwardStore(F.OUT)
    drill = ST.ForwardStore(DRILL_ROOT, main_ledger_path=DRILL_ROOT / "ledger" / "forecast_ledger.jsonl")
    official_before = _file_hash_or_none(F.MAIN_LEDGER)
    open_days = prod.trading_days()
    replay_days = [d for d in open_days if REPLAY_START <= d <= REPLAY_END]
    if len(replay_days) < 15:
        raise RuntimeError(f"replay days <15: {len(replay_days)}")
    # first calendar-fixed weekly anchors under replay
    anchor_dates = replay_days[::5]
    summary = {"replayStart": replay_days[0], "replayEnd": replay_days[-1], "replayDays": len(replay_days),
               "replayDates": replay_days, "expectedWeeklyAnchors": anchor_dates,
               "snapshotStatuses": [], "stages": [], "commits": [], "labels": []}
    for i, d in enumerate(replay_days):
        next_td = open_days[open_days.index(d) + 1]
        set_clock(f"{d}T16:40:00+08:00")
        man = COL.create_replay_snapshot(drill, prod, d)
        if isinstance(man, dict) and man.get("status") == "SKIPPED_NON_TRADING_DAY":
            summary["snapshotStatuses"].append({"date": d, "status": man["status"]})
            continue
        # stage at 16:50
        set_clock(f"{d}T16:50:00+08:00")
        st = PL.stage_day(drill, d)
        summary["stages"].append({"origin": d, "status": st.get("status"), "records": st.get("recordCount"),
                                  "skipped": st.get("skippedCount"), "caps": st.get("capabilityCounts"),
                                  "rankingPeriodStatus": st.get("rankingPeriodStatus")})
        # commit next trading day 08:30 (pre-open window)
        set_clock(f"{next_td}T08:30:00+08:00")
        cm = PL.commit_stage(drill, d, enforce_deadline=True)
        summary["commits"].append({"origin": d, "commitClock": f"{next_td}T08:30:00+08:00",
                                   "status": cm.get("status"), "records": cm.get("recordCount")})
        if cm.get("status") != "COMMITTED":
            raise RuntimeError(f"replay commit failed {d}: {cm}")
        # labels mature on snapshot d at 17:00
        set_clock(f"{d}T17:00:00+08:00")
        lb = PL.mature_labels(drill, d)
        summary["labels"].append({"asOf": d, "new": lb.get("newLabels"), "valid": lb.get("validLabels"),
                                  "invalid": lb.get("invalidLabels"), "due": lb.get("dueCount")})
        PL.update_progress(drill, d, extra={"replay": True})
    clear_clock()
    official_after = _file_hash_or_none(F.MAIN_LEDGER)
    # inspect records
    forecasts = L.read_ledger_strict(drill.main_ledger_path, drill.ledger_faults)
    labels = L.read_ledger_strict(drill.label_ledger, drill.ledger_faults)
    weekly_dates = sorted({r["origin"] for r in forecasts if r["capability"] == "relativeStrength"})
    first_origin = replay_days[0]
    first_label_end = F.trading_day_offset(first_origin, open_days, 5)
    labels_crossing_holiday = 0
    for r in forecasts:
        if r["capability"] != "interval80":
            continue
        sessions = [d for d in open_days if r["origin"] < d <= r["labelEnd"]]
        if any("2026-10-01" <= d <= "2026-10-08" for d in sessions):
            labels_crossing_holiday += 1
    summary.update({
        "status": "REPLAY_COMPLETED",
        "forecastRecords": len(forecasts), "labelRecords": len(labels),
        "labelsValid": sum(1 for r in labels if r.get("labelStatus") == "VALID"),
        "labelsInvalid": sum(1 for r in labels if r.get("labelStatus") != "VALID"),
        "weeklyAnchorDates": weekly_dates, "weeklyWindows": sum(1 for r in forecasts if r["capability"] == "relativeStrength"),
        "firstMaturityDate": first_label_end,
        "firstMaturityObserved": any(r["labelEnd"] == first_label_end for r in labels),
        "holiday20261001to1008Skipped": all(d not in replay_days for d in open_days if "2026-10-01" <= d <= "2026-10-08"),
        "calendarDatesInHolidayGap": [d for d in ["2026-10-01", "2026-10-02", "2026-10-05", "2026-10-06", "2026-10-07", "2026-10-08"] if d not in replay_days],
        "labelsCrossingHolidayCount": labels_crossing_holiday,
        "overlappingWindows": True,
        "officialLedgerPath": str(F.MAIN_LEDGER), "officialLedgerBefore": official_before,
        "officialLedgerAfter": official_after, "officialLedgerUnchanged": official_before == official_after,
        "drillForecastLedger": str(drill.main_ledger_path), "drillLabelLedger": str(drill.label_ledger),
        "drillForecastLedgerSha256": F.sha256_file(drill.main_ledger_path),
        "drillLabelLedgerSha256": F.sha256_file(drill.label_ledger),
        "mode": "replay_isolated",
        "notOfficialAcceptance": True,
    })
    F.write_json(DRILL_ROOT / "replay_summary.json", summary)
    return drill, summary


def _clone_minimal_for_collect(src: ST.ForwardStore, dst_root: Path, as_of: str):
    dst = ST.ForwardStore(dst_root, main_ledger_path=dst_root / "ledger" / "forecast_ledger.jsonl")
    for sub in ("history/acceptance", "history/industry_stocks"):
        s = src.data / sub
        d = dst.data / sub
        d.mkdir(parents=True, exist_ok=True)
        for p in s.glob("*.csv"):
            shutil.copyfile(p, d / p.name)
    # Drill replay stores have no industry-stock histories; seed from read-only production history <= as_of.
    if len(list(dst.history_ind.glob("*.csv"))) == 0:
        prod_ind = ST.ForwardStore(F.OUT).history_ind
        for p in sorted(prod_ind.glob("*.csv")):
            rows = list(csv.DictReader(io.StringIO(p.read_text(encoding="utf-8"))))
            rows = [r for r in rows if r["date"] <= as_of]
            out = io.StringIO(newline="")
            w = csv.DictWriter(out, fieldnames=list(rows[0].keys()), lineterminator="\n")
            w.writeheader(); w.writerows(rows)
            F.write_text(dst.history_ind / p.name, out.getvalue())
    shutil.copyfile(src.index_csv, dst.index_csv)
    for p in src.calendar_dir.iterdir():
        if p.is_file():
            shutil.copyfile(p, dst.calendar_dir / p.name)
    # copy industry latest version directory referenced by pointer
    ptr = F.read_json(src.industry_latest)
    act = ptr["activeDir"]
    sdir = src.industry_dir / act
    ddir = dst.industry_dir / act
    ddir.mkdir(parents=True, exist_ok=True)
    for p in sdir.glob("*"):
        if p.is_file():
            shutil.copyfile(p, ddir / p.name)
    F.write_json(dst.industry_latest, ptr)
    return dst


def run_fault_tests(drill: ST.ForwardStore, replay_summary: dict):
    fault_root = DRILL_ROOT / "fault_tests"
    if fault_root.exists():
        shutil.rmtree(fault_root)
    fault_root.mkdir(parents=True)
    tests = {}

    # 1 network failure: no stale-price snapshot, no forecast, retryable error
    try:
        now_fail = "2026-11-23"
        store_net = _clone_minimal_for_collect(drill, fault_root / "netfail_store", now_fail)
        orig_batch_fetch = COL.fetch_stocks_batch
        orig_index_fetch = COL.fetch_index_to_file

        acc_codes = {m["stock"] for m in COL.accepted_stocks()}

        def fail_batch(stocks, *a, **k):
            return {s: ({"ok": False, "stock": s, "error": "SIMULATED_NETWORK_TIMEOUT"}
                        if s in acc_codes else {"ok": True, "stock": s, "rows": 0, "simulated": True})
                    for s in stocks}

        def fail_index(*a, **k):
            return {"ok": False, "error": "SIMULATED_NETWORK_TIMEOUT"}

        COL.fetch_stocks_batch = fail_batch
        COL.fetch_index_to_file = fail_index
        try:
            set_clock(f"{now_fail}T16:40:00+08:00")
            raised = None
            try:
                COL.collect_official_day(store_net, now_fail)
            except Exception as exc:
                raised = f"{type(exc).__name__}: {exc}"
        finally:
            COL.fetch_stocks_batch = orig_batch_fetch
            COL.fetch_index_to_file = orig_index_fetch
            clear_clock()
        tests["network_failure_no_stale_prediction"] = {
            "ok": raised is not None and "ACCEPTANCE_FETCH_FAILED" in raised
                  and not store_net.snapshot_dir(now_fail).exists()
                  and not store_net.main_ledger_path.exists(),
            "raised": raised, "snapshotExists": store_net.snapshot_dir(now_fail).exists(),
            "ledgerExists": store_net.main_ledger_path.exists(),
            "detail": "all fetches fail -> no snapshot/forecast; no old-price substitution; retryable status recorded",
        }
    except Exception as exc:
        tests["network_failure_no_stale_prediction"] = {"ok": False, "error": f"{type(exc).__name__}: {exc}"}

    # 2 rate limit / timeout backoff: worker fails N times, retries observed
    try:
        attempts = {"n": 0}
        orig_worker = COL._run_worker

        def fake_worker(args, timeout=240):
            attempts["n"] += 1
            return {"ok": False, "error": "SIMULATED_RATE_LIMIT_TIMEOUT"}

        COL._run_worker = fake_worker
        # avoid long sleeps in test by monkeypatching time.sleep? sleep is acceptable 1.5+3.5=5s
        try:
            out = fault_root / "retry_test.csv"
            r = COL.fetch_stock_to_file("SH600000", "2026-11-01", "2026-11-23", out, retries=3)
        finally:
            COL._run_worker = orig_worker
        tests["rate_limit_or_timeout_backoff"] = {
            "ok": (not r.get("ok")) and attempts["n"] == 3 and not out.exists(),
            "attempts": attempts["n"], "error": r.get("error"),
        }
    except Exception as exc:
        tests["rate_limit_or_timeout_backoff"] = {"ok": False, "error": f"{type(exc).__name__}: {exc}"}

    # 3 half-line evidence + backup restore
    try:
        base = L.read_ledger_strict(drill.main_ledger_path, drill.ledger_faults)
        backup = fault_root / "ledger_backup.jsonl"
        shutil.copyfile(drill.main_ledger_path, backup)
        backup_sha = F.sha256_file(backup)
        corrupt = fault_root / "half_line_ledger.jsonl"
        corrupt.write_bytes(backup.read_bytes() + b'{"recordId":"partial-no-newline"')
        fault_dir = fault_root / "half_faults"
        raised = None
        try:
            L.read_ledger_strict(corrupt, fault_dir)
        except Exception as exc:
            raised = f"{type(exc).__name__}: {exc}"
        evidence_files = list(fault_dir.glob("*")) if fault_dir.exists() else []
        restored = fault_root / "restored_ledger.jsonl"
        shutil.copyfile(backup, restored)
        restored_recs = L.read_ledger_strict(restored, fault_dir)
        tests["half_line_evidence_and_backup_restore"] = {
            "ok": raised is not None and "HALF_LINE" in raised and len(evidence_files) == 1
                  and F.sha256_file(restored) == backup_sha and len(restored_recs) == len(base),
            "raised": raised, "evidenceFiles": [p.name for p in evidence_files],
            "backupSha256": backup_sha, "restoredSha256": F.sha256_file(restored),
            "recordCountBefore": len(base), "recordCountRestored": len(restored_recs),
        }
    except Exception as exc:
        tests["half_line_evidence_and_backup_restore"] = {"ok": False, "error": f"{type(exc).__name__}: {exc}"}

    # 4 dual instance concurrency: exactly one line
    try:
        dual_ledger = fault_root / "dual_ledger.jsonl"
        code = (
            "import sys, json; sys.path.insert(0, r'" + str(F.CODE_ROOT) + "');"
            "import fwlib as F, ledger as L;"
            "rec={'recordId':'dual-test-1','capability':'test','stock':'TEST','origin':'2026-11-20',"
            "'generatedAt':F.now_iso(),'prediction':{'x':1},'mode':'fault_test'};"
            "rec['contentHash']=L.content_hash(rec);"
            "res=L.append_records(r'" + str(dual_ledger) + "', [rec], retry_seconds=20);"
            "print(json.dumps(res))"
        )
        procs = [subprocess.Popen([sys.executable, "-c", code], stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                                  text=True, cwd=str(F.CODE_ROOT)) for _ in range(2)]
        outs = [p.communicate(timeout=60) for p in procs]
        recs = L.read_ledger_strict(dual_ledger, fault_root / "dual_faults")
        tests["dual_instance_concurrency_single_line"] = {
            "ok": all(p.returncode == 0 for p in procs) and len(recs) == 1,
            "returnCodes": [p.returncode for p in procs],
            "stdout": [o[0].strip() for o in outs], "stderr": [o[1][-200:] for o in outs],
            "ledgerLines": len(recs),
        }
    except Exception as exc:
        tests["dual_instance_concurrency_single_line"] = {"ok": False, "error": f"{type(exc).__name__}: {exc}"}

    # 5 disk full during fsync: failure surfaces, file remains parseable, retry idempotent
    try:
        from unittest.mock import patch
        disk_ledger = fault_root / "diskfull_ledger.jsonl"
        rec = {"recordId": "diskfull-1", "capability": "test", "stock": "TEST", "origin": "2026-11-20",
               "generatedAt": F.now_iso(), "prediction": {"x": 2}, "mode": "fault_test"}
        rec["contentHash"] = L.content_hash(rec)
        raised = None
        with patch.object(L.os, "fsync", side_effect=OSError(28, "No space left on device")):
            try:
                L.append_records(disk_ledger, [rec])
            except Exception as exc:
                raised = f"{type(exc).__name__}: {exc}"
        after_fail = L.read_ledger_strict(disk_ledger, fault_root / "disk_faults") if disk_ledger.exists() else []
        res_retry = L.append_records(disk_ledger, [rec])
        final = L.read_ledger_strict(disk_ledger, fault_root / "disk_faults")
        tests["disk_full_fsync_failure_idempotent"] = {
            "ok": raised is not None and "No space left" in raised and len(final) == 1
                  and (len(after_fail) in (0, 1)) and res_retry["total"] == 1,
            "raised": raised, "afterFailLines": len(after_fail), "retry": res_retry, "finalLines": len(final),
            "note": "if line reached disk before fsync error, strict parse still valid and retry skips same content; no half line",
        }
    except Exception as exc:
        tests["disk_full_fsync_failure_idempotent"] = {"ok": False, "error": f"{type(exc).__name__}: {exc}"}

    # 6 state store / DB unavailable (no business database dependency by design)
    try:
        blocker = fault_root / "not_a_directory"
        blocker.write_text("x", encoding="utf-8")
        bad_parent = blocker / "sub"
        rec = {"recordId": "dbdown-1", "capability": "test", "stock": "TEST", "origin": "2026-11-20",
               "generatedAt": F.now_iso(), "prediction": {"x": 3}, "mode": "fault_test"}
        rec["contentHash"] = L.content_hash(rec)
        raised = None
        try:
            L.append_records(bad_parent / "ledger.jsonl", [rec])
        except Exception as exc:
            raised = f"{type(exc).__name__}: {exc}"
        tests["database_or_state_store_unavailable"] = {
            "ok": raised is not None,
            "raised": raised, "databaseDependency": "none: isolated pipeline uses immutable files/JSONL only; state store path failure tested",
        }
    except Exception as exc:
        tests["database_or_state_store_unavailable"] = {"ok": False, "error": f"{type(exc).__name__}: {exc}"}

    # 7 clock skew: commit after 09:00 -> MISSED, no ledger change
    try:
        temp_root = fault_root / "clock_skew_store"
        temp = ST.ForwardStore(temp_root, main_ledger_path=temp_root / "ledger" / "forecast_ledger.jsonl")
        # copy calendar, ledger, snapshot and staging for last replay day
        for p in drill.calendar_dir.iterdir():
            if p.is_file():
                shutil.copyfile(p, temp.calendar_dir / p.name)
        temp.main_ledger_path.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(drill.main_ledger_path, temp.main_ledger_path)
        last_origin = replay_summary["replayDates"][-1]
        snap_src = drill.snapshot_dir(last_origin)
        snap_dst = temp.snapshot_dir(last_origin)
        shutil.copytree(snap_src, snap_dst)
        stage_src = drill.staging / last_origin
        stage_dst = temp.staging / last_origin
        shutil.copytree(stage_src, stage_dst)
        for name in ("STATUS_COMMITTED.json", "STATUS_MISSED.json"):
            (stage_dst / name).unlink(missing_ok=True)
        before_sha = F.sha256_file(temp.main_ledger_path)
        next_td = F.trading_day_offset.__self__ if False else None
        open_days = drill.trading_days()
        next_td = open_days[open_days.index(last_origin) + 1]
        set_clock(f"{next_td}T09:01:00+08:00")
        res = PL.commit_stage(temp, last_origin, enforce_deadline=True)
        clear_clock()
        tests["clock_skew_deadline_missed_no_backfill"] = {
            "ok": res.get("status") == "MISSED" and F.sha256_file(temp.main_ledger_path) == before_sha
                  and (stage_dst / "STATUS_MISSED.json").exists(),
            "result": res.get("status"), "nextTradingDay": next_td, "clock": f"{next_td}T09:01:00+08:00",
            "ledgerUnchanged": F.sha256_file(temp.main_ledger_path) == before_sha,
        }
    except Exception as exc:
        tests["clock_skew_deadline_missed_no_backfill"] = {"ok": False, "error": f"{type(exc).__name__}: {exc}"}

    # 8 frozen model hash tamper gate
    try:
        import tempfile
        copy_root = fault_root / "model_copy"
        shutil.copytree(M.MODEL_ROOT, copy_root / "frozen-v1")
        shutil.copyfile(M.MANIFEST_PATH, copy_root / "model_manifest.json")
        shutil.copyfile(M.LOCK_PATH, copy_root / "model_lock.json")
        old_root, old_manifest, old_lock = M.MODEL_ROOT, M.MANIFEST_PATH, M.LOCK_PATH
        M.MODEL_ROOT = copy_root / "frozen-v1"
        M.MANIFEST_PATH = copy_root / "model_manifest.json"
        M.LOCK_PATH = copy_root / "model_lock.json"
        try:
            M.load_manifest()
            tamper = M.MODEL_ROOT / "interval80" / "lower_q10.txt"
            data = tamper.read_bytes()
            tamper.write_bytes(data[:-1] + (b"X" if data[-1:] != b"X" else b"Y"))
            raised = None
            try:
                M.load_manifest()
            except Exception as exc:
                raised = f"{type(exc).__name__}: {exc}"
        finally:
            M.MODEL_ROOT, M.MANIFEST_PATH, M.LOCK_PATH = old_root, old_manifest, old_lock
        tests["model_hash_tamper_gate"] = {"ok": raised is not None and "FROZEN_MODEL_HASH_MISMATCH" in raised,
                                            "raised": raised}
    except Exception as exc:
        tests["model_hash_tamper_gate"] = {"ok": False, "error": f"{type(exc).__name__}: {exc}"}

    # 9 industry reference stale gate
    try:
        temp_root = fault_root / "stale_store"
        temp = ST.ForwardStore(temp_root, main_ledger_path=temp_root / "ledger" / "forecast_ledger.jsonl")
        last_origin = replay_summary["replayDates"][-1]
        src_snap = drill.snapshot_dir(last_origin)
        stale_id = "stale-test"
        dst_snap = temp.snapshot_dir(stale_id)
        shutil.copytree(src_snap, dst_snap)
        q = F.read_json(dst_snap / "quality.json"); q["industryCoversAsOf"] = False
        F.write_json(dst_snap / "quality.json", q)
        man = F.read_json(dst_snap / "manifest.json")
        man["files"]["quality.json"]["sha256"] = F.sha256_file(dst_snap / "quality.json")
        man["files"]["quality.json"]["bytes"] = (dst_snap / "quality.json").stat().st_size
        man["snapshotId"] = stale_id; man["dataAsOf"] = last_origin
        sh = dict(man); sh.pop("snapshotHash", None); man["snapshotHash"] = F.sha256_text(F.canonical_json(sh))
        F.write_json(dst_snap / "manifest.json", man)
        raised = None
        try:
            PL.stage_day(temp, stale_id)
        except Exception as exc:
            raised = f"{type(exc).__name__}: {exc}"
        tests["industry_reference_stale_gate"] = {
            "ok": raised is not None and "INDUSTRY_REFERENCE_STALE" in raised, "raised": raised,
        }
    except Exception as exc:
        tests["industry_reference_stale_gate"] = {"ok": False, "error": f"{type(exc).__name__}: {exc}"}

    # 10 vendor revision ledger preserves original values + forecast ledger immutable
    try:
        sample = sorted((drill.history_acc).glob("*.csv"))[0]
        old_text = sample.read_text(encoding="utf-8")
        rows = list(csv.DictReader(io.StringIO(old_text)))
        target = rows[-25]
        changed = dict(target); changed["close"] = str(float(changed["close"]) * 1.01)
        new_rows = []
        for r in rows:
            new_rows.append(changed if r["date"] == target["date"] else r)
        buf = io.StringIO(newline="")
        w = csv.DictWriter(buf, fieldnames=list(rows[0].keys()), lineterminator="\n"); w.writeheader(); w.writerows(new_rows)
        rev_path = fault_root / "revision_test.jsonl"
        forecast_hash_before = _file_hash_or_none(drill.main_ledger_path)
        merged, info = ST.merge_canonical_history(old_text, buf.getvalue(), stock=sample.stem,
                                                  observed_at="2026-11-20T18:00:00+08:00",
                                                  revisions_path=rev_path)
        revs = [json.loads(l) for l in rev_path.read_text(encoding="utf-8").splitlines() if l.strip()]
        tests["vendor_revision_preserves_original_and_forecast"] = {
            "ok": info["revisionCount"] == 1 and len(revs) == 1 and revs[0]["old"]["close"] == target["close"]
                  and revs[0]["new"]["close"] == changed["close"] and revs[0]["observedAt"] == "2026-11-20T18:00:00+08:00"
                  and _file_hash_or_none(drill.main_ledger_path) == forecast_hash_before,
            "revisionCount": info["revisionCount"], "revision": revs[0] if revs else None,
            "forecastLedgerUnchanged": _file_hash_or_none(drill.main_ledger_path) == forecast_hash_before,
        }
    except Exception as exc:
        tests["vendor_revision_preserves_original_and_forecast"] = {"ok": False, "error": f"{type(exc).__name__}: {exc}"}

    # 11 monitor admin auth + no model scores
    try:
        # ensure production progress exists (operational only)
        prod = ST.ForwardStore(F.OUT)
        PL.update_progress(prod, "2026-12-18", extra={"monitor_auth_test": True})
        os.environ["FW_MONITOR_ADMIN_USER"] = "admin"
        os.environ["FW_MONITOR_ADMIN_PASSWORD"] = "test-admin-password-123"
        srv = ThreadingHTTPServer(("127.0.0.1", 0), MON.Handler)
        port = srv.server_address[1]
        th = threading.Thread(target=srv.serve_forever, daemon=True); th.start()

        def fetch(path, user=None, pw=None):
            url = f"http://127.0.0.1:{port}{path}"
            req = urllib.request.Request(url)
            if user is not None:
                token = base64.b64encode(f"{user}:{pw}".encode()).decode()
                req.add_header("Authorization", f"Basic {token}")
            try:
                with urllib.request.urlopen(req, timeout=5) as resp:
                    return resp.status, resp.read().decode("utf-8", errors="replace")
            except urllib.error.HTTPError as exc:
                return exc.code, exc.read().decode("utf-8", errors="replace")

        s_health, b_health = fetch("/healthz")
        s_unauth, _ = fetch("/")
        s_normal, _ = fetch("/", "normaluser", "normalpass")
        s_admin, b_admin = fetch("/", "admin", "test-admin-password-123")
        srv.shutdown(); srv.server_close()
        forbidden_tokens = ["RankIC", "Rank IC", "Brier", "LogLoss", "MSE", "MAE", "AUC"]
        tests["monitor_admin_auth_and_no_model_scores"] = {
            "ok": s_health == 200 and s_unauth == 401 and s_normal == 403 and s_admin == 200
                  and not any(t in b_admin for t in forbidden_tokens),
            "healthStatus": s_health, "unauthStatus": s_unauth, "normalUserStatus": s_normal,
            "adminStatus": s_admin, "containsModelScores": any(t in b_admin for t in forbidden_tokens),
        }
    except Exception as exc:
        tests["monitor_admin_auth_and_no_model_scores"] = {"ok": False, "error": f"{type(exc).__name__}: {exc}"}

    # 12 backup/restore copies hashes
    try:
        bdir = fault_root / "backup_restore"
        bdir.mkdir(parents=True)
        for name, src in (("forecast_ledger.jsonl", drill.main_ledger_path), ("label_ledger.jsonl", drill.label_ledger)):
            shutil.copyfile(src, bdir / name)
        h1 = {p.name: F.sha256_file(p) for p in bdir.iterdir()}
        rdir = fault_root / "restored_copy"
        rdir.mkdir()
        for p in bdir.iterdir():
            shutil.copyfile(p, rdir / p.name)
        h2 = {p.name: F.sha256_file(p) for p in rdir.iterdir()}
        rec1 = L.read_ledger_strict(drill.main_ledger_path, drill.ledger_faults)
        rec2 = L.read_ledger_strict(rdir / "forecast_ledger.jsonl", drill.ledger_faults)
        tests["backup_restore_hash_and_count_match"] = {
            "ok": h1 == h2 and len(rec1) == len(rec2), "hashesBefore": h1, "hashesAfter": h2,
            "forecastCount": len(rec1),
        }
    except Exception as exc:
        tests["backup_restore_hash_and_count_match"] = {"ok": False, "error": f"{type(exc).__name__}: {exc}"}

    report = {"generatedAt": F.now_iso(), "allFaultTestsPassed": all(v.get("ok") for v in tests.values()),
              "tests": tests}
    F.write_json(fault_root / "fault_test_report.json", report)
    return report


def main():
    t0 = time.time()
    if not (F.OUT / "data" / "snapshots" / "bootstrap-2026-12-19").exists():
        raise RuntimeError("bootstrap snapshot missing; run P3 bootstrap first")
    if "--fault-tests-only" in sys.argv:
        summary_path = DRILL_ROOT / "replay_summary.json"
        if not summary_path.exists():
            raise RuntimeError("replay_summary.json missing; run full drill first")
        drill = ST.ForwardStore(DRILL_ROOT, main_ledger_path=DRILL_ROOT / "ledger" / "forecast_ledger.jsonl")
        replay_summary = F.read_json(summary_path)
    else:
        drill, replay_summary = run_replay()
    fault_report = run_fault_tests(drill, replay_summary)
    report = {
        "schemaVersion": 1, "generatedAt": F.now_iso(),
        "status": "DRILL_PASSED" if (replay_summary["status"] == "REPLAY_COMPLETED"
                                     and replay_summary["officialLedgerUnchanged"]
                                     and fault_report["allFaultTestsPassed"])
                  else "DRILL_FAILED",
        "replay": replay_summary, "faultTests": fault_report,
        "modelUsedReadOnly": str(M.MODEL_ROOT),
        "drillRoot": str(DRILL_ROOT),
        "elapsedSec": round(time.time() - t0, 2),
    }
    F.write_json(F.OUT / "drill" / "drill_report.json", report)
    print(json.dumps({"status": report["status"], "replayDays": replay_summary["replayDays"],
                      "forecastRecords": replay_summary["forecastRecords"],
                      "labelRecords": replay_summary["labelRecords"],
                      "weeklyWindows": replay_summary["weeklyWindows"],
                      "firstMaturityObserved": replay_summary["firstMaturityObserved"],
                      "faultTestsPassed": fault_report["allFaultTestsPassed"],
                      "faultTestFailures": [k for k, v in fault_report["tests"].items() if not v.get("ok")],
                      "elapsedSec": report["elapsedSec"]}, ensure_ascii=False, indent=2))
    if report["status"] != "DRILL_PASSED":
        raise SystemExit(1)


if __name__ == "__main__":
    main()