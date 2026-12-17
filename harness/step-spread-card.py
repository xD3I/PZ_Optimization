#!/usr/bin/env python3
"""The candle chart of the simSlice release (docs/media-style.md template): the frame rate of every brawl run with whole
simulation steps (grey), with spread ones (white) and, with --stock, in the stock game (dark grey). Candle body = mean of the frames' rates +- one standard deviation,
line = 1st to 99th percentile, over the last 33 s of each run (pzopt-overlay.out).

    python3 harness/step-spread-card.py [--stock 'harness/runs/s-*'] --whole 'harness/runs/a-cap*' ... --spread 'harness/runs/a-step*' ... [--size 1260] [--out x.png]
"""
import argparse
import glob
import importlib.util
import os

import numpy as np
from PIL import Image, ImageDraw, ImageFont

spec = importlib.util.spec_from_file_location('anim', os.path.join(os.path.dirname(__file__), 'efficiency-anim.py'))
anim = importlib.util.module_from_spec(spec)
spec.loader.exec_module(anim)

SECONDS, TOP, DIM = 33, 600, (120, 120, 126)
STOCK = (92, 92, 98)


def frames(run):
    """Frame times (ms) of the run's last SECONDS seconds."""
    lines = open(os.path.join(run, 'pzopt-overlay.out')).read().split('\n')
    h = next(i for i, l in enumerate(lines) if 'epoch_ms' in l)
    cols = lines[h].split(',')
    e, f = cols.index('epoch_ms'), cols.index('frametime')
    x = np.array([(float(c[e]), float(c[f])) for c in (l.split(',') for l in lines[h + 1:]) if len(c) > max(e, f)])
    return x[x[:, 0] > x[-1, 0] - SECONDS * 1000, 1]


def candle(run):
    ms = frames(run)
    fps = 1000 / ms
    return dict(mean=fps.mean(), sd=fps.std(), lo=np.percentile(fps, 1), hi=np.percentile(fps, 99), avg=1000 / ms.mean())


def wrap(d, text, font, width):
    lines, cur = [], ''
    for w in text.split():
        t = f'{cur} {w}'.strip()
        if d.textlength(t, font=font) <= width:
            cur = t
        else:
            lines.append(cur)
            cur = w
    return lines + [cur]


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--stock', nargs='+')
    ap.add_argument('--whole', nargs='+', required=True)
    ap.add_argument('--spread', nargs='+', required=True)
    ap.add_argument('--size', type=int, default=1260)
    ap.add_argument('--out', default='step-spread.png')
    a = ap.parse_args()
    groups = []
    for name, pats, col in (('STOCK GAME', a.stock, STOCK), ('WHOLE STEPS', a.whole, anim.BEFORE), ('SPREAD STEPS', a.spread, anim.AFTER)):
        if not pats:
            continue
        c = [candle(r) for p in pats for r in sorted(glob.glob(p))]
        sd, avg = np.mean([x['sd'] for x in c]), np.mean([x['avg'] for x in c])
        print(name, len(c), 'runs: mean sd %.1f fps, average %.1f fps, sd / average %.3f, p1 %.1f, p99 %.1f' % (
            sd, avg, sd / avg, np.mean([x['lo'] for x in c]), np.mean([x['hi'] for x in c])))
        groups.append((name, c, col, sd, avg))

    s = a.size / 630
    strip = round(80 * s)
    strip += strip % 2
    pad = round(20 * s)
    img = anim.chrome('light', 'Spread Steps', a.size, a.size, strip, round(42 * s), pad)
    sw, sh = a.size - strip, a.size
    scene = Image.new('RGB', (sw, sh), (11, 11, 14))
    d = ImageDraw.Draw(scene)
    F = lambda px: ImageFont.truetype(anim.FONT, round(px * s))
    cap, small = F(10.5), F(9.2)
    x0, x1 = pad, sw - pad
    y = pad
    for line in wrap(d, 'How much the frame rate varies in a fight with 60 zombies', cap, x1 - x0):
        d.text((x0, y), line, font=cap, fill=anim.CAPTION, anchor='lt')
        y += round(15 * s)

    foot = wrap(d, f'One candle per {SECONDS}-second fight. Body: mean frame rate ± one standard deviation. Line: without the '
                'slowest and the fastest 1 % of frames. Percent: deviation as a share of the average frame rate. Whole and spread '
                'steps: PZ Optimization, simulation at 60 steps a second. Laptop, Radeon 890M.', small, x1 - x0)
    lh = round(12.5 * s)
    foot_top = sh - pad - lh * len(foot)
    d.line((x0, foot_top - round(10 * s), x1, foot_top - round(10 * s)), fill=(40, 40, 46), width=round(s))
    for i, line in enumerate(foot):
        d.text((x0, foot_top + i * lh), line, font=small, fill=DIM, anchor='lt')

    axis = round(34 * s)                                   # the value labels' column
    px0, gap = x0 + axis, round(26 * s)
    head = y + round(14 * s)
    top, bot = head + round(96 * s), foot_top - round(28 * s)
    Y = lambda v: bot - (bot - top) * v / TOP
    for v in range(0, TOP + 1, 100):
        d.line((px0, Y(v), x1, Y(v)), fill=(32, 32, 37), width=round(s))
        d.text((px0 - round(8 * s), Y(v)), str(v), font=small, fill=DIM, anchor='rm')
    d.text((x0, top - round(16 * s)), 'fps', font=small, fill=DIM, anchor='ls')

    big, unit, sec = F(34), F(17), F(9.2)
    # groups as wide as their candles, but never narrower than their number block
    n = [len(g[1]) for g in groups]
    room = x1 - px0 - gap * (len(groups) - 1)
    least = round(122 * s)
    widths = [room * k / sum(n) for k in n]
    if min(widths) < least:
        rest = sum(k for k, w in zip(n, widths) if w >= least)
        left = room - least * sum(w < least for w in widths)
        widths = [least if w < least else left * k / rest for k, w in zip(n, widths)]
    step = min(w / k for k, w in zip(n, widths))
    gx = px0
    for (name, c, col, sd, avg), gw in zip(groups, widths):
        ink = anim.BEFORE if col == STOCK else col
        d.text((gx, head), name, font=cap, fill=anim.CAPTION, anchor='lt')
        base = head + round(45 * s)
        num = f'±{100 * sd / avg:.0f}'
        d.text((gx, base), num, font=big, fill=ink, anchor='ls')
        d.text((gx + d.textlength(num, font=big) + round(6 * s), base), '%', font=unit, fill=ink, anchor='ls')
        d.text((gx, base + round(20 * s)), f'{avg:.0f} ± {sd:.0f} fps', font=cap, fill=ink, anchor='ls')
        bw, lw = round(step * 0.62), max(2, round(1.5 * s))
        for i, x in enumerate(c):
            cx = round(gx + step * (i + 0.5))
            d.rectangle((cx - lw // 2, Y(x['hi']), cx - lw // 2 + lw - 1, Y(x['lo'])), fill=col)
            d.rectangle((cx - bw // 2, Y(x['mean'] + x['sd']), cx - bw // 2 + bw, Y(x['mean'] - x['sd'])), fill=col)
            d.rectangle((cx - bw // 2, Y(x['mean']) - s, cx - bw // 2 + bw, Y(x['mean']) + s), fill=(11, 11, 14))
        gx += gw + gap
    img.paste(scene, (strip, 0))
    img.save(a.out)
    print('->', a.out, img.size)


if __name__ == '__main__':
    main()
