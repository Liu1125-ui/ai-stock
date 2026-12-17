from datetime import date, timedelta
import io
import json
import sys

from app.market import worker

import pytest

from test_model_artifacts import bundle, manifest_hash

from app.forecast.akshare_pilot import AkshareForecastSource, prepare_watchlist_candidate

STOCK = "SZ000002"
START = "2026-08-24"
END = "2026-11-30"
THROUGH = "2026-12-08"
CALENDAR_START = date(2026, 8, 20)
CALENDAR_END = date(2026, 12, 10)
HOLIDAYS = {"2026-09-25", "2026-10-01", "2026-10-02", "2026-10-05", "2026-10-06", "2026-10-07"}


class Frame:
    def __init__(self, rows):
        self.rows = rows

    def to_dict(self, mode):
        assert mode == "records"
        return self.rows


class MarketData:
    def __init__(self):
        dates = (CALENDAR_START + timedelta(days=n) for n in range((CALENDAR_END - CALENDAR_START).days + 1))
        self.calendar = [d.isoformat() for d in dates if d.weekday() < 5 and d.isoformat() not in HOLIDAYS]
        self.raw = [dict(date=d, open="10", high="11", low="9", close="10", volume="1000", amount="10000")
                    for d in self.calendar if START <= d <= END]
        self.adjusted = [dict(date=r["date"], close="20" if i < 25 else "22")
                         for i, r in enumerate(self.raw)]
        self.calls = []

    def stock_zh_a_hist_sina(self, **kwargs):
        assert kwargs["symbol"] == "sz000002"
        assert kwargs["period"] == "daily"
        assert kwargs["start_date"] == "20260824"
        assert kwargs["end_date"] == "20261130"
        self.calls.append(kwargs["adjust"])
        return Frame(self.adjusted if kwargs["adjust"] == "hfq" else self.raw)

    def calendar_trade_date_hist_sina(self):
        return Frame([{"trade_date": d} for d in self.calendar])


def test_collects_paired_recent_window_and_five_future_sessions():
    sdk = MarketData()
    result = AkshareForecastSource(sdk).collect(STOCK, START, END, THROUGH)
    assert result["state"] == "AVAILABLE"
    data = result["candidate"]
    assert data["provider"] == "akshare-sina"
    assert data["definition"] == "akshare-sina-backward-close-over-raw-v1"
    assert [r["raw"]["date"] for r in data["bars"]] == [r["date"] for r in sdk.raw][-60:]
    assert data["bars"][0]["raw"]["volumeShares"] == "1000"
    assert data["bars"][0]["raw"]["amountYuan"] == "10000"
    assert data["bars"][0]["backwardClose"] == "20"
    assert data["bars"][-1]["backwardClose"] == "22"
    assert data["targetDates"] == ["2026-12-01", "2026-12-02", "2026-12-03", "2026-12-04", "2026-12-07"]
    assert len(data["sourcePayloadHash"]) == 64
    assert sdk.calls == ["", "hfq"]


@pytest.mark.parametrize("bad_kind,error", [
    ("gap", "FORECAST_WINDOW_INCOMPLETE"),
    ("short", "FORECAST_WINDOW_INCOMPLETE"),
    ("pair", "SOURCE_INVALID"),
    ("vwap", "SOURCE_INVALID"),
    ("future", "FORECAST_CALENDAR_INVALID"),
    ("duplicate", "SOURCE_INVALID"),
    ("closed", "SOURCE_INVALID"),
])
def test_rejects_bad_evidence(bad_kind, error):
    sdk = MarketData()
    if bad_kind == "gap":
        sdk.raw.pop(-5)
        sdk.adjusted.pop(-5)
    if bad_kind == "short":
        sdk.raw = sdk.raw[-59:]
        sdk.adjusted = sdk.adjusted[-59:]
    if bad_kind == "pair":
        sdk.adjusted.pop(-5)
    if bad_kind == "vwap":
        sdk.raw[-1]["amount"] = "20000"
    if bad_kind == "future":
        sdk.calendar = [d for d in sdk.calendar if d < "2026-12-07"]
    if bad_kind == "duplicate":
        sdk.raw.append(sdk.raw[-1])
    if bad_kind == "closed":
        sdk.raw.append(dict(sdk.raw[-1], date="2026-11-29"))
    response = AkshareForecastSource(sdk).collect(STOCK, START, END, THROUGH)
    assert response == {"state": error, "candidate": None, "errorCode": error}


