#!/usr/bin/env python3
"""Real garden plants (vegetation_ornamental_01): the clipped hedges 0-7, 10-13, the topiary 8 and 9, the flowerbeds 16-23, 28-30 and the same faded in autumn, 16 on. Made here, fitted to the game's pictures.
The camera never turns and a hedge has its place in a row, so they are not turned either and have only the sides one sees.

usage: packgarden.py PNGDIR OUTDIR [number ...]   writes OUTDIR/garden.bin and OUTDIR/compare.png; vertices as packplants.py's
"""
import os, sys
import numpy as np
from PIL import Image
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import packcrop as C, packplants as F, glview as G
PZ, FOOT, un, UP = C.PZ, F.FOOT, C.un, F.UP
BEDS = [*range(16, 24), *range(28, 31)]; NAMES = [*range(14), *BEDS, *[b + 16 for b in BEDS]]
ARMS = {0: "WE", 1: "NS", 2: "WN", 3: "ES", 4: "WE", 5: "NS", 6: "WN", 7: "ES", 10: "EN", 11: "WS", 12: "EN", 13: "WS"}   # (veg/scripts/hedgefit.py: the outlines)
D, R0, R1 = .27, .54, .49   # half a hedge's depth, how far it goes north and west (into its neighbour), south and east

def cut(m, at, nor, down, ln, w, sky, tone, ph, lod):
    """one clipped leaf lying on a face: a kite, one half in the other's shade"""
    side = un(np.cross(nor, down)); tip = at + down * ln + nor * ln * .15; mid = at + down * ln * .45 + nor * ln * .13
    if lod == 2: m.add([at - side * w * .6, at + side * w * .6, tip], un(nor + [0, 0, .25]), [.1, .1, .5], [sky * .8, sky * .8, sky], ph, tone, ln, (0, 1, 2)); return
    m.add([at, mid - side * w / 2, tip, mid + side * w / 2], [un(nor + [0, 0, .25]), un(nor - side * .5), un(nor + down * .15 + [0, 0, .25]), un(nor + side * .5)], [0, .3, .6, .3], [sky * .62, sky * .82, sky, sky], ph, [tone * .6, tone, tone, tone], ln, (0, 1, 2, 0, 2, 3))

def hedge(v, lod, W, H, rng, _):
    m = F.Mesh(); e = .035; h = H - .03; B = [(-D, D, -D, D)] + [dict(W=(-R0, D, -D, D), E=(-D, R1, -D, D), N=(-D, D, -R0, D), S=(-D, D, -D, R1))[a] for a in ARMS[v]]
    B += dict(EN=[(-.46, D, -D, D)], WS=[(-D, D, -.46, D)]).get(ARMS[v], [])   # (those two corners are full on the outside)
    def within(p, k, f):   # behind another part's leaves, or on a face it shares with one before it
        for j, b in enumerate(B):
            if j == k or not (b[0] - 1e-6 <= p[0] <= b[1] + 1e-6 and b[2] - 1e-6 <= p[1] <= b[3] + 1e-6): continue
            if j < k or f < 2 and p[f] < b[1 + 2 * f] - 1e-6: return True
        return False
    dark = lambda z: .30 + .30 * z / H
    for k, (x0, x1, y0, y1) in enumerate(B):   # what is dark behind the leaves
        x1 -= e; y1 -= e; t = h - e
        for q, n, s in (([(x1, y1, 0), (x1, y0, 0), (x1, y0, t), (x1, y1, t)], (1, 0, 0), (dark(0), dark(0), dark(t), dark(t))), ([(x0, y1, 0), (x1, y1, 0), (x1, y1, t), (x0, y1, t)], (0, 1, 0), (dark(0), dark(0), dark(t), dark(t))), ([(x0, y1, t), (x1, y1, t), (x1, y0, t), (x0, y0, t)], (0, 0, 1), (.62,) * 4)):
            m.add(q, n, 0, s, .5, .0, .1, (0, 1, 2, 0, 2, 3))
    den = [300, 140, 52][lod]; ln = [.092, .135, .215][lod]
    for k, (x0, x1, y0, y1) in enumerate(B):
        for f, area in enumerate(((y1 - y0) * h, (x1 - x0) * h, (x1 - x0) * (y1 - y0))):
            n = int(den * area * (1.2 if f == 2 else 1)); U = rng.random((n, 7))
            for u in U:
                p = np.array([(x1, y0 + (y1 - y0) * u[0], h * u[1] ** .92), (x0 + (x1 - x0) * u[0], y1, h * u[1] ** .92), (x0 + (x1 - x0) * u[0], y0 + (y1 - y0) * u[1], h)][f]); nor = np.eye(3)[f]
                if within(p, k, f): continue
                a = (1 if u[5] > .5 else -1) * (.7 + 1.1 * u[2]) if f < 2 else u[2] * 6.28; t1 = np.eye(3)[1 if f == 0 else 0]; down = np.array([0, 0, -1.]) * np.cos(a) + t1 * np.sin(a) if f < 2 else np.array([np.cos(a), np.sin(a), 0])
                g = np.clip(p[2] / H, 0, 1); s = (.46 + .44 * g ** 1.3) if f < 2 else .97; s *= .80 + .40 * u[3]; cut(m, p + down * -ln * .5 + nor * (u[4] - .6) * .05, un(nor + (U[0, :3] - .5) * .1 + (np.array([u[5], u[6], u[3]]) - .5) * [.6, .6, .3][lod]), down, ln * (.75 + .5 * u[5]), ln * .62 * W, min(s, 1) * [1, 1, .84][lod], np.clip(.35 + .6 * g + .3 * (u[6] - .5), .2, 1) * np.clip((p[2] - .10) / .22, .05, 1), u[4], lod)
    return m

