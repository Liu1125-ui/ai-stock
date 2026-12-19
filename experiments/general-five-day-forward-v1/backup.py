"""Read-only daily backup and full zip backup with sha256/count manifest."""
from __future__ import annotations

import argparse
import json
import shutil
import zipfile
from datetime import datetime
from pathlib import Path

import fwlib as F
import store as ST

BACKUP_VERSION = "forward-v1-backup-1"


def _copytree_files(src: Path, dst: Path):
    if not src.exists():
        return 0
    n = 0
    for p in sorted(src.rglob("*")):
        if p.is_file():
            rel = p.relative_to(src)
            q = dst / rel
            q.parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(p, q)
            n += 1
    return n


def critical_state(store: ST.ForwardStore):
    """Paths outside OUT (main ledger) plus mutable/immutable OUT files for hashing."""
    return {
        "mainLedger": store.main_ledger_path,
        "ledgerDir": store.ledger_dir,
        "history": store.data / "history",
        "snapshots": store.snapshots,
        "staging": store.staging,
        "monitor": store.monitor,
        "industryLatest": store.industry_latest,
        "industryDir": store.industry_dir,
        "calendarLatest": store.calendar_latest,
        "calendarDir": store.calendar_dir,
        "modelManifest": F.OUT / "models" / "model_manifest.json",
        "modelLock": F.OUT / "models" / "model_lock.json",
        "protocolAddendum": F.OUT / "protocol" / "protocol_addendum.json",
    }


def state_hash_counts(store: ST.ForwardStore):
    items = {}
    for name, p in critical_state(store).items():
        p = Path(p)
        if not p.exists():
            items[name] = {"exists": False, "files": 0, "bytes": 0, "sha256": None}
            continue
        if p.is_file():
            items[name] = {"exists": True, "files": 1, "bytes": p.stat().st_size, "sha256": F.sha256_file(p)}
        else:
            files = sorted(x for x in p.rglob("*") if x.is_file())
            h = F.sha256_bytes(b"".join(F.sha256_file(x).encode() + x.relative_to(p).as_posix().encode() for x in files))
            items[name] = {"exists": True, "files": len(files), "bytes": sum(x.stat().st_size for x in files),
                           "sha256": h, "path": str(p)}
    return items


def create_daily_backup(store: ST.ForwardStore, day: str | None = None, force=False):
    day = day or F.now().date().isoformat()
    bdir = store.root / "backups" / "daily" / day
    if bdir.exists() and (bdir / "manifest.json").exists() and not force:
        return {"status": "ALREADY_EXISTS", "path": str(bdir), "day": day}
    if bdir.exists() and force:
        shutil.rmtree(bdir)
    bdir.mkdir(parents=True, exist_ok=True)
    # Copy append-only ledgers and small pointers read-only for restore; full state is hashed below.
    if store.main_ledger_path.exists():
        shutil.copyfile(store.main_ledger_path, bdir / "forecast_ledger.jsonl")
    if store.label_ledger.exists():
        shutil.copyfile(store.label_ledger, bdir / "label_ledger.jsonl")
    if store.label_revisions.exists():
        shutil.copyfile(store.label_revisions, bdir / "label_revisions.jsonl")
    if store.monitor.exists():
        _copytree_files(store.monitor, bdir / "monitor")
    for ptr in (store.calendar_latest, store.industry_latest):
        if ptr.exists():
            (bdir / "pointers").mkdir(parents=True, exist_ok=True)
            shutil.copyfile(ptr, bdir / "pointers" / ptr.name)
    state = state_hash_counts(store)
    manifest = {
        "backupVersion": BACKUP_VERSION, "day": day, "createdAt": F.now_iso(),
        "kind": "daily_readonly_backup", "stateHashes": state,
        "copiedFiles": sorted(p.relative_to(bdir).as_posix() for p in bdir.rglob("*") if p.is_file()),
    }
    F.write_text(bdir / "manifest.json", json.dumps(manifest, ensure_ascii=False, indent=2))
    return {"status": "CREATED", "path": str(bdir), "day": day,
            "stateEntries": len(state), "manifestSha256": F.sha256_file(bdir / "manifest.json")}


