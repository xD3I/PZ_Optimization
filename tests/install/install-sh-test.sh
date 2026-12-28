#!/usr/bin/env bash
# install.sh on a fake game folder (2026-10-07, the Workshop "can't uninstall" reports): install from a folder, the
# double-click uninstaller files listed and removed, uninstall, an install cut short before its manifest (replaced), a
# class file another Java mod put there (refused, --force moves it aside), and --uninstall without any list (finds what
# is ours, leaves the other mod's file and the stock files). HOME points at the test folder: the real ~/Zomboid is never
# touched. Run: tests/install/install-sh-test.sh
set -uo pipefail
REPO="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
T=$(mktemp -d)
trap 'rm -rf "$T"' EXIT
export HOME="$T/home"
mkdir -p "$HOME/Zomboid/pzopt" "$HOME/Zomboid/Lua"
fail=0
check() { if eval "$1"; then :; else echo "FAIL: $2" >&2; fail=1; fi; }

G="$T/game"
mkdir -p "$G/media/lua/client"
echo stock > "$G/media/lua/client/Stock.lua"
printf '{"mainClass":"zombie/gameStates/MainScreenState","classpath":[".","projectzomboid.jar"],"vmArgs":["-Xmx3072m"]}' > "$G/ProjectZomboid64.json"
python3 - "$G/projectzomboid.jar" <<'EOF'
import sys, zipfile
with zipfile.ZipFile(sys.argv[1], 'w') as z:
    z.writestr('zombie/GitVersion.class', b'\xca\xfe\xba\xbe REVISION 4a0e9546ec ')
EOF

# the release, unpacked (what the Workshop item's pzopt-classes/ holds)
R="$T/release"
mkdir -p "$R/pzopt/uninstall" "$R/zombie/iso" "$R/zombie/core" "$R/media/lua/client/pzopt"
printf 'revision=4a0e9546ec\ncommit=abc1234\nbuilt=1\n' > "$R/pzopt/build-info.properties"
printf 'class Overrides' > "$R/pzopt/Overrides.class"
printf 'calls pzopt/Overrides' > "$R/zombie/iso/IsoChunkMap.class"
printf 'inner' > "$R/zombie/iso/IsoChunkMap\$Inner.class"
printf 'no reference to the package' > "$R/zombie/FliesSound.class"
printf 'calls pzopt/Config' > "$R/zombie/core/PerformanceSettings.class"
echo 'lua' > "$R/media/lua/client/pzopt/tab.lua"
cp "$REPO/install.sh" "$R/pzopt/uninstall/install.bash"
cp "$REPO/src/uninstall/Uninstall-PZ-Optimization.cmd" "$REPO/src/uninstall/uninstall-pz-optimization.bash" "$R/"
(cd "$R" && find . -type f | sed 's#^\./##' | LC_ALL=C sort; echo pzopt-files.txt) > "$T/list" && mv "$T/list" "$R/pzopt-files.txt"

run() { bash "$REPO/install.sh" --dir "$G" "$@" > "$T/out" 2>&1; }

# 1. install
run --from "$R"; rc=$?
check '[[ $rc -eq 0 ]]' "install exits 0: $(cat "$T/out")"
check '[[ -f "$G/zombie/iso/IsoChunkMap.class" && -f "$G/uninstall-pz-optimization.bash" && -f "$G/Uninstall-PZ-Optimization.cmd" ]]' "install copies the classes and the uninstallers"
check 'grep -q "^uninstall-pz-optimization.bash [0-9a-f]\{64\}$" "$G/pzopt-installed.txt"' "manifest lists the uninstaller with its hash"
check '! grep -q "^# unfinished" "$G/pzopt-installed.txt"' "the final manifest has no unfinished line"

# 2. the in-folder uninstaller (pzopt/uninstall/install.bash, a temp copy) removes everything, the stock files stay
echo "x" > "$HOME/Zomboid/pzopt/uninstall-files.txt"; echo "action=removed" > "$HOME/Zomboid/Lua/pzopt-boot-repair.txt"
bash "$G/uninstall-pz-optimization.bash" > "$T/out" 2>&1; rc=$?
check '[[ $rc -eq 0 ]]' "uninstaller exits 0: $(cat "$T/out")"
check '[[ ! -e "$G/zombie" && ! -e "$G/pzopt" && ! -e "$G/media/lua/client/pzopt" && ! -e "$G/pzopt-installed.txt" ]]' "uninstall removes every file and emptied folder: $(cd "$G" && find . -type f | head)"
check '[[ ! -e "$G/uninstall-pz-optimization.bash" && ! -e "$G/Uninstall-PZ-Optimization.cmd" ]]' "uninstall removes the uninstallers"
check '[[ -f "$G/projectzomboid.jar" && -f "$G/media/lua/client/Stock.lua" ]]' "stock files stay"
check '[[ ! -e "$HOME/Zomboid/pzopt/uninstall-files.txt" && ! -e "$HOME/Zomboid/Lua/pzopt-boot-repair.txt" ]]' "the game's notes about the old install are cleared"

