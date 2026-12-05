import sys, collections, statistics as st
run = sys.argv[1]
L = []
for line in open(run + '/pzopt-ladder-trace.out'):
    if line.startswith('#'): continue
    p = line.split()
    if len(p) < 15: continue
    L.append(dict(frame=int(p[1]), id=int(p[2]), gap=int(p[3]), m=int(p[4]), mp=int(p[5]), state=int(p[6]), moved=float(p[7]), dprev=float(p[8]),
                  ask=float(p[9]), cut=float(p[10]), sep=float(p[11]), dnow=float(p[12])))
print("trace lines", len(L), "zombies", len(set(l['id'] for l in L)))
# H1: the deferred movement an update produces scales with the PREVIOUS update's credit (m_prev), not the next one's
g = collections.defaultdict(list)
for l in L:
    if l['state'] in (1, 2) and l['mp'] > 0 and l['dnow'] > 0.001:
        g[(l['mp'], l['m'])].append(l)
print("== deferred movement read before an update (= produced by the previous update's animator step), walking states")
print("   m_prev -> m   n    deferred/m_prev  deferred/m")
for k in sorted(g):
    v = g[k]
    if len(v) < 5: continue
    print("   %2d -> %2d  %6d   %.4f          %.4f" % (k[0], k[1], len(v), st.mean(x['dnow'] / k[0] for x in v), st.mean(x['dnow'] / k[1] for x in v)))
# H2: the distance an update moves = the deferred movement it consumed (path walkers), minus node cuts, plus separation
by = collections.defaultdict(lambda: [0.0, 0.0, 0.0, 0.0, 0])
for l in L:
    if l['state'] == 2 and l['ask'] > 0:
        b = by[l['mp']]
        b[0] += l['moved']; b[1] += l['dprev']; b[2] += l['cut']; b[3] += l['sep']; b[4] += 1
print("== pathfind updates: moved / deferred consumed, by credit of that update")
for k in sorted(by):
    b = by[k]
    print("   m=%2d n=%6d moved %.2f deferred %.2f ratio %.3f  node cut %.2f  separation %.2f" % (k, b[4], b[0], b[1], b[0] / max(1e-9, b[1]), b[2], b[3]))
# movement of update k (read on the zombie's next line) per frame credited to update k, by (credit of k-1 -> credit of k)
byz = collections.defaultdict(list)
for l in L: byz[l['id']].append(l)
s = collections.defaultdict(lambda: [0.0, 0])
for z, ls in byz.items():
    for a, b in zip(ls, ls[1:]):
        if a['state'] in (1, 2) and b['gap'] == a['m'] and b['mp'] == a['m']:
            c = s[(a['mp'], a['m'])]; c[0] += b['moved']; c[1] += a['m']
print("== walking updates: distance moved per credited frame, by (credit of the update before -> credit of this update)")
for k in sorted(s):
    if s[k][1] >= 50: print("   %2d -> %2d  frames %7d  %.5f tiles/frame" % (k[0], k[1], s[k][1], s[k][0] / s[k][1]))
