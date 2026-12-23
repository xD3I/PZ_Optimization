import os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import numpy as np
from PIL import Image
import styles, viewer, xfile, build_all, card_sheet as cs
G,S=styles.G,styles.S
key,out,size=sys.argv[1],sys.argv[2],int(sys.argv[3]); at=Image.open(os.path.expanduser("~/pzopt-wt/real-hair-tool/run/strands.png"))
st={s[0]:s for s in styles.styles()}[key]; gg="f" if st[2]=="f" else "m"
it=build_all.make(st, os.path.expanduser("~/pzopt-wt/real-hair-tool/groom/"))
b=xfile.read(S+("FemaleBody.x" if gg=="f" else "MaleBody.x")); sk=Image.open(G+"textures/Body/"+("FemaleBody01.png" if gg=="f" else "MaleBody01.png"))
lev=np.floor(it["uv"][:,1])[it["t"][:,0]]; v=viewer.Viewer(size,size,1)
row=[]
for sel in (lev>=0, lev==2, lev==1, lev==0):
    i2=dict(it); i2["t"]=it["t"][sel]
    row.append(cs.render(v,None,b,sk,i2,None,None,(0.72,0.6,0.38),*[float(x) for x in (sys.argv[4:6] or (-55,28))],at=at,half=0.11,ctr=(0,0.89,0.03)))
z=max(1,600//size); viewer.sheet([[r.resize((size*z,size*z),0) for r in row]],out,[key])
