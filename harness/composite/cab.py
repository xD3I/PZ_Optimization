#!/usr/bin/env python3
"""GPU composite pass (2026-12-21): the in-run composite variant cycle of one run (devMdiCycle + devGlAlternate).

usage: cab.py <run> [--ref stock] [--drop 3] [--skip 2]

Per frame (pzopt-gpusections.out, one `world` section a frame) the variant is the suffix of its `composite.<v>` section.
The first --drop frames after every variant switch are dropped (NVIDIA's first composite after a path switch costs
1-2 ms more: the mc-cull measurement trap). Prints per variant: frames, composite GPU mean / median / p90 / p99 and the
mean difference against --ref with a bootstrap 95 % interval; the world section and cullmask likewise; then the whole
frame per variant from pzopt-overlay.out (frametime, gpu) by the cycle's wall-clock periods (frames within 60 ms of a
switch dropped).
"""
import argparse
import random
import re
import statistics as st
import sys
from collections import defaultdict
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from flamegraph import route_window  # noqa: E402


def boot(a, b, n=1000):
    r = random.Random(1)
    d = sorted(st.fmean(r.choices(a, k=len(a))) - st.fmean(r.choices(b, k=len(b))) for _ in range(n))
    return d[int(0.025 * n)], d[int(0.975 * n)]


def pct(x, p):
    s = sorted(x)
    return s[min(len(s) - 1, int(p * len(s)))] if s else float("nan")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("run")
    ap.add_argument("--ref", default="stock")
    ap.add_argument("--drop", type=int, default=3)
    ap.add_argument("--skip", type=float, default=2.0)
    ap.add_argument("--sections", default="composite,world,cullmask,tiles,chunks")
    a = ap.parse_args()
    run = Path(a.run)
    con = (run / "console.txt").read_text(errors="replace")
    rows = []
    for ln in (run / "pzopt-gpusections.out").read_text(errors="replace").splitlines():
        f = ln.split()
        if len(f) < 4 or not f[0].isdigit():
            continue
        rows.append((int(f[0]), f[1], int(f[2]) / 1000.0, int(f[3]) / 1000.0))
    rows.sort()
    frames = []
    cur = None
    for t, name, g, c in rows:
        if name == "world":
            cur = {"t": t, "v": None, "s": defaultdict(float)}
            frames.append(cur)
        if cur is None:
            continue
        base = name
        if name.startswith("composite."):
            cur["v"] = name.split(".", 1)[1]
            base = "composite"
        cur["s"][base] += g
    # drop the first frames of each run of one variant, and the route's first / last seconds by share of frames
    keep = []
    prev, k = None, 0
    for fr in frames:
        if fr["v"] is None:
            prev = None
            continue
        k = k + 1 if fr["v"] == prev else 0
        prev = fr["v"]
        if k >= a.drop:
            keep.append(fr)
    n0 = int(len(keep) * 0.03)
    keep = keep[n0:len(keep) - n0]
    by = defaultdict(list)
    for fr in keep:
        by[fr["v"]].append(fr)
    names = [s.strip() for s in a.sections.split(",")]
    cyc = re.search(r"cycling (\S+) every (\d+) ms", con)
    order = cyc.group(1).split(",") if cyc else sorted(by)
    print(f"{run.name}: {len(frames)} frames with a world section, {len(keep)} kept; variants {order}")
    ref = by.get(a.ref)
    for sec in names:
        print(f"-- {sec} (GPU us a frame)")
        for v in order:
            fr = by.get(v)
            if not fr:
                continue
            x = [f["s"].get(sec, 0.0) for f in fr]
            line = f"  {v:9s} n={len(x):5d} mean {st.fmean(x):7.1f} med {st.median(x):7.1f} p90 {pct(x, .9):7.1f} p99 {pct(x, .99):7.1f}"
            if ref and v != a.ref:
                y = [f["s"].get(sec, 0.0) for f in ref]
                lo, hi = boot(x, y)
                line += f" | vs {a.ref} {st.fmean(x) - st.fmean(y):+7.1f} [{lo:+.1f}, {hi:+.1f}] med {st.median(x) - st.median(y):+7.1f}"
            print(line)
    m = re.search(r"gl modern: alternating .* every (\d+) ms from epoch_ms (\d+)", con)
    ov = run / "pzopt-overlay.out"
    win = route_window(str(run))
    if m and cyc and ov.exists() and win:
        period, t0 = int(m.group(1)), int(m.group(2))
        lines = ov.read_text(errors="replace").splitlines()
        hdr = lines[0].split(",")
        ift = hdr.index("frametime")
        igpu = next((i for i, h in enumerate(hdr) if h.strip() in ("gpu_ms", "gpu_time")), None)
        wf = defaultdict(lambda: ([], []))
        for r in lines[1:]:
            f = r.split(",")
            if not f[-1].strip().isdigit():
                continue
            t = int(f[-1])
            if t < win[0] + a.skip * 1000 or t > win[1] or (t - t0) % period < 60:
                continue
            v = order[((t - t0) // period) % len(order)]
            try:
                wf[v][0].append(float(f[ift]))
                if igpu is not None:
                    wf[v][1].append(float(f[igpu]))
            except (ValueError, IndexError):
                pass
        print("-- whole frame (overlay log)")
        for v in order:
            x, g = wf[v]
            if not x:
                continue
            line = f"  {v:9s} n={len(x):5d} frame mean {st.fmean(x):.3f} ms (fps {1000 / st.fmean(x):.0f}) p99 {pct(x, .99):.2f}"
            if g:
                line += f" gpu {st.fmean(g):.3f}"
            if v != a.ref and wf[a.ref][0]:
                lo, hi = boot(x, wf[a.ref][0])
                line += f" | vs {a.ref} {st.fmean(x) - st.fmean(wf[a.ref][0]):+.3f} [{lo:+.3f}, {hi:+.3f}]"
            print(line)


if __name__ == "__main__":
    main()