def create_full_backup(store: ST.ForwardStore, stamp: str | None = None):
    stamp = stamp or F.now().strftime("%Y%m%d-%H%M%S")
    out_dir = store.root / "backups" / "full"
    out_dir.mkdir(parents=True, exist_ok=True)
    zpath = out_dir / f"full-{stamp}.zip"
    tmp = zpath.with_suffix(".tmp")
    included = []
    root_files = [
        F.OUT / "models" / "model_manifest.json", F.OUT / "models" / "model_lock.json",
        F.OUT / "models" / "reload_reproduction_report.json",
        F.OUT / "protocol" / "protocol_addendum.json", F.OUT / "protocol" / "protocol_checks.json",
        F.OUT / "protocol" / "input_manifest.json", F.OUT / "protocol" / "synthetic_test_report.json",
    ]
    with zipfile.ZipFile(tmp, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=6) as z:
        # runtime subtree that is mutable and required to restore the archive
        for sub in ["data/history", "data/snapshots", "data/calendar", "data/industry", "staging", "ledgers", "monitor", "audit"]:
            src = F.OUT / sub
            if src.exists():
                for p in sorted(src.rglob("*")):
                    if p.is_file() and "fault_tests" not in p.parts and "drill" not in p.parts and "faults" not in p.parts:
                        arc = f"runtime/general-five-day-forward-v1/{p.relative_to(F.OUT).as_posix()}"
                        z.write(p, arc); included.append(arc)
        for p in root_files:
            if p.exists():
                arc = p.relative_to(F.OUT.parent.parent).as_posix()
                z.write(p, arc); included.append(arc)
        if store.main_ledger_path.exists():
            z.write(store.main_ledger_path, "runtime/general-five-day-round6-20261218/forward_archive/forecast_ledger.jsonl")
            included.append("runtime/general-five-day-round6-20261218/forward_archive/forecast_ledger.jsonl")
        state = state_hash_counts(store)
        z.writestr("backup_manifest.json", json.dumps({
            "backupVersion": BACKUP_VERSION, "createdAt": F.now_iso(), "kind": "full_zip",
            "includedFiles": len(included), "stateHashes": state,
            "mainLedgerRecords": sum(1 for ln in store.main_ledger_path.read_text(encoding="utf-8").splitlines() if ln.strip()) if store.main_ledger_path.exists() else 0,
        }, ensure_ascii=False, indent=2))
    tmp.replace(zpath)
    report = {"status": "CREATED", "path": str(zpath), "sha256": F.sha256_file(zpath), "bytes": zpath.stat().st_size,
              "includedFiles": len(included), "createdAt": F.now_iso()}
    F.write_json(out_dir / f"full-{stamp}.manifest.json", report)
    return report


def verify_full_backup(zpath: Path, report_path: Path | None = None):
    with zipfile.ZipFile(zpath) as z:
        bad = z.testzip()
        manifest = json.loads(z.read("backup_manifest.json").decode("utf-8"))
        names = set(z.namelist())
        return {
            "ok": bad is None,
            "zipTestFirstBad": bad,
            "sha256": F.sha256_file(zpath),
            "entries": len(names),
            "hasBackupManifest": "backup_manifest.json" in names,
            "includedFiles": manifest.get("includedFiles"),
            "mainLedgerRecords": manifest.get("mainLedgerRecords"),
            "stateEntries": len(manifest.get("stateHashes", {})),
        }


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--full", action="store_true")
    ap.add_argument("--verify", default=None)
    args = ap.parse_args()
    store = ST.ForwardStore(F.OUT)
    if args.verify:
        print(json.dumps(verify_full_backup(Path(args.verify)), ensure_ascii=False, indent=2))
    elif args.full:
        print(json.dumps(create_full_backup(store), ensure_ascii=False, indent=2))
    else:
        print(json.dumps(create_daily_backup(store), ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()