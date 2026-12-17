#!/usr/bin/env python3
"""The candle chart of the simSlice release (docs/media-style.md template): the frame rate of every brawl run with whole
simulation steps (grey) and with spread ones (white). Candle body = mean of the frames' rates +- one standard deviation,
line = 1st to 99th percentile, over the last 33 s of each run (pzopt-overlay.out).

    python3 harness/step-spread-card.py --whole 'harness/runs/a-cap*' ... --spread 'harness/runs/a-step*' ... [--size 1260] [--out x.png]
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
    ap.add_argument('--whole', nargs='+', required=True)
    ap.add_argument('--spread', nargs='+', required=True)
    ap.add_argument('--size', type=int, default=1260)
    ap.add_argument('--out', default='step-spread.png')
    a = ap.parse_args()
    groups = []
    for name, pats, col in (('WHOLE STEPS', a.whole, anim.BEFORE), ('SPREAD STEPS', a.spread, anim.AFTER)):
        c = [candle(r) for p in pats for r in sorted(glob.glob(p))]
        sd, avg = np.mean([x['sd'] for x in c]), np.mean([x['avg'] for x in c])
        print(name, len(c), 'runs: mean sd %.1f fps, average %.1f fps, p1 %.1f, p99 %.1f' % (
            sd, avg, np.mean([x['lo'] for x in c]), np.mean([x['hi'] for x in c])))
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
    cap, big, unit, small = F(10.5), F(40), F(20), F(9.2)
    x0, x1 = pad, sw - pad
    y = pad
    for line in wrap(d, 'How much the frame rate varies in a fight with 60 zombies', cap, x1 - x0):
        d.text((x0, y), line, font=cap, fill=anim.CAPTION, anchor='lt')
        y += round(15 * s)

    foot = wrap(d, f'One candle per {SECONDS}-second fight, {len(groups[0][1])} each way. Body: mean frame rate ± one standard deviation. Line: '
                'without the slowest and the fastest 1 % of frames. Dashed: the average grey body. Average frame rate '
                f'{groups[0][4]:.0f} and {groups[1][4]:.0f} fps. Laptop, Radeon 890M, simulation at 60 steps a second.', small, x1 - x0)
    lh = round(12.5 * s)
    foot_top = sh - pad - lh * len(foot)
    d.line((x0, foot_top - round(10 * s), x1, foot_top - round(10 * s)), fill=(40, 40, 46), width=round(s))
    for i, line in enumerate(foot):
        d.text((x0, foot_top + i * lh), line, font=small, fill=DIM, anchor='lt')

    axis = round(34 * s)                                   # the value labels' column
    px0, gap = x0 + axis, round(26 * s)
    gw = (x1 - px0 - gap) / 2
    head = y + round(14 * s)
    top, bot = head + round(82 * s), foot_top - round(28 * s)
    Y = lambda v: bot - (bot - top) * v / TOP
    for v in range(0, TOP + 1, 100):
        d.line((px0, Y(v), x1, Y(v)), fill=(32, 32, 37), width=round(s))
        d.text((px0 - round(8 * s), Y(v)), str(v), font=small, fill=DIM, anchor='rm')
    d.text((x0, top - round(16 * s)), 'fps', font=small, fill=DIM, anchor='ls')

    for g, (name, c, col, sd, _) in enumerate(groups):
        gx = px0 + g * (gw + gap)
        d.text((gx, head), name, font=cap, fill=anim.CAPTION, anchor='lt')
        base = head + round(50 * s)
        num = f'±{sd:.0f}'
        d.text((gx, base), num, font=big, fill=col, anchor='ls')
        d.text((gx + d.textlength(num, font=big) + round(8 * s), base), 'fps', font=unit, fill=col, anchor='ls')
        step = gw / len(c)
        bw, lw = round(step * 0.62), max(2, round(1.5 * s))
        for i, x in enumerate(c):
            cx = round(gx + step * (i + 0.5))
            d.rectangle((cx - lw // 2, Y(x['hi']), cx - lw // 2 + lw - 1, Y(x['lo'])), fill=col)
            d.rectangle((cx - bw // 2, Y(x['mean'] + x['sd']), cx - bw // 2 + bw, Y(x['mean'] - x['sd'])), fill=col)
            d.rectangle((cx - bw // 2, Y(x['mean']) - s, cx - bw // 2 + bw, Y(x['mean']) + s), fill=(11, 11, 14))
    ref = groups[0][1]                                     # the whole-step body carried across both groups
    for v in (np.mean([x['mean'] + x['sd'] for x in ref]), np.mean([x['mean'] - x['sd'] for x in ref])):
        x = px0
        while x < x1:
            d.line((x, Y(v), min(x + 6 * s, x1), Y(v)), fill=anim.CAPTION, width=round(1.5 * s))
            x += 10 * s
    img.paste(scene, (strip, 0))
    img.save(a.out)
    print('->', a.out, img.size)


if __name__ == '__main__':
    main()
