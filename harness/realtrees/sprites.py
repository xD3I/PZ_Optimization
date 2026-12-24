#!/usr/bin/env python3
"""The game's tree sprites: extract them, measure each (height, crown, trunk, colours) and draw a contact sheet per species.

usage: sprites.py OUTDIR   (writes OUTDIR/png/*.png, OUTDIR/measure.json, OUTDIR/sheet-<species>.png)

A species has 8 growth stages (NatureTrees.init): 0-3 = <sheet>_1_<season * 4 + stage>, 4-5 = JUMBO <season * 2 + stage - 4>, 6 = JUMBOXL <season>, 7 = JUMBOXXL <season>;
seasons: 0 the tree itself (bare, or evergreen), 1 the same under snow, 2 spring, 3 early summer, 4 late summer, 5 autumn (2-5 are drawn over 0).
"""
import json, os, sys
import numpy as np
from PIL import Image
sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "mirrors"))
import packsprite as P

SPECIES = ["americanholly", "canadianhemlock", "virginiapine", "riverbirch", "cockspurhawthorn", "dogwood",
           "carolinasilverbell", "yellowwood", "easternredbud", "redmaple", "americanlinden"]
EVERGREEN = 3
SEASONS = ["base", "snow", "spring", "summer", "late", "autumn"]

def name(sp, stage, season):
    if stage < 4: return f"e_{sp}_1_{season * 4 + stage}"
    if stage < 6: return f"e_{sp}JUMBO_1_{season * 2 + stage - 4}"
    return f"e_{sp}JUMBO{'XL' if stage == 6 else 'XXL'}_1_{season}"

def ground(stage):
    """(column, row) of the middle of the tree's square in the full frame."""
    ox, oy = [(64, 192), (192, 448), (320, 704), (448, 960)][0 if stage < 4 else 1 if stage < 6 else stage - 4]
    return ox, oy + 32

def main():
    out = sys.argv[1]
    png = os.path.join(out, "png"); os.makedirs(png, exist_ok=True)
    want = {name(s, g, k): (s, g, k) for s in SPECIES for g in range(8) for k in range(6)}
    got = {}
    for pack in ("Tiles2x.pack", "JumboTrees2x.pack", "JumboTreesBigs2x.pack"):
        for e, img in P.pages(os.path.join(P.GAME, "media", "texturepacks", pack), set(want)):
            img.save(os.path.join(png, e + ".png")); got[want[e]] = img
    M = {}
    for (s, g, k), img in sorted(got.items()):
        a = np.asarray(img).astype(float); al = a[..., 3] > 100
        if not al.any(): continue
        cx, cy = ground(g); ys, xs = np.nonzero(al)
        rows = al.sum(1); m = dict(size=img.size, top=int(cy - ys.min()), left=int(cx - xs.min()), right=int(xs.max() - cx), below=int(ys.max() - cy), cover=int(al.sum()))
        # the crown's half width by height, sixteen bands bottom to top (what the model has to fill)
        H = max(1, cy - ys.min()); band = []
        for b in range(16):
            y1 = int(cy - H * b / 16); y0 = int(cy - H * (b + 1) / 16); w = np.nonzero(al[max(0, y0):max(1, y1)].any(0))[0]
            band.append([int(cx - w.min()), int(w.max() - cx)] if len(w) else [0, 0])
        m["bands"] = band
        b24 = []
        for b in range(24): # the same in 24 bands, robust: the 2nd / 98th column of the pixels
            y1 = int(cy - H * b / 24); y0 = int(cy - H * (b + 1) / 24); w = np.nonzero(al[max(0, y0):max(1, y1)])[1]
            b24.append([int(cx - np.percentile(w, 2)), int(np.percentile(w, 98) - cx)] if len(w) > 4 else [0, 0])
        m["bands24"] = b24
        wide = max(l + r for l, r in b24)
        low = next((b for b in range(24) if b24[b][0] + b24[b][1] > 0.33 * wide), 0)
        m["crownBottom"] = int(H * low / 24) # px over the ground where the crown starts
        t = [int(al[y].sum()) for y in range(max(0, int(cy - H * 0.12)), int(cy - H * 0.05) + 1)]
        m["trunk"] = float(np.median(t)) / 2 if t else 2.0 # its half width there, px (evergreens that reach the ground: see below)
        c = a[al][:, :3]; m["mean"] = [round(float(v), 1) for v in c.mean(0)]; m["p10"] = [round(float(v), 1) for v in np.percentile(c, 10, 0)]; m["p90"] = [round(float(v), 1) for v in np.percentile(c, 90, 0)]
        M[f"{s}/{g}/{k}"] = m
    for s in SPECIES[:EVERGREEN]: # a crown down to the ground hides the trunk: as thick for its height as at stage 7
        f = M[f"{s}/7/0"]["trunk"] / M[f"{s}/7/0"]["top"]
        for g in range(8):
            for k in range(2):
                if f"{s}/{g}/{k}" in M: M[f"{s}/{g}/{k}"]["trunk"] = min(M[f"{s}/{g}/{k}"]["trunk"], f * M[f"{s}/{g}/{k}"]["top"])
    json.dump(M, open(os.path.join(out, "measure.json"), "w"))
    for s in SPECIES:
        W = [90, 90, 110, 128, 260, 300, 420, 560]; H = 620
        ks = [k for k in range(6) if (s, 3, k) in got or (s, 6, k) in got]
        sheet = Image.new("RGBA", (sum(W), H * len(ks)), (96, 112, 84, 255))
        for r, k in enumerate(ks):
            x = 0
            for g in range(8):
                img = got.get((s, g, k)); base = got.get((s, g, 0))
                if img is not None:
                    f = base.copy() if k > 1 and base is not None and base.size == img.size else Image.new("RGBA", img.size)
                    f.alpha_composite(img); f = f.resize((f.width * 58 // 100, f.height * 58 // 100), Image.LANCZOS)
                    cx, cy = ground(g); sheet.alpha_composite(f.crop((max(0, int(cx * .58 - W[g] / 2)), 0, min(f.width, int(cx * .58 + W[g] / 2)), f.height)), (x, max(0, H * r + H - 30 - int(cy * .58)))) if int(cy * .58) <= H - 30 else sheet.alpha_composite(f.crop((max(0, int(cx * .58 - W[g] / 2)), int(cy * .58) - H + 30, min(f.width, int(cx * .58 + W[g] / 2)), f.height)), (x, H * r))
                x += W[g]
        sheet.convert("RGB").save(os.path.join(out, f"sheet-{s}.png"))
    print(len(got), "of", len(want), "sprites")
    for s in SPECIES:
        print(f"{s:20}", " ".join(f"{M.get(f'{s}/{g}/0', {}).get('top', 0) / 78.4:5.1f}m" for g in range(8)), " width at 7:", M.get(f"{s}/7/0", {}).get("left"), M.get(f"{s}/7/0", {}).get("right"))
main()
