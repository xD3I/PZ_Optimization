#!/usr/bin/env bash
# The explosion comparison scene (pzopt.ExplosionRig): the game's pipe bomb in a crowd of 50, four times (standing, walking in, standing, walking in), recorded.
#   harness/ragdoll-explosion.sh <label> [more run.sh args, e.g. --prop ragdollJoints=true --prop ragdollMuscles=true]        env: MACHINE (desktop)
set -euo pipefail
R="$(cd "$(dirname "$0")/.." && pwd)"; label="$1"; shift
exec "$R/harness/queue.sh" submit run --machine "${MACHINE:-desktop}" --rebind --install opt --resource visual-parity --size 100 \
  --intent "${INTENT:-the maintainer asked for a recorded explosion in a horde with the old and the new ragdolls}" \
  --progress "${PROGRESS:-prototype approved by the maintainer; car and explosion tests and sharper horde recordings asked for}" -- \
  --label "$label" --mode bench --launcher direct --no-dashboard --no-mangohud --record \
  --flag start=8030,11200 --flag time_of_day=12 --flag weather=clear --flag zoom=0.75 --flag explosion=50,4 \
  --flag route=S:1 --flag speed=0.018 --route-seconds 56 --option maxActiveRagdolls=60 \
  --prop enabled=true --prop uncappedFps=true --prop vrr=off --option vsync=false "$@"
