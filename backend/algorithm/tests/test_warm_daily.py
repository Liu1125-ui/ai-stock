"""Short Baostock increments reuse one serial session. Failures retire it.
Long history and non-Baostock requests keep the one-shot worker.
"""
import unittest
from types import SimpleNamespace
from unittest.mock import Mock
from app.market.warm_daily import Session, eligible, WarmWorker


class WarmTests(unittest.TestCase):
    def test_scope(self):
        req = SimpleNamespace(start="2026-12-16", end="2026-12-18", provider="baostock")
        self.assertTrue(eligible(req))
        req.provider = "other"
        self.assertFalse(eligible(req))
        req.provider = "baostock"
        req.start = "2025-01-01"
        self.assertFalse(eligible(req))
        req.start = "bad"
        self.assertFalse(eligible(req))

    def test_login_reuse(self):
        sdk = Mock()
        sdk.login.return_value.error_code = "0"
        session = Session(sdk)
        session.login()
        session.logout()
        session.login()
        sdk.login.assert_called_once()
        sdk.logout.assert_not_called()
        session.close()
        sdk.logout.assert_called_once()

    def test_failed_login_not_cached(self):
        sdk = Mock()
        sdk.login.return_value.error_code = "10001011"
        session = Session(sdk)
        session.login()
        session.login()
        self.assertEqual(sdk.login.call_count, 2)

    def test_deadline_and_mismatch_retire_worker(self):
        for timeout in (True, False):
            w = WarmWorker()
            p = w.process = Mock()
            conn = w.conn = Mock()
            conn.poll.return_value = not timeout
            conn.recv.return_value = dict(operationId="old", state="AVAILABLE")
            result = w.collect(dict(operationId="new"))
            self.assertEqual(result["state"], "SOURCE_TIMEOUT" if timeout else "SOURCE_UNAVAILABLE")
            self.assertIsNone(w.process)
            p.kill.assert_called_once()
            conn.close.assert_called_once()

    def test_recycle_preserves_last_valid_response(self):
        from app.market.warm_daily import MAX_REQUESTS
        w = WarmWorker()
        w.process = Mock()
        conn = w.conn = Mock()
        w.count = MAX_REQUESTS - 1
        result = dict(operationId="last", state="AVAILABLE")
        conn.recv.return_value = result
        self.assertEqual(w.collect(dict(operationId="last")), result)
        self.assertIsNone(w.process)
        self.assertEqual(w.count, 0)

    def test_source_error_retained_and_connection_discarded(self):
        w = WarmWorker()
        w.process = Mock()
        conn = w.conn = Mock()
        result = dict(operationId="bad", state="SOURCE_INVALID")
        conn.recv.return_value = result
        self.assertEqual(w.collect(dict(operationId="bad")), result)
        self.assertIsNone(w.process)

    def test_disconnected_child_never_returns_empty_market_data(self):
        w = WarmWorker()
        w.process = Mock()
        w.conn = Mock()
        w.conn.recv.side_effect = EOFError()
        result = w.collect(dict(operationId="broken"))
        self.assertEqual(result["state"], "SOURCE_UNAVAILABLE")
        self.assertIsNone(result["candidate"])
        self.assertIsNone(w.process)

    def test_calendar_cursor_is_fresh_and_date_scoped(self):
        from app.market.warm_daily import Calendar
        sdk = Mock()
        sdk.query_trade_dates.side_effect = [Calendar([("2026-12-18", "1")]), Calendar([])]
        session = Session(sdk)
        for _ in range(2):
            c = session.query_trade_dates(start_date="2026-12-18", end_date="2026-12-18")
            self.assertTrue(c.next())
            self.assertEqual(c.get_row_data(), ("2026-12-18", "1"))
            self.assertFalse(c.next())
        self.assertFalse(session.query_trade_dates(start_date="2026-12-19", end_date="2026-12-19").next())
        self.assertEqual(sdk.query_trade_dates.call_count, 2)
