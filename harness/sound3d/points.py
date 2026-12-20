#!/usr/bin/env python3
"""Reads the wav of a Bed "points" run (tools/sound3d) and prints per position: level of each ear, time between the ears, shape against the first position.
points.py <stock.wav> <3d.wav>"""
import sys, numpy as np
def read(p):
    raw = open(p, "rb").read(); j = raw.index(b"data"); q = raw[j + 8:]; q = q[:len(q) // 12 * 12]; d = np.frombuffer(q, np.int16).reshape(-1, 6) / 32768
    L = open(p + ".txt").read().split("\n")[1:]; return d, [(l.split()[0], float(l.split()[1])) for l in L if l]
BANDS = [(200, 800), (800, 2500), (2500, 5000), (5000, 8000), (8000, 15000)]
def bands(q):
    f = np.abs(np.fft.rfft(q)) ** 2; k = np.fft.rfftfreq(len(q), 1 / 32000); return np.array([10 * np.log10(f[(k >= a) & (k < b)].mean() + 1e-12) for a, b in BANDS])
def itd(d):
    n = len(d); L = np.fft.rfft(d[:, 0], 2 * n); R = np.fft.rfft(d[:, 1], 2 * n); fr = np.fft.rfftfreq(2 * n, 1 / 32000); G = L * np.conj(R); G[fr > 1500] = 0
    up = 8; c = np.fft.irfft(np.concatenate([G, np.zeros(n * up + 1 - len(G))]), 2 * n * up); w = 40 * up; c = np.concatenate([c[-w:], c[:w + 1]]); return (int(c.argmax()) - w) / up / 32.
out = {}
# one window for both files: their pauses between two places differ, and silence in the window reads as a lower level
SPAN = min(b[1] - a[1] for p in sys.argv[1:] for m in [read(p)[1]] for a, b in zip(m, m[1:]))
for name, p in zip(("stock", "3d"), sys.argv[1:]):
    d, marks = read(p); base = None
    for i, (pos, t) in enumerate(marks):
        e = t + SPAN - .55
        x = d[int((t + .35) * 32000):int(e * 32000)]; y = x[:, :2] + 1e-9; b = (bands(y[:, 0]) + bands(y[:, 1])) / 2; base = b if base is None else base
        l, r = 10 * np.log10((y ** 2).mean(0) + 1e-12); tot = 10 * np.log10((y ** 2).sum(1).mean() + 1e-12); out[name, i] = tot; s = b - base
        print(f"{name:5} {pos:>9}: L {l:6.1f} R {r:6.1f} both {tot:6.1f} dB{'' if name == 'stock' else ' (%+.1f to stock)' % (tot - out['stock', i])}, time {itd(y):+.2f} ms, shape {np.round(s - s.mean(), 1)}, other channels {10 * np.log10((x[:, 2:] ** 2).mean() + 1e-12):.0f} dB, peak {np.abs(y).max():.2f}")
