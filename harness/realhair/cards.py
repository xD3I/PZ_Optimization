"""mesh-2-hair groom -> game-ready hair cards: an opaque inner cap, inner cards, outer cards (that order, so that the soft
strand edges blend over the hair below them), skin weights from the vanilla model, UVs into atlas.py's shared strand atlas.

UV integer parts carry per-card constants for the shader (the atlas repeats, so any other shader still samples right):
  floor(u) = 0..15 the card's own brightness, floor(v) = 0..7 how deep the card lies (0 = the outside)."""
import os, sys
import numpy as np
from scipy.sparse import coo_matrix
from scipy.sparse.csgraph import connected_components
from scipy.spatial import cKDTree
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import atlas, flow, groomio, prep, xfile

CW = 1.0 / atlas.COLS


def unit(v):
    return v / np.maximum(np.linalg.norm(v, axis=-1, keepdims=True), 1e-9)


def resample(p, k):
    """polylines (n, m, 3) -> k points at equal arc length"""
    d = np.linalg.norm(np.diff(p, axis=1), axis=2); s = np.concatenate([np.zeros((len(p), 1)), np.cumsum(d, 1)], 1)
    out = np.empty((len(p), k, p.shape[2])); q = np.linspace(0, 1, k)
    for i in range(len(p)):
        for c in range(p.shape[2]):
            out[i, :, c] = np.interp(q * s[i, -1], s[i], p[i, :, c])
    return out, s[:, -1]


