#!/usr/bin/env python3
"""The glass of every see-through door, shut and open, measured from the game's own art, as the Java table
src/pzopt/pzopt/DoorPanes.java (glassShatter: which rectangles of a destroyed door break into shards).

pzopt.DoorGlass (harness/godrays/door-glass.py, the god rays) has the shut doors only, one band a door in 1/15 steps; here
each pane of a leaf is its own rectangle (a shop door has one above and one below its rail), in 1/250 steps, and an open
leaf has an entry on the edge it stands on. The same doors as there plus garage doors with lights, measured the same way:
the translucent texels (alpha 60..230) that are solid 2 texels round. An open tile without glass (a sliding door slid
away, a garage door rolled up) gets no entry: nothing breaks.

Edges, in frame pixels of a 2x tile (a level is 192 px), u from the first corner: W (64,192)-(0,224), N (64,192)-(128,224),
E (128,224)-(64,256), S (0,224)-(64,256).

    doorpanes.py [--sheet /tmp/doorpanes.png] [--out src/pzopt/pzopt/DoorPanes.java]
"""
import argparse
import os
import re

import numpy as np
from PIL import Image, ImageDraw

import panes

fb = panes.fb
EDGES = {"W": (64, 192, -64), "N": (64, 192, 64), "E": (128, 224, -64), "S": (0, 224, 64)}
RAIL = 8.0 / 192.0  # a rail at least this high (of the level) parts two panes; the bars inside a pane are thinner
POST = 6.0 / 64.0  # and a post this wide (of the edge)


