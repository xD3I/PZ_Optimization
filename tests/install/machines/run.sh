#!/bin/bash
# On the machine itself: run.sh <launcher's app folder> <game folder> <zip> <step>...   (what the folder holds: InstallDrive.jar, UpSwap's classes)
# Serves the unpublished zip under a tag of its own, and the files of releases found in cache/ (<tag>.zip); all else goes to GitHub as it is.
set -u
here=$(cd "$(dirname "$0")" && pwd); app=$1; game=$2; zip=$3; shift 3
tag="b42.23.0-20261227-2300-0a7c4e55"; root="$here/${WORK:-work}"; mkdir -p "$here/bin" "$root"
[ -f "$here/releases.json" ] && cp "$here/releases.json" "$root/"   # as after an earlier start: GitHub answers 60 requests an hour
RC=$(command -v curl); RG=$(command -v gh || true)
cat > "$here/bin/curl" <<S
#!/bin/bash
out=""; for ((i = 1; i <= \$#; i++)); do [ "\${!i}" = -o ] && { j=\$((i + 1)); out="\${!j}"; }; done
case "\$*" in
  *releases/download/$tag/*) cp "$zip" "\$out"; printf 200; exit ;;
  */releases/download/*) t="\$*"; t=\${t##*/releases/download/}; t=\${t%%/*}; [ -f "$here/cache/\$t.zip" ] && { cp "$here/cache/\$t.zip" "\$out"; printf 200; exit; } ;;
esac
exec "$RC" "\$@"
S
[ -z "$RG" ] || cat > "$here/bin/gh" <<S
#!/bin/bash
case "\$*" in *"release download $tag"*) while [ "\$1" != -D ]; do shift; done; cp "$zip" "\$2/"; exit ;;
  "release download"*) if [ -f "$here/cache/\$3.zip" ]; then t=\$3; while [ "\$1" != -p ]; do shift; done; f=\$2; while [ "\$1" != -D ]; do shift; done; cp "$here/cache/\$t.zip" "\$2/\$f"; exit; fi ;;
esac
exec "$RG" "\$@"
S
chmod +x "$here"/bin/*
p=$(pgrep -o plasmashell || pgrep -o kded6 || true)
if [ -n "$p" ] && [ -d /proc/$p ]; then for v in DISPLAY WAYLAND_DISPLAY XAUTHORITY DBUS_SESSION_BUS_ADDRESS XDG_SESSION_TYPE XDG_CURRENT_DESKTOP XDG_RUNTIME_DIR; do
  val=$(tr '\0' '\n' < /proc/$p/environ 2>/dev/null | sed -n "s/^$v=//p" | head -1); [ -n "$val" ] && export "$v=$val"; done; fi
for e in ${GAME_ENV:-}; do export "$e"; done
PATH="$here/bin:$PATH" exec "$app/runtime/bin/java" -cp "$here/InstallDrive.jar:$app/lib/*" pzopt.launcher.InstallDriveKt "$game" "$root" "$zip" "$tag" "$here/swap" "$@"