# 3. an install cut short before its manifest (old installers): ours, replaced
mkdir -p "$G/zombie/iso"; cp "$R/zombie/iso/IsoChunkMap.class" "$G/zombie/iso/"; cp "$R/zombie/FliesSound.class" "$G/zombie/"
run --from "$R"; rc=$?
check '[[ $rc -eq 0 ]] && grep -q "replacing" "$T/out"' "an unfinished install is replaced: $(cat "$T/out")"
check '! ls "$HOME/Zomboid/pzopt/replaced-files" >/dev/null 2>&1 || [[ -z "$(find "$HOME/Zomboid/pzopt/replaced-files" -name IsoChunkMap.class)" ]]' "our own leftover is not treated as another mod's"
run --uninstall

# 4. another mod's IsoChunkMap.class: refused, --force moves it aside
mkdir -p "$G/zombie/iso"; printf 'Better Vehicle Dynamics' > "$G/zombie/iso/IsoChunkMap.class"
run --from "$R"; rc=$?
check '[[ $rc -ne 0 ]] && grep -q "not PZ Optimization" "$T/out"' "another mod's class is refused: $(cat "$T/out")"
check '[[ "$(cat "$G/zombie/iso/IsoChunkMap.class")" == "Better Vehicle Dynamics" ]]' "the other mod's file is untouched after a refusal"
run --from "$R" --force; rc=$?
check '[[ $rc -eq 0 ]]' "--force installs: $(cat "$T/out")"
check '[[ "$(cat "$(find "$HOME/Zomboid/pzopt/replaced-files" -name IsoChunkMap.class | head -1)")" == "Better Vehicle Dynamics" ]]' "--force moved the other mod's file aside"

# 5. no manifest, no pzopt-files.txt: --uninstall finds ours (FliesSound only by the Workshop copy's list) and keeps the other mod's file
run --uninstall
mkdir -p "$G/zombie/iso" "$G/zombie/core" "$G/pzopt" "$G/media/lua/client/pzopt"
cp "$R/zombie/core/PerformanceSettings.class" "$G/zombie/core/"; cp "$R/pzopt/Overrides.class" "$G/pzopt/"; cp "$R/zombie/FliesSound.class" "$G/zombie/"
cp "$R/media/lua/client/pzopt/tab.lua" "$G/media/lua/client/pzopt/"; printf 'Better Vehicle Dynamics' > "$G/zombie/iso/IsoChunkMap.class"
W="$T/steamapps/workshop/content/108600/3805285544/mods/PZ_Optimization/42"
mkdir -p "$W" "$T/steamapps/common"; cp -r "$R" "$W/pzopt-classes"; mv "$G" "$T/steamapps/common/ProjectZomboid"; G="$T/steamapps/common/ProjectZomboid"
run --uninstall; rc=$?
check '[[ $rc -eq 0 ]] && grep -q "no list of installed files" "$T/out"' "uninstall without a list scans: $(cat "$T/out")"
check '[[ ! -e "$G/zombie/core/PerformanceSettings.class" && ! -e "$G/pzopt" && ! -e "$G/media/lua/client/pzopt" && ! -e "$G/zombie/FliesSound.class" ]]' "the scan removes ours: $(cd "$G" && find . -type f)"
check '[[ "$(cat "$G/zombie/iso/IsoChunkMap.class")" == "Better Vehicle Dynamics" ]]' "the scan keeps the other mod's file"
check '[[ -f "$G/media/lua/client/Stock.lua" ]]' "the scan keeps stock files"

