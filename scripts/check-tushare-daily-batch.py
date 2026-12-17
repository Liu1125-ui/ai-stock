"""Probe one Tushare trade date without storing credentials or importing data."""
import argparse
import csv
from datetime import date, datetime, timedelta, timezone
from decimal import Decimal
import getpass
import hashlib
import json
from pathlib import Path
import re
import sqlite3
import subprocess
import time
import urllib.error
import urllib.request
import warnings

ENDPOINT = "https://api.tushare.pro"
FIELDS = ("ts_code", "trade_date", "open", "high", "low", "close", "vol", "amount")
PRICE_FIELDS = ("open", "high", "low", "close")
SAMPLES = ("SH600021", "SH600030", "SZ000002", "SZ002216")
RESULT_DIR = Path(__file__).resolve().parents[1] / "runtime" / "tushare-batch-probe"
RESPONSE_LIMIT = 4 * 1024 * 1024
CHINA_TIME = timezone(timedelta(hours=8))


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


def market_rows(sql):
    command = [
        "docker", "exec", "-i", "aistock-sdd001-mysql-1", "sh", "-c",
        'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql -uroot --batch --skip-column-names',
    ]
    result = subprocess.run(command, input=sql, encoding="utf-8", capture_output=True, timeout=15)
    if result.returncode:
        raise RuntimeError("本机行情数据库不可用")
    return list(csv.reader(result.stdout.splitlines(), delimiter="\t"))


def confirmed_sessions(start, end, rows):
    expected_days = (end - start).days + 1
    sessions = []
    entries = list(rows)
    if expected_days <= 0 or len(entries) != expected_days:
        raise ValueError("本机交易日历没有覆盖整个实验窗口")
    for offset, (value, count, open_count) in enumerate(entries):
        day = start + timedelta(days=offset)
        if value != day.isoformat() or int(count) != len(SAMPLES) or int(open_count) not in (0, len(SAMPLES)):
            raise ValueError("本机样本的交易日历不完整或不一致")
        if int(open_count):
            sessions.append(day)
    return sessions


def local_sessions(start, end):
    sample_ids = ",".join(f"'{stock}'" for stock in SAMPLES)
    sql = f"""
START TRANSACTION READ ONLY;
SELECT c.calendar_date,COUNT(DISTINCT h.instrument_id),SUM(c.is_open)
FROM stock_market.instrument_data_head h
JOIN stock_market.market_calendar_day c ON c.version_id=h.version_id
WHERE h.provider='baostock' AND h.price_basis='RAW' AND h.instrument_id IN ({sample_ids})
  AND c.calendar_date BETWEEN '{start.isoformat()}' AND '{end.isoformat()}'
GROUP BY c.calendar_date ORDER BY c.calendar_date;
COMMIT;
"""
    return confirmed_sessions(start, end, market_rows(sql))


def independent_open(day):
    sql = f"""
START TRANSACTION READ ONLY;
SELECT c.open_flag
FROM stock_market.independent_calendar_head h
JOIN stock_market.independent_calendar_version v ON v.version_id=h.version_id
JOIN JSON_TABLE(v.candidate_json,'$.days[*]' COLUMNS (
    calendar_day DATE PATH '$.date', open_flag VARCHAR(5) PATH '$.open'
)) c ON c.calendar_day='{day.isoformat()}'
WHERE h.provider='baostock' AND v.provider=h.provider
  AND '{day.isoformat()}' BETWEEN v.range_start AND v.range_end;
COMMIT;
"""
    rows = market_rows(sql)
    if rows == [["true"]]:
        return True
    if rows == [["false"]]:
        return False
    return None


def close_decision(now, is_open, staged_status):
    if now.astimezone(CHINA_TIME).hour < 18:
        return "WAITING_CUTOFF"
    if is_open is None:
        return "CALENDAR_UNVERIFIED"
    if not is_open:
        return "MARKET_CLOSED"
    if staged_status == "ready":
        return "ALREADY_STAGED"
    if staged_status != "missing":
        return "STAGING_REVIEW"
    return "READY"


def close_plan(now):
    day = now.astimezone(CHINA_TIME).date()
    path = RESULT_DIR / "tushare-daily-staging.sqlite"
    try:
        status = "missing"
        if path.is_file():
            with sqlite3.connect(path.as_uri() + "?mode=ro", uri=True) as db:
                status = audit_staged(db, [day])["days"][day.isoformat()]["state"]
        return day, close_decision(now, independent_open(day), status)
    except (OSError, RuntimeError, ValueError, sqlite3.Error, subprocess.TimeoutExpired):
        return day, "DEPENDENCY_UNAVAILABLE"


