"""Single Baostock SDK boundary. Source errors are never represented as empty data."""
import hashlib
import json
import re
import threading
from datetime import date, datetime, timezone
from decimal import Decimal, InvalidOperation

_SESSION_LOCK = threading.Lock()
_FIELDS = 'date,open,high,low,close,volume,amount,tradestatus'

class BaostockProvider:
    def __init__(self, sdk=None):
        if sdk is None:
            import baostock as sdk
        self.sdk = sdk

    def collect(self, instrument_id: str, start: str, end: str) -> dict:
        if not re.fullmatch(r'(SH|SZ)\d{6}', instrument_id or ''):
            return self._error('SOURCE_INVALID')
        try:
            from_day, to_day = date.fromisoformat(start), date.fromisoformat(end)
            if from_day > to_day or (to_day - from_day).days > 1500:
                return self._error('SOURCE_INVALID')
        except (TypeError, ValueError):
            return self._error('SOURCE_INVALID')
        code = instrument_id[:2].lower() + '.' + instrument_id[2:]
        with _SESSION_LOCK:
            try:
                login = self.sdk.login()
                if str(login.error_code) != '0':
                    return self._error('SOURCE_INVALID')
                result = self.sdk.query_history_k_data_plus(code, _FIELDS, start_date=start,
                             end_date=end, frequency='d', adjustflag='3')
                if str(result.error_code) != '0':
                    return self._error('SOURCE_INVALID')
                if list(result.fields) != _FIELDS.split(','):
                    return self._error('SOURCE_INVALID')
                rows = []
                while result.next():
                    fields = result.get_row_data()
                    if len(fields) != 8:
                        return self._error('SOURCE_INVALID')
                    day, op, hi, lo, close, volume, amount, status = fields
                    try:
                        date.fromisoformat(day)
                        values = [Decimal(x) if x else None for x in (op, hi, lo, close, volume, amount)]
                        if any(v is not None and not v.is_finite() for v in values):
                            return self._error('SOURCE_INVALID')
                        if status not in ('0','1'):
                            return self._error('SOURCE_INVALID')
                    except (ValueError, InvalidOperation):
                        return self._error('SOURCE_INVALID')
                    rows.append(dict(date=day, open=op, high=hi, low=lo, close=close,
                        volumeShares=volume or None, amountYuan=amount or None,
                        tradeStatus=int(status), sourceAdjustmentRatio=None))
                if not rows:
                    return {'state': 'LEGITIMATE_EMPTY', 'candidate': None, 'errorCode': None, 'retryAt': None}
                if len(rows)>1500 or len({r['date'] for r in rows})!=len(rows) or rows != sorted(rows,key=lambda r:r['date']):
                    return self._error('SOURCE_INVALID')
                payload = json.dumps(rows, separators=(',', ':'), ensure_ascii=False)
                digest = hashlib.sha256(payload.encode('utf-8')).hexdigest()
                candidate = dict(operationId=None, instrumentId=instrument_id, ticker=instrument_id,
                    displayName=instrument_id, displayNameVerified=False, listingStatus='UNKNOWN',
                    provider='baostock', priceBasis='RAW', fetchedAt=datetime.now(timezone.utc).isoformat(),
                    sourceVersionId=digest, sourcePayloadHash=digest, bars=rows, calendar=[], expectedRevision=None)
                return {'state':'AVAILABLE','candidate':candidate,'errorCode':None,'retryAt':None}
            except (OSError, TimeoutError):
                return self._error('SOURCE_TIMEOUT')
            except Exception:
                return self._error('SOURCE_INVALID')
            finally:
                try:
                    self.sdk.logout()
                except Exception:
                    pass

    @staticmethod
    def _error(code):
        return {'state':code,'candidate':None,'errorCode':code,'retryAt':None}
