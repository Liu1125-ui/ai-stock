import unittest
from datetime import datetime, timedelta
from unittest.mock import Mock
from scripts.futu_hk_daily import cutoff, collect, HK


class DailyTest(unittest.TestCase):
    def test_cutoff(self):
        for time in ("2026-12-13T22:00", "2026-12-14T20:59"):
            self.assertEqual(str(cutoff(datetime.fromisoformat(time).replace(tzinfo=HK))), "2026-12-11")

    def test_raw_and_rejections(self):
        ctx, sdk = Mock(), Mock()
        sdk.RET_OK = 0
        day = datetime(2026,12,11).date()
        frame = Mock()
        rows = [dict(code="HK.00700", time_key=str(day-timedelta(days=i)), open=20, high=22, low=19, close=21)
                for i in reversed(range(396)) if (day-timedelta(days=i)).weekday()<5]
        frame.to_dict.return_value = rows
        ctx.request_history_kline.return_value = (0, frame, None)
        self.assertEqual(collect(ctx,sdk,"HK00700",day)["bars"][-1]["date"], "2026-12-11")
        self.assertEqual(ctx.request_history_kline.call_args.kwargs["autype"], sdk.AuType.NONE)
        with self.assertRaises(ValueError):
            collect(ctx,sdk,"HK09988",day)
        ctx.request_history_kline.return_value = (0,frame,"more")
        with self.assertRaises(RuntimeError):
            collect(ctx,sdk,"HK00700",day)
