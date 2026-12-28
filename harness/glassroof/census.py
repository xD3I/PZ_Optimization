#!/usr/bin/env python3
"""Roof tiles with see-through parts: how much of each roof sprite is half see-through, with its alpha there; writes the pictures to OUT.
usage: census.py OUT"""
import os, sys
H = os.path.dirname(os.path.abspath(__file__))
sys.path[:0] = [os.path.join(H, "..", d) for d in ("mirrors", "roofs")]
import numpy as np
from covered import PROPS, roofish
import packsprite
out = sys.argv[1]; os.makedirs(out, exist_ok=True)
names = {n for n in PROPS if roofish(n)} | {n for n in PROPS if "BlockRain" in PROPS[n]}
seen = set()
for p in ("Tiles2x.pack", "Tiles2x.floor.pack", "Overlays2x.pack"):
    for n, im in packsprite.pages(os.path.join(packsprite.GAME, "media/texturepacks", p), names):
        if n in seen: continue
        seen.add(n); a = np.asarray(im)[..., 3]
        mid = (a > 8) & (a < 225)
        core = mid[1:-1, 1:-1] & mid[2:, 1:-1] & mid[:-2, 1:-1] & mid[1:-1, 2:] & mid[1:-1, :-2]
        if core.sum() > 60:
            v = a[1:-1, 1:-1][core]
            print(f"{n:42s} core {core.sum():5d} alpha {np.percentile(v,10):.0f}-{np.percentile(v,50):.0f}-{np.percentile(v,90):.0f} opaque {int((a>=225).sum()):6d} frame {im.size} props {sorted(PROPS[n])}")
            im.save(os.path.join(out, n + ".png"))
print(len(seen), "of", len(names))
