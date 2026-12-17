#!/usr/bin/env python3
"""Candidates for objects that outlive their chunk or world (2026-12-11, package longrun).

Lists every collection field (static, or an instance field of a class that has a static singleton) of a Java tree and how
its file fills and empties it: `add` sites, `remove` sites (remove / poll / pop / clear / fill null / = new / removeIf /
iterator), other files that touch it. A field with adds and no removes anywhere is printed first (GROWS), then the ones
emptied only by clear-like calls (RESET), then the rest with --all.

  scripts/leak-candidates.py decompiled/zombie [--all] [--types IsoChunk,IsoGridSquare,...]
  scripts/leak-candidates.py src/pzopt/pzopt

It is a text scan: read every hit before believing it.
"""
import os, re, sys
args = [a for a in sys.argv[1:] if not a.startswith('--')]
ALL = '--all' in sys.argv
root = args[0]
COLL = r'(?:[A-Za-z.]*(?:Map|Set|List|Deque|Queue|Stack|Vector|Pool|Cache)\b|ThreadLocal)'
DECL = re.compile(r'^ {3,4}(?! )((?:(?:public|private|protected|static|final|volatile|transient)\s+)*)([\w.]*' + COLL + r'(?:<.*?>)?(?:\[\])*)\s+(\w+)\s*(=|;)')
files = {}
for d, _, fs in os.walk(root, followlinks=True):
    for f in fs:
        if f.endswith('.java'):
            p = os.path.join(d, f)
            try:
                files[p] = open(p, errors='replace').read()
            except OSError:
                pass
out = []
for p, t in files.items():
    cls = os.path.basename(p)[:-5]
    single = re.search(r'static[\w\s]*\b' + re.escape(cls) + r'\s+\w*[iI]nstance\b', t) is not None
    for i, l in enumerate(t.split('\n'), 1):
        m = DECL.match(l)
        if not m:
            continue
        mods, typ, name = m.group(1), m.group(2), m.group(3)
        static = 'static' in mods
        if not static and not single:
            continue
        if re.search(r'<(String|Integer|Float|Double|Long)>|<String, ?(String|Integer|Boolean|Float)>', typ) and 'Map' not in typ:
            kind = 'str'
        else:
            kind = 'obj'
        n = re.escape(name)
        adds = re.findall(r'\b' + n + r'(?:\[[^]]*\])?\.(?:add\w*|put\w*|push\w*|offer\w*|computeIfAbsent|set|get\w*\([^;]*\)\.add|register)\(', t)
        rems = re.findall(r'\b' + n + r'(?:\[[^]]*\])?\.(remove\w*|poll\w*|pop\w*|clear\w*|retainAll|take|reset\w*|entrySet\(\)\.removeIf|keySet\(\)\.removeIf|values\(\)\.removeIf|iterator|listIterator|entrySet\(\)\.iterator|keySet\(\)\.iterator|values\(\)\.iterator|release\w*)\b', t)
        news = len(re.findall(r'\b' + n + r'\s*=\s*(?:new\b|null)', t)) - (1 if m.group(4) == '=' and re.search(r'=\s*new', l) else 0)
        ext = ''
        if 'private' not in mods:
            q = re.compile(r'\.' + n + r'\.(add\w*|put\w*|remove\w*|clear|poll\w*|pop\w*)\(')
            e = {}
            for p2, t2 in files.items():
                if p2 != p and cls in t2 and '.' + name + '.' in t2:
                    for x in q.findall(t2):
                        e[x] = e.get(x, 0) + 1
            ext = ' ext:' + ','.join(f'{k}{v}' for k, v in e.items()) if e else ''
        alladd = len(adds) + sum(int(x) for x in re.findall(r'(?:add\w*|put\w*)(\d+)', ext))
        allrem = len(rems) + max(news, 0) + sum(int(x) for x in re.findall(r'(?:remove\w*?|clear|poll\w*?|pop\w*?)(\d+)', ext))
        if alladd == 0:
            continue
        cat = 'GROWS' if allrem == 0 else 'RESET' if set(re.sub(r'\W.*', '', r) for r in rems) <= {'clear', 'reset'} else 'OK'
        out.append((cat, kind, f'{os.path.relpath(p, root)}:{i} {"static " if static else "inst "}{typ} {name} add={len(adds)} rem={",".join(sorted(set(rems)))} new={max(news,0)}{ext}'))
for cat in ('GROWS', 'RESET') + (('OK',) if ALL else ()):
    for kind in ('obj', 'str'):
        rows = sorted(r for c, k, r in out if c == cat and k == kind)
        print(f'== {cat} {kind} ({len(rows)})')
        for r in rows:
            print('  ' + r[:230])
