"""Shared utilities for Phase-7 isolated forward archiving (general-five-day-forward-v1).

Read-only on product code and round-1..round-6 reports/snapshots.  All new artifacts are written
under runtime/general-five-day-forward-v1 except the single pre-registered main forecast ledger
at runtime/general-five-day-round6-20261218/forward_archive/forecast_ledger.jsonl.
"""
from __future__ import annotations

import hashlib
import json
import os
import tempfile
from datetime import date, datetime, timedelta
from pathlib import Path
from zoneinfo import ZoneInfo

CODE_ROOT = Path(__file__).resolve().parent
STOCK_SYSTEM = CODE_ROOT.parents[1]
RUNTIME = STOCK_SYSTEM / "runtime"
R1 = RUNTIME / "general-five-day-20261218"
R3 = RUNTIME / "general-five-day-round3-20261218"
R4 = RUNTIME / "general-five-day-round4-20261218"
R5 = RUNTIME / "general-five-day-round5-20261218"
R6 = RUNTIME / "general-five-day-round6-20261218"
OUT = RUNTIME / "general-five-day-forward-v1"

PREREG = R6 / "reports" / "round6_preregistration.json"
PREREG_SHA256 = "b5a27a044c54ebeb4dd9ad77b6bf39df9d11ebc9190f2b08ea834ab6229fde56"
FORWARD_PLAN = R6 / "forward_archive" / "round6_forward_archive_plan.json"
FORWARD_PLAN_SHA256 = "b73cb4337d235c8dcd9c6b2e3bf3e7591c1f9bd2faf6e1dc1f00e3c04d6286df"
MAIN_LEDGER = R6 / "forward_archive" / "forecast_ledger.jsonl"
LEGACY_FORWARD_ARCHIVE = R6 / "scripts" / "forward_archive.py"
LEGACY_INDUSTRY_INCREMENTAL = R6 / "scripts" / "industry_reference_incremental.py"

R5_IND_DIR = R5 / "cache" / "industry_extended"
INDEX_SRC = R3 / "archive_r3" / "index_SH000300.csv"
SNAP_R1 = R1 / "snapshot"
SNAP_R5 = R5 / "snapshot_r5"
COHORT_FILES = [
    R1 / "pilot_cohort.json",
    RUNTIME / "general-five-day-round2-20261218" / "new_holdout_cohort.json",
    R3 / "round3_holdout_cohort.json",
    R4 / "round4_holdout_cohort.json",
    R5 / "round5_holdout_cohort.json",
]
R5_DEV_WINDOW = R5 / "cache" / "r5_dev.npz"
R6_DEV_DAILY = R6 / "cache" / "r6_dev_daily.npz"
R6_DEV120 = R6 / "cache" / "r6_dev120.npz"

TZ = ZoneInfo("Asia/Shanghai")
EXPERIMENT_VERSION = "general-five-day-forward-v1"
DATA_CUTOFF = "2026-12-17"
BACKFILL_ORIGIN_STRICTLY_AFTER = "2026-12-17"
MIN_UNIQUE_TRADING_ORIGINS = 250
MIN_DAILY_WINDOWS = 1000
MIN_WEEKLY_WINDOWS = 600
MIN_BRAND_NEW_STOCKS = 30
TARGET_POOL_SIZE = 80
MIN_RANK_CROSS_SECTION = 20
BOOTSTRAP_SEED = 42
BOOTSTRAP_BLOCK_LEN = 5
BOOTSTRAP_N = 1000

MODEL_VERSION_INTERVAL = "fwd1-interval80-G_base24-v1"
MODEL_VERSION_PROB = "fwd1-prob-logistic_none-v1"
MODEL_VERSION_RANK = "fwd1-rank-transformerRank_3seed-v1"
SEEDS = (42, 43, 44)

SUMMARY_NAMES = [
    "ret1", "ret5", "ret10", "ret20", "ret60", "vol20", "vol60",
    "ma5_bias", "ma20_bias", "intraday", "amp_last", "amp_mean5",
    "vol_logchg1", "vol_ratio20", "up_days20", "close_to_high60",
    "ind_r1_last", "ind_r1_mean5", "ind_r1_mean20", "ind_r5_last",
    "ind_rs20_last", "stk_rel_ind20_last", "stk_rel_ind20_mean5", "ind_rs20_mean5",
]
VOL_NAMES = ["vol5", "vol10", "vol20", "vol60", "atr14", "mkt_vol20", "ind_vol20", "rel_vol20"]
FEATURE_NAMES_ALL = SUMMARY_NAMES + ["vol5", "vol10", "atr14", "mkt_vol20", "ind_vol20", "rel_vol20"]
RANK_RAW_NAMES = [
    "ret1", "ret5", "ret10", "ret20", "ret60",
    "reversal1", "reversal5",
    "mkt_rel5", "mkt_rel20", "ind_rel5", "ind_rel20",
    "vol_chg1", "vol_ratio20", "amt_chg1", "amt_chg5",
    "vol5", "vol20", "vol60",
    "maxdd20", "maxdd60",
    "up_days20", "close_to_high60", "intraday", "amp_mean5",
    "ind_r1_last", "ind_r5_last", "ind_rs20_last", "stk_rel_ind20_last",
]
WINDOW_FEATURE_NAMES = [
    "open", "high", "low", "close", "vwap", "volume",
    "ind_r1", "ind_r5", "ind_rs20", "stk_rel_ind20",
]
INDUSTRY_GROUPS = [
    "其他行业", "制造业其他", "电子设备制造", "能源材料与公用批批零",
]
# exact group names used in rounds 1-6
INDUSTRY_GROUPS = [
    "其他行业", "制造业其他", "电子设备制造", "能源材料与公用批零", "软件与信息技术", "金融地产",
]


