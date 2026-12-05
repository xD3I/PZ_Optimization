#!/usr/bin/env python3
"""Per-round breakdown of a showcase=horde run with --prop devShotLog=true (pzopt.ShotLog, gtw-simcap 2026-12-04).

    harness/shotlog.py <run-dir>... [--group NAME <run-dir>...]...

Each round falls in one category:
  lethal      - a zombie died within 300 ms of it
  overkill    - its target was already dying / dead at trigger-down, or a round hit the target in the 300 ms before
  nonlethal   - it took health from its target without killing (split by the aimed part: head / body / none)
  other       - it took health only from another zombie
  miss        - no zombie lost health within 300 ms (split by the target's distance band)
Per run: rounds, kills, rounds a kill, the categories, aim error median by category, zombies within 2 / 5 tiles at the
press, time from a lethal round to the next press. --group pools runs under a name and prints the pooled line too.
"""
import statistics as st
import sys
from pathlib import Path

BANDS = ((0, 2, "<2"), (2, 5, "2-5"), (5, 10, "5-10"), (10, 999, ">10"))


def load(d):
    p = Path(d) / "pzopt-shotlog.out"
    rows = []
    hdr = None
    for line in p.read_text().splitlines():
        if line.startswith("#"):
            continue
        f = line.split("\t")
        if hdr is None:
            hdr = f
            continue
        rows.append(dict(zip(hdr, f)))
    return rows


def band(dist):
    try:
        x = float(dist)
    except ValueError:
        return "?"
    for lo, hi, name in BANDS:
        if lo <= x < hi:
            return name
    return "?"


def cat(r):
    if r["killed"] == "true":
        return "lethal"
    if r.get("dying") == "true" or r.get("dead") == "true" or r.get("hit300") == "true":
        return "overkill"
    if r["hit_tgt"] == "true":
        return "nonlethal_" + r.get("aim_part", "?")
    if r["hit"] != "-1":
        return "other"
    return "miss_" + band(r.get("dist", ""))


def med(xs):
    return f"{st.median(xs):.1f}" if xs else "-"


def summarize(name, rows):
    n = len(rows)
    kills = sum(r["killed"] == "true" for r in rows)
    cats = {}
    for r in rows:
        cats.setdefault(cat(r), []).append(r)
    head_hits = sum(1 for r in rows if r.get("aim_part") == "head" and r["hit_tgt"] == "true")
    near2 = [int(r["near2"]) for r in rows if r.get("near2", "-") not in ("-", "")]
    near5 = [int(r["near5"]) for r in rows if r.get("near5", "-") not in ("-", "")]
    nxt = [float(r["next_ms"]) for r in rows if r["killed"] == "true" and float(r["next_ms"]) >= 0]
    order = ["lethal", "overkill", "nonlethal_head", "nonlethal_body", "nonlethal_none", "other"] + ["miss_" + b[2] for b in BANDS] + ["miss_?"]
    parts = " ".join(f"{k}={len(cats[k])}" for k in order if k in cats)
    print(f"{name}: rounds {n} kills {kills} rounds/kill {n / kills if kills else float('nan'):.2f} head-hits/kill {head_hits / kills if kills else float('nan'):.2f}")
    print(f"   {parts}")
    errs = " ".join(f"{k} {med([float(r['aim_err']) for r in v if float(r['aim_err']) >= 0])}" for k, v in sorted(cats.items()))
    print(f"   aim error median px: {errs}")
    print(f"   at the press: near2 mean {st.mean(near2) if near2 else 0:.1f} near5 mean {st.mean(near5) if near5 else 0:.1f}; lethal -> next press median {med(nxt)} ms p90 {(sorted(nxt)[int(0.9 * (len(nxt) - 1))] if nxt else 0):.0f}")
    return cats


def main(argv):
    groups = []
    cur = ("", [])
    for a in argv:
        if a == "--group":
            groups.append(cur)
            cur = (None, [])
        elif cur[0] is None:
            cur = (a, [])
        else:
            cur[1].append(a)
    groups.append(cur)
    for gname, runs in groups:
        pooled = []
        for d in runs:
            rows = load(d)
            pooled += rows
            summarize(Path(d).name, rows)
        if gname and len(runs) > 1:
            summarize(f"== {gname} pooled ({len(runs)} runs)", pooled)


if __name__ == "__main__":
    main(sys.argv[1:])
