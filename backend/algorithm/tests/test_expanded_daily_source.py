import pytest

from app.market.expanded_daily_source import ExpandedDailyProvider
from test_akshare_source import Frame


class Sina:
    def __init__(self):
        self.calls = []
        self.rows = [
            dict(date="2026-11-26", open=40, high=45, low=39, close=42),
            dict(date="2026-11-27", open=42, high=46, low=41, close=43),
            dict(date="2026-11-30", open=44, high=45, low=41, close=42),
        ]

    def stock_hk_hist_sina(self, symbol, adjust):
        self.calls.append(("HK", symbol, adjust))
        return Frame(self.rows)

    def fund_etf_hist_sina(self, symbol):
        self.calls.append(("ETF", symbol))
        return Frame(self.rows)

    def index_zh_daily_sina(self, symbol):
        self.calls.append(("INDEX", symbol))
        return Frame(self.rows)


@pytest.mark.parametrize("instrument,call", [
    ("HK00700", ("HK", "00700", "")),
    ("HK09988", ("HK", "09988", "")),
    ("SHE510300", ("ETF", "sh510300")),
    ("SZE159919", ("ETF", "sz159919")),
    ("SHI000300", ("INDEX", "sh000300")),
])
def test_sina_raw_window(instrument, call):
    sdk = Sina()
    result = ExpandedDailyProvider(sdk).collect(instrument, "2026-11-26", "2026-11-28")
    assert sdk.calls == [call]
    candidate = result["candidate"]
    assert result["state"] == "AVAILABLE"
    assert [row["date"] for row in candidate["bars"]] == ["2026-11-26", "2026-11-27"]
    assert candidate["calendar"] == []
    assert candidate["bars"][0]["amountYuan"] is None


def test_hong_kong_normalizes_nearby_three_decimal_values_only():
    sdk = Sina()
    sdk.rows[0].update(low="39.000", close="38.99999")
    result = ExpandedDailyProvider(sdk).collect("HK00700", "2026-11-26", "2026-11-28")
    assert result["candidate"]["bars"][0]["close"] == "39"
    sdk.rows[0]["close"] = "38.9998"
    assert ExpandedDailyProvider(sdk).collect("HK00700", "2026-11-26", "2026-11-28")["state"] == "SOURCE_INVALID"


def test_rejects_duplicate_bad_price_and_out_of_scope():
    sdk = Sina()
    provider = ExpandedDailyProvider(sdk)
    assert provider.collect("SH600030", "2026-11-26", "2026-11-28")["state"] == "SOURCE_INVALID"
    assert not sdk.calls
    sdk.rows[1]["date"] = sdk.rows[0]["date"]
    assert provider.collect("HK00700", "2026-11-26", "2026-11-28")["state"] == "SOURCE_INVALID"
    sdk.rows[1]["date"] = "2026-11-27"
    sdk.rows[1]["high"] = 1
    assert provider.collect("HK00700", "2026-11-26", "2026-11-28")["state"] == "SOURCE_INVALID"
