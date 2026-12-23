#!/usr/bin/env bash
# launcher.sh against the packed zip (launcher/pack.sh) in a home folder of its own: install, again over it, start with an update
# waiting, wrong files, uninstall. The game is only read.
set -euo pipefail
root=$(cd "$(dirname "$0")/../.." && pwd)
source "$root/scripts/pz-env.sh"
rel="$root/build/launcher/release"
tmp=$(mktemp -d); trap 'rm -rf "$tmp"' EXIT
export HOME="$tmp/a b\$c"; unset XDG_DATA_HOME PZ_GAME_DIR; mkdir -p "$HOME"
own="$HOME/.local/share/pzopt-launcher"; app="$own/app"; entry="$HOME/.local/share/applications/pzopt-launcher.desktop"
if [[ $(uname) == Darwin ]]; then own="$HOME/Library/Application Support/pzopt-launcher"; app="$own/app"; entry="$HOME/Applications/PZ Optimization.app"; fi
ok() { echo "ok    $1"; }
no() { echo "FAIL  $1"; exit 1; }
get() { bash "$rel/launcher.sh" --no-start --zip "$rel/pzopt-launcher.zip" "$@" >"$tmp/out" 2>&1; }
get --dir "$PZ_DIR" && [[ -f $app/pzopt-launcher.jar && -e $entry ]] && ok "install" || no "install: $(cat "$tmp/out")"
if command -v desktop-file-validate >/dev/null && [[ -f $entry ]]; then desktop-file-validate "$entry" && ok "the menu entry is valid"; fi
echo '{}' > "$own/launcher.properties"
get && [[ $(cat "$app/game.txt") == "$PZ_DIR"* ]] && ok "again over it: the chosen folder stays" || no "again"
cp "$app/pzopt-launcher.jar" "$app/pzopt-launcher.jar.new"; echo broken > "$app/pzopt-launcher.jar"
"$app/pzopt-launcher.bash" --offline --smoke 1 </dev/null >"$tmp/run" 2>&1 || true
{ cat "$own/starter.log" "$tmp/run" 2>/dev/null || true; } | grep -q '^smoke:' && [[ ! -e $app/pzopt-launcher.jar.new ]] && ok "an update that waits is put in place, and it starts" || no "start: $(cat "$own/starter.log")"
if bash "$rel/launcher.sh" --no-start --zip /etc/hosts >/dev/null 2>&1; then no "a wrong zip"; else ok "a wrong zip is refused"; fi
if get --dir /tmp; then no "a folder without the game"; else ok "a folder without the game is refused"; fi
[[ -f $app/pzopt-launcher.jar ]] && ok "and what was installed is still there" || no "gone"
bash "$app/launcher.sh" --uninstall >/dev/null && [[ ! -e $app && ! -e $entry && -f $own/launcher.properties ]] && ok "uninstall leaves the settings only" || no "uninstall"
echo "all passed"
