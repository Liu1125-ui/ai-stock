import threading
from concurrent.futures import ThreadPoolExecutor
from app.market.providers import BaostockProvider

class Result:
    def __init__(self, rows, fields=None, error_code='0'):
        self.error_code=error_code; self.error_msg='source rejected'; self.fields=fields or ['date','open','high','low','close','volume','amount','tradestatus']; self.rows=list(rows); self.at=-1
    def next(self):
        self.at+=1; return self.at<len(self.rows)
    def get_row_data(self): return self.rows[self.at]

class SDK:
    def __init__(self, rows=(), error='0', login='0'):
        self.query=Result(rows,error_code=error); self.login_code=login; self.codes=[]; self.logouts=0; self.active=0; self.highwater=0;self.lock=threading.Lock()
    def login(self): return Result([],error_code=self.login_code)
    def logout(self): self.logouts+=1
    def query_history_k_data_plus(self,code,fields,**kwargs):
        with self.lock:
            self.active+=1; self.highwater=max(self.active,self.highwater)
        try:
            import time;time.sleep(.02);self.codes.append((code,kwargs['adjustflag']));return self.query
        finally:
            with self.lock:self.active-=1

def test_source_mapping_and_decimal_strings():
    sdk=SDK([['2026-09-24','10.1','10.3','9.9','10.2','1200','12240','1']]);result=BaostockProvider(sdk).collect('SH600030','2026-09-01','2026-09-24');assert result['state']=='AVAILABLE';assert sdk.codes==[('sh.600030','3')];assert result['candidate']['bars'][0]['close']=='10.2';assert result['candidate']['bars'][0]['volumeShares']=='1200';assert sdk.logouts==1

def test_query_error_is_not_legitimate_empty():
    sdk=SDK(error='10004006');result=BaostockProvider(sdk).collect('SZ000002','2026-09-01','2026-09-24');assert result['state']=='SOURCE_INVALID';assert result['candidate'] is None;assert sdk.logouts==1

def test_empty_login_failure_and_illegal_code():
    assert BaostockProvider(SDK()).collect('SZ000002','2026-09-01','2026-09-24')['state']=='LEGITIMATE_EMPTY'
    sdk=SDK(login='100');assert BaostockProvider(sdk).collect('SH600030','2026-09-01','2026-09-24')['state']=='SOURCE_INVALID';assert sdk.logouts==1
    assert BaostockProvider(SDK()).collect('600030','2026-09-01','2026-09-24')['state']=='SOURCE_INVALID'

def test_global_sdk_session_is_serialized():
    sdk=SDK([['2026-09-24','10','10','10','10','1','10','1']]);provider=BaostockProvider(sdk)
    with ThreadPoolExecutor(max_workers=2) as pool:list(pool.map(lambda _:provider.collect('SH600030','2026-09-01','2026-09-24'),range(2)))
    assert sdk.highwater==1
