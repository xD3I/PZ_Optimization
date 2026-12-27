# Which data the game waits for: cache-miss map of the Louisville horde (2026-12-26)

Question: is memory the bottleneck on a 9800X3D (8 cores, one 96 MB L3), and if so for which data? It decides whether a packed "calm zombie" layout is worth building.

**Correction, same evening.** The two runs below passed `-Ddebug=true` for god mode, which switches charDrawPrep's models, bodyModelCache, luaJit and the renderlast loop off. The clean run
`cachemap-lou-nodebug` (`--flag harmless=true` instead; 208 fps in that run) is the one to use: game thread 1.59 instructions a cycle, 62 % of its cycles waiting for a load, 34-57 % beyond L2; frame
workers 1.30, 62 %, 33-54 %; render thread 2.05, 50 %, 17-34 %. Kinds on the game thread: zombies 38 %, squares 31 %, bones 7 %, draw list 5 %; workers: zombies 42 %, bones 28 %, squares 15 %.
The conclusions stand; renderlast, pzoptEcsFind, getBodyModel and drawModel were too high in the tables below.

**Rig** `harness/cachemap/`: `cachemap.cpp`, a JVMTI agent (no root) that takes AMD IBS samples of loads (where served from, latency), per-thread counters and the JIT's
pc -> method / bytecode tables; `analyze.py` turns them into thread, kind-of-data, field and method tables; `run.sh <label>` queues the run.
Checked on a toy whose misses are known: it named the right fields and separated L2 (11 cycles), L3 (53) and DRAM (355).

