#!/usr/bin/env bash
# Builds build/launcher/pzopt-launcher.jar: the launcher's classes, the Kotlin stdlib and the font.
# LWJGL is NOT in the jar: at run time it comes from the game's projectzomboid.jar (classes + natives).
#
# Compiles against only the org/lwjgl classes of the game jar: the jar also carries a Kotlin 1.4 stdlib
# that must not meet the compiler. At run time the launcher jar comes first on the classpath, so its own
# stdlib wins over the game's.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
root=$(cd "$here/.." && pwd)
source "$root/scripts/pz-env.sh"
KOTLINC=${KOTLINC:-$(command -v kotlinc || echo "$HOME/.local/share/kotlinc/bin/kotlinc")}
KHOME=$(cd "$(dirname "$KOTLINC")/.." && pwd)
out="$root/build/launcher"
rm -rf "$out/classes"
mkdir -p "$out/classes" "$out/lwjgl-api"

# 1. The LWJGL API to compile against, from the game jar (re-extracted when the jar changes).
# While the installed game is a Build 41 (no such jar): the copy the launcher kept, else what an earlier build extracted.
for j in "$PZ_DIR/projectzomboid.jar" "${XDG_DATA_HOME:-$HOME/.local/share}/pzopt-launcher/lwjgl.jar"; do
  if [[ -f $j ]]; then rm -rf "$out/lwjgl-api"; unzip -q -o "$j" 'org/lwjgl/*' -d "$out/lwjgl-api"; break; fi
done

# The game's Lua engine, for MenuHost (which runs in a process of its own, not in the launcher's).
if [[ -f $PZ_DIR/projectzomboid.jar ]]; then rm -rf "$out/lua-api"; unzip -q -o "$PZ_DIR/projectzomboid.jar" 'se/krka/kahlua/*' -d "$out/lua-api"; fi
[[ -d $out/lua-api ]] || { echo "need a Build 42 game once, for its Lua engine's classes" >&2; exit 1; }

# 2. Compile for Java 17: Build 41 ships Zulu 17, Build 42 Zulu 25.
"$KOTLINC" -Xjdk-release=17 -jvm-target 17 -no-reflect -nowarn -cp "$out/lwjgl-api:$out/lua-api" -d "$out/classes" \
  $(find "$here/src" -name '*.kt')

# 3. The Kotlin stdlib, flattened (no module-info / signatures / its manifest).
(cd "$out/classes" && unzip -q -o "$KHOME/lib/kotlin-stdlib.jar" -x 'META-INF/MANIFEST.MF' 'META-INF/*.SF' \
  'META-INF/*.RSA' 'META-INF/versions/*/module-info.class' 'module-info.class')

# 4. The font (Martian Mono, the face of the README / Workshop cards) and its licence.
mkdir -p "$out/classes/fonts"
cp "$here"/resources/fonts/*.ttf "$here"/resources/fonts/OFL* "$out/classes/fonts/"

# The GitHub / Discord / Steam marks (Simple Icons, CC0), rasterised at run time.
mkdir -p "$out/classes/icons"
cp "$here"/resources/icons/*.svg "$here"/resources/icons/SOURCE.txt "$out/classes/icons/"

# 5. The project's installers, and what asks the game's PZ OPTIMIZATION screen for its settings (MenuHost).
mkdir -p "$out/classes/installer"
cp "$root/install.sh" "$root/install.ps1" "$out/classes/installer/"
cp "$here/menu.lua" "$out/classes/"

cp "$here/dist/app.png" "$out/classes/icons/"

# 6. Its version: the last commit that changed what the launcher is made of (SelfUpdate.kt); a changed tree never updates itself.
parts=(launcher install.sh install.ps1 ':!launcher/test' ':!launcher/test.sh' ':!launcher/CLAUDE.md')
version=$(cd "$root" && TZ=UTC git log -1 --date=format-local:%Y%m%d-%H%M --format=%cd-%h -- "${parts[@]}" 2>/dev/null || true)
[[ -n $version && -z $(cd "$root" && git status --porcelain -- "${parts[@]}") ]] || version="dev${version:+-$version}"
printf '%s' "$version" > "$out/classes/version.txt"

rm -f "$out/pzopt-launcher.jar"
jar --create --file "$out/pzopt-launcher.jar" --main-class pzopt.launcher.MainKt -C "$out/classes" .
cp "$here/pzopt-launcher.bash" "$out/"
sed 's/\r*$/\r/' "$here/pzopt-launcher.cmd" > "$out/pzopt-launcher.cmd"
echo "built $out/pzopt-launcher.jar ($(( $(wc -c < "$out/pzopt-launcher.jar") / 1024 )) KB)"
