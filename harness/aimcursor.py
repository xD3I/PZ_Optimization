#!/usr/bin/env python3
"""The cursor while aiming, as drawn (2026-12-19): reads pzopt-aimrig.out of a run with --flag aim_rig=<px/s> (pzopt.AimRig: the
pointer sweeps the screen at an even speed, a gun is held up).

  harness/aimcursor.py <run dir or pzopt-aimrig.out> [...]

Per half (fix on / off, aim_rig_alt_ms) and simulation interval on / off: the share of frames on which the cursor did not move although
the pointer did, how far one frame's movement is off an even one (sd, px; the frame's own length taken into account), how far
the cursor trails the pointer at the buffer swap, and how much the crosshair's arms move from frame to frame while the hit chance stays.
With aim_rig_at=window: on how many frames the window aimed at was drawn red, and how often a second that changed.
"""
import math
import os
import sys
from collections import defaultdict


def sd(v):
    m = sum(v) / len(v)
    return math.sqrt(sum((x - m) ** 2 for x in v) / len(v))


def pct(v, p):
    v = sorted(v)
    return v[min(len(v) - 1, int(p * len(v)))]


for path in sys.argv[1:]:
    f = os.path.join(path, "pzopt-aimrig.out") if os.path.isdir(path) else path
    rows = [[float(x) for x in l.split()] for l in open(f) if l[0] != "#" and len(l.split()) in (8, 9)]
    print(f)
    if rows and len(rows[0]) == 9 and any(r[8] for r in rows):  # aim_rig_at=window: the red tint of the window aimed at
        tint = defaultdict(list)
        for a, b in zip(rows, rows[1:]):
            if a[1:3] == b[1:3]:
                tint[(int(b[1]), int(b[2]))].append((b[8], a[8] != b[8], (b[0] - a[0]) / 1e6))
        print(f"  {'fix':>4} {'interval':>8} {'frames':>7} {'red %':>7} {'on/off a second':>16}")
        for (fix, capped), v in sorted(tint.items()):
            print(f"  {'on' if fix else 'off':>4} {'on' if capped else 'off':>8} {len(v):7d} {100 * sum(x[0] for x in v) / len(v):7.1f} {sum(x[1] for x in v) / sum(x[2] for x in v):16.1f}")
        continue
    groups = defaultdict(list)
    speed = None
    for a, b in zip(rows, rows[1:]):
        if a[1:3] != b[1:3]:
            continue
        dt = b[0] - a[0]
        dp = b[7] - a[7]  # the pointer's own movement between the two swaps
        if not 0 < dt < 50_000 or abs(dp) < 1:
            continue
        groups[(int(b[1]), int(b[2]))].append((dt, dp, b[4] - a[4], abs(b[6] - a[6]), b[6], b[4] - b[7]))
    print(f"  {'fix':>4} {'interval':>8} {'frames':>7} {'fps':>6} {'still %':>8} {'uneven px':>10} {'p99 px':>7} {'trail px':>9} {'spread px':>10} {'spread step':>12} {'p99':>6}")
    for (fix, capped), v in sorted(groups.items()):
        uneven = [x[2] - x[1] for x in v]
        trail = [x[5] * (1 if x[1] > 0 else -1) for x in v]
        dt = sum(x[0] for x in v) / len(v)
        print(f"  {'on' if fix else 'off':>4} {'on' if capped else 'off':>8} {len(v):7d} {1e6 / dt:6.0f} {100 * sum(x[2] == 0 for x in v) / len(v):8.1f} {sd(uneven):10.2f} "
              f"{pct([abs(u) for u in uneven], .99):7.1f} {sum(trail) / len(trail):9.1f} {sum(x[4] for x in v) / len(v):10.1f} {sum(x[3] for x in v) / len(v):12.2f} {pct([x[3] for x in v], .99):6.1f}")
