#!/usr/bin/env python3
"""The pictures of devKeepCheck + devKeepDump (capture/keep-<n>-{kept,full}.rgba) compared: numbers a frame, and with --png DIR the
two and their difference (x 8) as a downscaled overview and as a 1:1 crop round the worst place. Usage: keepdiff.py <run> [--png DIR] [--size WxH] [--crop N]"""
import glob, os, re, sys
import numpy as np
from PIL import Image
run = sys.argv[1]
arg = lambda n, d: sys.argv[sys.argv.index(n) + 1] if n in sys.argv else d
w, h = map(int, arg("--size", "5120x2160").split("x"))
cs = int(arg("--crop", 640))
out = arg("--png", None)
for f in sorted(glob.glob(os.path.join(run, "capture", "keep-*-kept.rgba")), key=lambda x: int(re.findall(r"keep-(\d+)", x)[0])):
    n = re.findall(r"keep-(\d+)", f)[0]
    a, b = (np.fromfile(p, np.uint8).reshape(h, w, 4)[::-1, :, :3] for p in (f, f.replace("-kept", "-full")))
    e = np.abs(a.astype(np.int16) - b).max(axis=2)
    t = (e > 8)[: h // 64 * 64, : w // 64 * 64].reshape(h // 64, 64, w // 64, 64).sum(axis=(1, 3))
    y, x = np.unravel_index(t.argmax(), t.shape)
    print("%s: differ %.3f%% >2 %.3f%% >8 %.4f%% >32 %.4f%% max %d mean signed %.4f; worst tile %d,%d (%d px > 8)"
          % (n, (e > 0).mean() * 100, (e > 2).mean() * 100, (e > 8).mean() * 100, (e > 32).mean() * 100, e.max(), (a.astype(np.float32) - b).mean(), x * 64, y * 64, t.max()))
    if out:
        os.makedirs(out, exist_ok=True)
        x0, y0 = min(max(x * 64 + 32 - cs // 2, 0), w - cs), min(max(y * 64 + 32 - cs // 2, 0), h - cs)
        d = np.minimum(e * 8, 255).astype(np.uint8)
        Image.fromarray(np.vstack([a[::4, ::4], np.repeat(d[::4, ::4, None], 3, 2)])).save("%s/%s-over.png" % (out, n))
        s = np.s_[y0:y0 + cs, x0:x0 + cs]
        Image.fromarray(np.hstack([a[s], b[s], np.repeat(d[s][:, :, None], 3, 2)])).save("%s/%s-crop.png" % (out, n))
