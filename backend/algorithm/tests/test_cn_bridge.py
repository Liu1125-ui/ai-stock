from datetime import date
from app.forecast.provider import ForecastSource

def test_new_year():
    from app.forecast.cn_bridge import supplement
    days = [{"date":f"2026-12-{n}", "open":n>=28} for n in range(26,32)]
    extra = supplement(days, date(2026,12,25), date(2027,1,20))
    assert [x["date"] for x in (days+extra) if x["open"]][:5] == [
        "2026-12-28","2026-12-29","2026-12-30","2026-12-31","2027-01-04"]
    assert not supplement(days[:-1], date(2026,12,25), date(2027,1,20))
    assert not supplement(days, date(2027,1,4), date(2027,1,20))
    assert not supplement(days+extra, date(2026,12,25), date(2027,1,20))
    assert not any(x["open"] for x in supplement(days,date(2026,12,25),date(2027,1,3)))
