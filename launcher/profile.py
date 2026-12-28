#!/usr/bin/env python3
"""Makes resources/native/profile.iprof.gz, the optimization profile native images are compiled with, out of GraalVM's own .iprof files
(recorded with an image built with --pgo-instrument): profile.py <out.gz> <a.iprof> [...]
What is in one: names of classes and methods, and how often which was called from where, which way branches went, which class
came by. No instruction and no text of the game. The runs are added up; names nothing refers to and one-off counts are left out."""
import gzip, json, sys

out, files = sys.argv[1], sys.argv[2:]
KINDS = {'callCountProfiles': 0, 'conditionalProfiles': 3, 'virtualInvokeProfiles': 2, 'monitorProfiles': 2, 'samplingProfiles': 0}   # 0 = one number, n = groups of n, the last the count
types, methods, sums = {}, {}, {k: {} for k in KINDS}
version = None

for f in files:
    d = json.load(open(f))
    version = version or d['version']
    assert d['version'] == version
    tn = {t['id']: t['name'] for t in d['types']}
    mn = {0: None} | {m['id']: (m['name'], tuple(tn[i] for i in m['signature'])) for m in d['methods']}
    for kind, group in KINDS.items():
        for p in d.get(kind, []):
            ctx = tuple((mn[int(a)], int(b)) for a, b in (x.split(':') for x in p['ctx'].split('<')))
            to, r = sums[kind].setdefault(ctx, {}), p['records']
            if group == 0: r = [(('n',), r[0])]
            else: r = [((tn[r[i]],) if group == 2 else tuple(r[i:i + group - 1]), r[i + group - 1]) for i in range(0, len(r), group)]
            for k, n in r: to[k] = to.get(k, 0) + n

def tid(n): return types.setdefault(n, len(types))
def mid(m):
    if m is None: return 0
    if m not in methods: methods[m] = (len(methods) + 1, [tid(t) for t in m[1]])
    return methods[m][0]

doc = {'version': version}
for kind, group in KINDS.items():
    doc[kind] = []
    for ctx, r in sums[kind].items():
        if sum(r.values()) < (2 if kind == 'samplingProfiles' else 20): continue
        rec = [n for k, n in r.items()] if group == 0 else [v for k, n in r.items() for v in ([tid(k[0])] if group == 2 else list(k)) + [n]]
        doc[kind].append({'ctx': '<'.join(f'{mid(m)}:{b}' for m, b in ctx), 'records': rec})
doc['methods'] = [{'id': i, 'name': m[0], 'signature': s} for m, (i, s) in methods.items()]
doc['types'] = [{'id': i, 'name': n} for n, i in types.items()]
b = json.dumps({k: doc[k] for k in ['version', 'types', 'methods', *KINDS]}, separators=(',', ':')).encode()
open(out, 'wb').write(gzip.compress(b, 9, mtime=0))
print({k: len(v) for k, v in doc.items() if k != 'version'}, len(b) >> 10, 'KB,', len(gzip.compress(b, 9)) >> 10, 'KB packed')
