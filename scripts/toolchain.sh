# Sourced by build.sh and test.sh: the same tools on every machine (docs/plan-queue-builders.md, 2026-12-24).
#   the pinned JDK in ~/.local/share/pzopt-jdk/current when it is there (one release for desktop, flip and Mac: the class files
#   are byte-identical), else the javac on PATH; on macOS the GNU sed, stat, sha256sum ... and bash 5 from Homebrew.
if [[ "$(uname -s)" == Darwin ]]; then
  for d in /opt/homebrew/bin /opt/homebrew/opt/gnu-sed/libexec/gnubin /opt/homebrew/opt/coreutils/libexec/gnubin; do
    [[ -d "$d" ]] && PATH="$d:$PATH"
  done
  # the shader tests: EGL and desktop GL without a screen from Homebrew's Mesa (llvmpipe), as on Linux
  if [[ -d /opt/homebrew/opt/mesa/include/EGL ]]; then
    export CPATH="/opt/homebrew/opt/mesa/include${CPATH:+:$CPATH}" LIBRARY_PATH="/opt/homebrew/opt/mesa/lib${LIBRARY_PATH:+:$LIBRARY_PATH}"
  fi
fi
if [[ -x "$HOME/.local/share/pzopt-jdk/current/bin/javac" ]]; then
  export JAVA_HOME="$HOME/.local/share/pzopt-jdk/current"
  PATH="$JAVA_HOME/bin:$PATH"
fi
export PATH

# pzbuild <arguments>: tools/build/PzBuild.java (what it does is written there) with its class files and a JDK start-up cache in
# ~/.cache/pzopt-build, one folder per version of the tool and JDK. The start-up cache (a second off every build) is made by the
# first full compile with a new version, which takes some seconds longer once.
PZBUILD_CACHE="${PZOPT_BUILD_CACHE:-$HOME/.cache/pzopt-build}"
jdk_id() { # the JDK that `javac` is
  local home; home="$(dirname "$(dirname "$(readlink -f "$(command -v javac)")")")"
  cat "$home/release" 2>/dev/null || javac -version 2>&1
}
pzbuild() {
  local src="$REPO/tools/build/PzBuild.java" id dir tmp="" p flags=() aot=() rc=0
  for p in api file util; do flags+=(--add-exports "jdk.compiler/com.sun.tools.javac.$p=ALL-UNNAMED"); done
  id=$( { cat "$src"; jdk_id; } | sha256sum | cut -c1-16)
  dir="$PZBUILD_CACHE/tool-$id"
  if [[ ! -f "$dir/pzbuild.jar" ]]; then
    mkdir -p "$PZBUILD_CACHE" 2>/dev/null && [[ -w "$PZBUILD_CACHE" ]] || { PZBUILD_CACHE="$REPO/build/incr/cache"; dir="$PZBUILD_CACHE/tool-$id"; mkdir -p "$PZBUILD_CACHE"; }
    find "$PZBUILD_CACHE" -mindepth 1 -maxdepth 1 -mtime +30 -exec rm -rf {} + 2>/dev/null || true   # versions and packs nobody uses
    tmp=$(mktemp -d "$PZBUILD_CACHE/new.XXXXXX") && mkdir "$tmp/classes" "$tmp/tool" || return 1
    javac -nowarn "${flags[@]}" -d "$tmp/classes" "$src" && jar --create --file "$tmp/tool/pzbuild.jar" -C "$tmp/classes" . || { rm -rf "$tmp"; return 1; }
    mv -T "$tmp/tool" "$dir" 2>/dev/null || [[ -f "$dir/pzbuild.jar" ]] || { rm -rf "$tmp"; return 1; }
    rm -rf "$tmp"; tmp=""
  fi
  find "$dir/making" -maxdepth 0 -mmin +10 -exec rm -rf {} + 2>/dev/null || true   # a build that was stopped while making it
  if [[ -f "$dir/start.aot" ]]; then
    aot=(-XX:AOTCache="$dir/start.aot"); touch -c "$dir"
  elif [[ "$1" == build && ! -d "$dir/making" && "${PZOPT_BUILD_AOT:-1}" == 1 ]] && mkdir "$dir/making" 2>/dev/null; then
    tmp="$dir/making/start.aot"; aot=(-XX:AOTCacheOutput="$tmp"); set -- "$@" --full   # of a run that uses all of javac
  fi
  local cmd=(java -XX:+IgnoreUnrecognizedVMOptions -XX:+UseParallelGC -XX:-UsePerfData ${aot[@]+"${aot[@]}"} -Xlog:disable -Xlog:all=error:stderr "${flags[@]}"
    -Dpzbuild.hash="$id" -Dpzbuild.cache="$PZBUILD_CACHE" -cp "$dir/pzbuild.jar" PzBuild "$@")
  if [[ -n "$tmp" && "$tmp" == */making/* ]]; then   # without the JVM's own lines about the start-up cache
    "${cmd[@]}" | grep --line-buffered -vE '^(Temporary AOTConf|Launching child process|Picked up JAVA_TOOL_OPTIONS|Reading AOTConf|AOTCache creation|Removed temporary AOT)' || rc=${PIPESTATUS[0]}
    (( rc )) || mv -f "$tmp" "$dir/start.aot" 2>/dev/null || true
    rm -rf "$dir/making"
  else
    "${cmd[@]}" || rc=$?
  fi
  return $rc
}
