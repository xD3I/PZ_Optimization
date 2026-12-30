---
name: run-queue
description: Schedule any game run (bench, drive, preset, verify, multiplayer, Workshop upload, showcase recording), any build + unit tests (submit build, on the Mac or the flip) or media encode / stitch through harness/queue.sh on the desktop or one of the laptops (flip, dell, mac) and read its result file. Use whenever a run or a build has to happen - instead of launching run.sh, build.sh, test.sh, mp/run.sh, ui-drive.py or an ssh wrapper by hand - and for every ffmpeg / encode-av1-hdr.sh / stitch-*.sh job (they must never overlap a run); also when asked what the queue, a machine or a session is doing.
---

# The run queue

One queue for every session and every computer. You submit; a worker runs your job when the
machine is free; the result lands in a file; you get an event when it ends or when your machine
disconnects. Never launch `harness/run.sh`, `harness/mp/run.sh`, `harness/showcase-record.sh`,
an ssh wrapper, or an encode (`ffmpeg`, `harness/encode-av1-hdr.sh`,
`harness/stitch-*.sh`) yourself while the queue exists: an encode running beside a benchmark corrupts
its readings and the benchmark stretches the encode. A build or the unit tests do the same to a run: they are queue jobs too
(`submit build`, section 3), and they run on a laptop so that the desktop stays free.

| I want to | Kind | Runs on |
|---|---|---|
| measure or check something in the game | `run` | the session's machine |
| compile and / or run the unit tests | `build` | the Mac or the flip, whichever is done first; else the desktop |
| the multiplayer drive, the Workshop upload | `mp`, `workshop` | desktop |
| encode, stitch, GIF | `media` | desktop |
| anything else that needs the desktop to itself | `cmd` | desktop |

## 1. Where am I, what is going on

```bash
harness/queue.sh machines        # every machine: connected / disconnected / local, queue depth, running job, bound sessions,
                                 # and "this session: <id> -> <machine>" (your affinity)
harness/queue.sh list            # every job: machine, status, order (media / first / ~85s), label, note (blocked reason / exit + verdict)
harness/queue.sh next [machine]  # the plan for a machine: order, estimates, ETAs, each job's intent, who chose
harness/queue.sh session         # your session's name / intent / progress as the queue sees them, your pending jobs
harness/queue.sh events          # the last 20 events for this session (jobs ended, machine dropped / came back)
harness/queue.sh status          # this session and its pending jobs; with <id|label> one job
harness/queue.sh rundir <id|label>   # the run folder of a finished job (paths for grep, analyze.py)
```

Your session id is `$CLAUDE_CODE_SESSION_ID` (automatic). The first `submit` binds the session to a
machine (default `desktop`); after that **every run of this session goes to that machine**. Moving needs
`submit --rebind --machine <m>` or `bind <m>`; do it only when the user asks for another computer.
A task that needs two machines at once takes a session id of its own for the second: `PZQ_SESSION=$CLAUDE_CODE_SESSION_ID-flip` in front of each command for it.

## 2. Submit

Say in your message that a run is queued and on which machine. Every form below is complete: copy the whole line, change the values, leave no option
out. `harness/queue.sh submit --help` prints the same list.

```bash
# build this checkout and run all unit tests, on a laptop; required before the first run with a change (section 3)
harness/queue.sh submit build --name "<session name>" --intent "<why, what it decides>" --progress "1/4 builds" --label <name> --wait

# a run on the desktop with this checkout's classes: --label and the harness/run.sh arguments go after --
harness/queue.sh submit run --name "<session name>" --intent "baseline of the zoom pass" --progress "1/4 runs" --resource chunk-arrival --install opt \
    -- --label <name> --mode bench --flag zoom=max --prop instrument=true --prop uncappedFps=true --prop vrr=off --option vsync=false --no-mangohud --no-dashboard

# the arguments of a standard bench; what follows -- is added to them
harness/queue.sh submit run --intent "puddleVbo off, B half" --progress "2/4 runs" --resource gpu --bench storm -- --label <name> --prop puddleVbo=false

# a laptop: a session of its own per machine, or the submit is refused ("bound to desktop")
PZQ_SESSION=$CLAUDE_CODE_SESSION_ID-flip harness/queue.sh submit run --name "<session name>" --intent "..." --progress "..." --resource gpu --machine flip --install opt \
    -- --label <name> --mode bench --flag zoom=max --prop instrument=true --no-dashboard

# a command, an encode, the multiplayer drive, the Workshop upload: desktop only
harness/queue.sh submit cmd   --intent "..." --progress "..." --label <name> --size 120 -- bash /absolute/path/to/script.sh
harness/queue.sh submit media --intent "..." --progress "..." --label <name> -- harness/encode-av1-hdr.sh <in.mp4> docs/media/<name>.mp4 [width]
harness/queue.sh submit mp    --intent "..." --progress "..." -- <label> [stock]
harness/queue.sh submit workshop --intent "..." --progress "..." --notes "Release <commit> (Build <version>, game revision <rev>). ..." -- --tag b<version>-<yyyymmdd>-<hhmm>-<commit>
```

