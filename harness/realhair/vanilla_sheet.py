"""Contact sheet of vanilla hair / beard models on the vanilla heads: vanilla_sheet.py out.png style.x..."""
import sys, os
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from PIL import Image
import numpy as np
import xfile, viewer
G = "/games/steamapps/common/ProjectZomboid/projectzomboid/media/"
S = G + "models_X/Skinned/"


def main():
    out, styles = sys.argv[1], sys.argv[2:]
    v = viewer.Viewer(300, 300, 3)
    white = Image.open(G + "textures/F_Hair_White.png")
    curl = Image.open(G + "textures/F_HairCurly_Long.png"); braid = Image.open(G + "textures/F_Hair_Braids.png")
    skins = {"m": Image.open(G + "textures/Body/MaleBody01.png"), "f": Image.open(G + "textures/Body/FemaleBody01.png")}
    bodies = {"m": xfile.read(S + "MaleBody.x"), "f": xfile.read(S + "FemaleBody.x")}
    rows, labels = [], []
    for st in styles:
        m = xfile.read(S + st + ".x")
        g = "f" if "Kate" in st or "/F_" in st else "m"
        b = bodies[g]
        t = curl if "Curly" in st else braid if "Braid" in st else white
        r = []
        for yaw, pitch in ((-20, 10), (-60, 20), (90, 10), (160, 25)):
            M, _ = viewer.ortho_view(yaw, pitch, (0, 0.87, 0.03), 0.17)
            v.begin(); v.draw(M, b["positions"], b["normals"], b["uvs"], b["tris"], skins[g])
            v.draw(M, m["positions"], m["normals"], m["uvs"], m["tris"], t, tint=(0.45, 0.3, 0.18))
            r.append(v.image())
        rows.append(r); labels.append(st)
    viewer.sheet(rows, out, labels)
main()
