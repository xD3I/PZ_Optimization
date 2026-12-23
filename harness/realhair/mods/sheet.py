"""sheet.py <run> <out.jpg> [pictures a look] [first second of a look] [crop x,y,w,h]: a move.sh run's capture as a sheet, a row a look."""
import os, re, sys, numpy as np
from PIL import Image, ImageDraw
run, out = sys.argv[1:3]; n = int(sys.argv[3]) if len(sys.argv) > 3 else 8; first = float(sys.argv[4]) if len(sys.argv) > 4 else 0.6
idx = [l.split() for l in open(os.path.join(run, "capture/index.txt")) if l.strip()]
raw = os.path.join(run, "capture/frames.rgba")
W, H = (int(x.split("=")[1]) for x in idx[0]); ep = [int(l[0]) for l in idx[1:]]; keep = range(len(ep)); rows = []
con = open(os.path.join(run, "console.txt"), errors="replace").read()
looks = [(a, int(t)) for a, t in re.findall(r"free look=(\S+) .*?epoch_ms=(\d+)", con)]
c = [int(x) for x in sys.argv[5].split(",")] if len(sys.argv) > 5 else [0, 0, W, H]; S = 320
f = np.memmap(raw, np.uint8, "r"); f = f[:len(f) // (W * H * 4) * W * H * 4].reshape(-1, H, W, 4); keep = range(min(len(ep), len(f)))
for k, (a, t) in enumerate(looks):
    end = looks[k + 1][1] if k + 1 < len(looks) else t + (looks[1][1] - looks[0][1] if len(looks) > 1 else 5000)
    im = Image.new("RGB", (S * n, S))
    for i in range(n):
        at = t + first * 1000 + (end - t - first * 1000 - 100) * i / n; j = min(keep, key=lambda q: abs(ep[q] - at))
        p = Image.fromarray(np.array(f[j][::-1, :, :3])); p = p.crop((c[0], c[1], c[0] + c[2], c[1] + c[3])).resize((S, S), Image.LANCZOS); im.paste(p, (i * S, 0))
    ImageDraw.Draw(im).text((6, 4), a, fill=(255, 255, 0)); rows.append(im)
o = Image.new("RGB", (S * n, S * len(rows))); [o.paste(r, (0, S * i)) for i, r in enumerate(rows)]; o.save(out, quality=90); print(o.size)
