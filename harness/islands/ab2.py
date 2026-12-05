#!/usr/bin/env python3
"""Paired within-run A/B of pzopt-gtab.out for one or two alternation groups (phase column = on1 + 2*on2).

ab2.py <run_dir> [--bit 1|2] [--route] [--sections a,b,c] [--all-sections]
Pairs every run of consecutive frames in one state with the neighbouring runs in the other state of the same group
(ABBA gives runs of 2 periods): diff_i = on_run_mean - mean(neighbour off runs). Prints mean +- SE over the on runs.
Also prints tail shares (wall > 9 / 16.7 ms, p99, p99.9) per state.
"""
import sys, re, os, statistics, math, argparse

ap = argparse.ArgumentParser()
ap.add_argument("run")
ap.add_argument("--bit", type=int, default=1)
ap.add_argument("--route", action="store_true", help="route window only (pzopt-bench.out)")
ap.add_argument("--sections", default="")
ap.add_argument("--all-sections", action="store_true")
ap.add_argument("--skip", type=float, default=0.0, help="seconds to skip at the start")
a = ap.parse_args()

names = []
rows = []
lo, hi = 0, 1 << 62
if a.route:
    kv = {}
    for l in open(os.path.join(a.run, "pzopt-bench.out")):
        if "=" in l:
            k, v = l.rstrip("\n").split("=", 1)
            kv[k] = v
    lo = int(kv.get("route_start_epoch_ms", 0))
    hi = int(kv.get("route_end_epoch_ms", 1 << 62))
for line in open(os.path.join(a.run, "pzopt-gtab.out")):
    if line.startswith("#"):
        m = re.search(r"ns per section: (.*?)\s+\(", line)
        if m:
            names = m.group(1).split()
        continue
    f = line.split()
    if len(f) < 6:
        continue
    e = int(f[0])
    if e < lo or e > hi:
        continue
    rows.append(f)
if not rows:
    print("no rows")
    sys.exit(1)
t0 = int(rows[0][0])
rows = [r for r in rows if int(r[0]) - t0 >= a.skip * 1000]

want = names if a.all_sections else [s for s in a.sections.split(",") if s]
cols = [("gt_cpu", 2), ("proc_cpu", 3), ("wall", 4)] + [(n, 6 + names.index(n)) for n in want if n in names]

def state(r):
    return (int(r[1]) >> (a.bit - 1)) & 1

# runs of consecutive frames in one state
runs = []
cur = None
for r in rows:
    s = state(r)
    if cur is None or cur[0] != s:
        cur = [s, []]
        runs.append(cur)
    cur[1].append(r)
runs = [x for x in runs if len(x[1]) >= 5]

print("%s  bit %d  frames %d  runs %d (on %d)" % (os.path.basename(a.run.rstrip("/")), a.bit, len(rows), len(runs), sum(1 for x in runs if x[0] == 1)))
for nm, c in cols:
    vals = {0: [], 1: []}
    for r in rows:
        vals[state(r)].append(int(r[c]) / 1e6)
    m1 = statistics.mean(vals[1]) if vals[1] else float("nan")
    m0 = statistics.mean(vals[0]) if vals[0] else float("nan")
    rm = [(x[0], statistics.mean(int(r[c]) / 1e6 for r in x[1])) for x in runs]
    d = []
    for i, (s, v) in enumerate(rm):
        if s != 1:
            continue
        nb = [rm[j][1] for j in (i - 1, i + 1) if 0 <= j < len(rm) and rm[j][0] == 0]
        if nb:
            d.append((v - statistics.mean(nb)) * 1000)
    if len(d) >= 3:
        se = statistics.stdev(d) / math.sqrt(len(d))
        print("  %-14s on %8.4f  off %8.4f  ms   on-off %+8.1f us   paired %+8.1f us +- %5.1f (n %d)" % (nm, m1, m0, (m1 - m0) * 1000, statistics.mean(d), se, len(d)))
    else:
        print("  %-14s on %8.4f  off %8.4f  ms   on-off %+8.1f us" % (nm, m1, m0, (m1 - m0) * 1000))

for s in (1, 0):
    w = sorted(int(r[4]) / 1e6 for r in rows if state(r) == s)
    if not w:
        continue
    n = len(w)
    print("  state %d: frames %d mean %.3f ms  p99 %.2f  p99.9 %.2f  max %.2f  >9 ms %.2f %%  >16.7 ms %.3f %%" % (
        s, n, statistics.mean(w), w[int(n * 0.99)], w[min(n - 1, int(n * 0.999))], w[-1],
        100.0 * sum(1 for x in w if x > 9) / n, 100.0 * sum(1 for x in w if x > 16.7) / n))
