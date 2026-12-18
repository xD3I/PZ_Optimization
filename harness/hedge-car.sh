#!/usr/bin/env bash
# How much a hedge brakes a car: one row of low hedges across KY-60 at x=8040, then ten rows at 8054-8063; every frame's car position in pzopt-drivejitter.out.
#   harness/hedge-car.sh <label> [more run.sh args]        read with harness/hedgespeed.py      env: KMH (50), MACHINE (desktop), TILE (f_bushes_1_8)
set -euo pipefail
R="$(cd "$(dirname "$0")/.." && pwd)"; label="$1"; shift; T="${TILE:-f_bushes_1_8}"; tiles=""
for x in 8040 8054 8055 8056 8057 8058 8059 8060 8061 8062 8063; do for y in 11202 11203 11204 11205 11206 11207; do tiles+="${tiles:+/}$T@$x,$y"; done; done
exec "$R/harness/queue.sh" submit run --machine "${MACHINE:-desktop}" --rebind --install opt --resource game-thread --size 70 \
  --intent "${INTENT:-how much does a hedge slow a car at 60 and at 600 game updates a second}" --progress "${PROGRESS:-zombie braking fixed; measuring hedges before touching them}" -- \
  --label "$label" --mode drive --launcher direct --no-dashboard --no-mangohud --record \
  --flag path=8010,11204.5/8120,11204.5 --flag "kmh=${KMH:-50}" --flag max_seconds=40 --flag avoid_zombies=false --flag zombies=off --flag "place_tile=$tiles" \
  --flag time_of_day=12 --flag weather=clear --flag zoom=0.75 --route-seconds 22 \
  --prop enabled=true --prop uncappedFps=true --prop vrr=off --option vsync=false --prop devDriveJitter=true "$@"
