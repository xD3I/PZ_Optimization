#!/usr/bin/env bash
# liquid_rig=clean through the queue (pzopt.LiquidCleanRig): liquid-clean-run.sh <label> <seconds> <steps> [run.sh args...]
# A corner of a room with a door, a window, a fridge and a player's wall is bloodied and cleaned with the game's own Clean Stains.
# Save and load: --keep-save on one run, --resume-from <run> --flag clean_at=x,y (the run's "the walls at") on the next.
cd "$(dirname "$0")/.." || exit 1
L=$1 S=$2 V=$3; shift 3
E=$PWD/build/empty-options.ini; mkdir -p build; [[ -f $E ]] || : > "$E"
export PZQ_SESSION=phys-clean-${MACHINE:-flip}
exec harness/queue.sh submit run --machine "${MACHINE:-flip}" --install opt --name "${NAME:-Liquid blood off walls}" --wait \
  --intent "${INTENT:-liquid blood on walls: is it offered and gone with the game own Clean Blood action}" \
  --progress "${PROGRESS:-rig written, reproducing}" --resource visual-parity --size $((S + 45)) --cap $((S + 80)) -- \
  --label "$L" --mode bench --launcher direct --no-dashboard --no-mangohud --flag liquid_rig=clean --flag "clean_steps=$V" --flag zombies=off \
  --flag hide_ui=true --flag weather=clear --flag time_of_day=12 --flag "start=${START:-8170,11500}" --flag "zoom=${ZOOM:-0.75}" --flag route=S:1 --flag "speed=$(awk "BEGIN{print 1/($S+1)}")" \
  --route-seconds "$S" --prop enabled=true --prop liquidBlood=true --prop uncappedFps=true --prop instrument=true --prop vrr=off \
  --prop "devCapture=0,$((S + 5)),${FPS:-1},${SCALE:-60},ram" \
  --option vsync=false --vmarg "-Dpzopt.userOptionsFile=$E" "$@"
