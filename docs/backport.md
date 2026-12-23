# Backport to Build 42.21 (revision 4a0e9546ec, from 42.23.0 at 369526c0, 2026-12-23)

Every override is the 42.21 class with the edits of the 42.23 tree put back on it (three-way merge, then the port commits 42.22 .. 42.23 taken out again); the game's own changes after 42.21 are gone.
What the old build made us write differently:

- **Loose classes.** The 42.21 jar is not signed: no Java agent, no `pzopt/agent`, no `pzopt/overrides`; the classes lie in the game folder as before 42.22.1. `BranchFormsTest` and `BranchSettingTest`
  (both need the agent) are not in this branch, and the agent's method forms (`pzoptBr<idea>_*`, `pzoptStock_*`, 328 methods in 67 overrides) are taken out: nothing could call them.
- **A square's objects are a `PZArrayList`** (`IsoGridSquare.getObjects`, the player's hit list, the click objects): a `List` whose iterator throws. Every loop over one goes by index; `RagdollTouch` was the one that did not.
- **`VisibilityPolygon2`**: a wall's shadow is one quad reaching 70 squares behind it, not 42.23's fan. `pzoptInViewCone` has no `d < 1` rule, and `visConeCull` is off for good: with shadows that end, a nearer wall's shadow
  does not cover what a farther one still darkens.
- **Names and types**: `Prototype.filename` for `Prototype.origin` (`LuaOrigin` finds the mod by the file's folder, so `luaJitExclude=mod:<id>` still works), `Core.gameMode` / `Core.gameSaveWorld` (strings, fields),
  `getNorth()` / `IsOpen()`, `teleportTo` with an int z, game modes as strings, `getFileWriter` for `keysB42.ini`, tile definitions under `media/`.
- **`GameWindow.loadTilePacks`** (`earlyTilePacks`): the option for single-size tiles still exists, so the early pass loads the 1x packs when it is set, as `enter()` does.
- `Item.pzoptDoParam` (`itemParamSwitch`) is without the four parameters 42.23 added. `textureBufferMb` is 50, this build's own value.
- `LoopAb` item L59 is gone (it reads the kinds of a square's objects from an `ArrayList`): `loops=exact` is 239 items here.

Settings that are off and not in the menu here: `branches` (needs the agent), `visConeCull` (above), `dsSquareObjects` (its gain is `ArrayList`'s, there is none).
Decompiler fixes, marked `// decompiler fix` without our name so that the audit goes on comparing those methods: `IsoCell` (RenderFloorShading's chained assignment, `|=` in updateZombiesForRender, `SnowGridTiles`), `IsoDoor.toggleDoubleDoor`.
- **`Core.tileScale` can be 1 here** (`texture2x=false` in options.ini): `FBORenderShadows`' shadow quads are scaled by it, and `FBORenderCell.pzoptOnScreen` (`loops=B304`), which has the 2x sprite sizes as numbers, applies at scale 2 only.
- **`IsoChunk.pzoptLoadPreB`** (`handoffPreSplit`): `loadedPhysics` is cleared before the part's `update()`. The chunk map updates the chunk between the two parts, which used up the one pass that gives the vehicles their
  chunk, so the zone's cars created in the second part had none: `BaseVehicle.update` threw and the player was put out of the world (this build), or takes such a car out of the world (42.23, read from its code). Not of this port.
- `harness/run.sh --game-home <dir>` (first argument): another game build with its own user folder, `<dir>/projectzomboid`, `<dir>/Zomboid`, started by `<dir>/game.sh`.
- `pzopt.EdgeFast` keeps `windowN` / `windowW` in its wall test: 42.23 changed `isWall` to `isWindowFrame` (`WindowN` / `WindowW`). `EdgeFastTest` fails when a merge brings the other form.
