"""build_all.make(style, groom dir) -> the card model of a style; run: every style into .x files (see main)"""
import os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import atlas, cards, styles

LONGC = dict(long=True, cards=130, under=40, segs=7, gravity=1.6, width=0.0085, tiles=[0, 0, 1, 1, 2], fade=(0.0, 0.003))
SHORTC = dict(tiptrim=None, fade=(0.0, 0.005), cards=190, under=30, segs=4, width=0.0085, back=2.0, fwd=2.6, minlen=0.02, bright=(5, 11), tiles=[0, 0, 1])


def make(s, work, lod=0):
    k, f, g, kind, name = s
    c = dict(LONGC if any(q in name for q in styles.LONG) else SHORTC)
    if "curly" in kind:
        c["tiles"] = atlas.TILES["curly"]; c["curl"] = 0.0018 if kind == "curlylong" else 0.0026; c["segs"] += 2
    if any(q in k for q in styles.UP):
        c.update(up=True, over=0.0012)
    if styles.TIGHT(name):  # worn under hats, which were modelled round the game's surface: nothing may stand out of it
        c.update(limit=0.0006, lift=(-0.0001, 0.0004), inset=0.0010, sink=0.0013, clear=0.0019, capclear=0.0012, tilt=0.06, curve=0.0 if "hat" in name.lower() else 0.4)
    if lod == 1:  # seen smaller: a coarser shell and half the locks, wider
        c.update(cards=int(c["cards"] * 0.42), under=0, segs=max(2, (c["segs"] + 1) // 2), width=c["width"] * 1.45, tiles=[0, 0, 1])
        if "curly" in kind:
            c["tiles"] = atlas.TILES["curly"]
    if g == "b":
        c = dict(cards=90, under=0, segs=2, tiles=[7.0], tiptrim=None, width=0.0034, over=0.001, lips=True, fade=(0.0, 0.0025)) if lod == 0 else dict(cards=40, under=0, segs=1, tiles=[7.0], tiptrim=None, width=0.005, over=0.001, lips=True, fade=(0.0, 0.0025))
    return cards.build(styles.S + f + ".x", "f" if g == "f" else "m", os.path.join(work, k.replace("/", "_")), **c)


def cached(s, work, lod):
    """make(), kept on disk by the code's and the groom's age"""
    import hashlib, pickle
    here = os.path.dirname(os.path.abspath(__file__)); h = hashlib.sha1(repr((s, lod)).encode())
    for f in ("cards.py", "flow.py", "build_all.py", "styles.py", "prep.py", "groomio.py"):
        h.update(open(os.path.join(here, f), "rb").read())
    h.update(str(os.path.getmtime(os.path.join(work, s[0].replace("/", "_") + ".pos.bin"))).encode())
    d = os.path.join(work, "..", "cards"); os.makedirs(d, exist_ok=True); f = os.path.join(d, h.hexdigest() + ".pkl")
    if os.path.exists(f):
        return pickle.load(open(f, "rb"))
    r = make(s, work, lod); r.pop("src"); pickle.dump(r, open(f, "wb"))
    return r
