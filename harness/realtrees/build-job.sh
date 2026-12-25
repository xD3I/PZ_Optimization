#!/usr/bin/env bash
# queue job: builds, runs the unit tests; build-job.sh <log dir>   (new packs go to src/media/ui/pzopt/trees/ by hand first)
cd "$(dirname "$0")/../.." || exit 1
W=${1:?log dir}; mkdir -p "$W"; scripts/build.sh > "$W/build.log" 2>&1 || { tail -30 "$W/build.log"; exit 1; }
scripts/test.sh > "$W/test.log" 2>&1; r=$?; grep -aE 'FAILED|RealTreesTest|AssertionError' "$W/test.log" | head -20; echo "tests exit $r"; exit $r
