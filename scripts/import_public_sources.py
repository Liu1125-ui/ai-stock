"""H11: import the latest H10 public-source snapshot into independent history tables.

No current 16/22 / 证监会 snapshot / business tables are modified.
"""

import json
import pathlib
import re
import subprocess
from datetime import datetime, timezone

ROOT = pathlib.Path(__file__).resolve().parent.parent
H10 = ROOT / "runtime" / "h10"
OUT = ROOT / "runtime" / "h11"


def env():
    values = {}
    for line in (ROOT / ".env").read_text(encoding="utf-8-sig").splitlines():
        if "=" in line and not line.lstrip().startswith("#"):
            key, value = line.split("=", 1)
            values[key] = value.strip()
    return values


def sql_escape(value):
    if value is None or value == "":
        return "NULL"
    return "'" + str(value).replace("\\", "\\\\").replace("'", "''") + "'"


def date_sql(value):
    text = str(value or "").strip()
    return "'" + text + "'" if re.fullmatch(r"[0-9]{4}-[0-9]{2}-[0-9]{2}", text) else "NULL"


def mysql_file(path):
    e = env()
    with open(path, "rb") as handle:
        result = subprocess.run(
            ["docker", "exec", "-i", "-e", "MYSQL_PWD=" + e["MYSQL_ROOT_PASSWORD"], "aistock-sdd001-mysql-1",
             "mysql", "-uroot", "--default-character-set=utf8mb4", "stock_market"], stdin=handle,
            capture_output=True)
    if result.returncode:
        raise RuntimeError(result.stderr.decode("utf-8", "replace")[:800])


def mysql_scalar(sql):
    e = env()
    result = subprocess.run(
        ["docker", "exec", "-e", "MYSQL_PWD=" + e["MYSQL_ROOT_PASSWORD"], "aistock-sdd001-mysql-1",
         "mysql", "-uroot", "-N", "-B", "--default-character-set=utf8mb4", "stock_market", "-e", sql],
        capture_output=True, text=True, encoding="utf-8")
    if result.returncode:
        raise RuntimeError(result.stderr[:500])
    return result.stdout.strip()


