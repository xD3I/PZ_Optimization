#!/usr/bin/env python3
"""Real ferns and wild flowers (d_generic_1 48-55, 80-87; d_plants_1: spring's shoots 0-7, what is left in autumn 8-15, the 24 plants 16-23, 32-39, 48-55 with their blooms 8 on) as solid fronds, stems,
leaves and petals, made here (ProcThreeTree has them as three crossed pictures only) and fitted to the game's pictures: height, cover, colours; each bloom stands where the picture has it.

usage: packplants.py PNGDIR OUTDIR [number ...]   writes OUTDIR/plants.bin and OUTDIR/compare.png (numbers: d_plants_1's, ferns + 100)
Vertices as packcrop.py's; aPos.w: 0 always there, else only in bloom: 0.25 the stalk's and leaves' colours, 0.5 the heart's, 1 the petals'. A model's season 4 = the petals' colour, 5 = the heart's.
"""
import os, sys
import numpy as np
from PIL import Image
from scipy import ndimage
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import pack as K, packcrop as C, glview as G
NAMES = [*range(24), *range(32, 40), *range(48, 56), *range(148, 156), *range(180, 188)]; PZ, FOOT, un = C.PZ, (64, 224), C.un
UP = un(np.array([.35, .35, 1.])); CAM = np.array([1, -1, 0]) / 2 ** .5

def spot(px, py):
    """the place on the ground under a pixel of the picture"""
    a, s = (px - 64) / 64, (py - 224) / 32; return np.array([(s + a) / 2, (s - a) / 2])

class Mesh(C.Mesh):
    on = 0.
    def __init__(s): super().__init__(); s.w = []
    def add(s, p, *a): super().add(p, *a); s.w += [s.on] * len(p)

def curve(root, a, ln, e0, e1, k):
    """k points from root towards a, climbing at the angle e0, at its end e1"""
    t = (np.arange(k - 1) + .5) / max(k - 1, 1); e = e0 + (e1 - e0) * t; d = np.stack([np.cos(e) * np.cos(a), np.cos(e) * np.sin(a), np.sin(e)], 1) * ln / (k - 1); return np.concatenate([[root], root + np.cumsum(d, 0)])

def leaf(m, at, a, ln, w, e0, e1, sky, tone, ph, lod, kind=""):
    side = [-np.sin(a), np.cos(a), .15]
    if kind == "lobed" and lod < 2:
        for q in (-.9, 0, .9): m.ribbon(curve(at, a + q, ln * (1 if q == 0 else .8), e0, e1, 3), [w * .25, w * .5, 0], [-np.sin(a + q), np.cos(a + q), .15], sky, [tone * .7, tone, min(1, tone * 1.15)], ph)
        return
    if lod == 2: m.ribbon(curve(at, a, ln, e0, e1, 2), [w * .95, 0], side, sky, tone, ph)
    elif (lod == 1 or ln < .1) and kind != "round": m.ribbon(curve(at, a, ln, e0, e1, 3), [w * .4, w, 0], side, sky, [tone * .7, tone, min(1, tone * 1.15)], ph)
    else: m.ribbon(curve(at, a, ln, e0, e1, 4), [w * (.75 if kind == "round" else .3), w, w * .75, 0], side, sky, [tone * .6, tone * .9, tone, min(1, tone * 1.2)], ph)

