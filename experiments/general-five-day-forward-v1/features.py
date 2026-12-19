"""Causal feature construction for Phase-7 forward predictions.

Formulas are copied from round-6 r6lib.compute_daily_stock_frames and round-3
r3lib.compute_stock_features so frozen model inputs are identical; only the data loading and
explicit causal truncation helpers are new.
"""
from __future__ import annotations

import csv
import io
from pathlib import Path

import numpy as np
import pandas as pd

import fwlib as F

HORIZON = 5
WINDOW = 60
LOOKBACK_ROWS = 120
EPS = 1e-12


def load_industry_frames(manifest_path: Path | str):
    manifest_path = Path(manifest_path)
    manifest = F.read_json(manifest_path)
    frames = {}
    audit = {}
    for item in manifest["groups"]:
        p = manifest_path.parent / item["file"]
        df = pd.read_csv(p, dtype={"date": str})
        df["date"] = df["date"].astype(str)
        df = df.sort_values("date", kind="mergesort").drop_duplicates("date", keep="last").set_index("date")
        frames[item["name"]] = df[["ind_r1", "ind_r5", "ind_r20"]].astype(float)
        audit[item["name"]] = {
            "rows": int(len(df)), "first": str(df.index[0]) if len(df) else None,
            "last": str(df.index[-1]) if len(df) else None,
            "monotonicIncreasing": bool(df.index.is_monotonic_increasing),
            "duplicateDates": int(df.index.duplicated().sum()),
        }
    return frames, audit


def load_index_frame(csv_path: Path | str):
    df = pd.read_csv(csv_path, dtype={"date": str})
    df["date"] = df["date"].astype(str)
    df = df.sort_values("date", kind="mergesort").drop_duplicates("date", keep="last").reset_index(drop=True)
    close = df["close"].astype(float)
    logc = np.log(close)
    df["r1"] = logc.diff()
    df["r5"] = logc.diff(5)
    df["r20"] = logc.diff(20)
    df["vol20"] = df["r1"].rolling(20, min_periods=20).std(ddof=0)
    return df.set_index("date")[["close", "r1", "r5", "r20", "vol20"]]


def parse_canonical_csv(csv_text: str | bytes, *, as_of: str | None = None, drop_duplicate_dates: bool = True):
    """Parse canonical Baostock archive CSV into sorted, unique arrays (dates, base, targets, valid).

    Duplicate dates: exact duplicates collapse to one row; conflicting duplicates raise ValueError.
    Dates after as_of are ignored when as_of is given.
    """
    if isinstance(csv_text, bytes):
        csv_text = csv_text.decode("utf-8-sig")
    reader = csv.DictReader(io.StringIO(csv_text))
    expected = ("date", "open", "high", "low", "close", "volume", "amount", "factor", "tradestatus")
    if tuple(reader.fieldnames or ()) != expected:
        raise ValueError(f"unexpected canonical columns: {reader.fieldnames}")
    by_date = {}
    for row in reader:
        if None in row or any(v is None for v in row.values()):
            raise ValueError("malformed canonical row")
        d = str(row["date"])
        if len(d) != 10:
            raise ValueError("non-ISO date")
        if as_of is not None and d > as_of:
            continue
        norm = {k: str(row[k]) for k in expected}
        if d in by_date:
            if by_date[d] != norm:
                if drop_duplicate_dates:
                    # conflicting identical-date rows cannot be safely ordered
                    raise ValueError(f"conflicting duplicate date {d}")
                raise ValueError(f"duplicate date {d}")
            continue
        by_date[d] = norm
    dates = sorted(by_date)
    if not dates:
        return (np.asarray([], dtype="U10"), np.zeros((0, 6), np.float32),
                np.zeros((0, HORIZON), np.float32), np.zeros((0,), dtype=bool))
    vals = []
    for d in dates:
        r = by_date[d]
        vals.append([float(r[k]) if r[k] != "" else np.nan
                     for k in ("open", "high", "low", "close", "volume", "amount", "factor", "tradestatus")])
    data = np.asarray(vals, dtype=np.float64)
    open_, high, low, close, volume, amount, factor, status = data.T
    with np.errstate(divide="ignore", invalid="ignore", over="ignore"):
        vwap = amount / volume
        valid = (np.isfinite(data).all(axis=1) & (data > 0).all(axis=1) & (status == 1)
                 & (high >= np.maximum.reduce([open_, low, close]))
                 & (low <= np.minimum.reduce([open_, high, close]))
                 & (vwap >= low - 0.01) & (vwap <= high + 0.01))
        base = np.column_stack((open_ * factor, high * factor, low * factor,
                                close * factor, vwap * factor, volume / factor)).astype(np.float32)
        valid &= np.isfinite(base).all(axis=1) & (base > 0).all(axis=1)
        base[~valid] = np.nan
        adjusted = np.where(valid, close * factor, np.nan)
        targets = np.full((len(dates), HORIZON), np.nan, dtype=np.float32)
        for step in range(1, HORIZON + 1):
            if len(dates) > step:
                targets[:-step, step - 1] = adjusted[step:] / adjusted[:-step]
    return np.asarray(dates, dtype="U10"), base, targets, valid


