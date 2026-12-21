#!/usr/bin/env python3
"""Classifies the torch shadow map's casting-cell records a devPplShadowDumpAt dump wrote (<dump>-recs.bin, 16 floats each:
four corners, xyz from the torch + w = view * 64 + thickness) by what surface they lie on.

usage: records.py <run_dir> <dump name, e.g. torchmap-7.2s-hybrid> [--png out.png]

The torch's position (relative to the origin square) comes from the dump's console line. Classes: wall N / W (normal
along y / x, near an integer line), other vertical, horizontal at a level's floor height, other horizontal (tops),
slanted. A top-down PNG (one pixel = 1/8 square, colour = class) with --png.
"""
import glob
import math
import os
import re
import struct
import sys

LEVEL = 2.4494897


def main():
    run, name = sys.argv[1], sys.argv[2]
    png = sys.argv[sys.argv.index("--png") + 1] if "--png" in sys.argv else None
    con = open(os.path.join(run, "console.txt"), errors="replace").read()
    m = re.search(re.escape(name) + r"\.pgm: torch ([-\d.]+),([-\d.]+),([-\d.]+) range ([\d.]+).*?(\d+) casting", con)
    lx, ly, lz, rng = (float(m.group(i)) for i in range(1, 5))
    f = glob.glob(os.path.join(run, "**", name + "-recs.bin"), recursive=True)[0]
    raw = open(f, "rb").read()
    n = len(raw) // 64
    cls = {}
    pts = []
    for i in range(n):
        v = struct.unpack_from("<16f", raw, i * 64)
        c = [(v[k * 4] + lx, v[k * 4 + 1] + ly, v[k * 4 + 2] + lz) for k in range(4)]
        e1 = [c[1][j] - c[0][j] for j in range(3)]
        e2 = [c[2][j] - c[0][j] for j in range(3)]
        nx, ny, nz = e1[1] * e2[2] - e1[2] * e2[1], e1[2] * e2[0] - e1[0] * e2[2], e1[0] * e2[1] - e1[1] * e2[0]
        ln = math.sqrt(nx * nx + ny * ny + nz * nz) or 1e-9
        nx, ny, nz = abs(nx / ln), abs(ny / ln), abs(nz / ln)
        mx = sum(p[0] for p in c) / 4
        my = sum(p[1] for p in c) / 4
        mz = sum(p[2] for p in c) / 4
        lev = mz / LEVEL
        if nz > 0.9:
            k = "horizontal at a floor height" if abs(lev - round(lev)) < 0.05 else "horizontal top (furniture...)"
        elif ny > 0.9:
            k = "wall-like N (near an integer y)" if abs(my - round(my)) < 0.3 else "vertical facing y (not on a line)"
        elif nx > 0.9:
            k = "wall-like W (near an integer x)" if abs(mx - round(mx)) < 0.3 else "vertical facing x (not on a line)"
        elif nz < 0.1:
            k = "vertical, diagonal"
        else:
            k = "slanted"
        k += f" level {math.floor(lev + 0.001) - math.floor(lz / LEVEL + 0.05)}"
        cls[k] = cls.get(k, 0) + 1
        pts.append((mx, my, k))
    print(f"{name}: {n} records, torch {lx:.2f},{ly:.2f},{lz:.2f} (level {math.floor(lz / LEVEL + 0.05)}), range {rng}")
    for k, v in sorted(cls.items(), key=lambda kv: -kv[1]):
        print(f"  {v:7d} {100 * v / n:5.1f} %  {k}")
    if png:
        from PIL import Image
        S = 8
        W = int(rng * 2 + 2) * S
        im = Image.new("RGB", (W, W))
        col = {}
        pal = [(255, 60, 60), (60, 255, 60), (80, 120, 255), (255, 255, 60), (255, 60, 255), (60, 255, 255), (255, 160, 40), (200, 200, 200), (140, 90, 255), (120, 255, 160)]
        for mx, my, k in pts:
            if k not in col:
                col[k] = pal[len(col) % len(pal)]
            x, y = int((mx - lx + rng + 1) * S), int((my - ly + rng + 1) * S)
            if 0 <= x < W and 0 <= y < W:
                im.putpixel((x, y), col[k])
        im.putpixel((int((rng + 1) * S), int((rng + 1) * S)), (255, 255, 255))
        im.save(png)
        for k, c in col.items():
            print(f"  colour {c}: {k}")


if __name__ == "__main__":
    main()
