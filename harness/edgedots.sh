#!/usr/bin/env bash
# Dotted-edge / relief-grain rig (Discord oll_ie, 2026-12-28): a lamp-lit room at a non-integer zoom, held camera, one game screenshot.
# usage: harness/edgedots.sh <label> <progress> [extra run.sh args...]
set -euo pipefail
here="$(cd "$(dirname "$0")/.." && pwd)"
label="$1"; progress="$2"; shift 2
exec "$here/harness/queue.sh" submit run --name "edge dots" --install opt --resource visual-parity,gpu \
  --intent "Discord report (oll_ie): dotted pixels along wall / door / furniture edges and rough grain on lamp-lit walls; which setting draws them" \
  --progress "$progress" --wait -- \
  --label "$label" --mode bench --flag route=S:1 --flag speed=0.05 --flag start=8152,11507 --flag zombies=off \
  --flag time_of_day=20 --flag torch=off --flag lights=on --flag weather=rain \
  --shot-at 2 --route-seconds 10 --no-dashboard --no-mangohud --prop overlay=false \
  --prop uncappedFps=true --prop vrr=off --option vsync=false \
  --vmarg -Dpzopt.userOptionsFile="$here/harness/lampshadow/empty-options.ini" "$@"
