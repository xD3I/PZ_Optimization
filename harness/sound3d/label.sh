#!/usr/bin/env bash
# A devSound3dAlternate run with the engine that is playing, and the place of a sound_scene run, named on screen (AV1 HDR, the sound untouched).
# label.sh <run dir> <out.mp4> [from second] [to second]
set -euo pipefail
R="$1"; out="$2"; a="${3:-12}"; b="${4:-}"; v="$R/recording.mp4"
filter=$(python3 -I - "$R" <<'PY'
import os, re, subprocess, sys
R = sys.argv[1]; v = R + "/recording.mp4"
dur = float(subprocess.run(["ffprobe","-v","error","-show_entries","format=duration","-of","csv=p=0",v],capture_output=True,text=True).stdout)
t0 = os.stat(v).st_mtime - dur; log = open(R + "/console.txt", errors="replace").read()
font = subprocess.run(["fc-match","-f","%{file}","sans:bold"],capture_output=True,text=True).stdout
f = ["scale=2560:-2:flags=lanczos"]
def text(list_, y, size, box):
    for k, (n, t) in enumerate(list_):
        e = list_[k + 1][1] if k + 1 < len(list_) else dur
        f.append(f"drawtext=fontfile={font}:text='{n}':x=(w-tw)/2:y={y}:fontsize={size}:fontcolor=0x969696:box=1:boxborderw=20:boxcolor={box(n)}:enable='between(t,{t:.3f},{e:.3f})'")
text([("3D SOUND" if m[1] == "3d" else "GAME SOUND", int(m[2]) / 1000 - t0) for m in re.finditer(r"turn (game|3d) epoch_ms=(\d+)", log)], 90, 64, lambda n: "0x1f6f3a" if n[0] == "3" else "0x202020")
text([(m[1], int(m[2]) / 1000 - t0) for m in re.finditer(r"sound scene: ([A-Z ,]+) epoch_ms=(\d+)", log)], 210, 48, lambda n: "0x202020")
print(",".join(f))
PY
)
ffmpeg -v error -y -i "$v" -ss "$a" ${b:+-to "$b"} -vf "$filter,format=p010le" -c:v av1_nvenc -preset p6 -cq 28 -b:v 0 -color_primaries bt2020 -color_trc smpte2084 -colorspace bt2020nc -c:a copy "$out"
