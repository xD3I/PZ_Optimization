#!/usr/bin/env python3
"""Real trees, step 2: grown trees -> trees.bin (models) + treeart.bin (pictures), leaf size / season cover / colours fitted to the game's pictures.

usage: pack.py WORK OUTDIR [species ...]   (WORK: sprites/, grown/ of steps 0 and 1)
"""
import glob, json, os, sys, zlib, struct
import numpy as np
from PIL import Image, ImageDraw, ImageFilter
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import glview as G
SPECIES = ["americanholly", "canadianhemlock", "virginiapine", "riverbirch", "cockspurhawthorn", "dogwood", "carolinasilverbell", "yellowwood", "easternredbud", "redmaple", "americanlinden"]
CONIFER = ("canadianhemlock", "virginiapine"); FLOWERS = ("cockspurhawthorn", "dogwood", "carolinasilverbell", "easternredbud")
LEAVES = [[60, 34, 18], [130, 70, 32], [260, 130, 60], [380, 190, 85], [800, 380, 160], [1150, 540, 220], [2200, 1000, 380], [3200, 1450, 540]]
CONE = {"americanholly": .75, "canadianhemlock": .5, "virginiapine": .0}; FILL = .3
T = 256; CUT = 0.45
VT = np.dtype([("p", "<i2", 4), ("n", "i1", 4), ("u", "<i2", 2), ("a", "u1", 4)])

# ------------------------------------------------------------------------------------------------------------------ pictures
def raw(work, sp, kind):
    f = glob.glob(f"{work}/grown/tex-{sp}-{kind}-albedo-*.raw")
    if not f: return None
    n = int(f[0].split("-")[-1][:-4]); return np.fromfile(f[0], np.uint8).reshape(n, n, 4).astype(float)

def relative(a, keep=0.5):
    """rgb / its mean (over what is opaque) / 2, some of the colour differences taken out"""
    m = a[..., 3] > 128; mean = a[m][:, :3].mean(0); r = a[..., :3] / mean; g = (r * [.3, .59, .11]).sum(-1, keepdims=True)
    o = a.copy(); o[..., :3] = np.clip((g + (r - g) * keep) * 127.5, 0, 255); return o

def bleed(a):
    """the leaf's colour under its transparent surroundings, so its edge does not pick up another"""
    m = a[..., 3] > 128; o = a.copy(); o[~m, :3] = a[m][:, :3].mean(0); return o

