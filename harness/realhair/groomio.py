"""reads groom.ts's output back into the game model's own space"""
import json
import numpy as np


def load(prefix):
    i = json.load(open(prefix + ".json")); n, k = i["strandCount"], i["pointsPerStrand"]
    f = lambda nm, c: np.fromfile(prefix + "." + nm + ".bin", "f4").reshape(n, k, c)
    p = f("pos", 3) / i["scale"] - np.array(i["offset"])
    p = p * np.array([-1, 1, -1]); pn = f("pn", 3) * np.array([-1, 1, -1])
    g = np.fromfile(prefix + ".group.bin", "u1")
    try:
        act = np.fromfile(prefix + ".active.bin", "u1") > 0
    except FileNotFoundError:
        act = np.ones(n, bool)
    if len(act) != n:
        act = np.ones(n, bool)
    return dict(p=p, pn=pn, col=f("col", 3), meta=np.fromfile(prefix + ".meta.bin", "f4").reshape(n, k, -1), group=g, active=act, info=i)
