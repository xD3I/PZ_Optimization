"""Builds and finds the native tools of this directory (asm and C++), on first use, per machine.

    lib("px")        ctypes library of px_kernels.S + px_driver.c (x86-64 with AVX2 only)
    lib("pzrun")     ctypes library of pzrun.cpp (any Linux or macOS machine; its caller is harness/runio.py)
    tool("pzmap")    path of the compiled pzmap.cpp

Both return None when the machine cannot have it (another CPU, no compiler, a failed compile, PZOPT_NO_NATIVE=1); the
caller then runs its Python path, which computes the same result (tests/native/parity.py compares the two). The
outputs live in build/native-tools/, named by the hash of the sources and flags, so a changed source is rebuilt and
two sessions building at once each finish a file of their own and rename it into place. A copy stays in
~/.cache/pzopt-build/native-tools/ (PZOPT_BUILD_CACHE moves the folder), so a new checkout does not compile them again.
"""
import ctypes
import hashlib
import os
import sys
from pathlib import Path  # the rest (subprocess, shutil, tempfile: 14 ms) only when something has to be built

HERE = Path(__file__).resolve().parent
OUT = HERE.parent.parent / "build" / "native-tools"
SHARED = Path(os.environ.get("PZOPT_BUILD_CACHE") or Path.home() / ".cache/pzopt-build") / "native-tools"
LIBS = {"px": ["px_kernels.S", "px_driver.c"], "pzrun": ["pzrun.cpp"]}
EXTRA = {"pzrun": ["-O3", "-ffp-contract=off"]}  # sums and percentiles to the last digit as in Python, on arm64 too
CFLAGS = ["-O2", "-Wall", "-Wextra"]
_cache = {}


def _copy(src, dst):
    """src as dst, whole or not at all."""
    import shutil
    tmp = f"{dst}.{os.getpid()}.new"
    try:
        if not src.exists():
            return False
        dst.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(src, tmp)
        os.replace(tmp, dst)
        return True
    except OSError:
        Path(tmp).unlink(missing_ok=True)
        return False


def _build(name, sources, shared):
    if os.environ.get("PZOPT_NO_NATIVE") == "1" or os.name == "nt":
        return None
    cxx = any(s.endswith(".cpp") for s in sources)
    flags = CFLAGS + (["-std=c++20"] if cxx else []) + (["-shared", "-fPIC"] if shared else []) + EXTRA.get(name, []) + ["-pthread"]
    h = hashlib.sha256(" ".join(flags + [os.uname().machine]).encode())
    for s in sources:
        h.update((HERE / s).read_bytes())
    out = OUT / f"{name}-{h.hexdigest()[:16]}{'.so' if shared else ''}"
    if out.exists() or _copy(SHARED / out.name, out):
        return out
    import shutil
    import subprocess
    import tempfile
    cc = shutil.which("g++" if cxx else "gcc") or shutil.which("clang++" if cxx else "clang")
    if not cc:
        return None
    tmp = None
    try:
        OUT.mkdir(parents=True, exist_ok=True)
        fd, tmp = tempfile.mkstemp(dir=OUT, prefix=name + ".")
        os.close(fd)
        r = subprocess.run([cc, *flags, "-o", tmp, *(str(HERE / s) for s in sources)], capture_output=True, text=True)
        if r.returncode != 0:
            print(f"native {name}: compile failed, using Python\n{r.stderr[:2000]}", file=sys.stderr)
            return None
        os.chmod(tmp, 0o755)
        os.replace(tmp, out)
        tmp = None
    except OSError as e:
        print(f"native {name}: {e}, using Python", file=sys.stderr)
        return None
    finally:
        if tmp and os.path.exists(tmp):
            os.unlink(tmp)
    for old in OUT.glob(f"{name}-*"):  # builds of older sources
        if old != out:
            old.unlink(missing_ok=True)
    _copy(out, SHARED / out.name)
    return out


def tool(name):
    if name not in _cache:
        _cache[name] = _build(name, [name + ".cpp"], False)
    return _cache[name]


def lib(name):
    if name not in _cache:
        so = None
        asm = any(s.endswith(".S") for s in LIBS[name])
        if os.name != "nt" and (not asm or (sys.platform.startswith("linux") and os.uname().machine == "x86_64")):
            so = _build(name, LIBS[name], True)
        _cache[name] = ctypes.CDLL(str(so)) if so else None
    return _cache[name]
