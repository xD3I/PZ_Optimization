#!/usr/bin/env python3
"""A light switched on must not make anything darker: lightadds.py RUN [--png OUT] [--thresh 14]

RUN: a still devCapture run with --flag torch_toggle=S (torch=on) or headlights_toggle=S. Compares the last frame before each
toggle with the last one before the next: pixels darker with the light on than off (a mean of all on / off frames, 3x3 blocks),
pixels brighter, and the same between two halves of the off frames (the scene's own motion)."""
import argparse, re, sys
from pathlib import Path
import numpy as np
from PIL import Image

a = argparse.ArgumentParser(); a.add_argument("run"); a.add_argument("--png"); a.add_argument("--thresh", type=float, default=14); a.add_argument("--settle", type=int, default=900)
o = a.parse_args(); r = Path(o.run); idx = (r / "capture/index.txt").read_text().splitlines()
m = re.search(r"w=(\d+) h=(\d+)", " ".join(idx[:3])); w, h = int(m[1]), int(m[2])
f = np.memmap(r / "capture/frames.rgba", np.uint8, "r"); n = f.size // (w * h * 4); f = f[: n * w * h * 4].reshape(n, h, w, 4)
ms = [int(re.search(r"\b(1[678]\d{11})\b", l)[1]) for l in idx if re.search(r"\b1[678]\d{11}\b", l)][-n:]
t = [(int(x[1]), x[0] == "on") for x in re.findall(r"(?:torch|car lights) toggled (on|off) epoch_ms=(\d+)", (r / "console.txt").read_text(errors="replace"))]
if not t or len(ms) < n: sys.exit(f"{r.name}: {len(t)} toggles, {len(ms)} times for {n} frames")
on, off = [], []
for i, x in enumerate(ms):
    last = [q for q in t if q[0] <= x]
    state, since = (last[-1][1], x - last[-1][0]) if last else (not t[0][1], 99999)
    if since >= o.settle and not any(0 < q[0] - x < 60 for q in t): (on if state else off).append(i)
def mean(ks): return sum(np.asarray(f[k][::-1, :, :3], np.float32) for k in ks) / len(ks)
def blocks(d): return d[: h // 3 * 3, : w // 3 * 3].reshape(h // 3, 3, w // 3, 3).mean((1, 3))
if len(on) < 1 or len(off) < 2: sys.exit(f"{r.name}: {len(on)} on, {len(off)} off frames")
A, B = mean(on), mean(off); L = np.array([.299, .587, .114], np.float32)
d = blocks((A - B) @ L); z = blocks((mean(off[::2]) - mean(off[1::2])) @ L)
print(f"{r.name}: on {len(on)} off {len(off)} frames | darker with the light on {100 * (d < -o.thresh).mean():.3f} % (worst {d.min():.0f}) | brighter {100 * (d > o.thresh).mean():.2f} % | the scene's own {100 * (abs(z) > o.thresh).mean():.3f} %")
if o.png:
    D = np.repeat(np.repeat(np.stack([np.clip(-d * 4, 0, 255), np.clip(d * 4, 0, 255), 0 * d], -1), 3, 0), 3, 1)
    Image.fromarray(np.concatenate([B[: D.shape[0], : D.shape[1]], A[: D.shape[0], : D.shape[1]], D], 1).astype(np.uint8)).save(o.png)
