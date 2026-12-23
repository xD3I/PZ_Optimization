"""Clean locks from the tool's strands: the traced strands give the hair's direction and length everywhere on the vanilla hair
surface; that field is smoothed, and long continuous centre lines are laid through it with even coverage (streamline placement).
The raw strands cannot be used as cards: long hair is traced in pieces that end at the ear or curl inwards there."""
import numpy as np
from scipy.spatial import cKDTree
from scipy.sparse import csr_matrix


def unit(v):
    return v / np.maximum(np.linalg.norm(v, axis=-1, keepdims=True), 1e-9)


class Field:
    def __init__(self, sh, skull, p, L, gravity=0.0, n=14000, sigma=0.008, rounds=14, seed=11):
        rng = np.random.default_rng(seed)
        a, b, c = (sh.p[sh.t[:, k]] for k in range(3))
        ar = np.linalg.norm(np.cross(b - a, c - a), axis=1); self.area = ar.sum() / 2
        i = rng.choice(len(ar), n, p=ar / ar.sum()); u, v = rng.random((2, n)); f = u + v > 1; u[f], v[f] = 1 - u[f], 1 - v[f]
        w = np.stack([1 - u - v, u, v], 1)
        mix = lambda q: (q[sh.t[i]] * w.reshape(n, 3, *[1] * (q.ndim - 1))).sum(1)
        self.p, self.n, self.w, self.bd = mix(sh.p), unit(mix(sh.n)), mix(sh.w), mix(sh.bd)
        self.tree = cKDTree(self.p)
        tan = unit(np.gradient(p, axis=1)); q = p.reshape(-1, 3); tn = tan.reshape(-1, 3); ln = np.repeat(L, p.shape[1])
        if len(q) > 150000:
            j = rng.permutation(len(q))[:150000]; q, tn, ln = q[j], tn[j], ln[j]
        d, j = cKDTree(q).query(self.p, k=48)
        g = np.exp(-(d / sigma) ** 2) + 1e-6
        t = (tn[j] * g[..., None]).sum(1) / g.sum(1, keepdims=True)
        self.len = (ln[j] * g).sum(1) / g.sum(1)
        t -= (t * self.n).sum(1, keepdims=True) * self.n
        if gravity:
            _, h, _ = skull.above(self.p)
            hang = np.clip((h - 0.006) / 0.012, 0, 1)
            low = np.clip((skull.p[:, 1].max() - 0.035 - self.p[:, 1]) / 0.035, 0, 1)
            down = np.array([0, -1.0, 0]) - self.n * (-self.n[:, 1:2]); t += down * (gravity * np.maximum(hang, low))[:, None]
        d, j = self.tree.query(self.p, k=20)
        same = (self.n[j] * self.n[:, None]).sum(2) > 0.35
        g = np.exp(-(d / 0.006) ** 2) * same; r = np.repeat(np.arange(n), 20)
        A = csr_matrix((g.ravel(), (r, j.ravel())), shape=(n, n))
        for _ in range(rounds):
            t = A @ t / np.asarray(A.sum(1)); t -= (t * self.n).sum(1, keepdims=True) * self.n
            m = np.linalg.norm(t, axis=1, keepdims=True); t = t / np.maximum(m, 1e-9) * np.minimum(m * 1.6, 1.0)  # (weak stays weak: a whorl or a parting)
        self.t, self.conf = unit(t), np.linalg.norm(t, axis=1)
        self.len = A @ self.len / np.asarray(A.sum(1)).ravel()

    def at(self, q, nrm=None, k=8):
        d, i = self.tree.query(q, k=k)
        w = 1 / (d + 5e-4) ** 2
        if nrm is not None:
            w = w * np.clip((self.n[i] * nrm[:, None]).sum(2), 0.02, 1) ** 2
        w /= w.sum(1, keepdims=True)
        n = unit((self.n[i] * w[..., None]).sum(1))
        t = unit((self.t[i] * w[..., None]).sum(1))
        s = ((q[:, None] - self.p[i]) * self.n[i] * w[..., None]).sum((1, 2))
        return d[:, 0], t, n, s, (self.w[i] * w[..., None]).sum(1), (self.len[i] * w).sum(1), (self.conf[i] * w).sum(1)


