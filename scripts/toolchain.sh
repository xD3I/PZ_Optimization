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
