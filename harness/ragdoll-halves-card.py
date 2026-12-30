#!/usr/bin/env python3
"""The release clip of ragdollHalves / ragdollMomentum: moments of one limb_rig run filmed from inside the game (--prop devCapture=...,60,100,crop=...), docs/media-style.md's strip and captions.
    harness/ragdoll-halves-card.py <run> <out.avif> <round>:<from s>:<to s>:<caption> ...      [--still <png>]  (seconds from that round's kill in the console)
60 fps animated AVIF, under 10 MB (Discord)."""
import re, subprocess, sys
from pathlib import Path
import numpy as np
from PIL import Image, ImageDraw, ImageFont
still = None
if "--still" in sys.argv:
    i = sys.argv.index("--still"); still = sys.argv[i + 1]; del sys.argv[i:i + 2]
run, out = Path(sys.argv[1]), sys.argv[2]
L = (run / "capture/index.txt").read_text().split("\n"); hd = dict(k.split("=") for k in L[0].split()); w, h = int(hd["w"]), int(hd["h"])
ts = np.array([int(x.split()[0]) for x in L[1:] if x.strip()]) / 1000
raw = np.memmap(run / "capture/frames.rgba", np.uint8, "r"); n = min(len(ts), raw.size // (w * h * 4)); ts = ts[:n]; raw = raw[:n * w * h * 4].reshape(n, h, w, 4)
kill = {int(k): int(t) / 1000 for t, k in re.findall(r"limb rig: kill t=(\d+) round=(\d+)", (run / "console.txt").read_text(errors="replace"))}
FONT = str(Path.home() / ".local/share/fonts/specimens/MartianMono-sWdRg.ttf"); S = h / 630
strip = int(80 * S) & ~1; W, H = strip + w, h
label = Image.new("RGB", (H, strip)); d = ImageDraw.Draw(label); f = ImageFont.truetype(FONT, round(42 * S)); b = d.textbbox((0, 0), "Ragdolls", font=f)
d.text((20 * S - b[0], (strip - (b[3] - b[1])) / 2 - b[1]), "Ragdolls", font=f, fill=(255, 255, 255)); label = label.rotate(-90, expand=True)
shade = 1 - (np.clip((np.arange(h) / h - 0.75) / 0.25, 0, 1) ** 1.6 * 170 / 255)[:, None, None]
big = ImageFont.truetype(FONT, round(24 * S)); frames = []
for spec in sys.argv[3:]:
    r, a, z, text = spec.split(":", 3); t0 = kill[int(r)]
    cap = Image.new("L", (w, h)); ImageDraw.Draw(cap).text((20 * S, h - 20 * S), text, font=big, fill=240, anchor="ls"); cap = np.asarray(cap)[:, :, None] / 255
    for t in np.arange(float(a), float(z), 1 / 60): frames.append((int(np.clip(np.searchsorted(ts, t0 + t), 0, n - 1)), cap))
def picture(i, cap):
    p = np.zeros((H, W, 3), np.uint8); p[:, :strip] = np.asarray(label); g = raw[i][::-1, :, :3] * shade; p[:, strip:] = g * (1 - cap) + 240 * cap; return p
gaps = np.diff([ts[i] for i, _ in frames]); print(f"{len(frames)} frames, {len(frames) / 60:.1f} s, {W}x{H}, repeated {np.mean(gaps == 0) * 100:.0f} %")
if still:
    k = [int(len(frames) * (j + 0.5) / 20) for j in range(20)]; T = [Image.fromarray(picture(*frames[j])).resize((W // 3, H // 3)) for j in k]
    sheet = Image.new("RGB", (W // 3 * 4, H // 3 * 5)); [sheet.paste(t, (j % 4 * (W // 3), j // 4 * (H // 3))) for j, t in enumerate(T)]; sheet.save(still); sys.exit()
for crf in range(35, 56, 4):
    p = subprocess.Popen(["ffmpeg", "-v", "error", "-y", "-f", "rawvideo", "-pix_fmt", "rgb24", "-s", f"{W}x{H}", "-r", "60", "-i", "-", "-vf", "scale=out_color_matrix=bt709:out_range=tv,format=yuv420p10le", "-c:v", "libsvtav1",
        "-preset", "4", "-crf", str(crf), "-svtav1-params", "tune=0", "-color_primaries", "bt709", "-color_trc", "bt709", "-colorspace", "bt709", "-loop", "0", "-f", "avif", out], stdin=subprocess.PIPE)
    for i, cap in frames: p.stdin.write(picture(i, cap).tobytes())
    p.stdin.close(); assert p.wait() == 0; mb = Path(out).stat().st_size / 1e6; print(f"crf {crf}: {mb:.1f} MB")
    if mb <= 9.5: break
