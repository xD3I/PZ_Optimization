#!/usr/bin/env bash
# Unit tests for the pzopt classes that do not need the game running.
# Compiles tests/ against build/classes and the game jar, then runs each *Test main in its own JVM.
#
#   scripts/test.sh [--full] [--jobs N] [<test>...]     every test, or the named ones (SkyTest or pzopt.SkyTest)
#
# --full (or PZOPT_TEST_FULL=1): every random round of the tests that compare two pieces of code on random input (tests/pzopt/
# Rounds.java). Without it they run the first part of the same rounds. scripts/release.sh always runs them in full.
#
# N tests run at once (default: half the CPU threads, at most 8; PZOPT_TEST_JOBS sets it too; --jobs 1 = one after the other).
# A test's output is printed in one piece when it ends. A test whose source has a line `// test.sh: alone (<why>)` runs by
# itself after the others: the ones that measure time. Exit 1 and `FAILED: <test>` when one fails; the failures are listed
# again at the end. Seconds per test: build/tests/times.tsv; the next run in the same checkout starts the longest ones first,
# so that none of them is left over at the end (build/test-times.tsv).
set -euo pipefail
source "$(dirname "${BASH_SOURCE[0]}")/pz-env.sh"
source "$(dirname "${BASH_SOURCE[0]}")/toolchain.sh"
JAR="$PZ_DIR/projectzomboid.jar"
REPO="$(cd "$(dirname "$0")/.." && pwd)"
OUT="$REPO/build/tests"
(( BASH_VERSINFO[0] * 100 + BASH_VERSINFO[1] >= 501 )) || { echo "test.sh needs bash 5.1 or newer (macOS: brew install bash)" >&2; exit 1; }
CPUS=$(getconf _NPROCESSORS_ONLN)
FULL="${PZOPT_TEST_FULL:-0}"
JOBS="${PZOPT_TEST_JOBS:-$(( CPUS / 2 > 8 ? 8 : CPUS / 2 > 1 ? CPUS / 2 : 1 ))}"
only=()
while (( $# )); do
  case "$1" in
    --jobs) JOBS="${2:-}"; shift 2 ;;
    --full) FULL=1; shift ;;
    -*) echo "test.sh: unknown option $1" >&2; exit 2 ;;
    *) only+=("$1"); shift ;;
  esac
done
[[ "$JOBS" =~ ^[1-9][0-9]*$ ]] || { echo "test.sh: --jobs takes a number from 1 on" >&2; exit 2; }
[[ -d "$REPO/build/classes" ]] || { echo "run scripts/build.sh first" >&2; exit 1; }
rm -rf "$OUT"; mkdir -p "$OUT"
# a signed game jar (build.sh): our classes of the game's packages are under pzopt/overrides, the agent supplies them at run time.
# That folder stays after the jar on the run's class path: the bytecode tests find the files through it, while the JVM takes each
# class from the signed jar first (a class loaded from it would be refused).
AGENT="$REPO/build/classes/pzopt/agent/pzopt-agent.jar"
JVM_AGENT=(); [[ -f "$AGENT" ]] && JVM_AGENT=("-javaagent:$AGENT")
# Only the tests that changed, or that a change of build/classes can reach, are compiled again (tools/build/PzBuild.java)
pzbuild tests --repo "$REPO" --jar "$JAR" $( [[ "${PZOPT_BUILD_FULL:-0}" == 1 ]] && echo --full )

# The headless GL helpers, before the tests: several tests share one, and two of them compiling it at the same moment would
# run a half-written file. A test skips its GL part when its helper is missing (macOS has no EGL).
helper() { # <binary> <source>
  [[ -f "$2" ]] || return 0
  [[ -x "$1" && ! "$2" -nt "$1" ]] && return 0
  if cc -O2 -o "$1.new.$$" "$2" -lEGL -lGL 2>/dev/null; then mv -f "$1.new.$$" "$1"; else rm -f "$1.new.$$"; echo "test.sh: $(basename "$1") not built, its GL checks are skipped"; fi
}
helper "$REPO/build/glslcheck" "$REPO/tools/hdr/glslcheck.c"
helper "$REPO/build/glslrun" "$REPO/tools/ground/glslrun.c"
helper "$REPO/build/gsrun" "$REPO/tools/ground/gsrun.c"
helper /tmp/glslcheck "$REPO/tools/hdr/glslcheck.c"
helper /tmp/vxlcheck "$REPO/tools/voxel/vxlcheck.c"

