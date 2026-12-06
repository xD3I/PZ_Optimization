#!/usr/bin/env python3
"""The chunk hand-off's share of the frame-time tail (mc-c2me, 2026-12-05).

  harness/c2me.py <run-dir> [<run-dir> ...] [--group 1|2] [--no-stages] [--pool]

Reads, over the route window (pzopt-bench.out):
  pzopt-gtab.out      one row a frame (devFrameSections=true or an alternation): wall ns, the chunk columns (chunkMapUpdate,
                      chunkPos = the grid shift with its unloads, islUnload, islRecalc, lightingUpdate, bake_t0..3, and with
                      devC2meCensus c2Pre / c2Squares / c2Mid / c2Loot / c2End / c2Started / c2Queue)
  pzopt-luastream.out one row a game step: the time-sliced hand-off's work, the longest step, on-screen chunks waiting
  pzopt-chunkready.out queued -> drawable per chunk
  pzopt-c2me.out      the stage census (devC2meCensus)
  drive-check.json    the drive crash check (impacts, dips, verdict)

Prints the tail table (frames over 4.17 / 8.33 / 16.7 ms, p99, p99.9, max), what the frames over each threshold carry
(hand-off, unload / shift, bakes) and how many a free hand-off / unload would bring under it, the hole time and the chunk
latency; with an alternation the same per phase, with the paired difference of the tail rates per ABBA block (--group picks
the alternation group); --pool adds the pooled table of all runs given (three runs a side: call it once a side).
"""
import argparse
import csv
import json
import math
import os
import statistics

TH = (4.17, 8.33, 16.7)


def route_window(run):
    p = os.path.join(run, "pzopt-bench.out")
    if not os.path.exists(p):
        return None
    kv = dict(l.rstrip("\n").split("=", 1) for l in open(p) if "=" in l)
    if "route_start_epoch_ms" in kv and "route_end_epoch_ms" in kv:
        return int(kv["route_start_epoch_ms"]), int(kv["route_end_epoch_ms"])
    return None


def bench(run):
    p = os.path.join(run, "pzopt-bench.out")
    if not os.path.exists(p):
        return {}
    return dict(l.rstrip("\n").split("=", 1) for l in open(p) if "=" in l)


def pct(v, p):
    if not v:
        return 0.0
    v = sorted(v)
    return v[min(len(v) - 1, int(len(v) * p / 100.0))]


def load_gtab(run):
    path = os.path.join(run, "pzopt-gtab.out")
    if not os.path.exists(path):
        return None, None
    names, rows = [], []
    with open(path) as fh:
        for line in fh:
            if line.startswith("#"):
                if "per section:" in line:
                    names = line.split("per section:", 1)[1].split("(per frame", 1)[0].split()
                continue
            parts = line.split()
            if len(parts) < 6:
                continue
            try:
                rows.append([int(x) for x in parts])
            except ValueError:
                continue
    win = route_window(run)
    if win:
        rows = [r for r in rows if win[0] <= r[0] <= win[1]]
    col = {n: 6 + i for i, n in enumerate(names)}
    return col, rows


def tails(ms):
    n = len(ms)
    if n == 0:
        return "no frames"
    tot = sum(ms)
    s = "%6d frames %5.1f s %4.0f fps  mean %.3f p50 %.2f p99 %.2f p99.9 %.2f max %.1f ms |" % (n, tot / 1000, n / tot * 1000, tot / n, pct(ms, 50), pct(ms, 99), pct(ms, 99.9), max(ms))
    for th in TH:
        k = sum(1 for x in ms if x > th)
        s += " >%g: %d (%.2f %%, %.1f/s)" % (th, k, 100.0 * k / n, k / (tot / 1000))
    return s


def ci95(d):
    if len(d) < 2:
        return float("nan")
    return 1.96 * statistics.stdev(d) / math.sqrt(len(d))


def blocks(rows, bit):
    """Consecutive same-phase runs of frames: [(phase, [rows])]."""
    out = []
    for r in rows:
        ph = (r[1] >> bit) & 1
        if out and out[-1][0] == ph:
            out[-1][1].append(r)
        else:
            out.append((ph, [r]))
    return out