def rosette(m, v, lod, W, S, rng):
    """wild ginger: big round leaves from the middle outwards, close to the ground, each folded along its rib"""
    n = 11; R = rng.random((n, 5))
    for i in range(n):
        a = i * 2.39996 + (R[i, 0] - .5) * .5; inner = i < 3; ln = .34 * (.85 + .3 * R[i, 1]) * (.8 if inner else 1); o = np.array([np.cos(a), np.sin(a), 0]); side = np.array([-np.sin(a), np.cos(a), 0]); root = o * (.03 if inner else .17 + .09 * R[i, 2]) + [0, 0, S * (.8 if inner else .3 + .3 * R[i, 3])]; pts = curve(root, a, ln, .35 + .3 * inner, -.5, [5, 4, 3][lod]); t = np.linspace(0, 1, len(pts)); w = ln * .62 * W * np.sin(np.pi * np.clip(.2 + t * .8, 0, 1) ** .8) ** .9; w[-1] = 0; s_ = .78 + .22 * inner; ph = R[i, 4]
        if lod == 2: m.ribbon(pts, w, side, s_ * .68, .6, ph); continue
        for sg in (-1, 1):
            e = pts + side * sg * w[:, None] * .5 + np.array([0, 0, 1]) * w[:, None] * .12; k = len(pts); P_ = np.concatenate([pts, e[:-1]]); nor = un(np.array([0, 0, 1]) - side * sg * .35 + o * (t[:, None] * .5 - .1)); T = [x for j in range(k - 1) for x in ((j, j + 1, k + j) + ((k + j, j + 1, k + j + 1) if j < k - 2 else ()))]
            m.add(P_, np.concatenate([nor, nor[:-1]]), np.concatenate([t * .5, t[:-1] * .5]), np.concatenate([np.full(k, s_ * .5), np.full(k - 1, s_ * (1. if sg > 0 else .84))]), ph, np.concatenate([np.full(k, .35), np.full(k - 1, 1.)]), ln, T)

def frond(m, root, a, ln, up, w, ph, lod, sky):
    k = [8, 5, 3][lod]; pts = curve(root, a, ln, .65 + .8 * up, -.6 + 1.05 * up, k); t = np.linspace(0, 1, k); side = np.array([-np.sin(a), np.cos(a), 0]); wide = lambda t: w * 1.12 * np.clip(.22 + 1.5 * t, 0, 1) * np.clip(1 - t ** 5, 0, 1) ** .6   # (widest past its middle, round at the tip)
    if lod == 2: m.ribbon(pts, wide(np.clip(t, .14, .93)) * 1.1, side, sky * (.5 + .35 * t), .15 + .4 * t, ph); return
    m.ribbon(pts, .016 * (1.1 - t) * [1, 1.4][lod] + .002, side, .85 * sky, .1, ph, None, .8); n = [11, 6][lod]
    for j in range(n):
        u = .1 + .88 * (j + .5) / n; f = u * (k - 1); g = min(int(f), k - 2); d = un(pts[g + 1] - pts[g]); at = pts[g] + (pts[g + 1] - pts[g]) * (f - g); l = wide(u); b = ln / n * [1.7, 1.7][lod]
        for sg in (-1, 1):
            tip = at + side * sg * l * .92 + d * l * .42 - np.array([0, 0, .12 * l]); nor = un(un(np.cross(d, side)) * np.sign(np.cross(d, side)[2] + 1e-6) + [0, 0, .5] + side * sg * .25); s_ = sky * (.62 + .38 * u) * (1. if j % 2 else .86)
            m.add([at - d * b * .5, at + d * b * .5, tip], nor, [u * .8, u * .8, u], [s_ * .8, s_ * .8, s_], ph, [.35, .35, .7 + .3 * u], ln, (0, 1, 2))

