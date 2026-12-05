import sys, collections
run = sys.argv[1]
byz = collections.defaultdict(list)
for line in open(run + '/pzopt-ladder-trace.out'):
    if line.startswith('#'): continue
    p = line.split()
    if len(p) < 15: continue
    byz[int(p[2])].append((int(p[0]), int(p[1]), int(p[4]), int(p[6])))
SN = ["idle", "walk", "path", "lunge", "attack", "turn", "thump", "other"]
T = collections.defaultdict(float)  # (tier, state) -> seconds
N = collections.defaultdict(int)    # (tier, from, to) -> count
for z, ls in byz.items():
    for a, b in zip(ls, ls[1:]):
        if b[2] != a[2]: continue  # steady tier only
        dt = (b[0] - a[0]) / 1000.0
        if dt <= 0 or dt > 1: continue
        T[(a[2], a[3])] += dt
        if b[3] != a[3]: N[(a[2], a[3], b[3])] += 1
for m in sorted(set(k[0] for k in T)):
    tot = sum(v for k, v in T.items() if k[0] == m)
    if tot < 5: continue
    print("tier 1/%d: %.0f zombie-s" % (m, tot), ", ".join("%s %.0f%%" % (SN[s], 100 * T[(m, s)] / tot) for s in range(8) if T[(m, s)] > 0))
    for s in range(8):
        if T[(m, s)] < 2: continue
        outs = {k[2]: v for k, v in N.items() if k[0] == m and k[1] == s}
        if outs: print("   leaving %-5s (%.0f s): %s" % (SN[s], T[(m, s)], ", ".join("->%s %.3f/s" % (SN[t], c / T[(m, s)]) for t, c in sorted(outs.items()))))
