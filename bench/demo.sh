#!/usr/bin/env bash
# Prepare off camera, then show one pipeline depth at a time.
set -euo pipefail
cd "$(dirname "$0")/.."
out=${OUT:-bench/results/demo}
case ${1:-} in
  prepare)
    mkdir -p "$out"
    old=$(bench/build-image.sh 39f0113)
    current=$(bench/build-image.sh HEAD)
    RUNS=5 bench/quick.sh "$old" "$current" redis >"$out/quick.csv.tmp"
    python3 bench/quick_chart.py --runs 5 "$out/quick.csv.tmp" "$out/throughput.svg" \
      "v1 ($old)=$old" "v2 ($current)=$current" "Redis 8=redis"
    mv "$out/quick.csv.tmp" "$out/quick.csv"
    ;;
  1|16)
    python3 - "$out/quick.csv" "$1" <<'PY'
import csv
import statistics
import sys

groups = {}
with open(sys.argv[1]) as f:
    for row in csv.DictReader(f):
        if row["pipeline"] == sys.argv[2]:
            groups.setdefault((row["target"], row["test"]), []).append(float(row["rps"]))
if len(groups) != 6 or any(len(v) != 5 for v in groups.values()):
    sys.exit("Expected three engines × two commands × five runs")
print("Pipeline", sys.argv[2], "  |  median ops/s (min–max)")
for (target, test), values in groups.items():
    print(f"{target:16} {test} {statistics.median(values):10,.0f} ({min(values):,.0f}–{max(values):,.0f})")
PY
    ;;
  *) echo "usage: $0 prepare|1|16" >&2; exit 2 ;;
esac
