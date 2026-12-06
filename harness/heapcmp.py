#!/usr/bin/env python3
"""Compare the heap census of two runs (mc-ferrite, 2026-12-05).

    harness/heapcmp.py <run A> <run B> [--top N] [--points preworld,worldready,routestart,routeend]

Reads pzopt-heap-<point>.out (pzopt.HeapCensus, key devHeapCensus) of both runs and prints per point: live heap after
the census's full GC, RSS, world counts, the ferrite counter lines, and the classes whose bytes moved most (B - A).
"""
import os
import re
import sys


def read(run, point):
    p = os.path.join(run, "pzopt-heap-%s.out" % point)
    if not os.path.exists(p):
        return None
    kv, histo = {}, {}
    in_histo = False
    with open(p, errors="replace") as f:
        for line in f:
            line = line.rstrip("\n")
            if line.startswith("== histogram"):
                in_histo = True
                continue
            if in_histo:
                m = re.match(r"\s*\d+:\s+(\d+)\s+(\d+)\s+(\S+)", line)
                if m:
                    histo[m.group(3)] = (int(m.group(1)), int(m.group(2)))
                elif line.startswith("Total"):
                    parts = line.split()
                    histo["(total)"] = (int(parts[1]), int(parts[2]))
                continue
            if "=" in line:
                k, v = line.split("=", 1)
                kv[k.strip()] = v.strip()
            elif ":" in line and line.startswith("after_gc.proc."):
                k, v = line.split(":", 1)
                kv[k.strip()] = v.strip()
    return kv, histo


def num(s):
    m = re.match(r"\s*(-?[\d.]+)", s or "")
    return float(m.group(1)) if m else float("nan")


def main():
    args = sys.argv[1:]
    top = 15
    points = ["preworld", "worldready", "routestart", "routeend"]
    if "--top" in args:
        i = args.index("--top")
        top = int(args[i + 1])
        del args[i:i + 2]
    if "--points" in args:
        i = args.index("--points")
        points = args[i + 1].split(",")
        del args[i:i + 2]
    a, b = args[0], args[1]
    print("A = %s\nB = %s" % (os.path.basename(a.rstrip("/")), os.path.basename(b.rstrip("/"))))
    for pt in points:
        ra, rb = read(a, pt), read(b, pt)
        if ra is None or rb is None:
            print("\n== %s: missing in %s" % (pt, "A" if ra is None else "B"))
            continue
        (ka, ha), (kb, hb) = ra, rb
        print("\n== %s" % pt)
        for key, label in (("after_gc.heap_used_mb", "live heap MB"), ("after_gc.proc.VmRSS", "RSS kB"),
                           ("world.squares", "squares"), ("world.objects", "objects"), ("world.chunks", "chunks")):
            va, vb = num(ka.get(key)), num(kb.get(key))
            print("  %-14s A %12.1f  B %12.1f  B-A %+12.1f" % (label, va, vb, vb - va))
        for key in ("ferrite.keyframe_share", "ferrite.slot_keys"):
            if key in ka or key in kb:
                print("  %s A: %s\n  %s B: %s" % (key, ka.get(key, "-"), key, kb.get(key, "-")))
        names = set(ha) | set(hb)
        rows = []
        for n in names:
            ia, ba = ha.get(n, (0, 0))
            ib, bb = hb.get(n, (0, 0))
            rows.append((bb - ba, ib - ia, n, ba, bb, ia, ib))
        rows.sort(key=lambda r: abs(r[0]), reverse=True)
        print("  %-60s %10s %10s %10s %12s" % ("class (histogram, live after full GC)", "A MB", "B MB", "B-A MB", "B-A count"))
        for d, di, n, ba, bb, ia, ib in rows[:top]:
            print("  %-60s %10.1f %10.1f %+10.1f %+12d" % (n[:60], ba / 1048576, bb / 1048576, d / 1048576, di))


if __name__ == "__main__":
    main()
