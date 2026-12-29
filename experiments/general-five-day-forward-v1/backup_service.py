"""Container backup loop: daily read-only backup + weekly full zip (no model scores)."""
from __future__ import annotations

import argparse
import json
import time

import fwlib as F
import store as ST
import backup as BK


def tick(store: ST.ForwardStore):
    now = F.now()
    today = now.date().isoformat()
    out = []
    if now.hour >= 17:
        r = BK.create_daily_backup(store, today)
        out.append({"job": "daily", **r})
        if now.weekday() == 6 and now.hour == 17:
            stamp = now.strftime("%Y%m%d")
            z = store.root / "backups" / "full" / f"full-{stamp}.zip"
            if not z.exists():
                out.append({"job": "full", **BK.create_full_backup(store, stamp=stamp)})
    return out


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--interval", type=int, default=1800)
    ap.add_argument("--once", action="store_true")
    args = ap.parse_args()
    store = ST.ForwardStore(F.OUT)
    while True:
        try:
            out = tick(store)
            print(json.dumps({"at": F.now_iso(), "actions": out}, ensure_ascii=False), flush=True)
        except Exception as exc:
            print(json.dumps({"at": F.now_iso(), "error": f"{type(exc).__name__}: {exc}"}, ensure_ascii=False), flush=True)
        if args.once:
            return 0
        time.sleep(args.interval)


if __name__ == "__main__":
    raise SystemExit(main())