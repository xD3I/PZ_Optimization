#!/usr/bin/env bash
# what the cards cost: cost.sh <label> <zoom> <zombies> [run.sh args...] : a standing crowd in view, realHair on and off every 2 s of one run (harness/gtab.py <run> reads it)
cd "$(dirname "$0")/../.." || exit 1
L=$1 Z=$2 N=$3; shift 3; : > build/empty-options.ini
exec harness/queue.sh submit run --machine desktop --install opt --name real-hair --intent "${INTENT:-realHair cost: $N zombies in view at zoom $Z, on and off in turns}" --progress "${PROGRESS:-4/4: cost}" --resource gpu --size 100 ${WAIT:+--wait} -- \
  --label "$L" --mode bench --launcher direct --no-dashboard --no-mangohud --flag "crowd=$N" --flag crowd_min=2 --flag "crowd_max=${R:-13}" --flag weather=clear --flag time_of_day=13 --flag "zoom=$Z" --flag "start=${START:-8170,11500}" \
  --flag route=S:1 --flag speed=0.02 --route-seconds "${SEC:-48}" --prop realHair=true --prop uncappedFps=true --prop vrr=off --prop gpuSections=true --prop devGtAlternate=2000 --prop devGtAlternateKeys=realHair --option vsync=false \
  --option tieredZombieUpdates=true --vmarg "-Dpzopt.userOptionsFile=$PWD/build/empty-options.ini" "$@"
