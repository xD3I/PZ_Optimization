#!/usr/bin/env bash
# runs one after another, each prints its log lines, GPU sections and a centre picture /tmp/<label>.png. usage: batch.sh "<label>|<progress>|<x,y>|<extra args, words>" ...
here="$(cd "$(dirname "$0")" && pwd)"; q="$here/../queue.sh"
for r in "$@"; do IFS='|' read -r l p at x <<<"$r"
  read -ra a <<<"$x"; "$here/run.sh" "$l" "$p" "$at" "${a[@]}" | tail -1; d=$("$q" rundir "$l")
  echo "== $l $d"; grep -o 'roof glass:[^|]*\|roof drips:.*\|liquid: off.*' "$d/console.txt" | tail -2; python3 "$here/cost.py" "$d" 'Glass|roofDrips|liquidSim|Particles'
  ffmpeg -v error -y -i "$d/shot-game.png" -vf "crop=2560:1440:1280:360,scale=1920:-1" "/tmp/$l.png"
done