def test_empty_baostock_can_prepare_and_preserves_model_state():
    sdk = MarketData()
    src = AkshareForecastSource(sdk)
    empty = {"state": "LEGITIMATE_EMPTY", "errorCode": None, "candidate":
             {"provider": "baostock", "instrumentId": STOCK, "bars": [],
              "calendar": [{"date": d.isoformat(), "open": d.isoformat() in sdk.calendar}
                           for d in (date.fromisoformat(START) + timedelta(days=i)
                                     for i in range((date.fromisoformat(END) - date.fromisoformat(START)).days + 1))]}}
    result = prepare_watchlist_candidate(STOCK, START, END, THROUGH, empty, src,
                                         eligible={STOCK}, has_published_baostock=False, has_compatible_model=False)
    assert result["state"] == "MODEL_UNAVAILABLE"
    assert result["candidate"]["provider"] == "akshare-sina"
    assert sdk.calls == ["", "hfq"]
    result = prepare_watchlist_candidate(STOCK, START, END, THROUGH, empty, src,
                                         eligible={STOCK}, has_published_baostock=False, has_compatible_model=True)
    assert result["state"] == "CANDIDATE_READY"


def test_timeout_no_allowlist_and_existing_version_do_not_call_akshare():
    sdk = MarketData()
    src = AkshareForecastSource(sdk)
    for primary in ("SOURCE_TIMEOUT", "SOURCE_INVALID", "AVAILABLE"):
        result = prepare_watchlist_candidate(STOCK, START, END, THROUGH, {"state": primary}, src,
                                             eligible={STOCK}, has_published_baostock=False, has_compatible_model=True)
        assert result["state"] == "USE_EXISTING_PATH"
    for eligible, published in ((set(), False), ({STOCK}, True)):
        result = prepare_watchlist_candidate(STOCK, START, END, THROUGH, {"state": "LEGITIMATE_EMPTY"}, src,
                                             eligible=eligible, has_published_baostock=published, has_compatible_model=True)
        assert result["state"] == "USE_EXISTING_PATH"
    assert not sdk.calls


def test_pilot_worker_requires_opt_in(monkeypatch, capsys):
    import app.forecast.akshare_pilot as pilot

    sdk = MarketData()
    monkeypatch.setattr(pilot, "AkshareForecastSource", lambda: AkshareForecastSource(sdk))
    request = dict(operationId="daily-forecast-test", provider="akshare-forecast-pilot",
                   instrumentId=STOCK, start=START, end=END)
    def invoke():
        monkeypatch.setattr(sys, "stdin", io.StringIO(json.dumps(request)))
        worker.main()
        return json.loads(capsys.readouterr().out.split(":", 1)[1])

    monkeypatch.delenv("AKSHARE_FORECAST_PILOT_ENABLED", raising=False)
    assert invoke()["state"] == "SOURCE_INVALID"
    assert sdk.calls == []
    monkeypatch.setenv("AKSHARE_FORECAST_PILOT_ENABLED", "true")
    result = invoke()
    assert result["operationId"] == request["operationId"]
    assert result["state"] == "AVAILABLE"
    assert result["candidate"]["provider"] == "akshare-sina"


