#!/usr/bin/env python3
"""The still under the Louisville New! card's race AVIF (efficiency-anim.py louisville-fps), in the ripples / props still's
layout (harness/ripples-changes.py: the AVIFs' strip and label, Martian Mono, grey stock / white optimized): every test
device on the Louisville horde bench, uncapped, Enhancements off, stock against every optimization on (the Dell: a native
image with the Java light engine).
Numbers as harness/slowframes/goal.py computes them (route window of pzopt-overlay.out: frames over the window's seconds,
p99 = the frame at 99 % of the sorted list), each side the mean of its runs.

    python3 harness/louisville-devices-card.py [--size 630] [--out build/anim/louisville-devices.png] [--print]
"""
import argparse
import importlib.util
import os

import numpy as np
from PIL import Image, ImageDraw, ImageFont

here = os.path.dirname(os.path.abspath(__file__))
spec = importlib.util.spec_from_file_location('anim', os.path.join(here, 'efficiency-anim.py'))
anim = importlib.util.module_from_spec(spec)
spec.loader.exec_module(anim)
spec = importlib.util.spec_from_file_location('ent', os.path.join(here, 'entity-shadows-card.py'))
ent = importlib.util.module_from_spec(spec)
spec.loader.exec_module(ent)

HOME = os.path.expanduser('~')
R = f'{HOME}/pzopt-wt/daily-1224/harness/runs'
N = f'{HOME}/pzopt-wt/n1225-jl/harness/runs'  # the Dell's native image (branch java-light on 2506dfba)
# name, hardware line, stock runs, optimized runs: Build 42.23.0, release 36d8518f, 2026-12-25/26 (docs/guide/benchmarks.md)
DEVICES = [
    ('Desktop, 5120x2160', 'Ryzen 7 9800X3D, RTX 4090',
     [f'{R}/dlou-stock4223-32-20261226-142858', f'{R}/dlou-stock4223-33-20261226-173548'],
     [f'{R}/dlou-all1224-31-20261226-142245', f'{R}/dlou-all1224-32-20261226-142449']),
    ('Ayaneo Flip, 15 W', '1080p, Ryzen AI 9 HX 370, 890M',
     [f'{R}/flip-dlou-stock4223-11-20261225-173639', f'{R}/flip-dlou-stock4223-12-20261225-175319'],
     [f'{R}/flip-dlou-all1224-31-20261225-210010', f'{R}/flip-dlou-all1224-32-20261225-210912']),
    # every optimization but reflexSleep, which costs a third of the frames on the Mac's drive
    ('MacBook Pro 14', 'M1 Pro, 1920x1200',
     [f'{R}/mac-dlou-stock4223-4-20261225-174451', f'{R}/mac-dlou-stock4223-5-20261225-175446'],
     [f'{R}/mac-dlou-all1224-91-20261225-202851', f'{R}/mac-dlou-all1224-92-20261225-203837']),
    # stock with the display options the game ships with; optimized (the maintainer, 2026-12-26) = the default settings in a
    # GraalVM native image with lightEngine=java, a test build: the release at its defaults is 18.3 fps, p99 108 ms
    ('Dell laptop, 1080p *', 'Core i5-6300HQ, GTX 960M',
     [f'{R}/dell-dlou-shipstock4223-1-20261225-233954', f'{R}/dell-dlou-shipstock4223-2-20261225-235749'],
     [f'{N}/dell-jlou-r1-img-java-20261226-203117', f'{N}/dell-jlou-ij2-20261226-203642',
      f'{N}/dell-jlou-ij3-20261226-203924', f'{N}/dell-jlou-ij4-20261226-204209']),
]
INTRO = ('Downtown Louisville with the population maxed (over 2,000 zombies), '
         'the 25 s bench route, uncapped, Enhancements off')
FOOT = ('Build 42.23.0, December 2026. Route average, 2 runs per side (Dell optimized: 4). Stock: the game as it '
        'ships. Optimized: every optimization on, the experimental ones included. * Dell: a test build, not released '
        'yet: default settings, native image, new lighting engine. The release: 18 fps.')


def numbers(d):
    kv = dict(l.split('=', 1) for l in open(f'{d}/pzopt-bench.out').read().splitlines() if '=' in l)
    a, b = int(kv['route_start_epoch_ms']), int(kv['route_end_epoch_ms'])
    lines = open(f'{d}/pzopt-overlay.out').read().splitlines()
    h = lines[0].split(',')
    it, ie = h.index('frametime'), h.index('epoch_ms')
    ft = []
    for l in lines[1:]:
        p = l.split(',')
        try:
            e, f = int(p[ie]), float(p[it])
        except (ValueError, IndexError):
            continue
        if a <= e <= b:
            ft.append(f)
    ft.sort()
    return 1000.0 * len(ft) / (b - a), ft[min(len(ft) - 1, int(0.99 * len(ft)))]


