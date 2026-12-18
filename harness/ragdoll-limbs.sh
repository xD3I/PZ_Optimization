#!/usr/bin/env bash
# The torn-off limbs scene (pzopt.LimbRig): zombies shot in the legs, arms and head with a shotgun 1, 2 and 4 m away, a pipe bomb in a group of twenty, an axe, recorded up close.
#   harness/ragdoll-limbs.sh <label> [more run.sh args, e.g. --prop ragdollLimbs=true]     ROUNDS=1:leg,2:leg,4:leg,1:arm,bomb,axe,pistol,away   SECONDS_=70   MACHINE=flip
set -euo pipefail
R="$(cd "$(dirname "$0")/.." && pwd)"; label="$1"; shift
exec "$R/harness/queue.sh" submit run --machine "${MACHINE:-flip}" --rebind --install opt --resource visual-parity --size "$(( ${SECONDS_:-60} + 90 ))" \
  --intent "${INTENT:-torn-off limbs: the same zombies killed on their limbs, with and without ragdollLimbs}" \
  --progress "${PROGRESS:-first looks in the game, then tuning, the side-by-side video and the report}" -- \
  --label "$label" --mode bench --launcher direct --no-dashboard --no-mangohud --record \
  --flag start=8030,11200 --flag time_of_day=12 --flag weather=clear --flag "zoom=${ZOOM:-0.5}" --flag "limb_rig=${ROUNDS:-1:leg,2:leg,4:leg,1:arm,bomb,axe}" \
  --flag route=S:1 --flag "speed=$(python3 -c "print(round(1/${SECONDS_:-60}, 5))")" --route-seconds "${SECONDS_:-60}" --option maxActiveRagdolls=60 --prop enabled=true --prop uncappedFps=true --prop vrr=off --option vsync=false \
  --prop ragdollJoints=true --prop ragdollMuscles=true --prop ragdollSolid=true --prop ragdollForce=true --prop ragdollSettle=true --prop devRagdollSolid=true "$@"
