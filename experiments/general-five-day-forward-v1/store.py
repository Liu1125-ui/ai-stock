"""Immutable snapshot, calendar, index and industry-reference storage for Phase-7."""
from __future__ import annotations

import csv
import hashlib
import io
import json
import os
import shutil
import tempfile
from pathlib import Path

import numpy as np
import pandas as pd

import fwlib as F
import features as FEAT

ACCEPTANCE_HISTORY = "acceptance"
INDUSTRY_HISTORY = "industry_stocks"
INDEX_FILE = "index_SH000300.csv"


class ForwardStore:
    def __init__(self, root: Path | str, *, main_ledger_path: Path | str | None = None):
        self.root = Path(root)
        self.data = self.root / "data"
        self.history_acc = self.data / "history" / ACCEPTANCE_HISTORY
        self.history_ind = self.data / "history" / INDUSTRY_HISTORY
        self.index_csv = self.data / "history" / INDEX_FILE
        self.calendar_dir = self.data / "calendar"
        self.calendar_latest = self.calendar_dir / "latest.json"
        self.industry_dir = self.data / "industry"
        self.industry_latest = self.industry_dir / "latest.json"
        self.snapshots = self.data / "snapshots"
        self.ledger_dir = self.root / "ledgers"
        self.label_ledger = self.ledger_dir / "label_ledger.jsonl"
        self.label_revisions = self.ledger_dir / "label_revisions.jsonl"
        self.revisions = self.ledger_dir / "revisions.jsonl"
        self.ledger_faults = self.ledger_dir / "faults"
        self.staging = self.root / "staging"
        self.audit = self.root / "audit"
        self.monitor = self.root / "monitor"
        self.fetch_cache = self.data / "fetch_cache"
        if main_ledger_path is None:
            self.main_ledger_path = F.MAIN_LEDGER if self.root.resolve() == F.OUT.resolve() else self.root / "ledger" / "forecast_ledger.jsonl"
        else:
            self.main_ledger_path = Path(main_ledger_path)
        for p in (self.history_acc, self.history_ind, self.calendar_dir, self.industry_dir,
                  self.snapshots, self.ledger_dir, self.staging, self.audit, self.monitor,
                  self.fetch_cache):
            p.mkdir(parents=True, exist_ok=True)

    def industry_manifest_path(self) -> Path:
        if not self.industry_latest.exists():
            raise FileNotFoundError("industry latest pointer missing")
        ptr = F.read_json(self.industry_latest)
        p = self.industry_dir / ptr["activeDir"] / "manifest.json"
        if not p.exists():
            raise FileNotFoundError(f"industry manifest missing {p}")
        if F.sha256_file(p) != ptr["manifestSha256"]:
            raise RuntimeError("industry manifest hash mismatch")
        return p

    def industry_frame_paths(self) -> tuple[Path, dict]:
        mp = self.industry_manifest_path()
        return mp, F.read_json(mp)

    def calendar_file(self) -> Path:
        ptr = F.read_json(self.calendar_latest)
        p = self.calendar_dir / ptr["file"]
        if not p.exists():
            raise FileNotFoundError(p)
        if F.sha256_file(p) != ptr["sha256"]:
            raise RuntimeError("calendar hash mismatch")
        return p

    def calendar_entries(self):
        return json.loads(self.calendar_file().read_text(encoding="utf-8"))

    def trading_days(self) -> list[str]:
        return [r["date"] for r in self.calendar_entries() if bool(r.get("open"))]

    def snapshot_dir(self, snapshot_id: str) -> Path:
        return self.snapshots / snapshot_id

    def load_snapshot_manifest(self, snapshot_id: str) -> dict:
        d = self.snapshot_dir(snapshot_id)
        mp = d / "manifest.json"
        if not mp.exists():
            raise FileNotFoundError(f"snapshot missing: {snapshot_id}")
        man = F.read_json(mp)
        for rel, meta in man["files"].items():
            p = d / rel
            if not p.exists():
                raise RuntimeError(f"snapshot file missing {rel}")
            if F.sha256_file(p) != meta["sha256"]:
                raise RuntimeError(f"snapshot integrity failure {snapshot_id}/{rel}")
        return man


