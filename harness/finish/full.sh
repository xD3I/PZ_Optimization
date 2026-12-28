#!/usr/bin/env bash
# One job of the full-effects work (docs/brief-full-effects.md): the kept picture with every visual setting on.
# Usage: harness/finish/full.sh <label> <route: hw|town|storm|night|walk|lawn|zoom> <settings: full|own|none|...> <off|on|split|...> "<why>" [run.sh arguments...]
# off / on: the four keys of the kept picture (keepPicture extraFrames keepEffects bakeSkipSame); split = on + GPU sections + a finer game-thread profile (no headline).
# Waits for our share of the desktop queue first, then for the job; prints the numbers of the run.
set -euo pipefail
cd "$(dirname "$0")/../.."
label=$1; route=$2; ini=$3; mode=$4; why=$5; shift 5
case $route in
  hw) R=(--mode drive --flag path=8010,11204.5/9210,11204.5 --flag kmh=120 --flag zoom=max --route-seconds 60) ;;
  town) R=(--mode drive --flag path=8010,11204.5/8106,11204.5/8106,11965.5 --flag kmh=120 --flag zoom=max --route-seconds 60) ;;
  sh) R=(--mode drive --flag path=8010,11204.5/8450,11204.5 --flag kmh=120 --flag zoom=max --route-seconds 60) ;;
  storm) R=(--preset storm) ;;
  night) R=(--preset night-torch --flag zoom="${ZOOM:-1}") ;;
  walk) R=(--mode bench --flag start="${START:-8100,11600}" --flag route="S:${LEN:-60}" --flag speed=3 --flag zoom="${ZOOM:-1}" --flag zombies=off --route-seconds 25) ;;
  lawn) R=(--mode bench --flag start="${START:-8246,11449}" --flag route=E:0 --flag hold="${LEN:-20}" --flag wind="${WIND:-0.7}" --flag time_of_day="${TOD:-17}" --flag weather=clear --flag zombies=off --flag zoom="${ZOOM:-1}" --route-seconds "${LEN:-20}") ;;
  zoom) R=(--mode bench --flag route=S:450 --flag zoom=0.25 --flag zoom_cycle=3 --flag zoom_span=9 --flag zoom_jump=true) ;;
esac
K=()
case $mode in
  gpu) K=(--prop gpuSections=true --prop gameThreadProfileHz=100) ;;
  on|split) K=(--prop keepPicture=true --prop extraFrames=true --prop keepEffects=true --prop bakeSkipSame=true) ;;
esac
[[ $mode == split ]] && K+=(--prop gpuSections=true --prop gameThreadProfileHz=100 --prop devKeepWithout="${WITHOUT:-0}")
f=$HOME/.cache/pzopt-cheap/$ini.ini
[[ $ini == none ]] && f=$HOME/.cache/pzopt-gpu/defaults.ini
until python3 ~/pzopt-wt/big-bets/qmay.py desktop 100 | grep -q '^yes'; do sleep 30; done
harness/queue.sh submit run --install "${INSTALL:-opt}" --intent "kept picture with every visual setting: $why" --progress "${PROGRESS:-cost split}" --resource gpu,game-thread --wait -- \
  --label "$label" --launcher direct "${R[@]}" --prop uncappedFps=true --prop vrr=off --option vsync=false --option uiRenderOffscreen=true --prop instrument=true --no-mangohud --no-dashboard \
  --vmarg "-Dpzopt.userOptionsFile=$f" "${K[@]}" "$@" | grep -E '^verdict|^overlay:|^  frame|utilization|Exception|^exit' | cut -c1-330
r=$(ls -d harness/runs/"$label"-* | tail -1)
echo "$r cpu $(awk -F, 'NR>1{s+=$2;n++}END{printf "%.0f",s/n}' "$r/sysmon.csv" 2>/dev/null)"
grep -hE '\[pzopt\] keepPicture: frames' "$r/console.txt" | tail -2 | cut -c1-220 || true
