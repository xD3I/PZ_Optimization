"""The blink (A -> B -> A) detector of the flicker tools: asm (tools/native/px_kernels.S) where the machine has AVX2 and
a compiler, numpy elsewhere, the same result from both (tests/native/parity.py).

    transients(f, t, K)          (n, h, w) frames -> bool mask: the pixel changed by >= t at frame i and came back to within
                                 t // 2 of frame i - 1 in one of the next K frames, staying >= t away until then
    blink(ring, t)               the same for one frame: ring = [base, cur, next...]
    frame_stats(f, trans, g, t)  per frame: transient pixels, pixels changing by >= t to the next, transients per g x g cell

Frames are uint8; signed frames (int16 luma) work too: the asm runs when every value is within 0..255.
"""
import ctypes
import sys
from pathlib import Path

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parent.parent / "tools" / "native"))
import pznative  # noqa: E402

_P = ctypes.c_void_p
_L = ctypes.c_long


def _lib():
    so = pznative.lib("px")
    if so is None or not so.pz_px_ok():
        return None
    so.pz_aba.argtypes = [_P, _L, _P, _L, _L]
    so.pz_transients.argtypes = [_P, _P, _L, _L, _L, _L, _L]
    so.pz_frame_stats.argtypes = [_P, _P, _L, _L, _L, _L, _L, _P, _P, _P]
    return so


def _bytes(a):
    """a as contiguous uint8, or None when its values do not fit."""
    if a.dtype != np.uint8:
        if a.dtype.kind not in "iu" or a.size and (a.min() < 0 or a.max() > 255):
            return None
        a = a.astype(np.uint8)
    return np.ascontiguousarray(a)


def _signed(a):
    return a.astype(np.int16) if a.dtype == np.uint8 else a


def _usable(t, K=1):
    return isinstance(t, (int, np.integer)) and 1 <= t <= 255 and 0 <= K <= 64


def transients(f, t, K):
    so = _lib() if _usable(t, K) else None
    b = _bytes(f) if so else None
    if b is not None:
        out = np.empty(b.shape, np.uint8)
        so.pz_transients(b.ctypes.data, out.ctypes.data, *b.shape, int(t), int(K))
        return out.view(bool)
    return transients_numpy(f, t, K)


def transients_numpy(f, t, K):
    n = f.shape[0]
    trans = np.zeros(f.shape, dtype=bool)
    for i in range(1, n - K):
        trans[i] = blink_numpy([f[j] for j in range(i - 1, i + K + 1)], t)
    return trans


def blink(ring, t):
    so = _lib() if _usable(t, len(ring) - 2) else None
    b = [_bytes(f) for f in ring] if so else [None]
    if all(x is not None for x in b):
        out = np.empty(b[0].shape, np.uint8)
        so.pz_aba((_P * len(b))(*(x.ctypes.data for x in b)), len(b) - 2, out.ctypes.data, out.size, int(t))
        return out.view(bool)
    return blink_numpy(ring, t)


def blink_numpy(ring, t):
    base = _signed(ring[0])
    changed = np.abs(_signed(ring[1]) - base) >= t
    hit = np.zeros_like(changed)
    if changed.any():
        away = changed
        for g in ring[2:]:
            d = np.abs(_signed(g) - base)
            back = d < t // 2
            hit |= away & back
            away = away & ~back & (d >= t)
    return hit


def frame_stats(f, trans, g, t):
    n, h, w = f.shape
    so = _lib() if _usable(t) else None
    b = _bytes(f) if so else None
    if b is not None:
        tr = np.ascontiguousarray(trans)
        per_frame, change = np.zeros(n, np.int64), np.zeros(max(0, n - 1), np.int64)
        cells = np.zeros((n, h // g, w // g), np.int64)
        so.pz_frame_stats(b.ctypes.data, tr.ctypes.data, n, h, w, g, int(t), per_frame.ctypes.data, change.ctypes.data, cells.ctypes.data)
        return per_frame, change, cells
    return frame_stats_numpy(f, trans, g, t)


def frame_stats_numpy(f, trans, g, t):
    n, h, w = f.shape
    per_frame = trans.sum(axis=(1, 2))
    change = np.array([(np.abs(_signed(f[i + 1]) - _signed(f[i])) >= t).sum() for i in range(n - 1)], np.int64)
    gh, gw = h // g, w // g
    cells = trans[:, :gh * g, :gw * g].reshape(n, gh, g, gw, g).sum(axis=(2, 4))
    return per_frame, change, cells
