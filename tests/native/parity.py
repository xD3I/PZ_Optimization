#!/usr/bin/env python3
"""The native tools (tools/native/) against the Python they replace: every output must be identical.

    tests/native/parity.py [px] [audit] [methods] [map] [sections] [install]      default: all; the parts are independent, run them in parallel

    audit     --class-dir DIR...   class trees to fingerprint both ways (default build/stock and build/classes)
    map       --cells N            map cells compared, spread over the map by file size (default 48; needs the game's map files)
    sections  --run DIR...         runs with pzopt-gpusections.out and pzopt-pacing.out, besides the made-up data
Exit 0 = identical (a part without its input says "skipped"), 1 = a difference.
"""
import argparse
import collections
import difflib
import importlib.util
import os
import random
import subprocess
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent.parent
for d in ("tools/native", "harness", "harness/roofs"):
    sys.path.insert(0, str(ROOT / d))
import pznative  # noqa: E402

failures = 0
MOVED = ("pzopt.overrides.", "pzopt.branches.")  # game classes build.sh moves here last: path and class name differ


def check(what, a, b):
    global failures
    if a == b:
        return True
    failures += 1
    print(f"DIFFERENT: {what}")
    if isinstance(a, str):
        for ln in list(difflib.unified_diff(a.splitlines(), b.splitlines(), "python", "native", lineterm="", n=1))[:30]:
            print("   ", ln[:200])
    return False


def load(path):
    spec = importlib.util.spec_from_file_location(Path(path).stem.replace("-", "_"), ROOT / path)
    m = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(m)
    return m