def max_drawdown_window(arr, window):
    n = len(arr)
    out = np.full(n, np.nan, dtype=np.float64)
    if n < window:
        return out
    view = np.lib.stride_tricks.sliding_window_view(arr.astype(np.float64), window)
    running_max = np.maximum.accumulate(view, axis=1)
    dd = view / np.maximum(running_max, 1e-12) - 1.0
    out[window - 1:] = dd.min(axis=1)
    return out


def compute_daily_stock_frames(dates, base, valid, group, index_frame, industry_frames):
    """Same mathematical definition as r6lib.compute_daily_stock_frames; inputs must be sorted unique."""
    dates = np.asarray(dates).astype(str)
    if len(dates) and np.any(dates[1:] <= dates[:-1]):
        raise ValueError("dates must be strictly ascending before rolling features")
    idx = pd.Index(dates, name="date")
    op = pd.Series(base[:, 0].astype(np.float64), index=idx)
    hi = pd.Series(base[:, 1].astype(np.float64), index=idx)
    lo = pd.Series(base[:, 2].astype(np.float64), index=idx)
    cl = pd.Series(base[:, 3].astype(np.float64), index=idx)
    vw = pd.Series(base[:, 4].astype(np.float64), index=idx)
    vol = pd.Series(base[:, 5].astype(np.float64), index=idx)
    lr = np.log(cl) - np.log(cl.shift(1))
    log_ret5 = np.log(cl) - np.log(cl.shift(5))
    log_ret20 = np.log(cl) - np.log(cl.shift(20))
    ind = industry_frames[group].reindex(dates)
    mkt = index_frame.reindex(dates)
    f = {}
    f["ret1"] = cl / cl.shift(1) - 1.0
    f["ret5"] = cl / cl.shift(5) - 1.0
    f["ret10"] = cl / cl.shift(10) - 1.0
    f["ret20"] = cl / cl.shift(20) - 1.0
    f["ret60"] = cl / cl.shift(59) - 1.0
    f["vol20"] = lr.rolling(20, min_periods=20).std(ddof=0)
    f["vol60"] = lr.rolling(59, min_periods=59).std(ddof=0)
    f["ma5_bias"] = cl / cl.rolling(5, min_periods=5).mean() - 1.0
    f["ma20_bias"] = cl / cl.rolling(20, min_periods=20).mean() - 1.0
    f["intraday"] = (cl - op) / op
    amp = (hi - lo) / cl
    f["amp_last"] = amp
    f["amp_mean5"] = amp.rolling(5, min_periods=5).mean()
    f["vol_logchg1"] = np.log(vol.clip(lower=1.0)) - np.log(vol.clip(lower=1.0).shift(1))
    f["vol_ratio20"] = vol / vol.shift(1).rolling(20, min_periods=20).mean().clip(lower=1.0) - 1.0
    f["up_days20"] = (lr > 0).astype(float).rolling(20, min_periods=20).mean()
    f["close_to_high60"] = cl / hi.rolling(60, min_periods=60).max() - 1.0
    f["ind_r1_last"] = ind["ind_r1"]
    f["ind_r1_mean5"] = ind["ind_r1"].rolling(5, min_periods=5).mean()
    f["ind_r1_mean20"] = ind["ind_r1"].rolling(20, min_periods=20).mean()
    f["ind_r5_last"] = ind["ind_r5"]
    f["ind_rs20_last"] = ind["ind_r20"] - mkt["r20"]
    rel20 = log_ret20 - ind["ind_r20"]
    f["stk_rel_ind20_last"] = rel20
    f["stk_rel_ind20_mean5"] = rel20.rolling(5, min_periods=5).mean()
    f["ind_rs20_mean5"] = f["ind_rs20_last"].rolling(5, min_periods=5).mean()
    f["vol5"] = lr.rolling(5, min_periods=5).std(ddof=0)
    f["vol10"] = lr.rolling(10, min_periods=10).std(ddof=0)
    tr = pd.concat([hi - lo, (hi - cl.shift(1)).abs(), (lo - cl.shift(1)).abs()], axis=1).max(axis=1)
    f["atr14"] = tr.rolling(14, min_periods=14).mean() / cl
    f["mkt_vol20"] = mkt["vol20"]
    f["ind_vol20"] = ind["ind_r1"].rolling(20, min_periods=20).std(ddof=0)
    f["rel_vol20"] = f["vol20"] / f["mkt_vol20"].clip(lower=EPS)
    X = np.column_stack([f[n].to_numpy(dtype=np.float64) for n in F.FEATURE_NAMES_ALL])
    amt = (vw * vol).astype(float)
    r = {}
    r["ret1"] = f["ret1"]; r["ret5"] = f["ret5"]; r["ret10"] = f["ret10"]
    r["ret20"] = f["ret20"]; r["ret60"] = f["ret60"]
    r["reversal1"] = -f["ret1"]
    r["reversal5"] = f["ret5"] - f["ret1"]
    r["mkt_rel5"] = log_ret5 - mkt["r5"]
    r["mkt_rel20"] = log_ret20 - mkt["r20"]
    r["ind_rel5"] = log_ret5 - ind["ind_r5"]
    r["ind_rel20"] = log_ret20 - ind["ind_r20"]
    r["vol_chg1"] = f["vol_logchg1"]
    r["vol_ratio20"] = f["vol_ratio20"]
    r["amt_chg1"] = np.log(amt.clip(lower=1.0)) - np.log(amt.clip(lower=1.0).shift(1))
    r["amt_chg5"] = np.log(amt.clip(lower=1.0)) - np.log(amt.clip(lower=1.0).shift(5))
    r["vol5"] = f["vol5"]; r["vol20"] = f["vol20"]; r["vol60"] = f["vol60"]
    r["maxdd20"] = max_drawdown_window(cl.to_numpy(dtype=np.float64), 20)
    r["maxdd60"] = max_drawdown_window(cl.to_numpy(dtype=np.float64), 60)
    r["up_days20"] = f["up_days20"]
    r["close_to_high60"] = f["close_to_high60"]
    r["intraday"] = f["intraday"]
    r["amp_mean5"] = f["amp_mean5"]
    r["ind_r1_last"] = f["ind_r1_last"]
    r["ind_r5_last"] = f["ind_r5_last"]
    r["ind_rs20_last"] = f["ind_rs20_last"]
    r["stk_rel_ind20_last"] = f["stk_rel_ind20_last"]
    R = np.column_stack([pd.Series(r[n], index=idx).to_numpy(dtype=np.float64) for n in F.RANK_RAW_NAMES])
    return X, R, dates, np.asarray(valid)


