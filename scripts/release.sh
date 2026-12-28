#!/usr/bin/env bash
# Build the release zip of the class overrides (Windows and Linux) and (optionally) publish it as a
# GitHub release asset.
#
#   scripts/release.sh            # build + test + zip into build/pzopt-<rev>-classes.zip
#   scripts/release.sh --publish  # ...and gh release create b<version>-<yyyymmdd>-<hhmm>-<commit> (UTC) with the zip +
#                                 # install.sh/.ps1 + uninstall.sh/.ps1; GitHub lists releases by creation day, then by tag name
#   scripts/release.sh --status   # each game version's branch: how far behind origin/master, and the newest commit a release can have
#   scripts/release.sh --for <commit>   # on a version branch: build + test + zip for the release of that master commit
#   scripts/release.sh --publish --notes "<summary>"      # the release's summary with some numbers (markdown, may be
#                                                         # several lines: --notes "$(cat notes.md)")
#
# A release is for the current game version only, master's row in scripts/versions.conf (maintainer, 2026-12-24). Players of an
# older game keep the newest release that has a zip for it: installers and updaters pick by the game's revision.
# Only when the maintainer asks for the older versions too: --publish --all-versions, which needs a zip for every row. Such a
# release is made of the newest master commit all version branches contain (merge master into each, never the other way). With M:
#   in a checkout of each version branch (pushed):  PZ_DIR=<its install> scripts/release.sh --for M
#   in a checkout of M:                             scripts/release.sh --publish --all-versions --notes "..."
# --for leaves its zip in ~/.cache/pzopt-release/<M>/; --all-versions refuses when one is missing or was not built from M.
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

publish=0; extra_notes=""; for_commit=""; status=0; all_versions=0
while [[ $# -gt 0 ]]; do
  case "$1" in
    --publish) publish=1 ;;
    --status) status=1 ;;
    --all-versions) all_versions=1 ;;
    --for) for_commit="${2:?--for needs a master commit}"; shift ;;
    --notes) extra_notes="$2"; shift ;;
    -h|--help) sed -n '2,32p' "$0"; exit 0 ;;
    *) echo "unknown argument: $1" >&2; exit 2 ;;
  esac
  shift
done

# scripts/versions.conf: "<branch> <revision> <version> <install>" per line
versions() { grep -vE '^[[:space:]]*(#|$)' scripts/versions.conf; }

if [[ $status -eq 1 ]]; then
  git fetch -q origin
  heads=(origin/master); missing=0
  while read -r branch rev version _; do
    if ! git rev-parse -q --verify "origin/$branch" >/dev/null; then echo "$branch: Build $version, $rev: not on GitHub"; missing=1; continue; fi
    heads+=("origin/$branch")
    printf '%-15s Build %-8s %s  %s commits behind master\n' "$branch" "$version" "$rev" "$(git rev-list --count "origin/$branch..origin/master")"
  done < <(versions)
  [[ $missing -eq 0 ]] || { echo "no release possible: a branch of scripts/versions.conf is missing" >&2; exit 1; }
  m=$(git merge-base --octopus "${heads[@]}")
  echo "newest master commit in every branch: $(git log -1 --format='%h %s' "$m")"
  exit 0
fi

if [[ -n "$for_commit" ]]; then
  [[ $publish -eq 0 ]] || { echo "--for builds a version branch's zip; --publish runs on the master commit" >&2; exit 2; }
  full_for=$(git rev-parse -q --verify "$for_commit^{commit}") || { echo "no such commit: $for_commit" >&2; exit 1; }
  git merge-base --is-ancestor "$full_for" HEAD || { echo "this branch does not contain $for_commit: merge master into it first" >&2; exit 1; }
  [[ -z "$(git status --porcelain -- src scripts/build.sh)" ]] || { echo "uncommitted changes under src/ (or build.sh); commit first" >&2; exit 1; }
  PZOPT_RELEASE_COMMIT=$(git rev-parse --short "$full_for"); export PZOPT_RELEASE_COMMIT
fi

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
PZOPT_BUILD_FULL=1 scripts/build.sh   # a release never leans on kept results
scripts/test.sh --full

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

