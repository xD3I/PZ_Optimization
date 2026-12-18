#!/usr/bin/env python3
"""Per-action A/B of the loop items: pzopt-loopab.out of a ui_script=loopab run (pzopt.LoopActionAb).

  harness/loopab.py <run-dir or pzopt-loopab.out> [--col us|frame_us|gt_cpu_us] [--per-rep] [--boot 2000] [--action name ...]
  harness/loopab.py --once <run-A> <run-B>      (things that happen once a run: boot and the first map open)

Rows: epoch_ms action rep state us frame_us gt_cpu_us. Call rows (craft_open, ctx_item, map_open, map_shown,
inv_weight, model_reset, ...) time the action's Lua call; hold rows (*_frames) are whole frames with the window open.
Per action this prints n, median and p90 of the column for the items off and on, the change of the median
(on - off) with a bootstrap 95 % interval, the change in percent and the Mann-Whitney p (two-sided, normal
approximation with ties). --per-rep folds every repetition to its median first (use it for the *_frames rows,
whose frames within one repetition are not independent). Rows of state "warm" (the first repetition) are left out; "fixed" rows (a run without
devLoopActionKeys) are printed as one group.

--once compares two runs of the same build that differ in --prop loops= (e.g. B237 / B1644 on in A, none in B):
the boot (launch -> Continue, pzopt-loadtrace.out as harness/loadtime.py reads it) and the first map_open /
map_shown rows (the warm repetition: the map's data is read on that first open).
"""
import argparse
import math
import random
import re
import statistics
import sys
from pathlib import Path

COLS = {"us": 4, "frame_us": 5, "gt_cpu_us": 6}


def rows_of(path):
    p = Path(path)
    if p.is_dir():
        p = p / "pzopt-loopab.out"
    if not p.exists():
        sys.exit(f"{p}: missing (a ui_script=loopab run writes it)")
    out = []
    with p.open(errors="replace") as f:
        for line in f:
            if line.startswith("#"):
                continue
            parts = line.split()
            if len(parts) < 7:
                continue
            try:
                out.append((int(parts[0]), parts[1], int(parts[2]), parts[3], int(parts[4]), int(parts[5]), int(parts[6])))
            except ValueError:
                continue
    return out


def pct(v, q):
    if not v:
        return float("nan")
    s = sorted(v)
    k = (len(s) - 1) * q
    lo, hi = math.floor(k), math.ceil(k)
    return s[lo] + (s[hi] - s[lo]) * (k - lo)


def bootstrap(off, on, iters=2000, seed=7):
    rng = random.Random(seed)
    d = []
    for _ in range(iters):
        a = [off[rng.randrange(len(off))] for _ in off]
        b = [on[rng.randrange(len(on))] for _ in on]
        d.append(statistics.median(b) - statistics.median(a))
    d.sort()
    return d[int(0.025 * iters)], d[int(0.975 * iters) - 1]


def mann_whitney(a, b):
    """Two-sided p of the rank-sum test, normal approximation with the tie correction."""
    n1, n2 = len(a), len(b)
    if n1 == 0 or n2 == 0:
        return float("nan")
    allv = sorted([(v, 0) for v in a] + [(v, 1) for v in b])
    ranks = [0.0] * len(allv)
    i, ties = 0, 0.0
    while i < len(allv):
        j = i
        while j + 1 < len(allv) and allv[j + 1][0] == allv[i][0]:
            j += 1
        r = (i + j) / 2 + 1
        for k in range(i, j + 1):
            ranks[k] = r
        t = j - i + 1
        ties += t ** 3 - t
        i = j + 1
    r1 = sum(ranks[k] for k in range(len(allv)) if allv[k][1] == 0)
    u = r1 - n1 * (n1 + 1) / 2
    n = n1 + n2
    sd = math.sqrt(n1 * n2 / 12 * ((n + 1) - ties / (n * (n - 1)))) if n > 1 else 0
    if sd == 0:
        return 1.0
    z = (u - n1 * n2 / 2) / sd
    return math.erfc(abs(z) / math.sqrt(2))


