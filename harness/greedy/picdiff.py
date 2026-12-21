#!/usr/bin/env python3
"""Picture difference between the per-mode frames torchcasters.py --frames wrote (k<phase>-<mode>.png).

usage: picdiff.py <frames_dir> [--crop x,y,w,h]

For every frame against the nearest texels frame before it: the share of pixels whose largest channel difference is above
8 and above 24 levels of 255, and the mean difference; the texels-against-texels pairs are the control (what the scene
itself changes in that time).
"""
import os
import re
import sys

import numpy as np
from PIL import Image


def load(p, crop):
    im = np.asarray(Image.open(p).convert("RGB"), dtype=np.int16)
    if crop:
        x, y, w, h = crop
        im = im[y:y + h, x:x + w]
    return im


def main():
    d = sys.argv[1]
    crop = tuple(int(v) for v in sys.argv[sys.argv.index("--crop") + 1].split(",")) if "--crop" in sys.argv else None
    fs = sorted(f for f in os.listdir(d) if re.match(r"k\d+-\w+\.png$", f))
    tex = [f for f in fs if f.endswith("-texels.png")]
    for f in fs:
        k = int(f[1:4])
        ref = [t for t in tex if int(t[1:4]) < k]
        if not ref:
            continue
        r = ref[-1]
        a, b = load(os.path.join(d, r), crop), load(os.path.join(d, f), crop)
        diff = np.abs(a - b).max(axis=2)
        print(f"{f:22s} vs {r:20s}: >8 {100 * (diff > 8).mean():5.2f} %  >24 {100 * (diff > 24).mean():5.2f} %  mean {diff.mean():.2f}")


if __name__ == "__main__":
    main()
