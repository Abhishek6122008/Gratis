"""Validate trace summaries and print hit rates and replay costs for every budget."""
import csv
from pathlib import Path

POLICIES = ("lru", "s3fifo", "learned")
BUDGETS = [32 << i for i in range(7)]


def read(path):
    with path.open() as stream:
        rows = [{k: int(v) for k, v in row.items()} for row in csv.DictReader(stream)]
    if [r["KiB"] for r in rows] != BUDGETS:
        raise ValueError(f"{path}: expected seven ordered budgets")
    for r in rows:
        if not (r["reads"] == 98979 and
                0 <= r["minHits"] <= r["medianHits"] <= r["maxHits"] <= r["reads"] and
                0 < r["minRate"] <= r["medianReadsPerSec"] <= r["maxRate"]):
            raise ValueError(f"{path}: inconsistent summary at {r['KiB']} KiB")
    return rows


def interval(mid, low, high, scale):
    return f"{mid/scale:.2f} ({low/scale:.2f}–{high/scale:.2f})"


if __name__ == "__main__":
    root = Path(__file__).resolve().parent / "results"
    data = [read(root / f"{p}.csv") for p in POLICIES]
    for metric in ("Hit rate (%)", "Million reads/s"):
        print(f"\n### {metric}\n\n| KiB | Sampled LRU | S3-FIFO | Learned |\n|---:|---:|---:|---:|")
        for budget, rows in zip(BUDGETS, zip(*data)):
            cells = []
            for r in rows:
                if metric == "Hit rate (%)":
                    cells.append(interval(r["medianHits"], r["minHits"], r["maxHits"], r["reads"]/100))
                else:
                    cells.append(interval(r["medianReadsPerSec"], r["minRate"], r["maxRate"], 1e6))
            print("|", budget, "|", " | ".join(cells), "|")
