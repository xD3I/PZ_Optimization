#!/usr/bin/env bash
# The cost of the visual Enhancements on the uncapped path drives (2026-12-27, docs/brief-cheap-effects.md): one job a variant.
# Usage: harness/finish/effects.sh <suffix> <route: hw|sh|rs|night|storm|spin|zoom|walk|hold> "<intent>" "<progress>" <variant>[+key=value...]...
# A variant is a file ~/.cache/pzopt-cheap/<name>.ini (def = empty, all = every Enhancement but HDR); +key=value adds a --prop.
# Labels: ce-<route>-<variant>-<suffix>. EXTRA="..." = more run.sh arguments (split at spaces).
set -euo pipefail
cd "$(dirname "$0")/../.."
suf=$1; route=$2; why=$3; prog=$4; shift 4
case $route in
  hw) R=(--mode drive --flag path=8010,11204.5/9210,11204.5) ;;
  sh) R=(--mode drive --flag path=8010,11204.5/8450,11204.5) ;; # picture checks: a third of the highway drive
  rs) R=(--mode drive --flag path=8010,11204.5/8106,11204.5/8106,11965.5) ;;
  night) R=(--preset night-torch --flag zoom=1) ;;
  storm) R=(--preset storm) ;;
  spin) R=(--mode bench --flag route=S:450 --flag turn=90 --flag zoom=max --route-seconds 25) ;;
  zoom) R=(--mode bench --flag route=S:450 --flag zoom=0.25 --flag zoom_cycle=3 --flag zoom_span=9 --flag zoom_jump=true) ;;
  walk) R=(--mode bench --flag start=8100,11600 --flag route=S:60 --flag speed=3 --flag zoom=${ZOOM:-1} --flag zombies=off --route-seconds 25) ;; # a town street on foot
  hold) R=(--mode bench --flag start=${START:-8100,11600} --flag route=S:${WALK:-1} --flag speed=1 --flag hold=${HOLD:-20} --flag zoom=${ZOOM:-1} --flag zombies=off --route-seconds 1 --record) ;; # standing still, recorded: harness/flicker.py
esac
[[ $route == hw || $route == sh || $route == rs ]] && R+=(--flag kmh=120 --flag zoom=max --route-seconds 60)
for v in "$@"; do
  IFS=+ read -ra p <<< "$v"
  props=(); tag=${p[0]}
  for kv in "${p[@]:1}"; do props+=(--prop "$kv"); done
  [[ ${#p[@]} -gt 1 ]] && tag+=${TAG:-x}
  harness/queue.sh submit run --install opt --intent "$why ($route, $v)" --progress "$prog" --resource gpu,render-thread -- \
    --label "ce-$route-$tag-$suf" --launcher direct "${R[@]}" \
    --prop uncappedFps=true --prop vrr=off --option vsync=false --option uiRenderOffscreen=true --prop instrument=true --no-mangohud --no-dashboard \
    --vmarg "-Dpzopt.userOptionsFile=$HOME/.cache/pzopt-cheap/${p[0]}.ini" "${props[@]}" ${EXTRA:-} | grep -E '^job|^queue' || true
done
