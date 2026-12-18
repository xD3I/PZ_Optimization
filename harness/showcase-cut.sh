#!/usr/bin/env bash
# One showcase clip from a run's recording, kept AV1 10-bit HDR (PQ / BT.2020) for Discord:
#   harness/showcase-cut.sh <recording.mp4> <out.mp4> <start s> <end s> [speed (1 = real time, 0.5 = half)] [width (2560)]
# speed 0.5 on a 120 fps recording plays every captured frame at 60 fps. CQ (30) sets the NVENC quality; MAXMB (45) re-encodes
# at a lower quality until the file fits (Discord's upload limit). CROP=w:h:x:y (in recording pixels) first.
set -euo pipefail
in="$1"; out="$2"; a="$3"; b="$4"; speed="${5:-1}"; w="${6:-2560}"
cq="${CQ:-30}"; max=$(( ${MAXMB:-45} * 1024 * 1024 ))
while :; do
  ffmpeg -v error -y -ss "$a" -to "$b" -i "$in" -an \
    -vf "${CROP:+crop=$CROP,}setpts=PTS/$speed,fps=60,scale=$w:-2:flags=lanczos,format=p010le" \
    -c:v av1_nvenc -preset p7 -tune hq -rc vbr -cq "$cq" -b:v 0 -g 120 \
    -color_primaries bt2020 -color_trc smpte2084 -colorspace bt2020nc -color_range tv \
    -movflags +faststart "$out"
  size=$(stat -c %s "$out")
  [[ $size -le $max || $cq -ge 50 ]] && break
  cq=$(( cq + 4 ))
done
echo "$out $(( size / 1024 / 1024 )) MB cq=$cq $(ffprobe -v error -show_entries format=duration -of csv=p=0 "$out") s"
