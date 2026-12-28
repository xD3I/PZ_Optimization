#!/usr/bin/env bash
# Compile and run the offline lighting rig (README at the top of rig/rig/Replay.java). usage: replay.sh [-Dkey=v ...] <recording> <engine> [engine]
# engine: java | native (the installed game's library). Heavy: pinned to the cores the queue's runs leave alone.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"; repo="$here/../.."; source "$repo/scripts/pz-env.sh"
out="$repo/build/lightrig"; mkdir -p "$out"
javac -nowarn -d "$out" "$here"/rig/rig/*.java "$here"/rig/zombie/iso/*.java "$repo"/src/pzopt/pzopt/JavaLight.java
opts=(); while [[ "${1:-}" == -* ]]; do opts+=("$1"); shift; done
args=(); for a in "$@"; do [[ "$a" == native ]] && a="native:$PZ_DIR/natives/libLighting64.so"; args+=("$a"); done
exec taskset -c "${LIGHT_CPUS:-6,7,14,15}" "$PZ_DIR/jre64/bin/java" -Xmx3g --enable-native-access=ALL-UNNAMED -cp "$out" "${opts[@]}" rig.Replay "${args[@]}"
