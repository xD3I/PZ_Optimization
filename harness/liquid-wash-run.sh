#!/usr/bin/env bash
# liquid_rig=wash through the queue (pzopt.LiquidWashRig): liquid-wash-run.sh <label> <seconds> <steps> [run.sh args...]
# The player in white is bloodied and washes with the game's own timed actions; `harness: wash:` lines say what lies where.
# Save and load: --keep-save on one run, --resume-from <run> with steps like stay,on:jacket on the next.
cd "$(dirname "$0")/.." || exit 1
L=$1 S=$2 V=$3; shift 3
M=${MACHINE:-desktop}; [[ $M == flip ]] && export PZQ_SESSION=10697f35-wash-flip || export PZQ_SESSION=10697f35-wash-desk
exec harness/queue.sh submit run --machine "${MACHINE:-desktop}" --install opt --name "Blood and rain liquid system" --wait \
  --intent "${INTENT:-does washing with the game actions take the liquid blood off body, clothes, bag and weapon}" \
  --progress "${PROGRESS:-washing written and unit tested, the in-game pass}" --resource visual-parity --size $((S + 45)) -- \
  --label "$L" --mode bench --launcher direct --no-dashboard --no-mangohud --flag liquid_rig=wash --flag "wash_steps=$V" --flag zombies=off \
  --flag hide_ui=true --flag weather=clear --flag time_of_day=12 --flag "start=${START:-8168,11502}" --flag "zoom=${ZOOM:-0.5}" --flag route=S:1 --flag "speed=$(awk "BEGIN{print 1/($S+1)}")" \
  --route-seconds "$S" --prop enabled=true --prop liquidBlood=true --prop liquidBodies=true --prop uncappedFps=true --prop instrument=true --prop vrr=off \
  --prop "devCapture=0,$((S + 5)),${FPS:-3},100,crop=${CROP:-2110:480:900:1000},ram" \
  --option vsync=false --vmarg "-Dpzopt.userOptionsFile=${OPTIONS:-$PWD/build/empty-options.ini}" "$@"
