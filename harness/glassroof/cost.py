#!/usr/bin/env python3
"""GPU sections of a run whose names hold PATTERN: count, mean, median, p99 in us, the last 9 s. usage: cost.py RUN [PATTERN]"""
import sys, re, collections, statistics as st
rows = [r for r in (l.split() for l in open(sys.argv[1] + "/pzopt-gpusections.out") if l[0] != "#") if len(r) == 4]
pat = re.compile(sys.argv[2] if len(sys.argv) > 2 else "liquid|roofDrips"); end = int(rows[-1][0]); d = collections.defaultdict(list); c = collections.defaultdict(list)
for t, n, g, k in rows:
    if pat.search(n) and end - int(t) < 9e9: d[n].append(int(g) / 1e3); c[n].append(int(k) / 1e3)
for n in sorted(d): v = sorted(d[n]); print("%-26s %6d  mean %7.2f  median %7.2f  p99 %7.2f   cpu median %5.1f" % (n, len(v), st.mean(v), st.median(v), v[int(len(v) * .99)], st.median(c[n])))
