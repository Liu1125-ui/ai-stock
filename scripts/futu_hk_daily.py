"""One bounded OpenD daily snapshot per supported HK instrument; never logs in."""
from datetime import datetime, timezone, timedelta
from http.client import HTTPConnection
import json
import os
import socket
import re
import sys

HK = timezone(timedelta(hours=8))
PILOTS = ("HK00700", "HK09988")


def cutoff(now):
    local = now.astimezone(HK)
    day = local.date() - timedelta(days=int(local.hour < 21))
    while day.weekday() > 4:
        day -= timedelta(days=1)
    return day


def collect(ctx, sdk, instrument, day):
    if not re.fullmatch(r"HK[0-9]{5}", instrument):
        raise ValueError("unsupported instrument")
    code = "HK." + instrument[2:]
    status, frame, remaining = ctx.request_history_kline(
        code, start=(day - timedelta(days=395)).isoformat(), end=day.isoformat(),
        ktype=sdk.KLType.K_DAY, autype=sdk.AuType.NONE, max_count=500)
    if status != sdk.RET_OK or remaining:
        raise RuntimeError("history unavailable or incomplete")
    bars = []
    for row in frame.to_dict("records"):
        if row["code"] != code:
            raise ValueError("unexpected instrument")
        date = datetime.fromisoformat(row["time_key"]).date()
        if date > day:
            raise ValueError("unexpected session")
        prices = {key: str(row[key]) for key in ("open", "high", "low", "close")}
        bars.append(dict(prices, date=date.isoformat(), tradeStatus=1))
    if not 1 <= len(bars) <= 300:
        raise ValueError("incomplete history")
    return dict(id=instrument, through=day.isoformat(), basis="RAW", bars=bars)


def publish(batch, token):
    http = HTTPConnection(os.getenv("HK_MARKET_HOST","127.0.0.1"), int(os.getenv("HK_MARKET_PORT","18082")), timeout=10)
    try:
        http.request("POST", "/internal/v1/realtime/hk-daily", json.dumps(batch),
                     {"Content-Type": "application/json", "X-Quote-Token": token})
        response = http.getresponse()
        if response.status != 204:
            raise RuntimeError("publication refused")
    finally:
        http.close()


def main():
    token = os.getenv("AISTOCK_MARKET_LIVE_PILOT_TOKEN")
    if not token:
        return 2
    try:
        with socket.create_connection(("127.0.0.1", 11111), timeout=2):
            pass
    except OSError:
        print("OpenD offline; previous snapshots retained")
        return 3
    import futu
    ctx = futu.OpenQuoteContext(host="127.0.0.1", port=11111)
    failed = False
    try:
        day = cutoff(datetime.now(HK))
        for instrument in PILOTS:
            try:
                batch = collect(ctx, futu, instrument, day)
                publish(batch, token)
                print(instrument, "published", batch["bars"][-1]["date"])
            except Exception as exc:
                print(instrument, "update not confirmed", type(exc).__name__)
                failed = True
    finally:
        ctx.close()
    return int(failed)


if __name__ == "__main__":
    sys.exit(main())
