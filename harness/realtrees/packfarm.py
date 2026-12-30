#!/usr/bin/env python3
"""Real crops of the player's plots (vegetation_farming_01, _01b, _02, vegetation_gardening_01): every growth stage traced from its picture. The mounds are ridges as wide as the picture's; what grows on them is taken apart
into patches of one colour (a leaf, a fruit, a head) and thin lines (stalks, blades, stakes), each a small folded leaf or a strip standing over its row, in the colours the picture has there.
Unhealthy, dying and dead are the same plant: a tint per state, on the parts whose colour changes in the game's pictures, and the parts those pictures no longer have go. Trampled plots keep the game's picture.

usage: packfarm.py PNGDIR OUTDIR [number ...]   writes OUTDIR/farm.bin and OUTDIR/compare.png; a number: sheet * 200 + the picture's (sheets as SHEETS)
Vertices as packplants.py's, but aUv: the colour (sqrt(c / 2) in 7 bits: r << 7 | g, b), aAux.z how much of the state's tint it takes, aPos.w .1 + .2 x the states before the last it is there in.
A model's seasons 0-3 = the states' tint and fullness (.8 .6 .4 .2), 5 = how much it bends.
"""
import os, sys, zlib, struct
import numpy as np
from PIL import Image
from scipy import ndimage as N
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import pack as K, packcrop as C, packplants as F, packvines as V_, glview as G, croprows as R_, cropplants as P_, cropkinds as KI
PZ, FOOT, un = C.PZ, F.FOOT, C.un
SHEETS = ["farming_%s01", "farming_%s01b", "farming_%s02", "gardening_%s01"]; STATES = ["", "unhealthy_", "dying_", "dead_"]
KEY = un(np.array(G.TONE["key"])); TOWARDS = np.array([32 / 2, 32 / 2, 0]) ; FULL = [.8, .6, .4, .2]

def load(png, n, state=0):
    f = f"{png}/vegetation_{SHEETS[n // 200] % STATES[state]}_{n % 200}.png"; return np.asarray(Image.open(f).convert("RGBA")).astype(float) if os.path.exists(f) else None

def names(png):
    """dug earth, then the crops as the game's farming tables use the sheets (RealTrees.farm holds the same rule)"""
    return [0, 1, 2, *range(16, 136), *range(200, 336), *[400 + k for k in range(158) if k % 8 < 6], *[600 + k for k in range(22) if k % 8 < 6]]

def at(px, py, h):
    """the place h above the ground under a pixel"""
    a, s = (np.asarray(px, float) - 64) / 64, (np.asarray(py, float) - 224 + np.asarray(h, float) * PZ) / 32; return np.stack(np.broadcast_arrays((s + a) / 2, (s - a) / 2, h), -1)

class Mesh(F.Mesh):
    def __init__(s): super().__init__(); s.c = []
    def put(s, p, n, col, hold, phase, z, w, ln, tri):
        """points whose colour on the screen, in full light, is col"""
        p = np.asarray(p, float); m = len(p); n = un(np.broadcast_to(n, (m, 3)).astype(float)); lit = (.5 + .6 * np.maximum(0, n @ KEY * .7 + .3)) * (1 + (phase * 7.3 % 1 - .5) * .35)
        s.on = w; s.add(p, n, hold, 1., phase, z, ln, tri); s.c += [*np.clip(np.broadcast_to(col, (m, 3)) / 255 / lit[:, None], 0, 1.99)]

def finish(m, size):
    a, i = F.finish(m, size); c = np.round(np.sqrt(np.array(m.c) / 2) * 127).astype(int); a["u"][:, 0] = c[:, 0] << 7 | c[:, 1]; a["u"][:, 1] = c[:, 2]; return a, i

def smooth(pic, mask, r):
    m = mask.astype(float); w = N.gaussian_filter(m, r); return np.stack([N.gaussian_filter(pic[..., k] * m, r) / np.maximum(w, 1e-4) for k in range(3)], 2)

def soil(bare):
    """the mounds of the empty bed: a mask each, stakes left out"""
    al = bare[..., 3] > 128; m = N.binary_opening(al, np.ones((3, 3)), 1); lab, n = N.label(m); rows = []
    for k in range(1, n + 1):
        q = lab == k
        if q.sum() > 60: rows.append(q)
    return al, rows

def ridge(m, q, col, lod, seed):
    """a mound of clods: as wide as the picture's, its colours the picture's, lighter on top"""
    xs = np.nonzero(q.any(0))[0]; n = [17, 9, 5][lod]; X = np.linspace(xs[0], xs[-1], n); T = [[0, .3, .66, 1], [0, .5, 1], [0, .5, 1]][lod]; hs = [[0, .06, .085, .04], [0, .08, .045], [0, .07, .05]][lod]; rng = np.random.default_rng(seed + 40); P, Nn, sc = [], [], []; look = Look(col[q])
    for j, x in enumerate(X):
        if 0 < j < n - 1: x += (rng.random() - .5) * (X[1] - X[0]) * .5
        c = q[:, int(round(x))]; k = int(round(x)) if c.any() else xs[np.abs(xs - x).argmin()]; ys = np.nonzero(q[:, k])[0]; lo, hi = ys[-1] + 1, ys[0]
        for t, h in zip(T, hs):
            r = rng.random(3); y = lo + (hi - lo) * (t + (.16 * (r[0] - .5) if 0 < t < 1 else 0)); P.append(at(x + .5, y, h * (.65 + .7 * r[1]))); Nn.append(un(np.array([.5, .5, .3]) * (1 - t) + np.array([-.1, -.1, 1.]) * t + rng.normal(0, .3, 3))); sc.append(np.clip(.02 + .3 * t + .55 * r[2] + (.13 if (j + round(t * 3)) % 2 else 0), 0, 1))
    k = len(T); tri = []
    for j in range(n - 1):
        for i in range(k - 1):
            a, b, c, d = j * k + i, (j + 1) * k + i, j * k + i + 1, (j + 1) * k + i + 1; tri += [a, b, c, c, b, d] if (i + j) % 2 else [a, b, d, a, d, c]
    c = look(np.array(sc)); mean = c.mean(0); c = np.clip(mean + (c - mean) * 1.55, 6, 255)   # (the corners blend into each other: more contrast than the picture's)
    m.put(P, np.array(Nn), c, 0, .5 / 7.3, 0, .1, .1, tri)

