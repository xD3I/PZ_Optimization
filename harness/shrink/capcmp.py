#!/usr/bin/env python3
"""devCapture frames of a run with devChunkShrinkAlternate: the half-size side against the full-size side, and each side against itself.
Usage: capcmp.py <run> [--png DIR]      two runs: capcmp.py <run A> --with <run B>   (medians of all frames; both camera still)
Prints the mean difference (max channel, of 255) and the share of pixels more than 1 / 2 / 8 / 24 steps off."""
import os, sys
import numpy as np


def load(run):
    cap = os.path.join(run, "capture")
    L = open(os.path.join(cap, "index.txt")).read().split("\n")
    hdr = dict(kv.split("=") for kv in L[0].split())
    w, h = int(hdr["w"]), int(hdr["h"])
    rows = [l.split() for l in L[1:] if l.strip()]
    d = np.memmap(os.path.join(cap, "frames.rgba"), dtype=np.uint8, mode="r")
    n = min(len(rows), d.size // (w * h * 4))
    return d[: n * w * h * 4].reshape(n, h, w, 4), [r[2].split("=")[1] if len(r) > 2 else "all" for r in rows[:n]]


def med(f, k):
    return np.median(np.stack([f[i, :, :, :3] for i in k]), 0).astype(np.float32)


def show(name, a, b):
    s = a - b
    e = np.abs(s).max(2)
    print("  %-12s mean %.3f  >1 %.3f%%  >2 %.3f%%  >8 %.4f%%  >24 %.4f%%  max %d  signed %+.4f" % (name, e.mean(), *[(e > t).mean() * 100 for t in (1, 2, 8, 24)], e.max(), s.mean()))
    return e


a = sys.argv
f, m = load(a[1])
print(os.path.basename(a[1].rstrip("/")), f.shape, {k: m.count(k) for k in set(m)})
if "--with" in a:
    g, _ = load(a[a.index("--with") + 1])
    A, B = med(f, range(1, len(f))), med(g, range(1, len(g)))
    e = show("A-B", A, B)
else:
    S = [i for i in range(1, len(f)) if m[i] == "fast"]
    F = [i for i in range(1, len(f)) if m[i] == "stock"]
    A, B = med(f, S), med(f, F)
    e = show("small-full", A, B)
    show("full-full", med(f, F[0::2]), med(f, F[1::2]))
    show("small-small", med(f, S[0::2]), med(f, S[1::2]))
if "--png" in a:
    from PIL import Image
    o = a[a.index("--png") + 1]
    os.makedirs(o, exist_ok=True)
    h, w = e.shape
    y, x = np.unravel_index(np.argmax(np.add.reduceat(np.add.reduceat(np.minimum(e, 30), np.arange(0, h, 240), 0), np.arange(0, w, 320), 1)), ((h + 239) // 240, (w + 319) // 320))
    y, x = min(y * 240, h - 480), min(x * 320, w - 640)
    up = lambda p: Image.fromarray(np.flipud(np.clip(p, 0, 255).astype(np.uint8)))
    up(np.minimum(e * 16, 255)).resize((1600, 1600 * h // w)).save(o + "/diff16.png")
    up(A).resize((1600, 1600 * h // w)).save(o + "/a.png")
    c = np.concatenate([A[y:y + 480, x:x + 640], B[y:y + 480, x:x + 640], np.repeat(np.minimum(e[y:y + 480, x:x + 640, None] * 8, 255), 3, 2)], 1)
    up(c).save(o + "/worst.png")
    print("  worst tile at x", x, "y", y, "(from below)")
