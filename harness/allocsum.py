#!/usr/bin/env python3
"""Allocation and collector summary of a run (mc-alloc, 2026-12-05).

  harness/allocsum.py <run-dir> [<run-dir> ...] [--group 1|2] [--threads N] [--all]

Reads, over the route window (pzopt-bench.out):
- pzopt-alloc.out (--prop devAllocCensus=true): exact MB/s by thread group, the heap pools;
- pzopt-gtab.out's al_gt / al_all columns (same key, with devGtAlternate or devFrameSections): bytes a frame of the game
  thread and of the whole process, per phase of the alternation, with the paired on - off difference and its 95 % CI
  (each run of consecutive same-phase frames against the mean of its neighbouring runs of the other phase, as gtabsec.py);
- gc.log*: young / mixed pauses in the window (count, a minute, p50 / p90 / max ms, total ms), full collections;
- pzopt-overlay.out: frames, fps, p99 / p99.9, frames over 4.17 / 8.33 / 16.7 ms.
"""
import argparse
import datetime
import glob
import math
import os
import re
import statistics


def kv(run):
    p = os.path.join(run, "pzopt-bench.out")
    if not os.path.exists(p):
        return {}
    return dict(l.rstrip("\n").split("=", 1) for l in open(p, errors="replace") if "=" in l)


def group(name):
    if name == "MainThread":
        return "game thread"
    if name == "main":
        return "render thread"
    n = re.sub(r"[-_#]?\d+$", "", name)
    n = re.sub(r"\d+", "N", n)
    return n


def pct(v, q):
    if not v:
        return float("nan")
    v = sorted(v)
    return v[min(len(v) - 1, int(q * len(v)))]


def census(run, a, b, top):
    p = os.path.join(run, "pzopt-alloc.out")
    if not os.path.exists(p):
        return
    tot = 0
    by = {}
    rows = 0
    pools = {}
    gc0 = gc1 = None
    for l in open(p):
        if l.startswith("#"):
            continue
        parts = l.rstrip("\n").split(" | ")
        if len(parts) < 4:
            parts = [x.strip() for x in l.rstrip("\n").split("|")]
        head = parts[0].split()
        t = int(head[0])
        if t < a or t > b:
            continue
        rows += 1
        tot += int(head[1])
        g = dict(x.split("=") for x in parts[1].split())
        if gc0 is None:
            gc0 = g
        gc1 = g
        for x in parts[2].split():
            k, v = x.split("=")
            u, c = v.split("/")
            pools.setdefault(k, []).append((int(u), int(c)))
        for x in parts[3].split() if len(parts) > 3 else []:
            k, v = x.rsplit("=", 1)
            by[group(k)] = by.get(group(k), 0) + int(v)
    if not rows:
        return
    secs = rows
    print(f"  allocation (exact, {rows} s of rows): {tot / 1e6 / secs:.1f} MB/s in all")
    for k, v in sorted(by.items(), key=lambda x: -x[1])[:top]:
        print(f"    {v / 1e6 / secs:7.2f} MB/s {100 * v / tot:5.1f} %  {k}")
    rest = tot - sum(by.values())
    print(f"    {rest / 1e6 / secs:7.2f} MB/s {100 * rest / tot:5.1f} %  (threads under 16 KB a second, ended threads)")
    if gc0 and gc1:
        s = []
        for k in gc1:
            c0, t0 = (int(x) for x in gc0[k].split("/"))
            c1, t1 = (int(x) for x in gc1[k].split("/"))
            s.append(f"{k} {c1 - c0} collections / {t1 - t0} ms")
        print("  collector beans over the rows: " + ", ".join(s))
    s = []
    for k, v in pools.items():
        s.append(f"{k} used max {max(x[0] for x in v) / 1024:.0f} MB, committed max {max(x[1] for x in v) / 1024:.0f} MB")
    print("  pools: " + "; ".join(s))


