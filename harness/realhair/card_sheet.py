"""card_sheet.py out.png <atlas.png> <size px> key... : the cards beside the vanilla model, at one size (rendered without anti-aliasing at --game sizes)"""
import os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import numpy as np
from PIL import Image
import cards, hairglsl, lockmap, pack, styles, viewer, xfile
G, S = styles.G, styles.S
VIEWS = [tuple(float(a) for a in q.split(":")) for q in os.environ.get("VIEWS", "-20:12,-55:28,90:12,150:28").split(",")]
TODO = [s for s in styles.styles() if not styles.SKIP(s[3], s[0])]


class Picture:
    """the game's picture with its own smaller copies (pack.levels), as the viewer takes one"""

    def __init__(self, png, only=None):
        idx = {s[0]: i for i, s in enumerate(TODO)}; A = np.full((1024, 1024), 0.5)
        for s in TODO:
            if only is None or s[0] in only:
                i = idx[s[0]]; r, c = divmod(i, 8); A[r * 64:r * 64 + 64, c * 128:c * 128 + 128] = lockmap.bake(s) / 2
        self.levels = [(np.concatenate([q[..., :1]] * 3 + [q[..., 1:]], -1) * 255 + 0.5).astype(np.uint8) for q in pack.levels(png, A)]


LOD = int(os.environ.get("LOD", "0"))
TX = {"braid": "F_Hair_Braids", "curlylong": "F_HairCurly_Long", "curlyshort": "F_HairCurly_Short", "white": "F_Hair_White"}


def render(v, ps, body, skin, item, vm, vt, tint, yaw, pitch, half=0.15, ctr=(0, 0.865, 0.03), at=None):
    M, d = viewer.ortho_view(yaw, pitch, ctr, half)
    v.begin(); v.draw(M, body["positions"], body["normals"], body["uvs"], body["tris"], skin)
    if item is not None:
        v.draw(M, item["p"], item["n"], lockmap.place(item["uv"], item["slot"]), item["t"], at, tint=tint, vs=hairglsl.VS, fs=hairglsl.FS, blend=True, uniforms=dict(view=tuple(d)))
    else:
        v.draw(M, vm["positions"], vm["normals"], vm["uvs"], vm["tris"], vt, tint=tint)
    return v.image()


def main():
    out, size = sys.argv[1], int(sys.argv[3])
    work = os.path.expanduser("~/pzopt-wt/real-hair-tool/groom/")
    import build_all
    v = viewer.Viewer(size, size, 1 if size < 200 else 2); rows, labels = [], []
    st = {s[0]: s for s in styles.styles()}
    bodies = {"m": xfile.read(S + "MaleBody.x"), "f": xfile.read(S + "FemaleBody.x")}
    skins = {"m": Image.open(G + "textures/Body/MaleBody01.png"), "f": Image.open(G + "textures/Body/FemaleBody01.png")}
    tints = [(0.72, 0.6, 0.38), (0.42, 0.27, 0.15), (0.09, 0.07, 0.06), (0.45, 0.17, 0.08)]
    keys = [k for q in sys.argv[4:] for k in st if q in k]
    at = Picture(sys.argv[2], keys)
    for r, k in enumerate(keys):
        _, f, g, kind, name = st[k]; gg = "f" if g == "f" else "m"
        it = build_all.cached(st[k], work, LOD); it["slot"] = [s[0] for s in TODO].index(k) if st[k] in TODO else 127
        vm = xfile.read(S + f + ".x"); vt = Image.open(G + "textures/" + TX[kind] + ".png"); tn = tints[r % 4]
        row = []
        for yaw, pitch in VIEWS:
            row.append(render(v, None, bodies[gg], skins[gg], None, vm, vt, tn, yaw, pitch))
            row.append(render(v, None, bodies[gg], skins[gg], it, vm, vt, tn, yaw, pitch, at=at))
        if size < 200:
            z = 300 // size; row = [im.resize((size * z, size * z), Image.NEAREST) for im in row]
        rows.append(row); labels.append("%s  v=%d t=%d" % (k, len(it["p"]), len(it["t"])))
    viewer.sheet(rows, out, labels)
if __name__ == "__main__":
    main()
