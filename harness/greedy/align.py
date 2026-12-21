#!/usr/bin/env python3
"""Time offset between two recordings of the same scene (e.g. a torch sweeping a room): samples each from a start time at
FPS frames a second, a crop scaled to 96x54 grey, and finds the shift of B against A (within +-MAX s) with the least mean
absolute difference over WIN s. Prints "shift <s>": B's start + shift lines up with A's start.

usage: align.py <a.mp4> <a_start> <b.mp4> <b_start> <crop w:h:x:y> [--max 12] [--win 18] [--fps 10]
"""
import subprocess
import sys

import numpy as np


def frames(path, t0, dur, crop, fps):
    cmd = ["ffmpeg", "-v", "error", "-ss", str(t0), "-t", str(dur), "-i", path, "-vf",
           f"crop={crop},scale=96:54,fps={fps},format=gray", "-f", "rawvideo", "-"]
    raw = subprocess.run(cmd, capture_output=True, check=True).stdout
    return np.frombuffer(raw, np.uint8).reshape(-1, 54, 96).astype(np.float32)


def main():
    a, a0, b, b0, crop = sys.argv[1], float(sys.argv[2]), sys.argv[3], float(sys.argv[4]), sys.argv[5]
    opt = {k: float(sys.argv[sys.argv.index(k) + 1]) for k in ("--max", "--win", "--fps") if k in sys.argv}
    mx, win, fps = opt.get("--max", 12.0), opt.get("--win", 18.0), opt.get("--fps", 10.0)
    fa = frames(a, a0, win, crop, fps)
    fb = frames(b, max(0.0, b0 - mx), win + 2 * mx, crop, fps)
    off = min(mx, b0)  # where b0 sits in fb
    n = len(fa)
    best = None
    for k in range(len(fb) - n + 1):
        d = float(np.abs(fb[k:k + n] - fa[:n]).mean())
        s = k / fps - off
        if best is None or d < best[0]:
            best = (d, s)
    print(f"shift {best[1]:.2f} (mean abs diff {best[0]:.2f})")


if __name__ == "__main__":
    main()
