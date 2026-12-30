#!/usr/bin/env python3
"""The groundNormals clip in the look of docs/media-style.md: strip, one picture, the setting off left of the divider and on right of it.

    harness/ground/promo.py OUT [--still n.png:s,s,..] [--strip LABEL] SCENE...

SCENE = <run off>|<run on>|<from, s after the route starts>|<caption>[|still]: two devCapture runs of one scene
(same crop, a little larger than the pane: the runs are lined up picture by picture; still = the camera does not move, by time alone). Every scene is one divider cycle (7.9 s).
OUT gets f00000.png ... at 60 a second, for harness/anim-encode.py. The captions say what the sides are: SETTING OFF / SETTING ON, not
STOCK, because both sides have the other light settings on."""
import os, re, sys
import numpy as np, cv2
from PIL import Image, ImageDraw, ImageFont

FONT = os.path.expanduser("~/.local/share/fonts/specimens/MartianMono-sWdRg.ttf")
FPS, B, V, H = 60, 90, 960, 720
WHITE, GREY = (240, 240, 244), (150, 150, 156)
F = lambda n: ImageFont.truetype(FONT, n)
a = sys.argv[1:]; out = a.pop(0); still = None; label = "Streets"
while a[0].startswith("--"):
    k, v = a.pop(0), a.pop(0)
    if k == "--still": still = v.split(":")
    else: label = v