def pending_sessions(db, sessions):
    statuses = audit_staged(db, sessions)["days"]
    if any(item["state"] not in {"missing", "ready"} for item in statuses.values()):
        raise ValueError("暂存已有冲突或异常版本，先核验后再续跑")
    return [day for day in sessions if statuses[day.isoformat()]["state"] == "missing"]


def baseline(day):
    sample_ids = ",".join(f"'{stock}'" for stock in SAMPLES)
    sql = f"""
START TRANSACTION READ ONLY;
SELECT i.instrument_id,
       b.open_price,b.high_price,b.low_price,b.close_price,b.volume_shares,b.amount_yuan
FROM stock_market.instrument i
LEFT JOIN stock_market.instrument_data_head h ON h.instrument_id=i.instrument_id
     AND h.provider='baostock' AND h.price_basis='RAW'
LEFT JOIN stock_market.market_data_version v ON v.version_id=h.version_id AND v.status='AVAILABLE'
LEFT JOIN stock_market.market_daily_bar b ON b.version_id=v.version_id
     AND b.trade_date='{day.isoformat()}' AND i.instrument_id IN ({sample_ids})
WHERE i.demo_only=FALSE AND i.listing_status='ACTIVE'
  AND i.instrument_id REGEXP '^(SH|SZ)[0-9]{{6}}$';
COMMIT;
"""
    rows = market_rows(sql)
    catalogue = set()
    samples = {}
    for stock, *row in rows:
        catalogue.add(stock)
        if stock in SAMPLES and all(value != "NULL" for value in row):
            samples[stock] = [Decimal(value) for value in row]
    if not catalogue:
        raise RuntimeError("本机沪深目录为空")
    return catalogue, samples


def analyze(response, day, catalogue, samples):
    data = response["data"]
    columns = data["fields"]
    if len(columns) != len(set(columns)) or not set(FIELDS).issubset(columns):
        raise ValueError("缺少日线字段或字段重复")
    rows = data["items"]
    if not isinstance(rows, list):
        raise ValueError("日线列表格式不正确")
    by_id = {}
    duplicates = set()
    invalid = 0
    outside_markets = 0
    expected = day.strftime("%Y%m%d")
    for raw in rows:
        if not isinstance(raw, list) or len(raw) != len(columns):
            invalid += 1
            continue
        row = dict(zip(columns, raw))
        match = re.fullmatch(r"([0-9]{6})\.(SH|SZ|BJ)", str(row["ts_code"]))
        if not match or row["trade_date"] != expected:
            invalid += 1
            continue
        ticker, market = match.groups()
        if market == "BJ":
            outside_markets += 1
            continue
        stock = market + ticker
        try:
            values = [Decimal(str(row[key])) for key in (*PRICE_FIELDS, "vol", "amount")]
            if not all(value.is_finite() for value in values):
                raise ValueError
            op, high, low, close, vol, amount = values
            if min(op, high, low, close) <= 0 or low > min(op, close) or high < max(op, close):
                raise ValueError
            if vol < 0 or amount < 0:
                raise ValueError
        except (ArithmeticError, ValueError):
            invalid += 1
            continue
        if stock in by_id:
            duplicates.add(stock)
            continue
        by_id[stock] = [op, high, low, close, vol * 100, amount * 1000]

    comparisons = []
    for stock in SAMPLES:
        source = by_id.get(stock)
        current = samples.get(stock)
        item = {"instrument_id": stock}
        if source is None or current is None:
            item["state"] = "source_or_local_sample_missing"
        elif stock in duplicates:
            item["state"] = "duplicate"
        else:
            item.update(
                state="compared",
                ohlc_equal=source[:4] == current[:4],
                max_ohlc_difference=str(max(abs(a - b) for a, b in zip(source[:4], current[:4]))),
                volume_share_difference=str(source[4] - current[4]),
                amount_yuan_difference=str(source[5] - current[5]),
            )
        comparisons.append(item)

    matched = (by_id.keys() & catalogue) - duplicates
    return {
        "rows_returned": len(rows),
        "row_limit_reached": len(rows) >= 6000,
        "invalid_rows": invalid,
        "duplicate_codes": sorted(duplicates),
        "beijing_rows_excluded": outside_markets,
        "catalogue_size": len(catalogue),
        "matched_catalogue": len(matched),
        "by_market": {
            market: {
                "local": sum(code.startswith(market) for code in catalogue),
                "matched": sum(code.startswith(market) for code in matched),
            }
            for market in ("SH", "SZ")
        },
        "missing_from_response": sorted(catalogue - by_id.keys()),
        "outside_local_catalogue": sorted(by_id.keys() - catalogue),
        "samples": comparisons,
        "_normalized_rows": {stock: by_id[stock] for stock in sorted(matched)},
    }