def report_gtab(run, group, pooled):
    col, rows = load_gtab(run)
    if not rows:
        print("   no pzopt-gtab.out rows (run with --prop devFrameSections=true or an alternation)")
        return
    wall = [r[4] / 1e6 for r in rows]
    print("   frames (gtab):  " + tails(wall))
    pooled.setdefault("all", []).extend(wall)

    def c(r, name):
        i = col.get(name)
        return r[i] / 1e6 if i is not None and i < len(r) else 0.0

    c2 = ("c2Pre", "c2Squares", "c2Mid", "c2Loot", "c2End")
    have_c2 = "c2Pre" in col and any(c(r, "c2Pre") for r in rows)
    tot = sum(wall)
    n = len(rows)
    parts = ["chunkMapUpdate", "chunkPos", "islUnload", "islRecalc", "lightingUpdate", "bakeLoop"] + (list(c2) if have_c2 else [])
    print("   per frame, us:  " + "  ".join("%s %.0f" % (p, 1000 * sum(c(r, p) for r in rows) / n) for p in parts if p in col))
    if have_c2:
        hand = [sum(c(r, p) for p in c2) for r in rows]
        wf = [h for h in hand if h > 0]
        print("   hand-off stages: %.0f ms = %.2f %% of the frames' time, in %d frames (%.1f %%), mean %.0f us p99 %.2f max %.2f ms in them; chunks started %d" % (
            sum(hand), 100 * sum(hand) / tot, len(wf), 100.0 * len(wf) / n, 1000 * sum(wf) / max(1, len(wf)), pct(wf, 99), max(wf) if wf else 0,
            sum(r[col["c2Started"]] for r in rows)))
    else:
        hand = [0.0] * n
    bt = [sum(r[col[k]] for k in ("bake_t0", "bake_t1", "bake_t2", "bake_t3") if k in col) for r in rows]
    for th in TH:
        over = [i for i in range(n) if wall[i] > th]
        if not over:
            continue
        s = "   > %5.2f ms: %5d frames;" % (th, len(over))
        if have_c2:
            wk = [i for i in over if hand[i] > 0]
            s += " with hand-off %d (mean %.2f ms), rescued if it were free %d, if halved %d;" % (
                len(wk), sum(hand[i] for i in wk) / max(1, len(wk)), sum(1 for i in over if wall[i] - hand[i] <= th), sum(1 for i in over if wall[i] - hand[i] / 2 <= th))
        s += " with a shift/unload %d (rescued if free %d); bakes: 0 %d, 1-7 %d, 8-19 %d, 20+ %d" % (
            sum(1 for i in over if c(rows[i], "chunkPos") > 0.05), sum(1 for i in over if wall[i] - c(rows[i], "chunkPos") <= th),
            sum(1 for i in over if bt[i] == 0), sum(1 for i in over if 1 <= bt[i] < 8), sum(1 for i in over if 8 <= bt[i] < 20), sum(1 for i in over if bt[i] >= 20))
        print(s)
        # hard upper bounds: the frames over th that would fall under it if one part cost nothing
        groups = (("pre", ("c2Pre",)), ("squares", ("c2Squares",)), ("mid", ("c2Mid",)), ("loot", ("c2Loot",)), ("recalc", ("islRecalc",)),
                  ("unload+shift", ("chunkPos", "islUnload")), ("light new", ("c2LightNew",)), ("light lit", ("c2LightOld",)), ("lightingUpdate", ("lightingUpdate",)))
        print("        rescued if free: " + "  ".join("%s %d" % (g, sum(1 for i in over if wall[i] - sum(c(rows[i], k) for k in ks) <= th))
                                                for g, ks in groups if all(k in col for k in ks)))
    # the alternation
    bit = group - 1
    phases = set((r[1] >> bit) & 1 for r in rows)
    if len(phases) == 2:
        for ph, label in ((1, "on "), (0, "off")):
            w = [r[4] / 1e6 for r in rows if (r[1] >> bit) & 1 == ph]
            print("   phase %s:      %s" % (label, tails(w)))
            pooled.setdefault(label, []).extend(w)
            if have_c2:
                h = [sum(c(r, p) for p in c2) for r in rows if (r[1] >> bit) & 1 == ph]
                hw = [x for x in h if x > 0]
                print("                   hand-off %.1f us a frame, in %.1f %% of the frames, mean %.0f us p99 %.2f max %.2f ms in them" % (
                    1000 * sum(h) / max(1, len(h)), 100.0 * len(hw) / max(1, len(h)), 1000 * sum(hw) / max(1, len(hw)), pct(hw, 99), max(hw) if hw else 0))
        # paired per block: each block's rate of frames over the threshold per second against the mean of its neighbours of the other phase
        bl = blocks(rows, bit)
        for th in TH:
            d_rate, d_over = [], []
            for k in range(1, len(bl) - 1):
                ph, rs = bl[k]
                if bl[k - 1][0] == ph or bl[k + 1][0] == ph:
                    continue

                def stat(rs_):
                    t = sum(r[4] for r in rs_) / 1e9
                    if t <= 0:
                        return None
                    return (sum(1 for r in rs_ if r[4] / 1e6 > th) / t, sum(max(0.0, r[4] / 1e6 - th) for r in rs_) / t)

                me, a_, b_ = stat(rs), stat(bl[k - 1][1]), stat(bl[k + 1][1])
                if not me or not a_ or not b_:
                    continue
                sign = 1 if ph == 1 else -1
                d_rate.append(sign * (me[0] - (a_[0] + b_[0]) / 2))
                d_over.append(sign * (me[1] - (a_[1] + b_[1]) / 2))
            if d_rate:
                print("   paired on - off, > %5.2f ms: %+.2f +- %.2f frames/s, %+.3f +- %.3f ms over it per s (%d blocks)" % (
                    th, statistics.mean(d_rate), ci95(d_rate), statistics.mean(d_over), ci95(d_over), len(d_rate)))
        cpu_d = []
        for k in range(1, len(bl) - 1):
            ph, rs = bl[k]
            if bl[k - 1][0] == ph or bl[k + 1][0] == ph:
                continue
            m = lambda rs_: statistics.mean(r[2] for r in rs_) / 1e3
            cpu_d.append((1 if ph == 1 else -1) * (m(rs) - (m(bl[k - 1][1]) + m(bl[k + 1][1])) / 2))
        if cpu_d:
            print("   paired on - off, game-thread CPU a frame: %+.1f +- %.1f us" % (statistics.mean(cpu_d), ci95(cpu_d)))