**Runs** (build 5d859b59, JDK 28-ea, Louisville preset, settle 5, 25 s route, ~2,570 zombies, Enhancements off, both verdict=valid, 0 lost samples):
`cachemap-lou1` (ZGC by accident: first launch after an install), `cachemap-lou-g1` (players' tuned G1; the numbers below). Frame rates (127 / 139 fps) are not a benchmark:
sampling, recording, debug mode, settle 5. `-Ddebug=true` is on for god mode.

| Thread | instr. / cycle | cycles waiting for any load (counted) | of them beyond L2 (estimated) |
|---|---|---|---|
| Game thread | 1.28 | 66 % | 41-61 % of all cycles |
| Frame workers | 1.11 | 66 % | 37-56 % |
| Render thread | 1.94 | 51 % | 19-34 % |

Share of the beyond-L2 waiting by kind of data (in brackets: share of that thread's cycles)

| | zombies / characters | animation / bones | squares / chunks / objects | draw list |
|---|---|---|---|---|
| Game thread | 37 % (15-22) | 3 % | 25 % (10-16) | 9 % (4-5) |
| Frame workers | 40 % (15-23) | 25 % (9-14) | 19 % (7-11) | 4 % (1-2) |

- The L3 already catches ~84 % of what misses L2 (10.7 L2 misses, 1.7 DRAM fills per 1,000 instructions on the game thread). DRAM is still 55 % of the latency.
- No hot field: the biggest is under 3 %. Half of the game thread's miss time is spread over 33 compiled methods, the workers' over 14.
- Concentrated enough for one change each: bone transforms and tracks (23 % of the workers' beyond-L2 time, 16 methods, mostly DRAM), animation variable conditions
  (7 %, ~90 % DRAM: a class-word read per callback slot), the per-zombie loops that read position / state / flags (20 % on the game thread, 16 % on the workers, mostly L3).
- Both halves of the route and the ZGC run agree within a few points.

**Ceiling.** If every zombie miss on the game thread vanished, that thread would be 1.2-1.3x faster. That does not reach 25,000 zombies at 120 fps (about 5x less work per zombie):
that goal needs work left out for calm zombies, with the layout as a helper.

**Limits.** "Waiting for a load" is counted. Its split over cache levels and data is by summed latency, and overlapping loads count twice; low end = L1 hits charged 4 cycles each,
high end = not at all. About 30 % of the miss time is known to the method but not the field. A compiler can move a load next to a neighbour's bytecode. Enhancements were off,
so this says nothing about the draw list with all of them on.

## Bench character with 10x health (2026-12-26, 23:00)

The attack switch (`harmless=true`, used for `cachemap-lou-nodebug`) is withdrawn: it changed the zombies' behaviour. `harness/tough-save.py` makes a copy of the bench save (`Sandbox/pzopt-bench-tough`) whose
character has 1000 total health and `ZombieLore.ZombiesDragDown=false` (three attackers at once kill outright, whatever the health); `pzopt.ToughHealth` keeps a part saved above 100 above 100. Damage applied
straight to a part (car hits, falls) still goes through the game's own cap.

| Run | Save | Player | Health at the end |
|---|---|---|---|
| normal-lot | normal | standing in the parking-lot crowd (12474,1410) | dead within 3 s of the route's start |
| tough-lot | 10x | the same | 29 of 1000 after 51 s, alive |
| cachemap-lou-tough | 10x | Louisville route, 6 tiles/s | 1000 of 1000: nobody reaches the player |
| tough-stand, normal-stand | both | standing at the route's start, inside a closed building | untouched: void as a test |

One run each. The cache map of `cachemap-lou-tough` (228.6 fps, p99 13.3 ms, 2,645 zombies) is the same picture as the one without attacks: game thread IPC 1.62 / 61.5 % load stall / 34-55 % beyond L2
(1.59 / 61.9 / 34-57), frame workers 1.38 / 61.8 / 31-53 (1.30 / 62.5 / 33-54).

## The build pass, final comparison (2026-12-27)

Merged tree (base 4b445c15) with `calmZombies conditionDirect frameWorkersFewCores tileRecordVisuals` on, against a clean build of the same base. Desktop, uncapped, vrr off, G1 flags, 10x-health save, recorded, three runs a side
(`xf-*`, queue, sides interleaved). "Own" = the maintainer's options file (all Enhancements, `simRateHz=60`), "default" = an empty one. Values are the three runs.

| Scene | | fps | p99 ms | p99.9 ms | 1 %-low fps | frames > 16.7 ms a run |
|---|---|---|---|---|---|---|
| Louisville, own | base | 165 / 160 / 155 | 21.8 / 21.5 / 22.0 | 29.4 / 32.8 / 30.7 | 46 / 47 / 46 | 123 / 120 / 129 |
| | new | 177 / 185 / 185 | 19.3 / 20.7 / 19.3 | 26.4 / 35.7 / 26.0 | 52 / 48 / 52 | 92 / 105 / 93 |
| Louisville, default | base | 235 / 239 / 226 | 13.1 / 12.9 / 14.7 | 25.7 / 31.8 / 31.4 | 77 / 78 / 68 | 19 / 23 / 39 |
| | new | 350 / 341 / 342 | 10.7 / 10.3 / 11.0 | 21.5 / 20.4 / 22.8 | 94 / 97 / 91 | 24 / 21 / 28 |
| 120 km/h drive, own | base | 226 / 220 / 225 | 16.2 / 16.2 / 15.8 | 23.6 / 23.4 / 22.1 | 62 / 62 / 63 | 66 / 65 / 61 |
| | new | 233 / 238 / 234 | 15.9 / 14.5 / 14.6 | 25.2 / 23.3 / 24.0 | 63 / 69 / 69 | 62 / 42 / 43 |

- The very longest frames are not better: over 25 ms own 15 / 14 / 24 -> 10 / 22 / 10, drive 4 / 2 / 4 -> 10 / 4 / 5. Single frames over 60 ms: base 1 (63 ms), new 2 (74 ms, all GPU; 90 ms at the end of the route, GPU 11 ms, cause not found).
- Load: Louisville default GPU 58 -> 83 %, 159 -> 196 W, process CPU the same; drive process CPU 4.1 -> 4.7 cores, GPU 92 -> 96 %.
- Scene check: characters drawn a frame, default, 67 / 64 / 65 -> 59 / 61 / 66 (not counted with own settings). Pictures: no artefact seen in stills on either side.
- The keys were only on together here; which one gives how much comes from the separate passes in docs/override-edits.md. `frameWorkersFewCores` does nothing on 16 threads.

### The laptops, the Mac and the east route (2026-12-27)

All four settings off against on in the merged tree, default settings unless said, 10x-health save, uncapped, no debug mode. Mean fps, runs a side in brackets.

| Machine, scene | Off | On |
|---|---|---|
| Dell, Louisville (3) | 18.3 | 25.7 (`frameWorkersFewCores` alone 21.9) |
| Dell, Louisville east (3) | 12.3 | 15.8 |
| Dell, 120 km/h drive (3) | 33.0 | 33.0 (`frameWorkersFewCores` alone) |
| Mac M1 Pro, Louisville (3) | 64.1 | 95.3 |
| Mac M1 Pro, Louisville east (3) | 51.2 | 60.7 |
| Flip, 15 W, Louisville (3) | 65.4 | 95.5 |
| Flip, 15 W, Louisville, own settings (3) | 49.4 | 60.4 |
| Flip, 15 W, Louisville east (3) | 48.8 | 53.7 |
| Flip, 15 W, Louisville east, own settings (2) | 43.1 | 47.5 (50.7 and 44.2) |

"Louisville east" is the 3D sound promo's scene (start 12450,1280, `route=E:150`, gunshots, zoom cycle); about 5,800 zombies are loaded there on the Dell. On the flip and the Mac its slow frames do not improve.
Desktop, east, default settings: the fps falls with the load of other programs on both sides; at a similar load 193 against 252 (quiet), 150 / 231, 144 / 205, 106 / 167-179 (5 cores busy elsewhere).
Own settings, 5 runs a side, fitted for equal outside load: 228 against 259 fps with nothing else running, +31 +- 7 (each busy core elsewhere costs about 19 fps on both sides).

Dell as a GraalVM native image with `lightEngine=java`: Louisville 26.9 off, 39.7 on; 120 km/h drive 71.1 off, 69.7 on; Java with `lightEngine=java`, settings on: 26.4. The image was built on the Dell with an older profile.

One flip run hung: `luaCollideDedupe` (on in the maintainer's own options, off by default), not one of these settings; see `pzopt.LuaCollide` and `LuaCollideTest`.

### The defaults that ship: `conditionDirect`, `frameWorkersFewCores`, `tileRecordVisuals` on, `calmZombies` off (2026-12-27)

Same build, the three keys off against on (`xr-*`), Louisville, 10x-health save, mean fps a run.

| Machine | Off | On |
|---|---|---|
| Dell, default settings | 18.9 / 17.3 / 17.3 | 18.5 / 19.4 / 19.4, then 18.5 / 19.8 / 19.1 / 18.7 |
| Dell, only `conditionDirect` off | 18.7 / 18.8 / 18.9 / 19.5 | (as above) |
| Flip, 15 W, own settings | 53.1 / 48.3 / 48.0 | 49.5 / 51.6 / 51.3 |
| Desktop, own settings | 148.9 / 73.4 / 119.7 | 124.9 / 128.3 / 150.2 (outside load 2.2-6.5 cores, not comparable) |

- Without `calmZombies` most of the gain in the tables above is gone: Dell +7 %, flip within the spread. `calmZombies` is where the big hordes gain.
- `conditionDirect` changes nothing measurable on the Dell. `frameWorkersFewCores` gave +20 % in the morning's series and about +7 % here; the reason for the difference was not found (clock, load and temperature limits looked alike).
- `tileRecordVisuals` does nothing with default settings (mirrors, pixelLight and foliage sway are off there).
