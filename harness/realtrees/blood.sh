#!/usr/bin/env bash
# blood thrown at a plant: blood.sh <label> <seconds> <begin of its sprite's name, or none> [run.sh args...]  START=x,y BLOW=vx,vy,pieces,times ZOOM=1 VAR=solver:film:surface[:rain:ground], a comma between the steps; harness/realtrees/shots.py turns the capture into pictures
cd "$(dirname "$0")/../.." || exit 1
L=$1 S=$2 P=$3; shift 3; W=(); [ "$P" != none ] && W=(--flag liquid_where=plant --flag "liquid_plant=$P")
OPTIONS=/tmp/pzopt-rt-$L.ini START=${START:-9300,12900} MACHINE=${MACHINE:-desktop} INTENT=${INTENT:-blood on the 3D plants: does it land, stay and run as it should} PROGRESS=${PROGRESS:-first looks} exec harness/liquid-run.sh "$L" "$S" "${VAR:-flip:film:aniso},stock" \
  --flag "zoom=${ZOOM:-0.5}" --flag "liquid_blow=${BLOW:-0,-1.7,5,3}" --flag "liquid_step=$((S - 12))" --flag "time_of_day=${HOUR:-13}" "${W[@]}" --prop liquidBlood=true --prop realTrees=true --prop realBushes=true --prop realCrops=true --prop realPlants=true --prop realGarden=true --prop realVines=true \
  --prop "devCapture=${CAP:-14,$((S - 10)),1,60}" "$@"
