#!/usr/bin/env python3
"""Makes the ear filters that pzopt.Sound3D ships (src/media/pzopt/sound3d/ears-*.bin) from a measured set, and checks them.
ears.py <gains.npz of pangains.py> <out dir> kemar=<dir of diffuse32k> ku100=<D1_48K_24bit_256tap_FIR_SOFA.sofa>   (the second needs h5py)

Eleven filter pairs, one per speaker of FMOD's 7.1.4 (no sub). A direction between two speakers is the sum of two filters, and the plain
measured filters comb there (the copies reach the far ear at different times: a hole of 4-5 dB round 3 kHz). So the filters are fitted:
below 1.5 kHz the sum over FMOD's own panning gains should match the measured response (level and time), above it only its level
(the ear does not follow phase there), over all directions on and above the ground at once. Level: the same total power as today's
stereo fold in front, and behind 3 dB less (the fold is 4 dB quieter there).
File: "PZEARS1\\0", int32 rate, speakers (11), taps, then int16 per speaker, tap, ear; little endian, 32767 = 1."""
import glob, os, re, struct, sys
import numpy as np
from scipy.signal import resample_poly
FS, NF, TAPS, LEAD = 32000, 512, 160, 16
fr = np.fft.rfftfreq(NF, 1 / FS)
BANDS = [(200, 800), (800, 2500), (2500, 5000), (5000, 8000), (8000, 15000)]

def kemar(d):
    out = {}
    for f in glob.glob(d + "/elev*/H*a.res"):
        el = int(re.search(r"elev(-?\d+)", f)[1]); az = int(re.search(r"e(\d+)a", os.path.basename(f))[1])
        a = np.fromfile(f, ">i2").reshape(-1, 2) / 32768
        out[(az, el)] = a
        if az not in (0, 180): out[(360 - az, el)] = a[:, ::-1]  # the set is one half of a symmetric head
    return out

def ku100(path):
    import h5py
    h = h5py.File(path, "r"); ir = h["Data.IR"][:]; p = h["SourcePosition"][:]
    out = {(round(-p[k, 0]) % 360, round(p[k, 1])): resample_poly(ir[k].T, 2, 3, axis=0) for k in range(len(p))}
    sym = {}
    for (az, el), a in out.items():  # the two ears averaged: a player's own left / right difference is not this head's
        m = out.get(((360 - az) % 360, el)); sym[(az, el)] = a if m is None else avg(a, m[:, ::-1])
    return sym

def avg(a, b):  # the level averaged, the phase of a
    A, B = np.fft.rfft(a, NF, axis=0), np.fft.rfft(b, NF, axis=0)
    return np.fft.irfft(A / np.maximum(abs(A), 1e-9) * np.sqrt((abs(A) ** 2 + abs(B) ** 2) / 2), NF, axis=0)[:200]

def unit(az, el): a, e = np.radians(az), np.radians(el); return np.array([np.cos(e) * np.cos(a), np.cos(e) * np.sin(a), np.sin(e)])

def spectrum(D, az, el):
    """The measured response at a direction: the nearest three directions, levels averaged, the phase of the nearest with the time between."""
    k = sorted(D, key=lambda q: -unit(*q) @ unit(az, el))[:3]; w = np.array([1 / (1e-3 + np.arccos(min(1, unit(*q) @ unit(az, el)))) for q in k]); w /= w.sum()
    H = [np.fft.rfft(D[q], NF, axis=0) for q in k]
    return H[0] / np.maximum(abs(H[0]), 1e-9) * np.sqrt(sum(a * abs(h) ** 2 for a, h in zip(w, H)))

def smooth(m, octave=1 / 3):
    o = m.copy()
    for i, f in enumerate(fr):
        a = (fr >= f * 2 ** (-octave / 2)) & (fr <= f * 2 ** (octave / 2)); o[i] = np.sqrt((m[a] ** 2).mean())
    return o

