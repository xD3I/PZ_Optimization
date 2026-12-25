# Plan: builds and tests on the Mac and the flip (2026-12-24)

**Status 2026-12-25:** built. Phases 0 to 3 are done except the check of the flip's warm-up; phase 4 (is it used, does the desktop's queue get shorter) is
open. How to use it: `harness/CLAUDE.md` "Build jobs". The text below is the plan as written on 2026-12-24; where it differs from this box, the box is right.

| Measured 2026-12-24 | desktop | Mac | flip |
|---|---|---|---|
| `build.sh` | 46 s | 85 s | 79 s |
| `test.sh`, 248 tests (380 s one after the other on the desktop) | 105 s | 193 s | 187 s |
| Not checked there | - | FMOD (2 tests), GLFW focus events, bindless textures | tests that need installed Workshop mods |

- **Same output:** the class files of the Mac, the flip and the desktop are byte-identical; only the build time in `build-info.properties` differs.
- **Differences from the plan:** no `--shard` and no `needs:` tags (a test that cannot run says so and the result lists it); tests that measure time carry
  `// test.sh: alone (<why>)`; `auto` takes the laptop that would finish first; no wait before a build job, one JDK for all (Zulu 27.0.1.1).
- **Found on the way:** the first Mac test runs showed a real bug on ARM processors (`ObjectList`, `docs/override-edits.md` L59).

## Where the desktop's time goes

From `~/.local/state/pzopt-queue`, jobs submitted 2026-12-17 12:00 to 2026-12-24 12:00:

| Machine | Queue time used | Of it |
|---|---|---|
| desktop | 67 h | runs 28.5 h, **builds and tests 19 to 24 h**, other commands 7.5 h, media 3.4 h, releases 3.1 h |
| flip | 42 h | runs only |
| mac | 3 h | runs only |

19 h is the jobs that name `build.sh` or `test.sh`; 24 h adds wrapper scripts whose name says build or test.

- `scripts/build.sh` takes about 45 s. `scripts/test.sh` takes 310 to 360 s: it starts 248 test programs one after the other.
- A build or test job waits 277 s (median) before it starts, 24 min at the 90th percentile (96 jobs still on record).
- While it runs, no game run can start on the desktop, although it needs neither the game nor the screen.

## What the machines have

| | desktop | flip | mac |
|---|---|---|---|
| CPU threads | 16 | 24 | 8 |
| JDK | 27.0.1 | 25.0.5 | **none** |
| bash | 5 | 5.3 | **3.2** (`build.sh` uses `mapfile`) |
| sed, stat | GNU | GNU | **BSD** (the shader steps and the build info need GNU) |
| Lua for the settings checks | yes | yes | **no** |
| GL for the shader link tests | NVIDIA, Mesa | Mesa | **no Linux GL** |
| `projectzomboid.jar` | same file (sha256 `88987df1...`) | same | same |
| the 38 stock shaders the build reads | same | same | same |

No two build outputs differ only in upper / lower case, so the Mac's file system is no obstacle.

## The design

### 1. Tests in parallel (`scripts/test.sh`)

- `--jobs N` runs N test programs at once, each with its own temp folder; output is printed per test, failures last.
- `--shard i/n` and `--only` / `--except <tag>` pick a part. A test that needs something says so in one comment line:
  `// needs: linux`, `gl`, `nvidia` or `game-dir`.
- The timing tests run alone at the end, not beside others.

This helps every machine at once. Estimate on the desktop: 5 to 6 min becomes 1 to 1.5 min.

### 2. A new job kind

```
harness/queue.sh submit build [--on auto|mac|flip|desktop] [--tests all|none|<names>] [--wait] --label <name>
```

- **Not bound to the session's machine.** Affinity stays for runs, where numbers must be comparable. A build's output does not
  depend on the machine (proved in phase 1).
- **`auto`:** the connected builder that would finish first, from its queue and the size estimates. The desktop takes the job only when no
  builder is connected or the wait would pass 10 min.
- **It uses the laptop's normal lane**, one job at a time with the runs there. A build beside a run would spoil the run.
- Jev ranks build jobs with the others. New policy text: on the flip a run goes before a build unless the build has waited 10 min.