def side(runs):
    v = np.array([numbers(d) for d in runs])
    return dict(fps=float(v[:, 0].mean()), p99=float(v[:, 1].mean()), runs=[os.path.basename(d) for d in runs],
                each=[f'{x:.1f}' for x in v[:, 0]])


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--size', type=int, default=630)
    ap.add_argument('--out', default='build/anim/louisville-devices.png')
    ap.add_argument('--label', default='Louisville Horde')
    ap.add_argument('--theme', default='light', choices=anim.THEMES)
    ap.add_argument('--print', action='store_true', help='print the table only')
    a = ap.parse_args()
    devs = DEVICES
    rows = []
    for n, hw, st, op in devs:
        s, o = side(st), (side(op) if op else None)
        rows.append((n, hw, s, o))
        print(f'{n:15} stock {s["fps"]:6.1f} fps p99 {s["p99"]:6.1f} ms ({", ".join(s["each"])})  '
              + (f'optimized {o["fps"]:6.1f} fps p99 {o["p99"]:6.1f} ms ({", ".join(o["each"])})  {o["fps"] / s["fps"]:.2f}x' if o else 'optimized -'))
    if a.print:
        return
    cw = a.size
    s = cw / 630
    strip = round(80 * s)
    strip += strip % 2
    k = 0.75 if a.size <= 700 else 1.0
    pad = round(26 * k)
    sw = cw - strip
    F = lambda px: ImageFont.truetype(anim.FONT, max(8, round(px * s)))
    cap, name, hwf, big, unit, small, ratio, foot = F(10.5), F(14), F(9.6), F(22), F(11), F(9.6), F(24), F(9.6)
    probe = ImageDraw.Draw(Image.new('RGB', (10, 10)))
    intro = ent.wrap(probe, INTRO, cap, sw - 2 * pad)
    foot_lines = ent.wrap(probe, FOOT, foot, sw - 2 * pad)
    row_h, lh, flh = round(62 * s), round(15 * s), round(13.5 * s)
    fixed = pad + lh * len(intro) + round(10 * s) + round(20 * s) + round(24 * s) + flh * len(foot_lines) + pad
    sh = max(cw, fixed + row_h * len(rows))   # square like the other cards (the strip label needs the height) unless rows need more
    sh += sh % 2
    row_h = min(round(96 * s), (sh - fixed) // len(rows))
    img = anim.chrome(a.theme, a.label, sh, cw, strip, round(42 * s), pad)
    scene = Image.new('RGB', (sw, sh), (11, 11, 14))
    d = ImageDraw.Draw(scene)
    x0, x1 = pad, sw - pad
    c_ratio = x1
    c_now = x1 - round(100 * s)
    c_stock = c_now - round(96 * s)
    y = pad
    for line in intro:
        d.text((x0, y), line, font=cap, fill=anim.CAPTION, anchor='lt')
        y += lh
    y += round(10 * s)
    d.text((x0, y), 'DEVICE', font=cap, fill=anim.CAPTION, anchor='lt')
    d.text((c_stock, y), 'STOCK', font=cap, fill=anim.CAPTION, anchor='rt')
    d.text((c_now, y), 'OPTIMIZED', font=cap, fill=anim.CAPTION, anchor='rt')
    d.text((c_ratio, y), 'FASTER', font=cap, fill=anim.CAPTION, anchor='rt')
    y += round(20 * s)
    d.line((x0, y, x1, y), fill=(60, 60, 66), width=1)

    def fps_cell(x, v, col):
        num = f'{v["fps"]:.0f}' if v['fps'] >= 10 else f'{v["fps"]:.1f}'
        gap = round(4 * s)
        wu = d.textlength('fps', font=unit)
        d.text((x - wu - gap, base), num, font=big, fill=col, anchor='rs')
        d.text((x, base), 'fps', font=unit, fill=col, anchor='rs')
        d.text((x, base + round(16 * s)), f'p99 {int(v["p99"] + 0.5)} ms' if v['p99'] >= 20 else f'p99 {v["p99"]:.1f} ms',
               font=small, fill=col, anchor='rs')
    for i, (n, hw, st, op) in enumerate(rows):
        base = y + row_h // 2 + round(1 * s)
        d.text((x0, base), n, font=name, fill=anim.AFTER, anchor='ls')
        d.text((x0, base + round(16 * s)), hw, font=hwf, fill=anim.BEFORE, anchor='ls')
        fps_cell(c_stock, st, anim.BEFORE)
        if op:
            fps_cell(c_now, op, anim.AFTER)
            d.text((c_ratio, base), f'{op["fps"] / st["fps"]:.1f}x', font=ratio, fill=anim.AFTER, anchor='rs')
        else:
            d.text((c_now, base), 'pending', font=small, fill=anim.BEFORE, anchor='rs')
        y += row_h
        d.line((x0, y, x1, y), fill=(40, 40, 46), width=1)
    fy = sh - pad - flh * len(foot_lines)
    for line in foot_lines:
        d.text((x0, fy), line, font=foot, fill=(120, 120, 126), anchor='lt')
        fy += flh
    img.paste(scene, (strip, 0))
    os.makedirs(os.path.dirname(a.out) or '.', exist_ok=True)
    img.save(a.out)
    print('->', a.out, img.size)


if __name__ == '__main__':
    main()
