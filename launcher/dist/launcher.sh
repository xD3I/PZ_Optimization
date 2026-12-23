#!/usr/bin/env bash
# Puts the PZ Optimization launcher on this computer (Linux, macOS), with an entry in the application menu, and starts it.
#
#   curl -fsSL https://github.com/xD3I/PZ_Optimization/releases/latest/download/launcher.sh | bash
#   curl -fsSL https://github.com/xD3I/PZ_Optimization/releases/latest/download/launcher.sh | bash -s -- --uninstall
#
#   --dir <folder>   the game's folder (the one with projectzomboid.jar), when it is not found by itself
#   --zip <file>     pzopt-launcher.zip from a release instead of downloading it
#   --tag <release>  that release instead of the latest
#   --no-start       do not start it
#   --uninstall      remove it again; the game, saves, worktrees and PZ Optimization stay as they are
#
# No administrator rights, nothing outside your home folder, the game is not touched.
set -euo pipefail
RELEASES="https://github.com/xD3I/PZ_Optimization/releases"
zip=""; dir=""; tag=""; start=1; remove=0
while [[ $# -gt 0 ]]; do
  case "$1" in
    --zip) zip="$2"; shift ;;
    --dir) dir="$2"; shift ;;
    --tag) tag="$2"; shift ;;
    --no-start) start=0 ;;
    --uninstall) remove=1 ;;
    -h|--help) sed -n '2,13p' "$0"; exit 0 ;;
    *) echo "unknown argument: $1" >&2; exit 2 ;;
  esac
  shift
done
die() { echo "error: $*" >&2; exit 1; }

if [[ $(uname) == Darwin ]]; then
  own="$HOME/Library/Application Support/pzopt-launcher"
  entry="$HOME/Applications/PZ Optimization.app"
else
  own="${XDG_DATA_HOME:-$HOME/.local/share}/pzopt-launcher"
  entry="${XDG_DATA_HOME:-$HOME/.local/share}/applications/pzopt-launcher.desktop"
fi
app="$own/app"

if [[ $remove == 1 ]]; then
  [[ -e $app || -e $entry ]] || { echo "the launcher is not installed"; exit 0; }
  rm -rf "$app" "$entry" "$own/installer"
  rm -f "$own/lwjgl.jar" "$own/launch.log" "$own/starter.log" "$own/crash.log"
  rmdir "$own" 2>/dev/null || true
  echo "The launcher is removed. PZ Optimization, your saves and your worktrees are untouched."
  [[ -f $own/launcher.properties ]] && echo "Its settings stay in $own/launcher.properties"
  exit 0
fi

tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
if [[ -z $zip ]]; then
  zip="$tmp/pzopt-launcher.zip"
  url="$RELEASES/latest/download/pzopt-launcher.zip"; [[ -n $tag ]] && url="$RELEASES/download/$tag/pzopt-launcher.zip"
  echo "downloading $url"
  curl -fL --progress-bar -o "$zip" "$url" || die "the download did not work"
fi
if command -v unzip >/dev/null; then unzip -q "$zip" -d "$tmp/x"
else python3 -c 'import sys,zipfile; zipfile.ZipFile(sys.argv[1]).extractall(sys.argv[2])' "$zip" "$tmp/x"; fi || die "cannot unpack $zip"
new="$tmp/x/pzopt-launcher"
[[ -f $new/pzopt-launcher.jar && -f $new/pzopt-launcher.bash ]] || die "$zip is not the launcher"

if [[ -n $dir ]]; then
  [[ -f $dir/projectzomboid.jar || -f $dir/zombie/core/Core.class ]] || die "no Project Zomboid in $dir"
  (cd "$dir" && pwd) > "$new/game.txt"
elif [[ -f $app/game.txt ]]; then cp "$app/game.txt" "$new/"; fi
chmod +x "$new"/*.bash
mkdir -p "$own"
# the new folder complete beside the old one, then swapped: a launcher that is open keeps its own files
rm -rf "$own/app.new" "$own/app.old"
cp -R "$new" "$own/app.new"
[[ -e $app ]] && mv "$app" "$own/app.old"
mv "$own/app.new" "$app"
rm -rf "$own/app.old"

mkdir -p "$(dirname "$entry")"
if [[ $(uname) == Darwin ]]; then
  rm -rf "$entry"
  mkdir -p "$entry/Contents/MacOS" "$entry/Contents/Resources"
  cat > "$entry/Contents/Info.plist" <<'P'
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0"><dict>
<key>CFBundleName</key><string>PZ Optimization</string>
<key>CFBundleIdentifier</key><string>io.github.xd3i.pzopt-launcher</string>
<key>CFBundleExecutable</key><string>launcher</string>
<key>CFBundleIconFile</key><string>app</string>
<key>CFBundlePackageType</key><string>APPL</string>
<key>CFBundleVersion</key><string>1</string>
<key>NSHighResolutionCapable</key><true/>
</dict></plist>
P
  printf '#!/bin/bash\nexec /bin/bash "$HOME/Library/Application Support/pzopt-launcher/app/pzopt-launcher.bash"\n' > "$entry/Contents/MacOS/launcher"
  chmod +x "$entry/Contents/MacOS/launcher"
  sips -s format icns "$app/app.png" --out "$entry/Contents/Resources/app.icns" >/dev/null 2>&1 || true
  open=(open "$entry")
else
  # the Desktop Entry quoting rules: " ` $ \ escaped inside quotes, % doubled
  q=$(printf '%s' "$app/pzopt-launcher.bash" | sed 's/[\\"`$]/\\\\&/g; s/%/%%/g')
  cat > "$entry" <<D
[Desktop Entry]
Type=Application
Name=PZ Optimization
Comment=Launcher for Project Zomboid with PZ Optimization
Exec="$q"
Icon=$app/app.png
Terminal=false
Categories=Game;
StartupWMClass=pzopt-launcher
D
  update-desktop-database "$(dirname "$entry")" >/dev/null 2>&1 || true
  open=(setsid -f "$app/pzopt-launcher.bash")
fi
echo "The launcher is installed: \"PZ Optimization\" in your application menu."
echo "Remove it with: bash \"$app/launcher.sh\" --uninstall"
if [[ $start == 1 ]]; then "${open[@]}" </dev/null >/dev/null 2>&1; fi
