#!/usr/bin/env bash
# what the liquid on the 3D plants costs: wetcost.sh <label> dry|rain|blood <zoom> [run.sh args...]: the plants out of the liquid (devRealTrees=100) and in it, every 8 s of one run (harness/enhcost.py <run> --skip 3: "on" is WITHOUT it, so a negative number is its cost)
cd "$(dirname "$0")/../.." || exit 1
L=$1 W=$2 Z=$3; shift 3; A=(); T=clear; [ "$W" = rain ] && T=rain
[ "$W" = blood ] && A=(--flag liquid_rig=blood --flag liquid_where=here --flag "liquid_variants=$(printf 'flip:film:aniso,%.0s' 1 2 3 4 5 6)flip:film:aniso" --flag liquid_step=8 --flag liquid_blow=0,-1.7,5,3)
exec harness/queue.sh submit run --machine "${MACHINE:-desktop}" --rebind --install opt --name real-trees --intent "${INTENT:-what blood and rain on the 3D plants cost: $W, zoom $Z}" --progress "${PROGRESS:-cost}" --resource gpu --size 110 -- \
  --label "$L" --mode bench --launcher direct --no-dashboard --no-mangohud --route-seconds 58 --flag "start=${START:-9300,12900}" --flag "zoom=$Z" --flag "weather=$T" --flag time_of_day=13 --flag wind=0.5 --flag zombies=off --flag route=S:1 --flag speed=0.01724 \
  --flag "live_set=devRealTrees=0@0,devRealTrees=100@8,devRealTrees=0@16,devRealTrees=100@24,devRealTrees=0@32,devRealTrees=100@40,devRealTrees=0@48" "${A[@]}" --prop liquidBlood=true --prop liquidRain=full --prop liquidGround=true \
  --prop realTrees=true --prop realBushes=true --prop realCrops=true --prop realPlants=true --prop realGarden=true --prop realVines=true --prop enabled=true --prop uncappedFps=true --prop vrr=off --prop instrument=true --prop gpuSections=true --option vsync=false \
  --vmarg "-Dpzopt.userOptionsFile=/tmp/pzopt-rt-$L.ini" "$@"
