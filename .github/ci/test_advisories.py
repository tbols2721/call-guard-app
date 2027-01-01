import importlib.util
import unittest
from pathlib import Path

spec = importlib.util.spec_from_file_location("advisories", Path(__file__).with_name("check-advisories.py"))
mod = importlib.util.module_from_spec(spec)
spec.loader.exec_module(mod)
GOOD = ["org.example:widget@1.2.3"]
ROW = {"ghsa_id": "GHSA-test-test-test", "withdrawn_at": None, "severity": "high"}


class Decisions(unittest.TestCase):
    def test_clean(self):
        self.assertEqual(mod.evaluate(GOOD, lambda c, k: [[]]), [])

    def test_exact_coordinates_and_pages(self):
        calls = []
        def fetch(cs, kind):
            calls.append((cs, kind))
            return [[], [ROW]] if kind == "reviewed" else [[]]
        self.assertEqual(mod.evaluate(GOOD, fetch), [ROW["ghsa_id"]])
        self.assertEqual(calls, [(GOOD, "reviewed"), (GOOD, "malware")])

    def test_withdrawn_and_below_threshold(self):
        self.assertEqual(mod.evaluate(GOOD, lambda c, k: [[dict(ROW, withdrawn_at="yesterday")]]
                                     if k == "malware" else [[dict(ROW, severity="low")]]), [])

    def test_malware_blocks_regardless_of_severity(self):
        self.assertTrue(mod.evaluate(GOOD, lambda c, k: [[dict(ROW, severity="low")]] if k == "malware" else [[]]))

    def test_incomplete_inventory_or_query_fails(self):
        for bad in ([], [None], ["not-a-coordinate"], ["g:a@1,other"]):
            with self.assertRaises(ValueError):
                mod.evaluate(bad)
        for bad in (None, {}, [], [None], [[dict(ROW, severity="unexpected")]]):
            with self.assertRaises(ValueError):
                mod.evaluate(GOOD, lambda c, k: bad)
