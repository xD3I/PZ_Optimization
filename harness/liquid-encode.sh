#!/usr/bin/env bash
# A queue job: the clips of finished liquid_rig runs (liquid-encode.sh <label>...), then their raw frames go.
cd "$(dirname "$0")/.." || exit 1; rc=0
for x in "$@"; do
   R=$(ls -d harness/runs/$x-2* | tail -1); O=clips/$x; mkdir -p "$O"
   python3 harness/liquid-clips.py "$R" "$O" || { rc=1; continue; }
   v=$(grep -oE "liquid: variant \S+" "$R/console.txt" | sort -u | wc -l); want=$(((v ? v : 1) + 1)); have=$(find "$O" -name '*.mp4' -size +20k | wc -l)
   [ "$have" -ge "$want" ] && rm -v "$R/capture/frames.rgba" || { echo "$x: $have of $want clips, raw frames kept"; rc=1; }
done
exit $rc
