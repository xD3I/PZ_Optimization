#!/usr/bin/env python3
"""What the chunk bakes of finished runs cost, per reason (pzopt-bakes.out, pzopt.BakeLog), over the route window.

  harness/bake/bakecensus.py <run> [<run> ...] [--kinds]

One line per run: frames, frame ms, and microseconds a frame of game thread (bt rows) and render-thread submission (rb rows) for
all bakes and for the lighting-only ones; the cost of one lighting-only bake split at BakeLog's marks; the lighting-only share of
the bake time inside the slowest 1 % of frames.
"""
import sys
from pathlib import Path

KINDS = ["create", "object", "cutaway", "trees", "redraw", "lighting", "other"]


def pct(v, q):
    v = sorted(v)
    return v[min(len(v) - 1, int(q / 100 * len(v)))] if v else float("nan")


def window(run):
    kv = dict(l.split("=", 1) for l in (run / "pzopt-bench.out").read_text().splitlines() if "=" in l)
    a, b = int(kv["route_start_epoch_ms"]), int(kv["route_end_epoch_ms"])
    off = None
    with open(run / "pzopt-pacing.out") as f:
        for l in f:
            if l[0] == "#":
                continue
            p = l.split()
            o = int(p[0]) * 1_000_000 - int(p[4])
            off = o if off is None or o > off else off
    return a * 1_000_000 - off, b * 1_000_000 - off


def read(run):
    a, b = window(run)
    frames, bakes, rb, flags = [], [], [], {}
    with open(run / "pzopt-bakes.out") as f:
        for l in f:
            if l.startswith("t "):
                p = list(map(int, l[2:].split()))
                if a <= p[0] <= b:
                    frames.append(p)
            elif l.startswith("bt "):
                p = list(map(int, l[3:].split()))
                if a <= p[0] <= b:
                    bakes.append(p)
            elif l.startswith("rb "):
                p = list(map(int, l[3:].split()))
                if a <= p[6] <= b:
                    rb.append(p)
    return frames, bakes, rb


def main():
    args = [x for x in sys.argv[1:] if not x.startswith("--")]
    for r in args:
        run = Path(r)
        try:
            frames, bakes, rb = read(run)
        except (OSError, KeyError, ValueError, TypeError) as e:
            print(f"{run.name}: {e!r}")
            continue
        n = len(frames)
        if n < 100:
            print(f"{run.name}: {n} frames")
            continue
        iv = [(frames[i][0] - frames[i - 1][0]) / 1e6 for i in range(1, n)]
        ns = [0] * 7
        cnt = [0] * 7
        ph = [0] * 5
        for p in bakes:
            ns[p[4]] += p[5]
            cnt[p[4]] += 1
            if p[4] == 5:
                for i in range(5):
                    ph[i] += p[6 + i]
        rns = [0] * 7
        for p in rb:
            rns[p[2]] += p[1]
        tot = sum(ns)
        print(f"== {run.name}: {n} frames, {sum(iv) / len(iv):.2f} ms mean, p99 {pct(iv, 99):.1f}")
        print(f"   game thread {tot / n / 1e3:.0f} us/frame in {sum(cnt) / n:.2f} bakes; lighting-only {ns[5] / n / 1e3:.0f} us in {cnt[5] / n:.2f};"
              f" render submit {sum(rns) / n / 1e3:.0f} / lighting {rns[5] / n / 1e3:.0f} us")
        print("   per kind (bakes/frame, us/frame, us each): " + "  ".join(
            f"{KINDS[i]} {cnt[i] / n:.2f} {ns[i] / n / 1e3:.0f} {ns[i] / max(1, cnt[i]) / 1e3:.0f}" for i in range(7) if cnt[i]))
        if cnt[5]:
            v = [p[5] / 1e3 for p in bakes if p[4] == 5]
            print(f"   one lighting bake: median {pct(v, 50):.0f} p90 {pct(v, 90):.0f} us; phases prep/info/floor/objects/rest " + " / ".join(f"{x / cnt[5] / 1e3:.0f}" for x in ph))
        # t row: ns frameNo loopNs bakeNs bakeMaxNs levels cleanNs pre0..3 post0..2 kind0..6 hold
        order = sorted(range(1, n), key=lambda i: -iv[i - 1])
        top = order[: max(5, n // 100)]
        kb = 14
        print(f"   slowest 1 % ({len(top)} frames, {sum(iv[i - 1] for i in top) / len(top):.1f} ms): bakes {sum(frames[i][3] for i in top) / len(top) / 1e6:.2f} ms,"
              f" lighting-only {sum(frames[i][kb + 5] for i in top) / len(top) / 1e6:.2f} ms; all frames: bake p99 {pct([f[3] / 1e6 for f in frames], 99):.2f}"
              f" lighting p99 {pct([f[kb + 5] / 1e6 for f in frames], 99):.2f} max {max(f[kb + 5] for f in frames) / 1e6:.2f} ms")


main()
