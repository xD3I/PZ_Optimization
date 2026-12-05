#!/usr/bin/env python3
"""devExtractCheck aggregator (gtw-extract, 2026-12-04).

Reads <run>/pzopt-extract.out (one row per checked frame: frame N's translucent pass A against its re-run C after frame N+1's
update, and the control C0 right after A) and prints the rates per cause over the route window (or the whole file).

usage: harness/extract.py <run> [--all]        the rig's rates
       harness/extract.py <run> --map [--all]  the render map: mean ms a frame of every timed section from pzopt-gtab.out
                                               (devFrameSections), frames with rig time (x_rig > 0) left out, plus p50/p99
"""
import os
import sys


def route_window(run):
    """(start_ms, end_ms) of the route from pzopt-bench.out (route_start_epoch_ms / route_end_epoch_ms), or None."""
    p = os.path.join(run, "pzopt-bench.out")
    if not os.path.exists(p):
        return None
    kv = {}
    for line in open(p, errors="replace"):
        if "=" in line:
            k, _, v = line.strip().partition("=")
            kv[k] = v
    try:
        return int(kv["route_start_epoch_ms"]), int(kv["route_end_epoch_ms"])
    except (KeyError, ValueError):
        return None


MAP_ORDER = ["logic", "finishAnimation", "renderInternal", "x_world", "sceneCull", "atlases", "cellRender", "performRenderTiles",
             "x_chunks", "x_composite", "x_players", "renderMovingObjects", "x_water", "x_zloop", "tl_floor", "visPolyRenderMain",
             "tl_pass", "x_tail", "pplBeforeComposite", "aoFlush", "rt_weather", "x_ui", "x_postframe", "lightingUpdate", "startFrame",
             "handoff", "rt_prepop", "rt_handoff", "x_rig"]


def render_map(run, use_all):
    path = os.path.join(run, "pzopt-gtab.out")
    if not os.path.exists(path):
        print("no pzopt-gtab.out in", run)
        return 1
    names, rows = [], []
    for line in open(path, errors="replace"):
        if line.startswith("#"):
            if "per section:" in line:
                names = line.split("per section:", 1)[1].split("(per frame", 1)[0].split()
            continue
        v = line.split()
        if len(v) >= 6 + len(names):
            rows.append([int(x) for x in v])
    win = None if use_all else route_window(run)
    if win:
        rows = [r for r in rows if win[0] <= r[0] <= win[1]]
    idx = {n: 6 + i for i, n in enumerate(names)}
    rig = idx.get("x_rig")
    clean = [r for r in rows if rig is None or r[rig] < 20000]  # (worldStart itself is a few hundred ns every frame)
    if not clean:
        print("no frames")
        return 1
    n = len(clean)
    walls = sorted(r[4] for r in clean)

    def q(p):
        return walls[min(len(walls) - 1, int(p * len(walls)))] / 1e6

    print("render map %s: %d frames (%d with rig time left out)%s; wall mean %.3f ms (p50 %.3f, p99 %.3f), game-thread CPU %.3f ms, "
          "process CPU %.2f cores" % (os.path.basename(run.rstrip("/")), n, len(rows) - n, " in the route window" if win else "",
                                      sum(walls) / n / 1e6, q(0.5), q(0.99), sum(r[2] for r in clean) / n / 1e6,
                                      sum(r[3] for r in clean) / max(1, sum(r[4] for r in clean))))
    order = [x for x in MAP_ORDER if x in idx] + [x for x in names if x not in MAP_ORDER]
    for name in order:
        c = idx[name]
        m = sum(r[c] for r in clean) / n
        if m == 0:
            continue
        unit = "" if name in ("minflt", "majflt") else " ms"
        val = m if unit == "" else m / 1e6
        vals = sorted(r[c] for r in clean)
        p99 = vals[min(n - 1, int(0.99 * n))]
        print("  %-22s %9.3f%s   p99 %9.3f" % (name, val, unit, p99 if unit == "" else p99 / 1e6))
    if rig is not None and len(rows) > n:
        rr = [r for r in rows if r[rig] >= 20000]
        print("  rig frames: %d, rig time %.3f ms a rig frame" % (len(rr), sum(r[rig] for r in rr) / len(rr) / 1e6))
    return 0


