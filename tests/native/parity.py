#!/usr/bin/env python3
"""The native tools (tools/native/) against the Python they replace: every output must be identical.

    tests/native/parity.py [px] [audit] [methods] [map] [sections] [install] [queue] [runs]      default: all; the parts are independent, run them in parallel

    audit     --class-dir DIR...   class trees to fingerprint both ways (default build/stock and build/classes)
    map       --cells N            map cells compared, spread over the map by file size (default 48; needs the game's map files)
    queue     --queue-dir DIR      a snapshot of a run queue (never the live one) besides the made-up queue; it is copied, --queues N random plans (300)
    sections  --run DIR...         runs with pzopt-gpusections.out and pzopt-pacing.out, besides the made-up data
    runs      --run DIR...         finished runs for the run-analysis tools (default: the newest 20 of harness/runs), and broken copies
Exit 0 = identical (a part without its input says "skipped"), 1 = a difference.
"""
import argparse
import contextlib
import collections
import difflib
import http.server
import importlib.util
import io
import json
import os
import random
import re
import shutil
import subprocess
import sys
import tempfile
import threading
import time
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


class Laya(http.server.BaseHTTPRequestHandler):
    """Stands in for the model: an answer that depends on the question alone, and the questions kept for a comparison."""
    asked, fail, log_message = [], 0, lambda *a: None

    def do_POST(self):
        body = self.rfile.read(int(self.headers["Content-Length"]))
        Laya.asked.append((self.path, body))
        names = json.loads(body)["questions"]["next"]["criteria"]
        rnd = random.Random(body)
        out = json.dumps({"probabilities": {k: rnd.choice([rnd.random(), 0.25, 1e-7]) for k in names}}).encode()
        self.send_response(Laya.fail or 200)
        self.send_header("Content-Length", str(len(out)))
        self.end_headers()
        self.wfile.write(out)


NOW = 1798370000.25  # the clock of both sides: PZQ_NOW for pzq, a patched time module and a `date` of our own for the scripts
PHRASES = ["release of master", "hot-fix", "not urgent", "urgent", "others wait for it", "3/5 A/B runs", "7/7", "last check before the commit", "wrap up", "wrapping-up", "is waiting for", "may go last",
           "runs of others sessions need", "horde", "in Louisville", "storm", "fog", "zoomed", "blinking", "drive-120", "120 km/h", "players can't", "publishes ", "release.sh", "release 36d8518f at its defaults",
           "baseline", "A/B of the new key", "Über", "– then", "→ 5 ms", "nach dem Test", "x" * 70, "x" * 230, "\u00a0", "  ", "unblocks", "UNBLOCKSx", "rain and puddles", "thunder", "a crowd of zombies", "cutaway spinning", "2 of 2", "Load times", "start-up", "e\u0301", "\U0001F600", "spin", "church", "12/12", "a \"quoted\" one", "back\\slash"]


def stamp(back):
    return time.strftime("%Y-%m-%d %H:%M:%S", time.localtime(NOW - back))


def put(p, text, age=None):
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_bytes(text if isinstance(text, bytes) else text.encode())
    if age is not None:
        os.utime(p, (NOW - age, NOW - age))


def random_queue(q, rnd, machine, n):
    """Pending jobs (and sometimes running, priority ones) with texts that hit the rules, umlauts, missing fields."""
    sids = [f"{rnd.randrange(16**8):08x}-s{k}" for k in range(rnd.randrange(1, n + 1))]
    for s in sids:
        if rnd.random() < .8:
            put(q / "sessions" / s / "name", rnd.choice(["finish-pass", "Grafana Übersicht und sehr langer Name", "a", "same name"]) + "\n")
        if rnd.random() < .5:
            put(q / "sessions" / s / "progress", " ".join(rnd.sample(PHRASES, 2)) + "\n")
        if rnd.random() < .08:
            put(q / "sessions" / s / "priority", "")
    state = rnd.random()
    phrases = PHRASES if rnd.random() < .5 else [p for p in PHRASES if p[0].isupper() or not p.isascii() or p[0] in "x abd"]   # half of them quiet: Laya's
    for k in range(n + 3):
        st = "pending" if k < n else rnd.choice(["done", "running", "failed"]) if state < .6 else "cancelled"
        s, text = rnd.choice(sids), " ".join(rnd.sample(phrases, rnd.choice([0, 1, 2, 3, 3, 12])))
        i = 9990 + k * 7
        f = {"id": f"{i:04d}", "kind": rnd.choice(["run", "run", "cmd", "build", "media"]), "label": rnd.choice(["fe-warm", "x" * 40, "ü-label"]) + str(k),
             "machine": machine if rnd.random() < .85 else "mac", "session": s, "intent": ("MAINTAINER PRIORITY " if rnd.random() < .04 else "") + text,
             "progress": rnd.choice(["", " ".join(rnd.sample(phrases, 2))]), "submitted": rnd.choice([stamp(rnd.randrange(0, 9000 if state < .5 else 2600)), stamp(rnd.randrange(0, 900)), stamp(rnd.choice([2700, 2706, 600, 594])), ""]),
             "size": rnd.choice(["", "20", "98", "98", "3600", "0"]), "resource": "gpu"}
        d = q / "jobs" / f"{f['id']}-{f['label']}"
        put(d / "job", "".join(f"{a}={b}\n" for a, b in f.items()))
        put(d / "status", st + "\n")
        if st != "pending" and rnd.random() < .9:
            put(d / "started", stamp(rnd.randrange(0, 5000)) + "\n")


