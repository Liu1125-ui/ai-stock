"""Capture service-owned MySQL backups or verify existing dumps without Docker."""

import argparse
from datetime import datetime, timedelta, timezone
from hashlib import sha256
import json
from pathlib import Path
import re
import subprocess

ROOT = Path(__file__).resolve().parents[1]
ROLES = ("user", "market", "prediction", "scheduler", "notification")
SCHEMAS = {f"stock_{role}" for role in ROLES}
DB_CONTAINER = "aistock-sdd001-mysql-1"
CHINA = timezone(timedelta(hours=8))
IDENTIFIER = rb"([A-Za-z0-9_]+)"
USE = re.compile(rb"^USE `" + IDENTIFIER + rb"`;")
CREATE = re.compile(rb"^CREATE TABLE `" + IDENTIFIER + rb"`")
INSERT = re.compile(rb"^INSERT INTO `" + IDENTIFIER + rb"` VALUES (.+);$")


def count_tuples(values):
    depth = count = 0
    quoted = escaped = False
    for character in values:
        if quoted:
            if escaped:
                escaped = False
            elif character == 92:
                escaped = True
            elif character == 39:
                quoted = False
        elif character == 39:
            quoted = True
        elif character == 40:
            if depth == 0:
                count += 1
            depth += 1
        elif character == 41:
            depth -= 1
            if depth < 0:
                raise ValueError("Unbalanced SQL value tuples")
    if quoted or depth or not count:
        raise ValueError("Invalid SQL value tuples")
    return count


def audit_sql(payload):
    """Inspect the structure of a local mysqldump with extended INSERT statements."""
    schemas = {}
    current = None
    for line in payload.splitlines():
        if match := USE.match(line):
            schema = match[1].decode()
            if schema not in SCHEMAS or schema in schemas:
                raise ValueError("Unexpected or repeated schema")
            current = schemas[schema] = {}
        elif match := CREATE.match(line):
            table = match[1].decode()
            if current is None or table in current:
                raise ValueError("Unexpected table definition")
            current[table] = 0
        elif line.startswith(b"INSERT"):
            match = INSERT.match(line.rstrip())
            if match is None or current is None or match[1].decode() not in current:
                raise ValueError("Unexpected INSERT statement")
            current[match[1].decode()] += count_tuples(match[2])
    if not schemas or any("flyway_schema_history" not in tables or
                          tables["flyway_schema_history"] < 1 for tables in schemas.values()):
        raise ValueError("Missing Flyway migration records")
    return schemas


def describe(payload):
    return {"sha256": sha256(payload).hexdigest(), "bytes": len(payload), "tables": audit_sql(payload)}


def docker(args, limit):
    try:
        result = subprocess.run(["docker", *args], capture_output=True, timeout=limit)
    except subprocess.TimeoutExpired as exc:
        raise RuntimeError(f"Docker {args[0]} timed out after {limit} seconds") from exc
    if result.returncode != 0:
        code = re.search(rb"(?:Error|Got error):? (\d+)", result.stderr)
        suffix = f", MySQL error {code[1].decode()}" if code else ""
        raise RuntimeError(f"Docker {args[0]} failed with exit {result.returncode}{suffix}")
    return result.stdout


def capture(archive_parent):
    version = docker(["version", "--format", "{{.Server.Version}}"], 8).strip()
    if not version:
        raise RuntimeError("Docker server version is unavailable")
    label = docker(["inspect", "--format", '{{index .Config.Labels "com.docker.compose.project"}}',
                    DB_CONTAINER], 8).strip()
    if label != b"aistock-sdd001":
        raise RuntimeError("Database container project label differs")

    started = datetime.now(CHINA)
    archive = archive_parent / ("five-db-restore-" + started.strftime("%Y%m%d-%H%M%S"))
    payloads, metadata = {}, {}
    for role in ROLES:
        schema = f"stock_{role}"
        credential = f"{role.upper()}_DB_PASSWORD"
        command = (f'MYSQL_PWD="${credential}" mysqldump --user={schema} --single-transaction '
                   f'--skip-lock-tables --no-tablespaces --hex-blob --set-gtid-purged=OFF '
                   f'--column-statistics=0 --databases {schema}')
        before = datetime.now(CHINA)
        payload = docker(["exec", DB_CONTAINER, "timeout", "50", "sh", "-c", command], 55)
        details = describe(payload)
        if set(details["tables"]) != {schema} or b"Dump completed on" not in payload:
            raise RuntimeError(f"Incomplete dump for {schema}")
        payloads[schema] = payload
        metadata[schema] = {**details, "file": f"{schema}.sql", "startedAt": before.isoformat(),
                            "finishedAt": datetime.now(CHINA).isoformat()}

    archive.mkdir()
    for schema, payload in payloads.items():
        with (archive / f"{schema}.sql").open("xb") as stream:
            stream.write(payload)
    manifest = {"consistency": "per database, sequential", "databases": metadata}
    with (archive / "backup-manifest.json").open("x", encoding="utf-8") as stream:
        json.dump(manifest, stream, indent=2)
    verify(archive)
    return archive


def verify(directory):
    manifest = json.loads((directory / "backup-manifest.json").read_bytes())
    if set(manifest["databases"]) != SCHEMAS:
        raise ValueError("Manifest must contain exactly the five business databases")
    summaries = {}
    for schema, expected in manifest["databases"].items():
        name = f"{schema}.sql"
        if expected["file"] != name:
            raise ValueError(f"Unexpected file name for {schema}")
        payload = (directory / name).read_bytes()
        actual = describe(payload)
        if (set(actual["tables"]) != {schema} or b"Dump completed on" not in payload
                or any(actual[key] != expected[key] for key in actual)):
            raise ValueError(f"Digest or structure differs for {schema}")
        tables = actual["tables"][schema]
        summaries[schema] = {"tableCount": len(tables), "rowCount": sum(tables.values())}
    return summaries


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    modes = parser.add_mutually_exclusive_group(required=True)
    modes.add_argument("--capture", action="store_true", help="Generate a fresh five-database backup")
    modes.add_argument("--verify", type=Path, help="Verify an existing capture directory")
    modes.add_argument("--check-sql", type=Path, help="Inspect an existing mysqldump without Docker")
    args = parser.parse_args()
    try:
        if args.capture:
            archive = capture(ROOT / "runtime")
            print(json.dumps({"directory": str(archive), "databases": verify(archive)}))
        elif args.verify:
            print(json.dumps(verify(args.verify)))
        else:
            summary = describe(args.check_sql.read_bytes())
            summary["tables"] = {db: {"tableCount": len(tables), "rowCount": sum(tables.values())}
                                 for db, tables in summary["tables"].items()}
            print(json.dumps(summary))
    except (OSError, KeyError, TypeError, ValueError, RuntimeError) as exc:
        parser.exit(2, f"Backup verification stopped: {exc}\n")


if __name__ == "__main__":
    main()
