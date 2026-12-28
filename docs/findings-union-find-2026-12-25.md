# Union-find (disjoint sets) in the game (2026-12-25)

Asked for by the maintainer: find where a union-find fits, build it, profile it. Branch `union-find`.

## Result

- Built: `pzopt.PathReach` (`pathReach`), floors nothing leads up to answered "no path" without a search. It is correct and not worth its cost: **off by default**.
- A version that knows the walls would not change that: walls explain 13 of 335 failed searches (4 % of the search time) in the recorded Louisville run.
- Found on the way, not a union-find matter: **the path finder answers at most 40 requests a second** (2 a loop, 20 loops a second, stock) while its thread is about 10 % busy.
  In Louisville a request waits 2.3 s on average and 5.7 s at p99.

## What was built

The game's path finder is a closed library (`libPZPathFind64`) on one thread. It learns that a goal is out of reach only by visiting every region it can reach.
`PathReach` keeps the connected parts of every floor above and below ground in a union-find, joined by stairs and slopes; the ground is one element, walls are ignored. It holds more
connections than the library has, so "in different sets" is proof even after something was removed; a "maybe" given while something was removed is asked again after a rebuild.

| Offline, made-up town | 11 chunks a side | 19 | 27 |
|---|---|---|---|
| library, a goal out of reach | 3.1 ms | 13.7 ms | 32.2 ms |
| sets | 1.0 us | 2.2 us | 2.3 us |
| sets, rebuild needed first | 18 us | 108 us | 196 us |

Correct: `tests/pzopt/PathReachTest` (random worlds that change, against a flood fill and the real library): 43,200 questions, 18,681 ruled out, 0 wrong. The library part runs on the desktop only
(skipped where the library does not load: the flip).

## In the game (`devPathReach=check`, 1 run each)

| Run | searches | failed | ruled out | wrong | library time saved | cost of the sets |
|---|---|---|---|---|---|---|
| Louisville, 1 shot a second (`reach-census-lou`) | 1,612 | 288 | 1 | 0 | 0.8 ms | 15.8 ms |
| horde fight (`reach-census-horde`) | 751 | 241 | 2 | 0 | 0.6 ms | 9.8 ms |

Jev marked the Louisville run's verdict invalid and the horde run's partial as frame-time measurements; the counts above do not depend on frame times.

## Why searches fail (`devPathReach=record`, replayed offline)

`~/Zomboid/pzopt-pathtrace.bin` holds everything the library is given. The replay gives the game's result for every one of the 1,480 Louisville searches. 335 failed:

| Reason | searches | library time in the replay |
|---|---|---|
| a zombie without a target does not take the only way (works with `hasTarget`) | 175 | 345 ms |
| the goal is a solid square | 96 | 22 ms |
| the start square is bad (works one square aside) | 37 | 13 ms |
| walls cut the goal off, whoever walks | 13 | 230 ms |
| a zombie that cannot thump (works with `canThump`) | 9 | 139 ms |
| the goal is not loaded | 5 | 14 ms |

The horde fight (911 searches, 222 failed, 146 ms of 948 ms by the recording) fails for cheap reasons: 131 solid goals in a cut-off spot of under 10 squares (6 ms together), 61 other solid goals (6 ms),
17 zombies that cannot thump (88 ms), 13 goals not loaded or without floor (1 ms). Walls cut off nothing that costs time there.

## The queue

`tools/pathreplay/pathqueue.py` replays the recorded arrivals and search times through the thread's loop; the first line has to agree with the recording, and does.

| Louisville, 1,480 requests in 41 s | wait mean | p50 | p99 | thread busy |
|---|---|---|---|---|
| recorded in the game | 2,272 ms | 1,859 | 5,734 | |
| simulated: 2 a loop, as the game | 2,324 ms | 1,908 | 5,781 | 10 % |
| slow failures (> 20 ms) answered for nothing | 2,312 ms | 1,907 | 5,683 | 10 % |
| every failure answered for nothing | 1,106 ms | 766 | 3,699 | 9 % |
| no count limit, up to 10 ms of search a loop | 237 ms | 104 | 926 | 11 % |
| no count limit, up to 25 ms of search a loop | 51 ms | 44 | 240 | 11 % |

