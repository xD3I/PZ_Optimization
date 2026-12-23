"""create_sheet.py <dir with pzopt-hair-<n>-false.png / -true.png> <out.png> [x0,y0,x1,y1] [columns] : a hair_creation pair of runs, the game's hair beside the cards"""
import glob, os, sys
from PIL import Image
d, out = sys.argv[1], sys.argv[2]; box = tuple(int(v) for v in sys.argv[3].split(",")) if len(sys.argv) > 3 else (2140, 440, 3000, 1640); cols = int(sys.argv[4]) if len(sys.argv) > 4 else 3
n = len(glob.glob(os.path.join(d, "pzopt-hair-*-true.png"))); I = [Image.open(os.path.join(d, "pzopt-hair-%d-%s.png" % (i + 1, k))).convert("RGB").crop(box) for i in range(n) for k in ("false", "true")]
s = 420 / I[0].width; w, h = 420, round(I[0].height * s); c = Image.new("RGB", (cols * 2 * w, -(-n // cols) * h))
for i, a in enumerate(I): c.paste(a.resize((w, h), Image.LANCZOS), ((i % (2 * cols)) * w, i // (2 * cols) * h))
c.save(out); print(c.size)
