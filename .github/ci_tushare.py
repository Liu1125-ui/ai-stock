from pathlib import Path
import json, datetime as dt, hashlib, sys
out = Path(sys.argv[1])
out.mkdir(exist_ok=True, parents=True)
codes = [f"SH{i}" for i in range(600000,605219)]
prices = [10,12,9,11,1000,11000]
days = [dt.date(2026,9,3)+dt.timedelta(days=i) for i in range(92)]
dates = [str(d) for d in days if d.weekday()<5 and str(d) not in
         {"2026-09-25","2026-10-01","2026-10-02","2026-10-05","2026-10-06","2026-10-07"}]
assert len(dates)==60 and dates[-1]=="2026-12-03"
def write(name, data):
    (out/name).write_text(json.dumps(data,separators=(",",":")),encoding="utf-8")
rows = [[c,*prices] for c in codes[:5217]]
bars = [[d,*prices] for d in dates]
write("batch.json", dict(provider="tushare", day="2026-12-04", checked_at="2026-12-04T12:00:00Z",
    digest=hashlib.sha256(json.dumps(rows).encode()).hexdigest(), rows=rows,
    batch_versions={d:hashlib.sha256(d.encode()).hexdigest() for d in dates},
    histories={c:bars for c in codes[:5139]}))
write("ledger.json",dict(directory=codes,payload=dict(code=0,data=dict(
    fields="ts_code trade_date open high low close vol amount".split(),
    items=[[c[2:]+".SH","20261204",10,12,9,11,10,11] for c in codes]))))
