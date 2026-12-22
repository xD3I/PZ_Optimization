#!/usr/bin/env bash
# liquid_rig through the queue: liquid-run.sh <label> <seconds> <variants> [run.sh args...]  (liquidBlood, pzopt.LiquidRig)
cd "$(dirname "$0")/.." || exit 1
L=$1 S=$2 V=$3; shift 3
exec harness/queue.sh submit run --machine "${MACHINE:-flip}" --rebind --install opt --name "Liquid physics" --intent "${INTENT:-liquid physics for blood and rain: look and cost of each variant}" \
  --progress "${PROGRESS:-variants implemented, comparing in game}" --resource visual-parity --size $((S + 45)) -- \
  --label "$L" --mode bench --launcher direct --no-dashboard --no-mangohud --flag liquid_rig=blood --flag "liquid_variants=$V" --flag zombies=off \
  --flag hide_ui=true --flag weather=clear --flag "start=${START:-8147,11507}" --flag route=S:1 --flag "speed=$(awk "BEGIN{print 1/($S+1)}")" --route-seconds "$S" --prop enabled=true --prop uncappedFps=true --prop instrument=true --prop gpuSections=true --prop vrr=off \
  --option vsync=false --vmarg "-Dpzopt.userOptionsFile=${OPTIONS:-$PWD/build/empty-options.ini}" "$@"