class Bed:
    """one picture taken apart"""
    def __init__(s, png, n, broad=4):
        s.pic = load(png, n); s.n = n; s.al = s.pic[..., 3] > 128; first = n if n < 16 or n % 200 % 8 == 0 else n - n % 200 % 8; bare = load(png, first); bare = s.pic if bare is None else bare; s.bareal, s.rows = soil(bare); tall = max((np.ptp(np.nonzero(q)[0]) for q in s.rows), default=0) > 48; low = load(png, 40) if tall else bare; s.rows = soil(low)[1] if tall else s.rows; soily = np.zeros(s.al.shape, bool)
        for q in s.rows: soily |= q
        diff = np.abs(s.pic[..., :3] - bare[..., :3]).max(2); s.ground = soily & s.al & (diff < 36); s.plant = s.al & ~s.ground & ~(N.binary_dilation(soily) & s.bareal & (diff < 36)); s.plant = s.plant & (N.uniform_filter(s.plant.astype(float), 3) > .23); s.soily = soily; s.bare = bare
        s.stake = s.bareal & ~N.binary_dilation(soily) & N.binary_opening(s.bareal & ~soily, np.ones((9, 1)) if tall else np.ones((9, 9))) if tall else soily * False; near_ = N.binary_dilation(s.stake, np.ones((3, 5))) if tall else soily * False; rail = s.bareal & ~soily & (np.arange(256)[:, None] < np.nonzero(soily)[0].min()) if tall else soily * False; s.stake = s.stake | rail; s.plant &= ~(s.stake & (diff < 45))
        s.earth = smooth(low, soily, .5)
        # the rows' lines on the ground: y = c, x from .. to
        s.lines = []
        for q in s.rows: ys, xs = np.nonzero(q); g = at(xs + .5, ys + .5, .03); s.lines.append((g[:, 1].mean(), g[:, 0].min(), g[:, 0].max()))
        s.states = [s.pic, *[load(png, n, k) for k in (1, 2, 3)]]
        s.there = [x is not None and (x[..., 3] > 128) & ~(soily & (np.abs(x[..., :3] - bare[..., :3]).max(2) < 30)) for x in s.states]
        P = s.plant & (N.uniform_filter(s.pic[..., 1] - s.pic[..., 0], 3) > -40); s.tint = [np.ones(3)]
        for k in (1, 2, 3):
            q = P & s.there[k] if s.states[k] is not None else np.zeros(1, bool); s.tint.append(np.clip(np.median(s.states[k][q][:, :3], 0) / np.maximum(np.median(s.pic[q][:, :3], 0), 8), .15, 3) if q.sum() > 25 else (s.tint[-1] if q.sum() else s.tint[-1] * [1.0, .8, .75]))
        # how high above its row each pixel stands, over every row it can stand on
        ys, xs = np.mgrid[:256, :128]; a = (xs + .5 - 64) / 64; H = []
        for c, x0, x1 in s.lines: x = a + c; h = (224 + (x + c) * 32 - ys - .5) / PZ; H.append(np.where((x > x0 - .14) & (x < x1 + .14) & (h > -.02), h, np.nan))
        s.h = np.array(H) if H else np.full((1, 256, 128), .05); low = np.nanmin(np.where(np.isnan(s.h), 9, s.h), 0); ok = s.plant & (low < 9); s.top = max(.1, np.percentile(low[ok], 99.5) if ok.any() else .1); s.H = max(.12, float(low[ok].max()) if ok.any() else .12)
        col = np.random.default_rng(n % 200 // 8).random((32,)); s.pick = col[np.clip(xs // 8, 0, 31)]
        s.stand = np.zeros((256, 128)); hh = np.where(np.isnan(s.h) | (s.h > s.top * 1.06), 9, s.h); cnt = (hh < 9).sum(0); order = np.argsort(hh, 0); j = np.minimum((s.pick * np.maximum(cnt, 1)).astype(int), np.maximum(cnt - 1, 0)); idx = np.take_along_axis(order, j[None], 0)[0]; s.stand = np.take_along_axis(hh, idx[None], 0)[0]
        near = N.distance_transform_edt(s.stand > 8, return_indices=True)[1] if (s.stand <= 8).any() else None; s.stand = np.clip(s.stand[near[0], near[1]] if near is not None else s.stand * 0 + .05, 0, 3)
        s.soft = smooth(s.pic, s.plant, .55) if s.plant.any() else s.pic[..., :3]
        broad_ = broad; broad = N.binary_opening(s.plant, np.ones((broad, broad)))
        if s.plant.any():   # flowers, fruit, ears: not of the leaves' colour, always patches
            q = smooth(s.pic, s.plant, .8); q = q / np.maximum(q.sum(2, keepdims=True), 30); odd = s.plant & (np.abs(q - np.median(q[s.plant], 0)).sum(2) > .16); broad |= N.binary_opening(odd, np.ones((3, 3))) & (odd.sum() < .45 * s.plant.sum()); s.thin = s.plant & ~N.binary_dilation(broad); s.broad = s.plant & ~s.thin
        lone = s.thin & (N.uniform_filter(s.thin.astype(float), 5) < .15); s.thin &= ~lone; s.broad |= lone
        s.twigs = V_.lines(V_.thin(s.thin)) if s.thin.any() else []; s.wide = np.maximum(2 * N.distance_transform_edt(np.pad(s.plant, 1))[1:-1, 1:-1] - 1, 1)
        s.poles = [(V_.lines(V_.thin(s.stake)), np.maximum(2 * N.distance_transform_edt(s.stake) - 1, 1))] if s.stake.any() else []; s.wood = smooth(bare, s.stake, .5) if s.stake.any() else None
        s.cut = {}
    def where(s, x, y, d=0.):
        """the place of a pixel, d nearer to the camera"""
        h = s.stand[int(np.clip(y, 0, 255)), int(np.clip(x, 0, 127))]; return at(x, y, max(.004, h + d))
    def part(s, ys, xs):
        """how much of the tint these pixels take, and their rank"""
        last = 0
        for k in (1, 2, 3):
            if s.states[k] is None or s.there[k][ys, xs].mean() >= .4: last = k
        z = []
        for k in range(1, last + 1):
            if s.states[k] is None: continue
            t = s.tint[k] - 1; e = np.clip(s.states[k][ys, xs, :3].mean(0) / np.maximum(s.pic[ys, xs, :3].mean(0), 8), 0, 3) - 1
            if t @ t > .01: z.append(np.clip(e @ t / (t @ t), 0, 1))
        return (float(np.mean(z)) if z else 1.), .1 + .2 * (3 - last)

def field(b, wide=False):
    """which plant each pixel of the picture belongs to, and how far each plant reaches: up (squares), sideways (squares on the ground)"""
    ys, xs = np.nonzero(b.plant); F_ = np.array(b.feet); d = np.abs(xs[:, None] + .5 - F_[None, :, 0]) + (1.7 * np.abs(ys[:, None] + 5 - F_[None, :, 1]) if wide else np.where(ys[:, None] > F_[None, :, 1], 6., .12) * np.abs(ys[:, None] - F_[None, :, 1])); own = d.argmin(1); out = []
    for k, (fx, fy) in enumerate(b.feet):
        q = own == k
        if q.sum() < 4: out.append(None); continue
        r = max(np.percentile(np.abs(xs[q] + .5 - fx), 90) + .5, 1.) / 90.5; h = (fy - ys[q].min()) / PZ; out.append([max(h - .5 * r * 45 / PZ, .35 * h, .03), r])
    ok = [o for o in out if o]; m = np.median(ok, 0) if ok else np.array([.05, .03]); return own, [m * .5 + .5 * np.clip(o, m * .5, m * 1.7) if o else m * .9 for o in out]

class Look:
    """the colours of a picture's pixels by brightness: what is darkest there is darkest on the model"""
    def __init__(s, px):
        px = np.asarray(px, float).reshape(-1, 3); o = np.argsort(px @ [.3, .59, .11]); px = px[o]; n = len(px); w = max(1, n // 14); c = np.cumsum(np.r_[np.zeros((1, 3)), px], 0); i = np.linspace(.03, .97, 24) * n; lo, hi = np.clip(i - w, 0, n - 1).astype(int), np.clip(i + w, 1, n).astype(int); s.c = (c[hi] - c[lo]) / (hi - lo)[:, None]
    def __call__(s, q): q = np.clip(q, 0, 1) * 23; i = np.minimum(q.astype(int), 22); f = (q - i)[:, None]; return s.c[i] * (1 - f) + s.c[i + 1] * f

class Grower:
    """a crop's plants from ProcThreeTree's, each at its foot in the picture"""
    def __init__(s, dir_, kind): s.dir, s.kind, s.raw, s.cut = dir_, kind, {}, {}
    def plant(s, seed, fruiting):
        k = (seed, fruiting)
        if k not in s.raw:
            f = f"{s.dir}/{KI.key(s.kind)}-%s_{seed}.bin"; s.raw[k] = P_.load(f % ("natural" if fruiting or not os.path.exists(f % "young") else "young"))
        return s.raw[k]
    def parts(s, seed, fruiting, budget, lod, scale):
        budget = int(round(budget / 6) * 6) if budget > 24 else max(4, budget // 3 * 3); k = (seed, fruiting, budget, lod)
        if k not in s.cut: s.cut[k] = P_.reduce(s.plant(seed, fruiting), budget, lod, np.random.default_rng(seed), s.kind.keep + (("seed",) if fruiting and s.kind.name not in KI.ARCH else ()), scale=scale, most=s.kind.most, arch=KI.ARCH.get(s.kind.name, 0))
        return s.cut[k]

def compose(b, g, stage, lod, fit, only=False):
    """fit: how much taller, wider, how wide a leaf"""
    up, wide, W = fit; m = Mesh(); rng = np.random.default_rng(900 + b.n)
    if not only:
        for k, q in enumerate(b.rows): ridge(m, q, b.earth, lod, k)
    poles(m, b, lod)
    if not b.leafy.any(): return organs(m, b, g, lod)
    n = len(b.feet); area = b.leafy.sum(); budget = np.clip(area * .5, 8 * n, 1000) * [1, .42, .2][lod]; fruiting = stage >= g.kind.grains; V = []
    for k, ((fx, fy), (h, r)) in enumerate(zip(b.feet, b.reach)):
        seed = KI.SEEDS[(k + b.n // 8) % 4]; raw = g.plant(seed, fruiting); H0 = P_.height(raw); R0 = g.cut.get(("R", seed, fruiting))
        if R0 is None: q = np.concatenate([p[1].reshape(-1, 3) for p in raw if p[0] != "stem"] or [raw[0][1].reshape(-1, 3)]); R0 = g.cut[("R", seed, fruiting)] = max(np.percentile(np.hypot(q[:, 0], q[:, 1]), 92), .02)
        root = at(fx, fy, .05); ps = g.parts(seed, fruiting, int(budget / n), lod, h * up / H0); a = rng.random() * 6.28
        if g.kind.name in KI.ARCH:   # its leaves stand in one plane, left and right: turned to the viewer, more or less
            tips = np.array([p.P[int(np.argmax(p.t)), :2] - p.P[int(np.argmin(p.t)), :2] for p in ps if p.role == "leaf"] or [[1., 0]]); w_ = np.arctan2(tips[:, 1], tips[:, 0]); main = np.angle((np.exp(2j * w_) * np.hypot(*tips.T)).sum()) / 2; a = np.arctan2(SCREEN[1], SCREEN[0]) - main + (rng.random() - .5) * .9 + np.pi * (k % 2)
        ca, sa = np.cos(a), np.sin(a); S = np.array([r * wide / R0, r * wide / R0, h * up / H0])
        for p in ps:
            Q = p.P * S; N_ = un(p.N / S); foot = Q[0].copy()
            if p.role == "leaf" and g.kind.name in KI.ARCH: f0 = p.P[int(np.argmin(p.t))]; Q = f0 * [S[0] * .2, S[1] * .2, S[2]] + (p.P - f0) * S[0] * .76; N_ = p.N; foot = Q[0].copy(); ax = un(Q[np.argmax(p.t)] - foot); s_ = un(np.cross(ax, un(p.N.mean(0)))); Q = Q + np.outer((Q - (Q[0] + Q[1]) / 2) @ s_, s_) * .5
            if p.role == "leaf" and W != 1.:   # wider, not longer
                ax = un(Q[int(np.argmax(p.t))] - foot) if p.t.max() > 0 else np.zeros(3); d = Q - foot; al = np.outer(d @ ax, ax); Q = foot + al * W ** .35 + (d - al) * W
            Q = np.stack([Q[:, 0] * ca - Q[:, 1] * sa, Q[:, 0] * sa + Q[:, 1] * ca, Q[:, 2]], 1) if p.role == "leaf" else spin(Q, ca, sa); N_ = np.stack([N_[:, 0] * ca - N_[:, 1] * sa, N_[:, 0] * sa + N_[:, 1] * ca, N_[:, 2]], 1) if p.role == "leaf" else N_
            if p.role == "leaf" and KI.FACE.get(g.kind.name):
                n0 = un(np.where((N_ @ P_.CAM)[:, None] < 0, -N_, N_).mean(0)); n1 = un(n0 + (P_.CAM - n0) * KI.FACE[g.kind.name]); ax = np.cross(n0, n1); si, co = np.linalg.norm(ax), n0 @ n1
                if si > .02: ax = ax / si; rot = lambda v: v * co + np.cross(ax, v) * si + np.outer(v @ ax, ax) * (1 - co); f0 = Q[int(np.argmin(p.t))].copy(); Q = f0 + rot(Q - f0); N_ = rot(N_)
            Q[:, 2] = np.maximum(Q[:, 2], -.03); V.append((root + Q, N_, p, h * up, r * wide, rng.random()))
    if not V: return organs(m, b, g, lod)
    # how bright each corner should be among all: high up, facing the light, bright in the grown plant, far out on its leaf; each leaf a little its own
    sc, wt, ix = [], [], []
    for Q, N_, p, h, r, ph in V:
        hh = np.clip((Q[:, 2] - .05) / max(h, .05), 0, 1.1); lit = np.maximum(0, np.where(N_[:, 2:] < 0, -N_, N_) @ KEY); s_ = .42 * hh + .42 * lit + .35 * (p.tone / .2).clip(0, 2) * .5 + .26 * p.t + .34 * ph - (.25 if p.role == "stem" else 0); sc.append(s_); wt.append(np.full(len(Q), max(p.area, 1e-7) / len(Q)))
    s_ = np.concatenate(sc); w = np.concatenate(wt); o = np.argsort(s_); c = np.cumsum(w[o]); q = np.empty(len(o)); q[o] = (c - w[o] / 2) / c[-1]; j = 0; gone = [b.left[k] for k in (1, 2, 3)]
    for Q, N_, p, h, r, ph in V:
        col = b.look(.5 + (q[j:j + len(Q)] - .5) * 1.35); j += len(Q); x = rng.random(); last = 0 if x < gone[0] else 1 if x < gone[1] else 2 if x < gone[2] else 3; last = 3 if p.role == 'stem' else last; ln = np.linalg.norm(np.ptp(Q, 0)); hold = p.t * (.9 if p.role == "leaf" else .5) if p.role != "stem" else p.t; n_ = un(np.where((N_ @ np.array([.35, .35, .87]))[:, None] < 0, -N_, N_) + [0, 0, .25])
        m.put(Q, n_, col, hold, ph, 1., .1 + .2 * (3 - last), ln, p.T)
    return organs(m, b, g, lod, np.concatenate([v[0] for v in V if v[2].role == "stem"] or [V[0][0]]))

def spin(Q, ca, sa):
    """a strip or a grain faces the camera however its plant is turned: only its middle goes round"""
    c = Q.mean(0); k = len(Q) // 2
    if len(Q) == 4: d = Q - c; return np.array([c[0] * ca - c[1] * sa, c[0] * sa + c[1] * ca, c[2]]) + d
    mid = (Q[:k] + Q[k:]) / 2; side = (Q[k:] - Q[:k]) / 2; w = np.linalg.norm(side, axis=1, keepdims=True); mid = np.stack([mid[:, 0] * ca - mid[:, 1] * sa, mid[:, 0] * sa + mid[:, 1] * ca, mid[:, 2]], 1); s_ = un(np.cross(P_.CAM, un(np.gradient(mid, axis=0)))); return np.concatenate([mid - s_ * w, mid + s_ * w])

def poles(m, b, lod):
    if b.n - b.n % 200 % 8 == 104: return trellis(m, b, lod)
    for rows, wide in b.poles:
        for r in rows:
            if len(r) < 6: continue
            q = V_.simple(r, 2.2); q = np.stack([q[0], q[-1]]) if abs(q[0] - q[-1]).max() > .93 * len(r) else q; P = np.array([b.where(x + .5, y + .5, -.01) for x, y in q]); w = np.median([wide[int(y), int(x)] for x, y in r]) / 64 * [.9, 1., 1.25][lod]; t = np.gradient(P, axis=0); side = un(np.cross(un(np.array([1., 1., .8165])), un(t + 1e-9))); k = len(P); col = np.array([b.wood[int(np.clip(y, 0, 255)), int(np.clip(x, 0, 127))] for x, y in q]); nor = un(np.array([1., 1., .8]))
            m.put(np.concatenate([P - side * w / 2, P + side * w / 2]), np.concatenate([un(nor - side * .6) * np.ones((k, 1)), un(nor + side * .6) * np.ones((k, 1))]), np.r_[col * .85, col * 1.08], 0, .5 / 7.3, 0, .1, .1, [t for i in range(k - 1) for t in (i, i + 1, k + i, k + i, i + 1, k + i + 1)])

def trellis(m, b, lod):
    """the peas' four posts and the rails tied to them (a thinned line cannot tell which of two crossing sticks goes on)"""
    q = b.stake & (b.bare[..., 0] > 1.9 * b.bare[..., 2]); look = Look(b.bare[q][:, :3]); nor = un(np.array([1., 1., .8])); high = lambda k, y: (KI.POSTS[k][2] - y) / PZ + .05
    def stick(p, q_, w, near): P = np.array([p, q_]) + P_.CAM * near; side = un(np.cross(P_.CAM, un(P[1] - P[0]))) * w / 90.5 * [1.1, 1.2, 1.5][lod] / 2; side = side * (1 if side @ SCREEN > 0 else -1); m.put(np.concatenate([P - side, P + side]), np.concatenate([un(nor - un(side) * .6) * np.ones((2, 1)), un(nor + un(side) * .6) * np.ones((2, 1))]), look(np.array([.85, .8, .35, .3])), 0, .5 / 7.3, 0, .1, .1, [0, 1, 2, 2, 1, 3])
    for k, (x, top, foot) in enumerate(KI.POSTS): stick(at(x, foot, .05), at(x, top, high(k, top)), 3, 0)
    for x0, y0, x1, y1, a, c in KI.RAILS:
        xa, xc = KI.POSTS[a][0], KI.POSTS[c][0]; y = lambda x: y0 + (y1 - y0) * (x - x0) / (x1 - x0); ha, hc = high(a, y(xa)), high(c, y(xc)); h = lambda x: ha + (hc - ha) * (x - xa) / (xc - xa); stick(at(x0, y0, h(x0)), at(x1, y1, h(x1)), 3, .02)
        if lod < 2:
            for x in (xa, xc): c_ = at(x, y(x), h(x)) + P_.CAM * .05; u, v = SCREEN * 2.8 / 90.5, TILT * 3 / 90.5; m.put([c_ - v, c_ + u, c_ + v, c_ - u], np.tile(nor, (4, 1)), np.array([[150., 135, 95], [175, 160, 115], [190, 176, 130], [170, 155, 110]]), 0, .5 / 7.3, 0, .1, .1, [0, 1, 3, 1, 2, 3])

def pieces(q, size):
    """a big spot taken apart into some of about `size` pixels"""
    ys, xs = np.nonzero(q); n = max(1, round(len(ys) / size))
    if n == 1: return [(ys, xs)]
    f = np.stack([ys, xs], 1).astype(float); c = f[np.linspace(0, len(f) - 1, n).astype(int)]
    for _ in range(12): l = ((f[:, None] - c[None]) ** 2).sum(2).argmin(1); c = np.array([f[l == k].mean(0) if (l == k).any() else c[k] for k in range(n)])
    return [(ys[l == k], xs[l == k]) for k in range(n) if (l == k).sum() > 2]

SCREEN = np.array([1., -1, 0]) / 2 ** .5; TILT = un(np.cross(P_.CAM, SCREEN)) * np.sign(np.cross(P_.CAM, SCREEN)[2])   # right and up on the screen
def organs(m, b, g, lod, near=None):
    """flowers and fruit, each where the picture has its spot, in its colours and as large: the fruit in the shape of ProcThreeTree's, the flowers a ring of petals"""
    rng = np.random.default_rng(77 + b.n)
    for kind, ys, xs in b.spots:
        if lod == 2 and len(ys) < 5 and rng.random() < .5: continue
        z, w = b.part(ys, xs)
        for k in (1, 2, 3):   # wilted: where the state's picture has nothing of its colour left, it is gone
            if b.states[k] is not None and (b.there[k][ys, xs].mean() < .5 or np.abs((was := b.states[k][ys, xs, :3].mean(0)) - (own := b.pic[ys, xs, :3].mean(0) * (1 + z * (b.tint[k] - 1)))).max() > 45 or np.abs(was / was.sum() - own / own.sum()).sum() > .16): w = max(w, .1 + .2 * (4 - k)); break
        look = Look(b.pic[ys, xs, :3]); cx, cy = xs.mean() + .5, ys.mean() + .5; k = int(np.argmin([abs(cx - f[0]) + .12 * abs(cy - f[1]) + (6 * (cy - f[1]) if cy > f[1] + 8 else 0) for f in b.feet])) if b.feet else 0; fy = b.feet[k][1] if b.feet else cy + 4
        c = at(cx, cy, max(.02, (fy - cy) / PZ + .05) + .05); W_, H_ = (np.ptp(xs) + 1) / 90.5, (np.ptp(ys) + 1) / 90.5 * 1.0; s_ = (len(ys) / max(1, (np.ptp(xs) + 1) * (np.ptp(ys) + 1)) / .72) ** .5; a, h = W_ / 2 * min(1.1, s_ * 1.05), H_ / 2 * min(1.1, s_ * 1.05); ph = rng.random(); hold = .35
        if kind[0] == "tassel": a, h = a * .7, h * .8
        def put(P, n, q, T, ho=hold): m.put(np.asarray(P), n, look(np.asarray(q, float)), ho, ph, z, w, .1, T)
        if kind[0] == "tassel":   # corn: a spike with thin side branches, on a stalk of its own where the plant ends lower
            low, top = at(cx, ys.max() + .5, (fy - ys.max()) / PZ + .05), at(cx, ys.min(), (fy - ys.min()) / PZ + .05); up_ = top - low; L_ = np.linalg.norm(up_); foot = low - up_ * .1
            if near is not None:
                d = near - low; sx, sy = d @ SCREEN, d @ TILT; o = np.where(sy < .04, np.hypot(sx, sy) + 2 * np.abs(sx), 9); foot = near[int(np.argmin(o))] if o.min() < 1.2 else foot
            def twig(P, w, q):
                P = np.array(P); n = len(P); s = un(np.cross(P_.CAM, un(np.gradient(P, axis=0)))); s = s * np.where(s @ SCREEN < 0, -1, 1)[:, None]; w = np.asarray(w)[:, None] * [1, 1.7, 1.8][lod]; nor = un(np.array([1., 1., .8])); c_ = np.asarray(q, float)
                m.put(np.concatenate([P - s * w, P + s * w]), np.concatenate([un(nor - s * .6), un(nor + s * .6)]), c_, .4, ph, z, w_, .1, [x for i in range(n - 1) for x in (i, n + i, i + 1, i + 1, n + i, n + i + 1)])
            w_ = w; stalk = np.array(b.look(np.array([.45, .75]))); f = lambda v: look(np.array([v, min(v + .25, 1)]))
            twig([foot, low], [.010, .008], stalk[[0, 0, 1, 1]])
            if lod == 2: u, v = SCREEN * a * 1.25, TILT * h * 1.25; put([c - v, c + u, c + v, c - u], un(np.array([P_.CAM - TILT, P_.CAM + SCREEN * .6, P_.CAM + TILT, P_.CAM - SCREEN * .6])), [.2, .5, .9, .6], [0, 1, 3, 1, 2, 3]); continue
            twig([low, low + up_ * .55, top], [.007, .009, .002], np.concatenate([look(np.array([.3, .5, .75])), look(np.array([.55, .8, 1.]))]))
            for i in range([9, 5][lod]):
                sd = -1 if i % 2 else 1; t_ = i / [9, 5][lod] * .62; r_ = W_ * rng.uniform(.42, .62) * (1.1 - t_ * .8); rise = L_ * rng.uniform(.16, .34); a0 = low + up_ * t_; out = SCREEN * sd * r_ + un(np.array([1., 1., 0])) * rng.uniform(-.5, .5) * r_; twig([a0, a0 + out * .6 + un(up_) * rise, a0 + out + un(up_) * rise * rng.uniform(.55, 1.1)], [.004, .0075, .002], np.concatenate([f(rng.uniform(.1, .5))[[0, 1, 1]], f(rng.uniform(.4, .75))[[0, 1, 1]]]))
        elif kind[0] == "fruit" and lod < 2 and len(ys) > 5:
            pro, ribs = profile(g, kind[1]); nr, nc = [(6, 9), (5, 5)][lod] if len(ys) > 150 else [(5, 5), (4, 4)][lod] if len(ys) > 24 else (4, 4) if lod == 0 else (3, 3); P, N_, q = [], [], []
            d = np.stack([(xs - cx + .5) * SCREEN[0] * 0 + (xs + .5 - cx), -(ys + .5 - cy)], 1); e, U = np.linalg.eigh(d.T @ d); ax = U[:, 1] if e[1] > 2.2 * e[0] and len(ys) > 14 else np.array([0., 1.]); ax = ax if ax[1] >= 0 else -ax; up_ = SCREEN * ax[0] + TILT * ax[1]; rt = SCREEN * ax[1] - TILT * ax[0]; L_ = max(np.ptp(d @ ax) + 1, 2) / 181 * 1.04; R_x = max(np.ptp(d @ [ax[1], -ax[0]]) + 1, 2) / 181 * 1.04
            for i in range(nr):
                t = .5 - .5 * np.cos(np.pi * i / (nr - 1)); rad = pro[int(round(t * 16))]
                for j in range(nc):
                    th = (j / (nc - 1) - .5) * np.pi * .98; n_ = un(rt * np.sin(th) + P_.CAM * np.cos(th) + up_ * (t - .5) * 1.5); P.append(c + up_ * (t * 2 - 1) * L_ + rt * np.sin(th) * rad * R_x + P_.CAM * np.cos(th) * rad * R_x * .8); N_.append(n_); q.append(np.clip(.12 + .8 * max(0, n_ @ KEY) + (.12 if (j % 2) == 0 else -.12) * ribs, 0, .88))
            put(P, np.array(N_), q, [x for i in range(nr - 1) for j in range(nc - 1) for o in [i * nc + j] for x in (o, o + 1, o + nc, o + nc, o + 1, o + nc + 1)], .1)
        elif kind[0] == "sun" and len(ys) > 14:
            n = [13, 9, 6][lod]; r0 = rng.random(); w_ = np.arange(n) * 2 * np.pi / n + r0; u, v = SCREEN * a, TILT * h; f = lambda w_, r: c + np.outer(np.cos(w_) * r, u) + np.outer(np.sin(w_) * r, v); near = np.hypot((xs + .5 - cx) / max(np.ptp(xs), 2), (ys + .5 - cy) / max(np.ptp(ys), 2)) < .2; hc = b.pic[ys[near], xs[near], :3].mean(0) if near.any() else look(np.array([.1]))[0]
            e = np.pi / n; yl = b.pic[ys, xs, :3]; yl = yl[yl[:, 0] - yl[:, 2] > np.quantile(yl[:, 0] - yl[:, 2], .5)].mean(0); tn = lambda lo, hi: yl * rng.uniform(lo, hi, n)[:, None]; P = np.concatenate([f(w_ - e * .8, .45), f(w_ + e * .8, .45), f(w_ + e, .86), f(w_, 1.14), f(w_ - e, .86)]); m.put(P, un(P - c + P_.CAM * a * 1.4), np.concatenate([tn(.72, .82), tn(.72, .82), tn(.9, 1.), tn(1., 1.1), tn(.95, 1.05)]), .4, ph, z, w, .1, [x for i in range(n) for x in (i, n + i, 2 * n + i, i, 2 * n + i, 4 * n + i, 4 * n + i, 2 * n + i, 3 * n + i)])   # broad petals, in the picture's yellow
            k_ = [8, 6, 5][lod]; w_ = np.arange(k_) * 2 * np.pi / k_; P = np.concatenate([[c + P_.CAM * a * .25], f(w_, .55) + P_.CAM * a * .1]); m.put(P, un(P - c + P_.CAM * a * .5), np.concatenate([[hc * .8], np.tile(hc * 1.05, (k_, 1))]), .4, ph, z, w, .1, [x for i in range(k_) for x in (0, 1 + i, 1 + (i + 1) % k_)])
        elif kind[0] in ("ball", "curd") and lod < 2 and len(ys) > 9:
            n = [7, 5][lod]; w_ = np.arange(n) * 2 * np.pi / n + rng.random(); w2 = w_ + np.pi / n; f = lambda w_, r: c + np.outer(np.cos(w_) * r, SCREEN * a) + np.outer(np.sin(w_) * r, TILT * h); P = np.concatenate([[c + P_.CAM * a * .8], f(w_, 1.12), f(w2, .8)]); put(P, un(P - c + P_.CAM * a * .3), np.r_[.85, np.clip(.45 + .5 * np.sin(w_), 0, 1), np.clip(.2 + .4 * np.sin(w2), 0, 1)], [x for i in range(n) for x in (0, 1 + n + (i - 1) % n, 1 + i, 0, 1 + i, 1 + n + i)])
        elif lod == 0 and len(ys) > 7 and kind[0] != "grain":   # petals round a heart
            n = 5; w_ = np.arange(n) * 2 * np.pi / n + rng.random() * 6; u, v = SCREEN * a * 1.05, TILT * h * 1.05; f = lambda w_, r: c + np.outer(np.cos(w_) * r, u) + np.outer(np.sin(w_) * r, v); P = np.concatenate([[c], f(w_ - .5, .9), f(w_, 1.3), f(w_ + .5, .9)]); put(P, un(P - c + P_.CAM * a), np.r_[.05, np.full(n, .5), rng.uniform(.7, 1, n), np.full(n, .4)], [x for i in range(1, n + 1) for x in (0, i, n + i, 0, n + i, 2 * n + i)])
        else:   # (a few pixels)
            u, v = SCREEN * a * 1.25, TILT * h * 1.25; put([c - v, c + u, c + v, c - u], un(np.array([P_.CAM - TILT, P_.CAM + SCREEN * .6, P_.CAM + TILT, P_.CAM - SCREEN * .6])), [.2, .5, .9, .6], [0, 1, 3, 1, 2, 3])
    return m

def profile(g, fruit):
    """how wide ProcThreeTree's fruit is from its foot to its top (17 places, widest 1); how much its ribs show"""
    if fruit not in g.cut:
        q = max(P_.load(f"{g.dir}/{KI.slug(fruit)}_1.bin"), key=lambda p: P_.grid_area(p[1]))[1].reshape(-1, 3); e = np.ptp(q, 0); ax = int(np.argmax(e)) if e.max() > 1.5 * e[2] else 2; o = [i for i in range(3) if i != ax]; t = (q[:, ax] - q[:, ax].min()) / np.ptp(q[:, ax]); r = np.hypot(*(q[:, o] - (q[:, o].max(0) + q[:, o].min(0)) / 2).T); p = np.array([r[np.abs(t - i / 16) < .06].max() for i in range(17)]) if fruit != 'Maize Cob' else np.sin(np.linspace(.12, np.pi - .12, 17)) ** .7; p /= p.max(); p[0], p[-1] = min(p[0], .3), min(p[-1], .3); g.cut[fruit] = p, 2.2 if fruit[:4] == 'Wate' else 1. if fruit[:4] in ("Pump", "Wate", "Bell") else .25
    return g.cut[fruit]

def warm(c): return c[0] > 1.25 * c[1] and c[0] > 1.5 * c[2]

def study(b, kind, feet, stage):
    """what of the picture is leaf, flower and fruit, where the plants stand and how far each reaches"""
    b.feet = feet; P = b.plant; b.spots = []; b.leafy = P
    if P.any():
        q = smooth(b.pic, P, .7); t = q.sum(2, keepdims=True); c = q / np.maximum(t, 30); med = np.median(c[P], 0); odd = P & ((np.abs(c - med).sum(2) > .15) | (b.pic[..., :3].min(2) > 125) & (np.median(b.pic[P][:, :3].min(1)) < 95))
        if kind.flower == "sun":
            y = b.pic[..., :3]; y = P & (y[..., 0] > 165) & (y[..., 1] > 130) & (y[..., 2] < .55 * y[..., 1]); lab, n = N.label(N.binary_closing(np.pad(y, 6), np.ones((7, 7)))[6:-6, 6:-6], np.ones((3, 3))); odd = np.isin(lab, [k for k in range(1, n + 1) if (lab == k).sum() > 45 and np.mean(np.nonzero(lab == k)[0]) < np.mean(np.nonzero(P)[0])]) & P
        if kind.flower == "daisy" and stage >= 4: y = b.pic[..., :3]; odd = odd | N.binary_opening(P & (y.min(2) > 105) & (np.ptp(y, 2) < 60), np.ones((2, 2))) | P & (y[..., 0] > 1.02 * y[..., 1]) & (y[..., 1] > 85)   # white petals, more of them than leaves
        if kind.name == "tomatoes" and stage in (4, 5): y = b.pic[..., :3]; odd = odd | N.binary_opening(P & (y[..., 0] > .87 * y[..., 1]) & (y[..., 2] < .68 * y[..., 1]) & (y[..., 1] > 118), np.ones((3, 2)))   # not ripe yet
        green = []
        for x, y, w, l, deg in KI.GREEN.get(b.n, (0, []))[1]:
            yy, xx = np.mgrid[:256, :128]; dx, dy = xx + .5 - x, y - yy - .5; a = np.radians(deg); q_ = P & ((dx * np.cos(a) - dy * np.sin(a)) ** 2 / w ** 2 + (dx * np.sin(a) + dy * np.cos(a)) ** 2 / l ** 2 < 1)
            for o in green: q_ = q_ & ~o
            if q_.sum() > 12: green.append(q_); odd = odd & ~q_
        if stage >= 3 and (odd.sum() < (.8 if kind.flower == 'daisy' else .5) * P.sum()):
            rgb = q; hot = (rgb[..., 0] > 1.25 * rgb[..., 1]) & (rgb[..., 0] > 1.5 * rgb[..., 2]) if kind.fruit else odd; one = np.ones((3, 3)); la, na = N.label(odd & hot, one); lb, nb = N.label(odd & ~hot, one); b.leafy = P & ~odd
            for k in range(1, na + nb + 1):
                q = la == k if k <= na else lb == k - na; A = q.sum()
                if A < 3: b.leafy = b.leafy | q; continue
                col = b.pic[q][:, :3].mean(0); fr = kind.fruit and kind.fruit[0].isupper() and (warm(col) or kind.fruit == "Tomato Fruit" and col[0] > .85 * col[1] and col[2] < .72 * col[1] and A > 7)
                if kind.fruit == "Maize Cob":   # a cob, the tassel on top, or only a light leaf
                    yy = np.nonzero(P)[0]; top = np.nonzero(q)[0].mean() < yy.min() + .24 * np.ptp(yy); pale = col[0] > .93 * col[1]
                    if (top or A > 75) and pale and stage < 7: b.spots.append((("tassel",), *np.nonzero(q))); continue
                    fr = stage == 6 and pale and col.min() > 60 and A > 9
                    if not fr: b.leafy = b.leafy | q; continue
                if fr: b.spots += [(("fruit", kind.fruit), *p) for p in (pieces(q, 1e9 if kind.plants == 1 or "Cob" in kind.fruit else 45 if "Head" not in kind.fruit else 90))]
                else: b.spots += [((kind.flower,), *p) for p in pieces(q, {"sun": 1e9, "ball": 1e9, "curd": 90, "daisy": 45, "grain": 9}.get(kind.flower, 16))]
    if P.any():
        for q in green: b.leafy = b.leafy & ~q; b.spots.append((("fruit", KI.GREEN[b.n][0]), *np.nonzero(q)))
    if feet and b.leafy.any():
        b.feet = list(feet); own, b.reach = field(b, kind.wide); ys, xs = np.nonzero(b.leafy)
        for _ in range(3 if len(feet) > 4 and stage > 2 else 0):   # one the early pictures did not show
            r = np.median([o[1] for o in b.reach]) * 90.5; h = np.median([o[0] for o in b.reach]) * PZ; F_ = np.array(b.feet); up_ = h * .5 if kind.wide else 0; d = np.hypot(xs[:, None] - F_[None, :, 0], (1.8 if kind.wide else 0) * (ys[:, None] + up_ - F_[None, :, 1])).min(1); q = d > 1.15 * r
            if q.sum() < .06 * len(xs): break
            z_ = np.zeros(b.leafy.shape, bool); z_[ys[q], xs[q]] = True; lab, n = N.label(N.binary_dilation(z_, np.ones((3, 3)))); c = max(range(1, n + 1), key=lambda k: (lab == k).sum()); yy, xx = np.nonzero((lab == c) & z_)
            if len(yy) < .04 * len(xs): break
            b.feet.append((float(np.median(xx)) + .5, float(np.median(yy) + up_ if kind.wide else yy.max()))); own, b.reach = field(b, kind.wide)
    else: b.reach = []
    L = b.pic[b.leafy][:, :3] if b.leafy.any() else np.full((4, 3), 80.); b.look = Look(L); a = [max(1, (b.leafy & b.there[k]).sum()) / max(1, b.leafy.sum()) if b.states[k] is not None else 1. for k in (1, 2, 3)]; a = np.minimum.accumulate(np.clip(a, 0, 1)); b.left = {k: 1 - a[k - 1] if a[k - 1] < .85 else 0. for k in (1, 2, 3)}

def main():
    png, out, grown = sys.argv[1:4]; NAMES = names(png); only = [int(x) for x in sys.argv[4:]] or NAMES; V = G.View(3, crop=True); models, rows = {}, []; size = 3.2; import time; t0 = time.time(); err = []; feet = {}
    for v in only:
        first = v if v < 16 else v - v % 200 % 8; stage = v - first; kind = KI.KINDS.get(first); b = Bed(png, v)
        if kind and first not in feet: feet[first] = (Grower(grown, kind), KI.FEET.get(first) or R_.feet({s_: Bed(png, first + s_) for s_ in (1, 2, 3)}, kind.plants)[2] + KI.MORE.get(first, []))
        g, ft = feet.get(first, (None, [])); study(b, kind or KI.Kind("bare", "", 0), ft, stage)
        if stage == 0: b.leafy = b.leafy & False; b.spots = []
        def show(lod, fit, state=0, m=None):
            m = m or compose(b, g, stage, lod, fit); a, i = finish(m, size); vao, inst = V.mesh(a.tobytes(), i.tobytes()); V.set("uFlower", (1, 1, 1)); V.set("uBloom", (1, 1, 1, 1)); V.set("uHeart", (1, 1, 1)); r = V.draw([(vao, inst, len(i), 0, dict(size=size, H=b.H, reach=.6), [G.inst(leaf=(*b.tint[state], FULL[state]))], [1, 0, 0, 1], 1., (1, 1, 1))], 128, 256, FOOT); [x.release() for x in (vao, inst)]; return r, len(i) // 3
        al = b.al.astype(float); soft = lambda x: N.gaussian_filter(x, 1.6); goal = soft(al); goal2 = soft(b.pic[..., :3].sum(2) / 765 * al)
        def off(r): a = r[..., 3] / 255; return ((soft(a) - goal) ** 2).sum() + 2 * ((soft(r[..., :3].sum(2) / 765 * a) - goal2) ** 2).sum()
        fit = [1., 1., 1.]; fits = []
        if b.leafy.any():
            for grid in ([(1, (.7, .85, 1, 1.2, 1.45)), (0, (.75, .87, 1, 1.2, 1.5, 1.85)), (2, (.6, .8, 1, 1.35, 1.85, 2.6))], [(1, (.88, 1, 1.13)), (0, (.92, 1, 1.08)), (2, (.85, 1, 1.2))]):
                for i, f in grid:
                    if i == 0 and kind and kind.name in KI.ARCH: continue   # (as tall as the picture's: its tassels stand on it)
                    e = []
                    for x in f: q = list(fit); q[i] *= x; e.append((off(show(0, q)[0]), q))
                    fit = min(e, key=lambda e: e[0])[1]
        want = b.al.sum(); fits = [fit]
        for lod in (1, 2):
            lo, hi = fit[2] * .6, fit[2] * (1.2 + .5 * lod if kind and kind.name in KI.ARCH else 2.6)
            for _ in range(5 if b.leafy.any() else 0): w_ = (lo * hi) ** .5; c = (show(lod, [*fit[:2], w_])[0][..., 3] / 255).sum(); lo, hi = (w_, hi) if c < want else (lo, w_)
            fits.append([*fit[:2], (lo * hi) ** .5 if b.leafy.any() else 1.])
        M = [compose(b, g, stage, l, fits[l]) for l in range(3)]; im = [show(l, 0, m=M[l]) for l in range(3)]
        st = [show(0, 0, k, M[0])[0] for k in (1, 2, 3)]; over = [((i[0][..., 3] > 128) & b.al).sum() / ((i[0][..., 3] > 128) | b.al).sum() for i in im]; q = b.al & (im[0][0][..., 3] > 128); e = np.abs(N.gaussian_filter(im[0][0][..., :3] - b.pic[..., :3], (1.5, 1.5, 0))[q]).mean(); err.append((e, v))
        if len(only) < 60 or v % 25 == 0: print(v, kind.name if kind else "", stage, "H %.2f" % b.H, "feet", len(b.feet), "spots", len(b.spots), "fit", np.round(fit, 2).tolist(), "tris", [i[1] for i in im], "over", np.round(over, 2), "err %.1f" % e, "gone", np.round(list(b.left.values()), 2).tolist(), "%.0fs" % (time.time() - t0), flush=True)
        ims = [b.pic, im[0][0], im[1][0], im[2][0], *[x for k in (1, 2, 3) for x in ((b.states[k] if b.states[k] is not None else b.pic * 0), st[k - 1])]]; s = Image.new("RGBA", (120 * len(ims), 252), (96, 84, 60, 255))
        for x, a in enumerate(ims): s.alpha_composite(Image.fromarray(np.clip(a, 0, 255).astype(np.uint8), "RGBA").crop((4, 4, 124, 256)), (120 * x, 0))
        rows.append(s); stake = bool(b.poles)
        models[v] = dict(H=b.H, reach=.6, seasons=[*[(*b.tint[k], FULL[k]) for k in range(4)], (1, 1, 1, 1), (.25 if stake else 1., 0, 0, 0)], lods=[finish(x, size) for x in M])
    os.makedirs(out, exist_ok=True); s = Image.new("RGB", (1200, 252 * len(rows))); [s.paste(r.convert("RGB"), (0, 252 * k)) for k, r in enumerate(rows)]; s.crop((0, 0, 1200, 252 * len(rows))).save(f"{out}/compare.png")
    if len(only) < len(NAMES): print("worst", sorted(err, reverse=True)[:8]); return
    VB, IB, head, nv, ni = [], [], [], 0, 0
    for v, m in models.items():
        lv = []
        for a, i in m["lods"]: VB.append(a); IB.append(i); lv += [ni, 0, len(i), nv]; nv += len(a); ni += len(i)
        head.append(struct.pack("<ii6f3i24f12i", NAMES.index(v), 0, size, m["H"], m["reach"], 1, 1, 1, 0, 0, 0, *[x for q in m["seasons"] for x in q], *lv))
    A = np.concatenate(VB); I = np.concatenate(IB); d = np.diff(I.astype(np.int64), prepend=0).astype("<i4").view(np.uint8).reshape(-1, 4).T.tobytes(); z = zlib.compress(struct.pack("<4siiii", b"PZTR", 1, len(head), nv, ni) + b"".join(head) + A.view(np.uint8).reshape(-1, K.VT.itemsize).T.tobytes() + d, 9); open(f"{out}/farm.bin", "wb").write(z)
    open(f"{out}/names.txt", "w").write(" ".join(map(str, NAMES))); print("models", len(head), "vertices", nv, "triangles", ni // 3, len(z), "worst", sorted(err, reverse=True)[:20])
if __name__ == "__main__": main()