def test_empty_baostock_on_closed_window_or_wrong_instrument_is_not_eligible():
    sdk = MarketData()
    for candidate in (
        {"provider": "baostock", "instrumentId": "SH600030", "bars": [], "calendar": []},
        {"provider": "baostock", "instrumentId": STOCK, "bars": [],
         "calendar": [{"date": "2026-11-29", "open": False}]},
        {"provider": "baostock", "instrumentId": STOCK, "bars": [],
         "calendar": [{"date": END, "open": True}]},
    ):
        result = prepare_watchlist_candidate(STOCK, START, END, THROUGH,
            {"state": "LEGITIMATE_EMPTY", "errorCode": None, "candidate": candidate},
            AkshareForecastSource(sdk), eligible={STOCK}, has_published_baostock=False, has_compatible_model=True)
        assert result["state"] == "USE_EXISTING_PATH"
    assert not sdk.calls


class UpdatedMarketData(MarketData):
    def __init__(self, through):
        super().__init__()
        self.calendar.extend(["2026-12-11", "2026-12-14", "2026-12-15"])
        for day in self.calendar:
            if END < day <= through:
                self.raw.append(dict(self.raw[-1], date=day))
                self.adjusted.append(dict(date=day, close="25"))

    def stock_zh_a_hist_sina(self, **kwargs):
        rows = self.adjusted if kwargs["adjust"] == "hfq" else self.raw
        start = date.fromisoformat(kwargs["start_date"]).isoformat()
        end = date.fromisoformat(kwargs["end_date"]).isoformat()
        return Frame([row for row in rows if start <= row["date"] <= end])


def collect_windows(through, update=None):
    sdk = UpdatedMarketData(through)
    old = AkshareForecastSource(sdk).collect(STOCK, START, END, THROUGH)["candidate"]
    if update is not None:
        update(sdk)
    latest = AkshareForecastSource(sdk).collect(STOCK, START, through, "2026-12-15")["candidate"]
    assert old and latest
    return old, latest


@pytest.mark.parametrize("through,count", [("2026-12-02", 2), ("2026-12-07", 5)])
def test_akshare_verification_preserves_original_target_days(through, count):
    from decimal import Decimal
    from app.forecast.akshare_pilot import verify_same_source

    original, latest = collect_windows(through)
    evidence = verify_same_source(original, latest)
    assert evidence["originDate"] == END
    assert evidence["inputSourceHash"] == original["sourcePayloadHash"]
    assert evidence["actualSourceHash"] == latest["sourcePayloadHash"]
    assert [point["tradeDate"] for point in evidence["observations"]] == original["targetDates"][:count]
    assert all(Decimal(point["actualReturn"]) == Decimal("25") / 22 - 1 for point in evidence["observations"])
    assert evidence["pendingTargetDates"] == original["targetDates"][count:]


def test_akshare_verification_rejects_tampered_window_and_revised_origin():
    from app.forecast.akshare_pilot import verify_same_source

    original, latest = collect_windows("2026-12-02")
    latest["bars"][-1]["backwardClose"] = "26"
    with pytest.raises(ValueError, match="digest"):
        verify_same_source(original, latest)

    def revise(sdk):
        next(row for row in sdk.adjusted if row["date"] == END)["close"] = "23"

    original, latest = collect_windows("2026-12-02", revise)
    with pytest.raises(ValueError, match="origin"):
        verify_same_source(original, latest)



def test_akshare_verification_rejects_another_instrument():
    from app.forecast.akshare_pilot import verify_same_source

    sdk = UpdatedMarketData("2026-12-02")
    collector = AkshareForecastSource(sdk)
    original = collector.collect(STOCK, START, END, THROUGH)["candidate"]
    other = collector.collect("SH600030", START, "2026-12-02", "2026-12-15")["candidate"]
    assert other
    with pytest.raises(ValueError, match="instrument"):
        verify_same_source(original, other)



