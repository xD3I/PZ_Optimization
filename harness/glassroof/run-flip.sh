#!/usr/bin/env bash
# Rain on windows seen through a roof (Discord ismaello, 2026-12-28): held camera beside the house with the skylights, one game screenshot.
# usage: harness/glassroof/run.sh <label> <progress> <x,y> [extra run.sh args...]
set -euo pipefail
here="$(cd "$(dirname "$0")/../.." && pwd)"
label="$1"; progress="$2"; at="$3"; shift 3
"$here/harness/queue.sh" submit run --machine flip --name "glass roof" --install opt --resource visual-parity \
  --intent "Discord report (ismaello): rain on windows shows through a tiled roof; reproduce at the reporter's house and find which pass draws it" \
  --progress "$progress" --wait -- \
  --label "$label" --mode bench --flag route=S:1 --flag speed=0.05 --flag start="$at" --flag zombies=off --flag zoom=1 \
  --flag time_of_day=14 --flag weather=storm \
  --shot-at 3 --route-seconds 10 --no-dashboard --no-mangohud --prop overlay=false \
  --prop uncappedFps=true --prop vrr=off --option vsync=false --prop instrument=true \
  --prop liquidRain=full --prop liquidGlass=true \
  --vmarg -Dpzopt.userOptionsFile="${OPTS:-$here/harness/lampshadow/empty-options.ini}" "$@" | tail -4
"$here/harness/queue.sh" rundir "$label"
