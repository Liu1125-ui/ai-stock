"""Container entry check: validate immutable hashes and required paths without writing formal data."""
from __future__ import annotations

import argparse
import json
import os
import sys

import fwlib as F
import modeling as M
import store as ST

EXPECTED_PROTOCOL_ADDENDUM_SHA256 = "815603849fac88089ff730135853978b9d772d1982183e61f0ed274c974b9a97"


def check():
    store = ST.ForwardStore(F.OUT)
    manifest, lock = M.load_manifest()
    F.ensure_pre_reg_unchanged()
    fwd_plan_sha = F.sha256_file(F.FORWARD_PLAN)
    if fwd_plan_sha != F.FORWARD_PLAN_SHA256:
        raise RuntimeError("FROZEN_INPUT_HASH_MISMATCH: round6_forward_archive_plan.json")
    protocol_sha = F.sha256_file(F.OUT / "protocol" / "protocol_addendum.json")
    if protocol_sha != EXPECTED_PROTOCOL_ADDENDUM_SHA256:
        raise RuntimeError("PROTOCOL_ADDENDUM_HASH_MISMATCH")
    checks = {
        "codeRoot": str(F.CODE_ROOT),
        "outRoot": str(F.OUT),
        "mainLedger": str(F.MAIN_LEDGER),
        "modelManifestSha256": F.sha256_file(F.OUT / "models" / "model_manifest.json"),
        "modelLockSha256": F.sha256_file(F.OUT / "models" / "model_lock.json"),
        "protocolAddendumSha256": protocol_sha,
        "forwardPlanSha256": fwd_plan_sha,
        "modelsLoaded": {k: v.get("modelVersion") for k, v in manifest.get("capabilities", {}).items()},
        "lockEntries": sorted(lock.get("models", lock.get("capabilityModelHashes", {})).keys()),
        "calendarReady": store.calendar_latest.exists(),
        "snapshotCount": len(list(store.snapshots.glob("*/manifest.json"))) if store.snapshots.exists() else 0,
        "mainLedgerExists": store.main_ledger_path.exists(),
        "monitorPasswordConfigured": bool(os.environ.get("FW_MONITOR_ADMIN_PASSWORD")),
    }
    if not checks["calendarReady"]:
        raise RuntimeError("CALENDAR_NOT_READY")
    return checks


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--check", action="store_true")
    ap.add_argument("cmd", nargs=argparse.REMAINDER)
    args = ap.parse_args()
    try:
        checks = check()
    except Exception as exc:
        print(json.dumps({"status": "ERROR", "error": f"{type(exc).__name__}: {exc}"}, ensure_ascii=False), flush=True)
        return 1
    print(json.dumps({"status": "OK", "checks": checks}, ensure_ascii=False), flush=True)
    if args.check:
        return 0
    if not args.cmd:
        return 0
    os.execvp(args.cmd[0], args.cmd)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())