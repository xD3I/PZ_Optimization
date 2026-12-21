#!/usr/bin/env python3
"""Picture parity of visConeFast: a devCapture of a still camera with devVisConeAlternate (index lines
"<epoch_ms> <swap> viscone=fast|stock"). Compares each frame with its successor: fast/stock pairs against same-mode pairs
(the scene's own frame-to-frame noise: wind, water, idle animation). Prints per pair kind the mean / max count of pixels
that differ (any channel > tol) and the max channel difference; --png DIR writes the worst cross pair's diff.
Usage: parity.py <run> [--tol 0] [--png DIR]"""
import argparse, os, sys
import numpy as np

ap = argparse.ArgumentParser()
ap.add_argument("run")
ap.add_argument("--tol", type=int, default=0)
ap.add_argument("--png")
ap.add_argument("--skip", type=int, default=2)
a = ap.parse_args()
cap = os.path.join(a.run, "capture")
lines = open(os.path.join(cap, "index.txt")).read().split("\n")
hdr = dict(kv.split("=") for kv in lines[0].split())
w, h = int(hdr["w"]), int(hdr["h"])
rows = [l.split() for l in lines[1:] if l.strip()]
modes = [r[2].split("=")[1] if len(r) > 2 else "?" for r in rows]
data = np.memmap(os.path.join(cap, "frames.rgba"), dtype=np.uint8, mode="r")
n = min(len(rows), data.size // (w * h * 4))
frames = data[: n * w * h * 4].reshape(n, h, w, 4)
stats = {}
worst = None
# pixels that change between two frames of the same mode anywhere in the capture: the scene's own motion (wind, water)
noise = np.zeros((h, w), bool)
for i in range(a.skip, n - 1):
    if modes[i] == modes[i + 1]:
        noise |= np.abs(frames[i, :, :, :3].astype(np.int16) - frames[i + 1, :, :, :3].astype(np.int16)).max(axis=2) > a.tol
outside = []
for i in range(a.skip, n - 1):
    f0 = frames[i, :, :, :3].astype(np.int16)
    f1 = frames[i + 1, :, :, :3].astype(np.int16)
    d = np.abs(f0 - f1).max(axis=2)
    cnt = int((d > a.tol).sum())
    kind = "cross" if modes[i] != modes[i + 1] else "same-" + modes[i]
    if kind == "cross":
        outside.append(int(((d > a.tol) & ~noise).sum()))
    s = stats.setdefault(kind, [])
    s.append((cnt, int(d.max()), i))
    if kind == "cross" and (worst is None or cnt > worst[0]):
        worst = (cnt, i, d)
for k, s in sorted(stats.items()):
    c = np.array([x[0] for x in s])
    m = np.array([x[1] for x in s])
    print("%-12s pairs=%3d diff_px mean=%8.1f median=%7.0f max=%7d | max channel diff mean=%5.1f max=%3d" % (k, len(s), c.mean(), np.median(c), c.max(), m.mean(), m.max()))
print("noise mask %d px (%.3f %%); cross pairs: px differing outside it mean=%.1f max=%d" % (noise.sum(), 100.0 * noise.sum() / noise.size, np.mean(outside) if outside else 0, max(outside) if outside else 0))
print("modes:", {m: modes.count(m) for m in set(modes)}, "frames", n, "size", w, h)
if a.png and worst:
    from PIL import Image
    os.makedirs(a.png, exist_ok=True)
    cnt, i, d = worst
    Image.fromarray(np.flipud((np.minimum(d * 16, 255)).astype(np.uint8))).save(os.path.join(a.png, "worst-diff-%d.png" % i))
    Image.fromarray(np.flipud(frames[i, :, :, :3])).save(os.path.join(a.png, "frame-%d-%s.png" % (i, modes[i])))
    Image.fromarray(np.flipud(frames[i + 1, :, :, :3])).save(os.path.join(a.png, "frame-%d-%s.png" % (i + 1, modes[i + 1])))
    print("worst cross pair", i, cnt, "->", a.png)
