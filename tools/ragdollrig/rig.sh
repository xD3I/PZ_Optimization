#!/usr/bin/env bash
# Compile the offline ragdoll rig (and the pure controller it drives) and run one of its mains on the game's JRE.
set -euo pipefail
R="$(cd "$(dirname "$0")/../.." && pwd)"; J="${RIG_GAME:-/games/steamapps/common/ProjectZomboid/projectzomboid}"
main="$1"; shift; C="${RIG_CP:-$R/build/classes}" # Guns needs pzopt.RagdollForce from a build
mkdir -p "$R/build/rig"
src=("$R"/tools/ragdollrig/*.java "$R"/tools/ragdollrig/stub/zombie/core/physics/Bullet.java); [[ -f "$R/src/pzopt/pzopt/RagdollMuscles.java" ]] && src+=("$R/src/pzopt/pzopt/RagdollMuscles.java" "$R/src/pzopt/pzopt/RagdollJoints.java" "$R/src/pzopt/pzopt/RagdollSolid.java" "$R/src/pzopt/pzopt/RagdollStairs.java" "$R/src/pzopt/pzopt/RagdollBlow.java")
[[ -f "$R/src/pzopt/pzopt/RagdollGrip.java" ]] && src+=("$R/src/pzopt/pzopt/RagdollGrip.java" "$R/src/pzopt/pzopt/RagdollPose.java"); [[ -f "$R/src/pzopt/pzopt/RagdollPile.java" ]] && src+=("$R/src/pzopt/pzopt/RagdollPile.java")
javac --release 25 -nowarn -Xlint:-options -cp "$C:$J/projectzomboid.jar" -d "$R/build/rig" "${src[@]}"
exec "$J/jre64/bin/java" -Xmx1g -XX:ErrorFile=/tmp/ragdollrig-hs_err.log --enable-native-access=ALL-UNNAMED -Drig.game="$J" ${RIG_JVM:-} -cp "$R/build/rig:$C:$J/projectzomboid.jar" "$main" "$@"
