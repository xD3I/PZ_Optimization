#!/usr/bin/env python3
"""The simulation-rate cap's per-frame log (pzopt-simcap.out of a --prop simRateHz=N / devSimRateCycle / devSimCapLog run,
gtw-simcap 2026-12-04): per group of frames (A/B half x capped x rate) the frame rate, the step rate, game-thread CPU per
frame and per second, logic() on step frames and on frames without a step (the cost of one update = their difference),
render, the step's length and multiplier, and the frame-time distribution of step frames against non-step frames; with a
devGtAlternateKeys=simRateHz alternation the paired on - off differences (each on period against the mean of the off
periods on either side).

    simcap.py [--skip S] [--all] <run dir> [<run dir>...]

--all: every frame after the skip, else the route window of pzopt-bench.out. --guard: ms dropped after a phase / rate switch (20; the log is game-thread time, no render-thread lag).
"""
import argparse
import math
import os


def route_window(run):
    p = os.path.join(run, "pzopt-bench.out")
    if not os.path.exists(p):
        return None
    kv = dict(l.rstrip("\n").split("=", 1) for l in open(p) if "=" in l)
    if "route_start_epoch_ms" in kv and "route_end_epoch_ms" in kv:
        return int(kv["route_start_epoch_ms"]), int(kv["route_end_epoch_ms"])
    return None


def pct(v, q):
    if not v:
        return float("nan")
    v = sorted(v)
    return v[min(len(v) - 1, int(len(v) * q))]


def mean(v):
    return sum(v) / len(v) if v else float("nan")


def load(run):
    rows = []
    for line in open(os.path.join(run, "pzopt-simcap.out")):
        if line.startswith("#"):
            continue
        f = line.split()
        if len(f) < 13:
            continue
        rows.append(dict(ms=int(f[0]), ab=int(f[1]), capped=int(f[2]), step=int(f[3]), hz=int(f[4]), wall=int(f[5]),
                         fs=int(f[6]), logic=int(f[7]), render=int(f[8]), cpu=int(f[9]), sdt=int(f[10]), mult=float(f[11]),
                         lock=int(f[12]), interp=int(f[13]) if len(f) > 13 else 0, shown=int(f[14]) if len(f) > 14 else 0))
    # own wall time of a frame = the next frame's frame_wall (start to start)
    for i in range(len(rows) - 1):
        rows[i]["own"] = rows[i + 1]["wall"]
    if rows:
        rows[-1]["own"] = 0
    return rows


def summarize(name, g):
    if not g:
        return
    t = sum(r["own"] for r in g) / 1e9
    st = [r for r in g if r["step"]]
    ns = [r for r in g if not r["step"]]
    ms = lambda v: v / 1e6
    print(f"  {name}: {len(g)} frames, {len(st)} steps over {t:.1f} s: {len(g)/t:.1f} fps, {len(st)/t:.1f} steps/s")
    print(f"    game-thread CPU {ms(mean([r['cpu'] for r in g])):.3f} ms/frame, {sum(r['cpu'] for r in g)/1e9/t*100:.1f} % of a core;"
          f" frameStep {ms(mean([r['fs'] for r in g])):.3f} ms/frame; wall {ms(mean([r['own'] for r in g])):.3f} ms/frame")
    ls, ln = mean([r['logic'] for r in st]), mean([r['logic'] for r in ns])
    print(f"    logic: step frames {ms(ls):.3f} ms, no-step frames {ms(ln) if ns else float('nan'):.3f} ms"
          f" -> one update {ms(ls - (ln if ns else 0)):.3f} ms; logic per frame {ms(mean([r['logic'] for r in g])):.3f} ms;"
          f" render {ms(mean([r['render'] for r in g])):.3f} ms/frame; simInterp {ms(mean([r['interp'] for r in g])) * 1000:.1f} us/frame"
          f" (blended {100 * mean([r['shown'] for r in g]):.0f} % of frames)")
    if st:
        sd = [r['sdt'] for r in st if r['sdt'] > 0]
        print(f"    step length {ms(mean(sd)):.2f} ms (p1 {ms(pct(sd, .01)):.2f}, p99 {ms(pct(sd, .99)):.2f}); multiplier {mean([r['mult'] for r in st]):.3f};"
              f" lockFps {st[0]['lock']}")
    for lab, v in (("step frames", st), ("no-step frames", ns)):
        if v:
            cpu = [r['cpu'] for r in v]
            own = [r['own'] for r in v if r['own'] > 0]
            print(f"    {lab:15s} CPU mean {ms(mean(cpu)):.3f} p50 {ms(pct(cpu, .5)):.3f} p99 {ms(pct(cpu, .99)):.3f} ms |"
                  f" wall mean {ms(mean(own)):.3f} p50 {ms(pct(own, .5)):.3f} p99 {ms(pct(own, .99)):.3f} p99.9 {ms(pct(own, .999)):.3f} ms")
    own = [r['own'] for r in g if r['own'] > 0]
    print(f"    all frames wall p50 {ms(pct(own, .5)):.3f} p99 {ms(pct(own, .99)):.3f} p99.9 {ms(pct(own, .999)):.3f} ms, max {ms(max(own)):.2f}")


