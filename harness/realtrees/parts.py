"""parts.py RUN: mean frame and GPU ms of every stretch between two live_set marks (the first 2 s of each left out)"""
import csv, re, sys
from pathlib import Path
r = Path(sys.argv[1]); t0 = float(re.search(r"route_start_epoch_ms=(\d+)", (r / "pzopt-schedule.out").read_text())[1])
f = [tuple(map(float, x)) for x in csv.reader(open(r / "pzopt-overlay.out")) if len(x) == 9 and x[0] != "fps"]
m = [(float(a[2]), a[1]) for a in re.finditer(r"live_set (\S+=\S+) at t=([\d.]+)s", (r / "console.txt").read_text(errors="replace"))]; m.append((m[-1][0] + 10, "end"))
for (a, n), (b, _) in zip(m, m[1:]):
    w = [x for x in f if t0 + (a + 2) * 1e3 < x[8] < t0 + b * 1e3]
    if w: print(f"{n:20s} {len(w):6d} frames  {sum(x[1] for x in w) / len(w):6.2f} ms  gpu {sum(x[2] for x in w) / len(w):6.2f}")