def stage_daily(db, day, analysis):
    if analysis["row_limit_reached"] or analysis["invalid_rows"] or analysis["duplicate_codes"]:
        raise ValueError("批次包含截断风险、无效行或重复代码")
    rows = analysis["_normalized_rows"]
    if not rows or len(rows) * 100 < analysis["catalogue_size"] * 95:
        raise ValueError("覆盖低于隔离演练门槛，暂存已跳过")
    normalized = [
        (stock, *(format(value.normalize(), "f") for value in values))
        for stock, values in rows.items()
    ]
    identity = ["tushare", day.isoformat(), normalized]
    version = hashlib.sha256(json.dumps(identity, separators=(",", ":")).encode()).hexdigest()
    db.execute("PRAGMA foreign_keys = ON")
    db.executescript("""
        CREATE TABLE IF NOT EXISTS staged_daily_batch (
            version TEXT PRIMARY KEY,
            provider TEXT NOT NULL CHECK (provider = 'tushare'),
            trade_date TEXT NOT NULL,
            rows_expected INTEGER NOT NULL CHECK (rows_expected > 0)
        );
        CREATE TABLE IF NOT EXISTS staged_daily_bar (
            version TEXT NOT NULL REFERENCES staged_daily_batch(version),
            instrument_id TEXT NOT NULL,
            open_price TEXT NOT NULL,
            high_price TEXT NOT NULL,
            low_price TEXT NOT NULL,
            close_price TEXT NOT NULL,
            volume_shares TEXT NOT NULL,
            amount_yuan TEXT NOT NULL,
            PRIMARY KEY (version, instrument_id)
        );
    """)
    with db:
        inserted = db.execute("""
            INSERT INTO staged_daily_batch(version, provider, trade_date, rows_expected)
            VALUES (?, 'tushare', ?, ?) ON CONFLICT(version) DO NOTHING
        """, (version, day.isoformat(), len(normalized))).rowcount
        if inserted:
            db.executemany(
                "INSERT INTO staged_daily_bar VALUES (?,?,?,?,?,?,?,?)",
                ((version, *row) for row in normalized),
            )
        saved = db.execute("""
            SELECT instrument_id,open_price,high_price,low_price,close_price,volume_shares,amount_yuan
            FROM staged_daily_bar WHERE version = ? ORDER BY instrument_id
        """, (version,)).fetchall()
        if saved != normalized:
            raise sqlite3.IntegrityError("暂存日线回读与已校验输入不一致")
    return {"version": version, "rows": len(saved), "reused": not bool(inserted)}


def audit_staged(db, days):
    dates = sorted(set(days))
    coverage = {}
    for day in dates:
        versions = db.execute(
            "SELECT version,rows_expected FROM staged_daily_batch WHERE provider='tushare' AND trade_date=?",
            (day.isoformat(),),
        ).fetchall()
        if not versions:
            coverage[day.isoformat()] = {"state": "missing"}
            continue
        if len(versions) != 1:
            coverage[day.isoformat()] = {"state": "multiple_versions", "versions": len(versions)}
            continue
        version, expected = versions[0]
        stocks = {
            stock for (stock,) in db.execute("SELECT instrument_id FROM staged_daily_bar WHERE version=?", (version,))
        }
        if len(stocks) != expected:
            coverage[day.isoformat()] = {"state": "row_count_mismatch"}
            continue
        coverage[day.isoformat()] = {"state": "ready", "version": version, "rows": len(stocks), "codes": stocks}
    ready = [set(item.pop("codes")) for item in coverage.values() if item["state"] == "ready"]
    full_span = len(ready) == len(dates)
    continuous = set.intersection(*ready) if full_span and ready else set()
    return {
        "days": coverage,
        "all_days_ready": full_span,
        "stocks_with_every_requested_day": len(continuous) if full_span else None,
        "covered_samples": {
            stock: stock in continuous for stock in SAMPLES
        } if full_span else None,
    }