def paired(run, a, b, grp):
    p = os.path.join(run, "pzopt-gtab.out")
    if not os.path.exists(p):
        return
    cols = None
    rows = []
    for l in open(p):
        if l.startswith("#"):
            h = l[1:].split("(per frame")[0]
            h = h.replace("on(1)/off(0)", "phase").replace(", then ns per section:", "")
            cols = h.replace(",", " ").split()
            continue
        f = l.split()
        if cols is None or len(f) < len(cols):
            continue
        t = int(f[0])
        if t < a or t > b:
            continue
        rows.append(f)
    if not rows or "al_gt" not in cols:
        return
    ig, ia = cols.index("al_gt"), cols.index("al_all")
    icpu, iwall = 2, 4
    bit = grp - 1
    seg = []  # (phase, [gt], [all], [cpu], [wall])
    for f in rows:
        ph = (int(f[1]) >> bit) & 1
        if not seg or seg[-1][0] != ph:
            seg.append((ph, [], [], [], []))
        seg[-1][1].append(int(f[ig]))
        seg[-1][2].append(int(f[ia]))
        seg[-1][3].append(int(f[icpu]))
        seg[-1][4].append(int(f[iwall]))
    names = ["game thread KB/frame", "all threads KB/frame", "game-thread CPU ms", "wall ms"]
    scale = [1 / 1024, 1 / 1024, 1e-6, 1e-6]
    wall_s = sum(int(f[iwall]) for f in rows) / 1e9
    print(f"  per frame ({len(rows)} frames, {len(rows) / wall_s:.1f} fps): game thread {sum(int(f[ig]) for f in rows) / 1e6 / wall_s:.1f} MB/s, all threads {sum(int(f[ia]) for f in rows) / 1e6 / wall_s:.1f} MB/s"
          f" ({statistics.mean(int(f[ig]) for f in rows) / 1024:.1f} / {statistics.mean(int(f[ia]) for f in rows) / 1024:.1f} KB a frame)")
    if len(seg) < 4:
        return
    for j in range(4):
        on = [x for s in seg if s[0] == 1 for x in s[1 + j]]
        off = [x for s in seg if s[0] == 0 for x in s[1 + j]]
        d = []
        for i in range(1, len(seg) - 1):
            me = statistics.mean(seg[i][1 + j])
            nb = (statistics.mean(seg[i - 1][1 + j]) + statistics.mean(seg[i + 1][1 + j])) / 2
            d.append(me - nb if seg[i][0] == 1 else nb - me)
        m = statistics.mean(d) * scale[j]
        ci = 1.96 * statistics.stdev(d) / math.sqrt(len(d)) * scale[j] if len(d) > 2 else float("nan")
        mon, moff = statistics.mean(on) * scale[j], statistics.mean(off) * scale[j]
        extra = ""
        if j < 2:
            fps = len(rows) / wall_s
            extra = f"  = {m * 1024 * fps / 1e6:+.2f} MB/s at {fps:.0f} fps"
        print(f"    {names[j]:22s} on {mon:9.3f}  off {moff:9.3f}  paired on-off {m:+9.3f} +- {ci:.3f} (95 % CI, {len(d)} segments){extra}")


