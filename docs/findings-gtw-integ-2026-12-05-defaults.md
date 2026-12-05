# gtw-integ: the five exact keys on by default (2026-12-05)

Maintainer's decision after playing the merged build with every key on: `tileRecordParallel`, `animalLosSnapshot`,
`batchJoinWake`, `waitTimerSlackNs=1000` and `luaSilentCombined` are on by default. The off-screen tier
(`zombieOffscreenMin`, `zombieOffscreenTier`, `zombieGroupTick`) and the simulation cap (`simRateHz`, `simInterp`) stay off.

Laptop checks on 42.23.0-RC2 (Louisville, `devDrawListCheck=7 devLuaSilentCheck devAnimalLosSnapshotCheck`, uncapped):

| machine | tile draw list | Lua silent | animal snapshot | console |
|---|---|---|---|---|
| Mac (`mac-gtw-def5-mac-tiles-*`) | 2,288 passes / 282,342 entries / 0 mismatches, 0 late-light | 2,077,471 ok / 0 | 15,000 walks / 0 stale | game data errors only |
| flip (`flip-gtw-def5-flip-tiles-*`, `flip-gtw-def5-flip-*`) | recorder active (splice frames in the stacks), 0 difference lines; the 1800-frame summary never printed at ~35 fps | 1,261,195 ok / 0 | 11,345,754 entries / 0 stale | game data errors only |

Pitfalls found on the way:

- `tileRecordParallel` is off while mirrors, pixelLight or foliage sway are on (`tileRecordVisuals=false`). Every maintainer
  machine's options have them on, so a check run must pin `--prop mirrors=false --prop pixelLight=false --prop foliageSway=false`
  or the recorder never runs (the first laptop runs: `async frames=0`, `stock passes=7998`).
- `harness/run-mac.sh` never installed or passed the Java agent that a signed game jar (42.22.1 on) needs, so every Mac
  harness run since then ran stock; on 42.23 it sat at "click to start". It now copies `pzopt/agent/pzopt-agent.jar` and
  launches with `-javaagent`. It also lacked run.sh's 42.23 `mod_storage/pzopt-harness -> ../Lua` link and has no `--preset`
  (write the preset's flags out). master's run-mac.sh has the same agent bug.
