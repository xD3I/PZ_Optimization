#!/usr/bin/env bash
# One Louisville horde run with the cache-miss agent (cachemap.cpp) in the game, through the run queue.   harness/cachemap/run.sh <label> [run.sh args]
# The numbers in the counters are the game's own; the frame rate of such a run is not a benchmark (sampling costs a few percent).
set -euo pipefail
# GC flags = GcChoice's tuned G1, what a player's second launch uses: a run right after an install starts on ZGC, whose references and barriers differ
here="$(cd "$(dirname "$0")" && pwd)"; label="$1"; shift
game=/games/steamapps/common/ProjectZomboid/projectzomboid
g++ -O2 -fPIC -shared -std=c++17 -w -I$game/jre64/include -I$game/jre64/include/linux -o "$here/libcachemap.so" "$here/cachemap.cpp" -lpthread
out="$HOME/pzopt-wt/cachemap-data/$label"; mkdir -p "$out"; : > "$out/empty.ini"
cd "$here/../.."
exec harness/queue.sh submit run --install opt --resource game-thread,other-cores --size 110 \
  --intent "${INTENT:-cache-miss map of the Louisville horde: which Java fields wait for memory}" --progress "${PROGRESS:-the one measuring run}" -- \
  --label "$label" --source-save Sandbox/pzopt-bench-tough --preset louisville --flag settle=5 --route-seconds 40 --launcher direct --no-dashboard --no-mangohud --record \
  --option tieredZombieUpdates=true --option vsync=false --prop uncappedFps=true --prop vrr=off \
  --vmarg -Dpzopt.userOptionsFile="$out/empty.ini" --vmarg -XX:+UnlockDiagnosticVMOptions --vmarg -XX:+DebugNonSafepoints \
  --gc g1 $(printf -- '--vmarg %s ' -XX:+UnlockExperimentalVMOptions -XX:MaxGCPauseMillis=5 -XX:G1NewSizePercent=2 -XX:G1MaxNewSizePercent=4 \
      -XX:MaxTenuringThreshold=0 -XX:ReservedCodeCacheSize=512m -XX:-G1UseAdaptiveIHOP -XX:+IgnoreUnrecognizedVMOptions -XX:G1IHOP=70 \
      -XX:G1MixedGCCountTarget=24 -XX:G1MixedGCLiveThresholdPercent=50 -XX:G1HeapWastePercent=10) \
  --vmarg "-agentpath:$here/libcachemap.so=out=$out,delay=15,period=250000,l3period=50000" "$@"
