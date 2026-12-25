#!/usr/bin/env python3
"""Real crops: the fields' plants (vegetation_farm_01: wheat 0-5, dead corn 32-39, dead soybeans 40-47) as solid stalks, blades and ears, made here (ProcThreeTree has them as three crossed pictures only)
and fitted to the game's pictures: height, how much they cover, two colours. A field has a plant on every square: no cut-out pictures, few pixels, three levels.

usage: packcrop.py PNGDIR OUTDIR [number ...]   writes OUTDIR/crops.bin and OUTDIR/compare.png
Vertices as pack.py's; aAux: brightness, phase, 0 the stalks' colour .. 1 the blades' and ears', the blade's length / 2. A model's bark = the stalks' colour, season 3 = the blades'.
"""
import os, sys
import numpy as np
from PIL import Image
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import pack as K, glview as G
NAMES = list(range(6)) + list(range(32, 48)); PZ = 78.38
un = lambda v: v / (np.linalg.norm(v, axis=-1, keepdims=True) + 1e-9)

class Mesh:
    def __init__(s): s.p, s.n, s.a, s.i = [], [], [], []
    def add(s, p, n, hold, sky, phase, tone, ln, tri):
        b = len(s.p); m = len(p); f = lambda v: np.broadcast_to(v, m)
        s.p += [*np.asarray(p, float)]; s.n += [(*q, h) for q, h in zip(np.broadcast_to(n, (m, 3)), f(hold))]; s.a += [*zip(f(sky), f(phase), f(tone), f(ln / 2))]; s.i += [b + k for k in tri]
    def ribbon(s, pts, w, side, sky, tone, phase, hold=None, up=.6):
        """a blade: a strip along pts, w wide at each, across `side`; its light comes from above more than its face says"""
        pts = np.asarray(pts, float); k = len(pts); w = np.asarray(w, float); d = un(np.gradient(pts, axis=0)); sd = un(np.broadcast_to(side, pts.shape) - d * (np.broadcast_to(side, pts.shape) * d).sum(1, keepdims=True)); n = un(np.cross(sd, d)); n = np.where(n[:, 2:] < 0, -n, n); n = un(n + [0, 0, up])
        ln = float(np.linalg.norm(np.diff(pts, axis=0), axis=1).sum()); hold = np.linspace(0, 1, k) if hold is None else hold; tip = w[-1] < 1e-4; P = [q for j in range(k) for q in ((pts[j] - sd[j] * w[j] / 2, pts[j] + sd[j] * w[j] / 2) if not (tip and j == k - 1) else (pts[j],))]; r = lambda v: np.repeat(np.broadcast_to(v, k), 2)[:len(P)]
        T = [t for j in range(k - 1) for t in ((2 * j, 2 * j + 1, 2 * j + 2) + (() if tip and j == k - 2 else (2 * j + 2, 2 * j + 1, 2 * j + 3)))]
        s.add(P, np.repeat(n, 2, axis=0)[:len(P)], r(hold), r(sky), phase, r(tone), ln, T)
    def stalk(s, pts, w, sky, tone, phase, lod, hold=0.):
        """a stem: two strips crossed (one far away) turned to the camera's side"""
        cam = np.array([1, -1, 0]) / 2 ** .5
        s.ribbon(pts, w, cam, sky, tone, phase, np.broadcast_to(hold, len(pts)), .3)
        if lod == 0: s.ribbon(pts, w, [.7, .7, 0], sky, tone, phase, np.broadcast_to(hold, len(pts)), .3)

def arch(root, a, ln, rise, fall, k):
    """a blade's middle line: out and up of the stalk, over, and down"""
    t = np.linspace(0, 1, k); o = np.array([np.cos(a), np.sin(a), 0]); return root + np.outer(t * ln * (1 - .18 * t * fall), o) + np.outer(ln * (rise * t - (rise + fall) * t ** 2 * .9), [0, 0, 1])