def gclog(run, a, b):
    pauses = []
    full = 0
    kinds = {}
    for p in sorted(glob.glob(os.path.join(run, "gc.log*"))):
        for l in open(p, errors="replace"):
            m = re.match(r"\[(\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d\.\d+[+-]\d{4})\].*Pause (\w+)(.*?) (\d+)M->(\d+)M\((\d+)M\) ([\d.]+)ms", l)
            if not m:
                continue
            t = datetime.datetime.strptime(m.group(1), "%Y-%m-%dT%H:%M:%S.%f%z").timestamp() * 1000
            if t < a or t > b:
                continue
            kind = m.group(2) + (" (Mixed)" if "(Mixed)" in m.group(3) else " (Concurrent Start)" if "Concurrent Start" in m.group(3) else "")
            ms = float(m.group(7))
            if m.group(2) == "Full":
                full += 1
            pauses.append((ms, int(m.group(4)), int(m.group(5)), int(m.group(6)), t))
            kinds[kind] = kinds.get(kind, 0) + 1
    secs = (b - a) / 1000
    if not pauses:
        print(f"  gc.log: no pause in the window ({secs:.0f} s)")
        return []
    ms = [x[0] for x in pauses]
    print(f"  gc.log: {len(pauses)} pauses in {secs:.0f} s = {60 * len(pauses) / secs:.1f} a minute, p50 {pct(ms, 0.5):.1f} / p90 {pct(ms, 0.9):.1f} / max {max(ms):.1f} ms, total {sum(ms):.0f} ms"
          f" ({100 * sum(ms) / 1000 / secs:.2f} % of the window), full {full}; heap before max {max(x[1] for x in pauses)} MB, after min {min(x[2] for x in pauses)} / max {max(x[2] for x in pauses)} MB, committed {max(x[3] for x in pauses)} MB; kinds {kinds}")
    return [(x[4] - x[0], x[4], x[0]) for x in pauses]  # (start ms, end ms, pause ms), wall clock


def overlay(run, a, b):
    p = os.path.join(run, "pzopt-overlay.out")
    if not os.path.exists(p):
        return
    ft = []
    ts = []
    cols = None
    for l in open(p):
        if cols is None:
            cols = l.strip().lstrip("#").replace(",", " ").split()
            sep = "," if "," in l else None
            continue
        f = l.strip().split(sep)
        try:
            row = dict(zip(cols, f))
            t = int(float(row.get("epoch_ms", 0)))
            v = float(row.get("frametime", row.get("frametime_ms", "nan")))
        except ValueError:
            continue
        if a <= t <= b:
            ft.append(v)
            ts.append(t)
    if not ft:
        return []
    if statistics.median(ft) > 1000:  # us
        ft = [x / 1000 for x in ft]
    n = len(ft)
    print(f"  frames {n}, {1000 / statistics.mean(ft):.1f} fps, p50 {pct(ft, 0.5):.2f} / p99 {pct(ft, 0.99):.2f} / p99.9 {pct(ft, 0.999):.2f} / max {max(ft):.1f} ms;"
          f" over 4.17 ms {100 * sum(x > 4.17 for x in ft) / n:.2f} %, over 8.33 ms {100 * sum(x > 8.33 for x in ft) / n:.3f} % ({sum(x > 8.33 for x in ft)}), over 16.7 ms {sum(x > 16.7 for x in ft)}")
    return list(zip(ts, ft))


def gchits(frames, pauses):
    """Tail frames whose interval (present time - frame time, present time] overlaps a G1 pause (gc.log is written at the
    pause's end, ms resolution, the same wall clock as the overlay's epoch_ms; 1 ms of slack each side)."""
    if not frames or not pauses:
        return
    out = []
    for lim in (4.17, 8.33, 16.7):
        late = [(t, f) for t, f in frames if f > lim]
        hit = [1 for t, f in late if any(ps - 1 <= t and pe + 1 >= t - f for ps, pe, _ in pauses)]
        out.append(f"> {lim} ms: {len(hit)} of {len(late)}")
    print(f"  frames overlapping a GC pause: {'; '.join(out)}")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("runs", nargs="+")
    ap.add_argument("--group", type=int, default=1, choices=(1, 2))
    ap.add_argument("--threads", type=int, default=14)
    ap.add_argument("--all", action="store_true")
    o = ap.parse_args()
    for run in o.runs:
        k = kv(run)
        if "route_start_epoch_ms" in k and not o.all:
            a, b = int(k["route_start_epoch_ms"]), int(k["route_end_epoch_ms"])
        else:
            a, b = 0, 1 << 62
        print(f"{os.path.basename(os.path.normpath(run))}: resolution {k.get('resolution', '?')}, route {(b - a) / 1000:.1f} s")
        frames = overlay(run, a, b)
        census(run, a, b, o.threads)
        paired(run, a, b, o.group)
        gchits(frames, gclog(run, a, b))


if __name__ == "__main__":
    main()
