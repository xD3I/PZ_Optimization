#!/usr/bin/env python3
"""Real crops: the fields' plants (vegetation_farm_01: wheat 0-5, dead corn 32-39, dead soybeans 40-47) as solid stalks, blades and ears: ProcThreeTree's grown plants (growcrop.mjs: Bread Wheat, Maize, Soybean, detail 'closeup')
reduced to few triangles (cropplants.py) and fitted to the game's pictures: height, how much they cover, two colours. A field has a plant on every square: no cut-out pictures, few pixels, three levels.

usage: packcrop.py PNGDIR OUTDIR GROWNDIR [number ...]   writes OUTDIR/crops.bin and OUTDIR/compare.png
Vertices as pack.py's; aAux: brightness, phase, 0 the stalks' colour .. 1 the blades' and ears', the blade's length / 2. A model's bark = the stalks' colour, season 3 = the blades'.
"""
import os, sys
import numpy as np
from PIL import Image
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import pack as K, glview as G, cropplants as P_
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

RAW, CUT, DIR = {}, {}, [""]
def plant(m, key, seed, lod, budget, W, root, h, r, yaw, rng, hi=1., keep=("leaf", "stem", "seed"), stems=.3, **more):
    """one of ProcThreeTree's plants: h high, r wide, turned; hi: how high its tip stands among all, for the light"""
    import packfarm as F_   # (packfarm imports this file)
    k = f"{key}_{seed}"; q = RAW.get(k) or RAW.setdefault(k, P_.load(f"{DIR[0]}/{k}.bin")); H0 = P_.height(q); c = (k, lod, budget, keep, stems)
    if c not in CUT: CUT[c] = P_.reduce(q, budget, lod, np.random.default_rng(seed), keep, scale=h / H0, stems=stems, **more)
    R0 = max(np.percentile(np.abs(np.concatenate([p[1].reshape(-1, 3) for p in q])[:, :2]).max(1), 95), .02); S = np.array([r / R0, r / R0, h / H0]); ca, sa = np.cos(yaw), np.sin(yaw); turn = lambda v: np.stack([v[..., 0] * ca - v[..., 1] * sa, v[..., 0] * sa + v[..., 1] * ca, v[..., 2]], -1); ph0 = rng.random()
    for p in CUT[c]:
        Q = p.P * S; N = un(p.N / S); ph = rng.random()
        if p.role == "leaf": ax = un(Q[int(np.argmax(p.t))] - Q[0]); d = Q - Q[0]; al = np.outer(d @ ax, ax); Q = Q[0] + al * W ** .3 + (d - al) * W
        elif p.role == "stem": n = len(Q) // 2; mid = (Q[:n] + Q[n:]) / 2; sd = (Q[n:] - Q[:n]) / 2 * min(W, 1.8) ** .7; Q = np.concatenate([mid - sd, mid + sd])
        else: mid = Q.mean(0); Q = mid + (Q - mid) * W ** .4
        Q = turn(Q) if p.role == "leaf" else F_.spin(Q, ca, sa); N = turn(N) if p.role == "leaf" else N; N = un(np.where((N @ np.array([.35, .35, .87]))[:, None] < 0, -N, N) + [0, 0, .5]); Q[:, 2] = np.maximum(Q[:, 2], 0); z = np.clip(Q[:, 2] / h, 0, 1) * hi
        tone = dict(stem=.05 + .45 * z, leaf=np.clip(.15 + .55 * z + .35 * p.t + .3 * (ph - .5), 0, 1), seed=np.ones(len(Q)))[p.role]; sky = np.clip(dict(stem=.3 + .6 * z, leaf=.34 + .56 * z + .12 * p.t + .22 * (ph - .5), seed=.8 + .2 * p.t)[p.role], .1, 1)
        s_ = np.clip(z * (.45 if p.role == "stem" else .5) + (.4 * p.t if p.role == "leaf" else 0), 0, 1); b = len(m.p); m.p += [*(Q + [*root, 0])]; m.n += [(*q_, h_) for q_, h_ in zip(N, s_)]; m.a += [*zip(sky, np.full(len(Q), ph0), tone, np.full(len(Q), min(np.linalg.norm(np.ptp(Q, 0)), 1.9) / 2))]; m.i += [b + int(i) for i in p.T]

