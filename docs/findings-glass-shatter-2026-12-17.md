# Breaking windows throw their glass (`glassShatter`, 2026-12-17)

Off by default, Enhancements > Reflections and glass > Breaking windows, applies at once. Branch `glass-shatter`.

## What the game does

`IsoWindow.smashWindow` plays a sound, swaps the tile for the smashed one and sets `destroyed`; `addBrokenGlass` puts an
`IsoBrokenGlass` tile on one side of the window. No glass moves. The physics library has no call for small free bodies
(`addPhysicsObject(x, y)` has neither shape nor size), so the motion is ours.

Found while reading the callers (42.23):

| Caller | What it does | Here |
|---|---|---|
| `WeaponHit`, the elbow (`SmashWindowState`) | `smashWindow`, then `addBrokenGlass(owner)` | MELEE (BULLET with a gun in hand) |
| Gunfire (`CombatManager.processIsoWindow`) | `addBrokenGlass(owner)` first, then `smashWindow` | BULLET; the two calls are joined at the frame's start |
| Gunfire at someone behind a window (`smashWindowBetween`) | `smashWindow` alone: no tile, no name | BULLET when a player aims on that line; the shards fade out, no tile |
| Zombies (`Thump`) | `damage` -> `smashWindow`, `addBrokenGlass(zombie)` | ZOMBIE |
| Explosions (`IsoTrap`, `IsoFireManager`) | **break no window** in 42.23 | EXPLOSION exists, only the rig and mods reach it (`GlassShatter.blow`) |
| Cars against a building | `IsoObject.Hit` lowers a damage number, **no window breaks** | VEHICLE, the same |
| Ransacked houses (`RBTrashed`, `RBLooted`, ...) | `smashWindow(true, false)` at chunk load | nothing |
| Loading a smashed window | sets `destroyed` in `load` | nothing (no call passes) |
| Multiplayer | `SmashWindowPacket` -> `smashWindow(true)`, or `syncIsoObjectReceive` | UNKNOWN (gentle); the server's tile is picked up when it comes within the first second |

## How it works

`pzopt.GlassShards` (no game classes, unit tested) and `pzopt.GlassShatter` (the game's side, OpenGL).

- **Pieces.** The cells of a Voronoi diagram whose seeds lie on rings round the hit, the rings growing outward: small pieces
  at the hit, long ones at the frame. 24 patterns (impact left / middle / right, low / high, two pane sizes, two of each) are
  made on a thread once; 44 pieces for a common window, 68 for a large one. The glass's rectangle on the wall comes from
  the tiles themselves: `harness/glassshatter/panes.py` takes closed tile minus the tile with the glass taken out, 239
  windows (`PaneArt.java`); a mod's window gets the size of the common one.
- **Flight.** Worked out once, when the window breaks: at most seven closed-form pieces a shard (flight, one or two
  bounces, a wall, a slide, lying flat), against the map as it is then: floors (an upper window's glass falls to the
  ground), the tops of counters and tables, walls, closed doors. Shards push nothing.
- **Pushes.** Bullet: a narrow spray up to 9 m/s along the shot, the rest of the pane cracks and drops. Crowbar: broad,
  1.4 to 3.8 m/s for what it struck, the rest drops under the sill. Zombie: most of it lands under the sill. Blast: 3 to 9 m/s.
- **Drawing.** One `glMultiDrawArrays` for all shards of all windows, GLSL 3.30: the vertex shader finds the piece of
  flight its time falls in from a buffer texture. A frame only writes each window's age and, every 8th frame, the light of
  the 25 squares round it. Depth tested against walls, furniture and characters, not written. Nothing is queued while no
  glass is alive.
- **The end.** The game's new tile is held back while the shards fly, fades in over 0.7 s once 85 % of them lie still, and
  the shards on its square fade as it comes; the others lie a few seconds longer. Only the tile's draw alpha is written.
  Own random numbers; the game's `Rand` is not called.

## Checks

- `GlassShardsTest`: 60 patterns (areas add up to the pane, 400 points each in exactly one piece, pieces grow away from the
  hit), 48,000 flights stepped at 240 Hz (no jump, not under a floor, not through a wall, not back through the window, at
  rest lying flat on a floor or a counter), and how much lands under the window. It found one real fault: a shard whose last
  hop was shorter than 60 ms ended up to 20 degrees off flat, about one in 25,000.
- `GlassShatterLinkTest`: the program links and validates on NVIDIA and on Mesa (llvmpipe); nothing above OpenGL 4.1.
- `glass_rig=show` / `cost` (harness/CLAUDE.md).

## Measured (desktop, RTX 4090, 5120x2160, uncapped, clean options)

Run `glass-cost1-20261217-205927`, `glass_rig=cost`, zoom 1: the feature switched on and off inside one run, two phases of 2.7 s each
(about 2,740 frames a row); the windows break at the start of a phase.

| Windows at once | Frame, off | Frame, on | Game thread, a frame | GPU, the glass draw | Shards | Making them (once) |
|---|---|---|---|---|---|---|
| 0 | 1.966 ms | 1.972 ms | 0 us | not drawn | 0 | 0 |
| 1 | 1.966 ms | 1.982 ms | 4 us | 6.8 us (p99 12) | 44 | 0.2 to 1.2 ms |
| 20 | 1.965 ms | 1.985 ms | 11 us | 8.8 us (p99 12) | 976 | 3.3 to 4.1 ms |

- The frame was limited by the GPU (1.94 of 1.97 ms). With 0 windows on and off differ by 0.006 ms, which is the noise here.
- 20 windows in the same frame cost 3.3 to 4.1 ms of game thread in that one frame. That is a late frame at 240 fps. Not spread.
- The first draw of a session took 1.9 ms on the render thread (the program is linked then).
- p99 over a phase: 2.66 to 2.95 ms in all rows, no order by feature.

## Glass doors (second change, the same day)

**Where the game destroys a door.** `IsoDoor.destroy`, `IsoThumpable.destroy`, `IsoThumpable.WeaponHit` and the sledgehammer's Lua
action (`ISDestroyStuffAction`) all end in `IsoGridSquare.transmitRemoveItemFromSquare`. One line there calls
`GlassShatter.removed(object)`; `IsoDoor` and `IsoThumpable` stay without an override. The same call takes whole objects away, so
glass flies only when the door's own `isDestroyed` is set or a sledgehammer action is at work. A door dismantled, picked up or burnt
(`RemoveTileObject`) throws nothing, nor do the ransacked houses the game makes while loading (`zombie.randomizedWorld`).

**Cause.** Read once per destroyed glass door from the calls on the stack: `Thump` a zombie, `WeaponHit` the player's weapon (ranged: a
bullet, else a blow), `damageCheck` / `failForceOpen` / `forceStruggleDamage` a forced door, `HitByVehicle` a car.

