#!/usr/bin/env bash
# The ragdoll comparison scene (pzopt.RagdollRig): rows of zombies shot on fixed body parts at fixed times, recorded up close on the open road west of Rosewood.
#   harness/ragdoll-rig.sh <label> [more run.sh args, e.g. --prop ragdollJoints=true --prop ragdollMuscles=true]
# Queues one run from this checkout's build; the same arguments for every variant, only the ragdoll keys differ.
set -euo pipefail
R="$(cd "$(dirname "$0")/.." && pwd)"; label="$1"; shift
exec "$R/harness/queue.sh" submit run --machine "${MACHINE:-flip}" --rebind --install opt --resource visual-parity --size 110 \
  --intent "${INTENT:-ragdoll prototype: the same 24 shot zombies with another ragdoll setting, for the side-by-side video}" \
  --progress "${PROGRESS:-recording the variants, then the video and the report}" -- \
  --label "$label" --mode bench --launcher direct --no-dashboard --no-mangohud --record \
  --flag start=8030,11200 --flag time_of_day=12 --flag weather=clear --flag zoom=0.5 --flag ragdoll_rig=4 \
  --flag route=S:1 --flag speed=0.018 --route-seconds 55 --prop enabled=true --prop uncappedFps=true --prop vrr=off --option vsync=false "$@"
