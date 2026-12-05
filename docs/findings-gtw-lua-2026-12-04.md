# Findings: gtw-lua — the Lua side of the game-thread pass (2026-12-04)

Worktree `~/pzopt-wt/gtw-lua` (branch gtw-lua from port-42.23, game 42.23.0-RC1 revision `1abdfefce2`). Desktop only, standard pass configuration (uncapped, enhancements off, tiered zombie updates, G1).

Runs before 05:10 rendered at 2400x1350 because no monitor was connected: these are **pilot data**. Every run from 05:10 used `--wrap "gamescope --backend headless -W 5120 -H 2160 ..."` and checked `resolution=5120x2160`.

There was no recording, so the settle-frame check was not possible. Louisville runs were verified by `see_all=false`, `strongPastBudget=0`, strongMarks 5,600-5,900, a complete route and an fps in range. No run was thrown away. The pilot `gtw-lua-lou-mod1` failed in the recorder and its files were copied out by hand.

**Correction (follow-up, 07:40):** the staged mod folder's `Lua/layout.ini` had the character info window open, and every modded run up to 05:51 carried it. That window's 3D character view keeps it from ever being held by the retained UI, so it redraws every frame: about 0.5 ms a frame, about 0.4 ms of it Lua. `~/Zomboid`'s layout has the window closed. The corrected modded profile is `gtw-lua-lou-mod5k-b`. The `luaJit` A/B runs (06:04, 06:16) still had the window open; their verdict does not depend on it.

## What was built (all default off)

| key | class | what it does |
|---|---|---|
| `devLuaCoverage` (dev) | `pzopt.LuaCoverage`; hook in all nine `LuaEventManager.triggerEvent` overloads, `LuaZombie.update`, `LuaStreamDispatch.loadGridsquare/loadChunk` | Counts every Lua event dispatch and classifies the event's listeners once a frame (game / ours / mod). Writes `pzopt-luacoverage.out` at route end. Reads the listener list under the event-map lock; changes nothing a handler sees. |
| `luaJitExclude` | `pzopt.LuaJit.queue/excluded` | Comma list of `mod:<id>` or Lua path suffixes. A matched function is never compiled; it is marked refused with the reason and counted as `excluded=`. |
| `luaJitContain` | `pzopt.LuaJit.invoke/contained` | A JVM linkage error from compiled code becomes a Lua error for that call; the code is dropped and the function interprets from then on (`contained=`). Never fatal. |
| `luaSilentCombined` | `pzopt.UpdateBatch.dispatchCombined` | Arms the existing `luaSilentSkip` check on the combined entity flight, 42.23's default path, where it never armed. |
| `devLuaSilentCheck` (dev) | `pzopt.UpdateBatch` | Keeps the records the skip would drop and counts each one that would have reached a listener at replay time (`luaSilent ... check ok= diff=`). |

Tests and tools:
- `tests/pzopt/LuaJitExcludeTest`: the matching rules, an excluded function staying interpreted, containment of a failing call.
- `tests/pzopt/LuaJitConformance`: a tool run as a queue cmd job.
- `docs/override-edits.md`: new section for these edits.
- Last build b4: bytecode audit 9628 / 0 mismatches; tests 0 FAILED; LuaJitDiffTest 1,796 / 0.

## Modded harness on 42.23 (task 1)

The 55-entry PZModManager list was staged in a copy of an existing folder: hard-linked mods, the 42.22 bench template with the list's `mods.txt`, ZombieBuddy 2.3.4 as a Java agent. Nothing was subscribed or downloaded; `~/Zomboid` was untouched. It worked on the first attempt.
- All entries load: the harness mod, the ZombieBuddy agent, one Java mod loaded by ZombieBuddy, and 52 Lua mods.
- One 42.23 refusal: a mod's `reloadLuaFile` call, once.
- The other console errors are vehicle-script templates, bones and fonts, not Lua.

## Modded profile (task 2), 5120x2160

