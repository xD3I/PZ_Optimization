#!/usr/bin/env python3
"""Opacity classes of every sprite in the game's .pack files (technique 2 of the mc-cull package).

For each sub-texture: texels with alpha > 0 (non-empty), alpha == 255 (opaque), in between (soft edge); classes
  empty   no non-empty texel
  solid   every non-empty texel opaque (no soft edge): a sprite that may hide what is under it where it is drawn
  soft    some soft texels
and, for 2x world tiles (frame 128 x 256), whether the sprite is opaque over the whole floor diamond of its square
(|x - 64| / 64 + |y - 224| / 32 <= 1, texel centres) and whether all its non-empty texels lie inside that diamond.
Prints the decode time, the scan time and the size a class cache would take (1 byte a sprite; 2 bits a texel for masks).

usage: opacity-classes.py <pack> [<pack>...]
"""
import io
import struct
import sys
import time

import numpy as np
from PIL import Image


def rint(f):
    return struct.unpack('<i', f.read(4))[0]


def rstr(f):
    n = rint(f)
    return f.read(n).decode('latin-1')


def pages(path):
    with open(path, 'rb') as f:
        magic = f.read(4)
        if magic == b'PZPK':
            version = rint(f)
        else:
            f.seek(0)
            version = 0
        count = rint(f)
        for _ in range(count):
            name = rstr(f)
            n = rint(f)
            _mask = rint(f)
            subs = []
            for _ in range(n):
                sname = rstr(f)
                vals = struct.unpack('<8i', f.read(32))
                subs.append((sname,) + vals)
            if version == 0:
                raise SystemExit('version 0 pack not supported')
            length = rint(f)
            png = f.read(length)
            yield name, subs, png


def main():
    yy, xx = np.mgrid[0:256, 0:128]
    diamond = (np.abs(xx + 0.5 - 64) / 64 + np.abs(yy + 0.5 - 224) / 32) <= 1.0
    tot = dict(sprites=0, empty=0, solid=0, soft=0, nonEmpty=0, opaque=0, softTexels=0, tiles=0, floorOpaque=0,
               insideDiamond=0, solidTiles=0, texels=0)
    t_dec = t_scan = 0.0
    nbytes = 0
    for path in sys.argv[1:]:
        for name, subs, png in pages(path):
            nbytes += len(png)
            t0 = time.perf_counter()
            im = Image.open(io.BytesIO(png))
            im.load()
            a = np.asarray(im.getchannel('A')) if 'A' in im.getbands() else np.full((im.height, im.width), 255, np.uint8)
            t1 = time.perf_counter()
            for (sname, x, y, w, h, ox, oy, fx, fy) in subs:
                s = a[y:y + h, x:x + w]
                ne = int(np.count_nonzero(s))
                op = int(np.count_nonzero(s == 255))
                tot['sprites'] += 1
                tot['texels'] += w * h
                tot['nonEmpty'] += ne
                tot['opaque'] += op
                tot['softTexels'] += ne - op
                if ne == 0:
                    tot['empty'] += 1
                elif ne == op:
                    tot['solid'] += 1
                else:
                    tot['soft'] += 1
                if fx == 128 and fy == 256:
                    tot['tiles'] += 1
                    frame = np.zeros((256, 128), np.uint8)
                    x1, y1 = min(128, ox + w), min(256, oy + h)
                    frame[oy:y1, ox:x1] = s[:y1 - oy, :x1 - ox]
                    if np.all(frame[diamond] == 255):
                        tot['floorOpaque'] += 1
                    if ne > 0 and not np.any(frame[~diamond]):
                        tot['insideDiamond'] += 1
                    if ne > 0 and ne == op:
                        tot['solidTiles'] += 1
            t2 = time.perf_counter()
            t_dec += t1 - t0
            t_scan += t2 - t1
    print(f"packs={len(sys.argv) - 1} png_MB={nbytes / 2**20:.1f} decode_s={t_dec:.2f} scan_s={t_scan:.2f}")
    for k, v in tot.items():
        print(f"{k}={v}")
    s = tot['sprites']
    print(f"share: solid={tot['solid'] / s:.4f} soft={tot['soft'] / s:.4f} empty={tot['empty'] / s:.4f}"
          f" softTexels/nonEmpty={tot['softTexels'] / max(1, tot['nonEmpty']):.4f}")
    if tot['tiles']:
        t = tot['tiles']
        print(f"tiles: floorOpaque={tot['floorOpaque'] / t:.4f} insideDiamond={tot['insideDiamond'] / t:.4f}"
              f" solidTiles={tot['solidTiles'] / t:.4f}")
    print(f"cache: classes {s} bytes ({s / 1024:.1f} KB); 2-bit masks {tot['texels'] / 4 / 2**20:.1f} MB")


if __name__ == '__main__':
    main()
