import tempfile
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

import quick_chart


class ChartTest(unittest.TestCase):
    def test_escapes_label_text(self):
        with tempfile.TemporaryDirectory() as tmp:
            data = Path(tmp, "quick.csv")
            chart = Path(tmp, "chart.svg")
            rows = [f"a,{pipeline},1,{command},12345\n" for pipeline in (1, 16) for command in ("SET", "GET")]
            data.write_text("target,pipeline,run,test,rps\n" + "".join(rows))

            quick_chart.main(data, chart, ["A & <B>=a"])

            ET.parse(chart)
            self.assertIn("A &amp; &lt;B&gt;", chart.read_text())

    def test_run_count_and_incomplete_samples(self):
        with tempfile.TemporaryDirectory() as tmp:
            data = Path(tmp, "quick.csv")
            chart = Path(tmp, "chart.svg")
            rows = [f"a,{p},{i},{cmd},12345\n" for p in (1, 16)
                    for cmd in ("SET", "GET") for i in range(1, 6)]
            for samples in (rows, rows[:-1], rows[:-1] + rows[:1]):
                data.write_text("target,pipeline,run,test,rps\n" + "".join(samples))
                if samples == rows:
                    quick_chart.main(data, chart, ["A=a"])
                    self.assertIn("median of 5 runs", chart.read_text())
                    with self.assertRaises(ValueError):
                        quick_chart.main(data, chart, ["A=a"], expected=6)
                else:
                    with self.assertRaises(ValueError):
                        quick_chart.main(data, chart, ["A=a"])
