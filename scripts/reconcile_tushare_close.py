"""Cross-source reconciliation: Tushare staged closes vs BaoStock bars for each staged date."""

import argparse
import json
import pathlib
import subprocess

ROOT = pathlib.Path(__file__).resolve().parent.parent


def mysql_env():
    env = {}
    for line in (ROOT / ".env").read_text(encoding="utf-8-sig").splitlines():
        if "=" in line and not line.lstrip().startswith("#"):
            key, value = line.split("=", 1)
            env[key] = value.strip()
    return env


def query(sql, database="stock_market"):
    env = mysql_env()
    result = subprocess.run(
        ["docker", "exec", "-e", "MYSQL_PWD=" + env["MYSQL_ROOT_PASSWORD"], "aistock-sdd001-mysql-1",
         "mysql", "-uroot", "-N", "-B", "--default-character-set=utf8mb4", database, "-e", sql],
        check=True, capture_output=True, text=True, encoding="utf-8")
    return result.stdout.strip()


def compare(date, tolerance_price=0.011, tolerance_volume=0.001):
    candidate = json.loads(query(
        f"SELECT candidate_json FROM tushare_close_stage WHERE trade_date='{date}' AND state='STAGED'"))
    tushare = candidate["rows"]
    rows = query(
        "SELECT instrument_id,open_price,high_price,low_price,close_price,volume_shares,amount_yuan FROM ("
        "SELECT v.instrument_id,b.open_price,b.high_price,b.low_price,b.close_price,b.volume_shares,b.amount_yuan,"
        "ROW_NUMBER() OVER(PARTITION BY v.instrument_id ORDER BY v.published_at DESC,v.version_id DESC) rn "
        "FROM market_data_version v JOIN market_daily_bar b ON b.version_id=v.version_id "
        f"WHERE v.provider='baostock' AND b.trade_date='{date}') x WHERE rn=1")
    baostock = {}
    for line in rows.splitlines():
        parts = line.split("\t")
        if len(parts) == 7:
            baostock[parts[0]] = parts[1:]
    overlap = sorted(set(tushare) & set(baostock))
    price_mismatch = []
    volume_mismatch = []
    for stock in overlap:
        t = tushare[stock]
        b = baostock[stock]
        if max(abs(float(t[i]) - float(b[i])) for i in range(4)) > tolerance_price:
            price_mismatch.append(stock)
        volume = float(b[4])
        if abs(float(t[4]) - volume) > max(1.0, abs(volume) * tolerance_volume):
            volume_mismatch.append(stock)
    return {
        "date": date,
        "tushareRows": len(tushare),
        "baostockRows": len(baostock),
        "overlap": len(overlap),
        "priceMismatch": len(price_mismatch),
        "volumeMismatch": len(volume_mismatch),
        "priceMismatchExamples": price_mismatch[:5],
        "volumeMismatchExamples": volume_mismatch[:5],
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out", default=str(ROOT / "runtime" / "h4" / "reconcile-report.json"))
    args = parser.parse_args()
    dates = query("SELECT DISTINCT trade_date FROM tushare_close_stage WHERE state='STAGED' ORDER BY trade_date").splitlines()
    rows = [compare(day) for day in dates]
    result = {
        "generatedAt": __import__("datetime").datetime.now(__import__("datetime").timezone.utc).isoformat(),
        "tolerance": {"priceAbs": 0.011, "volumeRelative": 0.001, "volumeMinAbs": 1.0},
        "dates": rows,
        "totalOverlap": sum(r["overlap"] for r in rows),
        "totalPriceMismatch": sum(r["priceMismatch"] for r in rows),
        "totalVolumeMismatch": sum(r["volumeMismatch"] for r in rows),
    }
    path = pathlib.Path(args.out)
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(result, ensure_ascii=False, indent=2), encoding="utf-8")
    print(json.dumps({k: result[k] for k in ("totalOverlap", "totalPriceMismatch", "totalVolumeMismatch")}, ensure_ascii=False))
    for row in rows:
        print(json.dumps(row, ensure_ascii=False))


if __name__ == "__main__":
    main()
