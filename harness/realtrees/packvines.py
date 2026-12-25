#!/usr/bin/env python3
"""Real wall vines (f_wallvines_1): season * 24 + stage * 6 + kind; seasons bare, summer, autumn; stages 0-3; kinds 0, 1 on a west wall, 2, 3 on a north wall (4, 5, a corner, are 0 + 2 and 1 + 3).
Made here from the game's pictures: the branches are the bare picture's, thinned to lines; a leaf lies where the picture of the season has one, as bright as it is there. They lie on the wall, so they are not turned and never bend: only the leaves stir.

usage: packvines.py PNGDIR OUTDIR [number ...]   writes OUTDIR/vines.bin and OUTDIR/compare.png; vertices as packplants.py's
"""
import os, sys
import numpy as np
from PIL import Image
from scipy import ndimage as N
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import packcrop as C, packplants as F, glview as G
PZ, FOOT, un = C.PZ, F.FOOT, C.un
NAMES = [s * 24 + t * 6 + k for s in range(3) for t in range(4) for k in range(4)]

def wall(px, py, north, off):
    """the place on the wall under a pixel of the picture, so far in front of it"""
    a = (px - 64) / 64 - .5 if north else -.5 + (64 - px) / 64; x, y = (a, -.5) if north else (-.5, a); h = (224 + (x + y) * 32 - py) / PZ
    return np.array([x + (0 if north else off), y + (off if north else 0), max(h, .005)])

def thin(b):
    """Zhang and Suen: a shape's middle lines"""
    b = np.pad(b, 1).astype(np.uint8)
    while True:
        gone = 0
        for s in (0, 1):
            p = [np.roll(b, d, (0, 1)) for d in ((1, 0), (1, -1), (0, -1), (-1, -1), (-1, 0), (-1, 1), (0, 1), (1, 1))]; n = sum(p); a = sum((p[i] == 0) & (p[(i + 1) % 8] == 1) for i in range(8))
            c = (p[0] * p[2] * p[4] == 0) & (p[2] * p[4] * p[6] == 0) if s == 0 else (p[0] * p[2] * p[6] == 0) & (p[0] * p[4] * p[6] == 0); k = (b == 1) & (n >= 2) & (n <= 6) & (a == 1) & c; b[k] = 0; gone += k.sum()
        if not gone: return b[1:-1, 1:-1] > 0

def lines(sk):
    """the middle lines from fork to fork, as rows of pixels"""
    S = {(x, y) for y, x in zip(*np.nonzero(sk))}; D = [(1, 0), (0, 1), (-1, 0), (0, -1), (1, 1), (1, -1), (-1, 1), (-1, -1)]
    def near(p):
        q = [(p[0] + d[0], p[1] + d[1]) for d in D]; q = [k for k in q if k in S]; return [k for k in q if abs(k[0] - p[0]) + abs(k[1] - p[1]) == 1 or not any(abs(j[0] - p[0]) + abs(j[1] - p[1]) == 1 and abs(j[0] - k[0]) + abs(j[1] - k[1]) == 1 for j in q)]
    nb = {p: near(p) for p in S}; used, out = set(), []
    for p in sorted(S, key=lambda p: (len(nb[p]) == 2, -p[1])):
        for q in nb[p]:
            if (p, q) in used: continue
            row = [p, q]; used |= {(p, q), (q, p)}
            while len(nb[row[-1]]) == 2:
                k = [j for j in nb[row[-1]] if j != row[-2]]
                if not k or (row[-1], k[0]) in used: break
                used |= {(row[-1], k[0]), (k[0], row[-1])}; row.append(k[0])
            out.append(np.array(row, float))
    return out

def simple(r, tol):
    if len(r) < 3: return r
    a, b = r[0], r[-1]; d = b - a; l = np.hypot(*d); e = np.abs(d[0] * (r[:, 1] - a[1]) - d[1] * (r[:, 0] - a[0])) / l if l > .5 else np.hypot(*(r - a).T); i = int(np.argmax(e))
    return np.stack([a, b]) if e[i] < tol else np.concatenate([simple(r[:i + 1], tol)[:-1], simple(r[i:], tol)])

