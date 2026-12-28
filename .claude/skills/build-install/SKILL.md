---
name: build-install
description: Compile the class overrides and run the unit tests (as a queue job on the Mac or the flip), install or remove them in the Project Zomboid game directory, run the parity gate. Use after any change under src/ or when switching between stock and optimized for a run.
---

# Build and install

```bash
# the normal way: build + tests on the Mac or the flip, whichever is done first; the classes land in this checkout's build/classes
harness/queue.sh submit build --name "<session name>" --label <name> --intent "<why>" --progress "1/3 builds" --wait     # --tests none | "<Test> ..."
# by hand, only when no game run is going on the desktop (1 to 9 s and 105 s):
scripts/build.sh                    # javac --release <game JRE> -> build/classes/, only what changed (--full: everything)
scripts/test.sh                     # JVM-only tests in tests/, several at once (--jobs N); names = only those; --full = all random rounds (releases)
luajit tests/lua/effect-why.lua     # 1 s, any time: every setting has its reason per resource; a build fails without it
pgrep -fa '[P]rojectZomboid64'; pgrep -fa '[h]arness/run.sh'   # nobody mid-run (peers included)
scripts/pzopt.sh reinstall          # uninstall exactly what was written, then install
scripts/pzopt.sh status
```
Parity gate (recalc output must equal stock byte for byte):
```bash
scripts/accept.sh --prop workers=4      # build + install + harness/parity-gate.sh
```
- `submit build` in detail (what the result means, `stale=`, checks a laptop cannot do): `run-queue` skill, section 3. The class files are the same as
  from a local build. Release builds (`release.sh`) and `accept.sh` stay on the desktop.
- In the queue nothing is installed by hand: `submit run --install opt` installs `build/classes` for its run, after the build job is done.
- A new test: one `*Test` class with a `main` under `tests/`; it must pass on the desktop, the flip and the Mac. No fixed paths in `/tmp` (tests run beside
  each other, each has its own temp folder); a test that compares times carries a line `// test.sh: alone (<why>)`; a check a machine cannot do
  prints a line with `skipped`, which the build job lists.
- Random rounds in a test: `Rounds.of(<all>, <a part>)`; the part must take about a second. Build a failure message only on failure in a loop
  (`if (!ok) Check.check(false, "..." + x)`): the texts of the checks that passed were 60 % of GlassShardsTest.
- Announce a reinstall to peer sessions; a reinstall seconds before their launch changes what
  their run measures.
- Stock measurement = `scripts/pzopt.sh uninstall`; put the classes back afterwards.
- Runtime switches live in `<game dir>/pzopt.properties` (keys from `Config.java`); use
  `harness/run.sh --prop k=v` per run instead of editing that file by hand.
- `src/overrides/` must exist locally; if missing see the `override-game-class` skill.
- Proton dir: prefix with `PZ_DIR=/games/steamapps/common/ProjectZomboid`.
