#!/usr/bin/env python3
"""report.py [--csv out.csv] results/*.json : one table per class; rows = methods, columns = parameter values, cell = ns +-err (B/op if >= 8)."""
import json,sys,collections
a=sys.argv[1:]; out=None
if a and a[0]=='--csv': out=a[1]; a=a[2:]
T=collections.defaultdict(lambda:collections.defaultdict(dict)); rows=[]
for f in a:
    tag=f.split('/')[-1][:-5]
    for r in json.load(open(f)):
        _,c,m=r['benchmark'].rsplit('.',2); p=r.get('params') or {}; pk=' '.join(f'{k}={v}' for k,v in p.items())
        pm=r['primaryMetric']; al=r['secondaryMetrics'].get('gc.alloc.rate.norm',{}).get('score',0) or 0
        T[c][m][pk]=(pm['score'],float(pm['scoreError']),al); rows.append((tag,c,m,pk,pm['score'],pm['scoreError'],pm['scorePercentiles']['50.0'],al))
if out:
    with open(out,'w') as f:
        f.write('batch,class,method,params,ns,err999,median,bytes_per_op\n'); [f.write(','.join(map(str,r))+'\n') for r in rows]
def n(x): return f'{x:.0f}' if x>=100 else f'{x:.1f}' if x>=10 else f'{x:.2f}'
for c,ms in T.items():
    ks=list(dict.fromkeys(k for v in ms.values() for k in v)); w=max(map(len,ms)); print(f'== {c} (ns/op)'); print(' '*w,*(f'{k:>20}' for k in ks))
    for m,v in sorted(ms.items()): print(f'{m:<{w}}',*(f"{n(v[k][0])+'±'+n(v[k][1])+(' '+n(v[k][2])+'B' if v[k][2]>=8 else ''):>20}" if k in v else ' '*20 for k in ks))
