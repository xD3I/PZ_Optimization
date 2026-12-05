import sys, re
pat = re.compile(r'harness: brawl t=(\d+) alive=(\d+) .*?target=(\d+) dist_mean=([\d.]+) dist_median=([\d.]+) within1.5=(\d+) within4=(\d+) within12=(\d+) hits=(\d+) .*?states=(\S*)')
for run in sys.argv[1:]:
    rows = []
    for line in open(run + '/console.txt', errors='replace'):
        m = pat.search(line)
        if m:
            g = m.groups()
            rows.append(dict(t=int(g[0]), target=int(g[2]), mean=float(g[3]), w4=int(g[6]), w12=int(g[7]), hits=int(g[8]), states=g[9]))
    if not rows:
        print(run, "no brawl lines"); continue
    def first(key, n):
        for r in rows:
            if r[key] >= n: return r['t']
        return None
    at = {r['t']: r for r in rows}
    md = " ".join("%d:%.1f" % (t, at[t]['mean']) for t in (10, 20, 30, 40, 50, 60, 70, 80) if t in at)
    hits = sum(r['hits'] for r in rows)
    def meanfirst(key, K):
        ts = [first(key, k) for k in range(1, K + 1)]
        return None if None in ts else sum(ts) / K
    area = sum(r['mean'] for r in rows if 20 <= r['t'] <= 90) / max(1, len([r for r in rows if 20 <= r['t'] <= 90]))
    extra = "  | mean of first-k arrival: w12 k<=15 %s, w4 k<=10 %s, mean dist 20-90 s %.2f" % (meanfirst('w12', 15), meanfirst('w4', 10), area)
    print("%s  T%d  w12>=5 %s  >=10 %s  >=20 %s | w4>=5 %s  >=10 %s | hits %d | mean dist %s" % (run.split('/')[-1][:40], rows[-1]['t'],
          first('w12', 5), first('w12', 10), first('w12', 20), first('w4', 5), first('w4', 10), hits, md) + extra)
