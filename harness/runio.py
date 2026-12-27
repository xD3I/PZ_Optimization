"""Fast readers and writers for the big text files of a run (pzopt-overlay.out, pzopt-pacing.out, present.txt,
pzopt-gpusections.out, pzopt-gtab.out, capture/frames.rgba ...), native through tools/native/pzrun.cpp.

Every function returns None (or raises Fallback, where it says so) when there is no native library here or the input is
not plain (cut binary rubbish, "nan", a carriage return): the caller then runs its own Python, whose result is the same.
tests/native/parity.py runs both.
"""
import ctypes
import math
import os
import sys
from array import array
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent / "tools" / "native"))
import pznative  # noqa: E402

NAN = float("nan")
NULL = -(1 << 63)  # an int64 column's missing value
_so = None
_D, _I, _P = ctypes.c_double, ctypes.c_int64, ctypes.c_void_p


def lib():
    """The library, or None."""
    global _so
    if _so is None:
        _so = pznative.lib("pzrun") or False
        if _so:
            ip = ctypes.POINTER(_I)
            for name, res, args in (
                    ("pzr_free", None, [_P]), ("pzr_table_free", None, [_P]),
                    ("pzr_table", _P, [ctypes.c_char_p, ctypes.c_char_p, ctypes.c_char, ctypes.c_int, ctypes.c_int]),
                    ("pzr_info", _I, [_P, ctypes.c_int]), ("pzr_text", ctypes.c_char_p, [_P, ctypes.c_int]),
                    ("pzr_col", _P, [_P, ctypes.c_int, ip, ip]), ("pzr_ints", _I, [_P, ctypes.c_int, _P]),
                    ("pzr_sorted", _I, [_P, _I, _D, _P]), ("pzr_divide", None, [_P, _I, _D, _P]),
                    ("pzr_exact", _I, [_P, _I, _D, ctypes.c_int, _P, _P]),
                    ("pzr_copy", _P, [ctypes.c_char_p, _P, _I, _D, _D, ctypes.c_char_p, _P, _P, ip]),
                    ("pzr_repr", _P, [_P, _I, ip]), ("pzr_sections", _P, [ctypes.c_char_p, ctypes.c_char_p, ctypes.c_int, ip]),
                    ("pzr_jumps", ctypes.c_float, [ctypes.c_char_p] + [_I] * 7 + [_P])):
                f = getattr(_so, name)
                f.restype, f.argtypes = res, args
    return _so or None


def _take(ptr, n):
    """The bytes of a result, which is freed."""
    if not ptr:
        return None
    b = ctypes.string_at(ptr, n.value)
    _so.pzr_free(ptr)
    return b


def _addr(a):
    return a.buffer_info()[0]


class Table:
    """The numeric rows of a file. col(i): (array of float with NaN for a cell that is no number, how many of those, how many
    cells are not whole numbers). ints(i): the column as array of int64, None unless every cell is a whole number."""

    def __init__(self, so, t):
        self._so, self._t = so, t
        self.rows, self.ncol, self.ragged, self.cut, self.skipped = (so.pzr_info(t, k) for k in range(5))
        self.header = so.pzr_text(t, 0).decode("ascii")

    def notes(self):
        """[(rows before it, the line)] of the lines that start with #; -1: a line before the header."""
        out = []
        for ln in self._so.pzr_text(self._t, 1).decode("ascii").splitlines():
            n, _, text = ln.partition(" ")
            out.append((int(n), text))
        return out

    def col(self, i):
        miss, real = _I(), _I()
        p = self._so.pzr_col(self._t, i, ctypes.byref(miss), ctypes.byref(real))
        a = array("d")
        if self.rows > 0:
            a.frombytes(ctypes.string_at(p, self.rows * 8))
        return a, miss.value, real.value

    def ints(self, i):
        a = array("q", bytes(8 * max(0, self.rows)))
        return a if self._so.pzr_ints(self._t, i, _addr(a)) else None

    def __del__(self):
        if self._t:
            self._so.pzr_table_free(self._t)
            self._t = None


def table(path, header=None, sep=None, least=1, keep=0):
    """sep None = blanks (str.split()). header: the table starts after the first line that starts with it. Rows with fewer
    than `least` cells (-1: than the header) are skipped, the first `keep` cells are kept (0: all of the header / first row)."""
    so = lib()
    if not so:
        return None
    t = so.pzr_table(os.fsencode(path), header.encode() if header else None, sep.encode() if sep else b"\0", least, keep)
    if not t:
        return None
    t = Table(so, t)
    return t if t.rows >= 0 else None


def sorted_values(a, lo, hi, scale=1.0):
    """The numbers of a[lo:hi], times scale, sorted (cells without one left out)."""
    out = array("d", bytes(8 * max(0, hi - lo)))
    n = _so.pzr_sorted(_addr(a) + 8 * lo, max(0, hi - lo), scale, _addr(out))
    del out[n:]
    return out


