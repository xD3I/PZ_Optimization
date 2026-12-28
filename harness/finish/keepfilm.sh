#!/usr/bin/env bash
# Side by side film of devKeepFilm runs (left: the usual composite, right: the kept picture, the same frames), AV1 HDR.
# Usage (through the queue: harness/queue.sh submit cmd ...): harness/finish/keepfilm.sh <out.mp4> <run>=<title> [<run>=<title>...]
set -euo pipefail
cd "$(dirname "$0")/../.."
out=$1; shift
t=$(mktemp -d "${XDG_CACHE_HOME:-$HOME/.cache}/keepfilm.XXXX"); trap 'rm -rf "$t"' EXIT
i=0
for a in "$@"; do
  run=${a%%=*} title=${a#*=}
  ~/.cache/pzopt-gr-venv/bin/python harness/finish/keepfilm.py "$run" --out "$t/f.rgb" | tee "$t/log"
  read -r size fps < <(sed -n 's/^  film: \([0-9x]*\) rgb24, \([0-9.]*\) fps/\1 \2/p' "$t/log")
  # even size, the same for every part; the raw film is gone after each part
  ffmpeg -hide_banner -v error -y -f rawvideo -pix_fmt rgb24 -s "$size" -r "$fps" -i "$t/f.rgb" \
    -vf "fps=60,pad=ceil(iw/2)*2:ih+60:0:60:black,drawtext=text='$title':x=(w-tw)/2:y=8:fontsize=20:fontcolor=white,drawtext=text='released composite':x=w/4-tw/2:y=36:fontsize=18:fontcolor=white,drawtext=text='kept picture':x=3*w/4-tw/2:y=36:fontsize=18:fontcolor=white" \
    -c:v ffv1 -pix_fmt yuv444p -colorspace bt709 -color_primaries bt709 -color_trc bt709 "$t/p$i.mkv"
  rm "$t/f.rgb"; echo "file $t/p$i.mkv" >> "$t/list"; i=$((i + 1))
done
ffmpeg -hide_banner -v error -y -f concat -safe 0 -i "$t/list" -c copy "$t/all.mkv"
CQ=20 NOJPG=1 harness/encode-av1-hdr.sh "$t/all.mkv" "$out"
