#!/usr/bin/env python3
"""Level-of-detail census of a run (pzopt.LodCensus, `--prop devLodCensus=true`): what the far-LoD work attacks.

    harness/lod.py <run-dir-or-label> [...] [--window route|load|all] [--by zoom|time] [--bin S]

Reads <run>/pzopt-lod.out (one row per census window: on-screen chunk-level textures, their texels against the screen
pixels they cover, the live chunk-texture memory, and the holes by kind as chunks whose ground diamond's centre is in view),
pzopt-bench.out (the route window) and, when the run had `--prop gpuSections=true`, pzopt-gpusections.out (GPU time per
section, aligned by the census rows' nanoTime column).

Hole kinds: bake = a loaded chunk's ground texture on screen with nothing drawn (never baked / deferred); upper = the same
for a higher level pair; unlit = a loaded chunk the renderer skips (lighting never done); unloaded = a chunk in view inside
the chunk grid that is not loaded; beyond = a chunk in view outside the chunk grid. `share` is the part of the view those
chunks' ground diamonds cover; `filled` is how many of them an impostor was drawn for (lodImpostors).

--window route (default) = route start to route end; load = the first census row to route start; all = every row.
--by zoom groups the rows by the camera zoom (a zoom-cycle run), --by time by --bin seconds since the window's start.
"""
import argparse
import sys
from collections import defaultdict
from pathlib import Path

KINDS = ["bake", "upper", "unlit", "unloaded", "beyond"]


def find(run):
    p = Path(run)
    if p.is_dir():
        return p
    base = Path(__file__).resolve().parent / "runs"
    c = sorted(base.glob(run + "-2*")) or sorted(base.glob(run + "*"))
    if not c:
        sys.exit(f"no run {run}")
    return c[-1]


def rows(run):
    f = run / "pzopt-lod.out"
    if not f.exists():
        sys.exit(f"{run.name}: no pzopt-lod.out (run with --prop devLodCensus=true)")
    cols, out = None, []
    for line in f.read_text().splitlines():
        if line.startswith("#"):
            cols = line[1:].split()
            continue
        v = line.split()
        if cols and len(v) == len(cols):
            out.append({c: float(x) for c, x in zip(cols, v)})
    return out


def sections(run):
    """[(begin_ns, name, gpu_ns)] of pzopt-gpusections.out."""
    f = run / "pzopt-gpusections.out"
    out = []
    if f.exists():
        for line in f.read_text().splitlines():
            if line.startswith("#"):
                continue
            v = line.split()
            if len(v) >= 3:
                out.append((int(v[0]), v[1], int(v[2])))
    return out


def mean(xs):
    return sum(xs) / len(xs) if xs else 0.0


ap = argparse.ArgumentParser()
ap.add_argument("runs", nargs="+")
ap.add_argument("--window", default="route", choices=["route", "load", "all"])
ap.add_argument("--by", default="zoom", choices=["zoom", "time"])
ap.add_argument("--bin", type=float, default=5.0)
ap.add_argument("--sections", default="composite,bake,bake.end,bake.lod,bake.lod.end,chunks,lod,lod.capture")
a = ap.parse_args()

