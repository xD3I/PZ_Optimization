#!/usr/bin/env bash
# The launcher's files for a GitHub release, in build/launcher/release/: pzopt-launcher.zip, launcher.sh, launcher.ps1, and
# assets.txt (one argument for `gh release create` a line). The zip's label carries the launcher's version, which SelfUpdate.kt
# compares with its own: a release of an unchanged launcher offers nobody an update. Not for the Steam Workshop.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
root=$(cd "$here/.." && pwd)
"$here/build.sh"
out="$root/build/launcher"; rel="$out/release"
rm -rf "$rel"; mkdir -p "$rel"
cp "$here/dist/launcher.sh" "$here/dist/launcher.ps1" "$rel/"
version=$(unzip -p "$out/pzopt-launcher.jar" version.txt)
python3 -I - "$out" "$here/dist" "$rel/pzopt-launcher.zip" <<'P'
import sys, zipfile, os
out, dist, name = sys.argv[1:]
files = [(out, 'pzopt-launcher.jar'), (out, 'pzopt-launcher.cmd'), (out, 'pzopt-launcher.bash')] + [(dist, f) for f in ('README.txt', 'launcher.sh', 'launcher.ps1', 'app.png', 'app.ico')]
with zipfile.ZipFile(name, 'w', zipfile.ZIP_DEFLATED) as z:
    for d, f in files:
        i = zipfile.ZipInfo.from_file(os.path.join(d, f), 'pzopt-launcher/' + f)
        i.compress_type = zipfile.ZIP_DEFLATED
        i.external_attr = (0o100755 if f.endswith(('.bash', '.sh')) else 0o100644) << 16
        b = open(os.path.join(d, f), 'rb').read()
        if f == 'README.txt': b = b.replace(b'\n', b'\r\n')
        z.writestr(i, b)
P
printf '%s\n' "$rel/pzopt-launcher.zip#PZ Optimization launcher $version (Windows, Linux, macOS)" "$rel/launcher.ps1" "$rel/launcher.sh" > "$rel/assets.txt"
echo "launcher $version: $(( $(wc -c < "$rel/pzopt-launcher.zip") / 1024 )) KB"
[[ $version != dev* ]] || echo "warning: uncommitted changes in launcher/: this version never updates itself" >&2
