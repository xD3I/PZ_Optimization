"""film.py <list> <film dir> <out.png> <name,name...> [seconds,...] : ModHairCheck's films drawn with the mod's own picture: a row a style, for each second the side and the back. `rest` = second 0."""
import os, struct, sys
sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))
import numpy as np
from PIL import Image, ImageDraw
import styles, viewer, xfile
lst, films, out, names = sys.argv[1:5]; secs = [float(x) for x in (sys.argv[5] if len(sys.argv) > 5 else "0,1.5,3.15,4.45,6.2,8,9.5").split(",")]
W = "/games/pzopt-ws-restore/steamapps/workshop/content/108600/"
info = {}
for l in open(lst):
    m, f, t = l.rstrip("\n").split("\t"); info[os.path.splitext(os.path.basename(f))[0]] = (m, f, t)
def picture(f, t):
    d = os.path.dirname(f)
    while d and os.path.basename(d).lower() not in ("media",): d = os.path.dirname(d)
    for r, _, fs in os.walk(os.path.join(d, "textures")):
        for x in fs:
            if os.path.splitext(x)[0].lower() == t.lower().split("/")[-1]: return Image.open(os.path.join(r, x)).convert("RGBA")
    return Image.open(styles.G + "textures/" + t + ".png").convert("RGBA")
S = int(os.environ.get("S", 230)); v = viewer.Viewer(S, S, 2); rows = []
for k in names.split(","):
    m, f, t = info[k]; b = open(os.path.join(films, k + ".film"), "rb").read(); n, fr, ne, _ = struct.unpack_from("<4i", b); o = 16
    nu = np.frombuffer(b, "<f4", n * 5, o).reshape(n, 5).astype(float); o += n * 20; tris = np.frombuffer(b, "<i4", ne, o).reshape(-1, 3); o += ne * 4; rec = 4 + 48 + 4 + n * 12
    fem = "f" == os.path.basename(f)[0].lower() or m == "TTRP"; body = xfile.read(styles.S + ("FemaleBody.x" if fem else "MaleBody.x")); skin = Image.open(styles.G + "textures/Body/" + ("FemaleBody01.png" if fem else "MaleBody01.png")); hw = body["weights"][:, [i for i, q in enumerate(body["bones"]) if q == "Bip01_Head"][0]][:, None]
    tex = picture(f, t); p0 = np.frombuffer(b, "<f4", n * 3, o + 56).reshape(-1, 3).astype(float); im = Image.new("RGB", (S * 2 * len(secs), S)); c = 0
    a, d, e = (p0[tris[:, i]] for i in range(3)); s0 = np.sign((np.cross(d - a, e - a) * nu[tris][:, :, :3].mean(1)).sum(1))[:, None]
    for s in secs:
        at = o + min(fr - 1, int(s * 24)) * rec; ang = struct.unpack_from("<f", b, at)[0]; H = np.frombuffer(b, "<f4", 12, at + 4).reshape(3, 4); up = struct.unpack_from("<f", b, at + 52)[0]; q = np.frombuffer(b, "<f4", n * 3, at + 56).reshape(-1, 3).astype(float)
        a, d, e = (q[tris[:, i]] for i in range(3)); fn = np.cross(d - a, e - a) * s0; nn = np.zeros_like(q); [np.add.at(nn, tris[:, i], fn) for i in range(3)]; nn = nu[:, :3] + nn / np.maximum(np.linalg.norm(nn, axis=1, keepdims=True), 1e-9)
        bp = body["positions"]; bp = (bp @ H[:, :3].T + H[:, 3]) * hw + (bp + [0, up, 0]) * (1 - hw)
        for yaw in (90, 180) if s else (-25, 180):
            M, _ = viewer.ortho_view(yaw, 12, (0, 0.80, 0.03), 0.24); v.begin(); v.draw(M, bp, body["normals"], body["uvs"], body["tris"], skin)
            v.draw(M, q, nn, nu[:, 3:], tris, tex, tint=(0.75, 0.5, 0.3) if t.startswith("F_Hair") else (0.9, 0.75, 0.6), blend=tex.getextrema()[3][0] < 250); im.paste(v.image(), (c * S, 0)); c += 1
    ImageDraw.Draw(im).text((6, 4), k, fill=(255, 255, 0)); rows.append(im)
o = Image.new("RGB", (rows[0].width, S * len(rows))); [o.paste(x, (0, S * i)) for i, x in enumerate(rows)]; o.save(out); print(out, o.size)
