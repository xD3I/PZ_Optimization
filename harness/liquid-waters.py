#!/usr/bin/env python3
"""A liquid_rig=waters run by its steps: liquid-waters.py <run dir> [--png DIR] [--at S,S] [--crop x0,y0,x1,y1] [--scale F]

Prints per step the GPU sections of the water and the liquid (mean us a frame, over all frames of the step, its first second left out), the
frame rate and the rig's lines; --png: the captured pictures (--prop devCapture) at S seconds into each step as <step>-<words>-<S>.png."""
import argparse, re, collections
from pathlib import Path
a = argparse.ArgumentParser(); a.add_argument("run", type=Path); a.add_argument("--png", type=Path); a.add_argument("--at", default="6"); a.add_argument("--crop"); a.add_argument("--scale", type=float, default=1.0)
A = a.parse_args(); con = open(next(p for p in (A.run / "console.txt", A.run / "console.log") if p.exists()), errors="replace").read()
for m in re.finditer(r"harness: waters: (?!step).*", con): print(m.group(0)[:330])
S = [(int(m[0]), m[1], int(m[2]), int(m[3])) for m in re.findall(r"harness: waters: step (\d+) (\S+) epoch_ms=(\d+) ns=(\d+)", con)]
f = A.run / "pzopt-gpusections.out"
if f.exists() and S:
    L = [l.split() for l in open(f) if l[0] != "#"]; L = [(int(p[0]), p[1].partition(".")[0], int(p[2]) / 1e3, int(p[3]) / 1e3) for p in L if len(p) >= 4]
    for i, (n, w, ms, ns) in enumerate(S):
        end = S[i + 1][3] if i + 1 < len(S) else ns + int((S[1][3] - S[0][3]) if len(S) > 1 else 8e9)
        g, c, k = collections.Counter(), collections.Counter(), collections.Counter()
        for t, s, u, v in L:
            if ns + 1e9 < t < end: g[s] += u; c[s] += v; k[s] += 1
        fr = max(k.values(), default=1); want = [s for s in g if s.startswith("liquid") or s in ("water", "puddles", "chunks", "waterShore")]
        print(f"{n:2d} {w:26s} {fr / max(1e-9, (end - ns) / 1e9 - 1):5.0f} fps  water+liquid {sum(g[s] for s in g if s.startswith('liquid') or s == 'water') / fr:6.0f} us | " + "  ".join(f"{s} {g[s] / fr:.0f} ({c[s] / fr:.0f} cpu)" for s in sorted(want)))
if A.png and S and (A.run / "capture/index.txt").exists():
    import sys; sys.path.insert(0, str(Path(__file__).parent / "ppl"))
    from capture import load
    from PIL import Image
    F, T = load(str(A.run)); A.png.mkdir(parents=True, exist_ok=True)
    for n, w, ms, ns in S:
        for s in map(float, A.at.split(",")):
            i = int(abs(T - ms - s * 1000).argmin())
            if abs(T[i] - ms - s * 1000) > 1500: continue
            im = Image.fromarray(F[i])
            if A.crop: im = im.crop(tuple(int(v) for v in A.crop.split(",")))
            if A.scale != 1: im = im.resize((int(im.width * A.scale), int(im.height * A.scale)))
            im.save(A.png / f"{n:02d}-{w.replace(':', '_')}-{s:g}.png")
