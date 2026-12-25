import struct,sys
f=open(sys.argv[1],'rb').read(); p=0; S=[]; REC=[]
while p<len(f):
    k=f[p]; t,=struct.unpack_from('>q',f,p+1); n=f[p+9]; v=struct.unpack_from('>%di'%n,f,p+10); p+=10+4*n; l,=struct.unpack_from('>i',f,p); p+=4+l
    if k==8: REC.append(v[2]/1e3); S.append((t/1e6-v[2]/1e3, v[1]/1e6, v[0]))  # arrival ms, library ms, found
S.sort(); base=S[0][0]; S=[(a-base,c,r) for a,c,r in S]
def sim(per, budget=None, free=None):
    t=0; i=0; q=[]; waits=[]; busy=0
    while i<len(S) or q:
        while i<len(S) and S[i][0]<=t: q.append(S[i]); i+=1
        if not q: t=S[i][0]; continue
        used=0; k=0
        while q and k<per and (budget is None or used<budget):
            a,c,r=q.pop(0)
            if free and free(c,r): waits.append(t+used-a); continue
            used+=c; k+=1; waits.append(t+used-a)
        busy+=used; t+=max(50,used)
    waits.sort(); n=len(waits)
    return 'wait mean %6.0f  p50 %6.0f  p99 %6.0f ms; thread busy %.0f %%'%(sum(waits)/n,waits[n//2],waits[int(n*.99)],100*busy/t)
fail=[c for a,c,r in S if r!=1]
rec=sorted(REC); print('recorded in the game: wait mean %.0f p50 %.0f p99 %.0f ms'%(sum(rec)/len(rec),rec[len(rec)//2],rec[int(len(rec)*.99)]))
print(len(S),'searches,',len(fail),'failed, library',round(sum(c for a,c,r in S)),'ms, failed',round(sum(fail)),'ms, over',round(S[-1][0]/1000),'s')
print('as the game does it (2 a loop)            ',sim(2))
print('+ slow failures >20 ms answered for nothing',sim(2,free=lambda c,r:r!=1 and c>20))
print('+ EVERY failure answered for nothing       ',sim(2,free=lambda c,r:r!=1))
for b in (10,25): print('no count limit, %d ms of search a loop     '%b,sim(10**9,b))
