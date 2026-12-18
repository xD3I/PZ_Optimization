"""Joins LoopTime (CPU samples per loop) with the loop census (iterations per loop) over each scene's route window.
Usage: rank.py <shared dir> <scene>... ; writes <shared>/rank.tsv and prints coverage and the top loops."""
import sys,collections
S=sys.argv[1]; scenes=sys.argv[2:]
trips={}; calls={}; meta={}; run=set(); allk=set(); rows=collections.defaultdict(dict); self_tot=collections.Counter(); mt=collections.Counter()
for s in scenes:
    a,b=map(int,open(f'{S}/runs/window-{s}.txt').read().split()); ids={}; m={}
    for l in open(f'{S}/census/{s}/ids.tsv'):
        p=l.rstrip('\n').split('\t')
        if p[1]=='L': ids[int(p[0])]=(p[2],p[3],int(p[4])); meta[ids[int(p[0])]]=p
        elif p[1]=='M': m[int(p[0])]=(p[2],p[3])
    allk|=set(ids.values()); c=collections.Counter(); ever=set()
    for l in open(f'{S}/census/{s}/counts.tsv'):
        p=l.rstrip('\n').split('\t'); t=int(p[0]); w=a<t<=b+1000
        for x in p[1:]:
            i,v=x.split(':'); i=int(i); ever.add(i)
            if w: c[i]+=int(v)
    run|={ids[i] for i in ever if i in ids}
    for i,v in c.items():
        if i in ids: rows[ids[i]].setdefault(s,{})['trips']=v
        elif i in m: calls[(s,)+m[i]]=v
    for l in open(f'{S}/runs/time-{s}.tsv'):
        if l[0]=='#': continue
        p=l.rstrip('\n').split('\t'); k=(p[4],p[5],int(p[6])); meta.setdefault(k,['','L',p[4],p[5],p[6],p[8],p[9],p[7]])
        d=rows[k].setdefault(s,{}); d.update(mi=float(p[0]),ms=float(p[1]),oi=int(p[2]),os=int(p[3]))
n=len(scenes); sc={k:sum(v.get(s,{}).get('ms',0) for s in scenes)/n for k,v in rows.items()}
print(f'loops loaded {len(allk)}, ran at least once (boot to exit) {len(run)}, ran inside a route {sum(any("trips" in x for x in v.values()) for v in rows.values())}')
hot=[k for k,v in rows.items() if any(x.get('trips',0)>1e5 for x in v.values())]; print('over 100,000 iterations in some route:',len(hot))
o=sorted(sc,key=lambda k:-sc[k]); tot=sum(sc.values()); acc=0; marks={}
for i,k in enumerate(o,1):
    acc+=sc[k]
    for q in (50,80,90,95,99):
        if acc>=tot*q/100 and q not in marks: marks[q]=i
print(f'self time inside loops = {tot:.1f} % of game-thread samples (mean of scenes); loops needed for a share of it: {marks}')
print('self time in loops by scene:',{s:round(sum(v.get(s,{}).get("ms",0) for v in rows.values()),1) for s in scenes})
with open(S+'/rank.tsv','w') as f:
    f.write('mean_main_self%\tclass\tmethod\tord\tline\t'+'\t'.join(f'{s}_self%\t{s}_incl%\t{s}_other_self\t{s}_trips' for s in scenes)+'\n')
    for k in o: f.write(f'{sc[k]:.3f}\t{k[0]}\t{k[1]}\t{k[2]}\t{meta[k][7]}\t'+'\t'.join(f"{v.get('ms',0)}\t{v.get('mi',0)}\t{v.get('os',0)}\t{v.get('trips',0)}" for v in (rows[k].get(s,{}) for s in scenes))+'\n')
ours=sum(sc[k] for k in o if k[0].startswith('pzopt')); print(f'of which in our own pzopt classes: {ours:.1f}')
print('\nself% mean | per scene | Mtrips per scene | loop')
for k in o[:45]:
    v=rows[k]; print(f"{sc[k]:5.2f} | "+' '.join(f"{v.get(s,{}).get('ms',0):4.1f}" for s in scenes)+' | '+' '.join(f"{v.get(s,{}).get('trips',0)/1e6:6.1f}" for s in scenes)+f" | {k[0].replace('zombie/','').replace('core/skinnedmodel/','csm/')}.{k[1].split('(')[0]}:{meta[k][7]}")
