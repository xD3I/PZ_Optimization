#!/usr/bin/env bash
# The pile scene (pzopt.RagdollPileRig): zombies shot one after another on one spot, then the lowest corpses are taken away; recorded up close on the open road west of Rosewood.
#   harness/ragdoll-pile.sh <label> [more run.sh args, e.g. --prop ragdollPile=true --prop ragdollJoints=true]        env: MACHINE (flip), N (12)
set -euo pipefail
R="$(cd "$(dirname "$0")/.." && pwd)"; label="$1"; shift
exec "$R/harness/queue.sh" submit run --machine "${MACHINE:-flip}" --rebind --install opt --resource visual-parity --size 130 \
  --intent "${INTENT:-ragdollPile: zombies shot on one spot lie on top of each other instead of inside each other}" \
  --progress "${PROGRESS:-the pile works in the offline physics rig, now the same in the game}" -- \
  --label "$label" --mode bench --launcher direct --no-dashboard --no-mangohud --record \
  --flag start=8030,11200 --flag time_of_day=12 --flag weather=clear --flag zoom=0.5 --flag "ragdoll_pile=${N:-12}" \
  --flag route=S:1 --flag speed=0.018 --route-seconds "${SECS:-48}" --prop enabled=true --prop uncappedFps=true --prop vrr=off --option vsync=false "$@"
