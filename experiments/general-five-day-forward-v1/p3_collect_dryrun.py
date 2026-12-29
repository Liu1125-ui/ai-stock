"""P3 dry-run: exercise real Baostock daily collection in an isolated store, no official ledger/snapshot."""
from __future__ import annotations

import csv
import io
import json
import shutil
import time
from pathlib import Path

import pandas as pd

import fwlib as F
import store as ST
import collector as COL

DRY_ROOT = F.OUT / "dryrun_collect"
AS_OF = "2026-12-18"
TRUNCATE = "2026-12-15"


def _copy_truncated_csv(src: Path, dst: Path):
    dst.parent.mkdir(parents=True, exist_ok=True)
    rows = list(csv.DictReader(io.StringIO(src.read_text(encoding="utf-8"))))
    rows = [r for r in rows if r["date"] <= TRUNCATE]
    out = io.StringIO(newline="")
    w = csv.DictWriter(out, fieldnames=list(rows[0].keys()), lineterminator="\n")
    w.writeheader(); w.writerows(rows)
    dst.write_text(out.getvalue(), encoding="utf-8")


def main():
    t0 = time.time()
    if DRY_ROOT.exists():
        shutil.rmtree(DRY_ROOT)
    prod = ST.ForwardStore(F.OUT)
    dry = ST.ForwardStore(DRY_ROOT, main_ledger_path=DRY_ROOT / "ledger" / "forecast_ledger.jsonl")
    for src in sorted(prod.history_acc.glob("*.csv")):
        _copy_truncated_csv(src, dry.history_acc / src.name)
    for src in sorted(prod.history_ind.glob("*.csv")):
        _copy_truncated_csv(src, dry.history_ind / src.name)
    for p in prod.calendar_dir.iterdir():
        if p.is_file():
            shutil.copyfile(p, dry.calendar_dir / p.name)
    idx = pd.read_csv(prod.index_csv, dtype={"date": str})
    idx = idx[idx["date"] <= TRUNCATE]
    F.write_text(dry.index_csv, idx.to_csv(index=False).replace("\r\n", "\n"))
    COL.seed_industry_base(dry)
    off_before = F.sha256_file(F.MAIN_LEDGER) if F.MAIN_LEDGER.exists() else None
    res = COL.collect_official_day(dry, AS_OF)
    q = F.read_json(dry.snapshot_dir(AS_OF) / "quality.json")
    off_after = F.sha256_file(F.MAIN_LEDGER) if F.MAIN_LEDGER.exists() else None
    report = {
        "status": "P3_DAILY_COLLECT_DRYRUN_OK" if res.get("status") == "COLLECTED" else "FAILED",
        "dryRoot": str(DRY_ROOT), "asOf": AS_OF, "truncatedBefore": TRUNCATE,
        "collectResult": res, "qualitySummary": q["summary"],
        "industryLastDate": q.get("industryLastDate"), "indexLastDate": q.get("indexLastDate"),
        "dryForecastLedgerExists": dry.main_ledger_path.exists(),
        "officialLedgerBefore": off_before, "officialLedgerAfter": off_after,
        "officialLedgerUnchanged": off_before == off_after,
        "elapsedSec": round(time.time() - t0, 2),
        "note": "isolated dry-run only; snapshot mode is collector dry-run, not official acceptance",
    }
    F.write_json(F.OUT / "audit" / "p3_daily_collect_dryrun.json", report)
    print(json.dumps({k: v for k, v in report.items() if k not in ("collectResult",)}, ensure_ascii=False, indent=2))
    if report["status"] != "P3_DAILY_COLLECT_DRYRUN_OK":
        raise SystemExit(1)


if __name__ == "__main__":
    main()