def head(m, at, r, kind, ph, lod, rng, h):
    """a bloom at the top of its stalk"""
    a0 = rng.random() * 6.28; f = lambda p: un(np.asarray(p, float))
    def disc(c, r, n, nor, sky, w):   # a cap of n sides
        m.on = w; u = un(np.cross(nor, [0, 1, .2])); v = np.cross(nor, u); P = [c + nor * r * .45] + [c + r * (u * np.cos(q) + v * np.sin(q)) for q in np.arange(n) * 6.2832 / n]; m.add(P, [nor] + [un(nor + (p - c) / r * .8) for p in P[1:]], 1, sky, ph, 1, .1, [x for i in range(n) for x in (0, 1 + i, 1 + (i + 1) % n)])
    if kind == "spike":
        L = min(h * .8, r * 2); m.on = 1.; low = at - [0, 0, L / 2]; w = L * .19
        for sd in ([CAM, [.7, .7, 0]] if lod == 0 else [CAM]): m.ribbon(np.stack([low, low + [0, 0, L * .45], low + [0, 0, L]]), [w * .8, w, w * .25], sd, [.62, .9, 1], 1, ph, 1, .4)
        if lod == 0:
            m.on = .5
            for j, z in enumerate((.10, .24, .38, .52, .66, .80)): q = low + [0, 0, L * z] + UP * .012 + CAM * w * (.34 if j % 2 else -.34); m.on = 1. if j % 3 else .5; m.ribbon([q - CAM * w * .42, q + CAM * w * .42 + [0, 0, .012]], [L * .09, L * .06], [0, 0, 1], .95 - .15 * (j % 2), 1, ph, 1)
    elif kind == "bell":
        r *= 1.5; m.on = .25; a = a0; m.ribbon(curve(at + [0, 0, -r * .2], a, r * 1.4, 1.2, -1.2, 3), [.012] * 3, CAM, .7, .3, ph, 1); c = at + np.array([np.cos(a), np.sin(a), 0]) * r * .8
        m.on = 1.; m.ribbon([c + [0, 0, r * .5], c + [0, 0, -r * .35]], [r * .7, r * 1.5], CAM, [.8, 1], 1, ph, 1, .5); m.on = .5; m.ribbon([c + [0, 0, -r * .3], c + [0, 0, -r * .75]], [r * 1., r * .5], CAM, 1, 1, ph, 1, .5)
    elif kind in ("ball", "cluster"):
        n = [6, 5, 4][lod]; disc(at - UP * r * .3, r, n, UP, 1., 1.)
        if lod < 2:
            for j in range(5 if lod == 0 else 2): q = a0 + j * 1.257; disc(at + np.array([np.cos(q), np.sin(q), 0]) * r * .62 + UP * r * .12, r * .42, 4, UP, [.72, 1., .85, .95, .78][j], .5 if kind == "cluster" and j % 2 else 1.)
    else:   # petals round a heart
        n, fall, wide = dict(daisy=(8, .1, .45), cone=(8, -.9, .42), four=(5, .15, .75))[kind]; n = [n, 5, 3][lod]; m.on = 1.; r *= 1.2
        for j in range(n): q = a0 + j * 6.2832 / n; m.ribbon(curve(at, q, r * 1.05, fall + .3, fall - .3, 3 if lod == 0 else 2), ([r * wide * .6, r * wide, r * wide * .4] if lod == 0 else [r * wide, r * wide * 1.3]) if lod < 2 else [r * .5, r * 1.6], [-np.sin(q), np.cos(q), 0], .8 + .2 * (j % 2), 1, ph, 1, 1.)
        if kind != "four" and lod < 2: disc(at + [0, 0, .004], r * (.42 if kind == "cone" else .5), 4 + 2 * (lod == 0), UP, .95, .5)
    m.on = 0.

# stems, leaves a stem, a leaf's length, its width / length, how it climbs at the start and at its end, how much lower the outer stems are, the bloom; kind of leaf; where on the stem they begin
P = {16: (14, 9, .125, .32, 1.0, .2, .25, "cluster"), 18: (17, 15, .085, .36, .8, -.1, .15, "daisy"), 20: (17, 8, .15, .5, .5, -.6, .35, "cone"), 22: (15, 14, .08, .5, .9, .3, .25, "ball"), 23: (16, 8, .075, .5, .6, -.4, .5, "spike"),
     32: (17, 7, .125, .5, .7, -.4, .45, "daisy"), 34: (9, 7, .13, .45, .8, -.2, .4, "spike"), 36: (5, 11, .12, .45, .3, -1.2, .1, "ball"), 37: (15, 4, .16, .5, .5, -.4, .45, "spike", "lobed"), 38: (17, 4, .085, .8, .4, -.3, .4, "bell", "round", .6), 48: (5, 7, .19, .33, .5, -.6, .2, "four", "", .93),
     49: (11, 3, .16, .8, .3, -.5, .4, "four", "round", .7), 51: (18, 3, .12, .55, .4, -.4, .45, "four", "lobed", .7), 52: (17, 3, .13, .6, .4, -.4, .45, "spike", "lobed", .6), 53: (15, 6, .13, .45, .7, -.5, .45, "four"), 54: (18, 7, .085, .5, .6, -.4, .4, "four"), 55: (19, 3, .11, .6, .4, -.4, .45, "spike", "lobed", .7)}
