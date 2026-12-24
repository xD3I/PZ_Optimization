#!/usr/bin/env bash
# the trees in the game: look.sh <label> <seconds> [run.sh args...]: the player stands in the wood at START (9300,12900), a picture a second to ~/Zomboid/pzopt-capture; ON=false for the pictures, OFF_AT=<s> models first and the pictures from then on; MACHINE=flip|mac; KEY=realBushes for the bushes
cd "$(dirname "$0")/../.." || exit 1
L=$1 S=$2; shift 2; M=${MACHINE:-desktop}
[ "$M" = mac ] && R=() || R=(--launcher direct --no-dashboard --no-mangohud --route-seconds "$S")   # (the Mac's runner knows none of these)
K=${KEY:-realTrees}; [ -n "$OFF_AT" ] && T=(--flag "live_set=$K=true@0,$K=false@$OFF_AT") || T=(--prop "$K=${ON:-true}")   # (a --prop pins it: live_set could not switch it off)
exec harness/queue.sh submit run --machine "$M" --rebind --install opt --name real-trees --intent "${INTENT:-realTrees: how the 3D trees look and move in the game}" --progress "${PROGRESS:-in-game check}" --resource gpu --size $((S + 45)) -- \
  --label "$L" --mode bench "${R[@]}" --flag "start=${START:-9300,12900}" --flag "zoom=${ZOOM:-1}" --flag route=S:1 --flag "speed=$(awk -v s="$S" 'BEGIN { printf "%.5f", 1 / s }')"  "${T[@]}" \
  --prop "devCapture=${CAP:-14,$((S - 8)),1,50}" --prop enabled=true --prop uncappedFps=true --prop vrr=off --option vsync=false --flag zombies=off --vmarg "-Dpzopt.userOptionsFile=/tmp/pzopt-rt-$L.ini" "$@"