class Shell:
    """the vanilla hair surface, tessellated: positions, normals, skin weights, distance to its open border"""

    def __init__(self, model, lv=4, skull=None, curve=1.0):
        m = self.m = xfile.read(model)
        w = prep.weld(m["positions"]); n = prep.smooth_normals(m["positions"], m["normals"], w)
        self.p, self.n, (self.uv, self.w), self.t = prep.pn_tess(m["positions"], n, [m["uvs"], m["weights"]], m["tris"], lv, curve=curve)
        if skull:
            self.trim(skull)
        self.tree = cKDTree(self.p)
        ww = prep.weld(self.p, 1e-4)
        e = np.sort(np.concatenate([ww[self.t[:, [0, 1]]], ww[self.t[:, [1, 2]]], ww[self.t[:, [2, 0]]]]), 1)
        u, c = np.unique(e, axis=0, return_counts=True)
        # an open edge is a seam between two pieces of the model (not the hairline) when hair goes on past it
        inv = np.unique(np.stack([ww[self.t[:, [0, 1]]], ww[self.t[:, [1, 2]]], ww[self.t[:, [2, 0]]]], 1).reshape(-1, 2), axis=0)
        first = np.zeros(ww.max() + 1, int); first[ww] = np.arange(len(ww)); P = self.p[first]
        cen = {}
        for tri in ww[self.t]:
            for a, b in ((0, 1), (1, 2), (2, 0)):
                cen[(min(tri[a], tri[b]), max(tri[a], tri[b]))] = tri
        be = u[c == 1]; keep = []
        for a, b in be:
            if a == b:
                continue
            tri = cen[(a, b)]; o = P[[x for x in tri if x not in (a, b)][0]] if len({*tri} - {a, b}) else P[a]
            m = (P[a] + P[b]) / 2; e = unit(P[b] - P[a]); d = m - o; d = unit(d - (d @ e) * e)
            if self.tree.query(m + d * 0.007)[0] > 0.0055:
                keep += [a, b]
        self.border = np.isin(ww, np.unique(keep))
        self.bd = cKDTree(self.p[self.border]).query(self.p)[0] if self.border.any() else np.full(len(self.p), 9.0)

    def trim(self, skull, deep=0.0002):
        """the rim the model tucks into the head or the neck (nobody sees it) taken off, so that the border is the visible hairline"""
        ww = prep.weld(self.p, 1e-4); t = ww[self.t]
        e = np.sort(np.concatenate([t[:, [0, 1]], t[:, [1, 2]], t[:, [2, 0]]]), 1)
        u, c = np.unique(e, axis=0, return_counts=True); rim = np.zeros(ww.max() + 1, bool); rim[u[c == 1].ravel()] = True
        hid = np.zeros(ww.max() + 1, bool); hid[ww] = skull.inside(self.p, deep)
        ht = hid[t].all(1); gone = np.zeros(len(t), bool)
        while True:  # from the open edges inwards
            g = ht & ~gone & rim[t].any(1)
            if not g.any():
                break
            gone |= g; rim[t[g].ravel()] = True
        area = np.linalg.norm(np.cross(self.p[self.t[:, 1]] - self.p[self.t[:, 0]], self.p[self.t[:, 2]] - self.p[self.t[:, 0]]), axis=1)
        # a closed model (a bun) has no open edge: its large hidden patches go too
        h2 = ht & ~gone; g = coo_matrix((np.ones(2 * h2.sum()), (np.r_[t[h2][:, 0], t[h2][:, 1]], np.r_[t[h2][:, 1], t[h2][:, 2]])), shape=(len(hid), len(hid)))
        _, lab = connected_components(g, directed=False)
        for c in np.unique(lab[t[h2][:, 0]]):
            m = (lab[t[:, 0]] == c) & h2
            if area[m].sum() > 0.01 * area.sum():
                gone |= m
        # and what is left of them: a coarse triangle that starts at the rim and lies in the head
        gone |= skull.inside(self.p[self.t].mean(1), 0.0006) & hid[t].any(1)
        if gone.mean() > 0.8:
            return
        # crumbs the skin's dents leave of it: small loose pieces that lie on the skin
        g = coo_matrix((np.ones(2 * (~gone).sum()), (np.r_[t[~gone][:, 0], t[~gone][:, 1]], np.r_[t[~gone][:, 1], t[~gone][:, 2]])), shape=(len(hid), len(hid)))
        _, lab = connected_components(g, directed=False); high = np.zeros(len(hid)); high[ww] = skull.above(self.p)[1]
        area[gone] = 0
        for c in np.unique(lab[t[~gone][:, 0]]):
            m = (lab[t[:, 0]] == c) & ~gone
            if area[m].sum() < 0.05 * area.sum() and np.median(high[t[m]]) < 0.003:
                gone |= m
        k = self.t[~gone]; used = np.unique(k); mp = np.full(len(self.p), -1); mp[used] = np.arange(len(used))
        self.p, self.n, self.uv, self.w, self.t = self.p[used], self.n[used], self.uv[used], self.w[used], mp[k]

    def near(self, q, k=4):
        d, i = self.tree.query(q, k=k)
        w = 1 / (d + 1e-4) ** 2; w /= w.sum(-1, keepdims=True)
        n = unit((self.n[i] * w[..., None]).sum(-2)); wt = (self.w[i] * w[..., None]).sum(-2)
        s = ((q[..., None, :] - self.p[i]) * self.n[i]).sum(-1)
        return d[..., 0], n, wt, (s * w).sum(-1)


def emit(cards, tiles, level, rng, camber, bright=(4, 12)):
    """two vertices a cross-section; returns arrays"""
    V, N, U, W, T = [], [], [], [], []; base = 0
    for mid, nn, side, hw, wt, sn, ml in cards:
        s = len(mid); v = np.linspace(0.004, 0.996, s)
        t = tiles[rng.integers(len(tiles))]
        cw = CW / 2 if t in (7.0, 7.5) else CW
        a, b = t * CW + 0.03 * cw, t * CW + 0.97 * cw
        if rng.random() < 0.5:
            a, b = b, a
        br = rng.integers(*bright)
        n0 = unit(0.12 * nn + 0.88 * sn)
        for k, (sg, uu) in enumerate(((-1, a), (1, b))):
            V.append(mid + side * (sg * hw)[:, None]); N.append(unit(n0 + side * sg * camber)); U.append(np.stack([np.full(s, uu + br), v + level], 1)); W.append(wt)
        i = np.arange(s - 1)
        L0, L1, R0, R1 = base + i, base + i + 1, base + s + i, base + s + i + 1
        T.append(np.concatenate([np.stack([L0, R0, L1], 1), np.stack([L1, R0, R1], 1)]))
        base += 2 * s
    if not V:
        return None
    return np.concatenate(V), np.concatenate(N), np.concatenate(U), np.concatenate(W), np.concatenate(T)


