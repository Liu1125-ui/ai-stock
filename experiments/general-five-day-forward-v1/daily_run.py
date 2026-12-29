"""Daily scheduler loop for Phase-7 isolated forward archiving (single instance in Docker)."""
from __future__ import annotations

import argparse
import json
import sys
import time
import traceback

import fwlib as F
import store as ST
import collector as COL
import pipeline as PL
import backup as BK


def _status(store: ST.ForwardStore, obj: dict):
    obj = {"at": F.now_iso(), **obj}
    F.write_json(store.audit / "scheduler_status.json", obj)


def preopen_previous_trading_day(today: str, open_days: list[str]):
    earlier = [d for d in open_days if d < today]
    return earlier[-1] if earlier else None


def run_tick(store: ST.ForwardStore | None = None, now=None):
    store = store or ST.ForwardStore(F.OUT)
    now = now or F.now()
    today = now.date().isoformat()
    hm = (now.hour, now.minute)
    if not store.calendar_latest.exists():
        COL.refresh_calendar(store)
    else:
        marker = store.calendar_dir / f".refresh_{today}"
        if not marker.exists():
            try:
                COL.refresh_calendar(store)
                marker.write_text(F.now_iso(), encoding="utf-8")
            except Exception as cal_exc:
                # Vendor calendar refresh is best-effort once/day; existing verified calendar stays in use.
                F.write_json(store.audit / "calendar_refresh_status.json",
                             {"at": F.now_iso(), "status": "REFRESH_FAILED_KEEP_EXISTING",
                              "error": f"{type(cal_exc).__name__}: {cal_exc}"})
    open_days = store.trading_days()
    is_trading = today in open_days
    actions = []
    try:
        # pre-open commit window on trading day (00:00-09:00)
        if is_trading and hm < (9, 0):
            prev = preopen_previous_trading_day(today, open_days)
            if prev and (store.staging / prev / "stage_manifest.json").exists():
                r = PL.commit_stage(store, prev, enforce_deadline=True)
                actions.append({"action": "commit", "origin": prev, "status": r.get("status")})
        # after 09:00: if previous trading day stage is still uncommitted, record MISSED (no backfill)
        if is_trading and hm >= (9, 0):
            prev = preopen_previous_trading_day(today, open_days)
            if prev and (store.staging / prev / "stage_manifest.json").exists():
                if not (store.staging / prev / "STATUS_COMMITTED.json").exists() and not (store.staging / prev / "STATUS_MISSED.json").exists():
                    r = PL.commit_stage(store, prev, enforce_deadline=True)
                    actions.append({"action": "deadline_check", "origin": prev, "status": r.get("status")})
        # after close: collect -> stage -> mature labels -> progress
        if is_trading and hm >= (16, 30):
            if not store.snapshot_dir(today).exists():
                c = COL.collect_official_day(store, today)
                actions.append({"action": "collect", "origin": today, "status": c.get("status")})
            if store.snapshot_dir(today).exists():
                s = PL.stage_day(store, today)
                actions.append({"action": "stage", "origin": today, "status": s.get("status"),
                                "recordCount": s.get("recordCount"), "skippedCount": s.get("skippedCount"),
                                "rankingPeriodStatus": s.get("rankingPeriodStatus")})
                l = PL.mature_labels(store, today)
                actions.append({"action": "labels", "origin": today, "status": l.get("status"),
                                "due": l.get("dueCount"), "new": l.get("newLabels"), "valid": l.get("validLabels"),
                                "invalid": l.get("invalidLabels")})
                PL.update_progress(store, today)
                if not (store.root / "backups" / "daily" / today / "manifest.json").exists():
                    try:
                        bk = BK.create_daily_backup(store, today)
                        actions.append({"action": "backup", "origin": today, "status": bk.get("status")})
                    except Exception as bk_exc:
                        actions.append({"action": "backup", "origin": today, "status": "ERROR",
                                        "error": f"{type(bk_exc).__name__}: {bk_exc}"})
            else:
                actions.append({"action": "collect", "origin": today, "status": "WAIT_DATA_NOT_READY"})
        if not is_trading:
            actions.append({"action": "non_trading_day", "date": today})
        _status(store, {"status": "OK", "now": now.isoformat(), "tradingDay": is_trading, "actions": actions})
        return {"status": "OK", "now": now.isoformat(), "actions": actions}
    except Exception as exc:
        err = {"status": "ERROR", "now": now.isoformat(), "error": f"{type(exc).__name__}: {exc}",
               "traceback": traceback.format_exc()[-2000:], "actions": actions}
        _status(store, err)
        return err


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--once", action="store_true")
    ap.add_argument("--interval", type=int, default=60)
    args = ap.parse_args()
    store = ST.ForwardStore(F.OUT)
    while True:
        res = run_tick(store)
        print(json.dumps(res, ensure_ascii=False), flush=True)
        if args.once:
            return 0 if res.get("status") == "OK" else 1
        time.sleep(args.interval)


if __name__ == "__main__":
    raise SystemExit(main())