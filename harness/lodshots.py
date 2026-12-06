#!/usr/bin/env python3
"""Picture evidence of the impostors (pzopt.Lod, mc-lod 2026-12-05) from an in-game capture of an alternating run.

    harness/lodshots.py <run> [--png DIR] [--black 3]

The run: `--prop lodImpostors=true --prop devGtAlternate=<ms> --prop devGtAlternateKeys=lodImpostors --prop devCapture=...`
(wrapped runs cannot record the screen). Every captured frame is put in the alternation's on or off half by its epoch ms
(console "gt ab: alternating every N ms from epoch_ms T"); frames within 60 ms of a switch are left out (the render thread
lags). Prints per half: frames, the share of black pixels (all channels <= --black) of the whole frame and of the four corner
regions (a sixth of the width, a third of the height: where the chunk grid ends at the widest zoom), and the mean luma.
--png writes the frame nearest the middle of the window of each half (and their difference) for a look.
"""
import argparse
import os
import re
import sys

import numpy as np

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "ppl"))
from capture import load  # noqa: E402


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("run")
    ap.add_argument("--png")
    ap.add_argument("--black", type=int, default=3)
    ap.add_argument("--plain", action="store_true", help="the run had --prop devGtAbba=false (on, off, on, off)")
    a = ap.parse_args()
    per = t0 = None
    for line in open(os.path.join(a.run, "console.txt"), errors="replace"):
        m = re.search(r"gt ab: alternating every (\d+) ms from epoch_ms (\d+)", line)
        if m:
            per, t0 = int(m.group(1)), int(m.group(2))
    if per is None:
        sys.exit("no alternation in the console")
    abba = not a.plain
    frames, stamps = load(a.run)
    n, h, w, _ = frames.shape
    cw, ch = w // 6, h // 3
    halves = {True: [], False: []}
    for i in range(n):
        ph = (int(stamps[i]) - t0) % per
        if ph < 60 or ph > per - 60:
            continue
        k = (int(stamps[i]) - t0) // per
        on = (((k + 1) >> 1) & 1) == 0 if abba else k % 2 == 0  # GtAb: ABBA by default (on, off, off, on, ...)
        f = frames[i].astype(np.int16)
        blk = (f <= a.black).all(axis=2)
        corners = np.concatenate([blk[:ch, :cw].ravel(), blk[:ch, -cw:].ravel(), blk[-ch:, :cw].ravel(), blk[-ch:, -cw:].ravel()])
        luma = (0.2126 * f[..., 0] + 0.7152 * f[..., 1] + 0.0722 * f[..., 2]).mean()
        halves[on].append((i, blk.mean() * 100, corners.mean() * 100, luma))
    print(f"{os.path.basename(a.run.rstrip('/'))}: {n} frames {w}x{h}, alternation {per} ms")
    for on in (True, False):
        v = halves[on]
        if not v:
            print(f"  {'on ' if on else 'off'}: no frames")
            continue
        b = np.array([x[1] for x in v])
        c = np.array([x[2] for x in v])
        lu = np.array([x[3] for x in v])
        print(f"  {'on ' if on else 'off'}: {len(v):4d} frames  black {b.mean():6.2f} % of the frame (p90 {np.percentile(b, 90):6.2f})"
              f"  corners black {c.mean():6.2f} %  mean luma {lu.mean():6.1f}")
    if a.png and halves[True] and halves[False]:
        from PIL import Image
        os.makedirs(a.png, exist_ok=True)
        mid = n // 2
        pick = {on: min(halves[on], key=lambda x: abs(x[0] - mid))[0] for on in (True, False)}
        for on, i in pick.items():
            Image.fromarray(frames[i]).save(os.path.join(a.png, f"{'on' if on else 'off'}-{i}.png"))
        d = np.abs(frames[pick[True]].astype(np.int16) - frames[pick[False]].astype(np.int16)).sum(axis=2)
        Image.fromarray(np.clip(d, 0, 255).astype(np.uint8)).save(os.path.join(a.png, "diff.png"))
        print(f"  png: {a.png} (frames {pick[True]} on, {pick[False]} off)")


if __name__ == "__main__":
    main()
