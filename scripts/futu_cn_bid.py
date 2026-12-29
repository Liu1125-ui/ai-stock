# A-share best bids from the user's OpenD on the private Docker network.
from datetime import datetime, timedelta, timezone
from decimal import Decimal
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import os
import re
import socket
from threading import Lock
from time import monotonic, sleep

from futu import OpenQuoteContext, RET_OK, SubType

SHANGHAI = timezone(timedelta(hours=8))
CODE = re.compile(r"/(bid|ask)/((?:SH|SZ)[0-9]{6})(?:\?since=([0-9]{13}))?")
HOST = os.getenv("CN_OPEND_HOST", "host.docker.internal")
PORT = int(os.getenv("CN_OPEND_PORT", "11111"))
MARKET_STATE_TTL = 20.0
MARKET_STATE_BACKOFF = 6.0
MARKET_STATE_WINDOW = 30.0
MARKET_STATE_MAX_CALLS = 6
ACTIVE_STATES = {"MORNING", "AFTERNOON"}
lock = Lock()
context = None
subscribed = set()
market_states = {}
wanted_codes = set()
market_state_calls = []
market_state_backoff_until = 0.0


def close_context():
    global context, market_state_backoff_until
    if context is not None:
        try:
            context.close()
        except Exception:
            pass
    context = None
    subscribed.clear()
    market_states.clear()
    market_state_backoff_until = 0.0


def is_rate_limit_error(message):
    if not isinstance(message, str):
        return False
    return "频率太高" in message or "frequency" in message.lower()


def get_cached_market_state(code, now_mono=None):
    global market_state_backoff_until
    if now_mono is None:
        now_mono = monotonic()
    if len(wanted_codes) >= 200 and code not in wanted_codes:
        wanted_codes.clear()
    wanted_codes.add(code)
    market_state_calls[:] = [t for t in market_state_calls if now_mono - t < MARKET_STATE_WINDOW]
    cached = market_states.get(code)
    if cached is not None and now_mono - cached[1] < MARKET_STATE_TTL:
        return cached[0]
    if now_mono < market_state_backoff_until or len(market_state_calls) >= MARKET_STATE_MAX_CALLS:
        return None
    batch = sorted(wanted_codes | subscribed | {code})
    market_state_calls.append(now_mono)
    status, market = context.get_market_state(batch)
    if status != RET_OK:
        if is_rate_limit_error(market):
            market_state_backoff_until = now_mono + MARKET_STATE_BACKOFF
            return None
        close_context()
        return None
    seen = {}
    for row in market.itertuples(index=False):
        seen[row.code] = row.market_state
        market_states[row.code] = (row.market_state, now_mono)
    return seen.get(code)


def normalize_bid(instrument, book, now, side="bid"):
    code = instrument[:2] + "." + instrument[2:]
    if book.get("code") != code or book.get("order_book_type") != "NORMAL" or not book.get(side.title()):
        return None
    raw_price, raw_quantity, *_ = book[side.title()][0]
    price = Decimal(str(raw_price)) * 100
    quantity = Decimal(str(raw_quantity))
    stamp = datetime.fromisoformat(book["svr_recv_time_" + side]).replace(tzinfo=SHANGHAI)
    if not price.is_finite() or not quantity.is_finite():
        return None
    if not 0 < price <= 100_000_000 or price != price.to_integral_value():
        return None
    if not 0 < quantity <= 1_000_000_000 or quantity != quantity.to_integral_value():
        return None
    if stamp.date() != now.date() or not timedelta(0) <= now - stamp <= timedelta(seconds=15):
        return None
    return {"instrumentId": instrument, "source": "FUTU_OPEND", "priceFen": int(price),
            "quantity": int(quantity), "quoteTime": stamp.isoformat()}


def wait_for_bid(fetch, since):
    deadline = monotonic() + (3.25 if since else 0)
    while True:
        bid = fetch()
        if bid and (since is None or datetime.fromisoformat(bid["quoteTime"]) >= since):
            return bid
        time_left = deadline - monotonic()
        if time_left <= 0:
            return None
        sleep(min(0.35, time_left))


def read_bid(instrument, since=None, side="bid"):
    global context
    code = instrument[:2] + "." + instrument[2:]
    if context is None:
        with socket.create_connection((HOST, PORT), timeout=0.5):
            pass
        context = OpenQuoteContext(host=HOST, port=PORT)
    state = get_cached_market_state(code)
    if state not in ACTIVE_STATES:
        return None
    if code not in subscribed:
        status, _ = context.subscribe([code], [SubType.ORDER_BOOK], is_first_push=False,
                                      subscribe_push=False)
        if status != RET_OK:
            return None
        subscribed.add(code)
    def fetch():
        status, book = context.get_order_book(code, num=1)
        if status != RET_OK:
            subscribed.discard(code)
            return None
        try:
            return normalize_bid(instrument, book, datetime.now(SHANGHAI), side)
        except (ValueError, KeyError, IndexError, TypeError, ArithmeticError):
            return None

    return wait_for_bid(fetch, since)


class Handler(BaseHTTPRequestHandler):
    def do_GET(self):
        match = CODE.fullmatch(self.path)
        if not match:
            self.reply(404, {"state": "NOT_FOUND"})
            return
        if not lock.acquire(blocking=False):
            self.reply(503, {"state": "BUSY"})
            return
        try:
            since = datetime.fromtimestamp(int(match[3]) / 1000, tz=SHANGHAI) if match[3] else None
            result = read_bid(match[2], since, match[1])
        except Exception:
            result = None
        finally:
            lock.release()
        self.reply(200 if result else 503, result or {"state": "QUOTE_UNAVAILABLE"})

    def reply(self, status, payload):
        encoded = json.dumps(payload).encode()
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(encoded)))
        self.end_headers()
        self.wfile.write(encoded)

    def log_message(self, *_):
        pass


if __name__ == "__main__":
    ThreadingHTTPServer(("0.0.0.0", 8080), Handler).serve_forever()
