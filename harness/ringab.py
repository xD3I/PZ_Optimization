#!/usr/bin/env python3
"""ringab.py <run> [--skip S] [--edge MS]: the render-thread key alternation of the draws package (2026-12-05).

A run with `--prop devGlAlternate=<ms> --prop devGlAlternateKeys=ringSharedIndex|devRingPad|uniformCache` switches the
key per frame by the wall clock (pzopt.GlModern.clockPeriod; console "gl modern: render-thread keys of ... alternate every
N ms from epoch_ms T (on first)", ABBA: periods 0 on, 1-2 off, 3-4 on, ...). Read here, over the route window:

- pzopt-overlay.out (frametime, gpu_ms, render_load per frame) grouped by period, frames within --edge ms of a period
  boundary dropped;
- pzopt-ringab.out (pzopt.RingStats: per period the render thread's sprite-build time, quads, frames).

Paired differences: each period against the next one of the other phase (on - off), mean with a bootstrap 95 % interval
over the pairs, plus whole-phase frame tails (p99, p99.9, frames over 4.17 / 8.33 ms).
"""
import argparse
import random
import re
import statistics as st
from collections import defaultdict
from pathlib import Path


def boot(d, n=2000):
    if len(d) < 2:
        return float("nan"), float("nan")
    rnd = random.Random(1)
    ms = sorted(st.fmean(rnd.choices(d, k=len(d))) for _ in range(n))
    return ms[int(0.025 * n)], ms[int(0.975 * n)]


def pct(xs, q):
    xs = sorted(xs)
    return xs[min(len(xs) - 1, int(q * len(xs)))] if xs else float("nan")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("run")
    ap.add_argument("--skip", type=float, default=2.0, help="seconds skipped at the route start")
    ap.add_argument("--edge", type=int, default=40, help="ms after a period boundary left out")
    a = ap.parse_args()
    run = Path(a.run)
    con = (run / "console.txt").read_text(errors="replace")
    m = re.search(r"render-thread keys of (\S+) alternate every (\d+) ms from epoch_ms (\d+)", con)
    if not m:
        print("no render-thread alternation in the console")
        return
    keys, period, t0 = m.group(1), int(m.group(2)), int(m.group(3))
    bench = (run / "pzopt-bench.out").read_text(errors="replace")
    w0 = int(re.search(r"route_start_epoch_ms=(\d+)", bench).group(1)) + int(a.skip * 1000)
    w1 = int(re.search(r"route_end_epoch_ms=(\d+)", bench).group(1))
    on_of = lambda p: ((p + 1) >> 1 & 1) == 0
    cyc = re.search(r"ring index: cycling (\S+) every", con)
    forms = ["off", "shared", "pad", "split", "repeat", "uniform", "aa"]
    cycle = [forms.index(x) for x in cyc.group(1).split(",") if x in forms] if cyc else None
    form_of = (lambda p: cycle[p % len(cycle)]) if cycle else (lambda p: 1 if on_of(p) else 0)
    print(f"{run.name}: keys {keys}, period {period} ms, window {(w1 - w0) / 1000:.1f} s")

    rows = (run / "pzopt-overlay.out").read_text(errors="replace").splitlines()
    hdr = rows[0].split(",")
    ift, igpu, irl = hdr.index("frametime"), hdr.index("gpu_ms"), hdr.index("render_load")
    per = defaultdict(lambda: ([], [], []))
    for r in rows[1:]:
        f = r.split(",")
        try:
            t = int(f[-1])
            ft, g, rl = float(f[ift]), float(f[igpu]), float(f[irl])
        except (ValueError, IndexError):
            continue
        if t < w0 or t > w1 or (t - t0) % period < a.edge:
            continue
        p = (t - t0) // period
        per[p][0].append(ft)
        per[p][1].append(g)
        per[p][2].append(rl)

    def paired(vals, form):  # vals: period -> value; each period of `form` minus the mean of its neighbouring off periods
        d = []
        for p in sorted(vals):
            if form_of(p) != form:
                continue
            nb = [vals[q] for q in (p - 1, p + 1) if q in vals and form_of(q) == 0]
            if nb:
                d.append(vals[p] - st.fmean(nb))
        return d

    present = sorted({form_of(p) for p in per} - {0})
    for form in present:
        print(f" form {forms[form]} (vs neighbouring off periods)")
        for k, nm, unit in ((0, "frame ms", 3), (1, "gpu ms", 3), (2, "render load %", 1)):
            vals = {p: st.fmean(v[k]) for p, v in per.items() if len(v[k]) >= 5}
            d = paired(vals, form)
            lo, hi = boot(d)
            if d:
                on = [vals[p] for p in vals if form_of(p) == form]
                off = [vals[p] for p in vals if form_of(p) == 0]
                print(f"  {nm:18s} {st.fmean(on):8.{unit}f} off {st.fmean(off):8.{unit}f}  paired {st.fmean(d):+.{unit + 1}f} [{lo:+.{unit + 1}f}, {hi:+.{unit + 1}f}] over {len(d)}")
        x = [ft for p, v in per.items() if form_of(p) == form for ft in v[0]]
        y = [ft for p, v in per.items() if form_of(p) == 0 for ft in v[0]]
        for nm, z in ((forms[form], x), ("off", y)):
            if z:
                print(f"  frames {nm:8s} {len(z):6d} mean {st.fmean(z):.3f} p50 {pct(z, .5):.2f} p99 {pct(z, .99):.2f} p99.9 {pct(z, .999):.2f} "
                      f">4.17 {100 * sum(v > 4.17 for v in z) / len(z):.2f} % >8.33 {100 * sum(v > 8.33 for v in z) / len(z):.2f} %")
        rf = run / "pzopt-ringab.out"
        if rf.exists():
            rp = {}
            for line in rf.read_text(errors="replace").splitlines():
                if line.startswith("#"):
                    continue
                f = line.split()
                ep, pp, ph, fr, q, b, rr, ui = int(f[0]), int(f[1]), int(f[2]), int(f[3]), int(f[4]), float(f[5]), float(f[6]), float(f[7])
                dr = int(f[8]) if len(f) > 8 else -1
                if ep - period < w0 or ep > w1 + period or fr < 5 or pp < 0:
                    continue
                rp[pp] = (fr, q / fr, b / fr, rr / fr, (b - rr) / fr, dr / fr)
            for k, nm in ((2, "sprite build us/f"), (3, "runs us/f"), (4, "writes us/f"), (1, "quads/f"), (5, "draws/f (world+bake)")):
                vals = {pp: v[k] for pp, v in rp.items()}
                d = paired(vals, form)
                lo, hi = boot(d)
                if d:
                    on = [vals[pp] for pp in vals if form_of(pp) == form]
                    off = [vals[pp] for pp in vals if form_of(pp) == 0]
                    print(f"  {nm:18s} {st.fmean(on):8.1f} off {st.fmean(off):8.1f}  paired {st.fmean(d):+8.1f} [{lo:+.1f}, {hi:+.1f}] over {len(d)}")


if __name__ == "__main__":
    main()
