#!/usr/bin/env python3
"""Two runs of one route, the game's sound and the engine's, in one video: each part of the route first with the one, then with the other, named on screen.
   ab.py <stock run> <3D run> <out.mp4> [seconds a part (12.5)] [seconds of route (25)]   Runs of `--record --record-audio game`; AV1 HDR, opus, fits MAXMB (45)."""
import os, re, subprocess, sys
runs, out = sys.argv[1:3], sys.argv[3]
part = float(sys.argv[4]) if len(sys.argv) > 4 else 12.5
total = float(sys.argv[5]) if len(sys.argv) > 5 else 25.0
W, cap = os.environ.get("WIDTH", "2560"), float(os.environ.get("MAXMB", "45")) * 1048576
font = subprocess.run(["fc-match", "-f", "%{file}", "Martian Mono:bold"], capture_output=True, text=True).stdout
def probe(v): return float(subprocess.run(["ffprobe", "-v", "error", "-show_entries", "format=duration", "-of", "csv=p=0", v], capture_output=True, text=True).stdout)
def start(R):  # the route's first second in the recording (its end is the file's time stamp)
    v = R + "/recording.mp4"
    m = re.search(r"route_start_epoch_ms\D+(\d+)", open(R + "/pzopt-schedule.out").read())
    return int(m[1]) / 1000 - (os.stat(v).st_mtime - probe(v))
at = [start(r) for r in runs]
print("route starts at", [f"{x:.2f}" for x in at])
args, f, n = [], [], 0
for k in range(round(total / part)):
    for i, name in enumerate(("STOCK GAME", "3D SOUND")):
        a = at[i] + k * part
        args += ["-ss", f"{a:.3f}", "-t", f"{part:.3f}", "-i", runs[i] + "/recording.mp4"]
        fg, bg = ("0x969696", "0x101010") if i == 0 else ("0x101010", "0x969696")  # 0x96 in PQ: the white of a normal picture
        f.append(f"[{n}:v]fps=60,scale={W}:-2:flags=lanczos,setsar=1,drawtext=fontfile={font}:text='{name}':x=(w-tw)/2:y=h*0.06:fontsize=h*0.065:fontcolor={fg}:box=1:boxborderw=24:boxcolor={bg},"
                 f"drawtext=fontfile={font}:text='WEAR HEADPHONES':x=(w-tw)/2:y=h*0.06+h*0.065+60:fontsize=h*0.022:fontcolor=0x969696:box=1:boxborderw=12:boxcolor=0x101010,format=p010le,setpts=PTS-STARTPTS[v{n}]")
        f.append(f"[{n}:a]aresample=48000,asetpts=PTS-STARTPTS,apad,atrim=0:{part:.3f},afade=t=in:d=0.05,afade=t=out:st={part - 0.05:.3f}:d=0.05[a{n}]")
        n += 1
f.append("".join(f"[v{i}][a{i}]" for i in range(n)) + f"concat=n={n}:v=1:a=1[v][a]")
cq = 32
while True:
    subprocess.run(["ffmpeg", "-v", "error", "-y", *args, "-filter_complex", ";".join(f), "-map", "[v]", "-map", "[a]", "-c:v", "av1_nvenc", "-preset", "p7", "-tune", "hq", "-rc", "vbr", "-cq", str(cq), "-b:v", "0", "-g", "120",
                    "-color_primaries", "bt2020", "-color_trc", "smpte2084", "-colorspace", "bt2020nc", "-color_range", "tv", "-c:a", "libopus", "-b:a", "256k", "-ac", "2", "-movflags", "+faststart", out], check=True)
    size = os.path.getsize(out)
    if size <= cap or cq >= 56: break
    cq += 4
print(out, f"{size / 1048576:.1f} MB, cq {cq}, {probe(out):.1f} s")