def complete_histories(db, days):
    audit = audit_staged(db, days)
    if not audit["all_days_ready"]:
        raise ValueError("指定日期尚未全部通过暂存核对")
    versions = {day: data["version"] for day, data in audit["days"].items()}
    histories = {}
    for day, version in versions.items():
        rows = db.execute("""
            SELECT instrument_id,open_price,high_price,low_price,close_price,volume_shares,amount_yuan
            FROM staged_daily_bar WHERE version=? ORDER BY instrument_id
        """, (version,))
        for stock, *values in rows:
            histories.setdefault(stock, []).append([day, *values])
    complete = {stock: rows for stock, rows in histories.items() if len(rows) == len(versions)}
    return {
        "provider": "tushare",
        "batch_versions": versions,
        "histories": complete,
        "excluded_incomplete_stocks": sorted(histories.keys() - complete.keys()),
    }


def request_daily(day, token):
    payload = json.dumps({
        "api_name": "daily", "token": token,
        "params": {"trade_date": day.strftime("%Y%m%d")}, "fields": ",".join(FIELDS),
    }).encode()
    request = urllib.request.Request(
        ENDPOINT, data=payload, headers={"Content-Type": "application/json"}, method="POST"
    )
    opener = urllib.request.build_opener(NoRedirect())
    with opener.open(request, timeout=25) as response:
        body = response.read(RESPONSE_LIMIT + 1)
        if len(body) > RESPONSE_LIMIT:
            raise ValueError("响应超出检查上限")
    return json.loads(body)


def self_test():
    day = date(2026, 12, 3)
    rows = [
        ["600021.SH", "20261203", 10, 12, 9, 11, 12.34, 10.5],
        ["000002.SZ", "20261203", 30, 31, 29, 30, 25, 38],
        ["000002.SZ", "20261203", 30, 31, 29, 30, 25, 38],
        ["920002.BJ", "20261203", 10, 12, 9, 11, 12, 10],
        ["600030.SH", "20261202", 10, 12, 9, 11, 12, 10],
    ]
    expected = list(map(Decimal, ("10", "12", "9", "11", "1234", "10500")))
    result = analyze(
        {"data": {"fields": FIELDS, "items": rows}}, day,
        {"SH600021", "SZ000002", "SH600030"}, {"SH600021": expected}
    )
    assert result["matched_catalogue"] == 1
    assert result["invalid_rows"] == 1
    assert result["duplicate_codes"] == ["SZ000002"]
    assert result["missing_from_response"] == ["SH600030"]
    assert result["beijing_rows_excluded"] == 1
    assert result["samples"][0]["ohlc_equal"]
    assert Decimal(result["samples"][0]["volume_share_difference"]) == 0
    assert Decimal(result["samples"][0]["amount_yuan_difference"]) == 0
    print("PASS: date check, duplicate exclusion, market coverage and amount/volume conversions")
    valid = rows[:2]
    report = analyze({"data": {"fields": FIELDS, "items": valid}}, day,
                     {"SH600021", "SZ000002"}, {"SH600021": expected})
    with sqlite3.connect(":memory:") as db:
        first = stage_daily(db, day, report)
        replay = stage_daily(db, day, report)
        assert first["rows"] == replay["rows"] == 2
        assert first["version"] == replay["version"]
        assert not first["reused"] and replay["reused"]
        revised = [valid[0].copy(), valid[1]]
        revised[0][5] = 11.25
        correction = analyze({"data": {"fields": FIELDS, "items": revised}}, day,
                             {"SH600021", "SZ000002"}, {})
        assert stage_daily(db, day, correction)["version"] != first["version"]
        assert db.execute("SELECT COUNT(*) FROM staged_daily_bar WHERE version = ?", (first["version"],)).fetchone()[0] == 2
        try:
            stage_daily(db, day, result)
        except ValueError:
            pass
        else:
            raise AssertionError("Invalid batch was staged")
    print("PASS: atomic staging, repeat deduplication and historical snapshot preservation")
    previous = date(2026, 12, 2)
    previous_rows = [["600021.SH", "20261202", 10, 12, 9, 11, 12, 10]]
    with sqlite3.connect(":memory:") as db:
        stage_daily(db, day, report)
        assert not audit_staged(db, [previous, day])["all_days_ready"]
        try:
            complete_histories(db, [previous, day])
        except ValueError:
            pass
        else:
            raise AssertionError("Export allowed without a required day")
        prior = analyze({"data": {"fields": FIELDS, "items": previous_rows}}, previous, {"SH600021"}, {})
        stage_daily(db, previous, prior)
        combined = complete_histories(db, [day, previous])
        assert list(combined["histories"]) == ["SH600021"]
        assert [item[0] for item in combined["histories"]["SH600021"]] == ["2026-12-02", "2026-12-03"]
        assert combined["excluded_incomplete_stocks"] == ["SZ000002"]
    print("PASS: missing days block staging export; only complete same-source histories are exported")
    confirmed = confirmed_sessions(previous, day, [
        (previous.isoformat(), "4", "4"), (day.isoformat(), "4", "4"),
    ])
    assert confirmed == [previous, day]
    with sqlite3.connect(":memory:") as db:
        stage_daily(db, day, report)
        assert pending_sessions(db, confirmed) == [previous]
    try:
        confirmed_sessions(previous, day, [(previous.isoformat(), "4", "3"), (day.isoformat(), "4", "4")])
    except ValueError:
        pass
    else:
        raise AssertionError("Inconsistent trading calendars were accepted")
    print("PASS: calendar agreement and resuming only missing sessions")
    before = datetime.fromisoformat("2026-12-04T17:59:00+08:00")
    after = datetime.fromisoformat("2026-12-04T18:00:00+08:00")
    assert close_decision(before, True, "missing") == "WAITING_CUTOFF"
    assert close_decision(after, None, "missing") == "CALENDAR_UNVERIFIED"
    assert close_decision(after, False, "missing") == "MARKET_CLOSED"
    assert close_decision(after, True, "ready") == "ALREADY_STAGED"
    assert close_decision(after, True, "multiple_versions") == "STAGING_REVIEW"
    assert close_decision(after, True, "missing") == "READY"
    print("PASS: close cutoff, verified sessions and duplicate-run suppression")


