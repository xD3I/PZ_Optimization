#!/bin/bash
# run.sh <out-name> <regex> [extra JMH args...]   one JMH batch on the game's JRE with the game's JVM flags; JSON + log in $LB_SHARED/results
# GC=g1 for the G1 sensitivity check. JIT=stock leaves out the three C2 flags the game runs with (GcChoice.JIT_FLAGS, not on macOS); the results of
# 2026-12-17 before 18:00 (b1-b8, x1, c1-c3) were made without them.
set -e
S=${LB_SHARED:-/home/diegov/pzopt-wt/loops-shared}; G=${PZ_DIR:-/games/steamapps/common/ProjectZomboid/projectzomboid}
N=$1; R=$2; shift 2; mkdir -p "$S/results"
T=()   # trimmed 2026-12-17 (queue time shared with other sessions): redundant variants and in-between sizes left out
case $N in
  b1) T=(-e 'arr_whileDown|al_iterator|al_snapshotReused|arr_stream' -p n=8,100,10000);;
  b2) T=(-e 'lhs_foreach|deque_lambda|trove_valueCollection|stack_lambda|intrusive_next|lhm_values' -p n=8,100,10000);;
  b3) T=(-p n=4,8,16,64,100,1000);;
  b4) T=(-p n=8,1000,10000);;
esac
GCF=-XX:+UseZGC; [ "$GC" = g1 ] && GCF=-XX:+UseG1GC
JITF="-XX:PerMethodTrapLimit=0 -XX:PerBytecodeTrapLimit=0 -XX:-UseTypeSpeculation"; [ "$JIT" = stock ] && JITF=
CP="$S/${LB_CLS:-classes}:$(printf '%s:' "$S"/lib/*.jar)$G/projectzomboid.jar"
exec taskset -c 0-5,8-13 "$G/jre64/bin/java" -cp "$CP" org.openjdk.jmh.Main "$R" -jvm "$G/jre64/bin/java" \
  -jvmArgs "-Xmx3072m $GCF $JITF -XX:-OmitStackTraceInFastThrow --enable-native-access=ALL-UNNAMED --add-exports=java.base/jdk.internal.misc=ALL-UNNAMED $XJVM" \
  -f 2 -wi 4 -w 200ms -i 5 -r 150ms -prof gc -rf json -rff "$S/results/$N.json" -o "$S/results/$N.log" "${T[@]}" "$@"