def real_queue(q, rnd, machine, n, src):
    """Real records of a snapshot, pending again: the texts sessions really write."""
    for d in rnd.sample(src, n):
        job = re.sub(r"(?m)^submitted=.*", lambda m: "submitted=" + stamp(rnd.randrange(0, 2700)), (d / "job").read_text(errors="replace"))
        put(q / "jobs" / d.name / "job", re.sub(r"(?m)^machine=.*", f"machine={machine}", job))
        put(q / "jobs" / d.name / "status", "pending\n")


def replay(d):
    """The submit of a real record, or None."""
    f = {}
    for ln in (d / "job").read_text(errors="replace").splitlines():
        k, eq, v = ln.partition("=")
        f.setdefault(k, v)
    argv = (d / "argv").read_bytes().decode(errors="replace").split("\0")[:-1] if (d / "argv").exists() else []
    if f.get("kind") not in ("run", "cmd", "media", "mp") or not argv or not f.get("intent") or not f.get("label") or (f["kind"] == "run" and not f.get("resource")):
        return None
    cmd = ["submit", f["kind"], "--no-start", "--intent", f["intent"], "--progress", f.get("progress") or "-", "--name", f.get("session_name") or "-", "--label", f["label"]]
    for k in ("goal", "resource"):
        cmd += [f"--{k}", f[k]] if f.get(k) else []
    if f["kind"] == "run":
        cmd += ["--machine", f["machine"], "--rebind"]
    return [*cmd, "--", *argv]


def odd_queue(q, pid, mpid):
    """The states a real queue has been seen in, one job each."""
    long = "Ob die Ähre über dem Straßenrand flackert – ein Vergleich, der weit über sechzig Zeichen lang ist → ja"
    base = {"kind": "run", "machine": "desktop", "session": "aaaaaaaa-1", "intent": long, "progress": "2/5 läuft", "submitted": stamp(700), "size": "98", "sig": "0"}

    def job(i, label, status, age=100, files={}, **kv):
        d = q / "jobs" / f"{i}-{label}"
        f = {"id": i, "label": label, **base, **kv}
        put(d / "job", "".join(f"{a}={b}\n" for a, b in f.items() if b is not None))
        if status is not None:
            put(d / "status", status + "\n")
        for n, t in files.items():
            put(d / n, t)
        os.utime(d, (NOW - age, NOW - age))
        return d
    job("0007", "old", "done", files={"exit": "0\n", "took": "81\n", "ran": "70\n", "result.txt": "job 0007\nverdict=valid tail_regressed=no\nverdict=invalid\n", "argv": "--preset\0storm\0--label\0old\0"}, sig=None)
    job("0008", "same", "done", age=60, files={"exit": "0\n", "took": "91\n", "result.txt": "\xe4 no utf-8\n verdict=no\n".encode("latin-1"), "argv": "--preset\0storm\0--prop\0a=1\0--label\0same\0"}, sig=None)
    job("0009", "same", "failed", age=50, files={"exit": "1\n", "took": "3\n", "result.txt": "x\r\nverdict=\r\n"})
    job("0010", "nofiles", "done")
    job("0011", "nostatus", None)
    job("0012", "nosize", "pending", size=None, sig=None)
    job("0013", "cancelled", "cancelled")
    job("0099", "blocked", "pending", files={"blocked": "flip disconnected (since now)\n"}, machine="flip")
    job("0100", "overrun", "running", files={"started": stamp(400), "launched": "1", "pid": "4711\n", "overran": "333\n"}, session="bbbbbbbb-2")
    job("0101", "runblocked", "running", files={"started": stamp(30) + "\n", "blocked": "game is running\n"}, machine="dell", size="")
    job("0102", "second.v2", "pending", session="bbbbbbbb-2", intent="release of the build others wait for", submitted=stamp(3000))
    job("0103", "badbytes", "pending", session="cccccccc-3", intent="x")
    p = q / "jobs/0103-badbytes/job"
    p.write_bytes(p.read_bytes() + b"goal=\xff\xfe \xe2\x82 end\x0bnot=a line\xc2\x85machine=mac\nintent=second one does not count\n")
    job("1000", "vtab" + "x" * 40, "pending", intent="one\u2028two", machine="flip", session="")
    job("10001", "five-digits", "pending", machine="flip", submitted="", progress="")
    put(q / "jobs/0104-nojob/status", "pending\n")
    put(q / "jobs/README", "a file, not a job\n")
    (q / "jobs/0105-empty").mkdir()
    put(q / "sessions/aaaaaaaa-1/name", "Grüße an die Queue, lang genug\n")
    for f, t in {"intent": "i\n", "progress": "p\n", "progress_at": stamp(5) + "\n", "first_seen": stamp(99999) + "\n", "machine": "desktop\n",
                 "events": "".join(f"{stamp(k)} line {k}\n" for k in range(30, 0, -1)) + "no newline at the end"}.items():
        put(q / "sessions/aaaaaaaa-1" / f, t)
    put(q / "sessions/bbbbbbbb-2/machine", "desktop\n")
    put(q / "sessions/cccccccc-3/machine", "mac")
    put(q / "sessions/_x.y/machine", "mac\n")
    put(q / "sessions/Zeta/machine", "mac\n")
    put(q / "sessions/prio/machine", "")
    for m, st in {"flip": "disconnected", "mac": "connected"}.items():
        put(q / "machines" / m / "state", st + "\n")
        put(q / "machines" / m / "since", stamp(5000) + "\n")
    put(q / "worker-desktop.pid", f"{pid}\n")
    put(q / "worker-dell.pid", "1\n")
    put(q / "worker-flip.pid", f"{mpid}\n")
    put(q / "monitor.pid", f"{mpid}\n")
    put(q / "pause-desktop", "2026-12-27 10:00:00 paused by a test\n")
    put(q / "stop", "")
    put(q / "next-id", "10002\n")


