#!/usr/bin/env python3
"""Which sections sit in the slow frames of pzopt-gtab.out (per-frame rows).

tails.py <run_dir> [--route] [--thr 9,16.7] [--top 12]
For all frames and for the frames whose wall time is over each threshold: mean ms of every section, and for the islands
columns how many slow frames carried a recalc phase / a chunk removal, and how much of their excess over the median frame
those explain.
"""
import sys, re, os, statistics, argparse

ap = argparse.ArgumentParser()
ap.add_argument("run")
ap.add_argument("--route", action="store_true")
ap.add_argument("--thr", default="9,16.7")
ap.add_argument("--top", type=int, default=14)
a = ap.parse_args()

lo, hi = 0, 1 << 62
if a.route:
    kv = {}
    for l in open(os.path.join(a.run, "pzopt-bench.out")):
        if "=" in l:
            k, v = l.rstrip("\n").split("=", 1)
            kv[k] = v
    lo = int(kv.get("route_start_epoch_ms", 0))
    hi = int(kv.get("route_end_epoch_ms", 1 << 62))
names = []
rows = []
for line in open(os.path.join(a.run, "pzopt-gtab.out")):
    if line.startswith("#"):
        m = re.search(r"ns per section: (.*?)\s+\(", line)
        if m:
            names = m.group(1).split()
        continue
    f = line.split()
    if len(f) < 6 or not (lo <= int(f[0]) <= hi):
        continue
    rows.append([int(x) for x in f])
idx = {n: 6 + i for i, n in enumerate(names)}
wall = [r[4] / 1e6 for r in rows]
med = statistics.median(wall)
print("%s: %d frames, median %.3f ms, mean %.3f ms" % (os.path.basename(a.run.rstrip("/")), len(rows), med, statistics.mean(wall)))

def mean_sec(rs, n):
    return statistics.mean(r[idx[n]] for r in rs) / 1e6 if rs else 0.0

secs = [n for n in names if n in idx]
base = {n: mean_sec(rows, n) for n in secs}
for t in [float(x) for x in a.thr.split(",")]:
    slow = [r for r in rows if r[4] / 1e6 > t]
    if not slow:
        print("  > %.1f ms: none" % t)
        continue
    print("  > %.1f ms: %d frames (%.2f %%), mean %.2f ms; gt cpu %.2f vs %.2f all" % (t, len(slow), 100.0 * len(slow) / len(rows),
          statistics.mean(r[4] for r in slow) / 1e6, statistics.mean(r[2] for r in slow) / 1e6, statistics.mean(r[2] for r in rows) / 1e6))
    ex = sorted(((mean_sec(slow, n) - base[n], n) for n in secs), reverse=True)[:a.top]
    print("    sections over their all-frame mean (ms): " + ", ".join("%s %+.2f" % (n, d) for d, n in ex))
    for n, cnt in (("islRecalc", "islHandoffs"), ("islUnload", "islUnloads")):
        if n in idx:
            w = [r for r in slow if r[idx[n]] > 0]
            if w:
                print("    %s: %d of the slow frames, %.2f ms mean there (max %.2f), all-frame mean %.4f ms" % (
                    n, len(w), mean_sec(w, n), max(r[idx[n]] for r in w) / 1e6, base[n]))
            else:
                print("    %s: in none of the slow frames (all-frame mean %.4f ms)" % (n, base[n]))
for n in ("islRecalc", "islUnload", "chunkPos", "vzmUpdate", "chunkMapUpdate"):
    if n in idx:
        v = sorted(r[idx[n]] / 1e6 for r in rows)
        nz = [x for x in v if x > 0]
        print("  %-14s mean %.4f ms/frame; nonzero in %d frames (mean %.3f, p99 of those %.3f, max %.3f)" % (
            n, statistics.mean(v), len(nz), statistics.mean(nz) if nz else 0, nz[int(len(nz) * 0.99)] if nz else 0, v[-1]))
