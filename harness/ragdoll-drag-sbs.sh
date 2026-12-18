#!/usr/bin/env bash
# Two ragdoll-drag.sh recordings side by side (AV1 HDR, normal speed): every drag from the moment the corpse is in the hands to a little after it is laid down, the same moment on both sides.
#   harness/ragdoll-drag-sbs.sh <out.mp4> "<title>=<run dir>" "<title>=<run dir>"        env: CROP=w:h:x:y (of the recording; the player stays in the middle), ROUNDS="0 1 2 3", SCALE=w:h a side
# Run it through `queue.sh submit media`.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"; out="$1"; shift; crop="${CROP:-900:810:510:135}"; scale="${SCALE:-960:864}"
font="$(fc-match -f '%{file}' 'Martian Mono')"; tmp=$(mktemp -d "$HOME/.cache/dragsbs.XXXX"); trap 'rm -rf "$tmp"' EXIT
i=0; for v in "$@"; do run="${v#*=}"; lag=$(python3 "$here/ragdoll-drag-sync.py" "$run"); l=$(sed -n 's/^launch_epoch=//p' "$run/run.opts"); echo "$run: recording offset $lag s"
  sed -n 's/.*ragdoll drag: \(start\|let go\) t=\([0-9]*\) round=\([0-9]*\).*/\1 \2 \3/p' "$run/console.txt" | awk -v l="$l" -v o="$lag" '{printf "%s %.3f %d\n", $1, $(NF-1)/1000-l+o, $NF}' > "$tmp/t$i"; i=$((i+1)); done
for r in ${ROUNDS:-0 1 2 3}; do args=(); fc=""; pads=""; i=0
  len=$(for k in 0 1; do awk -v r="$r" '$3==r&&$1=="start"{a=$2} $3==r&&$1=="let"{print $2-a+2.2}' "$tmp/t$k"; done | sort -n | head -1)
  for v in "$@"; do a=$(awk -v r="$r" '$3==r&&$1=="start"{print $2-0.5}' "$tmp/t$i")
    args+=(-ss "$a" -t "$len" -i "${v#*=}/recording.mp4")
    fc+="[$i:v]crop=$crop,scale=$scale:flags=lanczos,setpts=PTS-STARTPTS,fps=60,format=yuv420p10le,drawbox=0:0:iw:44:black@0.75:fill,drawtext=fontfile=$font:text='${v%%=*}':x=18:y=12:fontsize=20:fontcolor=0x9A9A9A[v$i];"; pads+="[v$i]"; i=$((i+1)); done
  ffmpeg -v error -y "${args[@]}" -filter_complex "${fc}${pads}hstack=inputs=2:shortest=1,setparams=color_primaries=bt2020:color_trc=smpte2084:colorspace=bt2020nc:range=tv[o]" -map '[o]' -an \
    -c:v av1_nvenc -preset p7 -tune hq -rc vbr -cq "${CQ:-20}" -b:v 0 -maxrate 100M -bufsize 200M -pix_fmt p010le -color_primaries bt2020 -color_trc smpte2084 -colorspace bt2020nc -color_range tv "$tmp/$r.mp4"
  echo "file '$tmp/$r.mp4'" >> "$tmp/list"; done
mkdir -p "$(dirname "$out")"
ffmpeg -v error -y -f concat -safe 0 -i "$tmp/list" -c copy -movflags +faststart+write_colr "$out"
ffprobe -v error -select_streams v:0 -show_entries stream=codec_name,pix_fmt,color_transfer,width,height,duration -of csv=p=0 "$out"
