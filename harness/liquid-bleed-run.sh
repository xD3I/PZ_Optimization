#!/usr/bin/env bash
# Wounds and corpses that bleed (liquidBleeding) through the queue: liquid-bleed-run.sh <label> <seconds> <steps> [run.sh args...]
# Steps: pzopt.LiquidBleedRig (row, hurt, dead, kill, walk, lost, cut, bandage, drag, on, off, log). MACHINE=flip START=x,y OPTIONS=<file>
cd "$(dirname "$0")/.." || exit 1
L=$1 S=$2 V=$3; shift 3
E=$PWD/build/empty-options.ini; mkdir -p build; [[ -f $E ]] || : > "$E"
exec harness/queue.sh submit run --machine "${MACHINE:-flip}" --rebind --install opt --name "${NAME:-Discord message suggestions}" --intent "${INTENT:-bleeding zombies, player and corpses: look and cost}" \
  --progress "${PROGRESS:-built, checking in the game}" --resource visual-parity --size $((S + 45)) ${WAIT:+--wait} -- \
  --label "$L" --mode bench --launcher direct --no-dashboard --no-mangohud --flag liquid_rig=bleed --flag "bleed_steps=$V" --flag zombies=off \
  --flag hide_ui=true --flag weather=clear --flag "start=${START:-10675,9391}" --flag route=S:1 --flag "speed=$(awk "BEGIN{print 1/($S+1)}")" --route-seconds "$S" --prop enabled=true \
  --prop liquidBlood=true --prop liquidBodies=true --prop liquidBleeding=true --prop uncappedFps=true --prop instrument=true --prop gpuSections=true --prop vrr=off \
  --option vsync=false --vmarg -Ddebug=true --vmarg "-Dpzopt.userOptionsFile=${OPTIONS:-$E}" "$@"
