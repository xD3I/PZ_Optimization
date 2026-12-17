#!/usr/bin/env python3
"""The focus query's share of the frame, from pzopt-swapprobe.out (devSwapProbe=true).

  focusprobe.py <run> [--alt MS]

--alt MS: the run had devFocusEventsMs=MS; frames are split by its phase (odd periods of System.nanoTime = focusEvents on,
even = stock), the run's first and last 3 s left out. Without it one row for the whole run.
"""
import argparse
import sys
from pathlib import Path

SEGS = ["pre", "swap", "post", "poll", "input", "cursor", "misc", "focus", "tail"]


def row(name, us):
    us = sorted(us)
    n = len(us)
    if not n:
        print(f"   {name:8s} no frames")
        return
    print(f"   {name:8s} n={n:6d}  mean {sum(us) / n:7.1f}  p50 {us[n // 2]:5d}  p99 {us[int(n * .99)]:6d}  p99.9 {us[int(n * .999)]:6d}"
          f"  max {us[-1]:6d} us   >0.5 ms {sum(x > 500 for x in us):4d}  >1 ms {sum(x > 1000 for x in us):4d}")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("run")
    ap.add_argument("--alt", type=int, default=0)
    a = ap.parse_args()
    f = Path(a.run) / "pzopt-swapprobe.out"
    if not f.exists():
        sys.exit(f"{f} not found (run with --prop devSwapProbe=true)")
    rows = []
    for l in f.open():
        if l.startswith("F "):
            p = l.split()
            rows.append((int(p[2]), [int(x) for x in p[3:3 + len(SEGS)]]))
    if not rows:
        sys.exit("no F rows")
    t0, t1 = rows[0][0] + 3_000_000_000, rows[-1][0] - 3_000_000_000
    rows = [r for r in rows if t0 <= r[0] <= t1]
    for seg in ("focus", "poll", "swap"):
        i = SEGS.index(seg)
        print(f"{seg}:")
        if a.alt:
            period = a.alt * 1_000_000
            for name, want in (("stock", 0), ("on", 1)):
                row(name, [r[1][i] for r in rows if (r[0] // period) & 1 == want])
        else:
            row("all", [r[1][i] for r in rows])


if __name__ == "__main__":
    main()
