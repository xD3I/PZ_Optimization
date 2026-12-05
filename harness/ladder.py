#!/usr/bin/env python3
"""Read pzopt-ladder.out (devLadderCensus, gtw-ladder 2026-12-04): zombies per update tier split into drawn 3D / drawn
sprite / not drawn, updates per frame, the game-thread ms of each tier's bucket loops, the time-credit check (frames
credited at an update against frames elapsed since the zombie's previous one: > 1 means zombies move faster than the
time that passed, the 42.11.0 bug class) and the speed over ground per class.

usage: ladder.py <run dir> [--all] [--skip S] [--until S]   (the route window of pzopt-bench.out unless --all; S: seconds
after the first row kept; rows split by the alternation phase)
"""
import os
import sys

TIERS = ["1/16", "1/8", "1/4", "1/2", "full"]
CLASSES = ["on-screen 3D", "on-screen sprite", "off-screen", "off-scr culled"]
NC = len(CLASSES)


def main():
    args = sys.argv[1:]
    skip = 0.0
    until = 1e18
    if "--skip" in args:
        i = args.index("--skip")
        skip = float(args[i + 1])
        del args[i:i + 2]
    if "--until" in args:
        i = args.index("--until")
        until = float(args[i + 1])
        del args[i:i + 2]
    group = 1
    if "--group" in args:
        i = args.index("--group")
        group = int(args[i + 1])
        del args[i:i + 2]
    if "--quarters" in args:
        args.remove("--quarters")
    allrows = "--all" in args
    if allrows:
        args.remove("--all")
    run = args[0]
    path = os.path.join(run, "pzopt-ladder.out") if os.path.isdir(run) else run
    rows = []
    t0 = None
    win = None
    bp = os.path.join(os.path.dirname(path), "pzopt-bench.out")
    if not allrows and os.path.exists(bp):
        kv = dict(l.rstrip("\n").split("=", 1) for l in open(bp) if "=" in l)
        if "route_start_epoch_ms" in kv and "route_end_epoch_ms" in kv:
            win = (int(kv["route_start_epoch_ms"]), int(kv["route_end_epoch_ms"]))
            print("route window %d..%d (%.1f s); --all for every row" % (win[0], win[1], (win[1] - win[0]) / 1000.0))
    for line in open(path):
        if line.startswith("#"):
            continue
        f = line.split()
        if len(f) < 6 + NC * 5 * 2 + 5 * 6 + 81:  # b3 rows (no interval histogram) have 81 after slow, b4 rows 88
            continue
        v = [int(x) for x in f]
        if win and not (win[0] <= v[0] <= win[1]):
            continue
        if t0 is None:
            t0 = v[0]
        t = (v[0] - t0) / 1000.0
        if t < skip or t > until:
            continue
        rows.append(v)
    if not rows:
        print("no rows")
        return
    for r in rows:
        r[1] = (r[1] >> (group - 1)) & 1
    phases = sorted(set(r[1] for r in rows))
    alt = len(phases) > 1
    for ph in ([1, 0] if alt else [None]):
        sel = [r for r in rows if ph is None or (r[1] & 1) == ph]
        report(sel, "phase on" if ph == 1 else "phase off" if ph == 0 else "all frames")
    speeds(rows, alt, group)