class Skull:
    """the vanilla body's skin as the game draws it (flat triangles, finely sampled): how far a point lies above it"""

    def __init__(self, gender):
        b, t = prep.bust(gender)
        n = prep.smooth_normals(b["positions"], b["normals"], prep.weld(b["positions"]))
        self.p, self.n, _, _ = prep.pn_tess(b["positions"], n, [b["uvs"]], t, 6, curve=0.0)
        self.tree = cKDTree(self.p)

    def above(self, q):
        d, i = self.tree.query(q, k=3)
        w = 1 / (d + 1e-4) ** 2; w /= w.sum(-1, keepdims=True)
        n = unit((self.n[i] * w[..., None]).sum(-2))
        return d[..., 0], ((q[..., None, :] - self.p[i]) * self.n[i] * w[..., None]).sum((-1, -2)), n

    def inside(self, q, deep=0.004, reach=0.05):
        d, h, _ = self.above(q)
        return (d < reach) & (h < -deep)

    def lift(self, q, least, reach=0.03):
        """points under the skin (or closer than `least`) moved out of it"""
        for _ in range(3):
            d, h, n = self.above(q)
            m = (d < reach) & (h < least)
            q = q + n * np.where(m, least - h, 0)[..., None]
        return q


def cap(model, skull, inset, under=None, lv=2, tiptrim=None, clear=0.0016, fade=(0.001, 0.008), depth=2, curve=1.0, hanging=False, sink=0.009):
    """the vanilla surface pulled in under the cards, dissolving at its open border"""
    s = Shell(model, lv, skull, curve)
    keep = np.ones(len(s.t), bool)
    if tiptrim:
        keep &= s.p[s.t][:, :, 1].min(1) > s.p[:, 1].min() + tiptrim
    if hanging:
        keep &= ~((s.bd < 0.006) & (skull.above(s.p)[1] > 0.005))[s.t].all(1)  # hanging hair ends in strands alone
    t = s.t[keep]
    if not len(t):
        return None
    inset = np.full(len(s.p), inset)
    if under is not None:  # below the lowest lock over it: where the cap came through it showed as a flat dark patch
        d, i = s.tree.query(under); h = ((under - s.p[i]) * s.n[i]).sum(1); low = np.zeros(len(s.p)); ok = d < 0.012
        np.minimum.at(low, i[ok], h[ok])
        for v, n in enumerate(s.tree.query_ball_point(s.p, 0.009)):
            inset[v] = max(inset[v], min(-low[n].min() + 0.0008, sink))
    q = skull.lift(s.p - s.n * inset[:, None], clear); wd = prep.weld(s.p, 1e-4)
    for _ in range(4):  # its flat triangles must not cut into the head either
        up = np.zeros(wd.max() + 1); dr = np.zeros((wd.max() + 1, 3))
        for w in ((1, 1, 1), (1, 1, 0), (0, 1, 1), (1, 0, 1)):
            m = (q[t] * np.array(w, float)[None, :, None]).sum(1) / sum(w); d, h, n = skull.above(m); need = np.where(d < 0.03, np.clip(0.0006 - h, 0, 0.006), 0)
            for k in range(3):
                if w[k]:
                    np.maximum.at(up, wd[t[:, k]], need); np.add.at(dr, wd[t[:, k]], n * need[:, None])
        q = q + (unit(dr) * up[:, None])[wd]
    # strands down from the crown: v = the way down, u = round the head, mirrored so that it never jumps
    c = np.array([0, s.p[:, 1].max() - 0.075, 0.035]); d = s.p - c; r = np.hypot(d[:, 0], d[:, 2])
    v = np.clip(np.arctan2(r, np.maximum(d[:, 1], -9)) / np.pi + np.maximum(-d[:, 1] - 0.05, 0) * 2, 0, 1) * 0.5 + 0.45
    az = np.arctan2(d[:, 0], -d[:, 2]) / np.pi * 5; tri = np.abs((az % 2) - 1)
    f = np.clip((s.bd - fade[0]) / (fade[1] - fade[0]), 0, 1); f = 1 - f * f * (3 - 2 * f)
    u = (0.04 + 0.44 * tri) * (1 - f) + 0.99 * f
    used = np.unique(t); mp = np.full(len(s.p), -1); mp[used] = np.arange(len(used))
    uv = np.stack([(7.5 + 0.5 * u) * CW + 7, v + depth], 1)
    return q[used], s.n[used], uv[used], s.w[used], mp[t]


