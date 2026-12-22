#!/usr/bin/env python3
"""A liquid_rig run's devCapture (frames.rgba) cut into one clip a variant: liquid-clips.py <run> <out dir> [seconds of a variant kept] [--sheet: only the picture]
Writes <variant>.mp4 (AV1 10 bit, PQ / BT.2020: harness/CLAUDE.md) and sheet.jpg (a row a variant)."""
import re, subprocess, sys
from pathlib import Path
import numpy as np
from PIL import Image, ImageDraw
SHEET = "--sheet" in sys.argv; sys.argv = [a for a in sys.argv if a != "--sheet"]
run, out = Path(sys.argv[1]), Path(sys.argv[2]); keep = float(sys.argv[3]) if len(sys.argv) > 3 else 0; out.mkdir(parents=True, exist_ok=True)
L = (run / "capture/index.txt").read_text().split("\n"); hd = dict(k.split("=") for k in L[0].split()); w, h = int(hd["w"]), int(hd["h"])
ts = np.array([int(x.split()[0]) for x in L[1:] if x.strip()])
raw = np.memmap(run / "capture/frames.rgba", np.uint8, "r"); n = min(len(ts), raw.size // (w * h * 4)); ts = ts[:n]; raw = raw[: n * w * h * 4].reshape(n, h, w, 4)
V = [(m[1], int(m[2])) for m in re.finditer(r"liquid: variant (\S+) at \S+ epoch_ms=(\d+)", (run / "console.txt").read_text(errors="replace"))]
step = (V[1][1] - V[0][1]) if len(V) > 1 else 9000
if not V: V = [("all", int(ts[0]))]; step = 24000  # not a liquid_rig run (ragdolls): the first 24 s
HDR = "scale=out_color_matrix=bt709:out_range=tv,format=yuv444p10le,setparams=color_primaries=bt709:color_trc=bt709:colorspace=bt709:range=tv,zscale=t=linear:npl=203,format=gbrpf32le,zscale=pin=bt709:tin=linear:p=bt2020:t=smpte2084:m=bt2020nc:r=tv:npl=203,format=yuv420p10le"
def encoder(f, w, h): return subprocess.Popen(["ffmpeg", "-v", "error", "-y", "-f", "rawvideo", "-pix_fmt", "rgb24", "-s", f"{w}x{h}", "-r", "30", "-i", "-", "-vf", HDR, "-c:v", "libsvtav1", "-crf", "24", "-preset", "7",
    "-color_primaries", "bt2020", "-color_trc", "smpte2084", "-colorspace", "bt2020nc", str(f)], stdin=subprocess.PIPE)
picks = []
rows = []
for name, t0 in V:
    i = np.where((ts >= t0) & (ts < t0 + (keep * 1000 or step) - 60))[0]
    if len(i) < 5: print(name, "no frames"); continue
    grid = np.arange(t0, ts[i[-1]], 1000 / 30); pick = i[np.clip(np.searchsorted(ts[i], grid), 0, len(i) - 1)]
    if not SHEET:
     f = out / (name.replace(":", "-") + ".mp4")
     p = encoder(f, w, h); picks.append((name, pick))
     for k in pick: p.stdin.write(raw[k][::-1, :, :3].tobytes())
     p.stdin.close(); p.wait(); fps = len(i) / max((ts[i[-1]] - ts[i[0]]) / 1000, 1e-3); print(f"{f}  {len(pick)} frames, captured {fps:.0f} a second")
    row = Image.new("RGB", (0, 0)); cells = [Image.fromarray(raw[i[min(np.searchsorted(ts[i], t0 + s * 1000), len(i) - 1)]][::-1, :, :3]).resize((480, 480 * h // w)) for s in (0.75, 2.8, 5.25, 5.6, 8.6)]
    row = Image.new("RGB", (480 * len(cells), cells[0].height)); [row.paste(c, (480 * k, 0)) for k, c in enumerate(cells)]
    ImageDraw.Draw(row).text((8, 6), name, fill=(255, 255, 0), font_size=22); rows.append(row)
S = Image.new("RGB", (rows[0].width, sum(r.height for r in rows))); y = 0
for r in rows: S.paste(r, (0, y)); y += r.height
S.save(out / "sheet.jpg", quality=88); print(out / "sheet.jpg", S.size)
if picks:  # all of them at once, each with its name
    n = len(picks); cols = 2 if n <= 4 else 3; W2 = 800; H2 = h * W2 // w & ~1; rowsn = (n + cols - 1) // cols; names = []
    for name, _ in picks:
        im = Image.new("RGB", (W2, 30)); ImageDraw.Draw(im).text((8, 3), name, fill=(255, 235, 60), font_size=22); names.append(np.array(im))
    p = encoder(out / "grid.mp4", W2 * cols, H2 * rowsn)
    for k in range(max(len(q) for _, q in picks)):
        G = np.zeros((H2 * rowsn, W2 * cols, 3), np.uint8)
        for c, (_, q) in enumerate(picks):
            y, x = c // cols * H2, c % cols * W2; G[y:y + H2, x:x + W2] = np.array(Image.fromarray(raw[q[min(k, len(q) - 1)]][::-1, :, :3]).resize((W2, H2))); G[y:y + 30, x:x + W2] = np.maximum(G[y:y + 30, x:x + W2] // 3, names[c])
        p.stdin.write(G.tobytes())
    p.stdin.close(); p.wait(); print(out / "grid.mp4")
