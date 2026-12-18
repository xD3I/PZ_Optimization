"""nests.py <shared> <min depth> [maxlines] [max depth]: outermost loops whose body nests that deep, unread ones only, deepest first; skips debug / editor code last."""
import sys,os,re
S=sys.argv[1]; D=int(sys.argv[2]); M=int(sys.argv[3]) if len(sys.argv)>3 else 14; X=int(sys.argv[4]) if len(sys.argv)>4 else 99; LIM=29000
W=os.path.expanduser('~/pzopt-wt/loops/decompiled/'); P=S+'/read.txt'; seen=set(open(P).read().split('\n'))
rows=[l.rstrip('\n').split('\t') for l in open(S+'/scan/loops.tsv')]; by={}
for p in rows: f,l=p[0].rsplit(':',1); by.setdefault(f,[]).append((int(l),int(p[1]),int(p[2]),p))
todo=[]
for f,v in by.items():
    v.sort(key=lambda t:(t[0],t[2]))
    for l,n,d,p in v:
        if d!=1: continue
        inn=[t for t in v if l<=t[0]<l+n]; m=max(t[2] for t in inn)
        if D<=m<=X and any(f'decompiled/{f}:{t[0]}' not in seen for t in inn if t[2]==m): todo.append((bool(re.search(r'[Dd]ebug|Editor|UI3DScene|zombie/gizmo|EditVehicle',f)),-m,f,l,n,p,inn))
todo.sort(key=lambda t:t[:4]); used=n0=0; new=[]
for dbg,m,f,l,n,p,inn in todo:
    ls=open(W+f,errors='replace').read().split('\n')[l-1:l-1+n]; ind=len(ls[0])-len(ls[0].lstrip()); out=[]
    for q in ls:
        t=re.sub(r'\s*//.*$','',q).strip()
        if t in('','{','}','};','} else {','continue;','break;'): continue
        out.append(' '*((len(q)-len(q.lstrip())-ind)//4)+t[:88])
    blk=f"# {f[:-5]}:{l} {p[8].split('(')[0].split('.')[-1]} d{-m}\n"+'\n'.join(out[:M])+(f'\n…+{len(out)-M}' if len(out)>M else '')
    if used+len(blk.encode())>LIM: print(f'STOPPED after {n0} of {len(todo)}'); break
    used+=len(blk.encode())+1; print(blk); n0+=1; new+= [f'decompiled/{f}:{t[0]}' for t in inn]
open(P,'a').write('\n'.join(new)+'\n')
