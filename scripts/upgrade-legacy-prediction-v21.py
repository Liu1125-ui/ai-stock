"""Adopt a legacy prediction database (old V1..V21+V23 chain) into the current migration chain.

Background
----------
The legacy prediction chain recorded V21 as ``V21__forecast_akshare_input_reference.sql``.
The current chain records V21 as ``V21__hk_forecast_input_binding.sql`` and moves the AKShare
columns to V25. Flyway therefore refuses to start against a legacy database:
``Migration checksum mismatch for migration version 21``.

Rules honoured here:
* never edit ``flyway_schema_history`` rows, checksums or drop history;
* never touch the legacy database (read-only source);
* never rewrite the live database in place.

Instead the upgrade is: archive the legacy database -> initialise an empty target database with
the current migration chain (Flyway applies V1..V26 itself when the current prediction service
starts) -> copy business rows table by table, keeping every legacy column and leaving newly added
nullable columns NULL -> verify row counts.

The script only plans unless ``--apply`` is given. Re-running after a successful upgrade is
detected as "already upgraded" and only re-verifies row counts.
"""
from __future__ import annotations

import argparse
import json
import os
from datetime import datetime, timedelta, timezone
from pathlib import Path
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[1]
MIGRATIONS = ROOT / "backend/stock-prediction-service/src/main/resources/db/migration"
OLD_V21_SCRIPT = "V21__forecast_akshare_input_reference.sql"
CURRENT_V21_SCRIPT = "V21__hk_forecast_input_binding.sql"
CURRENT_V25_SCRIPT = "V25__forecast_akshare_input_reference.sql"
CURRENT_EXPECTED_VERSIONS = [str(v) for v in range(1, 24)] + ["24", "25", "26"]
# Tables whose only rows right after a fresh current-chain migration are migration seed rows.
SEED_ONLY_MAX_ROWS = {"model_release_head": 1, "prediction_explanation_slot": 1}
SHANGHAI = timezone(timedelta(hours=8))


class UpgradeError(RuntimeError):
    pass


class Mysql:
    def __init__(self, container: str, password: str, client_bin: str = "mysql"):
        self.container = container
        self.password = password
        self.client = client_bin

    def run(self, sql: str, database: str | None = None, raw: bool = True) -> str:
        args = ["docker", "exec", "-i", "-e", "MYSQL_PWD", self.container, self.client,
                "-h", "127.0.0.1", "-u", "root", "--default-character-set=utf8mb4", "-N", "-B"]
        if not raw:
            args.remove("-B")
            args.remove("-N")
        if database:
            args.append(database)
        env = dict(os.environ, MYSQL_PWD=self.password)
        result = subprocess.run(args, input=sql.encode("utf-8"), capture_output=True, env=env)
        if result.returncode != 0:
            message = result.stderr.decode("utf-8", "replace").strip()
            raise UpgradeError(f"mysql failed: {message[:600]}")
        return result.stdout.decode("utf-8", "replace").strip()

    def rows(self, sql: str, database: str | None = None) -> list[list[str]]:
        text = self.run(sql, database)
        return [line.split("\t") for line in text.splitlines()] if text else []

    def scalar(self, sql: str, database: str | None = None) -> str:
        rows = self.rows(sql, database)
        return rows[0][0] if rows else ""

    def tables(self, database: str) -> list[str]:
        rows = self.rows(
            "SELECT table_name FROM information_schema.tables "
            f"WHERE table_schema='{database}' AND table_type='BASE TABLE' ORDER BY table_name")
        return [r[0] for r in rows]

    def columns(self, database: str, table: str) -> list[dict]:
        rows = self.rows(
            "SELECT column_name, is_nullable, COALESCE(column_default,'<NULL>'), extra, column_type "
            "FROM information_schema.columns "
            f"WHERE table_schema='{database}' AND table_name='{table}' ORDER BY ordinal_position")
        return [{"name": r[0], "nullable": r[1] == "YES", "default": r[2], "extra": r[3], "type": r[4]}
                for r in rows]

    def count(self, database: str, table: str) -> int:
        return int(self.scalar(f"SELECT COUNT(*) FROM `{database}`.`{table}`"))

    def history(self, database: str) -> list[dict]:
        rows = self.rows(
            "SELECT version, description, script, checksum, success FROM "
            f"`{database}`.flyway_schema_history ORDER BY installed_rank")
        return [{"version": r[0], "description": r[1], "script": r[2], "checksum": r[3],
                 "success": r[4]} for r in rows]


def read_password(args) -> str:
    if args.secret_file:
        return Path(args.secret_file).read_text(encoding="utf-8").strip()
    value = os.environ.get(args.password_env, "").strip()
    if not value:
        raise UpgradeError(f"missing MySQL root password: set {args.password_env} or pass --secret-file")
    return value


def classify_history(history: list[dict]) -> str:
    by_version = {row["version"]: row for row in history if row["success"] == "1"}
    if "21" in by_version and by_version["21"]["script"] == OLD_V21_SCRIPT:
        return "legacy"
    if ("21" in by_version and by_version["21"]["script"] == CURRENT_V21_SCRIPT
            and "25" in by_version and by_version["25"]["script"] == CURRENT_V25_SCRIPT):
        return "current"
    return "unknown"