def per_rep(rows, ci):
    """Hold rows (several frames a repetition) folded to one median per repetition: frames of one repetition are not
    independent, so the interval over repetitions is the honest one."""
    groups = {}
    for r in rows:
        groups.setdefault((r[1], r[2], r[3]), []).append(r)
    out = []
    for (a, rep, st), g in groups.items():
        vals = [x[ci] for x in g if x[ci] >= 0]
        if vals:
            m = statistics.median(vals)
            out.append((g[0][0], a, rep, st, m, m, m))
    return out


def report(path, col, actions, iters, fold=False):
    rows = rows_of(path)
    if fold:
        rows = per_rep(rows, COLS[col])
    ci = COLS[col]
    by = {}
    order = []
    for r in rows:
        if r[1] not in by:
            by[r[1]] = {"on": [], "off": [], "fixed": [], "warm": []}
            order.append(r[1])
        v = r[ci]
        if v < 0:
            continue
        by[r[1]].setdefault(r[3], []).append(v)
    print(f"{path}: column {col} (microseconds)")
    print(f"{'action':22} {'n off':>5} {'med off':>9} {'p90 off':>9} {'n on':>5} {'med on':>9} {'p90 on':>9} {'on-off':>9} {'95% CI':>21} {'%':>7} {'p':>8}")
    for a in order:
        if actions and a not in actions:
            continue
        g = by[a]
        if g["fixed"]:
            v = g["fixed"]
            print(f"{a:22} fixed n={len(v)} median {statistics.median(v):.0f} p90 {pct(v, 0.9):.0f}"
                  + (f"  (warm {g['warm'][0]})" if g["warm"] else ""))
            continue
        off, on = g["off"], g["on"]
        if not off or not on:
            print(f"{a:22} not enough rows (off {len(off)}, on {len(on)}, warm {len(g['warm'])})")
            continue
        mo, mn = statistics.median(off), statistics.median(on)
        lo, hi = bootstrap(off, on, iters)
        p = mann_whitney(off, on)
        rel = (mn - mo) / mo * 100 if mo else float("nan")
        print(f"{a:22} {len(off):5} {mo:9.0f} {pct(off, 0.9):9.0f} {len(on):5} {mn:9.0f} {pct(on, 0.9):9.0f} {mn - mo:9.0f} "
              f"{'[' + f'{lo:.0f}, {hi:.0f}' + ']':>21} {rel:7.1f} {p:8.3g}")


def boot_ms(run):
    p = Path(run) / "pzopt-loadtrace.out"
    if not p.exists():
        return None
    first = None
    with p.open(errors="replace") as f:
        for line in f:
            t, _, text = line.rstrip("\n").partition("\t")
            if not t.isdigit():
                continue
            if first is None:
                first = int(t)
            if re.search(r"continuing latest save", text):
                return int(t) - first
    return None


def once(a, b):
    print(f"{'':28} {Path(a).name[:30]:>30} {Path(b).name[:30]:>30}")
    ba, bb = boot_ms(a), boot_ms(b)
    print(f"{'boot: launch -> Continue':28} {('-' if ba is None else f'{ba / 1000:.2f} s'):>30} {('-' if bb is None else f'{bb / 1000:.2f} s'):>30}")
    for name in ("map_open", "map_shown"):
        cells = []
        for run in (a, b):
            p = Path(run) / "pzopt-loopab.out"
            v = None
            if p.exists():
                for r in rows_of(run):
                    if r[1] == name:
                        v = r[4]
                        break
            cells.append("-" if v is None else f"{v / 1000:.1f} ms")
        print(f"{'first ' + name + ' (call)':28} {cells[0]:>30} {cells[1]:>30}")
    print("boot is noisy: compare three runs a side (harness/loadtime.py <runs> shows the phases).")


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("run", nargs="*")
    ap.add_argument("--col", choices=sorted(COLS), default="us")
    ap.add_argument("--action", nargs="*", default=None)
    ap.add_argument("--boot", type=int, default=2000, help="bootstrap resamples")
    ap.add_argument("--once", nargs=2, metavar=("RUN_A", "RUN_B"))
    ap.add_argument("--per-rep", action="store_true", help="one median per repetition (for the *_frames hold rows)")
    a = ap.parse_args()
    if a.once:
        once(*a.once)
        return
    if not a.run:
        ap.error("a run directory or pzopt-loopab.out")
    for r in a.run:
        report(r, a.col, set(a.action) if a.action else None, a.boot, a.per_rep)


if __name__ == "__main__":
    main()
