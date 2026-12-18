#!/usr/bin/env python3
"""The recorder's lag of a ragdoll-rig.sh run: the offset (s, add to epoch - launch_epoch) at which the picture's motion starts with the logged shots.
usage: ragdoll-sync.py <run dir> [--crop w:h:x:y] [--verbose]"""
import argparse, re, subprocess
import numpy as np
ap = argparse.ArgumentParser(); ap.add_argument("run"); ap.add_argument("--crop", default="1700:560:110:440"); ap.add_argument("--verbose", action="store_true"); a = ap.parse_args()
l = int(re.search(r"launch_epoch=(\d+)", open(a.run + "/run.opts").read())[1])
shots = [int(t) / 1000 - l for t, row in re.findall(r"(?:rig: shot|stairs: felled|melee: struck) t=(\d+) (?:row|round)=(\d)", open(a.run + "/console.txt").read()) if int(row) < 3]  # the standing rows
t0, W, H = shots[0] - 4, 340, 112
raw = subprocess.run(["ffmpeg", "-v", "error", "-ss", str(t0), "-t", str(shots[-1] - t0 + 3), "-i", a.run + "/recording.mp4", "-vf", f"fps=60,crop={a.crop},scale={W}:{H},format=gray", "-f", "rawvideo", "-"], capture_output=True).stdout
f = np.frombuffer(raw, np.uint8).reshape(-1, H, W).astype(np.int16)
m = (np.abs(np.diff(f, axis=0)) > 6).mean(axis=(1, 2)); c = np.concatenate([[0], np.cumsum(m)])
def score(lag):  # motion in the 0.3 s after every shot minus the 0.15 s before it
    s = 0.0
    for t in shots:
        i = int(round((t + lag - t0) * 60))
        if i - 9 < 0 or i + 18 >= len(c): return -1e9
        s += (c[i + 18] - c[i]) / 18 - (c[i] - c[i - 9]) / 9
    return s / len(shots)
lags = np.arange(-2.5, 1.0, 1 / 60); v = np.array([score(x) for x in lags]); k = int(v.argmax())
if a.verbose: print("best", round(lags[k], 3), "score", round(v[k], 5), "runner-up more than 0.3 s away", round(v[np.abs(lags - lags[k]) > 0.3].max(), 5))
else: print(round(float(lags[k]), 3))
