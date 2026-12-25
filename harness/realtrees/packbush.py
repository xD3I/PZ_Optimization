#!/usr/bin/env python3
"""Real bushes, step 2: grown bushes -> bushes.bin (models, as pack.py's) + bushart.bin, leaf size / season cover / colours / flowers fitted to the game's pictures.

usage: packbush.py WORK OUTDIR [bush0 ...]   (WORK: png/, measure.json of bushes.py, grown/ of grow.mjs ... bushes); writes OUTDIR/compare.png as well
Season rows: 0 twigs, 1 the FLOWERS' colour (snow is the shader's), 2 spring, 3 summer, 4 as 3 (in bloom), 5 autumn.
"""
import json, os, sys
import numpy as np
from PIL import Image, ImageDraw
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import pack as K, glview as G
from pack import T
NAMES = [f"bush{i}" for i in range(16)]
K.LEAVES = [[95, 46, 20], [230, 105, 42]]; CARDS = [[130, 62, 26], [270, 130, 54]]; FLOWERS = [[26, 16, 9], [54, 30, 15]]
# leaves on a spray, a leaf's size on it, the spray's width / length, how steeply sprays stand, the flower
KIND = {0: (7, .42, 1., .35, None), 1: (15, .26, .55, 1.3, "head"), 2: (15, .26, .55, 1.2, "head"), 3: (6, .46, 1., .2, "berry"), 4: (19, .22, .5, 1.1, "berry"), 5: (6, .46, 1., .15, "bloom"), 6: (6, .46, 1., .15, "bloom"), 7: (8, .38, 1., .1, "head"),
        8: (7, .42, 1., .3, "berry"), 9: (7, .42, 1., .5, "berry"), 10: (17, .36, .75, -.1, "berry"), 11: (6, .46, 1., .2, "head"), 12: (6, .46, 1., .3, "head"), 13: (4, .62, 1., -.05, "head"), 14: (4, .62, 1., .1, "head"), 15: (17, .25, .5, 1.3, "plume")}

