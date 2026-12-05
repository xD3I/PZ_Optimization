#!/usr/bin/env python3
"""rescue.py <run> [--route]: frames over 9 / 16.7 ms that would fall under if a section were removed (all / half)."""
import re,sys,os
run=sys.argv[1]; route='--route' in sys.argv
lo,hi=0,1<<62
if route:
    kv=dict(l.rstrip('\n').split('=',1) for l in open(os.path.join(run,'pzopt-bench.out')) if '=' in l)
    lo,hi=int(kv['route_start_epoch_ms']),int(kv['route_end_epoch_ms'])
names=[];rows=[]
for line in open(os.path.join(run,'pzopt-gtab.out')):
    if line.startswith('#'):
        names=re.search(r"ns per section: (.*?)\s+\(",line).group(1).split(); continue
    f=[int(x) for x in line.split()]
    if lo<=f[0]<=hi: rows.append(f)
ix={n:6+i for i,n in enumerate(names)}
for sec in ("islRecalc","islUnload","animalLos"):
    for t in (9.0,16.7):
        slow=[r for r in rows if r[4]/1e6>t]
        full=sum(1 for r in slow if (r[4]-r[ix[sec]])/1e6<=t)
        half=sum(1 for r in slow if (r[4]-r[ix[sec]]/2)/1e6<=t)
        print("%-10s >%4.1f ms: %4d frames, removing it: %3d under, halving: %3d"%(sec,t,len(slow),full,half))
