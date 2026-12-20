#!/usr/bin/env python3
"""pzopt-mix.out of a devSoundMeter run: FMOD's own CPU use, level, peaks and dropouts, per turn of devSound3dAlternate and per place of sound_scene.
mix.py <run dir>    a dropout = the finished samples fall behind the wall clock by more than 30 ms within a second"""
import re, sys
import numpy as np
R = sys.argv[1]; L = open(R + "/pzopt-mix.out").read().split("\n"); print(L[0]); cols = None; rows = []
for l in L[1:]:
    if l.startswith("#") or not l: continue
    if l.startswith("epoch"): cols = l.split(","); continue
    q = l.split(",")
    if cols and len(q) == len(cols): rows.append([float(x) for x in q])
a = np.array(rows); c = {n: a[:, i] for i, n in enumerate(cols)}; rate = int(re.search(r"mix (\d+) Hz", L[0])[1])
log = open(R + "/console.txt", errors="replace").read()
def marks(p): return [(m[1], int(m[2])) for m in re.finditer(p, log)]
turns = marks(r"sound3d: turn (game|3d) epoch_ms=(\d+)"); places = marks(r"sound scene: ([A-Z ,]+) epoch_ms=(\d+)"); e = c["epoch_ms"]
db = lambda x: 20 * np.log10(max(float(x), 1e-6))
def line(n, k):
    if k.sum() < 5: return
    d = {i: c[i][k] for i in c}; wall = np.diff(d["nano_ms"]); s = np.diff(d["samples"]) / rate * 1000; ok = wall < 500
    print(f"{n:34} {(d['nano_ms'][-1] - d['nano_ms'][0]) / 1000:5.1f} s  mix {d['cpu_mix'].mean():5.2f} % (worst {d['cpu_mix'].max():5.2f}), update {d['cpu_update'].mean():5.2f} %, conv {d['cpu_conv'].mean():5.2f} %  "
          f"rms L {db(np.sqrt((d['rms_l'] ** 2).mean())):6.1f} R {db(np.sqrt((d['rms_r'] ** 2).mean())):6.1f} dB, peak {db(max(d['peak_l'].max(), d['peak_r'].max())):5.1f} dB, other ch {db(d['peak_other'].max()):5.0f}, voices {d['real'].mean():.0f} of {d['voices'].mean():.0f}, samples / wall {s[ok].sum() / wall[ok].sum():.4f}")
def part(a, b): return (e >= a) & (e < b)
end = e[-1] + 1
for i, (n, t) in enumerate(turns): line("turn " + n, part(t + 1000, turns[i + 1][1] if i + 1 < len(turns) else end))
turn = lambda t: ([n for n, q in turns if q <= t + 50] or ["game"])[-1]
for i, (n, t) in enumerate(places): line(f"  {turn(t):4} {n}", part(t + 250, places[i + 1][1] if i + 1 < len(places) else end))
run = e >= (turns[0][1] if turns else e[0]); n = c["nano_ms"][run]; lag = (n - n[0]) - (c["samples"][run] - c["samples"][run][0]) / rate * 1000
j = np.minimum(np.searchsorted(n, n + 1000), len(n) - 1); g = lag[j] - lag
print(f"lag of the samples to the wall clock: {lag.min():.0f}..{lag.max():.0f} ms, worst change within a second {g.max():.0f} ms, seconds over 30 ms {len(set((n[g > 30] // 1000).astype(int)))}; lines with a peak at 0 dB or above {(np.maximum(c['peak_l'], c['peak_r'])[run] >= 1).sum()}")
