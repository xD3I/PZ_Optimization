"""A plant ProcThreeTree has grown (growcrop.mjs), brought down to the few triangles a plot in the game can have: every leaf stays a leaf of the same grid with fewer rows, every stalk a strip along its middle
line that faces the camera (which never turns), what is too small for that (leaflets, florets, grains) is gathered with its neighbours into one leaf or grain of the same size and direction.

Part: role ("leaf", "stem", "seed"), P the corners, T the triangles, N, t (0 where it is held .. 1 its tip), tone (its brightness in the grown plant), area."""
import numpy as np
un = lambda v: v / (np.linalg.norm(v, axis=-1, keepdims=True) + 1e-9)
CAM = un(np.array([1., 1., .8165]))   # towards the camera, z up

class Part:
    __slots__ = ("role", "P", "T", "N", "t", "tone", "area", "mid", "r")
    def __init__(s, role, P, T, N, t, tone, r=None): s.role, s.P, s.T, s.N, s.t, s.tone, s.r = role, np.asarray(P, float), T, np.asarray(N, float), np.asarray(t, float), np.asarray(tone, float), r; s.mid = s.P.mean(0); s.area = 0.

def load(file, keep=()):
    """the plant's patches: [role, grid (rows + 1, cols + 1, 3), normals, colour], z up, the foot at 0"""
    b = open(file, "rb").read(); n, nv = np.frombuffer(b, "<i4", 2, 4); H = np.frombuffer(b, "<i4", n * 5, 12).reshape(n, 5); V = np.frombuffer(b, "<f4", nv * 9, 12 + n * 20).reshape(nv, 9).astype(float); V = V[:, [0, 2, 1, 3, 5, 4, 6, 7, 8]]; out = []
    for rows, cols, panel, closed, first in H:
        g = V[first:first + (rows + 1) * (cols + 1)].reshape(rows + 1, cols + 1, 9); P, N, C = g[..., :3], g[..., 3:6], g[..., 6:]
        if not np.isfinite(P).all(): continue
        c = C.reshape(-1, 3).mean(0); green = c[1] >= .97 * max(c[0], c[2]); mids = P[:, :-1].mean(1) if closed else P.mean(1); ln = np.linalg.norm(np.diff(mids, axis=0), axis=1).sum(); r = np.linalg.norm(P[:, :-1] - mids[:, None], axis=2).mean() if closed else 0
        role = "stem" if panel == 4 or closed and panel in (0, 5) and ln > 3 * r else "seed" if closed or panel == 1 else "leaf"
        if role in ("leaf", "stem") and not green and panel in (2, 5): role = "seed"   # (a floret)
        if panel == 1: role = "petal"
        out.append((role, P, N, C, closed, ln, r))
    return out

def height(q): return max(float(np.percentile(np.concatenate([p[1][..., 2].ravel() for p in q if p[0] != "petal"] or [np.ones(1)]), 99.7)), 1e-3)

def lum(C): return C @ np.array([.3, .59, .11])

def grid_area(P): a, b, c, d = P[:-1, :-1], P[1:, :-1], P[:-1, 1:], P[1:, 1:]; return float(np.linalg.norm(np.cross(b - a, c - a), axis=-1).sum() + np.linalg.norm(np.cross(b - d, c - d), axis=-1).sum()) / 2

def sample(G, u, v):
    """a grid at rows u, columns v (0..1)"""
    r, c = G.shape[0] - 1, G.shape[1] - 1; u, v = np.asarray(u) * r, np.asarray(v) * c; i, j = np.minimum(u.astype(int), r - 1), np.minimum(v.astype(int), c - 1); f, g = (u - i)[..., None], (v - j)[..., None]
    return (G[i, j] * (1 - g) + G[i, j + 1] * g) * (1 - f) + (G[i + 1, j] * (1 - g) + G[i + 1, j + 1] * g) * f

