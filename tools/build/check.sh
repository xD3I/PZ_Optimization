#!/usr/bin/env bash
# Is the incremental compile of scripts/build.sh the full one? (tools/build/IncrCheck.java; docs in the head of PzBuild.java)
#
#   tools/build/check.sh history <from>..<to> [max commits]    git history, each commit compiled from the one before, its tests too
#   tools/build/check.sh edits <count> [seed]                  made-up edits (new members with common names, overloads, hidden fields ...)
#
# Exit 1 when a verdict or a class file differs from a full javac's. 5 to 15 s a step: pin it or run it through the queue.
set -euo pipefail
REPO="$(cd "$(dirname "$0")/../.." && pwd)"
source "$REPO/scripts/pz-env.sh"; source "$REPO/scripts/toolchain.sh"
W=$(mktemp -d "${TMPDIR:-/tmp}/pzbuild-check.XXXXXX"); trap 'rm -rf "$W"' EXIT
flags=(); for p in api file util; do flags+=(--add-exports "jdk.compiler/com.sun.tools.javac.$p=ALL-UNNAMED"); done
javac -nowarn "${flags[@]}" -d "$W/classes" "$REPO/tools/build/PzBuild.java" "$REPO/tools/build/IncrCheck.java"
case "${1:-}" in
  history) args=(history "$REPO" "$PZ_DIR/projectzomboid.jar" "$W/work" "$2" "${3:-1000}") ;;
  edits) args=(edits "$REPO" "$PZ_DIR/projectzomboid.jar" "$W/work" "$2" "${3:-1}") ;;
  *) sed -n '2,8p' "$0"; exit 2 ;;
esac
java -XX:+UseParallelGC -Xmx3g -Dpzbuild.cache="$W/cache" "${flags[@]}" -cp "$W/classes" IncrCheck "${args[@]}"