def report_stream(run):
    p = os.path.join(run, "pzopt-luastream.out")
    if not os.path.exists(p):
        return
    rows = list(csv.DictReader(open(p)))
    if len(rows) < 50:
        return
    step = [float(r["step_ms"]) for r in rows]
    work = [float(r["stream_work_ms"]) for r in rows]
    vp = [int(r["visible_pending"]) for r in rows]
    q = [int(r["queued"]) for r in rows]
    tot = sum(step)
    wn = [w for w in work if w > 0]
    print("   stream:         work %.0f ms (%.2f %% of the steps), %d frames with work (%.1f %%), mean %.0f us p99 %.2f max %.2f ms; budget mean %.0f us" % (
        sum(work), 100 * sum(work) / tot, len(wn), 100.0 * len(wn) / len(rows), 1000 * sum(wn) / max(1, len(wn)), pct(wn, 99), max(wn) if wn else 0,
        1000 * statistics.mean([float(r["budget_ms"]) for r in rows if float(r["budget_ms"]) > 0] or [0])))
    ph = {}
    for r in rows:
        m = float(r["max_step_ms"])
        if m > 0:
            ph.setdefault(r["max_step_phase"], []).append(m)
    print("   longest step:   " + "; ".join("%s n=%d mean %.0f us max %.2f ms >1ms %d >4ms %d" % (k, len(v), 1000 * statistics.mean(v), max(v), sum(1 for x in v if x > 1), sum(1 for x in v if x > 4))
                                              for k, v in sorted(ph.items(), key=lambda kv: -len(kv[1]))))
    print("   holes:          on-screen chunks waiting: %.2f s with at least one, %.2f chunk-seconds, max %d at once; queue mean %.1f max %d" % (
        sum(s for s, v in zip(step, vp) if v > 0) / 1000, sum(s * v for s, v in zip(step, vp)) / 1000, max(vp), statistics.mean(q), max(q)))
    p = os.path.join(run, "pzopt-chunkready.out")
    if os.path.exists(p):
        lat = [float(r["ready_ms"]) for r in csv.DictReader(open(p))]
        if lat:
            print("   chunk latency:  queued -> drawable n=%d mean %.0f ms p50 %.0f p95 %.0f max %.0f" % (len(lat), statistics.mean(lat), pct(lat, 50), pct(lat, 95), max(lat)))


def report_stream_phases(run, group):
    """With an alternation: holes and chunk latency per phase of the group (the stream files' t_ms count from the route start)."""
    col, rows = load_gtab(run)
    b = bench(run)
    if not rows or "route_start_epoch_ms" not in b:
        return
    import bisect
    t0 = int(b["route_start_epoch_ms"])
    ep = [r[0] for r in rows]
    bit = group - 1
    if len(set((r[1] >> bit) & 1 for r in rows)) < 2:
        return

    def phase(t_ms):
        i = bisect.bisect_left(ep, t0 + t_ms)
        i = min(max(i, 0), len(rows) - 1)
        return (rows[i][1] >> bit) & 1
    p = os.path.join(run, "pzopt-luastream.out")
    if os.path.exists(p):
        acc = {0: [0.0, 0.0, 0.0], 1: [0.0, 0.0, 0.0]}  # step time, hole time, chunk-seconds
        for r in csv.DictReader(open(p)):
            ph = phase(float(r["t_ms"]))
            st, vp = float(r["step_ms"]), int(r["visible_pending"])
            acc[ph][0] += st
            if vp > 0:
                acc[ph][1] += st
            acc[ph][2] += st * vp
        for ph in (1, 0):
            a_ = acc[ph]
            if a_[0] > 0:
                print("   holes phase %s: %.1f %% of the time with an on-screen chunk waiting, %.3f chunk-seconds per second" % (
                    "on " if ph else "off", 100 * a_[1] / a_[0], a_[2] / a_[0]))
    p = os.path.join(run, "pzopt-chunkready.out")
    if os.path.exists(p):
        lat = {0: [], 1: []}
        for r in csv.DictReader(open(p)):
            lat[phase(float(r["t_ms"]))].append(float(r["ready_ms"]))
        for ph in (1, 0):
            v = lat[ph]
            if v:
                print("   latency phase %s: n=%d mean %.1f ms p50 %.1f p95 %.1f max %.0f" % ("on " if ph else "off", len(v), statistics.mean(v), pct(v, 50), pct(v, 95), max(v)))


