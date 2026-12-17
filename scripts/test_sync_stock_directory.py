"""Regression tests for the metadata-only stock directory sync."""

from datetime import datetime, timezone
import unittest

from sync_stock_directory import directory_rows, import_sql


class StockDirectoryTest(unittest.TestCase):
    def test_filters_non_a_shares_and_inactive_securities(self):
        rows = [
            ("sh.600519", "贵州茅台", "2001-08-27", "", "1", "1"),
            ("sh.688981", "中芯国际", "2020-07-16", "", "1", "1"),
            ("sz.300750", "宁德时代", "2018-06-11", "", "1", "1"),
            ("sh.900901", "沪市B股", "1992-02-21", "", "1", "1"),
            ("sz.200011", "深市B股", "1992-02-28", "", "1", "1"),
            ("sz.000001", "平安银行", "1991-04-03", "", "1", "0"),
            ("sh.000001", "上证指数", "1991-07-15", "", "2", "1"),
            ("sz.159915", "基金", "2011-12-09", "", "5", "1"),
        ]
        instruments = directory_rows(rows)
        self.assertEqual(list(instruments), ["SH600519", "SH688981", "SZ300750"])
        self.assertEqual(instruments["SH600519"], ("贵州茅台", "2001-08-27"))

    def test_rejects_empty_and_conflicting_source(self):
        with self.assertRaises(ValueError):
            directory_rows([])
        with self.assertRaises(ValueError):
            directory_rows([("sh.600519", "a", "2001-08-27", "", "1", "1"), ("sh.600519", "b", "2001-08-27", "", "1", "1")])

    def test_rejects_malformed_or_non_active_listing_dates(self):
        with self.assertRaises(ValueError):
            directory_rows([("sh.600519", "贵州茅台", "not-a-date", "", "1", "1")])
        with self.assertRaises(ValueError):
            directory_rows([("sh.600519", "贵州茅台", "2001-08-27", "2026-12-16", "1", "1")])

    def test_sql_changes_only_metadata_and_encodes_names(self):
        sql = import_sql({"SH600519": ("茅台'股份", "2001-08-27")}, datetime(2026, 11, 19, tzinfo=timezone.utc))
        self.assertIn("START TRANSACTION;", sql)
        self.assertIn("INSERT INTO instrument", sql)
        self.assertIn("ON DUPLICATE KEY UPDATE display_name=VALUES(display_name)", sql)
        self.assertIn("0x" + "茅台'股份".encode().hex(), sql)
        self.assertIn("'SH','STOCK','2001-08-27',NULL", sql)
        self.assertIn("metadata_refreshed_at", sql)
        self.assertNotIn("茅台'股份", sql)
        self.assertNotIn("market_data_version", sql)
        self.assertTrue(sql.endswith("COMMIT;\n"))


if __name__ == "__main__":
    unittest.main()
