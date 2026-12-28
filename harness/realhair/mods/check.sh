#!/usr/bin/env bash
# check.sh <list> [film dir]: ModHairCheck against this tree's build
H=$(cd "$(dirname "$0")/../../.." && pwd); source "$H/scripts/pz-env.sh"; O=${TMPDIR:-/tmp}/pzopt-modhair; mkdir -p "$O"
C="$H/build/classes"; CP="$C:$PZ_DIR/projectzomboid.jar:$H/build/dev/pzopt/overrides"
javac -nowarn -cp "$H/build/dev/pzopt/overrides:$CP" -d "$O" "$H"/harness/realhair/mods/*.java 2>&1 | grep -v '^Note' ; exec java $JO -javaagent:"$C/pzopt/agent/pzopt-agent.jar" -Dpzopt.dev=true -Dpzopt.repo="$H" -Dpzopt.userOptionsFile="$O/none.ini" --enable-native-access=ALL-UNNAMED -cp "$O:$CP" pzopt.ModHairCheck "$PZ_DIR" "$@"