def join(parts):
    parts = [x for x in parts if x is not None]
    out = [np.concatenate([x[k] for x in parts]) for k in range(4)]
    b = np.cumsum([0] + [len(x[0]) for x in parts[:-1]])
    out.append(np.concatenate([x[4] + o for x, o in zip(parts, b)]))
    return out


def clamp_shell(V, sh, limit):
    """keeps vertices from standing more than `limit` outside the vanilla surface (what hats were modelled round)"""
    d, i = sh.tree.query(V)
    s = ((V - sh.p[i]) * sh.n[i]).sum(1)
    m = (s > limit) & (d < 0.02)
    V = V.copy(); V[m] -= sh.n[i[m]] * (s[m] - limit)[:, None]
    return V


def unchord(V, sh, segs):
    """a straight piece of a lock cuts through the round head: its ends raised until its middle is as far out as they are; V = emit()'s vertices, segs + 1 a side"""
    k = segs + 1; c = V.reshape(-1, 2, k, 3).copy()
    for _ in range(2):
        m = c.mean(1); mid = (m[:, 1:] + m[:, :-1]) / 2
        s = sh.near(m.reshape(-1, 3))[3].reshape(m.shape[:2]); _, n, _, sm = sh.near(mid.reshape(-1, 3)); n = n.reshape(mid.shape)
        need = np.clip((s[:, 1:] + s[:, :-1]) / 2 - sm.reshape(mid.shape[:2]), 0, 0.006) * 0.6
        up = np.zeros_like(m); up[:, 1:] += n * need[..., None] / 2; up[:, :-1] += n * need[..., None] / 2; up[:, 0] *= 2; up[:, -1] *= 2
        c += up[:, None]
    return c.reshape(-1, 3)


def on(V, T):
    """points all over the triangles"""
    a, b, c = V[T[:, 0]], V[T[:, 1]], V[T[:, 2]]; w = np.array([[1, 1, 1], [4, 1, 1], [1, 4, 1], [1, 1, 4], [1, 1, 0], [0, 1, 1], [1, 0, 1]], float); w /= w.sum(1, keepdims=True)
    return np.concatenate([a * x + b * y + c * z for x, y, z in w])


def ribbons(F, q, L, width, rng, lift=(-0.0012, 0.0012), curl=0.0, taper=0.55, tilt=0.25):
    """centre lines -> emit()'s card tuples: lifted towards the tip, turned a little about their own axis"""
    out = []
    n, k = q.shape[:2]
    _, _, nr, _, wt, _, _ = F.at(q.reshape(-1, 3)); nr = nr.reshape(n, k, 3); wt = wt.reshape(n, k, -1)
    v = np.linspace(0, 1, k)
    for i in range(n):
        tan = unit(np.gradient(q[i], axis=0)); nn = unit(nr[i] - (nr[i] * tan).sum(1, keepdims=True) * tan)
        nn[1:-1] = unit(nn[:-2] + nn[1:-1] * 2 + nn[2:]); side = unit(np.cross(tan, nn))
        a = tilt * rng.normal(); s2 = side * np.cos(a) + nn * np.sin(a); n2 = unit(np.cross(s2, tan))
        w = width * (0.75 + 0.5 * rng.random()) * (0.55 + 0.45 * np.minimum(v * 5, 1)) * (1 - (1 - taper) * np.clip((v - 0.6) / 0.4, 0, 1))
        w = np.minimum(w, L[i] * 0.22)
        c = q[i] + nn * (lift[0] + (lift[1] - lift[0]) * v ** 1.3 + 0.0009 * rng.random())[:, None]
        if curl:
            ph = rng.random() * 6.28; ph = ph + np.arange(k) * 2.2; amp = curl * np.minimum(v * 3, 1)
            c = c + s2 * (amp * np.sin(ph))[:, None] + nn * (amp * 0.6 * np.cos(ph))[:, None]
        out.append((c, n2, s2, w, wt[i], nr[i], L[i]))
    return out


