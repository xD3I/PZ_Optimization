#!/usr/bin/env bash
# Starts the PZ Optimization launcher with the game's own Java and LWJGL (Linux, macOS).
# Finds the game: $PZ_GAME_DIR, else the Steam library this Workshop item sits in, else the usual Steam paths.
here=$(cd "$(dirname "$0")" && pwd)
jar="$here/pzopt-launcher.jar"
# Build 42 keeps its classes in projectzomboid.jar, Build 41 loose in the folder
is_game() { [[ -f $1/projectzomboid.jar || -f $1/zombie/core/Core.class ]]; }
game=${PZ_GAME_DIR:-}
if [[ -z $game ]]; then
  # .../steamapps/workshop/content/108600/<item>/mods/PZ_Optimization/42 -> .../steamapps/common/ProjectZomboid
  libs=()
  apps=$(cd "$here" && while [[ $PWD != / && $(basename "$PWD") != steamapps ]]; do cd ..; done; pwd)
  [[ $apps != / ]] && libs+=("$apps")
  # Every Steam library the client knows (a game on a second drive is common).
  for vdf in "$HOME/.local/share/Steam/steamapps/libraryfolders.vdf" "$HOME/.steam/steam/steamapps/libraryfolders.vdf" \
             "$HOME/Library/Application Support/Steam/steamapps/libraryfolders.vdf"; do
    [[ -f $vdf ]] || continue
    while IFS= read -r p; do libs+=("$p/steamapps"); done < <(sed -n 's/^[[:space:]]*"path"[[:space:]]*"\(.*\)"/\1/p' "$vdf")
  done
  for lib in ${libs[@]+"${libs[@]}"}; do
    for d in "$lib/common/ProjectZomboid/projectzomboid" "$lib/common/ProjectZomboid/Project Zomboid.app/Contents/Java"; do
      is_game "$d" && { game=$d; break 2; }
    done
  done
fi
is_game "$game" || { echo "Project Zomboid not found; set PZ_GAME_DIR to its folder" >&2; exit 1; }
# LWJGL: the copy the launcher kept the first time it ran on a 42.21 or newer, else the game's (an older game's cannot draw it)
# in the launcher's own folder (Model.ownFolder), never in a Zomboid folder, where a game could replace it
own="${XDG_DATA_HOME:-$HOME/.local/share}/pzopt-launcher"
[[ $(uname) == Darwin ]] && own="$HOME/Library/Application Support/pzopt-launcher"
lwjgl="$own/lwjgl.jar"
[[ -f $lwjgl ]] || lwjgl="$game/projectzomboid.jar"
[[ -f $lwjgl ]] || { echo "Build 41 alone cannot run the launcher: start the launcher once while the game is on Build 42.21 or newer" >&2; exit 1; }
java="$game/jre64/bin/java"
if [[ $(uname) == Darwin ]]; then   # the app bundle brings a Java for each processor
  for a in "$([[ $(uname -m) == arm64 ]] && echo aarch64 || echo x86_64)" x86_64; do
    java="$game/../PlugIns/jre-$a/Contents/Home/bin/java"; [[ -x $java ]] && break
  done
fi
[[ -x $java ]] || java=java
extra=()
[[ $(uname) == Darwin ]] && extra+=(-XstartOnFirstThread)   # GLFW needs the main thread on macOS
exec "$java" ${extra[@]+"${extra[@]}"} --enable-native-access=ALL-UNNAMED \
  -cp "$jar:$lwjgl" pzopt.launcher.MainKt --game "$game" "$@"
