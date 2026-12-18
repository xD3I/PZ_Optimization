#!/usr/bin/env bash
# When a ragdolling zombie can be hit and looted (pzopt.RagdollTouch): one zombie after another shot within reach of the player, the game's own targeting
# code asked every frame whether a crowbar would find it. "touch end" lines in console.txt, ragdoll_touch= in pzopt-bench.out.
#   harness/ragdoll-touch.sh <label> [more run.sh args]
set -euo pipefail
R="$(cd "$(dirname "$0")/.." && pwd)"; label="$1"; shift
exec "$R/harness/queue.sh" submit run --machine "${MACHINE:-flip}" --rebind --install opt --resource visual-parity --size 170 \
  --intent "${INTENT:-maintainer asked: why a ragdolling zombie cannot be hit or looted for seconds}" \
  --progress "${PROGRESS:-probe written, first measurement}" -- \
  --label "$label" --mode bench --launcher direct --no-dashboard --no-mangohud --record \
  --flag start=8030,11200 --flag time_of_day=12 --flag weather=clear --flag zoom=0.5 --flag ragdoll_touch=10 \
  --flag route=S:1 --flag speed=0.009 --route-seconds 112 --prop enabled=true --prop uncappedFps=true --prop vrr=off --option vsync=false "$@"
