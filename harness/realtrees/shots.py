"""shots.py RUN OUT.png [index ...]: pictures of a run's devCapture (one below the other; default: first, middle, last)"""
import sys, re, numpy as np
from pathlib import Path
from PIL import Image
r = Path(sys.argv[1]) / "capture"; idx = (r / "index.txt").read_text().splitlines(); m = re.search(r"w=(\d+) h=(\d+)", " ".join(idx[:3])); w, h = int(m[1]), int(m[2])
n = (r / "frames.rgba").stat().st_size // (w * h * 4); f = np.memmap(r / "frames.rgba", np.uint8, "r", shape=(n, h, w, 4)); pick = [int(a) for a in sys.argv[3:]] or [0, n // 2, n - 1]; print(w, h, n, pick)
o = Image.new("RGB", (w, h * len(pick)))
for i, k in enumerate(pick): o.paste(Image.fromarray(np.asarray(f[k][::-1, :, :3])), (0, i * h))
o.save(sys.argv[2])
