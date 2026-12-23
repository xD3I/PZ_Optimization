# Backport to Build 42.22.2 (2026-12-23, branch `build-42.22.2`, revision `3d39148846`, signed jar)

Everything of `master` up to `369526c0` on the last stable build before 42.23. The forward ports were taken back instead of merging again: `597a71ee`, `f147f0c7`,
`edfde4f5` and `14525347` reverse-applied file by file with a 3-way merge, so an edit has the form it had in the `b42.22.2-*` releases; classes overridden after the port
were re-based on Vineflower's 42.22.2 text, `src/branches` too. Audit: 16,616 unedited methods compared, 1,880 edited skipped, 0 mismatches, nothing added to the allow file;
260 branch forms, 0 errors.

What 42.22.2 has in another form than 42.23, where it reaches one of our edits:

- `PerformanceSettings.fboRenderChunk` is still a field and the old renderer's branches are still there. It is true in every release game (only a debug key clears it), so our own copies
  (`pzoptRenderInternal`, `pzoptUpdateBody`, `pzoptBr*`) keep the test where 42.22.2's body has it and otherwise take it for true.
- `VisibilityPolygon2.Drawer.addLineShadow`: one quad per wall whose shadow ends 70 squares away (42.23: a fan of 20 degree steps). `loops=B310` keeps its other half, the four corners of
  `isInViewCone` (without 42.23's one-square rule); the fan helper is gone. `pzopt.VisCone.cull`: a wall may hide another one only when its own quad's far side lies beyond the furthest place on
  the screen (`viewDistance`), and never when the player stands on its line. Over a wide zoom that culls less than on 42.23, the picture is the same.
- Shadows of a tumbling character on stairs: 42.22.2 draws none. `pzoptRenderOnScreenObject` and its branch form B57 have the exception.
- `WorldItemModelDrawer` B510: 42.22.2 renders the item atlas after each item; the branch form does it too.
- `Core.invalidBindingShiftCtrl(KeyBinding)` has no key argument: branch form B281 likewise.
- `DebugLog` B456: no sub types in a log line; the two forms were written again from 42.22.2's bodies.
- `IsoGridSquare` B87: no `isWindowFrame`.
- `IsoBuilding`: `removeZombies` and `turnOffLightsAndUnplug` came with 42.23;
- `Item.pzoptDoParam`: without `AttachSound`, `DetachSound` and `ChamberRoundType` (added to the game in 42.23). `StaticModelOn` exists.
- `IsoChunkMap`, `IsoChunk`, `WorldStreamer`: a broken chunk is replaced where it is loaded (42.23 removes it at the hand-over).
- `ParameterZone`, `FileSystemImpl`, `ZombieGroup` and others: list access by index instead of `getFirst()`; `ParameterZone` compares the zone's type.
- `FMODSoundEmitter`: no `updatePositionsOnly`; its half of the deferred sound positions is gone, `tick` keeps its form.
- Lua functions carry `Prototype.file` / `filename`, not a `ChunkOrigin`: `LuaOrigin`, `ModLuaLive`, `GlassShatter` and `luaJitExclude=mod:<id>` find the mod by the `mod.info` above the file.
- Cheats go through `setGodMod(b, forced)` and its like (`PvpRig`), the save folder's name is the field `Core.gameSaveWorld` (`Lod`).
- Decompiler fixes 42.23's text did not need: `IsoCell.IsBehindStuff` (one exit), the snow tiles' constructor, `offX = offY`, two `|=`; `IsoDoor.toggleDoubleDoor` reads `north`.

Settings: none is switched off. `textureBufferMb` has the game's own 50 MB as its default and stock value (42.23: 64). The key bindings file is written with `getFileWriter`
(no `GameFile`); everything else of our Lua goes through `getPzoptLuaFile` / `setPzoptLuaFile` as on master.

`pzopt.Updater` asks GitHub for 100 releases instead of 30: a build for an older game version finds its own releases only if they are still in the list, and 30 are about a week of
ours. Tests: before 42.23 the game's random generators are empty until `init()`, so ten tests call `RandStandard.INSTANCE.init()` first.
In-game pass on the desktop (runs `bp4222-on2`, `bp4222-off` = the same install with `enabled=false`): menu, bench world, 270 squares south at the widest zoom, clean exit; 229 overrides active,
no error line that the `enabled=false` run does not have, the same picture in the held frame.
- `pzopt.EdgeFast` keeps `windowN` / `windowW` in its wall test: 42.23 changed `isWall` to `isWindowFrame` (`WindowN` / `WindowW`), older builds have `isWindow`. `EdgeFastTest` fails when a merge brings the other form.
- `handoffPreSplit` (off by default): the vehicles a new chunk spawns between its two parts get their chunk (`IsoChunk.pzoptLoadPreB` resets `loadedPhysics`); without it `BaseVehicle.update` throws on builds before 42.23. Found by the 42.21 run in game.
