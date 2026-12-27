#!/usr/bin/env python3
"""Reads a pzopt.FrameCapture sequence (<run>/capture/frames.rgba + index.txt).

    capture.py <run> [--png DIR] [--every N] [--crop x0,y0,x1,y1]

Prints the temporal metrics of the sequence: per frame the pixels whose luminance jumps by more than 24/255 against the
previous frame (the "hard jump" count used for the blocky-light work: a light that moves in square steps or re-bakes
chunk by chunk jumps; a smoothly moving one does not), their mean and p90, and the mean absolute luminance change.
"""
import argparse
import os
import sys

import numpy as np

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
import runio  # noqa: E402


def load(run, mapped=False):
    d = os.path.join(run, "capture")
    lines = open(os.path.join(d, "index.txt")).read().split("\n")
    head = dict(kv.split("=") for kv in lines[0].split())
    w, h = int(head["w"]), int(head["h"])
    stamps = [int(x) for x in lines[1:] if x.strip()]
    film = os.path.join(d, "frames.rgba")
    raw = np.memmap(film, np.uint8, "r") if mapped and os.path.getsize(film) else np.fromfile(film, dtype=np.uint8)
    n = min(len(stamps), raw.size // (w * h * 4))
    frames = raw[: n * w * h * 4].reshape(n, h, w, 4)[:, ::-1, :, :3]
    return frames, np.array(stamps[:n])


def lum(f):
    return f[..., 0] * 0.299 + f[..., 1] * 0.587 + f[..., 2] * 0.114


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("run")
    ap.add_argument("--png")
    ap.add_argument("--every", type=int, default=10)
    ap.add_argument("--crop")
    a = ap.parse_args()
    frames, stamps = load(a.run, mapped=runio.lib() is not None)
    box = (0, 0, frames.shape[2], frames.shape[1])
    full = frames.shape
    if a.crop:
        x0, y0, x1, y1 = map(int, a.crop.split(","))
        frames = frames[:, y0:y1, x0:x1]
        box = slice(x0, x1).indices(full[2])[:2] + slice(y0, y1).indices(full[1])[:2]
        box = (box[0], box[2], box[1] - box[0], box[3] - box[2])
    # natively a frame at a time (a 600 MB film: 8.5 s and 4 GB otherwise); the sum of |change| is added up in numpy's order
    fast = runio.jumps(os.path.join(a.run, "capture", "frames.rgba"), len(frames), full[2], full[1], *box)
    if fast:
        jumps = np.frombuffer(fast[0], np.int64)
        change = np.float32(np.float32(fast[1]) / np.intp(jumps.size * box[2] * box[3]))  # as ndarray.mean() divides
    else:
        L = lum(frames.astype(np.float32))
        d = np.abs(np.diff(L, axis=0))
        jumps = (d > 24).reshape(len(d), -1).sum(1)
        change = d.mean()
    dt = np.diff(stamps)
    print(f"{len(frames)} frames {frames.shape[2]}x{frames.shape[1]}, {1000 / max(dt.mean(), 1):.1f} fps captured; hard jumps/frame mean {jumps.mean():.0f} "
          f"p90 {np.percentile(jumps, 90):.0f} max {jumps.max()}; mean |dL| {change:.3f}")
    if a.png:
        from PIL import Image
        os.makedirs(a.png, exist_ok=True)
        for i in range(0, len(frames), a.every):
            Image.fromarray(frames[i]).save(os.path.join(a.png, f"f{i:04d}.png"))


if __name__ == "__main__":
    main()
