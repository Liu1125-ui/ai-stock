"""Bounded mainland New Year bridge, never used for prices or realization.
https://www.sse.com.cn/disclosure/dealinstruc/closed/c/c_20261224_10842072.shtml
https://www.szse.cn/English/services/trading/calendar/
"""
from datetime import date, timedelta

SOURCE = "SSE-10842072+SZSE-2027-January-v1"
OPEN = {4,5,6,7,8,11,12,13,14,15,18,19,20,21,22,25,26,27,28,29}

def supplement(days, origin, through):
    if not days or sum(d["open"] and d["date"] > origin.isoformat() for d in days) >= 5:
        return []
    last = date.fromisoformat(days[-1]["date"])
    if last < origin or not date(2026,12,31) <= last < date(2027,1,31):
        return []
    result = []
    while last < min(through, date(2027,1,31)):
        last += timedelta(days=1)
        result.append({"date": last.isoformat(), "open": last.day in OPEN})
    return result
