"""Isolated AKShare forecast-window and watchlist fallback experiment."""

from datetime import date, datetime, timedelta, timezone
from decimal import Decimal, InvalidOperation
from hashlib import sha256
import json
import re

from app.forecast.provider import ForecastSource
from app.market.akshare_source import AkshareProvider

PROVIDER = "akshare-sina"
DEFINITION = "akshare-sina-backward-close-over-raw-v1"
WINDOW_SIZE = 60
HORIZON = 5


def _payload_hash(payload):
    encoded = json.dumps(payload, sort_keys=True, separators=(",", ":")).encode()
    return sha256(encoded).hexdigest()


def _days(start, end):
    return [start + timedelta(days=i) for i in range((end - start).days + 1)]


def _price_rows(frame, start, end, sessions):
    rows = {}
    for row in frame.to_dict("records"):
        day = AkshareProvider.day(row["date"])
        if day not in sessions or not start <= day <= end or day in rows:
            raise ValueError("Invalid or duplicate market date")
        rows[day] = row
    return rows


def _value(row, field, precision, scale):
    number = Decimal(str(row[field]))
    if not number.is_finite() or number <= 0:
        raise ValueError("Invalid price or volume")
    value = number.normalize()
    if -value.as_tuple().exponent > scale or value.adjusted() >= precision - scale:
        raise ValueError("Source precision exceeds the forecast input contract")
    return value


def _pair(day, raw, adjusted):
    opening, high, low, close = (_value(raw, key, 20, 6) for key in ("open", "high", "low", "close"))
    volume = _value(raw, "volume", 20, 4)
    amount = _value(raw, "amount", 24, 6)
    backward = _value(adjusted, "close", 24, 10)
    if high < max(opening, low, close) or low > min(opening, close):
        raise ValueError("Inconsistent OHLC values")
    if not low - Decimal("0.01") <= amount / volume <= high + Decimal("0.01"):
        raise ValueError("Inconsistent volume or amount")
    values = dict(zip(("open", "high", "low", "close", "volumeShares", "amountYuan"),
                      (opening, high, low, close, volume, amount), strict=True))
    return dict(raw={"date": day.isoformat(), **{name: format(n, "f") for name, n in values.items()},
                     "tradeStatus": 1, "sourceAdjustmentRatio": None},
                backwardClose=format(backward, "f"))


class AkshareForecastSource:
    def __init__(self, sdk=None):
        if sdk is None:
            import akshare as sdk
        self.sdk = sdk

    def collect(self, instrument_id, start, end, calendar_through):
        error = ForecastSource.error
        try:
            if not re.fullmatch(r"(SH|SZ)[0-9]{6}", instrument_id):
                return error("SOURCE_INVALID")
            first, last, requested = (date.fromisoformat(v) for v in (start, end, calendar_through))
            if not 0 <= (last - first).days <= 450 or not HORIZON <= (requested - last).days <= 90:
                return error("SOURCE_INVALID")

            session_dates = [AkshareProvider.day(r["trade_date"])
                             for r in self.sdk.calendar_trade_date_hist_sina().to_dict("records")]
            sessions = set(session_dates)
            if not sessions or len(sessions) != len(session_dates) or min(sessions) > first:
                return error("FORECAST_CALENDAR_INVALID")
            through = min(requested, max(sessions))
            targets = sorted(day for day in sessions if last < day <= through)[:HORIZON]
            if len(targets) != HORIZON:
                return error("FORECAST_CALENDAR_INVALID")
            expected = sorted(day for day in sessions if first <= day <= last)[-WINDOW_SIZE:]
            if len(expected) != WINDOW_SIZE:
                return error("FORECAST_WINDOW_INCOMPLETE")

            kwargs = dict(symbol=instrument_id.lower(), period="daily",
                          start_date=first.strftime("%Y%m%d"), end_date=last.strftime("%Y%m%d"))
            raw = _price_rows(self.sdk.stock_zh_a_hist_sina(**kwargs, adjust=""), first, last, sessions)
            adjusted = _price_rows(self.sdk.stock_zh_a_hist_sina(**kwargs, adjust="hfq"), first, last, sessions)
            if raw.keys() != adjusted.keys():
                return error("SOURCE_INVALID")
            if not set(expected).issubset(raw):
                return error("FORECAST_WINDOW_INCOMPLETE")

            bars = [_pair(day, raw[day], adjusted[day]) for day in expected]
            calendar = [{"date": day.isoformat(), "open": day in sessions} for day in _days(expected[0], through)]
            payload = dict(instrumentId=instrument_id, provider=PROVIDER, definition=DEFINITION,
                           priceBasis="RAW", bars=bars, calendar=calendar,
                           targetDates=[day.isoformat() for day in targets])
            return dict(state="AVAILABLE", candidate={
                **payload, "sourcePayloadHash": _payload_hash(payload),
                "fetchedAt": datetime.now(timezone.utc).isoformat(),
            }, errorCode=None)
        except TimeoutError:
            return error("SOURCE_TIMEOUT")
        except OSError:
            return error("SOURCE_UNAVAILABLE")
        except (AttributeError, KeyError, InvalidOperation, TypeError, ValueError):
            return error("SOURCE_INVALID")