def speeds(rows, alt, group):
    o = 6 + NC * 5 * 2 + 5 * 6
    n = min(len(r) for r in rows) - o
    ph4 = n >= 168  # b6: four phase quarters (group 1 bit + 2 * group 2 bit); b4/b5: two (group 1)
    np_ = 80 if ph4 else 40
    d = [sum(r[o + i] for r in rows) / 1000.0 for i in range(np_)]
    t = [sum(r[o + np_ + i] for r in rows) / 1e6 for i in range(np_)]
    tele = sum(r[o + 2 * np_ + 7] for r in rows)
    mv = ph4 and n >= 2 * np_ + 8 + 160  # b7: walking speed (samples above 0.15 tiles/s)
    if mv:
        m0 = o + 2 * np_ + 8
        dm = [sum(r[m0 + i] for r in rows) / 1000.0 for i in range(80)]
        tm = [sum(r[m0 + 80 + i] for r in rows) / 1e6 for i in range(80)]
    for ph in ([1, 0] if alt else [1]):
        sel = [r for r in rows if not alt or r[1] == ph]
        iv = [sum(r[o + 2 * np_ + i] for r in sel) for i in range(7)]
        tot = max(1, sum(iv))
        print("== update intervals of on-screen 3D zombies (%s), share of updates: " % (("phase on" if ph else "phase off") if alt else "all")
              + ", ".join("%s %.2f %%" % (lab, 100.0 * v / tot) for lab, v in zip(["<=8.3 ms", "<=12.5", "<=16.7", "<=20", "<=25", "<=33.3", ">33.3"], iv))
              + "  (%d updates)" % sum(iv))
    print("== speed over ground, tiles a second (every zombie sampled every 16 frames; movement between two samples over the wall"
          " time between them, credited to the phase, class and tier at the first; %d teleports over 3 tiles left out):" % tele)
    quarters = [0, 1, 2, 3] if ph4 else [0, 1]
    def keyset(ph):
        if not ph4:
            return [ph]
        return [q for q in quarters if ((q >> (group - 1)) & 1) == ph]
    for ph in ([1, 0] if alt else [1]):
        ks = keyset(ph) if alt else quarters
        name = ("phase on" if ph == 1 else "phase off") if alt else "all"
        by_cls = []
        for c in range(NC):
            dd = sum(d[k * 20 + c * 5 + v] for k in ks for v in range(5))
            tt = sum(t[k * 20 + c * 5 + v] for k in ks for v in range(5))
            by_cls.append("%s %.3f (%.0f zombie-s)" % (CLASSES[c], dd / tt if tt else 0, tt))
        by_t = []
        for v in range(5):
            dd = sum(d[k * 20 + c * 5 + v] for k in ks for c in range(NC))
            tt = sum(t[k * 20 + c * 5 + v] for k in ks for c in range(NC))
            if tt:
                by_t.append("%s %.3f (%.0f)" % (TIERS[v], dd / tt, tt))
        print("  %s by class: %s" % (name, ", ".join(by_cls)))
        print("  %s by tier:  %s" % (name, ", ".join(by_t)))
    if ph4 and "--quarters" in sys.argv:
        for q in quarters:
            row = []
            for c in range(NC):
                dd = sum(d[q * 20 + c * 5 + v] for v in range(5))
                tt = sum(t[q * 20 + c * 5 + v] for v in range(5))
                row.append("%s %.3f (%.0f)" % (CLASSES[c], dd / tt if tt else 0, tt))
            print("  quarter g1=%d g2=%d: %s" % (q & 1, q >> 1, ", ".join(row)))
    if mv and n >= 2 * np_ + 8 + 160 + 320 + 20:  # b11: per state, path-node cuts
        s0 = o + 2 * np_ + 8 + 160
        sd = [sum(r[s0 + i] for r in rows) / 1000.0 for i in range(160)]
        st = [sum(r[s0 + 160 + i] for r in rows) / 1e6 for i in range(160)]
        cut = [sum(r[s0 + 320 + i] for r in rows) for i in range(20)]
        SN = ["idle", "walktoward", "pathfind", "lunge", "attack", "turnalerted", "thump", "other"]
        print("== per state x tier: speed tiles/s (zombie-seconds); state at the first of two samples 16 frames apart")
        for ph in ([1, 0] if alt else [1]):
            ks = keyset(ph) if alt else quarters
            name = ("phase on" if ph == 1 else "phase off") if alt else "all"
            for v in range(5):
                tot = sum(st[k * 40 + j * 5 + v] for k in ks for j in range(8))
                if tot < 20:
                    continue
                row = []
                for j in range(8):
                    dd = sum(sd[k * 40 + j * 5 + v] for k in ks)
                    tt = sum(st[k * 40 + j * 5 + v] for k in ks)
                    if tt > 0:
                        row.append("%s %.3f (%.0f %%)" % (SN[j], dd / tt, 100.0 * tt / tot))
                print("  %s %s [%.0f zombie-s]: %s" % (name, TIERS[v], tot, ", ".join(row)))
        print("== path steps (PathFindBehavior2, whole window): per tier cuts at a node / steps, lost / asked distance")
        for v in range(5):
            if cut[10 + v]:
                print("  %s: %d of %d steps cut (%.1f %%), lost %.1f of %.1f tiles (%.2f %%)" % (TIERS[v], cut[v], cut[10 + v], 100.0 * cut[v] / cut[10 + v],
                      cut[5 + v] / 1000.0, cut[15 + v] / 1000.0, 100.0 * cut[5 + v] / max(1, cut[15 + v])))
    if mv:
        print("== walking only (samples above 0.15 tiles/s): walking speed tiles/s, share of zombie-time walking")
        for ph in ([1, 0] if alt else [1]):
            ks = keyset(ph) if alt else quarters
            name = ("phase on" if ph == 1 else "phase off") if alt else "all"
            row = []
            for c in range(NC):
                dd = sum(dm[k * 20 + c * 5 + v] for k in ks for v in range(5))
                tt = sum(tm[k * 20 + c * 5 + v] for k in ks for v in range(5))
                ta = sum(t[k * 20 + c * 5 + v] for k in ks for v in range(5))
                row.append("%s %.3f walking %.1f %%" % (CLASSES[c], dd / tt if tt else 0, 100.0 * tt / ta if ta else 0))
            print("  %s by class: %s" % (name, ", ".join(row)))
            row = []
            for v in range(5):
                dd = sum(dm[k * 20 + c * 5 + v] for k in ks for c in range(NC))
                tt = sum(tm[k * 20 + c * 5 + v] for k in ks for c in range(NC))
                ta = sum(t[k * 20 + c * 5 + v] for k in ks for c in range(NC))
                if ta > 50:
                    row.append("%s %.3f walking %.1f %%" % (TIERS[v], dd / tt if tt else 0, 100.0 * tt / ta))
            print("  %s by tier:  %s" % (name, ", ".join(row)))


