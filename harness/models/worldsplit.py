#!/usr/bin/env python3
"""The world pass's GPU time as a tree, from pzopt-gpusections.out (gpuSections=true).

Sections nest by their render-thread issue interval [begin_cpu_ns, begin_cpu_ns + cpu_ns]: a section inside another's interval is
its child (so a name used in two places, e.g. `puddles` before and inside the per-level loop, lands in the right one). Per path:
GPU us per frame (mean over frames of the root), its share of the root, and the parent's time no child covers ("untimed").
Repeated children (one per level in zloop) are summed per frame. A large "untimed" share means work no section covers
(add sections around it) or, before 2026-12-21, the GpuSections collector's own driver syncs.

Usage: worldsplit.py <run> [--root world] [--skip 0.25] [--min 5]
"""
import argparse
import collections
import os


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("run")
    ap.add_argument("--root", default="world")
    ap.add_argument("--skip", type=float, default=0.25, help="share of the root frames skipped at the start")
    ap.add_argument("--min", type=float, default=5.0, help="hide rows under this many us per frame")
    a = ap.parse_args()
    rows = []
    with open(os.path.join(a.run, "pzopt-gpusections.out")) as f:
        for ln in f:
            if ln.startswith("#"):
                continue
            p = ln.split()
            if len(p) >= 4:
                rows.append((int(p[0]), p[1], int(p[2]), int(p[3])))
    rows.sort(key=lambda r: (r[0], -r[3]))
    tot = collections.Counter()
    frames = 0
    stack = []  # (end_cpu, path)
    roots = [r for r in rows if r[1] == a.root]
    if not roots:
        print("no %s section" % a.root)
        return
    first = roots[int(len(roots) * a.skip)][0]
    for b, name, gpu, cpu in rows:
        e = b + cpu
        while stack and b >= stack[-1][0]:
            stack.pop()
        if name.startswith("moving.g"):
            name = "moving"
        if not stack:
            if name != a.root:
                continue
            path = (name,)
            if b >= first:
                frames += 1
        else:
            path = stack[-1][1] + (name,)
        if b >= first:
            tot[path] += gpu
        stack.append((e, path))
    if not frames:
        print("no frames")
        return
    kids = collections.defaultdict(list)
    for path in tot:
        if len(path) > 1:
            kids[path[:-1]].append(path)
    root = (a.root,)
    rt = tot[root] / frames / 1000.0
    print("%d frames, %s = %.1f us GPU per frame\n" % (frames, a.root, rt))
    print("%-44s %9s %7s" % ("section", "us/frame", "share"))

    def show(path, depth):
        us = tot[path] / frames / 1000.0
        if us < a.min and depth > 0:
            return
        print("%-44s %9.1f %6.1f%%" % ("  " * depth + path[-1], us, 100 * us / rt))
        ch = sorted(kids.get(path, []), key=lambda p: -tot[p])
        for c in ch:
            show(c, depth + 1)
        if ch:
            rest = us - sum(tot[c] for c in ch) / frames / 1000.0
            if abs(rest) >= a.min:
                print("%-44s %9.1f %6.1f%%" % ("  " * (depth + 1) + "(untimed)", rest, 100 * rest / rt))

    show(root, 0)


if __name__ == "__main__":
    main()