| Kind | Must have | Label | After `--` |
|---|---|---|---|
| all | `--intent`, `--progress`; `--name` in the session's first submit | | |
| `run` | `--resource <r1,r2>` | `--label` **after** `--` | run.sh arguments, or `--bench` before `--` |
| `build` | | `--label` before `--` | nothing |
| `cmd`, `media` | | `--label` **before** `--` | the command |
| `mp` | | first word after `--` | `<label> [stock]` |
| `workshop` | `--notes` | from the tag | `--tag <tag>` |

- `--resource`: `game-thread render-thread other-cores gpu vram ram disk load-time chunk-arrival gc frame-pacing visual-parity`. There is no `cpu`, `load` or `other`.
- `--install`: `opt` = this checkout's `build/classes`, `keep` (default) = whatever is installed there, `stock` or `<checkout>` = desktop only. The classes come
  from **the checkout whose `queue.sh` you call**; so do the scripts, and a `cmd` starts in it: give absolute paths, a file in your own folder is not found.
- `--size <secs>`: the expected duration. Give it for every `cmd` and for a run that does more than its route; too small only sends `overrun:` events.
- Others: `--goal "..."`, `--against <run|baseline.json>` (repeatable; what moved), `--parity-against <recorded run>`, `--cap N`, `--power 15|15/15/20|stock` (the flip's APU power cap for this run, put back after it), `--wait`, `--rebind`,
  `--out <file>` (media, repeatable, when the command does not name the output).
- Benches: `harness/queue.sh suggest --intent "..." --resource gpu` names one, `--bench auto` takes it, the list is `harness/queue/benches.json`.
- Uncapped is the rule for every run (`bench-run` skill has the arguments, stock runs too). No Steam: `--launcher direct` is added by itself for a `run`;
  a `cmd` that calls run.sh passes it itself.
- The order: say it in the intent when others wait for the job, and "last check" / "7/7" in the progress when it is your last step, only when true.
  `harness/queue.sh session --progress "..."` updates it between submits.

### The Mac takes fewer arguments

`harness/run-mac.sh` knows `--label --mode --preset --quit-after --timeout --flag --prop --option --vmarg --env --game-arg --dashboard --template`, and ignores
`--route-seconds --launcher direct --no-dashboard --no-mangohud`. Everything else of run.sh (`--record`, `--shot-at`, `--source-save`, `--jfr`, `--gc`, `--wrap`, ...) is
refused at the submit. No recording there: use `devCapture` or a laptop with Linux.

### The shell is zsh

These are the mistakes in most failed commands (650 in one week from the first one alone):

| Wrong | What happens | Right |
|---|---|---|
| `grep x harness/runs/foo-*/console.txt` when there is no such run | `no matches found`, the **whole line** does not run | `setopt nonomatch;` in front of the line, or the path from `queue.sh rundir foo` (`(N)` does not work in this shell; the desktop's `~/.zshenv` sets `nonomatch` for Claude since 2026-12-28) |
| `grep -r x --include=*.java .` | the same | `--include='*.java'` |
| `F="--flag a=1 --flag b=2"; ... $F` | one argument with spaces | `F=(--flag a=1 --flag b=2); ... "${F[@]}"` |
| `for i in $LIST` with words in a string | one round | an array, or `${=LIST}` |
| `--flag rifle_parts=A;B` | `;` ends the command | `--flag "rifle_parts=A;B"` |
| `${PIPESTATUS[0]}`, `mapfile` | empty, not found | `${pipestatus[1]}`, or the line in `bash -c '...'` |
| `status=...`, `path=...` as a variable | read-only, or no command is found any more | another name |
| a heredoc closed by `E` or `EOF` around text that has that line | cut in the middle | a word of its own (`PYEND`), or write the file with the Write tool |

Never glob the queue's folders to find a job: `result`, `log`, `status`, `rundir` and `dir` take the id, the label or `<id>-<label>`:
```bash
run=$(harness/queue.sh rundir <id|label>); grep -c '\[pzopt\]' "$run/console.txt"
```

### Refused or failed: what to do

| Message | Do this |
|---|---|
| `the queue is ordered by each session's context; add ...` | add the options it names, before `--` |
| `session ... is bound to <m>` | `PZQ_SESSION=<id>-<machine>` in front; `--rebind` only when the whole session moves |
| `does not know '--x'; it takes: ...` | the option is not one of that machine's run script; for the Mac see above |
| `one argument holds several words` | zsh, see above |
| `--install opt, but ... has no build` | `submit build --tests none --wait` in this checkout first |
| `built for game revision A but this game is B` | the checkout is older than the game on that machine: merge master, build again. Do not copy classes from elsewhere |
| `refusing to overwrite existing file` (Mac) | files of an install that was cut off: `cat` the job's `log`, tell the user which file; do not delete files in the game folder by yourself |
| `file has vanished` / `rsync ... failed` | a build changed `build/classes` during the copy: submit again after the build is done |
| exit 70 or 255, `the machine disconnected` | not your run: submit again once `machines` says connected |
| `the game is already running` | somebody plays or a job left it: ask, never kill it |
| `overrun:` | look at `log <id>`; cancel only when it hangs |
| `invalid (no run)` | `queue.sh log <id>`: the reason is in the last lines |

One failed job of a series fails for all of them: **submit the first one, check that it `launched`, then the rest.**

## 3. Build and test (`submit build`)

```bash
harness/queue.sh submit build --label <name> --intent "..." --progress "..." --wait                    # build.sh + all of test.sh, ~5 min on a laptop
harness/queue.sh submit build --label <name> --tests none --wait ...                                   # compile and audit only, ~1.5 min
harness/queue.sh submit build --label <name> --tests "SkyTest FogTilesTest" --wait ...            # build + the named tests
harness/queue.sh submit build --label <name> --on mac|flip|desktop ...                                 # one machine; the default `auto` picks
```

- It builds **the checkout whose `queue.sh` you call** (call the worktree's own). The worktree needs master of 2026-12-25 or newer.
- It is not bound to the session's machine and does not bind it: a desktop session's build goes to a laptop, its runs stay where they were.
- The source is copied at submit, uncommitted and new files included. You may go on editing: the job builds what was there at submit. (Not on the
  desktop: there it builds in the checkout itself when the job starts, without a `stale=` line; do not edit until it is done.)
- **Before a run with your change:** wait until the build job is done and its result says `stale=no`, then `submit run --install opt`. A run takes
  `build/classes` as they are when it starts, so one submitted beside the build can measure the old classes.
- `stale=yes`: the source changed after the submit. The tests count for the copied version, `build/classes` are still the old ones: submit again.
- `result.txt`: `build=0 (85 s)`, `tests=0 (193 s)`, `stale=`, the `test.sh:` line, `FAILED: <test>` with its exception, and `not checked on <machine>` =
  what that machine cannot do. Say so in the report when your change touches it, and run it on the desktop (`--on desktop --tests "<Test>"`):
  FMOD tests and GLFW focus events do not run on the Mac, bindless textures only on the desktop's driver.
- `SETTINGS REASONS FAILED` (the most frequent red build): a new or changed setting lacks its `why` per resource in `pzopt_optimizations_options.lua`. Check it
  in a second before you submit: `luajit tests/lua/effect-why.lua` from the repository root. A new Config key also needs its gate or `UNGATED` entry (`CategoryMastersTest`).
- `error:` lines of the compiler: `harness/queue.sh log <id> | grep -A2 'error:'`. `branch forms: ... 0 errors` is not an error.
- Random tests run a part of their rounds here; `scripts/release.sh` runs all of them (`scripts/test.sh --full`).
- Exit 0 = fine, 1 = the build failed, 3 = the build is good (and its classes are in place) but a test failed, 143 = cancelled.
- A lost connection needs nothing from you: the job runs once more by itself. `cancel` ends the build on the laptop too.
- Still on the desktop: `release.sh`, `accept.sh` and anything that needs the DLSS / Jolt natives (a laptop build leaves the natives your checkout already has).
- One failed test that has nothing to do with your change: submit `--tests "<Test>"` again before you look for a bug. The desktop has shown one-off
  read errors (checksum error in a good file); a test that measures time carries `// test.sh: alone (<why>)`.
- `the worker of <m> was started from an older checkout`: section 7, `restart`.

## 4. Wait for it without polling

Pick one:

- `harness/queue.sh submit ... --wait` — blocks, prints `result.txt`, exit code = the job's (0 = done).
- `harness/queue.sh watch --exit-on any` in a **background Bash** — returns the moment something happens
  to this session: exit 0 = one of your jobs ended (the line names it and its result path), exit 3 = your
  machine disconnected, exit 4 = a job of yours is running past its estimate (`overrun:`; it keeps running). Re-run it after each wake-up.
- `Monitor` the job's `status` file (`pending → running → done|failed|cancelled`) or
  `~/.local/state/pzopt-queue/sessions/<your id>/events`.

Never `sleep`-poll `list` in a loop; never touch `~/Zomboid`, the game dir or the laptops while a job
of yours is `running`.

## 5. Read the result

```bash
harness/queue.sh result <id|label>       # result.txt
harness/queue.sh log <id|label> [-f]     # everything the job printed (run.sh output, rsync, wrapper)
harness/queue.sh status <id|label>       # the job spec, blocked reason, pid, exit
```

`result.txt` for a `run`: `status= exit=`, `run_dir=` (a laptop run is collected to
`harness/runs/<machine>-<label>-<ts>/`), `route_complete=` (must be ≥ 1 for bench / drive),
resolution / OpenGL lines, `bench:` (`zoom=2.5` on bench), `opts:` (crashed, launcher, machine), the
whole `analyze.py` output, console errors, then `check.py` (all in code):

```
vs <run>: <what moved beyond noise>                            # one line per --against
verdict=valid|invalid|none tail_regressed=yes|no|- headroom_finding=yes|no reason=...
b / a: <ratios of the picture measurements>                     # only with --parity-against
```

Report the numbers: frame tail and utilization (the objective: consistent frame time, hardware saturated unless pegged at the cap), and
decide yourself whether the goal was reached; look at the recordings for parity. `invalid` with a `run_dir`: the reason is in the line
(route not completed, crash, missing logs, unclean drive); `none` = a verify / play run has no route; `invalid (no run)` means run.sh never produced a run dir
(read `log`). `exit=70` = the connection to the laptop was lost mid-run. For `mp`: the mp summary,
`window.py <run>:27` and the same check. For `workshop`: the `workshop_log.txt` tail (`Upload
finished ... : OK`), the change-notes page's newest entry; a failure has
`failure.png`. For `media`: an `output=` line per file with size, duration, `codec= pix_fmt= transfer=
primaries= hdr_av1_ok=yes|no`; a `WARNING` under any video that is not AV1 10-bit PQ/BT.2020 — never publish
that file under `docs/media/`, re-encode it with `harness/encode-av1-hdr.sh` (queued) first. Afterwards
`analyze-run` as usual (compare.py, dashboard).

## 6. Events: a machine dropped or came back

An event line `<ts> <machine>: disconnected (...)` reaches every session bound to the machine or with a
job queued there (and `notify-send` on the desktop). What to do: tell the user which machine dropped and
which of your jobs are waiting (`list` shows `blocked: <m> disconnected`); do not cancel them — they
resume on `connected again`. A job that was running when the link dropped is `failed` with `exit=70`:
resubmit it once the machine is back. Detection is ~2 s for a closed connection, ≤ 15 s for a silent
loss (ssh keepalive 5 s × 2).

## 7. Control

```bash
harness/queue.sh cancel <id|label>       # pending: dropped; running: SIGTERM to its process group (run.sh restores latestSave.ini)
harness/queue.sh start [machine...]      # monitor + workers (transient user units pzq-monitor, pzq-<m>); submit does this itself
harness/queue.sh restart <machine>...    # the machine's worker on this checkout's code, after its current job: nothing is interrupted. Run it in the
                                         #   main checkout with an up-to-date master; for new queue code, or when submit build refuses an old worker
harness/queue.sh stop [--now]            # only when the user asks: it cuts the laptops' ssh, so jobs running there fail even without --now
harness/queue.sh pause <m> [reason]      # one machine starts no job (no idle reinstall) until `resume <m>`; `list` shows PAUSED + reason;
harness/queue.sh resume <m>              #   for a maintainer using the machine themselves (only when the user asks; jobs wait, not dropped)
```

State lives outside the repo in `~/.local/state/pzopt-queue/` (`jobs/`, `machines/<m>/state`,
`sessions/<sid>/`, `events.log`, `worker-<m>.log`, `monitor.log`). Machines are defined in
`harness/queue/machines.conf` (host, key, checkout, PZ_ROOT, run_args, display env, inhibit, installer);
edit it when a laptop's address or path changes. The workers run the code of the checkout that started them: a change to
`queue.sh` goes live with `restart`. Details: `harness/CLAUDE.md` "Run queue".

## Do not

- Run `scripts/build.sh` or `scripts/test.sh` on the desktop while a run is going, or as a `cmd` job out of habit: `submit build`.
- Run `harness/run.sh` (or an ssh wrapper to a laptop) directly while the queue exists, or launch behind a
  running job. The old preflight (`pgrep`, peer messages) is for the queue's own worker now.
- Start an `ffmpeg` / stitch / GIF encode outside the queue: a benchmark may be running or about to start
  on this desktop, and both would read wrong. Only short probes (`ffprobe`, a single frame extraction) are
  fine inline.
- Submit a run for another session's machine, or rebind without being asked.
- `stop --now` a queue with other sessions' jobs running.
- Poll `list` in a loop; use `--wait`, `watch --exit-on any` or `Monitor`.
- Trust an in-game "finished" for the Workshop upload; the result's `workshop_log.txt` line is the proof.