def inspect_legacy(mysql: Mysql, database: str) -> dict:
    # flyway_schema_history belongs to the target chain and is never copied as business data.
    tables = [t for t in mysql.tables(database) if t != "flyway_schema_history"]
    if "forecast_request" not in tables:
        raise UpgradeError(f"legacy database {database} has no forecast_request table")
    history = mysql.history(database)
    kind = classify_history(history)
    if kind != "legacy":
        raise UpgradeError(
            f"source {database} is not a legacy old-V21 database (history kind={kind}); "
            f"expected a row V21={OLD_V21_SCRIPT}")
    columns = {c["name"] for c in mysql.columns(database, "forecast_request")}
    for column in ("akshare_candidate_version_id", "akshare_source_payload_hash"):
        if column not in columns:
            raise UpgradeError(f"legacy forecast_request lacks {column}")
    if "hk_input_version_id" in columns or "hk_input_hash" in columns:
        raise UpgradeError("legacy forecast_request unexpectedly already has HK binding columns")
    versions = sorted((r["version"] for r in history), key=lambda v: int(v))
    if "22" in versions:
        raise UpgradeError("legacy history must not contain version 22 (old chain had no V22)")
    return {"databases": database, "tables": tables, "history": history,
            "historyCount": len(history), "versions": versions}


def inspect_target(mysql: Mysql, database: str, legacy: dict) -> dict:
    tables = mysql.tables(database)
    if not tables:
        raise UpgradeError(
            f"target {database} has no tables; first start the current prediction service against "
            f"the empty target database so Flyway applies the current V1..V26 chain")
    history = mysql.history(database) if "flyway_schema_history" in tables else []
    kind = classify_history(history)
    if kind != "current":
        raise UpgradeError(f"target {database} is not on the current migration chain (kind={kind})")
    versions = sorted((r["version"] for r in history), key=lambda v: int(v))
    if versions != CURRENT_EXPECTED_VERSIONS:
        raise UpgradeError(f"target {database} history versions {versions} != {CURRENT_EXPECTED_VERSIONS}")

    missing_tables = [t for t in legacy["tables"] if t not in tables]
    if missing_tables:
        raise UpgradeError(f"target {database} missing legacy tables: {missing_tables}")

    mapping = {}
    new_columns = {}
    for table in legacy["tables"]:
        legacy_cols = [c["name"] for c in mysql.columns(legacy["databases"], table)]
        target_cols = mysql.columns(database, table)
        target_names = {c["name"] for c in target_cols}
        missing = [c for c in legacy_cols if c not in target_names]
        if missing:
            raise UpgradeError(f"target {database}.{table} missing legacy columns: {missing}")
        added = [c for c in target_cols if c["name"] not in set(legacy_cols)]
        for column in added:
            if not column["nullable"] and column["default"] == "<NULL>" and "auto_increment" not in column["extra"]:
                raise UpgradeError(f"new target column {database}.{table}.{column['name']} would be empty without default")
        if added:
            new_columns[table] = [c["name"] for c in added]
        mapping[table] = {"legacyColumns": legacy_cols, "targetColumns": [c["name"] for c in target_cols],
                          "newColumns": [c["name"] for c in added]}

    extra_tables = sorted(t for t in tables if t not in legacy["tables"] and t != "flyway_schema_history")
    counts = {t: mysql.count(database, t) for t in legacy["tables"]}
    # freshly migrated target: only migration seed rows exist
    non_seed = {t: c for t, c in counts.items() if c and c > SEED_ONLY_MAX_ROWS.get(t, 0)}
    return {"databases": database, "tables": tables, "historyCount": len(history),
            "versions": versions, "newTables": extra_tables, "newColumns": new_columns,
            "mapping": mapping, "counts": counts, "nonSeedRows": non_seed}


def legacy_counts(mysql: Mysql, legacy: dict) -> dict:
    return {t: mysql.count(legacy["databases"], t) for t in legacy["tables"]}


def verify_counts(mysql: Mysql, legacy: dict, source_counts: dict, target_db: str) -> dict:
    result = {}
    mismatches = []
    for table in legacy["tables"]:
        expected = source_counts[table]
        actual = mysql.count(target_db, table)
        result[table] = {"legacy": expected, "target": actual}
        if expected != actual:
            mismatches.append(f"{table}: legacy={expected} target={actual}")
    if mismatches:
        raise UpgradeError("row count mismatch after copy: " + "; ".join(mismatches))
    return result


def etl_sql(legacy_db: str, target_db: str, mapping: dict) -> str:
    statements = ["SET FOREIGN_KEY_CHECKS=0;", "START TRANSACTION;"]
    for table, spec in mapping.items():
        cols = ",".join("`" + c + "`" for c in spec["legacyColumns"])
        statements.append(f"DELETE FROM `{target_db}`.`{table}`;")
        statements.append(
            f"INSERT INTO `{target_db}`.`{table}` ({cols}) SELECT {cols} FROM `{legacy_db}`.`{table}`;")
    statements.append("COMMIT;")
    statements.append("SET FOREIGN_KEY_CHECKS=1;")
    return "\n".join(statements) + "\n"


