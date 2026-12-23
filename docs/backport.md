# Backport to Build 42.20.4 (2026-12-23, revision `b0bbce05d5`, from the 42.23.0 tree at 369526c0)

Made from the 42.21 backport of the same day (branch `build-42.21`, its `docs/backport.md` holds for this build too: loose classes without the Java agent, `PZArrayList` squares walked by
index, a wall's shadow as one quad, `Prototype.filename`, string game modes, `getFileWriter`, tile definitions under `media/`, `textureBufferMb` 50, no L59) with the 42.21 -> 42.20.4 step on every class that 42.21 changed.
Every override is the 42.20.4 class with our edits put back on it. What this build made us write differently from the 42.21 one:

- **Trees while driving.** 42.21 brought the tree fade while driving, the driving tree cutaway and the see-through XXL trees; this game has none of them. `driveTreeCutaway`, `pzopt.XxlTreeFade` and
  `FBORenderCell.pzoptXxlCutaway` are gone, `isTranslucentTree` is this game's, and `pzoptTickBakedTree` fades a baked tree to this game's floor (0.05 inside a building, 0.15 outside).
- **Cell saves.** `ZombiePopulationManager.requestSaveCell` writes at once here (42.21 queues and throttles it): `saveCellAsync` does something again. Its copy is this game's snapshot and `writeCellSnapshot`.
- **Separation and sight.** `IsoGridSquare.isBlockedTo` is the plain method, not 42.21's lambda form: `pzopt.EdgeFast` (`edgeTestFast`) is gone and `IsoMovingObject`, `pzopt.SeparateMask` ask the square.
- **Focus.** The game follows the window's focus by its own GLFW callback: `focusEvents` is off for good and not in the menu.
- **Doors and barricades** take `boolean north` where 42.21 has `GridSquareEdgeFacingDirection` (`GodRays`, `DoorLight`, `TorchMeshCasters`, `TileRecord`).
- **Tile scale.** `Core.tileScale` (1 with "Texture x2" off) stays in every matrix, `FBORenderShadows`' shared and joined quads included.
- **Lua.** Key bindings are looked up by name ("Toggle Inventory", "Main Menu"): there is no `KeybindId`.
- **`IsoChunk.pzoptLoadPreB`** (`handoffPreSplit`, off by default; from the 42.21 backport, master has the same fault): `loadedPhysics` is cleared before the part's `update()`, because the chunk map updates the
  chunk between the two parts and the vehicles added after that would keep no chunk (`BaseVehicle.update` throws on it in 42.21).
- `ActionEval.PURE_CALLBACKS` has no `nearwallcrouching` (no such variable), `GifTextures` / `ResumeShot` use `ImageUtils.getNextPowerOfTwoHW`, `LuaCompiler.register` does not exist (tests).

Settings that are off and not in the menu here: `branches`, `visConeCull`, `dsSquareObjects` (as on 42.21), `driveTreeCutaway`, `edgeTestFast`, `focusEvents`, and the dev keys `devEdgeFastCheck`, `devXxlTreeLog`,
`devXxlVehicleFade`, `devFocusEventsMs`. `mapStreetMemo` keeps the length and sort memo (this game does not translate street names there); `dsSorts` has two of its places (`FMODAmbientWalls`, `ZombieVocalsManager`).
Tests not in this branch: `BranchFormsTest`, `BranchSettingTest` (need the agent).

Merging master in: a game method that compiles to the same bytecode with master's text has master's text here (whole methods, checked by compiling both, 2026-12-24). In the methods that do differ, some lines are only the
decompiler's other names for 42.20.4's code, so read a conflict there against this game's jar. `docs/override-edits.md` and `docs/windows-test.md` are master's and describe 42.23.0.
- `pzopt.EdgeFast` and `EdgeFastTest` do not exist on this branch: the lambda-based edge test they replace came with 42.21. Delete them again when a merge brings them back.
