#!/usr/bin/env python3
"""liquid-prof.py <run dir>: what the liquid blood costs while walking and zooming (LiquidRig steps flood, walk, walkstock).

Every walk step is the same walk and zoom by the clock; "walk" has the liquid, "walkstock" the game's own blood. The first
2 s of a step (blood switched over, camera back) are left out. Frames: pzopt-overlay.out; GPU: pzopt-gpusections.out."""
import re, sys, statistics as st
from collections import defaultdict
from pathlib import Path
R = Path(sys.argv[1]); SKIP = 2.0
steps, zooms, cur = [], [], None
for l in open(R / "console.txt", errors="replace"):
    m = re.search(r"liquid: prof (step (\d+) (\w+)|zoom ([\d.]+)|end: game thread ([\d.]+) us a frame).*epoch_ms=(\d+) ns=(\d+)", l)
    if not m: continue
    e, n = int(m[6]) / 1e3, int(m[7])
    if m[2]: steps.append(dict(i=int(m[2]), v=m[3], e0=e, n0=n, z=[(e, n, None)]))
    elif m[4]: steps[-1]["z"].append((e, n, float(m[4])))
    else: steps[-1].update(e1=e, n1=n, gt=float(m[5]))
end = [l for l in open(R / "console.txt", errors="replace") if "route end" in l]
frames = []
for l in open(R / "pzopt-overlay.out"):
    p = l.strip().split(",")
    try: frames.append((int(p[8]) / 1e3, float(p[1]), float(p[2])))
    except (ValueError, IndexError): pass
gpu = defaultdict(list)
for l in open(R / "pzopt-gpusections.out"):
    p = l.split()
    if len(p) == 4 and p[0].isdigit(): gpu[p[1].split(".")[0]].append((int(p[0]), int(p[2]) / 1e3, int(p[3]) / 1e3))
def pct(v, q): v = sorted(v); return v[min(len(v) - 1, int(q * len(v)))]
length = max((b["e0"] - a["e0"] for a, b in zip(steps, steps[1:])), default=20.0)
rows = defaultdict(list)
print(f"{'step':<12}{'frames':>7}{'fps':>7}{'mean':>7}{'p50':>7}{'p99':>7}{'p99.9':>7}{'max':>7} ms | GPU ms/frame | liquid GPU us/frame (render thread us) | liquid game thread us")
for s in steps:
    if not s["v"].startswith("walk"): continue
    a, b = s["e0"] + SKIP, s.get("e1", s["e0"] + length) - 0.2
    f = [x for x in frames if a <= x[0] < b]
    if len(f) < 50: continue
    ms = [x[1] for x in f]; n = len(ms); off = s["n0"] / 1e9 - s["e0"]
    sec = {k: [x for x in v if a <= x[0] / 1e9 - off < b] for k, v in gpu.items()}
    liq = {k: (sum(x[1] for x in v) / n, sum(x[2] for x in v) / n) for k, v in sec.items() if k.startswith("liquid") and v}
    # by zoom: the level the wheel was last set to
    byz = defaultdict(list)
    for (t0, _, z), nx in zip(s["z"], s["z"][1:] + [(b, 0, 0)]):
        byz[z or 0.0] += [x[1] for x in f if t0 <= x[0] < nx[0]]
    r = dict(fps=1000 * n / sum(ms), mean=st.mean(ms), p50=pct(ms, .5), p99=pct(ms, .99), p999=pct(ms, .999), max=max(ms), gpu=sum(sum(x[1] for x in v) for k, v in sec.items() if k == "world") / n / 1e3,
             gms=st.mean(x[2] for x in f), liq=sum(x[0] for x in liq.values()), rt=sum(x[1] for x in liq.values()), gt=s.get("gt", 0.0), byz={k: st.mean(v) for k, v in byz.items() if v}, parts=liq)
    rows[s["v"] + ("" if any(q["v"] == "flood" and q["i"] < s["i"] for q in steps) or not any(q["v"] == "flood" for q in steps) else " (clean)")].append(r)
    print(f"{s['i']:<2}{s['v']:<10}{n:>7}{r['fps']:>7.1f}{r['mean']:>7.2f}{r['p50']:>7.2f}{r['p99']:>7.2f}{r['p999']:>7.2f}{r['max']:>7.1f}    | {r['gms']:.2f} (world {r['gpu']:.2f}) | {r['liq']:.0f} ({r['rt']:.0f}) " + " ".join(f"{k[6:]}={x[0]:.0f}" for k, x in liq.items()) + f" | {r['gt']:.0f}")
print()
for v, rr in rows.items():
    print(f"{v:<16} " + "  ".join(f"{k} {st.mean(r[k] for r in rr):.2f}" for k in ("fps", "mean", "p50", "p99", "p999", "gms", "liq", "rt", "gt")))
    zs = sorted({z for r in rr for z in r["byz"]})
    print("   frame ms by zoom: " + "  ".join(f"{z:.2f}: {st.mean(r['byz'][z] for r in rr if z in r['byz']):.2f}" for z in zs))