def exact_sums(a, lo, hi, scale=1.0, diff=False, squares=False):
    """(the exact sum of a[lo:hi] * scale as an integer times 2^-80, that of the squares times 2^-160); diff: of the
    absolute steps from one to the next. None: a number outside the fixed point."""
    s, q = (ctypes.c_uint64 * 2)(), (ctypes.c_uint64 * 4)()
    if not _so.pzr_exact(_addr(a) + 8 * lo, hi - lo, scale, int(diff), s, q if squares else None):
        return None
    v = s[0] | s[1] << 64
    return v - (1 << 128) if v >> 127 else v, sum(x << 64 * k for k, x in enumerate(q))


def fsum(total):
    """math.fsum of the numbers whose exact_sums total this is (one correct rounding)."""
    return total / (1 << 80)


def pstdev(n, total, squares):
    """statistics.pstdev from exact_sums (Python 3.11+: the correctly rounded root of the exact variance)."""
    num, den = n * squares - total * total, n * n << 160
    if num == 0:
        return 0.0
    q = (num.bit_length() - den.bit_length() - 109) // 2
    up, down = (num, den << 2 * q) if q >= 0 else (num << -2 * q, den)
    r = math.isqrt(up // down)
    r |= r * r * down != up  # round to odd: the division below rounds once more
    return (r << q) / 1 if q >= 0 else r / (1 << -q)


def copy_rows(lead, t, origin, route, spec, cols, strings=()):
    """The rows of an ingest.py COPY block: lead, the time columns of the array t (None: none), cols by spec (d float with
    NaN = NULL, q int with NULL, b bool as q, s array("i") into the next of strings: escaped cells, -1 = NULL). None: Python."""
    so = lib()
    if not so:
        return None
    n = len(cols[0]) if cols else len(t)
    texts = ["".join(s + "\n" for s in d) for d in strings]
    if any("\0" in s for s in texts):
        return None
    ps = (_P * max(1, len(cols)))(*[_addr(c) for c in cols])
    ss = (ctypes.c_char_p * max(1, len(texts)))(*[s.encode("utf-8", "surrogatepass") for s in texts])
    size = _I()
    r = so.pzr_copy(lead.encode(), _addr(t) if t is not None else None, n, origin, route, spec.encode(), ps, ss, ctypes.byref(size))
    b = _take(r, size)
    return None if b is None else b.decode("utf-8", "surrogatepass")


def columns(rows):
    """Rows of cells for copy_rows: (spec, arrays, [distinct values of each text column]), a letter by what a column holds;
    None when a column mixes kinds."""
    spec, cols, texts = "", [], []
    for c in zip(*rows):
        kinds = set(map(type, c))
        null = type(None) in kinds
        kinds.discard(type(None))
        if len(kinds) > 1:
            return None
        k = kinds.pop() if kinds else int
        try:
            if k is float:
                cols.append(array("d", [NAN if v is None else v for v in c] if null else c))
                spec += "d"
            elif k is int or k is bool:
                cols.append(array("q", [NULL if v is None else v for v in c] if null else c))
                spec += "b" if k is bool else "q"
            elif k is str:
                seen = {}
                cols.append(array("i", [seen.setdefault(v, len(seen)) for v in c]))
                texts.append(list(seen))
                spec += "s"
            else:
                return None
        except OverflowError:
            return None
    return spec, cols, texts


class Times:
    """Times in microseconds from an array of ns, with statistics' mean and median to the last digit."""

    def __init__(self, ns):
        self.us = array("d", bytes(8 * len(ns)))
        _so.pzr_divide(_addr(ns), len(ns), 1000.0, _addr(self.us))
        self.sorted = sorted_values(self.us, 0, len(ns))

    def __len__(self):
        return len(self.us)

    def mean(self):
        s = exact_sums(self.us, 0, len(self.us))
        if s is None:
            import statistics
            return statistics.mean(self.us)
        return s[0] / (len(self.us) << 80)

    def median(self):
        v, n = self.sorted, len(self.sorted)
        return v[n // 2] if n % 2 else (v[n // 2 - 1] + v[n // 2]) / 2


def sections(path, prefix="", cpu=False):
    """{section: (gpu ns, cpu ns or None)} of a pzopt-gpusections.out, in the order the sections first appear: those whose name
    starts with prefix, lines of at least 3 cells (4 with cpu)."""
    so = lib()
    if not so:
        return None
    size = _I()
    b = _take(so.pzr_sections(os.fsencode(path), prefix.encode(), 4 if cpu else 3, ctypes.byref(size)), size)
    if b is None:
        return None
    end = b.index(b"\0")
    out, at = {}, end + 1
    for ln in b[:end].decode("ascii").splitlines():
        name, n = ln.rsplit(" ", 1)
        two = []
        for _ in range(2 if cpu else 1):
            a = array("q")
            a.frombytes(b[at:at + 8 * int(n)])
            at += 8 * int(n)
            two.append(a)
        out[name] = (two[0], two[1] if cpu else None)
    return out


def jumps(path, frames, w, h, x0, y0, cw, ch):
    """capture.py's film pass: (pixels per frame whose luminance jumps by more than 24, the float32 sum of |change|)."""
    so = lib()
    if not so:
        return None
    out = array("q", bytes(8 * max(0, frames - 1)))
    s = so.pzr_jumps(os.fsencode(path), frames, w, h, x0, y0, cw, ch, _addr(out))
    return None if s != s else (out, s)
