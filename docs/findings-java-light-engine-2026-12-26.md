# The lighting engine in Java (2026-12-26)

Question: can the CPU cost of the game's native lighting thread (`libLighting64`) be cut without changing the light players see?

**Answer: yes.** A Java engine gives the same light values for a sixth to a ninth of the thread's CPU time on the desktop and the flip and
about a quarter on the 4-core Dell. The Dell gains 17 % fps (24.9 -> 29.1, three runs a side); the desktop and the flip gain none, there the thread
has a core to itself. Inside a GraalVM native image it adds 9 % on the Dell's drive and 19 % on the spin ("In a native image"). Setting `lightEngine` = `native` (default) | `java` | `check`. Not ready to be on by default: see "Open".

## Where the time went

- Profile of a desktop drive (`ap38-s-20261224-185350`): corner colours ~36 % of the thread, line of sight and its square lookups 35-39 %,
  sunlight 10 %, square colours 7.5 %, relinking 3 %.
- The library works out the whole loaded map in every update. In a recorded drive (447 updates) 233 had nothing pushed to them and still
  cost 17.6 ms each offline; the Java engine needs 1.8 ms for those.
- No cheaper lever was found (inferred from the profile and the update mix, not tried one by one).

## What the engine does

An update takes the pushed chunks, relinks squares through walls, doors and windows, tests lines of sight from the player, spreads sunlight and
lamps (at most five a square), adds torches, and derives square and corner colours. The Java version keeps every square's values and works
out again only what a push, a move, a lamp or a torch touched. One thread, 20-37 MB of heap (offline).

## Does it match

| Check | Squares compared | Light values that differ |
|---|---|---|
| Offline, library against itself | 50.1 M | 0 |
| Offline, drive recording, final code (repeated by the parent session) | 9.88 M | 0 |
| Offline, night recording, final code (repeated) | 7.08 M | 0 |
| Offline, 8 randomly disturbed replays | 65.0 M | 0, except one update each in two of them |
| In game, drive, `jl-check-drive2-20261226-124406` | 3.62 M read by the game | 0 |
| In game, night with lamps and torch, `jl-check-night-20261226-123352` | 0.81 M read | 0 |
| In game, macOS, drive, `mac-jl-mac2-check-drive-20261226-200557` | 1.60 M read | 0 |
| In game, macOS, night with lamps and torch, final code, `mac-jl-mac8-check-night-20261226-204236` | 0.91 M read | 0 |

The offline runs and the first two in-game checks are from before the lamp-list fix below; replayed offline with it: night 7.08 M and drive 9.88 M squares, 0 differ.

**Found on macOS and fixed: the lamp list.** Each square carries the lamps and torches that reach it; characters are lit from that list. When only the
list changed (a torch fading, a lamp replaced by another) and not the colours, the Java engine raised no "changed" flag. The library does not either, but it repeats
its flags, so the game saw the new list most of the time. In one night run 582 of 922,555 squares read had another list than the one handed over last, none another
drawn value. Now the engine flags a changed list: about 19 more squares an update at night, 0.3 on the drive (offline), and 0 such squares in the run above.
An earlier night run had 2 squares whose lists differed between the engines; most likely a torch that changed between the two updates, not seen again in two runs.
`JavaLightTest` fails without the fix.

Not the same as the library:
- No square under the player, or a dead player: Java keeps the last sight values, the library hands out older ones (the two exceptions above).
- Coloured light through walls or windows, or a sky that is not grey: the library does not reproduce its own result there.
- "Changed" flags per chunk level: offline 6 (drive) and 83 (night) differ; in game on the drive 1,494 missing and 1,105 extra of 252,416. Harmless: no
  square flag is missing offline, and when only the chunk is flagged the game asks its squares, finds none changed and does nothing.
- "Changed" flags per square: the library flags some that Java does not; on the drive the 45,375 of them the game read held unchanged values.

## Library against Java, `drive-120-south`

Uncapped, god mode, no Steam. Lighting thread in cores.

| Machine | Runs a side | Lighting thread | fps | p99 ms | p99.9 ms |
|---|---|---|---|---|---|
| Desktop | 2 | 0.26, 0.24 -> 0.03, 0.03 | 563, 594 -> 598, 581 | 7.8, 7.4 -> 6.8, 6.9 | 14.0, 12.8 -> 12.2, 12.2 |
| Flip | 2 | 0.82, 0.83 -> 0.10, 0.10 | 196, 195 -> 202, 188 | 23.3, 23.5 -> 22.4, 24.8 | 34.8, 35.3 -> 34.3, 36.2 |
| **Dell** | 3 | 0.71, 0.70, 0.68 -> 0.16, 0.16, 0.16 | 25.6, 25.4, 23.7 -> 29.0, 28.1, 30.3 | 136, 134, 154 -> 105, 126, 108 | 200, 201, 253 -> 171, 158, 162 |
| Mac (M1 Pro) | 2 | 0.27, 0.26 -> 0.05, 0.05 | 104, 106 -> 108, 108 | 25.8, 24.8 -> 24.9, 24.2 | 34.8, 36.0 -> 40.1, 33.7 |

