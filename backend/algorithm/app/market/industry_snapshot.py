"""Read the latest Baostock membership snapshot. Publish only after a short final page."""
from datetime import date
from pathlib import Path
import re
import sys
import tempfile

def validate(query,rows):
    if query.error_code!="0" or len(query.data)>=int(query.per_page_count):
        raise ValueError("No confirmed final page")
    output={}
    standards=set()
    dates=set()
    for row in rows:
        code=row["code"]
        if not re.fullmatch(r"(sh|sz)\.\d{6}",code):
            continue
        name=row["industry"].strip()
        if not name:
            continue
        standard=row["industryClassification"].strip()
        day=date.fromisoformat(row["updateDate"]).isoformat()
        if not standard or code in output or any(c in name+standard for c in "\t\r\n"):
            raise ValueError("Invalid membership")
        standards.add(standard)
        dates.add(day)
        output[code]="\t".join([code.replace(".","").upper(),day,name,standard])
    if len(standards)!=1 or len(dates)!=1:
        raise ValueError("Expected one dated classification")
    return sorted(output.values())

def main(path):
    import baostock as bs
    import socket
    socket.setdefaulttimeout(90)
    if bs.login().error_code!="0":
        raise RuntimeError("Login failed")
    try:
        query=bs.query_stock_industry()
        rows=[]
        while query.error_code=="0" and query.next():
            rows.append(dict(zip(query.fields,query.get_row_data())))
        lines=validate(query,rows)
        if not all(any(line.startswith(prefix) for line in lines) for prefix in ("SH","SZ")):
            raise ValueError("Missing exchange")
        with tempfile.NamedTemporaryFile(mode="w",encoding="utf8",dir=path.parent,delete=False) as f:
            f.write("\n".join(lines)+"\n")
        Path(f.name).replace(path)
        print("Saved",len(lines))
    finally:
        bs.logout()

if __name__=="__main__":
    main(Path(sys.argv[1]))
