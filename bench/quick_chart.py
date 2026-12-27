#!/usr/bin/env python3
"""Draws bench/quick.sh's CSV as an SVG bar chart: median ops/s per target, SET and GET, pipeline 1 and 16.
Standard library only.

    python3 bench/quick_chart.py quick.csv docs/img/throughput.svg "v1 (39f0113)=gratis:39f0113" "Gratis v2=gratis:<sha>" "Redis 8=redis"
"""
import csv
import html
import statistics
import sys

TEXT, GRID = "#6e7781", "#8c959f"
COLOURS = ["#9aa4ad", "#4f7cba", "#e0823d"]
FONT = 'font-family="-apple-system, Segoe UI, Helvetica, Arial, sans-serif"'


def text(x, y, s, size=12, anchor="start", weight="normal"):
    return f'<text x="{x:.1f}" y="{y:.1f}" {FONT} font-size="{size}" text-anchor="{anchor}" font-weight="{weight}" fill="{TEXT}">{html.escape(s)}</text>'


def main(path, out, labels, expected=None):
    runs = {}
    seen = set()
    with open(path, newline="") as f:
        for r in csv.DictReader(f):
            key = (r["target"], r["pipeline"], r["test"], int(r["run"]))
            if key[-1] < 1 or key in seen:
                raise ValueError(f"invalid or duplicate sample {key}")
            seen.add(key)
            runs.setdefault((r["target"], r["pipeline"], r["test"]), []).append(float(r["rps"]))
    targets = [l.split("=", 1) for l in labels]
    groups = [("1", "SET"), ("1", "GET"), ("16", "SET"), ("16", "GET")]
    count = max((key[-1] for key in seen), default=0)
    if expected is not None and count != expected:
        raise ValueError(f"expected {expected} runs, found {count}")
    for _, target in targets:
        for pipeline, test in groups:
            cell = target, pipeline, test
            if not count or len(runs.get(cell, [])) != count:
                raise ValueError(f"incomplete runs for {cell}")
    top = max(statistics.median(v) for v in runs.values())
    left, bottom, height_px, group_w, bar_w = 70, 300, 230, 160, 40
    svg = ['<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 760 360" width="760" height="360">',
           text(10, 22, f"Throughput: median of {count} runs, 50 connections, 100-byte values (ops/s)", 15, weight="600")]
    for k in range(0, int(top) + 1, 500_000):
        y = bottom - height_px * k / top
        svg.append(f'<line x1="{left}" y1="{y:.1f}" x2="740" y2="{y:.1f}" stroke="{GRID}" stroke-opacity="0.35"/>')
        svg.append(text(left - 8, y + 4, f"{k / 1e6:g}M" if k else "0", 11, "end"))
    for g, (pipeline, test) in enumerate(groups):
        x0 = left + 20 + g * (group_w + 15)
        for i, (label, target) in enumerate(targets):
            v = statistics.median(runs[(target, pipeline, test)])
            h = height_px * v / top
            x = x0 + i * (bar_w + 6)
            svg.append(f'<rect x="{x}" y="{bottom - h:.1f}" width="{bar_w}" height="{max(h, 1):.1f}" fill="{COLOURS[i]}" rx="2"/>')
            shown = f"{v / 1e6:.2f}M" if v >= 1e6 else f"{v / 1e3:.0f}k"
            svg.append(text(x + bar_w / 2, bottom - h - 5, shown, 10, "middle"))
        svg.append(text(x0 + (len(targets) * (bar_w + 6)) / 2, bottom + 18, f"{test}, pipeline {pipeline}", 12, "middle"))
    for i, (label, _) in enumerate(targets):
        x = left + 20 + i * 190
        svg.append(f'<rect x="{x}" y="{bottom + 34}" width="12" height="12" fill="{COLOURS[i]}" rx="2"/>')
        svg.append(text(x + 18, bottom + 44, label, 11))
    svg.append("</svg>")
    with open(out, "w") as f:
        f.write("\n".join(svg) + "\n")


if __name__ == "__main__":
    import argparse

    parser = argparse.ArgumentParser()
    parser.add_argument("path")
    parser.add_argument("out")
    parser.add_argument("labels", nargs="+")
    parser.add_argument("--runs", type=int, dest="expected")
    main(**vars(parser.parse_args()))
