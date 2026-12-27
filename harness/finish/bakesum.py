#!/usr/bin/env python3
"""What the chunk bakes of runs were for (pzopt-bakes.out): bakes per reason, the dirty bits, distinct textures, and how often one texture
was baked again within a second. Usage: bakesum.py <run>..."""
import collections, sys
for run in sys.argv[1:]:
    bits, last, again, per = collections.Counter(), {}, collections.Counter(), collections.Counter()
    for l in open(run + "/pzopt-bakes.out"):
        p = l.split()
        if not p or p[0] == "#" or p[0] == "t":
            continue
        if p[0] == "b":
            k = tuple(p[2:5]); ns = int(p[1]); f = int(p[5])
            for i in range(32):
                if f >> i & 1: bits[i] += 1
            per[k] += 1
            if k in last and ns - last[k][0] < 1e9: again[(last[k][1], f)] += 1
            last[k] = (ns, f)
    t = sum(per.values())
    print(run.split("/")[-1], "bakes", t, "textures", len(per), "a texture %.2f" % (t / max(1, len(per))))
    print("   bits", {1 << k: v for k, v in bits.most_common(12)})
    print("   again within 1 s, (bits before, bits now): n", [(k, v) for k, v in again.most_common(8)])
