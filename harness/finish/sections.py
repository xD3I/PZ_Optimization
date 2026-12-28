#!/usr/bin/env python3
"""Mean / median GPU microseconds of every section of a run (pzopt-gpusections.out). Usage: sections.py <run> [names...]"""
import collections, statistics as s, sys
c = collections.defaultdict(list)
for l in open(sys.argv[1] + "/pzopt-gpusections.out"):
    p = l.split()
    if len(p) >= 3 and p[2].isdigit():
        c[p[1]].append(int(p[2]) / 1000)
for k, v in sorted(c.items(), key=lambda x: -sum(x[1])):
    if len(sys.argv) < 3 or k in sys.argv[2:]:
        print("%-18s n=%6d mean %7.1f median %7.1f" % (k, len(v), s.mean(v), s.median(v)))
