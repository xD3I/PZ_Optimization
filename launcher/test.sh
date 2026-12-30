#!/usr/bin/env bash
# The launcher's tests without a window (launcher/test/*.kt), against the jar build.sh made.
# LAUNCHER_NET=1: also installs the newest release from GitHub into a stand-in game folder and removes it again.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
root=$(cd "$here/.." && pwd)
source "$root/scripts/pz-env.sh"
KOTLINC=${KOTLINC:-$(command -v kotlinc || echo "$HOME/.local/share/kotlinc/bin/kotlinc")}
out="$root/build/launcher"
rm -rf "$out/test"; mkdir -p "$out/test"
"$KOTLINC" -jvm-target 17 -no-reflect -nowarn -Xfriend-paths="$out/pzopt-launcher.jar" -cp "$out/pzopt-launcher.jar:$(printf '%s:' "$out"/lib/*.jar)" -d "$out/test" "$here"/test/*.kt
java="$PZ_DIR/jre64/bin/java"
[[ -x $java ]] || java="$PZ_DIR/projectzomboid/jre64/bin/java"   # pz-env.sh does not know Build 41's folder
game=${PZ_MENU_GAME:-${java%/jre64/bin/java}}      # a game with PZ Optimization in it; only read
for t in LanguageTestKt MenuTextTestKt DisplayTextTestKt InstallerTextTestKt TraitNamesTestKt Beta4TextTestKt Beta5TextTestKt Beta8TextTestKt; do "$java" -cp "$out/test:$out/pzopt-launcher.jar" pzopt.launcher.$t; done
"$java" -Dpzopt.launcher.lang=en -cp "$out/test:$out/pzopt-launcher.jar" pzopt.launcher.MenuTestKt "$game" "$here/src"
"$java" -Dpzopt.launcher.lang=en -cp "$out/test:$out/pzopt-launcher.jar" pzopt.launcher.SaveTestKt "$game"
for t in WorktreesTestKt ModsTestKt SelfUpdateTestKt ActionsTestKt NativeTestKt ShortcutsTestKt SteamStartTestKt; do "$java" -Dpzopt.launcher.lang=en -cp "$out/test:$out/pzopt-launcher.jar" pzopt.launcher.$t; done
if [[ -d $out/release ]]; then "$here/test/exe-test.sh"; fi     # after pack.sh
