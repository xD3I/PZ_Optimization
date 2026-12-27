#!/usr/bin/env python3
"""A devKeepFilm reel (capture/keepfilm-<w>x<h>.rgba: the kept picture and the usual composite of the same frame, pair by pair): how far apart they are, how sharp and how
restless each is (the same measures for both, so only their ratio counts), and with --out FILE both beside each other (left: the usual composite, right: the kept picture) as a
raw rgb24 film for ffmpeg. Usage: keepfilm.py <run> [--out film.rgb] [--png DIR]"""
import glob, os, re, sys
import numpy as np
run = sys.argv[1]
arg = lambda n: sys.argv[sys.argv.index(n) + 1] if n in sys.argv else None
f = glob.glob(run + "/capture/keepfilm-*.rgba")[0]
w, h = map(int, re.findall(r"(\d+)x(\d+)\.rgba", f)[0])
t = np.array([float(x) for x in open(run + "/capture/keepfilm.txt")])
F = np.memmap(f, np.uint8, "r").reshape(-1, 2, h, w, 4)
n = len(F)
e8 = e2 = lit = le8 = 0
sharp, move, mean = np.zeros(2), np.zeros(2), np.zeros(2)
last = None
D = []
for i in range(n):
    p = F[i, :, ::-1, :, :3].astype(np.int16)
    d = np.abs(p[0] - p[1]).max(2)
    m = p.max(axis=(0, 3)) > 8
    e8 += (d > 8).mean(); e2 += (d > 2).mean(); lit += m.mean(); le8 += (d > 8)[m].mean() if m.any() else 0
    g = p[..., 1].astype(np.float32)
    mean += g.mean((1, 2))
    sharp += np.abs(4 * g[:, 1:-1, 1:-1] - g[:, :-2, 1:-1] - g[:, 2:, 1:-1] - g[:, 1:-1, :-2] - g[:, 1:-1, 2:]).mean((1, 2))
    if last is not None:
        c = np.abs(g - last)
        move += c.mean((1, 2))
        D.append(c[:, :h // 40 * 40, :w // 40 * 40].reshape(2, h // 40, 40, w // 40, 40).mean((2, 4)))
    last = g
print("%s: %d pairs of %dx%d, %.1f ms apart (median); lit %.1f %%" % (os.path.basename(run.rstrip("/")), n, w, h, np.median(np.diff(t)), lit / n * 100))
print("  same frame, kept against usual: >2 %.2f %%, >8 %.2f %%, >8 of the lit pixels %.2f %%" % (e2 / n * 100, e8 / n * 100, le8 / n * 100))
print("  kept / usual: brightness %.4f, sharpness %.4f, change from frame to frame %.4f" % tuple(x[0] / x[1] for x in (mean, sharp, move)))
D = np.array(D)
for k, name in enumerate(("kept", "usual")):
    d = D[:, k].reshape(len(D), -1); a = d.mean(0); d = d[:, a > 0.35 * np.median(a[a > 0.05])] if (a > 0.05).any() else d; a = d.mean(0)
    print("  %-5s: at rest %.0f %% of the frames, jumps %.1f a second, swing %.2f" % (name, 100 * (d < 0.25 * a).mean(), (d > 3 * a).mean() * 1000 / np.median(np.diff(t)), (d.std(0) / a).mean()))
if arg("--out"):
    with open(arg("--out"), "wb") as o:
        for i in range(n):
            o.write(np.hstack([F[i, 1, ::-1, :, :3], np.full((h, 8, 3), 255, np.uint8), F[i, 0, ::-1, :, :3]]).tobytes())
    print("  film: %dx%d rgb24, %.2f fps" % (2 * w + 8, h, 1000 / np.diff(t).mean()))
if arg("--png"):
    from PIL import Image
    os.makedirs(arg("--png"), exist_ok=True)
    for i in (n // 3, 2 * n // 3):
        a, b = F[i, 1, ::-1, :, :3], F[i, 0, ::-1, :, :3]
        x = np.minimum(np.abs(a.astype(np.int16) - b).max(2) * 8, 255).astype(np.uint8)
        Image.fromarray(np.hstack([a, b, np.repeat(x[:, :, None], 3, 2)])).save("%s/%s-%d.png" % (arg("--png"), os.path.basename(run.rstrip("/")), i))