@pytest.mark.parametrize("change, error", [
    ({}, None),
    ({"provider": "baostock"}, "MODEL_INPUT_INCOMPATIBLE"),
    ({"sourceDefinition": "baostock-backward-close-over-raw-v1"}, "MODEL_INPUT_INCOMPATIBLE"),
    ({"checkpointHash": "0" * 64}, "MODEL_CHECKPOINT_HASH_MISMATCH"),
    ({"instruments": ["SZ000001"]}, "MODEL_INPUT_INCOMPATIBLE"),
    ({"instruments": ["SZ000002", "SZ000001"]}, "MODEL_INPUT_INCOMPATIBLE"),
    ({"status": "PUBLISHED"}, "MODEL_REQUEST_INVALID"),
    ({"badWindowHash": True}, "MODEL_INPUT_INVALID"),
])
def test_akshare_candidate_admission_binds_source_window_and_checkpoint(bundle, change, error):
    from app.inference.akshare_admission import admit_evaluation
    from app.inference.artifacts import InferenceError

    root, folder, model = bundle
    window = AkshareForecastSource(MarketData()).collect(STOCK, START, END, THROUGH)["candidate"]
    descriptor = dict(status="EVALUATION_ONLY", parentArtifactId=model["artifactId"],
                      parentManifestHash=manifest_hash(folder), checkpointHash=model["checkpointHash"],
                      provider=window["provider"], sourceDefinition=window["definition"], instruments=[STOCK])
    descriptor.update(change)
    if "badWindowHash" in change:
        descriptor.pop("badWindowHash")
        window["bars"][0]["backwardClose"] = "99"
    if error:
        with pytest.raises(InferenceError) as rejected:
            admit_evaluation(root, descriptor, window)
        assert rejected.value.code == error
        return
    record = admit_evaluation(root, descriptor, window)
    assert record["validationOnly"] and record["checkpointHash"] == model["checkpointHash"]
    assert record["inputSourceHash"] == window["sourcePayloadHash"]
    assert record["originDate"] == END
    assert record["targetDates"] == window["targetDates"]
    assert record["provider"] == "akshare-sina"
    assert record["instrumentId"] == STOCK
    assert record["admissionHash"] == admit_evaluation(root, descriptor, window)["admissionHash"]



def test_fixed_input_evaluation_reads_market_reference_and_runs_five_targets(bundle, monkeypatch):
    from uuid import uuid4
    from app.inference import akshare_fixed_input

    root, folder, model = bundle
    candidate = AkshareForecastSource(MarketData()).collect(STOCK, START, END, THROUGH)["candidate"]
    descriptor = dict(status="EVALUATION_ONLY", parentArtifactId=model["artifactId"],
                      parentManifestHash=manifest_hash(folder), checkpointHash=model["checkpointHash"],
                      provider=candidate["provider"], sourceDefinition=candidate["definition"], instruments=[STOCK])
    input_id, candidate_id = str(uuid4()), str(uuid4())
    digest = candidate["sourcePayloadHash"]
    response = dict(inputVersionId=input_id, candidate=dict(versionId=candidate_id, instrumentId=STOCK,
                    sourcePayloadHash=digest, window=candidate))
    requested = []
    def read(base, path, unavailable):
        requested.append((base,path))
        return response
    monkeypatch.setattr(akshare_fixed_input, "read_business", read)
    result = akshare_fixed_input.evaluate_fixed_input(root, "http://market", descriptor, STOCK, input_id, candidate_id, digest)
    assert requested == [("http://market", f"/internal/v1/market/akshare-forecast-candidates/inputs/{input_id}?instrumentId={STOCK}")]
    assert result["inputVersionId"] == input_id and result["validationOnly"]
    assert [p["targetDate"] for p in result["points"]] == candidate["targetDates"]
    assert all(p["ratio"] == "1.019999980927" for p in result["points"])

    response["inputVersionId"] = str(uuid4())
    with pytest.raises(akshare_fixed_input.InferenceError) as rejected:
        akshare_fixed_input.evaluate_fixed_input(root, "http://market", descriptor, STOCK, input_id, candidate_id, digest)
    assert rejected.value.code == "MODEL_INPUT_INCOMPATIBLE"
