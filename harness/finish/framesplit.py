#!/usr/bin/env python3
"""framesplit.py <run>: GPU us per frame of the top-level sections (world + the end of the frame) beside the frame's own GPU time (route only)."""
import collections
import csv
import os
import sys

run = sys.argv[1]
c, n = collections.Counter(), collections.Counter()
rows = [l.split() for l in open(os.path.join(run, "pzopt-gpusections.out")) if l[0] != "#"]
rows = rows[len(rows) // 3:len(rows) * 95 // 100]
for r in rows:
    c[r[1]] += int(r[2])
    n[r[1]] += 1
f = n["world"]
tot = 0
for k in sys.argv[2:] or ["world", "clear.screen", "clear.world", "screen", "cursor", "ui.occupancy", "ui.draw", "ui.quad"]:
    if n[k]:
        tot += c[k] / f / 1000
        print("%-14s %8.1f us/frame  %.2f a frame" % (k, c[k] / f / 1000, n[k] / f))
g, t = [], []
for r in csv.reader(open(os.path.join(run, "pzopt-overlay.out"))):
    try:
        t.append(float(r[1]))
        g.append(float(r[2]))
    except (ValueError, IndexError):
        pass
a, b = len(g) // 3, len(g) * 95 // 100
gm, tm = sum(g[a:b]) / (b - a) * 1000, sum(t[a:b]) / (b - a) * 1000
print("sum %.1f  frame's GPU time %.1f  (not covered %.1f)  frame time %.1f us = %.1f fps, %d frames" % (tot, gm, gm - tot, tm, 1e6 / tm, b - a))
