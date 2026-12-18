"""dense.py <shared> <from> <to> [maxlines]: the loops ranked from..to, loop body only, comments and braces stripped, each source region once (regions in <shared>/read.txt are skipped and new ones added)."""
import sys,os,re,collections
S=sys.argv[1]; a,b=int(sys.argv[2]),int(sys.argv[3]); M=int(sys.argv[4]) if len(sys.argv)>4 else 11; force='--again' in sys.argv; LIM=29000; used=0; W=os.path.expanduser('~/pzopt-wt/loops/')
rows=[l.rstrip('\n').split('\t') for l in open(S+'/'+os.environ.get('RANK','rank.tsv'))][1:]
idx=collections.defaultdict(list)
for root,sc in(('src/','scan-src'),('decompiled/','scan')):
    for l in open(f'{S}/{sc}/loops.tsv'):
        p=l.rstrip('\n').split('\t'); f,ln=p[0].rsplit(':',1); cls=re.sub(r'^(overrides|pzopt|shims|vendor)/','',f)[:-5]; m=re.sub(r'\(.*','',p[8]).split('.')[-1]
        idx[(root,cls,m)].append((int(ln),int(ln)+int(p[1])-1,root+f))
read=S+'/read.txt'; seen=set(open(read).read().split('\n')) if os.path.exists(read) else set(); new=[]; cache={}; n=0
def text(f): return cache.setdefault(f,open(W+f,errors='replace').read().split('\n')) if f not in cache else cache[f]
for i,r in enumerate(rows[a:b],a):
    c=r[1].split('$')[0]; m=r[2].split('(')[0]; lam=re.match(r'lambda\$(\w+)\$',m); m=lam.group(1) if lam else m; line=int(r[4]); spans=[]
    s=idx.get(('src/',c,m),[]); 
    if s: spans=sorted(s,key=lambda x:abs(x[0]-line))[:1]
    elif not any(k[0]=='src/' and k[1]==c for k in idx):
        d=sorted(idx.get(('decompiled/',c,m),[])); o=int(r[3]); spans=d[o:o+1] or d[:1]
    for x,y,f in spans:
        k=f'{f}:{x}'
        if k in seen and not force: continue
        ls=text(f)[x-1:y]; ind=len(ls[0])-len(ls[0].lstrip()); out=[]
        for q in ls:
            q=re.sub(r'\s*//.*$','',q); t=q.strip()
            if t in('','{','}','};','} else {'): continue
            out.append(' '*((len(q)-len(q.lstrip())-ind)//3)+t[:112])
        tr=max(int(z) for z in r[8::4])
        blk=f"#{i} {r[0]} {tr/1e6:.1f}M {f.split('/',2)[-1] if f[0]=='s' else f[11:]}:{x} {m}\n"+'\n'.join(out[:M])+(f'\n…+{len(out)-M}' if len(out)>M else '')
        if used+len(blk.encode())>LIM: print(f'STOPPED before rank {i}'); open(read,'a').write('\n'.join(new)+'\n'); sys.exit()
        used+=len(blk.encode())+1; print(blk); seen.add(k); new.append(k); n+=1
open(read,'a').write('\n'.join(new)+'\n'); print('shown',n)