def spray(leaf, n, sz, narrow, seed):
    """a twig's end: n leaves in pairs along it, each with its shadow on those under it"""
    S = 512; im = Image.fromarray(np.clip(leaf, 0, 255).astype(np.uint8)[::-1].copy(), "RGBA"); out = np.zeros((S, S, 4)); rng = np.random.default_rng(seed)
    b = Image.new("RGBA", (S, S)); ImageDraw.Draw(b).line([(S / 2, S), (S / 2, S * .25)], fill=(96, 86, 74, 255), width=9); out = np.asarray(b).astype(float)
    for j in range(n):
        t = j / max(1, n - 1); last = j == n - 1; a = 0 if last else (74 - 34 * t) * (1 if j % 2 else -1) * (1 if narrow > .7 else .85) + rng.uniform(-9, 9); s = int(S * sz * (1.05 - .3 * t) * rng.uniform(.9, 1.1)); x, y = S / 2, S * (.93 - .80 * t * (1 - sz * .55)) - (0 if not last else 0)
        one = im.resize((s, s), Image.LANCZOS); big = Image.new("RGBA", (2 * s, 2 * s)); big.paste(one, (s // 2, 0)); big = big.rotate(-a, Image.BICUBIC); q = np.asarray(big).astype(float); q[..., :3] *= .72 + .5 * rng.random(); tmp = Image.new("RGBA", (S, S)); tmp.paste(Image.fromarray(np.clip(q, 0, 255).astype(np.uint8), "RGBA"), (int(x - s), int(y - s)))
        tm = np.asarray(tmp).astype(float); al = tm[..., 3:] / 255; sh = np.asarray(tmp.getchannel("A").resize((S // 8, S // 8), Image.BOX).resize((S, S), Image.BICUBIC)).astype(float) / 255; out[..., :3] *= (1 - .5 * np.clip(np.roll(sh, 10, 0), 0, 1))[..., None]
        out[..., :3] = out[..., :3] * (1 - al) + tm[..., :3] * al; out[..., 3:] = np.maximum(out[..., 3:], tm[..., 3:])
    return np.asarray(Image.fromarray(np.clip(out, 0, 255).astype(np.uint8), "RGBA").resize((T, T), Image.LANCZOS)).astype(float)[::-1].copy()

def twigs(t, g, m, H):
    """a bush's bare frame: limbs out of one foot, forking twice, as tall and as wide as the game's bare picture; three levels of tubes and where the twigs end (place, direction)"""
    rng = np.random.default_rng(100 + t * 11 + g); un = lambda v: v / (np.linalg.norm(v) + 1e-9); B = []; n = [4, 4, 5, 4, 5, 3, 3, 4][t] - (g == 0); a0 = rng.random() * 6.28; spread = [.75, .6, 1.05, .8, .9, .75, .8, 1.][t]
    def limb(p, d, ln, r, depth):
        pts = [p]; steps = 5; e = d
        for k in range(steps): e = un(e + np.array([0, 0, .20 if depth == 0 else .10]) + rng.normal(0, .10, 3)); pts.append(pts[-1] + e * ln / steps)
        B.append((np.array(pts), r, depth))
        if depth < 2:
            for c in range((3 if g else 2) if depth == 0 else (2 if g else 1)):
                u = [.40, .62, .82][c] if depth == 0 else [.45, .72][c]; q = pts[int(round(u * steps))]; side = np.cross(e, rng.normal(0, 1, 3)); limb(q, un(e + un(side) * rng.uniform(.55, .9)), ln * (1 - u * .55) * (.62 if depth == 0 else .55), r * .55, depth + 1)
    stem = np.array([0, 0, .10]); 
    for k in range(n): a = a0 + 6.2832 * k / n + rng.normal(0, .25); limb(stem, un(np.array([np.cos(a) * spread, np.sin(a) * spread, 1.])), 1. * rng.uniform(.8, 1.1), .62, 0)
    B.append((np.array([[0, 0, -.02], [0, 0, .05], stem]), 1., 0)); P = np.concatenate([b[0] for b in B]); z = m["top"] / 78.38 * .93 / P[:, 2].max(); w = (m["left"] + m["right"]) / 2 / 64 / np.percentile(np.abs(P[:, 0] - P[:, 1]), 97); w = min(w, 2.2 * z); sc = np.array([w, w, z]); W = []; r0 = np.clip(m["trunk"] / 90.5 * .8, .016, .034)
    for lod in range(3):
        V, I, at = [], [], 0
        for pts, r, depth in B:
            if depth == 2 and lod == 2: continue
            c, h = [(5, 5), (4, 3), (3, 2)][lod] if depth == 0 else [(4, 3), (3, 2), (3, 1)][lod]; q = pts * sc; h = min(h, len(q) - 1); q = q[np.round(np.linspace(0, len(q) - 1, h + 1)).astype(int)]; d = np.gradient(q, axis=0); s1 = np.cross(d, [.3, .1, .9]); s1 /= np.linalg.norm(s1, axis=1, keepdims=True) + 1e-9; s2 = np.cross(d, s1); s2 /= np.linalg.norm(s2, axis=1, keepdims=True) + 1e-9
            for k in range(h + 1):
                R = max(r0 * r * (1 - .6 * k / h if r < 1 else 1.1 - .2 * k / h), .0058 * [1, 1.3, 1.8][lod])
                for e in range(c + 1): o = s1[k] * np.cos(e / c * 6.2832) + s2[k] * np.sin(e / c * 6.2832); V.append([*(q[k] + o * R), *o, e / c * .5, k / h * .5])
            for k in range(h):
                for e in range(c): a = at + k * (c + 1) + e; b = a + c + 1; I += [a, b, a + 1, a + 1, b, b + 1]
            at += (h + 1) * (c + 1)
        W.append((np.array(V, "f4"), np.array(I, "<u4")))
    tips = [(b[0][k] * sc, un((b[0][k] - b[0][k - 1]) * sc)) for b in B[:-1] for k in ((-1, 3) if b[2] else (-1,))]; order = rng.permutation(len(tips)); return W, np.array([tips[k][0] for k in order]), np.array([tips[k][1] for k in order])

def flower(kind):
    """one cluster, grey: a head of small flowers, a wide bloom, berries, a plume"""
    S = 512; im = Image.new("RGBA", (S, S)); d = ImageDraw.Draw(im); rng = np.random.default_rng(8)
    def dot(x, y, r, g): d.ellipse([x - r, y - r, x + r, y + r], fill=(g, g, g, 255))
    if kind == "bloom":
        for a in range(5): dot(S / 2 + S * .22 * np.sin(a * 1.2566), S / 2 - S * .22 * np.cos(a * 1.2566), S * .2, 150 + 12 * (a % 3))
        dot(S / 2, S / 2, S * .09, 84)
    elif kind == "berry":
        for x, y, r in ((.32, .36, .2), (.66, .34, .19), (.48, .64, .21), (.76, .66, .16), (.24, .68, .15)): dot(S * x, S * y, S * r, 92); dot(S * (x - .02), S * (y - .02), S * r * .82, 128); dot(S * (x - .06), S * (y - .07), S * r * .3, 215)
    else:
        n = 90; plume = kind == "plume"
        for k in range(n):
            t = k / n; a = rng.random() * 6.28; r = (rng.random() ** .5) * S * .40; x, y = S / 2 + np.sin(a) * r * (.42 if plume else 1), S / 2 + np.cos(a) * r * (1.12 if plume else .9); g = int(96 + 74 * (1 - y / S) + 40 * t + rng.uniform(-14, 14)); dot(x, y, S * (.075 if plume else .085), min(235, g))
    return np.asarray(im.resize((T, T), Image.LANCZOS)).astype(float)[::-1].copy()

def art(work):
    L, idx, fl = [], {}, {}
    for k in ("head", "bloom", "berry", "plume"): fl[k] = len(L); L.append(K.mips(K.bleed(K.relative(flower(k), 0)), 1))
    for i, sp in enumerate(NAMES):
        if i < 8: b = K.relative(K.raw(work, sp, "bark"), .45); b = np.asarray(Image.fromarray(np.clip(b, 0, 255).astype(np.uint8), "RGBA").resize((T, T), Image.LANCZOS)).astype(float); b[..., 3] = 255; bark = len(L); L.append(K.mips(b, 0)); idx[sp] = [bark]
        else: idx[sp] = [idx[f"bush{i - 8}"][0]]
        lf = K.raw(work, sp, "leaf"); h = lf.shape[0] // 2; lf = K.bleed(K.relative(np.asarray(Image.fromarray(lf[:h, :h].astype(np.uint8), "RGBA").resize((T, T), Image.LANCZOS)).astype(float), .5)); n, sz, nar, _, f = KIND[i]
        idx[sp] += [len(L), fl[f] if f else 0]; L.append(K.mips(K.bleed(K.relative(spray(lf, n, sz, nar, i))), 1)); L.append(K.mips(K.bleed(K.relative(spray(lf, 3, .30, 1., i))), 1))   # (the next picture: the few leaves of spring and autumn)
    return [np.stack([l[i] for l in L]) for i in range(len(L[0]))], idx

def number(i, g, k): t = i % 8 + 8 * g; return {0: t, 1: t + 16, 2: t + 32, 5: t + 48, 3: 64 + i + 32 * g, 4: 80 + i + 32 * g}[k]
def pic(work, i, g, k):
    p = f"{work}/png/f_bushes_1_{number(i, g, k)}.png"; a = np.zeros((256, 128, 4)) if not os.path.exists(p) else np.asarray(Image.open(p).convert("RGBA")).astype(float).copy(); a[a[..., 3] <= 100] = 0; return a
def over(*q):
    o = Image.new("RGBA", (128, 256))
    for a in q: o.alpha_composite(Image.fromarray(a.astype(np.uint8), "RGBA"))
    return np.asarray(o).astype(float)

def main():
    work, out = sys.argv[1:3]; only = sys.argv[3:] or NAMES; M = json.load(open(f"{work}/measure.json")); os.makedirs(out, exist_ok=True); V = G.View(3); A, idx = art(work); V.load_art(A); models = {}; rows = []
    un = lambda v: v / (np.linalg.norm(v, axis=-1, keepdims=True) + 1e-9)
    for sp in only:
        i = int(sp[4:]); row = []; n_, sz_, narrow, steep, kind = KIND[i]
        for g in range(2):
            hd, W, L = K.load(work, sp, g); W, tip, tipd = twigs(i % 8, g, M[f"{sp}/{g}/0"], hd["H"]); m = K.build(sp, g, hd, W, L); H = hd["H"]; e = idx[sp]; rng = np.random.default_rng(i * 7 + g)
            zz = (np.arange(24) + .5) / 24 * H; half = np.array(hd["outline"]); wide = lambda z: np.interp(z, zz, half)
            for lod, q in enumerate(m["leaf"]):
                # sprays laid over the measured outline like shingles, a few behind them: full and round as the pictures
                n = CARDS[g][lod]; H0, base = hd["top"], max(.04 * H, zz[int(np.argmax(half > .25 * half.max()))] * .6); z = np.linspace(0, 1, 400) * (H0 * .97 - base) + base; R = np.maximum(wide(z), .02); slope = np.gradient(R, z); area = R * np.sqrt(1 + np.clip(slope, -3, 3) ** 2) + .25 * R.max() * (z > .8 * H0); cdf = np.cumsum(area) / area.sum()
                u_ = (rng.permutation(n) + rng.random(n)) / n; pz = np.interp(u_, cdf, z); a = (np.arange(n) * 2.39996 + rng.normal(0, .25, n)); order = np.argsort(np.argsort(pz)); a = order * 2.39996 + rng.normal(0, .3, n); fr = np.where(rng.random(n) < .22, rng.uniform(.35, .7, n), rng.uniform(.8, .97, n)); r = np.interp(pz, z, R) * fr
                o = np.stack([np.cos(a), np.sin(a), 0 * a], 1); s_ = np.interp(pz, z, slope); N = un(o * 1. + np.stack([0 * a, 0 * a, np.clip(-s_, -.35, 2.2) + .25], 1)); at = o * r[:, None] + np.stack([0 * pz, 0 * pz, pz], 1); jit = lambda k: rng.normal(0, k, (n, 3)); ln = (.21 if g else .17) * (R.max() / .6) ** .5 * rng.uniform(.8, 1.15, n)
                if narrow < .7: D = un(at - [0, 0, .02 * H] + np.array([0, 0, .25 * H]) + jit(.05 * H)); ln = ln * 1.5   # shoots out of the foot
                else: up = np.array([0, 0, 1.]) - N * N[:, 2:]; D = un(un(up + jit(.3)) * (.5 + steep * .5) + o * .55 + N * .15 + jit(.35))
                face = un(N + jit(.22)); S = un(np.cross(D, face)); face = un(np.cross(S, D)); hz = pz / H0
                q.update(root=at - D * (ln * (.55 if narrow > .7 else .95))[:, None], d=D, sd=S, len=ln, w=ln * narrow, nor=un(N * .85 + face * .3), sky=np.clip(.30 + .55 * hz + .45 * (fr - .7), .12, 1.), phase=rng.random(n), rank=(rng.permutation(n) + 1) / (n + 1))
                q["flower"] = np.zeros(n, bool); nt = min(len(tip), int(n * .6)); first = np.argsort(q["rank"])[:nt]   # (the first to come and the last to go are at the twigs' ends)
                q["root"][first] = tip[:nt] - tipd[:nt] * .02; q["d"][first] = un(tipd[:nt] + rng.normal(0, .15, (nt, 3))); q["sd"][first] = un(np.cross(q["d"][first], un(rng.normal(0, .4, (nt, 3)) + [.3, .3, .8]))); q["sky"][first] = np.maximum(q["sky"][first], .7)
                if not kind: continue
                f = FLOWERS[g][lod]; lo, hi = .22 * H, .96 * hd["top"]; z = lo + (hi - lo) * rng.random(f * 20); z = z[rng.random(len(z)) < (wide(z) + .1 * half.max()) / (1.1 * half.max())][:f]; f = len(z); a = rng.random(f) * 6.2832; r = wide(z) * rng.uniform(.62, .95, f); o = np.stack([np.cos(a), np.sin(a), 0 * a], 1)
                # flat to the outside and up: where the camera is it looks at them; a plume stands on its twig
                face = un(o * .8 + [.35, .35, .9]); up = un((o * .4 + [0, 0, 1]) if kind == "plume" else np.cross(face, un(rng.normal(0, 1, (f, 3))))); sd = un(np.cross(up, face)); up = un(np.cross(face, sd)); ln = np.full(f, .10 if g else .085) * (1.9 if kind == "plume" else 1) * rng.uniform(.8, 1.2, f)
                add = dict(root=o * r[:, None] + np.stack([0 * z, 0 * z, z], 1) - up * ln[:, None] / 2, w=ln * (.6 if kind == "plume" else 1), rank=np.zeros(f), d=up, sd=sd, len=ln, nor=un(face + [0, 0, .5]), sky=np.full(f, .85) + .15 * rng.random(f), phase=rng.random(f), flower=np.ones(f, bool)); 
                for k in q: q[k] = np.concatenate([q[k], add[k]])
            m["bush"] = 1; m["bark"] = [1.] * 3; m["flower"] = [1.] * 3; fs = [1.] * 3; cache = {}
            def render(lod, scale, fscale, leaf, blooms=0, zoom=1., yaw=.4, wood=True, snow=0, w=128, h=256, few=0):
                key = (lod, round(scale, 4), round(fscale, 4))
                if key not in cache:
                    q = m["leaf"][lod]; t = np.where(q["flower"], fscale, scale); keep = q["len"], q["w"], q["root"]; q["root"] = q["root"] - q["d"] * (q["len"] * (t - 1) * .5)[:, None]; q["len"] = q["len"] * t; q["w"] = q["w"] * t; lv, li = K.leafverts(m, lod, 1.); q["len"], q["w"], q["root"] = keep
                    wv, wi = m["wood"][lod]; cache[key] = (*V.mesh(np.concatenate([wv, lv]).tobytes(), np.concatenate([wi.astype("<u4"), li + len(wv)]).tobytes()), len(wi), len(li))
                vao, inst, nw, nl = cache[key]; V.set("uFlower", tuple(m["flower"])); first, cnt = (0, nw + nl) if wood else (nw, nl)
                return V.draw([(vao, inst, cnt, first, m, [G.inst(yaw=yaw, leaf=leaf, snow=snow)], [e[0], e[1] + few, e[2], blooms], 1., m["bark"])], int(w / zoom), int(h / zoom), (64 / zoom, 231 / zoom), zoom)
            solid = lambda a: a[a[..., 3] > 200][:, :3]; cov = lambda a: float((a[..., 3] / 255).sum())
            tw = pic(work, i, g, 0); m["bark"] = [float(x) for x in np.clip(solid(tw).mean(0) / np.maximum(solid(render(0, 1, 1, (1, 1, 1, 0))).mean(0), 1), .02, 3)]
            sm = over(tw, pic(work, i, g, 3)); want = (sm[..., 3] > 100).sum() * 1.04; sc = []
            for lod in range(3):
                lo, hi = .3, 6.
                for _ in range(9): s = (lo * hi) ** .5; c = np.mean([cov(render(lod, s, 1, (1, 1, 1, 1), yaw=y)) for y in (.4, 2.5)]); lo, hi = (s, hi) if c < want else (lo, s)
                sc.append(s); cache.clear()
            m["season"] = [[0.] * 4] * 6; S = m["season"] = [list(r) for r in m["season"]]
            for k in (2, 3, 5):
                p = pic(work, i, g, k); share = 1.; full = over(tw, p)
                if k != 3:
                    w_ = (full[..., 3] > 100).sum(); lo, hi = .02, 1.
                    for _ in range(8): share = (lo + hi) / 2; c = cov(render(0, sc[0], 1, (1, 1, 1, share), few=1)); lo, hi = (share, hi) if c < w_ else (lo, share)
                q = solid(render(0, sc[0], 1, (1, 1, 1, share), wood=False, few=int(k != 3))); S[k] = [float(x) for x in np.clip(solid(p).mean(0) / np.maximum(q.mean(0) if len(q) else 128, 1), 0, 4)] + [float(share)]
            S[4] = list(S[3])
            if kind:
                fl = pic(work, i, g, 4); m["flower"] = [0.] * 3   # flowers drawn black among white leaves: how much of them shows
                for lod in range(3):
                    lo, hi = .4, 4.
                    for _ in range(8): s = (lo * hi) ** .5; m["flower"] = [40.] * 3; a = render(lod, sc[lod], s, (.02, .02, .02, 1), 1); c = ((a[..., :3].mean(-1) > 200) & (a[..., 3] > 128)).sum(); lo, hi = (s, hi) if c < (fl[..., 3] > 100).sum() * .9 else (lo, s)
                    fs[lod] = s; cache.clear()
                m["flower"] = [1.] * 3; a = render(0, sc[0], fs[0], (0, 0, 0, 1), 1, wood=False); q = a[(a[..., 3] > 200) & (a[..., :3].mean(-1) > 12)][:, :3]; m["flower"] = [float(x) for x in np.clip(solid(fl).mean(0) / np.maximum(q.mean(0) if len(q) else 128, 1), 0, 4)]
            S[1] = [*m["flower"], 1.]
            for f_, k in ((over(tw), 0), (pic(work, i, g, 1), 1), (over(tw, pic(work, i, g, 2)), 2), (sm, 3), (over(sm, pic(work, i, g, 4)), 4), (over(tw, pic(work, i, g, 5)), 5)):
                o = render(0, sc[0], fs[0], tuple(S[0 if k == 1 else k]), int(k == 4 and bool(kind)), snow=int(k == 1), few=int(k in (2, 5))); row += [f_, o]
            row += [render(1, sc[1], fs[1], tuple(S[3])), render(2, sc[2], fs[2], tuple(S[3]))]
            for lod, q in enumerate(m["leaf"]): t = np.where(q["flower"], fs[lod], sc[lod]); q["root"] = q["root"] - q["d"] * (q["len"] * (t - 1) * .5)[:, None]; q["len"] = q["len"] * t; q["w"] = q["w"] * t
            m["scale"] = [1.] * 3; models[sp, g] = m; print(sp, g, "leaf x", [round(s, 2) for s in sc], "flower x", [round(s, 2) for s in fs], "bark", [round(x, 2) for x in m["bark"]], "share", round(S[2][3], 2), round(S[5][3], 2), flush=True); cache.clear()
        sheet = Image.new("RGBA", (128 * len(row), 170), (96, 112, 84, 255))
        for x, a in enumerate(row): sheet.alpha_composite(Image.fromarray(np.clip(a, 0, 255).astype(np.uint8), "RGBA").crop((0, 86, 128, 256)), (128 * x, 0))
        rows.append(sheet)
    s = Image.new("RGB", (rows[0].width, 170 * len(rows)))
    for y, r in enumerate(rows): s.paste(r.convert("RGB"), (0, 170 * y))
    s.save(f"{out}/compare.png"); K.write(out, models, A, idx, NAMES, "bushes")
if __name__ == "__main__": main()