def leaf(P, N, C, level, base=0.):
    """level 0: three cross ribs and a fold, 1: a fold, 2: a diamond"""
    rows, cols = P.shape[0] - 1, P.shape[1] - 1; L = lum(C)[..., None]
    if cols > 16:   # a round leaf on its stalk's end: a fan
        k = [7, 5, 4][level]; v = np.linspace(.02, .98, k); rim = sample(P, np.full(k, .93), v); c = P[0].mean(0); Q = np.concatenate([[c], rim]); n = np.concatenate([[N[0].mean(0)], sample(N, np.full(k, .6), v)]); t = np.r_[0, np.ones(k)]; l = np.r_[L[0].mean(), sample(L, np.full(k, .7), v)[:, 0]]
        return Part("leaf", Q, [x for i in range(k - 1) for x in (0, 1 + i, 2 + i)], un(n), t * .8, l)
    w = np.linalg.norm(P[:, 0] - P[:, -1], axis=1); wide = max(w.max(), 1e-6); top = np.argmax(w > .9 * wide) / rows if rows > 1 else .5; top = float(np.clip(top, .22, .7))
    q = P.mean(1); ln = np.linalg.norm(np.diff(q, axis=0), axis=1).sum(); end = .95 if np.interp(.85, np.linspace(0, 1, rows + 1), w) > .55 * wide else 1.   # (a blunt leaf keeps its round end)
    us = [[0, top, (1 + top) / 2 + .03, end], [0, top, end], [0, top, end]][level] if rows > 1 else [0, 1]; vs = [0, .5, 1] if cols > 1 and level < 2 else [0, 1]
    blade = ln > 6 * wide and rows > 3
    if blade: us, vs = [[0, .22, .45, .7, 1], [0, .3, .62, 1], [0, .45, 1]][level], [0, 1]   # a blade: its arch matters, not its fold
    Q, n, t, l, row = [], [], [], [], []
    for u in us:
        W = np.linalg.norm(sample(P, u, 0.) - sample(P, u, 1.)); vv = [.5] if W < .3 * wide or blade and u == 1 else vs; row.append([len(Q) + i for i in range(len(vv))])
        if u == 0 and W < base * wide: m = sample(P, 0., .5); d = un(sample(P, us[1], 1.) - sample(P, us[1], 0.)) * base * wide; row[-1] = [len(Q), len(Q) + 1]; Q += [m - d / 2, m + d / 2]; n += [sample(N, 0., .5)] * 2; t += [0, 0]; l += [sample(L, 0., .5)[0]] * 2; continue
        for v in vv: Q.append(sample(P, u, v)); n.append(sample(N, u, v)); t.append(u); l.append(sample(L, u, v)[0])
    T = []
    for a, b in zip(row, row[1:]):
        if len(a) == len(b): T += [x for i in range(len(a) - 1) for x in (a[i], a[i + 1], b[i], b[i], a[i + 1], b[i + 1])]
        elif len(a) == 1: T += [x for i in range(len(b) - 1) for x in (a[0], b[i], b[i + 1])]
        else: T += [x for i in range(len(a) - 1) for x in (a[i], a[i + 1], b[0])]
    return Part("leaf", Q, T, un(np.array(n)), t, l)