Mac, night with lamps and torch, one run a side, final code: thread 0.29 -> 0.10, 94.8 -> 95.8 fps, p99 24.6 -> 23.4 ms. The drive once more with the final code: 107 fps, thread 0.05.

Both engines in one desktop run (`check`): 20.4 ms an update against 2.7 on the drive, 17.3 against 3.2 at night. Lamp changes are Java's slowest case.

**Two earlier Dell series are not evidence.** The first (`dell-jl-e*`, 18-21 -> 30 fps) had 0.4-0.7 of a core more JIT / GC / VM work in the library
runs. The repeat with `--schedmon 0.25` (`dell-jl-s*`) showed why: HotSpot's C2 thread was stuck at up to 0.88 of a core in 3 of 3 Java runs and
1 of 3 library runs, and Java came out no faster (18.8-21.7 against 19.4-25.1). Both used a base older than 2506dfba. With that fix (`dell-jl-t*`, the table) C2 used 0.00
cores on the route in all six runs. Rule: a Dell comparison needs 2506dfba and `--schedmon`; split the CPU with `java-light-data/cpusplit.py`.

## In a native image (GraalVM 25.0.3)

One image with both engines (`lightEngine` is read at run time), built with the recipe of the native-image session and a profile recorded with
this branch (its three recordings plus that session's). Dell, G1, uncapped, no Steam, `uiRenderOffscreen=true`; every run valid, C2 0.00 cores
on the route in all Java runs. Averages; the range is over the runs.

| Route | Version | Runs | fps | p99 ms | Frames over 50 ms, a second |
|---|---|---|---|---|---|
| `drive-120-south`, 37 s | Java, library | 3 | 26.3 (25.7-27.1) | 139 | 4.7 |
| | Java, Java light | 3 | 31.0 (30.2-31.7) | 123 | 3.7 |
| | image, library | 7 | 50.3 (48.7-51.6) | 70 | 2.1 |
| | **image, Java light** | 7 | **54.9 (46.8-60.0)** | **58** | 1.1 |
| Rosewood spin, 150 s (6 legs) | Java, library | 1 | 29.9 | 78 | 2.7 |
| | Java, Java light | 1 | 35.4 | 62 | 1.2 |
| | image, library | 2 | 43.3 (42.7, 43.9) | 49 | 0.4 |
| | **image, Java light** | 2 | **51.4 (51.3, 51.4)** | **39** | 0.1 |

- Lighting thread in the image: 0.77 -> 0.11 of a core (drive), 0.78 -> 0.09 (spin).
- Same light: `jl-img-check-20261226-182226` (desktop, `check`): 3.51 M squares read, 0 differ.
- Against the native-image session's own Dell runs with the library: drive 51.0, 51.0 (image) and 27.2 (Java); first 150 s of its five-minute spin
  44.6 and 30.0. The same versions here: 50.3 and 26.3; 43.3 and 29.9. The two sets agree, so its numbers can stand beside these.
- **Not explained:** two of the seven image + Java light drives (`dell-jl-n5`, `-n11`) ran at 47 fps, the other five at 55-60. Same work counts, but
  everything on the game thread was slower, Lua too. Clock, temperature and huge pages were only recorded in the later runs, which had no slow
  one: 2.80 GHz, 56-62 C and no throttling in all of them. The Dell swaps in every run (1.4-2.5 GB).
- In the image the Java engine leads to a third more flushed light changes (10.2k against 7.7k a drive), most likely because its updates end sooner; part
  of the gain goes there.
- Not measured: more than 150 s (the machine-sharing rule refuses longer jobs), the desktop and the flip, Louisville.

Runs `dell-jl-n1..n12`, `dell-jl-p1..p8`, `dell-jl-q1..q6` in the worktree; image `/games/jl-native/final`; scripts `~/pzopt-wt/java-light-native`.

## Parts

- `src/pzopt/pzopt/JavaLight.java` (engine), `LightEngine` (switch), `LightCheck` (in-game comparison), `LightRecorder` (`devLightRecord=MB`).
- `harness/lighting/replay.sh <recording> native java`: plays a recorded session into both engines in a plain JVM, no game needed.
- `LightingJNI`: all 50 native calls go through the switch, **also with `lightEngine=native`** (each native is bound through an overload with
  one extra unread argument). `scripts/build.sh`'s signature check ignores the `native` modifier for this class only.
- Build, audit and 262 tests pass on the Mac (job `jl-mac-build3`).
- Outside the repository, `~/pzopt-wt/java-light-data/`: notes (`ENGINE.md`), recordings, disassembly, scripts. The engine is written from
  notes on how the library behaves.

## Open

1. The wrapper on Windows, first of all with the setting off, because it is in everybody's path. macOS: done, no error in any run.
2. Go back to the library when a Java update throws. Now the light freezes until the world is loaded again.
3. `lightEngine=check` through a long session, a death, a second world, split screen, multiplayer, a horde. Pictures: none were taken.
4. Then on by default for machines with few cores.

Expected, not measured: Windows and macOS would also save the ~1 GB of tables the library reserves (`lightTablesTrim` gives it back on Linux only).
