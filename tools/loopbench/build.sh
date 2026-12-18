#!/bin/bash
# compiles the loop benchmarks (JMH) into $OUT; runs nothing
set -e
cd "$(dirname "$0")"
S=${LB_SHARED:-/home/diegov/pzopt-wt/loops-shared}; G=${PZ_DIR:-/games/steamapps/common/ProjectZomboid/projectzomboid}
OUT=$S/${LB_CLS:-classes}; rm -rf "$OUT"; mkdir -p "$OUT"
CP=$(printf '%s:' "$S"/lib/*.jar)$G/projectzomboid.jar
python3 genhuge.py src/lb/Huge.java
javac --release 25 --add-modules jdk.incubator.vector -nowarn -Xlint:none -proc:full -processorpath "$S/lib/jmh-generator-annprocess-1.37.jar:$S/lib/jmh-core-1.37.jar:$S/lib/jopt-simple-5.0.4.jar:$S/lib/commons-math3-3.6.1.jar" -cp "$CP" -d "$OUT" src/lb/*.java
