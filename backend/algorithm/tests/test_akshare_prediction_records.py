"""AKShare evaluation records use an isolated SQLite file."""

from dataclasses import dataclass
import sqlite3

import pytest

from app.forecast.akshare_pilot import AkshareForecastSource
from app.inference.akshare_admission import admit_evaluation
from test_akshare_forecast_pilot import END, START, STOCK, THROUGH, MarketData, UpdatedMarketData
from test_model_artifacts import bundle, manifest_hash


@dataclass
class Evidence:
    admission: dict
    window: dict
    points: list


@pytest.fixture
def evidence(bundle):
    root, folder, manifest = bundle
    window = AkshareForecastSource(MarketData()).collect(STOCK, START, END, THROUGH)["candidate"]
    descriptor = dict(status="EVALUATION_ONLY", parentArtifactId=manifest["artifactId"],
                      parentManifestHash=manifest_hash(folder), checkpointHash=manifest["checkpointHash"],
                      provider=window["provider"], sourceDefinition=window["definition"], instruments=[STOCK])
    admission = admit_evaluation(root, descriptor, window)
    points = [dict(tradeDate=target, ratio="1.02") for target in window["targetDates"]]
    return Evidence(admission, window, points)


def test_prediction_survives_reopen_and_identical_submission(tmp_path, evidence):
    from app.inference.akshare_prediction_records import load_prediction, save_prediction

    db = tmp_path / "akshare.sqlite"
    record_id = save_prediction(db, evidence.admission, evidence.window, evidence.points)
    assert record_id == evidence.admission["admissionHash"]
    assert load_prediction(db, record_id) == dict(
        admission=evidence.admission, inputWindow=evidence.window, points=evidence.points,
    )
    assert save_prediction(db, evidence.admission, evidence.window, evidence.points) == record_id
    assert load_prediction(db, "0" * 64) is None


def test_prediction_rejects_different_result_for_same_admission(tmp_path, evidence):
    from app.inference.akshare_prediction_records import load_prediction, save_prediction

    db = tmp_path / "akshare.sqlite"
    record_id = save_prediction(db, evidence.admission, evidence.window, evidence.points)
    different = [*evidence.points[:-1], {**evidence.points[-1], "ratio": "1.05"}]
    with pytest.raises(ValueError, match="different result"):
        save_prediction(db, evidence.admission, evidence.window, different)
    assert load_prediction(db, record_id)["points"] == evidence.points


@pytest.mark.parametrize("change", ["wrong_date", "nonfinite", "input_hash", "forged_admission"])
def test_invalid_prediction_is_rejected(tmp_path, evidence, change):
    from app.inference.akshare_prediction_records import save_prediction

    if change == "wrong_date":
        evidence.points[0]["tradeDate"] = END
    elif change == "nonfinite":
        evidence.points[0]["ratio"] = "NaN"
    elif change == "input_hash":
        evidence.window["bars"][0]["backwardClose"] = "3"
    else:
        evidence.admission["parentManifestHash"] = "0" * 64
    db = tmp_path / "akshare.sqlite"
    with pytest.raises(ValueError):
        save_prediction(db, evidence.admission, evidence.window, evidence.points)
    assert not db.exists()


def test_modified_record_is_rejected_on_read(tmp_path, evidence):
    from app.inference.akshare_prediction_records import load_prediction, save_prediction

    db = tmp_path / "akshare.sqlite"
    record_id = save_prediction(db, evidence.admission, evidence.window, evidence.points)
    with sqlite3.connect(db) as connection:
        connection.execute("UPDATE akshare_prediction SET document = ?", (b"{}",))
    with pytest.raises(ValueError, match="digest"):
        load_prediction(db, record_id)



def actual_window(through, revised_day=None):
    sdk = UpdatedMarketData(through)
    if revised_day:
        next(row for row in sdk.adjusted if row["date"] == revised_day)["close"] = "26"
    window = AkshareForecastSource(sdk).collect(STOCK, START, through, "2026-12-15")["candidate"]
    assert window is not None
    return window


def test_verification_resumes_from_saved_partial_result(tmp_path, evidence):
    from app.inference.akshare_prediction_records import load_prediction, load_verification, save_prediction, save_verification

    db = tmp_path / "akshare.sqlite"
    key = save_prediction(db, evidence.admission, evidence.window, evidence.points)
    assert load_verification(db, key) == {"observations": [], "pendingTargetDates": evidence.window["targetDates"]}
    partial_window = actual_window("2026-12-02")
    partial = save_verification(db, key, partial_window)
    assert len(partial["observations"]) == 2
    assert partial["pendingTargetDates"] == evidence.window["targetDates"][2:]
    assert load_verification(db, key) == partial
    complete = save_verification(db, key, actual_window("2026-12-07"))
    assert complete["observations"][:2] == partial["observations"]
    assert [row["tradeDate"] for row in complete["observations"]] == evidence.window["targetDates"]
    assert complete["pendingTargetDates"] == []
    assert save_verification(db, key, partial_window) == complete
    assert load_verification(db, key) == complete
    assert load_prediction(db, key)["points"] == evidence.points


def test_conflicting_actual_rolls_back_batch(tmp_path, evidence):
    from app.inference.akshare_prediction_records import load_verification, save_prediction, save_verification

    db = tmp_path / "akshare.sqlite"
    key = save_prediction(db, evidence.admission, evidence.window, evidence.points)
    partial = save_verification(db, key, actual_window("2026-12-02"))
    with pytest.raises(ValueError, match="conflicting actual"):
        save_verification(db, key, actual_window("2026-12-07", revised_day="2026-12-02"))
    assert load_verification(db, key) == partial
