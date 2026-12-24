#!/usr/bin/env bash
# The packed executable of this system, really started (hidden window) in an empty home folder: without any game, and with each
# game folder named in PZ_GAMES (colon-separated). After pack.sh.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
rel="$here/../../build/launcher/release"; tmp=$(mktemp -d); trap 'rm -rf "$tmp"' EXIT
case "$(uname) $(uname -m)" in
  Linux*) exe="$rel/PZ-Optimization-Launcher-Linux" ;;
  *arm64) unzip -q "$rel/PZ-Optimization-Launcher-Mac.zip" -d "$tmp"; exe="$tmp/PZ Optimization.app/Contents/MacOS/PZ Optimization" ;;
  *) unzip -q "$rel/PZ-Optimization-Launcher-Mac-Intel.zip" -d "$tmp"; exe="$tmp/PZ Optimization.app/Contents/MacOS/PZ Optimization" ;;
esac
bad=0
ok() { echo "ok    $*"; }; no() { echo "FAIL  $*"; bad=1; }
export HOME="$tmp/home"; unset XDG_DATA_HOME; mkdir "$HOME"
export JAVA_TOOL_OPTIONS="-Duser.home=$HOME"       # Java asks the system, not HOME
own="$HOME/.local/share/pzopt-launcher"; [[ $(uname) == Darwin ]] && own="$HOME/Library/Application Support/pzopt-launcher"
starts() { "$exe" --offline --smoke 1 "$@" > "$tmp/out" 2>&1 </dev/null || true; grep -q '^smoke:' "$tmp/out"; }
starts && ok "starts without a game" || no "start: $(tail -5 "$tmp/out")"
[[ $(ls "$own/app" | wc -l) -eq 1 && -f $(echo "$own"/app/*/complete) ]] && ok "unpacked once, complete" || no "unpacked: $(ls -a "$own/app")"
id=$(ls "$own/app"); rm "$own/app/$id/complete" "$own/app/$id/lib/pzopt-launcher.jar"
mkdir "$own/app/old" "$own/app/open"; touch "$own/app/open/complete" "$own/app/old/complete"; touch -t 202601010000 "$own/app/old/complete"
starts && ok "an incomplete copy is made again" || no "again: $(tail -5 "$tmp/out")"
[[ ! -e $own/app/old && -e $own/app/open ]] && ok "an old version is removed, one used lately stays" || no "clean: $(ls "$own/app")"
IFS=:; for g in ${PZ_GAMES:-}; do starts --game "$g" && ok "starts with $g" || no "$g: $(tail -5 "$tmp/out")"; done
[[ $bad == 0 ]] && echo "all passed"; exit $bad
