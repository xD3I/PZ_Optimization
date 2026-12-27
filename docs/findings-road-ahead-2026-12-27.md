# Slow frames on the drive: neighbour re-bakes in batches (2026-12-27)

Branch `road-ahead` (ef99eefa, 34242029). Everything off by default.

**Result.** Uncapped 120 km/h east drive, 5120x2160, no `-Ddebug=true`, without the finish pass and the kept picture; on = `rebakeSettleMs=60 randWorkerAhead=true animalPreload=true`; three drives a side:

| | off | on |
|---|---|---|
| fps mean | 723 / 696 / 721 | 720 / 734 / 711 |
| p99, ms | 2.63 / 2.88 / 2.84 | 2.51 / 2.47 / 2.53 |
| p99.9, ms | 6.15 / 6.32 / 5.81 | 5.29 / 5.29 / 5.41 |
| frames over 4.17 ms | 68 / 85 / 92 | 53 / 49 / 48 |
| frames over 8.33 ms | 18 / 20 / 15 | 9 / 8 / 12 |

Town route: p99 6.69 / 6.65 / 6.02 off, 6.21 / 6.14 on (two drives): not past the spread. One drive with the settle key alone: p99 2.50, 19 frames over 8.33 ms.

**The aim, p99 of 2 ms, is out of reach by spreading work.** With bakes, hand-off, lighting and the wait for the render thread all taken as free (on paper, from a debug-on drive), 263 frames stay over 2 ms; p99 of 2 ms allows about 295.

**Causes.** Each chunk level is baked 4.3 times on the drive; about 19 % are first bakes, the rest neighbours' trees, seams and light. Each frame worker built its own random generator (~10 ms) inside a batch the game thread waits for, up to
eight times a session (`randPerWorker`). The first animal's animation sets: 21 ms.

**Built.** `rebakeSettleMs` (0 = off): a level that is dirty only through neighbours or settling light waits, then bakes in batches of about four, outside frames that already ran long; first bakes, changed objects and cutaways are never held.
`randWorkerAhead`: a background thread builds the generators. `animalPreload` (existed): 0.7 s of background parsing. Harness: the debug console is out of the UI in debug runs (2-6 ms per console line).

**Tried and dropped** (with debug on): lighting uploads off the hand-off frame, `glNoSync`, `bakeFrameBudget=2`, `renderChunkPrewarm=480`, draining the waiting levels 1-3 a frame.

**Arrival.** Distance to a ground chunk when first drawn 90.9-91.3 squares on both sides. One chunk row came late (up to 250 ms) in all three "on" drives and in none of the "off" ones; with debug on it was late on both sides: read as chance, not proven.
`holes.py`: enclosed black 0.88 % off, 0.86 % on. Seams, tree changes and small light changes can show up to about 130 ms later.

**Not fixed.** G1 Remark pause of 11-40 ms, once or twice a drive; about ten gaps of 7-9 ms where new content is first drawn; one 34 ms hot save.
**Not checked.** Crowns and seams frame by frame at the arrival edge, walking, night, storms, zoom changes, the 240 cap, other machines, memory cost of `animalPreload`; together with the finish pass and the kept picture.