The horde fight has no such queue: recorded mean 69 ms, p50 8, p99 960 (simulated 80 / 21 / 1,043); 25 ms of search a loop would give 20 / 15 / 101.

Limits of the simulation: first in first out (the game puts players and zombies with a target first), and the same requests arrive (a zombie answered sooner asks for its next path sooner).

## Built: `pathAnswerMs` (2026-12-26, off by default)

The maintainer said yes to trying it. `PathfindNativeThread.updateThread` goes on after the stock two requests until N ms of the loop are used (0 = stock, 25 = the menu's on value; the loop still starts
every 50 ms). Zombies react sooner than in the stock game, so it is off by default and "All optimizations" leaves it out. Next launch.

Louisville, 1 shot a second, uncapped, run in the order off, on, on, off (`path-ab-*`, `devPathReach=time`):

| Run | answers | wait mean | p50 | p99 | path thread | fps | frame p99 | p99.9 | > 33 ms | game thread | CPU | GPU |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| off 1 | 1,540 | 2,541 ms | 2,287 | 7,692 | 16 % of a core | 74.3 | 34.8 ms | 50.2 | 29 | 96 % | 61 % | 48 % |
| off 2 | 1,617 | 3,819 ms | 2,966 | 10,879 | 15 % | 86.1 | 36.0 ms | 45.8 | 39 | 95 % | 52 % | 51 % |
| 25 ms, 1 | 2,539 | 115 ms | 55 | 809 | 24 % | 97.2 | 30.7 ms | 36.5 | 8 | 95 % | 49 % | 61 % |
| 25 ms, 2 | 2,669 | 116 ms | 55 | 741 | 26 % | 97.9 | 34.1 ms | 43.8 | 30 | 95 % | 50 % | 56 % |

- The wait falls 22 to 33 times. The simulation said 51 ms; answered sooner, zombies also ask again sooner (about 1.65 times the answers).
- Frame times are not worse. Both runs with it are faster, but the two without it are 12 fps apart (and `reach-census-lou`, also stock here, had 64), so that is no proof of a gain.
- Frames of the settle window and the route looked at: no artefacts; strongMarks 0 in all four.
- Not measured: how much harder a horde gets to play against, split screen, a server, a slow CPU.

## Other places looked at

Two passes over the game and our code. None is worth a union-find.

| Place | Why not |
|---|---|
| player building regions (`DataChunk.interConnect`, the textbook case) | worker thread, median 10 ms of CPU a run; no profile of a large base or a server |
| rebuild of player buildings after a wall change (`WorldRegionToMetaGrid`) | the rebuild costs, not the grouping; measure with a large base first |
| orphan roofs hidden together (`FBORenderCutaways.checkOrphanStructures`) | would change the picture; the check is 0.03 % of the game thread |
| roofed regions for the rain mask (`WeatherFxMask`) | 0.02 % of the game thread; keeping the last result is simpler |
| sound and room floods (`ParameterInside`, `FMODAmbientWalls`) | at most 256 squares, rebuilt each time; a memo per player square fits better |
| joined animal zones | solved by `loops=B1258` |
| water bodies, hair pieces, glass blobs, ragdoll piles | small, once per load, or off |

Side finding: `IsoCell.GetBuildingsInFrontOfCharacterSquare` climbs through the empty levels up to `maxHeight` each call: 0.35 % of all game-thread samples, 9.8 % in one split-screen run (`dsplit3-20261224-131716`).

## Rigs

- `devPathReach=time|check|record`: line `path_reach=` in `pzopt-bench.out`.
- Replay: compile `tools/pathreplay/PathReplay.java` with `tests/pzopt/PathReachTest.java` against `build/classes`, run `pzopt.PathReplay <trace>` with `-Dpzopt.shaders=<game>/media/shaders`; the queue: `python3 -I tools/pathreplay/pathqueue.py <trace>`.
