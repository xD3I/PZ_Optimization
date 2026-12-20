#!/usr/bin/env python3
"""The sound_fix rig without a recording (the Mac): levels from pzopt-mix.out (--prop devSoundMeter=true) round the rig's console lines. fixmix.py <run dir>..."""
import os, re, sys
import numpy as np
db = lambda x: 20 * np.log10(max(float(x), 1e-6))
for R in sys.argv[1:]:
    a = np.array([[float(x) for x in l.split(",")] for l in open(R + "/pzopt-mix.out") if l[0].isdigit() and l.count(",") == 13]); e = a[:, 0] / 1000
    def rms(t, s): k = (e >= t) & (e < t + s); return np.sqrt((a[k, 4:6] ** 2).mean(0)) if k.any() else np.zeros(2)
    L = [(m[1], int(m[2]) / 1000) for m in re.finditer(r"sound fix: (.*?) epoch_ms=(\d+)", open(R + "/console.txt", errors="replace").read())]
    print("==", os.path.basename(R), len(L), "lines"); last = -9
    for n, t in L:
        if n.startswith("radio d"):
            if t - last >= 1: last = t; r = rms(t, 1); print(f"  {t - L[0][1]:6.2f} {n:44} L {db(r[0]):6.1f} R {db(r[1]):6.1f}")
        elif n.startswith("door") and " at " not in n:
            b = rms(t - .4, .3); pk = max((rms(t + k * .05, .1) for k in range(28)), key=lambda r: r.sum()); print(f"  {t - L[0][1]:6.2f} {n:44} L {db(pk[0]):6.1f} R {db(pk[1]):6.1f}  before L {db(b[0]):6.1f} R {db(b[1]):6.1f}")
        else: print(f"  {t - L[0][1]:6.2f} {n}")
        if n == "panic":
            for s in range(0, 10, 2): r = rms(t + s, 2); print(f"         panic +{s}..{s + 2} s: L {db(r[0]):6.1f} R {db(r[1]):6.1f}")
