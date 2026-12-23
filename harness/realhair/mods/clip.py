"""clip.py <frames dir> <font.ttf> <look=run=mod name=style name> ... : move.sh films as one lossless clip, 3 tiles a row, a black label strip under each (then harness/anim-encode.py)."""
import os, re, sys
import numpy as np
from PIL import Image, ImageDraw, ImageFont
out, font = sys.argv[1:3]; os.makedirs(out, exist_ok=True)
FPS, T0, LEN = 30, 0.45, 4.4; X, Y, S, V, L, B = 125, 5, 330, 268, 40, 52; f1 = ImageFont.truetype(font, 13); tiles = []
for a in sys.argv[3:]:
    look, run, mod, style = a.split("="); rows = open(run + "/capture/index.txt").read().split("\n"); w, h = (int(x.split("=")[1]) for x in rows[0].split()); ep = np.array([int(x) for x in rows[1:] if x.strip()])
    raw = np.memmap(run + "/capture/frames.rgba", np.uint8, "r"); n = min(len(raw) // (w * h * 4), len(ep)); raw = raw[: n * w * h * 4].reshape(n, h, w, 4); ep = ep[:n]
    t = int(re.search(r"free look=[fm]:%s .*?epoch_ms=(\d+)" % re.escape(look), open(run + "/console.txt", errors="replace").read()).group(1))
    assert ep[-1] >= t + (T0 + LEN) * 1000 - 40, (look, (ep[-1] - t) / 1000)
    tiles.append((raw, ep, t, mod.upper(), style))
R = (len(tiles) + 2) // 3
H = (V + L) * R + 2 * (R - 1); strip = Image.new("RGB", (H, B)); d = ImageDraw.Draw(strip); f2 = ImageFont.truetype(font, 17)
d.text((14, B // 2), "PZ_Optimization", font=f2, fill=(240, 240, 244), anchor="lm"); d.text((H - 14, B // 2), "Hair mods with hair physics", font=f2, fill=(150, 150, 156), anchor="rm"); strip = strip.rotate(-90, expand=True)
for i in range(int(LEN * FPS)):
    o = Image.new("RGB", (B + S * 3 + 4, (V + L) * R + 2 * (R - 1)), (11, 11, 14)); d = ImageDraw.Draw(o)
    for k, (raw, ep, t, mod, style) in enumerate(tiles):
        j = int(np.argmin(np.abs(ep - (t + (T0 + i / FPS) * 1000)))); x, y = B + k % 3 * (S + 2), k // 3 * (V + L + 2)
        o.paste(Image.fromarray(np.array(raw[j][::-1][Y:Y + V, X:X + S, :3])), (x, y)); d.text((x + 12, y + V + 12), mod, font=f1, fill=(240, 240, 244)); d.text((x + S - 12, y + V + 12), style, font=f1, fill=(150, 150, 156), anchor="ra")
    o.paste(strip, (0, 0)); o.save(f"{out}/f{i:05d}.png", compress_level=1)
print(out, o.size, i + 1)