def topiary(v, lod, W, H, rng, wide):
    m = F.Mesh(); r = lambda z: wide * (np.clip(1 - z / H, 0, 1) ** .44 * np.clip(.74 + z / H * 1.6, 0, 1) if v == 8 else np.sqrt(np.clip(1 - np.clip(z / H, 0, 1) ** 2.2, 0, 1)) * np.clip(.86 + z / H, 0, 1)); n = [420, 210, 54][lod]; ln = [.085, .115, .20][lod]
    if v == 9: n = int(n * 1.1)
    z = np.linspace(0, H * .96, [6, 5, 3][lod]); q = np.linspace(-np.pi * .35, np.pi * .85, [9, 7, 5][lod]); P = np.array([(r(a) * .88 * np.cos(b), r(a) * .88 * np.sin(b), a) for a in z for b in q]); w = len(q); m.add(P, un(np.concatenate([P[:, :2], np.full((len(P), 1), .1)], 1)), 0, .30 + .30 * P[:, 2] / H, .5, 0, .1, [x for i in range(len(z) - 1) for j in range(w - 1) for x in (i * w + j, i * w + j + 1, i * w + w + j, i * w + w + j, i * w + j + 1, i * w + w + j + 1)])
    for u in rng.random((n, 6)):
        a = -np.pi * .42 + u[0] * np.pi * 1.34; t = u[1] ** (1.35 if v == 8 else 1.) * .98 * H; o = np.array([np.cos(a), np.sin(a), 0]); sl = (r(t + .02) - r(t - .02)) / .04; nor = un(o + [0, 0, np.clip(-sl, 0, 3)]); p = o * r(t) + [0, 0, t]; b = (u[2] - .5) * 1.4 if v == 8 else (1 if u[5] > .5 else -1) * (.7 + .9 * u[2]); down = un(np.array([0, 0, 1.]) * (1 if v == 8 else -1) * np.cos(b) + np.array([-o[1], o[0], 0]) * np.sin(b) + o * .15); down = un(down - nor * (down @ nor))
        g = t / H; cut(m, p - down * ln * .5, un(nor + (u[3:] - .5) * .5), down, ln * (.8 + .4 * u[3]), ln * .5 * W, min(1, (.45 + .5 * g) * (.8 + .4 * u[4])), np.clip(.3 + .6 * g + .3 * (u[5] - .5), .15, 1), u[4], lod)
    return m

