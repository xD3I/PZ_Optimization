#!/usr/bin/env python3
"""Per-call timers of the mc-entity pass (pzopt.EntTiming's e_* columns of pzopt-gtab.out) split by alternation phase.

  harness/entab.py <run> [--group 1|2] [--skip S]

pzopt-gtab.out's phase column is on1 + 2 * on2 (group 1 = devGtAlternate, group 2 = devGtAlternate2). For the chosen group
this sums, over the route window, every e_* column per phase and prints the per-call figures the pass measures:
  eval   e_eval_ns / e_eval_n   (ns per worker-side transition evaluation), skip share, operand reads asked / done per eval
  bone   e_x1 / e_x2            (ns per skin palette store, AnimationPlayer.pzoptStorePalette)
  los    e_los_ns / e_los_n     (ns per lineClear) when hooked
plus the paired difference of the per-segment means (each run of same-phase frames against the mean of its neighbours),
so a drift along the route cancels. The columns are summed over all threads (workers included).
"""
import argparse
import os
import statistics
import math


def route_window(run):
    kv = {}
    for line in open(os.path.join(run, "pzopt-bench.out")):
        if "=" in line:
            k, v = line.rstrip("\n").split("=", 1)
            kv[k] = v
    return int(kv["route_start_epoch_ms"]), int(kv["route_end_epoch_ms"])


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("run")
    ap.add_argument("--group", type=int, default=1, choices=(1, 2))
    ap.add_argument("--skip", type=float, default=0.0)
    a = ap.parse_args()
    lo, hi = route_window(a.run)
    lo += int(a.skip * 1000)
    names = None
    rows = []
    for line in open(os.path.join(a.run, "pzopt-gtab.out")):
        if line.startswith("#"):
            hdr = line.split("ns per section: ", 1)[1].split("  (")[0].split()
            names = ["epoch", "phase", "gt_cpu", "proc_cpu", "wall", "zu"] + hdr
            continue
        f = line.split()
        if names is None or len(f) < len(names):
            continue
        e = int(f[0])
        if e < lo or e > hi:
            continue
        rows.append(f)
    idx = {n: i for i, n in enumerate(names)}
    bit = 1 if a.group == 1 else 2

    def col(r, n):
        return int(r[idx[n]])

    # segments of consecutive same-phase frames
    segs = []
    for r in rows:
        ph = 1 if (int(r[1]) & bit) else 0
        if not segs or segs[-1][0] != ph:
            segs.append([ph, []])
        segs[-1][1].append(r)

    def ratio(rs, num, den):
        d = sum(col(r, den) for r in rs)
        return sum(col(r, num) for r in rs) / d if d else float("nan")

    metrics = [
        ("eval ns / evaluation", "e_eval_ns", "e_eval_n"),
        ("skipped / evaluation", "e_eval_skip", "e_eval_n"),
        ("operands asked / evaluation", "e_eval_cond", "e_eval_n"),
        ("operands read / evaluation", "e_x0", "e_eval_n"),
        ("kept operands / kept set", "e_x4", "e_x3"),
        ("palette store ns / call", "e_x1", "e_x2"),
        ("lineClear ns / call", "e_los_ns", "e_los_n"),
        ("evaluations / frame", "e_eval_n", None),
        ("palette stores / frame", "e_x2", None),
        ("eval worker ms / frame", "e_eval_ns", None),
        ("palette ms / frame", "e_x1", None),
        ("game thread cpu ms / frame", "gt_cpu", None),
        ("wall ms / frame", "wall", None),
    ]
    print(f"== {os.path.basename(a.run.rstrip('/'))}: group {a.group}, {len(rows)} frames, {len(segs)} segments")
    print(f"   {'':34s} {'on':>12s} {'off':>12s} {'on-off':>12s} {'paired (95% CI)':>24s}")
    for name, num, den in metrics:
        if num not in idx or (den and den not in idx):
            continue
        vals = {}
        for ph in (1, 0):
            rs = [r for s in segs if s[0] == ph for r in s[1]]
            if den:
                vals[ph] = ratio(rs, num, den)
            else:
                scale = 1e6 if num.endswith("ns") or num in ("gt_cpu", "wall", "e_x1") else 1.0
                vals[ph] = sum(col(r, num) for r in rs) / max(1, len(rs)) / scale
        # paired: each inner segment vs the mean of its two neighbours
        seg_val = []
        for ph, rs in segs:
            if den:
                v = ratio(rs, num, den)
            else:
                scale = 1e6 if num.endswith("ns") or num in ("gt_cpu", "wall", "e_x1") else 1.0
                v = sum(col(r, num) for r in rs) / max(1, len(rs)) / scale
            seg_val.append((ph, v))
        d = []
        for i in range(1, len(seg_val) - 1):
            ph, v = seg_val[i]
            nb = (seg_val[i - 1][1] + seg_val[i + 1][1]) / 2
            if any(map(math.isnan, (v, nb))):
                continue
            d.append(v - nb if ph == 1 else nb - v)
        ci = ""
        if len(d) >= 3:
            ci = f"{statistics.mean(d):+.4g} +- {1.96 * statistics.stdev(d) / math.sqrt(len(d)):.3g}"
        print(f"   {name:34s} {vals[1]:12.4g} {vals[0]:12.4g} {vals[1] - vals[0]:+12.4g} {ci:>24s}")


if __name__ == "__main__":
    main()
