#!/usr/bin/env bash
# Install, remove and inspect the class overrides in a Project Zomboid install.
#
#   scripts/pzopt.sh install     copy build/classes/ into the game directory
#   scripts/pzopt.sh uninstall   remove exactly the files install wrote
#   scripts/pzopt.sh reinstall   uninstall then install (after a rebuild); refuses before touching anything when nothing is built
#   scripts/pzopt.sh status      report installed/not, file list, target build
#   scripts/pzopt.sh check       run the preflight checks only
#   scripts/pzopt.sh installed   exit 0 when something is installed (no output)
#
# The game's launcher config (ProjectZomboid64.json) puts "." ahead of
# projectzomboid.jar on the classpath, so loose .class files under the install
# directory shadow the jar's copies. The jar is never written to. What was
# written is recorded in $PZ_DIR/pzopt-installed.txt so uninstall removes
# exactly that and nothing else, even after a game update.
set -euo pipefail

source "$(dirname "${BASH_SOURCE[0]}")/pz-env.sh"
JAR="$PZ_DIR/projectzomboid.jar"
LAUNCHER_JSON="${LAUNCHER_JSON:-$PZ_DIR/ProjectZomboid64.json}"
REPO="$(cd "$(dirname "$0")/.." && pwd)"
CLASSES="${PZOPT_CLASSES:-$REPO/build/classes}"   # the queue installs another checkout's build with this script
MANIFEST="$PZ_DIR/pzopt-installed.txt"

die() { echo "error: $*" >&2; exit 1; }

# --- checks -----------------------------------------------------------------

