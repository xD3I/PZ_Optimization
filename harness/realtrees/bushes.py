#!/usr/bin/env python3
"""The game's bush sprites: extract them, measure each and draw a contact sheet.

usage: bushes.py OUTDIR   (writes OUTDIR/png/*.png, OUTDIR/measure.json, OUTDIR/sheet.png)

NatureBush.init: sixteen entries i (some kinds twice), two sizes g; f_bushes_1_<n>: the twigs i % 8 + 8 g, the same under snow + 16, spring leaves + 32, autumn leaves + 48 (these four shared by i and i + 8),
summer leaves 64 + i + 32 g, flowers 80 + i + 32 g. Leaves and flowers are drawn over the twigs.
"""
import json, os, sys
import numpy as np
from PIL import Image
sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "mirrors"))
import packsprite as P

KINDS = ["Spicebush", "Ninebark", "Ninebark", "Blueberry", "Blackberry", "Piedmont azalea", "Piedmont azalea", "Arrowwood viburnum", "Red chokeberry", "Red chokeberry", "Beautyberry",
         "New jersey tea", "New jersey tea", "Wild hydrangea", "Wild hydrangea", "Shrubby St. John's wort"]
LAYERS = ["twigs", "snow", "spring", "summer", "flower", "autumn"]

def number(i, g, layer):
    t = i % 8 + 8 * g
    return {"twigs": t, "snow": t + 16, "spring": t + 32, "autumn": t + 48, "summer": 64 + i + 32 * g, "flower": 80 + i + 32 * g}[layer]

SEASON = {"twigs": 0, "snow": 1, "spring": 2, "summer": 3, "flower": 4, "autumn": 5}   # (grow.mjs and pack.py read them as the trees' seasons)

def measure(img):
    """as sprites.py measures a tree: height, outline in 24 bands, where the leaves begin, the stem's half width, colours; single stray pixels left out"""
    a = np.asarray(img).astype(float); al = a[..., 3] > 100; n = sum(np.roll(np.roll(al, y, 0), x, 1).astype(int) for y in (-1, 0, 1) for x in (-1, 0, 1)); al &= n > 2
    if al.sum() < 8: return None
    rows = al.sum(1); keep = np.zeros(len(rows), bool); y = int(rows.argmax()); y0 = y1 = y
    while y0 > 0 and rows[max(0, y0 - 12):y0].any(): y0 -= 1
    while y1 < len(rows) - 1 and rows[y1 + 1:y1 + 13].any(): y1 += 1
    keep[y0:y1 + 1] = True; al &= keep[:, None]; ys, xs = np.nonzero(al); cx, cy = 64, 231; H = max(1, cy - ys.min()); b24 = []
    for b in range(24):
        w = np.nonzero(al[max(0, int(cy - H * (b + 1) / 24)):max(1, int(cy - H * b / 24))])[1]
        b24.append([int(cx - np.percentile(w, 2)), int(np.percentile(w, 98) - cx)] if len(w) > 4 else [0, 0])
    wide = max(l + r for l, r in b24); low = next((b for b in range(24) if b24[b][0] + b24[b][1] > .33 * wide), 0); t = [int(al[y].sum()) for y in range(max(0, int(cy - H * .12)), int(cy - H * .03) + 1)]; c = a[al][:, :3]
    return dict(size=img.size, top=int(H), left=int(cx - xs.min()), right=int(xs.max() - cx), below=int(ys.max() - cy), cover=int(al.sum()), bands24=b24, crownBottom=int(H * low / 24), trunk=float(np.median(t)) / 2 if t else 2., mean=[round(float(v), 1) for v in c.mean(0)])

def main():
    out = sys.argv[1]; png = os.path.join(out, "png"); os.makedirs(png, exist_ok=True)
    want = {f"f_bushes_1_{n}" for n in range(128)}; got = {}
    packs = os.path.join(P.GAME, "media", "texturepacks")
    for pack in sorted(os.listdir(packs)):
        if not pack.endswith(".pack") or "2x" not in pack: continue
        for e, img in P.pages(os.path.join(packs, pack), want - set(got)):
            img.save(os.path.join(png, e + ".png")); got[e] = img.convert("RGBA")
    M = {}
    for i in range(16):
        for g in range(2):
            for l in LAYERS:
                img = got.get(f"f_bushes_1_{number(i, g, l)}")
                if img is None: continue
                m = measure(img)
                if m: M[f"bush{i}/{g}/{SEASON[l]}"] = m
    json.dump(M, open(os.path.join(out, "measure.json"), "w"))
    W, H = 128, 150; sheet = Image.new("RGB", (W * 12 + 20, H * 16), (96, 112, 84))
    for i in range(16):
        for g in range(2):
            for k, l in enumerate(LAYERS):
                base = got.get(f"f_bushes_1_{number(i, g, 'twigs')}"); f = Image.new("RGBA", (128, 256))
                for m in ([l] if l == "snow" else ["twigs"] if l == "twigs" else ["twigs", "summer", "flower"] if l == "flower" else ["twigs", l]):
                    s = got.get(f"f_bushes_1_{number(i, g, m)}")
                    if s is not None: f.alpha_composite(s.crop((0, 0, 128, 256)))
                f = f.crop((0, 256 - H, 128, 256)); sheet.paste(f, (W * (6 * g + k) + 20 * g, H * i), f)
    sheet.save(os.path.join(out, "sheet.png")); print(len(got), "of 128 sprites", sorted({v["size"] for v in M.values()}))
    for i in range(16): print(f"{i:2} {KINDS[i]:24}", " | ".join(f"{l}: " + " ".join(f"h{m['top']} w{m['left'] + m['right']} from {m['crownBottom']}" for g in range(2) if (m := M.get(f"bush{i}/{g}/{SEASON[l]}"))) for l in ("twigs", "summer", "flower")))
main()
