#!/usr/bin/env bash
# hair_rig through the queue: run.sh <label> <zoom> <looks> [run.sh args...]   (looks: m:Messy,f:Long,m:Bald:Full,m:Messy::Base.Hat_BaseballCap)
# harness/realhair/sheet.py <run dir> <out.png> lays the pictures out, the game's hair above the cards
cd "$(dirname "$0")/../.." || exit 1
L=$1 Z=$2 K=$3; shift 3
n=$(tr ', ' '\n\n' <<<"$K" | grep -c .); f=${FACES:-SE,E,NW}; nf=$(tr ',' '\n' <<<"$f" | grep -c .)
S=$(awk "BEGIN{print int($n*(0.9+$nf*1.25)+4+${MORE:-0})}")
: > build/empty-options.ini
exec harness/queue.sh submit run --machine desktop --install opt --name real-hair --intent "${INTENT:-realHair: hair cards in the game beside its own hair, same spot and pose}" \
  --progress "${PROGRESS:-in-game look, first styles}" --resource visual-parity --size $((S + 45)) -- \
  --label "$L" --mode bench --launcher direct --no-dashboard --no-mangohud --flag "hair_rig=$K" --flag "hair_rig_faces=$f" --flag zombies=off --flag hide_ui=${HIDE_UI:-true} --flag weather=clear \
  --flag "zoom=$Z" --flag "start=${START:-8147,11507}" --flag route=S:1 --flag "speed=$(awk "BEGIN{print 1/($S+1)}")" --route-seconds "$S" --prop realHair=true --prop uncappedFps=true --prop vrr=off \
  --prop "devCapture=1,600,1,100,ram,crop=${CROP:-2110:500:900:900}" --option vsync=false --vmarg "-Dpzopt.userOptionsFile=$PWD/build/empty-options.ini" "$@"
