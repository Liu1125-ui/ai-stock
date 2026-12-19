"""Isolated Baostock worker: one login per worker/stock, canonical CSV output or index CSV.

Usage:
  python bs_worker.py stock <STOCK> <START> <END> <OUT_CSV>
  python bs_worker.py index <START> <END> <OUT_CSV>
"""
from __future__ import annotations

import csv
import hashlib
import io
import json
import socket
import sys
import time
from decimal import Decimal, localcontext
from pathlib import Path

# Baostock's socket loop lacks timeout and busy-spins forever on recv() returning b"" after peer close.
# Bound each call and turn peer close into an exception handled by the vendor's error path.
socket.setdefaulttimeout(18)


class _NoEOFSpinSocket(socket.socket):
    def recv(self, *args, **kwargs):
        data = super().recv(*args, **kwargs)
        if data == b"":
            raise ConnectionError("BAOSTOCK_PEER_CLOSED")
        return data


socket.socket = _NoEOFSpinSocket

import baostock as bs

FIELDS = ("date", "code", "open", "high", "low", "close", "volume", "amount", "adjustflag", "tradestatus")
OUT_FIELDS = ("date", "open", "high", "low", "close", "volume", "amount", "factor", "tradestatus")


def login():
    last = None
    for attempt in range(6):
        try:
            lg = bs.login()
            if lg.error_code == "0":
                return
            last = f"{lg.error_code}:{lg.error_msg}"
            time.sleep(1.5 + attempt if lg.error_code != "10001011" else 5.0)
        except Exception as exc:
            last = f"{type(exc).__name__}:{exc}"
            time.sleep(1.5 + attempt)
    raise RuntimeError(f"baostock login failed: {last}")


def logout():
    try:
        bs.logout()
    except Exception:
        pass


def query_rows(code, fields, start, end, flag, retries=5):
    last = None
    for attempt in range(retries):
        try:
            rs = bs.query_history_k_data_plus(code, ",".join(fields), start_date=start, end_date=end,
                                              frequency="d", adjustflag=flag)
            rows = []
            bad = False
            while rs.next():
                rows.append(rs.get_row_data())
                if rs.error_code != "0" or len(rows) >= 4000:
                    bad = True
                    break
            err = str(rs.error_code)
            if err == "0" and not bad:
                return rows
            last = f"query:{err}:{rs.error_msg}:rows={len(rows)}:bad={bad}"
        except Exception as exc:
            last = f"exception:{type(exc).__name__}:{exc}"
        time.sleep(1.0 + attempt * 1.5)
    raise RuntimeError(f"query failed {code} {flag} {start}..{end}: {last}")


def canonical_stock(stock: str, raw_rows, adj_rows):
    if [r[0] for r in raw_rows] != [r[0] for r in adj_rows]:
        raise RuntimeError(f"unpaired dates for {stock}")
    out = io.StringIO(newline="")
    writer = csv.writer(out, lineterminator="\n")
    writer.writerow(OUT_FIELDS)
    with localcontext() as ctx:
        ctx.prec = 34
        for row, other in zip(raw_rows, adj_rows):
            if row[1] != other[1] or row[8] != "3" or other[8] != "1" or row[9] != other[9]:
                raise RuntimeError(f"identity/status mismatch {stock} {row[0]}")
            if row[9] not in ("0", "1"):
                raise RuntimeError(f"bad tradestatus {stock} {row[0]}")
            raw_close = Decimal(row[5]) if row[5] else None
            adj_close = Decimal(other[5]) if other[5] else None
            factor = None
            if raw_close is not None and raw_close > 0 and adj_close is not None and adj_close > 0:
                factor = format(adj_close / raw_close, "f")
            if row[9] == "1" and factor is None:
                raise RuntimeError(f"missing valid adjustment {stock} {row[0]}")
            writer.writerow((row[0], *row[2:8], factor, row[9]))
    return out.getvalue().encode("utf-8")