def parse_args(argv):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--legacy-db", required=True, help="archive copy of the old-V21 prediction database (read only)")
    parser.add_argument("--target-db", required=True, help="fresh database migrated by the current prediction service")
    parser.add_argument("--mysql-container", default="aistock-sdd001-mysql-1")
    parser.add_argument("--secret-file", help="file holding the MySQL root password (overrides env lookup)")
    parser.add_argument("--password-env", default="MYSQL_ROOT_PASSWORD")
    parser.add_argument("--apply", action="store_true", help="perform the data copy (default: plan only)")
    parser.add_argument("--replace-target-data", action="store_true",
                        help="allow target tables to contain non-seed rows before the copy")
    parser.add_argument("--report", help="write a JSON report to this path")
    return parser.parse_args(argv)


def main(argv=None) -> int:
    args = parse_args(argv)
    mysql = Mysql(args.mysql_container, read_password(args))
    if args.legacy_db == args.target_db:
        raise UpgradeError("--legacy-db and --target-db must differ; legacy source is never modified")
    if args.legacy_db == "stock_prediction" or args.target_db == "stock_prediction":
        raise UpgradeError("refusing to operate on the live stock_prediction database; work through an archive copy")

    report: dict = {
        "tool": "upgrade-legacy-prediction-v21.py",
        "generatedAt": datetime.now(SHANGHAI).isoformat(timespec="seconds"),
        "apply": bool(args.apply),
    }

    legacy = inspect_legacy(mysql, args.legacy_db)
    target = inspect_target(mysql, args.target_db, legacy)
    source_counts = legacy_counts(mysql, legacy)
    report["legacy"] = {"historyCount": legacy["historyCount"], "versions": legacy["versions"],
                        "tables": len(legacy["tables"])}
    report["target"] = {"historyCount": target["historyCount"], "versions": target["versions"],
                        "tables": len(target["tables"]) - 1, "newTables": target["newTables"],
                        "newColumns": target["newColumns"], "seedRowsBeforeCopy": target["counts"]}
    report["legacyCounts"] = source_counts

    already = all(target["counts"][t] == source_counts[t] for t in legacy["tables"])
    if already:
        report["result"] = "already-upgraded"
        report["verification"] = verify_counts(mysql, legacy, source_counts, args.target_db)
        emit(report, args.report)
        print(f"ALREADY UPGRADED: {args.target_db} already matches {args.legacy_db} on all {len(legacy['tables'])} tables")
        return 0

    if target["nonSeedRows"] and not args.replace_target_data:
        raise UpgradeError(
            f"target {args.target_db} already holds non-seed rows in {target['nonSeedRows']}; "
            "refusing to overwrite without --replace-target-data")
    if not args.apply:
        report["result"] = "plan"
        report["plan"] = {
            "archiveSourceDatabase": args.legacy_db,
            "copyTables": len(legacy["tables"]),
            "tablesWithNewNullableColumnsLeftNull": target["newColumns"],
            "newTablesLeftEmpty": target["newTables"],
            "statementPreview": etl_sql(args.legacy_db, args.target_db, target["mapping"]).splitlines()[:6],
        }
        emit(report, args.report)
        print(f"PLAN ONLY: would copy {len(legacy['tables'])} tables from {args.legacy_db} to {args.target_db} "
              f"({sum(source_counts.values())} rows); pass --apply to execute")
        return 0

    # single DML transaction with FK checks disabled at session level; any failure raises before COMMIT
    mysql.run(etl_sql(args.legacy_db, args.target_db, target["mapping"]), args.target_db)
    report["verification"] = verify_counts(mysql, legacy, source_counts, args.target_db)
    # post checks: legacy untouched and new nullable columns left NULL
    post_legacy = inspect_legacy(mysql, args.legacy_db)
    if post_legacy["historyCount"] != legacy["historyCount"]:
        raise UpgradeError("legacy history changed unexpectedly")
    for table, cols in target["newColumns"].items():
        for column in cols:
            non_null = int(mysql.scalar(
                f"SELECT COUNT(*) FROM `{args.target_db}`.`{table}` WHERE `{column}` IS NOT NULL"))
            if non_null:
                raise UpgradeError(f"expected new column {args.target_db}.{table}.{column} to stay NULL, found {non_null} rows")
    report["result"] = "upgraded"
    report["totalRowsCopied"] = sum(source_counts.values())
    emit(report, args.report)
    print(f"UPGRADED: copied {sum(source_counts.values())} rows across {len(legacy['tables'])} tables "
          f"from {args.legacy_db} into {args.target_db}; legacy archive unchanged")
    return 0


def emit(report: dict, path: str | None):
    if not path:
        return
    out = Path(path)
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text(json.dumps(report, ensure_ascii=False, indent=1), encoding="utf-8")


if __name__ == "__main__":
    try:
        sys.exit(main())
    except UpgradeError as exc:
        print(f"ERROR: {exc}", file=sys.stderr)
        sys.exit(2)
