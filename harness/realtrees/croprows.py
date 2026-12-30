"""Where the plants of a plot stand: the feet of the separate plants in the pictures of its early stages. feet(png, first) -> [(px, py)], the same for every stage of a crop."""
import numpy as np
from scipy import ndimage as N

def comps(b, gap):
    """the plants of one picture that stand free: foot (px, py), how many pixels"""
    m = b.plant
    if m.sum() < 12: return []
    inner = N.binary_erosion(b.soily, np.ones((3, 1)), iterations=1 + (b.soily.sum(0).max() > 24))
    lab, n = N.label(N.binary_dilation(m, np.ones(gap))); out = []
    for k in range(1, n + 1):
        q = (lab == k) & m; c = q.sum()
        if c < 5: continue
        ys, xs = np.nonzero(q); low = ys >= ys.max() - 2; fx, fy = int(xs[low].mean()), int(ys.max()); g = b.pic[ys, xs, :3].mean(0)
        if not inner[max(0, fy - 3):fy + 2, max(0, fx - 1):fx + 2].any() or g[1] < g[0] * .95: continue   # (a clod at the mound's edge)
        out.append((float(xs[low].mean()) + .5, float(ys.max()) + .5, int(c), int(np.ptp(xs)) + 1))
    return out

def feet(beds, want=None):
    """beds: stage -> Bed. The stage that shows the most plants apart from each other; `want` says how many there are"""
    best = None
    for s, b in beds.items():
        for gap in ((3, 3), (5, 5), (7, 7), (9, 5)):
            c = comps(b, gap)
            if not c: continue
            a = np.median([q[2] for q in c]); c = [q for q in c if q[2] > .3 * a]; wide = max(q[3] for q in c)
            score = -abs(len(c) - want) * 4 if want else (len(c) if len(c) <= 12 else 12 - 2 * (len(c) - 12)); score -= .06 * max(0, wide - 16) + .15 * abs(s - 2) + .02 * gap[0]
            if best is None or score > best[0]: best = (score, s, [(q[0], q[1]) for q in c])
    return best