FAN = {22: .45, 34: .5, 36: .6, 48: .4}   # how close together the feet of a plant are whose stems spread; red: whose stems are
RED = {18, 19, 22, 48}
SAME = {17: 16, 19: 18, 21: 20, 33: 32, 35: 34, 39: 38, 50: 49}
SEED = {0: (4, .10, .42, .6), 1: (4, .10, .42, .6), 2: (4, .10, .42, .7), 3: (4, .09, .7, .5), 4: (4, .10, .7, .4), 5: (4, .09, .5, .8), 6: (4, .10, .5, .8), 7: (4, .10, .5, .5), 8: (6, .09, .45, .7), 9: (5, .10, .45, .7), 10: (4, .10, .45, .5), 11: (9, .20, .25, .9), 12: (6, .16, .35, .5), 13: (6, .11, .45, .7), 14: (5, .11, .45, .7), 15: (5, .14, .4, .5)}
F = {148: [(66, 218, 9, .42, .5)], 149: [(72, 238, 8, .36, .7)], 150: [(36, 222, 7, .17, .4), (81, 224, 6, .17, .4)], 151: [(48, 214, 10, .42, .5)], 152: [(31, 222, 6, .20, .7), (78, 214, 7, .20, .6), (108, 229, 5, .20, .7), (64, 248, 6, .14, .6)], 153: [(53, 236, 7, .30, .5), (91, 230, 6, .17, .5)],
     154: [(64, 230, 15, .37, .75)], 155: [(56, 212, 5, .20, .5), (66, 246, 6, .22, .5)], 180: [(63, 208, 13, .48, .4)], 181: [(62, 214, 17, .46, .55)], 182: [(62, 228, 6, .62, .95), (37, 224, 3, .30, .95)], 183: [(51, 242, 5, .52, .8)], 184: [(63, 231, 6, .40, .7)], 185: [(32, 229, 5, .36, .8), (66, 227, 6, .62, .95)], 186: [(63, 212, 19, .47, .55)], 187: [(60, 204, 15, .48, .5)]}

def fern(v, lod, W, S, rng, _):
    m = Mesh()
    for x, y, n, ln, up in F[v]:
        c = spot(x, y); a0 = rng.random() * 6.28; ln *= S; R = rng.random((n, 4))
        for i in range(n):
            inner = i % 3 == 2; a = a0 + i * 6.2832 / n * (1 if n < 9 else 2) + (R[i, 0] - .5) * .5; u = np.clip(up + (.3 if inner else 0) + (R[i, 1] - .5) * .3, .05, 1.08)
            frond(m, np.array([*c + .015 * np.array([np.cos(a), np.sin(a)]), .01]), a, ln * (.82 + .3 * R[i, 2]) * (.8 if inner else 1), u, ln * .24 * W * [1, 1.05, 1][lod], R[i, 3], lod, .78 + .22 * inner)
    return m

def stems(m, v, lod, W, S, rng, at, spec, leafy, fan=1.):
    """at: rows of x, y, height; leafy: leaves a stem, length, width, climb .., kind, where they begin"""
    nl, ll, lw, e0, e1, kind, start = leafy; nn = max(2, int(round(nl * [1, .75, .5][lod]))); seg = [4, 3, 2][lod]
    for x, y, h in at:
        lean = rng.normal(0, .09, 2) * h; ph = rng.random(); t = np.linspace(0, 1, seg); f_ = fan + (1 - fan) * t; pts = np.stack([x * f_ + lean[0] * t ** 2, y * f_ + lean[1] * t ** 2, h * t], 1); a0 = rng.random() * 6.28; R = rng.random((nl, 5)); m.stalk(pts, .014 * (1.2 - .6 * t) * [1, 1.3, 1.8][lod], .45 + .45 * t, .15 * t, ph, max(lod, 1)) if h > .04 else None
        for j in range(nn):
            u = start + (1 - start) * (j + .6) / nn; f = u * (seg - 1); g = min(int(f), seg - 2); p = pts[g] + (pts[g + 1] - pts[g]) * (f - g); hi = p[2] / S; a = a0 + j * 2.4 + (R[j, 0] - .5)
            leaf(m, p, a, ll * (.8 + .4 * R[j, 1]) * [1, 1.08, 1.25][lod], ll * lw * W * [1, 1.1, 1.4][lod], e0 + .3 * (R[j, 2] - .5) + .3 * u, e1 + .5 * (R[j, 3] - .5), np.clip(.45 + .6 * hi, 0, 1), np.clip(.25 + .75 * hi + .3 * (R[j, 4] - .5), .7 if v in RED else .05, 1), ph, lod, kind)

