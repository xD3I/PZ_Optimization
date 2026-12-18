#!/usr/bin/env python3
"""Speed of the car along the hedge scene (harness/hedge-car.sh) from pzopt-drivejitter.out: before, in and after the single row at x=8040 and the block at 8054-8063.
   harness/hedgespeed.py <run dir>..."""
import sys
import numpy as np
for run in sys.argv[1:]:
    a = np.loadtxt(run + "/pzopt-drivejitter.out", comments="#", usecols=(0, 2, 3, 4), ndmin=2, skiprows=1)
    t, x = a[:, 0] / 1e6, a[:, 3]
    g = np.arange(t[0], t[-1], 0.05)
    gx = np.interp(g, t, x)
    v = np.gradient(gx, g) * 3.6
    k = np.ones(3) / 3
    v = np.convolve(v, k, "same")
    print(run.rstrip("/").split("/")[-1], "frames a second %.0f" % (len(t) / (t[-1] - t[0])))
    cols = [8030, 8035, 8037, 8039, 8041, 8043, 8046, 8050, 8052, 8054, 8056, 8058, 8060, 8062, 8064, 8067, 8070, 8080, 8090]
    print("  x    " + " ".join("%5d" % c for c in cols))
    print("  km/h " + " ".join("%5.1f" % v[np.argmax(gx >= c)] if gx.max() >= c else "    -" for c in cols))
    for name, lo, hi in (("single row", 8036, 8044), ("ten rows", 8050, 8068)):
        if gx.max() >= lo:
            i, j = np.argmax(gx >= lo), (np.argmax(gx >= hi) if gx.max() >= hi else len(g) - 1)
            print("  %-10s %.1f km/h in, slowest %.1f, %.1f s from x=%d to %d%s" % (name, v[i], v[i:j + 1].min(), g[j] - g[i], lo, hi, "" if gx.max() >= hi else " (never got through)"))
