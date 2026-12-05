#!/usr/bin/env python3
import re,sys,collections
tot=collections.Counter(); n=0; big=0; ms=[]
sq=0; ob=0; mv=0
for l in open(sys.argv[1],errors='replace'):
    if 'chunk removal' not in l: continue
    m=re.search(r'squares (\d+) objects (\d+) movers (\d+): ([\d.]+) ms \((.*)\)',l)
    if not m: continue
    n+=1; t=float(m.group(4)); ms.append(t)
    sq+=int(m.group(1)); ob+=int(m.group(2)); mv+=int(m.group(3))
    for p in m.group(5).split(', '):
        k,v=p.rsplit(' ',1); tot[k]+=float(v)
ms.sort()
print("removals logged %d, total %.1f ms, mean %.2f, max %.2f; squares %d objects %d movers %d"%(n,sum(ms),sum(ms)/max(n,1),ms[-1] if ms else 0,sq,ob,mv))
print(", ".join("%s %.1f"%(k,v) for k,v in tot.most_common()))
for l in open(sys.argv[1],errors='replace'):
    if 'chunk shift' in l: pass