def industry_group(code: str, name: str = "") -> str:
    code = (code or "").strip()
    if not code:
        return "其他行业"
    if code == "C39":
        return "电子设备制造"
    if code.startswith("C"):
        return "制造业其他"
    if code.startswith("I"):
        return "软件与信息技术"
    if code[0] in ("J", "K"):
        return "金融地产"
    if code[0] in ("D", "E", "F", "G", "B"):
        return "能源材料与公用批零"
    return "其他行业"


def age_bucket(ipo_date: str) -> str:
    year = int((ipo_date or "9999")[:4])
    if year < 2010:
        return "老股(<2010)"
    if year <= 2018:
        return "中龄(2010-2018)"
    return "较新(2019+)"


def now() -> datetime:
    """Controlled clock via FW_NOW (ISO-8601) for drills/tests; otherwise real Asia/Shanghai time."""
    raw = os.environ.get("FW_NOW", "").strip()
    if raw:
        dt = datetime.fromisoformat(raw)
        if dt.tzinfo is None:
            dt = dt.replace(tzinfo=TZ)
        return dt.astimezone(TZ)
    return datetime.now(TZ)


def now_iso() -> str:
    return now().isoformat(timespec="seconds")


def today_str() -> str:
    return now().date().isoformat()


def canonical_json(obj) -> str:
    return json.dumps(obj, ensure_ascii=False, sort_keys=True, separators=(",", ":"), allow_nan=False)


def pretty_json(obj) -> str:
    return json.dumps(obj, ensure_ascii=False, indent=2, allow_nan=False) + "\n"


def sha256_bytes(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def sha256_text(text: str) -> str:
    return sha256_bytes(text.encode("utf-8"))


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with Path(path).open("rb") as fh:
        for chunk in iter(lambda: fh.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def read_json(path: Path):
    return json.loads(Path(path).read_text(encoding="utf-8"))


def write_bytes_atomic(path: Path, data: bytes) -> None:
    path = Path(path)
    path.parent.mkdir(parents=True, exist_ok=True)
    fd, tmp = tempfile.mkstemp(prefix=f".{path.name}.", suffix=".tmp", dir=str(path.parent))
    try:
        with os.fdopen(fd, "wb") as fh:
            fh.write(data)
            fh.flush()
            os.fsync(fh.fileno())
        os.replace(tmp, path)
    finally:
        if os.path.exists(tmp):
            try:
                os.unlink(tmp)
            except OSError:
                pass


def write_json(path: Path, obj) -> None:
    write_bytes_atomic(Path(path), pretty_json(obj).encode("utf-8"))


def write_text(path: Path, text: str) -> None:
    write_bytes_atomic(Path(path), text.encode("utf-8"))


def load_jsonl_strict(path: Path):
    """Return (records, issues). Any non-empty trailing partial line or malformed line is an issue."""
    path = Path(path)
    if not path.exists():
        return [], []
    raw = path.read_bytes()
    issues = []
    if raw and not raw.endswith(b"\n"):
        issues.append({"kind": "no_trailing_newline", "bytes": len(raw)})
    lines = raw.decode("utf-8", errors="replace").splitlines()
    records = []
    for i, line in enumerate(lines, 1):
        if not line.strip():
            continue
        try:
            rec = json.loads(line)
            if not isinstance(rec, dict):
                issues.append({"kind": "not_object", "line": i})
                continue
            records.append(rec)
        except Exception as exc:
            issues.append({"kind": "json_error", "line": i, "error": type(exc).__name__})
    return records, issues


def previous_trading_day(iso_date: str, open_days: list[str]) -> str | None:
    earlier = [d for d in open_days if d < iso_date]
    return earlier[-1] if earlier else None


def next_trading_days(iso_date: str, open_days: list[str], n: int = 5) -> list[str]:
    return [d for d in open_days if d > iso_date][:n]


def trading_day_offset(iso_date: str, open_days: list[str], n: int) -> str | None:
    """Return date n trading days after iso_date, or None."""
    later = [d for d in open_days if d > iso_date]
    return later[n - 1] if len(later) >= n else None


def ensure_pre_reg_unchanged() -> dict:
    actual = sha256_file(PREREG)
    if actual != PREREG_SHA256:
        raise RuntimeError(f"preregistration hash mismatch: {actual} != {PREREG_SHA256}")
    return {"path": str(PREREG), "sha256": actual, "ok": True}