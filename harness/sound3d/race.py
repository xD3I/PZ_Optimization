#!/usr/bin/env python3
"""How many starts of a Bed "race" run were heard before the engine's units were in: race.py <wav> <marks>"""
import sys, numpy as np
raw = open(sys.argv[1], "rb").read(); j = raw.index(b"data"); q = raw[j + 8:]; d = np.abs(np.frombuffer(q[:len(q) // 12 * 12], np.int16).reshape(-1, 6)).max(1) / 32768
m = [float(x) for x in open(sys.argv[2]).read().split()]; late = []
for t in m:
    x = d[int(t * 32000):int((t + .25) * 32000)]; k = np.nonzero(x > .02)[0]
    if len(k): late.append((k[-1] - k[0]) / 32)
print(f"{len(late)} of {len(m)} starts heard before the units were in; for {np.median(late) if late else 0:.0f} ms (median), {max(late, default=0):.0f} (worst)")