def rects(img, edge):
    x0, y0, dx = EDGES[edge]
    a = np.asarray(img)[:, :, 3].astype(int)
    solid = a >= 60
    inner = np.zeros_like(solid)
    inner[2:-2, 2:-2] = solid[:-4, 2:-2] & solid[4:, 2:-2] & solid[2:-2, :-4] & solid[2:-2, 4:]
    ys, xs = np.nonzero((a >= 60) & (a <= 230) & inner)
    u = (xs + 0.5 - x0) / dx
    h = (y0 + 32.0 * u - ys - 0.5) / 192.0
    ok = (u >= 0.0) & (u <= 1.0) & (h > 0.01) & (h < 1.0)
    u, h = u[ok], h[ok]
    if len(u) < 40:
        return []
    n = np.bincount(np.clip((h * 192).astype(int), 0, 200), minlength=201)
    rows = np.nonzero(n > 0.15 * np.percentile(n, 90))[0]
    out, first = [], 0
    for i in range(1, len(rows) + 1):
        if i == len(rows) or (rows[i] - rows[i - 1]) / 192.0 > RAIL:
            lo, hi = rows[first] / 192.0, (rows[i - 1] + 1) / 192.0
            m = (h >= lo) & (h <= hi)
            if m.sum() >= 40 and hi - lo > 0.04:
                # the same across: a garage door's lights stand side by side
                c = np.bincount(np.clip((u[m] * 64).astype(int), 0, 66), minlength=67)
                cols = np.nonzero(c > 0.4 * c.max())[0]
                cut = [0] + [k for k in range(1, len(cols)) if cols[k] - cols[k - 1] > POST * 64] + [len(cols)]
                for k in range(len(cut) - 1):
                    u0, u1 = cols[cut[k]] / 64.0, (cols[cut[k + 1] - 1] + 1) / 64.0
                    s = m & (u >= u0) & (u <= u1)
                    if u1 - u0 < 0.1 or s.sum() < 40:
                        continue
                    q = lambda v: int(min(250, max(0, round(v * 250))))
                    out.append((q(u0), q(u1), q(lo), q(hi), s.sum() / max(1.0, (u1 - u0) * 64 * (hi - lo) * 192)))
            first = i
    return out


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--sheet", default="")
    ap.add_argument("--out", default=os.path.join(panes.HERE, "..", "..", "src", "pzopt", "pzopt", "DoorPanes.java"))
    a = ap.parse_args()
    props = panes.tiledefs()
    want = {}
    for n, p in props.items():
        if "doorTrans" not in p or not ("doorW" in p or "doorN" in p) or n.startswith(("fixtures_doors_fences", "walls_logs")):
            continue
        shut = "W" if "doorW" in p else "N"
        want[n] = shut
        if "GarageDoor" in p:
            continue
        o = panes.shift(n, 2)  # IsoDoor: the open tile is two further
        q = props.get(o, {})
        if "doorW" in q or "doorN" in q:
            continue
        # IsoDoor.getSpriteEdge: a leaf hinged at the far corner opens onto the far edge; a sliding one stays where it is
        want[o] = "E" if shut == "N" and "attachedE" in q else "S" if shut == "W" and "attachedS" in q else "W" if shut == "N" else "N"
    sprites = fb.read_pack(os.path.join(fb.MEDIA, "texturepacks", "Tiles2x.pack"), set(want))
    key = lambda s: (re.sub(r"\d+$", "", s), int(re.search(r"\d+$", s).group()))
    rows, none = [], []
    for n in sorted(want, key=key):
        r = rects(sprites[n], want[n]) if n in sprites else []
        (rows if r else none).append((n, want[n], r) if r else n)
    if a.sheet:
        cols = 16
        sheet = Image.new("RGBA", (128 * cols, 256 * ((len(rows) + cols - 1) // cols)), (60, 90, 60, 255))
        dr = ImageDraw.Draw(sheet)
        for i, (n, e, rs) in enumerate(rows):
            ox, oy = (i % cols) * 128, (i // cols) * 256
            sheet.paste(sprites[n], (ox, oy), sprites[n])
            x0, y0, dx = EDGES[e]
            for r in rs:
                pts = [(ox + x0 + dx * u / 250, oy + y0 + 32 * u / 250 - 192 * h / 250) for u, h in ((r[0], r[2]), (r[1], r[2]), (r[1], r[3]), (r[0], r[3]))]
                dr.polygon(pts, outline=(255, 255, 0, 255))
            dr.text((ox + 2, oy + 2), re.sub("location_|fixtures_|restaurant_", "", n), fill=(255, 255, 0, 255))
            dr.text((ox + 2, oy + 14), e + " " + " ".join(f"{r[4]:.2f}" for r in rs), fill=(255, 255, 255, 255))
        sheet.save(a.sheet)
    with open(a.out, "w") as f:
        f.write("package pzopt;\n\n")
        f.write("/**\n * Generated by harness/glassshatter/doorpanes.py from the game's tile art (Tiles2x.pack, newtiledefinitions.tiles): the glass of\n")
        f.write(" * every door that has some, shut and open (glassShatter). A sprite's value: the edge of its square the leaf stands on ({@link #W}, {@link\n")
        f.write(" * #N}, {@link #E}, {@link #S}), then one rectangle a pane, packed as in PaneArt: along the edge from its north or west corner\n")
        f.write(" * (from, to), up the level (from, to), 8 bits each in 1/250 steps. A door without glass, or slid open, has no entry.\n */\n")
        f.write("final class DoorPanes {\n   private DoorPanes() {\n   }\n\n   static final int W = 0, N = 1, E = 2, S = 3;\n")
        f.write("   private static final java.util.HashMap<String, int[]> DOORS = new java.util.HashMap<>();\n\n")
        f.write("   /** {edge, pane, ...} of a door's sprite as it stands now, null without glass. */\n")
        f.write("   static int[] of(String sprite) {\n      return sprite == null ? null : DOORS.get(sprite);\n   }\n\n")
        f.write("   static java.util.Set<String> names() {\n      return DOORS.keySet();\n   }\n\n")
        f.write("   private static void put(String sprite, int... panes) {\n      DOORS.put(sprite, panes);\n   }\n\n   static {\n")
        for n, e, rs in rows:
            f.write("      put(\"%s\", %s, %s);\n" % (n, e, ", ".join("0x%08x" % (r[0] | r[1] << 8 | r[2] << 16 | r[3] << 24) for r in rs)))
        f.write("   }\n}\n")
    print(f"{len(rows)} door tiles with glass -> {a.out}; without: {', '.join(none)}")


if __name__ == "__main__":
    main()
