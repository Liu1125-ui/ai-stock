"""Produce insert-only market catalog SQL from OpenD basic info. No credentials or DDL."""
from datetime import date,datetime,timezone,timedelta
import re
import futu
import os

def emit(frame):
    today=datetime.now(timezone(timedelta(hours=8))).date()
    rows={}
    for row in frame.to_dict("records"):
        if row["delisting"] or row["stock_type"]!="STOCK" or not re.fullmatch(r"HK\.[0-9]{5}",row["code"]):
            continue
        code=row["code"][3:]
        name=row["name"].strip()
        if not name or len(name)>128 or not name.isprintable():
            continue
        try:
            ipo=date.fromisoformat(str(row["listing_date"]))
        except ValueError:
            ipo=None
        if ipo and ipo>today:
            continue
        literal="'"+ipo.isoformat()+"'" if ipo else "NULL"
        rows[code]=f"('HK{code}','{code}',CONVERT(0x{name.encode().hex()} USING utf8mb4),0,'ACTIVE',1,'futu-opend',UTC_TIMESTAMP(3),'HK','HK_STOCK',{literal},UTC_TIMESTAMP(3))"
    if not rows:
        raise RuntimeError("no HK stocks")
    print("START TRANSACTION;")
    values=list(rows.values())
    for i in range(0,len(values),250):
        print("INSERT INTO instrument(instrument_id,ticker,display_name,demo_only,listing_status,name_verified,metadata_source,metadata_checked_at,market,security_type,ipo_date,metadata_refreshed_at) VALUES "+",".join(values[i:i+250])+" ON DUPLICATE KEY UPDATE instrument_id=instrument.instrument_id;")
    print("COMMIT;")

if __name__=="__main__":
    ctx=futu.OpenQuoteContext(host=os.getenv("FUTU_HOST","host.docker.internal"),port=11111)
    try:
        status,frame=ctx.get_stock_basicinfo(futu.Market.HK,futu.SecurityType.STOCK)
        if status!=futu.RET_OK:
            raise RuntimeError("catalog unavailable")
        emit(frame)
    finally:
        ctx.close()