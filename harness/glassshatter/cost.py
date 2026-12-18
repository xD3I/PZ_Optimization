#!/usr/bin/env python3
"""glass_rig=cost: the phases' lines summed per window count, feature on and off, with the overlay's GPU time of the same seconds.
usage: cost.py <run dir>"""
import re, sys, statistics as st
d = sys.argv[1]; text = open(d + "/console.txt", errors="replace").read()
rows = [dict(x.split("=", 1) for x in l.split()) for l in re.findall(r"harness: glass: cost (windows=.*)", text)]
ov = []
try:
    L = open(d + "/pzopt-overlay.out").read().splitlines(); h = next(i for i, l in enumerate(L) if "epoch_ms" in l); names = L[h].split(",")
    for l in L[h + 1:]:
        v = l.split(",")
        if len(v) == len(names): ov.append(dict(zip(names, v)))
except (OSError, StopIteration): pass
col = next((c for c in ("gpu_ms", "gpu_time", "gputime") if ov and c in ov[0]), None)
fr = next((c for c in ("frametime", "frame_ms") if ov and c in ov[0]), None)
if ov and not col: print("overlay columns:", list(ov[0]))
print(f"{'windows':>7} {'':4} {'phases':>6} {'frames':>7} {'mean ms':>8} {'game thread us/frame':>21} {'made us':>8} {'shards':>7} {'gpu ms':>7} {'p99 ms':>7}")
for n in sorted({int(r["windows"]) for r in rows}):
    for f in ("off", "on"):
        g = [r for r in rows if int(r["windows"]) == n and r["feature"] == f]
        if not g: continue
        fs = sum(int(r["frames"]) for r in g); w = lambda k: sum(float(r[k]) * int(r["frames"]) for r in g) / fs
        s = [o for r in g for o in ov if int(r["from_epoch_ms"]) <= float(o["epoch_ms"]) <= int(r["to_epoch_ms"])]
        gp = st.mean(float(o[col]) for o in s) if s and col else float("nan")
        ft = sorted(float(o[fr]) for o in s) if s and fr else []
        print(f"{n:>7} {f:4} {len(g):>6} {fs:>7} {w('mean_ms'):>8.3f} {w('glass_us_frame'):>21.2f} {sum(float(r['made_us']) for r in g) / len(g):>8.0f} {max(int(r['shards']) for r in g):>7} {gp:>7.3f} {ft[int(len(ft) * 0.99)] if ft else float('nan'):>7.2f}")
sec = {}
try:
    for l in open(d + "/pzopt-gpusections.out"):  # instrument=true, gpuSections=true: begin_cpu_ns name gpu_ns
        v = l.split()
        if len(v) >= 3 and v[1].startswith("glass"): sec.setdefault(v[1], []).append(int(v[2]) / 1e3)
except OSError: pass
for k, v in sorted(sec.items()): v.sort(); print(f"gpu section {k}: {len(v)} frames, mean {st.mean(v):.2f} us, median {v[len(v) // 2]:.2f}, p99 {v[int(len(v) * 0.99)]:.2f}")