def main():
    parser = argparse.ArgumentParser(description="只读检查 Tushare 按日期批量日线")
    parser.add_argument("--trade-date", type=date.fromisoformat, action="append")
    parser.add_argument("--history-from", type=date.fromisoformat)
    parser.add_argument("--history-to", type=date.fromisoformat)
    parser.add_argument("--plan-only", action="store_true", help="仅列出仍需查询的已核验交易日")
    parser.add_argument("--close-probe", action="store_true", help="18:00 后仅在有独立日历证据时暂存当日日线")
    parser.add_argument("--self-test", action="store_true")
    parser.add_argument("--stage", action="store_true", help="在独立 SQLite 库做隔离回放")
    parser.add_argument("--audit-staged", action="store_true", help="仅核对本机暂存库中的指定日期")
    parser.add_argument("--export-staged", action="store_true", help="仅导出覆盖指定日期的同源历史到隔离目录")
    args = parser.parse_args()
    if args.self_test:
        self_test()
        return
    history = args.history_from is not None or args.history_to is not None
    if args.close_probe:
        if history or args.trade_date or args.audit_staged or args.export_staged:
            parser.error("收盘隔离试跑只查询当天，不能混用历史参数")
        day, status = close_plan(datetime.now(CHINA_TIME))
        print(f"收盘隔离试跑日期 {day.isoformat()}，状态 {status}")
        if status != "READY" or args.plan_only:
            return
        days = [day]
        args.stage = True
    elif history:
        start, end = args.history_from, args.history_to
        if args.trade_date or not start or not end or not 0 <= (end - start).days < 100 or end >= date.today():
            parser.error("历史窗口限于今天以前的最多 100 个自然日")
        try:
            days = local_sessions(start, end)
        except (RuntimeError, OSError, subprocess.TimeoutExpired, ValueError) as error:
            parser.error(str(error))
        if not days:
            parser.error("验证窗口没有交易日")
    else:
        if not args.trade_date:
            parser.error("需要指定 --trade-date 或完整历史区间")
        days = sorted(set(args.trade_date))
        if len(days) > 3:
            parser.error("单次实验最多查询三个明确指定的交易日")
    if args.audit_staged or args.export_staged:
        path = RESULT_DIR / "tushare-daily-staging.sqlite"
        with sqlite3.connect(path.as_uri() + "?mode=ro", uri=True) as db:
            if args.audit_staged:
                print(json.dumps(audit_staged(db, days), ensure_ascii=False, indent=2))
            else:
                try:
                    histories = complete_histories(db, days)
                except ValueError as error:
                    parser.error(str(error))
                stamp = datetime.now().strftime("%Y%m%d_%H%M%S_%f")
                file = RESULT_DIR / f"historical_fixture_{stamp}.json"
                file.write_text(json.dumps(histories, ensure_ascii=False), encoding="utf-8")
                print(f'已导出 {len(histories["histories"])} 只股票的同源记录：{file}')
        return
    if history:
        if not args.stage and not args.plan_only:
            parser.error("历史取数必须使用 --stage 保存并支持续跑")
        path = RESULT_DIR / "tushare-daily-staging.sqlite"
        try:
            if path.is_file():
                with sqlite3.connect(path.as_uri() + "?mode=ro", uri=True) as db:
                    pending = pending_sessions(db, days)
            else:
                pending = days
        except (ValueError, sqlite3.Error) as error:
            parser.error(str(error))
        print(f"已核验交易日 {len(days)} 个，已保存 {len(days) - len(pending)} 个，剩余 {len(pending)} 个。")
        days = pending
    if args.plan_only or not days:
        print("待查询日期：" + "、".join(day.isoformat() for day in days))
        return
    print(f"将按交易日逐次只读查询 {len(days)} 次。")
    print("仅请求以上日期。接口报错后停止，本次 Token 不保存。")
    try:
        with warnings.catch_warnings():
            warnings.simplefilter("error", getpass.GetPassWarning)
            token = getpass.getpass("请输入 Tushare Token（输入不显示）：").strip()
    except (getpass.GetPassWarning, EOFError):
        print("终端不支持隐藏输入，实验尚未发起。")
        return
    if not token:
        print("Token 为空，实验尚未发起。")
        return
    for index, day in enumerate(days):
        if index:
            time.sleep(4 if history else 2)
        try:
            catalogue, samples = baseline(day)
        except (RuntimeError, OSError, subprocess.TimeoutExpired):
            print("本机股票数据库不可用，已保留此前成功结果。")
            break
        print(f"检查 {day.isoformat()}，沪深目录 {len(catalogue)} 只，BaoStock 样本 {len(samples)} 只。")
        if not check_day(day, token, catalogue, samples, args.stage):
            print("本日未通过，请先核对报告，已停止剩余请求。")
            break


