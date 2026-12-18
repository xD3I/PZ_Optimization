"""pages.py <shared> <readers>: writes every unread outermost loop (whole body) into pages/<reader letter><nn>.txt, packages kept together."""
import sys,os,re
S=sys.argv[1]; N=int(sys.argv[2]); W=os.path.expanduser('~/pzopt-wt/loops/decompiled/'); seen=set(open(S+'/read.txt').read().split('\n')); by={}
for l in open(S+'/scan/loops.tsv'):
    p=l.rstrip('\n').split('\t'); f,n=p[0].rsplit(':',1); by.setdefault(f,[]).append((int(n),int(p[1]),int(p[2]),p))
blk=[]; ours=os.path.expanduser('~/pzopt-wt/loops/src/overrides/')
for f in sorted(by):
    src=open(W+f,errors='replace').read().split('\n'); head=False
    for n,c,d,p in sorted(by[f],key=lambda t:(t[0],t[2])):
        if d!=1 or all(f'decompiled/{f}:{t[0]}' in seen for t in by[f] if n<=t[0]<n+c): continue
        ls=src[n-1:n-1+c]; ind=len(ls[0])-len(ls[0].lstrip()); o=[]
        for q in ls:
            t=re.sub(r'\s*//.*$','',q).strip()
            if t in('','{','}','};','} else {','});'): continue
            if re.fullmatch(r'[\w.<>\[\], ]+ [a-zA-Z0-9_]+;',t) and not t.startswith(('return','break','continue','throw')): continue
            o.append(' '*((len(q)-len(q.lstrip())-ind)//4)+t[:170])
        h='' if head else f"=== {f[:-5]}{' (ours)' if os.path.exists(ours+f) else ''}\n"; head=True
        blk.append(f"{h}# {n} {p[8].split('(')[0].split('.')[-1]}\n"+'\n'.join(o[:70])+(f'\n…+{len(o)-70}' if len(o)>70 else ''))
os.makedirs(S+'/pages',exist_ok=True); tot=sum(len(b) for b in blk); per=tot/N; r=0; acc=0; pg=1; cur=[]; size=0; cnt={}
def flush():
    global cur,size,pg
    if cur: open(f"{S}/pages/{chr(65+r)}{pg:02d}.txt",'w').write('\n'.join(cur)+'\n'); cnt[r]=cnt.get(r,0)+1; pg+=1; cur=[]; size=0
for b in blk:
    if acc>per*(r+1) and r<N-1: flush(); r+=1; pg=1
    if size+len(b)>46000: flush()
    cur.append(b); size+=len(b)+1; acc+=len(b)+1
flush(); print('loops',len(blk),'bytes',tot,'pages',cnt)
