"""Render the three bench/trace.sh CSVs on one shared budget axis."""
import csv
from pathlib import Path

root = Path(__file__).resolve().parent
policies = [("lru", "Sampled LRU", "#1267af"), ("s3fifo", "S3-FIFO", "#ad4500"),
            ("learned", "Learned", "#007855")]
budgets = [32 << i for i in range(7)]
svg = ['<svg xmlns="http://www.w3.org/2000/svg" width="820" height="440" viewBox="0 0 820 440">',
       '<rect width="820" height="440" fill="white"/>',
       '<g font-family="sans-serif" font-size="15" fill="#233044">',
       '<text x="40" y="32" font-size="21" font-weight="bold">Median hit rate · Twitter cluster001</text>',
       '<text x="40" y="417">Dataset budget (KiB) · five cold starts per point · read-only replay</text>']
for pct in range(20, 101, 20):
    y = 440 - pct * 3.5
    svg.append(f'<path d="M80 {y}h690" stroke="#d7e0eb"/>')
    svg.append(f'<text x="67" y="{y + 5}" text-anchor="end">{pct}%</text>')
for i, budget in enumerate(budgets):
    svg.append(f'<text x="{95 + 110*i}" y="391" text-anchor="middle">{budget}</text>')
for j, (file, label, color) in enumerate(policies):
    with (root / "results" / (file + ".csv")).open() as stream:
        rows = list(csv.DictReader(stream))
    if [int(r["KiB"]) for r in rows] != budgets or any(int(r["reads"]) != 98979 for r in rows):
        raise ValueError("unexpected sample or budgets")
    points = [(95 + 110*i, 440 - 350 * int(r["medianHits"]) / 98979) for i, r in enumerate(rows)]
    coords = " ".join(f"{x},{y:.2f}" for x, y in points)
    svg.append(f'<text x="{95 + j*210}" y="62" fill="{color}" font-weight="bold">{label}</text>')
    dash = ["none", "9 4", "3 4"][j]
    svg.append(f'<polyline points="{coords}" fill="none" stroke="{color}" stroke-width="3" stroke-dasharray="{dash}"/>')
    for x, y in points:
        svg.append(f'<circle cx="{x}" cy="{y:.2f}" r="{6-j}" fill="{color}"/>')
svg.append('</g></svg>')
(root / "../docs/img/eviction.svg").write_text("\n".join(svg) + "\n")
