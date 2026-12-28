"""Unadjusted, query-only mainland fund and index bars."""
import hashlib
import json
from datetime import date, datetime, timezone
from decimal import Decimal, InvalidOperation
from .providers import BaostockProvider

CODES = {'SHE510300':'sh.510300', 'SZE159919':'sz.159919', 'SHI000300':'sh.000300'}


class MainlandDaily(BaostockProvider):
    def collect(self, instrument_id, start, end):
        code = CODES.get(instrument_id)
        if not code:
            return self._error('SOURCE_INVALID')
        try:
            if not 0 <= (date.fromisoformat(end)-date.fromisoformat(start)).days <= 450:
                return self._error('SOURCE_INVALID')
            login = self.sdk.login()
            if str(login.error_code) != '0':
                return self._sdk_error(login.error_code)
            try:
                fields = 'date,code,open,high,low,close'
                data = self.sdk.query_history_k_data_plus(code, fields, start_date=start,
                                                          end_date=end, frequency='d', adjustflag='3')
                if str(data.error_code) != '0':
                    return self._sdk_error(data.error_code)
                if list(data.fields) != fields.split(','):
                    return self._error('SOURCE_INVALID')
                bars = []
                while data.next():
                    day, symbol, opening, high, low, close = data.get_row_data()
                    prices = [Decimal(p) for p in (opening, high, low, close)]
                    if (symbol != code or not start <= day <= end or date.fromisoformat(day).weekday()>=5
                            or (bars and day <= bars[-1]['date']) or len(bars)>=320
                            or not all(p.is_finite() and p>0 for p in prices)
                            or min(prices)!=prices[2] or max(prices)!=prices[1]):
                        return self._error('SOURCE_INVALID')
                    bars.append(dict(date=day,open=opening,high=high,low=low,close=close,
                                     volumeShares=None,amountYuan=None,tradeStatus=1,sourceAdjustmentRatio=None))
                if str(data.error_code)!='0' or not bars:
                    return self._error('SOURCE_INVALID')
            finally:
                self.sdk.logout()
            digest = hashlib.sha256(json.dumps(bars,separators=(',',':')).encode()).hexdigest()
            candidate = dict(operationId=None,instrumentId=instrument_id,ticker=instrument_id,
                displayName=instrument_id,displayNameVerified=False,listingStatus='UNKNOWN',provider='baostock',
                priceBasis='RAW',fetchedAt=datetime.now(timezone.utc).isoformat(),sourceVersionId=digest,
                sourcePayloadHash=digest,bars=bars,calendar=[],expectedRevision=None)
            return dict(state='AVAILABLE',candidate=candidate,errorCode=None,retryAt=None)
        except (ValueError,TypeError,InvalidOperation):
            return self._error('SOURCE_INVALID')
        except OSError:
            return self._error('SOURCE_UNAVAILABLE')