def report(rows, title):
    n = len(rows)
    dt = sum(r[2] for r in rows) / n / 1e6
    step = sum(r[3] for r in rows) / n / 1e6
    print("== %s: %d frames, mean frame %.3f ms (%.1f fps), game-thread step %.3f ms, ladder level %.2f, floor drop %.2f"
          % (title, n, dt, 1000.0 / dt if dt > 0 else 0, step, sum(r[4] for r in rows) / n / 1000.0, sum(r[5] for r in rows) / n))
    o = 6
    cnt = [sum(r[o + i] for r in rows) / n for i in range(NC * 5)]
    o += NC * 5
    upd = [sum(r[o + i] for r in rows) / n for i in range(NC * 5)]
    o += NC * 5
    updns = [sum(r[o + i] for r in rows) / n / 1e6 for i in range(5)]
    o += 5
    postns = [sum(r[o + i] for r in rows) / n / 1e6 for i in range(5)]
    o += 5
    credit = [sum(r[o + i] for r in rows) for i in range(5)]
    o += 5
    elapsed = [sum(r[o + i] for r in rows) for i in range(5)]
    o += 5
    fast = [sum(r[o + i] for r in rows) for i in range(5)]
    o += 5
    slow = [sum(r[o + i] for r in rows) for i in range(5)]
    o += 5
    print("  zombies a frame by class and tier (updates a frame in brackets):")
    print("    %-16s" % "" + "".join("%15s" % t for t in TIERS) + "%15s" % "total")
    for c in range(NC):
        line = "    %-16s" % CLASSES[c]
        for t in range(5):
            line += "%15s" % ("%.1f (%.1f)" % (cnt[c * 5 + t], upd[c * 5 + t]))
        line += "%15s" % ("%.1f (%.1f)" % (sum(cnt[c * 5:c * 5 + 5]), sum(upd[c * 5:c * 5 + 5])))
        print(line)
    print("    %-16s" % "all" + "".join("%15s" % ("%.1f (%.1f)" % (sum(cnt[c * 5 + t] for c in range(NC)), sum(upd[c * 5 + t] for c in range(NC)))) for t in range(5))
          + "%15s" % ("%.1f (%.1f)" % (sum(cnt), sum(upd))))
    print("  bucket loops on the game thread, ms a frame (update collection / postupdate): "
          + ", ".join("%s %.3f/%.3f" % (TIERS[t], updns[t], postns[t]) for t in range(5)))
    print("  time credit (frames credited / elapsed at updates; fast / slow = share of updates credited more / less):")
    for t in range(5):
        ups = sum(r[6 + NC * 5 + c * 5 + t] for r in rows for c in range(NC))
        if elapsed[t] > 0:
            print("    %-5s ratio %.4f  fast %.3f %%  slow %.3f %%  (%d updates)" % (TIERS[t], credit[t] / elapsed[t], 100.0 * fast[t] / max(1, ups),
                                                                         100.0 * slow[t] / max(1, ups), ups))


if __name__ == "__main__":
    main()