def vine(v, lod, W, rng, pic, twigs):
    m = F.Mesh(); north = v % 6 > 1; season = v // 24; out = np.array([0, 1., 0]) if north else np.array([1., 0, 0]); rows, wide = twigs
    if season != 1 or lod == 0:
        for r in rows:
            if len(r) < ([0, 5, 9] if season == 0 else [4, 7, 14])[lod]: continue
            q = simple(r, [.9, 1.6, 3.][lod]); P = np.array([wall(x + .5, y + .5, north, .03) for x, y in q]); w = np.array([wide[int(y), int(x)] for x, y in q]) / 64 * [1, 1.1, 1.5][lod] * (W if season == 0 else 1.); w = np.clip(w, .018, .09)
            d = np.gradient(P, axis=0); side = un(np.cross(out, un(d + 1e-9))); k = len(P); A = np.concatenate([P - side * w[:, None] / 2, P + side * w[:, None] / 2]); s = np.array([.62 + .3 * (x * 7 % 5) / 5 for x, y in q])
            m.add(A, np.concatenate([un(out - side * .7), un(out + side * .7)]), 0, np.r_[s * .8, s], rng.random(), 0., .1, [t for i in range(k - 1) for t in (i, i + 1, k + i, k + i, i + 1, k + i + 1)])
    if not season: return m
    p = pic[..., :3]; al = pic[..., 3] > 128; full = al if season == 1 else al & ((p.max(2) - p.min(2)) / np.maximum(p.max(2), 1) > .33); lum = N.gaussian_filter(p.mean(2) * al, 1.2) / np.maximum(N.gaussian_filter(al.astype(float), 1.2), .05); lo, hi = np.percentile(lum[full], [5, 95]); lit = np.clip((lum - lo) / (hi - lo), 0, 1)
    at_ = N.binary_erosion(N.binary_closing(np.pad(full, 6), np.ones((3, 3)), 2)[6:-6, 6:-6], np.ones((3, 3)), 2 if season == 1 else 1) & (al if season == 1 else full); ys, xs = np.nonzero(at_ if at_.sum() > .3 * full.sum() else full); order = rng.permutation(len(xs))
    def put(gap, ln, w, off, back):
        free = np.ones(full.shape, bool); yy, xx = np.mgrid[:256, :128]
        for i in order:
            x, y = xs[i], ys[i]
            if not free[y, x]: continue
            free[max(0, y - 14):y + 15, max(0, x - 14):x + 15] &= ((yy - y) ** 2 + (xx - x) ** 2 > gap ** 2)[max(0, y - 14):y + 15, max(0, x - 14):x + 15]
            u = rng.random(7); c = wall(x + .5, y + .5, north, off + .045 * u[0]); a = (1 if u[1] > .5 else -1) * (.45 + 1.0 * u[2]); t1 = np.array([1., 0, 0]) if north else np.array([0, 1., 0]); down = np.array([0, 0, -1.]) * np.cos(a) + t1 * np.sin(a); nor = un(out + (u[3:6] - .5) * .9 + [0, 0, .25]); l = ln * (.8 + .4 * u[6]); s = (.30 + .2 * lit[y, x]) if back else np.clip(.5 + .5 * lit[y, x] + .12 * (u[4] - .5), .4, 1) * [1, 1, .80][lod]
            side = un(np.cross(nor, down)); at = c - down * l * .45; tip = at + down * l + nor * l * .16; mid = at + down * l * .4 + nor * l * .10
            if back or lod == 2: m.add([at - side * l * .3 * w, mid - side * l * .42 * w, tip, mid + side * l * .42 * w] if back else [at, mid - side * l * .56 * w, tip, mid + side * l * .56 * w], nor, [0, .1, .3, .1], s, u[5], .7 if back else 1, l, (0, 1, 2, 0, 2, 3))
            else: m.add([at, mid - side * l * .58 * w, tip, mid + side * l * .58 * w], [nor, un(nor - side * .5), un(nor + down * .2), un(nor + side * .5)], [0, .4, .8, .4], [s * .7, s * .86, s, s], u[5], [.7, 1, 1, 1], l, (0, 1, 2, 0, 2, 3))
    if season == 1: put([7.5, 8.5, 0][lod] or 13, [.13, .16, .22][lod], 1.1, .0 if lod < 2 else .02, True)
    put([3.4, 5.0, 8.][lod] if season == 1 else [3.9, 5.2, 7.6][lod], [.092, .13, .20][lod], W, .04, False)
    return m

