#!/usr/bin/env python3
"""mc-gen: read pzopt-gen.out (devGenCensus / devGenCheck) of one or more runs.

Per run: first-visit chunks, the World Streamer time of each LoadBrandNew stage (map-data load of the 2x2 block,
generation, basements), noise calls and their estimated time, memo hit rate, the dual check's differing chunks /
squares, and the paired comparison real generation vs the stock reference of the same block (per order: the
reference before / after the real one, to show cache-warmth bias). The '#' summary line: disk loads, foraging, the
game thread's blending / attachments / procedural zombies.

usage: harness/genstats.py <run dir or pzopt-gen.out> [...]
"""
import math
import os
import statistics as st
import sys


def q(v, p):
    v = sorted(v)
    return v[min(len(v) - 1, int(p * len(v)))] if v else float("nan")


def ci95(d):
    if len(d) < 3:
        return float("nan")
    return 1.96 * st.stdev(d) / math.sqrt(len(d))


def one(path):
    if os.path.isdir(path):
        path = os.path.join(path, "pzopt-gen.out")
    rows, summ, hdr = [], None, None
    for line in open(path):
        line = line.rstrip("\n")
        if line.startswith("#"):
            summ = line
            continue
        f = line.split("\t")
        if f[0] == "tMs":
            hdr = f
            continue
        if hdr and len(f) == len(hdr):
            rows.append({k: int(v) for k, v in zip(hdr, f)})
    name = os.path.basename(os.path.dirname(os.path.abspath(path)))
    print(f"== {name}: {len(rows)} first-visit chunks, keys={sorted(set(r['keys'] for r in rows))}")
    if not rows:
        print("  ", summ)
        return
    us = lambda k: [r[k] / 1e3 for r in rows]
    for k in ("binNs", "genNs", "mapNs", "cleanNs", "randomNs", "basementsNs", "noiseEstNs", "totalNs"):
        v = us(k)
        print(f"  {k:12s} sum {sum(v)/1e3:8.1f} ms  mean {st.mean(v):8.1f} us  p50 {q(v,.5):8.1f}  p95 {q(v,.95):8.1f}  max {max(v):8.1f}")
    if "allocGen" in rows[0]:
        for k in ("allocBin", "allocGen"):
            v = [r[k] / 1024 for r in rows]
            print(f"  {k:12s} sum {sum(v)/1024:8.1f} MB  mean {st.mean(v):8.1f} KB  p50 {q(v,.5):8.1f}  max {max(v):8.1f}")
    nm = sum(r["mapChunks"] for r in rows)
    nr = sum(r["randomChunks"] for r in rows)
    calls = [r["noiseCalls"] for r in rows]
    print(f"  chunks generated: map {nm}, procedural {nr} ({(nm+nr)/len(rows):.2f} per first-visit chunk); noise calls per first-visit chunk mean {st.mean(calls):.0f}")
    est = sum(r["noiseEstNs"] for r in rows)
    c = sum(calls)
    if c:
        print(f"  noise: {est/c:.0f} ns per getBiome/getMapBiome call (sampled 1/16, incl. memo); {100*est/max(1,sum(r['genNs'] for r in rows)):.1f} % of generation")
    if rows[-1]["memoHits"] >= 0:
        h, m = rows[-1]["memoHits"], rows[-1]["memoMisses"]
        print(f"  memo: hits {h}, misses {m}, hit rate {100*h/max(1,h+m):.1f} %")
    idx = {}
    for r in rows:
        idx.setdefault(r["idx"], []).append(r["genNs"] / 1e3)
    print("  genNs by target index (0..3, stock order):", ", ".join(f"{k}: n={len(v)} mean {st.mean(v):.0f} us" for k, v in sorted(idx.items())))
    chk = [r for r in rows if r["checkStockNs"] > 0]
    if chk:
        dch = sum(1 for r in chk if r["diffSquares"] > 0 or r["diffChunk"] > 0)
        print(f"  dual check: {len(chk)} chunks, {dch} differing, squares {sum(r['diffSquares'] for r in chk)}, chunk fields {sum(r['diffChunk'] for r in chk)}")
        for order in (0, 1, None):
            sel = [r for r in chk if order is None or r["checkOrder"] == order]
            if not sel:
                continue
            real = [r["genNs"] / 1e3 for r in sel]
            ref = [r["checkStockNs"] / 1e3 for r in sel]
            d = [a - b for a, b in zip(real, ref)]
            lab = {0: "ref first", 1: "ref after", None: "all"}[order]
            print(f"  paired [{lab:9s}] n={len(sel)}: real mean {st.mean(real):7.1f} us (p50 {q(real,.5):6.1f}), stock mean {st.mean(ref):7.1f} us (p50 {q(ref,.5):6.1f}); "
                  f"diff {st.mean(d):+7.1f} +- {ci95(d):.1f} us ({100*sum(real)/sum(ref)-100:+.1f} %), median ratio {q([a/b for a,b in zip(real,ref) if b>0],.5):.3f}")
        keys = sorted(set(r["keys"] for r in chk))
        if len(keys) > 1:
            names = {1: "skipLater", 2: "noiseMemo", 4: "regexCache", 8: "fastSimplex"}
            for k in keys:
                sel = [r for r in chk if r["keys"] == k]
                real = [r["genNs"] / 1e3 for r in sel]
                ref = [r["checkStockNs"] / 1e3 for r in sel]
                d = [a - b for a, b in zip(real, ref)]
                lab = "+".join(v for b, v in names.items() if k & b) or "none"
                print(f"  variant {lab:42s} n={len(sel):4d}: real {st.mean(real):7.1f} us vs stock {st.mean(ref):7.1f} us; diff {st.mean(d):+7.1f} +- {ci95(d):5.1f} us "
                      f"({100*sum(real)/sum(ref)-100:+.1f} %), median ratio {q([a/b for a,b in zip(real,ref) if b>0],.5):.3f}, alloc {st.mean([r.get('allocGen',0) for r in sel])/1024:.0f} KB")
    if summ:
        print("  " + summ[2:])


for p in sys.argv[1:]:
    one(p)
