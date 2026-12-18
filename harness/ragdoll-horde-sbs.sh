#!/usr/bin/env bash
# Two horde-fight.sh recordings side by side (AV1 HDR), each cut around the player (the screen's centre) from the moment its horde is released. Two
# different fights: they share the scene, not the moments.
#   CROP=w:h:x:y of the recording (default for 1920x1080; 5120x2160: CROP=1900:2000:1610:80 BAR=84 FONT=40)
#   harness/ragdoll-horde-sbs.sh <out.mp4> <seconds> "<title>=<run dir>" "<title>=<run dir>"
set -euo pipefail
out="$1"; secs="$2"; shift 2; font="$(fc-match -f '%{file}' 'Martian Mono')"; args=(); fc=""; pads=""; i=0
for v in "$@"; do title="${v%%=*}"; run="${v#*=}"
  read -r a len < <(python3 -I - "$run" "${OFFSET:--1}" <<'PY'
import re, sys
r = sys.argv[1]; l = int(re.search(r"launch_epoch=(\d+)", open(r + "/run.opts").read())[1]); t = int(re.search(r"route_start_epoch_ms=(\d+)", open(r + "/pzopt-bench.out").read())[1])
s = float(re.search(r"^horde_spawn_s=([\d.]+)", open(r + "/pzopt-bench.out").read(), re.M)[1]); a = t / 1000 - l + s + float(sys.argv[2]); e = int(re.search(r"route_end_epoch_ms=(\d+)", open(r + "/pzopt-bench.out").read())[1])
print(a, e / 1000 - l - 0.5 - a) # never past the route's end: the game quits there and the recording goes on with the desktop
PY
)
  args+=(-ss "$a" -t "$(python3 -c "print(min($secs, $len))")" -i "$run/recording.mp4")
  fc+="[$i:v]crop=${CROP:-960:1000:480:40},setpts=PTS-STARTPTS,fps=60,tpad=stop_mode=clone:stop_duration=$secs,format=yuv420p10le,drawbox=0:0:iw:${BAR:-46}:black@0.75:fill,drawtext=fontfile=$font:text='$title':x=18:y=13:fontsize=${FONT:-20}:fontcolor=0x9A9A9A[v$i];"; pads+="[v$i]"; i=$((i+1)); total=$(python3 -c "print(max(${total:-0}, min($secs, $len)))"); done
mkdir -p "$(dirname "$out")"
ffmpeg -v error -y "${args[@]}" -filter_complex "${fc}${pads}hstack=inputs=$i:shortest=1,trim=duration=$total,setparams=color_primaries=bt2020:color_trc=smpte2084:colorspace=bt2020nc:range=tv[o]" -map '[o]' -an -c:v av1_nvenc -preset p7 -tune hq -rc vbr -cq "${CQ:-22}" -b:v 0 -maxrate 100M -bufsize 200M -pix_fmt p010le \
  -color_primaries bt2020 -color_trc smpte2084 -colorspace bt2020nc -color_range tv -movflags +faststart+write_colr "$out"
ffprobe -v error -select_streams v:0 -show_entries stream=codec_name,pix_fmt,color_transfer,width,height,duration -of csv=p=0 "$out"