def main():
    if len(sys.argv) < 2:
        print(__doc__)
        return 2
    run = sys.argv[1]
    if "--map" in sys.argv:
        return render_map(run, "--all" in sys.argv)
    p = os.path.join(run, "pzopt-extract.out")
    if not os.path.exists(p):
        print("no pzopt-extract.out in", run)
        return 1
    cols = None
    rows = []
    kinds = classes = ""
    for line in open(p, errors="replace"):
        if line.startswith("# epoch_ms"):
            cols = line[2:].split()
            continue
        if line.startswith("# kinds"):
            kinds = line.strip()
            continue
        if line.startswith("# classes"):
            classes = line.strip()
            continue
        if line.startswith("#") or not line.strip():
            continue
        v = line.split()
        if cols and len(v) == len(cols):
            rows.append(dict(zip(cols, map(int, v))))
    win = None if "--all" in sys.argv else route_window(run)
    if win:
        rows = [r for r in rows if win[0] <= r["epoch_ms"] <= win[1]]
    if not rows:
        print("no rows", "(route window %s)" % (win,) if win else "")
        return 1
    S = {k: sum(r[k] for r in rows) for k in cols if k != "epoch_ms"}
    n = len(rows)

    def pct(a, b):
        return "%.2f %%" % (100.0 * a / b) if b else "-"

    print("run %s: %d checked frames%s" % (os.path.basename(run.rstrip("/")), n, " (route window)" if win else " (whole file)"))
    print("control C0: %d entries, %d differ (%s), %d units differ; tile batch open at %d level starts"
          % (S["kEntries"], S["kDiff"], pct(S["kDiff"], S["kEntries"]), S["kUnitsDiff"], S.get("tileBatchOpen", 0)))
    print("A vs C (after the next update): %d entries, %d differ (%s); units %d, %d differ (%s); objects %d, %d differ (%s)"
          % (S["entries"], S["diff"], pct(S["diff"], S["entries"]), S["units"], S["unitsDiff"], pct(S["unitsDiff"], S["units"]),
             S["objs"], S["objsDiff"], pct(S["objsDiff"], S["objs"])))
    print("  frames with a camera move: %d of %d" % (S["camMoved"], n))
    print("  entries by cause: gone %d, lists %d, objSet %d, count %d, light %d, sprite %d, alpha %d, other %d, non-object %d"
          % tuple(S[k] for k in ("gone", "lists", "objSet", "count", "light", "sprite", "alpha", "other", "nonObj")))
    if "effects" in S:
        print("  entries from objects with render effects (wind sway / shake, stepped by the update): %d (%d objects)" % (S["effects"], S["objEffects"]))
    print("  objects by cause: light %d, sprite %d, alpha %d, other %d; objects whose square light changed %d"
          % (S["objLight"], S["objSprite"], S["objAlpha"], S["objOther"], S["objsLightChanged"]))
    print("  alpha written by the update: %d of %d objects on the passes' squares (%s)"
          % (S["alphaTouched"], S["alphaObjects"], pct(S["alphaTouched"], S["alphaObjects"])))
    print("  tree batches differ in %d level passes; trees %d" % (S["treesDiff"], S["trees"]))
    print("cost per checked frame: pass A %.3f ms, replays %.3f ms, packet copy %.3f ms for %.0f objects (%.0f ns/object); stale squares at pass start %.0f"
          % (S["passNs"] / n / 1e6, S["replayNs"] / n / 1e6, S["copyNs"] / n / 1e6, S["copyObjects"] / n,
             S["copyNs"] / max(1, S["copyObjects"]), S["staleSquares"] / n))
    if "lightNs" in S:
        print("minimal packet (header + listed squares' light): %.3f ms a checked frame for %.0f squares (%.0f ns/square, %.0f bytes)"
              % (S["lightNs"] / n / 1e6, S["lightSquares"] / n, S["lightNs"] / max(1, S["lightSquares"]), S["lightSquares"] / n * 52 + 200))
    print("movers: %.0f a frame; after the update: gone %s, moved %s, turned %s, alpha %s, state %s, square %s, unchanged %s; fingerprint %.3f ms"
          % (S["movers"] / n, pct(S["mvGone"], S["movers"]), pct(S["mvMoved"], S["movers"]), pct(S["mvTurned"], S["movers"]),
             pct(S["mvAlpha"], S["movers"]), pct(S["mvState"], S["movers"]), pct(S["mvSquare"], S["movers"]),
             pct(S["mvSame"], S["movers"]), S["mvCopyNs"] / n / 1e6))
    if kinds:
        print(kinds)
    if classes:
        print(classes)
    return 0


if __name__ == "__main__":
    sys.exit(main())