def main():
    started = time.time()
    mode = sys.argv[1]
    try:
        if mode == "stock":
            stock, start, end, out = sys.argv[2], sys.argv[3], sys.argv[4], Path(sys.argv[5])
            code = stock[:2].lower() + "." + stock[2:]
            login()
            try:
                raw = query_rows(code, FIELDS, start, end, "3")
                adj = query_rows(code, FIELDS, start, end, "1")
            finally:
                logout()
            if not raw:
                raise RuntimeError("no rows")
            data = canonical_stock(stock, raw, adj)
            out.parent.mkdir(parents=True, exist_ok=True)
            tmp = out.with_suffix(out.suffix + ".tmp")
            tmp.write_bytes(data)
            tmp.replace(out)
            result = {"ok": True, "stock": stock, "rows": len(raw), "first": raw[0][0], "last": raw[-1][0],
                      "bytes": len(data), "sha256": hashlib.sha256(data).hexdigest(),
                      "elapsed": round(time.time() - started, 2)}
        elif mode == "index":
            start, end, out = sys.argv[2], sys.argv[3], Path(sys.argv[4])
            login()
            try:
                rows = query_rows("sh.000300", ("date", "close"), start, end, "3")
            finally:
                logout()
            if not rows:
                raise RuntimeError("no index rows")
            out.parent.mkdir(parents=True, exist_ok=True)
            buf = "date,close\n" + "\n".join(f"{r[0]},{r[1]}" for r in rows) + "\n"
            out.write_bytes(buf.encode("utf-8"))
            result = {"ok": True, "rows": len(rows), "first": rows[0][0], "last": rows[-1][0],
                      "sha256": hashlib.sha256(buf.encode("utf-8")).hexdigest(), "elapsed": round(time.time() - started, 2)}
        elif mode == "batch":
            list_path, start, end, outdir = Path(sys.argv[2]), sys.argv[3], sys.argv[4], Path(sys.argv[5])
            stocks = [ln.strip() for ln in list_path.read_text(encoding="utf-8").splitlines() if ln.strip()]
            outdir.mkdir(parents=True, exist_ok=True)
            results_dir = outdir / "_batch_results"
            results_dir.mkdir(parents=True, exist_ok=True)
            login()
            results = []
            since_login = 0
            try:
                for stock in stocks:
                    try:
                        code = stock[:2].lower() + "." + stock[2:]
                        raw = query_rows(code, FIELDS, start, end, "3", retries=2)
                        adj = query_rows(code, FIELDS, start, end, "1", retries=2)
                        if not raw:
                            raise RuntimeError("no rows")
                        data = canonical_stock(stock, raw, adj)
                        out = outdir / f"{stock}.csv"
                        tmp = out.with_suffix(".tmp")
                        tmp.write_bytes(data)
                        tmp.replace(out)
                        r = {"ok": True, "stock": stock, "rows": len(raw), "first": raw[0][0],
                             "last": raw[-1][0], "bytes": len(data),
                             "sha256": hashlib.sha256(data).hexdigest()}
                    except Exception as exc:
                        r = {"ok": False, "stock": stock, "error": f"{type(exc).__name__}: {exc}"}
                        # A broken/stalled socket can poison the session: re-login before next stock.
                        try:
                            logout()
                            login()
                            since_login = 0
                        except Exception as le:
                            r["error"] += f"; relogin failed: {type(le).__name__}: {le}"
                        # brief cooling period after a failed stock to avoid vendor throttling
                        time.sleep(0.8)
                    results.append(r)
                    rp = results_dir / f"{stock}.json"
                    rp.write_text(json.dumps(r, ensure_ascii=False), encoding="utf-8")
            finally:
                logout()
            result = {"ok": any(r.get("ok") for r in results), "mode": "batch",
                      "count": len(results), "success": sum(1 for r in results if r.get("ok")),
                      "results": results, "elapsed": round(time.time() - started, 2)}
        elif mode == "calendar":
            start, end, out = sys.argv[2], sys.argv[3], Path(sys.argv[4])
            login()
            try:
                rs = bs.query_trade_dates(start_date=start, end_date=end)
                rows = []
                while rs.next():
                    rows.append(rs.get_row_data())
            finally:
                logout()
            if not rows:
                raise RuntimeError("no calendar rows")
            obj = [{"date": r[0], "open": r[1] == "1"} for r in rows]
            out.parent.mkdir(parents=True, exist_ok=True)
            out.write_text(json.dumps(obj, ensure_ascii=False, separators=(",", ":")) + "\n", encoding="utf-8")
            result = {"ok": True, "rows": len(rows), "first": rows[0][0], "last": rows[-1][0],
                      "elapsed": round(time.time() - started, 2)}
        else:
            raise ValueError(f"unknown mode {mode}")
    except Exception as exc:
        result = {"ok": False, "mode": mode, "error": f"{type(exc).__name__}: {exc}",
                  "elapsed": round(time.time() - started, 2)}
    print(json.dumps(result, ensure_ascii=False), flush=True)


if __name__ == "__main__":
    main()