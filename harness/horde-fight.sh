#!/usr/bin/env bash
# The proper horde shooting bench: the built-in benchmark's "Horde shooting" scene as a harness run. The player fights 150 fast zombies that CAN attack at the
# Riverside pier like a player would: shoots from range, runs round the horde when it closes in, reloads with room (pzopt.HordeTactics tactics=kite, the
# in-code autopilot; no Jev director needed). Use this instead of the catalog's old `horde-shoot`, where the player stands still and nothing attacks.
#
#   harness/horde-fight.sh [--tree <checkout>] <label> [harness/run.sh args: --prop k=v, --record, ...]
#   harness/horde-fight.sh [--tree <checkout>] --print          # the run.sh arguments, nothing queued
#   INSTALL=opt|stock|keep  INTENT="..."  PROGRESS="..."  RESOURCE=game-thread,other-cores  NAME="<session>"  MACHINE=desktop|flip   (environment)
#
# The flags are read from the checkout's src/pzopt/pzopt/BenchSuite.java, so the fight is always the benchmark's own. --tree: the checkout whose build runs
# (default: the one you are in); its Scene.java needs the burn=false fix (master c582dc3d), without it the run is rejected at world-ready.
# A run ends 2 s after the last zombie (35-55 s of fight). Only compare passes: pzopt-bench.out has the horde's end and the hits; a run with a hit, or that
# ended on end_cap, is thrown out. No two fights are the same: at least three runs a side, per-frame numbers, not totals.
set -euo pipefail
tree=""; [[ "${1:-}" == --tree ]] && { tree="$2"; shift 2; }
[[ -n "$tree" ]] || tree="$(git rev-parse --show-toplevel)"; tree="$(cd "$tree" && pwd)"
[[ $# -ge 1 ]] || { sed -n 2,17p "$0"; exit 2; }
mapfile -t flags < <(python3 -I - "$tree/src/pzopt/pzopt/BenchSuite.java" <<'PY'
import re, sys
s = open(sys.argv[1]).read()
i = s.index('new Scenario("horde"'); i = s.index('"mode", "bench"', i)
body = re.sub(r'//[^\n]*', '', s[i:s.index('),', i)])
v = re.findall(r'"([^"]*)"', body)
assert len(v) % 2 == 0 and v[0] == "mode", "BenchSuite's horde scenario is not key, value pairs any more"
for k, x in zip(v[2::2], v[3::2]):
    print("--flag"); print(f"{k}={x}")
PY
)
[[ ${#flags[@]} -gt 20 ]] || { echo "no horde scenario in $tree/src/pzopt/pzopt/BenchSuite.java" >&2; exit 1; }
args=(--mode bench --launcher direct --no-dashboard --no-mangohud "${flags[@]}" --flag time_of_day=12 --flag weather=clear --route-seconds 50
      --option tieredZombieUpdates=true --prop enabled=true --prop uncappedFps=true --prop vrr=off --option vsync=false)
if [[ " $* " == *" --print "* ]]; then printf '%q ' "${args[@]}"; echo; exit 0; fi
grep -q 'parseInt(HarnessFlags.get("burn"' "$tree/src/pzopt/pzopt/Scene.java" && { echo "$tree lacks the burn=false fix: git checkout c582dc3d -- src/pzopt/pzopt/Scene.java tests/pzopt/SimCapTest.java, then rebuild" >&2; exit 1; }
label="$1"; shift
name=(); [[ -n "${NAME:-}" ]] && name=(--name "$NAME")
cd "$tree"
exec harness/queue.sh submit run ${MACHINE:+--machine "$MACHINE" --rebind} "${name[@]}" --install "${INSTALL:-opt}" --resource "${RESOURCE:-game-thread,other-cores}" --size "${SIZE:-110}" \
  --intent "${INTENT:-the horde fight of the built-in benchmark ($label)}" --progress "${PROGRESS:-horde fight runs}" -- --label "$label" "${args[@]}" "$@"
