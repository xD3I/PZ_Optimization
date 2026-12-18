#!/usr/bin/env bash
# The car comparison scene (pzopt.RunOverRig): the pilot drives east on KY-60 through groups of four standing zombies, recorded; the game's own vehicle hit.
#   harness/ragdoll-car.sh <label> [more run.sh args, e.g. --prop ragdollJoints=true --prop ragdollMuscles=true]        env: KMH (50), MACHINE (desktop)
set -euo pipefail
R="$(cd "$(dirname "$0")/.." && pwd)"; label="$1"; shift
exec "$R/harness/queue.sh" submit run --machine "${MACHINE:-desktop}" --rebind --install opt --resource visual-parity --size 100 \
  --intent "${INTENT:-the maintainer asked for a recorded test of cars hitting zombies with the old and the new ragdolls}" \
  --progress "${PROGRESS:-prototype approved by the maintainer; car test and sharper horde recordings asked for}" -- \
  --label "$label" --mode drive --launcher direct --no-dashboard --no-mangohud --record \
  --flag path=8010,11204.5/8290,11204.5 --flag "kmh=${KMH:-50}" --flag max_seconds=60 --flag avoid_zombies=false --flag run_over=8070,18,10 \
  --flag time_of_day=12 --flag weather=clear --flag zoom=0.75 --route-seconds 45 \
  --prop enabled=true --prop uncappedFps=true --prop vrr=off --option vsync=false "$@"
