"""Check the five expanded daily instruments without triggering collection."""

import argparse
from datetime import date, datetime, timezone
import json
import subprocess

DB_CONTAINER = "aistock-sdd001-mysql-1"
PILOTS = ("HK00700", "HK09988", "SHE510300", "SZE159919", "SHI000300")


def docker(*args):
    process = subprocess.run(["docker", *args], capture_output=True, timeout=10, check=True)
    return process.stdout.decode("utf-8")


def read_publications(target):
    label = docker("inspect", "--format", '{{index .Config.Labels "com.docker.compose.project"}}', DB_CONTAINER)
    if label.strip() != "aistock-sdd001":
        raise RuntimeError("Unexpected database container project")
    sql = f"""
        SELECT h.instrument_id, h.version_id, v.last_trade_date, h.checked_at, h.last_error_code,
               (SELECT COUNT(*) FROM JSON_TABLE(v.bars, '$[*]'
                    COLUMNS(trade_day DATE PATH '$.date')) AS bar WHERE bar.trade_day='{target.isoformat()}')
        FROM expanded_daily_head h
        LEFT JOIN expanded_daily_version v ON v.version_id=h.version_id
        ORDER BY h.instrument_id
    """
    shell = 'MYSQL_PWD="$MARKET_DB_PASSWORD" mysql --user=stock_market -N -B stock_market --execute "$1"'
    return {values[0]: [None if value == "NULL" else value for value in values[1:]]
            for line in docker("exec", DB_CONTAINER, "sh", "-c", shell, "--", sql).splitlines()
            if (values := line.split("\t"))}


def evaluate(row, checked_after):
    version, last_date, checked_at, error, hits = row
    recorded = datetime.fromisoformat(checked_at).replace(tzinfo=timezone.utc) if checked_at else None
    if checked_after is not None and (recorded is None or recorded < checked_after):
        state = "NO_CHECK_IN_WINDOW"
    elif error:
        state = "UPDATE_ERROR"
    elif not version:
        state = "NO_PUBLISHED_VERSION"
    elif int(hits) == 1:
        state = "VERIFIED"
    elif int(hits) == 0:
        state = "TARGET_NOT_PUBLISHED"
    else:
        state = "DUPLICATE_TARGET_DATE"
    return dict(state=state, versionId=version, lastTradeDate=last_date, lastUpdateError=error,
                checkedAt=recorded.isoformat() if recorded else None, targetRows=int(hits))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("target", type=date.fromisoformat, help="Expected local trading date, YYYY-MM-DD")
    parser.add_argument("--checked-after", type=datetime.fromisoformat,
                        help="Require an attempt at or after ISO date/time with timezone, e.g. +08:00")
    args = parser.parse_args()
    if args.checked_after is not None and args.checked_after.utcoffset() is None:
        parser.error("--checked-after needs a timezone")
    try:
        rows = read_publications(args.target)
        result = {pilot: evaluate(rows.get(pilot, [None, None, None, None, "0"]), args.checked_after)
                  for pilot in PILOTS}
    except (OSError, subprocess.SubprocessError, RuntimeError, ValueError):
        parser.exit(2, "Unable to read the expanded daily publication status from local MySQL.\n")
    print(json.dumps(dict(target=args.target.isoformat(), instruments=result), indent=2))
    return 0 if all(row["state"] == "VERIFIED" for row in result.values()) else 1


if __name__ == "__main__":
    raise SystemExit(main())

