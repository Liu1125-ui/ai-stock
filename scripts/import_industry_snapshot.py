"""Import a validated BaoStock industry TSV into the versioned industry snapshot registry."""

import argparse
import hashlib
import json
import pathlib
import re
import subprocess
from datetime import datetime, timezone

ROOT = pathlib.Path(__file__).resolve().parent.parent
INSTRUMENT_ID = re.compile(r"(?:SH|SZ)[0-9]{6}")
DATE = re.compile(r"[0-9]{4}-[0-9]{2}-[0-9]{2}")
STANDARD = "证监会行业分类"


def parse(path):
    raw = pathlib.Path(path).read_bytes()
    digest = hashlib.sha256(raw).hexdigest()
    rows = []
    seen = set()
    for number, line in enumerate(raw.decode("utf-8-sig").splitlines(), 1):
        if not line.strip():
            continue
        parts = line.split("\t")
        if len(parts) != 4:
            raise ValueError(f"line {number}: expected 4 columns")
        instrument, effective, industry, standard = parts
        if not INSTRUMENT_ID.fullmatch(instrument) or instrument in seen:
            raise ValueError(f"line {number}: invalid or duplicate instrument")
        if not DATE.fullmatch(effective):
            raise ValueError(f"line {number}: invalid effective date")
        if not industry.strip() or standard != STANDARD:
            raise ValueError(f"line {number}: invalid industry/standard")
        if not re.match(r"^[A-Z][0-9]{2}", industry):
            raise ValueError(f"line {number}: invalid industry code")
        seen.add(instrument)
        rows.append((instrument, effective, industry[:3], industry, standard))
    if not rows:
        raise ValueError("empty industry snapshot")
    snapshot_date = max(row[1] for row in rows)
    snapshot_id = f"industry-{snapshot_date}-{digest[:12]}"
    return {
        "snapshotId": snapshot_id,
        "snapshotDate": snapshot_date,
        "standard": STANDARD,
        "contentHash": digest,
        "rowCount": len(rows),
        "rows": rows,
    }


def mysql_env():
    env = {}
    for line in (ROOT / ".env").read_text(encoding="utf-8-sig").splitlines():
        if "=" in line and not line.lstrip().startswith("#"):
            key, value = line.split("=", 1)
            env[key] = value.strip()
    return env


def query(sql):
    env = mysql_env()
    result = subprocess.run(
        ["docker", "exec", "-e", "MYSQL_PWD=" + env["MYSQL_ROOT_PASSWORD"], "aistock-sdd001-mysql-1",
         "mysql", "-uroot", "-N", "-B", "--default-character-set=utf8mb4", "stock_market", "-e", sql],
        check=True, capture_output=True, text=True, encoding="utf-8")
    return result.stdout.strip()


def import_sql(plan, directory_count, matched_count, imported_at):
    snapshot_id = plan["snapshotId"]
    stamp = imported_at.astimezone(timezone.utc).strftime("%Y-%m-%d %H:%M:%S")
    statements = ["START TRANSACTION;"]
    statements.append(
        "UPDATE industry_snapshot SET status='SUPERSEDED',superseded_at=COALESCE(superseded_at,"
        f"'{stamp}') WHERE status='CURRENT' AND snapshot_id<>'{snapshot_id}';")
    statements.append(
        "INSERT INTO industry_snapshot(snapshot_id,snapshot_date,standard,source,content_hash,row_count,"
        "directory_count,matched_count,status,imported_at) VALUES("
        f"'{snapshot_id}','{plan['snapshotDate']}','{plan['standard']}','baostock','{plan['contentHash']}',"
        f"{plan['rowCount']},{directory_count},{matched_count},'CURRENT','{stamp}') "
        "ON DUPLICATE KEY UPDATE status='CURRENT',superseded_at=NULL;")
    values = []
    for instrument, effective, code, name, standard in plan["rows"]:
        name_hex = name.encode("utf-8").hex()
        values.append(
            f"('{snapshot_id}','{instrument}','{effective}','{code}',"
            f"CONVERT(0x{name_hex} USING utf8mb4),'{standard}')")
    for start in range(0, len(values), 500):
        batch = ",\n".join(values[start:start + 500])
        statements.append(
            "INSERT INTO industry_snapshot_member(snapshot_id,instrument_id,effective_date,industry_code,"
            "industry_name,standard) VALUES\n" + batch +
            "\nON DUPLICATE KEY UPDATE effective_date=VALUES(effective_date),industry_code=VALUES(industry_code),"
            "industry_name=VALUES(industry_name),standard=VALUES(standard);")
    statements.append("COMMIT;\n")
    return "\n".join(statements)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--file", default=str(ROOT / "runtime" / "industry-validated-1215.tsv"))
    parser.add_argument("--apply", action="store_true")
    args = parser.parse_args()
    plan = parse(args.file)
    directory_count = int(query("SELECT COUNT(*) FROM instrument"))
    matched = int(query("SELECT COUNT(*) FROM instrument i JOIN industry_snapshot_member m ON m.instrument_id=i.instrument_id"))
    print(json.dumps({k: v for k, v in plan.items() if k != "rows"}, ensure_ascii=False), flush=True)
    if not args.apply:
        print("dry-run only; use --apply", flush=True)
        return
    statements = import_sql(plan, directory_count, 0, datetime.now(timezone.utc))
    # matched_count is computed after members are inserted in the apply flow.
    statements = statements.replace(
        f"{directory_count},0,'CURRENT'", f"{directory_count},{plan['rowCount']},'CURRENT'", 1)
    env = mysql_env()
    subprocess.run(
        ["docker", "exec", "-i", "-e", "MYSQL_PWD=" + env["MYSQL_ROOT_PASSWORD"], "aistock-sdd001-mysql-1",
         "mysql", "-uroot", "--default-character-set=utf8mb4", "stock_market"],
        input=statements.encode("utf-8"), check=True, timeout=120)
    matched = int(query(
        "SELECT COUNT(*) FROM instrument i JOIN industry_snapshot_member m ON m.instrument_id=i.instrument_id "
        f"WHERE m.snapshot_id='{plan['snapshotId']}'"))
    query(
        f"UPDATE industry_snapshot SET matched_count={matched} WHERE snapshot_id='{plan['snapshotId']}'")
    print(json.dumps({"snapshotId": plan["snapshotId"], "directoryCount": directory_count,
                      "matchedCount": matched, "rowCount": plan["rowCount"]}, ensure_ascii=False), flush=True)


if __name__ == "__main__":
    main()
