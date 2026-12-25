#!/usr/bin/env bash
# liquid_tracks= through the queue: liquid-tracks.sh <label> <seconds> <start=x,y> [run.sh args...]  (liquidTracks, pzopt.LiquidTracksRig)
# FPS= pictures a second of the capture (1; 0: none, a cost run); SCALE= percent; MACHINE= desktop | flip; LIVE=liquidTracks=true@0,liquidTracks=false@20,... in place of the key's pin (with an OPTIONS= file of its own); PZQ_SESSION from the caller
cd "$(dirname "$0")/.." || exit 1
L=$1 S=$2 AT=$3; shift 3
[ "${FPS:-1}" = 0 ] || set -- --prop "devCapture=1,$((S + 12)),${FPS:-1},${SCALE:-60},ram" "$@"
T=(--prop liquidTracks=true); [ -z "${LIVE:-}" ] || T=(--flag "live_set=$LIVE")
exec harness/queue.sh submit run --machine "${MACHINE:-flip}" --install opt --name "Discord message suggestions" --intent "${INTENT:-bloody footprints and tyre tracks: the pictures that say whether they look right in the game}" \
  --progress "${PROGRESS:-lab scenes done, first in-game pictures}" --resource "${RES:-visual-parity}" --size $((S + 45)) --wait -- \
  --label "$L" --mode "${MODE:-bench}" --launcher direct --no-dashboard --no-mangohud --flag hide_ui=true --flag time_of_day=13 --flag see_all=true --flag "start=$AT" \
  --route-seconds "$S" --prop enabled=true --prop uncappedFps=true --prop instrument=true --prop gpuSections=true --prop vrr=off --prop liquidBlood=true "${T[@]}" \
  --option vsync=false --vmarg "-Dpzopt.userOptionsFile=${OPTIONS:-$PWD/build/empty-options.ini}" "$@"
