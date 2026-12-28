#!/usr/bin/env python3
"""keepmodes.py <run dir>...: a run with devKeepModes=kept,skip,... (pzopt.KeepPicture): frame time per mode over the route window.
The frame time is the mean of each period's frames (its first SETTLE ms left out: frames still in flight); paired differences against the
first mode take each period with the nearest one of the other mode. Also the threads' load per mode when the overlay log has them."""
import csv, glob, re, statistics as st, sys
SETTLE = 80
for run in sys.argv[1:]:
    con = open(f'{run}/console.txt', errors='replace').read()
    m = re.search(r': modes (\S+) every (\d+) ms from epoch_ms (\d+)', con)
    if not m:
        print(run, 'no modes line'); continue
    modes, ms, t0 = m[1].split(','), int(m[2]), int(m[3])
    sch = dict(l.strip().split('=', 1) for l in open(f'{run}/pzopt-schedule.out') if '=' in l)
    a, b = int(sch['route_start_epoch_ms']), int(sch.get('route_end_epoch_ms') or 0) or 10**15
    dr = re.search(r'log_end_epoch_ms=(\d+)', open(f'{run}/pzopt-schedule.out').read())
    if dr and int(dr[1]): b = int(dr[1])
    per = {}
    for r in csv.DictReader(l for l in open(f'{run}/pzopt-overlay.out') if not l.startswith('#')):
        try: t, f = int(r['epoch_ms']), float(r['frametime'])
        except (ValueError, KeyError, TypeError): continue
        if t < max(a, t0) or t > b: continue
        k, at = divmod(t - t0, ms)
        if at < SETTLE + f: continue
        per.setdefault(k, []).append(f)
    by = {}
    for k, v in per.items():
        if len(v) >= 5: by.setdefault(modes[k % len(modes)], {})[k] = sum(v) / len(v)
    print(run.rstrip('/').split('/')[-1])
    base = by.get(modes[0], {})
    for name in dict.fromkeys(modes):
        q = by.get(name, {}); v = list(q.values())
        if not v: continue
        fr = [f for k, l in per.items() if modes[k % len(modes)] == name for f in l]; fr.sort()
        s = f'  {name:6s} {len(v):3d} periods  mean {st.mean(v):6.3f} ms ({1000/st.mean(v):6.1f} fps)  p50 {fr[len(fr)//2]:6.3f}  p99 {fr[int(len(fr)*.99)]:6.2f}'
        if name != modes[0] and base:
            d = [x - st.mean([base[j] for j in (k - 1, k + 1, k - 2, k + 2, k - 3, k + 3) if j in base][:2]) for k, x in q.items() if any(j in base for j in (k - 1, k + 1, k - 2, k + 2, k - 3, k + 3))]
            if len(d) > 2: s += f'  against {modes[0]}: {st.mean(d):+.3f} +- {2*st.stdev(d)/len(d)**.5:.3f} ms'
        print(s)
