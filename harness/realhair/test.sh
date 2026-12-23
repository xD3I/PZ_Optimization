#!/usr/bin/env bash
# the realHair unit test alone (scripts/test.sh runs them all): compiles it against build/classes and runs it
cd "$(dirname "$0")/../.." || exit 1
source scripts/pz-env.sh
O=build/test-hair; rm -rf $O; mkdir -p $O; J=$PZ_DIR/projectzomboid.jar; C=${EXTRA:+$EXTRA:}build/classes:build/classes/pzopt/overrides
javac --release 25 -nowarn -cp "$C:$J" -sourcepath tests -d $O tests/pzopt/${1:-RealHairTest}.java && java -javaagent:build/classes/pzopt/agent/pzopt-agent.jar --add-exports=java.base/jdk.internal.misc=ALL-UNNAMED -Dpzopt.dev=true \
  -Dpzopt.repo="$PWD" -Dpzopt.userOptionsFile=$O/none.ini -cp "$O:$C:$J" pzopt.${1:-RealHairTest}
