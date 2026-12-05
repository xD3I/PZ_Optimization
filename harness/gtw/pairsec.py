#!/usr/bin/env python3
"""Paired on-off per column from pzopt-gtab.out: route window, group 1 or 2, segment vs neighbours (frame means), 95% CI."""
import sys, os, statistics
def rw(run):
    kv = {}
    for l in open(os.path.join(run, "pzopt-bench.out")):
        if "=" in l:
            k, v = l.rstrip("\n").split("=", 1); kv[k] = v
    return int(kv["route_start_epoch_ms"]), int(kv["route_end_epoch_ms"])
run = sys.argv[1]; grp = int(sys.argv[2]) if len(sys.argv) > 2 else 1
cols = sys.argv[3].split(",") if len(sys.argv) > 3 else None
lines = open(os.path.join(run, "pzopt-gtab.out")).read().splitlines()
hdr = lines[0].split(":", 1)[1].split("(per frame")[0].split()
names = ["epoch", "phase", "gt_cpu", "proc_cpu", "wall", "zupd"] + hdr
s, e = rw(run)
rows = []
for l in lines[1:]:
    if not l or l[0] == "#": continue
    f = l.split()
    if len(f) < 6: continue
    t = int(f[0])
    if t < s + 2000 or t > e: continue
    ph = int(f[1]); ph = (ph & 1) if grp == 1 else (ph >> 1) & 1
    rows.append((ph, [float(x) for x in f[2:]]))
idx = {n: i - 2 for i, n in enumerate(names) if i >= 2}
want = cols or ["wall", "gt_cpu", "proc_cpu"]
segs = []
for ph, v in rows:
    if segs and segs[-1][0] == ph: segs[-1][1].append(v)
    else: segs.append((ph, [v]))
def m(rs, c): return statistics.fmean(r[c] for r in rs) / 1e6 if c < 3 else statistics.fmean(r[c] for r in rs)
print(f"{run}: group {grp}, {len(rows)} frames, {len(segs)} segments")
for n in want:
    if n not in idx: print("  no column", n); continue
    c = idx[n]; sc = 1e6 if n in ("gt_cpu", "proc_cpu", "wall") else 1e6
    d = []
    for i, (p, rs) in enumerate(segs):
        if p != 1 or i == 0 or i == len(segs) - 1: continue
        nb = segs[i - 1][1] + segs[i + 1][1]
        d.append((statistics.fmean(r[c] for r in rs) - statistics.fmean(r[c] for r in nb)) / sc)
    on = statistics.fmean(r[c] for p, rr in segs if p == 1 for r in rr) / sc
    off = statistics.fmean(r[c] for p, rr in segs if p == 0 for r in rr) / sc
    ci = 1.96 * statistics.stdev(d) / len(d) ** 0.5
    med = statistics.median(d)
    print(f"  {n:18s} on {on:8.3f} off {off:8.3f}  paired {statistics.fmean(d):+7.3f} +- {ci:.3f} (median {med:+.3f}, n={len(d)})")
