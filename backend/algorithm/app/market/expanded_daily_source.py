"""Raw daily OHLC for the five query-only pilot instruments."""

from datetime import date, datetime, timezone
from decimal import Decimal, InvalidOperation
from hashlib import sha256
import json

from .akshare_source import AkshareProvider


class ExpandedDailyProvider:
    def __init__(self, sdk=None):
        if sdk is None:
            import akshare as sdk
        self.sdk = sdk

    def collect(self, instrument_id, start, end):
        result = AkshareProvider.result
        try:
            first, last = date.fromisoformat(start), date.fromisoformat(end)
            if not 0 <= (last - first).days <= 450:
                return result("SOURCE_INVALID")
            match instrument_id:
                case "HK00700" | "HK09988":
                    frame = self.sdk.stock_hk_hist_sina(symbol=instrument_id[2:], adjust="")
                case "SHE510300" | "SZE159919":
                    frame = self.sdk.fund_etf_hist_sina(symbol=instrument_id[:2].lower() + instrument_id[3:])
                case "SHI000300":
                    frame = self.sdk.index_zh_daily_sina(symbol="sh000300")
                case _:
                    return result("SOURCE_INVALID")

            bars = []
            seen = set()
            for row in frame.to_dict("records"):
                trading_day = AkshareProvider.day(row["date"])
                if not first <= trading_day <= last:
                    continue
                if trading_day in seen or trading_day.weekday() >= 5:
                    return result("SOURCE_INVALID")
                seen.add(trading_day)
                prices = [Decimal(str(row[key])) for key in ("open", "high", "low", "close")]
                if not all(value.is_finite() and value > 0 for value in prices):
                    return result("SOURCE_INVALID")
                if instrument_id.startswith("HK"):
                    prices = [self._clean_hk_precision(value) for value in prices]
                opening, high, low, close = prices
                if low <= 0 or low > min(opening, close) or high < max(opening, close):
                    return result("SOURCE_INVALID")
                bars.append(dict(date=trading_day.isoformat(), open=format(opening.normalize(), "f"),
                                 high=format(high.normalize(), "f"), low=format(low.normalize(), "f"),
                                 close=format(close.normalize(), "f"), volumeShares=None, amountYuan=None,
                                 tradeStatus=1, sourceAdjustmentRatio=None))
            if not bars:
                return result("LEGITIMATE_EMPTY")
            bars.sort(key=lambda row: row["date"])
            digest = sha256(json.dumps(bars, separators=(",", ":")).encode()).hexdigest()
            return result("AVAILABLE", dict(
                operationId=None, instrumentId=instrument_id, ticker=instrument_id, displayName=instrument_id,
                displayNameVerified=False, listingStatus="UNKNOWN", provider="akshare-sina", priceBasis="RAW",
                fetchedAt=datetime.now(timezone.utc).isoformat(), sourceVersionId=digest, sourcePayloadHash=digest,
                bars=bars, calendar=[], expectedRevision=None,
            ))
        except TimeoutError:
            return result("SOURCE_TIMEOUT")
        except OSError:
            return result("SOURCE_UNAVAILABLE")
        except (ValueError, TypeError, AttributeError, KeyError, InvalidOperation):
            return result("SOURCE_INVALID")

    @staticmethod
    def _clean_hk_precision(value):
        # Sina's decoded values sometimes differ from the three-decimal price by 0.00001.
        rounded = value.quantize(Decimal("0.001"))
        return rounded if abs(value - rounded) <= Decimal("0.00005") else value
