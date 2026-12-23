#!/usr/bin/env bash
# The liquid's offline lab (tools/LiquidLab.java): liquid-lab.sh <out prefix> key=value...; compiles only what changed.
cd "$(dirname "$0")/.." || exit 1
source scripts/pz-env.sh
B=build/lab; mkdir -p "$B"
N=$(ls -t src/pzopt/pzopt/Liquid*Gl*.java src/pzopt/pzopt/LiquidGpu.java src/pzopt/pzopt/LiquidSource.java src/pzopt/pzopt/LiquidTracks.java src/pzopt/pzopt/LiquidWaters*.java src/pzopt/pzopt/LiquidStreets.java tools/LiquidLab*.java | head -1)
if [[ ! -f $B/ok || $N -nt $B/ok ]]; then
  javac -nowarn --release 25 -d "$B" -cp "$PZ_DIR/projectzomboid.jar" -sourcepath src/pzopt:src/overrides:src/shims:src/vendor src/pzopt/pzopt/LiquidGpu.java tools/LiquidLab*.java 2>&1 | grep -E 'error|\.java:' | head -30
  [[ -f $B/pzopt/LiquidLab.class ]] && touch "$B/ok"
fi
[[ $1 == compile-only ]] && exit 0
exec java $LAB_JAVA --enable-native-access=ALL-UNNAMED -Djava.library.path="$PZ_DIR/natives:$PZ_DIR/linux64" -cp "$B:$PZ_DIR/projectzomboid.jar" pzopt.LiquidLab "$@"
