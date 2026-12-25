# harness/queue/build.sh - sourced by harness/queue.sh: the `build` job kind (2026-12-24, docs/plan-queue-builders.md).
#
#   harness/queue.sh submit build [--on auto|mac|flip|desktop] [--tests all|none|"<Test> <Test>"] --label <name> ...
#
# scripts/build.sh + scripts/test.sh of the calling checkout on any of the machines, as a normal job of that machine's lane. The class files
# do not depend on the machine (one JDK release everywhere, scripts/toolchain.sh). On a laptop:
#   submit   the source as it is now is copied into the job's folder; git's part (commit, dirty mark, settings dates) is worked out here
#   job      sent to ~/pzopt-build/<checkout>/ there (only changes travel), built against ~/pzopt-build/ref/<jar sha>/ (the jar and the stock
#            files the tests read, sent once), never against the laptop's own game folder
#   back     build/classes, every file checked by sha256, then swapped in with a rename while no desktop job of this checkout runs. When the
#            source changed since the submit: stale=yes, the checkout keeps the classes it has
# On the desktop it builds in the checkout itself, as `submit cmd -- scripts/build.sh` does.
# A cancel or a lost connection closes the remote side's stdin: it ends its build by itself. After a lost connection the job runs once more.

BUILD_PATHS=(src tests scripts tools install.sh install.ps1)
BUILD_DATES=src/lua/client/pzopt/pzopt_optimizations_dates.lua   # written by every build: no sign of an edit
BUILD_REF=(projectzomboid.jar stdlib.lua media/shaders media/scripts media/lua media/depthmaps media/textures/Vehicles media/models_X/Skinned/Hair
           media/models_X/Skinned/Beards natives/libfmod.so natives/libfmodstudio.so natives/libfmodintegration64.so)   # + every media/**/*.txt

build_list() { # <checkout>: its source files, NUL-separated (tracked + new, not ignored, existing)
  local f; git -C "$1" ls-files -coz --exclude-standard -- "${BUILD_PATHS[@]}" | LC_ALL=C sort -zu | while IFS= read -r -d '' f; do [[ -e "$1/$f" ]] && printf '%s\0' "$f"; done
}
build_sums() { # <list> <folder>: sha256 of each file, the dates file left out
  (cd "$2" && grep -zvxF "$BUILD_DATES" "$1" | xargs -0 sha256sum 2>/dev/null)
}

build_freeze() { # <checkout> <job dir>
  local cwd="$1" d="$2" pz
  build_list "$cwd" > "$d/src.list"
  mkdir -p "$d/src" && rsync -a --from0 --files-from="$d/src.list" "$cwd/" "$d/src/" || return 1
  build_sums "$d/src.list" "$d/src" > "$d/src.sha"
  [[ -f "$d/src/scripts/option-dates.py" ]] && GIT_DIR="$(git -C "$cwd" rev-parse --absolute-git-dir)" python3 "$d/src/scripts/option-dates.py" >/dev/null 2>&1
  pz=$(cd "$cwd" && . scripts/pz-env.sh >/dev/null 2>&1; echo "${PZ_DIR:-}")
  [[ -f "$pz/projectzomboid.jar" ]] || { echo "queue: no projectzomboid.jar in '$pz'" >&2; return 1; }
  {
    printf 'export PZOPT_GIT_HEAD=%q\n' "$(git -C "$cwd" rev-parse --short HEAD)"
    printf 'export PZOPT_GIT_DIRTY=%q\n' "$( [[ -n "$(git -C "$cwd" status --porcelain -- src scripts/build.sh)" ]] && echo -dirty)"
    [[ -n "${PZOPT_RELEASE_COMMIT:-}" ]] && printf 'export PZOPT_RELEASE_COMMIT=%q\n' "$PZOPT_RELEASE_COMMIT"
    echo 'export PZOPT_DLSS=0'
  } > "$d/src.env"
  printf '%s\n' "$pz" > "$d/pz"
}

