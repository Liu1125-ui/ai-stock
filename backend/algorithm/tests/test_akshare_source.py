from app.market.akshare_source import AkshareProvider


class Frame:
    def __init__(self, rows):
        self.rows = rows

    def to_dict(self, orient):
        assert orient == "records"
        return self.rows


class SDK:
    def __init__(self):
        self.rows = [dict(date="2026-11-27", open="42.50", high="43.00", low="42.00",
                          close="42.58", volume="100", amount="4258")]

    def calendar_trade_date_hist_sina(self):
        return Frame([{"trade_date": day} for day in ("2026-11-26", "2026-11-27", "2026-11-30")])

    def stock_zh_a_hist_sina(self, **arguments):
        assert arguments == dict(symbol="sh600036", period="daily", start_date="20261127",
                                 end_date="20261129", adjust="")
        return Frame(self.rows)


def test_akshare_keeps_raw_units_and_calendar_without_mislabeling():
    result = AkshareProvider(SDK()).collect("SH600036", "2026-11-27", "2026-11-29")
    assert result["state"] == "AVAILABLE"
    candidate = result["candidate"]
    assert candidate["provider"] == "akshare"
    assert candidate["priceBasis"] == "RAW"
    assert candidate["bars"][0]["volumeShares"] == "100"
    assert candidate["bars"][0]["close"] == "42.58"
    assert [day["open"] for day in candidate["calendar"]] == [True, False, False]


def test_akshare_rejects_missing_or_invalid_daily_evidence():
    for rows in ([], [dict(SDK().rows[0], high="1")], SDK().rows * 2):
        sdk = SDK()
        sdk.rows = rows
        result = AkshareProvider(sdk).collect("SH600036", "2026-11-27", "2026-11-29")
        assert result["state"] == "SOURCE_INVALID"
        assert result["candidate"] is None