def merge_canonical_history(old_text: str, fetched_text: str, *, stock: str, observed_at: str,
                            revisions_path: Path | None = None):
    """Merge fetched canonical rows into old canonical text, retaining overlap revisions."""
    old_rows = list(csv.DictReader(io.StringIO(old_text)))
    new_rows = list(csv.DictReader(io.StringIO(fetched_text)))
    old_by = {r["date"]: r for r in old_rows}
    new_by = {r["date"]: r for r in new_rows}
    revisions = []
    merged = {d: dict(r) for d, r in old_by.items()}
    for d, r in new_by.items():
        if d in old_by and old_by[d] != r:
            revisions.append({"stock": stock, "date": d, "old": old_by[d], "new": r,
                              "observedAt": observed_at, "kind": "VENDOR_REVISION"})
        merged[d] = dict(r)
        old_by[d] = dict(r)
    dates = sorted(merged)
    out = io.StringIO(newline="")
    w = csv.DictWriter(out, fieldnames=["date", "open", "high", "low", "close", "volume", "amount", "factor", "tradestatus"], lineterminator="\n")
    w.writeheader()
    for d in dates:
        w.writerow(merged[d])
    if revisions and revisions_path is not None:
        append_jsonl_raw(revisions_path, revisions)
    return out.getvalue(), {"appendedDates": [d for d in dates if d not in old_by or True],
                            "newDateMin": dates[0] if dates else None, "newDateMax": dates[-1] if dates else None,
                            "revisionCount": len(revisions), "revisions": revisions}


def append_jsonl_raw(path: Path, records):
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("a", encoding="utf-8", newline="\n") as fh:
        for rec in records:
            fh.write(F.canonical_json(rec) + "\n")
        fh.flush()
        os.fsync(fh.fileno())