def bed(v, lod, W, H, rng, pic):
    """a flowerbed: dark leaves over the soil, a flower where the picture has one, in the nearer of its two colours, stones where it is grey"""
    m = F.Mesh(); e = .485; m.add([(-e, -e, .004), (e, -e, .004), (e, e, .004), (-e, e, .004)], (0, 0, 1), 0, .34, .5, 1, .1, (0, 1, 2, 0, 2, 3)); grey, kind = pic; n = [12, 11, 7][lod]
    for i in range(n * n):
        x, y = ((np.array([i % n, i // n]) + .5 + (rng.random(2) - .5) * .55) / n - .5) * .93; U = rng.random(6); px, py = int(64 + (x - y) * 64), int(224 + (x + y) * 32); py = min(max(py - 4, 0), 255)
        if grey[py, px]:   # a stone (fewer than there are flowers)
            if (i % n + i // n) % 2 and lod < 2: continue
            r = .085 * (.8 + .5 * U[0]) * [1, 1, 1.2][lod]; k = [6, 5, 4][lod]; q = np.arange(k) * 6.2832 / k + U[1] * 6; ring = np.stack([x + r * np.cos(q) * 1.15, y + r * np.sin(q), np.full(k, .0)], 1); top = ring * [.62, .62, 0] + np.array([x, y, 0]) * .38 + [0, 0, r * (.9 + .4 * U[2])]
            m.add(np.concatenate([ring, top, [[x, y, r * (1.15 + .4 * U[2])]]]), un(np.concatenate([ring - [x, y, -.02], top - [x, y, 0], [[0, 0, 1]]])), 0, np.r_[np.full(k, .5), np.full(k, .85), 1.] * (.8 + .2 * U[3]), .5, 0, .1, [t for j in range(k) for t in (j, (j + 1) % k, k + j, k + j, (j + 1) % k, k + (j + 1) % k, k + j, k + (j + 1) % k, 2 * k)]); continue
        z = .05 + .06 * U[0]
        for j in range([1, 0, 0][lod]): a = U[1] * 6.28 + j * 2.4; F.leaf(m, np.array([x, y, .02 + .02 * j]), a, .11 * (.8 + .4 * U[2]), .055 * W, .7, -.2, .5 + .2 * U[3], 1, U[4], 1)
        r = .046 * (.85 + .35 * U[2]) * [1, 1.12, 1.75][lod]; a0 = U[5] * 6.28; m.on = 1. if kind[py, px] else .5; nor = un(UP + (U[:3] - .5) * .5); s = .82 + .18 * U[3]; c = np.array([x, y, z])
        if lod: u_ = un(np.cross(nor, [0, 1, .2])); w_ = np.cross(nor, u_); m.add([c + r * (u_ * np.cos(q) + w_ * np.sin(q)) for q in a0 + np.arange(4) * 1.5708], nor, .5, [s * .62, s, s * .85, s], U[4], 1, .1, (0, 1, 2, 0, 2, 3))
        else: k = 5; u_ = un(np.cross(nor, [0, 1, .2])); w_ = np.cross(nor, u_); m.add([c] + [c + r * (u_ * np.cos(q) + w_ * np.sin(q)) + nor * r * .2 for q in a0 + np.arange(k) * 6.2832 / k], nor, .5, [s * .6] + [s] * k, U[4], 1, .1, [t for j in range(k) for t in (0, 1 + j, 1 + (j + 1) % k)])
        m.on = 0.
    return m

def main():
    png, out = sys.argv[1:3]; only = [int(x) for x in sys.argv[3:]] or NAMES; V = G.View(4, crop=True); models, rows = {}, []; load = lambda v: np.asarray(Image.open(f"{png}/vegetation_ornamental_01_{v}.png").convert("RGBA")).astype(float)
    for v in only:
        pic = load(v); al = pic[..., 3] > 128; ys, xs = np.nonzero(al); top = ys.min(); want = al.sum(); size = 3.2; col = None
        if v > 13:
            make, H, size = bed, .14, 1.6; p = pic[..., :3]; sat = (p.max(2) - p.min(2)) / np.maximum(p.max(2), 1); full = al & (p.max(2) > 90); grey = full & (sat < .17 if v < 32 else sat < .10); green = al & (p[..., 1] >= p[..., 0]) & (p[..., 1] >= p[..., 2]) & ~grey; fl = full & ~grey & ~green; q = p[fl]; c = np.stack([np.percentile(q, 85, 0), np.percentile(q[np.argsort(q[:, 1] - q[:, 0])], 15, 0)])
            c = np.stack([q[np.argmax(q[:, 1] - q[:, 0])], q[np.argmin(q[:, 1] - q[:, 0])]])
            for _ in range(15): g = np.argmin(((q[:, None] - c[None]) ** 2).sum(2), 1); c = np.stack([q[g == k].mean(0) if (g == k).any() else c[k] for k in (0, 1)])
            from scipy import ndimage as N; cnt = N.uniform_filter(grey.astype(float), 9); share = cnt > .5 * np.maximum(N.uniform_filter(al.astype(float), 9), .02) * .7
            near = np.argmin(((p[:, :, None] - c[None, None]) ** 2).sum(3), 2); mix = N.uniform_filter(np.where(fl, near * 2. - 1, 0), 5) > 0; extra = (share & (v % 16 not in (0, 1, 2)), mix); stone = p[grey].mean(0) if grey.sum() > 60 else np.array([120, 120, 118.]); col = [stone / 255 / .72, p[green].mean(0) / 255 / .55 if green.sum() > 30 else np.array([.2, .25, .12]), *[np.clip(c[k].mean() + (c[k] - c[k].mean()) * 1.25, 4, 255) / 255 / .60 for k in (1, 0)]]
        elif v in (8, 9): make, H, extra = topiary, (224 - top) / PZ, (xs.max() - xs.min()) / 2 / 90.5
        else: make, H, extra = hedge, 1.45 if v in (0, 1, 2, 3, 10, 11) else .85, None
        def mesh(lod, W, H): return make(v, lod, W, H, np.random.default_rng(1100 + v % 16 * 13), extra)
        def show(lod, W, H, col, snow=0):
            m = mesh(lod, W, H); d = dict(size=size, H=H, reach=.6); a, i = F.finish(m, size); vao, inst = V.mesh(a.tobytes(), i.tobytes()); V.set("uFlower", tuple(col[0])); V.set("uBloom", (*col[2], 1)); V.set("uHeart", tuple(col[3])); return V.draw([(vao, inst, len(i), 0, d, [G.inst(leaf=(*col[1], 1), snow=snow)], [0, 0, 0, 0], 1., (1, 1, 1))], 128, 256, FOOT), len(i) // 3
        W = 1.
        if v < 14:
            for _ in range(5): H += (int(np.argmax((show(0, 1., H, (F.W1,) * 4)[0][..., 3] > 100).any(1))) - top) / PZ
            col = F.colours(lambda c: show(0, 1., H, c)[0], pic)
        im = [show(l, W, H, col) for l in range(3)]; ims = [pic, *[i[0] for i in im], show(0, W, H, col, 1)[0]]; cov = [round(float((i[0][..., 3] / 255).sum() / want), 2) for i in im]
        print(v, make.__name__, "H %.2f" % H, "tris", [i[1] for i in im], "cover", cov, "mean", solid(pic), solid(ims[1]), solid(ims[3]), flush=True)
        s = Image.new("RGBA", (128 * 5, 190), (84, 90, 52, 255))
        for x, a in enumerate(ims): s.alpha_composite(Image.fromarray(np.clip(a, 0, 255).astype(np.uint8), "RGBA").crop((0, 66, 128, 256)), (128 * x, 0))
        rows.append(s); models[v] = dict(v=v, size=size, H=max(H, .31), reach=.6, bark=col[0], blade=col[1], bloom=col[2:], lods=[F.finish(mesh(l, W, H), size) for l in range(3)])
    n = (len(rows) + 2) // 3; s = Image.new("RGB", (640 * 3, 190 * n)); [s.paste(r.convert("RGB"), (640 * (k % 3), 190 * (k // 3))) for k, r in enumerate(rows)]
    os.makedirs(out, exist_ok=True); s.save(f"{out}/compare.png"); C.write(f"{out}/garden.bin", models, NAMES)
solid = lambda a: F.solid(a).mean(0).round()
if __name__ == "__main__": main()
