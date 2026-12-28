#!/usr/bin/env bash
# Rain in the corners: held camera in the open, the presented frames read back (devCapture); map.py turns their frame-to-frame change into a map.
# usage: harness/raincorners/run.sh <label> <zoom> <progress> [extra run.sh args...]
set -euo pipefail
here="$(cd "$(dirname "$0")/../.." && pwd)"
label="$1"; zoom="$2"; progress="$3"; shift 3
exec "$here/harness/queue.sh" submit run --name "rain corners" --install opt --resource visual-parity,gpu \
  --intent "Maintainer report: the liquid rain is missing in the corners of the screen; where it falls, by zoom" \
  --progress "$progress" --wait -- \
  --label "$label" --mode bench --flag route=S:1 --flag speed=0.05 --flag start=8116,11200 --flag zombies=off \
  --flag time_of_day=13 --flag weather=storm --flag zoom="$zoom" \
  --shot-at 3 --route-seconds 10 --no-dashboard --no-mangohud --prop overlay=false \
  --prop uncappedFps=true --prop vrr=off --option vsync=false --prop devCapture=8,2,15,50 \
  --vmarg -Dpzopt.userOptionsFile="$here/harness/lampshadow/empty-options.ini" "$@"
