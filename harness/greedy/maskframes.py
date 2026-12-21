#!/usr/bin/env python3
"""Frames of a devPplAlternate run (pixelLight dev cost masks in turns), for a picture A/B of two variants.

usage: maskframes.py <run_dir> <out_dir> [--into-ms 500] [--max N] [--crop x,y,w,h]

Reads the console's "pixel light: dev cost mask M epoch_ms=T" switches, pulls one tone-mapped frame per turn at --into-ms
after the switch from recording.mp4 (aligned by run.opts' launch_epoch), writes k<turn>-m<mask>.png and prints, for every
frame, the share of pixels whose largest channel difference against the previous turn's frame (another mask) and against
the turn before that (the same mask when two masks alternate: the control) is above 8 / 24 levels of 255.
"""
import os
import re
import subprocess
import sys

import numpy as np
from PIL import Image


def main():
    run, out = sys.argv[1], sys.argv[2]
    into = int(sys.argv[sys.argv.index("--into-ms") + 1]) if "--into-ms" in sys.argv else 500
    nmax = int(sys.argv[sys.argv.index("--max") + 1]) if "--max" in sys.argv else 1000
    crop = tuple(int(v) for v in sys.argv[sys.argv.index("--crop") + 1].split(",")) if "--crop" in sys.argv else None
    os.makedirs(out, exist_ok=True)
    con = open(os.path.join(run, "console.txt"), errors="replace").read()
    sw = [(int(m.group(1)), int(m.group(2))) for m in re.finditer(r"dev cost mask (-?\d+) epoch_ms=(\d+)", con)]
    le = float(re.search(r"launch_epoch=([\d.]+)", open(os.path.join(run, "run.opts")).read()).group(1))
    rec = os.path.join(run, "recording.mp4")
    dur = float(subprocess.run(["ffprobe", "-v", "error", "-show_entries", "format=duration", "-of", "csv=p=0", rec],
                               capture_output=True, text=True).stdout.strip() or 0)
    ims = []
    for k, (mask, t) in enumerate(sw[:nmax]):
        vt = (t + into) / 1000.0 - le
        if vt > dur - 0.2:
            break
        p = os.path.join(out, f"k{k:03d}-m{mask}.png")
        subprocess.run(["ffmpeg", "-v", "error", "-y", "-ss", f"{vt:.3f}", "-i", rec, "-frames:v", "1", "-vf",
                        "zscale=tin=smpte2084:pin=bt2020:min=bt2020nc:t=linear:npl=200,format=gbrpf32le,tonemap=hable,"
                        "zscale=p=bt709:t=bt709:m=bt709,format=rgb24", p], check=True)
        im = np.asarray(Image.open(p).convert("RGB"), dtype=np.int16)
        if crop:
            x, y, w, h = crop
            im = im[y:y + h, x:x + w]
        ims.append((k, mask, im))
        line = f"k{k:03d} m{mask:<11d}"
        for back in (1, 2):
            if len(ims) > back:
                kb, mb, ib = ims[-1 - back]
                d = np.abs(im - ib).max(axis=2)
                line += f" | vs k{kb:03d} m{mb}: >8 {100 * (d > 8).mean():5.2f} % >24 {100 * (d > 24).mean():5.2f} %"
        print(line)


if __name__ == "__main__":
    main()
