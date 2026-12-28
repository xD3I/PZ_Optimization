import numpy as np, sys
w,h=5120,2160
for R in sys.argv[1:]:
    d=np.memmap(R+"/capture/frames.rgba",dtype=np.uint8,mode="r"); f=d[:d.size//(w*h*4)*w*h*4].reshape(-1,h,w,4)
    rows=[l.split()[2] for l in open(R+"/capture/index.txt").read().split("\n")[1:] if l.strip()]
    n=min(len(rows),len(f)); F=[k for k in range(1,n) if 'fast' in rows[k]]; S=[k for k in range(1,n) if 'stock' in rows[k]]
    med=lambda K: np.median(np.stack([f[k,:,:,:3] for k in K]),0)
    # the debug log window scrolls: every 40 px tile that differs by > 60 anywhere inside one side is text that changed
    lo=np.min(np.stack([f[k,:,:,:3].max(2) for k in F+S]),0).astype(int); hi=np.max(np.stack([f[k,:,:,:3].max(2) for k in F+S]),0).astype(int)
    m=np.ones((h,w),bool); m[:480,:2000]=False
    print(R.split('/')[-1],"without the log window (x<2000, y<480)")
    for nm,a,b in(("new-old",F[:6],S[:6]),("old-old",S[0::2][:5],S[1::2][:5])):
        x=med(a)-med(b); e=np.abs(x).max(2)[m]; print("  ",nm,"<=1 %.2f%% <=2 %.3f%% >5 %d px max %d signed %.3f"%((e<=1).mean()*100,(e<=2).mean()*100,(e>5).sum(),e.max(),x[m].mean()))