**Where the glass is.** `pzopt.DoorPanes` (generated by `harness/glassshatter/doorpanes.py` from the door tiles' own half-transparent
pixels; `--sheet` draws the rectangles over the tiles): 92 door tiles, each with the edge of its square the leaf stands on and one
rectangle per pane. `DoorGlass` (god rays) knows only shut doors and one rectangle each; `GlassShardsTest` checks that every one of its
doors is here with the same outline. An open leaf stands on another edge: shut W opens to N (or S for a right-hand leaf), shut N to W (or E).
Each pane is a burst of its own. An open leaf against a wall drops its glass into its own square.

**Same motion, other cuts.** Windows use patterns 0-23 as before. A door's pane of window size uses the same patterns; two new groups
exist for doors: 18 pieces for a peephole-sized light, 78 for a pane as high as the leaf. No broken-glass tile comes, so the shards lie for a
while and fade.

| Throws glass | Throws none |
|---|---|
| sliding glass doors, shut (`fixtures_doors_01_108/109/116/117`) | a sliding door slid open: its tile shows no glass |
| front and back doors with a pane in the upper half (`01_16-23`, `44-47`, `02_4-7`) | wooden, metal and panel doors, fences, gates |
| doors with one long pane (`01_36-43`), doors with a small light (`01_60-63`, `02_56-63`) | jail doors (`location_community_police_01_4-7`: bars) |
| shop and restaurant doors with two panes (`01_32-35`, `48-51`, `02_40-47`, Spiffo's, Pizza Whirled, Fossoil, Gas 2 Go, Pile o' Crepe, Seahorse) | open garage doors: no glass tile |
| garage doors with lights, shut (`walls_garage_02_32-37`, `48-53`) | doors of mods (not in the table) |

Each leaf of a shop's double doors is a door of its own in the game and breaks alone. No glass door carries the game's `DoubleDoor`
property (only fence gates do).

**What the game does not allow.** Zombies cannot thump an open door and weapons do not hit one: an open door only breaks under a
sledgehammer. No door tile has `HitByCar`, so cars break no doors. On a multiplayer client the server destroys the door and the client only
gets a removal, which looks the same as a dismantled door: doors throw nothing there.