# The launcher must search the install directory before the jar, or the loose
# classes would never be loaded. Reads the "classpath" array from the JSON.
check_classpath() {
  [[ -f "$LAUNCHER_JSON" ]] || die "launcher config not found: $LAUNCHER_JSON"
  local cp
  # tr -d '\r': a Windows python writes CRLF, which left every entry as ".\r" and matched neither the "."
  # test nor the jar's, so install refused on a launcher JSON that was in fact correct ("classpath does not
  # put \".\" ahead of projectzomboid.jar", printing a classpath that looked right because the CR is invisible).
  cp=$(python3 -c '
import json,sys
d=json.load(open(sys.argv[1]))
print("\n".join(d.get("classpath",[])))' "$LAUNCHER_JSON" | tr -d '\r') || die "could not parse $LAUNCHER_JSON"
  local dot jar n=0
  dot=""; jar=""
  while IFS= read -r e; do
    n=$((n+1))
    [[ "$e" == "." && -z "$dot" ]] && dot=$n
    [[ "$e" == "projectzomboid.jar" && -z "$jar" ]] && jar=$n
  done <<< "$cp"
  if [[ "$(head -1 <<< "$cp")" == "pzopt/aot/pzopt.jar" && -n "$jar" ]]; then
    return 0  # pzopt.AotCache's cache form: the installed classes run from pzopt/aot/pzopt.jar (install/uninstall reset it)
  fi
  if [[ -z "$dot" || -z "$jar" || "$dot" -gt "$jar" ]]; then
    echo "refusing: $LAUNCHER_JSON classpath does not put \".\" ahead of projectzomboid.jar" >&2
    echo "  found classpath: [$(echo "$cp" | paste -sd, -)]" >&2
    echo "  loose .class files would not shadow the jar, so the overrides could never load" >&2
    return 1
  fi
}

jar_revision() {
  javap -constants -cp "$JAR" zombie.GitVersion 2>/dev/null | sed -n 's/.*REVISION = "\([^"]*\)".*/\1/p'
}

built_revision() {
  sed -n 's/^revision=//p' "$CLASSES/pzopt/build-info.properties" 2>/dev/null
}

# The overrides are whole-class copies of one game revision; against another
# revision they would run stale code. Compared at install time here, and again
# at runtime by pzopt.Overrides.
check_build() {
  [[ -f "$CLASSES/pzopt/build-info.properties" ]] || die "nothing built; run scripts/build.sh first"
  local want have
  want=$(built_revision); have=$(jar_revision)
  [[ -n "$have" ]] || die "could not read zombie.GitVersion.REVISION from $JAR"
  if [[ "$want" != "$have" ]]; then
    echo "refusing: game revision is $have but build/classes was compiled for $want" >&2
    echo "  rebuild with scripts/build.sh against the current jar" >&2
    return 1
  fi
}

check() {
  [[ -f "$JAR" ]] || die "jar not found: $JAR"
  check_classpath
  check_build
  echo "ok: classpath prefers loose classes; game revision $(jar_revision) matches build"
}

# --- install / uninstall -----------------------------------------------------

# A launcher JSON in pzopt's AOT-cache form (pzopt.AotCache: the overrides from pzopt/aot/pzopt.jar, -XX:AOTCache*)
# goes back to the loose classes, and the jar and cache go: the loose files are about to change.
# The launcher argument of a signed game's agent (src/agent): out before its jar goes, or the JVM refuses to start.
strip_agent() {
  [[ -f "$LAUNCHER_JSON" ]] || return 0
  python3 - "$LAUNCHER_JSON" <<'PYEOF'
import json,sys
p=sys.argv[1]; j=json.load(open(p)); a="-javaagent:pzopt/agent/pzopt-agent.jar"; v=j.get("vmArgs",[])
if a in v:
    j["vmArgs"]=[x for x in v if x!=a]; json.dump(j,open(p,"w"),indent="\t"); print("launcher: the PZ Optimization agent removed")
PYEOF
}

add_agent() {
  [[ -f "$PZ_DIR/pzopt/agent/pzopt-agent.jar" ]] || return 0
  python3 - "$LAUNCHER_JSON" <<'PYEOF'
import json,sys
p=sys.argv[1]; j=json.load(open(p)); a="-javaagent:pzopt/agent/pzopt-agent.jar"; v=j.get("vmArgs",[])
if a not in v:
    j["vmArgs"]=[a]+v; json.dump(j,open(p,"w"),indent="\t"); print("launcher: the PZ Optimization agent added (signed game jar)")
PYEOF
}

reset_aot() {
  strip_agent
  if [[ -f "$LAUNCHER_JSON" ]]; then
    python3 - "$LAUNCHER_JSON" <<'PYEOF'
import json,sys
p=sys.argv[1]; j=json.load(open(p)); jar="pzopt/aot/pzopt.jar"
cp=j.get("classpath",[]); args=j.get("vmArgs",[])
aot=[a for a in args if a.startswith("-XX:AOTCache") or a.startswith("-Xlog:aot=info:file=pzopt/aot/") or a=="-XX:-AOTInvokeDynamicLinking"]
if jar in cp or aot:
    j["classpath"]=["."]+[e for e in cp if e not in (".",jar)]
    na=[]
    for a in args:
        if a in aot:
            if a=="-XX:-AOTInvokeDynamicLinking" and na and na[-1]=="-XX:+UnlockDiagnosticVMOptions": na.pop()  # aotNoIndy pair
            continue
        na.append(a)
    j["vmArgs"]=na
    json.dump(j,open(p,"w"),indent="\t"); print("launcher: AOT-cache form put back to the loose classes")
PYEOF
  fi
  rm -rf "$PZ_DIR/pzopt/aot"
}

reset_gc() {  # undo pzopt.GcChoice's launcher edits (-Dpzopt.gc=g1 marker: G1 back to ZGC, our pause target removed; -Dpzopt.gctune=: our tuned G1 flags removed; -Dpzopt.jit=steady: our JIT flags removed; -Dpzopt.heap=: the old -Xmx / -Xms back, our pre-touch removed)
  [[ -f "$1" ]] && command -v python3 >/dev/null || return 0
  python3 - "$1" <<'PYEOF'
import json,sys
p=sys.argv[1]; j=json.load(open(p)); ch=[False]
T="-Dpzopt.gctune="; TF=("-XX:G1NewSizePercent=2","-XX:G1MaxNewSizePercent=4","-XX:MaxTenuringThreshold=0","-XX:ReservedCodeCacheSize=512m","-XX:SweeperThreshold=50","-XX:-G1UseAdaptiveIHOP","-XX:InitiatingHeapOccupancyPercent=70","-XX:G1IHOP=70","-XX:G1MixedGCCountTarget=24","-XX:G1MixedGCLiveThresholdPercent=50","-XX:G1HeapWastePercent=10")
def rml(a,f):
    if f in a: del a[max(k for k,x in enumerate(a) if x==f)]
def fixt(a):  # gcG1Tuned (marker -Dpzopt.gctune=g1[,ignore][,unlock]): the tuned G1 flags it added
    m=[x for x in a if x.startswith(T)]
    if not m: return a
    added=m[-1][len(T):].split(",")
    a=[x for x in a if not x.startswith(T)]
    for f in TF: rml(a,f)
    if "unlock" in added: rml(a,"-XX:+UnlockExperimentalVMOptions")
    if "ignore" in added or "ignore28" in added: rml(a,"-XX:+IgnoreUnrecognizedVMOptions")
    ch[0]=True; return a
def walkt(o):
    if isinstance(o,dict):
        if isinstance(o.get("vmArgs"),list): o["vmArgs"]=fixt(o["vmArgs"])
        for v in o.values(): walkt(v)
walkt(j)
M,MP="-Dpzopt.gc=g1","-Dpzopt.gc=g1,pause"
def fix(a):
    if M not in a and MP not in a: return a
    if MP in a: a=[x for x in a if not x.startswith("-XX:MaxGCPauseMillis=")]
    a=[x for x in a if x not in (M,MP)]
    ch[0]=True; return ["-XX:+UseZGC" if x=="-XX:+UseG1GC" else x for x in a]
if "vmArgs" in j: j["vmArgs"]=fix(j["vmArgs"])
for v in j.values():
    if isinstance(v,dict) and "vmArgs" in v: v["vmArgs"]=fix(v["vmArgs"])
J="-Dpzopt.jit=steady"; JP=("-XX:PerMethodTrapLimit=","-XX:PerBytecodeTrapLimit=","-XX:-UseTypeSpeculation")
def fixj(a):
    if J not in a: return a
    ch[0]=True; return [x for x in a if x!=J and not x.startswith(JP)]
if "vmArgs" in j: j["vmArgs"]=fixj(j["vmArgs"])
for v in j.values():
    if isinstance(v,dict) and "vmArgs" in v: v["vmArgs"]=fixj(v["vmArgs"])
H="-Dpzopt.heap="
def ours(v):  # a three-field marker (before 2026-10-19) does not say what GcChoice wrote: only "<N>m" sizes, 512 MB steps from 1 GB
    return v.endswith("m") and v[:-1].isdigit() and int(v[:-1])>=1024 and int(v[:-1])%512==0
def fixh(a):  # marker <old -Xmx>,<old -Xms>,<pre-touch>[,<-Xmx written>,<-Xms written>,<gcHeap>]: the old value back only where ours still stands (GcChoice.undoFlag)
    m=[x for x in a if x.startswith(H)]
    if not m: return a
    fs=m[-1][len(H):].split(",")
    old=(fs+["none","none","0"])[:3]
    wrote=fs[3:5] if len(fs)>=5 else [None,None]
    a=[x for x in a if not x.startswith(H)]
    for (f,o),w in zip((("-Xmx",old[0]),("-Xms",old[1])),wrote):
        i=max([k for k,x in enumerate(a) if x.startswith(f)],default=-1)
        cur=a[i][len(f):] if i>=0 else "none"
        if w in ("-","p") or not (ours(cur) if w is None else cur==w): continue  # left as it was, or changed by hand since: the player's
        if o=="none": a=[x for k,x in enumerate(a) if k!=i]
        elif i>=0: a[i]=f+o
        else: a.append(f+o)
    if old[2]=="1" and "-XX:+AlwaysPreTouch" in a: a.remove("-XX:+AlwaysPreTouch")
    ch[0]=True; return a
if "vmArgs" in j: j["vmArgs"]=fixh(j["vmArgs"])
for v in j.values():
    if isinstance(v,dict) and "vmArgs" in v: v["vmArgs"]=fixh(v["vmArgs"])
if ch[0]: json.dump(j,open(p,"w"),indent="\t"); print("launcher: pzopt's G1 switch / JIT flags / heap size undone (back to the launcher's own)")
PYEOF
}

install_overrides() {
  # before reset_aot: it removes the agent argument, and a refused install must leave the working install as it was
  [[ -f "$MANIFEST" ]] && { echo "already installed (see: $0 status); uninstall first" >&2; exit 1; }
  reset_aot
  check
  local jar_before jar_after
  jar_before=$(sha256sum "$JAR" | cut -d' ' -f1)
  local tmp; tmp=$(mktemp)
  {
    echo "# files written by scripts/pzopt.sh install — do not edit"
    echo "# revision=$(built_revision) installed=$(date -u +%Y-%m-%dT%H:%M:%SZ)"
  } > "$tmp"
  while IFS= read -r rel; do
    if [[ -e "$PZ_DIR/$rel" ]]; then
      rm -f "$tmp"; die "refusing to overwrite existing file: $PZ_DIR/$rel"
    fi
  done < <(cd "$CLASSES" && find . -type f | sed 's|^\./||' | sort)
  while IFS= read -r rel; do
    mkdir -p "$PZ_DIR/$(dirname "$rel")"
    cp "$CLASSES/$rel" "$PZ_DIR/$rel"
    echo "$rel $(sha256sum "$PZ_DIR/$rel" | cut -d' ' -f1)" >> "$tmp"
    echo "wrote $rel"
  done < <(cd "$CLASSES" && find . -type f | sed 's|^\./||' | sort)
  mv "$tmp" "$MANIFEST"
  add_agent
  jar_after=$(sha256sum "$JAR" | cut -d' ' -f1)
  [[ "$jar_before" == "$jar_after" ]] || die "projectzomboid.jar checksum changed during install (this should be impossible)"
  echo "installed $(grep -vc '^#' "$MANIFEST") files; projectzomboid.jar untouched (sha256 $jar_after)"
}

uninstall_overrides() {
  reset_aot
  reset_gc "$PZ_DIR/ProjectZomboid64.json"
  [[ -f "$MANIFEST" ]] || { echo "not installed (no $MANIFEST)"; return 0; }
  local n=0
  while read -r rel sha; do
    [[ "$rel" == \#* || -z "$rel" ]] && continue
    if [[ -f "$PZ_DIR/$rel" ]]; then
      rm -f "$PZ_DIR/$rel"; n=$((n+1)); echo "removed $rel"
    else
      echo "already gone: $rel"
    fi
    # remove now-empty package directories we created, but never the install dir itself
    local d; d=$(dirname "$rel")
    while [[ "$d" != "." && -d "$PZ_DIR/$d" ]] && [[ -z "$(ls -A "$PZ_DIR/$d")" ]]; do
      rmdir "$PZ_DIR/$d"; d=$(dirname "$d")
    done
  done < "$MANIFEST"
  rm -f "$MANIFEST"
  echo "removed $n files and the manifest; projectzomboid.jar was never modified"
}

status() {
  echo "game dir:        $PZ_DIR"
  echo "game revision:   $(jar_revision || echo unknown)"
  if [[ -f "$CLASSES/pzopt/build-info.properties" ]]; then
    echo "built for:       $(built_revision) (build/classes)"
  else
    echo "built for:       (nothing built)"
  fi
  if [[ ! -f "$MANIFEST" ]]; then
    echo "installed:       no"
    return 0
  fi
  echo "installed:       yes"
  echo "installed for:   $(sed -n 's/^# revision=\([^ ]*\).*/\1/p' "$MANIFEST")"
  # A signed jar (42.22.1 on) loads the overrides only through the agent: files without the launcher argument run stock.
  if [[ ! -f "$PZ_DIR/pzopt/agent/pzopt-agent.jar" ]]; then
    echo "agent:           not installed (unsigned jar: loose classes)"
  elif [[ ! -f "$LAUNCHER_JSON" ]]; then
    echo "agent:           no $LAUNCHER_JSON (macOS: the Steam launch option JAVA_TOOL_OPTIONS=-javaagent:...)"
  elif grep -q '"-javaagent:pzopt/agent/pzopt-agent\.jar"' "$LAUNCHER_JSON"; then
    echo "agent:           in $(basename "$LAUNCHER_JSON") vmArgs"
  else
    echo "agent:           MISSING from $(basename "$LAUNCHER_JSON") vmArgs: the game runs stock (scripts/pzopt.sh reinstall)"
  fi
  echo "files:"
  while read -r rel sha; do
    [[ "$rel" == \#* || -z "$rel" ]] && continue
    if [[ ! -f "$PZ_DIR/$rel" ]]; then
      echo "  $rel  MISSING"
    elif [[ "$(sha256sum "$PZ_DIR/$rel" | cut -d' ' -f1)" != "$sha" ]]; then
      echo "  $rel  MODIFIED since install"
    else
      echo "  $rel"
    fi
  done < "$MANIFEST"
  if [[ -f "$PZ_DIR/pzopt/build-info.properties" ]]; then
    echo "settings (pzopt/build-info.properties + pzopt.properties if present):"
    [[ -f "$PZ_DIR/pzopt.properties" ]] && sed 's/^/  /' "$PZ_DIR/pzopt.properties" || echo "  (no pzopt.properties; defaults apply)"
  fi
}

# The file work in native code (tools/native/pzinstall.cpp): only what changed is written, 0.1 s instead of 20. Built on first
# use into build/native-tools/, named by the source's hash; without a compiler or zlib, or with PZOPT_NO_NATIVE=1, the loops above.
native_tool() {
  local src="$REPO/tools/native/pzinstall.cpp" out dir="$REPO/build/native-tools" h
  [[ "${PZOPT_NO_NATIVE:-}" != 1 && -f "$src" ]] && command -v md5sum >/dev/null || return 1
  h=$(md5sum < "$src"); out="$dir/pzinstall-${h:0:16}"
  if [[ ! -x "$out" ]]; then
    command -v g++ >/dev/null && mkdir -p "$dir" || return 1
    g++ -O2 -std=c++20 -pthread -o "$out.$$" "$src" -lz 2>/dev/null && mv -f "$out.$$" "$out" || { rm -f "$out.$$"; return 1; }
  fi
  echo "$out"
}

# A failed check must leave the old install in place, its launcher argument included: reset_aot takes it out, and without it
# a signed game runs stock although the files are there.
checked_reset() {
  local rc
  reset_aot
  # a process of its own, not `check || ...`: bash ignores a failing command inside a function that is called that way
  set +e; PZOPT_CLASSES="$CLASSES" bash "$REPO/scripts/pzopt.sh" check >/dev/null; rc=$?; set -e
  if (( rc )); then trap '' PIPE; add_agent || true; exit 1; fi
}

reinstall_overrides() {
  local t agent=0
  if t=$(native_tool); then
    if ! "$t" ready "$CLASSES" "$PZ_DIR" "$LAUNCHER_JSON"; then   # the launcher JSON needs work, or something is wrong: the checks above say what
      checked_reset; reset_gc "$PZ_DIR/ProjectZomboid64.json"; agent=1
    fi
    "$t" sync "$CLASSES" "$PZ_DIR" || exit 1
    (( agent )) && add_agent
    return 0
  fi
  checked_reset; uninstall_overrides; install_overrides
}

case "${1:-}" in
  install)   install_overrides ;;
  uninstall) uninstall_overrides ;;
  reinstall) reinstall_overrides ;;
  installed) [[ -f "$MANIFEST" ]] ;;
  status)    status ;;
  check)     check ;;
  *) echo "usage: $0 install|uninstall|reinstall|status|check|installed" >&2; exit 2 ;;
esac
