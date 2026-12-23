"""world.py out.png <mm a pixel> <lod> <strands.png> key... : the cards as the world shows them (one sample a pixel) beside the game's hair, from the front, the side and behind, and the numbers of the hair's
light and dark: contrast by size, how much more it changes across the combing than along it, and specks (pixels 25 % of the hair's light or more off their 3x3 median, the outline included)."""
import os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import numpy as np, scipy.ndimage as nd
from PIL import Image
import build_all, card_sheet as cs, styles, viewer, xfile
SG = [0.7, 1.4, 2.8, 5.6, 11.2]
YAW = (-45, 60, 180)


def numbers(im, bare):
    a, b = (np.asarray(x).astype(float) / 255 for x in (im, bare)); g = a @ [0.299, 0.587, 0.114]; M = nd.binary_fill_holes(np.abs(a - b).max(-1) > 0.012); I = nd.binary_erosion(M, iterations=2)
    if I.sum() < 30:
        return None
    mu = np.median(g[I]); e, prev, W = [], np.where(I, g, 0), I.astype(float); prev = np.where(I, g, mu)
    for s in SG:
        b2 = nd.gaussian_filter(np.where(I, g, 0), s) / np.maximum(nd.gaussian_filter(W, s), 1e-3); e.append(np.sqrt(((prev - b2)[I] ** 2).mean()) / mu); prev = b2
    lo = nd.gaussian_filter(np.where(I, g, mu), 0.8); gy, gx = np.gradient(lo); I2 = nd.binary_erosion(I, iterations=2); md = nd.median_filter(g, 3)
    # across the combing: on the back of the head the hair hangs, across is left to right
    return e + [np.sqrt((gx[I2] ** 2).mean() / max((gy[I2] ** 2).mean(), 1e-12)), (np.abs(g - md)[nd.binary_dilation(M)] > 0.25 * mu).mean() * 100, mu]


def main():
    out, mm, lod, png = sys.argv[1], float(sys.argv[2]), int(sys.argv[3]), sys.argv[4]
    n = round(300 / mm); z = max(1, round(230 / n)); v = viewer.Viewer(n, n, 1); st = {s[0]: s for s in styles.styles()}; keys = [k for q in sys.argv[5:] for k in st if q == k.split("/")[-1]]
    at = cs.Picture(png, keys); work = os.path.expanduser("~/pzopt-wt/real-hair-tool/groom/"); order = [s[0] for s in cs.TODO]; rows, labels = [], []; tot = {}
    tints = [(0.72, 0.6, 0.38), (0.42, 0.27, 0.15), (0.09, 0.07, 0.06), (0.62, 0.62, 0.62), (0.45, 0.17, 0.08)]
    if os.environ.get("TINT"):  # one hair colour for all, to judge styles against each other
        tints = [tints[int(os.environ["TINT"])]]
    for r, k in enumerate(keys):
        _, f, g, kind, name = st[k]; b = xfile.read(styles.S + ("FemaleBody.x" if g == "f" else "MaleBody.x")); sk = Image.open(styles.G + "textures/Body/" + ("FemaleBody01.png" if g == "f" else "MaleBody01.png"))
        vm = xfile.read(styles.S + f + ".x"); vt = Image.open(styles.G + "textures/" + cs.TX[kind] + ".png"); it = build_all.cached(st[k], work, lod); it["slot"] = order.index(k); row = []
        for yaw in YAW:
            bare = cs.render(v, None, b, sk, None, dict(vm, tris=vm["tris"][:1] * 0), vt, (1, 1, 1), yaw, 30)
            for q, i in (("game", None), ("cards", it)):
                im = cs.render(v, None, b, sk, i, vm, vt, tints[r % len(tints)], yaw, 30, at=at); row.append(im.resize((n * z, n * z), Image.NEAREST)); e = numbers(im, bare)
                if e:
                    tot.setdefault((k, q), []).append(e)
        rows.append(row); labels.append(k)
    print("%.1f mm a pixel, lod %d: contrast at 0-%.0f / -%.0f / -%.0f / -%.0f / -%.0f mm, across : along (behind), specks %%, light" % (mm, lod, *[s * 2 * mm for s in SG]))
    al = {}
    for k in keys:
        p = {q: np.array(tot[(k, q)]) for q in ("game", "cards") if (k, q) in tot}; t = {q: np.r_[x[:, :5].mean(0), x[-1, 5], x[:, 6].mean(), x[:, 7].mean()] for q, x in p.items()}
        for q in t: al.setdefault(q, []).append(t[q])
        print("%-26s" % k.split("/")[-1], " | ".join("%s %s  %.2f  *%.1f  %.3f" % (q, " ".join("%.3f" % x for x in t[q][:5]), *t[q][5:]) for q in t))
    print("%-26s" % "MEAN", " | ".join("%s %s  %.2f  *%.1f  %.3f" % (q, " ".join("%.3f" % x for x in np.mean(al[q], 0)[:5]), *np.mean(al[q], 0)[5:]) for q in al))
    viewer.sheet(rows, out, labels)


if __name__ == "__main__":
    main()
