#!/usr/bin/env bash
# Two or more ragdoll-rig.sh recordings above each other (AV1 HDR; STACK=hstack: side by side), the same shot at the same moment: the three standing rows of
# zombies at normal speed, then again at SLOW (0.4) speed. Each recording's start is found from its own motion (ragdoll-sync.py).
#   harness/ragdoll-sbs.sh <out.mp4> "<title>=<run dir>" ...        env: CROP=w:h:x:y (of 1920x1080), SLOW, ROWS="0 1 2", STACK, TAIL / TAIL_SLOW (s kept after the last shot; one value, or one a row), ROWS_SLOW, BAR=1 (the title above the picture), SYNC_CROP, LABELS=1 (melee rig: the blow after the title)
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"; out="$1"; shift; crop="${CROP:-1700:600:110:430}"; slow="${SLOW:-0.4}"; n=$#
font="$(fc-match -f '%{file}' 'Martian Mono')"; tmp=$(mktemp -d "$HOME/.cache/ragsbs.XXXX"); trap 'rm -rf "$tmp"' EXIT
i=0; for v in "$@"; do run="${v#*=}"; lag=$(python3 "$here/ragdoll-sync.py" "$run" --crop "${SYNC_CROP:-$crop}"); l=$(sed -n 's/^launch_epoch=//p' "$run/run.opts"); echo "$run: recording offset $lag s"
  sed -nE 's/.*ragdoll (rig: shot|stairs: felled|melee: struck) t=([0-9]*) (row|round)=([0-9]*).*/\2 \4/p' "$run/console.txt" | awk -v l="$l" -v o="$lag" '{printf "%.3f %d\n", $1/1000-l+o, $2}' > "$tmp/t$i"; i=$((i+1)); done
for pass in 1 "$slow"; do read -ra tails <<< "$([[ $pass == 1 ]] && echo "${TAIL:-3}" || echo "${TAIL_SLOW:-1.8}")"
  rows="${ROWS:-0 1 2}"; [[ $pass == 1 ]] || rows="${ROWS_SLOW:-$rows}"; k=0
  for r in $rows; do tail="${tails[k]:-${tails[-1]}}"; k=$((k+1)); args=(); fc=""; pads=""; i=0
    for v in "$@"; do a=$(awk -v r="$r" '$2==r{print $1-0.7; exit}' "$tmp/t$i"); b=$(awk -v r="$r" '$2==r{t=$1} END{print t}' "$tmp/t$i")
      args+=(-ss "$a" -t "$(awk -v a="$a" -v b="$b" -v t="$tail" 'BEGIN{print b-a+t}')" -i "${v#*=}/recording.mp4")
      note=""; [[ $pass == 1 ]] || note="   ${pass}x speed"
      # LABELS=1: the blow of the row after the title, from the melee rig's console line (weapon, how many, what it does, from where)
      desc=""; [[ -z ${LABELS:-} ]] || desc="   $(sed -nE "s/.*melee: struck t=[0-9]* round=$r i=0 station [^:]*: ([^,]*, [^,]*),.*/\1/p" "${v#*=}/console.txt" | head -1)"
      printf '%s' "${v%%=*}$desc$note" > "$tmp/label-$pass-$r-$i"
      fc+="[$i:v]crop=$crop${PAD:+,pad=iw:ih+${BAR:-44}:0:${BAR:-44}},setpts=(PTS-STARTPTS)/$pass,fps=60,format=yuv420p10le,drawbox=0:0:iw:${BAR:-44}:black@0.75:fill,drawtext=fontfile=$font:textfile=$tmp/label-$pass-$r-$i:x=18:y=12:fontsize=${FONT:-20}:fontcolor=0x9A9A9A[v$i];"; pads+="[v$i]"; i=$((i+1)); done
    ffmpeg -v error -y "${args[@]}" -filter_complex "${fc}${pads}${STACK:-vstack}=inputs=$n:shortest=1,setparams=color_primaries=bt2020:color_trc=smpte2084:colorspace=bt2020nc:range=tv[o]" -map '[o]' -an \
      -c:v av1_nvenc -preset p7 -tune hq -rc vbr -cq "${CQ:-20}" -b:v 0 -maxrate 100M -bufsize 200M -pix_fmt p010le -color_primaries bt2020 -color_trc smpte2084 -colorspace bt2020nc -color_range tv "$tmp/$pass-$r.mp4"
    echo "file '$tmp/$pass-$r.mp4'" >> "$tmp/list"; done; done
mkdir -p "$(dirname "$out")"
ffmpeg -v error -y -f concat -safe 0 -i "$tmp/list" -c copy -movflags +faststart+write_colr "$out"
ffprobe -v error -select_streams v:0 -show_entries stream=codec_name,pix_fmt,color_transfer,width,height,duration -of csv=p=0 "$out"
