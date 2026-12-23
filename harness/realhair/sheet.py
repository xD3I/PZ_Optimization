"""sheet.py <run dir> <out.png> [x0,y0,x1,y1 crop] [scale] [look filter...] : a hair_rig run's pictures, one row a look: for each facing the game's hair, then the cards"""
import glob, os, re, sys
import numpy as np
from PIL import Image, ImageDraw
run, out = sys.argv[1], sys.argv[2]
crop = [int(v) for v in sys.argv[3].split(",")] if len(sys.argv) > 3 else None
scale = float(sys.argv[4]) if len(sys.argv) > 4 else 1
want = sys.argv[5:]
d = os.path.join(run, "capture"); head = dict(kv.split("=") for kv in open(d + "/index.txt").readline().split()); w, h = int(head["w"]), int(head["h"])
raw = np.memmap(d + "/frames.rgba", np.uint8, "r"); n = raw.size // (w * h * 4); raw = raw[:n * w * h * 4].reshape(n, h, w, 4)
log = [f for f in (os.path.join(run, "console.txt"), os.path.join(run, "console.log")) if os.path.exists(f)][0]
shots = re.findall(r"harness: hair: look=(\S+) face=(\S+) real=(\d)", open(log, errors="replace").read())
print(n, "pictures,", len(shots), "lines")
rows = {}
for i, (look, face, real) in enumerate(shots[:n]):
    if want and not any(q.lower() in look.lower() for q in want): continue
    im = Image.fromarray(np.asarray(raw[i, ::-1, :, :3]))
    if crop: im = im.crop(crop)
    if scale != 1: im = im.resize((round(im.width * scale), round(im.height * scale)), Image.NEAREST if scale >= 2 else Image.LANCZOS)
    rows.setdefault(look, []).append((face, real, im))
cw, ch = next(iter(rows.values()))[0][2].size; m = max(map(len, rows.values()))
s = Image.new("RGB", (cw * m, (ch + 14) * len(rows))); g = ImageDraw.Draw(s)
for r, (look, ims) in enumerate(rows.items()):
    for c, (face, real, im) in enumerate(ims):
        s.paste(im, (c * cw, r * (ch + 14) + 14)); g.text((c * cw + 3, r * (ch + 14) + 1), "%s %s %s" % (look if c == 0 else "", face, "cards" if real == "1" else "game"), fill=(255, 255, 0))
s.save(out); print(out, s.size)
