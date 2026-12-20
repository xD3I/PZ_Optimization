#!/usr/bin/env python3
"""Two Bed "demo" runs (stock, 3d) with every section starting at the same time in both.
demo.py <stock.wav> <stock.txt> <3d.wav> <3d.txt> <out dir>   the .txt is what Bed printed"""
import re, sys, numpy as np
from scipy.io import wavfile
def read(p, t):
    raw = open(p, "rb").read(); j = raw.index(b"data"); q = raw[j + 8:]; d = np.frombuffer(q[:len(q) // 12 * 12], np.int16).reshape(-1, 6)[:, :2]
    m = [(float(x[1]), x[2].strip()) for x in re.finditer(r"^\s*([\d.]+) s  (.*)$", open(t).read(), re.M)]; c = [int(a * 32000) for a, _ in m] + [len(d)]
    return [n for _, n in m], [d[a:b] for a, b in zip(c, c[1:])]
(names, A), (other, B) = read(*sys.argv[1:3]), read(*sys.argv[3:5]); assert names == other
out, t = ([], []), 0; lines = ["circle2-STOCK.wav = the game as it is, circle2-3D.wav = the same with the ear filters. For headphones.", "Each part starts at the same second in both. The glass and the zombie are 5 squares away."]
for n, a, b in zip(names, A, B):
    k = max(len(a), len(b)); lines.append(f"{t / 32000:6.1f} s  {n}"); t += k
    for o, x in zip(out, (a, b)): o.append(np.vstack([x, np.zeros((k - len(x), 2), np.int16)]))
for o, n in zip(out, ("STOCK", "3D")): wavfile.write(f"{sys.argv[5]}/circle2-{n}.wav", 32000, np.vstack(o))
open(f"{sys.argv[5]}/circle2-timeline.txt", "w").write("\n".join(lines) + "\n")
