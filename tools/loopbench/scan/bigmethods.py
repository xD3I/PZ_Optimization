"""methods-*.csv (MethodSizes) -> methods-over-8000.csv, methods-loops-325-8000.csv, methods-selfrecursive.csv in the same folder"""
import csv,sys,os
d=sys.argv[1]; J=list(csv.DictReader(open(d+'/methods-jar.csv'))); P=list(csv.DictReader(open(d+'/methods-installed-pzopt.csv')))
for x in P: x['source']='installed-pzopt'
A=J+P; game=lambda x:x['class'].startswith(('zombie/','se/krka','astar','fmod','org/lwjglx','pzopt/'))
def w(n,rows):
    rows=sorted(rows,key=lambda x:-int(x['size']))
    with open(d+'/'+n,'w') as f:
        o=csv.DictWriter(f,A[0].keys()); o.writeheader(); o.writerows(rows)
    return rows
b=w('methods-over-8000.csv',[x for x in A if int(x['size'])>8000])
l=w('methods-loops-325-8000.csv',[x for x in A if game(x) and 325<int(x['size'])<=8000 and int(x['loops'])>0])
s=w('methods-selfrecursive.csv',[x for x in A if game(x) and int(x['selfcalls'])>0])
print(len(b),len(l),len(s))
for x in b:
    if x['source']=='installed-pzopt' : print(x['size'],x['loops'],x['class'],x['method'])
print('--- 5000..8000 with loops'); 
for x in l:
    if int(x['size'])>4000: print(x['source'][:9],x['size'],x['loops'],x['nest'],x['class']+'.'+x['method'])
for lo,hi in((1,35),(36,325),(326,1000),(1001,8000)): print(lo,hi,sum(lo<=int(x['size'])<=hi and int(x['loops'])>0 for x in J if game(x)))