MANY = {}   # how many stems a plant got, for its picture's cover; half its picture's width in px
def flower(v, lod, W, S, rng, blobs):
    m = Mesh(); s = P[SAME.get(v, v)]; n, nl, ll, lw, e0, e1, low, bloom = s[:8]; kind = s[8] if len(s) > 8 else ""; start = s[9] if len(s) > 9 else .15; n0, wide = MANY.get(v, (1., 50)); n = max(3, int(round(n * n0))); R = rng.random((99, 3))[:n]; r = ((np.arange(n) + .3) / n) ** .5; a = np.arange(n) * 2.39996 + R[0, 0] * 6; wide -= 5
    h = S * (1 - low * r ** 2) * (.84 + .16 * R[:, 1]); h[0] = S; at = [(*spot(64 + wide * r_ * np.cos(a_) + 5 * (q[0] - .5), 224 + min(wide * .5, 25) * r_ * np.sin(a_) + 3 * (q[2] - .5)), h_) for r_, a_, q, h_ in zip(r, a, R, h)]
    if SAME.get(v, v) == 49: rosette(m, v, lod, W, S, rng)
    else: stems(m, v, lod, W, S, rng, at[::2] if lod == 2 and len(at) > 6 else at, s, (nl, ll, lw, e0, e1, kind, start), FAN.get(SAME.get(v, v), 1.))
    for x, y, area, tall in blobs:   # where the picture has a bloom: its stalk from the ground under it
        b = np.random.default_rng(int(x * 131 + y)); hh = S * b.uniform(.9, 1.1); q = np.clip((y + hh * PZ - 224) / 32, -.95 * (1 - abs(x - 64) / 64), .95 * (1 - abs(x - 64) / 64)); hh = max(.05, (224 + 32 * q - y) / PZ); c = spot(x, 224 + 32 * q); top = np.array([*c, hh]); ph = b.random()
        m.on = .25; r_ = tall / PZ / 2 if bloom == "spike" else (area / 3.1416) ** .5 / 82; bot = hh * .45; m.ribbon([[*c, bot], top - ([0, 0, r_ * .8] if bloom == "spike" else [0, 0, 0])], [.012 * [1, 1.3, 1.9][lod]] * 2, CAM, .75, .15, ph, 0, .3); m.on = 0.
        head(m, top, r_, bloom, ph, lod, b, hh)
    return m

def shoots(v, lod, W, S, rng, feet):
    m = Mesh(); nl, ll, lw, e0 = SEED[v]; stems(m, v, lod, W, S, rng, [(x, y, h * S) for x, y, h in feet], None, (nl, ll, lw, e0, e0 - 1., "", .35)); return m

def feet(al, tall):
    """the seedlings of a picture: where each stands and how high it is"""
    out, (L, n) = [], ndimage.label(ndimage.binary_dilation(al), np.ones((3, 3)))
    for i, (sy, sx) in enumerate(ndimage.find_objects(L), 1):
        w, h = sx.stop - sx.start - 2, sy.stop - sy.start - 2; k = max(1, round(w * max(h, 14) / 260)) if not tall else max(1, round(w / 26))
        if w * h < 12: continue
        for j in range(k): f = (j + .5) / k; q = [.0, .5, .25, .75][j % 4] if k > 1 else 0; x, y = sx.start + 1 + w * f, sy.stop - 1 - q * max(0, h - 16); out.append((*spot(x, min(y, 224 + 30 * (1 - abs(x - 64) / 64))), max(.05, min(h, 17 if k > 1 else 40) / PZ * .72)))
    return out

