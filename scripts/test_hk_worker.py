import unittest
from unittest.mock import patch, Mock
import hk_worker as w

class Recovery(unittest.TestCase):
    def test_batch(self):
        ids=["HK%05d"%i for i in range(10)]
        self.assertEqual(ids[:6],w.select_batch(ids,{},900))
        self.assertEqual(ids[6:],w.select_batch(ids,dict.fromkeys(ids[:6],850),900))
        self.assertEqual(["HK01810"],w.select_batch(["HK01810"],{"HK01810":600},900))
    @patch("hk_worker.publish")
    @patch("hk_worker.collect")
    @patch("hk_worker.connect")
    @patch("hk_worker.plan")
    def test_recovery(self, plan, connect, collect, publish):
        plan.side_effect=[(None,["HK00700","HK09988"])]*2+[(None,["HK00700"]),(None,[])]
        connect.side_effect=[ConnectionError(),Mock(),Mock()]
        collect.side_effect=[TimeoutError(),{"id":"HK09988"},{"id":"HK00700"}]
        with self.assertRaises(ConnectionError):
            w.once("test")
        self.assertEqual(0,publish.call_count)
        self.assertEqual(1,w.once("test"))
        self.assertEqual(0,w.once("test"))
        self.assertEqual(0,w.once("test"))
        self.assertEqual(3,connect.call_count)
        self.assertEqual(["HK09988","HK00700"],[c.args[0]["id"] for c in publish.call_args_list])