def compute_window10_features(dates, base, group, index_frame, industry_frames):
    """60x10 transformer input features; same as r6lib.build_weekly_window_cache / r3lib."""
    dates = np.asarray(dates).astype(str)
    if len(dates) and np.any(dates[1:] <= dates[:-1]):
        raise ValueError("dates must be strictly ascending before rolling features")
    idx = pd.Index(dates, name="date")
    op = pd.Series(base[:, 0].astype(np.float64), index=idx)
    hi = pd.Series(base[:, 1].astype(np.float64), index=idx)
    lo = pd.Series(base[:, 2].astype(np.float64), index=idx)
    cl = pd.Series(base[:, 3].astype(np.float64), index=idx)
    vw = pd.Series(base[:, 4].astype(np.float64), index=idx)
    vol = pd.Series(base[:, 5].astype(np.float64), index=idx)
    n = len(dates)
    out = np.full((n, 29), np.nan, dtype=np.float64)
    out[:, 0:6] = base
    logvol = np.log(vol)
    out[:, 6] = (logvol - logvol.shift(1)).to_numpy()
    out[:, 7] = (vol / vol.shift(1).rolling(5, min_periods=5).mean()).to_numpy()
    ma5 = cl.rolling(5, min_periods=5).mean()
    ma20 = cl.rolling(20, min_periods=20).mean()
    out[:, 8] = (cl / ma5 - 1.0).to_numpy()
    out[:, 9] = (cl / ma20 - 1.0).to_numpy()
    out[:, 10] = (ma5 / ma20 - 1.0).to_numpy()
    ema12 = cl.ewm(span=12, adjust=False).mean()
    ema26 = cl.ewm(span=26, adjust=False).mean()
    dif = ema12 - ema26
    dea = dif.ewm(span=9, adjust=False).mean()
    out[:, 11] = (dif / cl).to_numpy()
    out[:, 12] = ((dif - dea) / cl).to_numpy()

    def rsi(series, nwin):
        delta = series.diff()
        up = delta.clip(lower=0.0)
        down = (-delta).clip(lower=0.0)
        avg_up = up.ewm(alpha=1.0 / nwin, adjust=False).mean()
        avg_dn = down.ewm(alpha=1.0 / nwin, adjust=False).mean()
        denom = avg_up + avg_dn
        return ((100.0 * avg_up / denom) - 50.0) / 50.0

    out[:, 13] = rsi(cl, 6).to_numpy()
    out[:, 14] = rsi(cl, 14).to_numpy()
    out[:, 15] = ((hi - lo) / cl).to_numpy()
    out[:, 16] = ((cl - op) / op).to_numpy()
    logret = np.log(cl) - np.log(cl.shift(1))
    out[:, 17] = logret.rolling(20, min_periods=20).std(ddof=0).to_numpy()
    out[:, 18] = logret.rolling(59, min_periods=59).std(ddof=0).to_numpy()
    idx_f = index_frame.reindex(dates)
    out[:, 19] = idx_f["r1"].to_numpy()
    out[:, 20] = idx_f["r5"].to_numpy()
    out[:, 21] = idx_f["r20"].to_numpy()
    st_r1 = logret.to_numpy()
    st_r5 = (np.log(cl) - np.log(cl.shift(5))).to_numpy()
    st_r20 = (np.log(cl) - np.log(cl.shift(20))).to_numpy()
    out[:, 22] = st_r1 - out[:, 19]
    out[:, 23] = st_r5 - out[:, 20]
    out[:, 24] = st_r20 - out[:, 21]
    ind = industry_frames[group].reindex(dates)
    out[:, 25] = ind["ind_r1"].to_numpy()
    out[:, 26] = ind["ind_r5"].to_numpy()
    out[:, 27] = ind["ind_r20"].to_numpy() - out[:, 21]
    out[:, 28] = st_r20 - ind["ind_r20"].to_numpy()
    feats = out.astype(np.float32)
    return feats[:, [0, 1, 2, 3, 4, 5, 25, 26, 27, 28]]