for r in a.runs:
    run = find(r)
    rs = rows(run)
    kv = {}
    b = run / "pzopt-bench.out"
    if b.exists():
        kv = dict(l.split("=", 1) for l in b.read_text().splitlines() if "=" in l)
    t0 = float(kv.get("route_start_epoch_ms", 0))
    t1 = float(kv.get("route_end_epoch_ms", 9e18))
    if a.window == "route":
        sel = [x for x in rs if t0 <= x["epoch_ms"] <= t1]
    elif a.window == "load":
        sel = [x for x in rs if x["epoch_ms"] < t0]
    else:
        sel = rs
    if not sel:
        print(f"{run.name}: no census rows in the {a.window} window ({len(rs)} rows in all)")
        continue
    start = sel[0]["epoch_ms"]
    span = (sel[-1]["epoch_ms"] - start) / 1000.0
    print(f"{run.name}: {a.window} window, {len(sel)} rows over {span:.1f} s, screen {int(sel[0]['screen_w'])}x{int(sel[0]['screen_h'])},"
          f" grid {int(sel[0]['grid'])} chunks, resolution={kv.get('resolution', '?')}")
    secs = sections(run)
    want = [s for s in a.sections.split(",") if s]
    has_ns = "nano_ns" in sel[0]

    def keyof(x):
        return f"{x['zoom']:.2f}" if a.by == "zoom" else f"{int((x['epoch_ms'] - start) / 1000.0 / a.bin) * a.bin:5.0f}s"

    groups = defaultdict(list)
    for i, x in enumerate(sel):
        groups[keyof(x)].append(i)
    hdr = (f"{'group':>7} {'rows':>4} {'fps':>5} {'tex':>6} {'texelM':>7} {'covMpx':>7} {'overdr':>6} {'tex/px':>6} {'liveMiB':>7} {'storeMiB':>8}"
           f" {'bakes/s':>7} {'view':>5}")
    for k in KINDS:
        hdr += f" {k[:6] + '%':>8}"
    hdr += f" {'filled':>6} {'impost':>6}"
    for s in want:
        hdr += f" {s[:11]:>11}"
    print(hdr)
    order = sorted(groups) if a.by == "time" else sorted(groups, key=float)
    for g in order:
        idx = groups[g]
        xs = [sel[i] for i in idx]
        frames = sum(x["frames"] for x in xs)
        # the time the rows of this group cover: each row closes a window that began at the previous row
        dur = 0.0
        bakes = 0.0
        gsec = defaultdict(float)
        for i in idx:
            j = rs.index(sel[i])
            if j == 0:
                continue
            prev = rs[j - 1]
            dur += (sel[i]["epoch_ms"] - prev["epoch_ms"]) / 1000.0
            bakes += sel[i]["bakes_total"] - prev["bakes_total"]
            if has_ns and secs:
                lo, hi = prev["nano_ns"], sel[i]["nano_ns"]
                for (bn, name, gn) in secs:
                    if lo <= bn < hi:
                        gsec[name] += gn
        w = lambda c: sum(x[c] * x["frames"] for x in xs) / max(1.0, frames)
        line = (f"{g:>7} {len(xs):>4} {frames / dur if dur else 0:>5.0f} {w('tex'):>6.1f} {w('texels_M'):>7.1f} {w('cover_Mpx'):>7.1f} {w('overdraw'):>6.2f}"
                f" {w('texels_per_px'):>6.2f} {max(x['live_MiB'] for x in xs):>7.0f} {max(x['store_MiB'] for x in xs):>8.0f}"
                f" {bakes / dur if dur else 0:>7.0f} {w('view_centres'):>5.0f}")
        filled = 0.0
        for k in KINDS:
            line += f" {w(k + '_share_pct'):>8.2f}"
            filled += w(k + "_filled")
        line += f" {filled:>6.1f} {w('impostors'):>6.1f}"
        for s in want:
            line += f" {gsec.get(s, 0.0) / 1000.0 / frames if frames else 0:>11.1f}"
        print(line)
    # hole time over the window: the seconds with any hole of a kind, and the mean share while there is one
    print("  holes over the window (share of the view, frame-weighted):")
    tot = sum(x["frames"] for x in sel)
    for k in KINDS:
        withh = [x for x in sel if x[k + "_max"] > 0]
        sec = 0.0
        for x in withh:
            j = rs.index(x)
            if j:
                sec += (x["epoch_ms"] - rs[j - 1]["epoch_ms"]) / 1000.0
        m = sum(x[k + "_share_pct"] * x["frames"] for x in sel) / max(1.0, tot)
        peak = max((x[k + "_max"] for x in sel), default=0)
        peak_share = max((x[k + "_max"] * 26214400.0 / (x["screen_w"] * x["screen_h"] * x["zoom"] ** 2) for x in sel), default=0)
        fill = sum(x[k + "_filled"] * x["frames"] for x in sel) / max(1.0, tot)
        cen = sum(x[k + "_centres"] * x["frames"] for x in sel) / max(1.0, tot)
        print(f"    {k:>8}: mean {m:6.3f} % of the view ({cen:6.2f} chunks), windows with one {sec:5.1f} s of {span:.1f} s,"
              f" worst frame {int(peak)} chunks = {peak_share:5.2f} %, impostor-filled {fill:6.2f} chunks/frame")
    # hole lives (cumulative histograms: the window's are the difference of its last and the row before its first)
    last = sel[-1]
    j0 = rs.index(sel[0])
    first = rs[j0 - 1] if j0 else None
    edges = [c[len("bake_lt"):] for c in last if c.startswith("bake_lt")]
    print("  hole lives in the window (first frame seen to last frame seen), counts by upper bound in ms: " + " ".join("<" + e for e in edges))
    for k in KINDS:
        n = last[k + "_lives"] - (first[k + "_lives"] if first else 0)
        ms = last[k + "_life_ms"] - (first[k + "_life_ms"] if first else 0)
        h = [int(last[f"{k}_lt{e}"] - (first[f"{k}_lt{e}"] if first else 0)) for e in edges]
        print(f"    {k:>8}: {int(n):6d} lives, mean {ms / n if n else 0:7.1f} ms, total {ms / 1000.0:7.1f} chunk-seconds | " + " ".join(f"{c}" for c in h))