def main():
    png, out = sys.argv[1:3]; only = [int(x) for x in sys.argv[3:]] or NAMES; V = G.View(4, crop=True); models, rows = {}, []; load = lambda v: np.asarray(Image.open(f"{png}/f_wallvines_1_{v}.png").convert("RGBA")).astype(float); size = 3.2
    for v in only:
        pic = load(v); want = (pic[..., 3] > 128).sum(); bare = load(v % 24)[..., 3] > 90; twigs = (lines(thin(bare)), 2 * N.maximum_filter(N.distance_transform_edt(bare), 3) - .6); H = (224 - np.nonzero(pic[..., 3] > 128)[0].min()) / PZ
        def mesh(lod, W): return vine(v, lod, W, np.random.default_rng(1300 + v % 24 * 13 + lod), pic, twigs)
        def show(lod, W, col, snow=0):
            m = mesh(lod, W); d = dict(size=size, H=H, reach=.6); a, i = F.finish(m, size); vao, inst = V.mesh(a.tobytes(), i.tobytes()); V.set("uFlower", tuple(col[0])); V.set("uBloom", (0, 0, 0, 0)); V.set("uHeart", (0, 0, 0)); return V.draw([(vao, inst, len(i), 0, d, [G.inst(leaf=(*col[1], 1), snow=snow)], [0, 0, 0, 0], 1., (1, 1, 1))], 128, 256, FOOT), len(i) // 3
        Ws = []
        for lod in range(3):
            lo, hi = .4, 1.25
            for _ in range(7): W = (lo * hi) ** .5; c = (show(lod, W, (F.W1,) * 4)[0][..., 3] / 255).sum(); lo, hi = (W, hi) if c < want else (lo, W)
            Ws.append(W)
        if v < 24: q = F.solid(pic).mean(0) / 255; k = [q, q]; r = F.solid(show(0, Ws[0], k)[0]).mean(0) / 255; k = [q * q / r] * 2
        else: k = F.colours(lambda c: show(0, Ws[0], c)[0], pic)
        im = [show(l, Ws[l], k) for l in range(3)]; ims = [pic, *[i[0] for i in im], show(0, Ws[0], k, 1)[0]]; cov = [round(float((i[0][..., 3] / 255).sum() / want), 2) for i in im]
        print(v, "H %.2f" % H, "W", [round(float(w), 2) for w in Ws], "tris", [i[1] for i in im], "cover", cov, "mean", solid(pic), solid(ims[1]), solid(ims[3]), flush=True)
        s = Image.new("RGBA", (76 * 5, 220), (122, 112, 102, 255)); x0 = 58 if v % 6 > 1 else 0
        for x, a in enumerate(ims): s.alpha_composite(Image.fromarray(np.clip(a, 0, 255).astype(np.uint8), "RGBA").crop((x0, 6, x0 + 70, 226)), (76 * x, 0))
        rows.append(s); models[v] = dict(v=v, size=size, H=H, reach=.6, bark=k[0], blade=k[1], lods=[F.finish(mesh(l, Ws[l]), size) for l in range(3)])
    n = (len(rows) + 3) // 4; s = Image.new("RGB", (390 * 4, 224 * n)); [s.paste(r.convert("RGB"), (390 * (k % 4), 224 * (k // 4))) for k, r in enumerate(rows)]
    os.makedirs(out, exist_ok=True); s.save(f"{out}/compare.png"); C.write(f"{out}/vines.bin", models, NAMES if len(models) == len(NAMES) else only)
solid = lambda a: F.solid(a).mean(0).round()
if __name__ == "__main__": main()
