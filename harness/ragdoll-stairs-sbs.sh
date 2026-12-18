#!/usr/bin/env bash
# Two ragdoll-stairs.sh recordings side by side (AV1 HDR), the same fall at the same moment: every round at normal speed, then the rounds of ROWS_SLOW at 0.4x.
#   harness/ragdoll-stairs-sbs.sh <out.mp4> <run dir, setting off> <run dir, setting on>        env: CROP, ROWS, ROWS_SLOW, SLOW, TAIL, TAIL_SLOW
# An encode: through the queue (harness/queue.sh submit media).
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"; out="$1"
CROP="${CROP:-1060:1000:460:0}" SYNC_CROP="${SYNC_CROP:-1060:1000:460:0}" PAD=1 ROWS="${ROWS:-0 1 2 3 4}" ROWS_SLOW="${ROWS_SLOW:-1 2 4}" STACK=hstack TAIL="${TAIL:-4 4 7.2 7.2 7.2}" TAIL_SLOW="${TAIL_SLOW:-3 6 6}" \
  exec "$here/ragdoll-sbs.sh" "$out" "The game=$2" "Ragdolls on stairs=$3"
