"""show.py <shared> <from> <to>: source of the hot loops by rank (merged per file region). Overrides / pzopt by line; jar classes by method name in decompiled/."""
import sys,os,re
S=sys.argv[1]; a,b=int(sys.argv[2]),int(sys.argv[3]); W=os.path.expanduser('~/pzopt-wt/loops/')
rows=[l.rstrip('\n').split('\t') for l in open(S+'/rank.tsv')][1:][a:b]; scan={}
def loopsof(f,base):
    import subprocess
    return None
def block(ls,i):
    n=0; seen=False
    for j in range(i,min(i+26,len(ls))):
        n+=ls[j].count('{')-ls[j].count('}'); seen|='{' in ls[j]
        if seen and n<=0: return j
        if not seen and ls[j].rstrip().endswith(';') and not ls[j].lstrip().startswith('for'): return j
    return min(i+24,len(ls)-1)
done={}
for r in rows:
    c=r[1].split('$')[0]+'.java'; f=next((W+d+c for d in('src/overrides/','src/pzopt/','src/shims/') if os.path.exists(W+d+c)),None); m=r[2].split('(')[0]
    if f:
        ls=open(f).read().split('\n'); i=int(r[4])-1
        while i>0 and not re.search(r'\b(for|while|do)\b',ls[i]) and int(r[4])-1-i<6: i-=1
        if not re.search(r'\b(for|while|do)\b',ls[i]): i=int(r[4])-1
        spans=[(i,block(ls,i))]
    else:
        f=W+'decompiled/'+c
        if not os.path.exists(f): continue
        ls=open(f,errors='replace').read().split('\n'); spans=[]
        for i,x in enumerate(ls):
            if re.match(r'\s+(?!return|else|if|new)[\w<>\[\], .?]+\b'+re.escape(m)+r'\(.*\{\s*$',x): spans.append((i,block(ls,i)))
        spans=spans[:2]
    for i,j in spans:
        if any(p<=i and j<=q for p,q in done.get(f,[])): continue
        done.setdefault(f,[]).append((i,j)); print(f"### {r[0]}% {f.split('/loops/')[1].split('/',2)[-1]}:{i+1} {m}")
        ind=len(ls[i])-len(ls[i].lstrip())
        for x in ls[i:j+1]: print(x[min(ind,len(x)-len(x.lstrip())):][:170])