if [[ -n "$for_commit" ]]; then
  mkdir -p "$HOME/.cache/pzopt-release/$PZOPT_RELEASE_COMMIT"
  cp "$zipname" "$HOME/.cache/pzopt-release/$PZOPT_RELEASE_COMMIT/"
  echo "ready for the release of $PZOPT_RELEASE_COMMIT: ~/.cache/pzopt-release/$PZOPT_RELEASE_COMMIT/$(basename "$zipname")"
fi
[[ $publish -eq 1 ]] || exit 0

short=$(git rev-parse --short HEAD)
full=$(git rev-parse HEAD)
version=$(versions | awk -v r="$rev" '$1 == "master" && $2 == r { print $3 }')
[[ -n "$version" ]] || { echo "scripts/versions.conf: master's row is not for game revision $rev" >&2; exit 1; }

# with --all-versions, the version branches' zips: each built by --for from exactly this commit, by a pushed state of its branch
zips=("$zipname"); others=""; bad=0
while read -r branch vrev vversion _; do
  [[ "$branch" != master ]] || continue
  z="$HOME/.cache/pzopt-release/$short/pzopt-$vrev-classes.zip"
  if [[ ! -f "$z" ]]; then
    behind="its branch contains $short: build it with release.sh --for $short"
    git merge-base --is-ancestor "$full" "origin/$branch" 2>/dev/null || behind="$branch does not contain $short yet: merge master into it"
    echo "Build $vversion: no zip ($behind)" >&2; bad=1; continue
  fi
  info=$(unzip -p "$z" pzopt/build-info.properties)
  vcommit=$(sed -n 's/^commit=//p' <<< "$info"); vsource=$(sed -n 's/^source=//p' <<< "$info")
  if [[ "$(sed -n 's/^revision=//p' <<< "$info")" != "$vrev" || "$vcommit" != "$short" ]]; then
    echo "Build $vversion: $z was not built for revision $vrev and commit $short (commit=$vcommit)" >&2; bad=1; continue
  fi
  if ! git merge-base --is-ancestor "$vsource" "origin/$branch" 2>/dev/null; then
    echo "Build $vversion: its source commit $vsource is not on origin/$branch; push the branch" >&2; bad=1; continue
  fi
  zips+=("$z")
  others+=$'\n'"- Build $vversion: \`$(basename "$z")\`, from $vsource, sha256 $(sha256sum "$z" | cut -d' ' -f1)"
done < <([[ $all_versions -eq 0 ]] || versions)
[[ $bad -eq 0 ]] || { echo "not published: --all-versions needs a zip for every game version of scripts/versions.conf" >&2; exit 1; }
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
# after the Install line: discord-announce.py posts only what stands between Prebuilt and Install
[[ -n "$others" ]] && notes="$notes"$'\n\n'"The same changes for older game versions (the installers and the in-game updater pick the zip of your game):$others"
# uninstall.ps1 / uninstall.sh: the uninstall one-liners without arguments (irm .../uninstall.ps1 | iex): Steam turns a
# URL followed by ")))" into a broken link, and players typed -Uninstall in the wrong place (2026-10-07)
# a draft first, then one zip after the other, public once all are there: four zips of 46 MB sent at once timed out (HTTP 408, 2026-12-24)
gh release create "$tag" --draft install.sh install.ps1 uninstall.sh uninstall.ps1 --target "$full" \
  --title "Build $version ($rev) from $short" --notes "$notes"
for z in "${zips[@]}"; do
  for try in 1 2 3 4 5; do
    gh release upload "$tag" "$z" --clobber && break
    [[ $try -lt 5 ]] || { echo "not published: $z does not upload; $tag stays a draft on GitHub" >&2; exit 1; }
    sleep 10
  done
done
n=$(gh release view "$tag" --json assets -q '[.assets[] | select(.state == "uploaded")] | length')
[[ "$n" == $((${#zips[@]} + 4)) ]] || { echo "not published: $n files uploaded of $((${#zips[@]} + 4)); $tag stays a draft on GitHub" >&2; exit 1; }
gh release edit "$tag" --draft=false
gh release view "$tag" --json url,assets -q '.url, (.assets[] | .name + " " + (.size|tostring))'
