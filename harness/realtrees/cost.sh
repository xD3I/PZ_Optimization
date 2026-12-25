#!/usr/bin/env bash
# what they cost: cost.sh <label> <zoom> [run.sh args...]: a wood in view, realTrees on and off every 8 s of one run (harness/enhcost.py <run> --skip 3; the GPU's part: GpuSections "realTrees" in the console); MACHINE=flip|mac; KEY=realBushes for the bushes
cd "$(dirname "$0")/../.." || exit 1
L=$1 Z=$2; shift 2; K=${KEY:-realTrees}; M=${MACHINE:-desktop}
[ "$M" = mac ] && { R=(); G=(); } || { R=(--launcher direct --no-dashboard --no-mangohud --route-seconds "${SEC:-56}") G=(--prop gpuSections=true); }   # (the Mac's runner knows none of these, and its GPU timers cost a third of its frames)
exec harness/queue.sh submit run --machine "$M" --rebind --install opt --name real-trees --intent "${INTENT:-$K cost: a wood in view at zoom $Z, on and off in turns}" --progress "${PROGRESS:-cost}" --resource gpu --size 110 -- \
  --label "$L" --mode bench "${R[@]}" --flag "start=${START:-9300,12900}" --flag "zoom=$Z" --flag weather=clear --flag time_of_day=13 --flag wind=0.5 --flag zombies=off --flag route=S:1 --flag "speed=$(awk -v s="${SEC:-56}" 'BEGIN { printf "%.5f", 1 / s }')" --flag "live_set=$(python3 harness/enhcost.py schedule --start 6 --win 8 $K=true $K=true $K=true | tail -1)" \
   --prop enabled=true --prop uncappedFps=true --prop vrr=off --prop instrument=true "${G[@]}" --option vsync=false \
  --vmarg "-Dpzopt.userOptionsFile=/tmp/pzopt-rt-$L.ini" "$@"
