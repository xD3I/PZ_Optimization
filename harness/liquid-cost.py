#!/usr/bin/env python3
"""GPU cost of each liquid variant of a liquid_rig run: liquid-cost.py <run dir>...

Reads pzopt-gpusections.out (gpuSections=true): sections liquidSim / liquidFilm / liquidGround / liquidRain / liquidParticles with the
variant's tag behind a dot. Mean, median, p95 GPU us of a section where it ran, its render-thread us, and the variant's sum of means."""
import sys, collections, statistics as st
from pathlib import Path
for run in map(Path, sys.argv[1:]):
    d = collections.defaultdict(lambda: collections.defaultdict(list)); cpu = collections.defaultdict(lambda: collections.defaultdict(list))
    for l in open(run / "pzopt-gpusections.out"):
        p = l.split()
        if l[0] == "#" or len(p) < 4 or not p[1].startswith("liquid"): continue
        s, _, tag = p[1].partition(".")
        d[tag][s].append(int(p[2]) / 1e3); cpu[tag][s].append(int(p[3]) / 1e3)
    print("==", run.name)
    for tag, secs in d.items():
        print(f"{tag or '-':34s} sum {sum(st.mean(v) for v in secs.values()):7.0f} us")
        for s, v in secs.items():
            v2 = sorted(v)
            print(f"   {s:17s} n {len(v):6d}  mean {st.mean(v):7.1f}  p50 {v2[len(v)//2]:7.1f}  p95 {v2[int(len(v)*.95)]:7.1f}  max {v2[-1]:7.0f}   cpu {st.median(cpu[tag][s]):5.1f}")
