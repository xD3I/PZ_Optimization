#!/usr/bin/env python3
"""The recorder's lag of a ragdoll-drag.sh run: the offset (s, add to epoch - launch_epoch) at which the picture starts and stops to scroll with the logged legs of the path.
usage: ragdoll-drag-sync.py <run dir> [--verbose]"""
import argparse, re, subprocess
import numpy as np
ap = argparse.ArgumentParser(); ap.add_argument("run"); ap.add_argument("--verbose", action="store_true"); a = ap.parse_args()
l = int(re.search(r"launch_epoch=(\d+)", open(a.run + "/run.opts").read())[1])
log = open(a.run + "/console.txt", errors="replace").read()
ev = [(int(t) / 1000 - l, m == "true") for t, m in re.findall(r"ragdoll drag: leg t=(\d+) .*?moves=(\w+)", log)]
on = [ev[i][0] for i in range(len(ev)) if ev[i][1] and (i == 0 or not ev[i - 1][1])]
off = [ev[i][0] for i in range(1, len(ev)) if not ev[i][1] and ev[i - 1][1]]
t0, W, H = min(on) - 4, 320, 180
raw = subprocess.run(["ffmpeg", "-v", "error", "-ss", str(t0), "-t", str(max(off + on) - t0 + 4), "-i", a.run + "/recording.mp4", "-vf", f"fps=60,crop=iw*0.8:ih*0.7,scale={W}:{H},format=gray", "-f", "rawvideo", "-"], capture_output=True).stdout
f = np.frombuffer(raw, np.uint8).reshape(-1, H, W).astype(np.int16)
m = (np.abs(np.diff(f, axis=0)) > 6).mean(axis=(1, 2)); c = np.concatenate([[0], np.cumsum(m)])
def score(lag):
    s = 0.0
    for t, sign in [(t, 1) for t in on] + [(t, -1) for t in off]:
        i = int(round((t + lag - t0) * 60))
        if i - 18 < 0 or i + 18 >= len(c): return -1e9
        s += sign * ((c[i + 18] - c[i]) - (c[i] - c[i - 18])) / 18
    return s / (len(on) + len(off))
lags = np.arange(-2.5, 1.0, 1 / 60); v = np.array([score(x) for x in lags]); k = int(v.argmax())
print(round(float(lags[k]), 3), *(["score", round(v[k], 4), "runner-up", round(v[np.abs(lags - lags[k]) > 0.3].max(), 4)] if a.verbose else []))