def main():
    latest = json.loads((H10 / "latest.json").read_text(encoding="utf-8"))
    snapshot = latest["snapshot"]
    folder = H10 / "snapshots" / snapshot
    delisted = json.loads((folder / "delisted.json").read_text(encoding="utf-8"))
    history = json.loads((folder / "sw-history.json").read_text(encoding="utf-8"))
    nodes = json.loads((folder / "sw-classification.json").read_text(encoding="utf-8"))
    stamp = datetime.now(timezone.utc).strftime("%Y-%m-%d %H:%M:%S")
    OUT.mkdir(parents=True, exist_ok=True)

    # 行业代码到名称：优先 6 位精确（去掉申万分类树的 S 前缀），否则 4 位唯一前缀；不猜测歧义。
    exact = {}
    prefix4 = {}
    for node in nodes:
        code = str(node.get("categoryCode") or "").lstrip("S")
        name = str(node.get("name") or "").strip()
        if not code or not name:
            continue
        if len(code) == 6:
            exact[code] = (str(node.get("categoryCode")), name)
        if len(code) == 4:
            prefix4.setdefault(code, []).append((str(node.get("categoryCode")), name))
    history_codes = sorted({str(r["industryCode"]) for r in history})
    mapping = {}
    exact_count = prefix_count = 0
    for code in history_codes:
        if code in exact:
            mapping[code] = {"nodeCode": exact[code][0], "name": exact[code][1], "method": "exact6"}
            exact_count += 1
        elif code[:4] in prefix4 and len(prefix4[code[:4]]) == 1:
            node = prefix4[code[:4]][0]
            mapping[code] = {"nodeCode": node[0], "name": node[1], "method": "prefix4"}
            prefix_count += 1
    unresolved = sorted(set(history_codes) - set(mapping))
    (OUT / "mapping.json").write_text(json.dumps({
        "snapshot": snapshot, "historyCodes": len(history_codes), "exact6": exact_count,
        "prefix4": prefix_count, "unresolved": len(unresolved), "unresolvedCodes": unresolved[:100],
        "note": "只映射可唯一确定的代码；未解析代码不猜测，保留原始 history_code"
    }, ensure_ascii=False, indent=2), encoding="utf-8")

    statements = ["START TRANSACTION;"]
    statements.append("DELETE FROM public_delisted_security;")
    for row in delisted:
        statements.append(
            "INSERT INTO public_delisted_security(instrument_id,name,exchange,list_date,delist_date,delist_date_column,source,snapshot_id,imported_at) VALUES("
            f"{sql_escape(row['instrumentId'])},{sql_escape(row['name'])},{sql_escape(row['exchange'])},"
            f"{date_sql(row.get('listDate'))},{date_sql(row.get('delistDate'))},{sql_escape(row.get('delistDateColumn'))},"
            f"{sql_escape(row.get('source'))},{sql_escape(snapshot)},{sql_escape(stamp)});")
    for start in range(0, len(history), 500):
        values = []
        for row in history[start:start + 500]:
            values.append(
                f"({sql_escape(snapshot)},{sql_escape(row['symbol'])},{sql_escape(row['exchange'])},"
                f"{date_sql(row['startDate'])},{sql_escape(row['industryCode'])},{date_sql(row.get('updateTime'))},{sql_escape(stamp)})")
        statements.append("INSERT INTO sw_industry_history(snapshot_id,symbol,exchange,start_date,industry_code,update_time,imported_at) VALUES\n"
                          + ",\n".join(values) + "\nON DUPLICATE KEY UPDATE exchange=VALUES(exchange),update_time=VALUES(update_time),imported_at=VALUES(imported_at);")
    values = []
    for node in nodes:
        values.append(
            f"({sql_escape(snapshot)},{sql_escape(node['categoryCode'])},{sql_escape(node['name'])},"
            f"{int(node['level']) if node.get('level') is not None else 'NULL'},{sql_escape(node.get('parentCode'))},"
            f"{date_sql(node.get('endDate'))},{sql_escape(stamp)})")
    statements.append("INSERT INTO sw_industry_node(snapshot_id,category_code,name,level_no,parent_code,end_date,imported_at) VALUES\n"
                      + ",\n".join(values) + "\nON DUPLICATE KEY UPDATE name=VALUES(name),level_no=VALUES(level_no),parent_code=VALUES(parent_code),end_date=VALUES(end_date),imported_at=VALUES(imported_at);")
    values = []
    for code, item in mapping.items():
        values.append(f"({sql_escape(snapshot)},{sql_escape(code)},{sql_escape(item['nodeCode'])},{sql_escape(item['name'])},{sql_escape(item['method'])},{sql_escape(stamp)})")
    if values:
        statements.append("INSERT INTO sw_industry_code_map(snapshot_id,history_code,node_code,name,match_method,imported_at) VALUES\n"
                          + ",\n".join(values) + "\nON DUPLICATE KEY UPDATE node_code=VALUES(node_code),name=VALUES(name),match_method=VALUES(match_method),imported_at=VALUES(imported_at);")
    statements.append("COMMIT;\n")
    sql_path = OUT / "import.sql"
    sql_path.write_text("\n".join(statements), encoding="utf-8")
    mysql_file(sql_path)

    reconciliation = {
        "snapshot": snapshot,
        "delistedRows": mysql_scalar("SELECT COUNT(*) FROM public_delisted_security"),
        "swHistoryRows": mysql_scalar(f"SELECT COUNT(*) FROM sw_industry_history WHERE snapshot_id='{snapshot}'"),
        "swNodes": mysql_scalar(f"SELECT COUNT(*) FROM sw_industry_node WHERE snapshot_id='{snapshot}'"),
        "swMappedCodes": mysql_scalar(f"SELECT COUNT(*) FROM sw_industry_code_map WHERE snapshot_id='{snapshot}'"),
        "mapping": {"historyCodes": len(history_codes), "exact6": exact_count, "prefix4": prefix_count, "unresolved": len(unresolved)},
        "currentStocks": mysql_scalar("SELECT COUNT(*) FROM instrument WHERE demo_only=false AND security_type='STOCK'"),
        "delistedOverlapCurrent": mysql_scalar("SELECT COUNT(*) FROM public_delisted_security d JOIN instrument i ON i.instrument_id=d.instrument_id WHERE i.demo_only=false AND i.listing_status='ACTIVE'"),
        "swCurrentOverlap": mysql_scalar("SELECT COUNT(DISTINCT h.symbol) FROM sw_industry_history h JOIN instrument i ON i.instrument_id=CONCAT(h.exchange,h.symbol) WHERE h.snapshot_id='" + snapshot + "' AND i.demo_only=false AND i.security_type='STOCK'"),
        "note": "独立历史表导入；16/22 当前仍读证监会 industry_snapshot；未切标准、未写 current 业务表；申万未解析代码保留原样",
    }
    (OUT / "reconcile.json").write_text(json.dumps(reconciliation, ensure_ascii=False, indent=2), encoding="utf-8")
    print(json.dumps(reconciliation, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