def build_industry_version_from_histories(store: ForwardStore, as_of: str, *,
                                          industry_ref: list[dict], observed_at: str):
    """Append daily equal-weight industry returns through as_of using frozen 90 training stocks."""
    old_manifest_path = store.industry_manifest_path()
    old_manifest = F.read_json(old_manifest_path)
    old_dir = old_manifest_path.parent
    frames = {}
    last_dates = []
    for item in old_manifest["groups"]:
        df = pd.read_csv(old_dir / item["file"], dtype={"date": str})
        df["date"] = df["date"].astype(str)
        df = df.sort_values("date").drop_duplicates("date", keep="last").set_index("date")
        frames[item["name"]] = df[["ind_r1", "ind_r5", "ind_r20"]].astype(float)
        last_dates.append(str(df.index.max()))
    old_last = min(last_dates)
    if as_of <= old_last:
        return {"updated": False, "reason": "ALREADY_COVERS_AS_OF", "oldLast": old_last, "lastDate": old_last}
    groups_order = [item["name"] for item in old_manifest["groups"]]
    per_group_returns = {g: [] for g in groups_order}
    missing = []
    fetched_bounds = {}
    for r in industry_ref:
        stock = r["stock"]
        group = r["industry_group"]
        p = store.history_ind / f"{stock}.csv"
        if not p.exists():
            missing.append(stock); continue
        mat = list(csv.DictReader(io.StringIO(p.read_text(encoding="utf-8"))))
        # Match round-5 tail/reference construction: use close*factor for every row (including suspended
        # rows where close is carried at the last price); parse_canonical_csv masks suspended rows invalid,
        # which would drop the 0-return suspension day and break exact industry overlap reproducibility.
        adj_vals = []
        date_vals = []
        for row in mat:
            d = str(row["date"])
            if d > as_of:
                continue
            date_vals.append(d)
            try:
                c = float(row["close"]); f = float(row["factor"])
                adj_vals.append(c * f if (np.isfinite(c) and np.isfinite(f) and c > 0 and f > 0) else np.nan)
            except Exception:
                adj_vals.append(np.nan)
        if not date_vals:
            missing.append(stock); continue
        fetched_bounds[stock] = {"first": date_vals[0], "last": date_vals[-1], "rows": int(len(date_vals))}
        close = pd.Series(np.asarray(adj_vals, dtype=np.float64), index=pd.Index(date_vals, name="date"))
        lr = np.log(close) - np.log(close.shift(1))
        lr = lr.where(np.isfinite(lr))
        per_group_returns[group].append(lr.rename(stock))
    if len(industry_ref) - len(missing) < 85:
        raise RuntimeError(f"INDUSTRY_STOCKS_INSUFFICIENT: missing={missing}")
    new_dir = store.industry_dir / as_of
    if new_dir.exists():
        # idempotent if same data
        existing_mp = new_dir / "manifest.json"
        if existing_mp.exists():
            return {"updated": False, "reason": "VERSION_EXISTS", "oldLast": old_last, "lastDate": as_of,
                    "manifest": str(existing_mp)}
    new_dir.mkdir(parents=True, exist_ok=True)
    # expected new dates are union of dates after old_last present in old frames? use group frames new dates
    # derive expected trading dates from group member histories up to as_of after old_last
    all_new_dates = set()
    for lr in sum(per_group_returns.values(), []):
        all_new_dates |= {d for d in lr.index if old_last < d <= as_of}
    new_dates = sorted(all_new_dates)
    if as_of not in new_dates:
        raise RuntimeError(f"INDUSTRY_UPDATE_MISSING_ASOF: as_of={as_of} last_new={new_dates[-1] if new_dates else None}")
    file_manifest = {}
    diagnostics = {}
    for gi, g in enumerate(groups_order):
        old = frames[g]
        ret_df = pd.concat(per_group_returns[g], axis=1).sort_index() if per_group_returns[g] else pd.DataFrame()
        group_daily = ret_df.mean(axis=1, skipna=True)
        overlap = old.index.intersection(ret_df.index)
        overlap = overlap[(overlap > fetched_bounds.get("__none__", {}).get("first", "0000-00-00"))] if False else overlap
        # compare overlap strictly within all fetched histories common ranges? use dates >= 2026-11-03
        overlap = overlap[overlap >= "2026-11-03"]
        diff = (old.loc[overlap, "ind_r1"].astype(float) - group_daily.loc[overlap].astype(float)).abs()
        maxdiff = float(diff.max()) if len(diff) else None
        ndiff_big = int((diff > 1e-6).sum()) if len(diff) else 0
        if maxdiff is not None and maxdiff > 1e-5:
            raise RuntimeError(f"INDUSTRY_OVERLAP_MISMATCH group={g} maxdiff={maxdiff} n_big={ndiff_big}")
        new_r1 = group_daily.reindex(new_dates)
        if new_r1.isna().any():
            raise RuntimeError(f"INDUSTRY_NEW_DATE_MISSING group={g} missing={new_r1[new_r1.isna()].index.tolist()}")
        combined_r1 = pd.concat([old["ind_r1"].astype(float), new_r1.astype(float)])
        combined_r1 = combined_r1[~combined_r1.index.duplicated(keep="first")].sort_index()
        cum = combined_r1.fillna(0.0).cumsum()
        ef = pd.DataFrame({"ind_r1": combined_r1, "ind_r5": cum - cum.shift(5), "ind_r20": cum - cum.shift(20)})
        # preserve exact old rows; only new rows from computed
        out = old.copy()
        for d in new_dates:
            out.loc[d] = ef.loc[d].values
        out.index.name = "date"
        fname = f"group_{gi}.csv"
        out.reset_index().to_csv(new_dir / fname, index=False, float_format="%.12g")
        file_manifest[g] = fname
        diagnostics[g] = {"overlapRows": int(len(overlap)), "overlapMaxAbsDiff": maxdiff,
                          "overlapRowsAbsDiffGt1e-6": ndiff_big, "appendedRows": int(len(new_dates)),
                          "oldLast": old_last, "newLast": new_dates[-1]}
    manifest = {
        "schemaVersion": 1, "generatedAt": observed_at, "asOf": as_of, "oldLast": old_last, "lastDate": as_of,
        "groups": [{"name": g, "file": file_manifest[g]} for g in groups_order],
        "description": "Equal-weighted industry log-return reference using frozen round-1 90 training stocks; incremental extension preserves old rows",
        "sourceStocks": len(industry_ref), "missingStocks": missing,
        "sourceHistoryDir": str(store.history_ind), "diagnostics": diagnostics,
    }
    F.write_json(new_dir / "manifest.json", manifest)
    ptr = {"activeDir": as_of, "version": as_of, "lastDate": as_of,
           "manifestPath": str(new_dir / "manifest.json"), "manifestSha256": F.sha256_file(new_dir / "manifest.json"),
           "updatedAt": observed_at}
    F.write_json(store.industry_latest, ptr)
    return {"updated": True, "oldLast": old_last, "lastDate": as_of, "missingStocks": missing,
            "diagnostics": diagnostics, "manifestSha256": ptr["manifestSha256"]}