def gather(q, role, k, rng, fill):
    """many small ones -> k of the same kind: neighbours that face the same way become one, as long and as wide as they are together"""
    mid = np.array([p[1].reshape(-1, 3).mean(0) for p in q]); nor = np.array([un(p[2].reshape(-1, 3).mean(0)) for p in q]); area = np.array([grid_area(p[1]) for p in q]); size = np.ptp(mid, 0).max() + 1e-6; f = np.concatenate([mid / size, nor * (.08 if role == "leaf" else 0)], 1)
    k = min(k, len(q)); c = f[rng.choice(len(f), k, replace=False)]
    for _ in range(9): l = np.array([((c - x) ** 2).sum(1).argmin() for x in f]) if len(f) < 200 else np.concatenate([((g[:, None] - c[None]) ** 2).sum(2).argmin(1) for g in np.array_split(f, len(f) // 200 + 1)]); c = np.array([f[l == j].mean(0) if (l == j).any() else c[j] for j in range(k)])
    out = []
    for j in range(k):
        ix = np.nonzero(l == j)[0]
        if not len(ix): continue
        pts = np.concatenate([q[i][1].reshape(-1, 3) for i in ix]); L = np.mean([lum(q[i][3]).mean() for i in ix]); m = pts.mean(0); e, U = np.linalg.eigh(np.cov((pts - m).T) + np.eye(3) * 1e-10); a, b, n = U[:, 2], U[:, 1], U[:, 0]; x, y = (pts - m) @ a, (pts - m) @ b; la, lb = max(np.ptp(np.percentile(x, [3, 97])), 1e-4), max(np.ptp(np.percentile(y, [3, 97])), 1e-4)
        want = max(area[ix].sum(), 1e-9); hull = la * lb * .62; s = np.clip((min(want * fill, hull) / hull) ** .5, .25, 1.); lb = max(lb * s * s ** .5, la * .16); la *= s ** .5
        if role == "leaf":   # it points where they point, not where they stand
            d = un(np.sum([un(q[i][1][-1].mean(0) - q[i][1][0].mean(0)) * area[i] for i in ix], 0) + 1e-9); n = un(np.sum([nor[i] * (1 if nor[i][2] > 0 else -1) * area[i] for i in ix], 0) + 1e-9); a = un(d - n * (d @ n)); b = np.cross(n, a); A = min(want * fill, hull) / .55; asp = np.clip(max(min(la / lb, 1.9), .55 * np.median([(q[i][5] or 1) / max(np.linalg.norm(q[i][1][:, 0] - q[i][1][:, -1], axis=1).max(), 1e-6) for i in ix])), 1.3, 8.); lb = (A / asp) ** .5; la = asp * lb
        elif a[2] < -.05 or abs(a[2]) <= .05 and a @ m < 0: a = -a
        n = n if n[2] > 0 else -n
        if role == "leaf": out.append(Part("leaf", [m - a * la * .55, m + b * lb * .5 - a * la * .05 + n * lb * .05, m + a * la * .55, m - b * lb * .5 - a * la * .05 + n * lb * .05], [0, 1, 3, 1, 2, 3], un(np.array([n, n + b * .35, n, n - b * .35])), [0, .5, 1, .5], [L * .8, L, L * 1.1, L]))
        else: out.append(grain(m, a, la, lb, L))
    return out

def grain(m, a, la, lb, L):
    side = un(np.cross(CAM, a)); side = side if np.isfinite(side).all() and np.linalg.norm(side) > .5 else un(np.array([1., -1, 0])); return Part("seed", [m - a * la * .55, m + side * lb * .55, m + a * la * .55, m - side * lb * .55], [0, 1, 3, 1, 2, 3], un(np.array([CAM - a * .4, CAM + side * .7, CAM + a * .8, CAM - side * .7])), [.4, .6, .9, .6], [L * .85, L, L * 1.12, L])

def stem(P, N, C, r, k, least):
    q = P[:, :-1].mean(1); L = lum(C).mean(); rr = np.linalg.norm(P[:, :-1] - q[:, None], axis=2).mean(1)
    if len(q) > 2:   # the points that matter for its shape
        ix = {0, len(q) - 1}
        while len(ix) < k:
            o = sorted(ix); d = np.array([np.linalg.norm(q[i] - np.array([np.interp(i, o, q[o, c]) for c in range(3)])) for i in range(len(q))]); j = int(d.argmax())
            if d[j] < .15 * r + 1e-4: break
            ix.add(j)
        o = sorted(ix); q, rr = q[o], rr[o]
    if q[0, 2] > q[-1, 2]: q, rr = q[::-1], rr[::-1]
    t = np.gradient(q, axis=0); s = un(np.cross(CAM, un(t))); w = np.maximum(rr, least)[:, None]; n = len(q); T = [x for i in range(n - 1) for x in (i, n + i, i + 1, i + 1, n + i, n + i + 1)]
    return Part("stem", np.concatenate([q - s * w, q + s * w]), T, np.concatenate([un(CAM - s * .8), un(CAM + s * .8)]), np.tile(np.linspace(0, .35, n), 2), np.full(2 * n, L), r)

def reduce(q, budget, lod, rng, keep=("leaf", "stem", "seed"), fill=1.6, stems=.3, scale=1., most=999, long=0., ears=0, arch=0):
    """the plant with about `budget` triangles; scale: how large a metre of it is in the game (nothing thinner than a third of a pixel)"""
    least = [.0035, .006, .010][lod] / scale; out = []; L = [p for p in q if p[0] == "leaf" and p[0] in keep]; S = [p for p in q if p[0] == "stem" and "stem" in keep]; G = [p for p in q if p[0] == "seed" and "seed" in keep]
    big = [p for p in G if p[6] > .02 * height(q) + .02]; G = [p for p in G if not any(p is b for b in big)]
    S = [p for p in S if p[5] > long]
    if arch: S = sorted(S, key=lambda p: -p[5])[:1]   # its stalk alone: the thin ones are the tassel's, which the picture's spot becomes
    if ears:   # corn on stalks (wheat): whole ones or none, an ear of so many grains on each that stays
        S = sorted((p for p in S if p[5] > .5 * height(q)), key=lambda p: -p[5]); top = np.array([p[1].reshape(-1, 3)[p[1].reshape(-1, 3)[:, 2].argmax()] for p in S]); E = [np.concatenate([p[1].reshape(-1, 3) for p in G[i:i + ears]]) for i in range(0, len(G), ears)]; k = [13, 7, 2][lod]; pick = rng.permutation(len(E))[:k]; wid = [1., 1.35, 2.3][lod]; G = []
        for i in pick:
            e = E[i]; lo, hi = e[e[:, 2] < np.quantile(e[:, 2], .1)].mean(0), e[e[:, 2] > np.quantile(e[:, 2], .9)].mean(0); a = un(hi - lo); ln = np.ptp(e @ a); w = np.ptp(e @ un(np.cross(CAM, a))) * .8 * wid; j = int(np.hypot(*(top - lo)[:, :2].T).argmin()); p = S[j]; x = stem(p[1], p[2], p[3], p[6] * wid, [4, 3, 2][lod], least); out.append(x); m = (lo + hi) / 2; sd = un(np.cross(CAM, a))
            if lod: out.append(grain(m, a, ln, w, .2))
            else: Q = np.array([[m + a * ln * u + sd * w * v * k_ for u, v in ((-.52, .12), (-.06, .5), (.55, .1))] for k_ in (-1, 1)]).reshape(-1, 3); out.append(Part("seed", Q, [0, 3, 1, 1, 3, 4, 1, 4, 2, 2, 4, 5], un(np.array([CAM + sd * k_ * .7 + a * u for k_ in (-1, 1) for u in (-.4, .1, .8)])), [.2, .5, 1, .2, .5, 1], np.full(6, .2)))   # a strip, as stems are: packfarm.spin turns it with its stalk
        S = []
    if S:   # the longest and thickest first
        S.sort(key=lambda p: -p[5] * (p[6] + .002)); left = budget * (stems if L or G else 1.); al = sum(p[5] * p[6] for p in S)
        for p in S:
            k = int(np.clip(round(2 + 3 * min(1, p[5] / (.35 * height(q)))), 2, [5, 3, 2][lod])); x = stem(p[1], p[2], p[3], p[6], k, least); left -= len(x.T) // 3
            if left < 0: break
            out.append(x)
    rest = budget - sum(len(x.T) // 3 for x in out)
    for p in big[:2]: x = head(p, lod); out.append(x); rest -= len(x.T) // 3
    if G: k = max(1, int(rest * (.35 if L else 1.) / 2)); out += gather(G, "seed", k, rng, 1.2) ; rest -= 2 * min(k, len(G))
    if L:
        fan = np.mean([p[1].shape[1] > 17 for p in L]) > .3; full, fold, flat = (6, 4, 3) if fan else (10, 6, 2); n = len(L)
        L.sort(key=lambda p: -grid_area(p[1])); L = L[:most]; n = len(L)
        blades = np.median([p[5] / max(np.linalg.norm(p[1][:, 0] - p[1][:, -1], axis=1).max(), 1e-6) for p in L]) > 6
        if arch:   # as many as there are triangles for, from the lowest to the topmost, each with its arch
            k = [0, 1, 1][lod]; n = int(np.clip(rest / [7, 5, 5][lod], 4, min(arch, n))); L.sort(key=lambda p: p[1][0, :, 2].mean()); out += [leaf(p[1], p[2], p[3], k, .6) for p in (L[int(round(i))] for i in np.linspace(0, len(L) - 1, n))]
        elif blades and n * 4 > rest: L = L[:max(2, int(rest / 4))]; out += [leaf(p[1], p[2], p[3], 2) for p in L]   # fewer blades, never several made one: that is a broad leaf
        elif n * flat > rest: out += gather(L, "leaf", max(2, int(rest / 2)), rng, fill)
        else:
            a = int(np.clip((rest - n * flat) // (fold - flat), 0, n)); b = int(np.clip((rest - n * fold) // (full - fold), 0, n)) if lod == 0 else 0
            for i, p in enumerate(L): out.append(leaf(p[1], p[2], p[3], 0 if i < b else 1 if i < a else 2))
    for x in out: a = x.P[np.array(x.T).reshape(-1, 3)]; x.area = float(np.linalg.norm(np.cross(a[:, 1] - a[:, 0], a[:, 2] - a[:, 0]), axis=1).sum() / 2)
    return out

def head(p, lod):
    """something round and big (a cabbage's head, a bulb): the half of it the camera sees"""
    P = p[1]; m = P[:, :-1].mean((0, 1)); L = lum(p[3]).mean(); u = un(np.array([1., -1, 0])); v = un(np.cross(CAM, u)); v = v if v[2] > 0 else -v; q = P.reshape(-1, 3) - m; a, b = np.abs(q @ u).max(), np.abs(q @ v).max(); d = min(a, b); k = [8, 6, 5][lod]; w = np.arange(k) * 2 * np.pi / k + .3
    rim = m + np.outer(np.cos(w) * a, u) + np.outer(np.sin(w) * b, v); mid = m + np.outer(np.cos(w + .3) * a * .55, u) + np.outer(np.sin(w + .3) * b * .55, v) + CAM * d * .6; c = m + CAM * d * .8
    if lod: return Part("leaf", [c, *rim], [x for i in range(k) for x in (0, 1 + i, 1 + (i + 1) % k)], un(np.array([CAM, *(rim - m + CAM * d * .3)])), np.zeros(k + 1), np.full(k + 1, L * 1.2))
    T = [x for i in range(k) for j in [(i + 1) % k] for x in (0, 1 + i, 1 + j, 1 + i, 1 + k + i, 1 + k + j, 1 + i, 1 + k + j, 1 + j)]
    return Part("leaf", [c, *mid, *rim], T, un(np.array([CAM, *(mid - m), *(rim - m)])), np.zeros(2 * k + 1), np.r_[1.3, np.full(k, 1.2), np.full(k, .8)] * L)
