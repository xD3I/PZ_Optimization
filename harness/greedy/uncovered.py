#!/usr/bin/env python3
"""Which texel cells did hybrid skip that no mesh piece covers? Compares a texels dump's records against a hybrid dump of the
same moment (same name, two runs): a texels record with no hybrid record at the same corners was skipped as covered; it is
reported when no mesh piece of the hybrid dump lies on its plane over its extent.

usage: uncovered.py <texels run> <hybrid run> <dump name, e.g. torchmap-16.5s>
"""
import collections
import glob
import math
import os
import re
import struct
import sys

LEVEL = 2.4494897


def torch(run, name):
    con = open(os.path.join(run, "console.txt"), errors="replace").read()
    m = re.search(re.escape(name) + r"\.pgm: torch ([-\d.]+),([-\d.]+),([-\d.]+)", con)
    return tuple(float(m.group(i)) for i in (1, 2, 3))


def records(run, name):
    lx, ly, lz = torch(run, name)
    raw = open(glob.glob(os.path.join(run, "**", name + "-recs.bin"), recursive=True)[0], "rb").read()
    out = []
    for i in range(len(raw) // 64):
        v = struct.unpack_from("<16f", raw, i * 64)
        out.append(tuple((round(v[k * 4] + lx, 3), round(v[k * 4 + 1] + ly, 3), round(v[k * 4 + 2] + lz, 3)) for k in range(4)))
    return out, (lx, ly, lz)


def mesh(run, name):
    raw = open(glob.glob(os.path.join(run, "**", name + "-mesh.bin"), recursive=True)[0], "rb").read()
    cx, cy, cl, n = struct.unpack_from("<4i", raw, len(raw) - 16 - 64 * 64 * 2)
    pieces = [struct.unpack_from("<8f", raw, i * 32) for i in range(n)]
    cover = raw[len(raw) - 64 * 64 * 2:]
    return pieces, (cx, cy, cl), cover


def on_piece(p, pc):
    x, y, z, kind, du, dv = pc[:6]
    kind = int(kind)
    e = 0.06
    if kind == 0:
        return abs(p[2] - z) < e and x - e <= p[0] <= x + du + e and y - e <= p[1] <= y + dv + e
    if kind == 1:
        return abs(p[1] - y) < 0.35 and x - e <= p[0] <= x + du + e and z - e <= p[2] <= z + dv + e
    if kind == 2:
        return abs(p[0] - x) < 0.35 and y - e <= p[1] <= y + du + e and z - e <= p[2] <= z + dv + e
    return False


def main():
    trun, hrun, name = sys.argv[1:4]
    tn = os.path.basename(glob.glob(os.path.join(trun, "**", name + "*-recs.bin"), recursive=True)[0])[:-9]
    hn = os.path.basename(glob.glob(os.path.join(hrun, "**", name + "*-recs.bin"), recursive=True)[0])[:-9]
    tr, tl = records(trun, tn)
    hr, hl = records(hrun, hn)
    pieces, (cx, cy, cl), cover = mesh(hrun, hn)
    print(f"texels {len(tr)} records, torch {tl}; hybrid {len(hr)} records, torch {hl}, {len(pieces)} mesh pieces, cover at {cx},{cy} level {cl}")
    def cov(sq, layer):
        sx, sy = sq[0] - cx, sq[1] - cy
        return cover[(layer * 64 + sy) * 64 + sx] if 0 <= sx < 64 and 0 <= sy < 64 else 0

    def wall_at(p, north, line):  # TorchShadowMap.COVER_GLSL's wallAt
        zl = p[2] / LEVEL + 0.001
        lv = math.floor(zl) - cl
        if lv < 0 or lv > 1 or abs((p[1] if north else p[0]) - line) > 0.3:
            return 0
        sq = (math.floor(p[0]), int(line)) if north else (int(line), math.floor(p[1]))
        b, wall = cov(sq, lv), 1 if north else 2
        if b & wall:
            return 1
        f = zl - math.floor(zl)
        if b & (wall << 3):
            return 2 if f < 0.28 else 3 if f > 0.86 else 0
        if b & (wall << 5):
            return 3 if f > 0.82 else 0
        return 0

    def ceil_at(p):
        return abs(p[2] - (cl + 1) * LEVEL) < 0.12 and cov((math.floor(p[0]), math.floor(p[1])), 1) & 4

    def covered(r):
        a, b, c = r[0], r[1], r[2]
        e1 = [b[i] - a[i] for i in range(3)]
        e2 = [c[i] - a[i] for i in range(3)]
        n = (e1[1] * e2[2] - e1[2] * e2[1], e1[2] * e2[0] - e1[0] * e2[2], e1[0] * e2[1] - e1[1] * e2[0])
        ln = math.sqrt(sum(x * x for x in n))
        if ln < 1e-9:
            return False
        n = [x / ln for x in n]
        if abs(n[2]) > 0.9:
            return all(ceil_at(p) for p in r)
        north = abs(n[1]) > 0.9
        if not north and abs(n[0]) <= 0.9:
            return False
        line = math.floor(sum(p[1 if north else 0] for p in r) / 4 + 0.5)
        w = [wall_at(p, north, line) for p in r]
        if 0 in w:
            return False
        return not (min(w) <= 2 and max(w) == 3 and 2 in w)

    # (records are relative to the origin square once the torch is added; so are the cover table and the pieces)
    skipped = [r for r in tr if covered(r)]
    print(f"texels records the cover test skips: {len(skipped)} (hybrid run listed {len(hr)} of {len(tr)}: {len(tr) - len(hr)} fewer)")
    bad = [r for r in skipped if not all(any(on_piece(p, pc) for pc in pieces) for p in r)]
    print(f"skipped by hybrid {len(skipped)}, with no mesh piece under all four corners {len(bad)}")
    by = collections.Counter()
    for r in bad:
        mx = sum(p[0] for p in r) / 4
        my = sum(p[1] for p in r) / 4
        mz = sum(p[2] for p in r) / 4
        by[(math.floor(mx), math.floor(my), round(mz / LEVEL, 1))] += 1
    for k, v in by.most_common(25):
        sx, sy = k[0] - cx, k[1] - cy
        cv = [cover[(li * 64 + sy) * 64 + sx] if 0 <= sx < 64 and 0 <= sy < 64 else -1 for li in (0, 1)]
        near = [pc for pc in pieces if abs(pc[0] - k[0]) < 2 and abs(pc[1] - k[1]) < 2]
        print(f"  square {k[0]},{k[1]} z/LEVEL {k[2]}: {v} cells; cover bits {cv}; mesh pieces within 2: {len(near)}"
              + "".join(f"\n      piece x {pc[0]:.2f} y {pc[1]:.2f} z {pc[2]:.2f} kind {int(pc[3])} du {pc[4]:.2f} dv {pc[5]:.2f}" for pc in near[:6]))
    if bad:
        r = bad[0]
        print("  e.g. cell corners", r)


if __name__ == "__main__":
    main()