mapfile -t tests < <(cd "$OUT" && find . -name '*Test.class' | sed 's|^\./||;s|\.class$||;s|/|.|g' | LC_ALL=C sort)
if (( ${#only[@]} )); then
  picked=()
  for o in "${only[@]}"; do
    hit=0
    for t in "${tests[@]}"; do [[ "$t" == "$o" || "${t##*.}" == "$o" ]] && { picked+=("$t"); hit=1; }; done
    (( hit )) || { echo "test.sh: no test $o" >&2; exit 2; }
  done
  tests=("${picked[@]}")
fi
TIMES="$REPO/build/test-times.tsv"
if [[ -f "$TIMES" ]]; then   # longest first; a test without a time counts as long
  mapfile -t tests < <(awk -F'\t' 'NR == FNR { s[$1] = $2; next } { print ($1 in s ? s[$1] : 999) "\t" $1 }' "$TIMES" <(printf '%s\n' "${tests[@]}") \
    | LC_ALL=C sort -t$'\t' -k1,1nr -k2,2 | cut -f2)
fi
together=(); alone=()
for t in "${tests[@]}"; do
  src="$REPO/tests/${t//.//}.java"
  if [[ -f "$src" ]] && grep -q '^// test\.sh: alone' "$src"; then alone+=("$t"); else together+=("$t"); fi
done

# Each test has a folder of its own for temp files and for the options file it must not find: never the player's
# Zomboid/pzopt/options.ini: a saved menu choice (dlssPreset=e on this machine, 2026-09-24) made UpscalerTest read a
# non-default Config value and fail the release; tests that need the file set their own path
WORK="$(cd "$(mktemp -d "${TMPDIR:-/tmp}/pzopt-tests.XXXXXX")" && pwd -P)"   # macOS: /var is a link to /private/var
declare -A NAME=() BEGAN=()   # by pid
trap 'kill ${!NAME[@]} 2>/dev/null || true; rm -rf "$WORK"' EXIT
trap 'exit 130' INT TERM
failed=()

# Several tests at once share the processor, and the JIT's last stage took 25 to 45 % of its time, most of it for code that ran a few thousand times:
# ten times the calls before that stage costs a test alone nothing (measured 2026-12-28). A release (--full) and the tests that
# measure time run as the game does.
LIGHT=(-XX:+UseSerialGC -XX:Tier4InvocationThreshold=50000 -XX:Tier4MinInvocationThreshold=6000 -XX:Tier4CompileThreshold=150000 -XX:Tier4BackEdgeThreshold=400000)
[[ "$FULL" != 1 ]] || LIGHT=()

start() { # <test>, in the background
  local d="$WORK/$1"
  mkdir -p "$d/tmp"
  # the game runs with -XX:-OmitStackTraceInFastThrow (launcher JSON): exception messages stay in hot code (LuaJitDiffTest)
  java ${JVM_AGENT[@]+"${JVM_AGENT[@]}"} ${LIGHT[@]+"${LIGHT[@]}"} -XX:-OmitStackTraceInFastThrow --add-exports=java.base/jdk.internal.misc=ALL-UNNAMED \
    -Djava.io.tmpdir="$d/tmp" -Duser.language=en -Duser.country=US -Dpzopt.dev=true -Dpzopt.testFull=$( [[ "$FULL" == 1 ]] && echo true || echo false ) -Dpzopt.shaders="$PZ_DIR/media/shaders" -Dpzopt.repo="$REPO" -Dpzopt.userOptionsFile="$d/no-user-options.ini" \
    -cp "$OUT:$REPO/build/classes:$JAR:$REPO/build/classes/pzopt/overrides" "$1" > "$d/log" 2>&1 < /dev/null &
  NAME[$!]="$1"; BEGAN[$!]=$EPOCHREALTIME
}
finish() { # waits for one test and prints it
  local pid="" rc=0 t
  wait -n -p pid "${!NAME[@]}" || rc=$?
  t="${NAME[$pid]}"
  printf '%s\t%d.%03d\t%s\n' "$t" $(( (${EPOCHREALTIME/[.,]/} - ${BEGAN[$pid]/[.,]/}) / 1000000 )) \
    $(( (${EPOCHREALTIME/[.,]/} - ${BEGAN[$pid]/[.,]/}) / 1000 % 1000 )) "$rc" >> "$OUT/times.tsv"
  unset "NAME[$pid]" "BEGAN[$pid]"
  cat "$WORK/$t/log"
  if (( rc )); then echo "FAILED: $t" >&2; failed+=("$t"); fi
  rm -rf "${WORK:?}/$t"
}
run() { # <how many at once> <test>...
  local n="$1" t; shift
  for t in "$@"; do
    while (( ${#NAME[@]} >= n )); do finish; done
    start "$t"
  done
  while (( ${#NAME[@]} )); do finish; done
}
SECONDS=0
run "$JOBS" ${together[@]+"${together[@]}"}
# The tests that measure time stay on the fast cores of a processor with two kinds (the flip: 8 threads at 5.2 GHz, 16 at 3.3): a
# test that moves from one to the other between its two measurements compares the cores, not the code.
if (( ${#alone[@]} )) && command -v taskset >/dev/null; then
  fast=$(awk '{ split(FILENAME, p, "/"); c = substr(p[6], 4); f[c] = $1; if ($1 > top) top = $1 }
    END { for (c in f) if (f[c] >= top * 0.8) { l = l "," c; n++ } if (n >= 4 && n < length(f)) print substr(l, 2) }' \
    /sys/devices/system/cpu/cpu[0-9]*/cpufreq/cpuinfo_max_freq 2>/dev/null || true)
  [[ -z "$fast" ]] || taskset -cp "$fast" $$ >/dev/null 2>&1 || true
fi
LIGHT=()
run 1 ${alone[@]+"${alone[@]}"}
(( ${#only[@]} )) || cp "$OUT/times.tsv" "$TIMES"
echo "test.sh: ${#tests[@]} tests in $SECONDS s ($( [[ "$FULL" == 1 ]] && echo "all rounds, " )$JOBS at once, ${#alone[@]} alone), ${#failed[@]} failed"
if (( ${#failed[@]} )); then printf 'FAILED: %s\n' "${failed[@]}" >&2; exit 1; fi