build_ready() { # <machine>: its worker knows the kind (one from an older checkout does not); without a worker the submit starts ours
  worker_alive "$1" || return 0
  [[ "$(cat "$Q/worker-$1.kinds" 2>/dev/null)" == "$(cat "$Q/worker-$1.pid" 2>/dev/null) build" ]]
}
build_secs() { mcfg "$1" build_secs 300; }   # build + all tests there

build_pick() { # the builder that would finish first; the desktop only without another one, or when that one is > 10 min behind it
  local m d left best="" best_s=0 desk_s=0 s
  for m in $(machines); do
    s=$(build_secs "$m")
    if [[ "$m" != desktop ]]; then
      [[ "$(mcfg "$m" builder)" == true && ! -f "$Q/pause-$m" ]] && build_ready "$m" || continue
      [[ "$(mstate "$m")" == connected ]] || { monitor_alive && continue; probe "$m" || continue; }
    fi
    for d in "$JOBS"/*/; do d=${d%/}
      [[ -f "$d/job" && "$(jget "$d" machine)" == "$m" ]] || continue
      case "$(status_of "$d")" in
        pending) s=$((s + $(job_size "$d"))) ;;
        running) left=$(( $(job_size "$d") - $(date +%s) + $(cat "$d/launched" 2>/dev/null || date +%s) )); (( left > 0 )) && s=$((s + left)) ;;
      esac
    done
    if [[ "$m" == desktop ]]; then desk_s=$s; elif [[ -z "$best" ]] || (( s < best_s )); then best=$m; best_s=$s; fi
  done
  if [[ -z "$best" ]] || (( best_s > desk_s + 600 )); then echo desktop; else echo "$best"; fi
}

build_remote_script() { # <tests>: what runs on the laptop, in ~/pzopt-build/<checkout> (bash 3.2 can start it)
  cat <<'R'
[ -x /opt/homebrew/bin/bash ] && [ "${BASH_VERSINFO[0]}" -lt 5 ] && exec /opt/homebrew/bin/bash "$0" "$@"
export PATH="$HOME/.local/share/pzopt-jdk/current/bin:/opt/homebrew/opt/coreutils/libexec/gnubin:/opt/homebrew/opt/gnu-sed/libexec/gnubin:/opt/homebrew/bin:/usr/local/bin:/usr/bin:/bin:/usr/sbin:/sbin"
export LC_ALL=C.UTF-8 PZ_DIR="$HOME/pzopt-build/ref/$2"
. ./.pzq-env
old=$(cat .pzq-pgid 2>/dev/null)   # left over from a lost connection
if [ -n "$old" ] && ps -o command= -p "$old" 2>/dev/null | grep -q '[.]pzq-build'; then kill -TERM -- "-$old" 2>/dev/null; sleep 1; kill -KILL -- "-$old" 2>/dev/null; fi
jdk=$(javac -version 2>&1)
[ "$jdk" = "$3" ] || { echo "pzq: this machine has '$jdk', the desktop '$3': the class files would differ"; exit 4; }
work() {
  local s=$SECONDS rc=0
  rm -f build/classes.sha
  scripts/build.sh; rc=$?; echo "pzq: build exit $rc, $((SECONDS - s)) s"; [ $rc = 0 ] || return 1
  (cd build/classes && find . -type f -print0 | LC_ALL=C sort -z | xargs -0 sha256sum) > build/classes.sha
  [ "$tests" = none ] && return 0
  s=$SECONDS
  if [ "$tests" = all ]; then scripts/test.sh; else scripts/test.sh $tests; fi; rc=$?
  echo "pzq: tests exit $rc, $((SECONDS - s)) s"; [ $rc = 0 ] || return 3
}
tests="$1"
[ "$(uname -s)" = Darwin ] && caffeinate -is -w $$ &   # the flip does not suspend by itself; ssh may not ask it not to
set -m
work < /dev/null & p=$!
set +m
echo $p > .pzq-pgid
while kill -0 $p 2>/dev/null; do
  read -r -t 1 _; r=$?
  if [ $r != 0 ] && [ $r -le 128 ]; then   # end of file: cancelled, or the connection is gone
    kill -TERM -- -$p 2>/dev/null; sleep 2; kill -KILL -- -$p 2>/dev/null; rm -f .pzq-pgid; exit 143
  fi
done
wait $p; rc=$?; rm -f .pzq-pgid; exit $rc
R
}

build_run() { # <job dir>: the whole remote job, as the job's process group (queue.sh build-run); 1 = build failed, 3 = tests failed, 70 = connection lost
  local d="$1" m cwd tests pz sha host tree jdk rc ready game
  m=$(jget "$d" machine); cwd=$(jget "$d" cwd); tests=$(jget "$d" tests); pz=$(cat "$d/pz"); host=$(mcfg "$m" host)
  tree=$(basename "$cwd"); [[ "$(git -C "$cwd" rev-parse --git-dir 2>/dev/null)" == .git ]] && tree=main-$tree
  lost() { probe "$m" && return 1; return 0; }
  step() { echo "[$(ts)] $*"; }
  sha=$(sha256sum "$pz/projectzomboid.jar" | cut -d' ' -f1)
  jdk=$(. "$REPO/scripts/toolchain.sh"; javac -version 2>&1)
  ready=.complete-$(printf '%s ' "${BUILD_REF[@]}" banks | sha256sum | cut -c1-12)   # another list of files: sent again
  if ! mssh "$m" "test -f pzopt-build/ref/$sha/$ready && mkdir -p 'pzopt-build/$tree'"; then
    step "reference files for jar ${sha:0:12} -> $m"
    mssh "$m" "mkdir -p 'pzopt-build/ref/$sha' 'pzopt-build/$tree'" || return 70
    (cd "$pz" && find media -name '*.txt' -type f | mrsync "$m" --files-from=- ./ "$host:pzopt-build/ref/$sha/" \
      && mrsync "$m" -R "${BUILD_REF[@]}" "$host:pzopt-build/ref/$sha/") || { lost && return 70; return 1; }
    # the sound banks (1.4 GB) are not sent: linked from the machine's own game when it is the same version
    game=$(remote_path "$m" game_dir)
    [[ -z "$game" ]] || mssh "$m" "bash -c 'cd; [ \"\$(sha256sum < $game/projectzomboid.jar | cut -c1-64)\" = $sha ] && mkdir -p pzopt-build/ref/$sha/media/sound && ln -sfn \"\$HOME/$game/media/sound/banks\" pzopt-build/ref/$sha/media/sound/banks'"
    mssh "$m" "touch 'pzopt-build/ref/$sha/$ready'" || return 70
  fi
  step "source -> $m:pzopt-build/$tree"
  { cat "$d/src.env"; } > "$d/src/.pzq-env"; build_remote_script > "$d/src/.pzq-build"
  mrsync "$m" --delete --exclude=/build --exclude=/.pzq-pgid "$d/src/" "$host:pzopt-build/$tree/" || { lost && return 70; return 1; }
  rm -f "$d/hold"; mkfifo "$d/hold"; exec 7<> "$d/hold"   # stdin that ends only when this side is gone
  mssh "$m" "cd 'pzopt-build/$tree' && exec bash ./.pzq-build '$tests' $sha '$jdk'" <&7; rc=$?
  exec 7>&-; rm -f "$d/hold"
  (( rc == 255 )) && return 70
  (( rc == 0 || rc == 3 )) || return 1
  build_fetch "$d" "$m" "$cwd" "$host:pzopt-build/$tree/build" || return $?
  return $rc
}

build_fetch() { # <job> <machine> <checkout> <remote build folder>: the classes into the checkout
  local d="$1" m="$2" cwd="$3" from="$4" new old o said=0
  mkdir -p "$cwd/build"; new="$cwd/build/classes.new-$(job_id "$d")"; old="$cwd/build/classes.old-$(job_id "$d")"; rm -rf "$new"
  echo "[$(ts)] class files <- $m"
  mrsync "$m" "$from/classes.sha" "$d/classes.sha" && mrsync "$m" -c --copy-dest="$cwd/build/classes" "$from/classes/" "$new/" || { rm -rf "$new"; return 70; }
  if ! (cd "$new" && sha256sum -c --quiet "$d/classes.sha") || [[ $(find "$new" -type f | wc -l) != $(wc -l < "$d/classes.sha") ]]; then
    echo "pzq: the class files that arrived are not those built on $m"; rm -rf "$new"; return 1
  fi
  while o=$(build_users "$cwd"); [[ -n "$o" ]]; do   # a run may be installing from build/classes
    (( said )) || echo "[$(ts)] waiting for job $o, which uses this checkout, before the classes are replaced"; said=1; sleep 3
  done
  if ! build_list "$cwd" | cmp -s - "$d/src.list" || ! build_sums "$d/src.list" "$cwd" | cmp -s - "$d/src.sha"; then
    echo "pzq: stale=yes (the source changed since the submit; build/classes of the checkout stays as it was)"; rm -rf "$new"; return 0
  fi
  # natives are compiled on the desktop only (DLSS, Linux): the ones the checkout already has stay
  [[ -d "$cwd/build/classes/natives" && ! -d "$new/natives" ]] && cp -a "$cwd/build/classes/natives" "$new/"
  [[ -d "$cwd/build/classes" ]] && mv "$cwd/build/classes" "$old"
  mv "$new" "$cwd/build/classes" && rm -rf "$old"
  echo "pzq: stale=no ($(wc -l < "$d/classes.sha") files in $cwd/build/classes)"
}
build_users() { # <checkout>: the first other running job whose files or install come from it
  local d; for d in "$JOBS"/*/; do d=${d%/}
    [[ -f "$d/job" && "$(status_of "$d")" == running && "$(jget "$d" kind)" != build ]] || continue
    [[ "$(jget "$d" cwd)" == "$1" || "$(jget "$d" install)" == "$1" ]] && { job_id "$d"; return; }
  done
}