def finish(m, size):
    a, i = C.finish(m, size); a["p"][:, 3] = np.round(np.array(m.w) * 32767); return a, i

def load(png, v):
    f = f"{png}/d_generic_1_{v - 100}.png" if v > 99 else f"{png}/d_plants_1_{v}.png"; return np.asarray(Image.open(f).convert("RGBA")).astype(float) if os.path.exists(f) else None

W1 = (1., 1., 1.)
solid = lambda a: a[a[..., 3] > 150][:, :3]
def colours(draw, pic, stalks=False):
    """the stalks' and the leaves' colour with which the model's dark and light part are the picture's; stalks: theirs is the picture's red"""
    R = np.maximum(solid(draw(((1, .01, .01), (.01, 1, .01), W1, W1))).mean(0) / 255, .02); p = solid(pic); share = np.clip(R[0] / (R[0] + R[1]), .08, .92); lum = p.mean(1) + np.linspace(0, .01, len(p)); cut = np.quantile(lum, share); dark, light = p[lum <= cut].mean(0), p[lum > cut].mean(0); red = p[p[:, 0] > p[:, 1] * 1.02]; red = red.mean(0) / 255 / .75 if stalks and len(red) > 20 else None; col = [dark / 255, light / 255, W1, W1]
    for _ in range(12):
        r = solid(draw(col)); l = r.mean(1) + np.linspace(0, .01, len(r)); c = np.quantile(l, share); col[0] = np.clip(col[0] * (dark / np.maximum(r[l <= c].mean(0), 1)) ** .6, .01, 3) if red is None else red; col[1] = np.clip(col[1] * ((light / np.maximum(r[l > c].mean(0), 1)) if red is None else p.mean(0) / r.mean(0)) ** .6, .01, 3)
    return col

