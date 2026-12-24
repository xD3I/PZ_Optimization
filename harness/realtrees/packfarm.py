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
import pack as K, packcrop as C, packplants as F, packvines as V_, glview as G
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
    xs = np.nonzero(q.any(0))[0]; n = [20, 9, 5][lod]; X = np.linspace(xs[0], xs[-1], n); T = [[0, .3, .68, 1], [0, .45, 1], [0, .5, 1]][lod]; hs = [[0, .055, .085, .05], [0, .075, .05], [0, .07, .05]][lod]; rng = np.random.default_rng(seed); P, Cc, Nn = [], [], []
    for j, x in enumerate(X):
        c = q[:, int(round(x))]; ys = np.nonzero(c)[0]; lo, hi = (ys[-1] + 1, ys[0]) if len(ys) else (None, None)
        if lo is None: k = np.abs(xs - x).argmin(); ys = np.nonzero(q[:, xs[k]])[0]; lo, hi = ys[-1] + 1, ys[0]
        wob = rng.random(4) * .9 - .45
        for t, h, w in zip(T, hs, wob):
            y = lo + (hi - lo) * t; P.append(at(x + .5 + (w if 0 < j < n - 1 else 0), y + w * (0 < t < 1), h)); yy = int(np.clip(y - (.5 if t < 1 else -1.), 0, 255)); Cc.append(col[yy, int(round(x))]); Nn.append(un(np.array([.5, .5, .3]) * (1 - t) + np.array([-.1, -.1, 1.]) * t + rng.normal(0, .12, 3)))
    k = len(T); tri = [t for j in range(n - 1) for i in range(k - 1) for t in (j * k + i, (j + 1) * k + i, j * k + i + 1, j * k + i + 1, (j + 1) * k + i, (j + 1) * k + i + 1)]
    m.put(P, np.array(Nn), np.array(Cc), 0, .5 / 7.3, 0, .1, .1, tri)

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
    def patches(s, count):
        if count in s.cut: return s.cut[count]
        ys, xs = np.nonzero(s.broad); out = []
        if len(ys):
            d = max(2.9, (len(ys) / count) ** .5); rng = np.random.default_rng(7); order = rng.permutation(len(ys)); free = np.ones(s.broad.shape, bool); C0 = []; yy, xx = np.mgrid[:256, :128]
            for i in order:
                if free[ys[i], xs[i]]: C0.append(i); free &= (yy - ys[i]) ** 2 + (xx - xs[i]) ** 2 > (d * .92) ** 2
            f = np.concatenate([np.stack([xs, ys], 1) / d, s.pic[ys, xs, :3] / (42. if count > 100 else 60. if count > 40 else 95.)], 1); c = f[C0]
            for _ in range(7):
                l = np.concatenate([((g[:, None] - c[None]) ** 2).sum(2).argmin(1) for g in np.array_split(f, max(1, len(f) // 2000))]); c = np.array([f[l == k].mean(0) if (l == k).any() else c[k] for k in range(len(c))])
            for k in range(len(c)):
                q = l == k
                if q.sum() >= 3: out.append((ys[q], xs[q]))
        s.cut[count] = out; return out

def grow(b, lod, W):
    m = Mesh(); rng = np.random.default_rng(4100 + b.n + lod)
    for k, q in enumerate(b.rows): ridge(m, q, b.earth, lod, k)
    for rows, wide in b.poles:
        for r in rows:
            if len(r) < 6: continue
            q = V_.simple(r, 2.2); q = np.stack([q[0], q[-1]]) if abs(q[0] - q[-1]).max() > .93 * len(r) else q; P = np.array([b.where(x + .5, y + .5, -.01) for x, y in q]); w = np.median([wide[int(y), int(x)] for x, y in r]) / 64 * [.9, 1., 1.25][lod]; t = np.gradient(P, axis=0); side = un(np.cross(un(np.array([1., 1., .8165])), un(t + 1e-9))); k = len(P); col = np.array([b.wood[int(np.clip(y, 0, 255)), int(np.clip(x, 0, 127))] for x, y in q]); nor = un(np.array([.3, .3, .75]))
            m.put(np.concatenate([P - side * w / 2, P + side * w / 2]), np.concatenate([un(nor - side * .6) * np.ones((k, 1)), un(nor + side * .6) * np.ones((k, 1))]), np.r_[col * .85, col * 1.08], 0, .5 / 7.3, 0, .1, .1, [t for i in range(k - 1) for t in (i, i + 1, k + i, k + i, i + 1, k + i + 1)])
    for r in b.twigs:   # stalks, blades, stakes
        if len(r) < [3, 5, 8][lod]: continue
        q = V_.simple(r, [.8, 1.4, 2.6][lod]); ix = np.clip(r.astype(int), 0, [127, 255]); z, w = b.part(ix[:, 1], ix[:, 0]); d = .02 * rng.random(); P = np.array([b.where(x + .5, y + .5, d) for x, y in q]); ws = N.median_filter(np.array([b.wide[i[1], i[0]] for i in ix]), 5, mode='nearest'); wd = np.array([ws[np.abs(r - e_).sum(1).argmin()] for e_ in q]); wd[np.argmin(q[:, 1])] *= .6; wd = np.clip(wd / 64 * [1., 1.15, 1.5][lod] * W, .011, .10)
        if P[0, 2] > P[-1, 2]: P, wd, q = P[::-1], wd[::-1], q[::-1]
        t = np.gradient(P, axis=0); cam = un(np.array([1., 1., .8165])); side = un(np.cross(cam, un(t + 1e-9))); k = len(P); px = lambda p: b.soft[int(np.clip(p[1], 0, 255)), int(np.clip(p[0], 0, 127))]; t2 = np.gradient(q, axis=0); o = np.stack([t2[:, 1], -t2[:, 0]], 1); o = o / np.maximum(np.hypot(*o.T), 1e-6)[:, None] * wd[:, None] * 64 * .28; pole = lambda s_: np.array([a_ if a_.max() > 12 else c_ for a_, c_ in ((px(p + s_ * e_), px(p)) for p, e_ in zip(q, o))]); s2 = np.sign((side[:, 0] - side[:, 1]) * o[:, 0] - 1e-9)[:, None]; hold = np.linspace(.05, .5, k); nor = un(np.array([.3, .3, .75]) + side * .0)
        m.put(np.concatenate([P - side * wd[:, None] / 2, P + side * wd[:, None] / 2]), np.concatenate([un(nor - side * .5), un(nor + side * .5)]), np.r_[np.where(s2 > 0, pole(-1), pole(1)), np.where(s2 > 0, pole(1), pole(-1))], np.r_[hold, hold], rng.random(), z, w, .1, [t for i in range(k - 1) for t in (i, i + 1, k + i, k + i, i + 1, k + i + 1)])
    for ys, xs in b.patches([170, 70, 32][lod]):   # leaves, fruit, heads
        z, w = b.part(ys, xs); p = np.stack([xs, ys], 1) + .5; c = p.mean(0); d = p - c; e, U = np.linalg.eigh(d.T @ d / len(p) + np.eye(2) * .08); a = U[:, 1]; s_ = U[:, 0]; u, v = d @ a, d @ s_; la, lb = np.percentile(u, 98) + .5, -np.percentile(u, 2) + .5; wa, wb = np.percentile(v, 97) + .5, -np.percentile(v, 3) + .5
        lim = 1.25 * max(2.9, (b.broad.sum() / [170, 70, 32][lod]) ** .5); la, lb, wa, wb = min(la, lim), min(lb, lim), min(wa, lim * .8), min(wb, lim * .8)
        if a[1] > 0: a = -a; la, lb = lb, la   # its tip is up (or further out)
        g = W * [1.12, 1.14, 1.18][lod]; off = rng.random() * .05; mean = b.pic[ys, xs, :3].mean(0); up, dn = v > 0, v <= 0; cu, cd = (b.pic[ys[up], xs[up], :3].mean(0) if up.any() else mean), (b.pic[ys[dn], xs[dn], :3].mean(0) if dn.any() else mean); far = u > 0; ct = b.pic[ys[far], xs[far], :3].mean(0) if far.any() else mean; cb = b.pic[ys[~far], xs[~far], :3].mean(0) if (~far).any() else mean
        base, tip = c - a * lb * g, c + a * la * g; l, r = c + s_ * wa * g, c - s_ * wb * g; n = un(np.array([.35, .35, .8]) + rng.normal(0, .22, 3)); side = un(np.array([1., -1, 0])) * .45; ln = (la + lb) / 64; ph = rng.random(); lift = .012 + .02 * rng.random(); ho = [.1, .45, .8, .45]
        A, B_, T_, R_ = b.where(*base, off), b.where(*l, off - lift * .5), b.where(*tip, off + lift * .3), b.where(*r, off - lift * .5)
        # one height over the row for the whole leaf: a leaf is not torn between two rows
        def one(q, dh): h0 = b.stand[int(c[1]), int(c[0])]; return at(q[0], q[1], max(.004, h0 + (c[1] - q[1]) / PZ * .8 + dh))
        A, B_, T_, R_ = one(base, off), one(l, off - lift * .5), one(tip, off + lift * .3), one(r, off - lift * .5)
        if lod == 0 and len(ys) > 7: O = one(c, off + lift); m.put([A, B_, T_, R_, O], [n, un(n - side * np.sign(-s_[0] or 1)), un(n + [0, 0, .3]), un(n + side * np.sign(-s_[0] or 1)), n], [cb, cu, ct, cd, mean], [*ho, .45], ph, z, w, ln, (0, 1, 4, 1, 2, 4, 2, 3, 4, 3, 0, 4))
        else: m.put([A, B_, T_, R_], n, [cb, cu, ct, cd], ho, ph, z, w, ln, (0, 1, 3, 1, 2, 3))
    return m

def main():
    png, out = sys.argv[1:3]; NAMES = names(png); only = [int(x) for x in sys.argv[3:]] or NAMES; V = G.View(4, crop=True); models, rows = {}, []; size = 3.2; import time; t0 = time.time(); err = []
    for v in only:
        def show(lod, W, state=0, m=None):
            m = m or grow(b, lod, W); a, i = finish(m, size); vao, inst = V.mesh(a.tobytes(), i.tobytes()); V.set("uFlower", (1, 1, 1)); V.set("uBloom", (1, 1, 1, 1)); V.set("uHeart", (1, 1, 1)); r = V.draw([(vao, inst, len(i), 0, dict(size=size, H=b.H, reach=.6), [G.inst(leaf=(*b.tint[state], FULL[state]))], [1, 0, 0, 1], 1., (1, 1, 1))], 128, 256, FOOT); [x.release() for x in (vao, inst)]; return r, len(i) // 3
        best = None
        for k in eval(os.environ.get("BROAD", "(4, 7)")):   # leaves, or blades and stalks: whichever is nearer to the picture
            b = Bed(png, v, k); a = show(0, 1.1)[0]; j = N.gaussian_filter(np.abs(a[..., :3] * (a[..., 3:] / 255) - b.pic[..., :3] * b.al[..., None]), (1, 1, 0)).sum() / b.al.sum()
            if k == 7 and b.H > 1. and not b.poles: j *= .5
            if k == 7 and b.poles: j *= 2
            if best is None or j < best[0]: best = (j, b, k)
        b = best[1]; want = b.al.sum(); Ws = []
        for lod in range(3):
            lo, hi = .7, 1.7
            for _ in range(5): W = (lo * hi) ** .5; c = (show(lod, W)[0][..., 3] / 255).sum(); lo, hi = (W, hi) if c < want else (lo, W)
            Ws.append(W)
        M = [grow(b, l, Ws[l]) for l in range(3)]; im = [show(l, 0, m=M[l]) for l in range(3)]; st = [show(0, 0, k, M[0])[0] for k in (1, 2, 3)]; over = [((i[0][..., 3] > 128) & b.al).sum() / ((i[0][..., 3] > 128) | b.al).sum() for i in im]; q = b.al & (im[0][0][..., 3] > 128); e = np.abs(N.gaussian_filter(im[0][0][..., :3] - b.pic[..., :3], (1.5, 1.5, 0))[q]).mean(); err.append((e, v))
        if len(only) < 60 or v % 25 == 0: print(v, "broad", best[2], "H %.2f" % b.H, "rows", len(b.rows), "W", [round(float(w), 2) for w in Ws], "tris", [i[1] for i in im], "over", np.round(over, 2), "err %.1f" % e, "tint", [np.round(t, 2).tolist() for t in b.tint[1:]], "%.0fs" % (time.time() - t0), flush=True)
        ims = [b.pic, im[0][0], im[1][0], im[2][0], *[x for k in (1, 2, 3) for x in ((b.states[k] if b.states[k] is not None else b.pic * 0), st[k - 1])]]; s = Image.new("RGBA", (120 * len(ims), 252), (96, 84, 60, 255))
        for x, a in enumerate(ims): s.alpha_composite(Image.fromarray(np.clip(a, 0, 255).astype(np.uint8), "RGBA").crop((4, 4, 124, 256)), (120 * x, 0))
        rows.append(s); stake = bool(b.poles)
        models[v] = dict(H=b.H, reach=.6, seasons=[*[(*b.tint[k], FULL[k]) for k in range(4)], (1, 1, 1, 1), (.25 if stake else 1., 0, 0, 0)], lods=[finish(x, size) for x in M])
    os.makedirs(out, exist_ok=True); s = Image.new("RGB", (1200, 252 * len(rows))); [s.paste(r.convert("RGB"), (0, 252 * k)) for k, r in enumerate(rows[:60])]; s.crop((0, 0, 1200, 252 * min(60, len(rows)))).save(f"{out}/compare.png")
    if len(only) < len(NAMES): print("worst", sorted(err, reverse=True)[:8]); return
    VB, IB, head, nv, ni = [], [], [], 0, 0
    for v, m in models.items():
        lv = []
        for a, i in m["lods"]: VB.append(a); IB.append(i); lv += [ni, 0, len(i), nv]; nv += len(a); ni += len(i)
        head.append(struct.pack("<ii6f3i24f12i", NAMES.index(v), 0, size, m["H"], m["reach"], 1, 1, 1, 0, 0, 0, *[x for q in m["seasons"] for x in q], *lv))
    A = np.concatenate(VB); I = np.concatenate(IB); d = np.diff(I.astype(np.int64), prepend=0).astype("<i4").view(np.uint8).reshape(-1, 4).T.tobytes(); z = zlib.compress(struct.pack("<4siiii", b"PZTR", 1, len(head), nv, ni) + b"".join(head) + A.view(np.uint8).reshape(-1, K.VT.itemsize).T.tobytes() + d, 9); open(f"{out}/farm.bin", "wb").write(z)
    open(f"{out}/names.txt", "w").write(" ".join(map(str, NAMES))); print("models", len(head), "vertices", nv, "triangles", ni // 3, len(z), "worst", sorted(err, reverse=True)[:20])
if __name__ == "__main__": main()
