#!/usr/bin/env bash
# simSlice's lock-list check in the real game (pzopt.LockList, 2026-12-19). usage: simslice-freeze.sh <label> <seconds> [held]
# held = the loop's lock around the step again (the fault). Louisville's horde, 60 Hz steps spread, capped at 240 fps as the player has it.
set -euo pipefail
cd "$(dirname "$(readlink -f "$0")")/.."
L=$1 S=$2; X=(); [[ ${3:-} == held ]] && X=(--prop devFiberHoldLock=true)
rc=0; timeout -k 5 $((S + 110)) harness/run.sh --label "$L" --preset louisville --launcher direct --gc "${GC:-g1}" --no-dashboard --no-mangohud --record --route-seconds "$S" --flag settle=10 \
  --flag route=S:150,N:150,S:150,N:150 --prop devFiberLocks=true --prop simRateHz=60 --prop uncappedFps=true --prop vrr=off --option vsync=false --option tieredZombieUpdates=true \
  --vmarg -Dpzopt.userOptionsFile="$HOME/.cache/pzopt-jre/empty.ini" --vmarg -XX:+UnlockDiagnosticVMOptions --vmarg -XX:GuaranteedAsyncDeflationInterval="${DEFLATE:-60000}" ${X[@]+"${X[@]}"} > "/tmp/$L.log" 2>&1 || rc=$?
r=$(ls -d harness/runs/"$L"-2* | tail -1); C=$r/console.txt; [[ -s $C ]] || { cp ~/Zomboid/console.txt "/tmp/$L-console.txt"; C=/tmp/$L-console.txt; }
echo "$r rc=$rc deflate=${DEFLATE:-60000}"; grep -aE 'lock list' "$C" | grep -v 'turns=' | cut -c1-200 | head -14; grep -aE 'lock list: turns' "$C" | cut -c1-260 | tail -2
grep -hE '^route_status' "$r/pzopt-bench.out" 2>/dev/null || echo "no bench result"; grep -aoE 'step spread: .{0,90}' "$C" | tail -1
