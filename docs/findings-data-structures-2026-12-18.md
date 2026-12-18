# Container replacements (data-structures pass), 2026-12-17/18

Worktree `~/pzopt-wt/ds`, branch `data-structures`, uncommitted. Every replacement is off by default under its own key,
umbrella `dsFast`; under `devDsCheck` the stock container is kept beside it and every difference is counted. Measured on the
flip (Project Zomboid 42.23.0, Zulu 25). Every switch writes both forms in both halves of a run, so the price of writing twice
is in both halves and in none of the numbers. Game, render and other threads are never added up. "Shown" = two runs of one
scene with the same sign and more than 3 SE combined (error widened by sqrt(chi2/(n-1)) when runs disagree); everything else
is "not resolved", never "no effect". This document makes no adopt or drop choice: the maintainer decides.
Records: `~/pzopt-wt/ds-shared/notes/` (results.tsv 120 rows, replace.md, dseach/, threads.tsv, mem/, jit12-share.txt).

## Correctness

- Last green build b14 (frozen `ds-shared/t14`): 1,996 classes, bytecode audit 11,480 unedited methods / 0 mismatches, all tests
  (DsThreadsTest, SnapshotOrderTest, DsRewriteTest, LuaCaptureRecycleTest). Horde check: 0 differences (dsLookupMemo 0 of 5,754,455,
  dsSquareObjects 0 of 5,860,168).
- b13 checks (Louisville, storm, town, horde): 0 differences except one dsLookupMemo answer in 998,513, a race inside the check's
  second map (fixed in b14).
- Two Vineflower mis-renders in new overrides fixed and marked `// pzopt: decompiler fix`: `Translator.cryAboutUnicodeConfusables`
  (a method reference, not a lambda), `BentFences.checkDamageHoppableFence` (a constant read through the object).
- Thread faults found and fixed in the pass: SnapshotChm / SnapshotHashtable copy order and a hole in view() (forced-order test: old 4 wrong,
  view() 2 wrong, now 0); `Scan.byReference` shared "last class" field (b14); the b11 thread review (27 of 76 rows worse than stock,
  23 fixed, 4 kept to one-thread places).
- No in-game difference counter: dsListeners, dsChunkSounds, dsSubModels (argued and unit-tested), dsSeparateWalk.

## The whole set (b12b, all families on one switch, 2-frame slots, 14 runs, none void)

| Scene (runs) | Game thread, us a frame | Wall | Control (500 us planted) |
|---|---|---|---|
| Louisville horde (2) | -669 +-108 (-4.0 %) | -651 +-126 | +596 +-144 |
| town drive (4) | -182 +-33 (-2.65 %) | -168 +-39 | +606 +-37 |
| spinning route (4) | -241 +-49 (-2.5 %) | -256 +-57 | +511 +-62 |
| storm (4) | -239 +-69 (-1.9 %) | -265 +-81 | +511 +-72 |

All shown; other threads not resolved. Town: the saving sits in logic -106 +-21 and z_collect -41 +-4, the render hand-off wait
grows +20 +-5. The town control reads high in b10 and b12b alike (side effects of the planted loop, ~90 us unexplained).
dsObjectList alone: Louisville -411 +-128 (wall -475 +-126), 61 +-21 % of the set. 16-frame slots do not recover their own control
(+2 +-341), so they are not used. b10 (before the thread fixes, kept as its own record): Louisville -865 +-117, town -88 +-36,
spin -210 +-90 (runs disagree), storm one valid run -255 +-146.

## Per family (b13 dsEach, 5 scenes x 2 runs; dsEach controls read 0.7-1.2x their real size)

Shown cheaper:

| Family | us a frame |
|---|---|
| dsRingOps (render) | Louisville -217 +-40, storm -137 +-38, spin -135 +-31, town -65 +-21, horde -39 +-6 |
| dsObjectList | Louisville game -390 +-32 |
| dsEcs | Louisville game -59 +-14, other -398 +-55; horde game -14, other -13 |
| dsSpriteFlags | storm other -67 +-11, spin other -42 +-7, Louisville game -13 +-4 |
| dsLuaFunction | spin -28 +-9, horde -20 +-2 |
| dsLevelData (other) | town -9 +-2, spin -17 +-4 |
| dsSplash | town -11 +-2, horde -7 +-1 |
| dsBoneMaps | storm -9 +-3, spin -11 +-3, horde -6 +-0.5 |
| dsLampWalk | horde -37 +-6 |
| dsChunkSounds | horde -11 +-1 |
| horde only | dsSnapshot -8, dsStats -8, dsOwn render -10, dsStateParams other -5, dsReused other -4, dsProgramId render -2 |

