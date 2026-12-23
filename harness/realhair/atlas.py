"""The strand atlas every hair card samples (procedural, no source image): atlas.py <out.png> [preview.png]

1024 x 1024, RGB = a neutral grey (the game tints it with the hair colour), A = coverage. Tiles stand 0..1 in v root to tip:
  columns of width 1/8. Rows are not used: a tile is the full height.
  0-2 straight locks (dense, medium, wispy)   3-4 wavy locks   5-6 curls   7 = split: 7a (left half) short tapered tufts for beards and
  hairlines, 7b (right half) solid (the inner cap; no strands).
Each strand is a tapered stroke with its own grey; strokes gather into sub-locks so that a card still shows locks when it is six
pixels wide on screen. Mips are premultiplied-safe (colour bled under the transparent texels)."""
import sys
import numpy as np
from PIL import Image
from scipy import ndimage as nd

W = H = 1024
COLS = 8
TILES = {"straight": [0, 1, 2], "wavy": [3, 4], "curly": [5, 6], "tuft": 7.0, "solid": 7.5}


def tile(w, h, seed, strands=170, locks=6, wave=0.0, waves=3.0, curl=0.0, curls=6.0, wisp=0.2, tip=0.55, root=0.26, spread=1.0, thick=(0.9, 2.2)):
    """one lock of hair, w x h px, returns (grey, alpha) float arrays; drawn back to front"""
    rng = np.random.default_rng(seed)
    ss = 2
    W2, H2 = w * ss, h * ss
    g = np.zeros((H2, W2)); a = np.zeros((H2, W2)); sh = np.full((H2, W2), 0.0)
    v = (np.arange(H2) + 0.5) / H2
    lc = np.sort(rng.uniform(0.12, 0.88, locks)); lt = rng.uniform(0.2, 0.8, locks) * 0.75 + 0.12  # a lock's place at the root and at the tip
    llen = rng.uniform(1 - tip * 0.55, 1.0, locks); lg = rng.uniform(-0.16, 0.16, locks); lph = rng.uniform(0, 6.28, locks)
    order = np.argsort(rng.random(strands))
    depth = np.linspace(0, 1, strands)
    xs = np.arange(W2)[None, :]
    for k, d in zip(order, depth):
        l = rng.integers(locks)
        fly = rng.random() < 0.08
        r0 = lc[l] + rng.normal(0, 0.10) * spread; r1 = lt[l] + rng.normal(0, 0.035 if not fly else 0.22) * spread
        L = np.clip(llen[l] + rng.normal(0, 0.07) - (0.1 if fly else 0), 0.3, 1.0)
        s = np.clip(v / L, 0, 1)
        clump = s ** 0.8
        x = r0 * (1 - clump) + r1 * clump
        ph = lph[l] + rng.normal(0, 0.35)
        x = x + wave * np.sin(2 * np.pi * waves * v + ph) * (0.25 + 0.75 * s) + curl * np.sin(2 * np.pi * curls * v + ph) * (0.35 + 0.65 * s)
        x = np.clip(x, 0.035, 0.965) * W2
        th = rng.uniform(*thick) * ss * (1 - 0.75 * s ** 1.6) * (0.55 if fly else 1)
        rows = np.flatnonzero((v < L) & (v > root * rng.random() ** 0.7))
        c = 0.62 + lg[l] + rng.normal(0, 0.10) + 0.26 * (d - 0.5)
        if curl:  # a curl is lit on its outer turn
            c = c + 0.13 * np.cos(2 * np.pi * curls * v + ph)
        c = np.broadcast_to(c, (H2,))
        lo, hi = np.floor(x - th - 1).astype(int), np.ceil(x + th + 1).astype(int)
        span = int((hi - lo).max()) + 1
        ii = np.clip(lo[rows][:, None] + np.arange(span)[None], 0, W2 - 1)
        dist = np.abs(ii + 0.5 - x[rows][:, None]) / np.maximum(th[rows][:, None], 0.35)
        cov = np.clip((1 - dist) * 1.6 * np.maximum(th[rows][:, None], 0.35), 0, 1)
        shade = c[rows][:, None] * (1.10 - 0.42 * np.clip(dist, 0, 1) ** 2)
        rr = rows[:, None]
        # a soft shadow beside each strand, then the strand over it
        g[rr, ii] = g[rr, ii] * (1 - cov) + shade * cov
        a[rr, ii] = a[rr, ii] + (1 - a[rr, ii]) * cov
    g = g.reshape(h, ss, w, ss).mean((1, 3)); a = a.reshape(h, ss, w, ss).mean((1, 3))
    return g, a


