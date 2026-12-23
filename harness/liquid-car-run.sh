#!/usr/bin/env bash
# Vehicles in the liquid (liquidCars) through the queue: liquid-car-run.sh <label> <seconds> [run.sh args...]
# Cars are parked round the player (car_rig), wounds fly at the nearest one (liquid_where=car). OPTIONS=<ini>: the run's own options file
# (live_set keys go there). BUILD=1: this checkout is built and installed in the same job, before the run.
cd "$(dirname "$0")/.." || exit 1
L=$1 S=$2; shift 2
A=(--label "$L" --mode bench --launcher direct --no-dashboard --no-mangohud --flag liquid_rig=blood --flag "liquid_variants=${V:-flip:film:aniso}" --flag "liquid_step=${STEP:-$S}"
  --flag liquid_where=car --flag "car_rig=${CARS:-3}" --flag "car_rig_r=${R:-5}" --flag car_rig_at=0.5 --flag zombies=off --flag hide_ui=true
  --flag "weather=${WEATHER:-clear}" --flag "time_of_day=${HOUR:-13}" --flag "zoom=${ZOOM:-0.5}" --flag "start=${START:-8170,11500}" --flag route=S:1 --flag "speed=$(awk "BEGIN{print 1/($S+1)}")"
  --route-seconds "$S" --prop enabled=true --prop liquidBlood=true --prop liquidCars=true --prop uncappedFps=true --prop instrument=true --prop vrr=off
  --option vsync=false --vmarg "-Dpzopt.userOptionsFile=${OPTIONS:-$PWD/build/empty-options.ini}" "$@")
Q=(--install opt --name "Real blood feature for cars" --wait --intent "${INTENT:-blood and rain on vehicles: does it land, run, drip and wash as it should}"
  --progress "${PROGRESS:-built and unit tested, the in-game pass}")
if [[ ${BUILD:-0} == 1 ]]; then
  exec harness/queue.sh submit cmd --machine desktop --label "$L" "${Q[@]}" --size $((S + 85)) -- bash -c 'scripts/build.sh && scripts/pzopt.sh uninstall && scripts/pzopt.sh install && exec harness/run.sh "$@"' run "${A[@]}"
fi
exec harness/queue.sh submit run --machine "${MACHINE:-desktop}" "${Q[@]}" --resource visual-parity --size $((S + 60)) -- "${A[@]}"
