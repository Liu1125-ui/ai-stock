"""Scheduled, read-only OpenD quote client. Market service owns calendar and checkpoints."""
import json
import re
from pathlib import Path
import os
import subprocess
import sys
import time
from datetime import date
from http.client import HTTPConnection
from futu_hk_daily import PILOTS, collect, publish


def plan(token):
    http = HTTPConnection(os.environ["HK_MARKET_HOST"], int(os.environ["HK_MARKET_PORT"]), timeout=10)
    try:
        http.request("GET", "/internal/v1/realtime/hk-daily/plan",
                     headers={"X-Quote-Token": token})
        response = http.getresponse()
        if response.status != 200:
            raise RuntimeError(f"plan status {response.status}")
        data = json.load(response)
        pending = data["pending"]
        if not isinstance(pending, list) or not all(isinstance(x,str) and re.fullmatch(r"HK[0-9]{5}",x) for x in pending):
            raise ValueError("invalid plan")
        return date.fromisoformat(data["through"]), list(dict.fromkeys(pending))
    finally:
        http.close()


def connect():
    import futu
    return futu.OpenQuoteContext(host="host.docker.internal", port=11111)


def select_batch(pending, tried, now):
    ready = [code for code in pending if code not in tried or now-tried[code]>=300]
    return sorted(ready, key=lambda code:tried.get(code,0))[:6]


def once(token, state=None):
    day, pending = plan(token)
    if state is not None:
        prior = json.loads(state.read_text()) if state.exists() else {}
        tried = {k:v for k,v in prior.items() if k in pending}
        pending = select_batch(pending, tried, time.time())
    print("through", day, "batch size",len(pending), flush=True)
    if not pending:
        return 0
    import futu
    context = connect()
    failed = False
    try:
        for code in pending:
            try:
                if state is not None:
                    tried[code]=time.time()
                    temp=state.with_suffix(".new")
                    temp.write_text(json.dumps(tried))
                    temp.replace(state)
                batch = collect(context, futu, code, day)
                publish(batch, token)
                print(code, "published", day, flush=True)
            except Exception as error:
                failed = True
                print(code, "deferred", type(error).__name__, flush=True)
    finally:
        context.close()
    return int(failed)


def serve():
    while True:
        try:
            result = subprocess.run([sys.executable, "-u", __file__, "--once"], timeout=100)
            if result.returncode:
                print("retry next cycle", flush=True)
        except subprocess.TimeoutExpired:
            print("OpenD timeout; retry next cycle", flush=True)
        time.sleep(30)


if __name__ == "__main__":
    if sys.argv[1:] == ["--once"]:
        sys.exit(once(os.environ["AISTOCK_MARKET_LIVE_PILOT_TOKEN"],Path("/tmp/hk-attempts.json")))
    serve()