# A signed game's release (pzopt/agent/pzopt-agent.jar): the launcher argument goes in with the install, exactly once, and
# out with every removal, or the JVM would refuse to start without the agent's jar.
rm -f "$G/zombie/iso/IsoChunkMap.class"
mkdir -p "$R/pzopt/agent" "$R/pzopt/overrides/zombie/iso"; printf 'agent jar' > "$R/pzopt/agent/pzopt-agent.jar"
printf 'calls pzopt/Overrides' > "$R/pzopt/overrides/zombie/iso/IsoCell.class"
(cd "$R" && rm -f pzopt-files.txt; find . -type f | sed 's#^\./##' | LC_ALL=C sort; echo pzopt-files.txt) > "$T/list" && mv "$T/list" "$R/pzopt-files.txt"
agents() { grep -o 'javaagent:pzopt/agent/pzopt-agent.jar' "$G/ProjectZomboid64.json" | wc -l | tr -d ' '; }
run --from "$R"; rc=$?
check '[[ $rc -eq 0 && "$(agents)" == 1 ]]' "the install adds the agent argument once: $(cat "$T/out")"
python3 -c 'import json,sys; v=json.load(open(sys.argv[1]))["vmArgs"]; sys.exit(0 if v[0].startswith("-javaagent:") and "-Xmx3072m" in v else 1)' "$G/ProjectZomboid64.json"
check '[[ $? -eq 0 ]]' "the agent argument comes first, the player's arguments stay"
run --from "$R"; rc=$?
check '[[ $rc -eq 0 && "$(agents)" == 1 ]]' "a reinstall keeps one agent argument: $(cat "$T/out")"
# a launcher left in the start-up cache form (an unsigned game jar until 2026-12-28): the reinstall is the way out, so it must not refuse
python3 -c 'import json,sys; p=sys.argv[1]; j=json.load(open(p)); j["classpath"]=["pzopt/aot/pzopt.jar","projectzomboid.jar"]; j["vmArgs"]+=["-XX:AOTCache=pzopt/aot/pzopt.aot","-Xlog:aot=info:file=pzopt/aot/aot.log::filecount=0"]; json.dump(j,open(p,"w"))' "$G/ProjectZomboid64.json"
mkdir -p "$G/pzopt/aot"; printf 'jar' > "$G/pzopt/aot/pzopt.jar"
run --from "$R"; rc=$?
check '[[ $rc -eq 0 && "$(agents)" == 1 && ! -e "$G/pzopt/aot" ]] && ! grep -q aot "$G/ProjectZomboid64.json" && tr -d "[:space:]" < "$G/ProjectZomboid64.json" | grep -q "\"classpath\":\[\".\",\"projectzomboid.jar\""' "a reinstall takes the launcher out of the cache form: $(cat "$T/out")"
run --uninstall; rc=$?
check '[[ $rc -eq 0 && "$(agents)" == 0 && ! -e "$G/pzopt" ]]' "the uninstall removes the argument and the agent: $(cat "$T/out")"
mkdir -p "$G/pzopt/agent"; printf 'agent jar' > "$G/pzopt/agent/pzopt-agent.jar"
python3 -c 'import json,sys; p=sys.argv[1]; j=json.load(open(p)); j["vmArgs"].insert(0,"-javaagent:pzopt/agent/pzopt-agent.jar"); json.dump(j,open(p,"w"))' "$G/ProjectZomboid64.json"
run --uninstall; rc=$?
check '[[ $rc -eq 0 && "$(agents)" == 0 ]]' "an uninstall without a list removes the argument too: $(cat "$T/out")"

# scripts/pzopt.sh install on an installed game refuses, and the launcher keeps the agent: stripping it first left the mod
# off at the next launch with nothing said (2026-11-05)
printf '# files\n' > "$G/pzopt-installed.txt"
python3 -c 'import json,sys; p=sys.argv[1]; j=json.load(open(p)); j["vmArgs"].insert(0,"-javaagent:pzopt/agent/pzopt-agent.jar"); json.dump(j,open(p,"w"))' "$G/ProjectZomboid64.json"
PZ_DIR="$G" bash "$REPO/scripts/pzopt.sh" install > "$T/out" 2>&1; rc=$?
check '[[ $rc -ne 0 && "$(agents)" == 1 ]] && grep -q "already installed" "$T/out"' "a refused pzopt.sh install keeps the agent argument (rc=$rc, $(agents)): $(cat "$T/out")"

