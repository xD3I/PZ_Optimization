# Loops + containers + conditions merged: the combined numbers and the options (2026-12-18)

Tree `~/pzopt-wt/merge-all`, branch `merge-all` (local commits only, not pushed), on master 89dd1cc3. Build b5: bytecode audit
16,014 unedited methods / 0 mismatches, 260 condition forms / 0 errors, all unit tests pass. Nothing is decided here.

## 1. What is switched on in "all on"

| Pass | On in the measurement | Left out |
|---|---|---|
| Loops (loops-r12, build 53) | the 240 exact items (`loops-shared/loops-exact-ids.txt`) | X5, G17, E8 (approximate), G13, G15 |
| Containers (ds, b14) | `dsFast=true`, every family | dsLampWalk not wired (the loops L9 lamp loop is kept) |
| Conditions (branches b8b, frozen-merge) | 120 ideas: run in check mode with 0 differences | B142 (not exact), 14 unchecked batch-9 ideas, B40 / B44, and the 45 switch-only ideas (never run in check mode, list in §5) |

Fixed during the merge (all in merge-all, documented in the commits):
- `ObjectPool`: with dsObjectPools on, `pool` is null; loops K5 and conditions B249 wrote into it (NPE on the first frame). Both now
  add into the store dsObjectPools picked.
- B249 skipped a pool class's own `release(T)` (CollideWithObstaclesPoly CCObstacle / CCEdgeRing, animal path Mesh,
  InventoryItemListPool: pooled objects kept their edges / items). Guarded like K5. A bug of the conditions pass, not of the merge.
- B284 (KahluaThread.tableSet) skipped `getMetaOp`, which BlockingKahluaThread / VerifiedSingleKahluaThread override to lock. Guarded
  to the plain KahluaThread. Found by the conditions agent's virtual-call scan (29 overridden calls read, these two real).
- 11 classes had condition forms in `src/branches` and an override in `src/overrides`: forms moved into the overrides.
- `ZombieDressRaceTest` reads `pzoptBr195_updateInternal` as `updateInternal` (B195's copy was diffed: only its state masks differ).

## 2. Combined, inside the run (flip, all three passes on one 2-frame switch, 500 us planted control)

Game-thread CPU and wall time a frame, on minus off, 2 runs a scene, ± 1 SE (widened by sqrt(chi²/(n-1)) when above 1).

| Scene | Game thread | Wall a frame | fps equivalent | Control (has to be 500 us) | chi² |
|---|---|---|---|---|---|
| Horde (shooting, 0 hits) | -1,795 ± 109 us (-14.3 ± 0.9 %) | -1,829 ± 99 us (-14.1 %) | 77 -> 89 (+16 %) | 538 ± 97 | 3.9 |
| Louisville | -2,292 ± 128 us (-12.4 ± 0.7 %) | -2,354 ± 167 us (-12.3 %) | 52 -> 60 (+14 %) | 671 ± 128 | 0.8 |
| Town drive | -884 ± 47 us (-11.4 ± 0.6 %) | -898 ± 66 us (-11.1 %) | 123 -> 138 (+12 %) | 604 ± 88 | 0.9 |
| Spin | -1,042 ± 107 us (-9.5 ± 1.0 %) | -1,033 ± 119 us (-9.0 %) | 87 -> 95 (+10 %) | 526 ± 87 | 1.5 |
| Storm | -1,270 ± 98 us (-9.3 ± 0.7 %) | -1,302 ± 116 us (-9.1 %) | 70 -> 77 (+10 %) | 521 ± 98 | 0.1 |

Every scene: both runs the same sign, more than 8 SE. Worker threads' CPU also fell (-2.8 .. -14 ms of CPU a frame summed over all
other threads, 10 ms kernel ticks: direction only). Runs: `merge-all/harness/runs/flip-merge-*` (the 08:48 lou1 is the crashed one).

## 3. Whole runs, desktop (RTX 4090, uncapped, 5120x2160)

base = master 89dd1cc3 unedited, off = merged tree all off, on = all on. Means of 2 runs (order A B C C B A). spin-off-2 set aside
(whole machine at 57 % CPU against ~30 % in every other run, GPU 74 %: outside load), re-run as spin-off-3.