class Run:
    def __init__(self, d):
        rows = open(d + "/capture/index.txt").read().split("\n"); self.w, self.h = (int(x.split("=")[1]) for x in rows[0].split()[:2])
        t = np.array([int(r.split()[0]) for r in rows[1:] if r.strip()]); raw = np.memmap(d + "/capture/frames.rgba", np.uint8, "r")
        n = min(len(raw) // (self.w * self.h * 4), len(t)); self.raw = raw[:n * self.w * self.h * 4].reshape(n, self.h, self.w, 4); self.t = t[:n]
        self.go = int(re.search(r"route_start_epoch_ms=(\d+)", open(d + "/pzopt-schedule.out").read())[1])
        self.x, self.y = (self.w - V) // 2, (self.h - H) // 2

    def at(self, ms): return int(np.argmin(np.abs(self.t - ms)))
    def pic(self, j): return np.ascontiguousarray(self.raw[j][::-1, :, :3])

    def ground(self, j):
        """Half-size detail of the picture, the player in the middle left out."""
        g = cv2.resize(cv2.cvtColor(self.pic(j), cv2.COLOR_RGB2GRAY), None, fx=.5, fy=.5, interpolation=cv2.INTER_AREA).astype(np.float32)
        g -= cv2.GaussianBlur(g, (0, 0), 12); g = np.clip(g, -25, 25); h, w = g.shape; g[h // 2 - 110:h // 2 + 60, w // 2 - 60:w // 2 + 110] = 0; return g


def shift(p, q):
    (dx, dy), r = cv2.phaseCorrelate(p, q, cv2.createHanningWindow(p.shape[::-1], cv2.CV_32F)); return dx * 2, dy * 2, r


def ease(t): return .5 - .5 * np.cos(np.pi * t)
def divider(s):  # hold on 1.2, to off 2.0, hold 1.2, back 2.0, hold on 1.5 (x = where "on" starts)
    return 0. if s < 1.2 else ease((s - 1.2) / 2) if s < 3.2 else 1. if s < 4.4 else 1 - ease((s - 4.4) / 2) if s < 6.4 else 0.


strip = Image.new("RGB", (H, B)); d = ImageDraw.Draw(strip); d.text((26, B // 2), label, font=F(47), fill=(255, 255, 255), anchor="lm"); strip = strip.rotate(-90, expand=True)
q = H // 4; shade = np.zeros((H, V), np.float32); shade[-q:] = (170 / 255 * (np.arange(1, q + 1) / q) ** 1.6)[:, None]; keep = (1 - shade)[..., None]
N = round(7.9 * FPS); plan = []
for s in a:
    off, on, t0, cap, *more = s.split("|"); off, on = Run(off), Run(on); t0 = float(t0) * 1000; base, move = off.go - on.go, "still" not in more; j0 = on.at(on.go + t0)
    if move:  # the walks start alike but not to the frame: where the other run is at the same place, near the same moment
        g = on.ground(j0); near = np.where(np.abs(off.t - on.t[j0] - base) < 2500)[0][::3]
        c = [(abs(x) + abs(y) + abs(int(off.t[k]) - int(on.t[j0]) - base) * .002, k) for k in near for x, y, r in [shift(g, off.ground(k))] if r > .04]; w, k0 = min(c); print(cap, "off run", off.t[k0] - on.t[j0] - base, "ms late, left over", round(w, 1), "px"); base = off.t[k0] - on.t[j0]
    for i in range(N):
        j = on.at(on.go + t0 + i * 1000 / FPS); plan.append((off, on, j, off.at(on.t[j] + base), cap, divider(i / FPS), move))
print(len(plan), "pictures,", len(plan) / FPS, "s")


def card(p):
    off, on, j, k, cap, x, move = p; P = on.pic(j)[on.y:on.y + H, on.x:on.x + V]; X = round(x * V)
    if X:
        dx, dy, r = shift(on.ground(j), off.ground(k)) if move else (0., 0., 1.); lim = min(off.x, off.y) - 2
        if r < .03 or max(abs(dx), abs(dy)) > lim: print("not lined up", dx, dy, r); dx, dy = np.clip(dx, -lim, lim), np.clip(dy, -lim, lim)
        Q = cv2.warpAffine(off.pic(k), np.float32([[1, 0, off.x + dx], [0, 1, off.y + dy]]), (V, H), flags=cv2.INTER_LINEAR | cv2.WARP_INVERSE_MAP) if max(abs(dx), abs(dy)) >= .5 else off.pic(k)[off.y:off.y + H, off.x:off.x + V]
        P = P.copy(); P[:, :X] = Q[:, :X]
    im = Image.fromarray((P * keep).astype(np.uint8)); T = Image.new("RGBA", (V, H)); d = ImageDraw.Draw(T)
    d.text((24, H - 24), "SETTING OFF", font=F(30), fill=GREY, anchor="ls"); L = T.crop((0, 0, X, H)); R = Image.new("RGBA", (V, H)); d = ImageDraw.Draw(R)
    d.text((V - 24, H - 24), "SETTING ON", font=F(30), fill=WHITE, anchor="rs"); R = R.crop((X, 0, V, H)); im.paste(L, (0, 0), L) if X else None; im.paste(R, (X, 0), R) if X < V else None
    d = ImageDraw.Draw(im); d.text((24, 40), cap, font=F(19), fill=WHITE, anchor="ls", stroke_width=2, stroke_fill=(0, 0, 0))
    fade = min(1, x / .12, (1 - x) / .12)
    if fade > 0:
        z = np.asarray(im).astype(np.float32); e = np.abs(np.arange(V) - X); al = np.clip(1 - e / 6, 0, 1) * .45 * fade; z *= (1 - al)[None, :, None]; w = (e <= 1) * fade; z = z * (1 - w)[None, :, None] + 255 * w[None, :, None]; im = Image.fromarray(z.astype(np.uint8))
    o = Image.new("RGB", (B + V, H)); o.paste(strip, (0, 0)); o.paste(im, (B, 0)); return o


if still:
    pics = [card(plan[min(len(plan) - 1, round(float(t) * FPS))]) for t in still[1].split(",")]; w, h = pics[0].size; c = min(2, len(pics)); o = Image.new("RGB", (c * w, (len(pics) + c - 1) // c * h))
    for i, p in enumerate(pics): o.paste(p, (i % c * w, i // c * h))
    o.save(still[0]); sys.exit()
os.makedirs(out, exist_ok=True)
for i, p in enumerate(plan): card(p).save(f"{out}/f{i:05d}.png", compress_level=1)
