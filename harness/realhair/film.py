"""film.py <key> <film.bin> <out.gif|out.png> [picture numbers...] : HairPhysicsFilm's movement drawn by the offline viewer: from the side, the front and behind (world.py's tools). .png = the numbered
pictures one above the other."""
import os, struct, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import numpy as np
from PIL import Image, ImageDraw
import card_sheet as cs, hairglsl, lockmap, styles, viewer, xfile
key, film, out = sys.argv[1:4]; pick = [int(x) for x in sys.argv[4:]]
import zlib
sys.path.insert(0, os.path.expanduser("~/pzopt-wt/real-chars-tools"))


def pack(name):
    """the style's vertices as the pack holds them (the film's vertices have the same order)"""
    b = open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "../../src/media/ui/pzopt/hair/hair.bin"), "rb").read(); n = struct.unpack_from("<I", b, 8)[0]; at = 12; rows = []
    for _ in range(n):
        l = struct.unpack_from("<H", b, at)[0]; nm = b[at + 2:at + 2 + l].decode(); at += 2 + l; rows.append((nm, *struct.unpack_from("<IIIIB", b, at))); at += 17
    for place, (nm, crc, off, z, size, lim) in enumerate(rows):
        if nm.split("/")[-1] == name:
            r = zlib.decompress(b[at + off:at + off + z]); k = 1
            for _ in range(r[0]):
                k += 1 + r[k]
            k += 1; nv, ni = struct.unpack_from("<II", r, k); k += 8
            v = np.frombuffer(r, np.dtype([("p", "<i2", 3), ("n", "i1", 3), ("a", "u1"), ("uv", "<u2", 2), ("w", "u1"), ("b", "u1", 2), ("bw", "u1", 2), ("z", "u1")]), nv, k); k += nv * 20
            uv = v["uv"] / 65535.0 + np.stack([v["w"] >> 4, v["w"] & 15], 1); return v["p"] / 20000.0, v["n"] / 127.0, uv, np.frombuffer(r, "<u2", ni, k).reshape(-1, 3).astype(int), place


st = {s[0].split("/")[-1]: s for s in styles.styles()}[key]; female = st[2] == "f"
p0, n0, uv, tris, place = pack(key); at = cs.Picture(os.path.expanduser("~/pzopt-wt/real-hair-tool/run/strands.png"), [st[0]])
body = xfile.read(styles.S + ("FemaleBody.x" if female else "MaleBody.x")); skin = Image.open(styles.G + "textures/Body/" + ("FemaleBody01.png" if female else "MaleBody01.png"))
hw = body["weights"][:, [i for i, b in enumerate(body["bones"]) if b == "Bip01_Head"][0]][:, None]
b = open(film, "rb").read(); n, frames = struct.unpack_from("<II", b); rec = 4 + 16 + 48 + 4 + n * 12; S = 300; v = viewer.Viewer(S, S, 2); ims = []
e = np.sort(tris, 1)
for f in pick or range(frames):
    o = 8 + f * rec; ang = struct.unpack_from("<f", b, o)[0]; what = b[o + 4:o + 20].split(b"\0")[0].decode(); H = np.frombuffer(b, "<f4", 12, o + 20).reshape(3, 4); up = struct.unpack_from("<f", b, o + 68)[0]
    q = np.frombuffer(b, "<f4", n * 3, o + 72).reshape(-1, 3).astype(float)
    # normals from the moved triangles, on the side the combed ones look to
    a, c, d = q[tris[:, 0]], q[tris[:, 1]], q[tris[:, 2]]; fn = np.cross(c - a, d - a); a0, c0, d0 = p0[tris[:, 0]], p0[tris[:, 1]], p0[tris[:, 2]]; sg = np.sign((np.cross(c0 - a0, d0 - a0) * n0[tris].mean(1)).sum(1))[:, None]
    nn = np.zeros_like(q); [np.add.at(nn, tris[:, k], fn * sg) for k in range(3)]; nn /= np.maximum(np.linalg.norm(nn, axis=1, keepdims=True), 1e-9)
    bp = body["positions"]; hp = bp @ H[:, :3].T + H[:, 3]; bp = hp * hw + (bp + [0, up, 0]) * (1 - hw); row = []
    for yaw in (90, -25, 180):
        M, dr = viewer.ortho_view(yaw - np.degrees(ang) * 1, 14, (0, 0.80, 0.03), 0.25)
        v.begin(); v.draw(M, bp, body["normals"], body["uvs"], body["tris"], skin)
        v.draw(M, q, nn, lockmap.place(uv, place), tris, at, tint=(0.42, 0.27, 0.15), vs=hairglsl.VS, fs=hairglsl.FS, blend=True, uniforms=dict(view=tuple(dr)))
        row.append(v.image())
    im = Image.new("RGB", (S * 3, S)); [im.paste(x, (S * i, 0)) for i, x in enumerate(row)]; ImageDraw.Draw(im).text((8, 6), "%s  %.1f s  %s" % (key, f / 24, what), fill=(255, 255, 0)); ims.append(im)
if out.endswith(".gif"):
    ims[0].save(out, save_all=True, append_images=ims[1:], duration=42, loop=0)
else:
    c = Image.new("RGB", (S * 3, S * len(ims))); [c.paste(x, (0, S * i)) for i, x in enumerate(ims)]; c.save(out)
print(out, len(ims))