**Measured (desktop, RTX 4090, 5120x2160, uncapped).** `glass-doors-cost-20261218-000751` (`glass_rig=cost glass_cost=doors`,
phases on and off in turn, 3 cycles): one sliding door (78 shards) made in 0.27-0.84 ms (the first of the run includes the cold path),
the five panes of that home on screen (288 shards) 0.9-1.2 ms; while the glass lies there the game thread 1.7-6.8 us a frame, the GPU
section 7-8 us median (p99 13 us); mean frame time on / off within noise (2.281 vs 2.269 ms with one door). Finding the cause when a glass
door is destroyed (the stack walk): 95-230 us, once per door; any other removed object costs two type tests. Recordings:
`glass-doors-new3-20261218-001912` (on) and `glass-doors-game-20261217-234722` (off), video `~/Videos/pz-glass/glass-doors-game-vs-new.mp4`.
A run's ransacked houses are the game's random choice on the chunk's first load (the bench save is copied fresh), so a listed door can be
missing in one run and there in the next: `glass-doors-new-20261217-233904` found that house ransacked (the rig then takes the nearest
whole door of the same kind, `glass_doors` kind field). In `new3` the first sliding door was gone and the one 4 squares on was used.

## The approved look

The maintainer watched `harness/runs/glass-new1-20261217-201944` on the desktop and asked for the look to stay exactly so. Nothing in
`GlassShards.java` or `PaneArt.java` was changed after it; copies are in that run's `look-sources/`. The doors added to
`GlassShatter.java` only: a window's burst takes the same random numbers in the same order, patterns 0-23 are the same, and
`diff` against the copy shows the window lines rewritten to the same values (the pane and the tile name passed in, `prepared(12 * kind ...)`). Settings:
`--mode bench --flag glass_rig=show --flag route=S:1 --flag speed=0.0215 --route-seconds 47 --flag time_of_day=12 --flag zoom=0.5
--flag weather=clear --flag zombies=off --prop glassShatter=true --vmarg -Dpzopt.userOptionsFile=/dev/null`, `glassShatterMax` at its default
1600, every other setting at its default. The same scene without the feature: `glass-game1-20261217-203409`. The shards' random numbers differ
from run to run, so compare the character of the motion, not single shards.

In that run (44 shards a window): last shard at rest after 1.29 to 1.83 s, gone after 8.9 to 10.2 s; on the tile's square ended 8 (shot), 14
(crowbar), 41 (zombie), 11 (blast); all 44 of the upper window on the ground.

Video: `~/Videos/pz-glass/glass-shatter-game-vs-new.mp4` (`harness/glassshatter/sbs.py`).

## "Shards of glass under my character" (2026-12-18)

The maintainer's report on their save `Sandbox/2026-12-16_02-37-38`: its Continue picture (`pzopt-resume.jpg`, taken at the 09:02 quit)
shows white-blue glass bits on the asphalt one square south of the player, in a parking lot with no window or door near. That game
process had first played the bench save (glass broken there) and then loaded this save. Not reproduced: six runs on a copy of the save
with the 13 ragdoll / glass keys, SDR and HDR, zoom 1.25 (`glassbug-on`, `-z125`, `-hdr`, `-blood-noglass`, the rigs `glassbug-rig-on`,
`glassbug-save-cost`) show nothing at that spot, live or in their own exit pictures; the save holds no game broken-glass tile there (so not
`IsoBrokenGlass`), and fresh wet blood under the player (`blood_burst`, glassShatter off) draws no such specks.

The one way found for a burst to start under the player: a report keeps the window (or the door's square) until the next world frame, and
`spawn` checked only `sq.getCell() == null`, which is never true (`IsoGridSquare.getCell()` answers the current world's cell). The game
pools squares (`IsoGridSquare.isoGridSquareCache`) across chunk unloads and world loads, and a world change did not drop the reports, so a
window kept past its chunk would throw its glass from whatever square the pooled object had become, in the next world first the squares
round the player. Now every report records the cell and the square's coordinates; a window no longer on that square, a square that has
moved, or a report from another world is dropped (`gone before they flew` in the stats line, a console line each for the first eight),
and a world change clears the reports. Check `glassfix-save-rig` (the same save, the cost rig breaking the store front's 20 windows): all 21
bursts fly as before, 0 dropped, nothing under the player.

## Not done

- **Car windows** would join at `VehicleWindow` (it calls `getSquare().addBrokenGlass()` itself). The pane is a set of
  triangles of the car's model instead of a wall rectangle, so the pattern has to be cut from those (`CarGlass` knows the
  window zones), and the push gets the car's own speed added. Motion, drawing and the fade stay.
- Not run: macOS, AMD on Windows, multiplayer, split screen, a window broken by real play (the rig calls the game's functions),
  mods' windows, night. Doors: not run with player-built glass doors (IsoThumpable: the path is the same call, untested), animals,
  a car (no door can be hit by one), real play with a zombie horde at a door, garage doors with the shut-from-inside cutaway.
- A shot's tile and shards depend on who is found holding a gun; gunfire through a window names nobody, so the shooter is guessed.
- The three desktop rig runs log a Lua error of the vanilla inventory window right after the rig's teleport
  (`ItemContainer.isOccupiedVehicleSeat`, a car part without its car), with the feature off too. Probably the loot window still held a seat
  of a car the teleport unloaded; not traced further.
