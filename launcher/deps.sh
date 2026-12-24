#!/usr/bin/env bash
# Downloads the files of deps.txt whose name matches the pattern, once, into ~/.cache/pzopt-launcher-build, and checks them.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
to="$HOME/.cache/pzopt-launcher-build"; mkdir -p "$to"
while read -r sum url; do
  file=${url##*/}
  [[ $sum == \#* || ! $file =~ ^$1$ ]] && continue
  [[ -f $to/$file ]] && continue
  echo "downloading $file"
  curl -fsSL --retry 2 -o "$to/$file.part" "$url"
  got=$( (sha256sum "$to/$file.part" 2>/dev/null || shasum -a 256 "$to/$file.part") | cut -d' ' -f1)
  [[ $got == "$sum" ]] || { echo "$file is not the file it should be" >&2; exit 1; }
  mv "$to/$file.part" "$to/$file"
done < "$here/deps.txt"