def report_stages(run):
    p = os.path.join(run, "pzopt-c2me.out")
    if not os.path.exists(p):
        return
    lines = [l.rstrip("\n") for l in open(p)]
    print("   " + lines[0])
    stage = True
    rows = []
    cls = []
    for l in lines[2:]:
        f = l.split("\t")
        if f[0] == "class":
            stage = False
            continue
        (rows if stage else cls).append(f)
    tot = sum(int(f[2]) for f in rows) or 1
    print("   %-28s %7s %9s %6s %8s %8s %6s %6s %6s %7s  slowest" % ("stage", "calls", "sum_us", "share", "mean_us", "max_us", ">.25ms", ">1ms", ">4ms", "draws"))
    for f in sorted(rows, key=lambda f: -int(f[2])):
        if int(f[1]) == 0:
            continue
        print("   %-28s %7s %9s %5.1f%% %8s %8s %6s %6s %6s %7s  %s" % (f[0], f[1], f[2], 100.0 * int(f[2]) / tot, f[3], f[4], f[5], f[6], f[7], f[8], " ".join(x for x in f[9:] if x)))
    if cls:
        print("   addToWorld by class (top 8): " + "; ".join("%s n=%s sum %s us max %s us" % (f[0], f[1], f[2], f[4]) for f in cls[:8]))


def report_drive(run):
    p = os.path.join(run, "drive-check.json")
    if not os.path.exists(p):
        return
    try:
        j = json.load(open(p))
        card = j.get("card", {})
        v = j.get("answers", {}).get("verdict", {})
        print("   drive check:    %s (%.2f), impacts %s, unplanned dips %s, completed %s, xte max %s, failed checks %s, %s" % (
            v.get("choice"), v.get("confidence", 0), card.get("impacts"), card.get("unplanned_dips"), card.get("completed"), card.get("xte_max_tiles"),
            card.get("failed_checks"), card.get("streaming_note")))
    except Exception as e:  # noqa: BLE001
        print("   drive check:    unreadable (%s)" % e)


def outside_load(run):
    p = os.path.join(run, "sysmon.csv")
    win = route_window(run)
    if not os.path.exists(p) or not win:
        return
    try:
        rows = list(csv.DictReader(open(p)))
        tcol = next((k for k in rows[0] if "epoch" in k), None)
        if not tcol or "cpu_pct" not in rows[0] or "game_cpu_pct" not in rows[0]:
            return
        sel = [r for r in rows if win[0] <= float(r[tcol]) <= win[1]]
        if sel:
            other = [float(r["cpu_pct"]) * 16 / 100 - float(r["game_cpu_pct"]) / 100 for r in sel]
            print("   outside load:   %.2f logical CPUs mean, %.2f max (clean runs 0.6-1.8)" % (statistics.mean(other), max(other)))
    except Exception:  # noqa: BLE001
        return


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("runs", nargs="+")
    ap.add_argument("--group", type=int, default=1, choices=(1, 2))
    ap.add_argument("--no-stages", action="store_true")
    ap.add_argument("--pool", action="store_true")
    a = ap.parse_args()
    pooled = {}
    for run in a.runs:
        b = bench(run)
        print("== %s  resolution %s route %s (%s s) chunks %s" % (os.path.basename(run.rstrip("/")), b.get("resolution"), b.get("route_status"), b.get("route_seconds", "?")[:5], b.get("chunks_loaded")))
        report_drive(run)
        outside_load(run)
        report_gtab(run, a.group, pooled)
        report_stream(run)
        report_stream_phases(run, a.group)
        if not a.no_stages:
            report_stages(run)
    if a.pool and len(a.runs) > 1:
        print("== pooled over %d runs" % len(a.runs))
        for k, v in pooled.items():
            print("   %-4s %s" % (k, tails(v)))


if __name__ == "__main__":
    main()