Shown dearer: dsShaderParams horde other +25 +-3; dsSquareObjects spin +16 +-5 on b13 (b14: spin +4.2 +-6.6, storm +2.9 +-6.7, not
resolved; container column still +15..+20, unexplained); dsObjectPools horde game +11 +-2, render +5 +-2; dsVocals horde +4 +-1;
dsKeyBindings horde +4 +-1. Everything else, in every scene, is not resolved (ten of the fourteen b13 families are never shown).

## The lamp loop (one loop, three answers; only one belongs in a merged tree)

checkLightsSet in-run, horde, 4 runs: -116 +-7, -69 +-13, -137 +-7, -96 +-8 us (same sign, not averaged: the lamp count differs
between fights). The loops session's L9 (desktop, horde: stock 509 / 166 -> 83 / 71, both 68 / 76) and dsLampWalk (horde -37 +-6)
are the other two answers.

## Costs every container pays

- Class hierarchy: a loaded JDK container subclass turns untouched call sites from direct into guarded calls. On b12b:
  HashMap.size (83 sites inside HashSet.size), HashMap.remove (23), Vector.size (29, inside Stack.peek / pop), HashSet.iterator (20),
  HashMap.get (58 sites saw our objects). containsKey / contains are direct again since b11. Per call +0.35 to +1.75 ns (JMH with the
  game's JIT flags; macOS runs without those flags). Per frame inferred below 1 us since b11.
- Memory: +14.0 MB live heap standing still (+1.1 %), mostly Object[] +9.4 MB and long[] +6.0 MB; Louisville +1.4 MB, not resolved
  (off runs differ by 13.9 MB). Owner of the growth needs a heap dump.
- Rewriter map lists (inferred, not run in game): Louisville +128..+190, spin +33..+52 us; the plain-rule list changes sign with the launch.

## Other measurements

| Item | Result | Status |
|---|---|---|
| luaFastTable, 4 whole horde fights | the two off fights differ by 1,146 us | not resolved; needs an in-run switch (it was only measured as luaJit's base) |
| Second write, four render maps | Louisville +1.4 +-8.6, town -4.9 +-8.1 | not resolved |
| dsReused variants count / idset | game +14.9 +-32.8 / +4.2 +-16.0 | not resolved |
| dsActionStack | -35 +-46 | not resolved |

## Not built

CombatManager.calcValidTargets sorts (16-18 us; the comparators are no valid order, so no keyed sort reproduces TimSort's result and
TimSort may throw: game bug #390), ModelManager.derefModelInstances (12 us; the time is the instances' own memory), hutch maps,
players by id (multiplayer only), chunk square layout, pre-sized HashMap, Collections.synchronized* (0-3 samples in 370k-560k), dsRunData.
Covered by the loops session: IsoCell.ProcessRemoveItems (7-10 us, its item S1), processItems / processWorldItems (4-8 M compares at a
chunk load by its calculation, not measured), VehicleParts.getPartById (F6).

## Risks

- Lua and mods see only stock types; every replacement stays assignable. Mod classes that override equals take the stock path in Scan.
- Mod-registered fences, animals, translations and scripts go through NameMap, written at load.
- 136 of ~685 HashMap sites are used by more than one thread (hand-over or concurrent; the trace cannot tell).
- `IsoGameCharacter.characterActions` (dsActionStack) is used by the game thread and the frame workers: safe only while the batch
  joins order those accesses.
- Double ownership at a merge: FBORenderObjectPicker (bugfixes session), BentFences (loops and branches sessions).

## Incidents and void runs

- ds-w7 Louisville blocks 3-4 and all 12 ds-w7 town runs withdrawn for the queue share, not resubmitted.
- Job 17692 cancelled after 484 s: the Purify tool left line-number entries past the end of the code in 8 classes (fixed, -Xverify:all check).
- guard.sh never ran on the flip before 2026-12-17 17:28 (the flip's own `--wrap` replaced ours); run.sh fix:
  `ds-shared/patches/run-sh-chained-wrap.patch`, not committed.
- 18260 / 18304 stopped at ~221 s (guard limit under the fight's cap); horde runs now carry an honest size.
- Ripples overflow in released code (fixed on master ddb00d2f): flip-ds-st10-1-storm void.
- Two flip JVM crashes inside the JIT compiler threads (2026-12-18 04:47, 05:00; one with dsFast off): matches the flip hardware
  pattern, not proven; both re-run clean.
- God mode does nothing on 42.23: every horde run used here had an unhurt player; all fights ended at the time cap (66-117 of 150).

## Open

luaFastTable in-run; dsSquareObjects' remaining container cost; heap-dump attribution of the +14 MB; the rewriter map lists in game;
ds-v8 pure-tree runs, ring-only runs, price per write, load time (dsKeyframes).
