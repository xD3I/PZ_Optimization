"""The light and dark at the size of a lock (1-3 cm), one small map a style: the direction round the head across, the way from the crown down the hair downwards. It is what the game's own hair picture
paints on the vanilla surface (grooves, parting, roots, curls), as a share of its mean, so every strip of a style agrees on the light of a place. Used where a pixel is too big for strands."""
import numpy as np, scipy.ndimage as nd
from PIL import Image
import cards, styles, xfile
W, H, COLS = 128, 64, 8  # a style's map; eight of them side by side, 16 rows
C, R, DOWN = np.array([0.0, 0.875, 0.02]), 0.11, 0.48  # the centre of the head, the way per radian over the skull, the longest way (metres); as in RealHair.java
TX = {"braid": "F_Hair_Braids", "curlylong": "F_HairCurly_Long", "curlyshort": "F_HairCurly_Short", "white": "F_Hair_White"}


def coords(q):
    d = q - C; r = np.hypot(d[..., 0], d[..., 2]); s = np.where(d[..., 1] > 0, np.arctan2(r, np.maximum(d[..., 1], 1e-6)) * R, np.pi / 2 * R - d[..., 1])
    return np.arctan2(d[..., 0], d[..., 2]) / (2 * np.pi) + 0.5, np.clip(s / DOWN, 0, 0.999), r + np.maximum(d[..., 1], 0)


def bake(s, n=400000, blur=0.6):
    k, f, g, kind, name = s
    sh = cards.Shell(styles.S + f + ".x", 3, None, 0.0); im = np.asarray(Image.open(styles.G + "textures/" + TX[kind] + ".png").convert("RGB")).astype(float).mean(-1) / 255
    a, b, c = (sh.p[sh.t[:, i]] for i in range(3)); ar = np.linalg.norm(np.cross(b - a, c - a), axis=1); rng = np.random.default_rng(3)
    i = rng.choice(len(ar), n, p=ar / ar.sum()); u, v = rng.random((2, n)); q = u + v > 1; u[q], v[q] = 1 - u[q], 1 - v[q]; w = np.stack([1 - u - v, u, v], 1)
    p = (sh.p[sh.t[i]] * w[..., None]).sum(1); uv = (sh.uv[sh.t[i]] * w[..., None]).sum(1)
    h, wd = im.shape; g = nd.map_coordinates(im, [(uv[:, 1] % 1) * h - 0.5, (uv[:, 0] % 1) * wd - 0.5], order=1, mode="wrap")
    x, y, r = coords(p); xi = np.minimum((x * W).astype(int), W - 1); yi = (y * H).astype(int); cell = yi * W + xi
    top = np.zeros(W * H); np.maximum.at(top, cell, r); m = r > top[cell] - 0.008  # what is seen from outside: the outer layer
    s0 = np.bincount(cell[m], g[m], W * H).reshape(H, W); s1 = np.bincount(cell[m], minlength=W * H).reshape(H, W).astype(float)
    mode = ("nearest", "wrap"); out = np.zeros((H, W)); have = np.zeros((H, W), bool)
    for sg in (blur, 1.5, 4, 12, 40):
        a0, a1 = nd.gaussian_filter(s0, sg, mode=mode), nd.gaussian_filter(s1, sg, mode=mode); ok = ~have & (a1 > 0.3); out[ok] = (a0 / np.maximum(a1, 1e-9))[ok]; have |= ok
    out[~have] = g.mean()
    out = out / g[m].mean()
    return np.clip(1 + (out - 1) * (1.8 if "curly" in kind else 1), 0, 2)  # (a curl is hardly wider than the map's cells, which take half of it)


def atlas(todo, mp=map):
    A = np.full((COLS * H * 2, COLS * W), 0.5)
    for i, t in enumerate(mp(bake, todo)):
        r, c = divmod(i, COLS); A[r * H:(r + 1) * H, c * W:(c + 1) * W] = t / 2
    return A


def place(uv, i):
    """a model's texture coordinates as the game's buffer has them: the strands are the picture's upper half, the whole parts also carry the style's number"""
    w = np.floor(uv); f = uv - w
    return np.stack([f[:, 0] + w[:, 0] + 16 * (i % COLS), f[:, 1] * 0.5 + w[:, 1] + 4 * (i // COLS)], 1)
