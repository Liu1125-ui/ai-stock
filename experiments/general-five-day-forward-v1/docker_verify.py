"""Docker isolation / restart / monitor auth / backup-restore verification for Phase-7."""
from __future__ import annotations

import base64
import hashlib
import json
import os
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.request
import zipfile
from pathlib import Path

CODE_ROOT = Path(__file__).resolve().parent
sys.path.insert(0, str(CODE_ROOT))
import fwlib as F
import backup as BK

WORKER = "stock-forward-v1-worker"
MONITOR = "stock-forward-v1-monitor"
BACKUP = "stock-forward-v1-backup"
IMAGE = "aistock/forward-v1:20261219"
BASE_IMAGE = "aistock/algorithm:batch-dec18realize"
OUT = F.OUT / "audit"


def run(cmd, *, env=None, timeout=180, check=False):
    cp = subprocess.run(cmd, capture_output=True, text=True, encoding="utf-8", errors="replace",
                        env=env, timeout=timeout)
    if check and cp.returncode != 0:
        raise RuntimeError(f"command failed {cmd}: {cp.stderr[-500:]}")
    return cp


def docker(*args, check=False, timeout=180):
    return run(["docker", *args], timeout=timeout, check=check)


def container_to_host(path_str: str) -> Path:
    prefix = "/workspace/stock-system/"
    if path_str.startswith(prefix):
        return F.STOCK_SYSTEM / path_str[len(prefix):].replace("/", os.sep)
    return Path(path_str)


def host_http(path, user=None, pw=None):
    req = urllib.request.Request(f"http://127.0.0.1:8787{path}")
    if user is not None:
        token = base64.b64encode(f"{user}:{pw}".encode()).decode()
        req.add_header("Authorization", f"Basic {token}")
    try:
        with urllib.request.urlopen(req, timeout=8) as r:
            return r.status, r.read().decode("utf-8", errors="replace")
    except urllib.error.HTTPError as e:
        return e.code, e.read().decode("utf-8", errors="replace")


def dir_state_hash(path: Path):
    if not path.exists():
        return {"exists": False, "files": 0, "bytes": 0, "sha256": None}
    files = sorted(x for x in path.rglob("*") if x.is_file())
    h = hashlib.sha256(b"".join(
        (hashlib.sha256(x.read_bytes()).hexdigest().encode() + x.relative_to(path).as_posix().encode())
        for x in files)).hexdigest()
    return {"exists": True, "files": len(files), "bytes": sum(x.stat().st_size for x in files), "sha256": h}


