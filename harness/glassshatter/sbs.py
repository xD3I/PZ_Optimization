#!/usr/bin/env python3
"""Side-by-side video (AV1 HDR, PQ / BT.2020) of two glass_rig=show|doors recordings, each window or door lined up on the moment it breaks
(the rig's epoch_ms lines), at normal speed and then slowed. The recording's start is its file time minus its length.
usage: sbs.py <out.mp4> "<title>=<run dir>" "<title>=<run dir>" --crop w:h:x:y [--pre 0.8] [--len 4.2] [--slow 0.25] [--slow-len 1.4] [--cq 22] [--names "key=caption;key=caption"] [--skip key,key]
Run it through `harness/queue.sh submit media`, never beside a game run. (After harness/ragdoll-events-sbs.py.)"""
import argparse, os, re, subprocess, tempfile
ap = argparse.ArgumentParser(); ap.add_argument("out"); ap.add_argument("runs", nargs="+")
ap.add_argument("--crop", required=True); ap.add_argument("--cq", type=int, default=22); ap.add_argument("--skip", default=""); ap.add_argument("--names", default="")
for k, d in (("--pre", 0.8), ("--len", 4.2), ("--slow", 0.25), ("--slow-len", 1.4)): ap.add_argument(k, type=float, default=d)
a = ap.parse_args()
NAMES = {"bullet": "pistol shot", "melee": "crowbar", "zombie": "zombie", "explosion": "blast outside", "upper": "upper floor, crowbar", "behind": "crowbar, from outside"}
NAMES.update(x.split("=", 1) for x in a.names.split(";") if x)
font = subprocess.check_output(["fc-match", "-f", "%{file}", "Martian Mono"], text=True)
runs = []
for r in a.runs:
    title, d = r.split("=", 1); f = d + "/recording.mp4"
    start = os.stat(f).st_mtime - float(subprocess.check_output(["ffprobe", "-v", "error", "-show_entries", "format=duration", "-of", "csv=p=0", f]))
    text = open(d + "/console.txt", errors="replace").read()
    ev = {c: int(t) / 1000 - start for c, t in re.findall(r"harness: glass: ([\w-]+) now, window \S+ epoch_ms=(\d+)", text)}
    end = int(re.search(r"route_end_epoch_ms=(\d+)", open(d + "/pzopt-bench.out").read())[1]) / 1000 - start - 0.3
    ev = {k: v for k, v in ev.items() if v + a.len < end}  # past the route's end the recording shows the desktop
    runs.append((title, f, ev)); print(title, {k: round(v, 2) for k, v in ev.items()})
keys = [k for k in runs[0][2] if all(k in r[2] for r in runs) and k not in a.skip.split(",")]
enc = f"-an -c:v av1_nvenc -preset p7 -tune hq -rc vbr -cq {a.cq} -b:v 0 -maxrate 120M -bufsize 240M -pix_fmt p010le -color_primaries bt2020 -color_trc smpte2084 -colorspace bt2020nc -color_range tv".split()
with tempfile.TemporaryDirectory(dir=os.path.expanduser("~/.cache")) as tmp:
    parts = []
    for k in keys:
        for speed, length in ((1.0, a.len), (a.slow, a.slow_len)):
            cmd, fc = ["ffmpeg", "-v", "error", "-y"], ""
            pre = a.pre if speed == 1 else 0.1
            for i, (title, f, ev) in enumerate(runs):
                cmd += ["-ss", f"{ev[k] - pre:.3f}", "-t", f"{length + pre:.3f}", "-i", f]
                note = NAMES.get(k, k) + ("" if speed == 1 else f", {speed:g}x speed")
                fc += (f"[{i}:v]crop={a.crop},setpts=(PTS-STARTPTS)/{speed},fps=60,format=yuv420p10le,drawbox=0:0:iw:84:black@0.75:fill,"
                       f"drawtext=fontfile={font}:text='{title}   {note}':x=32:y=22:fontsize=38:fontcolor=0x9A9A9A[v{i}];")
            fc += "".join(f"[v{i}]" for i in range(len(runs))) + f"hstack=inputs={len(runs)}:shortest=1,setparams=color_primaries=bt2020:color_trc=smpte2084:colorspace=bt2020nc:range=tv[o]"
            p = f"{tmp}/{len(parts)}.mp4"
            subprocess.run(cmd + ["-filter_complex", fc, "-map", "[o]"] + enc + [p], check=True); parts.append(p)
    open(tmp + "/list", "w").write("".join(f"file '{p}'\n" for p in parts)); os.makedirs(os.path.dirname(os.path.abspath(a.out)), exist_ok=True)
    subprocess.run(["ffmpeg", "-v", "error", "-y", "-f", "concat", "-safe", "0", "-i", tmp + "/list", "-c", "copy", "-movflags", "+faststart+write_colr", a.out], check=True)
print(subprocess.check_output(["ffprobe", "-v", "error", "-select_streams", "v:0", "-show_entries", "stream=codec_name,pix_fmt,color_transfer,width,height,duration", "-of", "csv=p=0", a.out], text=True))
