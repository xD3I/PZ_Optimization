#!/usr/bin/env python3
"""Generate src/pzopt/pzopt/GroundTracksGlsl.java from the .glsl files here (the rig reads the same files).
usage: glsl2java.py   (run after editing gt_*.glsl; the Java is committed, the build does not need Python)"""
import os, re
HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.join(HERE, "../../../src/pzopt/pzopt/GroundTracksGlsl.java")

def lit(text):
    lines = text.rstrip("\n").split("\n")
    out = []
    for ln in lines:
        out.append('      "' + ln.replace("\\", "\\\\").replace('"', '\\"') + '"')
    return "String.join(\"\\n\",\n" + ",\n".join(out) + ")"

def read(n):
    return open(os.path.join(HERE, n)).read()

bake = read("gt_bake.glsl")
vi, fi = bake.index("//#VERT"), bake.index("//#FRAG")
consts = {
    "RULES": read("gt_rules.glsl"),
    "LOOK": read("gt_look.glsl"),
    "CS": read("gt_cs.glsl"),
    "BAKE_VERT": bake[vi + len("//#VERT\n"):fi],
    "BAKE_FRAG": bake[fi + len("//#FRAG\n"):],
}
# only these constants are replaced: RT_FRAG (the per-frame pass) lives in the Java file alone
src = open(OUT).read()
for k, v in consts.items():
    a = src.index("   static final String %s = " % k)
    e = src.index('");\n', a) + 4
    src = src[:a] + "   static final String %s = %s;\n" % (k, lit(v)) + src[e:]
open(OUT, "w").write(src)
print("wrote", OUT, sum(len(v) for v in consts.values()), "chars")
