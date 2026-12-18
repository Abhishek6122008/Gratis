import io
import unittest
from unittest.mock import Mock

from eviction_report import BUDGETS, read


class ReplayTest(unittest.TestCase):
    def sample(self, budgets=BUDGETS, hits=10, rate=100):
        path = Mock()
        path.open.return_value = io.StringIO(
            "KiB,reads,medianHits,minHits,maxHits,medianReadsPerSec,minRate,maxRate\n" +
            "".join(f"{k},98979,{hits},9,11,{rate},90,110\n" for k in budgets))
        return read(path)

    def test_complete(self):
        self.assertEqual(len(self.sample()), 7)

    def test_invalid(self):
        for change in (dict(budgets=BUDGETS[:-1]), dict(hits=12), dict(rate=80)):
            with self.subTest(change=change), self.assertRaises(ValueError):
                self.sample(**change)
