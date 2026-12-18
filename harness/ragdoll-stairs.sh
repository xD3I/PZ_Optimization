#!/usr/bin/env bash
# The stairs scene (pzopt.RagdollStairsRig): three flights of stairs built on the open road west of Rosewood, zombies shot, struck dead and knocked down on their
# top, middle and bottom steps at fixed times, recorded up close.
#   harness/ragdoll-stairs.sh <label> [more run.sh args, e.g. --prop ragdollStairs=true]        env: MACHINE (flip), ROUNDS (5)
# Queues one run from this checkout's build; the same arguments for every variant, only the ragdoll keys differ. Then harness/ragdoll-stairs-sbs.sh.
set -euo pipefail
R="$(cd "$(dirname "$0")/.." && pwd)"; label="$1"; shift
exec "$R/harness/queue.sh" submit run --machine "${MACHINE:-flip}" --rebind --install opt --resource visual-parity --size 120 \
  --intent "${INTENT:-ragdolls on stairs: the same 15 falls on three flights of stairs with another ragdoll setting, for the side-by-side video}" \
  --progress "${PROGRESS:-recording the variants, then the video and the report}" -- \
  --label "$label" --mode bench --launcher direct --no-dashboard --no-mangohud --record \
  --flag start=8030,11200 --flag time_of_day=12 --flag weather=clear --flag zoom=0.5 --flag ragdoll_stairs="${ROUNDS:-5}" \
  --flag route=S:1 --flag speed=0.015 --route-seconds 63 --prop enabled=true --prop uncappedFps=true --prop vrr=off --option vsync=false "$@"