def spray(leaf, conifer):
    """a bough's end: a twig with side twigs, seventy leaves or so (a conifer: nine shoots)"""
    im = Image.fromarray(np.clip(leaf, 0, 255).astype(np.uint8)[::-1].copy(), "RGBA")   # (picture rows top down here; the arrays' row 0 is where the leaf is held)
    S = 1024; out = Image.new("RGBA", (S, S)); d = ImageDraw.Draw(out); rng = np.random.default_rng(5); wood = (92, 84, 72, 255); at = []
    main_ = [(S / 2 + 26 * np.sin(t * 5), S * (1 - .78 * t)) for t in np.linspace(0, 1, 12)]; d.line(main_, fill=wood, width=13)
    if conifer: at = [(main_[int(3 + 8 * i / 8)], (0 if i == 8 else (60 - 28 * i / 8) * (1 if i % 2 else -1)), .60 - .14 * i / 8) for i in range(9)]
    else:
        for i in range(11):
            t = i / 10; x, y = main_[int(2 + 9 * t)]; side = 1 if i % 2 else -1; ang = 0 if i == 10 else np.radians((66 - 30 * t) * side + rng.uniform(-8, 8)); ln = S * (.34 - .14 * t)
            ex, ey = x + np.sin(ang) * ln, y - np.cos(ang) * ln; d.line([(x, y), (ex, ey)], fill=wood, width=8)
            for j in range(6):
                u = (j + 1) / 6; a = np.degrees(ang) + (0 if j == 5 else 58 * (1 if j % 2 else -1)) + rng.uniform(-14, 14); at.append(((x + (ex - x) * u, y + (ey - y) * u), a, .205 + .05 * rng.random()))
    for (x, y), ang, sz in at:
        s = int(S * sz); one = im.resize((s, s), Image.LANCZOS); big = Image.new("RGBA", (2 * s, 2 * s)); big.paste(one, (s // 2, 0)); big = big.rotate(-ang, Image.BICUBIC); k = .55 + .8 * rng.random()
        a = np.asarray(big).astype(float); a[..., :3] = np.clip(a[..., :3] * k, 0, 255); big = Image.fromarray(a.astype(np.uint8), "RGBA"); tmp = Image.new("RGBA", (S, S)); tmp.paste(big, (int(x - s), int(y - s)))
        if not conifer:   # its shadow on the leaves under it: they stay apart when the card is a few pixels wide
            sh = np.asarray(tmp.getchannel("A").resize((S // 8, S // 8), Image.BOX).filter(ImageFilter.GaussianBlur(3.2)).resize((S, S), Image.BILINEAR)).astype(float) / 255; b = np.asarray(out).astype(float); b[..., :3] *= (1 - .72 * np.clip(sh * 1.5, 0, 1))[..., None]; out = Image.fromarray(b.astype(np.uint8), "RGBA")
        out.alpha_composite(tmp)
    return np.asarray(out.resize((T, T), Image.LANCZOS)).astype(float)[::-1].copy()

def shoot(d, x, y, a, ln, S, rng, needle, step, lo=70, hi=175):
    """a needled twig from (x, y), a radians from straight up; lighter towards its tip"""
    n = max(3, int(ln / step))
    for i in range(n + 1):
        t = i / n; px, py = x + np.sin(a) * ln * t, y - np.cos(a) * ln * t; k = needle * (1 - .45 * t ** 3) * rng.uniform(.8, 1.15)
        for side in (-1, 1):
            b = a + side * (np.radians(58) - .45 * t); g = int(lo + (hi - lo) * (.25 + .75 * t) * rng.uniform(.75, 1.2)); d.line([(px, py), (px + np.sin(b) * k, py - np.cos(b) * k)], fill=(g, g, g, 255), width=max(2, S // 230))
    d.line([(x, y), (x + np.sin(a) * ln, y - np.cos(a) * ln)], fill=(86, 80, 70, 255), width=max(3, S // 180))

def frond(pine, broad=False):
    """a conifer's bough end: hemlock: a flat fan of short-needled shoots; pine: one long brush"""
    S = 1024; im = Image.new("RGBA", (S, S)); d = ImageDraw.Draw(im); rng = np.random.default_rng(3)
    if pine:
        for i in range(6):
            t = i / 6; shoot(d, S / 2 + (i % 2 * 2 - 1) * 4, S * (.99 - .55 * t), np.radians((34 - 12 * t) * (1 if i % 2 else -1)), S * (.36 - .08 * t), S, rng, S * .115, S * .012)
        shoot(d, S / 2, S * .995, 0, S * .88, S, rng, S * .135, S * .010); return im
    if broad:  # holly: spiny leaves along five side twigs
        for i in range(12):
            t = i / 12; shoot(d, S / 2, S * (.97 - .78 * t), np.radians((58 - 24 * t) * (1 if i % 2 else -1)), S * (.46 - .28 * t), S * 4, rng, S * .085, S * .034, 60, 185)
        shoot(d, S / 2, S * .99, 0, S * .92, S * 4, rng, S * .09, S * .036, 60, 185); return im
    for i in range(16):
        t = i / 16; shoot(d, S / 2, S * (.97 - .8 * t), np.radians((62 - 26 * t) * (1 if i % 2 else -1)), S * (.50 - .34 * t) * rng.uniform(.88, 1.06), S, rng, S * .05, S * .011)
    shoot(d, S / 2, S * .99, 0, S * .93, S, rng, S * .05, S * .012); return im

def mips(a, alpha):
    out = [a]
    want = (a[..., 3] > CUT * 255).mean()
    while out[-1].shape[0] > 1:
        p = out[-1]; w = p[..., 3:] + 1e-3; q = np.concatenate([(p[..., :3] * w).reshape(p.shape[0] // 2, 2, p.shape[1] // 2, 2, 3).mean((1, 3)) / w.reshape(p.shape[0] // 2, 2, p.shape[1] // 2, 2, 1).mean((1, 3)), p[..., 3:].reshape(p.shape[0] // 2, 2, p.shape[1] // 2, 2, 1).mean((1, 3))], 2); out.append(q)
    if alpha: # every size keeps the share of the picture that passes the cut
        for i in range(1, len(out)):
            q = out[i][..., 3]; s = np.sort(q.ravel())[::-1]; k = max(1, int(round(want * s.size))); th = max(s[min(k, s.size) - 1], 4.0); out[i] = out[i].copy(); out[i][..., 3] = np.clip(q * (CUT * 255 + 1) / th, 0, 255)
    q = lambda x: np.concatenate([np.minimum(np.round(x[..., :3] / 6) * 6, 252), np.round(x[..., 3:] / 17) * 17], 2)   # (coarse steps: half the file)
    return [np.clip(q(x), 0, 255).astype(np.uint8) for x in out]

def art(work):
    layers, idx = [], {}
    for sp in SPECIES:
        b = relative(raw(work, sp, "bark"), 0.45); b = np.asarray(Image.fromarray(np.clip(b, 0, 255).astype(np.uint8), "RGBA").resize((T, T), Image.LANCZOS)).astype(float); b[..., 3] = 255
        lf = raw(work, sp, "leaf"); h = lf.shape[0] // 2; lf = bleed(relative(np.asarray(Image.fromarray(lf[:h, :h].astype(np.uint8), "RGBA").resize((T, T), Image.LANCZOS)).astype(float), 0.6))
        e = [len(layers), len(layers) + 1, len(layers) + 1]; layers += [mips(b, 0), mips(bleed(relative(np.asarray(frond(sp == 'virginiapine', sp == 'americanholly').resize((T, T), Image.LANCZOS)).astype(float)[::-1].copy()) if sp in CONE else spray(lf, False)), 1)]
        fl = raw(work, sp, "flower")
        if fl is not None:
            h = fl.shape[0] // 2; fl = bleed(relative(np.asarray(Image.fromarray(fl[h:, :h].astype(np.uint8), "RGBA").resize((T, T), Image.LANCZOS)).astype(float), 0.6)); e[2] = len(layers); layers += [mips(bleed(spray(fl, False)), 1)]
        idx[sp] = e
    n = len(layers[0]); return [np.stack([l[i] for l in layers]) for i in range(n)], idx

# ------------------------------------------------------------------------------------------------------------------ models
def load(work, sp, g):
    h = json.load(open(f"{work}/grown/{sp}-{g}.json")); b = open(f"{work}/grown/{sp}-{g}.bin", "rb").read(); o = 0; W = []
    for nv, ni in h["woods"]:
        v = np.frombuffer(b, "<f4", nv * 8, o).reshape(-1, 8); o += nv * 32; i = np.frombuffer(b, "<u4", ni, o); o += ni * 4; W.append((v, i))
    return h, W, np.frombuffer(b, "<f4", h["leaves"] * 10, o).reshape(-1, 10)

def noise(p, cell, seed):
    q = p / cell; i = np.floor(q).astype(int); f = q - i; f = f * f * (3 - 2 * f); v = 0
    for c in range(8):
        d = np.array([c & 1, c >> 1 & 1, c >> 2]); j = i + d; h = np.sin(j @ [127.1, 311.7, 74.7] + seed) * 43758.5453; v = v + (h - np.floor(h)) * np.prod(np.where(d, f, 1 - f), 1)
    return v

def sky(points, leaves, H):
    """how open the sky is over a point of the crown: the leaves' area along seven rays"""
    N = 28; c = leaves[:, :3] + leaves[:, 3:6] / 2; lo = c.min(0) - .05; s = (np.maximum(c.max(0), points.max(0)) - lo).max() * 1.02 / N; area = np.linalg.norm(leaves[:, 3:6], axis=1) * leaves[:, 9] * .5
    D = np.zeros((N, N, N)); k = np.clip(((c - lo) / s).astype(int), 0, N - 1); np.add.at(D, tuple(k.T), area); D /= s * s   # leaf area a cell's face
    tot = 0; dirs = [(0, 0, 1, 1.5), (-.55, .1, .83, 1.5), (.5, .5, .7, .8), (.6, .6, .5, 1.0), (0, -.7, .7, .5), (.7, -.1, .7, .5), (-.6, -.6, .52, .5)]
    for x, y, z, w in dirs:
        q = (points - lo) / s; t = 0
        for m in range(N):
            q = q + np.array([x, y, z]) ; i = np.floor(q).astype(int); ok = ((i >= 0) & (i < N)).all(1); i = np.clip(i, 0, N - 1); t = t + D[tuple(i.T)] * ok
        tot = tot + w * np.exp(-0.42 * t)
    return tot / sum(d[3] for d in dirs)

def verts(n): return np.zeros(n, VT)

def build(sp, g, h, W, L):
    H = h["H"]; rng = np.random.default_rng(g * 31 + len(sp)); size = max(np.abs(L[:, :3]).max(), max(np.abs(w[0][:, :3]).max() for w in W)) * 1.25 + .1
    c = L[:, :3] + L[:, 3:6] / 2; ctr = np.array([np.median(c[:, 0]), np.median(c[:, 1]), np.percentile(c[:, 2], 40)]); ext = np.maximum(np.percentile(np.abs(c - ctr), 95, axis=0), .05); reach = float(np.percentile(np.hypot(c[:, 0], c[:, 1]), 96))
    # where sprays are held: the grown tree's leaves, taken evenly over the crown (the fuller a place, the fewer of its leaves), and a share laid on the crown's outline
    root, d = L[:, :3], L[:, 3:6] / (np.linalg.norm(L[:, 3:6], axis=1, keepdims=True) + 1e-9); cell = np.floor(c / (.055 * H + .03)).astype(int); _, inv, cnt = np.unique(cell, axis=0, return_inverse=True, return_counts=True); w = cnt[inv.ravel()] ** -.75
    r_ = np.hypot((c[:, 0] - ctr[0]) / ext[0], (c[:, 1] - ctr[1]) / ext[1]); w = w * (.35 + np.clip(r_, 0, 1.2)); order = rng.choice(len(L), len(L), replace=False, p=w / w.sum())
    zz = (np.arange(24) + .5) / 24 * H; half = np.array(h["outline"]) * .92; lo, hi = h["bottom"], h["top"] - .02 * H; share = CONE.get(sp, FILL)
    # (the picture's rows mix height and nearness: a crown r wide reaches r x .58 lower in it than it hangs)
    wide = lambda z: np.interp(z, zz, half) * np.clip((hi - z) / (.02 * H), 0, 1); base = lo + .35 * half.max() * (sp not in CONE or g > 3)
    q0 = root; f = np.minimum(1, (wide(q0[:, 2]) + .02 * H) / (np.hypot(q0[:, 0], q0[:, 1]) + 1e-6)); root = q0 * np.stack([f, f, np.ones(len(f))], 1); root[:, 2] = np.minimum(root[:, 2], hi)
    if sp in CONE: return conifer(sp, g, h, W, L, rng, wide, half.max(), lo, hi, reach)
    levels = []
    for lod in range(3):
        n = LEAVES[g][lod]; k = min(int(n * (1 - share)), len(L)); pick = order[:k]; q = np.concatenate([root[pick]]); dd = d[pick]
        m = n - k; z = base + (hi - base) * rng.random(m * 12) ; z = rng.permutation(z)[:m * 12]; keep = rng.random(len(z)) < (wide(z) + .04 * H) / (half.max() + .04 * H); z = z[keep][:m]; m = len(z); a = rng.random(m) * 6.2832; rr = wide(z) * (1 - .4 * rng.random(m) ** 1.6)
        slope = .15 if sp not in CONE else -.35; f = np.stack([np.cos(a), np.sin(a), np.full(m, slope) + rng.normal(0, .25, m)], 1); q = np.concatenate([q, np.stack([np.cos(a) * rr * .86, np.sin(a) * rr * .86, z], 1)]); dd = np.concatenate([dd, f / np.linalg.norm(f, axis=1, keepdims=True)]); n = len(q)
        o = (q - ctr) / ext; o /= np.linalg.norm(o, axis=1, keepdims=True) + 1e-6; dd = dd + .55 * o * [1, 1, .6] + rng.normal(0, .18, (n, 3)) - [0, 0, .12]; dd /= np.linalg.norm(dd, axis=1, keepdims=True)
        # the blade's plane faces outwards and up, turned a little at random round the twig
        face = o + [0, 0, .7] + rng.normal(0, .45, (n, 3)); sd = np.cross(dd, face); sd /= np.linalg.norm(sd, axis=1, keepdims=True) + 1e-6; nl = np.cross(sd, dd)
        nor = .7 * o + .5 * nl + rng.normal(0, .12, (n, 3)); nor /= np.linalg.norm(nor, axis=1, keepdims=True)
        ln = np.full(n, .13 + .05 * H) * (.8 + .4 * rng.random(n)) * np.clip((wide(q[:, 2]) + .03 * H) / (.45 * half.max() + 1e-6), .42, 1); mid = q + dd * ln[:, None] * .5
        r = 0.62 * noise(mid, max(.085 * H, .12), 1.7) + 0.38 * rng.random(n); rank = np.empty(n); rank[np.argsort(r)] = (np.arange(n) + .5) / n
        s_ = sky(mid, L, H); p5, p95 = np.percentile(s_, [4, 96]); s_ = np.clip((s_ - p5) / (p95 - p5 + 1e-6), 0, 1) ** .7
        # brightness goes in clumps, as painted crowns do
        deep = np.clip(np.hypot(mid[:, 0] - ctr[0], mid[:, 1] - ctr[1]) / (wide(mid[:, 2]) + .05 * H), 0, 1); deep = np.maximum(deep, np.clip((mid[:, 2] - .72 * H) / (.2 * H), 0, 1)); s_ = np.clip((.5 * s_ + .5 * np.clip((noise(mid, .1 * H + .08, 9.1) - .28) * 2.2, 0, 1)) * (.25 + .75 * deep ** 1.5), 0, 1)
        levels.append(dict(root=q, w=ln * .95, rank=rank, d=dd, sd=sd, len=ln, nor=nor, sky=s_, phase=rng.random(n)))
    wood = []
    for lod, (v, i) in enumerate(W):
        a = verts(len(v)); a["p"][:, :3] = np.clip(v[:, :3] / size * 32767, -32767, 32767); a["p"][:, 3] = -32767; a["n"][:, :3] = v[:, 3:6] * 127; uv = v[:, 6:8]; a["u"] = np.clip(uv * 2048, -32767, 32767)
        a["a"][:, 0] = np.clip((.35 + .65 * sky(v[:, :3] + v[:, 3:6] * .03, L, H)) * 255, 0, 255); a["a"][:, 1] = 0; wood.append((a, i))
    return dict(size=float(size), H=H, reach=reach, wood=wood, leaf=levels, scale=[1.0] * 3, dark=.72)

def conifer(sp, g, h, W, L, rng, wide, most, lo, hi, reach):
    """holly and hemlock: tiers of drooping fronds on the cone; pine: whorls of boughs with brushes along them, on a straight stem"""
    H = h["H"]; pine = sp == "virginiapine"; up = np.array([0, 0, 1.]); levels = []; boughs = []; size = max(most * 1.3, H * 1.02) * 1.1
    un = lambda v: v / (np.linalg.norm(v, axis=-1, keepdims=True) + 1e-9)
    # (a point r out towards the viewer is drawn r x .58 lower: the cone is laid a little higher for it)
    lift = .22 * most; zlo = lo + lift * (1 if lo > .02 * H else .4)
    if pine:
        tiers = [6, 8, 10, 12, 14, 16, 19, 22][g]
        for t in range(tiers):
            z = zlo + (hi - .03 * H - zlo) * (t / (tiers - .4)) ** .93; n = 4 + int(rng.integers(0, 3)); a0 = rng.random() * 6.28
            for k in range(n): a = a0 + 6.2832 * k / n + rng.normal(0, .18); boughs.append((z + rng.normal(0, .008 * H), a, max(wide(np.array([z]))[0] * rng.uniform(.72, 1.06), .03 * H)))
    for lod in range(3):
        n = LEAVES[g][lod]
        if pine:
            tot = sum(b[2] + .15 * most for b in boughs); q, dd, face, ln, sk = [], [], [], [], []
            for z, a, r in boughs:
                m = max(2 if lod < 2 else 1, int(round(n * .94 * (r + .15 * most) / tot))); ux = np.array([np.cos(a), np.sin(a), 0]); sx = np.array([-ux[1], ux[0], 0])
                for i in range(m):
                    t = (i + .6) / m; s = 0 if i == m - 1 else (1 if i % 2 else -1) * rng.uniform(.25, .75); w = .16 * most + .34 * r; o = r * (.12 + .88 * t); L_ = min(w, r) * (1 - .25 * t)
                    d = un(ux + sx * s + up * (.12 + rng.normal(0, .10))); q.append(ux * (o - L_ * .7) + up * (z + .10 * o)); dd.append(d); face.append(un(up + rng.normal(0, .45, 3))); ln.append(L_ * rng.uniform(.85, 1.15)); sk.append(.38 + .62 * t)
            for i in range(max(3, n // 16)): q.append(up * (hi - .10 * H * (1 - .5 * rng.random()))); a = rng.random() * 6.28; dd.append(un(np.array([np.cos(a) * .45, np.sin(a) * .45, 1.]))); face.append(un(rng.normal(0, 1, 3))); ln.append(.07 * H); sk.append(1.)
            q, dd, face, ln, sk = map(np.array, (q, dd, face, ln, sk)); wf = .55
        else:
            z = zlo + (hi - zlo) * (1 - np.sqrt(1 - rng.random(n) * .9995)); a = rng.random(n) * 6.2832; R = wide(z); inner = rng.random(n) < .16; ln = ((.085 if sp in CONIFER else .075) * H + .05) * (.15 + .85 * np.clip(R / most, 0, 1) ** .7) * rng.uniform(.75, 1.2, n)
            tier = .5 + .5 * np.sin(z / H * 6.2832 * (9 + g) + np.sin(a * 3 + z * 2 / H * 9) * 1.2); rr = R * np.where(inner, rng.uniform(.35, .65, n), .90 + .12 * tier - .10 * rng.random(n)); o = np.stack([np.cos(a), np.sin(a), 0 * a], 1); steep = np.clip((z - .93 * H) / (.07 * H), 0, 1)
            dd = un(o + rng.normal(0, .22, (n, 3)) + up * (-.42 + 1.5 * steep ** 2 + rng.normal(0, .12, n))[:, None]); q = o * np.maximum(rr - ln * .75, 0)[:, None] + up * (z + ln * .3)[:, None]; face = un(o * .75 + up + rng.normal(0, .3, (n, 3)))
            top = z + ln > hi; q[top, 2] = hi - ln[top] * .9; sk = np.where(inner, .0, .34 + .66 * tier * rng.uniform(.6, 1.2, n)); wf = .74 if sp in CONIFER else .95
        sd = un(np.cross(dd, face)); nl = np.cross(sd, dd); nl *= np.sign(nl[:, 2:] + 1e-6); o = un(q * [1, 1, 0] + dd * [1, 1, 0] * .1); nor = un(.55 * nl + .6 * o + .25 * up); m = len(q)
        mid = q + dd * ln[:, None] / 2; levels.append(dict(root=q, w=ln * wf, rank=(rng.permutation(m) + .5) / m, d=dd, sd=sd, len=ln, nor=nor, sky=np.clip(sk * (.8 + .4 * noise(mid, .1 * H + .08, 9.1)), 0, 1), phase=rng.random(m)))
    wood = []
    for lod, (v, i) in enumerate(W):
        v = v.copy(); w, r = h["trunk"][lod]; k = (w + 1) * (r + 1)
        c = v[:k, :2].reshape(r + 1, w + 1, 2)[:, :-1].mean(1); v[:k, :2] -= np.repeat(c, w + 1, 0)   # a straight stem, or its top stands beside the crown's
        if pine:  # its trunk alone; the boughs are ours
            v = v[:k]; i = i[:w * r * 6]; V, I = [v], [i]; at = len(v); keep = boughs if lod == 0 else boughs[::2] if lod == 1 else boughs[::5]
            for z, a, R in keep:
                u = np.array([np.cos(a), np.sin(a), .10]); s = np.array([-u[1], u[0], 0]); th = (.006 * H + .004) * (.5 + .5 * R / most) * [1, 1.2, 1.6][lod]; b = np.zeros((6, 8))
                for e, (t, f) in enumerate([(0, 1.), (.93, .25)]):
                    for c in range(3): m = s * np.cos(c * 2.094) + up * np.sin(c * 2.094); b[e * 3 + c] = [*(u * R * t + up * z + m * th * f), *m, c / 3, t * R * 2]
                V.append(b); I.append(np.array([[c, (c + 1) % 3, c + 3, c + 3, (c + 1) % 3, (c + 1) % 3 + 3] for c in range(3)]).ravel() + at); at += 6
            v, i = np.concatenate(V), np.concatenate(I)
        a = verts(len(v)); a["p"][:, :3] = np.clip(v[:, :3] / size * 32767, -32767, 32767); a["p"][:, 3] = -32767; a["n"][:, :3] = v[:, 3:6] * 127; a["u"] = np.clip(v[:, 6:8] * 2048, -32767, 32767)
        inside = np.clip((v[:, 2] - lo) / (.05 * H), 0, 1); a["a"][:, 0] = 255 * (1 - (.4 if pine else .7) * inside); wood.append((a, i.astype("<u4")))
    return dict(size=float(size), H=H, reach=float(most), wood=wood, leaf=levels, scale=[1.] * 3, dark=.4 if pine else .0)

def leafverts(m, lod, scale):
    q = m["leaf"][lod]; n = len(q["rank"]); a = verts(n * 4); L = q["len"] * scale; w = q["w"] * scale; root = q["root"] - q["d"] * ((L - q["len"]) * .5)[:, None]   # it grows round where it is held
    for k, (u, t) in enumerate([(-.5, 0), (.5, 0), (-.5, 1), (.5, 1)]):
        v = a[k::4]; v["p"][:, :3] = np.clip((root + q["d"] * (L * t)[:, None] + q["sd"] * (w * u)[:, None]) / m["size"] * 32767, -32767, 32767); v["p"][:, 3] = q["rank"] * 32767
        v["n"][:, :3] = q["nor"] * 127; v["n"][:, 3] = 127 * t; v["u"] = [int((u + .5) * 2048), int(t * 2048)]; v["a"][:, 0] = np.clip(q["sky"] * 255 * (1 if t else m["dark"]), 0, 255); v["a"][:, 1] = q["phase"] * 255; v["a"][:, 2] = np.where(q["flower"], 255, 2) if "flower" in q else 2; v["a"][:, 3] = np.clip(L / 2 * 255, 0, 255)
    a["p"] = np.clip(np.round(a["p"] / 16.) * 16, -32752, 32752); a["p"][:, 3] = np.maximum(a["p"][:, 3], 16);   # (32768 would wrap round to below 0: wood; a leaf of rank 0 would show on a bare tree, black)
    a["n"] = np.clip(np.round(a["n"] / 6.) * 6, -126, 126); a["a"][:, :2] = np.clip(np.round(a["a"][:, :2] / 12.) * 12, 0, 252)   # (coarse steps: a third off the file)
    b = np.arange(n) * 4; return a, np.stack([b, b + 1, b + 2, b + 2, b + 1, b + 3], 1).ravel().astype("<u4")

def ground(g): return [(64, 192), (192, 448), (320, 704), (448, 960)][0 if g < 4 else 1 if g < 6 else g - 4]
def sprite(work, M, sp, g, k):
    sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)))); suf = lambda s: (f"e_{sp}_1_{s * 4 + g}" if g < 4 else f"e_{sp}JUMBO_1_{s * 2 + g - 4}" if g < 6 else f"e_{sp}JUMBO{'XL' if g == 6 else 'XXL'}_1_{s}")
    rd = lambda s: np.asarray(Image.open(f"{work}/sprites/png/{suf(s)}.png")).astype(float)
    return rd(k), rd(0)

def main():
    work, out = sys.argv[1:3]; only = sys.argv[3:] or SPECIES; M = json.load(open(f"{work}/sprites/measure.json")); os.makedirs(out, exist_ok=True); V = G.View(2); A, idx = art(work); V.load_art(A)
    models = {}; sheet = []
    for sp in only:
        for g in range(8):
            hd, W, L = load(work, sp, g); H = hd["H"]; m = build(sp, g, hd, W, L); e = idx[sp]; ox, oy = ground(g); foot = (ox, oy + 32); base = np.asarray(sprite(work, M, sp, g, 0)[1]); h, w = base.shape[:2]
            b = M[f"{sp}/{g}/0"]
            if sp in SPECIES[:3]:
                r = sprite(work, M, sp, 7, 0)[1]; cy = 960 + 32; low = M[f"{sp}/7/0"]["crownBottom"]; q = r[cy - int(low * .8):cy - 20, 448 - 14:448 + 14]; q = q[q[..., 3] > 200]; bark = q[:, :3].mean(0)
            else: bark = np.array(b["mean"])
            m["bark"] = [1., 1., 1.]
            def render(lod, scale, leaf, layers, wood=True, size=1.0, ww=w, hh=h, ft=foot, zoom=1., yaw=0.4, **k):
                if m.get("key") != (lod, scale):
                    lv, li = leafverts(m, lod, scale); wv, wi = m["wood"][lod]; m["mesh"] = V.mesh(np.concatenate([wv, lv]).tobytes(), np.concatenate([wi.astype("<u4"), li + len(wv)]).tobytes()); m["key"] = (lod, scale); m["cnt"] = (len(wi), len(li))
                a, b_ = m["cnt"]; first, cnt = (0, a + b_) if wood else (a, b_); return V.draw([(*m["mesh"], cnt, first, m, [G.inst(yaw=yaw, leaf=leaf, **k)], layers, size, m["bark"])], ww, hh, ft, zoom)
            lay = [e[0], e[1], 0, 0]; flo = [e[0], e[2], 0, 1]
            # bark: the bare tree's mean colour
            r = render(0, 1.0, (1, 1, 1, 0), lay)
            if sp in SPECIES[:3]: k = max(30, int(hd["bottom"] * 78 * .8)); r = r[max(0, foot[1] - k):foot[1] - 4]   # (what shows of the stem: under the crown it is in the shade)
            q = r[r[..., 3] > 128][:, :3].mean(0); m["bark"] = [float(x) for x in np.clip(bark / np.maximum(q, 1), 0.02, 3)]
            # the size of the leaves: the summer crown covers as much as the picture's (every level by itself)
            full, bs = sprite(work, M, sp, g, 3 if sp not in SPECIES[:3] else 0); want = ((full[..., 3] > 100) | (bs[..., 3] > 100)).sum() * 1.05
            for lod in range(3):
                lo, hi = 0.3, 7.0
                for _ in range(9):
                    s = (lo * hi) ** .5; c = np.mean([(render(lod, s, (1, 1, 1, 1), lay, yaw=y)[..., 3] / 255).sum() for y in (0.4, 2.5)]); lo, hi = (s, hi) if c < want else (lo, s)
                m["scale"][lod] = float(s)
            m["season"] = []
            for k in range(6):
                if k < 2 and sp not in SPECIES[:3]: m["season"].append([0, 0, 0, 0]); continue
                src = 0 if sp in SPECIES[:3] else k; pic, bs = sprite(work, M, sp, g, src); ly = flo if k == 2 and sp in FLOWERS else lay; share = 1.0
                if sp not in SPECIES[:3] and k in (2, 5):
                    want = ((pic[..., 3] > 100) | (bs[..., 3] > 100)).sum(); lo, hi = 0.03, 1.0
                    for _ in range(7):
                        share = (lo + hi) / 2; c = (render(0, m["scale"][0], (1, 1, 1, share), ly)[..., 3] / 255).sum(); lo, hi = (share, hi) if c < want else (lo, share)
                    if share > .97: share = 1.0
                r = render(0, m["scale"][0], (1, 1, 1, share), ly, wood=False); q = r[r[..., 3] > 200][:, :3]; q = q.mean(0) if len(q) else np.array([128.] * 3); p = pic[pic[..., 3] > 200][:, :3].mean(0)
                m["season"].append([float(x) for x in np.clip(p / np.maximum(q, 1), 0, 4)] + [share])
            # a lighter level, at the size it is seen in, is as bright as the picture
            k = 0 if sp in SPECIES[:3] else 3; pic = sprite(work, M, sp, g, k)[0]; want = pic[pic[..., 3] > 200][:, :3].mean(); m["gain"] = [1.]
            for lod, z in ((1, 2.), (2, 3.)):
                gain = 1.
                for _ in range(3):
                    r = render(lod, m["scale"][lod], m["season"][k], lay, ww=int(w / z), hh=int(h / z), ft=(foot[0] / z, foot[1] / z), zoom=z); q = r[r[..., 3] > 200][:, :3]
                    if not len(q): break
                    f = np.clip(want / q.mean(), .7, 1.6); gain *= f; q = m["leaf"][lod]; q["sky"] = np.clip((q["sky"] * .85 + .15) * f - .15, 0, 1.18) / .85; q["sky"] = np.clip(q["sky"], 0, 1); m["key"] = None
                m["gain"].append(round(float(gain), 2))
            models[sp, g] = m
            print(sp, g, "leaf x", [round(s, 2) for s in m["scale"]], "season", [[round(x, 2) for x in s] for s in m["season"]], "bark", [round(x, 2) for x in m["bark"]], "gain", m["gain"], flush=True)
            m.pop("mesh"); m.pop("key")
    write(out, models, A, idx)

def write(out, models, A, idx, names=SPECIES, prefix="tree"):
    """trees.bin (deflated): 'PZTR' 1, models; each: species, stage, size, height, reach, bark rgb, 3 pictures (bark, spray, spray in bloom), 6 seasons x 4, 3 levels x (first index, wood indices, leaf indices, base vertex); then the vertices, the indices (32 bit)"""
    VB, IB, head, nv, ni = [], [], [], 0, 0
    for (sp, g), m in models.items():
        lv = []
        for lod in range(3):
            wv, wi = m["wood"][lod]; a, i = leafverts(m, lod, m["scale"][lod]); VB += [wv, a]; IB += [wi.astype("<u4"), i + len(wv)]; lv += [ni, len(wi), len(i), nv]; nv += len(wv) + len(a); ni += len(wi) + len(i)
        head.append(struct.pack("<ii6f3i24f12i", names.index(sp), g, m["size"], m["H"], m["reach"], *m["bark"], *idx[sp], *sum(m["season"], []), *lv))
    # planes: a column at a time packs better
    V = np.concatenate(VB); raw_ = V.view(np.uint8).reshape(-1, VT.itemsize).T.tobytes(); I = np.concatenate(IB); d = np.diff(I.astype(np.int64), prepend=0).astype("<i4").view(np.uint8).reshape(-1, 4).T.tobytes()
    blob = struct.pack("<4siiii", b"PZTR", 1, len(head), nv, ni) + b"".join(head) + raw_ + d; z = zlib.compress(blob, 9); open(f"{out}/{prefix if prefix[-1] == 's' else prefix + 's'}.bin", "wb").write(z)
    n, h, w, _ = A[0].shape; b = struct.pack("<4siiii", b"PZTA", 1, n, w, len(A)) + b"".join(m.transpose(3, 0, 1, 2).tobytes() for m in A); y = zlib.compress(b, 9); open(f"{out}/{prefix.removesuffix('es')}art.bin", "wb").write(y)
    print("models", len(head), "vertices", nv, "indices", ni, "trees.bin", len(z), "of", len(blob), "treeart.bin", len(y), "of", len(b), "layers", n)
if __name__ == "__main__": main()