def bleed(g, a, n=6):
    """colour under the transparent texels, so filtering and mips never pull black in"""
    gp, ap = g.copy(), a.copy()
    out = np.where(a > 0.02, g / np.maximum(a, 0.02), 0); w = (a > 0.02).astype(float)
    acc, wt = out * w, w.copy()
    for s in (1.5, 4, 12, 40):
        b, bw = nd.gaussian_filter(acc, s), nd.gaussian_filter(wt, s)
        m = (w < 0.5) & (bw > 1e-4)
        out[m] = (b / np.maximum(bw, 1e-6))[m]; w[m] = 1.0
    return np.clip(out, 0, 1)


def build():
    cw = W // COLS
    G, A = np.zeros((H, W)), np.zeros((H, W))
    def put(col, t, width=cw):
        x = int(col * cw); G[:, x:x + width], A[:, x:x + width] = t
    put(0, tile(cw, H, 11, strands=300, locks=6, tip=0.35, wave=0.008))
    put(1, tile(cw, H, 12, strands=230, locks=6, tip=0.55, wave=0.012))
    put(2, tile(cw, H, 13, strands=120, locks=5, tip=0.8, wave=0.015, spread=1.2))
    put(3, tile(cw, H, 14, strands=260, locks=5, tip=0.5, wave=0.045, waves=2.4))
    put(4, tile(cw, H, 15, strands=170, locks=5, tip=0.7, wave=0.055, waves=3.1))
    put(5, tile(cw, H, 16, strands=260, locks=4, tip=0.5, curl=0.085, curls=6.5))
    put(6, tile(cw, H, 17, strands=190, locks=4, tip=0.65, curl=0.105, curls=5.0, wave=0.03))
    put(7, tile(cw // 2, H, 18, strands=90, locks=5, root=0.22, tip=1.1, wave=0.02, spread=1.4, thick=(0.8, 1.8)), cw // 2)
    # the cap: dense opaque strands on the left, dissolving into single hairs towards the right edge (the hairline)
    g, a = tile(cw // 2, H, 19, strands=420, locks=9, tip=0.0, root=0.0, wave=0.02, spread=1.0, thick=(1.2, 2.6))
    g = np.where(a > 0.02, g / np.maximum(a, 0.02), 0.45) * a + 0.42 * (1 - a)
    g = 0.68 + (g - g.mean()) * 0.6  # as light as the locks over it: what shows between them must not read as holes
    x = np.linspace(0, 1, cw // 2)[None]; rng = np.random.default_rng(4)
    n = nd.gaussian_filter(rng.random((H, cw // 2)), (1.2, 5), mode="wrap"); n = (n - n.min()) / (n.max() - n.min())
    f = np.clip((x - 0.55) / 0.42, 0, 1)
    G[:, int(7.5 * cw):], A[:, int(7.5 * cw):] = g, np.clip((n - f * 1.05 + 0.12) * 5 + 0.2, 0, 1) * (f < 1) + (f <= 0)
    A[:] = np.clip(A, 0, 1); G[:, int(7.5 * cw):] *= A[:, int(7.5 * cw):]
    return G, A


def main():
    G, A = build()
    C = bleed(G, A)
    C = np.clip(C * 0.98, 0, 1)
    im = np.dstack([C, C, C, A])
    Image.fromarray((im * 255 + 0.5).astype("u1"), "RGBA").save(sys.argv[1], optimize=True)
    print("coverage per tile", [round(float(A[:, i * W // COLS:(i + 1) * W // COLS].mean()), 2) for i in range(COLS)], "grey", round(float((C * A).sum() / A.sum()), 3))
    if len(sys.argv) > 2:
        bg = 0.12
        Image.fromarray(((C * A + bg * (1 - A)) * 255).astype("u1")).save(sys.argv[2])
main() if __name__ == "__main__" else None