def wheat(v, lod, W, H, rng):
    """tufts, as it is sown: nine to a square"""
    m = Mesh(); n = [9, 8, 9, 9, 8, 9][v]; spot = np.array([[i % 3 - 1, i // 3 - 1] for i in rng.permutation(9)[:n]]) * .31 + rng.uniform(-.07, .07, (n, 2)); hs = np.r_[1., rng.uniform(.82, .97, n - 1)]; yaw = rng.random(n) * 6.28; sd = rng.permutation(9) % 4 + 1
    for i in range(n): plant(m, "breadwheat-natural", sd[i], lod, [160, 56, 10][lod], W, spot[i], H * hs[i], .24, yaw[i], rng, hs[i], ears=21, most=[14, 4, 1][lod])
    return m

TALL = {32: (2, 5), 33: (1, 6), 34: (0, 6), 35: (2, 7), 36: (1, 6), 37: (0, 7), 38: (0, 6), 39: (1, 6)}   # corn: whole stalks, broken ones
def corn(v, lod, W, H, rng):
    m = Mesh(); a_, b_ = TALL[v]; n = a_ + b_; sp = rng.permutation(9)[:n] if n <= 9 else rng.integers(0, 9, n)
    for i in range(n):
        x, y = (np.array([sp[i] % 3, sp[i] // 3]) - 1) * .29 + rng.uniform(-.09, .09, 2); tall = i < max(1, a_); x, y = (x * .6, y * .6) if tall else (x, y); h = H * (1. if i == 0 else rng.uniform(.84, .97) if tall else rng.uniform(.34, .66)); yaw, seed = rng.random() * 6.28, int(rng.integers(1, 5))
        plant(m, "maize-dry" if tall else "maize-young", seed, lod, ([150, 84, 24] if tall else [70, 36, 10])[lod], W, (x, y), h, .30 if tall else .22, yaw, rng, h / H, ("leaf", "stem"), stems=.2, long=.3, most=12 if tall else 7)
    for j in range([20, 11, 5][lod]):   # what lies on the ground
        x, y = rng.uniform(-.36, .36, 2); a = rng.random() * 6.28; c = rng.uniform(-2.8, 2.8); t = np.linspace(0, 1, [5, 4, 3][lod]); ln = rng.uniform(.26, .55); d = a + c * (t - .5); pts = np.stack([x + (t - .5) * ln * np.cos(d), y + (t - .5) * ln * np.sin(d), .02 + .05 * np.sin(t * 3.14)], 1)
        m.ribbon(pts, .046 * max(W, 1.1) * np.sin(np.pi * (t * .86 + .07)) * [1, 1.2, 1.6][lod], [-np.sin(a), np.cos(a), 0], .52, .0, rng.random(), 0 * t)
    return m

SOY = {40: 3, 41: 4, 42: 2, 43: 3, 44: 4, 45: 2, 46: 3, 47: 1}
def soy(v, lod, W, H, rng):
    m = Mesh(); n = SOY[v]; a0 = rng.random() * 6.28
    for i in range(n):
        r = 0 if n == 1 else rng.uniform(.18, .34); h = H * (1 if i == 0 else rng.uniform(.6, .88)); plant(m, "soybean-dry", int(rng.integers(1, 5)), lod, [200, 90, 34][lod], W, (r * np.cos(a0 + 6.28 * i / n), r * np.sin(a0 + 6.28 * i / n)), h, .26, rng.random() * 6.28, rng, h / H, ("leaf", "stem"), stems=.45, most=[15, 11, 7][lod])
    return m

def finish(m, size):
    a = np.zeros(len(m.p), K.VT); P, N, A = map(np.array, (m.p, m.n, m.a)); a["p"][:, :3] = np.clip(np.round(P / size * 32767), -32767, 32767); a["p"][:, 3] = 0; N = N.copy(); N[:, 3] = np.clip(N[:, 3], 0, 1); a["n"] = np.clip(np.round(N * 127), -127, 127); a["a"] = np.clip(np.round(A * 255), 0, 255); return a, np.array(m.i, "<u4")

def main():
    png, out, DIR[0] = sys.argv[1:4]; only = [int(x) for x in sys.argv[4:]] or NAMES; V = G.View(4, crop=True); models, rows = {}, []; solid = lambda a: a[a[..., 3] > 150][:, :3]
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