def wheat(v, lod, W, H, rng):
    m = Mesh(); n = [120, 96, 150, 140, 100, 124][v]; k = [n, n * 55 // 100, n // 5][lod]; w = .0125 * W * [1, 1.4, 2.6][lod]; q = [4, 3, 2][lod]
    P = rng.uniform(-.47, .47, (n, 2)); hs = rng.uniform(.52, .97, n); hs[:3] = 1; lean = rng.normal(0, .10, (n, 2)); ph = rng.random(n); bow = rng.random(n); L = rng.random((n, 4))
    for i in range(k):
        h = H * hs[i]; t = np.linspace(0, 1, q); pts = np.stack([P[i, 0] + lean[i, 0] * t ** 2, P[i, 1] + lean[i, 1] * t ** 2, h * .84 * t], 1); tone = .5 + .5 * bow[i]; m.stalk(pts, np.full(q, w), .30 + .66 * t * tone, .1 + .9 * t * tone, ph[i], 1, t ** 2 * .5)
        e = pts[-1]; d = un(np.array([lean[i, 0] * 2.5 + .10 * (bow[i] - .5), lean[i, 1] * 2.5, 1. - .5 * (bow[i] > .7)])); ln = .19 * (h / 1.25) ** .5; ew = .030 * W ** .5 * [1, 1.25, 2.][lod]; E = np.stack([e, e + d * ln * .4, e + d * ln]) if lod < 2 else np.stack([e, e + d * ln])
        for sd in ([1, -1, 0],): m.ribbon(E, [ew * .6, ew, 0] if lod < 2 else [ew, 0], sd, 1., 1., ph[i], [.5, .6, .8] if lod < 2 else [.5, .8], .5)
        if lod < 2 and L[i, 0] < .4: a = L[i, 1] * 6.28; z = h * (.15 + .4 * L[i, 2]); m.ribbon(arch(np.array([P[i, 0], P[i, 1], z]), a, .20 + .16 * L[i, 3], 1.1, .5, 3 + (lod == 0)), np.array([1, .8, .5, 0] if lod == 0 else [1, .8, 0]) * .022 * W * (1 + .4 * lod), [-np.sin(a), np.cos(a), 0], .42 + .4 * z / H, .35 + .4 * z / H, ph[i])
    if lod < 2:   # the undergrowth: short dark blades
        for i in range([50, 16][lod]): x, y = rng.uniform(-.48, .48, 2); a = rng.random() * 6.28; h = H * rng.uniform(.18, .38); m.ribbon([[x, y, 0], [x + .06 * np.cos(a), y + .06 * np.sin(a), h]], [.028 * W * (1 + .7 * lod), 0], [1, -1, 0], [.26, .5], [0, .35], rng.random())
    return m

TALL = {32: (2, 5), 33: (1, 6), 34: (0, 6), 35: (2, 7), 36: (1, 6), 37: (0, 7), 38: (0, 6), 39: (1, 6)}   # corn: whole stalks, broken ones
def corn(v, lod, W, H, rng):
    m = Mesh(); a_, b_ = TALL[v]; n = a_ + b_; ph = rng.random(n); sp = rng.permutation(9)[:n] if n <= 9 else rng.integers(0, 9, n); seg = [6, 4, 2][lod]
    for i in range(n):
        x, y = (np.array([sp[i] % 3, sp[i] // 3]) - 1) * .29 + rng.uniform(-.09, .09, 2); x, y = (x * .6, y * .6) if i < max(1, a_) else (x, y); h = H * (1. if i == 0 else rng.uniform(.84, .97) if i < max(1, a_) else rng.uniform(.34, .66)); lean = rng.normal(0, .07, 2) * h; t = np.linspace(0, 1, seg); wob = rng.normal(0, .012, (6, 2))[:seg] * (t[:, None] > 0)
        pts = np.stack([x + lean[0] * t ** 2 + wob[:, 0], y + lean[1] * t ** 2 + wob[:, 1], h * t], 1); m.stalk(pts, .030 * W ** .5 * (1 - .5 * t) * (1 + .12 * np.sin(t * 25)) * [1, 1.15, 1.5][lod], .55 + .4 * t, .75 * np.clip(t * h / H * 1.5 - .45, 0, 1), ph[i], lod)
        nl = int(round((8 if i < max(1, a_) else 4) * [1, .9, .6][lod])); R = rng.random((9, 6))
        for j in range(nl):
            u = .30 + .68 * (j + R[j, 0] * .6) / nl; f = u * (seg - 1); g = int(min(f, seg - 2)); root = pts[g] + (pts[g + 1] - pts[g]) * (f - g); a = [2.36, -.78][j % 2] * 1. + (R[j, 1] - .5) * 2.2; ln = (.22 + .22 * R[j, 2]) * (1.15 if u > .8 else 1); fall = .45 + .9 * R[j, 3]; hi = root[2] / H; k = [6, 5, 3][lod]; tt = np.linspace(0, 1, k)
            m.ribbon(arch(root, a, ln, .9 + .9 * R[j, 4], fall, k), .046 * W * np.sin(np.pi * np.clip(tt * .8 + .2, 0, 1)) ** .7 * (tt < 1) * [1, 1.1, 1.4][lod], [-np.sin(a), np.cos(a), .25], np.clip(.62 + .5 * hi + .1 * tt, 0, 1), np.clip(.15 + .8 * hi + .35 * tt, 0, 1), ph[i])
    for j in range([20, 11, 5][lod]):   # what lies on the ground
        x, y = rng.uniform(-.36, .36, 2); a = rng.random() * 6.28; c = rng.uniform(-2.8, 2.8); t = np.linspace(0, 1, [5, 4, 3][lod]); ln = rng.uniform(.26, .55); d = a + c * (t - .5); pts = np.stack([x + (t - .5) * ln * np.cos(d), y + (t - .5) * ln * np.sin(d), .02 + .05 * np.sin(t * 3.14)], 1)
        m.ribbon(pts, .040 * W * np.sin(np.pi * (t * .86 + .07)) * [1, 1.2, 1.6][lod], [-np.sin(a), np.cos(a), 0], .52, .0, rng.random(), 0 * t)
    return m

SOY = {40: 3, 41: 4, 42: 2, 43: 3, 44: 4, 45: 2, 46: 3, 47: 1}
def soy(v, lod, W, H, rng):
    m = Mesh(); n = SOY[v]; seg = [5, 4, 2][lod]; a0 = rng.random() * 6.28
    def leaf(at, a, ln, ph, hi):
        o = np.array([np.cos(a), np.sin(a), 0]); f = rng.uniform(.1, .7); t = np.array([0, .5, 1]) if lod < 2 else np.array([0, 1]); pts = at + np.outer(t * ln, o) + np.outer(ln * (.25 * t - (f + .3) * t ** 2), [0, 0, 1]); w = ln * .46 * W
        if lod < 2: m.ribbon(pts, [w * .35, w, 0], [-np.sin(a), np.cos(a), .3], .7 + .3 * hi, [.6, .8, 1.], ph)
        else: m.ribbon(pts, [w * .9, 0], [-np.sin(a), np.cos(a), .3], .7 + .3 * hi, .8, ph)
    for i in range(n):
        r = 0 if n == 1 else rng.uniform(.18, .34); x, y = r * np.cos(a0 + 6.28 * i / n), r * np.sin(a0 + 6.28 * i / n); h = H * (1 if i == 0 else rng.uniform(.6, .88)); t = np.linspace(0, 1, seg); lean = rng.normal(0, .08, 2) * h; wob = rng.normal(0, .02, (5, 2))[:seg] * (t[:, None] > 0); ph = rng.random()
        pts = np.stack([x + lean[0] * t + wob[:, 0], y + lean[1] * t + wob[:, 1], h * t], 1); m.stalk(pts, .024 * (1 - .6 * t) * [1, 1.2, 1.7][lod], .5 + .3 * t, .1 + .3 * t, ph, lod); nb = 9
        for j in range(nb):
            u = .28 + .70 * (j + .5) / nb; f = u * (seg - 1); g = int(min(f, seg - 2)); at = pts[g] + (pts[g + 1] - pts[g]) * (f - g); a = j * 2.4 + i + rng.normal(0, .3); ln = .20 * (1.15 - .6 * u) * h ** .5; e = at + ln * np.array([np.cos(a), np.sin(a), .55]); hi = e[2] / H; k = rng.random()
            if lod < 2: m.stalk([at, e], [.014, .010], .62, .3, ph, 1)
            for q in range([3, 2, 1][lod]): leaf(e - (e - at) * .22 * q, a + [0, 1.5, -1.5][q] + rng.normal(0, .2), .125 * rng.uniform(.8, 1.15) * [1, 1.15, 1.9][lod], k, hi)
    for j in range([5, 3, 1][lod]): leaf(np.array([*rng.uniform(-.36, .36, 2), .02]), rng.random() * 6.28, .11, 0, .1)
    return m

def finish(m, size):
    a = np.zeros(len(m.p), K.VT); P, N, A = map(np.array, (m.p, m.n, m.a)); a["p"][:, :3] = np.clip(np.round(P / size * 32767), -32767, 32767); a["p"][:, 3] = 0; N = N.copy(); N[:, 3] = np.clip(N[:, 3], 0, 1); a["n"] = np.clip(np.round(N * 127), -127, 127); a["a"] = np.clip(np.round(A * 255), 0, 255); return a, np.array(m.i, "<u4")

def main():
    png, out = sys.argv[1:3]; only = [int(x) for x in sys.argv[3:]] or NAMES; V = G.View(4, crop=True); models, rows = {}, []; solid = lambda a: a[a[..., 3] > 150][:, :3]
    for v in only:
        pic = np.asarray(Image.open(f"{png}/vegetation_farm_01_{v}.png").convert("RGBA")).astype(float); al = pic[..., 3] > 100; top = int(np.argmax(al.any(1))); want = al.sum(); make = wheat if v < 6 else corn if v < 40 else soy; H = (224 - top) / PZ
        def mesh(lod, W, H): return make(v, lod, W, H, np.random.default_rng(700 + v * 13))
        def show(lod, W, H, col, yaw=0, snow=0):
            m = mesh(lod, W, H); d = dict(size=3.2, H=H, reach=.6); a, i = finish(m, 3.2); vao, inst = V.mesh(a.tobytes(), i.tobytes()); V.set("uFlower", tuple(col[0])); r = V.draw([(vao, inst, len(i), 0, d, [G.inst(yaw=yaw, leaf=(*col[1], 1), snow=snow)], [0, 0, 0, 0], 1., (1, 1, 1))], 128, 256, (64, 224)); return r, len(i) // 3
        one = ((1, 1, 1), (1, 1, 1)); Ws = []
        for _ in range(4): r, _n = show(0, 1., H, one); H += (int(np.argmax((r[..., 3] > 100).any(1))) - top) / PZ
        for lod in range(3):
            lo, hi = .5, 2.4
            for _ in range(9): W = (lo * hi) ** .5; c = np.mean([(show(lod, W, H, one, y)[0][..., 3] / 255).sum() for y in (0, 3.1416)]); lo, hi = (W, hi) if c < want else (lo, W)
            Ws.append(W)
        # two colours: what of the picture is the stalks' and what the blades', by least squares over where each shows
        R = [solid(show(0, Ws[0], H, c)[0]).mean(0) / 255 for c in (((1, 0, 0), (0, 1, 0)),)][0]; p = solid(pic); lum = p.mean(1); cut = np.quantile(lum, R[0] / (R[0] + R[1])); dark, light = p[lum <= cut].mean(0), p[lum > cut].mean(0); col = [dark / 255, light / 255]
        for _ in range(12):
            r = solid(show(0, Ws[0], H, col)[0]); l = r.mean(1); c = np.quantile(l, R[0] / (R[0] + R[1])); col[0] = np.clip(col[0] * (dark / np.maximum(r[l <= c].mean(0), 1)) ** .6, .01, 3); col[1] = np.clip(col[1] * (light / np.maximum(r[l > c].mean(0), 1)) ** .6, .01, 3)
        ims = [pic, *[show(0, Ws[0], H, col, y)[0] for y in (0, 3.1416)], show(1, Ws[1], H, col)[0], show(2, Ws[2], H, col)[0], show(0, Ws[0], H, col, 0, 1)[0]]; tri = [show(l, Ws[l], H, col)[1] for l in range(3)]
        print(v, make.__name__, "H %.2f" % H, "x", [round(w, 2) for w in Ws], "tris", tri, "stalk", np.round(col[0], 2), "blade", np.round(col[1], 2), "mean", p.mean(0).round(), solid(ims[1]).mean(0).round(), flush=True)
        s = Image.new("RGBA", (128 * len(ims), 232), (96, 78, 48, 255))
        for x, a in enumerate(ims): s.alpha_composite(Image.fromarray(np.clip(a, 0, 255).astype(np.uint8), "RGBA").crop((0, 24, 128, 256)), (128 * x, 0))
        rows.append(s); no = (np.zeros(0, K.VT), np.zeros(0, "<u4"))
        models[v] = dict(v=v, size=3.2, H=H, reach=.6, bark=col[0], blade=col[1], lods=[finish(mesh(l, Ws[l], H), 3.2) for l in range(3)])
    n = (len(rows) + 1) // 2; s = Image.new("RGB", (rows[0].width * 2, 232 * n))
    for y, r in enumerate(rows): s.paste(r.convert("RGB"), (rows[0].width * (y // n), 232 * (y % n)))
    os.makedirs(out, exist_ok=True); s.save(f"{out}/compare.png"); write(f"{out}/crops.bin", models)

def write(path, models, names=NAMES):
    import struct, zlib
    VB, IB, head, nv, ni = [], [], [], 0, 0
    for v, m in models.items():
        lv = []
        for a, i in m["lods"]: VB.append(a); IB.append(i); lv += [ni, 0, len(i), nv]; nv += len(a); ni += len(i)
        head.append(struct.pack("<ii6f3i24f12i", names.index(v), 0, m["size"], m["H"], m["reach"], *m["bark"], 0, 0, 0, *([*m["blade"], 1.] * 4), *([*m["bloom"][0], 1., *m["bloom"][1], 1.] if "bloom" in m else [*m["blade"], 1.] * 2), *lv))
    V = np.concatenate(VB); I = np.concatenate(IB); d = np.diff(I.astype(np.int64), prepend=0).astype("<i4").view(np.uint8).reshape(-1, 4).T.tobytes()
    z = zlib.compress(struct.pack("<4siiii", b"PZTR", 1, len(head), nv, ni) + b"".join(head) + V.view(np.uint8).reshape(-1, K.VT.itemsize).T.tobytes() + d, 9); open(path, "wb").write(z); print("models", len(head), "vertices", nv, "triangles", ni // 3, os.path.basename(path), len(z))
if __name__ == "__main__": main()
