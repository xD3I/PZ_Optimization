# PZ Optimization as patches at load (job 5 of the renderer study, 2026-12-27)

Goal: a release carries what we changed, not the game's classes; it installs by hand as before, works with every launcher already out, and moves to a new
game build with little hand work. State: built and tested on branch `load-patches`, not released.

## How it works

`src/overrides` stays what we edit. `scripts/build.sh`, on a signed game jar:

1. javac compiles the overrides to `build/dev/pzopt/overrides` (audit as before).
2. `tools/patch` `Make` puts only our edited methods and new members into the jar's own class. Every other method keeps the jar's bytes.
   `Same` proves it for each method (the jar's bytes or ours, nothing else), `Silent` looks for differences the `// pzopt:` rule does not see.
3. `Pack` writes `pzopt/pzopt.patch`: copies from the player's own jar plus our bytes. `pzopt/overrides/` has only the classes the game does not have.
4. The agent (`pzoptagent.Patches`) checks every class it will patch against the jar (size, CRC) before the first one loads. One mismatch: nothing is
   patched, the game runs stock, `agent.log` says why.

Numbers (42.23, 4b445c15): 930 game classes patched, 795 KB for 9,718 KB of whole classes; 36 classes of our own.

## By hand, and the launcher

- By hand: the same two steps as before (copy the unzipped files, add the `-javaagent` line). Class files of an older release left in
  `pzopt/overrides/` are ignored: only names in `pzopt.patch` count. `PatchesTest`.
- Launchers 0.1.0 beta 2 to 4 call the installed agent's `Branches.create / classes / apply` for a native image; those three are the bridge and keep their
  form. Images built and played with beta 5's code: "Native image" below.

## The game code still in it

The patches hold 101,962 instructions; 23,050 of them (23 %) also stand in the same class of the game, mostly runs of 1 to 7, the longest 35
(`Model.pzoptDrawGlass`). Not measured: pieces of other game classes, and the `pzopt.*` helpers. The repository's `src/overrides` still holds the
decompiled classes; only the release stops carrying them.

## Moving to a new game build (`Move`)

`Move OLD_JAR NEW_JAR OVERRIDES SRC CLASSES OUT`: an edited method goes over when the game left its original alone. Everything else stays the game's
and is named in `OUT/by-hand.txt`:

| Rule | Why |
|---|---|
| the original changed, or is gone | both sides edited it |
| our method holds a piece (8 instructions) of a method of that class the game changed; 20 of another class | a written-out copy goes stale silently (`Item.pzoptDoParam` lost four item parameters on 2026-12-17) |
| our code repeats a number the game no longer has there | `WAIT_BYTES`: 50 MB became 64 |
| called by an edited method that is left | part of the same edit |
| a constant changed or became a field; a switch table is numbered another way | the compiler had written the old value in |
| a field or method is gone (each method of ours that uses it is named) | it would fail when first used |
| our method repeats 4 instructions with a call that only one, changed, method of the file has | a short condition written again |

`Against` compares the result with a port made by hand, `Diff` shows what differs.

Checked on 2026-12-27 against the ports made by hand (all four versions built from 2abf81d9; `Move` takes 3-5 s):

| Update | Edited methods moved | Same as the hand port (edited + our own) | Different | Different and not named | Methods named for a person |
|---|---|---|---|---|---|
| 42.20.4 to 42.21 | 1,748 | 2,963 | 17 | 2 | 216 |
| 42.21 to 42.22.2 | 1,654 | 2,870 | 64 | 9 | 500 |
| 42.22.2 to 42.23 | 1,663 | 3,252 | 23 | 1 | 592 |

Read by hand, the 12: two are wrong (`FBORenderCell.checkTreeTranslucency`, `pzoptTreeNeedsPerFrame`: from 42.21 driving counts as aiming for see-through trees, our
short copy of that condition keeps the old one). Ten behave the same or only lack something the hand port added (values that became constants, extra `fboRenderChunk` checks,
the view-cone culling of newer branches, a helper nothing calls any more). So the goal "none applied wrongly" is NOT met yet, and the rules were made while looking
at these updates: only the next game update is a real test. `Core.tileScale`-like cases show as different and are equal.

## Speed against whole classes (2026-12-28)

Same commit built both ways (606bf623; the Mac pairs with the view-cone fix e6abea48), uncapped, alternating, medians of three runs a side:

| Machine | Spin fps, patches / whole | p99 ms | 120 km/h drive fps | p99 ms | Start to main menu s (spin runs) |
|---|---|---|---|---|---|
| Desktop | 183.0 / 183.2 | 15.6 / 15.2 | 291.5 / 292.4 | 7.9 / 7.9 | 7.8 / 7.8 |
| Mac M1 Pro | 128.2 / 129.7 | 18.3 / 18.2 | 179.3 / 179.1 | 11.2 / 11.3 | 12.3 / 12.3 |
| flip | 52.0 / 51.9 | 41.5 / 41.7 | 55.5 / 51.1 | 36.7 / 40.1 | 13.9 / 15.0 |
| Dell | 23.1 / 23.7 | 94.6 / 99.1 | 36.6 / 36.5 | 57.0 / 62.1 | 32.6 / 31.3 |

No cost found; the flip's drive lead is not explained and not counted. 0 class errors in 48 runs. Runs `lps-*` (Dell and Mac: numbers 4-6).

## Beside other Java mods (2026-12-28)

Flip, Build 42.23, each set once with the patches and once with whole classes (runs `lpm-*`). Compared: the errors, warnings and ZombieBuddy lines of console.txt, numbers left out.

| Mods | Result |
|---|---|
| ZombieBuddy 2.3.4 + Floppy Fabrics 0.8.1 | same 116 lines; flags, bunting and awnings move in both (16,295 / 16,067 px a frame) |
| + Wind Sway 0.6.0, Dead Canvas beta 15.1, horde at the pier | same 295 lines |
| ZombieBuddy + Viewpoint 0.1.7.2, first person | "all 160 patch targets and 126 private members found" in both; 14.1 / 14.6 fps, p99 183 / 171 ms, one run each; same lines but for two of ours that come and go |
| ZombieBuddy's agent before ours | both refuse: 4 of our classes are loaded already, the game runs stock, `agent.log` says how to fix the order |
| ZombieBuddy + ZBBetterFPS | not tested: it wants ZombieBuddy 2.4.0, the Workshop has 2.3.4; ZombieBuddy leaves it out |

One of the lines that come and go is the known `tileDepthFix` NullPointerException (`prepareUnder` before loading has finished; the fix waits in the `mod-compat` tree).
A run whose mod does not fit the game version ends by itself now (the game asks "Mods are missing. Load anyways?": `askedTick` in `pzopt_harness.lua`).

## Multiplayer (2026-12-28)

`harness/mp/pvp-mp.sh` (run `lpm-pvp-patch`): two clients with the patches on a stock dedicated server: both "checksum passed", 228 classes active each, four shots, wounds and blood on both sides, no class errors.
Not run: a hosted game (main menu > Host), where the server JVM gets the agent too.

## Native image (2026-12-28)

Desktop, launcher beta 5's code (`launcher-older` 72a1684d), Oracle GraalVM 25.0.3, two copies of one worktree, one with the patches, one with whole classes: both convert in 2:32, both
images play, 229 classes of ours active, no missing registrations, no crash at the end. Spin route, three pairs, order swapped each time (`lpi-*`):

| | 1 | 2 | 3 | p99 ms |
|---|---|---|---|---|
| patches, fps | 367.0 | 368.2 | 372.3 | 6.4 / 7.0 / 6.2 |
| whole classes, fps | 376.0 | 374.0 | 381.8 | 6.2 / 6.1 / 6.0 |

About 2 % slower in every pair. Likely cause, not proven: the launcher's profile (`profile.iprof.gz`) names places in the code by position, and was recorded with whole classes; with the patches the methods we did
not edit have the game's own bytes, so other positions. A profile recorded with the patches would tell (`launcher/profile.py`, a launcher release).

## Open
- The image's 2 % (above).
- Another way to find the short copies (the two wrong ones), and fewer methods named for a person.
- The moved result of a real update started in the game; a real Windows PC (Wine and three laptops are checked, the launcher's install too).
- The fix of the in-game updater (issue #162) is out since bb7f01e1: its first real use is the first release with this agent.