def main():
    png, out = sys.argv[1:3]; only = [int(x) for x in sys.argv[3:]] or NAMES; V = G.View(4, crop=True); models, rows = {}, []
    for v in only:
        pic = load(png, v); al = pic[..., 3] > 128; top = int(np.argmax(al.any(1))); want = al.sum(); make = fern if v > 99 else shoots if v < 16 else flower; bp = load(png, v + 8) if make is flower else None; extra, size = [], 1.6
        if make is shoots: extra = feet(al, v in (11, 12, 15))
        if bp is not None:
            L, n = ndimage.label(bp[..., 3] > 100, np.ones((3, 3)))
            for i, (sy, sx) in enumerate(ndimage.find_objects(L), 1):
                k = (L[sy, sx] == i).sum()
                if k < 4: continue
                g = max(1, round(k / 110)) if P[SAME.get(v, v)][7] == "ball" else 1   # a big head is several
                extra += [(sx.start + (sx.stop - sx.start) * (j + .5) / g, sy.start + float(np.nonzero(L[sy, sx][:, int((sx.stop - sx.start) * j / g):max(1, int((sx.stop - sx.start) * (j + 1) / g))] == i)[0].mean()), k / g, sy.stop - sy.start) for j in range(g)]
        def mesh(lod, W, S): return make(v, lod, W, S, np.random.default_rng(900 + v * 13), extra)
        def show(lod, W, S, col, yaw=0, snow=0, bloom=0):
            m = mesh(lod, W, S); d = dict(size=size, H=1., reach=.6); a, i = finish(m, size); vao, inst = V.mesh(a.tobytes(), i.tobytes()); V.set("uFlower", tuple(col[0])); V.set("uBloom", (*col[2], bloom)); V.set("uHeart", tuple(col[3])); return V.draw([(vao, inst, len(i), 0, d, [G.inst(yaw=yaw, leaf=(*col[1], 1), snow=snow)], [0, 0, 0, 0], 1., (1, 1, 1))], 128, 256, FOOT), len(i) // 3
        one = (W1,) * 4; Ws = []; S = 1. if make is not flower else max(.15, (224 - top) / PZ)
        for _ in range(5 if make is flower else 14):
            t = int(np.argmax((show(0, 1., S, one)[0][..., 3] > 100).any(1))); S = np.clip(S + (t - top) / PZ, .1, 2) if make is flower else np.clip(S * (1 + (t - top) / 60), .5, 1.75)
        cover = lambda lod, W: np.mean([(show(lod, W, S, one, y)[0][..., 3] / 255).sum() for y in (0, 3.1416)])
        if make is flower:
            xs = np.nonzero(al.any(0))[0]; lo, hi = .4, 1.7
            for _ in range(8): n0 = (lo * hi) ** .5; MANY[v] = (n0, max(64 - xs[0], xs[-1] - 64)); lo, hi = (n0, hi) if cover(0, 1.) < want else (lo, n0)
        for lod in range(3):
            lo, hi = .4, 1.25 if make is fern else 2.6   # (a fern that is too small stays so: wider fronds close it to a bowl)
            for _ in range(9): W = (lo * hi) ** .5; c = cover(lod, W); lo, hi = (W, hi) if c < want else (lo, W)
            Ws.append(W)
        col = colours(lambda c: show(0, Ws[0], S, c)[0], pic, v in RED)
        if bp is not None and extra:   # two colours of the bloom: the picture's most different halves
            q = bp[bp[..., 3] > 100][:, :3]; c = np.stack([q[np.argmin(q.sum(1))], q[np.argmax(q.max(1) - q.min(1))]])
            for _ in range(12): g = np.argmin(((q[:, None] - c[None]) ** 2).sum(2), 1); c = np.stack([q[g == k].mean(0) if (g == k).any() else c[k] for k in (0, 1)])
            b = P[SAME.get(v, v)][7]; big = int((g == 1).mean() > .5); petal, heart = (c[1], c[0]) if b in ("cone", "cluster") else (c[big], c[1 - big]) if b not in ("spike", "ball") else (c[int(c[1].max() > c[0].max())], c[int(c[1].max() <= c[0].max())]); col[2], col[3] = petal / 255 / .80, heart / 255 / .80
        ims = [pic, *[show(0, Ws[0], S, col, y)[0] for y in (0, 3.1416)], show(1, Ws[1], S, col)[0], show(2, Ws[2], S, col)[0], show(0, Ws[0], S, col, 0, 1)[0]]
        if bp is not None and extra: k = bp[..., 3:] / 255; ims += [np.concatenate([bp[..., :3] * k + pic[..., :3] * (1 - k), np.maximum(bp[..., 3:], pic[..., 3:])], 2), *[show(l, Ws[l], S, col, 0, 0, 1)[0] for l in range(3)]]
        else: ims += [np.zeros((256, 128, 4))] * 4
        ms = [mesh(l, Ws[l], S) for l in range(3)]; H = float(max(q[2] for q in ms[0].p)); print(v, make.__name__, "S %.2f H %.2f" % (S, H), "x", [round(w, 2) for w in Ws], "tris", [len(m.i) // 3 for m in ms], "blooms", len(extra) if make is flower else 0, "mean", solid(pic).mean(0).round(), solid(ims[1]).mean(0).round(), flush=True)
        s = Image.new("RGBA", (128 * len(ims), 150), (84, 90, 52, 255))
        for x, a in enumerate(ims): s.alpha_composite(Image.fromarray(np.clip(a, 0, 255).astype(np.uint8), "RGBA").crop((0, 106, 128, 256)), (128 * x, 0))
        rows.append(s); reach = float(max(np.hypot(q[0], q[1]) for q in ms[0].p)); models[v] = dict(size=size, H=max(H, .31), reach=min(reach, .75), col=col, lods=[finish(m, size) for m in ms])
    os.makedirs(out, exist_ok=True); s = Image.new("RGB", (rows[0].width, 150 * len(rows)))
    for y, r in enumerate(rows): s.paste(r.convert("RGB"), (0, 150 * y))
    s.save(f"{out}/compare.png"); C.write(f"{out}/plants.bin", {v: dict(v=v, size=m["size"], H=m["H"], reach=m["reach"], bark=m["col"][0], blade=m["col"][1], bloom=m["col"][2:], lods=m["lods"]) for v, m in models.items()}, NAMES)
if __name__ == "__main__": main()
