#!/usr/bin/env python3
"""Inclusive / self shares of named frames in an async-profiler collapsed file (run.sh --asprof), per thread.

  harness/bake/collapsed.py <run> [--thread MainThread|main] [--fps N] name=regex ...

Each regex is matched against one frame of a stack (class/path.method); a stack counts once. With --fps the shares are also
microseconds a frame (wall-busy share x frame time; samples are CPU time of that thread).
"""
import argparse, collections, re, sys
from pathlib import Path

ap = argparse.ArgumentParser()
ap.add_argument("run")
ap.add_argument("--thread", default="MainThread")
ap.add_argument("--ms", type=float, default=0, help="seconds of the recording (samples are 1 ms)")
ap.add_argument("--frames", type=int, default=0)
ap.add_argument("--leaf", default="", help="print the leaves under this regex")
ap.add_argument("--kids", default="", help="print the callees of this regex")
ap.add_argument("--depth", type=int, default=1)
ap.add_argument("pats", nargs="*")
a = ap.parse_args()
f = sorted(Path(a.run).glob(".asprof-collapsed-*.txt"))[-1]
t0, t1 = map(int, re.findall(r"(\d{13})", f.name)[-2:])
pats = [(p.split("=", 1)[0], re.compile(p.split("=", 1)[1])) for p in a.pats]
tot = 0
inc = collections.Counter()
slf = collections.Counter()
leaf = collections.Counter()
kids = collections.Counter()
rl = re.compile(a.leaf) if a.leaf else None
rk = re.compile(a.kids) if a.kids else None
with open(f) as fh:
    for l in fh:
        if not l.startswith("[" + a.thread + " "):
            continue
        st, c = l.rstrip("\n").rsplit(" ", 1)
        c = int(c)
        tot += c
        fr = st.split(";")
        for n, p in pats:
            if any(p.search(x) for x in fr):
                inc[n] += c
            if p.search(fr[-1]):
                slf[n] += c
        if rl and any(rl.search(x) for x in fr):
            leaf[fr[-1]] += c
        if rk:
            for i, x in enumerate(fr):
                if rk.search(x):
                    kids[" > ".join(y.rsplit("/", 1)[-1] for y in fr[i + 1:i + 1 + a.depth]) or "(self)"] += c
                    break
frames = a.frames
if not frames:
    try:
        n = 0
        with open(Path(a.run) / "pzopt-overlay.out") as o:
            head = None
            for l in o:
                p = l.rstrip().split(",")
                if head is None:
                    if "epoch_ms" in p:
                        head = p.index("epoch_ms")
                    continue
                try:
                    if t0 <= int(float(p[head])) <= t1:
                        n += 1
                except (ValueError, IndexError):
                    pass
        frames = n
    except OSError:
        pass
us = lambda c: c * 1000.0 / frames if frames else float("nan")
print(f"== {Path(a.run).name} [{a.thread}] {tot} samples (1 ms) in {(t1 - t0) / 1000:.1f} s, {frames} frames ({frames / ((t1 - t0) / 1000):.0f} fps)")
for n, _ in pats:
    print(f"  {n:34} inclusive {100 * inc[n] / tot:6.2f} %  {us(inc[n]):7.1f} us/frame   self {us(slf[n]):6.1f}")
for nm, cn in (("leaves under " + a.leaf, leaf), ("callees of " + a.kids, kids)):
    if cn:
        print("  --", nm)
        for k, c in cn.most_common(25):
            print(f"     {us(c):7.1f} us {100 * c / tot:5.2f} %  {k}")
