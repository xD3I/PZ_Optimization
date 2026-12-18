"""cold.py <shared> <flag regex> <skip> [maxlines]: loops outside the hot list whose scan flags match; one region once (read.txt)."""
import sys,os,re
S=sys.argv[1]; F=re.compile(sys.argv[2]); sk=int(sys.argv[3]); M=int(sys.argv[4]) if len(sys.argv)>4 else 9; LIM=29000
W=os.path.expanduser('~/pzopt-wt/loops/decompiled/'); P=S+'/read.txt'; seen=set(open(P).read().split('\n')); used=n=0; new=[]; tot=0
over={os.path.relpath(os.path.join(d,f),os.path.expanduser('~/pzopt-wt/loops/src/overrides')) for d,_,fs in os.walk(os.path.expanduser('~/pzopt-wt/loops/src/overrides')) for f in fs}
rows=[l.rstrip('\n').split('\t') for l in open(S+'/scan/loops.tsv')]
spans=[]
for p in rows:
    f,ln=p[0].rsplit(':',1); ln=int(ln); k=f'decompiled/{f}:{ln}'
    if not F.search(p[7]) or k in seen: continue
    if any(a==f and b<=ln<=c for a,b,c in spans[-6:]): continue
    tot+=1
    if tot<=sk: continue
    ls=open(W+f,errors='replace').read().split('\n')[ln-1:ln-1+int(p[1])]; ind=len(ls[0])-len(ls[0].lstrip()); out=[]
    for q in ls:
        t=re.sub(r'\s*//.*$','',q).strip()
        if t in('','{','}','};','} else {'): continue
        out.append(' '*((len(q)-len(q.lstrip())-ind)//4)+t[:105])
    blk=f"# {f[:-5]}:{ln} {p[8].split('(')[0].split('.')[-1]} {'(ours) ' if f in over else ''}[{p[7]}]\n"+'\n'.join(out[:M])+(f'\n…+{len(out)-M}' if len(out)>M else '')
    if used+len(blk.encode())>LIM: print(f'STOPPED after {n}'); break
    used+=len(blk.encode())+1; print(blk); new.append(k); spans.append((f,ln,ln+int(p[1]))); n+=1
open(P,'a').write('\n'.join(new)+'\n')
