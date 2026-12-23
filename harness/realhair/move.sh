#!/usr/bin/env bash
# realHairPhysics in the game, filmed: move.sh <label> <looks> <winds, one a look> <seconds a look> [run.sh args...]: the player runs back and forth with a sharp turn at each end
cd "$(dirname "$0")/../.." || exit 1
L=$1 K=$2 W=$3 T=$4; shift 4; n=$(tr ', ' '\n\n' <<<"$K" | grep -c .); S=$(awk "BEGIN{print int($n*$T+2)}"); : > build/empty-options.ini
exec harness/queue.sh submit run --machine "${MACHINE:-desktop}" ${REBIND:+--rebind} --install opt --name real-hair --intent "${INTENT:-realHairPhysics: long hair on a running, turning player, filmed}" --progress "${PROGRESS:-build and 239 unit tests good; first look in the game}" \
  --resource visual-parity --size $((S + 45)) ${WAIT:+--wait} -- --label "$L" --mode bench --launcher direct --no-dashboard --no-mangohud --flag "hair_rig=$K" --flag "hair_rig_free=$T" --flag hair_rig_run=${RUN:-true} --flag "hair_rig_wind=$W" \
  --flag "explore=${EXPLORE-walk}" --flag "walk=${WALK:-8017,11241;8021,11241}" --flag "start=${START:-8019,11241}" --flag zombies=off --flag hide_ui=true --flag "weather=${WEATHER:-clear}" --flag "zoom=${ZOOM:-0.25}" --flag route=S:1 \
  --flag "speed=$(awk "BEGIN{print 1/($S+1)}")" --route-seconds "$S" --prop realHair=true --prop uncappedFps=true --prop vrr=off --prop "devCapture=1,$S,${FPS:-15},100,ram,crop=${CROP:-2110:500:900:900}" --option vsync=false \
  --vmarg "-Dpzopt.userOptionsFile=${OPTIONS:-$PWD/build/empty-options.ini}" "$@"
