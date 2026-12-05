#!/usr/bin/env python3
"""Motion evenness under the simulation-rate cap, from a run's pzopt-simmotion.out (`--prop devSimMotionLog=true`,
pzopt.SimInterp.logFrame; gtw-simcap 2026-12-04).

Each frame logs its start time, whether it stepped the simulation, the blend fraction of simInterp, the camera offsets the
world is drawn at and four zombies' positions on screen (relative to the camera). Something that moves evenly in time
lies on a smooth curve through the frames' times; judder is the distance of each frame from that curve. Per track (the
world under the camera, and each zombie on screen) this fits a quadratic in time over the frames within +-W s
(default 0.08 s, the method of harness/drivejitter.py) and takes the residual in screen pixels (offscreen px / zoom);
also the share of frames that did not move at all although the track moves (stall: under 10 % of the fitted step).
Only moving stretches count (fitted speed >= --min-speed px/s).

    harness/simmotion.py <run dir|file> [...] [--window 0.08] [--min-speed 20] [--skip 3]
"""
import argparse
import math
import os


def load(path):
    if os.path.isdir(path):
        path = os.path.join(path, "pzopt-simmotion.out")
    rows = []
    for line in open(path):
        if line.startswith("#"):
            continue
        f = line.split()
        if len(f) < 15:
            continue
        try:
            rows.append([float(x) for x in f])
        except ValueError:
            continue
    return rows


def quadfit(ts, vs, t0):
    # least squares v = a + b (t - t0) + c (t - t0)^2, returns (value at t0, slope at t0)
    n = len(ts)
    s = [0.0] * 5
    r = [0.0] * 3
    for t, v in zip(ts, vs):
        d = t - t0
        p = 1.0
        for k in range(5):
            s[k] += p
            if k < 3:
                r[k] += v * p
            p *= d
    m = [[s[0], s[1], s[2]], [s[1], s[2], s[3]], [s[2], s[3], s[4]]]
    try:
        a = solve(m, r)
    except ZeroDivisionError:
        return None
    return a[0], a[1]


def solve(m, r):
    m = [row[:] + [r[i]] for i, row in enumerate(m)]
    for i in range(3):
        p = max(range(i, 3), key=lambda k: abs(m[k][i]))
        if abs(m[p][i]) < 1e-18:
            raise ZeroDivisionError
        m[i], m[p] = m[p], m[i]
        for k in range(3):
            if k != i:
                f = m[k][i] / m[i][i]
                for j in range(i, 4):
                    m[k][j] -= f * m[i][j]
    return [m[i][3] / m[i][i] for i in range(3)]


def track(rows, xi, yi, window, min_speed, rel_cam):
    # rel_cam False: the zombie's world motion on screen (its offset from the camera plus the camera's offset)
    if not rel_cam and xi >= 7:
        rows = [r[:7] + [r[k] + (r[4] if (k - 7) % 2 == 0 else r[5]) for k in range(7, 15)] for r in rows]
    res, stalls, n = [], 0, 0
    ts = [r[0] / 1e6 for r in rows]
    # a watched zombie replaced by another (or a teleport) is a jump of more than a tile between two frames: no fit across it
    jump = [False] * len(rows)
    for i in range(1, len(rows)):
        a, b = rows[i - 1], rows[i]
        if not (math.isnan(a[xi]) or math.isnan(b[xi])) and math.hypot(b[xi] - a[xi], b[yi] - a[yi]) > 64.0 * max(b[6], 1.0):
            jump[i] = True
    lo = 0
    for i, r in enumerate(rows):
        if any(math.isnan(r[k]) for k in (xi, yi)):
            continue
        while ts[lo] < ts[i] - window:
            lo += 1
        hi = i
        while hi + 1 < len(rows) and ts[hi + 1] <= ts[i] + window:
            hi += 1
        idx = [k for k in range(lo, hi + 1) if not math.isnan(rows[k][xi]) and not math.isnan(rows[k][yi])]
        if any(jump[k] for k in range(lo + 1, hi + 1)):
            continue
        if len(idx) < 8:
            continue
        zoom = r[6] if r[6] > 0 else 1.0
        fx = quadfit([ts[k] for k in idx], [rows[k][xi] / zoom for k in idx], ts[i])
        fy = quadfit([ts[k] for k in idx], [rows[k][yi] / zoom for k in idx], ts[i])
        if fx is None or fy is None:
            continue
        speed = math.hypot(fx[1], fy[1])
        if speed < min_speed:
            continue
        n += 1
        res.append(math.hypot(r[xi] / zoom - fx[0], r[yi] / zoom - fy[0]))
        if i > 0 and not math.isnan(rows[i - 1][xi]):
            dt = ts[i] - ts[i - 1]
            moved = math.hypot((r[xi] - rows[i - 1][xi]) / zoom, (r[yi] - rows[i - 1][yi]) / zoom)
            if moved < 0.1 * speed * dt:
                stalls += 1
    return n, res, stalls


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("runs", nargs="+")
    ap.add_argument("--window", type=float, default=0.08)
    ap.add_argument("--min-speed", type=float, default=20.0)
    ap.add_argument("--skip", type=float, default=3.0)
    a = ap.parse_args()
    for run in a.runs:
        rows = load(run)
        rows = [r for r in rows if r[0] / 1e6 >= a.skip]
        if not rows:
            print(run, ": no rows")
            continue
        dur = (rows[-1][0] - rows[0][0]) / 1e6
        steps = sum(1 for r in rows if r[1] == 1)
        capped = sum(1 for r in rows if r[2] == 1)
        print(f"== {run}: {len(rows)} frames over {dur:.1f} s ({len(rows) / dur:.0f} fps), {steps / dur:.1f} steps/s, capped {100 * capped / len(rows):.0f} %")
        tracks = [("world (camera)", 4, 5, True)] + [(f"zombie {k} on screen", 7 + 2 * k, 8 + 2 * k, True) for k in range(4)] \
            + [(f"zombie {k} in world", 7 + 2 * k, 8 + 2 * k, False) for k in range(4)]
        allres, alln, allst = [], 0, 0
        for name, xi, yi, rel in tracks:
            n, res, st = track(rows, xi, yi, a.window, a.min_speed, rel)
            if n == 0:
                print(f"  {name:20s} not moving")
                continue
            res.sort()
            rms = math.sqrt(sum(x * x for x in res) / len(res))
            print(f"  {name:20s} {n:6d} moving frames: judder rms {rms:.2f} px, median {res[len(res) // 2]:.2f}, p99 {res[int(len(res) * 0.99)]:.2f} px; stalls {100 * st / n:.1f} %")
            if name.startswith("zombie") and rel:
                allres += res
                alln += n
                allst += st
        if alln:
            allres.sort()
            rms = math.sqrt(sum(x * x for x in allres) / len(allres))
            print(f"  {'zombies on screen':20s} {alln:6d} moving frames: judder rms {rms:.2f} px, median {allres[len(allres) // 2]:.2f}, p99 {allres[int(len(allres) * 0.99)]:.2f} px; stalls {100 * allst / alln:.1f} %")


if __name__ == "__main__":
    main()
