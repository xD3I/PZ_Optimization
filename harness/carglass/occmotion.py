#!/usr/bin/env python3
"""How live the people behind the car glass look: a devCapture run (crop= round the windows, high fps) of a driver in an
action animation (car_rig_act=eat) with carOccupantRealtime switched on mid-run (live_set=carOccupantRealtime=true@S).

    occmotion.py <run dir> [--box x,y,w,h]      (box: the glass inside the crop; default the whole crop)

Per side of the switch: the pictures a second (a picture = the box differs from the last counted one by more than noise:
at least --px pixels by more than --level of 255), the longest time one picture stood, and the size of the steps. A slide
show has few pictures a second and big steps."""
import os, re, sys
import numpy as np

run = sys.argv[1]
arg = lambda k, d: sys.argv[sys.argv.index(k) + 1] if k in sys.argv else d
level, px = float(arg("--level", "3")), int(arg("--px", "2"))
L = open(os.path.join(run, "capture/index.txt")).read().split()
w, h = (int(x.split("=")[1]) for x in L[:2])
ts = np.array([int(x) for x in L[2:]])
d = np.memmap(os.path.join(run, "capture/frames.rgba"), dtype=np.uint8, mode="r")
n = min(len(ts), d.size // (w * h * 4))
x, y, bw, bh = (int(v) for v in arg("--box", f"0,0,{w},{h}").split(","))
F = d[:n * w * h * 4].reshape(n, h, w, 4)[:, ::-1, :, :3][:, y:y + bh, x:x + bw]
start = int(re.search(r"route_start_epoch_ms=(\d+)", open(os.path.join(run, "pzopt-bench.out")).read())[1])
m = re.search(r"live_set carOccupantRealtime=true at t=([\d.]+)s", open(os.path.join(run, "console.txt"), errors="replace").read())
k = int(np.searchsorted(ts, start + float(m[1]) * 1000)) if m else n
print(f"{os.path.basename(run.rstrip('/'))}: {n} frames, {1000 * n / (ts[n - 1] - ts[0]):.0f} captured a second, the switch at frame {k}")
for a, b, name in ((3, k - 60, "reused"), (k + 60, n - 2, "real time")):
    if b - a < 30:
        continue
    last, t, steps, gaps = F[a].astype(np.int16), ts[a], [], []
    for i in range(a + 1, b):
        f = F[i].astype(np.int16)
        c = np.abs(f - last).max(2) > level
        if c.sum() >= px:
            steps.append(int(c.sum()))
            gaps.append(int(ts[i] - t))
            last, t = f, ts[i]
    s = (ts[b - 1] - ts[a]) / 1000
    rng = F[a:b:8].max(0).astype(int) - F[a:b:8].min(0)
    print(f"  {name:9s} {s:.1f} s: {len(steps) / s:6.1f} pictures a second, one stood at most {max(gaps or [int(s * 1000)])} ms,"
          f" step median {int(np.median(steps)) if steps else 0} max {max(steps or [0])} px; {(rng.max(2) > 12).sum()} px move in all")
