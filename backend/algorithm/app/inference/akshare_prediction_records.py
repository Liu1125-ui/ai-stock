"""Persist evaluation-only AKShare predictions separately from business history."""

from contextlib import closing
from hashlib import sha256
from pathlib import Path
import sqlite3

from app.forecast.akshare_pilot import verified_akshare_payload, verify_same_source

from .artifact_contract import DIGEST
from .artifacts import InferenceError
from .contracts import number
from .expansion_artifacts import encoded, matches, parse


def _check_evidence(admission, window, points):
    payload = verified_akshare_payload(window)
    if not isinstance(admission, dict):
        raise ValueError("Missing AKShare admission")
    metadata = {key: value for key, value in admission.items() if key != "admissionHash"}
    record_id = admission.get("admissionHash")
    if sha256(encoded(metadata)).hexdigest() != record_id:
        raise ValueError("AKShare admission digest mismatch")
    targets = payload["targetDates"]
    if (admission.get("validationOnly") is not True
            or admission.get("inputSourceHash") != window["sourcePayloadHash"]
            or admission.get("instrumentId") != payload["instrumentId"]
            or admission.get("provider") != payload["provider"]
            or admission.get("sourceDefinition") != payload["definition"]
            or admission.get("originDate") != payload["bars"][-1]["raw"]["date"]
            or admission.get("targetDates") != targets):
        raise ValueError("AKShare admission does not match the input window")
    if not isinstance(points, list) or len(points) != 5 or len(targets) != 5:
        raise ValueError("Expected five AKShare prediction points")
    for point, target in zip(points, targets, strict=True):
        if (not isinstance(point, dict) or set(point) != {"tradeDate", "ratio"}
                or point["tradeDate"] != target):
            raise ValueError("AKShare prediction date does not match the target")
        try:
            number(point["ratio"], 24, 12)
        except InferenceError as error:
            raise ValueError("Invalid AKShare prediction ratio") from error
    return record_id


def _lookup(connection, record_id):
    row = connection.execute(
        "SELECT document, digest FROM akshare_prediction WHERE record_id = ?", (record_id,)
    ).fetchone()
    if row is None:
        return None
    document, digest = row
    if not isinstance(document, bytes) or sha256(document).hexdigest() != digest:
        raise ValueError("Saved AKShare prediction digest mismatch")
    result = parse(document)
    if _check_evidence(result["admission"], result["inputWindow"], result["points"]) != record_id:
        raise ValueError("Saved AKShare prediction does not match the record")
    return result


def save_prediction(database, admission, window, points):
    """Commit the five points and their frozen evidence in one SQLite transaction."""
    record_id = _check_evidence(admission, window, points)
    document = encoded(dict(admission=admission, inputWindow=window, points=points))
    with closing(sqlite3.connect(database)) as connection, connection:
        connection.execute("""
            CREATE TABLE IF NOT EXISTS akshare_prediction (
                record_id TEXT PRIMARY KEY NOT NULL, document BLOB NOT NULL, digest TEXT NOT NULL
            )
        """)
        inserted = connection.execute("""
            INSERT INTO akshare_prediction(record_id, document, digest) VALUES (?, ?, ?)
            ON CONFLICT(record_id) DO NOTHING
        """, (record_id, document, sha256(document).hexdigest()))
        if inserted.rowcount == 0 and _lookup(connection, record_id)["points"] != points:
            raise ValueError("A different result already exists for the AKShare admission")
    return record_id


def load_prediction(database, record_id):
    """Read the saved result without collecting data or running the model again."""
    if not matches(DIGEST, record_id):
        raise ValueError("Invalid AKShare prediction record ID")
    database = Path(database).resolve()
    if not database.is_file():
        return None
    with closing(sqlite3.connect(database.as_uri() + "?mode=ro", uri=True)) as connection:
        return _lookup(connection, record_id)



def _verification_progress(connection, record_id, targets):
    exists = connection.execute("""
        SELECT 1 FROM sqlite_schema WHERE type = 'table' AND name = 'akshare_verification'
    """).fetchone()
    observations = []
    if exists:
        rows = connection.execute("""
            SELECT trade_date, backward_close, actual_return, source_hash
            FROM akshare_verification WHERE record_id = ? ORDER BY trade_date
        """, (record_id,)).fetchall()
        observations = [
            dict(tradeDate=trade_date, actualBackwardClose=close, actualReturn=actual_return, actualSourceHash=source_hash)
            for trade_date, close, actual_return, source_hash in rows
        ]
    verified = {row["tradeDate"] for row in observations}
    return dict(observations=observations, pendingTargetDates=[target for target in targets if target not in verified])


def load_verification(database, record_id):
    """Read the saved progress for an evaluation prediction."""
    if not matches(DIGEST, record_id):
        raise ValueError("Invalid AKShare prediction record ID")
    path = Path(database).resolve()
    if not path.is_file():
        return None
    with closing(sqlite3.connect(path.as_uri() + "?mode=ro", uri=True)) as connection:
        prediction = _lookup(connection, record_id)
        if prediction is None:
            return None
        return _verification_progress(connection, record_id, prediction["admission"]["targetDates"])


def save_verification(database, record_id, actual_window):
    """Append newly available dates and preserve the first accepted evidence for each one."""
    prediction = load_prediction(database, record_id)
    if prediction is None:
        raise ValueError("AKShare prediction record not found")
    evidence = verify_same_source(prediction["inputWindow"], actual_window)
    path = Path(database).resolve()
    with closing(sqlite3.connect(path.as_uri() + "?mode=rw", uri=True)) as connection, connection:
        connection.execute("PRAGMA foreign_keys = ON")
        connection.execute("BEGIN IMMEDIATE")
        connection.execute("""
            CREATE TABLE IF NOT EXISTS akshare_verification (
                record_id TEXT NOT NULL REFERENCES akshare_prediction(record_id),
                trade_date TEXT NOT NULL,
                backward_close TEXT NOT NULL,
                actual_return TEXT NOT NULL,
                source_hash TEXT NOT NULL,
                PRIMARY KEY (record_id, trade_date)
            )
        """)
        for point in evidence["observations"]:
            trade_date = point["tradeDate"]
            values = (point["actualBackwardClose"], point["actualReturn"])
            inserted = connection.execute("""
                INSERT INTO akshare_verification(record_id, trade_date, backward_close, actual_return, source_hash)
                VALUES (?, ?, ?, ?, ?) ON CONFLICT(record_id, trade_date) DO NOTHING
            """, (record_id, trade_date, *values, evidence["actualSourceHash"]))
            if inserted.rowcount == 0:
                saved = connection.execute("""
                    SELECT backward_close, actual_return FROM akshare_verification
                    WHERE record_id = ? AND trade_date = ?
                """, (record_id, trade_date)).fetchone()
                if saved != values:
                    raise ValueError(f"AKShare conflicting actual observation for {trade_date}")
        return _verification_progress(connection, record_id, evidence["targetDates"])
