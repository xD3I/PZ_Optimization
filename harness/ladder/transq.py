import sys, collections
run, e1, p1, e2, p2 = sys.argv[1], int(sys.argv[2]), int(sys.argv[3]), int(sys.argv[4]), int(sys.argv[5])
names = sys.argv[6].split(',')
ABBA = True
def off(t, per):
    k = (t - e1) // per
    return (((k + 1) >> 1) & 1) == 1 if ABBA else (k & 1) == 1
def q(t): return (0 if off(t, p1) else 1) + (0 if off(t, p2) else 2)
byz = collections.defaultdict(list)
for line in open(run + '/pzopt-ladder-trace.out'):
    if line.startswith('#'): continue
    p = line.split()
    if len(p) < 15: continue
    byz[int(p[2])].append((int(p[0]), int(p[4]), int(p[6]), float(p[7])))
SN = ["idle", "walk", "path", "lunge", "attack", "turn", "thump", "other"]
T = collections.defaultdict(float); N = collections.defaultdict(int); D = collections.defaultdict(float)
for z, ls in byz.items():
    for a, b in zip(ls, ls[1:]):
        if b[1] != a[1]: continue
        dt = (b[0] - a[0]) / 1000.0
        if dt <= 0 or dt > 1: continue
        k = (q(a[0]), a[1])
        T[k + (a[2],)] += dt; D[k] += b[3]
        if b[2] != a[2]: N[k + (a[2], b[2])] += 1
for qq in range(4):
    for m in (1, 16):
        tot = sum(v for k, v in T.items() if k[0] == qq and k[1] == m)
        if tot < 20: continue
        idle = T[(qq, m, 0)]
        out = sum(v for k, v in N.items() if k[0] == qq and k[1] == m and k[2] == 0)
        wk = T[(qq, m, 1)] + T[(qq, m, 2)]
        back = sum(v for k, v in N.items() if k[0] == qq and k[1] == m and k[2] in (1, 2) and k[3] == 0)
        print("%-28s 1/%-2d %5.0f zs  idle %2.0f%%  leave idle %.3f/s  walk->idle %.3f/s  speed %.3f" % (names[qq], m, tot, 100 * idle / tot, out / max(idle, 1e-9), back / max(wk, 1e-9), D[(qq, m)] / tot))
