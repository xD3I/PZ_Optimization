#!/usr/bin/env python3
"""Vertical slits in swaying trees (foliageSway at the edges of chunk textures, 2026-12-27): straight one-pixel-wide vertical
edges in a devCapture (scale 100). Leaves have none; a slit is bounded by one along a chunk texture's edge.
Usage: seam-slits.py <run>... [--min 24] [--thr 24] [--step 512] [--phase 0] [--png out.png [--frame N]] : per frame the px of such edges
and the columns, then the px at the texture edges alone (columns phase + k * step, step = 512 / zoom) and at 7 other phases (the control)."""
import os, sys
import numpy as np
a = sys.argv[1:]
val = {"--min": 24, "--thr": 24, "--png": "", "--frame": -1, "--step": 512.0, "--phase": 0.0}
runs = []
i = 0
while i < len(a):
    if a[i] in val:
        val[a[i]] = type(val[a[i]])(a[i + 1]); i += 2
    else:
        runs.append(a[i]); i += 1
def frames(run):
    cap = os.path.join(run, "capture")
    L = open(os.path.join(cap, "index.txt")).read().split("\n")
    hdr = dict(kv.split("=") for kv in L[0].split())
    w, h = int(hdr["w"]), int(hdr["h"])
    d = np.memmap(os.path.join(cap, "frames.rgba"), dtype=np.uint8, mode="r")
    return d[: d.size // (w * h * 4) * w * h * 4].reshape(-1, h, w, 4)
def edges(f):
    """(x, y0, y1) of every vertical run of at least --min px where the pixel right of the column differs by --thr or more."""
    g = f[::-1, :, :3].astype(np.int16)
    e = (np.abs(g[:, 1:] - g[:, :-1]).max(axis=2) >= val["--thr"]).astype(np.int32)
    run = np.zeros(e.shape[1], np.int32); out = []
    for y in range(e.shape[0] + 1):
        row = e[y] if y < e.shape[0] else np.zeros_like(run)
        for x in np.nonzero((row == 0) & (run >= val["--min"]))[0]:
            out.append((int(x) + 1, y - int(run[x]), y))
        run = (run + 1) * row
    return out
for r in runs:
    f = frames(r); tot = []; at = np.zeros(8, int)
    for i in range(len(f)):
        es = edges(f[i]); tot.append(sum(b - t for _, t, b in es))
        for x, t, b in es:
            q = (x - val["--phase"]) / val["--step"] % 1.0 * 8.0
            if min(q % 1.0, 1.0 - q % 1.0) * val["--step"] / 8.0 <= 1.01: at[int(round(q)) % 8] += b - t
        if i == (val["--frame"] if val["--frame"] >= 0 else 0):
            es.sort(key=lambda q: q[1] - q[2]); print("  frame", i, "longest:", es[:12])
            if val["--png"]:
                from PIL import Image
                im = np.ascontiguousarray(f[i][::-1, :, :3]); Image.fromarray(im).save(val["--png"])
    print(os.path.basename(r.rstrip("/")), "frames", len(f), "px of straight edges per frame:", tot)
    print("   at the texture edges:", at[0], "px over all frames; at the other phases:", at[1:].tolist())
