"""Read-only A-share daily candidates from AKShare's Sina interfaces."""

from datetime import date, datetime, timedelta, timezone
from decimal import Decimal, InvalidOperation
from hashlib import sha256
import json
import re


class AkshareProvider:
    def __init__(self, sdk=None):
        if sdk is None:
            import akshare as sdk
        self.sdk = sdk

    def collect(self, instrument_id, start, end):
        try:
            if not re.fullmatch(r"(SH|SZ)[0-9]{6}", instrument_id):
                raise ValueError("Expected a Shanghai or Shenzhen instrument")
            start_day, end_day = date.fromisoformat(start), date.fromisoformat(end)
            span = (end_day - start_day).days
            if not 0 <= span <= 1500:
                raise ValueError("Invalid daily range")

            sessions = self.sdk.calendar_trade_date_hist_sina().to_dict("records")
            open_days = {self.day(row["trade_date"]) for row in sessions}
            if not open_days or min(open_days) > start_day or max(open_days) < end_day:
                raise ValueError("Missing calendar coverage")
            if len(open_days) != len(sessions):
                raise ValueError("Duplicate trading dates")
            days = [start_day + timedelta(days=offset) for offset in range(span + 1)]
            calendar = [{"date": day.isoformat(), "open": day in open_days} for day in days]
            expected = [day["date"] for day in calendar if day["open"]]
            if not expected:
                return self.result("LEGITIMATE_EMPTY")

            records = self.sdk.stock_zh_a_hist_sina(
                symbol=instrument_id.lower(), period="daily", start_date=start_day.strftime("%Y%m%d"),
                end_date=end_day.strftime("%Y%m%d"), adjust="",
            ).to_dict("records")
            if [self.day(row["date"]).isoformat() for row in records] != expected:
                raise ValueError("Daily bars do not match the trading calendar")
            bars = []
            for trading_date, row in zip(expected, records, strict=True):
                opening, high, low, close, volume, amount = (
                    Decimal(str(row[field])) for field in ("open", "high", "low", "close", "volume", "amount")
                )
                if (not all(value.is_finite() and value > 0 for value in (opening, high, low, close, volume, amount))
                        or low > min(opening, close) or high < max(opening, close)):
                    raise ValueError("Invalid OHLC, volume or amount")
                bars.append(dict(date=trading_date, open=format(opening, "f"), high=format(high, "f"),
                                 low=format(low, "f"), close=format(close, "f"), volumeShares=format(volume.normalize(), "f"),
                                 amountYuan=format(amount.normalize(), "f"), tradeStatus=1, sourceAdjustmentRatio=None))
            payload = json.dumps({"bars": bars, "calendar": calendar}, separators=(",", ":")).encode()
            digest = sha256(payload).hexdigest()
            return self.result("AVAILABLE", dict(
                operationId=None, instrumentId=instrument_id, ticker=instrument_id, displayName=instrument_id,
                displayNameVerified=False, listingStatus="UNKNOWN", provider="akshare", priceBasis="RAW",
                fetchedAt=datetime.now(timezone.utc).isoformat(), sourceVersionId=digest, sourcePayloadHash=digest,
                bars=bars, calendar=calendar, expectedRevision=None,
            ))
        except TimeoutError:
            return self.result("SOURCE_TIMEOUT")
        except OSError:
            return self.result("SOURCE_UNAVAILABLE")
        except (ValueError, TypeError, AttributeError, KeyError, InvalidOperation):
            return self.result("SOURCE_INVALID")

    @staticmethod
    def day(value):
        return value.date() if isinstance(value, datetime) else date.fromisoformat(str(value))

    @staticmethod
    def result(state, candidate=None):
        error = None if state in ("AVAILABLE", "LEGITIMATE_EMPTY") else state
        return dict(state=state, candidate=candidate, errorCode=error, retryAt=None, valuation=None)
