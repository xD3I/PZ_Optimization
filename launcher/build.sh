#!/usr/bin/env bash
# Builds build/launcher/pzopt-launcher.jar: the launcher's classes, the Kotlin stdlib, the font, the icons. LWJGL comes beside it
# (build/launcher/lib, from deps.txt). pack.sh makes the single executables out of it.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
root=$(cd "$here/.." && pwd)
source "$root/scripts/pz-env.sh"
KOTLINC=${KOTLINC:-$(command -v kotlinc || echo "$HOME/.local/share/kotlinc/bin/kotlinc")}
KHOME=$(cd "$(dirname "$KOTLINC")/.." && pwd)
out="$root/build/launcher"
rm -rf "$out/classes" "$out/lib"
mkdir -p "$out/classes" "$out/lib"

# 1. LWJGL, for this machine's system
"$here/deps.sh" 'lwjgl.*'
case "$(uname) $(uname -m)" in Darwin\ arm64) os=macos-arm64 ;; Darwin*) os=macos ;; *) os=linux ;; esac
for f in "$HOME/.cache/pzopt-launcher-build"/lwjgl*.jar; do
  [[ $f == *-natives-* && $f != *-natives-$os.jar ]] || cp "$f" "$out/lib/"
done

# The game's Lua engine, for MenuHost (which runs in a process of its own, not in the launcher's).
if [[ -f $PZ_DIR/projectzomboid.jar ]]; then rm -rf "$out/lua-api"; unzip -q -o "$PZ_DIR/projectzomboid.jar" 'se/krka/kahlua/*' -d "$out/lua-api"; fi
[[ -d $out/lua-api ]] || { echo "need a Build 42 game once, for its Lua engine's classes" >&2; exit 1; }

# 2. Compile. For Java 17: MenuHost runs in the Java of the game it reads.
"$KOTLINC" -Xjdk-release=17 -jvm-target 17 -no-reflect -nowarn -cp "$(printf '%s:' "$out"/lib/*.jar)$out/lua-api" -d "$out/classes" \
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
cp -R "$here/resources/i18n" "$out/classes/"

# What makes a native image of a worktree (Native.kt): Java source, compiled on the player's PC.
mkdir -p "$out/classes/native"
cp -r "$here"/resources/native/. "$out/classes/native/"
(cd "$here/resources/native" && find . -type f ! -name PROVENANCE.txt | sed 's|^\./||' | LC_ALL=C sort) > "$out/classes/native/index.txt"

cp "$here/app/icon.png" "$out/classes/icons/"

# 6. Its version (SelfUpdate.kt)
tr -d '\n' < "$here/VERSION" > "$out/classes/version.txt"

rm -f "$out/pzopt-launcher.jar"
jar --create --file "$out/pzopt-launcher.jar" --main-class pzopt.launcher.MainKt -C "$out/classes" .
echo "built $out/pzopt-launcher.jar ($(( $(wc -c < "$out/pzopt-launcher.jar") / 1024 )) KB)"
