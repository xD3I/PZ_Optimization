#!/usr/bin/env bash
# Starts the PZ Optimization launcher with the game's own Java and LWJGL (Linux, macOS).
# Finds the game: $PZ_GAME_DIR, else game.txt beside this file (launcher.sh --dir writes it), else the Steam libraries.
here=$(cd "$(dirname "$0")" && pwd)
jar="$here/pzopt-launcher.jar"
own="${XDG_DATA_HOME:-$HOME/.local/share}/pzopt-launcher"          # Model.ownFolder
[[ $(uname) == Darwin ]] && own="$HOME/Library/Application Support/pzopt-launcher"
# From a menu entry there is no terminal: what goes wrong is in this file, and said in a window where one of these is there
if [[ ! -t 2 ]]; then mkdir -p "$own" && exec >"$own/starter.log" 2>&1; fi
fail() {
  echo "$*" >&2
  if [[ ! -t 2 ]]; then
    if [[ $(uname) == Darwin ]]; then osascript -e 'on run a' -e 'display alert "PZ Optimization" message (item 1 of a)' -e 'end run' "$*"
    elif command -v kdialog; then kdialog --title "PZ Optimization" --error "$*"
    elif command -v zenity; then zenity --error --no-markup --title="PZ Optimization" --text="$*"
    elif command -v notify-send; then notify-send "PZ Optimization" "$*"; fi
  fi
  exit 1
}
# An update the launcher downloaded (SelfUpdate.kt)
[[ -f $jar.new ]] && mv -f "$jar.new" "$jar"
# Build 42 keeps its classes in projectzomboid.jar, Build 41 loose in the folder
is_game() { [[ -f $1/projectzomboid.jar || -f $1/zombie/core/Core.class ]]; }
game=${PZ_GAME_DIR:-}
[[ -z $game && -f $here/game.txt ]] && { IFS= read -r game < "$here/game.txt"; is_game "$game" || game=""; }
if [[ -z $game ]]; then
  for steam in "$HOME/.local/share/Steam" "$HOME/.steam/steam" "$HOME/.steam/root" "$HOME/.var/app/com.valvesoftware.Steam/.local/share/Steam" \
               "$HOME/Library/Application Support/Steam"; do
    libs=("$steam")
    # Every Steam library the client knows (a game on a second drive is common).
    [[ -f $steam/steamapps/libraryfolders.vdf ]] &&
      while IFS= read -r p; do libs+=("$p"); done < <(sed -n 's/^[[:space:]]*"path"[[:space:]]*"\(.*\)"/\1/p' "$steam/steamapps/libraryfolders.vdf")
    for lib in "${libs[@]}"; do
      for d in "$lib/steamapps/common/ProjectZomboid/projectzomboid" "$lib/steamapps/common/ProjectZomboid/Project Zomboid.app/Contents/Java"; do
        is_game "$d" && { game=$d; break 3; }
      done
    done
  done
fi
is_game "$game" || fail "Project Zomboid was not found. Install it in Steam, or put the path of its folder into $here/game.txt"
# LWJGL: the copy the launcher kept the first time it ran on a 42.21 or newer, else the game's (an older game's cannot draw it)
# in the launcher's own folder, never in a Zomboid folder, where a game could replace it
lwjgl="$own/lwjgl.jar"
[[ -f $lwjgl ]] || lwjgl="$game/projectzomboid.jar"
[[ -f $lwjgl ]] || fail "Build 41 alone cannot run the launcher: start the launcher once while the game is on Build 42.21 or newer."
java="$game/jre64/bin/java"
if [[ $(uname) == Darwin ]]; then   # the app bundle brings a Java for each processor
  for a in "$([[ $(uname -m) == arm64 ]] && echo aarch64 || echo x86_64)" x86_64; do
    java="$game/../PlugIns/jre-$a/Contents/Home/bin/java"; [[ -x $java ]] && break
  done
fi
[[ -x $java ]] || java=$(command -v java) || fail "The game's own Java was not found in $game"
extra=()
[[ $(uname) == Darwin ]] && extra+=(-XstartOnFirstThread)   # GLFW needs the main thread on macOS
exec "$java" ${extra[@]+"${extra[@]}"} --enable-native-access=ALL-UNNAMED \
  -cp "$jar:$lwjgl" pzopt.launcher.MainKt --game "$game" "$@"