def origin_features_for_stock(stock: str, group: str, canonical_csv: str | bytes, origin: str,
                              index_frame, industry_frames, *, allow_origin_missing: bool = False):
    """Compute causal daily (X30, R28, sigma, window60x10, momentum20) at exact origin.

    Rows strictly after origin are dropped before any calculation (future-value tamper proof).
    Requires 120 consecutive valid rows ending at origin and finite features/window.
    Returns dict with ok/reason and arrays; never fills missing data.
    """
    dates, base, _targets, valid = parse_canonical_csv(canonical_csv, as_of=origin)
    if len(dates) == 0 or str(dates[-1]) != origin:
        return {"ok": False, "reason": "ORIGIN_DATE_MISSING"}
    i = len(dates) - 1
    if i < LOOKBACK_ROWS - 1:
        return {"ok": False, "reason": "INSUFFICIENT_LOOKBACK_ROWS"}
    if not bool(valid[i - LOOKBACK_ROWS + 1:i + 1].all()):
        return {"ok": False, "reason": "INVALID_OR_SUSPENDED_IN_120D_LOOKBACK"}
    if group not in industry_frames:
        return {"ok": False, "reason": "MISSING_INDUSTRY_GROUP"}
    X, R, _d, _v = compute_daily_stock_frames(dates, base, valid, group, index_frame, industry_frames)
    f29 = compute_window10_features(dates, base, group, index_frame, industry_frames)
    xrow = X[i].astype(np.float64)
    rrow = R[i].astype(np.float64)
    window = f29[i - WINDOW + 1:i + 1].astype(np.float32)
    if not (np.isfinite(xrow).all() and np.isfinite(rrow).all() and np.isfinite(window).all()):
        return {"ok": False, "reason": "NON_FINITE_FEATURES"}
    if not (np.isfinite(base[i]).all() and base[i, 3] > 0):
        return {"ok": False, "reason": "INVALID_ORIGIN_BASE"}
    sigma = float(xrow[F.FEATURE_NAMES_ALL.index("vol60")])
    ret20 = float(xrow[F.FEATURE_NAMES_ALL.index("ret20")])
    return {"ok": True, "X30": xrow, "R28": rrow, "sigma": sigma,
            "window": window, "momentum20": ret20, "origin": origin}