build_local() { # <job dir>: on the desktop, in the checkout itself
  local d="$1" cwd tests rc s=$SECONDS; cwd=$(jget "$d" cwd); tests=$(jget "$d" tests); cd "$cwd" || return 1
  scripts/build.sh; rc=$?; echo "pzq: build exit $rc, $((SECONDS - s)) s"; (( rc == 0 )) || return 1
  [[ "$tests" == none ]] && return 0
  s=$SECONDS; if [[ "$tests" == all ]]; then scripts/test.sh; else scripts/test.sh $tests; fi; rc=$?
  echo "pzq: tests exit $rc, $((SECONDS - s)) s"; (( rc == 0 )) || return 3
}

result_build() { # <job> <rc>
  local d="$1" rc="$2" log="$1/output.log" skips
  sed -n 's/^pzq: build exit \([0-9]*\), \([0-9]*\) s$/build=\1 (\2 s)/p; s/^pzq: tests exit \([0-9]*\), \([0-9]*\) s$/tests=\1 (\2 s)/p; s/^pzq: \(stale=.*\)$/\1/p' "$log" | awk -F= '{a[$1]=$0} END{for(k in a) print a[k]}' | sort
  grep '^test\.sh: [0-9]* tests' "$log" | tail -1
  grep '^FAILED: ' "$log" | sort -u
  skips=$(grep -iE 'skipped|not built' "$log" | grep -vE '^bytecode audit|^LOG ' | sort -u | cut -c1-200)
  [[ -n "$skips" ]] && printf -- '--- not checked on %s\n%s\n' "$(jget "$d" machine)" "$skips"
  grep -a -A3 'Exception in thread' "$log" | cut -c1-300
  (( rc )) && { echo "--- output tail"; grep -v '^\[pzopt-agent' "$log" | tail -30 | cut -c1-300; }
  return 0
}
