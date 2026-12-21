#!/bin/bash
# Side-by-side of two torch-caster recordings (pplShadowCasters=texels left, hybrid right), the torch sweeping the dark room
# (bench start=8147,11507 turn=30). Each panel: a 1:1 crop round the room of the 5120x2160 capture, aligned at each run's
# route start (pzopt-schedule.out). HDR end to end: AV1 10-bit PQ / BT.2020 like the captures; the JPG poster is tone-mapped.
# Env SHIFT_R=<s> moves the right panel's start (align.py finds it).
# usage: stitch-casters-sbs.sh <left run dir> <right run dir> <out.mp4> "<left label>" "<right label>" [crop w:h:x:y]
set -e
L=$1 R=$2 OUT=$3 LT=$4 RT=$5 CROP=${6:-1920:1080:1440:420}
DUR=${DUR:-24}
FONT=/usr/share/fonts/TTF/DejaVuSans-Bold.ttf
[ -f "$FONT" ] || FONT=$(fc-match -f '%{file}' 'DejaVu Sans:bold')
start() { # video time of the route start: route_start_epoch_ms - launch_epoch
   local rs le
   rs=$(grep -oE "route_start_epoch_ms=[0-9]+" "$1/pzopt-schedule.out" | cut -d= -f2)
   le=$(grep -oE "launch_epoch=[0-9]+" "$1/run.opts" | cut -d= -f2)
   python3 -c "print($rs / 1000.0 - $le)"
}
S0=$(start "$L")
S1=$(start "$R")
S1=$(python3 -c "print($S1 + ${SHIFT_R:-0})") # SHIFT_R: harness/greedy/align.py's shift (the recorders' start lags differ)
W=${CROP%%:*}
H=$(echo "$CROP" | cut -d: -f2)
echo "left from $S0 s, right from $S1 s, $DUR s, crop $CROP"
mkdir -p "$(dirname "$OUT")"
esc() { printf '%s' "$1" | sed "s/:/\\\\:/g; s/'/’/g"; }
ffmpeg -loglevel error -y \
  -ss "$S0" -t "$DUR" -i "$L/recording.mp4" -ss "$S1" -t "$DUR" -i "$R/recording.mp4" \
  -filter_complex "\
[0:v]format=yuv420p10le,crop=$CROP,drawbox=y=0:h=64:w=$W:color=black@0.75:t=fill,\
drawtext=fontfile=$FONT:fontsize=30:fontcolor=0xb4b4b8:x=20:y=16:text='$(esc "$LT")'[l];\
[1:v]format=yuv420p10le,crop=$CROP,drawbox=y=0:h=64:w=$W:color=black@0.75:t=fill,\
drawtext=fontfile=$FONT:fontsize=30:fontcolor=0xb4b4b8:x=20:y=16:text='$(esc "$RT")'[r];\
[l][r]hstack=inputs=2,drawbox=x=$((W - 2)):y=0:w=4:h=$H:color=black:t=fill,\
drawbox=y=$((H - 34)):h=34:w=$((W * 2)):color=black@0.75:t=fill,\
drawtext=fontfile=$FONT:fontsize=20:fontcolor=0x8a8a90:x=(w-text_w)/2:y=$((H - 28)):text='$(esc "Project Zomboid B42.23, per-pixel lighting, torch shadow map, 1:1 crop of 5120x2160, RTX 4090, uncapped, no Steam - PZ_Optimization 2026-12-21")',\
setparams=color_primaries=bt2020:color_trc=smpte2084:colorspace=bt2020nc:range=tv" \
  -c:v av1_nvenc -preset p7 -tune hq -rc vbr -cq 22 -b:v 0 -maxrate 100M -bufsize 200M \
  -pix_fmt p010le -color_primaries bt2020 -color_trc smpte2084 -colorspace bt2020nc -color_range tv \
  -movflags +faststart+write_colr -r 60 -an "$OUT"
ffmpeg -loglevel error -y -ss $((DUR / 2)) -i "$OUT" -frames:v 1 -vf "zscale=tin=smpte2084:pin=bt2020:min=bt2020nc:t=linear:npl=200,format=gbrpf32le,tonemap=hable,zscale=p=bt709:t=bt709:m=bt709,format=yuv420p" -q:v 2 "${OUT%.mp4}.jpg"
ls -la "$OUT" | awk '{print $5, $9}'
ffprobe -v error -show_entries format=duration:stream=width,height -of csv=p=0 "$OUT"
