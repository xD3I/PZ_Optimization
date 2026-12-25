#!/usr/bin/env python3
"""The packed trees beside the game's pictures. usage: compare.py WORK OUTDIR sheet.png species[,species] stages seasons [lod] [zoom]"""
import json, os, struct, sys, zlib
import numpy as np
from PIL import Image
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import glview as G
SPECIES = ["americanholly", "canadianhemlock", "virginiapine", "riverbirch", "cockspurhawthorn", "dogwood", "carolinasilverbell", "yellowwood", "easternredbud", "redmaple", "americanlinden"]
VT = np.dtype([("p", "<i2", 4), ("n", "i1", 4), ("u", "<i2", 2), ("a", "u1", 4)])
def read(d):
    b = zlib.decompress(open(f"{d}/trees.bin", "rb").read()); _, _, n, nv, ni = struct.unpack_from("<4siiii", b); o = 20; M = {}
    for _ in range(n):
        h = struct.unpack_from("<ii6f3i24f12i", b, o); o += struct.calcsize("<ii6f3i24f12i")
        M[SPECIES[h[0]], h[1]] = dict(size=h[2], H=h[3], reach=h[4], bark=h[5:8], pics=h[8:11], season=np.array(h[11:35]).reshape(6, 4), lod=np.array(h[35:47]).reshape(3, 4))
    s = VT.itemsize; V = np.frombuffer(b, np.uint8, nv * s, o).reshape(s, nv).T.copy().view(VT)[:, 0]; o += nv * s; I = np.cumsum(np.frombuffer(b, np.uint8, ni * 4, o).reshape(4, ni).T.copy().view("<i4")[:, 0]).astype("<u4")
    a = zlib.decompress(open(f"{d}/treeart.bin", "rb").read()); _, _, l, w, m = struct.unpack_from("<4siiii", a); o = 20; A = []
    for i in range(m): q = max(1, w >> i); A.append(np.frombuffer(a, np.uint8, l * q * q * 4, o).reshape(4, l, q, q).transpose(1, 2, 3, 0).copy()); o += l * q * q * 4
    return M, V, I, A
def ground(g): return [(64, 192), (192, 448), (320, 704), (448, 960)][0 if g < 4 else 1 if g < 6 else g - 4]
def name(sp, g, s): return f"e_{sp}_1_{s * 4 + g}" if g < 4 else f"e_{sp}JUMBO_1_{s * 2 + g - 4}" if g < 6 else f"e_{sp}JUMBO{'XL' if g == 6 else 'XXL'}_1_{s}"
class Set:
    def __init__(self, d, ss=3): self.M, self.V, self.I, A = read(d); self.v = G.View(ss); self.v.load_art(A); self.c = {}
    def item(self, sp, g, lod, rows, flowers=False):
        m = self.M[sp, g]; fi, a, b, bv = m["lod"][lod]; k = (sp, g, lod)
        if k not in self.c: self.c[k] = self.v.mesh(self.V[bv:bv + int(self.I[fi:fi + a + b].max()) + 1].tobytes(), self.I[fi:fi + a + b].tobytes())
        p = m["pics"]; fl = flowers and p[2] != p[1]; return (*self.c[k], int(a + b), 0, m, rows, [p[0], p[2] if fl else p[1], 0, int(fl)], 1.0, m["bark"])
    def picture(self, sp, g, k, lod=0, w=None, h=None, foot=None, zoom=1.0, yaw=0.4, wind=(0, 0, 0, 0), **i):
        ox, oy = ground(g); w = w or [128, 384, 640, 896][0 if g < 4 else 1 if g < 6 else g - 4]; h = h or [256, 512, 768, 1024][0 if g < 4 else 1 if g < 6 else g - 4]
        s = self.M[sp, g]["season"][k]; return self.v.draw([self.item(sp, g, lod, [G.inst(yaw=yaw, leaf=s, snow=1.0 if k == 1 else 0, **i)], k == 2)], w, h, foot or (ox, oy + 32), zoom, wind)
def main():
    work, d, out, sps, gs, ks = sys.argv[1:7]; lod = int(sys.argv[7]) if len(sys.argv) > 7 else 0; S = Set(d); rows = []
    for sp in sps.split(","):
        row = []
        for g in map(int, gs.split(",")):
            for k in map(int, ks.split(",")):
                ev = sp in SPECIES[:3]
                if ev and k > 1: continue
                rd = lambda s: Image.open(f"{work}/sprites/png/{name(sp, g, s)}.png"); f = rd(0 if k != 1 else 1).copy()
                if k > 1: f.alpha_composite(rd(k))
                o = Image.fromarray(np.clip(S.picture(sp, g, k, lod), 0, 255).astype(np.uint8), "RGBA"); m = S.M[sp, g]; W = min(f.width, int(m["reach"] * 200 + 60)); x = (f.width - W) // 2; top = max(0, int(ground(g)[1] + 32 - m["H"] * 78.4 - 30))
                for q in (f, o): row.append(q.crop((x, top, x + W, f.height)))
        H = max(q.height for q in row); s = Image.new("RGBA", (sum(q.width for q in row), H), (96, 112, 84, 255)); x = 0
        for q in row: s.alpha_composite(q, (x, H - q.height)); x += q.width
        rows.append(s)
    s = Image.new("RGB", (max(r.width for r in rows), sum(r.height for r in rows)), (60, 70, 55)); y = 0
    for r in rows: s.paste(r.convert("RGB"), (0, y)); y += r.height
    if s.width > 2400: s = s.resize((2400, s.height * 2400 // s.width), Image.LANCZOS)
    s.save(out); print(s.size)
if __name__ == "__main__": main()
