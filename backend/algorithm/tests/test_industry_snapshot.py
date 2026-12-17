import unittest
from types import SimpleNamespace
from app.market.industry_snapshot import validate

class IndustryTests(unittest.TestCase):
    def test_timeout_on_boundary(self):
        q=SimpleNamespace(error_code="0",data=[1]*1000,per_page_count="1000")
        with self.assertRaises(ValueError):
            validate(q,[])
    def test_standard_and_date(self):
        q=SimpleNamespace(error_code="0",data=[1],per_page_count="1000")
        row=dict(code="sh.600000",industry="bank",industryClassification="A",updateDate="2026-12-14")
        self.assertEqual(validate(q,[row])[0],"SH600000\t2026-12-14\tbank\tA")
        with self.assertRaises(ValueError):
            validate(q,[row,dict(row,code="sz.000001",industryClassification="B")])
