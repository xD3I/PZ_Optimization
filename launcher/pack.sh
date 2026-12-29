#!/usr/bin/env bash
# The launcher as one file for each system, in build/launcher/release/. Made on Linux for all of them; no game is needed to run them.
#   launcher/pack.sh [windows|linux|mac-arm64|mac-x64 ...]     (all when none is named)
# Needs go, zstd, and for the Windows icon mingw's windres. Each file = app/*.go + payload: a Java of the modules the launcher
# uses (jlink) and its jars.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
root=$(cd "$here/.." && pwd)
"$here/build.sh"
"$here/deps.sh" '.*'
cache="$HOME/.cache/pzopt-launcher-build"; out="$root/build/launcher"; rel="$out/release"; work="$out/pack"
version=$(cat "$here/VERSION")
rm -rf "$rel" "$work"; mkdir -p "$rel" "$work"
[[ -d $cache/jdk ]] || { mkdir "$cache/jdk.part"; tar xzf "$cache"/OpenJDK25U-jdk_x64_linux_*.tar.gz -C "$cache/jdk.part" --strip-components 1; mv "$cache/jdk.part" "$cache/jdk"; }
[[ -d $cache/rcodesign ]] || { mkdir "$cache/rcodesign.part"; tar xzf "$cache"/apple-codesign-*.tar.gz -C "$cache/rcodesign.part" --strip-components 1; mv "$cache/rcodesign.part" "$cache/rcodesign"; }
MODULES=java.base,java.desktop,java.net.http,jdk.unsupported,jdk.management

one() {  # <name> <jmods archive> <LWJGL's name of the system> <GOOS> <GOARCH>
  local name=$1 jmods="$cache/jmods-$1" p="$work/$1" src="$work/$1-src"
  if [[ ! -d $jmods ]]; then
    mkdir "$jmods.part"
    case "$2" in *.zip) unzip -q "$cache/$2" -d "$jmods.part" ;; *) tar xzf "$cache/$2" -C "$jmods.part" ;; esac
    mv "$jmods.part" "$jmods"
  fi
  mkdir -p "$p/lib"
  "$cache/jdk/bin/jlink" --module-path "$(dirname "$(find "$jmods" -name java.base.jmod)")" --add-modules "$MODULES" \
    --strip-java-debug-attributes --no-header-files --no-man-pages --compress zip-0 --output "$p/runtime"
  cp "$out/pzopt-launcher.jar" "$p/lib/"
  cp "$here/app/NOTICE.txt" "$p/"; [[ -d $p/runtime/legal ]]
  local f; for f in "$cache"/lwjgl*.jar; do [[ $f == *-natives-* && $f != *-natives-$3.jar ]] || cp "$f" "$p/lib/"; done
  cp -r "$here/app" "$src"
  tar --sort=name --mtime=@0 --owner=0 --group=0 --numeric-owner --hard-dereference -h -cf - -C "$p" . | zstd -q --ultra -22 --long=27 -T4 -o "$src/payload.tar.zst" -f
  sha256sum "$src/payload.tar.zst" | cut -c1-16 > "$src/payload.id"
  local flags="-s -w"
  if [[ $4 == windows ]]; then
    flags+=" -H windowsgui"
    local n; n=$(sed 's/[^0-9.].*//; s/\./,/g' <<< "$version"),0
    cat > "$src/app.rc" <<R
1 ICON "icon.ico"
1 VERSIONINFO FILEVERSION $n PRODUCTVERSION $n
BEGIN
 BLOCK "StringFileInfo" BEGIN BLOCK "040904b0" BEGIN
  VALUE "FileDescription", "PZ Optimization launcher"
  VALUE "ProductName", "PZ Optimization launcher"
  VALUE "CompanyName", "PZ_Optimization (github.com/xD3I/PZ_Optimization)"
  VALUE "FileVersion", "$version"
  VALUE "ProductVersion", "$version"
 END END
 BLOCK "VarFileInfo" BEGIN VALUE "Translation", 0x409, 1200 END
