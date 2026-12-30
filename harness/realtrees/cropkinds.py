"""The player's crops: the number of the first of their pictures (sheet * 200 + n, packfarm.py) -> how they are grown. ProcThreeTree species (its nearest relative where it has no such plant), how many stand on
a plot, what is made of the coloured spots in the picture, and from which stage the grown plant's own grains count."""
from collections import namedtuple
Kind = namedtuple("Kind", "name species plants fruit flower opts keep grains wide most", defaults=(None, "bloom", {}, ("leaf", "stem"), 9, False, 999))
# how far the leaves turn towards the viewer, as the pictures draw them (a pumpkin's lie flat: seen from the game's side they were thin lines)
FACE = dict(pumpkin=.7, watermelon=.7, zucchini=.65, cucumbers=.55, soybeans=.45, sunflowers=.45, hops=.4, hemp=.3, tomatoes=.3, potatoes=.35, oregano=.3, mint=.3, basil=.3, parsley=.35, cilantro=.35) | {"sweet potatoes": .5, "bell peppers": .5, "common mallow": .35}
FACE |= dict(habaneros=.5, jalapenos=.5, roses=.4, thyme=.3, sage=.4, lavender=.4, strawberries=.4)
ARCH = {"corn": 12}   # its long leaves keep their arch: made smaller as they are, not pressed flat against the stalk; so many on a plant
K = Kind
KINDS = {
    16: K("cabbage", "Cabbage", 9, keep=("leaf", "seed"), wide=True, most=11), 24: K("broccoli", "Cabbage", 7, keep=("leaf",), wide=True, most=13), 32: K("carrots", "Carrot", 12, flower="umbel"), 40: K("potatoes", "Potato", 4), 48: K("radishes", "Radish", 12, "root"),
    56: K("strawberries", "Garden Strawberry", 4, "Strawberry Fruit"), 64: K("tomatoes", "Tomato", 4, "Tomato Fruit"), 72: K("corn", "Maize", 4, "Maize Cob", grains=5), 80: K("soybeans", "Soybean", 4), 88: K("kale", "Radish", 4), 96: K("sweet potatoes", "Common Bean", 4),
    104: K("peas", "Garden Pea", 4), 112: K("wheat", "Maize", 6, flower="grain", grains=5), 120: K("onions", "Onion", 9, flower="ball"), 128: K("garlic", "Leek", 6, flower="ball"),
    200: K("barley", "Maize", 9, flower="grain", grains=5), 208: K("flax", "Fibre Flax", 4), 216: K("hemp", "Soybean", 4, flower="spike"), 224: K("hops", "Common Bean", 5), 232: K("rye", "Grain Sorghum", 9, flower="grain", grains=5, opts=dict(density=.3)), 240: K("sugar beets", "Radish", 4), 248: K("sunflowers", "Common Sunflower", 4, flower="sun"),
    256: K("tobacco", "Tobacco", 4, wide=True), 264: K("bell peppers", "Bell Pepper", 4, "Bell Pepper Fruit"), 272: K("cauliflower", "Cabbage", 6, flower="curd", keep=("leaf",), wide=True, most=13), 280: K("cucumbers", "Aubergine", 4), 288: K("pumpkin", "Pumpkin", 1, "Pumpkin Fruit", wide=True),
    296: K("turnips", "Radish", 4), 304: K("zucchini", "Cucumber", 4), 312: K("lettuce", "Cabbage", 9, keep=("leaf", "seed"), wide=True, most=11), 320: K("spinach", "Beetroot", 9), 328: K("watermelon", "Pumpkin", 1, "Watermelon Fruit", wide=True),
    400: K("basil", "Sweet Basil", 6, flower="spike"), 408: K("chives", "Perennial Ryegrass", 9), 416: K("cilantro", "Flat-leaf Parsley", 6), 424: K("oregano", "Wild Marjoram", 6), 432: K("parsley", "Flat-leaf Parsley", 6), 440: K("sage", "Sweet Basil", 6, flower="spike"),
    448: K("rosemary", "Fibre Flax", 4), 456: K("thyme", "Fibre Flax", 5), 464: K("habaneros", "Bell Pepper", 4, "Chilli Fruit"), 472: K("jalapenos", "Bell Pepper", 4, "Chilli Fruit"), 480: K("leeks", "Perennial Ryegrass", 5), 488: K("lemon grass", "Perennial Ryegrass", 5),
    496: K("wild garlic", "Leek", 4, flower="ball"), 504: K("comfrey", "Tobacco", 4), 512: K("black sage", "Sweet Basil", 5, flower="spike"), 520: K("common mallow", "Common Mallow", 5), 528: K("plantain", "Radish", 4, flower="spike"),
    536: K("chamomile", "Coriander", 4, flower="daisy"), 544: K("marigold", "African Marigold", 5), 552: K("mint", "Spearmint", 6),
    600: K("roses", "Soybean", 4), 608: K("poppies", "Common Poppy", 4), 616: K("lavender", "Sweet Basil", 6, flower="spike"),
}
# fruit as green as the leaves, found by hand: picture -> (its middle x, y; half its width, half its length; how far it leans to the right, degrees)
GREEN = {
    285: ("Cucumber Fruit", [(35, 172, 3, 7, 0), (55, 170, 3, 7, 10), (94, 162, 4, 8, 5), (104, 162, 3.5, 8, -5), (93, 185, 4.5, 8, 0), (102, 185, 3.5, 8, 0), (30, 196, 3, 6, 15), (37, 197, 3, 7, -20), (61, 203, 4, 9, 10), (72, 203, 4, 9, -10)]),
    286: ("Cucumber Fruit", [(35, 172, 3, 7, 0), (55, 170, 3, 7, 10), (94, 162, 4, 8, 5), (104, 162, 3.5, 8, -5), (93, 185, 4.5, 8, 0), (102, 185, 3.5, 8, 0), (30, 196, 3, 6, 15), (37, 197, 3, 7, -20), (61, 203, 4, 9, 10), (72, 203, 4, 9, -10)]),
    293: ("Pumpkin Fruit", [(29, 217, 10.5, 9.5, 0), (73.5, 229, 12.5, 10, 0), (109, 218, 9.5, 8, 0)]),
    309: ("Cucumber Fruit", [(75, 208.5, 4, 8, -30), (65, 215, 3.5, 7, -20), (75, 236, 5, 10, 40), (58, 236, 4, 7, 75)]),
    310: ("Cucumber Fruit", [(75, 208.5, 5, 10, -30), (55, 212, 5, 9, -65), (65, 215, 4, 8, -10), (71, 240, 6, 12, 48), (59, 236, 4, 7, 70), (31, 205, 4, 9, 70)]),
    333: ("Watermelon Fruit", [(40, 220, 7.5, 8, 0), (82, 206, 10.5, 9.5, 0), (91, 225, 8.5, 8, 0)]),
    334: ("Watermelon Fruit", [(38, 222, 13, 13, 0), (81.5, 204, 13, 12.5, 0), (83, 222, 10, 9, 0), (90, 233, 12, 7, 0)]),
}
# plants the early pictures hide from croprows.py: added to what it finds; FEET: all of them by hand
MORE = {16: [(60, 201)], 72: [(64, 237)], 80: [(32, 218), (62, 236)], 224: [(48, 228)], 280: [(64, 204)], 424: [(76, 229)], 536: [(63, 237)], 544: [(64, 240)]}
FEET = {288: [(64, 218)], 600: [(36, 220), (65, 207), (93, 222), (63, 236)]}
# the peas' trellis, in the picture's pixels: posts (x, top, foot), rails (from x, y to x, y; the posts they are tied to)
POSTS = [(28.5, 114, 222), (60.3, 96, 204), (70.3, 134, 242), (98.4, 114, 222)]
RAILS = [(58, 115, 103, 138, 1, 3), (58, 165.5, 101, 185.5, 1, 3), (26, 136, 75, 163, 0, 2), (26, 176, 75, 201, 0, 2)]
PRODUCE = sorted({f for f, _ in GREEN.values()} | {k.fruit for k in KINDS.values() if k.fruit and k.fruit[0].isupper()})
SEEDS = [1, 2, 3, 4]
def slug(s): return "".join(c for c in s.lower() if c.isalnum())
def key(k): return slug(k.species) + "".join(f"_{a}{b}" for a, b in sorted(k.opts.items())).replace(".", "")
def jobs():
    """growcrop.mjs' list: every species fresh (no flowers, no fruit) and full grown"""
    out = {}
    for k in KINDS.values():
        for v in ("young", "natural"): out[f"{key(k)}-{v}"] = dict(key=f"{key(k)}-{v}", species=k.species, seeds=SEEDS, opts=dict(variant=v, **k.opts))
    for sp, v in (("Bread Wheat", "natural"), ("Maize", "dry"), ("Soybean", "dry")): out[f"{slug(sp)}-{v}"] = dict(key=f"{slug(sp)}-{v}", species=sp, seeds=SEEDS, opts=dict(variant=v))   # the fields (packcrop.py)
    for f in PRODUCE: out[slug(f)] = dict(key=slug(f), species=f, seeds=[1], opts={})
    return list(out.values())
if __name__ == "__main__": import json; print(json.dumps(jobs(), indent=0))