def check_day(day, token, catalogue, samples, stage):
    report = {"trade_date": day.isoformat(), "checked_at": datetime.now().astimezone().isoformat()}
    started = time.monotonic()
    try:
        response = request_daily(day, token)
        report["fetch_seconds"] = round(time.monotonic() - started, 3)
        report["code"] = response["code"]
        if response["code"] == 0:
            analysis = analyze(response, day, catalogue, samples)
            if stage:
                stage_started = time.monotonic()
                try:
                    RESULT_DIR.mkdir(parents=True, exist_ok=True)
                    staging_path = RESULT_DIR / "tushare-daily-staging.sqlite"
                    with sqlite3.connect(staging_path, timeout=5) as db:
                        saved = stage_daily(db, day, analysis)
                        replay = stage_daily(db, day, analysis)
                    if not replay["reused"] or replay["version"] != saved["version"]:
                        raise sqlite3.IntegrityError("同批回放未复用版本")
                    report["staging"] = {
                        **saved, "state": "staged_and_replayed",
                        "elapsed_seconds": round(time.monotonic() - stage_started, 3),
                    }
                except ValueError as error:
                    report["staging"] = {"state": "rejected", "reason": str(error)}
                except (sqlite3.Error, OSError):
                    report["staging"] = {"state": "storage_failed"}
            analysis.pop("_normalized_rows")
            report.update(status="returned", **analysis)
        else:
            notice = str(response.get("msg") or "").replace(token, "[已隐藏]")[:280]
            report.update(status="api_rejected", message=notice)
    except urllib.error.HTTPError as error:
        report.update(status="http_error", http_status=error.code)
    except (urllib.error.URLError, TimeoutError, OSError):
        report.update(status="connection_failed")
    except (ValueError, KeyError, TypeError):
        report.update(status="invalid_response")
    report["elapsed_seconds"] = round(time.monotonic() - started, 3)
    RESULT_DIR.mkdir(parents=True, exist_ok=True)
    output = RESULT_DIR / f"result_{datetime.now().strftime('%Y%m%d_%H%M%S_%f')}.json"
    output.write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")
    print("结果状态：" + report["status"])
    if report["status"] == "returned":
        print(f'实际返回 {report["rows_returned"]} 行，覆盖本地目录 {report["matched_catalogue"]}/{len(catalogue)} 只。')
    print(f"报告已保存：{output}")
    return report["status"] == "returned" and (not stage or report["staging"]["state"] == "staged_and_replayed")


if __name__ == "__main__":
    try:
        main()
    except KeyboardInterrupt:
        print("\n已取消本次检查。")
