"""scales.py <hair_rig run> x0,y0,x1,y1 <mm a pixel> : how much of the hair's light / dark lies at which size, the game's hair beside the cards (the pixels the hair colour differs in between the two are not needed: the
hair is where both pictures are within the hair's own hue). Contrast = rms of a band / the hair's mean light, across the picture and along the strands (up-down on the back of the head)."""
import os, re, sys
import numpy as np, scipy.ndimage as nd
run, crop, mm = sys.argv[1], [int(v) for v in sys.argv[2].split(",")], float(sys.argv[3])
d = run + "/capture"; h = dict(k.split("=") for k in open(d + "/index.txt").readline().split()); w, H = int(h["w"]), int(h["h"])
r = np.memmap(d + "/frames.rgba", np.uint8, "r"); n = r.size // (w * H * 4); r = r[:n * w * H * 4].reshape(n, H, w, 4)
S = re.findall(r"harness: hair: look=(\S+) face=(\S+) real=(\d)", open(run + "/console.txt", errors="replace").read())[:n]
x0, y0, x1, y1 = crop; P = {}
for i, (l, f, k) in enumerate(S): P.setdefault((l, f), {})[k] = np.asarray(r[i, ::-1, :, :3])[y0:y1, x0:x1].astype(float) / 255
sg = [0.7, 1.4, 2.8, 5.6, 11.2]
print("rms contrast by size (%s mm); * = specks: share of pixels 25 %% of the mean or more off their 3x3 median" % " / ".join("%.0f-%.0f" % (a * mm * 2, b * mm * 2) for a, b in zip([0] + sg[:-1], sg)))
T = {}
for (l, f), p in P.items():
    if f != "NW" or "0" not in p or "1" not in p: continue
    diff = np.abs(p["0"] - p["1"]).max(-1) > 0.02
    lab, m = nd.label(nd.binary_opening(nd.binary_closing(diff, iterations=2), iterations=2)); 
    if not m: continue
    k = 1 + np.argmax(nd.sum(diff, lab, range(1, m + 1))); M = nd.binary_erosion(nd.binary_fill_holes(lab == k), iterations=4)
    row = []
    for q in "01":
        g = p[q] @ [0.299, 0.587, 0.114]; mu = g[M].mean(); e = []; prev = g; W = M.astype(float)
        for s in sg:
            b = nd.gaussian_filter(np.where(M, g, 0), s) / np.maximum(nd.gaussian_filter(W, s), 1e-3); e.append(np.sqrt(((prev - b)[M] ** 2).mean()) / mu); prev = b
        # along / across at the size of a lock
        lo = nd.gaussian_filter(np.where(M, g, mu), 1.2) - nd.gaussian_filter(np.where(M, g, mu), 5); gy, gx = np.gradient(lo)
        dirn = np.sqrt((gx[M] ** 2).mean() / max((gy[M] ** 2).mean(), 1e-12))
        e += [dirn, (np.abs(g - nd.median_filter(g, 3))[M] > 0.25 * mu).mean() * 100]; row.append(e)
    print("%-28s game %s dir %.2f *%.1f%% | cards %s dir %.2f *%.1f%%" % (l[:28], " ".join("%.3f" % v for v in row[0][:5]), *row[0][5:], " ".join("%.3f" % v for v in row[1][:5]), *row[1][5:]))
