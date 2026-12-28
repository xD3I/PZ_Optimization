#!/usr/bin/env python3
"""Histogram of the per-pixel difference (max channel) between neighbouring devCapture frames, new vs old path
(devFinishAlternate) against the same path. Usage: capdiff.py <run> [--png DIR]"""
import os, sys
import numpy as np
run = sys.argv[1]
cap = os.path.join(run, "capture")
L = open(os.path.join(cap, "index.txt")).read().split("\n")
hdr = dict(kv.split("=") for kv in L[0].split())
w, h = int(hdr["w"]), int(hdr["h"])
rows = [l.split() for l in L[1:] if l.strip()]
mode = [r[2].split("=")[1] for r in rows]
swap = [int(r[1]) for r in rows]
d = np.memmap(os.path.join(cap, "frames.rgba"), dtype=np.uint8, mode="r")
n = min(len(rows), d.size // (w * h * 4))
f = d[: n * w * h * 4].reshape(n, h, w, 4)
acc = {}
for i in range(1, n - 1):
    a, b = f[i, :, :, :3].astype(np.int16), f[i + 1, :, :, :3].astype(np.int16)
    e = np.abs(a - b).max(axis=2)
    k = "cross" if mode[i] != mode[i + 1] else "same-" + mode[i]
    acc.setdefault(k, []).append(np.bincount(np.minimum(e, 40).ravel(), minlength=41) / e.size * 100)
    s = (b.astype(np.float32) - a).mean()
    print(i, mode[i], "->", mode[i + 1], "swaps", swap[i + 1] - swap[i], "mean signed %.4f" % s, "max", e.max(), ">1: %.4f%%" % ((e > 1).mean() * 100), ">2: %.4f%%" % ((e > 2).mean() * 100))
    if "--png" in sys.argv and k == "cross" and not acc.get("saved"):
        acc["saved"] = [np.zeros(41)]
        from PIL import Image
        o = sys.argv[sys.argv.index("--png") + 1]; os.makedirs(o, exist_ok=True)
        Image.fromarray(np.flipud(np.minimum(e * 40, 255).astype(np.uint8))).resize((1600, 675)).save(o + "/diff.png")
        for j in (i, i + 1):
            Image.fromarray(np.flipud(f[j, :, :, :3])).resize((1600, 675)).save(o + "/%s.png" % mode[j])
for k, v in acc.items():
    m = np.mean(v, axis=0)
    print(k, len(v), "0:%.2f%% 1:%.2f%% 2:%.3f%% 3-5:%.3f%% 6+:%.3f%%" % (m[0], m[1], m[2], m[3:6].sum(), m[6:].sum()))
