#!/usr/bin/env python3
"""Side-by-side video (AV1 HDR) of ragdoll-car.sh / ragdoll-explosion.sh recordings: every car hit (first hit of a group) or blast both runs have, lined up on
its logged time, at normal speed and then slowed. The recording's start is its file time minus its length.
usage: ragdoll-events-sbs.py <out.mp4> car|explosion|limbs "<title>=<run dir>" ... [--crop w:h:x:y] [--pre 1] [--len 4] [--slow 0.35] [--slow-len 1.8] [--max 6] [--stack hstack|vstack] [--cq 22]
Run it through `harness/queue.sh submit media`, never beside a game run."""
import argparse, os, re, subprocess, tempfile
ap = argparse.ArgumentParser(); ap.add_argument("out"); ap.add_argument("kind", choices=["car", "explosion", "limbs"]); ap.add_argument("runs", nargs="+")
for k, d in (("--crop", None), ("--stack", "hstack")): ap.add_argument(k, default=d)
for k, d in (("--pre", 1.0), ("--len", 4.0), ("--slow", 0.35), ("--slow-len", 1.8)): ap.add_argument(k, type=float, default=d)
ap.add_argument("--max", type=int, default=6); ap.add_argument("--cq", type=int, default=22); a = ap.parse_args()
crop = a.crop or ("2160:1300:1480:430" if a.kind == "car" else "2300:1500:1300:560")
pat = {"car": r"run over: hit t=(\d+) group=(\d+)", "explosion": r"explosion: blast t=(\d+) round=(\d+)", "limbs": r"limb rig: kill t=(\d+) round=(\d+)"}[a.kind]
font = subprocess.check_output(["fc-match", "-f", "%{file}", "Martian Mono"], text=True); runs = []
for r in a.runs:
    title, d = r.split("=", 1); f = d + "/recording.mp4"
    start = os.stat(f).st_mtime - float(subprocess.check_output(["ffprobe", "-v", "error", "-show_entries", "format=duration", "-of", "csv=p=0", f]))
    ev = {}
    for t, k in re.findall(pat, open(d + "/console.txt", errors="replace").read()): ev.setdefault(int(k), int(t) / 1000 - start)
    end = int(re.search(r"route_end_epoch_ms=(\d+)", open(d + "/pzopt-bench.out").read())[1]) / 1000 - start - 0.3
    ev = {k: v for k, v in ev.items() if v + max(a.len, a.slow_len) < end} # past the route's end the recording shows the desktop
    runs.append((title, f, ev)); print(title, {k: round(v, 2) for k, v in ev.items()})
keys = [k for k in sorted(runs[0][2]) if all(k in r[2] for r in runs)][:a.max]
enc = "-an -c:v av1_nvenc -preset p7 -tune hq -rc vbr -cq {} -b:v 0 -maxrate 120M -bufsize 240M -pix_fmt p010le -color_primaries bt2020 -color_trc smpte2084 -colorspace bt2020nc -color_range tv".format(a.cq).split()
with tempfile.TemporaryDirectory(dir=os.path.expanduser("~/.cache")) as tmp:
    parts = []
    for speed, length in ((1.0, a.len), (a.slow, a.slow_len)):
        for k in keys:
            cmd, fc = ["ffmpeg", "-v", "error", "-y"], ""
            for i, (title, f, ev) in enumerate(runs):
                pre = a.pre if speed == 1 else 0.25
                cmd += ["-ss", f"{ev[k] - pre:.3f}", "-t", f"{length + pre:.3f}", "-i", f]; note = "" if speed == 1 else f"   {speed:g}x speed"
                fc += f"[{i}:v]crop={crop},setpts=(PTS-STARTPTS)/{speed},fps=60,format=yuv420p10le,drawbox=0:0:iw:84:black@0.75:fill,drawtext=fontfile={font}:text='{title}{note}':x=32:y=22:fontsize=38:fontcolor=0x9A9A9A[v{i}];"
            fc += "".join(f"[v{i}]" for i in range(len(runs))) + f"{a.stack}=inputs={len(runs)}:shortest=1,setparams=color_primaries=bt2020:color_trc=smpte2084:colorspace=bt2020nc:range=tv[o]"
            p = f"{tmp}/{len(parts)}.mp4"; subprocess.run(cmd + ["-filter_complex", fc, "-map", "[o]"] + enc + [p], check=True); parts.append(p)
    open(tmp + "/list", "w").write("".join(f"file '{p}'\n" for p in parts)); os.makedirs(os.path.dirname(os.path.abspath(a.out)), exist_ok=True)
    subprocess.run(["ffmpeg", "-v", "error", "-y", "-f", "concat", "-safe", "0", "-i", tmp + "/list", "-c", "copy", "-movflags", "+faststart+write_colr", a.out], check=True)
print(subprocess.check_output(["ffprobe", "-v", "error", "-select_streams", "v:0", "-show_entries", "stream=codec_name,pix_fmt,color_transfer,width,height,duration", "-of", "csv=p=0", a.out], text=True))