def flat(D):
    """The set's mean over all directions taken out (minimum phase): the headphones' own sound is not the head's business."""
    cnt = {}
    for k in D: cnt[k[1]] = cnt.get(k[1], 0) + 1
    s = w = 0
    for k, h in D.items():
        q = (np.cos(np.radians(k[1])) + .02) / cnt[k[1]]; s = s + q * (abs(np.fft.rfft(h, NF, axis=0)) ** 2).mean(1); w += q
    g = 1 / np.maximum(smooth(np.sqrt(s / w)), 1e-6); g /= np.exp(np.log(g[(fr > 300) & (fr < 8000)]).mean()); g = np.clip(g, 10 ** (-12 / 20), 10 ** (12 / 20)); g[fr < 150] = g[fr >= 150][0]
    c = np.fft.ifft(np.log(np.concatenate([g, g[-2:0:-1]]))).real; n = len(c); win = np.zeros(n); win[0] = win[n // 2] = 1; win[1:n // 2] = 2
    return np.exp(np.fft.fft(c * win))[:n // 2 + 1]

def wanted_level(az, el=0):
    """dB of both ears together against the front. Today's fold: 0 in front, -1 at the side, -4.2 behind, +1 at 45 degrees up."""
    a = abs((az + 180) % 360 - 180); return float(np.interp(a, [0, 60, 90, 135, 180], [0, 0, -.5, -2.6, -3])) + el / 45 * 1.8

def behind(az, el):
    """Straight behind 3 dB duller above 4 kHz than the measured head. Front and back are what another head's ears tell apart worst; this is learnt fast."""
    b = max(0, -np.cos(np.radians(az))) * np.cos(np.radians(el)); return 10 ** (-3 * b * np.clip(np.log2(np.maximum(fr, 1) / 2800), 0, 1) / 20)

def power(H):
    """Both ears together, 200 Hz to 12 kHz, every octave counted the same (the game's sounds are strong below, not above)."""
    u = (fr > 200) & (fr < 12000); w = 1 / fr[u]; return ((abs(H[u]) ** 2).sum(1) * w).sum() / w.sum()

def targets(D, dirs):
    eq = flat(D); T = []
    for az, el in dirs:
        H = spectrum(D, az, el) * eq[:, None] * behind(az, el)[:, None]
        p = power(H); T.append(H * np.sqrt(10 ** (wanted_level(az, el) / 10) / p))
    return np.array(T)  # direction, bin, ear

def fit(T, G, dirs):
    G = G / np.sqrt((G[0] ** 2).sum()); use = [i for i in range(12) if i != 3]; G = G[:, use]
    w = np.array([1.0 if el == 0 else .5 for _, el in dirs]); W = np.sqrt(w)[:, None]
    delay = np.exp(-2j * np.pi * fr * LEAD / FS)
    S = np.zeros((11, len(fr), 2), complex); A = np.linalg.solve((G * W).T @ (G * W) + 2e-3 * np.eye(11), (G * W).T)
    for ear in (0, 1):
        for k in range(len(fr)):
            t = T[:, k, ear] * delay[k]
            s = A @ (W[:, 0] * t)
            x = np.clip(np.log2(max(fr[k], 1) / 1500) + .5, 0, 1)  # 0 below ~1.1 kHz: level and time; 1 above ~2.1 kHz: level alone
            if x > 0:
                y = (G @ prev) * np.exp(-2j * np.pi * fr[1] * (LEAD + 8) / FS)  # start from the bin below: the phase runs on, the filter stays short
                for _ in range(30):
                    y = A @ (W[:, 0] * abs(t) * np.exp(1j * np.angle(y))); last = y; y = G @ y
                s = (1 - x) * s + x * last
            S[:, k, ear] = s; prev = s
    return S, use

def impulse(S):
    h = np.fft.irfft(S, NF, axis=1)[:, :TAPS]; win = np.ones(TAPS); win[-32:] = .5 + .5 * np.cos(np.pi * (np.arange(32) + 1) / 33); return h * win[None, :, None]

def bands(P): return np.array([10 * np.log10(P[(fr >= a) & (fr < b)].mean(0) + 1e-12) for a, b in BANDS])
def itd(H):
    g = H[:, 0] * np.conj(H[:, 1]) * (fr < 1500); up = 16; c = np.fft.irfft(np.concatenate([g, np.zeros(NF * up // 2 + 1 - len(g))]), NF * up); w = 40 * up
    c = np.concatenate([c[-w:], c[:w + 1]]); return (int(c.argmax()) - w) / up / FS * 1000
def check(name, S, T, G, dirs, show=True):
    G = G / np.sqrt((G[0] ** 2).sum()); use = [i for i in range(12) if i != 3]; err = []; lev = []; t0 = None; ok = True
    for i, d in enumerate(dirs):
        H = np.tensordot(G[i, use], S, 1); b, bt = bands(abs(H) ** 2), bands(abs(T[i]) ** 2); err.append(abs(b - bt).mean())
        p = 10 * np.log10(power(H)); lev.append(p - wanted_level(*d))
        m = 10 * np.log10((10 ** (b / 10)).mean(1)); t0 = m if t0 is None else t0
        if show and d in ((0, 0), (15, 0), (30, 0), (45, 0), (60, 0), (90, 0), (120, 0), (135, 0), (180, 0), (0, 45), (0, 30), (0, 15), (90, 45), (180, 45)):
            q = m - t0; ild = 10 * np.log10((abs(H[:, 1]) ** 2).sum() / (abs(H[:, 0]) ** 2).sum()); print(f"  {name} {d}: time {-itd(H):.2f} ms ({-itd(T[i]):.2f}), far ear {-ild:.1f} dB, level {p:.1f}, shape against front {np.round(q - q.mean(), 1)}")
    e = np.array(err).reshape(4, 24); l = np.array(lev).reshape(4, 24)
    print(f"{name}: mean error in 5 bands against the measured head, by height 0/15/30/45: {e.mean(1).round(1)}, worst {e.max(1).round(1)}; level off the wanted {l.min():.1f}..{l.max():.1f}")
    return e

if __name__ == "__main__":
    Z = np.load(sys.argv[1]); dirs = [tuple(int(v) for v in x) for x in Z["dirs"]]; G = Z["gains"]; out = sys.argv[2]; src = dict(a.split("=", 1) for a in sys.argv[3:])
    SPK = [(330, 0), (30, 0), (0, 0), None, (270, 0), (90, 0), (210, 0), (150, 0), (315, 45), (45, 45), (225, 45), (135, 45)]
    for name, path in src.items():
        D = (kemar if name == "kemar" else ku100)(path); T = targets(D, dirs)
        plain = targets(D, [p for p in SPK if p]).transpose(0, 1, 2); check(name + " plain", plain, T, G, dirs, False)
        S, use = fit(T, G, dirs); h = impulse(S); full = np.fft.irfft(S, NF, axis=1); print("energy outside the", TAPS, "taps: %.1f dB" % (10 * np.log10(1e-12 + 1 - (h ** 2).sum() / (full ** 2).sum())))
        S2 = np.fft.rfft(h, NF, axis=1); check(name + " fitted", S2, T, G, dirs)
        print("peak", abs(h).max()); q = np.round(np.clip(h, -1, 1) * 32767).astype("<i2"); os.makedirs(out, exist_ok=True)
        open(f"{out}/ears-{name}.bin", "wb").write(b"PZEARS1\0" + struct.pack("<3i", FS, 11, TAPS) + q.tobytes())