### 3. What happens in a build job

1. **Freeze the source.** At submit, copy `src tests scripts tools launcher install.* harness` (no runs) into the job's folder. Editing or
   rebuilding the worktree afterwards no longer changes or breaks a queued job.
2. **Resolve git on the desktop.** The commit, the dirty mark and the release dates of the settings come from git, which the laptops do not
   have for a worktree. They go along as files / variables.
3. **Send** to `~/pzopt-build/<worktree>/` on the builder; only changes travel. This is apart from `~/PZ_Optimization`, which the runs use.
4. **Build against a reference folder**, `~/pzopt-build/ref/<jar sha256>/` with the jar and the stock files the build reads, sent once from the desktop.
   Not against the laptop's game install: a run may be changing that one, and older game versions work the same way.
5. **Bring back** the exit code, the log and `build/classes`. The classes land in a new folder first and replace the old one in one rename, so
   `--install opt` never meets an empty folder. They are fetched between two desktop jobs, not during a run.
6. **Check:** when the worktree changed since the submit, the result says `stale=yes` and the old classes stay.

### 4. What stays on the desktop

- Release builds (`release.sh`), Workshop uploads, encodes and every run bound to the desktop.
- Tests tagged `nvidia` or `game-dir`; on a Mac build also those tagged `linux` or `gl`. They run on the flip or the desktop as a second, short job.
- The DLSS and Jolt libraries: laptop builds use `PZOPT_DLSS=0`; the desktop adds its own compiled copy when it fetches the classes.

## Phases

| Phase | Work | Go on only if |
|---|---|---|
| 0. Parallel tests | `test.sh --jobs`, the `needs:` tags | same passes and failures as the serial run, three times |
| 1. Same output | one identical JDK on all three; build the same commit on each | every class file is byte-identical, bar the build time in `build-info.properties` |
| 2. Mac | `submit build`, Mac only, opt-in | 20 real builds give the same result as the desktop; a cancelled build and a lost connection leave no process and no half result |
| 3. Flip | add it as the second builder | runs straight after a build match runs after idle; else a pause between them |
| 4. Default | sessions use `submit build`; `submit cmd` with `build.sh` prints a hint; skills and `CLAUDE.md` updated | desktop time spent on builds and tests falls below 3 h a week |

Phase 1 needs software on the Mac: a JDK in the home folder, and `bash`, `coreutils`, `gnu-sed` and `luajit` from Homebrew. They are used only through the
build job's `PATH`. If the scripts still misbehave there, the fallback is a Linux container in `colima` (already installed), slower and heavy on its 16 GB.

## Risks

| Risk | Answer |
|---|---|
| Different JDKs give different class files | pin one version; the build refuses another |
| A build warms the flip and the next run is slower | measured in phase 3 |
| Copying the classes back disturbs a desktop run | fetched between jobs |
| A laptop sleeps or drops off the network | the job goes back to pending and may move to another builder; safe, because a build can be repeated |
| Two copies of `build.sh` drift apart | there is one: the job sends the worktree's own `scripts/` |
| The live queue breaks for other sessions | the new code is tried in a separate `PZQ_DIR`, then swapped in as described in `harness/CLAUDE.md` |

## Expected result (estimate)

- 19 to 24 h a week leave the desktop's queue, about a third of it; runs there wait less.
- A build job starts at once most of the time: the Mac was in use 3 h of the last 168.
- Phase 0 alone saves about 9 h a week: some 12 of the 19 h are tests, and they would take about a quarter of the time.

Not measured yet: build and test time on the laptops, the network speed to them, the flip's warm-up effect.

## Decided (maintainer, 2026-12-24)

- Start with phase 0. Anything the Mac needs may be installed there (done: `bash`, `coreutils`, `gnu-sed`, `luajit`).
- The flip and the Mac follow the same queue rules as the desktop: no special hours, one lane per machine, Jev orders it.
- The machines should be on a par where possible: the same JDK, the same tools, the same tests. What a machine cannot do (GL checks on macOS,
  NVIDIA checks off the desktop) is said in the result, never skipped silently.
