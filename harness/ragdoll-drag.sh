#!/usr/bin/env bash
# The corpse drag scene (pzopt.RagdollDragRig): the player picks up a corpse at each end, on its back and on its front, drags it along the same path and lays it down, recorded up close on the open road west of Rosewood.
#   harness/ragdoll-drag.sh <label> [more run.sh args, e.g. --prop ragdollDrag=true, --flag ragdoll_drag=head-back, --flag ragdoll_drag_end=abort]
# Queues one run from this checkout's build; the same arguments for both sides of a comparison, only the ragdoll key differs.
set -euo pipefail
R="$(cd "$(dirname "$0")/.." && pwd)"; label="$1"; shift
exec "$R/harness/queue.sh" submit run --machine "${MACHINE:-flip}" --rebind --install opt --resource visual-parity --size 110 ${NAME:+--name "$NAME"} \
  --intent "${INTENT:-dragged corpse as a ragdoll: the same four drags with the setting off or on, for the side-by-side video}" \
  --progress "${PROGRESS:-recording both sides, then the video and the report}" -- \
  --label "$label" --mode bench --launcher direct --no-dashboard --no-mangohud --record \
  --flag start=8030,11200 --flag time_of_day=12 --flag weather=clear --flag zoom=0.5 --flag ragdoll_drag=head-back,legs-front,head-front,legs-back \
  --flag route=S:1 --flag speed=0.016 --route-seconds 64 --prop enabled=true --prop uncappedFps=true --prop vrr=off --option vsync=false "$@"