# pzopt.sh status names the agent argument: files without it run stock on a signed jar (2026-11-11)
mkdir -p "$G/pzopt/agent"; printf 'agent jar' > "$G/pzopt/agent/pzopt-agent.jar"
PZ_DIR="$G" bash "$REPO/scripts/pzopt.sh" status > "$T/out" 2>&1
check 'grep -q "^agent: *in ProjectZomboid64.json vmArgs" "$T/out"' "status reports the agent argument: $(cat "$T/out")"
python3 -c 'import json,sys; p=sys.argv[1]; j=json.load(open(p)); j["vmArgs"]=[x for x in j["vmArgs"] if not x.startswith("-javaagent:")]; json.dump(j,open(p,"w"))' "$G/ProjectZomboid64.json"
PZ_DIR="$G" bash "$REPO/scripts/pzopt.sh" status > "$T/out" 2>&1
check 'grep -q "^agent: *MISSING" "$T/out"' "status reports a missing agent argument: $(cat "$T/out")"
rm -rf "$G/pzopt/agent"
rm -f "$G/pzopt-installed.txt"
# 6. download from release API with large payload (> 128 KB, avoids Argument list too long on Linux)
ZIP="$T/mock.zip"
(cd "$R" && python3 -c '
import zipfile, os, sys
with zipfile.ZipFile(sys.argv[1], "w") as z:
    for root, dirs, files in os.walk("."):
        for f in files:
            p = os.path.relpath(os.path.join(root, f), ".")
            z.write(p)
' "$ZIP")
BIN="$T/bin"
mkdir -p "$BIN"
cat << 'MOCK' > "$BIN/curl"
#!/usr/bin/env bash
out=""
while [[ $# -gt 0 ]]; do
  case "$1" in
    -o) out="$2"; shift 2 ;;
    *)
      if [[ "$1" == *"/releases/download/v-old/pzopt-4a0e9546ec-classes.zip" ]]; then      # a release's file at its fixed address
        cp "$MOCK_ZIP" "$out"; printf 200; exit 0
      elif [[ "$1" == *"/releases/download/v-cut/"* ]]; then      # the connection is lost on the way
        head -c 200 "$MOCK_ZIP" > "$out"; printf 200; exit 18
      elif [[ "$1" == *"/releases/download/"* || "$1" == *"/releases/latest/download/"* ]]; then
        echo "Not Found" > "$out"; printf 404; exit 0
      elif [[ -n "${MOCK_LIMIT:-}" && "$1" == *"api.github.com"* ]]; then      # the list: refused
        exit 22
      elif [[ "$1" == *"/releases?per_page=100&page=1" ]]; then      # full of newer games' releases
        python3 -c '
import json
print(json.dumps([{"tag_name": f"n{i}", "published_at": "2026-12-01T00:00:00Z", "assets": [{"name": "pzopt-ffffffffff-classes.zip", "url": "http://x"}]} for i in range(100)]))
'
        exit 0
      elif [[ "$1" == *"/releases?per_page=100&page=2" ]]; then
        python3 -c '
import json
assets = [{"name": "pzopt-4a0e9546ec-classes.zip", "url": "mock://asset"}]
items = [{"tag_name": f"v{i}", "published_at": f"2026-10-{i:02d}T00:00:00Z", "assets": assets if i == 5 else [{"name": "other.zip", "url": "http://x" * 2000}]} for i in range(50)]
print(json.dumps(items))
'
        exit 0
      fi
      shift
      ;;
  esac
done
if [[ -n "$out" ]]; then
  cp "$MOCK_ZIP" "$out"
else
  cat "$MOCK_ZIP"
fi
MOCK
chmod +x "$BIN/curl"
# remove workshop copy and other mod class so install.sh downloads release zip cleanly
rm -rf "$W" "$G/zombie"
MOCK_ZIP="$ZIP" PATH="$BIN:$PATH" run; rc=$?
check '[[ $rc -eq 0 ]]' "download and install with >128KB releases JSON succeeds: $(cat "$T/out")"
check '[[ -f "$G/zombie/iso/IsoChunkMap.class" ]]' "mock release classes installed"
check 'grep -q "from release v5$" "$T/out"' "an older game's newest release is found on the list's second page: $(cat "$T/out")"
MOCK_ZIP="$ZIP" PATH="$BIN:$PATH" run --tag v-old; rc=$?
check '[[ $rc -eq 0 ]] && grep -q "from release v-old$" "$T/out"' "a release is installed by its tag, whatever its place in the list: $(cat "$T/out")"
had=$(agents); MOCK_ZIP="$ZIP" PATH="$BIN:$PATH" run --tag v-none; rc=$?
check '[[ $rc -ne 0 ]] && grep -q "release v-none has no pzopt-4a0e9546ec-classes.zip" "$T/out"' "a tag that does not exist is said: $(cat "$T/out")"
check '[[ -f "$G/pzopt-installed.txt" && -f "$G/zombie/iso/IsoChunkMap.class" && "$(agents)" == "$had" ]]' "an install that finds no release leaves the installed build as it is"
MOCK_ZIP="$ZIP" PATH="$BIN:$PATH" run --tag v-cut; rc=$?
check '[[ $rc -ne 0 && -f "$G/zombie/iso/IsoChunkMap.class" ]] && grep -q "could not download" "$T/out"' "a download cut short is not installed: $(cat "$T/out")"
MOCK_LIMIT=1 MOCK_ZIP="$ZIP" PATH="$BIN:$PATH" run; rc=$?
check '[[ $rc -ne 0 && -f "$G/zombie/iso/IsoChunkMap.class" ]] && grep -q "60 requests" "$T/out"' "the list refused by GitHub is said: $(cat "$T/out")"
MOCK_LIMIT=1 MOCK_ZIP="$ZIP" PATH="$BIN:$PATH" run --tag v-old; rc=$?
check '[[ $rc -eq 0 ]]' "a release by its tag needs no list: $(cat "$T/out")"
printf 'not a zip' > "$T/broken.zip"; run --zip "$T/broken.zip"; rc=$?
check '[[ $rc -ne 0 && -f "$G/zombie/iso/IsoChunkMap.class" ]]' "a broken download leaves the installed build as it is: $(cat "$T/out")"

# 7. the Windows version of the game under Proton (2026-12-17, a Linux player's game that no longer started): refused with
# nothing changed, also with an earlier install in it; --status and --uninstall still work; --proton installs anyway; the
# Linux version (its own launcher there) is not mistaken for it
run --uninstall; rm -rf "$G/zombie" "$G/pzopt"
mkdir -p "$R/pzopt/agent"; printf 'agent jar' > "$R/pzopt/agent/pzopt-agent.jar"
(cd "$R" && rm -f pzopt-files.txt; find . -type f | sed 's#^\./##' | LC_ALL=C sort; echo pzopt-files.txt) > "$T/list" && mv "$T/list" "$R/pzopt-files.txt"
tree() { (cd "$G" && find . -type f -exec cksum {} + | LC_ALL=C sort -k3); }
: > "$G/ProjectZomboid64.exe"; before=$(tree)
run --from "$R"; rc=$?
check '[[ $rc -eq 1 ]] && grep -q "Windows version of Project Zomboid" "$T/out" && grep -q "Nothing was installed or changed" "$T/out"' "a Windows copy is refused: $(cat "$T/out")"
check '[[ "$(tree)" == "$before" ]]' "a refused install changes nothing in the Windows copy"
check 'grep -qF "$T/steamapps/compatdata/108600/pfx/drive_c/users/steamuser/Zomboid" "$T/out"' "the refusal names the Proton saves folder: $(cat "$T/out")"
check 'grep -q "YOUR SAVES" "$T/out" && grep -qF "steamuser/Zomboid/Saves" "$T/out" && grep -qF "$HOME/Zomboid/Saves" "$T/out"' "the refusal says the saves must be copied, from where and to where: $(cat "$T/out")"
check '! grep -q "already in this Windows version" "$T/out"' "no removal hint without an earlier install"
run --from "$R" --proton; rc=$?
check '[[ $rc -eq 0 && "$(agents)" == 1 ]]' "--proton installs into the Windows copy: $(cat "$T/out")"
before=$(tree); run --from "$R"; rc=$?
check '[[ $rc -eq 1 && "$(tree)" == "$before" ]] && grep -q "run this installer with --uninstall" "$T/out"' "an earlier install in a Windows copy is left alone and the way out named: $(cat "$T/out")"
run --status; rc=$?
check '[[ $rc -eq 0 ]] && grep -q "^installed: *yes" "$T/out"' "--status works on a Windows copy: $(cat "$T/out")"
run --uninstall; rc=$?
check '[[ $rc -eq 0 && "$(agents)" == 0 && ! -e "$G/pzopt" ]]' "--uninstall works on a Windows copy: $(cat "$T/out")"
: > "$G/ProjectZomboid64"; run --from "$R"; rc=$?
check '[[ $rc -eq 0 && "$(agents)" == 1 ]]' "the Linux version installs even with a stray .exe beside it: $(cat "$T/out")"
run --uninstall; rm -f "$G/ProjectZomboid64" "$G/ProjectZomboid64.exe"

[[ $fail -eq 0 ]] && echo "install-sh-test ok"
exit $fail