def copy_queue(src, q):
    """The job records as hard links (no command changes a file of an old job), the rest as copies."""
    same = os.stat(src).st_dev == os.stat(Path(q).parent).st_dev
    shutil.copytree(src, q, symlinks=True, copy_function=lambda a, b: (os.link if same and "/jobs/" in a and not str(src).endswith("odd") else shutil.copy2)(a, b),
                    ignore=lambda d, names: [n for n in names if not os.path.isfile(os.path.join(d, n)) and not os.path.isdir(os.path.join(d, n))])


def tree(q):
    """Every file of a queue folder with its content, but the logs' tracebacks."""
    return "".join(f"{p.relative_to(q)}{' (empty)' if p.is_file() and not p.stat().st_size else ''}\n" + "".join(f"    {ln}\n" for ln in p.read_bytes().decode(errors="backslashreplace").split("\n"))
                   for p in sorted(q.rglob("*")) if p.is_file() and p.stat().st_size < 10**6)


def queue(a):
    sh, qdir = ROOT / "harness/queue.sh", ROOT / "harness/queue"
    r = subprocess.run([qdir / "native.sh"], capture_output=True, text=True)
    r2 = subprocess.run([qdir / "native.sh", "--check"], capture_output=True, text=True)
    if r2.returncode:
        if "changed and pzq.cpp did not follow" not in r2.stdout:
            return "skipped: " + (r.stdout + r.stderr).strip()[:300]
        check("pzq.cpp mirrors order.py, list.py and queue.sh", "", r2.stdout)
        return ""
    pzq = str(ROOT / "build/native-tools/pzq")
    srv = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Laya)
    threading.Thread(target=srv.serve_forever, daemon=True).start()
    url = f"http://127.0.0.1:{srv.server_address[1]}"
    t = Path(tempfile.mkdtemp(prefix="pzq-parity-"))
    procs = []
    n = declined = 0
    try:
        # the character classes, all of Unicode: what pzq does not know it declines
        for ln in subprocess.run([pzq, sh, "chars"], capture_output=True, text=True).stdout.splitlines():
            c, w = ln.split()
            ch = chr(int(c, 16))
            if (ch.isalnum() or ch == "_") != (w == "1") or (ord(ch) > 127 and (re.fullmatch(r"\d", ch) or re.match("[a-z]", ch, re.I))):
                check(f"character {c}", ch.isalnum(), w)
        # rank and suggest against the modules, on random queues and texts
        order = load("harness/queue/order.py")
        for text, last in (("7/7 desktop", True), ("2 of 2", True), ("12/12", True), ("3/5", False), ("1/1", False), ("17/7", False), ("7/77", False)):
            check(f"last step: {text}", last, bool(order.LAST_STEP.search(text)))
        order.time.time, keep = (lambda: NOW), order.time.time
        real_strftime = time.strftime
        order.time.strftime = lambda f, x=None: real_strftime(f, x or time.localtime(NOW))
        order.LAYA_URL = url
        env = {**os.environ, "PZQ_NOW": repr(NOW), "PZQ_LAYA_URL": url}
        for k in ("PZQ_ORDER", "PZOPT_NO_NATIVE", "PZQ_NATIVE", "PZQ_DIR", "PZQ_MACHINES", "http_proxy", "HTTP_PROXY", "CDPATH", "PZQ_SESSION_NAME"):
            env.pop(k, None)
        os.environ.pop("PZQ_ORDER", None)
        rnd = random.Random(a.seed)
        how = collections.Counter()
        real = [d for d in sorted((Path(a.queue_dir) / "jobs").iterdir()) if (d / "job").exists()] if a.queue_dir else []
        for k in range(a.queues):
            q, m = t / f"r{k}", rnd.choice(["desktop", "flip"])
            if real and k % 2:
                real_queue(q, rnd, m, rnd.randrange(2, 15), real)
            else:
                random_queue(q, rnd, m, rnd.randrange(1, 15))
            Laya.fail = 500 if k % 40 == 7 else 0
            order.LAYA_URL = env["PZQ_LAYA_URL"] = "http://127.0.0.1:9" if k % 40 == 9 else url
            got = []
            for native in (0, 1):
                Laya.asked.clear()
                (q / "machines" / m / "plan").unlink(missing_ok=True)
                if native:
                    r = subprocess.run([pzq, sh, "rank", "--q", q, "--machine", m], capture_output=True, text=True, env=env)
                    res = (r.returncode, r.stdout, r.stderr)
                else:
                    o, e = io.StringIO(), io.StringIO()
                    with contextlib.redirect_stdout(o), contextlib.redirect_stderr(e):
                        rc = order.rank(argparse.Namespace(q=str(q), machine=m, why=False))
                    res = (rc, o.getvalue(), e.getvalue())
                plan = q / "machines" / m / "plan"
                got.append((*res, plan.read_text() if plan.exists() else "none", list(Laya.asked)))
            if got[1][0] == 97:
                declined += 1
            else:
                for what, x, y in zip(("exit", "order", "stderr", "plan", "questions to Laya"), *got):
                    check(f"rank, queue {k} seed {a.seed}: {what}", x, y)
                how[re.sub(r"\d+", "N", got[0][3].split("\n")[0].partition(" (")[2]).split(";")[-1 if "take turns" in got[0][3] else 0].strip(" )")] += 1
            shutil.rmtree(q)
            n += 1
        Laya.fail, env["PZQ_LAYA_URL"] = 0, url
        print(f"  {n} plans, {declined} left to order.py:", dict(how.most_common()))
        cat = order.load_catalog()
        env["PZQ_DIR"] = str(t / "suggest")
        for k in range(a.queues):
            intent = " ".join(rnd.sample(PHRASES + [b["name"] for b in cat["benches"]], rnd.randrange(1, 6))).strip() or "x"
            res = ",".join(rnd.sample([*cat["resources"], *(["nonsense", " gpu "] if k % 9 == 0 else [])], rnd.randrange(0, 4)))
            args = rnd.choice(["", rnd.choice(cat["benches"])["args"], "--mode bench --flag turn=90 --flag zoom=max", "x"])
            o = io.StringIO()
            with contextlib.redirect_stdout(o):
                rc = order.suggest(argparse.Namespace(intent=intent, resource=res, args=args))
            r = subprocess.run([pzq, sh, "suggest", "--intent", intent, "--resource", res, *(["--", *args.split(" ")] if args else [])], capture_output=True, text=True, env={**env, "PZQ_NATIVE": "only"})
            if r.returncode == 97:
                declined += 1
            else:
                check(f"suggest {intent!r} {res!r} {args[:30]!r}", (rc, o.getvalue()), (r.returncode, r.stdout))
            n += 1
        print(f"  left to order.py with {a.queues} suggestions: {declined}")
        order.time.time, order.time.strftime = keep, real_strftime

        # whole commands through queue.sh, both ways, each on its own copy of the same queue: output, exit code and every file afterwards
        # nothing of a test queue may ever start or reach a machine (its jobs are real commands): stand-ins for every way out, and hosts that do not exist
        fakes = ("setsid", "systemd-run", "systemctl", "ssh", "rsync", "notify-send")
        for c in fakes:
            put(t / "bin" / c, f'#!/bin/sh\necho "{c} $*" >> "$PZQ_DIR/way-out"\nexit 1\n')
            (t / "bin" / c).chmod(0o755)
        put(t / "machines.conf", re.sub(r"(?m)^key=.*", "key=/nonexistent", re.sub(r"(?m)^host=.*", "host=nobody@pzq-test.invalid", (qdir / "machines.conf").read_text())))
        path = f"{t / 'bin'}:{os.environ['PATH']}"
        for c in fakes:
            if shutil.which(c, path=path) != str(t / "bin" / c) or ".invalid" not in (t / "machines.conf").read_text():
                raise SystemExit(f"parity queue: the stand-in for {c} is not in front; not going on")
        for d, text in {"bin/date": f"#!/usr/bin/env bash\nexec /usr/bin/date -d @{int(NOW)} \"$@\"\n",
                        "py/sitecustomize.py": f"import time\n_s = time.strftime\ntime.time = lambda: {NOW!r}\ntime.strftime = lambda f, x=None: _s(f, x or time.localtime({NOW!r}))\n"}.items():
            put(t / d, text)
            (t / d).chmod(0o755)
        for words in ("x/queue.sh worker --machine desktop", "x/queue.sh monitor"):
            procs.append(subprocess.Popen(["bash", "-c", 'exec -a "$1" sleep 1000', "-", words]))
        time.sleep(.3)
        odd_queue(t / "odd", procs[0].pid, procs[1].pid)
        sources = [("odd", t / "odd")] + ([("snapshot", Path(a.queue_dir))] if a.queue_dir else [])
        R = ["--resource", "gpu", "--no-start"]
        C = ["--intent", "Zoom im Sturm – A/B", "--progress", "1/2 läuft"]
        N = ["--name", "Prüfer"]
        sess = {"aaaaaaaa-1": "a session with everything", "new one/ü": "a new session"}
        reads = [["list"], ["ls"], ["machines"], ["next"], ["next", "flip"], ["next", "mac"], ["next", "dell"], ["resources"], ["session"], ["events"], ["events", "3"], ["events", "0"], ["events", "99"],
                 ["status", "7"], ["status", "0100"], ["status", "0102-second.v2"], ["status", "same"], ["status", "blocked"], ["result", "same"], ["result", "7"], ["result", "nosize"], ["suggest", "--intent", "louisville horde", "--", "--preset", "louisville"]]
        asks = [["next", "nowhere"], ["status", "nothing"], ["status", "99999"], ["status", "nojob"], ["status"], ["result", "nothing"], ["events", "-3"], ["session", "--name", ""], ["session", "--bad"], ["suggest"],
                ["suggest", "--intent", "ſtorm"], ["suggest", "--intent", "--x"], ["submit"], ["submit", "run", *R, "--", "--label", "x"], ["submit", "run", *C, *N, "--no-start", "--", "--label", "x"],
                ["submit", "run", *C, *N, "--resource", "gpu,bad", "--no-start", "--", "--label", "x"], ["submit", "run", *C, *N, *R, "--", "--mode", "bench"], ["submit", "run", *C, *N, *R],
                ["submit", "run", *C, *N, *R, "--size", "0", "--", "--label", "x"], ["submit", "run", *C, *N, *R, "--machine", "nowhere", "--", "--label", "x"], ["submit", "run", *C, *N, *R, "--install", "/nowhere", "--", "--label", "x"],
                ["submit", "run", *C, *N, *R, "--bench", "nope", "--", "--label", "x"], ["submit", "cmd", *C, *N, "--no-start", "--", "true"], ["submit", "cmd", *C, *N, "--machine", "flip", "--no-start", "--label", "x", "--", "true"],
                ["submit", "run", *C, *N, *R, "--what", "--", "--label", "x"], ["submit", "media", *C, *N, "--install", "opt", "--no-start", "--label", "x", "--", "true"],
                # refused at the submit instead of on the machine (2026-12-28)
                ["submit", "run", *C, *N, *R, "--", "--label", "x", "--flag a=1 --flag b=2"], ["submit", "run", *C, *N, *R, "--", "--label", "x", ""], ["submit", "run", *C, *N, *R, "--", "--label", "x", "--flag"],
                ["submit", "run", *C, *N, *R, "--", "--label", "x", "--nope"], ["submit", "run", *C, *N, *R, "--machine", "mac", "--rebind", "--", "--label", "x", "--record"], ["submit", "--help"], ["submit", "run", "--help"],
                ["submit", "run", *C, *N, *R, "--est", "5", "--", "--label", "x"], ["next", "--machine", "flip"], ["status", "0100-nothing"]]
        writes = [["session", "--progress", "zwei\nZeilen", "--intent", "x "], ["session", "--name", "Neu", "--session", "other"],
                  ["submit", "run", *C, *N, *R, "--", "--label", "old", "--preset", "storm"], ["submit", "run", *C, *N, *R, "--size", "77", "--goal", "g\nh", "--against", "a", "--against", "b c", "--cap", "240", "--", "--label", "ü x", "--route-seconds", "33", "--launcher", "steam"],
                  ["submit", "run", *C, *N, *R, "--machine", "mac", "--rebind", "--", "--label", "m", "--mode", "drive", "--route-seconds", "25", "--launcher", "direct", "--no-dashboard", "--no-mangohud"], ["submit", "run", *C, *N, *R, "--machine", "flip", "--rebind", "--install", "opt", "--", "--label", "f", "--quit-after", "25"],
                  ["submit", "run", *C, *N, *R, "--bench", "spin", "--", "--label", "b"], ["submit", "run", "--intent", "fog and storm", "--progress", "p", *N, *R, "--bench", "auto", "--", "--label", "b"],
                  ["submit", "run", *C, *N, *R, "--resource", "gpu, vram ,", "--", "--label", "x", "--env", "a=\n--launcher\n", "--flag", "a b"], ["submit", "cmd", *C, *N, "--no-start", "--label", "c", "--", "echo", "a  b", "--label", "z"],
                  ["submit", "media", *C, *N, "--no-start", "--label", "v", "--", "ffmpeg", "-i", "in.mp4", "out put.gif"], ["submit", "media", *C, *N, "--no-start", "--out", "a", "--out", "b", "--label", "v", "--", "ffmpeg", "in.mp4"],
                  ["submit", "mp", *C, *N, "--no-start", "--", "lab", "stock"], ["submit", "cmd", *C, *N, "--no-start", "--label", "c", "--", "x", "--prop", "a", "--option", "b", "--env", "c", "--vmarg", "d", "--out", "e", "--flag", "f", "--out"], ["submit", "run", *C, *N, *R, "--wait", "--", "--label", "w"],
                  ["submit", "cmd", *C, *N, "--label", "worker-is-there", "--", "true"], ["submit", "run", *C, *N, "--resource", "gpu", "--machine", "mac", "--rebind", "--", "--label", "worker-is-not"]]
        for name, src in sources:
            if name == "snapshot":   # its own jobs by id and label, and real submits once more
                some = rnd.sample(real, 40)
                reads = [c for c in reads if c[0] not in ("status", "result")] + [[c, k] for d in some[:20] for c, k in (("status", d.name.split("-")[0]), ("result", d.name.split("-", 1)[1]))]
                writes = [c for c in map(replay, some) if c]
            for cmd in reads + asks + writes:
                for sid in sess if cmd in writes or cmd[0] in ("session", "events") else list(sess)[:1]:
                    changes = cmd in writes or cmd in asks
                    got = []
                    for native in (0, 1):
                        q = t / "q"   # the same path for both: it is in the output
                        if changes:
                            shutil.rmtree(q, ignore_errors=True)
                        if not q.exists():
                            copy_queue(src, q)
                        e = {**env, "PZQ_DIR": str(q), "PZQ_SESSION": sid, "HOME": str(t / "home"), "PATH": path, "PZQ_MACHINES": str(t / "machines.conf"), "PYTHONPATH": str(t / "py"),
                             "PZQ_NATIVE" if native else "PZOPT_NO_NATIVE": ("" if cmd in asks else "only") if native else "1"}
                        waiter = None
                        if "--wait" in cmd:   # the worker's part: finish the job once it is there
                            waiter = threading.Thread(target=finish, args=(q,))
                            waiter.start()
                        r = subprocess.run([sh, *cmd], capture_output=True, cwd=ROOT, env=e)
                        if waiter:
                            waiter.join()
                        text = lambda b: b.decode(errors="backslashreplace")
                        files = "" if not changes else tree(q) if name == "odd" else "".join(tree(d) for d in [*sorted((q / "jobs").iterdir())[-2:], q / "sessions" / re.sub("[^A-Za-z0-9._-]", "_", sid), q / "machines"])
                        got.append((r.returncode, text(r.stdout), re.sub(r"(?m)^(.*queue\.sh: line )\d+", r"\1N", text(r.stderr)), files))
                        if changes:
                            shutil.rmtree(q)
                    for what, x, y in zip(("exit code", "stdout", "stderr", "files"), *got):
                        check(f"{name}: queue.sh {' '.join(cmd)[:90]!r} ({sess[sid]}): {what}", x, y)
                    n += 1
            shutil.rmtree(t / "q", ignore_errors=True)
    finally:
        for p in procs:
            p.kill()
        srv.shutdown()
        shutil.rmtree(t, ignore_errors=True)
    return f"{n} cases"


