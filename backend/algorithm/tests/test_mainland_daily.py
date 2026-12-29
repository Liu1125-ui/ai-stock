from app.market.mainland_daily import MainlandDaily

def test_unrelated_ids_never_call_sdk():
    for key in ['HK00700','SH600004','SHI000001']:
        assert MainlandDaily(object()).collect(key,'2026-12-01','2026-12-18')['state']=='SOURCE_INVALID'