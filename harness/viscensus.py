#!/usr/bin/env python3
"""Read pzopt-vis.out (pzopt.VisCensus, --prop devVisCensus=1|2) over a run's route window.

  harness/viscensus.py <run-dir> [<run-dir> ...] [--block 2.0] [--all]

Per pass of the game thread's frame: us per frame, calls, draw entries, quads, the share of quads wholly outside the view,
quads at most 1 / 2 / 4 / 8 screen pixels on their longer side; then the counters (squares walked / outside / culled,
splashes, items, trees, the devVisCheck totals) per frame and the per-frame update lists (level 2).

With a within-run alternation (devGtAlternate + a vis* name in devGtAlternateKeys) every value is printed for the on and
the off half, and each pass's time gets a paired difference: the route is cut into --block second blocks, each block
gives (us/frame on - us/frame off), and the mean of those with a 95 % interval (1.96 standard errors) is printed.
"""
import argparse
import math
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from flamegraph import route_window  # noqa: E402

METRICS = ["ns", "calls", "ent", "quads", "off", "part", "generic", "px1", "px2", "px4", "px8"]


def read(run):
    p = Path(run) / "pzopt-vis.out"
    if not p.exists():
        sys.exit(f"{p} not found (run with --prop devVisCensus=1 or 2)")
    cols, rows, classes = None, [], None
    for line in p.open(errors="replace"):
        if line.startswith("# cols:"):
            cols = line[len("# cols:"):].split()
        elif line.startswith("# classes"):
            classes = line[2:].strip()
        elif line and line[0].isdigit():
            v = line.split()
            if cols and len(v) == len(cols):
                rows.append([int(x) for x in v])
    return cols, rows, classes


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("runs", nargs="+")
    ap.add_argument("--block", type=float, default=2.0)
    ap.add_argument("--all", action="store_true", help="every row, not just the route window")
    a = ap.parse_args()
    for run in a.runs:
        cols, rows, classes = read(run)
        if not rows:
            print(f"{run}: no rows")
            continue
        ix = {c: i for i, c in enumerate(cols)}
        if not a.all:
            w = route_window(run)
            if w:
                rows = [r for r in rows if w[0] <= r[0] <= w[1]]
        if len(rows) < 2:
            print(f"{run}: fewer than two rows in the window")
            continue
        first, last = rows[0], rows[-1]

        def d(name, r0=first, r1=last):
            return r1[ix[name]] - r0[ix[name]]

        f = [d("f.0"), d("f.1")]
        secs = (last[0] - first[0]) / 1000.0
        alt = f[0] > 0
        print(f"== {Path(run).name}: {secs:.1f} s, frames on {f[1]} off {f[0]}" + ("" if alt else " (no alternation: everything is in the on half)"))
        passes = []
        for c in cols:
            if c.endswith(".ns.0"):
                passes.append(c[:-5])
        # blocks for the paired difference
        blocks = []
        if alt:
            b0 = first
            for r in rows[1:]:
                if (r[0] - b0[0]) / 1000.0 >= a.block:
                    blocks.append((b0, r))
                    b0 = r
        print(f"{'pass':14s} {'us/f on':>8s} {'us/f off':>8s} {'on-off us (95%)':>20s} {'calls/f':>8s} {'ent/f':>8s} {'quads/f':>8s} {'off %':>6s} {'part %':>6s} {'model/f':>7s} {'<=1px':>6s} {'<=2':>6s} {'<=4':>6s} {'<=8':>6s}")
        for p in passes:
            v = {m: [d(f"{p}.{m}.0"), d(f"{p}.{m}.1")] for m in METRICS}
            if v["calls"][0] + v["calls"][1] == 0:
                continue
            us = [v["ns"][k] / f[k] / 1000.0 if f[k] else float("nan") for k in (0, 1)]
            paired = ""
            if alt and blocks:
                diffs = []
                for b0, b1 in blocks:
                    f0, f1 = d("f.0", b0, b1), d("f.1", b0, b1)
                    if f0 < 5 or f1 < 5:
                        continue
                    diffs.append(d(f"{p}.ns.1", b0, b1) / f1 / 1000.0 - d(f"{p}.ns.0", b0, b1) / f0 / 1000.0)
                if len(diffs) >= 3:
                    mean = sum(diffs) / len(diffs)
                    sd = math.sqrt(sum((x - mean) ** 2 for x in diffs) / (len(diffs) - 1))
                    paired = f"{mean:+.2f} +- {1.96 * sd / math.sqrt(len(diffs)):.2f} n={len(diffs)}"
            k = 1  # counts from the on half (the half that exists without an alternation)
            fk = f[k] or 1
            q = v["quads"][k] or 1
            print(f"{p:14s} {us[1]:8.2f} {us[0]:8.2f} {paired:>20s} {v['calls'][k] / fk:8.2f} {v['ent'][k] / fk:8.1f} {v['quads'][k] / fk:8.1f} {100.0 * v['off'][k] / q:6.2f} {100.0 * v['part'][k] / q:6.2f} {v['generic'][k] / fk:7.2f} "
                  f"{v['px1'][k] / fk:6.2f} {v['px2'][k] / fk:6.2f} {v['px4'][k] / fk:6.2f} {v['px8'][k] / fk:6.2f}")
            if alt and v["quads"][0]:
                q0 = v["quads"][0]
                print(f"{'  (off half)':14s} {'':8s} {'':8s} {'':>20s} {v['calls'][0] / f[0]:8.2f} {v['ent'][0] / f[0]:8.1f} {v['quads'][0] / f[0]:8.1f} {100.0 * v['off'][0] / q0:6.2f} {100.0 * v['part'][0] / q0:6.2f} {v['generic'][0] / f[0]:7.2f}")
        print("counters per frame (on half" + (" / off half" if alt else "") + "):")
        line = []
        for c in cols:
            if c.startswith("c.") and c.endswith(".1"):
                name = c[2:-2]
                on, off = d(c), d(c[:-2] + ".0")
                if on == 0 and off == 0:
                    continue
                s = f"{name}={on / (f[1] or 1):.2f}"
                if alt:
                    s += f"/{off / (f[0] or 1):.2f}"
                if name.startswith("check"):
                    s += f" (total {on + off})"
                line.append(s)
        print("  " + "  ".join(line) if line else "  (none)")
        per_frame = ("g.frames", "g.fxMaskSquares", "g.viewSquares", "g.precipFrames")
        n = d("g.samples")
        if n > 0:
            print("update lists, mean size per sample (" + str(n) + " samples): " + "  ".join(
                f"{c[2:]}={d(c) / n:.1f}" for c in cols if c.startswith("g.") and c != "g.samples" and c not in per_frame))
        if "g.frames" in ix and d("g.frames") > 0:
            nf = d("g.frames")
            mask, view = d("g.fxMaskSquares") / nf, d("g.viewSquares") / nf
            print(f"weather mask: {mask:.1f} squares/f of a view of {view:.0f} floor squares ({100.0 * mask / (view or 1):.2f} %), "
                  f"precipitation drawn in {100.0 * d('g.precipFrames') / nf:.1f} % of the frames")
        if classes:
            print(classes)


if __name__ == "__main__":
    main()