def main():
    pw = os.environ.get("FW_MONITOR_ADMIN_PASSWORD")
    if not pw:
        raise SystemExit("FW_MONITOR_ADMIN_PASSWORD must be set for verification only (never written)")
    report = {"schemaVersion": 1, "generatedAt": F.now_iso(), "checks": {}, "status": "FAILED"}
    checks = report["checks"]
    official_ledger = str(F.MAIN_LEDGER)

    # 1 image + container state
    img = json.loads(docker("image", "inspect", IMAGE, check=True).stdout)[0]
    base = json.loads(docker("image", "inspect", BASE_IMAGE, check=True).stdout)[0]
    records = [json.loads(x) for x in docker("ps", "-a", "--filter", "name=stock-forward-v1", "--format", "{{json .}}").stdout.splitlines() if x.strip()]
    by_name = {r.get("Names"): r for r in records}
    services = {}
    for svc, cname in (("forward-worker", WORKER), ("forward-monitor", MONITOR), ("forward-backup", BACKUP)):
        r = by_name.get(cname, {})
        services[svc] = {"name": cname, "state": r.get("State"), "status": r.get("Status"),
                         "image": r.get("Image"), "ports": r.get("Ports"), "id": r.get("ID")}
    checks["imageLock"] = {
        "ok": True, "image": IMAGE, "imageId": img["Id"], "repoDigests": img.get("RepoDigests", []),
        "created": img.get("Created"), "sizeBytes": img.get("Size"),
        "baseImage": BASE_IMAGE, "baseImageId": base["Id"],
        "buildLogSha256": F.sha256_file(OUT / "docker_build_final.log"),
        "buildLogTail": (OUT / "docker_build_final.log").read_text(encoding="utf-8", errors="replace").splitlines()[-12:],
        "dockerVersion": docker("version", "--format", "{{.Server.Version}}").stdout.strip(),
    }
    checks["services"] = {
        "ok": all(services.get(s, {}).get("state") == "running" for s in ("forward-worker", "forward-monitor", "forward-backup"))
              and all(c in by_name for c in (WORKER, MONITOR, BACKUP)),
        "services": services,
        "monitorPortBinding": docker("port", MONITOR, "8787/tcp").stdout.strip(),
    }
    checks["services"]["ok"] = bool(checks["services"]["ok"] and checks["services"]["monitorPortBinding"].startswith("127.0.0.1:8787"))

    # 2 entrypoint check inside worker
    cp = docker("exec", WORKER, "python", "entrypoint.py", "--check")
    entry_line = next((ln for ln in cp.stdout.splitlines() if ln.strip().startswith("{")), "")
    entry_obj = json.loads(entry_line) if entry_line else {}
    checks["entrypointCheck"] = {
        "ok": cp.returncode == 0 and entry_obj.get("status") == "OK"
              and entry_obj.get("checks", {}).get("snapshotCount") == 1
              and entry_obj.get("checks", {}).get("mainLedgerExists") is False,
        "exitCode": cp.returncode, "result": entry_obj, "stderrTail": cp.stderr[-300:],
    }

    # 3 isolation: mounts visible and read-only enforcement, no product code/db/socket
    probe = (
        "import os,json; r={}; r['rootListing']=sorted(os.listdir('/workspace/stock-system'));"
        "r['experimentsListing']=sorted(os.listdir('/workspace/stock-system/experiments'));"
        "r['runtimeListing']=sorted(os.listdir('/workspace/stock-system/runtime'));"
        "r['dockerSock']=os.path.exists('/var/run/docker.sock');"
        "r['suspiciousEnv']=[k for k in os.environ if any(t in k.upper() for t in ('DATABASE','MYSQL','POSTGRES','REDIS','DB_'))];"
        "\ntry:\n open('/workspace/stock-system/runtime/general-five-day-forward-v1/models/model_manifest.json','a').write('x'); r['modelWrite']='WROTE'\nexcept Exception as e: r['modelWrite']=type(e).__name__\n"
        "try:\n open('/workspace/stock-system/experiments/general-five-day-forward-v1/.ro_probe','w').write('x'); r['codeWrite']='WROTE'\nexcept Exception as e: r['codeWrite']=type(e).__name__\n"
        "print(json.dumps(r))"
    )
    cp = docker("exec", WORKER, "python", "-c", probe)
    try:
        iso = json.loads(cp.stdout.strip().splitlines()[-1])
    except Exception:
        iso = {"parseError": cp.stdout[-500:], "stderr": cp.stderr[-500:]}
    checks["isolation"] = {
        "ok": iso.get("rootListing") == ["experiments", "runtime"]
              and iso.get("experimentsListing") == ["general-five-day-forward-v1"]
              and "dockerSock" in iso and iso.get("dockerSock") is False
              and iso.get("suspiciousEnv") == []
              and iso.get("modelWrite") not in ("WROTE", None)
              and iso.get("codeWrite") not in ("WROTE", None),
        "probe": iso,
    }

    # 4 monitor HTTP auth + no scores + bind localhost
    statuses = {}
    bodies = {}
    statuses["health"], _ = host_http("/healthz")
    statuses["root_noauth"], _ = host_http("/")
    statuses["root_wrong_user"], _ = host_http("/", "normaluser", "normalpass-wrong")
    statuses["root_admin"], bodies["root_admin"] = host_http("/", "admin", pw)
    statuses["json_admin"], bodies["json_admin"] = host_http("/progress.json", "admin", pw)
    forbidden = ["RankIC", "Rank IC", "Brier", "LogLoss", "MSE", "MAE", "AUC"]
    prog = {}
    try:
        prog = json.loads(bodies["json_admin"])
    except Exception:
        pass
    checks["monitor"] = {
        "ok": statuses == {"health": 200, "root_noauth": 401, "root_wrong_user": 403,
                           "root_admin": 200, "json_admin": 200}
              and not any(t in bodies["root_admin"] or t in bodies["json_admin"] for t in forbidden)
              and bodies["root_admin"].find(pw) == -1,
        "statuses": statuses, "containsModelScores": any(t in bodies["root_admin"] or t in bodies["json_admin"] for t in forbidden),
        "passwordInBody": bodies["root_admin"].find(pw) != -1,
        "progressKeys": sorted(prog.keys()),
        "progressAsOf": prog.get("asOf"),
        "progressLatestValidStocks": prog.get("latestValidStocks"),
        "progressFrozenVersions": prog.get("frozenVersions"),
    }

    # 5 worker restart persistence and no official ledger
    before_id = docker("inspect", "-f", "{{.Id}}", WORKER).stdout.strip()
    sched_path = F.OUT / "audit" / "scheduler_status.json"
    before_at = json.loads(sched_path.read_text(encoding="utf-8")).get("at") if sched_path.exists() else None
    ledger_before = Path(official_ledger).exists()
    cp = run(["docker", "restart", WORKER], timeout=60)
    healthy = False
    status_after = ""
    for _ in range(18):
        time.sleep(5)
        status_after = docker("inspect", "-f", "{{.State.Health.Status}}", WORKER).stdout.strip()
        if status_after == "healthy":
            healthy = True
            break
    after_id = docker("inspect", "-f", "{{.Id}}", WORKER).stdout.strip()
    after_sched = json.loads(sched_path.read_text(encoding="utf-8")) if sched_path.exists() else {}
    after_at = after_sched.get("at")
    cp_check = docker("exec", WORKER, "python", "entrypoint.py", "--check")
    checks["restart"] = {
        "ok": cp.returncode == 0 and healthy and before_id == after_id and after_at != before_at
              and ledger_before is False and Path(official_ledger).exists() is False
              and cp_check.returncode == 0,
        "containerIdSame": before_id == after_id, "health": status_after,
        "schedulerAtBefore": before_at, "schedulerAtAfter": after_at,
        "schedulerStatusAfter": after_sched.get("status"),
        "actionsAfter": after_sched.get("actions"),
        "officialLedgerExistsBefore": ledger_before, "officialLedgerExistsAfter": Path(official_ledger).exists(),
    }

    # 6 backup full + verify + restore extraction hash comparison; daily backup too
    cp_f = docker("exec", BACKUP, "python", "backup.py", "--full")
    full = json.loads(cp_f.stdout) if cp_f.returncode == 0 else {"error": cp_f.stderr[-500:]}
    zpath = container_to_host(full.get("path", "")) if full.get("path") else None
    verify_out = docker("exec", BACKUP, "python", "backup.py", "--verify", str(full.get("path", ""))) if zpath and zpath.exists() else None
    verify_obj = json.loads(verify_out.stdout) if verify_out and verify_out.returncode == 0 else {"error": "no zip"}
    restore = {"ok": False}
    if zpath and zpath.exists():
        with tempfile.TemporaryDirectory(prefix="fw_restore_") as td:
            td = Path(td)
            with zipfile.ZipFile(zpath) as z:
                bad = z.testzip()
                manifest = json.loads(z.read("backup_manifest.json").decode("utf-8"))
                z.extractall(td)
            prefix = "runtime/general-five-day-forward-v1"
            state = manifest.get("stateHashes", {})
            mapping = {
                "ledgerDir": prefix + "/ledgers", "history": prefix + "/data/history",
                "snapshots": prefix + "/data/snapshots", "staging": prefix + "/staging",
                "monitor": prefix + "/monitor", "industryLatest": prefix + "/data/industry/latest.json",
                "industryDir": prefix + "/data/industry", "calendarLatest": prefix + "/data/calendar/latest.json",
                "calendarDir": prefix + "/data/calendar", "modelManifest": prefix + "/models/model_manifest.json",
                "modelLock": prefix + "/models/model_lock.json",
                "protocolAddendum": prefix + "/protocol/protocol_addendum.json",
            }
            mismatches = []
            for key, rel in mapping.items():
                p = td / rel
                if state.get(key, {}).get("exists") and not p.exists() and state[key].get("files") == 0:
                    p.mkdir(parents=True, exist_ok=True)
                if p.is_dir():
                    got = dir_state_hash(p)
                    if got["sha256"] != state.get(key, {}).get("sha256") or got["files"] != state.get(key, {}).get("files"):
                        mismatches.append({"key": key, "expected": state.get(key), "got": got})
                elif p.is_file():
                    got = {"exists": True, "files": 1, "bytes": p.stat().st_size, "sha256": F.sha256_file(p)}
                    if got["sha256"] != state.get(key, {}).get("sha256") or got["bytes"] != state.get(key, {}).get("bytes"):
                        mismatches.append({"key": key, "expected": state.get(key), "got": got})
                else:
                    if state.get(key, {}).get("exists"):
                        mismatches.append({"key": key, "expected": state.get(key), "got": "missing"})
            restore = {
                "ok": bad is None and len(mismatches) == 0 and verify_obj.get("ok") is True,
                "zipTestFirstBad": bad, "entries": len(manifest.get("stateHashes", {})),
                "includedFiles": manifest.get("includedFiles"),
                "mainLedgerRecords": manifest.get("mainLedgerRecords"),
                "stateMismatches": mismatches[:5], "restoreRoot": "temporary directory (removed)",
            }
    cp_d = docker("exec", BACKUP, "python", "backup.py")
    try:
        daily = json.loads(cp_d.stdout)
    except Exception:
        daily = {"error": cp_d.stdout[-300:] + cp_d.stderr[-300:]}
    daily_manifest = F.OUT / "backups" / "daily" / "2026-12-19" / "manifest.json"
    checks["backup"] = {
        "ok": bool(full.get("status") == "CREATED" and verify_obj.get("ok") and restore.get("ok")
                   and daily.get("status") in ("CREATED", "ALREADY_EXISTS") and daily_manifest.exists()),
        "full": {k: full.get(k) for k in ("status", "path", "sha256", "bytes", "includedFiles", "createdAt")},
        "verify": verify_obj, "restore": restore,
        "daily": daily, "dailyManifestExists": daily_manifest.exists(),
        "dailyManifestSha256": F.sha256_file(daily_manifest) if daily_manifest.exists() else None,
    }

    checks["officialLedgerAbsent"] = {
        "ok": Path(official_ledger).exists() is False,
        "path": official_ledger, "exists": Path(official_ledger).exists(),
    }
    report["status"] = "DOCKER_ISOLATION_PASSED" if all(v.get("ok") for v in checks.values()) else "DOCKER_ISOLATION_FAILED"
    F.write_json(OUT / "docker_isolation_report.json", report)
    image_lock = {
        "schemaVersion": 1, "lockedAt": F.now_iso(), "image": IMAGE,
        "imageId": img["Id"], "repoDigests": img.get("RepoDigests", []),
        "created": img.get("Created"), "sizeBytes": img.get("Size"),
        "baseImage": BASE_IMAGE, "baseImageId": base["Id"],
        "buildLog": str(OUT / "docker_build_final.log"),
        "buildLogSha256": F.sha256_file(OUT / "docker_build_final.log"),
        "dockerfileSha256": F.sha256_file(CODE_ROOT / "Dockerfile"),
        "composeFileSha256": F.sha256_file(CODE_ROOT / "docker-compose.yml"),
        "fixedNote": "Local image, never pushed; digest recorded for isolated reproducibility; runtime mounts are experiment-only and frozen inputs read-only.",
    }
    F.write_json(OUT / "docker_image_lock.json", image_lock)
    print(json.dumps({"status": report["status"], "checks": {k: v.get("ok") for k, v in checks.items()},
                      "imageId": img["Id"], "backupPath": full.get("path")}, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()