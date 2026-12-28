#!/usr/bin/env python3
"""The planes of the game's roof glass, for pzopt.RoofGlass: every roof sprite with see-through glass (alpha 102 in roofs_02, roofs_30_04,
roofs_shallow_01), its face(s) z = c + a x + b y (levels, squares from the square's north corner) out of the depth map it draws with.
Two faces: '<' the lower of the two planes (a hip), '>' the higher (a valley). usage: planes.py SPRITEDIR(census.py's) > table"""
import sys, glob, os
H = os.path.dirname(os.path.abspath(__file__))
sys.path[:0] = [os.path.join(H, "..", "props"), os.path.join(H, "..", "mirrors")]
import numpy as np, masks
from PIL import Image
A = masks.assignments()

def fit(x, y, z):
    M = np.stack([x, y, np.ones(len(x))], 1); return np.linalg.lstsq(M, z, rcond=None)[0]

def clean(c, x, y, z):  # the faces fall along one axis: the small other slope of the shallow roofs is noise of their depth map
    a, b = c[0], c[1]
    if abs(a) < 0.03: a = 0.0
    if abs(b) < 0.03: b = 0.0
    return np.array([a, b, np.median(z - a * x - b * y)])

def key(p):
    a, b = os.path.basename(p)[:-4].rsplit("_", 1); return a, int(b)

bad = []; shapes = {}
def shape(x, y):  # the glass in the square seen from above, a 6 x 6 mask: tiles that share it and their slopes share their water
    h = np.histogram2d(np.clip(x, 0, .999), np.clip(y, 0, .999), bins=6, range=((0, 1), (0, 1)))[0]; k = (h > h.max() * 0.3).tobytes(); return shapes.setdefault(k, len(shapes))
for p in sorted(glob.glob(sys.argv[1] + "/*.png"), key=key):
    n = os.path.basename(p)[:-4]; im = np.asarray(Image.open(p))[..., 3]; g = (im > 90) & (im < 115)
    d = masks.depth_tile(n)
    if d is None: d = masks.depth_tile(A.get(n))
    Y, X = np.nonzero(g & (d >= 0)); u = (X + .5 - 64) / 64; v = (Y + .5 - 192) / 32; w = 4 * (1 - d[Y, X])
    z = (w - v) / 8; s = v + 6 * z; x = (s + u) / 2; y = (s - u) / 2
    c = clean(fit(x, y, z), x, y, z); r = z - c[0] * x - c[1] * y - c[2]
    if np.percentile(abs(r), 97) < 0.03:
        print(n, shape(x, y), *("%.3f" % t for t in c)); continue
    best = None
    for ax in ((1, 1), (1, -1), (2, 1), (1, 2), (1, 0), (0, 1), (2, -1), (1, -2)):  # split along a line, two planes, a few rounds
        q = ax[0] * x + ax[1] * y; side = q > np.median(q)
        for _ in range(25):
            if side.sum() < 60 or (~side).sum() < 60: break
            c1, c2 = fit(x[side], y[side], z[side]), fit(x[~side], y[~side], z[~side])
            e1, e2 = abs(z - c1[0] * x - c1[1] * y - c1[2]), abs(z - c2[0] * x - c2[1] * y - c2[2]); side = e1 < e2
        else:
            c1, c2 = clean(c1, x[side], y[side], z[side]), clean(c2, x[~side], y[~side], z[~side])
            z1, z2 = c1[0] * x + c1[1] * y + c1[2], c2[0] * x + c2[1] * y + c2[2]
            for op, zz in (("<", np.minimum(z1, z2)), (">", np.maximum(z1, z2))):
                e = np.percentile(abs(zz - z), 95)
                if best is None or e < best[0]: best = (e, op, c1, c2)
    if best and best[0] < 0.03: print(n, shape(x, y), *("%.3f" % t for t in best[2]), best[1], *("%.3f" % t for t in best[3]))
    else: bad.append((n, best and round(float(best[0]), 3)))
print("left out", len(bad), bad, file=sys.stderr)
