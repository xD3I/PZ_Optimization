#!/usr/bin/env python3
"""What grew over a run with --prop devLeakCensus=N (pzopt-leak.out): first / middle / last reading of each counter, the ones
that grew in both halves of the run first. Usage: leaktrend.py <run dir or pzopt-leak.out> [--all]"""
import sys, os

def read(path):
    if os.path.isdir(path):
        path = os.path.join(path, "pzopt-leak.out")
    rows, missing = [], set()
    for line in open(path, errors="replace"):
        row = {}
        for s in line.split():
            if s.startswith("unresolved:"):
                missing.add(s[11:])
            elif "=" in s:
                k, v = s.split("=", 1)
                try:
                    row[k] = float(v)
                except ValueError:
                    pass
        if row:
            rows.append(row)
    return rows, missing

def main():
    args = [a for a in sys.argv[1:] if not a.startswith("--")]
    rows, missing = read(args[0])
    if len(rows) < 3:
        sys.exit("fewer than three readings")
    keys = [k for k in rows[-1] if k not in ("t", "epoch_ms")]
    q = max(1, len(rows) // 8)
    def mean(rs, k):
        vs = [r[k] for r in rs if k in r]
        return sum(vs) / len(vs) if vs else 0.0
    mid = len(rows) // 2
    out = []
    for k in keys:
        a, b, c = mean(rows[:q], k), mean(rows[max(0, mid - q // 2):mid + (q + 1) // 2 + 1], k), mean(rows[-q:], k)
        out.append((b > a * 1.01 and c > b * 1.01, c - a, k, a, b, c))
    out.sort(key=lambda r: (not r[0], -abs(r[1]) / (abs(r[3]) + 1)))
    print("%d readings over %.0f s (* = grew in both halves)" % (len(rows), rows[-1]["t"] - rows[0]["t"]))
    for grew, d, k, a, b, c in out:
        if grew or "--all" in sys.argv or k.endswith("_mb"):
            print("%s %-82s %10.0f %10.0f %10.0f  %+.0f" % ("*" if grew else " ", k, a, b, c, d))
    if missing:
        print("not found in this build: " + ", ".join(sorted(missing)))

main()