def trace(F, q, sign, steps, h=0.0028, over=0.005):
    """walks each point along the field on the surface; returns points (n, steps, 3) and how many of them count"""
    n = len(q); out = np.empty((n, steps + 1, 3)); out[:, 0] = q; cnt = np.ones(n, int); alive = np.ones(n, bool); past = np.zeros(n)
    _, d, nr, s, *_ = F.at(q); q = q - nr * s[:, None]; out[:, 0] = q
    for k in range(steps):
        dist, t, nn, s, _, _, conf = F.at(q, nr)
        t = unit(t + 0.6 * d * sign * (1 if k else 0) * 1.0) if k else t
        t = t * 1.0
        step = unit(F.at(q + sign * t * h / 2, nn)[1]) if k == 0 else t
        fwd = sign * step
        if k:
            turn = (fwd * d).sum(1); alive &= turn > 0.1; fwd = unit(0.5 * fwd + 0.5 * d)
        q2 = q + fwd * h
        dist, _, nn, s, *_ = F.at(q2, nn)
        off = dist > 0.0035  # past the open border of the hair: straight on for a little
        q2 = np.where(off[:, None], q2, q2 - nn * s[:, None])
        past = np.where(off, past + h, 0); alive &= past <= over
        d = np.where(alive[:, None], unit(q2 - q), d); nr = np.where(alive[:, None], nn, nr)
        q = np.where(alive[:, None], q2, q); out[:, k + 1] = q; cnt += alive
        if not alive.any():
            out[:, k + 1:] = q[:, None]
            break
    return out, cnt


def lines(F, count, long, k, seed=5, back=1.0, fwd=1.0, minlen=0.012, over=0.005, h=0.0028, spread=1.0, maxlen=0.5, root=False):
    """`count` centre lines with even coverage"""
    rng = np.random.default_rng(seed)
    cand = rng.permutation(len(F.p))[:max(1500, count * 9)]
    q = F.p[cand]; steps = int(min(0.42 if long else 0.07, maxlen) / h)
    ov = over * (0.3 + 1.2 * rng.random(len(cand)))
    b, cb = trace(F, q, -1.0, steps, h, over=0.0015); f, cf = trace(F, q, 1.0, steps, h, over=ov)
    L = F.at(q)[5]
    if not long:  # as long as the tool's strands there, the seed somewhere along it
        r = rng.random(len(cand)); nb = np.minimum(cb, (L * back * r / h).astype(int) + 1); nf = np.minimum(cf, (L * fwd * (1 - r) / h).astype(int) + 2)
    else:
        nb = np.maximum((cb * (0.75 + 0.25 * rng.random(len(cand)))).astype(int), 1); nf = np.maximum((cf * (0.86 + 0.14 * rng.random(len(cand)))).astype(int), 2)
    if root:  # combed up: a lock near the hairline starts at it
        nb = np.where(cb * h < 0.022, cb, nb); nf = np.maximum(nf, int(0.012 / h))
        nf = np.minimum(nf, cf)
    sp = np.sqrt(F.area / count) * 0.5 * spread
    cover = np.zeros(len(F.p)); got = []; target = 1
    while len(got) < count and target < 40:
        for i in range(len(cand)):
            if len(got) >= count:
                break
            if nb[i] < 0 or cover[cand[i]] >= target:
                continue
            ln = np.concatenate([b[i, 1:nb[i]][::-1], f[i, :nf[i]]])
            if (len(ln) - 1) * h < minlen:
                nb[i] = -1
                continue
            got.append(ln); nb[i] = -1
            for s in {x for y in F.tree.query_ball_point(ln[::2], sp) for x in y}:
                cover[s] += 1
        target += 1
    out = np.empty((len(got), k, 3))
    for i, g in enumerate(got):
        g = g.copy(); g[1:-1] = 0.25 * g[:-2] + 0.5 * g[1:-1] + 0.25 * g[2:]
        s = np.linspace(0, len(g) - 1, k)
        for c in range(3):
            out[i, :, c] = np.interp(s, np.arange(len(g)), g[:, c])
    return out, np.array([(len(g) - 1) * h for g in got])