def px(a):
    import numpy as np
    import pxkern as k
    if not k._lib():
        return "skipped: no AVX2 library here"
    rng = np.random.default_rng(7)
    n = 0
    for h, w in [(1, 1), (1, 31), (1, 32), (1, 33), (3, 21), (5, 64), (7, 37), (40, 130), (64, 96)]:
        for K in (0, 1, 3, 4, 7):
            for t in (1, 2, 3, 24, 32, 33, 128, 255):
                for frames in (1, K + 1, K + 2, K + 9):
                    # few levels, so changes of exactly t, t - 1, t // 2 and t // 2 - 1 all happen
                    levels = np.array(sorted({0, 255, t, t - 1, t // 2, max(0, t // 2 - 1), min(255, t + t // 2), 100}), np.uint8)
                    f = rng.choice(levels, (frames, h, w))
                    ref = k.transients_numpy(f.astype(np.int16), t, K)
                    for kind, g in (("uint8", f), ("int16", f.astype(np.int16)), ("flipped", f[:, ::-1, ::-1].copy()[:, ::-1, ::-1])):
                        check(f"transients {kind} {f.shape} t={t} K={K}", True, bool((k.transients(g, t, K) == ref).all()))
                        n += 1
                    if frames >= K + 2:
                        check(f"blink {f.shape} t={t} K={K}", True, bool((k.blink(list(f[:K + 2]), t) == ref[1]).all()))
                    for g in (1, 5, 32):
                        for x, y in zip(k.frame_stats(f, ref, g, t), k.frame_stats_numpy(f, ref, g, t)):
                            check(f"frame_stats {f.shape} g={g} t={t}", True, x.shape == y.shape and bool((x == y).all()))
    neg = np.full((6, 4, 40), -5, np.int16)  # outside 0..255: numpy has to take it
    neg[2] = 300
    check("transients out of range", True, bool((k.transients(neg, 32, 3) == k.transients_numpy(neg, 32, 3)).all() and k.transients(neg, 32, 3).any()))
    return f"{n} masks"


def audit(a):
    tool = pznative.tool("pzaudit")
    if not tool:
        return "skipped: no compiler"
    py = load("scripts/bytecode-audit.py")
    total = 0
    for d in a.class_dir or [ROOT / "build/stock", ROOT / "build/classes"]:
        if not Path(d).is_dir():
            print(f"  {d}: not there")
            continue
        files = sorted(str(p.relative_to(d))[:-6].replace(os.sep, ".") for p in Path(d).rglob("*.class"))
        # javap finds no class by a path that is not its name
        files = [c for c in files if not c.startswith(MOVED)]
        parsed = py.parse(py.javap(str(d), files))
        out = []
        for c in files:
            for key, m in parsed.get(c, {}).items():
                total += 1
                out.append(f"{c}#{key}")
                out += [f"  {n} x {t}" for t, n in sorted(m["tokens"].items())]
                out.append("  lines" + "".join(f" {x}" for x in sorted(m["lines"])))
        r = subprocess.run([tool, "--dump", str(d)], capture_output=True)
        check(f"audit {d}: exit code {r.stderr.decode()[:300]}", 0, r.returncode)
        got, keep = [], True
        for ln in r.stdout.decode().split("\n"):
            if not ln.startswith("  "):
                keep = not ln.startswith(MOVED)
            if keep:
                got.append(ln)
        check(f"audit {d}", "\n".join(out) + "\n", "\n".join(got))
    # the verdicts too: skipped methods, allow file, messages, exit code (the overrides move to pzopt/overrides/ in a signed build)
    ours = ROOT / "build/classes/pzopt/overrides"
    ours = ours if ours.is_dir() else ROOT / "build/classes"
    if (ROOT / "build/stock").is_dir() and ours.is_dir():
        runs = []
        for allow in (ROOT / "scripts/bytecode-audit.allow", os.devnull):
            for off in ("1", "0"):
                r = subprocess.run([sys.executable, ROOT / "scripts/bytecode-audit.py", "-v", "--classes", ours, "--allow", allow],
                                   capture_output=True, text=True, env={**os.environ, "PZOPT_NO_NATIVE": off})
                runs.append(f"{r.stdout}{r.stderr}exit {r.returncode}\n")
        check("audit verdict", runs[0], runs[1])
        check("audit verdict without the allow file", runs[2], runs[3])
        print("  verdicts:", " | ".join(" ".join(x.splitlines()[-2:]) for x in runs[1::2]))
    return f"{total} methods" if total else "skipped: no classes"


def methods(a):
    if not pznative.tool("pzmethods"):
        return "skipped: no compiler"
    got = []
    for off in ("1", "0"):
        with tempfile.TemporaryDirectory() as t:
            r = subprocess.run([sys.executable, ROOT / "scripts/override-methods.py", t, "-v"], capture_output=True, text=True,
                               env={**os.environ, "PZOPT_NO_NATIVE": off})
            f = Path(t) / "override-methods.properties"
            got.append((f.read_text() if f.exists() else "no file", r.stdout.replace(t, "OUT"), r.stderr))
    for what, x, y in zip(("override-methods.properties", "stdout", "stderr"), *got):
        check(what, x, y)
    return f"{got[0][0].count(chr(10)) - 1} methods"


def map_(a):
    if not pznative.tool("pzmap"):
        return "skipped: no compiler"
    import covered
    import census
    lots = sorted(Path(covered.MAPDIR).glob("*.lotheader"), key=lambda p: p.stat().st_size)
    if not lots:
        return "skipped: no map files"
    step = max(1, len(lots) // a.cells)
    heads = sorted(str(p) for p in lots[::-step])
    for mod in (covered, census):
        keep, pznative._cache["pzmap"] = pznative.tool("pzmap"), None
        ref = mod.run(heads)
        pznative._cache["pzmap"] = keep
        got = mod.run(heads)
        ex = 1 if mod is covered else 2
        for i in range(3):
            name = f"{mod.__name__}[{i}]"
            if i != ex:
                check(name, dict(ref[i]), dict(got[i]))
                continue
            check(name + " keys", sorted(ref[i]), sorted(got[i]))
            if mod is covered:  # every cell's examples are kept: same set whatever the order of the cells
                check(name, {k: sorted(v) for k, v in ref[i].items()}, {k: sorted(v) for k, v in got[i].items()})
            else:  # the first four by arrival, which the Python pool does not fix
                check(name + " sizes", {k: len(v) for k, v in ref[i].items()}, {k: len(v) for k, v in got[i].items()})
    # find: common and rare tiles, in file order
    import area
    want = set()
    for hp in heads[:: max(1, len(heads) // 6)]:
        tiles = covered.header(hp)[0]
        want |= {tiles[0], tiles[len(tiles) // 2], tiles[-1]}
    cells = [os.path.basename(h)[:-10] for h in heads]
    ref = "".join(f"{x}\t{y}\t{z}\t{n}\n" for c in cells for (x, y, z), (_, ns) in area.decode(*map(int, c.split("_"))).items() for n in ns if n in want)
    r = subprocess.run([pznative.tool("pzmap"), "find", covered.MAPDIR, *want], input="\n".join(cells).encode(), capture_output=True)
    check("find", ref, r.stdout.decode("latin-1"))
    return f"{len(heads)} cells, {ref.count(chr(10))} found tiles, {sum(got[0].values())} census squares"


def sections(a):
    tool = pznative.tool("pzsections")
    if not tool:
        return "skipped: no compiler"
    src = (ROOT / "harness/frame-causes.py").read_text()
    ns = {"collections": collections, "subprocess": subprocess}
    exec(src[src.index("def pct("):src.index("segs = collections")], ns)
    rnd = random.Random(3)
    cases = []
    with tempfile.TemporaryDirectory() as t:
        for k in range(20):
            p = Path(t) / f"{k}.out"
            at, frames, lines = 10**12, [], ["# ns section ns"]
            for _ in range(rnd.choice([0, 1, 5, 400])):
                acq, sc = at, at + rnd.randrange(1, 3 * 10**6)
                frames.append((acq, sc, rnd.choice([0, sc + rnd.randrange(0, 7 * 10**6), sc + 2500000, sc + 4000000])))
                for _ in range(rnd.randrange(12)):
                    lines.append(f"{rnd.choice([acq, sc, rnd.randrange(acq - 999, sc + 999)])} {rnd.choice('bakes ui.x world Z'.split())} {rnd.randrange(1, 10**6)}")
                at = sc + rnd.randrange(2 * 10**6)
            rnd.shuffle(lines)
            p.write_text("\n".join(lines) + rnd.choice(["", "\n"]))
            cases.append((p, frames))
        for run in map(Path, a.run):
            rows = [list(map(int, l.split())) for l in (run / "pzopt-pacing.out").read_text().splitlines() if l and not l.startswith("#")]
            cases.append((run / "pzopt-gpusections.out", [(r[2], r[3], r[6]) for r in rows]))
        for p, frames in cases:
            check(f"sections {p}", ns["sections"](p, frames), ns["sections_native"](tool, p, frames))
    return f"{len(cases)} files"


def install(_):
    """scripts/pzopt.sh reinstall, native and shell loops, on two made-up game dirs (the real jar, a small made-up build)."""
    import hashlib, json, re, shutil
    env = subprocess.run(["bash", "-c", '. scripts/pz-env.sh >/dev/null 2>&1; echo "$PZ_DIR"'], cwd=ROOT, capture_output=True, text=True).stdout.strip()
    jar = Path(env) / "projectzomboid.jar"
    if not jar.is_file() or not shutil.which("g++") or not shutil.which("javap"):
        return "skipped: needs the game's jar, g++ and javap"
    rev = re.search(r'REVISION = "?([0-9a-f]+)', subprocess.run(["javap", "-constants", "-cp", jar, "zombie.GitVersion"], capture_output=True, text=True).stdout)[1]
    with tempfile.TemporaryDirectory() as t:
        t = Path(t)

        def build(name, files, revision=rev):
            for rel, data in {**files, "pzopt/build-info.properties": f"revision={revision}\n".encode()}.items():
                f = t / name / rel
                f.parent.mkdir(parents=True, exist_ok=True)
                f.write_bytes(data)
            return t / name

        rnd = random.Random(7)
        one = {f"zombie/a{i % 5}/C{i}.class": rnd.randbytes(rnd.choice((0, 1, 55, 56, 64, 5000))) for i in range(40)} | {"pzopt/agent/pzopt-agent.jar": b"agent"}
        two = {k: v + b"x" * (n % 3 == 0) for n, (k, v) in enumerate(one.items()) if n % 4} | {"media/new/deep/x.lua": b"new"}
        A, B, C, D = build("A", one), build("B", two), build("C", one, "0000000000"), build("D", one | {"foreign.txt": b"ours"})
        for g in ("native", "shell"):
            (t / g / "media").mkdir(parents=True)
            (t / g / "projectzomboid.jar").symlink_to(jar)
            (t / g / "media/vanilla.lua").write_text("keep")
            (t / g / "foreign.txt").write_text("the player's")
            (t / g / "ProjectZomboid64.json").write_text(json.dumps({"classpath": [".", "projectzomboid.jar"], "vmArgs": ["-Xmx4g"]}, indent="\t"))

        def run(g, classes):
            e = os.environ | {"PZ_DIR": str(t / g), "ZOMBOID": str(t), "PZOPT_CLASSES": str(classes), "PZOPT_NO_NATIVE": "1" if g == "shell" else ""}
            return subprocess.run([ROOT / "scripts/pzopt.sh", "reinstall"], env=e, capture_output=True, text=True)

        def tree(g):
            out = []
            for f in sorted((t / g).rglob("*")):
                rel = f.relative_to(t / g)
                if f.name == "pzopt-installed.txt":
                    out += sorted(ln for ln in f.read_text().splitlines() if not ln.startswith("#"))
                elif f.name != "projectzomboid.jar":
                    out.append(f"{rel} {'dir' if f.is_dir() else hashlib.sha256(f.read_bytes()).hexdigest()} {f.stat().st_mode & 0o777:o}")
            return "\n".join(out)

        steps = [("first", A, 0), ("again", A, 0), ("another build", B, 0), ("back", A, 0), ("damaged", A, 0)]
        for name, classes, rc in steps:
            for g in ("shell", "native"):
                if name == "damaged":
                    (t / g / "zombie/a1/C1.class").write_bytes(b"?")
                    (t / g / "zombie/a2/C2.class").unlink()
                    (t / g / "pzopt/.pzinstall-999999999-1").write_bytes(b"") if g == "native" else None
                r = run(g, classes)
                check(f"install, {name}: {g} exit code ({r.stderr.strip()[:200]})", rc, r.returncode)
            check(f"install, {name}", tree("shell"), tree("native"))
        refused = [("another game revision", C), ("a file that is not ours", D), ("no build", t / "none")]
        for name, classes in refused:   # refused with an error, and nothing changed (the shell loops remove first: native only)
            before = tree("native")
            check(f"install, {name}: refused", 1, run("native", classes).returncode)
            check(f"install, {name}: untouched", before, tree("native"))
    return f"{len(steps)} installs, {len(refused)} refusals"


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parts = {"px": px, "audit": audit, "methods": methods, "map": map_, "sections": sections, "install": install}
    ap.add_argument("part", nargs="*", choices=[*parts, []], default=[])
    ap.add_argument("--class-dir", action="append", default=[])
    ap.add_argument("--cells", type=int, default=48)
    ap.add_argument("--run", action="append", default=[])
    a = ap.parse_args()
    for p in a.part or parts:
        before = failures
        info = parts[p](a)
        print(f"{p}: {'DIFFERENT' if failures > before else info if info.startswith('skipped') else 'identical, ' + info}")
    return 1 if failures else 0


if __name__ == "__main__":
    sys.exit(main())