| | no mods (`gtw-lua-lou-none5k`) | 55-mod list, corrected (`gtw-lua-lou-mod5k-b`) |
|---|---|---|
| fps | 153.8 | 111.6 |
| mean / p50 / p99 / p99.9 | 6.5 / 5.5 / 17.6 / 27.0 ms | 9.0 / 7.7 / 22.7 / 39.2 ms |
| frames > 33 ms | 2 | 5 |
| zombies loaded | 2,592 | 2,889 |
| game-thread CPU (profiler, ms a frame) | 6.27 | 8.62 |
| — Lua (interpreter and its calls out) | 0.139 | 0.904 |
| — dispatch outside handlers | 0.086 | 0.105 |
| — vehicles | 0.120 | 0.746 (Vanilla Vehicles Animated) |
| — zombie / character update | 2.53 | 2.78 |
| — world render | 2.64 | 3.07 |
| — UI (Java) | 0.061 | 0.103 |
| Lua, mod profiler (ms a frame) | 0.147 (game 0.140) | 0.930 = game 0.343 + 24 mods 0.586 |

With the list, Lua cost per event (total / mods' share, ms a frame):

| event | total | mods |
|---|---|---|
| UI render | 0.248 | 0.127 |
| OnTick | 0.185 | 0.121 |
| OnZombieUpdate | 0.110 | 0.110 (ZombieVisibilityFix, 43 calls a frame) |
| LoadGridsquare | 0.093 | 0.093 |
| UI prerender | 0.081 | 0.008 |
| UI update | 0.070 | 0.021 |
| OnPlayerUpdate | 0.039 | 0.031 |

Top mods by their own Lua (ms a frame): ZombieVisibilityFix 0.120, item_condition 0.086, MiniHealthPlus 0.072, FenceSheets 0.053, VanillaFoodsExpanded 0.050, VisibleDoorDamage 0.044, SurvivorBriefing 0.039, JumboTreeIndoorFix 0.038.

The game's own Lua rises from 0.14 to 0.34 ms with the list; most of the rise is vanilla panels that a mod keeps redrawing (see the follow-up, section C). With the character window open (run `gtw-lua-lou-mod5k`) it was 0.75 ms and all Lua 1.33 ms.

The list also changes the scene:
- Animated vehicles add +0.6 ms.
- In one 2400x1350 pilot, WakeThemUp put about 380 zombies a frame into a state that updates on the game thread (+0.8 ms); it did not happen in the 5120x2160 runs. The zombie-side lever is `entityUpdateAlerted` (off).

Modded fps spreads widely from run to run: 104-123 fps in the pilots.

## Listener coverage per event (task 3), 5120x2160

| | no mods | with mods |
|---|---|---|
| dispatches a frame | 1,901 | 1,907-1,946 |
| with at least one listener | 0.3 % (all game Lua) | 76-78 % (all but 0.3 % from mods) |
| OnZombieUpdate | 1,446 a frame, 0 listeners | 1,431-1,486 a frame, 1 mod listener |
| OnCharacterCollide | 409 a frame, 0 | 422, 0 |
| OnWorldSound | 18, 0 | 19, 0 |
| LoadGridsquare | 12.5, 0 | 15, 8 mod listeners |
| OnObjectCollide / OnAIStateChange | 3.6 / 2.9, 0 | 5.3 / 3.9, 0 |
| OnTick | 13 game + 1 ours | 13 game + 1 ours + 15-19 mod; about 240 listener-list changes in 25 s |
| events with listeners that never fired on the route | 148 | 150 |

## Where Lua time goes (task 4)

Async-profiler at 2 ms, game thread, route window. Shares are of the Lua samples:

| part | no mods | with mods (corrected) |
|---|---|---|
| **interpreting** | **59 %** | **64 %** |
| frames (register writes, frame push / pop, write barrier) | 13.5 | 16.7 |
| tables (HashMap lookups, metatables) | 21.1 | 18.8 |
| boxing (BoxedStaticValues / toDouble) | 11.3 | 11.5 |
| interpreter loop itself | 7.1 | 10.3 |
| our UI-retained read logging (`UiDeps`) | 4.1 | 4.8 |
| **crossing into Java** | **41 %** | **36 %** |
| invoker / generated caller / overload choice | 28.2 | 26.3 |
| game work the called method does | 10.5 | 4.8 |
| argument and return conversion | 0.8 | 2.1 |
| `UiDeps` call logging | 1.5 | 2.7 |

Dispatch cost outside any handler: 0.086 ms a frame without mods, of which 0.058 is the OnZombieUpdate replay.

## `luaSilentCombined`

**Cause.** `UpdateBatch` armed `luaSilentSkip` only on its two other entity paths. On 42.23's combined path, `pzopt-bench.out` read `luaSilent frames=0` beside `combinedFrames=6176`. Every batched zombie's OnZombieUpdate was therefore captured on a worker and replayed into an event without listeners: 6.8 M per Louisville run, 1,450-1,700 a frame.

**Exactness.** The stock dispatch with no callback returns at once; only a listener added while a batch is in flight could differ. `devLuaSilentCheck` results:

| run (5120x2160) | records checked | differences |
|---|---|---|
| `gtw-lua-lou-silentchk` | 4,991,349 | 0 |
| `gtw-lua-spin-silentchk` | 149,563 | 0 |
| `gtw-lua-town-silentchk` | 114,281 | 0 |

**Cost.**
- In-run A/B `gtw-lua-lou-silentab` (500 ms periods): game-thread CPU paired −0.071 ± 0.415 ms. Noise-bound.
- Profiler, `gtw-lua-lou-silent5k` against `gtw-lua-lou-none5k`: dispatch overhead 0.086 → 0.043 ms a frame; replay share 0.93 % → 0.27 % of game-thread samples; captures 6.80 M → 1.33 M.
- Net: about 0.04 ms a frame without mods, zero with a mod listening to OnZombieUpdate.

**Recommendation:** under the bar. It is exact and repairs a default-on key: candidate for default on (maintainer's decision).

## `luaJit` on the mod list (task 5), 5120x2160

LuaJitDiffTest on 42.23: 1,796 results, 0 mismatches.

In-run A/B with `luaJit=true luaFastTable=true`, alternating `luaJit`. The "off" half also turns off the default-on `luaJavaFast`, `luaPatternFast` and `luaStringFast`, which favours the "on" half. Both runs had the character window open.

| run | Lua paired (on − off) | mod Lua | frame paired |
|---|---|---|---|
| `gtw-lua-lou-mod5k-jitab` (500 ms) | +0.185 ± 0.160 ms | +0.122 ± 0.106 | −0.35 ± 0.68 |
| `gtw-lua-spin-mod5k-jitab` (1000 ms) | −0.026 ± 0.075 ms | −0.039 ± 0.038 | −0.12 ± 0.27 |

757-803 functions compiled, 0 failed, about 600 deopts. No gain. **Recommendation:** stays off.

## Conformance corpus (task 6)

`pzopt.LuaJitConformance` loads the game's `media/lua` (1,427 files plus 19 of ours) and the list's Lua (319 files). It runs three headless Kahlua states in lockstep: two interpreter-only states (their agreement marks a result deterministic) and one with every function compiled before its chunk ran. It runs each chunk in game order with `require` and `Events.X.Add` stubbed, then calls every function reachable from the globals. A step stuck for 15 s is abandoned. Run `gtw-lua-conf2` took about 40 s.

| | files | functions | compiled | refused | threw | parse failures |
|---|---|---|---|---|---|---|
| game | 1,427 | 21,488 | 21,482 | 6 | 0 | 0 |
| ours | 19 | 1,257 | 1,256 | 1 | 0 | 0 |
| mods | 319 | 4,227 | 4,225 | 2 | 0 | 0 |

Refusals: 6 over the JVM size / region limit, 2 "register live over multiple values", 1 region-build index error.

Run results:
- 1,765 chunks, 1,062 ran clean headless.
- 18,307 calls, 3,979 returned without an error.
- **0 mismatches.**
- 1 nondeterministic: a message cut after a table address.
- 1 hung: a vehicle utility called with self loops in every state.
- Functions entered at least once headless: game 47.4 %, mods 25.5 %, ours 15.2 %.

**Proposal: what must be true to offer `luaJit`.**
- **Per file or mod:** safe once `luaJitContain` is on.
- **By default:** a measured gain on a real mod list first. There is none, and the follow-up shows why: the Java-call side is already the generated fast path, and compiled code does not touch the remaining interpreter costs that matter.
- **Before any default:** an in-game `devLuaJitDual` run on the modded list reading 0.

## Lazy argument building (task 7)

Listener-less dispatch sites cost 2.6 µs (collisions), 1.6 µs (AI state) and under 0.5 µs (world sound) a frame, handlers included. At most about 0.02 ms a frame can be saved. **Not built.**

## Follow-up: the Java bridge, UiDeps logging, the UI block (coordinator, 07:35; run `gtw-lua-lou-mod5k-b`)

Bound 0.1 ms a frame per item on the modded Louisville. One run used.

### A. The invoker

On 42.23, `luaJavaFast` already does what a resolved-overload cache plus a direct call path would do. After a short warm-up, each invoker gets a generated per-method caller (a hidden class calling a constant method handle, so the JIT can inline the Java method), with typed argument reads and its own overload selection. Methods marked `@AllowModCallers` keep the stock path.

Profile with mods (ms a frame, called game code excluded):

| part | ms a frame |
|---|---|
| all Lua → Java calls (including Kahlua's own library calls) | 0.307 |
| Java method calls | 0.207 |
| — generated per-method callers | 0.202 |
| ·· call into the generated caller and its body (megamorphic call, method handle, casts, inlined callee) | 0.130 |
| ·· Lua frame reads and result push | 0.030 |
| ·· `UiDeps` call logging | 0.024 |
| ·· argument / return conversion | 0.011 |
| — overload choice among same-named methods | 0.016 |
| — stock slow path (MethodArguments, ReturnValues, reflection, varargs arrays) | 0.001 |

The overload choice and the stock path together are about 0.02 ms. The remaining 0.13 ms is the call into roughly 700 generated callers with the called methods inlined. A per-call-site cache does not reach it. Linking each Lua call site straight to its caller is what `luaJit`'s call sites do, and `luaJit` measured no gain. **Stop: not built** (upper bound about 0.02 ms against the 0.1 ms bar).

### B. UiDeps logging

Profiler, game thread:

| | no mods | with mods (corrected) |
|---|---|---|
| logging inside Lua (reads, calls, enter / exit) | 0.008 ms | 0.065 ms (reads 0.040, calls 0.011, exit 0.009) |
| validation (re-checking recorded reads / calls) | 0.052 ms | 0.062 ms |
| end-of-render bookkeeping (`freshEnd`) | 0.002 ms | 0.010 ms |

The 0.15 ms quoted for the logging came from the open character window, which logged its reads every frame. With the window closed the logging is 0.065 ms, under the bar. A dev key that removes only the logging cannot work as an oracle: validation needs the log, so retention would change and the comparison would measure other renders. **Stop: not built.**

The remaining logging is spent mainly on elements that render fresh every UI frame for a clock reason (section C). A cheaper record for them is possible but bounded by those 0.065 ms.

### C. The UI block

Census from `pzopt-ui.out` over the route window, 5120x2160. Fresh renders cost 0.028 ms a frame without mods and 0.357 with the list (0.86 with the character window open). Replays cost under 0.01 in both.

| element | fresh renders a second | fresh ms a frame | output identical | why it is not held |
|---|---|---|---|---|
| ISHotbar | 80 (2 without mods) | 0.127 (0.002) | 100 % | item_condition wraps its render: reads `getTimestampMs` (a clock read is checked at the stock rate) and writes its per-item smoothing state; invalidated 79 times a second |
| ISEquippedItem | 80 (2) | 0.112 (0.003) | 100 % | same mod, same reason (68 a second, plus its `time` field 11 a second) |
| SurvivorBriefingCard (mod) | 32 | 0.034 | 72 % | clock read plus its own animation (`elapsed`): it really changes |
| TTF_MHP_MiniHealthPanel (MiniHealthPlus) | 80 | 0.033 | 100 % | clock read plus `hideTimerLastMS` written each render |
| ISInventoryPage | 19 (7) | 0.025 (0.011) | 96 % | held most of the time (177 replays a second); fresh on capacity changes |
| Clock, SpeedControls, MoodlesUI | 97-390 | 0.003-0.005 each | 95-100 % | Java elements (opaque): their reads cannot be checked; cheap |
| ISCharacterInfoWindow (when open) | 91 | 0.512 | 100 % | opaque through its 3D avatar child (Java); an unmodded player with the window open pays the same |

`uiRetainedMods` is on (the mod-drawn SurvivorBriefingCard replays). No element is held back by a fault of our retention.

The big kind is "changing inputs": item_condition's smoothing makes two vanilla panels re-render on every UI frame while drawing the same thing. That costs about 0.24 ms of fresh renders, mostly vanilla Lua, which is why the game's own Lua doubles with the list. Holding those panels exactly would require skipping the mod's own state update, which the mod would notice. **Explained; nothing built.**

### Follow-up result

A is under 0.02 ms, B is 0.065 ms, and C is explained with no bug. No new key. The three together do not reach 0.2 ms: there is no first real gain for modded players on this path. The modded Lua cost is spread over the interpreter's own work (frames, tables, boxing: about 45 %), the already-generated Java call path, and a few mods whose UI reads the clock.

## Noise floor

- Louisville in-run A/B: ±0.4-0.9 ms SE on frame time and game-thread CPU; ±0.06-0.16 ms on Lua ms.
- Spin: ±0.27 ms frame, ±0.04-0.08 ms Lua.
- Whole-run fps spread: 143-154 fps without mods; 107-112 with mods at 5120x2160.
- No A/A placebo run of my own; the A/B standard errors are the floor.

## Pilot data (2400x1350, before 05:10; character window open in the modded runs)

| run | result |
|---|---|
| `gtw-lua-smoke1` (spin, list) | 329.7 fps; Lua 0.604 ms |
| `gtw-lua-lou-mod1` (Louisville, list) | 123.1 fps; Lua 1.254 ms |
| `gtw-lua-lou-none1` (Louisville, no mods) | 223.2 fps; Lua 0.326 ms |
| `gtw-lua-lou-mod2` (Louisville, list) | 103.6 fps; Lua 1.462 ms |

## Dead ends

- `luaJit` + `luaFastTable` on the mod list.
- Lazy arguments at the hot dispatch sites.
- A resolved-overload cache: `luaJavaFast` already has it.
- Cheaper `UiDeps` logging: 0.065 ms.
- `harness/gtab.py` crashes when `pzopt-gtab.out` column 2 holds 2 or 3; read `col2 & 1` (`.gtw-lua/gtcpu.py`).

## Open items

- In-game `devLuaJitDual` on the modded list, if `luaJit` is ever offered by default.
- Mod-side: item_condition's clock-driven smoothing (about 0.3 ms a frame including the vanilla panels it keeps fresh), animated vehicles (+0.6 ms), WakeThemUp's alerted zombies (zombie side).
- Staged mod folders carry their own `layout.ini`; compare it before comparing UI cost with a `~/Zomboid` run.

## Recommendation per key

| key | recommendation |
|---|---|
| `luaSilentCombined` | Exact, about 0.04 ms a frame. Candidate for default on (maintainer's decision). |
| `devLuaSilentCheck`, `devLuaCoverage` | Dev rigs, stay off. |
| `luaJitExclude`, `luaJitContain` | Off. `luaJitContain` on wherever `luaJit` is offered. |
| `luaJit`, `luaFastTable` | Stay off. |