END
R
    (cd "$src" && x86_64-w64-mingw32-windres app.rc -O coff -o app_windows.syso)
  fi
  local exe="$rel/PZ-Optimization-Launcher"
  case $1 in
    windows) exe="$rel/PZ-Optimization-Launcher.exe" ;;
    linux) exe="$rel/PZ-Optimization-Launcher-Linux" ;;
    mac-*) exe="$work/$1-app/PZ Optimization.app/Contents/MacOS/PZ Optimization" ;;
  esac
  mkdir -p "$(dirname "$exe")"
  (cd "$src" && CGO_ENABLED=0 GOOS=$4 GOARCH=$5 go build -trimpath -ldflags "$flags" -o "$exe" .)
  if [[ $1 == mac-* ]]; then mac "$1"; exe="$rel/PZ-Optimization-Launcher-$([[ $1 == mac-arm64 ]] && echo Mac || echo Mac-Intel).zip"; fi
  echo "$(basename "$exe"): $(( $(wc -c < "$exe") / 1048576 )) MB"
}

mac() {  # macOS opens a bare program in a terminal: an .app with the one file inside, zipped
  local c="$work/$1-app/PZ Optimization.app/Contents"
  mkdir -p "$c/Resources"
  cat > "$c/Info.plist" <<P
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0"><dict>
<key>CFBundleName</key><string>PZ Optimization</string>
<key>CFBundleIdentifier</key><string>io.github.xd3i.pzopt-launcher</string>
<key>CFBundleExecutable</key><string>PZ Optimization</string>
<key>CFBundleIconFile</key><string>icon</string>
<key>CFBundlePackageType</key><string>APPL</string>
<key>CFBundleShortVersionString</key><string>$version</string>
<key>CFBundleVersion</key><string>${version%%-*}</string>
<key>LSMinimumSystemVersion</key><string>12.0</string>
<key>NSHighResolutionCapable</key><true/>
</dict></plist>
P
  python3 -I -c 'import sys; from PIL import Image; Image.open(sys.argv[1]).save(sys.argv[2])' "$here/app/icon.png" "$c/Resources/icon.icns"
  "$cache/rcodesign/rcodesign" sign "$work/$1-app/PZ Optimization.app" > "$work/$1-sign.log" 2>&1 || { cat "$work/$1-sign.log" >&2; exit 1; }   # else macOS calls it damaged
  python3 -I - "$work/$1-app" "$rel/PZ-Optimization-Launcher-$([[ $1 == mac-arm64 ]] && echo Mac || echo Mac-Intel).zip" <<'P'
import os, sys, zipfile
root, name = sys.argv[1:]
with zipfile.ZipFile(name, 'w', zipfile.ZIP_DEFLATED) as z:
    for d, _, fs in sorted(os.walk(root)):
        for f in sorted(fs):
            p = os.path.join(d, f); i = zipfile.ZipInfo(os.path.relpath(p, root), (2026, 1, 1, 0, 0, 0))
            i.create_system = 3; i.compress_type = zipfile.ZIP_DEFLATED
            i.external_attr = (0o100755 if '/MacOS/' in p else 0o100644) << 16
            z.writestr(i, open(p, 'rb').read())
P
}

for t in "${@:-all}"; do
  for r in "windows OpenJDK25U-jmods_x64_windows_hotspot_25.0.5.1_2.zip windows windows amd64" "linux OpenJDK25U-jmods_x64_linux_hotspot_25.0.5.1_2.tar.gz linux linux amd64" \
           "mac-arm64 OpenJDK25U-jmods_aarch64_mac_hotspot_25.0.5.1_2.tar.gz macos-arm64 darwin arm64" "mac-x64 OpenJDK25U-jmods_x64_mac_hotspot_25.0.5.1_2.tar.gz macos darwin amd64"; do
    read -r n j l o a <<< "$r"
    [[ $t == all || $t == "$n" ]] && one "$n" "$j" "$l" "$o" "$a"
  done
done
# the sources of the GPL parts in native/android, published beside the executables
src="$out/android/pzopt-launcher-android-sources.tar.gz"
if [[ -f $src ]]; then cp "$src" "$rel/"; else echo "pack: run launcher/android/build.sh first and publish its $(basename "$src") with this release" >&2; fi
rm -rf "$work"
echo "launcher $version"
