#!/usr/bin/env python3
"""The lower edges of the game's sloped roof tiles, for pzopt.RoofDrips: which way a tile falls (E, S: the sides that are seen), where in the square
its edge lies, how high (levels), over which part of the square; out of the depth map it draws with. usage: eaves.py > table"""
import sys, os, re, collections
H = os.path.dirname(os.path.abspath(__file__))
sys.path[:0] = [os.path.join(H, "..", "props"), os.path.join(H, "..", "mirrors"), os.path.join(H, "..", "roofs")]
import numpy as np, masks
from covered import PROPS
A = masks.assignments()
rows = collections.defaultdict(dict)
for n in PROPS:
    m = re.fullmatch(r"(roofs_\d\d|roofs_30_\d\d|roofs_shallow_\d\d)_(\d+)", n)
    if not m: continue
    d = masks.depth_tile(n)
    if d is None or not (d >= 0).any(): d = masks.depth_tile(A.get(n)) if A.get(n) else None
    if d is None: continue
    Y, X = np.nonzero(d >= 0); u = (X + .5 - 64) / 64; v = (Y + .5 - 192) / 32; w = 4 * (1 - d[Y, X])
    if len(Y) < 60: continue
    z = (w - v) / 8; s = v + 6 * z; x = (s + u) / 2; y = (s - u) / 2; out = []
    for side, p, q in (("E", x, y), ("S", y, x)):
        e = np.percentile(p, 99); a = p > e - .12; b = (p > e - .5) & (p < e - .3)
        if a.sum() < 25 or b.sum() < 25: continue
        q0, q1 = np.percentile(q[a], 2), np.percentile(q[a], 98); b &= (q > q0) & (q < q1)
        if b.sum() < 20: continue
        k = np.polyfit(p[a | b], z[a | b], 1); r = np.percentile(abs(z[a | b] - np.polyval(k, p[a | b])), 80)
        if -.6 < k[0] < -.06 and r < .05 and q1 - q0 > .3: out.append("%s %.2f %.2f %.2f %.2f %.2f" % (side, e, np.polyval(k, e), max(0, q0), min(1, q1), k[0]))
    if out: rows[m[1]][int(m[2])] = out
fam = lambda s: "roofs_30" if s.startswith("roofs_30") else "roofs_shallow" if "shallow" in s else "roofs"
by = collections.defaultdict(lambda: collections.defaultdict(collections.Counter))
for s in rows:
    for i, o in rows[s].items(): by[fam(s)][i][" | ".join(o)] += 1
for f in by:
    for i in sorted(by[f]):
        c = by[f][i]; print(f, i, c.most_common(1)[0][0], "" if len(c) == 1 else "# %d of %d" % (c.most_common(1)[0][1], sum(c.values())))
print({s: len(r) for s, r in rows.items()}, file=sys.stderr)