def build(model, gender, groom, long=False, cards=170, under=50, segs=5, width=0.0062, tiles=None, inset=0.0012, camber=0.12, tiptrim=0.02, seed=5, caplv=2, k=13, outerd=0.007,
          limit=0.0032, capdepth=2, clear=0.0022, bright=(3, 13), gravity=0.0, curl=0.0, fwd=1.3, over=0.006, taper=0.55, lift=(-0.0012, 0.0014), tilt=0.22, up=False, fade=(0.001, 0.008), capclear=0.0014, curve=1.0, lips=False, sink=0.009, back=1.0, minlen=0.012):
    skull = Skull(gender); sh = Shell(model, skull=skull, curve=curve)
    g = groomio.load(groom)
    p, L = resample(g["p"][g["active"]], k)
    ok = L > 0.006
    p, L = p[ok], L[ok]
    d = sh.near(p[:, k // 2])[3]  # signed: < 0 inside the vanilla surface
    out = d > -outerd
    F = flow.Field(sh, skull, p[out] if out.sum() > 500 else p, L[out] if out.sum() > 500 else L, gravity, rounds=36 if long else 14)
    if up:  # combed from the hairline up to the knot: the tool traced it from the crown down
        F.t = -F.t
    rng = np.random.default_rng(seed)
    tiles = tiles or atlas.TILES["straight"]
    parts = []
    if under:
        q, ln = flow.lines(F, under, long, segs + 1, seed + 1, fwd=fwd, over=over, root=up)
        parts.append(emit(ribbons(F, q, ln, width * 1.5, rng, (-0.0025, -0.0008), curl, taper, tilt * 0.5), tiles, 1, rng, camber, bright))
    q, ln = flow.lines(F, cards, long, segs + 1, seed, back=back, fwd=fwd, minlen=minlen, over=over, root=up)
    c = ribbons(F, q, ln, width, rng, lift, curl, taper, tilt)
    c = [x for x in c if not (skull.inside(x[0]).mean() > 0.4)]  # what the game's model hides inside the head or the neck stays hidden
    if lips:  # nothing across the slit the model leaves for the mouth: a lock ends where the surface does
        lo = sh.p[:, 1].min() + 0.02
        c = [x for x in c if not ((sh.tree.query(x[0])[0] > 0.0028) & (np.abs(x[0][:, 0]) < 0.03) & (x[0][:, 1] > lo)).any()]
    c.sort(key=lambda q: q[0][0, 1])
    parts.append(emit(c, tiles, 0, rng, camber, bright))
    parts = [x for x in parts if x is not None]
    for i, x in enumerate(parts):
        parts[i] = (skull.lift(clamp_shell(unchord(x[0], sh, segs), sh, limit), clear), *x[1:])
    c0 = cap(model, skull, inset, np.concatenate([on(x[0], x[4]) for x in parts]), caplv, tiptrim, capclear, depth=capdepth, fade=fade, curve=curve, hanging=long, sink=sink) if caplv else None
    V, N, U, W, T = join([c0] + parts)
    return dict(p=V, n=N, uv=U, w=W, t=T, bones=sh.m["bones"], offsets=sh.m["offsets"], src=sh.m)
