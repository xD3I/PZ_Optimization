#!/usr/bin/env bash
# liquid_rig=waters through the queue: liquid-waters.sh <label> <start=x,y> <steps> [run.sh args...]  (liquidWaters, pzopt.LiquidWatersRig)
# STEP= seconds a step (8); FPS= pictures a second of the capture (1; 0: none, a cost run); MACHINE= desktop | flip; PZQ_SESSION from the caller
cd "$(dirname "$0")/.." || exit 1
L=$1 AT=$2 V=$3; shift 3
STEP=${STEP:-8} N=$(tr ',' '\n' <<< "$V" | wc -l); S=$(awk "BEGIN{print int($N*$STEP+4)}")
[ "${FPS:-1}" = 0 ] || set -- --prop "devCapture=1,$((S + 14)),${FPS:-1},${SCALE:-50},ram" "$@"
exec harness/queue.sh submit run --machine "${MACHINE:-flip}" --install opt --name "Blood and rain liquid system" --intent "${INTENT:-rivers, ponds and pools as liquid: look and cost against the stock water}" \
  --progress "${PROGRESS:-lab scenes done, first in-game pictures}" --resource visual-parity --size $((S + 45)) --wait -- \
  --label "$L" --mode bench --launcher direct --no-dashboard --no-mangohud --flag liquid_rig=waters --flag "waters_steps=$V" --flag "waters_step=$STEP" --flag zombies=off \
  --flag hide_ui=true --flag weather=clear --flag time_of_day=13 --flag "start=$AT" --flag route=S:1 --flag "speed=$(awk "BEGIN{print 1/($S+1)}")" --route-seconds "$S" --prop enabled=true --prop uncappedFps=true --prop instrument=true --prop gpuSections=true --prop vrr=off \
  --prop liquidBlood=true --prop liquidGround=true --prop liquidRain=full --prop liquidWaters=true \
  --option vsync=false --vmarg "-Dpzopt.userOptionsFile=${OPTIONS:-$PWD/build/empty-options.ini}" "$@"
