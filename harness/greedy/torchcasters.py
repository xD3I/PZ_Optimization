#!/usr/bin/env python3
"""Per-phase reading of a devPplShadowCastersAlternate run (pplShadowCasters cycling texels / mesh / both / hybrid).

usage: torchcasters.py <run_dir> [--period-ms 2000] [--modes 4] [--frames out_dir]

Prints, per mode: the torch shadow map's GPU build time (devPplTiming's "gpu alt:" line, last one in the console), the
mean presented frame time of its phases (pzopt-overlay.out, frames within 150 ms of a switch dropped), and each mode's
paired difference against the texels phases on either side of it (mean +- standard error over the phase pairs).
--frames: one tone-mapped PNG from the middle of each of the first phases of every mode (recording.mp4), for the
picture comparison (harness/greedy/picdiff.py).
"""
import csv
import math
import os
import re
import subprocess
import sys

MODES = ["texels", "mesh", "both", "hybrid"]


def main():
    a = sys.argv[1:]
    run = a[0]
    period = int(a[a.index("--period-ms") + 1]) if "--period-ms" in a else 2000
    nmodes = int(a[a.index("--modes") + 1]) if "--modes" in a else 4
    frames_out = a[a.index("--frames") + 1] if "--frames" in a else None
    con = open(os.path.join(run, "console.txt"), errors="replace").read()
    m = re.search(r"torch mesh casters: cycling .* every (\d+) ms from epoch_ms (\d+)", con)
    if not m:
        sys.exit("no cycling line in console.txt")
    period, t0 = int(m.group(1)), int(m.group(2))
    alt = re.findall(r"torch shadow map build gpu alt:(.*)", con)
    gpu = {}
    if alt:
        for mm in re.finditer(r"m(\d+) ([\d.]+) us \((\d+)\)( \[scan ([\d.]+)\])?", alt[-1]):
            mode = int(mm.group(1)) >> 28 & 3
            gpu[mode] = (float(mm.group(2)), int(mm.group(3)), mm.group(5))
    stats = re.findall(r"torch mesh casters \(.*", con)
    rows = list(csv.DictReader(open(os.path.join(run, "pzopt-overlay.out"))))
    phases = {}
    for r in rows:
        try:
            t, ft = int(r["epoch_ms"]), float(r["frametime"])
        except (ValueError, KeyError):
            continue
        if t < t0:
            continue
        k = (t - t0) // period
        into = (t - t0) - k * period
        if into < 150 or into > period - 150:
            continue
        phases.setdefault(k, []).append(ft)
    # (the first cycle dropped: loading, JIT and the first builds of every mode's programs)
    mean = {k: sum(v) / len(v) for k, v in phases.items() if len(v) >= 20 and k >= nmodes}
    print(f"run {os.path.basename(run.rstrip('/'))}: {len(mean)} phases of {period} ms, from epoch_ms {t0}")
    for mode in range(nmodes):
        ks = [k for k in mean if k % nmodes == mode]
        fts = [mean[k] for k in ks]
        diffs = []
        if mode != 0:
            for k in ks:
                ref = [mean[j] for j in (k - mode, k + nmodes - mode) if j in mean]
                if len(ref) == 2:
                    diffs.append(mean[k] - sum(ref) / 2)
        g = gpu.get(mode)
        line = f"  {MODES[mode]:7s} gpu build {g[0]:7.1f} us ({g[1]} frames{', scan ' + g[2] + ' us' if g[2] else ''})" if g else f"  {MODES[mode]:7s} gpu build    -   "
        if fts:
            line += f"  frame {sum(fts) / len(fts):.4f} ms ({len(fts)} phases, {1000 / (sum(fts) / len(fts)):.0f} fps)"
        if diffs:
            mu = sum(diffs) / len(diffs)
            se = math.sqrt(sum((d - mu) ** 2 for d in diffs) / max(1, len(diffs) - 1) / len(diffs)) if len(diffs) > 1 else float("nan")
            line += f"  vs texels {mu * 1000:+.1f} +- {se * 1000:.1f} us ({len(diffs)} pairs)"
        print(line)
    for s in stats[-2:]:
        print("  " + s.strip())
    if frames_out:
        os.makedirs(frames_out, exist_ok=True)
        opts = dict(l.split("=", 1) for l in open(os.path.join(run, "run.opts")).read().splitlines() if "=" in l)
        launch = int(opts["launch_epoch"])
        tm = ("zscale=t=linear:npl=203,format=gbrpf32le,zscale=p=bt709,tonemap=hable:desat=0,"
              "zscale=t=bt709:m=bt709:r=tv,format=rgb24")
        first = min(mean) if mean else 0
        for k in sorted(mean)[: nmodes * 3]:
            mid = (t0 + k * period + period / 2) / 1000.0 - launch
            out = os.path.join(frames_out, f"k{k:03d}-{MODES[k % nmodes]}.png")
            subprocess.run(["ffmpeg", "-v", "error", "-y", "-ss", f"{mid:.3f}", "-i", os.path.join(run, "recording.mp4"),
                            "-frames:v", "1", "-vf", tm, out], check=False)
        print(f"  frames: {frames_out} (video t = epoch - launch_epoch; the recorder's start lag shifts them a little)")


if __name__ == "__main__":
    main()