def verified_akshare_payload(snapshot):
    if not isinstance(snapshot, dict):
        raise ValueError("Invalid AKShare forecast snapshot")
    fields = ("instrumentId", "provider", "definition", "priceBasis", "bars", "calendar", "targetDates")
    if not all(field in snapshot for field in fields):
        raise ValueError("Incomplete AKShare forecast snapshot")
    payload = {field: snapshot[field] for field in fields}
    if _payload_hash(payload) != snapshot.get("sourcePayloadHash"):
        raise ValueError("AKShare snapshot digest mismatch")
    if (payload["provider"], payload["definition"], payload["priceBasis"]) != (PROVIDER, DEFINITION, "RAW"):
        raise ValueError("Incompatible AKShare source contract")
    return payload


def verify_same_source(original, latest):
    """Extract observations from two validated pilot snapshots without changing the original targets."""
    forecast = verified_akshare_payload(original)
    actual = verified_akshare_payload(latest)
    if forecast["instrumentId"] != actual["instrumentId"]:
        raise ValueError("AKShare instrument mismatch")

    origin = forecast["bars"][-1]
    origin_date = origin["raw"]["date"]
    actual_bars = {bar["raw"]["date"]: bar for bar in actual["bars"]}
    if actual_bars.get(origin_date) != origin:
        raise ValueError("AKShare origin missing or revised")

    targets = forecast["targetDates"]
    calendar_targets = [
        day["date"] for day in actual["calendar"]
        if day["open"] and origin_date < day["date"] <= targets[-1]
    ]
    if calendar_targets != targets:
        raise ValueError("AKShare target calendar changed")

    through = actual["bars"][-1]["raw"]["date"]
    observations = []
    pending = []
    anchor = _value(origin, "backwardClose", 24, 10)
    for target in targets:
        if target > through:
            pending.append(target)
            continue
        bar = actual_bars.get(target)
        if bar is None:
            raise ValueError("AKShare actual observation missing")
        close = _value(bar, "backwardClose", 24, 10)
        observations.append(dict(tradeDate=target, actualBackwardClose=bar["backwardClose"],
                                 actualReturn=format(close / anchor - 1, "f")))

    return dict(instrumentId=forecast["instrumentId"], provider=PROVIDER, definition=DEFINITION,
                originDate=origin_date, inputSourceHash=original["sourcePayloadHash"],
                actualSourceHash=latest["sourcePayloadHash"], targetDates=list(targets),
                observations=observations, pendingTargetDates=pending)


def _confirmed_primary_empty(primary, instrument_id, start, end):
    candidate = primary.get("candidate")
    if (primary.get("state") != "LEGITIMATE_EMPTY" or primary.get("errorCode") is not None
            or not isinstance(candidate, dict) or candidate.get("provider") != "baostock"
            or candidate.get("instrumentId") != instrument_id or candidate.get("bars") != []):
        return False
    calendar = candidate.get("calendar")
    if not isinstance(calendar, list) or any(not isinstance(d, dict) or type(d.get("open")) is not bool for d in calendar):
        return False
    try:
        first, last = date.fromisoformat(start), date.fromisoformat(end)
        if not 0 <= (last - first).days <= 450:
            return False
    except (TypeError, ValueError):
        return False
    return ([d.get("date") for d in calendar] == [d.isoformat() for d in _days(first, last)]
            and any(d["open"] for d in calendar))


def prepare_watchlist_candidate(instrument_id, start, end, calendar_through, primary, fallback, *,
                                eligible, has_published_baostock, has_compatible_model):
    """Exercise the backup-source policy without changing published windows or tasks."""
    if (instrument_id not in eligible or has_published_baostock
            or not _confirmed_primary_empty(primary, instrument_id, start, end)):
        return dict(state="USE_EXISTING_PATH", candidate=None, errorCode=None)
    result = fallback.collect(instrument_id, start, end, calendar_through)
    if result["state"] == "AVAILABLE":
        return {**result, "state": "CANDIDATE_READY" if has_compatible_model else "MODEL_UNAVAILABLE"}
    return result