def write_snapshot(store: ForwardStore, snapshot_id: str, *, as_of: str, mode: str,
                   collection: dict, quality: dict, calendar_file: Path | None = None) -> dict:
    """Create immutable snapshot directory, idempotently if identical; never overwrite different data."""
    final_dir = store.snapshot_dir(snapshot_id)
    if final_dir.exists():
        man = store.load_snapshot_manifest(snapshot_id)
        return man
    tmp_dir = store.snapshots / f".tmp_{snapshot_id}_{os.getpid()}"
    if tmp_dir.exists():
        shutil.rmtree(tmp_dir)
    (tmp_dir / "acceptance").mkdir(parents=True)
    (tmp_dir / "industry").mkdir(parents=True)
    files = {}
    acc_stocks = []
    for p in sorted(store.history_acc.glob("*.csv")):
        stock = p.stem
        acc_stocks.append(stock)
        dst = tmp_dir / "acceptance" / p.name
        shutil.copyfile(p, dst)
        files[f"acceptance/{p.name}"] = {"sha256": F.sha256_file(dst), "bytes": dst.stat().st_size}
    ind_mp = store.industry_manifest_path()
    ind_manifest = F.read_json(ind_mp)
    ind_dst_manifest = tmp_dir / "industry" / "manifest.json"
    # rewrite manifest without absolute source paths? keep original file list relative
    F.write_json(ind_dst_manifest, ind_manifest)
    for item in ind_manifest["groups"]:
        src = ind_mp.parent / item["file"]
        dst = tmp_dir / "industry" / item["file"]
        shutil.copyfile(src, dst)
        files[f"industry/{item['file']}"] = {"sha256": F.sha256_file(dst), "bytes": dst.stat().st_size}
    files["industry/manifest.json"] = {"sha256": F.sha256_file(ind_dst_manifest), "bytes": ind_dst_manifest.stat().st_size}
    shutil.copyfile(store.index_csv, tmp_dir / "index_SH000300.csv")
    files["index_SH000300.csv"] = {"sha256": F.sha256_file(tmp_dir / "index_SH000300.csv"),
                                   "bytes": (tmp_dir / "index_SH000300.csv").stat().st_size}
    cal_src = calendar_file or store.calendar_file()
    shutil.copyfile(cal_src, tmp_dir / "calendar.json")
    files["calendar.json"] = {"sha256": F.sha256_file(tmp_dir / "calendar.json"),
                              "bytes": (tmp_dir / "calendar.json").stat().st_size}
    F.write_json(tmp_dir / "collection.json", collection)
    F.write_json(tmp_dir / "quality.json", quality)
    for name in ("collection.json", "quality.json"):
        files[name] = {"sha256": F.sha256_file(tmp_dir / name), "bytes": (tmp_dir / name).stat().st_size}
    manifest = {
        "schemaVersion": 1, "snapshotId": snapshot_id, "mode": mode, "dataAsOf": as_of,
        "createdAt": F.now_iso(), "experimentVersion": F.EXPERIMENT_VERSION,
        "officialPredictionEligible": mode in ("official", "replay_isolated"),
        "officialLedgerWritable": mode == "official",
        "acceptanceStockCount": len(acc_stocks), "acceptanceStocks": acc_stocks,
        "industryManifestSha256": files["industry/manifest.json"]["sha256"],
        "indexSha256": files["index_SH000300.csv"]["sha256"],
        "calendarSha256": files["calendar.json"]["sha256"],
        "files": files,
    }
    snapshot_hash = F.sha256_text(F.canonical_json(manifest))
    manifest["snapshotHash"] = snapshot_hash
    F.write_json(tmp_dir / "manifest.json", manifest)
    if final_dir.exists():
        shutil.rmtree(tmp_dir)
        existing = store.load_snapshot_manifest(snapshot_id)
        if existing["snapshotHash"] != snapshot_hash:
            raise RuntimeError(f"SNAPSHOT_EXISTS_DIFFERENT {snapshot_id}")
        return existing
    os.replace(tmp_dir, final_dir)
    return store.load_snapshot_manifest(snapshot_id)


def load_snapshot_inputs(store: ForwardStore, snapshot_id: str):
    """Load immutable snapshot inputs for prediction (never working history)."""
    d = store.snapshot_dir(snapshot_id)
    man = store.load_snapshot_manifest(snapshot_id)
    cal = json.loads((d / "calendar.json").read_text(encoding="utf-8"))
    open_days = [r["date"] for r in cal if bool(r.get("open"))]
    index_df = FEAT.load_index_frame(d / "index_SH000300.csv")
    ind_frames, ind_audit = FEAT.load_industry_frames(d / "industry" / "manifest.json")
    return {"dir": d, "manifest": man, "calendar": cal, "open_days": open_days,
            "index_frame": index_df, "industry_frames": ind_frames, "industry_audit": ind_audit}