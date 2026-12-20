#!/usr/bin/env python3
"""FMOD's SFXREVERB against what goes in, by decay time: verb.py <Bed "verb" wav> <marks>"""
import sys, numpy as np
raw = open(sys.argv[1], "rb").read(); j = raw.index(b"data"); q = raw[j + 8:]; d = np.frombuffer(q[:len(q) // 12 * 12], np.int16).reshape(-1, 6) / 32768
dry = None
for line in open(sys.argv[2]):
    n, t = line.split(); t = float(t); x = d[int((t + 4) * 32000):int((t + 5.9) * 32000)]; p = 10 * np.log10((x ** 2).mean(0).sum() + 1e-12)
    if dry is None: dry = p
    print(f"{n:>12}: {p - dry:+.1f} dB, channels {np.round(10 * np.log10((x ** 2).mean(0) + 1e-12) - dry, 1)}, left/right correlation {np.corrcoef(x[:, 0], x[:, 1])[0, 1]:.2f}")