| Scene | Build | fps | p99 ms | p99.9 ms | 1 %-low | jitter ms | game thread load | GPU | CPU (machine) | power |
|---|---|---|---|---|---|---|---|---|---|---|
| spin | base | 420 | 6.9 | 13.2 | 145 | 0.65 | 89 % | 94 % | 31 % | 316 W |
| spin | off | 420 | 6.7 | 13.8 | 150 | 0.6 | 88 % | 94 % | 30 % | 316 W |
| spin | on | 432 (+2.7 %) | 6.15 | 13.4 | 164 (+13 %) | 0.55 | 76 % | 96 % | 29 % | 316 W |
| town | base | 544 | 7.55 | 13.05 | 132 | 0.4 | 80 % | 93 % | 26 % | 334 W |
| town | off | 523 | 7.85 | 13.8 | 127 | 0.45 | 82 % | 92 % | 32 % | 333 W |
| town | on | 558 (+2.6 %) | 6.4 | 12.9 | 156 (+18 %) | 0.4 | 68.5 % | 96 % | 24.5 % | 339 W |

Reading: the desktop is GPU-bound here (92-96 %), so mean fps moves ~3 %; the game thread gets 12 points of headroom and the
tails improve (p99 -11 / -15 %, 1 %-low +13 / +18 %). p99.9 within noise. Town "off" 4 % below base in both runs (2 runs each,
not resolved; the loops pass's 12-run series found no cost of the off build).

## 4. Each pass on its own (earlier measurements, not on this tree)

| Pass | Measured alone |
|---|---|
| Loops | in-run game thread, desktop -9 .. -15 % (rounds 1-4), flip -3 .. -7 %; fight round 11 -8.3 / -4.6 %; whole runs town -9.3 %, storm -21 % game thread; crafting window -38 %, inventory weight (300 items) -62 / -65 %, player model reset -20 / -25 % |
| Containers | flip whole set: lou -4.0 %, town -2.65 %, spin -2.5 %, storm -1.9 % game thread; dsObjectList alone 61 % of it in lou; memory +14 MB |
| Conditions, shown (us a frame) | B302 spin -44.7 ± 13.5, horde -9.9 game / -12.8 render; B231 lou -29.1 ± 9.5*; B223 horde -16.8 ± 4.0; B3 horde render -15.4 ± 4.2*; B279 spin -10.2; B146 horde -6.9; B395 horde -4.4; B443 -3.2*; B490 -2.9*; B545 -2.6; B270 -2.4; B422 -2.4; dearer: B419 horde render +3.6 ± 0.9 |

\* switch-only: never run in check mode, not in the combined measurement.

## 5. Decisions for the maintainer

1. Which passes, and which items, go to master (all / some / none), and default on or off.
2. The 45 never-checked condition ideas: 2 3 4 6 7 12 29 31 37 39 41 47 49 51 57 58 64 96 101 118 123 163 196 231 235 249 272 301 308
   358 360 363 401 430 443 445 450 468 474 490 536 555 557 558 573. Options: leave out; or give them check forms first.
3. Loops round 12's `bytecode-audit.py` change (allow entry for AdvancedAnimator$1's constructor), §6.3 of the loops findings.
4. Lamp loop: loops L9 (merged) vs containers dsLampWalk vs the checkLightsSet change (horde -69 .. -137 us).
5. Worker fixes (`~/pzopt-wt/worker-fixes`, 10 thread faults in released code): not in merge-all; commit / release.
6. Side finding: `ZombieLate.fps()` answers the zombie latch on any frame worker, so tileRecordParallel (default on) workers read it
   in `IsoObject.updateAlpha`.
7. A flaky unit test of the containers pass: `DropInsTest` "RingClq order" fails 2 of 20 repeats on the merged build and 3 of 20
   in the containers tree alone (one producer's elements reach a consumer out of order). RingClq is only used by the dev-only
   rewrite (`-Dpzopt.dsRewrite`, ConcurrentLinkedQueue -> RingClq), which no measured run and no default turns on; a FIFO fault
   there has to be fixed (or the rewrite dropped) before it could ship.
