#!/usr/bin/env python3
"""The blind listening test of sound3d: 20 short clips, the same loudness each, in random order: front or behind, level or 45 degrees up.
blind.py <out dir> <bed script: runs tools/sound3d Bed> <work dir>     writes clip-01.wav .. clip-20.wav, answer-sheet.txt and key.txt"""
import os, random, subprocess, sys
import numpy as np
from scipy.io import wavfile
from scipy.signal import resample_poly
out, bed, work = sys.argv[1:4]; os.makedirs(out, exist_ok=True); os.makedirs(work, exist_ok=True)
SOUNDS = ["event:/Object/Window/Smash", "event:/Character/Combat/Armour/Break/Chainmail", "event:/Zombie/Voice/MaleA"]
PLACE = {"F": "0:0", "B": "180:0", "L": "0:0", "A": "0:45"}
r = random.SystemRandom(); todo = [("1", q) for q in "FFFFFBBBBB"] + [("2", q) for q in "LLLLLAAAAA"]
todo = [(k, q, SOUNDS[i % 3]) for i, (k, q) in enumerate(todo)]; one, two = todo[:10], todo[10:]; r.shuffle(one); r.shuffle(two); todo = one + two
clips = {}
for s in SOUNDS:
    w = f"{work}/blind.wav"; subprocess.run([bed, w, "3d", "points", s, "2.2", "5", *["0:0", "180:0", "0:45"] * 8], check=True, stdout=subprocess.DEVNULL)
    raw = open(w, "rb").read(); j = raw.index(b"data"); q = raw[j + 8:]; d = np.frombuffer(q[:len(q) // 12 * 12], np.int16).reshape(-1, 6)[:, :2] / 32768
    for line in open(w + ".txt").read().split("\n")[1:]:
        if not line: continue
        p, t = line.split(); x = d[int(float(t) * 32000):int((float(t) + 2.2) * 32000)]; e = (x ** 2).sum(1); n = np.nonzero(np.convolve(e, np.ones(320), "same") > e.max() * .02)[0]
        if len(n) < 2000: continue  # some takes of an event are silent
        x = x[max(0, n[0] - 320):n[-1] + 3200]; clips.setdefault((s, p), []).append(x / np.sqrt((x ** 2).mean()) * .08)
key = []
for i, (k, q, s) in enumerate(todo, 1):
    c = clips[s, PLACE[q]]; x = c.pop(r.randrange(len(c))); gap = np.zeros((11000, 2)); y = np.concatenate([x, gap] * (3 if len(x) < 40000 else 2)); y = y / max(1, abs(y).max() / .9)
    wavfile.write(f"{out}/clip-{i:02d}.wav", 48000, (np.clip(resample_poly(y, 3, 2, axis=0), -1, 1) * 32767).astype(np.int16)); key.append(f"{i:02d}  {dict(F='front', B='behind', L='level', A='above')[q]}")
open(f"{out}/key.txt", "w").write("Key of the blind test. Do not read before answering.\n" + "\n" * 30 + "\n".join(key) + "\n")
open(f"{out}/answer-sheet.txt", "w").write("""Blind test of the 3D sound. Headphones on, no other sound effects (no "virtual surround" of the headset or the system).
First listen to ../circle2-3D.wav with ../circle2-timeline.txt once or twice, to get used to the ears.
"In front" = up the screen. Every clip has the same loudness; only the colour of the sound differs. Guess when unsure.

Clips 01-10: in FRONT or BEHIND?
""" + "\n".join(f"{i:02d}  ____" for i in range(1, 11)) + """

Clips 11-20: LEVEL with your ears or ABOVE (45 degrees up, in front)?
""" + "\n".join(f"{i:02d}  ____" for i in range(11, 21)) + """

Then compare with key.txt. By guessing one gets about 5 of 10; 8 or more of 10 means you hear it (5 in 100 by luck).
""")