def finish(q):
    for _ in range(200):
        time.sleep(.1)
        new = [d for d in (q / "jobs").iterdir() if d.name.endswith("-w") and (d / "status").exists()]
        if new:
            time.sleep(1.5)
            put(new[0] / "result.txt", "exit 0\nverdict=valid\n")
            put(new[0] / "status", "done\n")
            return


def damaged(rnd, name, b):
    """What a crash, a full disk or a copy from Windows leaves of a text file."""
    lines = b.split(b"\n")
    half = len(lines) // 2
    yield "cut", b[:rnd.randrange(len(b) // 2, len(b))] if len(b) > 2 else b
    yield "empty", b""
    yield "nul", b[:len(b) * 2 // 3] + b"\0" * 99
    yield "crlf", b.replace(b"\n", b"\r\n")
    yield "header twice", b"\n".join([*lines[:half], lines[0], *lines[half:]])
    yield "blank line", b"\n".join([*lines[:half], b"", b" ", *lines[half:]])
    yield "nan", b"\n".join([*lines[:half], b"nan,nan,nan,nan,nan,nan,nan,nan,nan nan nan nan nan nan nan nan", *lines[half:]])
    yield "not ascii", b"\n".join([*lines[:half], "\u2028\u00df".encode() + b"\xff", *lines[half:]])
    yield "two lines", b"\n".join(lines[:2])
    yield "steps back", b"\n".join([*lines[:9], *lines[9:12][::-1], *lines[12:]])


def runs(a):
    import shutil
    import struct
    os.environ["PZOPT_NO_REMOTE"] = "1"
    for d in ("harness/grafana", "harness/ppl"):
        sys.path.insert(0, str(ROOT / d))
    import runio
    if not runio.lib():
        return "skipped: no compiler"
    native = runio._so
    import analyze
    import ingest
    rnd = random.Random(11)

    def both(what, f):
        """f() with and without the library: the same value, or the same kind of failure."""
        got = []
        for so in (False, native):
            runio._so = so
            try:
                got.append(f())
            except Exception as e:  # noqa: BLE001
                got.append(f"{type(e).__name__}: {e}")
        runio._so = native
        return check(what, *got)

    # repr(float), and the sums
    bits = [struct.unpack("d", struct.pack("Q", rnd.getrandbits(64)))[0] for _ in range(60000)]
    nums = [x for x in bits if x == x and abs(x) != float("inf")] + [2.0 ** k for k in range(-1074, 1024)] + [rnd.uniform(-1e4, 1e4) for _ in range(60000)]
    nums += [round(rnd.uniform(0, 1e5), k % 7) for k in range(60000)] + [10.0 ** k for k in range(-20, 25)] + [0.0, -0.0, 1.8e15 + 0.25]
    v = runio.array("d", nums)
    import ctypes
    size = ctypes.c_int64()
    check("repr", [repr(x) for x in nums], runio._take(native.pzr_repr(runio._addr(v), len(v), ctypes.byref(size)), size).decode().split("\n")[:-1])
    import math
    import statistics
    for k in range(200):
        x = runio.array("d", [round(rnd.expovariate(1 / 5000), rnd.choice((0, 3, 4))) for _ in range(rnd.choice((1, 2, 3, 50, 2000)))])
        total, squares = runio.exact_sums(x, 0, len(x), squares=True)
        check("fsum", math.fsum(x), runio.fsum(total))
        if sys.version_info >= (3, 11):
            check("pstdev", statistics.pstdev(x), runio.pstdev(len(x), total, squares))
        t = runio.Times(runio.array("q", [rnd.randrange(10 ** 7) for _ in x]))
        check("mean, median", (statistics.mean(t.us), statistics.median(t.us)), (t.mean(), t.median()))
    dirs = [Path(d) for d in a.run]
    if not dirs and (ROOT / "harness/runs").is_dir():
        dirs = sorted((d for d in (ROOT / "harness/runs").iterdir() if d.is_dir()), key=lambda d: d.name[-15:])[-20:]
    films = 0
    with tempfile.TemporaryDirectory() as t:
        cases = []
        for k, d in enumerate(dirs):  # copies of the text files: the tools write into a run
            files = [f for f in d.iterdir() if f.is_file() and f.suffix in (".out", ".txt", ".csv", ".log", ".opts", ".name", ".properties") and f.stat().st_size < 3e7]
            c = Path(t) / d.name
            c.mkdir(exist_ok=True)
            for f in files:
                shutil.copy2(f, c / f.name)
            cases.append(c)
            whole = {f.name: f.read_bytes() for f in files if f.name in (
                "pzopt-overlay.out", "mangohud.csv", "pzopt-pacing.out", "present.txt", "pzopt-frames.out", "pzopt-luaprof-frames.out",
                "pzopt-gpusections.out", "pzopt-gtab.out") and f.stat().st_size < 4e6}
            names = [n for n, _ in damaged(rnd, "", b"x\ny")]
            for n in rnd.sample(names, 3):
                c = Path(t) / f"{n.replace(' ', '_')}-{d.name}"
                c.mkdir(exist_ok=True)
                for f in files:
                    b = dict(damaged(rnd, f.name, whole[f.name]))[n] if f.name in whole else f.read_bytes()
                    (c / f.name).write_bytes(b)
                cases.append(c)
        for k in range(6):  # GPU sections with every tag the tools look for
            c = Path(t) / f"made-{k}"
            c.mkdir()
            rows = [f"{10 ** 14 + i} {rnd.choice(['liquidSim', 'liquidFilm', 'composite', 'chunks'])}{rnd.choice(['', '.swon', '.swoff', '.rlon', '.rloff'])} "
                    f"{rnd.randrange(10 ** rnd.randrange(1, 8))} {rnd.randrange(10 ** 5)}" for i in range(rnd.choice([1, 7, 900]))]
            (c / "pzopt-gpusections.out").write_text("# head\n" + "\n".join(rows) + rnd.choice(["\n", "", "\n12 liquidSim 1"]))
            cases.append(c)
        for c in cases:
            both(f"analyze {c.name}", lambda: repr(analyze.summarize(c)))
            both(f"ingest {c.name}", lambda: ingest.build_script(c)[0])
            for tool, needs in (("liquid-cost.py", "pzopt-gpusections.out"), ("sway/sections.py", "pzopt-gpusections.out"),
                                ("relief/sections.py", "pzopt-gpusections.out"), ("gtabsec.py", "pzopt-gtab.out")):
                if (c / needs).exists():
                    got = []
                    for off in ("1", "0"):
                        p = subprocess.run([sys.executable, ROOT / "harness" / tool, c], capture_output=True, text=True, env={**os.environ, "PZOPT_NO_NATIVE": off})
                        got.append(f"{p.stdout}{p.stderr.splitlines()[-1:]} exit {p.returncode}")
                    check(f"{tool} {c.name}", *got)
        # films, the crop at the edges and in the middle
        try:
            import capture
            import numpy as np
        except ImportError:
            np = None
        if np is not None:
            rng = np.random.default_rng(3)
            for k in range(60):
                w, h, n = int(rng.integers(1, 70)), int(rng.integers(1, 50)), int(rng.integers(2, 12))
                x = (rng.integers(0, 256, (n, h, w, 4), np.uint8) // (1 + 39 * (k % 2))).astype(np.uint8)
                x0, y0 = int(rng.integers(0, w)), int(rng.integers(0, h))
                x1, y1 = int(rng.integers(x0 + 1, w + 1)), int(rng.integers(y0 + 1, h + 1))
                x.tofile(Path(t) / "film")
                d = np.abs(np.diff(capture.lum(x[:, ::-1, :, :3][:, y0:y1, x0:x1].astype(np.float32)), axis=0))
                j, total = runio.jumps(Path(t) / "film", n, w, h, x0, y0, x1 - x0, y1 - y0)
                check("capture jumps", (d > 24).reshape(len(d), -1).sum(1).tolist(), list(j))
                check("capture sum", float(d.sum()), total)
                films += 1
        follower(ingest, Path(t) / "follow")
    return f"{len(dirs)} runs, {len(cases) - len(dirs)} broken or made up, {films} films"


def follower(ingest, t):
    """RunIndex must answer as the plain walk over every run dir does, whatever changes between two questions."""
    import time
    roots = [t / "a/harness/runs", t / "b/harness/runs"]
    for x in roots:
        x.mkdir(parents=True)
    plain, ingest.run_roots = ingest.run_roots, lambda checked=True: [x for x in roots if x.is_dir()] if checked else roots
    old = time.time() - 9000

    def run(root, name, *files, at=old):
        d = root / name
        d.mkdir(exist_ok=True)
        for f in files:
            (d / f).write_text("x")
            os.utime(d / f, (at, at))
        return d
    try:
        index, known = ingest.RunIndex(), {}
        stamp = "20260101-0000%02d"
        for k in range(12):
            run(roots[k % 2], f"r{k}-" + stamp % k, "pzopt-overlay.out", "sysmon.csv", "console.txt")
        steps = [lambda: None, lambda: run(roots[0], "new-" + stamp % 20, "pzopt-overlay.out", at=old), lambda: run(roots[1], "r1-" + stamp % 1, "judge.json", at=old + 500),
                 lambda: run(roots[0], "r2-" + stamp % 2, "added.txt", at=old + 700), lambda: run(roots[0], "live-" + stamp % 21, "pzopt-overlay.out", "sysmon.csv", at=time.time()),
                 lambda: run(roots[1], "unnamed", "pzopt-overlay.out"), lambda: run(roots[1], "empty-" + stamp % 22), lambda: (roots[1] / ("r3-" + stamp % 3)).rename(t / "gone"),
                 lambda: run(roots[1], "r1-" + stamp % 1, "judge.json", at=old + 900)]
        for k, step in enumerate(steps):
            step()
            want = sorted((str(d), m) for d, m in ingest.pending_runs(known, 0.0))
            check(f"follower: pending after step {k}", want, sorted((str(d), m) for d, m in index.pending(known, 0.0)))
            known.update({Path(d).name: m for d, m in want})
            check(f"follower: live run after step {k}", roots[0] / ("live-" + stamp % 21) if k >= 4 else None, index.live())
    finally:
        ingest.run_roots = plain


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parts = {"px": px, "audit": audit, "methods": methods, "map": map_, "sections": sections, "install": install, "queue": queue, "runs": runs}
    ap.add_argument("part", nargs="*", choices=[*parts, []], default=[])
    ap.add_argument("--class-dir", action="append", default=[])
    ap.add_argument("--cells", type=int, default=48)
    ap.add_argument("--run", action="append", default=[])
    ap.add_argument("--queue-dir")
    ap.add_argument("--queues", type=int, default=300)
    ap.add_argument("--seed", type=int, default=1)
    a = ap.parse_args()
    for p in a.part or parts:
        before = failures
        info = parts[p](a)
        print(f"{p}: {'DIFFERENT' if failures > before else info if info.startswith('skipped') else 'identical, ' + info}")
    return 1 if failures else 0


if __name__ == "__main__":
    sys.exit(main())
