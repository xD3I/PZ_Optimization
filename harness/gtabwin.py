#!/usr/bin/env python3
"""Paired within-run A/B over a time window of pzopt-gtab.out (gtw-chars 2026-12-04).

  harness/gtabwin.py <run> <from_s> <to_s> <group 1|2> <col,col,...>

Seconds are relative to route_start_epoch_ms; cols are gt, wall or section names from the header. Each on-run of
consecutive frames is compared with the mean of its two off neighbours; +- is the standard error over the on-runs."""
import sys, statistics
run, t_from, t_to, group = sys.argv[1], float(sys.argv[2]), float(sys.argv[3]), int(sys.argv[4])
cols = sys.argv[5].split(',')
kv = dict(l.rstrip("\n").split("=",1) for l in open(run+"/pzopt-bench.out") if "=" in l)
rs = int(kv["route_start_epoch_ms"])
hdr=None; rows=[]
for l in open(run+"/pzopt-gtab.out"):
    if l.startswith('#'): hdr=l; continue
    p=l.split(); t=(int(p[0])-rs)/1000
    if t_from<=t<t_to: rows.append(p)
names=hdr.split('then ns per section:')[1].split('(')[0].split()
def col(c):
    if c=='gt': return 2
    if c=='wall': return 4
    return 6+names.index(c)
bit = 1 if group==1 else 2
# runs of consecutive same-phase frames
runs=[]
for p in rows:
    ph = 1 if int(p[1]) & bit else 0
    if runs and runs[-1][0]==ph: runs[-1][1].append(p)
    else: runs.append([ph,[p]])
print(f"{len(rows)} frames, {len(runs)} phase runs, t {t_from}..{t_to}")
for c in cols:
    i=col(c)
    m=lambda L: sum(float(x[i]) for x in L)/len(L)/1e6
    on=[x for ph,L in runs if ph for x in L]; off=[x for ph,L in runs if not ph for x in L]
    d=[]
    for k in range(1,len(runs)-1):
        ph,L=runs[k]
        if ph==1 and runs[k-1][0]==0 and runs[k+1][0]==0:
            d.append(m(L)-(m(runs[k-1][1])+m(runs[k+1][1]))/2)
    se=statistics.stdev(d)/len(d)**0.5 if len(d)>1 else float('nan')
    print(f"{c:22s} on {m(on):.3f} off {m(off):.3f} on-off {m(on)-m(off):+.3f}  paired {statistics.mean(d):+.3f} +- {se:.3f} (SE, n={len(d)})")
