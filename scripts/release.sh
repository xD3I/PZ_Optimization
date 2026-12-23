#!/usr/bin/env bash
# Build the release zip of the class overrides (Windows and Linux) and (optionally) publish it as a
# GitHub release asset.
#
#   scripts/release.sh            # build + test + zip into build/pzopt-<rev>-classes.zip
#   scripts/release.sh --publish  # ...and gh release create b<version>-<yyyymmdd>-<hhmm>-<commit> (UTC) with the zip +
#                                 # install.sh/.ps1 + uninstall.sh/.ps1; GitHub lists releases by creation day, then by tag name
#   scripts/release.sh --publish --notes "<summary>"      # the release's summary with some numbers (markdown, may be
#                                                         # several lines: --notes "$(cat notes.md)")
#
# Release notes (maintainer, 2026-12-14): the Prebuilt line, then the --notes summary, then the settings this release adds
# (scripts/release-settings.py: key - name in the menu - menu category - short description, against the previous release
# tag), then the install / sha256 line. scripts/discord-announce.py posts the part between the Prebuilt and Install lines.
#
# The zip is the flat content of build/classes/ (class files, media/lua, pzopt/build-info)
# plus a manifest pzopt-files.txt listing every entry, which the Windows uninstall step in
# docs/windows-test.md reads back. Nothing is compiled on Windows: the runtime guard
# (pzopt.Overrides) compares the game revision and the sha256 of every shadowed stock class
# against the Windows jar and runs stock if anything differs.
#
# Publishing requires HEAD to be pushed (the tag targets the full commit SHA) and a clean
# tree under src/ so the tag really describes the bytes in the zip.
set -euo pipefail

REPO="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$REPO"

publish=0; extra_notes=""
while [[ $# -gt 0 ]]; do
  case "$1" in
    --publish) publish=1 ;;
    --notes) extra_notes="$2"; shift ;;
    -h|--help) sed -n '2,16p' "$0"; exit 0 ;;
    *) echo "unknown argument: $1" >&2; exit 2 ;;
  esac
  shift
done

if [[ $publish -eq 1 ]]; then
  command -v gh >/dev/null || { echo "gh not on PATH" >&2; exit 1; }
  if [[ -n "$(git status --porcelain -- src scripts/build.sh)" ]]; then
    echo "uncommitted changes under src/ (or build.sh); commit or stash before publishing" >&2
    exit 1
  fi
  git fetch -q origin
  if ! git merge-base --is-ancestor HEAD origin/master; then
    echo "HEAD is not on origin/master; push first (the release tag targets this commit)" >&2
    exit 1
  fi
fi

# No native libraries in a release (2026-09-22, the maintainer's call): the DLSS shim would add NVIDIA's 58 MB
# library, Windows cannot use the .so, and the Workshop uploader bans the extension. PZOPT_DLSS=1 overrides.
export PZOPT_DLSS="${PZOPT_DLSS:-0}"
scripts/build.sh
scripts/test.sh

rm -f build/pzopt-files.txt build/classes/pzopt-files.txt
# no `zip` binary on this machine; Python's zipfile writes the same archive
read -r zipname sha nfiles < <(python3 - <<'EOF'
import os, re, zipfile, hashlib
root = 'build/classes'
rev = re.search(r'^revision=(\S+)', open(f'{root}/pzopt/build-info.properties').read(), re.M).group(1)
files = sorted(os.path.relpath(os.path.join(d, f), root) for d, _, fs in os.walk(root) for f in fs)
name = f'build/pzopt-{rev}-classes.zip'
with zipfile.ZipFile(name, 'w', zipfile.ZIP_DEFLATED) as z:
    for f in files:
        z.write(os.path.join(root, f), f)
    z.writestr('pzopt-files.txt', '\n'.join(files + ['pzopt-files.txt']) + '\n')
print(name, hashlib.sha256(open(name, 'rb').read()).hexdigest(), len(files) + 1)
EOF
)
rev=$(sed -n 's/^revision=//p' build/classes/pzopt/build-info.properties)
echo "wrote $zipname ($nfiles manifest entries, $(stat -c %s "$zipname") bytes)"
echo "sha256 $sha"

# The launcher (launcher/pack.sh): pzopt-launcher.zip and its installers, assets of the release beside the classes, not of
# the Workshop item. Players' launchers update themselves from the newest release that carries it.
launcher/pack.sh
mapfile -t launcher_assets < build/launcher/release/assets.txt

[[ $publish -eq 1 ]] || exit 0
grep -q '#PZ Optimization launcher 2' build/launcher/release/assets.txt || { echo "the launcher has no version: commit launcher/, install.sh, install.ps1 first" >&2; exit 1; }

short=$(git rev-parse --short HEAD)
full=$(git rev-parse HEAD)
version=$(sed -n 's/.*Build \(42\.[0-9.]*\).*/\1/p' docs/windows-test.md | head -1)
[[ -n "$version" ]] || { echo "no 'Build 42.x' target line in docs/windows-test.md" >&2; exit 1; }
# b + the game version, then the UTC time: within one creation day GitHub's list is by tag name, newest first,
# except that names that parse as versions (42.20.4-...) rank above the rest; the b keeps every tag a plain name
tag="b${version}-$(date -u +%Y%m%d-%H%M)-${short}"
if gh release list --limit 1000 --json tagName -q '.[].tagName' | grep -q -- "-${short}\$"; then
  echo "a release of $short already exists; delete it or commit first" >&2
  exit 1
fi
notes="Prebuilt class overrides for Windows, Linux and macOS, built $(date -u +%Y-%m-%d) from $short for game revision $rev${version:+ (Build $version)}."
[[ -n "$extra_notes" ]] && notes="$notes"$'\n\n'"$extra_notes"
settings=$(python3 scripts/release-settings.py) || { echo "scripts/release-settings.py failed" >&2; exit 1; }
[[ -n "$settings" ]] && notes="$notes"$'\n\n'"$settings"
notes="$notes"$'\n\n'"Install with install.ps1 (Windows) or install.sh (Linux, macOS) from this release, or unpack the zip into the game folder by hand (README; $nfiles manifest entries). sha256 $sha"
notes="$notes"$'\n\n'"The launcher (saves, mods, settings and separate game copies in one window): \`irm https://github.com/xD3I/PZ_Optimization/releases/latest/download/launcher.ps1 | iex\` in PowerShell, \`curl -fsSL https://github.com/xD3I/PZ_Optimization/releases/latest/download/launcher.sh | bash\` on Linux and macOS, or unpack pzopt-launcher.zip and start pzopt-launcher.cmd / pzopt-launcher.bash."
# uninstall.ps1 / uninstall.sh: the uninstall one-liners without arguments (irm .../uninstall.ps1 | iex): Steam turns a
# URL followed by ")))" into a broken link, and players typed -Uninstall in the wrong place (2026-10-07)
gh release create "$tag" "$zipname" install.sh install.ps1 uninstall.sh uninstall.ps1 "${launcher_assets[@]}" --target "$full" \
  --title "Build $version ($rev) from $short" --notes "$notes"
gh release view "$tag" --json url,assets -q '.url, (.assets[] | .name + " " + (.size|tostring))'
