"""hot.py RUN [frame]: the game thread's samples under a frame (default pzoptBush / RealTrees) while a live_set key was on, by child and by leaf"""
import sys, re, collections
from pathlib import Path
r = Path(sys.argv[1]); want = sys.argv[2] if len(sys.argv) > 2 else "RealTrees"
t0 = float(re.search(r"route_start_epoch_ms=(\d+)", (r / "pzopt-schedule.out").read_text())[1])
m = [(t0 + float(a[2]) * 1e3, a[1] == "true") for a in re.finditer(r"live_set real\w+=(\w+) at t=([\d.]+)s", (r / "console.txt").read_text(errors="replace"))]
F, t, H, tot = {}, 0, {}, {True: 0, False: 0}
for l in open(r / "pzopt-stacks.out", errors="replace"):
    p = l.split()
    if not p or l[0] == "#": continue
    if p[0] == "f": F[p[1]] = p[2]; continue
    if p[0] == "t": t = float(p[1]); continue
    on = [o for a, o in m if a + 1e3 < t]
    if not on: continue
    s = [F.get(k, k) for k in p[0].split(";")]; n = int(p[1]); tot[on[-1]] += n; h = H.setdefault(on[-1], collections.Counter())
    for f in set(s): h[f] += n
    i = next((i for i, f in enumerate(s) if want in f), None)
    if i is not None: h["> " + s[-1]] += n
print("samples on / off", tot); a, b = H.get(True, {}), H.get(False, {})
for f, n in sorted(a.items(), key=lambda x: -(x[1] / max(tot[True], 1) - b.get(x[0], 0) / max(tot[False], 1)))[:45]: print(f"{100 * n / max(tot[True], 1):5.1f} % on {100 * b.get(f, 0) / max(tot[False], 1):5.1f} % off  {f}")