def paired(rows):
    # periods of constant ab
    periods = []
    cur = None
    for r in rows:
        if cur is None or r["ab"] != cur["ab"]:
            cur = {"ab": r["ab"], "rows": []}
            periods.append(cur)
        cur["rows"].append(r)
    def stat(p):
        g = [r for r in p["rows"]]
        t = sum(r["own"] for r in g)
        return (sum(r["cpu"] for r in g) / len(g) / 1e6, t / len(g) / 1e6, len(g) / (t / 1e9) if t else 0)
    d_cpu, d_wall, d_fps = [], [], []
    for i, p in enumerate(periods):
        if p["ab"] != 1 or len(p["rows"]) < 5:
            continue
        nb = [periods[j] for j in (i - 1, i + 1) if 0 <= j < len(periods) and periods[j]["ab"] == 0 and len(periods[j]["rows"]) >= 5]
        if not nb:
            continue
        on = stat(p)
        offs = [stat(q) for q in nb]
        d_cpu.append(on[0] - mean([o[0] for o in offs]))
        d_wall.append(on[1] - mean([o[1] for o in offs]))
        d_fps.append(on[2] - mean([o[2] for o in offs]))
    if not d_cpu:
        return
    se = lambda v: (math.sqrt(sum((x - mean(v)) ** 2 for x in v) / (len(v) - 1)) / math.sqrt(len(v))) if len(v) > 1 else float("nan")
    print(f"  paired on - off over {len(d_cpu)} on periods: game-thread CPU {mean(d_cpu):+.3f} +- {se(d_cpu):.3f} ms/frame,"
          f" wall {mean(d_wall):+.3f} +- {se(d_wall):.3f} ms/frame, fps {mean(d_fps):+.1f} +- {se(d_fps):.1f}")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("runs", nargs="+")
    ap.add_argument("--skip", type=float, default=3.0)
    ap.add_argument("--all", action="store_true")
    ap.add_argument("--guard", type=int, default=20, help="ms dropped after a change of A/B half or rate")
    a = ap.parse_args()
    for run in a.runs:
        print(run)
        rows = load(run)
        if not rows:
            print("  no rows")
            continue
        t0 = rows[0]["ms"] + int(a.skip * 1000)
        w = None if a.all else route_window(run)
        rows = [r for r in rows if r["ms"] >= t0 and (w is None or w[0] <= r["ms"] <= w[1])]
        # drop frames within 150 ms after a change of A/B half or rate
        keep, last_key, last_ms = [], None, 0
        for r in rows:
            k = (r["ab"], r["hz"])
            if k != last_key:
                last_key, last_ms = k, r["ms"]
            if r["ms"] - last_ms >= a.guard:
                keep.append(r)
        rows = keep
        print(f"  window: {'all after skip' if w is None else 'route'}, {len(rows)} frames")
        groups = {}
        for r in rows:
            groups.setdefault((r["ab"], r["capped"], r["hz"]), []).append(r)
        for k in sorted(groups):
            summarize(f"ab={'on' if k[0] else 'off'} capped={k[1]} rate={k[2]} Hz", groups[k])
        if len({r['ab'] for r in rows}) > 1:
            paired(rows)
        placebo(run, w, t0)


def placebo(run, w, t0):
    """Group 2 of the alternation (devGtAlternateKeys2, e.g. the A/A placebo bakePrepParallel) from pzopt-gtab.out: the
    game-thread CPU per frame, on2 - off2, within each group-1 half (so the cap's own effect cancels), per group-2 period
    against its neighbours."""
    p = os.path.join(run, "pzopt-gtab.out")
    if not os.path.exists(p):
        return
    rows = []
    for line in open(p):
        if line.startswith("#"):
            continue
        f = line.split()
        if len(f) < 5:
            continue
        e = int(f[0])
        if e < t0 or (w and not (w[0] <= e <= w[1])):
            continue
        ph = int(f[1])
        rows.append((e, ph & 1, ph >> 1 & 1, int(f[2])))
    if not rows or len({r[2] for r in rows}) < 2:
        return
    # runs of constant group-2 phase
    periods, cur = [], None
    for r in rows:
        if cur is None or r[2] != cur[0]:
            cur = [r[2], {0: [], 1: []}]
            periods.append(cur)
        cur[1][r[1]].append(r[3])
    d = []
    for i, (on2, by1) in enumerate(periods):
        if on2 != 1:
            continue
        nb = [periods[j] for j in (i - 1, i + 1) if 0 <= j < len(periods)]
        for g1 in (0, 1):
            if len(by1[g1]) < 5:
                continue
            offs = [mean(q[1][g1]) for q in nb if len(q[1][g1]) >= 5]
            if offs:
                d.append((mean(by1[g1]) - mean(offs)) / 1e6)
    if len(d) > 1:
        m = mean(d)
        se = math.sqrt(sum((x - m) ** 2 for x in d) / (len(d) - 1)) / math.sqrt(len(d))
        print(f"  group 2 (placebo) paired on2 - off2 within each group-1 half, {len(d)} pairs: game-thread CPU {m:+.3f} +- {se:.3f} ms/frame")


if __name__ == "__main__":
    main()
