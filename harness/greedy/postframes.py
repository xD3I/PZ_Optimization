#!/usr/bin/env python3
"""Frames of a devGodRaysRawCutAlternate run (GodRays.edgeType: corner-post edges open, then closed as the old rule did).

usage: postframes.py <run_dir> <out_dir> [--into-ms 5000] [--max N]

Pulls one tone-mapped frame per phase (at --into-ms after the phase's switch, so the occupancy rebuild has settled) from
recording.mp4 (aligned by run.opts' launch_epoch), writes k<phase>-open|closed.png, and prints for each frame the share of
pixels whose largest channel difference against the previous phase's frame is above 8 / 24 levels of 255; open-vs-open and
closed-vs-closed pairs two phases apart are the control (what the scene changes by itself). Also writes diff-k<k>.png: the
difference against the previous phase, amplified x4, beside both frames.
"""
import os
import re
import subprocess
import sys

import numpy as np
from PIL import Image


def main():
    run, out = sys.argv[1], sys.argv[2]
    into = int(sys.argv[sys.argv.index("--into-ms") + 1]) if "--into-ms" in sys.argv else 5000
    nmax = int(sys.argv[sys.argv.index("--max") + 1]) if "--max" in sys.argv else 1000
    os.makedirs(out, exist_ok=True)
    con = open(os.path.join(run, "console.txt"), errors="replace").read()
    m = re.search(r"corner-post edges alternating every (\d+) ms from epoch_ms (\d+)", con)
    if not m:
        sys.exit("no alternating line in console.txt")
    period, t0 = int(m.group(1)), int(m.group(2))
    le = float(re.search(r"launch_epoch=([\d.]+)", open(os.path.join(run, "run.opts")).read()).group(1))
    dur = float(subprocess.run(["ffprobe", "-v", "error", "-show_entries", "format=duration", "-of", "csv=p=0",
                                os.path.join(run, "recording.mp4")], capture_output=True, text=True).stdout.strip() or 0)
    end = re.search(r"route_end_epoch_ms=(\d+)", open(os.path.join(run, "pzopt-schedule.out")).read()) if os.path.exists(
        os.path.join(run, "pzopt-schedule.out")) else None
    last = int(end.group(1)) if end else int((le + dur) * 1000)
    frames = []
    k = 0
    while t0 + k * period + into < last and k < nmax:
        t = (t0 + k * period + into) / 1000.0 - le
        if t > dur - 0.2:
            break
        name = f"k{k:03d}-{'closed' if k % 2 else 'open'}.png"
        p = os.path.join(out, name)
        subprocess.run(["ffmpeg", "-v", "error", "-y", "-ss", f"{t:.3f}", "-i", os.path.join(run, "recording.mp4"), "-frames:v", "1",
                        "-vf", "zscale=tin=smpte2084:pin=bt2020:min=bt2020nc:t=linear:npl=200,format=gbrpf32le,tonemap=hable,"
                        "zscale=p=bt709:t=bt709:m=bt709,format=rgb24", p], check=True)
        frames.append((k, p))
        k += 1
    ims = {k: np.asarray(Image.open(p).convert("RGB"), dtype=np.int16) for k, p in frames}
    for k, p in frames:
        for back, kind in ((1, "vs previous"), (2, "control")):
            if k - back not in ims:
                continue
            d = np.abs(ims[k] - ims[k - back]).max(axis=2)
            print(f"{os.path.basename(p):16s} {kind:12s} k{k - back:03d}: >8 {100 * (d > 8).mean():5.2f} %  >24 {100 * (d > 24).mean():5.2f} %"
                  f"  mean {d.mean():.2f}")
            if back == 1:
                amp = np.clip(d * 4, 0, 255).astype(np.uint8)
                row = np.concatenate([ims[k - 1].astype(np.uint8), ims[k].astype(np.uint8), np.stack([amp] * 3, axis=2)], axis=1)
                Image.fromarray(row).save(os.path.join(out, f"diff-k{k:03d}.png"))


if __name__ == "__main__":
    main()
