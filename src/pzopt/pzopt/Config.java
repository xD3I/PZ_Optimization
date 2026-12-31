package pzopt;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.util.Properties;

/**
 * Runtime settings for the overrides, read once from pzopt.properties in the
 * game install directory (next to projectzomboid.jar, so scripts/pzopt.sh
 * status can show it) with -Dpzopt.<key> system properties overriding. Below both sits the
 * player's Zomboid/pzopt/options.ini, written by the Options > Optimizations tab
 * (pzopt.UserOptions); every key is exposed there (booleans as tick boxes, ints as combos) and
 * takes effect on the next launch, except the Profiler tab's (the overlay's), the Enhancements' and the game-thread wall
 * pass's Performance keys (pzopt.GtwLive, 2026-12-06), which apply at once ({@link #reloadLive}). A key set in
 * pzopt.properties or -D is shown pinned in the tab.
 *
 * Keys:
 *   enabled     true/false   master switch: false makes every override take its stock path, exactly as a build
 *                            mismatch does (Overrides.enabled() is false); the other keys are then ignored. The
 *                            "Disable all (stock)" / "Enable all" buttons of the Optimizations tab set it (default true).
 *                            The overlay and its profiler (the Profiler tab's keys) keep working with it off
 *                            (Overlay needs only Overrides.buildMatches(), 2026-09-24)
 *   enhancementsEnabled true/false  the Enhancements tab's master switch (2026-09-28): false reads every enhancement's
 *                            own switch (upscaler, spriteFilter, hdr, hdrAuto, ambientOcclusion, sunShadows, reflections,
 *                            darknessFloorPct, memoryTint, colorGrading, brightHue, pixelLight, godRays, foliageSway, relief) as off unless
 *                            -D / pzopt.properties pins it; the tab's choices stay saved. Live, except what hdr / hdrAuto /
 *                            pixelLight / reflections pick at start-up (default true)
 *   profilerEnabled true/false  the Profiler tab's master switch: false reads overlaySampling, overlay and overlayLog as
 *                            false (no overlay, samplers or frame log; harness runs still measure). Live (default true)
 *   cat<Category>Enabled true/false  a category's master switch (2026-10-16), one per category of the PZ Optimization tab
 *                            (PERFORMANCE_CATEGORY_MASTERS: catSmooth / Drive / World / Weather / Zombies / Load / Ui / System,
 *                            next launch, also for the live gtw keys they gate; VISUALS_CATEGORY_MASTERS: catImage / Light /
 *                            Refl / Atmos, live). false reads the
 *                            category's keys listed in GATED at their stock value (Visuals: off), like the tab masters; the
 *                            Tools category's switch is profilerEnabled (default true)
 *   consoleLog  all|warnings|errors|off  which [pzopt] lines reach console.txt / the debug console (pzopt.Log): all, only
 *                            warnings and errors, only errors, or none, so other mods' output stays readable (2026-10-01,
 *                            a player's request). Not tied to profilerEnabled. Live; harness runs pin it to all (default all)
 *   parallel    true/false   kill switch: false forces the stock single-threaded pass (default true)
 *   workers     int          recalc pool width; clamped to [1, availableProcessors - 1] (default: min(4, cores - 1), 1 on
 *                            4 cores or fewer: there the three workers took the game thread's core, Dell i5-6300HQ 2026-09-21)
 *   instrument  true/false   record per-chunk timings and frame times to pzopt-*.out (default false)
 *   wake        true/false   wake the streamer thread on enqueue instead of the stock 140 ms polls (default true)
 *   chunkGridWidth int|auto  the player's chunk grid (loaded / simulated / rendered chunks around the player) is this many
 *                            chunks wide, 8 tiles each, instead of the stock size from the screen resolution (19 at 1080p
 *                            and above, 13 at 720p); odd, clamped to 5..41. Smaller = less world simulated, lit and baked
 *                            around the player (CPU-bound setups, heavy mod lists) but the world ends nearer the screen
 *                            edge at wide zoom; larger = more of everything. "auto" = wide enough to fill the screen at the
 *                            widest zoom, never below stock (25 at 5120x2160, 21 at 3840x2160, stock 19 at 1080p;
 *                            pzopt.ChunkGrid). 0 = stock (default 0; IsoChunkMap.CalcChunkWidth)
 *   chunkGridFollowView true/false  with a chunkGridWidth wider than stock, the grid centre follows the ground the camera
 *                            looks at on an upper floor (3 tiles north and west per level), so the screen corners stay
 *                            filled upstairs as on the ground floor; the player stays at least as deep inside the grid as
 *                            in a stock one. Single player only (default true; pzopt.ChunkGrid.heightShiftTiles)
 *   dev         true/false   development assertions, e.g. game-thread-only code reached from a worker (default false)
 *   luaChecksumExempt true/false  the pzopt Lua files (media/lua/{shared,client}/pzopt/) are left out of the multiplayer
 *                            Lua checksum a client sends to the server, like SandboxVars.lua is in stock: a server without
 *                            them otherwise refuses the join with "File doesn't exist on the server" (default true; not
 *                            tied to `enabled`, the files are on disk either way)
 *   updateCheck true/false   the main menu asks the GitHub releases once per boot whether a newer build for this game
 *                            revision exists and offers an "PZ Optimization update" menu item that downloads and
 *                            installs it (pzopt.Updater; default true; never in harness runs)
 *   updatePrefetch true/false  once a release is offered, the files that differ from the installed ones are fetched in
 *                            the background (range requests of the changed zip entries; default true), so Update now
 *                            only writes them; updatePrefetchMaxKb (16384) caps that background fetch
 *   updateFromWorkshop true/false  the update check first looks at the Steam Workshop item's copy on this disk (the
 *                            same files as the release zip) and offers it without a download when it is newer than
 *                            this build; GitHub is still asked after it (issue #16; default true; needs updateCheck)
 *   devUpdateOffer true/false  dev: offer the newest release for this revision whatever this build is, to see the
 *                            menu item, the dialog and the install (default false)
 *   devUpdateDrive true/false  dev rig: the menu opens the update dialog and presses Update now, then Restart game; the
 *                            restarted process logs the time since the press and quits (harness/mac-update-e2e.sh;
 *                            also runs the check in a harness run; default false)
 *   translucentCache true/false  reuse prepared translucent render lists (default false)
 *   hotsaveIntervalSec int   (default 30) minimum seconds between the "hot saves" of the ancillary systems (meta grid, game time,
 *                            world map, entities) that ChunkSaveWorker runs on the game thread whenever its chunk
 *                            save queue drains; 0 = stock (every drain, i.e. every chunk row while moving)
 *   persistentVbo   true/false  sprite ring buffers use persistently mapped buffer storage instead of an orphaning
 *                            glBufferData + glMapBufferRange per 64 KB batch (default true)
 *   treesInChunkTexture true/false  static trees bake into the chunk textures; only translucent/fading trees are
 *   treeBakeMaxChunksPerSec int  above this many chunk hand-offs per second (pzopt.ChunkRate: walking ~9, 60 km/h ~32,
 *                            120 km/h ~72) trees are not baked into new chunk textures but drawn per frame, as with
 *                            treesInChunkTexture=false; textures already baked keep their trees until they re-bake.
 *                            A texture that lives a second or two while driving costs more to bake its trees into
 *                            (own texture plus neighbour copies) than drawing them per frame for that long: Dell
 *                            i5-6300HQ 2026-09-21, 120 km/h 28.6 -> 42.7 fps; walking is the other way round
 *                            (default 0 = always bake; the low-end profile sets 24)
 *   treeBakeDirect true/false  bake trees through IsoTree.render without a FBORenderTrees batch (the batch drops JUMBO trees)
 *   treeBakePass true/false   baked trees are drawn by the pzopt tree pass (pzopt.TreeBake): into every chunk-level texture
 *                            the sprite overlaps, last in the texture, with a depth that gets nearer with height like the
 *                            wall depth textures (issue #5: crowns clipped at the texture border, strips cut by upper
 *                            walls); false = the MinusFloor loop of the sprite path (default true)
 *   windSpriteSway true/false with the game's own "Wind sprite effects" display option on, plants stay baked in the chunk
 *                            textures and foliage sway (pzopt.Sway) moves them, instead of the option's per-frame draw of
 *                            every tree, bush and grass tuft; the option reads off inside the world render only
 *                            (pzopt.Sway.windHandoffBegin), menus and options.ini keep the player's choice. Not on
 *                            macOS with macGlCore=false (GL 2.1: no sway there). Live (default true, issue #41)
 *   devRedrawFrame N          dev: force a full redraw of on-screen chunk levels N frames after the first render
 *   devCutawayLog true/false  dev: log every change of the buildings-to-collapse list and every orphan-structure
 *                            (carport / pergola roof) hide-show flip with the frame number (first 400 lines)
 *                            drawn every frame (default true; false = stock: every tree every frame)
 *   windowsInChunkTexture true/false  windows and glass doors bake like walls instead of being drawn every frame
 *                            (default false since 2026-10-01: the baked glass hides characters behind it)
 *   translucentTilesInChunkTexture true/false  tiles flagged Translucent in tileGeometry.txt (fences, railings, wall
 *                            decorations, overlays, crops: 16k definitions) bake instead of being drawn every frame
 *                            (default true)
 *   glassTilesPerFrame true/false  with translucentTilesInChunkTexture, Translucent tiles whose definition names glass
 *                            (display cases, glass-door fridges, balustrades, partitions: pzopt.GlassTiles) stay per frame
 *                            as in stock, so characters behind them show through the glass (default true; 2026-10-01)
 *   floorDecalsPerFrame true/false  with translucentTilesInChunkTexture, Translucent tiles that lie on the floor (manhole
 *                            covers, drains: the sprite fits the floor diamond, pzopt.FloorDecals) stay per frame as in
 *                            stock, drawn over the puddles; baked, a cover z-fought with the puddle over it (default true;
 *                            2026-10-05)
 *   translucentGridsPerFrame true/false  with translucentTilesInChunkTexture, Translucent tiles that are a piece of a
 *                            multi-square sprite grid (picnic tables, large metal shelves, rugs) stay per frame as in
 *                            stock; baked, the ground showed through them in wedges along the seams between their pieces
 *                            (default true; 2026-10-25)
 *   fogTilesPerFrame true/false  with translucentTilesInChunkTexture, every Translucent tile stays per frame while the
 *                            weather's fog is drawn (pzopt.FogTiles), as in stock; baked, utility poles and wires wrote
 *                            their own depth and stood black and sharp in fog that hides them in the game (default true;
 *                            2026-12-23)
 *   translucentLightsPerFrame true/false  with translucentTilesInChunkTexture, Translucent light fixtures that have a lit
 *                            sprite (HasLightOnSprite: ceiling lights, lamps, lamp posts) stay per frame as in stock
 *                            (default true). Baked, the lit sprite is drawn by the animated-attachments pass pulled
 *                            towards the camera to win over its own baked lamp; a ceiling fixture's top lies in the
 *                            plane of the floor above, so the Fossoil canopy's lit tubes showed through its roof and
 *                            flickered as the camera zoomed (2026-09-28)
 *   curtainDepthNudgePct int     a curtain hanging in front of a window on its own square draws this many hundredths of
 *                            a tile nearer the camera than its tile geometry says (default 5; 0 = off). The north
 *                            window glass sits 0.017 tile in front of the north curtain in tileGeometry.txt; stock
 *                            draws both per frame in object order with depth writes off, so it never notices, but
 *                            once either bakes the depth test lets the glass through the closed curtain (issue #4)
 *   bakeBudget      int          chunk-level textures (re)baked per frame, the rest deferred to the next frame (default 8; 0 = stock, unlimited)
 *   lightingBudget  int          chunks whose square light info is refreshed per frame, the rest continue next frame (default 8; 0 = stock)
 *   lightingRebakeMs int         a chunk texture dirtied only by a lighting change is not re-baked more often than this (0 = stock)
 *   rebakeBudget    int          re-bakes per frame of on-screen chunk textures dirtied only by lighting, redraw or cutaways; past it the previous image stays for up to rebakeMaxFrames frames (default 4; 0 = every re-bake lands the same frame)
 *   rebakeMaxFrames int          longest hold for such a re-bake (default 3)
 *   lightingRebakeBudget int     lighting-only re-bakes (flag 32 alone: daylight drift, a lightning flash) started per frame
 *                            (default 8) ...
 *   lightingRebakeMaxFrames int  ... and how long one may stay stale (default 30). A lightning strike dirties every
 *                            on-screen texture; with the 3-frame cap of rebakeMaxFrames they all landed in one
 *                            50-90 ms frame, five times per strike (flash on, off, and every 250 ms of the ramp)
 *   lightingStrongDelta int      a square whose light moved by this much (0-255, largest channel, summed since its level was last
 *                            baked) marks the level strong: it skips lightingRebakeMs and the spread and re-bakes at once, like
 *                            stock (default 6; a moving torch changes squares by tens a frame, sky drift by 1 a tick)
 *   vehicleCull     true/false   a zombie's "is a vehicle between me and the player" test skips vehicles whose bounding circle
 *                            misses the segment before the exact box test (default true; 6 % of the game thread in downtown)
 *   animBonesParallel true/false the zombies' animation bone math (keyframe blend, twist bones, model and skin matrices,
 *                            9 % of the game thread on the Louisville horde) runs on worker threads after the object
 *                            postupdate loop instead of inline (default true; pzopt.AnimBatch)
 *   frameThreads    int          worker threads of the per-frame zombie batches (bone math, transition evaluation), clamped
 *                            to cores - 1 (default 8, or animBonesThreads when set; the game thread joins in)
 *   actionEvalParallel true/false the zombies' action-context transitions are evaluated on the frame workers after the
 *                            postupdate loop, applied on the game thread in order (default true; pzopt.ActionEval)
 *   devActionEvalCheck true/false dev: re-evaluate on the game thread at apply time and count disagreements
 *   devActionEvalUnitMultiplier true/false dev: the pre-fix deferred postupdate at perObjectMultiplier 1 (off-screen thump bursts; ThumpRig A/B)
 *   zombieCullSortFast true/false the per-frame zombie relevance sort computes each score once (default true; same order)
 *   lightingReadParallel true/false the lighting queue's pre-pass drain reads its chunk levels on the frame workers
 *                            (default true; pzopt.LightingBatch)
 *   devLightingReadCheck true/false dev: re-read a sample of squares after a parallel batch and count mismatches
 *   skinTransformsPrecompute true/false the bone worker also computes the skin-transform sets of the models drawn last
 *                            frame, so the render phase finds them ready (default true; needs animBonesParallel)
 *   skinPalettePrecompute true/false the worker stores each skin-transform set as the shader palette too; the draw data
 *                            copies it in one bulk put instead of sixteen per matrix (default true)
 *   shadowPrep      true/false   a zombie's shadow ellipse computed on the bone worker instead of in renderShadow (default true)
 *   boneIndexCache  true/false   bone-name -> index answers cached per skinning data on the animation player (default true)
 *   ecsLookupFast   true/false   the entity-component lookups behind getStateMachine / getActionContext / getVariable are a
 *                            memoised class walk, a lean map probe and a cached field on IsoZombie (default true)
 *   actionConditionFast true/false action-context transition conditions read boolean / int animation variables through
 *                            their typed getters instead of print-and-parse (default true; same outcomes)
 *   charDrawPrep    true/false   the render phase's characters draw: the on-screen zombies' model draw data (model lights,
 *                            the render data of every sub-model, the depth / lights / matrix palette init) is built on the
 *                            game's slot-init executor right after the players are drawn, joined before the sequential
 *                            pass enqueues it in the stock order (pzopt.CharDraw; default true)
 *   zombieAtlasFast true/false   a culled zombie's atlas-sprite draw through a flat copy of its render chain instead of
 *                            the virtual IsoZombie.render -> IsoGameCharacter.render chain (same tests, same writes,
 *                            same sprite; default true)
 *   charDrawThreads int          threads of the pre-pass pool (default 14, clamped to cores - 2)
 *   devSimChecksum  true/false   dev: per-frame hash of every zombie's state after postupdate in Zomboid/pzopt-sim.out
 *   lightingStrongBudget int     how many strong levels re-bake at once in one frame (default 8); the rest are held like
 *                            drift (they still re-bake within lightingRebakeMs / the spread). A beam touches a few levels a
 *                            frame; turning moves the out-of-sight fade across every exterior square, ~every level. 0 = no cap
 *   lightingStrongFrameMs int    a game-thread frame step longer than this halves the strong re-bake budget for the next
 *                            frame (down to 1; grows back by one per frame under 3/4 of it): a slow frame moves the
 *                            out-of-sight fade further, marks more levels strong and bakes more, which is the loop that
 *                            held downtown Louisville at twice the GPU time per frame (default 0 = fixed budget: at 20 it held the strong
 *                            levels of a scene that is steadily slow, 30-45 fps downtown, and the held squares are
 *                            re-marked every pass — stale light instead of a broken loop; keep it for A/Bs)
 *   lightingGlobalDeltaPct int   a per-frame move of the player's global light (colour mods, ambient, night, sky level) past this
 *                            percentage is a global event (lightning flash, fast-forwarded dusk): strong levels keep the spread
 *                            for lightingRebakeMaxFrames frames (default 2; a torch or the vision cone never moves it)
 *   lightingFlush   true/false   chunks the lightingBudget queue still holds are refreshed just before the next lighting pass
 *                            rewrites their dirty bits (default true; false loses them, chunk-sized stale light at 120 km/h)
 *   lightSwitchCheckFrames int   frames a light switch reuses its "has electricity around" answer (default 15; 0 = every frame, stock)
 *   cutawayFast     true/false   replay stored occluder masks for clean chunk levels instead of re-testing every square (default true)
 *   cutawayRadius   int          cutaway wall visits only consider chunks within this many chunks of the camera (0 = all on screen)
 *   gridStackInterval int        frames between buildings-in-front scans while the camera square and facing are unchanged (0 = every frame)
 *   roofHideDebounceFrames int   a carport / pergola roof (orphan structure) is hidden or shown only after the decision has held
 *                            for this many consecutive frames (default 8; 0 = stock, the roof can flip every frame)
 *   weatherMaskIdleSkip true/false skip the per-frame weather-mask tile scan and mask FBO draw while the player is outdoors and no cloud/fog/rain layer is active (default true)
 *
 * Game load (docs/plan-game-load.md):
 *   fileThreads     int          worker threads of the game's async file system (texture decode, model and animation
 *                            import, depth maps); stock is 2 on <= 4 cores, else 4 (default: max(4, cores / 2): with cores - 2
 *                            the game's own 8 meta-grid loader threads ran 2.5x slower and the load was 0.65 s longer, load-s3 vs load-s3f8)
 *   fileInflight    int          file tasks handed to those threads at once (stock 16; default 4 * fileThreads)
 *   fileInflightLoad int         the same from boot until the world is entered (default 128, at least fileInflight): the
 *                            game takes finished tasks once a frame, so 16 in flight drained the boot backlog at 16 a
 *                            frame and the Continue waited on it (Mac: assetLock2 wait 3.4 -> 2.0 s); in play the file
 *                            system's own priority order matters again (the pool's queue is first come, first served)
 *   pngPaethFast    true/false   PNG decode: the Paeth row filter of 4-byte pixels (every texture-pack page) runs as one
 *                            interleaved loop with the neighbours in locals (pzopt.PngFilters), byte-identical, the filter
 *                            40 % faster (it was 69 % of a page decode); palette images (every tile depth map) also copy
 *                            to RGBA with one table lookup a pixel and a bulk put a line, 3.2x faster (default true)
 *   depthMapFast    true/false   tile depth maps: each tile's pixels read with one bulk get per row instead of two
 *                            bounds-checked gets per pixel (TileDepthTexture override, pzopt.PngFilters.depthTile), the
 *                            same values (default true)
 *   zoneEdgePrefilter true/false map zones on Continue: a geometry zone's chunk tests skip the polygon edges whose bounding
 *                            box is more than a tile from the chunk side before the stock arithmetic (pzopt.ZoneGeom, Zone
 *                            override), the same answers; they were 20 % of the map-zones step (default true)
 *   lazyOptionsScreen true/false the options screen (main menu, in-game menu) is built when first opened; while hidden only
 *                            its key bindings are loaded (pzopt_optimizations_options.lua) (default true)
 *   previewClips    true/false   the options tabs' preview panel plays the before / after clips of the setting under the
 *                            mouse; the "Before / after clips" tick box in each tab's header, saved at once (default false)
 *   electricityLevelRange true/false AmbientStreamManager.checkHaveElectricity (world entry, power changes) walks only the
 *                            levels some loaded chunk has instead of all 64, same squares in the same order (default true)
 *   fileThreadsWait int          file pool width while the loader thread only waits for the file tasks (assetLock2, the
 *                            main thread idle too); back to fileThreads afterwards (default: cores)
 *   textureBufferMb int          decoded-texture bytes that may wait for the render thread before the decoders pause
 *                            (stock 64 since 42.23, 50 before; default = stock: 256 MB let ~200 MB of uploads pile up on the render thread and
 *                            gave a 5 s frame a few seconds into the world, run load-s1-155507)
 *   parallelDepthMaps true/false  the 218 depth-map tilesets decode concurrently instead of one at a time under
 *                            one lock (default true)
 *   loaderCpuFixes  true/false   algorithmic fixes on the loader thread with identical results: MapCollisionData.init
 *                            resolves lot headers once per cell, IsoMetaGrid.checkVehiclesZones dedupes with a hash
 *                            set, IsoMetaCell.getChunk memoizes the lot header per cell, BuildingRoomsEditor
 *                            .checkBuildingAndRoomIDs indexes rooms once per cell (default true)
 *   fileListFast    true/false   the game's file list at start takes "file or folder" from each folder's listing instead of asking the
 *                            system for every file up to three times (pzopt.FileList; same list; default true on Windows, else false)
 *   scriptParserFast true/false  ScriptParser.stripComments in one linear pass and parseTokens without re-substringing
 *                            (identical output, tests/pzopt/ScriptTextTest; the stock passes cost 1.8 s at boot) (default true)
 *   earlyModels     true/false   ModelManager.create (models + the animation queue) runs right after the scripts load
 *                            instead of after the Lua load, giving the boot pump ~2 s more to import animations (default true)
 *   luaPrecompile   true/false   every Lua file (game, mods, map objects.lua) compiles on a pool during boot; the
 *                            game's LuaCompiler.loadis takes the prototype from that cache (default true)
 *   preloadAnimSets true/false   the player/zombie animation-set XML trees parse on a boot thread (1.1 s of the
 *                            loader thread otherwise) (default true)
 *   tileDefPreload  true/false   the tile definitions (~100k sprites and their properties, 0.6 s of the loader thread)
 *                            are built on a boot thread into a private sprite manager right after the tile packs
 *                            register; the first world load binds their textures and moves them in instead of parsing
 *                            the .tiles files again. Used once per boot, only when the mod list and language are
 *                            unchanged (pzopt.TileDefPreload) (default true)
 *   skipIdChecks    true/false   BuildingRoomsEditor.checkBuildingAndRoomIDs, a walk over every building and room of the
 *                            map that only logs ids that disagree with their position (never changes anything), runs in
 *                            debug mode only; stock runs it six times per world load, 0.37 s (default true)
 *   voronoiFast     true/false   the zombie-density voronoi noise of every map cell (IsoMetaGrid's loader threads, 1.2 s of
 *                            every world load) generates each sector's points once per cell and keeps the two smallest
 *                            distances instead of re-seeding and sorting boxed doubles per sample; identical values
 *                            (pzopt.ZombieNoise, tests/pzopt/ZombieNoiseTest) (default true)
 *   earlyTilePacks  true/false   the tile texture packs register and the 218 tile depth-map loads are queued right after the
 *                            UI packs and the script load instead of after the boot Lua load, so their decode (12-14 +
 *                            ~4 thread-s) runs during boot; with a warm load the loader used to wait 0.4-0.6 s for the
 *                            depth maps at the end of the load (default true)
 *   aotCache        true/false   JDK AOT cache (classes + method profiles of a whole session) so launches start warm: the
 *                            overrides run from pzopt/aot/pzopt.jar and the launcher JSON records the cache on one launch
 *                            and uses it from the next (pzopt.AotCache; the JSON is backed up once as
 *                            ProjectZomboid64.json.pzopt-backup). Continue -> world 2.64 -> 2.02 s, launch -> menu -0.6 s
 *                            on 2026-09-22. false puts the launcher back to the loose classes on the next boot (default true, the
 *                            maintainer's decision of 2026-09-22; harness runs leave it inert unless devAotCacheHarness)
 *   animClipCache   true/false   imported animation clips are written to <cache>/pzopt/anims/ after a stock import and
 *                            read from there on later boots instead of parsing the .X files with jassimp (default true)
 *   packIndex       true/false   version-0 texture packs keep their page end offsets in <cache>/pzopt/packs/*.idx so the
 *                            reader seeks instead of scanning 526 MB byte by byte at boot (default true)
 *   itemParamSwitch true/false   Item.DoParam dispatches through a switch on the lower-cased key instead of a chain of
 *                            361 equalsIgnoreCase tests per parameter (0.9 s of boot) (default true)
 *   dumpItems       true/false   after the scripts load, write every item script's fields to Zomboid/pzopt-items.out
 *                            (reflection) so two runs can be diffed (default false)
 *   bootPump        true/false   a thread pumps the async file system every 3 ms during GameWindow.init, so the queued
 *                            texture pages and animations decode during boot instead of after the main menu appears
 *                            (default true)
 *   bootFileThreads int          file pool width while the boot pump runs (default cores - 6: with cores - 2 the 16 cores
 *                            saturated and the main thread's Lua load ran 1.6x slower); shrinks to fileThreads at the load
 *   noLoadFade      true/false   GameLoadingState.exit does not fade the loading screen to black (350 ms of sleeps) before
 *                            the world's own 2 s fade-in, and MainScreenState.exit does not fade the main menu to black
 *                            (250 ms of renders and 33 ms sleeps) after Continue (default true)
 *   noClickToStart  true/false   the loading screen goes into the world the moment loading is done instead of waiting for
 *                            "click to start" / A (new games still honour noIntroWait) (default true)
 *   noLoadingScreen true/false   single player: no fade from black into the world (the fader loop skipped), and with a cached
 *                            view (resumeShot) no loading screen either; the world then appears from the player outwards
 *                            (pzopt.NoLoadingScreen; errors, conversions and multiplayer keep the stock screen) (default true)
 *   centerFirstEntryRadius int   A/B: chunks around the player handed to the chunk map before the first world frame
 *                            (0..3, default 3; 1 was inside the noise on the flip)
 *   centerFirstLoad true/false   single player: the initial chunk map loads nearest-first and the loader enters the world
 *                            once the 7 x 7 chunks around the player are loaded; the rest streams in during play like
 *                            chunks do while walking (pzopt.CenterFirstLoad) (default true)
 *   resumeShot      true/false   the exit save also keeps the view around the player (as resumeShotDetail keeps it, at their
 *                            zoom, pzopt-resume.jpg + .properties with the chunk grid's screen geometry); Continue shows the
 *                            7 x 7 chunks around the player from it at full brightness, whole chunks popping in in random
 *                            bursts like the live world's own build-up, paced to the save's last load time,
 *                            until the live world builds over it; a save without it gets the stock loading screen
 *                            (pzopt.ResumeShot) (default true)
 *   resumeShotDetail floors|buildings|world|full   what the exit shot keeps: floors = ground-level floors only;
 *                            buildings = every level's floors, walls, doors, furniture, items (no trees, translucent
 *                            tiles); world = everything static, trees included; full = the frame as seen, characters,
 *                            vehicles and corpses too (default full, the maintainer's choice 2026-09-24)
 *   fmodAsync       true/false   FMODManager.init (system + 12 banks, ~1.6 s) runs on a thread from the top of
 *                            GameWindow.mainThreadInit and is joined before the scripts load; the sound managers
 *                            (whose FMOD global parameters need the banks) are built at the join (default true)
 *   loadWorkers     int          recalc pool width while a world is loading (GameLoadingState.loader alive): the 361
 *                            chunks of the initial chunk map recalc on this many threads, then the pool shrinks back
 *                            to `workers` (default max(workers, cores / 2); clamped like workers. More is slower while the
 *                            recalc code is not C2-compiled yet: the interpreter / C1 profile counters are shared, so 15
 *                            workers made the first chunks 26 -> 48-65 ms each and the recalc CPU 4.5 -> 6.6-11 s,
 *                            load-b1-w15 / load-b2 2026-09-22; cores - 2 tripled it on 2026-09-19, load-s3)
 *   shaderCache     true/false   Model.CreateShader takes a shader an earlier model already created from pzopt.ModelShaders
 *                            instead of posting to the render thread and waiting one render step per model; the 73
 *                            animal models of AnimalDefinitions were 16.5 s of the load on a laptop whose loading-screen
 *                            render step is ~220 ms (GitHub issue #1) (default true)
 *   puddleCache     true/false   FBORenderCell.renderPuddles keeps the packed puddle vertices of each chunk level on the IsoChunk
 *                            and only patches the vertex lights, the camera jiggle and the depth per frame instead of
 *                            re-filtering, re-lighting and re-packing every wet square (pzopt.PuddleCache); 4.5 ms of a
 *                            13 ms thunderstorm frame at max zoom on 5120x2160 (default true)
 *   puddleCacheFrames  N      a cached puddle batch is rebuilt with the stock code after N frames at the latest,
 *                            staggered per chunk; bakes and cutaway changes rebuild it at once (default 60)
 *   puddleEarlyZ    true/false   the puddle shaders (media/shaders/pzopt_puddles_hq|mq|lq) take their depth from the vertex
 *                            instead of writing gl_FragDepth, so the GPU's early depth test drops every wet-ground pixel
 *                            hidden behind a wall, roof or object before the ~200-op puddle shader runs; same colour
 *                            math, same depth values (default true)
 *   rainSplashesFast true/false  rain splash starts are drawn by geometric skipping over the idle squares with a local
 *                            xorshift generator (one draw per splash) instead of one Rand.NextBool through the game's
 *                            CellularAutomatonRNG per idle square of every on-screen chunk level per frame; same
 *                            per-square start probability, timing, sprites and positions (pzopt.RainSplashes)
 *                            (default true)
 *   bloodBake       gpu/cpu/off  floor blood in the chunk bakes: gpu = instanced from a per-chunk cache, cpu = the cache as
 *                            sprites, off = stock (pzopt.BloodDecals; default gpu)
 *   bloodAppend     true/false   a new blood splat is drawn into the finished textures instead of re-baking (default true)
 *   bloodSettleSec  int          seconds after an append before one exact re-bake of the level (default 30, 0 = never)
 *   bloodFadeFix    true/false   drop splats pushed out at the per-chunk cap instead of drawing them forever (default false)
 *   treeRebakeLazy  true/false   42.21 counts driving as aiming, so every tree in the cutaway around the car turns
 *                            see-through; a tree re-bakes its chunk texture (and the neighbours holding its copy) only
 *                            when it leaves the bake, not again at its fade start / cutaway exit mid-fade, and a tree
 *                            back from the cutaway stays per frame until its level re-bakes anyway or treeRebakeLingerMs
 *                            passes (default true; 120 km/h drive 408 -> see docs/override-edits.md)
 *   treeRebakeLingerMs int       treeRebakeLazy's longest per-frame stay of a tree back from the cutaway (default 0 = next check)
 *   treeAppend      true/false   tree pass: when a chunk exports trees into a neighbour's texture for the first time
 *                            (a newly loaded chunk next to baked ones while driving), the quads are drawn on top of
 *                            that finished texture (same draw, same depth test, mipmaps regenerated) instead of
 *                            re-baking it; a texture that is dirty, off screen or not composited this frame is
 *                            re-baked as before, and every later change still re-bakes (default true)
 *   puddleVbo       true/false   with puddleCache: every cached puddle batch lives in its own GL buffer on the render
 *                            thread, re-uploaded only when a square's light changed, the camera crossed a chunk edge
 *                            or the batch was rebuilt; the camera jiggle is a translation of the ModelViewProjection.
 *                            Nothing is copied or patched per frame on either thread (pzopt.PuddleVbo); 12 % of a
 *                            thunderstorm frame on the laptop, ~7 ring-buffer uploads per frame on the render thread
 *                            (default true)
 *   rainTiles       true/false   ParticleRectangle renders its particles once at the origin and lists the screen cells; the
 *                            render thread uploads that template once and draws it once per cell with a translated
 *                            ModelViewProjection (pzopt.RainTiles) instead of ~90k per-cell quads through VBORenderer
 *                            (13x7 cells of 1024 rain particles at 5120x2160; 1.7 ms game thread, 6 ms render thread)
 *                            (default true)
 *   fogPass         true/false   heavy fog (ImprovedFog) drawn as one batch into a fog buffer of fogScalePct % of the viewport,
 *                            depth-tested against the scene depth read in place (the offscreen buffer's depth becomes a
 *                            texture), composited once with a depth-aware blend; the rectangle depth comes from the
 *                            vertex (early depth rejection), the noise is sampled with mipmaps, and the game thread
 *                            skips the per-square walk that only fed the row iterator (pzopt.FogPass,
 *                            docs/archive/2026-09-24/findings-fog-2026-09-21.md). Stock shades every pixel up to twelve times with a
 *                            gl_FragDepth write and one draw call per row segment: 447 -> 220 fps on the 5120x2160
 *                            120 km/h uncapped route, ~340 with the pass at 25 %. EXPERIMENTAL (2026-09-21): the
 *                            maintainer still sees a slight flicker on power lines in fog while the camera moves that
 *                            the frame captures do not reproduce; false = stock fog, no flicker (default true)
 *   fogDepthCopy    true/false   keep the offscreen buffer's depth a renderbuffer and copy it for the fog pass instead of
 *                            reading it in place (measurement, or a driver that refuses the texture; slower) (default false)
 *   fogScalePct     25..100      the fog buffer size per axis as % of the viewport (100 = full resolution; 50 = a quarter
 *                            of the fog fragment and blend work; below 100 the depth is reduced per block to its nearest
 *                            value and the composite is depth-aware, so thin objects keep their fog; 25 reads the same as
 *                            stock at 1:1 on 5120x2160 and 1920x1080 captures) (default 25)
 *   fogMaskFrames   N            the fog row walk reads per-chunk masks of the squares that take fog (exterior, not in a
 *                            room) instead of touching every square object (~10k per level per frame at max zoom on
 *                            5120x2160); a chunk's masks are refreshed every N frames, staggered per chunk, and the
 *                            row segments found are replayed while the visible diamond is unchanged and fewer than N
 *                            frames old, so a new room or wall reaches the fog within N frames; 0 = the stock
 *                            per-square walk every frame (default 20)
 *   vboBatchKb      4..1536      VBORenderer element buffer in KB (4 = stock). The rain FX add ~100k particle quads a frame
 *                            at 5120x2160 through VBORenderer.addQuad, and the 4 KB stock buffer flushes (glBufferData + draw)
 *                            every 28 quads; the render thread spent 73 % of a thunderstorm frame there (default 1024)
 *   vboFastQuads    true/false   VBORenderer.addQuad writes the four vertices of a textured quad with one position advance
 *                            and no per-vertex isFull/currentRun/position() round trips; same bytes, same indices (default true)
 *   mipmapArrays    true/false   ImageData builds texture mipmaps and premultiplies alpha row by row on byte[] copies
 *                            (pzopt.MipMaps) instead of the stock per-byte absolute reads/writes of the malloc'd
 *                            direct buffers; same pixels (tests/pzopt/MipMapsTest), same speed. Written for GitHub
 *                            issue #2, whose crash turned out to be the laptop (truncated stack address on a plain
 *                            spill reload), so this is a simplification, not the fix (default true)
 */
public final class Config {
   /** Every key read at init: key -> {effective value, default}, in declaration order (for the options tab). */
   private static final java.util.LinkedHashMap<String, String[]> REGISTRY = new java.util.LinkedHashMap<>();
   /** The keys that apply while the game runs (registered by {@link #loadLive}): the Profiler's, the Enhancements', the gtw ones. */
   private static final java.util.HashSet<String> LIVE = new java.util.HashSet<>();
   private static boolean loadingLive;
   /**
    * The Enhancements and Profiler tabs' master switches (2026-09-28) and the category ones (2026-10-16): key -> {value
    * while a master is off, its masters...}. Off, these keys read as their off value unless -D or pzopt.properties pins
    * them (harness runs keep their props); the player's own choices stay in options.ini for when the master is on again.
    * Declared before the first read.
    */
   private static final java.util.Map<String, String[]> GATED = gated();
   /**
    * The category master switches of the PZ Optimization tab (2026-10-16), one per category of
    * pzopt_optimizations_layout.lua (its {@code master} field; the Tools group has one category, its switch is
    * profilerEnabled). The Performance ones apply on the next launch, the Visuals ones at once (registered in loadLive).
    * Declared before the first read (the static block after ENABLED registers the Performance ones).
    */
   static final String[] PERFORMANCE_CATEGORY_MASTERS = {"catSmoothEnabled", "catDriveEnabled", "catWorldEnabled",
      "catWeatherEnabled", "catZombiesEnabled", "catLoadEnabled", "catUiEnabled", "catSystemEnabled"};
   static final String[] VISUALS_CATEGORY_MASTERS = {"catImageEnabled", "catLightEnabled", "catReflEnabled", "catAtmosEnabled", "catCharacterEnabled", "catRagdollEnabled", "catGroundEnabled", "catSoundEnabled"};
   /**
    * The Performance category switches as the launch read them (2026-12-06): they act on the next launch, also for the live
    * keys they gate (the game-thread wall pass's, GtwLive), so a live reload reads a gated key under the switch's boot value,
    * never under a change the player saved since (that waits for the restart the switch's prompt offers). Filled by the
    * static block after ENABLED; a key read before it reads the switch itself (the same value at boot).
    */
   private static final java.util.Map<String, Boolean> PERFORMANCE_MASTERS_AT_BOOT = new java.util.HashMap<>();
   private static final Properties props = load();
   /** The player's Options > Optimizations choices (Zomboid/pzopt/options.ini), below props and -D. */
   private static final Properties userProps = UserOptions.load();
   /** pzopt.Governor's values for live keys (in memory only), below everything the player, -D, pzopt.properties and a mod's patches say. */
   private static final java.util.concurrent.ConcurrentHashMap<String, String> governed = new java.util.concurrent.ConcurrentHashMap<>();
   /**
    * Mods: max performance or max compatibility (2026-10-02, the main menu's mod compatibility check). It is the default
    * of modCompat (report / auto) and uiRetainedMods (on / off); a value the player set for either key still wins.
    */
   private static final boolean MOD_PROFILE_COMPAT = "compatibility".equalsIgnoreCase(String.valueOf(upper("modProfile")).trim());
   private static final String MOD_COMPAT_DEFAULT = MOD_PROFILE_COMPAT ? "auto" : "report";
   /** pzopt.ModCompat: keys a Java mod's patches of our edited methods switch off, below the player's options.ini. */
   private static final Properties compatProps = ModCompat.scan(upper("modCompat") != null ? upper("modCompat") : MOD_COMPAT_DEFAULT);
   /** Master switch, read by {@link Overrides#enabled()}; false = stock behaviour everywhere. */
   public static final boolean ENABLED = bool("enabled", true);

   static {
      for (String master : PERFORMANCE_CATEGORY_MASTERS) {
         // registered for the options tab; read through raw() by the keys it gates (GATED), at its boot value
         PERFORMANCE_MASTERS_AT_BOOT.put(master, bool(master, true));
      }
   }

   public static final boolean PARALLEL = bool("parallel", true);
   public static final int WORKERS = clampWorkers(integer("workers", defaultWorkers(Runtime.getRuntime().availableProcessors())));
   public static final boolean INSTRUMENT = bool("instrument", false);
   public static final boolean INPUT_LOG = bool("inputLog", INSTRUMENT); // every key / mouse / pad change the game thread sees -> pzopt-input.out (pzopt.InputRecorder); on in harness runs
   public static final boolean WAKE = bool("wake", true);
   public static final String CHUNK_GRID_SETTING = string("chunkGridWidth", "0"); // chunks per side of the player's chunk grid, or "auto"; 0 = the stock screen-size value (IsoChunkMap.CalcChunkWidth, pzopt.ChunkGrid)
   public static final boolean CHUNK_GRID_AUTO = "auto".equalsIgnoreCase(CHUNK_GRID_SETTING);
   public static final int CHUNK_GRID_WIDTH = CHUNK_GRID_AUTO ? 0 : Math.max(0, parseInt("chunkGridWidth", CHUNK_GRID_SETTING, 0));
   public static final boolean CHUNK_GRID_FOLLOW_VIEW = bool("chunkGridFollowView", true); // a grid wider than stock moves 3 tiles north + west per level the player stands on, the ground the camera looks at (IsoChunkMap.ProcessChunkPos, pzopt.ChunkGrid.heightShiftTiles)
   public static final boolean DEV = bool("dev", false);
   public static final boolean LUA_CHECKSUM_EXEMPT = bool("luaChecksumExempt", true); // NetChecksum skips media/lua/*/pzopt/ files: they only exist on clients
   public static final boolean UPDATE_CHECK = bool("updateCheck", true); // main menu: check the GitHub releases for a newer build and offer the update item (pzopt.Updater)
   public static final boolean UPDATE_FROM_WORKSHOP = bool("updateFromWorkshop", true); // update check: offer the Steam Workshop copy already on disk before asking GitHub (pzopt.Updater.findWorkshopCopy)
   public static final boolean UPDATE_PREFETCH = bool("updatePrefetch", true); // once a release is offered, fetch the files that differ from the installed ones in the background (a range request per changed span; the whole zip never before the click)
   public static final int UPDATE_PREFETCH_MAX_KB = integer("updatePrefetchMaxKb", 16384); // the background fetch stops at this many compressed KB of changed entries (a release apart is ~60 KB)
   public static final boolean DEV_UPDATE_DRIVE = bool("devUpdateDrive", false); // dev rig: the menu opens the update dialog, presses Update now and Restart game; the restarted process logs its timing and quits (pzopt.Updater.drive)
   public static final boolean DEV_UNINSTALL_DRIVE = bool("devUninstallDrive", false); // dev rig: the main menu opens Options > Optimizations, presses Uninstall PZ Optimization and Yes (harness/uninstall-e2e.sh)
   public static final boolean DEV_UPDATE_OFFER = bool("devUpdateOffer", false); // dev: offer the newest release for this revision whatever this build is (menu item / dialog / install checks)
   public static final boolean TRANSLUCENT_CACHE = bool("translucentCache", false);
   public static final int HOTSAVE_INTERVAL_SEC = integer("hotsaveIntervalSec", 30);
   public static final boolean HOTSAVE_STAGED = bool("hotsaveStaged", false);
   public static final boolean PERSISTENT_VBO = bool("persistentVbo", true);
   public static final boolean PERSISTENT_VBO_FRAME_FENCE = bool("persistentVboFrameFence", false); // diagnostic: also wait for the fence of the frame the buffer was drawn in (did not affect the black squares, 2026-09-20)
   public static final int PERSISTENT_VBO_FRAME_LAG = integer("persistentVboFrameLag", 0); // diagnostic: wait for the fence of the unmap frame + N
   public static final int PERSISTENT_VBO_DELAY_US = integer("persistentVboDelayUs", 0); // diagnostic: CPU-only delay per persistent map (timing vs GPU race)
   /**
    * FliesSound re-runs its corpse-flies update for the 3x3 chunks around the player whenever any chunk loads (every few
    * frames while driving); for a chunk whose flies square did not move it cleared and set the same square's flag, and
    * each toggle dirtied the chunk level (object remove + add): an immediate re-bake next to the player every few frames.
    * The clear is skipped when the square stays the same; the flag ends the same, nothing reads it in between.
    */
   public static final boolean FLIES_TOGGLE_FIX = bool("fliesToggleFix", true);
   public static final boolean COMPOSITE_SHADER_RUN = bool("compositeShaderRun", false); // chunk-level textures are composited with one chunk-shader run, not a start / end per chunk (FBORenderCell.pzoptCompositeChunks)
   // GL 4.3-4.6 API pass (2026-11-17, docs/findings-gl-modern-2026-11-17.md, pzopt.GlModern): measured keys, off by default
   public static final boolean COMPOSITE_MASKED = bool("compositeMasked", false); // the chunk-level composite as compositeMdi's multi-draws of 16 textures that drop every fragment of an empty 32 x 32-texel cell before the two fetches (pzopt.Cull's masks, made on the GPU after each bake; a texture without a current mask draws whole): drive composite 890 -> 700 us GPU at 5K (2026-12-21)
   public static final int COMPOSITE_MASK_BUDGET = integer("compositeMaskBudget", 4); // compositeMasked / compositeCull / compositeMesh: at most this many chunk textures get a new mask a frame (~35 us each at 1024^2); the others wait, drawn whole meanwhile; 0 = all
   public static final boolean COMPOSITE_MASK_COMPUTE = bool("compositeMaskCompute", false); // compositeMasked's masks: the per-texture reduction as a compute dispatch (64 threads a 128 x 128 stage cell, shared-memory atomics, an SSBO stage) instead of the 128^2-fragment loop; the same mask bits (2026-12-21)
   public static final boolean COMPOSITE_MASK_LATE = bool("compositeMaskLate", false); // compositeMasked's masks: made before the swap (used from the next frame's composite; a texture baked this frame draws whole) instead of right ahead of the composite (2026-12-21)
   public static final String DEV_MASK_CYCLE = string("devMaskCycle", ""); // dev: the mask pass modes cycled in one run, e.g. "frag,comp,fraglate,complate" (GPU sections cullmask.<mode>), every devMaskPeriod frames
   public static final boolean DEV_MASK_CHECK = bool("devMaskCheck", false); // dev: every compute mask also made by the fragment pair and both read back (synchronous) and compared; logged as "cull: mask check"
   public static final int DEV_MASK_PERIOD = integer("devMaskPeriod", 60); // dev: frames per devMaskCycle entry
   public static final boolean COMPOSITE_MESH = bool("compositeMesh", false); // the chunk-level composite draws each texture as rectangles over its non-empty texel cells (pzopt.CompositeMesh: covers of pzopt.Cull's masks made on the GPU after each bake) inside compositeMdi's multi-draws, instead of the full quad
   public static final String DEV_MESH_DIFF = string("devMeshDiff", ""); // dev: x:y:w:h, with devMdiCycle (stock first): every presented frame's crop against the last "stock" frame, per variant, logged every 5 s (still scenes; pzopt.CompositeMesh)
   public static final boolean COMPOSITE_MDI = bool("compositeMdi", true); // the chunk-level composite as glMultiDrawArraysIndirect batches of 16 textures (one program, per-draw records in an SSBO) instead of a shader start, binds and a draw per chunk level
   public static final boolean GL_DSA = bool("glDsa", false); // direct state access where the render thread binds a buffer only to edit it: the vision-cone polygon upload (own VAO, glNamedBufferSubData)
   public static final int DEV_GL_ALTERNATE = integer("devGlAlternate", 0); // dev: ms; compositeMdi / glDsa (devGlAlternateKeys) off and on every period (ABBA) within one run; GPU sections get .on / .off
   public static final int DEV_MDI_K = integer("devMdiK", 16); // dev: textures per multi-draw call of compositeMdi (1 = no switch in the shader: isolates its cost)
   public static final boolean DEV_MDI_DIRECT = bool("devMdiDirect", false); // dev: compositeMdi's batches through glMultiDrawArrays instead of glMultiDrawArraysIndirect
   public static final boolean DEV_MDI_NO_SAMPLER = bool("devMdiNoSampler", false); // dev: compositeMdi samples the colour with the textures' own state (no sampler objects)
   public static final boolean DEV_MDI_MASK = bool("devMdiMask", false); // dev (mc-integ 2026-12-05): compositeMdi's multi-draws also drop every fragment of an empty pzopt.Cull mask cell before the fetches (compositeCull=mdisc's discard inside the MDI path; needs compositeCull set so the masks are made; k16 textureGrad form only; not dual-checked)
   public static final boolean DEV_MDI_FS_FLAT = bool("devMdiFsFlat", false); // dev: compositeMdi's fragment shader reads no texture (cost split; wrong picture)
   public static final String DEV_GL_ALTERNATE_KEYS = string("devGlAlternateKeys", "compositeMdi,glDsa");
   // Minecraft-mod techniques pass, package cull (2026-12-05, docs/findings-mc-cull-2026-12-05.md, pzopt.Cull): off by default
   public static final String COMPOSITE_CULL = string("compositeCull", ""); // the chunk-level composite through pzopt.Cull: tokens joined by + (plain, cells, rows, rev, consz, pre, disc, flat, census); empty = the stock path
   public static final int DEV_CULL_ALTERNATE = integer("devCullAlternate", 0); // dev: frames; the devCullCycle entries rotate every N frames within one run (GPU section composite.<entry>)
   public static final String DEV_CULL_CYCLE = string("devCullCycle", ""); // dev: comma-separated compositeCull entries for devCullAlternate ("stock" = the game's own path)
   public static final String DEV_CULL_DIFF = string("devCullDiff", ""); // dev: x:y:w:h; the presented crop of every devCullCycle entry compared with the last frame of the first entry (pzopt-cull.out D lines)
   public static final boolean DEV_CULL_BAKE_CENSUS = bool("devCullBakeCensus", false); // dev: per bake (4 a second), the sprites that later sprites of the same bake cover completely, painter's order (pzopt-cull.out B lines)
   public static final String DEV_MDI_CYCLE = string("devMdiCycle", ""); // dev: with devGlAlternate, compositeMdi variants one per period in this order (off = the stock composite; k16, k16i, k1, k1ns, fs120, flat, color, nofd, k16d: GlModern.VARIANT_NAMES); GPU sections get .<variant>
   // The Minecraft-mod techniques pass, package draws (2026-12-05, docs/findings-mc-draws-2026-12-05.md): all off by default
   public static final boolean GL_NO_ERROR = bool("glNoError", false); // Sodium's no-error context: GLFW_CONTEXT_NO_ERROR at window creation (KHR_no_error; the driver may skip its error checks; never in a debug launch; the stock context when the window cannot be made with it). pzopt.GlContext
   public static final boolean RING_SHARED_INDEX = bool("ringSharedIndex", false); // the sprite ring buffer draws through one static index buffer (0,1,2, 0,2,3 a quad; a flipped-diagonal quad writes its vertices rotated) instead of mapping and writing six indices a quad every frame (pzopt.RingIndex)
   public static final boolean PROGRAM_CACHE = bool("programCache", false); // Iris's program cache: linked programs (the game's ShaderProgram and pzopt.Shaders) kept as glProgramBinary blobs under <cache>/pzopt/programs, keyed by the final sources + attribute bindings + driver string; a hit skips the compiles and the link (pzopt.ProgramCache)
   public static final boolean SHADER_PARALLEL_COMPILE = bool("shaderParallelCompile", false); // KHR_parallel_shader_compile: the driver's compiler threads at their maximum and a program's units all submitted before the first status query (pzopt.ProgramCache)
   public static final boolean DEV_GL_CENSUS = bool("devGlCensus", false); // dev (Linux x86-64): every GL entry point counted through a counting trampoline in LWJGL's function table, the bind / use / enable / uniform calls also checked for "same value again" (libffi hooks: slow, census runs only); console line "gl census" every 5 s (pzopt.GlCensus)
   public static final int DEV_RING_PAD = integer("devRingPad", 0); // dev: extra floats written after every sprite ring vertex (stride 36 + 4n bytes; 9 = twice the bytes): the measured price of vertex bytes, i.e. the bound of what a packed format can return
   public static final boolean DEV_RING_SPLIT = bool("devRingSplit", false); // dev: every sprite ring quad its own draw (no state change between them): the measured price of one more draw, i.e. the bound of what merging draws can return (pzopt.RingIndex)
   public static final String DEV_GL_REPEAT = string("devGlRepeat", ""); // dev (Linux x86-64): these GL state setters (integer arguments) are called twice with the same arguments on the render thread (alternated with devGlAlternateKeys=devGlRepeat): the measured price of redundant state calls, the bound of eliding them (pzopt.GlCensus)
   public static final String DEV_RING_CYCLE = string("devRingCycle", ""); // dev: with devGlAlternate, the render-thread forms one per period in this order: off, shared, pad, split, repeat, uniform, aa (placebo); pzopt-ringab.out phase = form code (pzopt.RingIndex, harness/ringab.py)
   public static final String DEV_PROGRAM_CACHE = string("devProgramCache", ""); // dev: "nostore" = the program cache is read only
   public static final boolean UNIFORM_CACHE = bool("uniformCache", false); // consecutive shader starts of one program skip uniforms that hold their value already (pzopt.UniformCache)
   public static final boolean UPSCALE_NO_GLGET = bool("upscaleNoGlGet", false); // the upscaler resolve takes the bound framebuffer / viewport from the game's records instead of asking the driver (pzopt.Upscaler.savedState)
   public static final boolean DEV_DLSS_STATE_LOG = bool("devDlssStateLog", false); // dev: log the GL framebuffer / viewport the DLSS resolve finds, next to the game's own records
   public static final boolean DEV_INVALIDATE_STACKS = bool("devInvalidateStacks", false); // dev: log the stacks behind object add / remove chunk invalidations (pzopt.DevStacks)
   /** Mipmap levels built after a chunk-level bake (GL_TEXTURE_MAX_LEVEL; pzopt.BakeMips); 0 = stock (the whole chain). */
   public static final int BAKE_MIP_LEVELS = Math.max(0, integer("bakeMipLevels", 3));
   /**
    * A chunk level the occlusion pass hides (no rendered square: behind a building) keeps its texture and its dirt instead
    * of clearing the dirt and freeing the texture; back in view it shows at once when nothing changed, else it re-bakes
    * through the normal path. Stock re-made it from scratch every time it came back, outside every bake budget (driving
    * past buildings in Rosewood: ~800 re-creations per 30 s). Textures of hidden levels stay allocated meanwhile.
    */
   public static final boolean OCCLUSION_RETAIN = bool("occlusionRetain", false);
   /** One per-frame budget for every chunk-level bake, granted by class and distance (pzopt.BakeScheduler); replaces the per-kind budgets. */
   public static final boolean BAKE_SCHEDULER = bool("bakeScheduler", true);
   /**
    * The rendered-squares count of every on-screen chunk level, recounted whenever the occlusion grid changes (every few
    * frames while driving, all levels in that frame), is counted on the FrameBatch workers right after the grid is built
    * instead of level by level on the game thread (FBORenderCell.pzoptPrecountRenderedSquares).
    */
   public static final boolean OCCLUSION_COUNT_PARALLEL = bool("occlusionCountParallel", true);
   /** LightingJNI.update lights at most this many never-lit chunks a pass, nearest first; the rest wait a pass (0 = all, stock). */
   public static final int LIGHTING_NEW_CHUNK_BUDGET = Math.max(0, integer("lightingNewChunkBudget", 1));
   /** lightingNewChunkBudget: with more never-lit chunks waiting than this (a world load, a teleport) every one is lit at once, as stock. */
   public static final int LIGHTING_NEW_CHUNK_BACKLOG = Math.max(1, integer("lightingNewChunkBacklog", 8));
   /** RoomDef.isKidsRoom answers kept per room through one trashed-house pass on chunk load (pzopt.KidsRoom; exact: the pass changes no kids-room tile). */
   public static final boolean KIDS_ROOM_MEMO = bool("kidsRoomMemo", true);
   public static final boolean DEV_KIDS_ROOM_CHECK = bool("devKidsRoomCheck", false); // dev: rescan every memo hit and count disagreements
   public static final boolean DEV_OCCLUSION_COUNT_CHECK = bool("devOcclusionCountCheck", false); // dev: renderOneLevel also counts on the game thread and counts disagreements with the worker count
   /** bakeScheduler: bakes granted a frame (object / tree changes to an existing texture always go on top). */
   public static final int BAKE_FRAME_BUDGET = Math.max(1, integer("bakeFrameBudget", 8));
   /** bakeScheduler: the budget follows the last frame's cost (pzopt.BakeScheduler.budget) between bakeFrameBudgetMin and bakeFrameBudget. */
   public static final boolean BAKE_BUDGET_ADAPTIVE = bool("bakeBudgetAdaptive", true);
   public static final int BAKE_FRAME_BUDGET_MIN = Math.max(1, integer("bakeFrameBudgetMin", 2));
   public static final int BAKE_BUDGET_HIGH_PCT = Math.max(10, Math.min(200, integer("bakeBudgetHighPct", 90))); // bakeBudgetAdaptive: halve above this share of the interval
   public static final int BAKE_BUDGET_LOW_PCT = Math.max(5, Math.min(150, integer("bakeBudgetLowPct", 60))); // bakeBudgetAdaptive: grow below it
   /**
    * bakeScheduler: the normal tier grants only the least rate that meets every waiting level's longest wait (earliest
    * deadline first with a demand bound: the most over d of ceil(levels due within d frames / d)), under the adaptive budget,
    * so a backlog drains evenly instead of in budget-sized bursts after fast frames.
    */
   /** bakeScheduler: a step that used more than this share (%) of its interval before the bakes are planned grants no normal-tier bake (0 = off). */
   public static final int BAKE_DEADLINE_PCT = Math.max(0, integer("bakeDeadlinePct", 0));
   public static final int BAKE_TIME_GUARD_PCT = Math.max(0, integer("bakeTimeGuardPct", 0)); // bakeScheduler at a frame cap: once the step used this share of its interval, arrival / strong / redraw / light bakes wait for the next frame (0 = off; measured 2026-10-05 at 55: 118 -> 88 fps on Louisville, the deferred levels cost more than the bakes)
   public static final boolean BAKE_SMOOTH = bool("bakeSmooth", false);
   public static final int BAKE_SMOOTH_MIN = Math.max(0, integer("bakeSmoothMin", 1)); // bakeSmooth: normal-tier bakes granted a frame at least (when any wait)
   /** bakeScheduler: a chunk's seam re-bake after a neighbour loads is urgent only for a south / east neighbour (the squares SeamFix2 reads). */
   public static final boolean SEAM_DIRECTIONS = bool("seamDirections", false);
   /** bakeScheduler: the occlusion rebuild looks only at the levels granted this frame, not every waiting one. */
   public static final boolean OCCLUSION_GRANTED_ONLY = bool("occlusionGrantedOnly", true);
   /** bakeScheduler: never-textured levels granted a frame on top of the budget (0 = they queue with the rest). */
   public static final int BAKE_ARRIVAL_QUOTA = Math.max(0, integer("bakeArrivalQuota", 4));
   /** bakeScheduler: the most bakes a frame when levels past their longest wait are pending. */
   public static final int BAKE_FRAME_BUDGET_HARD = Math.max(1, integer("bakeFrameBudgetHard", 12));
   public static final boolean BAKE_NO_SYNC = bool("bakeNoSync", true); // the bake passes on the render thread (chunk AO in and after the bakes, sway attributes) never ask the driver for state or names: the framebuffer from TextureFBO's record, a bake's viewport from its texture size, AO jobs after the bakes leave the viewport to a stock glDoStartFrame, names from pzopt.GlNames' pools, the AO occlusion queries read after the swap. Each such call inside a bake made the render thread wait for NVIDIA's driver thread to work off every queued bake draw (single baked levels of 10-35 ms on the Louisville horde, 2026-10-12)
   public static final int DEV_BAKE_NO_SYNC_CHECK = Math.max(0, integer("devBakeNoSyncCheck", 0)); // dev: bakeNoSync, every Nth AO job also asks the driver for the framebuffer and viewport and logs where the recorded ones differ (console "bake no-sync check")
   public static final boolean BAKE_RECORD_PARALLEL = bool("bakeRecordParallel", false); // the draw lists of the frame's granted chunk-level bakes recorded on the frame workers (pzopt.BakeRecord; the tile-record machinery of tileRecordParallel): before the chunk loop the game thread predicts the levels that bake from the scheduler's grants, the workers run their render-info pass and record their floors, plants and objects while the loop runs, and each level's list is spliced at its stock place; what a worker may not draw (corpses, items, snow, blood, other object classes) is drawn by the game thread at its place in the stream
   public static final int BAKE_RECORD_LANES = Math.max(1, integer("bakeRecordLanes", 4)); // bakeRecordParallel: how many frame workers record the bake units at once (the rest stay parked: the chunk loop shares the cores with the game, render and lighting threads and the characters' draw pool)
   public static final boolean BAKE_RECORD_PREWAKE = bool("bakeRecordPrewake", false); // bakeRecordParallel: the recording lanes start when the prediction starts and spin until the units are published (measured worse: the spinning lanes slowed the game thread, the first unit's wait stayed; off)
   public static final boolean BAKE_RECORD_LEAD = bool("bakeRecordLead", true); // bakeRecordParallel: the game thread records the first level itself right after the dispatch (the first level the chunk loop splices; a worker took about as long to wake and record it, and the game thread waited)
   public static final int DEV_BAKE_RECORD_CHECK = Math.max(0, integer("devBakeRecordCheck", 0)); // dev: bakeRecordParallel, every Nth frame each recorded level's stock draw runs first on the game thread, is rolled back, and is compared entry by entry with the spliced list (console "bake record check")
   public static final boolean DEV_BAKE_RECORD_SERIAL = bool("devBakeRecordSerial", false); // dev: bakeRecordParallel, every unit recorded on the game thread at its splice (the machinery and its overhead without workers)
   public static final boolean DEV_BAKE_RECORD_TRACE = bool("devBakeRecordTrace", false); // dev: devBakeRecordCheck, on a checked frame every lazy light refresh and every bake floor / object draw from the prediction to the chunk loop's end is logged with its thread / phase / time; each difference the check finds prints what the recording and the stock re-run read and every refresh of the square, and is classified (pzopt.BakeTrace, gtw-record 2026-12-04)
   public static final int BAKE_CAP_US =Math.max(0, integer("bakeCapUs", 0)); // bakeScheduler: the game-thread time a frame's bakes may take beyond the must class, in us (0 = off): arrivals, overdue and budgeted grants together stop at the number that fits, from the measured cost of a grant (EWMA of the chunk loop's time per grant); at least one a frame. It replaces the overdue tier's own count cap (bakeFrameBudgetHard) as the burst limit
   public static final int DEV_BAKE_HOLD_FRAMES = Math.max(0, integer("devBakeHoldFrames", 0)); // dev: bakeScheduler, frames in blocks of N; every other block grants only the must class (no arrivals, overdue or budget): a within-run A/B of the bakes' cost on the frame (pzopt-bakes.out t rows carry the block, harness/bake-times.py splits by it)
   /** bakeScheduler: longest wait (frames) per class before a level jumps the queue. */
   public static final int BAKE_MAX_WAIT_CUTAWAY = Math.max(0, integer("bakeMaxWaitCutaway", 3));
   public static final int BAKE_LEVEL_CHANGE_RADIUS = integer("bakeLevelChangeRadius", 1); // bakeLevelChangeFrames: only chunks at most this many chunks from the camera character bake at once (-1: all on screen; 1, the 3x3 around the player: as calm as all on the stairs walk, first arrival on a floor 80 ms instead of 170 ms on the flip)
   public static final int BAKE_LEVEL_CHANGE_FRAMES = Math.max(0, integer("bakeLevelChangeFrames", 3)); // bakeScheduler: for this many frames after the camera's level changes (stairs), every cutaway and never-textured level is baked at once, like stock: the new floor appears whole instead of chunk by chunk over ~10 frames (0 = spread as any other cutaway)
   public static final int BAKE_MAX_WAIT_STRONG = Math.max(0, integer("bakeMaxWaitStrong", 6));
   public static final int BAKE_MAX_WAIT_ARRIVAL = Math.max(0, integer("bakeMaxWaitArrival", 8));
   public static final int BAKE_MAX_WAIT_REDRAW = Math.max(0, integer("bakeMaxWaitRedraw", 48));
   public static final int BAKE_MAX_WAIT_LIGHT = Math.max(0, integer("bakeMaxWaitLight", 120));
   /**
    * bakeScheduler: a chunk level re-baked only because of its neighbours or its light settling (a neighbour loaded, a neighbour's
    * trees reach in, light of a chunk that arrived in the last second) keeps its texture this many ms, so the changes of one
    * arriving chunk row land in one bake instead of three or four; the ones due are then drained a few a frame (0 = off).
    */
   public static final int REBAKE_SETTLE_MS = Math.max(0, Math.min(1000, integer("rebakeSettleMs", 0)));
   /** A chunk's seam re-bake after a neighbour loads is queued and released a few a frame (pzopt.SeamSpread) instead of all at once. */
   public static final boolean SEAM_SPREAD = bool("seamSpread", false);
   /** seamSpread: queued chunks released per frame. */
   public static final int SEAM_REBAKE_BUDGET = Math.max(1, integer("seamRebakeBudget", 2));
   /** seamSpread: no release (except overdue ones) in a frame after one that baked this many levels. */
   public static final int SEAM_HEAVY_BAKES = Math.max(1, integer("seamHeavyBakes", 6));
   /** seamSpread: the longest a queued seam re-bake waits (frames). */
   public static final int SEAM_MAX_FRAMES = Math.max(1, integer("seamMaxFrames", 60));
   /** Persistent sprite buffers are fenced per frame instead of per 64 KB batch; a map waits only for a frame not yet known done (GLVertexBufferObject). */
   public static final boolean PERSISTENT_VBO_FRAME_SYNC = bool("persistentVboFrameSync", true);
   /** persistentVboFrameSync: a sprite buffer last drawn this many frames ago is reused without asking the driver (the swap chain caps the frames in flight at 2-3). */
   public static final int PERSISTENT_VBO_TRUST_FRAMES = Math.max(4, integer("persistentVboTrustFrames", 8));
   public static final int PERSISTENT_VBO_SLOTS = integer("persistentVboSlots", 4); // storage slots per sprite buffer object (reuse distance x K)
   public static final boolean PERSISTENT_VBO_COHERENT = bool("persistentVboCoherent", true); // false: MAP_FLUSH_EXPLICIT + glFlushMappedBufferRange at unmap
   public static final boolean PERSISTENT_VBO_FINISH = bool("persistentVboFinish", false); // diagnostic: glFinish before every persistent map (GPU read race check)
   public static final boolean TREES_IN_CHUNK_TEXTURE = bool("treesInChunkTexture", true);
   public static final int[] DEV_TREE_PASS_CYCLE = intList(string("devTreePassCycle", "")); // dev: stencil-tree pass masks cycled every devTreePassAlternate ms (bit 0 outside the cutaway, 1 inside faded, 2 inside outline); GPU section translucent.m<mask>
   public static final int DEV_TREE_PASS_ALTERNATE = integer("devTreePassAlternate", 500);
   public static final boolean FIRE_IGNITE_GUARD = bool("fireIgniteGuard", false); // a zombie on a burning square (or losing its fire lamp) is updated on the game thread, not in entityUpdateParallel's batch: SetOnFire touches the game's unsynchronised burning list, its sounds and the lamp list
   public static final int FIRE_LAMP_SHARE = Math.max(0, Math.min(4, integer("fireLampShare", 0))); // single player: burning characters share their lamps (pzopt.FireLamps): 0 = stock (one each), 1 = one per square (same picture), 2-4 = one within 1-3 squares (the light stands up to that far from the character; behaviour change)
   public static final boolean DRIVE_TREE_CUTAWAY = bool("driveTreeCutaway", false); // 42.21: in a vehicle counts as aiming in FBORenderCell.isTranslucentTree (every tree in the cutaway square turns see-through); false (default, maintainer 2026-10-03) = 42.20's rule
   public static final boolean DEV_XXL_VEHICLE_FADE = bool("devXxlVehicleFade", true); // dev A/B: false = no XXL tree fade while driving (pzopt.XxlTreeFade)
   public static final boolean DEV_XXL_TREE_LOG = bool("devXxlTreeLog", false); // dev: every 10 s, how many XXL trees 42.21's cutaway rules made see-through (pzopt.XxlTreeFade)
   // default false since 2026-10-01: baked glass writes the window's depth into the chunk texture, so a zombie
   // standing outside a window was hidden behind its own pane (Workshop reports "zombies not visible at windows",
   // also glass doors); stock draws windows per frame with depth writes off. It measured no gain (runs windows-1)
   public static final boolean WINDOWS_IN_CHUNK_TEXTURE = bool("windowsInChunkTexture", false);
   public static final boolean TRANSLUCENT_TILES_IN_CHUNK_TEXTURE = bool("translucentTilesInChunkTexture", true);
   public static final boolean GLASS_TILES_PER_FRAME = bool("glassTilesPerFrame", true); // Translucent glass tiles stay per frame: baked, their pane hid the characters behind it (2026-10-01)
   public static final boolean FLOOR_DECALS_PER_FRAME = bool("floorDecalsPerFrame", true); // Translucent tiles lying on the floor stay per frame: baked, a manhole cover z-fought with the puddle drawn over it (2026-10-05)
   public static final boolean FLOOR_DECALS_DRY = bool("floorDecalsDry", false); // floorDecalsPerFrame only while the game draws puddles: in dry weather the floor decals bake (pzopt.FloorDecals.weather, 2026-12-11, off until a run measured it)
   public static final boolean DEV_BAKE_SIG = bool("devBakeSig", false); // dev: per chunk bake, dirty squares by kind of light change and how much of the draw list differs from the texture's previous bake (pzopt.BakeSig)
   public static final boolean TRANSLUCENT_GRIDS_PER_FRAME = bool("translucentGridsPerFrame", true); // Translucent pieces of a multi-square sprite grid stay per frame: baked, the ground showed through picnic tables / shelves / rugs along their seams (2026-10-25)
   public static final boolean FOG_TILES_PER_FRAME = bool("fogTilesPerFrame", true); // Translucent tiles stay per frame while there is fog: baked, poles and wires wrote their depth and the fog left them black and sharp (pzopt.FogTiles, 2026-12-23)
   public static final boolean TRANSLUCENT_LIGHTS_PER_FRAME = bool("translucentLightsPerFrame", true); // translucent light fixtures with a lit sprite stay per frame (gas canopy lights through the roof, 2026-09-28)
   public static final float CURTAIN_DEPTH_NUDGE = Math.max(0, integer("curtainDepthNudgePct", 5)) / 100.0F; // tiles; issue #4
   public static final int BAKE_BUDGET = integer("bakeBudget", 8);
   public static final int LIGHTING_BUDGET = integer("lightingBudget", 8);
   public static final int LIGHTING_REBAKE_MS = integer("lightingRebakeMs", 250);
   public static final int REBAKE_BUDGET = integer("rebakeBudget", 4);
   public static final int REBAKE_MAX_FRAMES = Math.max(1, integer("rebakeMaxFrames", 3));
   public static final int LIGHTING_REBAKE_BUDGET = Math.max(1, integer("lightingRebakeBudget", 8)); // lighting-only (flag 32) re-bakes started per frame once rebakeBudget applies
   public static final int LIGHTING_REBAKE_MAX_FRAMES = Math.max(1, integer("lightingRebakeMaxFrames", 30)); // longest hold of a lighting-only re-bake
   // zoom smoothness (2026-09-22): chunk-level textures that leave the screen when the camera zooms in are kept while
   // the chunk stays inside the screen rectangle of the widest zoom (high-res ones: of the widest zoom below 0.75)
   // instead of being freed, so zooming back out re-uses them; a kept texture returning to the screen is re-baked under
   // its own per-frame budget and shown as it was meanwhile; a level whose texture at the new scale (the 0.75 crossing)
   // is still to be baked shows its other-scale texture instead of nothing
   public static final boolean ZOOM_RETAIN = bool("zoomRetain", true);
   public static final int ZOOM_REBAKE_BUDGET = Math.max(1, integer("zoomRebakeBudget", 12)); // most chunk-level bakes a zoom change may start per frame (returned textures and, during a flood, new ones); the plan adapts below it
   public static final float ZOOM_FRAME_MS = Math.max(1.0F, integer("zoomFrameMs", 10)); // game-thread frame length above which the per-frame count halves (grows back under 3/4 of it)
   public static final boolean ZOOM_PLACEHOLDER = bool("zoomPlaceholder", true); // other-scale texture while the new scale bakes
   // far-chunk level of detail (2026-11-28, pzopt.FarLod; ported to 42.23 on 2026-12-05, mc-lod): a chunk level baked while
   // zoomed out past farLodZoomPct / 100 gets textures of half the side (a quarter of the fill, mip build and memory; still
   // >= 1 texel a screen pixel); off while a pass that reads chunk textures at texel resolution is on (FarLod.blocked)
   public static final boolean FAR_LOD = bool("farLod", false);
   public static final int FAR_LOD_ZOOM_PCT = Math.max(50, integer("farLodZoomPct", 200)); // zoom x 100 from which the half-size textures bake (each further halving at twice it)
   public static final int FAR_LOD_MAX_SHIFT = Math.max(0, Math.min(3, integer("farLodMaxShift", 1))); // most halvings of the texture side
   public static final boolean FAR_LOD_CONVERT = bool("farLodConvert", false); // zooming out past the threshold also re-bakes the full-size textures reduced (scheduler redraw class): their memory back without waiting for their own next bake
   public static final int FAR_LOD_MAKE_PER_FRAME = Math.max(1, integer("farLodMakePerFrame", 2)); // new texture sets a frame (allocation + first touch, ~1 ms of GPU each at 1024); conversions past it wait (the texture keeps its size meanwhile); also the destroys a frame
   public static final boolean FAR_LOD_LOD_BIAS = bool("farLodLodBias", true); // a reduced bake samples the tiles' mip level it would at full size (texture-unit LOD bias): without it the floor overlays' depth maps (road markings, grass blends) lose the depth test
   public static final boolean FAR_LOD_TEXEL_CENTRE = bool("farLodTexelCentre", true); // a reduced bake's projection moved half a nominal unit so its texel centres fall on tile texel centres (the depth maps read unblended: road markings keep their depth test)
   public static final int FAR_LOD_POOL_MAX = Math.max(0, integer("farLodPoolMax", 16)); // idle texture sets kept per size; the rest are destroyed (their memory back)
   public static final int DEV_FAR_LOD_ALTERNATE = Math.max(0, integer("devFarLodAlternate", 0)); // dev: ms; the reduced size on and off every period (no re-bakes forced at the switch); bake GPU sections get .lod for reduced textures
   // the finished chunk pictures at half size while zoomed out (2026-12-27, pzopt.FarLod, docs/override-edits.md "chunkShrink"):
   // every bake still draws at full size, into a target all pictures share, and the picture keeps only that target's halved copy: the
   // mip levels the composite reads from zoom 2 on. Off while a pass that reads chunk textures at texel resolution is on
   public static final boolean CHUNK_SHRINK = bool("chunkShrink", false);
   public static final String CHUNK_SHRINK_DEPTH = string("chunkShrinkDepth", "half").trim().toLowerCase(java.util.Locale.ROOT); // full: the depth keeps its size (the picture is exact); half: one of each four depth texels
   public static final int CHUNK_SHRINK_PER_FRAME = Math.max(1, integer("chunkShrinkPerFrame", 4)); // new small texture sets a frame at most, and unused sets freed a frame
   public static final int CHUNK_SHRINK_GROW_PER_FRAME = Math.max(1, integer("chunkShrinkGrowPerFrame", 3)); // zooming in under 2: small pictures waiting for their full-size bake at once, nearest first (3: ~4 ms frames for 0.3 s; 8: ~9 ms, no sooner sharp)
   public static final int CHUNK_SHRINK_POOL = Math.max(0, integer("chunkShrinkPool", 24)); // unused texture sets kept per size
   public static final boolean DEV_CHUNK_SHRINK_BLIT = bool("devChunkShrinkBlit", false); // dev: a picture halved with framebuffer blits instead of one draw
   public static final int DEV_CHUNK_SHRINK_ALTERNATE = Math.max(0, integer("devChunkShrinkAlternate", 0)); // dev: every N frames the composite reads the kept full-size pictures instead (no memory comes back); GPU section composite.full; devCapture stamps the side
   // level-of-detail census (2026-12-05, mc-lod, pzopt.LodCensus): per sample the on-screen chunk-level textures, their texels
   // against the screen pixels they cover, the live texture memory, and the holes (a level on screen without a texture, a
   // chunk in view that is not loaded, a chunk in view outside the chunk grid) into ~/Zomboid/pzopt-lod.out (harness/lod.py)
   public static final boolean DEV_LOD_CENSUS = bool("devLodCensus", false);
   public static final int DEV_LOD_CENSUS_MS = Math.max(20, integer("devLodCensusMs", 100)); // dev: the census' sample period
   // persistent impostors (2026-12-05, mc-lod, pzopt.Lod; Voxy's LoDs kept on disk): every finished chunk-level bake leaves a
   // lodImpostorPx copy of the pair (a mip level of its texture, one GPU copy), kept per save on disk (pzopt/lod/<save>/,
   // bounded) and drawn under the composite where the real texture is missing (not baked yet, lighting never done, not loaded)
   public static final boolean LOD_IMPOSTORS = bool("lodImpostors", false);
   public static final int LOD_IMPOSTOR_PX = Integer.highestOneBit(Math.max(32, Math.min(512, integer("lodImpostorPx", 256)))); // texels a side (a mip level of the 1024 chunk texture: 256 = level 2)
   public static final int LOD_MEM_MAX = Math.max(16, integer("lodMemMax", 512)); // impostor textures kept in memory (256 KiB each at 256 px), least recently drawn evicted
   public static final int LOD_CAPTURE_PER_FRAME = Math.max(1, integer("lodCapturePerFrame", 8)); // impostor copies a frame (the rest wait for the pair's next bake)
   public static final int LOD_LOADS_IN_FLIGHT = Math.max(1, integer("lodLoadsInFlight", 16)); // disk reads queued at once
   public static final boolean LOD_DISK = bool("lodDisk", true); // the impostors written to and read from the save's disk store
   public static final int LOD_DISK_MB = Math.max(1, integer("lodDiskMb", 1024)); // the store's cap over every save (oldest logs, other saves' first, deleted past it; ~75 KiB a level pair at 256 px)
   public static final int LOD_WRITE_DELAY_MS = Math.max(0, integer("lodWriteDelayMs", 3000)); // a pair's disk write waits until its captures stop for this long (at most 4x it): an arriving chunk's bakes become one write
   public static final int LOD_WRITES_PER_FRAME = Math.max(1, integer("lodWritesPerFrame", 4)); // read-backs for the disk queued a frame
   public static final boolean LOD_RELIGHT = bool("lodRelight", true); // an impostor's colour scaled by the ambient light of now over that of its capture
   public static final boolean LOD_BEYOND = bool("lodBeyond", false); // with lodImpostors: chunks in view outside the loaded chunk grid get their impostor from disk (C2ME's no-tick view distance; what the player saw there last)
   public static final boolean DEV_LOD_COLD = bool("devLodCold", false); // dev: the save's impostor store emptied when it opens (a cold run)
   // zoom motion (2026-09-22, pzopt.ZoomEase): a manual zoom change takes zoomEaseMs of wall-clock time along a cubic Bézier
   // (stock: 0.03 per frame and a snap, 8 frames whatever the frame rate); 0 = the stock step
   public static final int ZOOM_EASE_MS = Math.max(0, integer("zoomEaseMs", 300));
   public static final String ZOOM_EASE = string("zoomEase", "0.25,0.1,0.25,1.0"); // Bézier control points x1,y1,x2,y2 (CSS "ease")
   public static final int LIGHTING_STRONG_DELTA = Math.max(1, integer("lightingStrongDelta", 6)); // a square's light moved by this much (0-255, summed since the level's last bake): the level re-bakes now instead of being held (pzopt.LightDirt)
   public static final int LIGHTING_STRONG_BUDGET = Math.max(0, integer("lightingStrongBudget", 8)); // strong levels that re-bake at once per frame; the rest take the holds (0 = unlimited, the 2026-09-21 behaviour: turning marks ~every exterior level strong, 10.8 fps in downtown Louisville)
   public static final float LIGHTING_STRONG_FRAME_MS = Math.max(0, integer("lightingStrongFrameMs", 9)); // 9 by default since 2026-10-15 (maintainer, timing only; f8-resid lock set); game-thread frame step above which the strong re-bake budget halves for the next frame (grows back under 3/4 of it); 0 = fixed budget. Breaks the slow-frame -> more strong marks -> more bakes -> slower frame loop of downtown Louisville (FBORenderCell.pzoptStrongBudget)
   public static final float LIGHTING_GLOBAL_DELTA = Math.max(0, integer("lightingGlobalDeltaPct", 2)) / 100.0F; // a per-frame move of the global light (colour, ambient, night, sky) past this is a flash or dusk: the spread applies for lightingRebakeMaxFrames
   public static final boolean LIGHTING_FLUSH = bool("lightingFlush", true); // drain the lightingBudget queue before a lighting pass rewrites the dirty bits (false = the 2026-09-21 morning behaviour, for A/Bs)
   public static final int LIGHT_SWITCH_CHECK_FRAMES = integer("lightSwitchCheckFrames", 15);
   public static final int DEV_REDRAW_FRAME = integer("devRedrawFrame", 0);
   public static final boolean DEV_WORLD_SOUND_TIMING = bool("devWorldSoundTiming", false); // dev: per-section nanoTime totals of WorldSoundManager.addSound (pzoptTiming())
   public static final String DEV_HEAP_CENSUS = string("devHeapCensus", ""); // dev (mc-ferrite): route points (preworld,worldready,routestart,routeend or all) at which pzopt.HeapCensus writes pzopt-heap-<point>.out (memory pools after a full GC, world counts, class histogram) and pzopt-heapfields-<point>.out; forces a full GC, never in a timed run
   // longrun (2026-12-11): long sessions, boot
   public static final boolean DEV_LIGHT_TABLES_LOG = bool("devLightTablesLog", false); // dev, pzopt.LightPages: every 5 s in the console how much of the lighting library's tables is in memory
   public static final boolean LIGHT_TABLES_TRIM = bool("lightTablesTrim", true); // pzopt.LightPages (2026-12-25, Linux): the lighting library's result tables (64 levels, twice, 1,044 MB a player, zero-filled at world load) give the pages that hold only zeros back to the system right after they are made; false = the game's own, for an A/B
   public static final boolean WORLD_EXIT_CLEAN = bool("worldExitClean", true); // pzopt.WorldExit: quitting a game to the menu drops what pzopt kept for that world (the AO / sun-shadow terms of its destroyed chunk textures, ~0.66 MB of video memory each, were kept until 8,192 of them); false = keep them, for an A/B
   public static final int DEV_LEAK_CENSUS = Math.max(0, integer("devLeakCensus", 0)); // dev: seconds between lines of pzopt-leak.out (pzopt.LeakCensus: heap after the last GC, resident memory, direct buffers, the sizes of every suspect collection); 0 = off
   public static final String DEV_LEAK_WATCH = string("devLeakWatch", ""); // dev: more fields for it, comma-separated (zombie.X.staticField.field or pzopt.X.staticField)
   public static final boolean BOOT_SPECS_ASYNC = bool("bootSpecsAsync", false); // the console's "System specs" block on its own thread: on Linux it runs lspci twice (0.44 s of the main thread at every boot)
   public static final boolean BOOT_PARSE_ASYNC = bool("bootParseAsync", false); // pzopt.BootParse: tileGeometry / tileDepthTextureAssignments / seams / seating .txt parsed on a thread while the item scripts load
   public static final String DEV_HEAP_DUMP = string("devHeapDump", ""); // dev (mc-ferrite): <point>=<absolute path>: a live-object heap dump at that route point (several GB)
   // mc-ferrite (2026-12-05, FerriteCore's ideas: share identical immutable data), all off by default
   public static final boolean FERRITE_KEYFRAME_SHARE = bool("ferriteKeyframeShare", false); // mc-ferrite: freshly imported animation clips share bit-identical keyframe position / rotation / scale vectors within a file (pzopt.KeyframeShare); clips read from pzopt.AnimClipCache always do (pzopt.AnimClipFormat, 2026-12-25); the clips are read-only after load
   public static final boolean FERRITE_SLOT_KEYS = bool("ferriteSlotKeys", false); // mc-ferrite: an animation variable slot's lower-cased key is one shared String per text instead of a copy per character (AnimationVariableSlot override, pzopt.StringShare)
   public static final boolean DEV_PROFILE_LOG_OFF = bool("devProfileLogOff", false); // dev: harness runs sample the game-thread stack only while the overlay is shown (baseline for the overlay cost)
   public static final boolean DEV_CUTAWAY_LOG = bool("devCutawayLog", false); // dev: roof hide/show decisions per frame in the log
   public static final boolean DEV_ZOOM_LOSE_LEVELS = bool("devZoomLoseLevels", false); // dev: zoomRetain A/B, a waiting level that was never prepared stays so and is dropped as occluded (missing roofs, before 2026-12-26)
   public static final boolean DEV_LOST_LEVELS = bool("devLostLevels", false); // dev: on-screen chunk levels that stay clean without a texture, or were baked with square flags that no longer hold, although they have squares to draw (Discord roof report)
   public static final boolean DEV_ZOOM_STALE_FLAGS = bool("devZoomStaleFlags", false); // dev: zoomRetain A/B, a granted level bakes with the square flags of its last preparation (the pre-2026-10-18 behaviour; lateFlagFixes still counted)
   public static final boolean GPU_SECTIONS = bool("gpuSections", false); // measurement only: GPU time per frame section in the log
   public static final boolean DEV_WEATHER_FX_OFF = bool("devWeatherFxOff", false); // measurement only: skip the weather FX pass
   public static final boolean TREE_BAKE_DIRECT = bool("treeBakeDirect", true);
   public static final int TREE_BAKE_MAX_CHUNKS_PER_SEC = integer("treeBakeMaxChunksPerSec", 0); // 0 = always bake (pzopt.ChunkRate)
   public static final boolean TREE_BAKE_PASS = bool("treeBakePass", true); // issue #5: pzopt.TreeBake draws the baked trees
   public static final boolean CUTAWAY_FAST = bool("cutawayFast", true);
   public static final int CUTAWAY_RADIUS = integer("cutawayRadius", 6);
   public static final int GRID_STACK_INTERVAL = integer("gridStackInterval", 8);
   public static final boolean WEATHER_MASK_IDLE_SKIP = bool("weatherMaskIdleSkip", true);
   public static final boolean SLACK_WORK = bool("slackWork", true); // on by default since 2026-10-14 (maintainer): at a frame cap, deferred game-thread jobs (far loot rolls, far zombie spawns, far chunk hand-offs) run in the step's slack before the limiter's park, each while its learned cost fits the time left (pzopt.SlackWork)
   public static final int SLACK_MARGIN_US = Math.max(0, integer("slackMarginUs", 700)); // slackWork: time kept free before the next step
   public static final int SLACK_MAX_WAIT_FRAMES = Math.max(1, integer("slackMaxWaitFrames", 600)); // slackWork: a job that waited this long runs whatever its cost (one a frame)
   public static final boolean GC_SLACK = bool("gcSlack", true); // on by default since 2026-10-14 (maintainer); GC pass 2026-10-14: at a cap, the G1 young collection due within gcSlackFrames frames runs in the step's slack (eden filled with short-lived filler while the learned pause fits), not mid-step (pzopt.GcSlack); timing only
   public static final int GC_SLACK_FRAMES = Math.max(1, integer("gcSlackFrames", 6)); // gcSlack: how many frames ahead of eden's end a collection may be pulled into a frame's slack
   public static final int GC_SLACK_OVER_US = Math.max(0, integer("gcSlackOverUs", 4000)); // gcSlack: how far the learned pause may run past the step's slack (the frame queue's hold absorbs it); a collection due inside the next step runs at once
   public static final int GC_SLACK_EARLY_PCT = Math.max(10, Math.min(100, integer("gcSlackEarlyPct", 40))); // gcSlack (40 by default since 2026-10-14: the Eden pool reads up to ~180 MB above the eden G1 actually collects at, so 60 % came too late): a collection is also due once eden is this full (chunk streaming allocates in bursts the per-step rate cannot foresee)
   public static final boolean GC_SLACK_TARGET_AFTER = bool("gcSlackTargetAfter", true); // gcSlack: eden's next trigger point = the Eden pool's committed size right after a collection (G1's new target), not the usage before the last ones
   public static final boolean GC_SLACK_UNINIT = bool("gcSlackUninit", true); // gcSlack: the filler arrays uninitialised (jdk.internal.misc.Unsafe, exported by the game's launcher), no zeroing
   public static final boolean GC_SLACK_ALTERNATE = bool("gcSlackAlternate", false); // dev, gcSlack: every other collection cycle stays natural (within-run A/B)
   /**
    * gcSlack under frameQueue (f8-pace2 2026-10-15): where the due young collection runs, from its own thread
    * (pzopt.GcSlack.queueLoop) instead of the game thread's slack, where it overlapped the hold's end and delayed the swap (8 of
    * 28 pauses in run pace2-q1). off | swap (right after the render thread's next held swap) | hold (inside a hold that has room
    * for the filler and the pause before its swap: the render thread only waits there, and the game step it delays has its D) |
    * slack (the game thread's slack as before, but only while the render thread's hold has that room).
    */
   public static final String GC_SLACK_QUEUE = string("gcSlackQueue", "slack"); // slack by default with the frame queue since 2026-10-15 (maintainer; runs pace2-q16 / q17: its own pauses 35 / 35 without a late frame)
   /** gcSlackQueue=swap: how long after the held swap the filler may run before it stops short of the collection (us). */
   public static final int GC_SLACK_QUEUE_FILL_US = Math.max(100, integer("gcSlackQueueFillUs", 800));
   public static final boolean GC_SLACK_FIT = bool("gcSlackFit", false); // gcSlack v2 (tail6 2026-10-14, needs frameQueue): a scheduled collection runs only where the filler plus the expected pause (p75 of the last 8 measured) delay no swap of the frame queue and drop no limiter slot (pzopt.Pacing.planPause): at a step start, or in the slack right after the render thread's swap (the game thread waits for it); otherwise it waits for a later step until eden is about to run out (urgent). GtAb key gcSlackFit (bit 59) alternates it within a run
   public static final int GC_SLACK_FIT_FALLBACK_MB = Math.max(0, integer("gcSlackFitFallbackMb", 0)); // gcSlackFit: with this little eden left (MB) a collection that found no fitting place takes the slack rule (gcSlack's v1) instead of waiting for a natural, mid-step one (0 = never)
   public static final boolean GC_SLACK_FIT_START = bool("gcSlackFitStart", true); // gcSlackFit: also place collections at a step's start (before its work: the step and the ones after it start late; false = only where the game thread idles)
   public static final int GC_SLACK_FIT_OVER_US = integer("gcSlackFitOverUs", -1); // gcSlackFit, in the slack: how far the filler + pause may run past the step's deadline (-1 = any, within the planner's frame limits)
   public static final int GC_SLACK_FIT_MARGIN_US = Math.max(0, integer("gcSlackFitMarginUs", 500)); // gcSlackFit: room kept before the render thread's next swap
   public static final int GC_SLACK_FILL_CHUNK_KB = Math.max(64, integer("gcSlackFillChunkKb", 256)); // gcSlack: filler array size (KB; capped at a quarter region, never humongous): larger = fewer slow-path allocations before the collection
   public static final boolean HORDE_PALETTE_MISMATCH = bool("hordePaletteMismatch", true); // on by default (maintainer, 2026-10-15; exact: devHordePaletteCheck 228,114 compares, 0 disagreed) hordeBatch (tail6 2026-10-14): the palette-sharing compare as one MemorySegment.mismatch of the two float ranges' raw bytes (same result as the long-by-long compare; LWJGL's memGetLong walks the stack per call until C2 compiles it: the horde's first sight). GtAb key hordePaletteMismatch (bit 60)
   public static final boolean DEV_HORDE_PALETTE_CHECK = bool("devHordePaletteCheck", false); // dev: hordePaletteMismatch, every compare also runs the long-by-long one; console "horde palette check" counts the disagreements
   public static final boolean BAKE_SLACK_CAP = bool("bakeSlackCap", false); // bakeScheduler (tail6 2026-10-14): at a cap, the overdue and budgeted grants stop at the number whose measured cost (EWMA per grant) still fits the step's interval after the time already used and the rest of the step (EWMA of the last steps' time after the plan, less their bakes); at least bakeSlackMin a frame, and a level overdue by 4x its class's longest wait goes regardless (up to bakeFrameBudgetHard). GtAb key bakeSlackCap (bit 58)
   public static final int BAKE_SLACK_MIN = Math.max(0, integer("bakeSlackMin", 2)); // bakeSlackCap: grants a frame the cap never goes under
   public static final int BAKE_SLACK_MARGIN_US = Math.max(0, integer("bakeSlackMarginUs", 700)); // bakeSlackCap: room kept before the step's deadline
   public static final boolean ZOMBIE_SPAWN_SPREAD = bool("zombieSpawnSpread", true); // on by default since 2026-10-15 (maintainer, round 11, timing only); the zombies the native population turns real in one frame are created from a queue under zombieSpawnBudgetUs a frame (ZombiePopulationManager.updateMain): a chunk row next to a horde made dozens of IsoZombies in one frame. They appear a few frames later (an intended edit)
   public static final int ZOMBIE_SPAWN_BUDGET_US = Math.max(0, integer("zombieSpawnBudgetUs", 600));
   public static final int ZOMBIE_SPAWN_DRAIN_FRAMES = Math.max(1, integer("zombieSpawnDrainFrames", 240)); // zombieSpawnSpread: the budget grows so any backlog is created within this many frames (up to zombieSpawnMaxUs a frame)
   public static final int ZOMBIE_SPAWN_MAX_US = Math.max(0, integer("zombieSpawnMaxUs", 1500));
   public static final int ZOMBIE_SPAWN_LOAD_MS = Math.max(0, integer("zombieSpawnLoadMs", 3000)); // zombieSpawnSpread: for this long after the first population update (the load's mass spawn) every queued zombie is created at once, as stock
   public static final int ZOMBIE_SPAWN_MAX_AGE_MS = Math.max(0, integer("zombieSpawnMaxAgeMs", 3000)); // 3000 by default since 2026-10-15 (maintainer, timing only; f9-burst set 4); zombieSpawnSpread: a queued zombie waits at most this long (wall time), so a slow machine's small per-frame budget never thins the horde (the flip / Mac test of 2026-10-06 had half the zombies at route start)
   public static final int ZOMBIE_SPAWN_NEAR = Math.max(0, integer("zombieSpawnNear", 25)); // zombieSpawnSpread: a zombie this close (squares) to a player is created at once, as stock
   public static final int ZOMBIE_SPAWN_MIN = Math.max(1, integer("zombieSpawnMin", 2));
   /**
    * burstGovernor (f8-resid 2026-10-15, timing only, on by default since 2026-10-15, maintainer): in a heavy step (it started more than burstLateUs after its cap
    * slot, or the previous step's work before the hand-off took more than burstWorkPct of the interval) the deferrable
    * per-frame work gets smaller budgets: zombieSpawnSpread's creations zombieSpawnBurstUs (and one zombie at least instead
    * of zombieSpawnMin), zombieModelAddBudgetUs's promotions zombieModelAddBurstUs. Louisville's horde first sight is ~45
    * such steps in a row, ~0.7 ms of spawns and ~0.6 ms of model adds each; the work moves to the lighter steps after.
    */
   public static final boolean GOVERNOR = bool("governor", false); // single player, behaviour change while a rung is on: pzopt.Governor turns on the frame-time trades one by one while the game misses its rate (off-screen zombies less often, the zombie ladder, simulation at 60 Hz, dynamic resolution) and back off when there is room; nothing is saved, the player's own choices win
   public static final int GOVERNOR_FPS = Math.max(0, integer("governorFps", 0)); // governor's target while uncapped (0 = it rests then); capped it is the cap
   public static final boolean BURST_GOVERNOR = bool("burstGovernor", true); // on by default since 2026-10-15 (maintainer, timing only)
   public static final boolean DEV_GT_PHASE_RANDOM = bool("devGtPhaseRandom", false); // dev (f8-resid): devGtAlternate's cycle starts at a random offset, so fixed-time route events split between the phases across runs
   public static final boolean BAKE_BUDGET_GPU = bool("bakeBudgetGpu", true); // on by default since 2026-10-15 (maintainer); f8-resid (timing only): bakeBudgetAdaptive's render-side cost is the submit plus the GPU's time past it (frameQueueGpu's timestamps), so a frame whose GPU ran long (the horde in view) halves the next frames' bake budget
   public static final boolean LOOKUP_MEMO = bool("lookupMemo", true); // on by default since 2026-10-15 (maintainer); f8-resid (exact): pzopt.LookupMemo, exact-string memos in front of FileGuidTable's and AnimationVariableHandlePool's case-insensitive trees (outfit dressing in spawn / model-add bursts)
   public static final boolean DEV_LOOKUP_MEMO_CHECK = bool("devLookupMemoCheck", false); // dev: every lookupMemo hit compared with the tree's answer (log line "lookup memo: ... mismatches N")
   public static final int BURST_LATE_US = Math.max(0, integer("burstLateUs", 1000));
   public static final int BURST_WORK_PCT = Math.max(1, integer("burstWorkPct", 95));
   public static final int ZOMBIE_SPAWN_BURST_US = Math.max(0, integer("zombieSpawnBurstUs", 150));
   public static final int ZOMBIE_SPAWN_AGED_CAP_US = Math.max(0, integer("zombieSpawnAgedCapUs", 600)); // 600 by default since 2026-10-15 (maintainer); zombieSpawnSpread (f9-burst, timing only): the queued zombies past zombieSpawnMaxAgeMs are created under this much time a frame (a heavy step: zombieSpawnBurstUs) instead of all at once, unless they waited 3x zombieSpawnMaxAgeMs (0 = all at once, as before)
   public static final int ZOMBIE_SPAWN_SLACK_BUDGET_US = Math.max(0, integer("zombieSpawnSlackBudgetUs", 1500)); // 1500 by default since 2026-10-15 (maintainer); zombieSpawnSpread (f9-burst, timing only): at a frame cap the in-frame spawn budget is the last step's unused interval less this margin (us), up to zombieSpawnMaxUs, instead of zombieSpawnBudgetUs / the backlog rule; 0 = off
   public static final int ZOMBIE_SPAWN_HEAVY_MIN = Math.max(0, integer("zombieSpawnHeavyMin", 0)); // 0 by default since 2026-10-15 (maintainer); burstGovernor (f9-burst, timing only): the zombies a heavy step creates from the spawn queue at least (1 as before; 0 = none unless aged)
   public static final int ZOMBIE_MODEL_ADD_HEAVY_EVERY = Math.max(0, integer("zombieModelAddHeavyEvery", 4)); // 4 by default since 2026-10-15 (maintainer); burstGovernor (f9-burst, timing only): in a run of heavy steps only every Nth one gives zombies their 3D model (the others none; they stay flat sprites a frame longer); 0 = every heavy step adds within zombieModelAddBurstUs, as before
   public static final int ZOMBIE_MODEL_ADD_BURST_US = Math.max(0, integer("zombieModelAddBurstUs", 150));
   public static final boolean LOOT_DEFER = bool("lootDefer", false); // time-sliced loot: a chunk arriving lootDeferDistance squares or more from every player queues its unexplored containers and they roll under lootDeferBudgetUs a frame (pzopt.LootDefer; single player). A downtown chunk's loot roll was up to 32 ms of one frame. Changes the order of random draws (an intended edit)
   public static final int LOOT_DEFER_DISTANCE = Math.max(0, integer("lootDeferDistance", 20));
   public static final int LOOT_DEFER_BUDGET_US = Math.max(0, integer("lootDeferBudgetUs", 400));
   public static final int CHUNK_HANDOFF_DIVISOR = integer("chunkHandoffDivisor", 8);
   public static final int CHUNK_HANDOFF_PACE_MS = Math.max(0, integer("chunkHandoffPaceMs", 0)); // chunk pass 2026-10-13: queued chunks join the world at a steady rate, the queue's peak (+8) spread over this many ms, instead of within ~10 frames of a row's arrival; 0 = off (pzopt.ChunkPace)
   public static final int CHUNK_HANDOFF_PACE_BACKLOG = Math.max(1, integer("chunkHandoffPaceBacklog", 160)); // chunkHandoffPaceMs: with this many chunks waiting (a load, a teleport, a fast car) the pace is off
   public static final int RENDER_POOL_MAX = Math.max(0, integer("renderPoolMax", 0)); // chunk pass 2026-10-13: the free-object caps of the character render-data pools (ModelSlotRenderData 1,024, ModelInstanceRenderData 4,096, ...) raised to this (0 = stock): a horde's releases past the cap were dropped and re-made with their 60-bone palettes, the largest class G1 copied in the young pauses (pzopt.PoolWarm)
   public static final boolean DEV_POOL_LOG = bool("devPoolLog", false); // dev: every 2 s the squares created and the free sizes of the square / object / render pools (pzopt.PoolWarm)
   public static final boolean CHUNK_HANDOFF_SLACK_WORK = bool("chunkHandoffSlackWork", true); // slackWork: at a cap, queued chunks join the world in the step's slack, one at a time while their learned cost fits (IsoChunkMap.pzoptHandOffChunk)
   public static final boolean CHUNK_HANDOFF_COST_CHUNK = "chunk".equals(string("chunkHandoffCost", "chunk")); // chunk by default (maintainer, 2026-10-15) f8-handoff 2026-10-15, chunkHandoffSlackWork: square (the 2026-10-05 model: a learned cost per square, at least half its decaying peak, learned in the slack only) or chunk (the running mean of a whole hand-off, slack and in-frame ones)
   public static final int CHUNK_HANDOFF_FRAME_BUDGET_US = Math.max(0, integer("chunkHandoffFrameBudgetUs", 1500)); // 1500 by default (maintainer, 2026-10-15) f8-handoff 2026-10-15, at a cap with slackWork: a backlog's in-frame hand-off (queue >= chunkHandoffSlackBacklog) stops once this frame's hand-offs took this long (at least one chunk, at most the stock count), the rest join in the slack; a world-load / teleport backlog (chunkHandoffPaceBacklog, 160) keeps the stock count; 0 = stock
   public static final boolean CHUNK_HANDOFF_FORCE_ANY_FRAME = bool("chunkHandoffForceAnyFrame", true); // on by default (maintainer, 2026-10-15) f8-handoff, chunkHandoffSlackMaxWait: an overdue chunk joins in the next slack, light frame or not (one forced job a frame as before)
   public static final boolean LUA_LOAD_STREAM = bool("luaLoadStream", true); // lua-stream (2026-10-26): the time-sliced chunk hand-off below on (with luaLoadBudgetUs > 0); a boolean of its own so pzopt.ModCompat can switch it off when a Java mod patches IsoChunk.doLoadGridsquare / IsoChunkMap.updateInternal
   public static final int LUA_LOAD_BUDGET_US = Math.max(0, integer("luaLoadBudgetUs", 1000)); // lua-stream 2026-10-25 (pzopt.LuaStream): a streamed chunk's hand-off (IsoChunk.doLoadGridsquare: its square loop with every mod's LoadGridsquare handlers, the loot fill, LoadChunk) runs square by square over the next frames under a per-frame time budget of at least this many us (more when a backlog builds up), instead of whole in one frame; one chunk at a time in the streamer's order, every square's handlers in stock order, the chunk drawn only once its last part ran; single player; 0 = off (the stock hand-off)
   public static final int LUA_LOAD_DRAIN_MS = Math.max(1, integer("luaLoadDrainMs", 2000)); // luaLoadBudgetUs: the backlog (the loading chunk's rest + the queued chunks at their learned cost) is spread over this many ms of frames, on top of the keep-up share
   public static final int LUA_LOAD_MAX_FRAME_PCT = Math.max(0, integer("luaLoadMaxFramePct", 0)); // luaLoadBudgetUs: the frame's hand-off may also take up to this share of the rest of the game step (its recent mean) when there is backlog; 0 = only the burst cap
   public static final int LUA_LOAD_BURST_PCT = Math.max(0, integer("luaLoadBurstPct", 0)); // luaLoadBudgetUs: > 0 caps a frame's hand-off at this share of the keep-up share (the arrivals' long-run work a frame) plus the backlog's drain share; 0 (default since 1d) = no cap but luaLoadMaxFramePct (1c's 130 % cap without the drain share held the queue at 150 on the drive)
   public static final int LUA_LOAD_DEMAND_WINDOW_MS = Math.max(100, integer("luaLoadDemandWindowMs", 8000)); // luaLoadBudgetUs: the arrivals' rate is averaged over this long (time constant)
   public static final int LUA_LOAD_BACKLOG = Math.max(1, integer("luaLoadBacklog", 400)); // luaLoadBudgetUs: with this many chunks queued (a world load, a teleport; 160 before 1d: a 120 km/h drive on 650 mods reached it) a frame gets luaLoadBacklogMs
   public static final int LUA_LOAD_BACKLOG_MS = Math.max(1, integer("luaLoadBacklogMs", 100)); // luaLoadBudgetUs: a backlog frame's hand-off time
   public static final boolean LUA_LOAD_SLACK = bool("luaLoadSlack", true); // luaLoadBudgetUs at a frame cap: the steps also run in the game step's slack (pzopt.SlackWork) while their learned cost fits
   public static final boolean LUA_LOAD_NEAREST_FIRST = bool("luaLoadNearestFirst", false); // luaLoadBudgetUs: the next chunk handed off is the queued one nearest the point the player reaches in luaLoadLookaheadMs (instead of the streamer's order), so the chunks on screen ahead are ready first
   public static final int LUA_LOAD_LOOKAHEAD_MS = Math.max(0, integer("luaLoadLookaheadMs", 750)); // luaLoadNearestFirst: how far ahead along the player's motion
   public static final int LUA_LOAD_NEAREST_MAX_WAIT_MS = Math.max(0, integer("luaLoadNearestMaxWaitMs", 1000)); // luaLoadNearestFirst: a chunk queued longer than this goes first wherever it is (0 = never), so a small budget does not starve the far ones
   public static final boolean MAP_OBJECTS_FAST = bool("mapObjectsFast", false); // lua-stream idea 3 (pzopt.LuaStreamMapObjects): the hand-off's MapObjects walks (OnNewWithSprite / OnLoadWithSprite, already Java in Build 42) run only on a square with an object whose sprite name has a callback; exact (the stock walk calls nothing on the others)
   public static final boolean DEV_MAP_OBJECTS_CHECK = bool("devMapObjectsCheck", false); // dev: mapObjectsFast, every square's decision compared with a verbatim copy of the stock walk's (console "map objects fast check")
   public static final boolean DEV_LUA_STREAM_JAVA = bool("devLuaStreamJava", false); // dev: luaLoadBudgetUs / idea 7, every Lua -> Java call made inside a LoadGridsquare / LoadChunk handler counted and timed by method (inclusive; ~50 ns a call), the top 60 logged at the route's end and every 30 s (pzopt.LuaStreamJava)
   public static final boolean DEV_LUA_LOAD_DRAW = bool("devLuaLoadDraw", false); // dev: luaLoadBudgetUs, a chunk still joining in slices is drawn half loaded, as until 2026-12-19 (the A/B of LuaStream.hidden)
   public static final boolean DEV_LUA_STREAM_LOG = bool("devLuaStreamLog", false); // dev: luaLoadBudgetUs, a console line every 10 s (chunks, steps, budgets, chunk latency, forced finishes); the benchmark writes <step>-luastream.csv whatever its value
   public static final boolean LUA_LOAD_PREFILTER = bool("luaLoadPrefilter", true); // lua-stream idea 4 (pzopt.LuaStreamDispatch): a LoadGridsquare handler is skipped on a square whose signature (level, outside / room bits, every object's class, sprite and name, the world items' types) it already met with no effect, while it read nothing but that signature (getters of the square, its objects, sprites, properties and lists, constant globals) and Lua tables unchanged since; exact by construction (pzopt.LuaEffects records the learning calls; a call that changed an upvalue or a table, called a setter, or read a coordinate, the cell, another square or a Java object out of a Lua table is never learned; mod data, room names, dead bodies and container counts are part of the signature)
   public static final boolean LUA_LOAD_NOOP_SKIP = bool("luaLoadNoopSkip", false); // lua-stream idea 5 (risky): like luaLoadPrefilter but also for handlers that read more than the signature (coordinates, mod data, the cell): a handler that had no effect luaLoadNoopLearn times on a square signature is skipped on it; NOT exact (a handler keyed by coordinates misses its square), one skip in luaLoadNoopSample still runs, recorded, and an effect there turns that signature back on
   public static final int LUA_LOAD_NOOP_LEARN = Math.max(1, integer("luaLoadNoopLearn", 4)); // luaLoadNoopSkip: no-effect calls on one signature before it is skipped
   public static final boolean LUA_LOAD_SIG_PROJECT = bool("luaLoadSigProject", true); // luaLoadPrefilter: a handler's square signature hashes only the parts its covered getters ever read (level, room, tree, square properties, the objects' classes / sprites / names / mod data / containers, specials, world items, square mod data, dead bodies, players): one learned call covers every square alike in what it reads; false = the whole signature for every handler
   public static final int LUA_LOAD_NOOP_SAMPLE = Math.max(1, integer("luaLoadNoopSample", 32)); // luaLoadNoopSkip / luaLoadPrefilter: one skip in this many runs anyway, recorded (the live checker)
   public static final boolean LUA_LOAD_BATCH = bool("luaLoadBatch", false); // lua-stream idea 6: a chunk's LoadGridsquare handlers run handler by handler over all its squares (after the square loop) instead of square by square inside it; reorders mod handlers against each other and against the later squares' erosion / map objects (devLuaLoadEffects counts the chunks where that can matter)
   public static final boolean LUA_LOAD_CHUNK_SPLIT = bool("luaLoadChunkSplit", true); // lua-stream idea 8, with luaLoadBudgetUs: a streamed chunk's LoadChunk handlers run one per hand-off step (under the frame budget) instead of all in the step that ends the chunk; the chunk is drawn after the last one (its handlers see loadedFrame -1 instead of the frame number)
   public static final boolean DEV_LUA_LOAD_CHECK = bool("devLuaLoadCheck", false); // dev: luaLoadPrefilter / luaLoadNoopSkip, every skip runs the handler anyway, recorded, and counts the ones that had an effect (console "lua load check"; the dual-run checker)
   public static final boolean DEV_LUA_LOAD_ORDER_CHECK = bool("devLuaLoadOrderCheck", false); // dev: pzopt.LuaOrderCheck, every LoadGridsquare (and, with luaLoadChunkSplit, LoadChunk) handler call recorded with its footprint (table keys, squares, global state, random draws read / written); at the route end the console counts the pairs luaLoadBatch would reverse and that conflict, and the chunk pairs luaLoadNearestFirst reversed and that conflict; slow
   public static final boolean DEV_LUA_LOAD_EFFECTS = bool("devLuaLoadEffects", false); // dev: every LoadGridsquare handler call recorded by pzopt.LuaEffects (effects, reads beyond the signature), per handler in <step>-luahandlers.csv; slow (every table access hooked)
   public static final boolean DEV_LUA_STREAM_HANDLERS = bool("devLuaStreamHandlers", false); // dev: the LoadGridsquare dispatch through pzopt.LuaStreamDispatch with nothing skipped, each handler timed (<step>-luahandlers.csv, console at the route end)
   public static final boolean DEV_HANDOFF_LOG = bool("devHandoffLog", false); // dev, f8-handoff: one console line per chunk hand-off (levels, squares, objects, new, in slack, ns per part)
   public static final int CHUNK_HANDOFF_SLACK_MAX_WAIT = Math.max(0, integer("chunkHandoffSlackMaxWait", 6)); // 6 by default (maintainer, 2026-10-15) f8-handoff 2026-10-15, chunkHandoffSlackWork: a queued chunk whose hand-off does not fit the slack joins after this many frames, into a light frame (four times as many: any frame); 0 = slackMaxWaitFrames (600)
   public static final int CHUNK_HANDOFF_SLACK_BACKLOG = Math.max(1, integer("chunkHandoffSlackBacklog", 24)); // chunkHandoffSlackWork: with this many queued (a world load, a teleport) the in-frame hand-off runs as before
   public static final boolean PROP_ID_CACHE = bool("propIdCache", true); // on by default (exact: devPropIdCheck 17.8 M lookups, 0 mismatches) f8-handoff 2026-10-14 (pzopt.PropIds): PropertyContainer.has / get(IsoPropertyType) without the alias map's name lookup (the id kept per type and map generation); exact
   public static final boolean DEV_PROP_ID_CHECK = bool("devPropIdCheck", false); // dev, propIdCache: every cached id compared with the map's lookup (console "prop id cache check:" every 2^20)
   public static final boolean HANDOFF_RECALC_FAST = bool("handoffRecalcFast", true); // on by default (exact: devHandoffRecalcCheck 0 differences over ~10,000 chunks) f8-handoff 2026-10-14 (pzopt.HandoffRecalc): the hand-off's border recalc without its repeats (one property recompute per square and phase, the last blocked-grid pointer call per square); exact (devHandoffRecalcCheck)
   public static final boolean HANDOFF_RECALC_MEMO = bool("handoffRecalcMemo", false); // handoffRecalcFast (measured, off: a pair repeats only 1.3 times, the bookkeeping cost more than it saved): a pair's collide / path / vision bit kept for its repeats within the phase (stock computes each about three times)
   public static final boolean HANDOFF_RECALC_PARALLEL = bool("handoffRecalcParallel", false); // handoffRecalcFast: the border pairs' collide / path / vision bits computed on the frame workers before the phase (fork-join), the phase reads them
   public static final int HANDOFF_RECALC_PARALLEL_MIN = integer("handoffRecalcParallelMin", 200); // handoffRecalcParallel: fewer pairs than this run on the game thread as before (the wake costs more)
   public static final boolean DEV_HANDOFF_RECALC_CHECK = bool("devHandoffRecalcCheck", false); // dev: every hand-off's recalc phase runs fast, then restored and stock (whose result stays); the fields both write are compared (console "chunk hand-off:" census)
   public static final boolean CHUNK_HANDOFF_SLACK = bool("chunkHandoffSlack", false); // pzopt.ChunkHandoff: after a heavy frame the chunk hand-off waits for one with headroom
   public static final int CHUNK_HANDOFF_SLACK_PCT = integer("chunkHandoffSlackPct", 60); // chunkHandoffSlack: a game step above this share of the cap interval is heavy
   public static final int CHUNK_HANDOFF_SLACK_QUEUE = integer("chunkHandoffSlackQueue", 8); // chunkHandoffSlack: never wait with this many chunks queued
   public static final int CHUNK_HANDOFF_MAX_WAIT = integer("chunkHandoffMaxWait", 6); // chunkHandoffSlack: frames at most
   // ---- mc-c2me (2026-12-05, the C2ME techniques on the chunk hand-off; every key off by default) ----
   public static final boolean DEV_C2ME_CENSUS = bool("devC2meCensus", false); // dev (pzopt.C2meCensus): every stage of a chunk's hand-off timed by call (game-thread ns, count, max, the three slowest with their chunk / square, the game RNG's draws per stage), the objects' addToWorld by class; pzopt-c2me.out at the route end, per-frame columns c2* in pzopt-gtab.out (with devFrameSections or an alternation)
   public static final int HANDOFF_BUDGET_PCT = Math.max(0, integer("handoffBudgetPct", 0)); // mc-c2me, luaLoadBudgetUs: > 0 = the per-frame floor of the time-sliced hand-off is this share (%) of the rest of the game step (its recent mean) instead of luaLoadBudgetUs flat, never above luaLoadBudgetUs and never under handoffBudgetMinUs: at 600 fps a hand-off frame gets ~0.17 ms instead of 1 ms on top of a 1.7 ms frame; the order of all hand-off work is unchanged, only the frame boundaries move (the keep-up share and the backlog drain still apply)
   public static final int HANDOFF_BUDGET_MIN_US = Math.max(1, integer("handoffBudgetMinUs", 100)); // handoffBudgetPct: the floor's own floor
   public static final int LIGHTING_RELIT_FAR_BUDGET = Math.max(0, integer("lightingRelitFarBudget", 0)); // mc-c2me (LightingJNI, with lightingNewChunkBudget > 0 and its grid lit): > 0 = at most this many already-lit chunks OUTSIDE the near square (lightingRelitNearChunks around the player's chunk) are re-uploaded to the lighting engine a pass; the rest keep their flags for the next pass, nearest first. An arrival marks its eight neighbours' levels for a re-upload (~57 us each, 2.4 a chunk on the town drive): those spread over frames; the near square is never held (a light switched near the player is as fast as before). The far chunks' light reaches the engine a few frames later
   public static final int LIGHTING_RELIT_NEAR_CHUNKS = Math.max(0, integer("lightingRelitNearChunks", 3)); // lightingRelitFarBudget: the half-width (chunks) of the square around the player that is never held
   public static final boolean HANDOFF_PRE_SPLIT = bool("handoffPreSplit", false); // mc-c2me, luaLoadBudgetUs: the hand-off's first part ends after the border recalc (loadInMainThread); the rest of it (zone vehicles and stories, ranch animals, grass, the chunk's update, ragdolls / corpses / flies / walls, vehicles added) is the time-sliced hand-off's first step, in another frame; the stock order
   public static final boolean HANDOFF_MID_SPLIT = bool("handoffMidSplit", false); // mc-c2me, luaLoadBudgetUs: the hand-off's middle part (erosion chunk / global objects, map collision, animal population, zombie population, pathfinding, generators + loot respawn, room lights, randomized buildings, visibility polygon) runs one call a step under the frame budget instead of as one step; the stock order
   public static final int BAKE_AHEAD_MS = Math.max(0, integer("bakeAheadMs", 0)); // mc-c2me, bakeScheduler: > 0 = "nearest first" is measured from the chunk the camera character reaches in this many ms at its current velocity (pzopt.TravelAhead) instead of the chunk it stands in: the levels ahead of a moving car bake before the ones behind it
   public static final boolean HANDOFF_CHUNK_RAND = bool("handoffChunkRand", false); // mc-c2me (pzopt.ChunkRand): the game RNG's draws made inside a chunk's hand-off (stories, corpses, erosion, loot, randomized buildings, rats) come from the chunk's own generator, seeded with one draw of the game's at the hand-off's start: the game's stream advances once a chunk whatever the stages draw, so a stage's draws no longer depend on what else drew between its slices. Statistically identical, not bit-identical (the precedent is randPerWorker)
   public static final int WEATHER_FX_SCALE_PCT = integer("weatherFxScalePct", 100);
   public static final boolean CUTAWAY_VISIT_PREFILTER = bool("cutawayVisitPrefilter", true);
   public static final int ROOF_HIDE_DEBOUNCE_FRAMES = integer("roofHideDebounceFrames", 8);
   public static final boolean CUTAWAY_INVALIDATE_CHANGED = bool("cutawayInvalidateChanged", true);
   public static final boolean SOUND_ZONE_CACHE = bool("soundZoneCache", true);
   public static final boolean VEHICLE_CULL = bool("vehicleCull", true); // IsoZombie.isVehicleBetween: bounding-circle test per vehicle before the exact box test, over the per-frame list of vehicles near the player (pzopt.VehicleCull)
   public static final boolean PLAYER_LOS_FAST = bool("playerLosFast", true); // IsoPlayer.updateLOS: the remembered-spotted membership is an identity set beside the stack (stock walked the stack per spotted object per frame), loop invariants hoisted, the sneak spot modifier memoised per frame (pzopt.PlayerLos)
   public static final boolean ZOMBIE_SPOT_FAST = bool("zombieSpotFast", true); // IsoZombie.spottedNew: a zombie whose spot chance is already zero (facing away, beyond its vision radius) skips the modifiers, the vehicle test and the roll, keeping the same outcome
   public static final boolean PLAYER_LOS_NATIVE = bool("playerLosNative", false); // experiment: the LOS arithmetic (distances, close count, branch per object) in C++ over arrays Java packs, one FFM call per player per frame (pzopt.NativeLos, natives/libpzopt_los64.so built with PZOPT_NATIVE=1); off = the Java loop
   public static final boolean PLAYER_LOS_PARALLEL = bool("playerLosParallel", true); // on by default since 2026-10-15 (maintainer); f9-los (2026-10-15): IsoPlayer.updateLOS's per-object reads (distance, the could-see / can-see bits of the object's square, the zombie head-square state test) computed on the frame workers (one asynchronous batch after the walk of the object set); the game thread applies the stock loop body in the set's order with those answers. An object whose square's light is stale this frame (the read would refresh it), a zombie climbing through a window (head square), a grappled corpse or another player keeps the stock reads at its place. A zombie that neither could nor can be seen gets its stock target alpha 0 on the worker and is not visited again. Exact (devPlayerLosCheck), single player only
   public static final boolean DEV_PLAYER_LOS_CHECK = bool("devPlayerLosCheck", false); // dev: playerLosParallel, every worker answer compared with the stock reads at the object's place in the loop (mismatches on the gt_offload= line)
   public static final String PLAYER_LOS_NATIVE_LIB = string("playerLosNativeLib", ""); // experiment: absolute path of libpzopt_los64.so when it is not under the game dir's natives/ (build/native/ of the checkout survives other sessions' builds; build/classes does not)
   public static final boolean ANIM_BONES_PARALLEL = bool("animBonesParallel", true); // the zombies' animation bone math (blend, twist, model and skin matrices) runs on worker threads after the postupdate loop (pzopt.AnimBatch)
   public static final int ANIM_BONES_THREADS = Math.max(1, integer("animBonesThreads", CpuTopology.frameThreadsDefault())); // (2026-09-22: the old name of frameThreads, read as its default). f8-flip (2026-10-15): the default is 8, or on a hybrid CPU with more than nine physical cores one per physical core besides the game thread's, at most 11 (the flip: 11 workers ran the Louisville frame 0.64 / 0.75 ms faster than 8 in two in-run A/Bs, 16 no better than 11; pzopt.CpuTopology)
   public static final int FRAME_THREADS = Math.max(1, integer("frameThreads", ANIM_BONES_THREADS)); // worker threads of the per-frame zombie batches (bone math, action-context transitions; pzopt.FrameBatch; the game thread joins in); clamped to cores - 1
   public static final boolean ANIM_BATCH_ASYNC = bool("animBatchAsync", true); // the zombies' bone batch (animBonesParallel) runs on the frame workers while the game thread carries on with the frame's logic; joined at IsoWorld.FinishAnimation (the game's own animation join point, before the render phase) or by the next frame batch (pzopt.AnimBatch, pzopt.FrameBatch)
   public static final boolean ANIMATOR_PARALLEL = bool("animatorParallel", true); // the zombies' animator, move deltas and model update (track tick) run on the frame workers after the transition evaluation, anim events captured and dispatched on the game thread in order; a zombie whose animator fires an event, or whose anim states read a side-effecting variable callback, finishes on the game thread (pzopt.AnimParallel; IsoGameCharacter, IsoZombie, AnimationTrack, AnimationMultiTrack overrides)
   public static final boolean ANIMATOR_PIPELINE = bool("animatorPipeline", true); // animatorParallel: the workers alone run the animator batch while the game thread dispatches each zombie's events in order as soon as its task is done (instead of taking tasks itself)
   public static final int FRAME_SPIN_US = Math.max(0, integer("frameSpinUs", 0)); // how long a frame worker spins for the next batch before parking (pzopt.FrameBatch); 0 = park at once
   public static final boolean DEV_BATCH_STATS = bool("devBatchStats", false); // dev (gtw-fanout 2026-12-04): per call site of pzopt.FrameBatch over the route window: tasks per batch, wall, the game thread's own share, its join wait, the wake cost, the first / last worker's arrival; sampled per-frame batch sequences (pzopt.BatchStats, pzopt-batches.out)
   public static final int DEV_BATCH_STATS_FRAMES = Math.max(0, integer("devBatchStatsFrames", 30)); // devBatchStats: how many route frames (one every devBatchStatsEvery) have their batch sequence written out
   public static final boolean PROFILER_OFF_SKIP = bool("profilerOffSkip", false); // mc-world 2026-12-05 (Lithium: profiler lookups skipped when off): a performance probe's start / end return at once while no thread has ever run the game's profiler (66 probe sites; each pair otherwise asks the valid-thread test twice, isEnabled, isRunning and writes a field); exact, devProfilerOffCheck counts any start / end the stock code would have acted on (AbstractPerformanceProfileProbe override, pzopt.ProfilerOff)
   public static final boolean CHECK_LIGHTS_SET = bool("checkLightsSet", false); // mc-world 2026-12-05 (Lithium: data structures of a poll): LightingJNI.checkLights's sweep of the native's lamps asks the cell's lamp list contains() once per lamp (quadratic in lamps); the list becomes an identity set once a pass. Exact, devCheckLightsCheck (pzopt.WorldPoll)
   public static final boolean DEV_CHECK_LIGHTS_CHECK = bool("devCheckLightsCheck", false); // dev (mc-world): with checkLightsSet every set answer is compared with contains(); "world check poll" line, pzopt-worldcheck.out
   public static final boolean DEV_PROFILER_OFF_CHECK = bool("devProfilerOffCheck", false); // dev (mc-world): with profilerOffSkip every skipped start / end also evaluates the stock decision; "world check" line and pzopt-worldcheck.out
   public static final boolean DEV_WORLD_CENSUS = bool("devWorldCensus", false); // dev (mc-world 2026-12-05): census of the world side of the game thread over the route window: every GameProfiler area and the explicit sections of our overrides timed while the stock profiler is off (calls, inclusive / self us a frame), the cell's process lists object by object every 31st frame (per class: how many, how many ticks changed no field, which fields changed), the disabled profiler's calls a frame; pzopt-worldcensus.out (pzopt.WorldCensus). Not a timing run
   public static final boolean DEV_PROFILER_BENCH = bool("devProfilerBench", false); // dev (mc-world): when the route ends the game thread times 2 M calls each of the disabled profiler's entry points (a named area, a probe's start + end, getInstance) and writes ns per call to pzopt-profbench.out (pzopt.WorldCensus.bench)
   // data-structure pass (2026-12-17, docs/findings-data-structures): each key exact, default off, read through pzopt.Ds (alternated in a run through devGtAlternateKeys)
   public static final boolean DS_FAST = bool("dsFast", true); // data-structure pass (2026-12-17): every ds* replacement below at once; each is exact (same answers, same iteration order where one is promised) and reads its container's state from an index, a flag, a stamp or a plain array instead of a hashed / synchronized one (pzopt.Ds)
   public static final boolean DS_SNAPSHOT = bool("dsSnapshot", false); // ds: a context's snapshot of side-effecting condition operands in a small table probed by the operand's number (pzopt.ds.SnapshotMap), an action state's operand lists in its own fields instead of identity maps
   public static final boolean DS_ECS = bool("dsEcs", false); // ds: tryGetECSComponent answered from the character's own (class, component) pairs, hits and misses, dropped when a component is set or removed
   public static final boolean DS_REUSED = bool("dsReused", false); // ds: VirtualZombieManager.isReused reads a flag on the zombie instead of the reuse pool's HashSet
   public static final boolean DS_MOVE_MEMBER = bool("dsMoveMember", false); // ds: whether a square's movingObjects hold an object, first at the place it was last seen in that list, then by the stock scan
   public static final boolean DS_ACTION_STACK = bool("dsActionStack", false); // ds: a character's timed-action Stack answers isEmpty / size without taking Vector's monitor (a Stack subclass, pzopt.ds.PlainStack)
   public static final boolean DS_POOL = bool("dsPool", false); // ds: zombie.util.Pool keeps its in-use objects in an array with the place stored in the object's pool reference instead of a THashSet; getInUse builds the set when a caller asks
   public static final boolean DS_TRAITS = bool("dsTraits", false); // ds: CharacterTraits as one byte per trait number; the LinkedHashMap only exists once getTraits() hands it out
   public static final boolean DS_STATS = bool("dsStats", false); // ds: Stats as a float per stat number instead of HashMap<CharacterStat, Float>
   public static final boolean DS_OBJECT_LIST = bool("dsObjectList", false); // ds: walks over the cell's object set (IsoCell.objectList) go over an array of it in the HashSet's own iteration order, rebuilt when the set changed
   public static final boolean DS_LEVEL_DATA = bool("dsLevelData", false); // ds: a chunk's cutaway data per level in an array instead of a TIntObjectHashMap
   public static final boolean DS_VOCALS = bool("dsVocals", false); // ds: ZombieVocalsManager's added set as a stamp on the zombie
   public static final boolean DS_ITEM_TAGS = bool("dsItemTags", false); // ds: Item.hasTag tests a bit by the tag's number
   public static final boolean DS_PROGRAM_ID = bool("dsProgramId", false); // ds: ShaderPrograms by GL id in an array instead of a TIntObjectHashMap
   public static final boolean DS_RING_OPS = bool("dsRingOps", false); // ds: the sprite ring buffer's commands between sprites in one array per buffer, each run a range of it, instead of an ArrayList per run
   public static final boolean DS_SPLASH = bool("dsSplash", false); // ds: FishSchoolManager's splash counters in an open-addressed table with one probe per question
   public static final boolean DS_SPRITE_FLAGS = bool("dsSpriteFlags", false); // ds: pzopt's own per-sprite answers (floorDecals) as a field of the sprite; TileBatch's start census only counts with devTileWhy
   public static final boolean DS_BUCKETS = bool("dsBuckets", false); // ds: the update scheduler's per-frame buckets as plain arrays behind the List interface (pzopt.ds.FrameList)
   public static final boolean DS_SHADER_PARAMS = bool("dsShaderParams", false); // ds: ShaderPropertyBlock's parameters in insertion order with an identity-first probe by name (pzopt.ds.NameTable); CopyParameters matches equal layouts by position
   public static final boolean DS_UNIFORMS = bool("dsUniforms", false); // ds: ShaderProgram.getUniform through an identity-first table of the program's uniforms by name
   public static final boolean DS_TILE_PROPS = bool("dsTileProps", false); // ds: TilePropertyAliasMap.getIDFromPropertyName through an identity-first table
   public static final boolean DS_LUA_FUNCTION = bool("dsLuaFunction", false); // ds: VehiclePart.getLuaFunction remembers the last names asked of its script part by reference
   public static final boolean DS_OWN = bool("dsOwn", false); // ds: pzopt's own per-frame maps (HordeBatch, PixelLight, BakeScheduler, CharDraw) as stamps or arrays
   public static final boolean DS_CHUNK_LISTS = bool("dsChunkLists", false); // ds: the renderer's list of chunks with translucent objects asks a stamp on the chunk instead of ArrayList.contains
   public static final boolean DS_SHADER_BY_ID = bool("dsShaderById", false); // ds: Shader.ShaderMap answers small program names from an array (a HashMap subclass, pzopt.ds.IntKeyMap)
   public static final boolean DS_KEY_BINDINGS = bool("dsKeyBindings", false); // ds: Core's key bindings by name through an identity-first table (pzopt.ds.NameMap)
   public static final boolean DS_SCRIPT_BUCKET = bool("dsScriptBucket", false); // ds: ScriptBucket's scripts by name through an identity-first table
   public static final boolean DS_OBJECT_POOLS = bool("dsObjectPools", false); // ds: zombie.popman.ObjectPool's free objects in a plain array stack instead of an ArrayDeque
   public static final boolean DS_MATRIX_STACKS = bool("dsMatrixStacks", false); // ds: MatrixStack in a plain array instead of an ArrayDeque
   public static final boolean DS_STREAM_POOLS = bool("dsStreamPools", false); // ds: BitHeader / ByteBlock pools as per-thread array stacks instead of concurrent deques
   public static final boolean DS_KEYFRAMES = bool("dsKeyframes", false); // ds: AnimationClip's keyframes by bone in one counting pass; ImportedSkeleton's bone times merged in order
   public static final boolean DS_STATE_PARAMS = bool("dsStateParams", false); // ds: State parameters of a character in an array by the parameter's number
   public static final boolean DS_TILE_PROPERTIES = bool("dsTileProperties", false); // ds: PropertyContainer's short -> short table answered from a direct array
   public static final boolean DS_SHARED_TEXTURES = bool("dsSharedTextures", false); // ds: Texture.getSharedTexture's name sets and maps through one identity-first probe
   public static final boolean DS_ACTION_TAGS = bool("dsActionTags", false); // ds: ActionState.canHaveSubState as an and of two tag masks instead of comparing the two tag lists
   public static final boolean DS_ACTION_EVENTS = bool("dsActionEvents", false); // ds: ActionContextEvents.contains answers no from the lengths of the names that occurred before it walks them
   public static final boolean DS_ANIM_EVENTS = bool("dsAnimEvents", false); // ds: an animation event's listener list remembered by the event name instead of a TreeMap walk with ignore-case compares
   public static final boolean DS_TRACKS = bool("dsTracks", false); // ds: the blend entries of an animation clear only what was filled
   public static final boolean DS_ANIM_NODES = bool("dsAnimNodes", false); // ds: an animation state's nodes walked as an array
   public static final boolean DS_SHARED_CHUNKS = bool("dsSharedChunks", false); // ds: the chunks shared between players' maps found through a flat table of their packed coordinates
   public static final boolean DS_META_ROOMS = bool("dsMetaRooms", false); // ds: the rooms and buildings of a map cell found through a flat table of their long ids
   public static final boolean DS_MODULES = bool("dsModules", false); // ds: ScriptManager.getModule looks once per map and not at all in an empty one; variant finditem: FindItem's answers kept by name
   public static final boolean DS_SEPARATE_WALK = bool("dsSeparateWalk", false); // ds: the separation batch walks flat per-square records (position, width, height, kind) built once a batch instead of the squares ArrayLists and their objects
   public static final boolean DS_SCRIPT_NAMES = bool("dsScriptNames", false); // ds: full type -> script (ScriptBucketCollection) and clothing item -> item (ScriptManager) through a NameTable, one lookup in getScript
   public static final boolean DS_LOOKUP_MEMO = bool("dsLookupMemo", false); // ds: lookupMemo without its ConcurrentHashMaps and shared counters: lock-free flat tables; variant nocount keeps the maps and drops the counters
   public static final boolean DS_LISTENERS = bool("dsListeners", false); // ds: AnimationTrack calls a single listener directly, without the copied list
   public static final boolean DS_SQUARE_OBJECTS = bool("dsSquareObjects", false); // ds: IsoObject.getObjectIndex scans by reference, EdgeFast reads the square s object list once
   public static final boolean DS_CHUNK_SOUNDS = bool("dsChunkSounds", false); // ds: the dead-sound sweep leaves a chunk with an empty sound list before taking the lock
   public static final boolean DS_STATIC_NAMES = bool("dsStaticNames", false); // ds: bent fences by sprite name, translations, animal definitions: NameMap instead of HashMap
   public static final boolean DS_REPLAY = bool("dsReplay", false); // ds: the Lua event replay asks one flag a task instead of one list a task
   public static final boolean DS_BONE_MAPS = bool("dsBoneMaps", false); // ds: SkinTransformData bone maps shared per pair of skeletons instead of filled per character
   public static final boolean DS_MOODLES = bool("dsMoodles", false); // ds: moodles by a number on MoodleType instead of a HashMap
   public static final boolean DS_RAGDOLL_SQUARES = bool("dsRagdollSquares", false); // ds: closed doors of a chunk level test a list of the ragdolls near it instead of the pool s in-use set
   public static final boolean DS_SORTS = bool("dsSorts", false); // ds: per-frame sorts by packed keys instead of comparators (vocals, ambient emitters, ambient walls, world items, click objects)
   public static final boolean DS_SUB_MODELS = bool("dsSubModels", false); // ds: ModelInstance.setInstanceSkip without the walk of the sub models (a number nobody reads)
   public static final boolean DS_LAMP_WALK = bool("dsLampWalk", false); // ds: checkLights reads the lamp Stack through one copy instead of a locked get a lamp
   public static final boolean DEV_DS_CHECK = bool("devDsCheck", false); // dev, ds*: the stock container is kept beside each replacement and every answer compared; console "ds check" lines, pzopt-bench.out ds_check=
   public static final String DS_VARIANTS = string("devDsVariants", ""); // dev, ds*: another structure than the first for a family, "dsUniforms:presized,dsReused:idset" (pzopt.Ds.variant; the choices are listed at each site)
   public static final boolean DEV_DS_COST = bool("devDsCost", false); // dev, ds*: calls and ns per call of every replaced site over the route, stock and replaced arm (with devGtAlternateKeys=dsFast), in pzopt-ds.out
   public static final boolean DEV_TILE_WHY = bool("devTileWhy", false); // dev: with dsSpriteFlags, TileBatch still counts why each tile start began
   // mc-alloc (2026-12-05, Lithium's allocation patches): one key per group of sites, each exact by construction (allocItemWeight: same weights, fewer Rand draws), all off by default (pzopt.AllocAb reads them, alternated in a run through devGtAlternateKeys). No allocEnumValues: Enum.values() clones were 0.7 MB/s in both scenes (findings-mc-alloc)
   public static final boolean ALLOC_STREAMS = bool("allocStreams", false); // mc-alloc: loops instead of streams, capturing lambdas and iterators on hot paths
   public static final boolean ALLOC_BOXING = bool("allocBoxing", false); // mc-alloc: no boxed numbers / boxed-key lookups on hot paths
   public static final boolean ALLOC_STRINGS = bool("allocStrings", false); // mc-alloc: no strings built per call for a lookup or for a log line nobody reads
   public static final boolean ALLOC_SCRATCH = bool("allocScratch", false); // mc-alloc: per-owner / per-thread scratch objects and pre-sized buffers instead of a new object per call
   public static final boolean ALLOC_ITEM_WEIGHT = bool("allocItemWeight", false); // mc-alloc: InventoryItem.getExtraItemsWeight (a composed food's ingredients) read from a per-type weight cache instead of creating one item per ingredient per call; same weight, one Rand.Next (the new item's id) fewer per ingredient per call (pzopt.ItemWeight; devItemWeightCheck)
   public static final boolean DEV_ITEM_WEIGHT_CHECK = bool("devItemWeightCheck", false); // dev, allocItemWeight: every cached weight compared with the stock computation in the same call; console "item weight check: N calls, M differences" every 10 s
   public static final boolean ALLOC_OWN = bool("allocOwn", false); // mc-alloc: the pzopt package's own per-frame allocation (batches, recorders, snapshots)
   public static final boolean DEV_ALLOC_CENSUS = bool("devAllocCensus", false); // dev, mc-alloc: pzopt-gtab.out gets al_gt / al_all (bytes allocated in the frame by the game thread / by every thread) and pzopt-alloc.out one row a second per thread (pzopt.AllocStats; needs devGtAlternate or devFrameSections)
   public static final boolean DEV_WAIT_STATS = bool("devWaitStats", false); // gtw-fanout follow-up: every ShortWait slice timed (asked / slept) per call site and the frame hand-off's wait and wake latency; pzopt-waits.out + GtAb w_* columns (pzopt.WaitStats, dev only)
   public static volatile boolean WAIT_WAKE; // live (loadLive, GtwLive); gtw-fanout follow-up: the zombie pipeline's per-item waits (AnimParallel.waitEval / waitDone, ActionEval.settle) register their thread after the spin and the completing worker unparks it (pzopt.ShortWait.arm / signal)
   public static volatile int WAIT_TIMER_SLACK_NS; // live (loadLive, GtwLive); gtw-fanout follow-up: a thread taking ShortWait slices sets its Linux timer slack to this many ns (prctl PR_SET_TIMERSLACK; the default slack is 50 us, so a 20 us park sleeps ~60-80 us); 0 = untouched; no effect off Linux (pzopt.TimerSlack)
   public static final int DEV_BATCH_STATS_EVERY = Math.max(1, integer("devBatchStatsEvery", 100)); // devBatchStats: route frames between two sampled batch sequences
   public static volatile boolean BATCH_INLINE; // live (loadLive, GtwLive); gtw-fanout (2026-12-04): a frame batch whose estimated serial cost (the game thread's ns per task of that call site in earlier batches, times its task count) is under both batchInlineUs and what fanning out that site cost the game thread lately (wake + help + own tasks + join wait; every 32nd batch of an inlined site fans out to keep that current), or that has at most batchInlineTasks tasks, runs on the game thread alone in index order without waking the workers (a schedule the pool already allows: the game thread claiming every task); asynchronous batches of plain fork-join users are left for their join (pzopt.FrameBatch, pzopt.BatchStats)
   public static volatile int BATCH_INLINE_US; // live (loadLive, GtwLive); batchInline: a batch never runs inline when its estimated serial cost exceeds this, in microseconds (below it, it runs inline when that cost is under what fanning out the same site cost the game thread lately)
   public static volatile int BATCH_INLINE_TASKS; // live (loadLive, GtwLive); batchInline: a batch of at most this many tasks runs inline whatever its estimate (0 = by the estimate only)
   public static volatile boolean BATCH_WAKE_DIRECT; // live (loadLive, GtwLive); gtw-fanout (2026-12-04): the frame workers park alone (LockSupport) instead of on one monitor, and a batch of n tasks wakes min(workers, n - 1) of them as a binary tree (the dispatcher wakes two, each woken worker two more) instead of notifyAll handing the monitor from waiter to waiter (pzopt.FrameBatch)
   public static volatile boolean BATCH_JOIN_WAKE; // live (loadLive, GtwLive); gtw-fanout (2026-12-04): a frame-batch join that outlives its spin is woken by the thread that finishes the batch's last task, instead of sleeping out a 20 us park (60-80 us on Linux with the timer slack) (pzopt.FrameBatch)
   public static volatile boolean BATCH_INLINE_ASYNC; // live (loadLive, GtwLive); batchInline: asynchronous batches too (only the plain fork-join users: ActionEval, AnimBatch, AnimParallel, SeparateBatch, RenderPrep, PlayerLosBatch, UpdateBatch); their tasks then run at the join or in helpOne
   public static final String SHORT_WAIT = string("shortWait", "auto"); // the per-frame joins' short waits (pzopt.ShortWait): auto = yield on Windows (a 20 us park sleeps >= 1 ms there), park elsewhere; yield / park force one
   public static final boolean GUARDED_CALLBACKS = bool("guardedCallbacks", true); // bHasTarget / shouldSprint / bPassengerExposed are read on the workers like pure callbacks; their rare side effect throws there and falls back to the game thread (pzopt.ActionEval.GUARDED_CALLBACKS)
   public static final boolean POOL_STATS_BATCHED = bool("poolStatsBatched", true); // the frame workers tally the game's pool statistics counters (shared AtomicDouble CAS loops) per thread and publish them once per batch (pzopt.PoolStats; PerformanceStatistic override)
   public static final boolean MODEL_LOCK_PER_INSTANCE = bool("modelLockPerInstance", true); // ModelInstance.lock is a new object per instance instead of stock's shared interned string (its only user, ModelSlot.Update, then no longer serialises the frame workers; ModelInstance override)
   public static final boolean HEAD_ON_WORKER = bool("headOnWorker", true); // a queued zombie's postUpdateAnimating head (forward direction, aim angle, turning flags) runs in its transition-evaluation task on a frame worker; a turn-around that would fire Turn180Started / TargetChanged goes back to the game thread (IsoGameCharacter override, pzopt.ActionEval)
   public static final boolean LAZY_POSE = bool("lazyPose", true); // an animation track finds a bone's keyframe span when the bone is first read after a tick instead of all 60 spans every tick (same spans; AnimationTrack override)
   public static final boolean DEV_ANIM_ASYNC_TRACE = bool("devAnimAsyncTrace", false); // log the stack of the first 20 early joins of the async bone batch (a game-thread touch of an in-flight player)
   public static final boolean ACTION_EVAL_PARALLEL = bool("actionEvalParallel", true); // the zombies' action-context transition evaluation runs on the frame workers between the postupdate loop and the animator updates (pzopt.ActionEval; IsoGameCharacter + ActionContext + MovingObjectUpdateScheduler overrides); a state with a Lua condition, a grappled / grappling / reanimated zombie and multiplayer take the stock path
   public static final boolean ACTION_SNAPSHOT_FILTER = bool("actionSnapshotFilter", true); // actionEvalParallel: the game-thread snapshot before a batch only reads the operands whose variable name is a callback with side effects (the name is fixed by the XML, the callback set by the character constructor), instead of resolving every operand of every transition of every batched zombie every frame
   public static final boolean AUDIO_LIMITER = bool("audioLimiter", true); // pzopt.AudioLimiter: FMOD's limiter DSP at the head of the master channel group, so the mix never clips (stock went over full scale with a pistol fired next to the listener over alarms and a horde)
   public static final float AUDIO_LIMITER_CEILING_DB = Math.min(0, Math.max(-12, integer("audioLimiterCeilingDb", -2))); // the limiter's ceiling in dBFS (-12..0; -2 leaves room for the 32 -> 48 kHz resample and codec overshoot)
   public static final boolean AUDIO_LIMITER_STEREO_FOLD = bool("audioLimiterStereoFold", true); // on a stereo device the limiter takes stereo input: FMOD folds its 5.1 mix to stereo ahead of the limiter instead of the OS mixer summing six channels after it (the clipping of snd-i3c-fmt)
   public static final String BUG_FIXES = string("bugFixes", "none"); // fixes of the game's own bugs, off by default (maintainer 2026-12-17): "none", "all", a comma list of ids ("401,403", "all,-403") or the group "sound" ("sound", "all,-sound"); pzopt.BugFixes
   // sound3d (2026-12-19, docs/findings-sound3d-2026-12-19.md)
   public static final boolean SOUND3D = bool("sound3d", false); // pzopt.Sound3D: every sound of the world from where it is: ear filters on headphones, walls and openings from the squares, reverb from the real room; replaces the game's occlusion flag and preset reverbs; next launch
   public static final String SOUND3D_OUTPUT = string("sound3dOutput", "headphones"); // sound3d: headphones = measured ear filters behind FMOD's panner (pzopt.EarStage), speakers = the game's own panning, walls and reverb still work
   public static final String SOUND3D_EARS = string("sound3dEars", "kemar").equals("ku100") ? "ku100" : "kemar"; // sound3dOutput=headphones: whose ears: MIT KEMAR or the Neumann KU100 (SADIE II), media/pzopt/sound3d/
   public static final boolean SOUND3D_WALLS = bool("sound3dWalls", true); // sound3d: muffling by the walls, doors, windows and floors in between, sound round corners from the opening (pzopt.SoundPaths); off = the game's occlusion
   public static final int SOUND3D_WALLS_PCT = Math.max(10, Math.min(200, integer("sound3dWallsPct", 100))); // sound3dWalls: how much of the dB a wall takes
   public static final boolean SOUND3D_REVERB = bool("sound3dReverb", true); // sound3d: reverb from the size, surfaces and openings of the room (pzopt.SoundSpace); off = the game's preset reverbs
   public static final int SOUND3D_REVERB_PCT = Math.max(10, Math.min(300, integer("sound3dReverbPct", 100))); // sound3dReverb: how loud
   public static final int DEV_SOUND3D_ALTERNATE = integer("devSound3dAlternate", 0); // dev, with sound3d: the game's own sound and the engine in turns of this many seconds
   public static final boolean DEV_SOUND_METER = bool("devSoundMeter", false); // dev rig, harness runs: level, peaks, dropouts and FMOD's own CPU use of the finished mix, a line a block in pzopt-mix.out (pzopt.MixMeter)
   public static final boolean DEV_SOUND3D_LOG = bool("devSound3dLog", false); // dev, with sound3d: a line every 5 s: events, walls, rooms, the worker's and the game thread's time (on with devSound3dAlternate)
   public static final int SOUND_TICK_HZ = integer("soundTickHz", 60); // pzopt.SoundTick: the ambient-object slots, wall emitters, listener ambience parameters and busy zombies' parameters at most this often (FMOD Studio applies them every 20 ms); 0 = every frame like stock
   public static final boolean WORLD_SOUND_CLEANUP_FAST = bool("worldSoundCleanupFast", true); // WorldSoundManager.update: the per-chunk sweep of expired world sounds runs only after a frame in which some sound expired (none can be dead in a chunk list otherwise), and IsoChunk.updateSounds compacts its list in one order-preserving pass instead of ArrayList.remove per dead entry
   public static final boolean DEV_WORLD_SOUND_CLEANUP_CHECK = bool("devWorldSoundCleanupCheck", false); // rig: on a frame worldSoundCleanupFast skips the chunk sweep, scan anyway and count dead sounds found (WorldSoundManager.pzoptSkipDeadFound, must stay 0; SoundProbe summary)
   public static final boolean DEV_AMBIENT_SLOT_LOG = bool("devAmbientSlotLog", false); // rig: ObjectAmbientEmitters logs why every stopped ambient-object slot lost its place (SoundProbe writes the lines into pzopt-sound.out)
   public static final boolean HEARING_HOIST = bool("hearingHoist", true); // WorldSoundManager.getBiggestSoundZomb: the zombie's hearing multiplier and its own square are computed once per call instead of once per candidate sound (same values: pure reads with the same arguments)
   public static final boolean EMITTER_IDLE_SKIP = bool("emitterIdleSkip", true); // IsoGameCharacter.updateEmitter: a zombie whose three FMOD emitters hold no sound returns at once on a flag the FMODSoundEmitter override raises when a sound is queued (stock asked all three emitters' three lists every frame and ticked them empty every 30 ms: ~2 % of the game thread in a horde); a busy zombie takes the stock path until its emitters are empty again
   public static final boolean EMITTER_PARAM_SKIP = bool("emitterParamSkip", true); // IsoGameCharacter.updateEmitter: the character's FMOD parameters (footstep material walk, zone lookup, ...) are recomputed only while its emitter has a running event instance or one about to start; a silent character's values go nowhere and are refreshed before its next sound starts
   public static final int PATH_ANSWER_MS = Math.max(0, Math.min(45, integer("pathAnswerMs", 0))); // path finder's thread, one loop every 50 ms: 0 = stock, two path requests a loop (40 a second, a horde waits seconds for its paths); N = as many as fit in N ms of a loop, two at least. Zombies set off sooner than in the stock game
   public static final boolean PATH_REACH = bool("pathReach", false); // off: right but not worth its cost, docs/findings-union-find-2026-12-25.md; path finder's thread: a goal on another level that no staircase or slope leads to is answered "no path" by a union-find over the loaded levels (pzopt.PathReach) instead of a search that visits every loaded region first
   public static final String DEV_PATH_REACH = string("devPathReach", "off").trim().toLowerCase(java.util.Locale.ROOT); // dev: off / time (searches, failures, library time, waiting time of the requests in pzopt-bench.out path_reach=) / check (time, and the library still searches what the sets ruled out; wrong= must stay 0) / record (everything the library is given to ~/Zomboid/pzopt-pathtrace.bin, for tools/pathreplay)
   public static final boolean SEPARATE_FAST = bool("separateFast", true); // IsoZombie.separate: the separation pass specialised for a zombie (stock's player bump / charged-spear half is unreachable there) with the "blocked to that neighbour" grid answers cached per square for the frame (pzopt.SeparateMask) instead of recomputed per character
   public static final boolean SLEEP_CHECK_MEMO = bool("sleepCheckMemo", true); // IsoPlayer.allPlayersAsleep memoised per frame: GameTime.getMultiplier asks it on the way into every character update, so the player array was walked tens of thousands of times a frame
   public static final boolean STATE_PARAM_MEMO = bool("stateParamMemo", true); // IsoZombie.getStateMachineParams keeps the last (state class, map) pair: an AI state reads several State.Param values of the same class in a row, each through the component map and an IdentityHashMap probe
   public static final int ZOMBIE_SIM_LOD_TILES = integer("zombieSimLodTiles", 0); // experiment: one extra simulation-level step (stock's own MovingObjectUpdateScheduler LOD, which already steps at 30 / 60 / 80 tiles) for a zombie further than this many tiles from the nearest player; 0 = stock
   public static final boolean SEPARATE_PARALLEL = bool("separateParallel", true); // the zombies' separation pass computed on the frame workers before the update loop, applied by the game thread in loop order (pzopt.SeparateBatch; needs separateFast); the neighbours' positions are then read at the top of the frame instead of as the loop advances
   public static final boolean ENTITY_UPDATE_PARALLEL = bool("entityUpdateParallel", true); // default on since 2026-10-13 (zombie pass: the brawl behaviour check, harness/brawl.py). The simulation bucket's own update loop on the frame workers (pzopt.UpdateBatch): a bucket's entities run setCurrentSimulationLevel / preupdate / frameStep / update on the workers instead of one after another on the game thread. Per bucket, never across two of them: GameTime.perObjectMultiplier is the bucket's frame mod for the whole loop and 1 after it. The batched zombies read each other at the batch start and their writes land in a different order within the frame (the frame-start semantics the maintainer accepted on 2026-10-13)
   public static final boolean ENTITY_UPDATE_SAFE_STATES = bool("entityUpdateSafeStates", true); // with entityUpdateParallel: only zombies in a calm state (idle, walk toward, path find) with no ballistics target, ragdoll, fall, fire or grapple and no player within 12 squares run on the workers (IsoZombie.pzoptBatchSafe); false = PR #35's filter (every zombie but grapple / reanimated)
   public static final boolean RAGDOLL_QUIT_SWEEP = bool("ragdollQuitSweep", true); // WorldSimulation.destroy: ragdolls still in the Bullet world at quit are removed before the world is destroyed (libPZBullet deletes the world before its ragdolls: SIGSEGV in Ragdoll::deleteRigidBodies); pzopt.RagdollLedger logs each one
   public static final boolean RAGDOLL_CORPSE_GUARD = bool("ragdollCorpseGuard", true); // AnimationPlayer: no ragdoll controller for a character that has already turned into its corpse; stock builds one from the leftover ragdoll track in the frame the zombie dies (ZombieOnGroundState.enter -> die, then the model update), owned by nobody: an orphan Bullet body until the zombie is reused, counted against the active-ragdoll cap, and the quit crash when one is still there
   public static final boolean RAGDOLL_GATE = bool("ragdollGate", true); // IsoGameCharacter.isRagdoll / isRagdollSimulationActive / isFullyRagdolling answer stock's false without touching the character's animation player (and its body-model check) while no animation player holds a ragdoll controller (pzopt.RagdollGate counts them), else from the player's controller field; only a character with a controller takes the stock path
   public static final boolean DEV_RAGDOLL_GATE_CHECK = bool("devRagdollGateCheck", false); // dev: beside every gated ragdoll answer evaluate stock's (side-effect free) and count mismatches and skipped animation-player replacements (ragdoll gate in zombie_batches=)
   public static final boolean BODY_MODEL_CACHE = bool("bodyModelCache", true); // ModelManager.getBodyModel / IsoGameCharacter.getAnimationPlayer: a character's body model and "its animation player carries it" kept on the character, invalidated exactly (descriptor reference, keyed descriptor gender writes, setSkeleton, the body models' load, player replace / release; animals and debug sessions never cached), so neither reads the descriptor or the player (pzopt.BodyModelCache)
   public static final boolean DEV_BODY_MODEL_CHECK = bool("devBodyModelCheck", false); // dev: beside every cached body model / settled player recompute stock's answer and count mismatches (body model cache in zombie_batches=)
   public static final int DEV_RAGDOLL_RIDE = integer("devRagdollRide", 7); // dev: ragdolls, bits: 1 = drawn between their last two physics steps like the cars (vehicleSmooth), 2 = no falling motion on a moving car, 4 = arms and legs between the steps too
   public static final int DEV_RAGDOLL_MELEE_HANDOVER = integer("devRagdollMeleeHandover", 0); // dev: ragdollMelee, % of the head's height at the blow at which the ragdoll takes over from the fall clip (0 = RagdollMelee.HANDOVER)
   public static final boolean DEV_RAGDOLL_SOLID = bool("devRagdollSolid", false); // dev: one console line per ragdoll ragdollSolid moves clear of a wall or spreads a hit for, one per corpse ragdollSettle hands over early
   public static final int DEV_RAGDOLL_TRACE = integer("devRagdollTrace", 0); // dev: the first N ragdolls (start pose, the eleven bodies before every physics step) to pzopt-ragdoll-trace.out, for tools/ragdollrig
   public static final boolean DEV_RAGDOLL_LEDGER = bool("devRagdollLedger", false); // pzopt.RagdollLedger evidence: stacks of ragdolls made for characters on no square, where they left it, the ragdoll state at each death (deaths(track/ctl/sim)=), a per-frame off-square check
   public static final boolean ENTITY_UPDATE_LUA_REPLAY = bool("entityUpdateLuaReplay", true); // a worker mid-batch reaching LuaEventManager.triggerEvent captures the event and its arguments instead of dropping them (the first wired run counted 4.38M drops in 26 s — the per-zombie update event, so any mod hooking it was silently dead with the batch on); after the join the game thread replays the captures in queue order — stock's serial event order — still inside the bucket window, so handlers run under the bucket's perObjectMultiplier exactly like stock's inline dispatch. Off = the bare drop guard and its counter, kept for pricing the replay's game-thread cost
   public static final boolean ENTITY_UPDATE_PIPELINE = bool("entityUpdatePipeline", true); // default on since 2026-10-13 with entityUpdatePlayerFirst. With entityUpdateParallel: a bucket batch is dispatched WITHOUT joining, the game thread collects the next bucket (and runs its inline players/vehicles/animals) while the workers run, and the join lands right before the next dispatch (the scheduler override joins after the last bucket). Each batch carries its dispatch-time perObjectMultiplier (pom()), so tasks and the Lua replay see their own bucket's time scale while the game thread is already writing the next one. Off = the synchronous dispatch-then-join shape
   public static final boolean ENTITY_UPDATE_MORE_STATES = bool("entityUpdateMoreStates", true); // zombie pass 2026-10-13: entityUpdateSafeStates also lets ZombieSittingState and GenericDefaultState zombies go to the workers (both states' execute does nothing in single player; the Louisville census found ~310 a frame kept inline by them)
   public static final boolean ENTITY_UPDATE_NEAR_PLAYER = bool("entityUpdateNearPlayer", false); // zombie pass 2026-10-13: with entityUpdateSafeStates, a calm zombie (idle / walking / path finding) within 12 squares of a player goes to the workers too; the 12-square rule dates from when the player updated beside the batch (entityUpdatePlayerFirst now updates it before)
   public static final boolean ENTITY_UPDATE_PLAYER_FIRST = bool("entityUpdatePlayerFirst", true); // with entityUpdatePipeline: a player or a vehicle updates at its place in the bucket loop, before the combined flight is dispatched, instead of in the inline phase under the airborne flight. The player's update writes the zombies it sees (updateLOS -> spotted: target, path) and ran concurrently with those zombies' own updates on the workers: in the brawl rig the horde closed in visibly slower (zombie pass 2026-10-13, harness/brawl.py). First = the non-pipelined order for players
   public static final boolean EMITTER_DEFER = bool("emitterDefer", true); // with entityUpdateParallel: a batched zombie's updateEmitter (FMOD parameters, position, tick) is queued on its task's slot instead of running on the worker, and joinPending runs the queued ticks on the game thread in queue order under the flight's multiplier. Shortens the flight (the ticks serialized on the emitter monitors, against each other and the inline player's combat) and takes the workers off updateEmitter's static tempVectorBonePos scratch. Off = the ticks run on the workers under the emitter locks, as before
   public static final boolean PHYSICS_DEFER = bool("physicsDefer", true); // with entityUpdateParallel: the two Bullet calls a batched zombie's update can make are queued on its task's slot instead of running on the worker, and joinPending makes them on the game thread in queue order under the flight's multiplier. IsoGameCharacter.updateBallisticsTarget (the hitbox of a character a gun is aimed at: add / axis / position / skeleton / remove, five natives) and IsoZombie's RagdollController.vehicleCollision (the ragdoll-versus-car contact test: setRagdollBodyDynamics / resetRagdollBodyDynamics, plus BaseVehicle.testTouchingVehicle on a vehicle the game thread may be updating). Bullet is not thread-safe, a native crash is not catchable by the batch's failure latch, and BallisticsTarget hands the native a public static float[] its own initialize() can replace mid-fill — so this is a crash fix, not a speed one: shooting zombies with the batch on killed the process in both live runs. Off = the calls run on the workers, which is the crash
   public static final int DEV_PIPELINE_ALTERNATE = integer("devPipelineAlternate", 0); // seconds per window, 0 = off: the bucket seam alternates entityUpdatePipeline on/off every N seconds inside ONE run and logs each flip with its epoch, so the frame log splits into paired on/off distributions over the identical zombie population (the repo's devPplAlternate pattern; cross-run comparisons are confounded because a faster build loads more zombies by route start)
   public static final boolean ACTION_GROUP_CACHE = bool("actionGroupCache", true); // IsoZombie holds the "zombie" and "zombie-crawler" ActionGroups instead of asking ActionGroup for them by name (a lower-cased copy of the string and a HashMap probe) twice per zombie per frame
   public static final boolean PROFILER_THREAD_MEMO = bool("profilerThreadMemo", true); // GameProfiler.isValidThread memoised per thread: every performance probe in the game calls it twice and the valid-thread list is an ArrayList of names scanned with String.equals
   public static final boolean PROFILER_IDLE_FAST = bool("profilerIdleFast", true); // GameProfiler probes while nothing records: the two valid threads known by identity, our frame workers never valid, isRunning false until some thread has run the profiler; every zombie update / postupdate asked two ThreadLocals per probe (2.2 % of the game thread on the Louisville horde)
   public static final boolean WORLDGEN_PATTERN_CACHE = bool("worldgenPatternCache", true); // WorldGenUtils.canPlace keeps each placement glob's compiled regex instead of compiling it on every String.matches (~5 % of the allocation, world streamer)
   // mc-gen (Fast Noise / C2ME OpenCL pass, 2026-12-05): first-visit chunk generation on the World Streamer thread
   public static final boolean GEN_SKIP_LATER = bool("genSkipLater", false); // LoadBrandNew generates the chunks of the 2x2 generation block only up to the target in stock order (stock generates all four and keeps one; a chunk's result depends only on the chunks before it)
   public static final boolean GEN_NOISE_MEMO = bool("genNoiseMemo", false); // WorldGenChunk.getBiome / getMapBiome: the 7 simplex values of a square computed once per generation block (pzopt.GenNoise, per-thread LRU of blocks) instead of on every call
   public static final boolean GEN_REGEX_CACHE = bool("genRegexCache", false); // WorldGenChunk.isProtected / cleanChunk: each glob's regex compiled once (as worldgenPatternCache does for canPlace)
   public static final boolean GEN_NOISE_GPU = bool("genNoiseGpu", false); // with genNoiseMemo: the biome noise of every generation block the streamer is handed is computed ahead by a GL 4.3 fp64 compute shader (pzopt.GenGpu, render thread after the swap) and taken by the memo when ready; CPU otherwise
   public static final boolean GEN_NOISE_AHEAD_CPU = bool("genNoiseAheadCpu", false); // with genNoiseMemo, without genNoiseGpu: the same ahead-of-need block noise computed by one background CPU thread (pzopt-gen-ahead, min priority; exact: the generator's own calls)
   public static final boolean DEV_GEN_GPU_CHECK = bool("devGenGpuCheck", false); // dev (mc-gen): every GPU noise value compared with the CPU one (bit-exact count, max abs difference; the GPU value is used either way)
   public static final boolean GEN_FAST_SIMPLEX = bool("genFastSimplex", false); // the world generator's 3D simplex noise through pzopt.FastSimplex (the stock arithmetic with flat tables, bit-identical: FastSimplexTest)
   public static final boolean DEV_GEN_VARIANTS = bool("devGenVariants", false); // dev (mc-gen): with devGenCheck, the gen keys cycle per first-visit chunk (skipLater, memo, regex, fastSimplex alone, all four) so one run pairs each with the stock reference
   public static final boolean DEV_GEN_CENSUS = bool("devGenCensus", false); // dev (mc-gen): per first-visit chunk the map-data load, generation (per chunk kind), basements, foraging, noise calls and their ns -> pzopt-gen.out; game-thread blending / attachments calls in IsoChunk.update
   public static final boolean DEV_GEN_CHECK = bool("devGenCheck", false); // dev (mc-gen): after each LoadBrandNew, stock generation of the same block into pool chunks, the target chunk compared square by square (objects, sprites, rooms, chunk flags) and both generation times recorded (pzopt-gen.out)
   public static final boolean STATS_NO_BOX = bool("statsNoBox", true); // Stats.get without getOrDefault's boxed default: a new Float on every stat read (10 % of the sampled allocation on the Louisville horde)
   public static final boolean STATE_MACHINE_NO_ITER = bool("stateMachineNoIter", true); // StateMachine.getMinimumSimulationLevel walks its substates by index instead of an iterator (10 % of the sampled allocation with tiered zombie updates)
   public static final boolean POSTUPDATE_PARALLEL = bool("postupdateParallel", true); // default on since 2026-10-13 (0 diffs in 692k devPostupdateCheck comparisons at 2,700 zombies). Louisville 120 plan B (2026-10-06): the zombies' postupdate movement (impulse, vehicle resolution, DoCollide, the destination square) computed on the frame workers against a frozen world and committed on the game thread in stock order (pzopt.PostupdateBatch)
   public static final boolean DEV_POSTUPDATE_CHECK = bool("devPostupdateCheck", false); // dev: postupdateParallel, a sample of the split movements recomputed by the stock body and compared field by field (pzopt.PostupdateBatch, counts in the postupdate stats line)
   public static final boolean SEPARATE_MEMO = bool("separateMemo", false); // zombie pass 2026-10-13 (measured, no gain: in-run A/B zomb-12-sepmemo +0.03 ms schedUpdate, 0 diffs in 1.9 M checks; off): inside the separation batch (read-only grid and characters) a neighbour's isSolidForSeparate is computed once per frame per zombie and each frame worker caches the square-to-square blocked answers in its own table (pzopt.SeparateBatch, SeparateMask); same answers
   public static final boolean DEV_SEPARATE_MEMO_CHECK = bool("devSeparateMemoCheck", false); // dev: separateMemo, one memoised answer in 16 also computed directly and compared (separate batch line)
   // ---- zombie redesign pass (2026-10-13, f8-zomb2) ----
   public static final boolean SEPARATE_ASYNC = bool("separateAsync", false); // zombie redesign: the separation batch starts on the frame workers at the end of the scheduler's startFrame and is joined at the top of its update, so it runs under the cell's pre-phases (spotted rooms, chunk map, items, objects) instead of on the game thread's time; a chunk-grid or vehicle-list change in that window recomputes every zombie at the join (pzopt.SeparateBatch)
   public static final boolean ENTITY_UPDATE_STREAM = bool("entityUpdateStream", false); // zombie redesign: the combined entity flight opens as soon as the frame's last player / vehicle has updated in place, and the rest of the buckets' collection publishes each batchable zombie to the running workers (pzopt.UpdateBatch, FrameBatch.runStream); the tasks see what they saw before
   public static final boolean SEPARATE_EDGE_CACHE = bool("separateEdgeCache", true); // zombie redesign: the separation's square-to-neighbour blocked answers kept per frame on the square itself, shared by the separation batch's workers and the game thread (pzopt.SeparateMask)
   public static final boolean DEV_SEPARATE_EDGE_CHECK = bool("devSeparateEdgeCheck", false); // dev: separateEdgeCache, one cached answer in 32 asked of the grid again and compared (separate mask line)
   public static final boolean ENTITY_UPDATE_STREAM_HOIST = bool("entityUpdateStreamHoist", true); // zombie redesign, with entityUpdateStream: the frame's players and vehicles update before the buckets' collection (bucket order kept among them), so the stream opens before the first zombie is collected; a zombie listed before the player is classified after the player's update (a behaviour difference: needs the maintainer's approval)
   public static final boolean POSTUPDATE_NOOP_SKIP = bool("postupdateNoopSkip", true); // zombie redesign, with postupdateParallel: a computed zombie whose square move is the stock call with its own square (already in its list) commits nothing in the loop
   public static final boolean POSTUPDATE_FUSE = bool("postupdateFuse", true); // zombie redesign: a zombie with no target queued for the transition evaluation starts it on the frame workers at once, during the postupdate loop, and when the evaluation changes no state the same task runs its context update and its animator and model update (pzopt.ActionEval stream); the game thread then only finishes it in order
   public static final boolean LUA_SILENT_SKIP = bool("luaSilentSkip", true); // zombie redesign: a batched zombie's OnZombieUpdate is not captured for the replay while no Lua function listens to that event (checked when the entity flight opens; pzopt.UpdateBatch)
   /**
    * gtw-lua (2026-12-04): luaSilentSkip armed on the combined entity flight (UpdateBatch.dispatchCombined) as well. Only
    * dispatchAsync and the stream flight called checkSilent; the combined flight, the 42.23 default path, never did
    * (pzopt-bench.out: luaSilent frames=0 with combinedFrames=6176), so every batched zombie's OnZombieUpdate was captured
    * and replayed into an event without listeners (1,700 a frame on Louisville). On by default since 2026-12-05 (maintainer).
    */
   public static volatile boolean LUA_SILENT_COMBINED; // live (loadLive, GtwLive)
   /**
    * gtw-lua (2026-12-04), dev rig: the silent skip's records are captured anyway and the replay counts each one that would
    * have reached a listener (pzopt-bench.out "luaSilent ... check ok=N diff=M"; diff must be 0 for the skip to be exact).
    */
   public static final boolean DEV_LUA_SILENT_CHECK = bool("devLuaSilentCheck", false);
   public static final boolean POSTUPDATE_ELIGIBLE_ON_WORKER = bool("postupdateEligibleOnWorker", true); // zombie redesign, with postupdateParallel: the movement batch's eligibility test runs in each zombie's task on the workers instead of in the game thread's scan (pzopt.PostupdateBatch)
   public static final boolean POSTUPDATE_VEHICLE_ON_WORKER = bool("postupdateVehicleOnWorker", true); // zombie redesign, with postupdateParallel: a zombie whose move comes within reach of a vehicle resolves it in its task on the worker (PolygonalMap2's lock, polygons brought up to date first) instead of leaving its whole movement to the game thread (pzopt.PostupdateBatch)
   // ---- mod Lua on the per-zombie update event (2026-10-25, worktree lua-zombie; pzopt.LuaZombie) ----
   public static final int LUA_ZOMBIE_HZ = integer("luaZombieHz", 0); // mod Lua: a mod's OnZombieUpdate handler runs on a zombie at most this many times a second (0 = every update, stock); the zombies' phases are spread so every frame carries an equal share (pzopt.LuaZombie)
   public static final boolean LUA_ZOMBIE_LOD = bool("luaZombieLod", true); // mod Lua: the OnZombieUpdate rate by tier (instead of luaZombieHz): near a local player luaZombieLodHz0, else on screen luaZombieLodHz1, off screen luaZombieLodHz2
   public static final int LUA_ZOMBIE_LOD_NEAR = integer("luaZombieLodNear", 12); // mod Lua, luaZombieLod: the near tier's distance to a local player in squares
   public static final int LUA_ZOMBIE_LOD_HZ0 = integer("luaZombieLodHz0", 0); // mod Lua, luaZombieLod: the near tier's rate (0 = every update; the budget never lowers it)
   public static final int LUA_ZOMBIE_LOD_HZ1 = integer("luaZombieLodHz1", 10); // mod Lua, luaZombieLod: the on-screen tier's rate
   public static final int LUA_ZOMBIE_LOD_HZ2 = integer("luaZombieLodHz2", 4); // mod Lua, luaZombieLod: the off-screen tier's rate
   public static final boolean LUA_ZOMBIE_TIME_COMP = bool("luaZombieTimeComp", true); // mod Lua, with a rate: a deferred handler call sees GameTime's multiplier (getMultiplier, getTimeDelta, ...) for the time since its last call on that zombie
   public static final String LUA_ZOMBIE_WRITERS = string("luaZombieWriters", "learn"); // mod Lua, with a rate: handlers the static scan finds writing the zombie: full (every update), learn (at the rate, every update on a zombie the last call changed, for luaZombieHotMs), stagger (at the rate); watch: every mod handler learned, a write being a setter call on the zombie seen by the write barrier in Kahlua's MethodCaller (pzopt.LuaZombieWatch) or a snapshot change
   public static final int LUA_ZOMBIE_HOT_MS = integer("luaZombieHotMs", 1000); // mod Lua, luaZombieWriters=learn: how long a changed zombie keeps its writer handler at every update
   public static final String LUA_ZOMBIE_EXEMPT = string("luaZombieExempt", ""); // mod Lua: handlers kept at every update, "modId" or "modId|file|function", comma-separated (besides LuaZombie.KNOWN)
   public static final boolean LUA_ZOMBIE_CAPTURE_DUE = bool("luaZombieCaptureDue", true); // mod Lua, with a rate: a batched zombie with no handler due is not captured for UpdateBatch's game-thread replay
   public static final int LUA_ZOMBIE_BUDGET_US = integer("luaZombieBudgetUs", 2000); // mod Lua: the deferred handlers' cost a frame is held near this many us by stretching every zombie's interval (LOD: all but the near tier), never beyond luaZombieMaxGapMs; alone (no rate) the base is every update (0 = the fixed rate)
   public static final int LUA_ZOMBIE_MAX_GAP_MS = integer("luaZombieMaxGapMs", 1000); // mod Lua, luaZombieBudgetUs: the longest interval the budget may give a zombie's deferred handlers
   public static final boolean LUA_ZOMBIE_DIRTY_SKIP = bool("luaZombieDirtySkip", false); // mod Lua (risky): a zombie due for its deferred handlers is skipped when its square, state, target, health and mod data are what they were at its last call
   public static final boolean LUA_ZOMBIE_BATCH_API = bool("luaZombieBatchApi", false); // mod Lua: Events.OnZombieUpdateBatch(zombies, elapsed) for mod authors, once a frame with the zombies due (every updated zombie without a rate)
   public static final int LUA_ZOMBIE_CHEAP_US = integer("luaZombieCheapUs", 0); // mod Lua, with a rate: a handler whose mean cost a call (EWMA) is below this many us runs every update (deferring it saves little and keeps its guard exact); 0 = every mod handler at the rate
   public static final boolean LUA_ZOMBIE_COST = bool("luaZombieCost", false); // mod Lua: each OnZombieUpdate handler's cost per call (EWMA) in the lua zombie log lines
   public static final boolean LUA_ZOMBIE_DISPATCH = bool("luaZombieDispatch", false); // mod Lua, measurement: our dispatch with every handler at every update (the loop's own cost against the stock Event.trigger)
   public static final boolean LUA_ZOMBIE_OUT = bool("luaZombieOut", false); // mod Lua, measurement: pzopt-luazombie.out, one row a frame (dispatch, replay, calls, skips), also with every key off
   public static final boolean LUA_ZOMBIE_COST_SHARE = bool("luaZombieCostShare", false); // mod Lua, with luaZombieBudgetUs: a deferred handler's interval grows with the square root of its cost a call (1, 2, 4 or 8 times the cheapest one's): for the same budget the shortest mean interval over the handlers
   public static final boolean DEV_LUA_ZOMBIE_ALPHA = bool("devLuaZombieAlpha", false); // dev: the flicker check, reversals of the on-screen zombies' target / drawn alpha a frame (pzopt.LuaZombieAlpha, pzopt-luazombie.out alpha_* columns)
   public static final int DEV_LUA_ZOMBIE_CHECK = integer("devLuaZombieCheck", 0); // dev: the dual-evaluation rig, on one zombie in N a frame every deferred handler runs anyway and the zombie's state before / after says what the skip would lose (lua zombie check lines)
   public static final String DEV_LUA_ZOMBIE_VARIANTS = string("devLuaZombieVariants", ""); // dev: OnZombieUpdate rates compared within one run, "hz[:lod][:b<us>][:watch][:n<near>][:w]" (w = luaZombieCostShare) items separated by ';' ("0" = the stock dispatch, b = luaZombieBudgetUs), cycled every devLuaZombieCycleMs (pzopt-luazombie.out ab column = the variant index)
   public static final int DEV_LUA_ZOMBIE_CYCLE_MS = integer("devLuaZombieCycleMs", 230); // dev: devLuaZombieVariants' slice length
   public static final boolean DEV_GT_APPEND = bool("devGtAppend", false); // dev: pzopt-gtab.out is appended to instead of rewritten by each process (a benchmark chain runs one process per pass; harness/benchmark-run.sh removes the file at the chain's start)
   public static final boolean LUA_COLLIDE_DEDUPE = bool("luaCollideDedupe", false); // mod Lua: OnCharacterCollide / OnObjectCollide fire once per (object, other) pair a frame (pzopt.LuaCollide)
   public static final int POSTUPDATE_STREAM_MIN = integer("postupdateStreamMin", 128); // zombie redesign: postupdateFuse's early stream and postupdateClean run only in a frame with at least this many zombies in the movement queue (below it the synchronous shape: the stream's wake and join cost more than a handful of zombies save, -2.5 % fps on the 600 fps drive)
   public static final boolean POSTUPDATE_CLEAN = bool("postupdateClean", true); // zombie redesign, with postupdateParallel + postupdateNoopSkip: a zombie whose square move is a no-op and whose remaining postupdate needs nothing of the game thread (no target, no hits, states without side-effecting condition variables, head on the evaluation task) finishes it in its movement task, and the bucket loop skips it by reference (pzopt.PostupdateBatch, IsoZombie.pzoptCleanPostupdate)
   public static final boolean DEV_CLEAN_EARLY = bool("devCleanEarly", false); // dev: postupdateClean as before the f8-cleanfix (2026-10-13), the rig's control arm: a clean zombie's evaluation published before the bucket loop and nothing put back for a clean zombie the loop never reached (stock skips the entry after one that removes itself) — inexact
   public static final boolean DEV_CLEAN_SKIP_CHECK = bool("devCleanSkipCheck", false); // dev: postupdateParallel / postupdateClean, every movement-queue zombie the bucket loop did not reach (stock never runs its postupdate that frame) compared, after the frame's postupdate and its streams, with its state before the movement batch (pzopt.PostupdateBatch, counts in the postupdate stats line)
   public static final boolean ECS_VALUES_CACHE = bool("ecsValuesCache", true); // zombie redesign: an entity's ECS component values kept as an array (cleared when a component is set or removed) so the per-frame visits iterate without an iterator (13 MB/s of allocation on Louisville)
   public static final boolean IS_LOCAL_FAST = bool("isLocalFast", true); // zombie redesign: IsoGameCharacter.isLocal() answers true at once in single player (what its network component lookup answers there), 6.5 % of the entity flight
   public static final boolean ENTITY_UPDATE_ALERTED = bool("entityUpdateAlerted", false); // zombie redesign: a zombie in ZombieTurnAlerted (turning toward a heard sound) is one of the calm states that update on the frame workers (IsoZombie.pzoptBatchSafe)
   public static final boolean ZOMBIE_LATE_APPLY = bool("zombieLateApply", false); // zombie redesign 2 (f8-zomb3, behaviour difference approved 2026-10-13, off until the maintainer has seen the checks): the queued zombies' transition apply, anim events and animator finish (ActionEval / AnimParallel apply) run at IsoWorld.FinishAnimation instead of the end of the postupdate, so the evaluations and fused animators on the frame workers overlap the rest of the frame's logic (pzopt.ZombieLate)
   public static final boolean RAND_WORKER_AHEAD = bool("randWorkerAhead", true); // on by default since 2026-12-27. randPerWorker: the workers' generators are built on a background thread when the world starts; a CellularAutomatonRNG takes ~10 ms to construct, and each worker built its own at its first draw, a 10 ms frame per worker
   public static final boolean RAND_PER_WORKER = bool("randPerWorker", true); // zombie redesign round 3 (f8-zomb3, statistically identical, not bit-identical; on by default since 2026-10-14, maintainer): each frame worker draws Rand from its own generator instead of the game's lock-guarded one (pzopt.WorkerRand)
   public static final boolean ANIMAL_LOS_SKIP = bool("animalLosSkip", false); // zombie redesign round 3 (f8-zomb3): an idle animal (spottedChr null, lastAlerted 0) with no zombie within 12 squares (when it flees zombies) and no player within 11 skips its updateLOS walk, which would change nothing (pzopt.AnimalLosSkip)
   public static final boolean DEV_ANIMAL_LOS_SKIP_CHECK = bool("devAnimalLosSkipCheck", false); // dev: animalLosSkip runs the stock walk anyway for every skipped animal and counts any change (mismatches must stay 0)
   public static final boolean ENTITY_UPDATE_ANIMALS_INLINE = bool("entityUpdateAnimalsInline", false); // zombie redesign round 3 (f8-zomb3, behaviour difference against today's default, off until the maintainer says): animals (IsoAnimal extends IsoPlayer, so entityUpdatePlayerFirst moved them with the players) update in the inline phase under the zombies' flight again instead of before it, as its runway (pzopt.UpdateBatch.playerFirst)
   public static final boolean ZOMBIE_DRAW_LATE = bool("zombieDrawLate", false); // zombie redesign 3 (f8-zomb3, behaviour difference approved 2026-10-13, off until the maintainer has seen the checks): the zombies' bone batch runs on a background lane of the frame workers through the render and the frame draws each in-flight zombie with the pose of its previous bone update (a copy taken when its bone math is queued); joined at the next frame's update (pzopt.ZombieLate, AnimBatch)
   public static final int FRAME_THREADS_ALT = integer("frameThreadsAlt", 0); // dev (zombie redesign): the frame worker count of the "on" half of an alternation of bit frameThreadsAlt (an in-run A/B of the pool size); 0 = off
   public static final boolean DEV_SEPARATE_ASYNC_CHECK = bool("devSeparateAsyncCheck", false); // dev: separateAsync, one zombie in 8 recomputed at the join and compared with its asynchronous result (separate batch line)
   public static final boolean NEAR_VEHICLE_GRID = bool("nearVehicleGrid", true); // zombie pass 2026-10-13: getNearVehicle / isNearSirenVehicle answer "no vehicle" from one per-frame grid of the chunk map (a summed-area table of the chunks holding a vehicle) instead of 16 chunk lookups per character; any other answer runs the stock loop (pzopt.VehicleNear, VehicleList)
   public static final boolean DEV_NEAR_VEHICLE_CHECK = bool("devNearVehicleCheck", false); // dev: nearVehicleGrid, one "no vehicle" answer in 16 also runs the stock loop and counts a difference (pzopt.VehicleNear, zombie_batches= line)
   public static final boolean ZOMBIE_REUSE_SPREAD = bool("zombieReuseSpread", false); // Louisville 120 item 3 (2026-10-06): the zombies leaving the world are reset for reuse oldest first under zombieReuseBudgetUs a frame instead of all in their frame (a chunk row leaving the grid downtown: ~10 ms of resets in one frame; pzopt.ReuseSpread). Intended difference: the reset's random draws come later
   public static final int ZOMBIE_REUSE_BUDGET_US = Math.max(0, integer("zombieReuseBudgetUs", 300)); // zombieReuseSpread: resets a frame stop after this much time (at least backlog / zombieReuseDrainFrames)
   public static final int ZOMBIE_REUSE_DRAIN_FRAMES = Math.max(1, integer("zombieReuseDrainFrames", 60)); // zombieReuseSpread: the queue empties within this many frames whatever the budget
   public static final int ZOMBIE_SIM_LOD_STEPS = Math.max(1, integer("zombieSimLodSteps", 1)); // how many extra simulation-level steps zombieSimLodTiles may take, each at twice the distance of the previous one
   public static final int ZOMBIE_MODEL_ADD_BUDGET_US = Math.max(0, integer("zombieModelAddBudgetUs", 500)); // 500 by default since 2026-10-15 (maintainer, round 11, timing only); IsoWorld.sceneCullZombies: zombies getting a 3D model this frame (ModelManager.Add, model + clothing) stop after this much time; the rest stay flat sprites a frame longer (0 = stock, all at once; 500 measured on Louisville). With zombieFirstSightSprite a zombie put off is drawn as its lit sprite (pzopt.FirstSight.newSprite)
   public static final boolean ZOMBIE_LOD_DYNAMIC = bool("zombieLodDynamic", false); // how many zombies get a 3D model (stock 510) and blend their animations (stock 20) follows the frame cap: lowered while frames miss it, raised back while there is headroom (pzopt.ZombieLod)
   public static final int ZOMBIE_LOD_MIN_3D = Math.max(0, integer("zombieLodMin3d", 128)); // zombieLodDynamic's floor for zombies drawn as 3D models (the rest are flat sprites)
   public static final int ZOMBIE_LOD_MIN_BLEND = Math.max(0, integer("zombieLodMinBlend", 6)); // zombieLodDynamic's floor for zombies that blend their animations
   public static final int ZOMBIE_LOD_FIXED_3D = Math.max(0, integer("zombieLodFixed3d", 0)); // zombieLodDynamic: a fixed number of zombies drawn in 3D (the nearest) instead of the frame-cap controller; 0 = the controller
   public static final int ZOMBIE_LOD_SPRITE_LIGHT = Math.max(0, integer("zombieLodSpriteLight", 60)); // 60 by default since 2026-10-14 (maintainer; without zombieLodDynamic it lights only zombieFirstSightSprite's new-zombie sprites): zombieLodDynamic: the flat zombie sprites drawn in this percentage of their square's light instead of black (0 = stock), closer to the lit 3D zombies beside them
   public static final int ZOMBIE_LOD_HYSTERESIS = Math.max(0, integer("zombieLodHysteresis", 16)); // zombieLodDynamic: a zombie drawn in 3D keeps its model while it ranks within this many places past the 3D cap (new ones need a place inside it), so the group's edge does not flip while zombies walk or turn into view
   public static final int ZOMBIE_LOD_FADE_MS = Math.max(0, integer("zombieLodFadeMs", 300)); // zombieLodDynamic: a zombie switching between 3D model and flat sprite crossfades over this long (both drawn, the model fading); 0 = the stock instant switch
   public static final int ZOMBIE_LOD_UNCAPPED_FPS = Math.max(0, integer("zombieLodUncappedFps", 0)); // zombieLodDynamic's target while uncapped; 0 = stock detail when uncapped
   // gtw-ladder (2026-12-04): zombie fidelity under a time budget (pzopt.ZombieLadder). Behaviour changes, off by default, single player only.
   public static volatile boolean ZOMBIE_LADDER; // live (loadLive, GtwLive); the update tier of each drawn 3D zombie outside zombieLadderNear and the 3D-model cap follow the game thread's frame step against a budget (the cap, or zombieLadderTargetFps uncapped): occluded then farthest zombies drop a tier first (at most zombieLadderMaxDrop), then the model cap falls towards zombieLodMin3d; never below the zombie's own minimum level (getMinimumSimulationLevel)
   public static volatile int ZOMBIE_LADDER_TARGET_FPS; // live (loadLive, GtwLive); zombieLadder's target while uncapped; 0 = no target (stock fidelity uncapped)
   public static volatile int ZOMBIE_LADDER_NEAR; // live (loadLive, GtwLive); zombieLadder / zombieRateFloor: zombies within this many tiles of any player keep stock's update tier
   public static volatile int ZOMBIE_LADDER_MAX_DROP; // live (loadLive, GtwLive); zombieLadder / zombieRateFloor: at most this many tiers below full for a drawn 3D zombie (2 = every fourth frame)
   public static volatile boolean ZOMBIE_OFFSCREEN_MIN; // live (loadLive, GtwLive); zombies off every player's screen and outside zombieLadderNear update at their minimum tier (usually every 16th frame), as stock does for an off-screen zombie that once had a 3D model; on 42.23 the others (never drawn: doRender stays true, not scene-culled) stay at the full tier above 55 fps
   public static volatile int ZOMBIE_OFFSCREEN_TIER; // live (loadLive, GtwLive); the tier zombieOffscreenMin and the ladder's off-screen segment give (0 = every 16th frame, 1 = 8th, 2 = 4th, 3 = 2nd; never below the zombie's minimum tier; 2 by default: it saves about what 0 saves, ~0.9 ms of game thread in Louisville, without the slowdown): on 42.23 a zombie at the 1/16 tier covers about half the ground it covers at full (stock's own culled zombies too), one at 1/2 the same
   public static volatile boolean ZOMBIE_TIER_LATCH; // live (loadLive, GtwLive); every tier change of a zombie (stock's and the ladder's) made time-exact: a coarser tier only on a frame where its next update is credited exactly the frames elapsed, a finer one (unless its minimum tier, a fight or a ragdoll, asks for it at once) on the frame after its next coarse update, so no frame is lost either (stock switches at once: up to m - 1 frames of a 1/m zombie's movement are dropped each time it goes finer)
   public static volatile boolean ZOMBIE_RATE_FLOOR; // live (loadLive, GtwLive); a drawn 3D zombie outside zombieLadderNear updates every 2nd / 4th frame as long as its own update rate stays at or above zombieRateFloorHz (at 170 fps every 2nd frame, at 240 every 4th); with zombieLadder the floor bounds the ladder's drops instead
   public static volatile int ZOMBIE_RATE_FLOOR_HZ; // live (loadLive, GtwLive); zombieRateFloor: the lowest update rate of a drawn zombie
   public static final boolean DEV_LADDER_CENSUS = bool("devLadderCensus", false); // dev (gtw-ladder): pzopt-ladder.out, per frame the zombies per update tier split into drawn 3D / drawn sprite / not drawn, the updates per tier, the game-thread ns of each tier's bucket loops, the time credited per update against the frames elapsed (the 42.11 speed bug check) and the distance moved per class (harness/ladder.py)
   public static final int DEV_LADDER_FORCE_TIER = Math.max(-1, Math.min(4, integer("devLadderForceTier", -1))); // gtw-ladder mechanism rig: every zombie at this tier (0 = 1/16 .. 4 = full; never below its minimum tier; -1 = off), alternated in-run with devGtAlternateKeys=zombieForceTier
   public static final int DEV_LADDER_TRACE_MOD = integer("devLadderTraceMod", 0); // gtw-ladder mechanism rig: with devLadderCensus, every zombie whose id is a multiple of N logs each of its updates to pzopt-ladder-trace.out (0 = off)
   public static volatile boolean ZOMBIE_SEPARATE_SCALE; // live (loadLive, GtwLive); gtw-ladder (single player): a zombie updated at a coarser tier (every m frames) steps out of an overlap with another character by 1-(7/8)^m of it per update, the share m full-rate updates would have taken, instead of stock's 1/8 per update whatever the tier (off: stock)
   public static volatile boolean ZOMBIE_GROUP_TICK; // live (loadLive, GtwLive); gtw-ladder (single player): ZombieGroupManager acts on an idle zombie only on the one frame a second its tick is 0, so a zombie updated every m frames got its group step (rally to the leader, spread out) once per m seconds on average; with this key it takes the latest tick if it fell in the m frames its update covers (off: stock)
   public static final int ZOMBIE_CHECK_SPREAD = integer("zombieCheckSpread", 0); // experiment: a zombie's thump probe (the "is something thumpable in front of me" grid test) runs on one frame in N, spread by zombie id; 0 or 1 = stock, every frame. It must not cover the visible-to-player test: that one also decides whether the zombie is drawn
   public static final boolean ZOMBIE_CULL_SORT_FAST = bool("zombieCullSortFast", true); // IsoWorld.sceneCullZombies: one relevance score per zombie and a primitive key sort instead of a comparator sort that recomputes both scores per comparison; same order
   public static final boolean LIGHTING_READ_PARALLEL = bool("lightingReadParallel", true); // the pre-pass drain of the lighting queue reads its chunk levels on the frame workers, one task per level (pzopt.LightingBatch; FBORenderCell.pzoptFlushPendingLighting, LightingJNI override); the room-seen / meta hooks are applied by the game thread after the join
   public static final boolean DEV_LIGHTING_READ_CHECK = bool("devLightingReadCheck", false); // dev: after a parallel lighting batch re-read one square in sixteen on the game thread and count squares whose stored fields differ from the native's answer
   public static final boolean DEV_STREAM_RACE = bool("devStreamRace", false); // dev (gtw-lateapply, 2026-12-04): the rig of the postupdate stream's task failures. A game-thread write into a zombie whose evaluation task is still out after ActionEval.settle (the unsynchronised access) is counted, and the task is held inside its evaluation while the write goes through (ActionContext.setCurrentState releases it in the gap between its clear and its new state, the 2026-10 NPE); every evaluation also reads the context's write count before and after (overlaps). Counts on the action eval log line
   public static final boolean DEV_SETTLE_OFF = bool("devSettleOff", false); // dev (gtw-lateapply): the control arm of devStreamRace, the shape before the 2026-10-13 fix: ActionEval.settle neither waits for nor runs an out evaluation, and neither it nor resetForReuse finishes a held zombieLateApply apply first. Never in a measurement run
   public static final boolean DEV_ACTION_EVAL_CHECK = bool("devActionEvalCheck", false); // dev: evaluate every batched transition set again on the game thread at apply time and count / log disagreements with the worker's result
   public static final boolean DEV_ACTION_EVAL_UNIT_MULTIPLIER = bool("devActionEvalUnitMultiplier", false); // dev: reproduce the bug fixed on 2026-09-22 (deferred postupdate ran at perObjectMultiplier 1, a reduced-simulation zombie counted each thump up to 16 times)
   public static final boolean SKIN_TRANSFORMS_PRECOMPUTE = bool("skinTransformsPrecompute", true); // the worker that updated a zombie's bones also multiplies them into the skin-transform sets its models used last frame, so the render phase finds them computed (AnimationPlayer.pzoptPrecomputeSkinTransforms; only with animBonesParallel)
   public static final boolean SKIN_PALETTE_PRECOMPUTE = bool("skinPalettePrecompute", true); // the worker also stores each precomputed skin-transform set as the shader palette buffer, so initMatrixPalette is one bulk copy (AnimatedModel override; needs skinTransformsPrecompute)
   public static final boolean SHADOW_PREP = bool("shadowPrep", true); // the worker that updated a zombie's bones also computes its shadow ellipse (pzopt.ShadowPrep); IsoZombie.calculateShadowParams serves it until the next update
   public static final boolean BONE_INDEX_CACHE = bool("boneIndexCache", true); // AnimationPlayer.getSkinningBoneIndex keeps the last few name -> index answers per skinning data (the shadow of every drawn character asked for three names per frame through two HashMap probes each)
   public static final boolean ECS_LOOKUP_FAST = bool("ecsLookupFast", true); // ECSComponent.getECSClass memoised per class, ECSEntity.tryGetECSComponent without the null checks and the reflective cast; IsoZombie keeps its StateMachineComponent in a field so getStateMachine / getActionContext / getCurrentState / isCurrentState / getVariable are field reads (stock: a class walk + a HashMap probe per call, ~5 % of the game thread on the Louisville horde)
   public static final boolean ACTION_CONDITION_FAST = bool("actionConditionFast", true); // CharacterVariableCondition: a boolean or int animation variable is compared from its typed getter instead of being printed to a string and parsed back per transition per frame (same result; floats and strings keep the stock path)
   public static final boolean CHAR_DRAW_PREP = bool("charDrawPrep", true); // the characters draw of the render phase: the on-screen zombies' draw data (ModelInstance.updateLights, ModelSlotRenderData.initModel + init, the camera record) built on the pass's own threads before the sequential enqueue pass (pzopt.CharDraw; FBORenderCell.renderMovingObjects, TextureDraw + ModelInstance overrides; the loop also skips the shadow call that returns without drawing for culled atlas zombies); players, animals, vehicles, fake-dead and hand-model zombies keep the stock path
   public static final boolean ZOMBIE_ATLAS_FAST = bool("zombieAtlasFast", true); // a culled zombie drawn as an atlas sprite (no active model, ~1,100 of the 1,600 on-screen objects of the Louisville horde) is drawn through a flat copy of its render chain (IsoZombie.pzoptRenderAtlas: the same tests, writes and sprite call as IsoZombie.render -> IsoGameCharacter.render, without the virtual chain); anything else falls back to the stock chain
   public static final boolean DEV_CHAR_DRAW_SKIP = bool("devCharDrawSkip", false); // dev oracle (gtw-chars 2026-12-04): the zombies of the moving-objects loop are not drawn (with devGtAlternateKeys=devCharDrawSkip in one half only): the most a recorder of that loop could take off the game thread
   public static final int DEV_CHAR_DRAW_TIMING = integer("devCharDrawTiming", 0); // dev (gtw-chars 2026-12-04): the moving-objects pass timed per object and kind (atlas / model / stock-chain zombie, animal, vehicle, other), entries written and shadow calls, as a "char timing:" line of the periodic log (pzopt.CharRecord); 2 adds sub-timers inside the flat zombie path
   // mc-entcull (2026-12-05, docs/findings-mc-entcull-2026-12-05.md): zombies on screen but out of the player's sight (pzopt.EntCull); all off by default
   public static final boolean UNSEEN_NO_DRAW = bool("unseenNoDraw", false); // the characters draw's walk leaves a zombie whose draw is a no-op (alpha and target alpha 0, not fake dead) out of the on-screen list: the per-object loop never visits it (exact; off with reflections or sun shadows on, which take every on-screen character)
   public static final boolean DEV_UNSEEN_NO_DRAW_CHECK = bool("devUnseenNoDrawCheck", false); // dev: with unseenNoDraw, the stock per-object path runs for every left-out zombie after the loop; one that writes a sprite entry, adds a shadow or changes its alpha is counted (ent_cull= in pzopt-bench.out)
   public static final boolean UNSEEN_NO_BONES = bool("unseenNoBones", false); // a zombie that keeps its 3D model while no player sees it (alpha and target alpha 0) takes the non-visual animation update (track tick, angles, deferred movement) instead of the bone math; the first bone reader after a skipped update (the draw on the frame it comes into sight) computes the pose of the tracks as they stand (AnimationPlayer.pzoptEcRefresh); single player
   public static final boolean ZOMBIE_UNSEEN_MIN = bool("zombieUnseenMin", false); // behaviour change, single player: a zombie inside the screen rectangle that the cull pass left without a model (out of sight) and farther than zombieLadderNear updates at zombieUnseenTier; the on-screen part of zombieOffscreenMin as its own key
   public static final int ZOMBIE_UNSEEN_TIER = Math.max(0, Math.min(3, integer("zombieUnseenTier", 2))); // the tier zombieUnseenMin gives (0 = every 16th frame, 1 = 8th, 2 = 4th, 3 = 2nd; never below the zombie's minimum tier)
   public static final boolean CALM_ZOMBIES = bool("calmZombies", false); // behaviour change, single player: a zombie nobody sees, without a target or a 3D model, that stands idle or wanders leaves the per-frame loops and is kept as a row in packed arrays (pzopt.Calm); it is updated about once a second while idle (every 16th frame, with simRateHz every 16th simulation step, while it walks) and is a full zombie again on the frame after a player could see it, a sound, a vehicle, a hit or a script reaches it
   public static final boolean DEV_CALM_CENSUS = bool("devCalmCensus", false); // dev: how many zombies could be calm and which test keeps the others from it, per frame (gt_offload= in pzopt-bench.out), also with calmZombies off
   // camera cull (2026-12-11, the EntityCulling idea of the Minecraft-mods video for the iso camera): pzopt.CamCull, off by default
   public static final boolean ZOMBIE_CAMERA_CULL = bool("zombieCameraCull", false); // a zombie the player sees but a building hides from the camera (a roof, an upper floor, a tall wall nearer the camera over every pixel its body could cover, read from the chunk textures' own baked depth reduced to 32 px cells on the GPU) is not prepared or drawn as a 3D model: the GPU would have rejected every fragment by the depth test; everything else of its draw stays stock. Off under reflections, sun / entity shadows, mirrors, occluded outlines, foliage sway, the sprite filter, farLod, split screen; GL 4.3 + buffer storage only
   public static final int ZOMBIE_CAMERA_CULL_BUDGET = Math.max(0, Math.min(32, integer("zombieCameraCullBudget", 4))); // zombieCameraCull: chunk textures whose depth is reduced to a cell grid per frame at most (only while zombies are tested; a texture re-baked waits for its new grid, the zombie is drawn meanwhile)
   public static final int ZOMBIE_CAMERA_CULL_MARGIN_PX = Math.max(0, Math.min(64, integer("zombieCameraCullMarginPx", 12))); // zombieCameraCull: world pixels added round a zombie's body box (camera jiggle fix, the upscaler's jitter, sampling)
   public static final boolean DEV_ZOMBIE_CAMERA_CULL_CHECK = bool("devZombieCameraCullCheck", false); // dev: zombieCameraCull draws every zombie it hid anyway inside a GL_SAMPLES_PASSED query (the picture stays stock); hidden zombies with a sample passed are wrong culls, counted on the cam_cull line (needs hordeBatch=off)
   public static final boolean DEV_OFFSCREEN_NOT_UNSEEN = bool("devOffscreenNotUnseen", false); // dev: zombieOffscreenMin leaves the on-screen unseen zombies alone (the split measurement of its two parts)
   public static final boolean DEV_ENT_CULL_CENSUS = bool("devEntCullCensus", false); // dev: pzopt-entcull.out and ent_cull= in pzopt-bench.out, per cull pass the zombies by sight class with model / tier / distance, unseen stretch lengths, the age of the last update at first sight, the draw list by alpha, corpse shadows, per-frame squares by sight
   public static final boolean DEV_ENT_CULL_TIMING = bool("devEntCullTiming", false); // dev: times IsoWorld.sceneCullZombies' per-zombie loop (the screen-rectangle and sight test of every zombie) and the whole pass, nothing else added to the loop (ent_cull= in pzopt-bench.out): the most an off-thread visibility pass could take off the game thread
   // game-thread offload pass (2026-09-27, docs/findings-gt-offload-2026-09-27.md)
   public static final boolean RENDER_PREP_PARALLEL = bool("renderPrepParallel", true); // each on-screen character's sun visibility (capsule shadows) and water proximity (reflections) computed on the frame workers while the game thread composites, read where the character is drawn (pzopt.RenderPrep)
   public static final boolean PPL_PACK_PARALLEL = bool("pplPackParallel", true); // pixelLight: the lattice levels of a frame packed on the frame workers, each into its own block (pzopt.PixelLight)
   public static final boolean PPL_TORCH_NEAR_CHUNK = bool("pplTorchNearChunk", true); // pixelLight: the torch reach tested once per chunk level, the per-square test only in a chunk a torch reaches
   public static final boolean SCHEDULER_CLASSIFY_PARALLEL = bool("schedulerClassifyParallel", true); // the update scheduler's per-object simulation level computed on the frame workers, the buckets filled by the game thread in list order (MovingObjectUpdateScheduler.startFrame)
   public static final boolean SCHEDULER_FILL_PARALLEL = bool("schedulerFillParallel", true); // on by default since 2026-10-15 (maintainer); f9-los (2026-10-15), with schedulerClassifyParallel: the rest of the scheduler's startFrame off the game thread: the missing-square test and the frame-mod tests move into the classification task, a zombie's minimum simulation level is read through the ecsLookupFast field (the component map probe was ~70 % of the classification on the flip), and the task also makes every read of the bucket fill (id modulo the frame mod, player / vehicle, zombie, due), so the game thread fills the buckets in the set's order from arrays without touching an object. Exact (devSchedFillCheck)
   public static final boolean DEV_SCHED_FILL_CHECK = bool("devSchedFillCheck", false); // dev: schedulerFillParallel, every bucket list compared with a serial fill of the same classification (mismatches on the gt_offload= line)
   public static final boolean ANIMAL_LOS_FAST = bool("animalLosFast", true); // IsoAnimal.updateLOS: a zombie whose spotted() call can only clear spottedChr and tick lastAlerted (an animal that does not flee zombies, or a zombie farther than 10 squares at the stock distance) is counted instead of called, the ticks applied in one exact step before the next call that can act (the same fold as PR #35's far-zombie skip)
   public static final boolean ANIMAL_PRELOAD = bool("animalPreload", false); // tail pass 2026-10-13: every animal type's animation set and action group parsed on a background thread from the loading screen (pzopt.AnimalPreload) instead of on the game thread in the chunk hand-off that first spawns one (15-37 ms frames)
   public static final boolean ANIMAL_LOS_WALK = bool("animalLosWalk", false); // tail pass 2026-10-13: IsoAnimal.updateLOS (with animalLosFast) walks an array of the cell set's entries in its iteration order, rebuilt when the set changed (pzopt.CellObjectSet), reading live values; an idle animal (spottedChr null, lastAlerted 0) reads only x / y of zombies farther than 10 squares (their fold tick changes nothing). Exact (devAnimalLosCheck)
   public static final boolean DEV_ANIMAL_LOS_CHECK = bool("devAnimalLosCheck", false); // dev (tail pass): every animalLosWalk walk checked against the stock fold walk's events listed from the live set (pzopt.AnimalLosWalk)
   public static volatile boolean ANIMAL_LOS_SNAPSHOT; // live (loadLive, GtwLive); IsoAnimal.updateLOS (with animalLosFast) scans one per-frame snapshot of the zombies and players (pzopt.AnimalLosSnapshot) instead of walking the cell's whole object set per animal: 10 % of the game thread on the Louisville horde. Zombie positions are the frame's first animal update's (an intended edit)
   public static volatile boolean ANIMAL_LOS_SNAPSHOT_EXACT; // live (loadLive, GtwLive); gtw-islands 2026-12-04, with animalLosSnapshot: the snapshot is built again at the next animal after any in-place update of an entity that is not an animal (a player, a vehicle, a zombie updating in the loop: what could move a zombie between two animals) and whenever the cell's object set changed (pzopt.CellObjectSet's add counter with its size), so every animal reads what the stock walk would read at its own moment; devAnimalLosSnapshotCheck counts any difference (pzopt.AnimalLosSnapshot)
   public static final boolean DEV_ANIMAL_LOS_SNAPSHOT_CHECK = bool("devAnimalLosSnapshotCheck", false); // dev (gtw-islands): every animalLosSnapshot walk first walks the live object set as the snapshot does and compares entries, zombie positions and filters (and, per animal, the level / near / distance decisions); census line "animal los snapshot check"
   // mc-entity (2026-12-05): the entity side of Lithium and C2ME's math, every key off by default, no menu entries (docs/findings-mc-entity-2026-12-05.md)
   public static final boolean DEV_ENT_CENSUS = bool("devEntCensus", false); // dev (mc-entity): pzopt.EntTiming's hooks count and time ray casts, action evaluations, bone math and square lookups into the e_* columns of pzopt-gtab.out (needs a devGtAlternate run, e.g. keys entNoop)
   public static final int ACTION_EVAL_CHANGE = Math.max(0, Math.min(3, integer("actionEvalChange", 0))); // mc-entity (Lithium AI memory-change tracking; pzopt.EvalMemo): 1 = a zombie's worker-side transition evaluation reads each variable once (the conditions of a state name the same variables many times); 2 = also, after an evaluation that changed nothing the context keeps the operand values of each transition's first failing condition and skips the next evaluation in the same state while they are equal; 3 = as 2 but keeping every variable the state names (the first draft). Exact (dual check devActionEvalCheck); single player (the worker-side evaluation only)
   public static final boolean CONDITION_DIRECT = bool("conditionDirect", true); // x3d anim (2026-12-26; pzopt.VarOps): the 24 variables a zombie's transition conditions ask for most are read with the zombie's own getter instead of through its slot and lambda objects. The same values (devConditionDirectCheck)
   public static final boolean DEV_CONDITION_DIRECT_CHECK = bool("devConditionDirectCheck", false); // dev: every conditionDirect read also through the slot, compared (pzopt-bench.out condition_direct=)
   public static final boolean FRAME_WORKERS_FEW_CORES = bool("frameWorkersFewCores", true); // x3d anim (2026-12-26): the per-frame zombie batches (updates, bones, transitions, animator, separation, player line of sight, lighting reads, character drawing) ask for frame workers (frameThreads, at most CPUs - 1), not for a chunk pool wider than one. workers is 1 with 4 or fewer logical CPUs and in the low-end presets, which had switched all of them off there while the frame workers sat idle
   public static final boolean BONE_MATH_FAST = bool("boneMathFast", false); // mc-entity (C2ME native math, scalar half; pzopt.BoneMath): the worker-side skin palette store writes each bone matrix into a scratch float[] and the buffer takes them in one bulk put instead of sixteen FloatBuffer puts a matrix. Bit-identical (BoneMathTest)
   public static final boolean WEATHER_PARTICLES_PARALLEL = bool("weatherParticlesParallel", false); // the weather particle cells built on the frame workers
   public static final boolean BAKE_PREP_PARALLEL = bool("bakePrepParallel", false); // chunk-level bake preparation (render lists, occlusion) on the frame workers (pzopt.BakePrep)
   public static final boolean ZOMBIE_STATS_FOLD = bool("zombieStatsFold", true); // the zombies' distance statistics (walked / ran / crawled) summed in the zombies' order through the update loop and written back once after it, the achievement check once per statistic instead of once per zombie (pzopt.ZombieStats; bitwise the same totals)
   public static final boolean AO_CONTEXT_PARALLEL = bool("aoContextParallel", true); // ambient occlusion / sun shadows: the bake's world masks (vegetation, trees, exterior, walls, far column heights) of every bake of a frame computed at once on the frame workers in ChunkAo.flush instead of one by one inside each bake
   public static final boolean TRANSLUCENT_ORDER_CACHE = bool("translucentOrderCache", true); // the per-frame translucent pass keeps each level's merged, sorted square order and reuses it while the level's three square lists are unchanged (pzopt.TranslucentOrder)
   public static final boolean DEV_TL_ORDER_CHECK = bool("devTlOrderCheck", false); // dev: translucentOrderCache, every reused order compared with the stock merge and sort (gt_offload=)
   public static volatile boolean TILE_RECORD_PARALLEL; // live (loadLive, GtwLive); the per-frame translucent tile pass recorded per chunk on the frame workers (pzopt.TileRecord / DrawRecorder; SpriteRendererStates + IOpenGLState overrides route a recording thread's draws and GL state to its own list) and spliced into the frame's draw list in stock order; objects a worker may not draw are drawn by the game thread at their place in the stream
   public static final boolean TILE_RECORD_ASYNC = bool("tileRecordAsync", true); // tileRecordParallel: every level's units handed to the workers in one batch after the chunk composite, recorded while the game thread draws the players, moving objects, water and attachments; the first translucent pass joins (false: one blocking batch per level's pass)
   public static final boolean TILE_RECORD_WALLS = bool("tileRecordWalls", true); // tileRecordParallel: walls, door frames and windows (IsoGridSquare's wall lighting, cutaway shaders) recorded on the workers too (false: only plain tiles and light switches; the wall path stays on the game thread)
   public static final boolean RENDER_LAST_FAST = bool("renderLastFast", true); // IsoGameCharacter.renderlast skips its inventory walk for IUpdater items: every IUpdater the game has (HandWeapon, WeaponPart, Radio, DrainableComboItem) draws nothing there, and Java mods (which could add one) turn it off (f8-render1, 2026-10-13: ~2,500 zombies' inventories walked every frame on the Louisville horde; GtAb bit renderLastFast)
   public static final boolean TILE_RECORD_FLOORS = bool("tileRecordFloors", true); // tileRecordParallel + tileRecordAsync: each level's translucent floor pass (water edges, transparent floors) recorded per chunk on the frame workers in the same batch and spliced at its place (f8-render1, 2026-10-13; GtAb bit tileRecordFloors)
   public static final boolean TILE_RECORD_BATCH_SIM = bool("tileRecordBatchSim", true); // tileRecordParallel: a translucent unit records its tile starts raw and is spliced through TileBatch's merge / fold replay (bakeRecordParallel's moveBake), so the spliced stream is the stock one entry for entry; without it a unit's first tile start cannot merge with the stream before it (tileVertexDepth, 2026-10-09, came after tileRecordParallel: devDrawListCheck found 2-12 extra entries a pass, 2026-10-13)
   public static final int RECORD_WAIT_TIMEOUT_MS = Math.max(1, integer("recordWaitTimeoutMs", 250)); // tileRecordParallel / bakeRecordParallel: the longest the game thread (or a recording worker) waits for recorded work; past it the wait logs, the recording turns off for the rest of the session and the stock path draws (a bug can never hang the game) (f8-render1, coordinator 2026-10-13)
   public static final int DEV_RECORD_STALL_MS = Math.max(0, integer("devRecordStallMs", 0)); // dev: tileRecordParallel, once (the 600th recorded frame) the first unit's worker sleeps this long: exercises recordWaitTimeoutMs's fallback (the game must log, draw the stock passes and go on)
   public static final boolean TILE_RECORD_WEATHER = bool("tileRecordWeather", true); // tileRecordParallel + tileRecordAsync: the weather mask's wall / floor loop (WeatherFxMask.drawFxMask) recorded on a frame worker with the frame's units and spliced in the mask pass, when the masks are final at the dispatch (no scan this frame); doors / objects / characters of the mask drawn by the game thread at their place (f8-render1, 2026-10-13; GtAb bit tileRecordWeather)
   public static final boolean TILE_RECORD_MODELS = bool("tileRecordModels", true); // tileRecordParallel: a translucent unit draws static 3D sprite models (doors) itself when the model and texture are loaded, with no animation, render effect, highlight or outline (IsoObjectModelDrawer override: pools under a lock, the recorder's render mode); they were the most deferred objects (~29 a frame on the Louisville horde, ~0.08 ms of the splice) (f8-render1, 2026-10-13; GtAb bit tileRecordModels)
   public static final boolean TILE_RECORD_MOVE_REF = bool("tileRecordMoveRef", true); // tileRecordParallel: the splice moves each recorded entry object into the frame's draw list (the frame's spare object takes its recorder slot) instead of copying its fields (f8-render1, 2026-10-13; GtAb bit tileRecordMoveRef)
   public static final boolean DEV_TILE_RECORD_SERIAL = bool("devTileRecordSerial", false); // dev: tileRecordParallel's phase A1, every chunk recorded through its recorder on the game thread (the splice machinery and its overhead without workers)
   public static final boolean DEV_TILE_RECORD_DEFER_ALL = bool("devTileRecordDeferAll", false); // dev: tileRecordParallel, every object deferred to the game thread (exercises the splice's defer path)
   public static final int DEV_DRAW_LIST_CHECK = integer("devDrawListCheck", 0); // dev: tileRecordParallel, every Nth frame the stock translucent pass runs first and is rolled back, then the recorded one, compared entry by entry (tile record line of the periodic log)
   public static final boolean TILE_RECORD_LIGHT_ORDER = bool("tileRecordLightOrder", true); // tileRecordParallel (f8-twofix, 2026-10-14): a recorded unit keeps stock's order of the squares' lazy light refreshes (JNILighting.update rewrites the light later draws of the square read): a light switch on a square this lighting pass has not read is asked only the power part of shouldShowOnOverlay by the defer rule (its isSeen refreshed the square before the switch's draw; stock asks after it) and deferred when it could show its overlay, and after a deferred object on such a square the unit's later objects on it are deferred too (the deferred one's stock code refreshes at the splice) (pzopt.TileRecord.lightUnread / lightTainted)
   public static final boolean GL_VIEWPORT_MEMO = bool("glViewportMemo", false); // with per-pixel light / reflections on, the composite's per-texture viewport question and the frame's framebuffer question are answered from a memo per viewport command instead of the driver (pzopt.GlQuery)
   public static final boolean DEV_GL_QUERY_CHECK = bool("devGlQueryCheck", false); // dev: glViewportMemo, the driver asked as well, differences counted
   public static final int DEV_GL_QUERY_ALTERNATE = integer("devGlQueryAlternate", 0); // dev: glViewportMemo off and on every N ms (ABBA), the render thread's world list timed per half (needs instrument)
   public static final int DEV_DRAW_CENSUS = integer("devDrawCensus", 0); // dev (x3d-draw 2026-12-26): every Nth frame the whole draw list is compared with the next frame's, entry by entry and per GPU section: how much repeats, after the scroll, and what changes (pzopt.DrawCensus)
   public static final boolean DEV_DRAW_LIST_TRACE = bool("devDrawListTrace", false); // dev: devDrawListCheck, on a checked frame every lazy light refresh (JNILighting.update) and every translucent object draw is logged with its thread / phase / time; each difference prints what the recording and the stock re-run read and every refresh of the square in the frame, with its caller (pzopt.LightTrace)
   public static final int DEV_EXTRACT_CHECK = integer("devExtractCheck", 0); // dev (gtw-extract, 2026-12-04): every Nth frame the per-frame translucent tile pass (stock path) is recorded at its place, re-run at once (control, must match) and re-run again at the start of the next frame's world render, after that frame's update, with this frame's camera, clock and GL state; the three draw lists are compared entry by entry and every difference is classified by cause (pzopt.ExtractCheck, pzopt-extract.out): the size of the frame-packet (extract) problem
   public static final boolean VIS_POLY_ASYNC = bool("visPolyAsync", true); // the vision cone's shadow polygon computed on its own thread from the top of the tile render, taken in VisibilityPolygon2.renderMain (pzopt.VisPolyAsync)
   public static final boolean LOS_LIGHT_PREFETCH = bool("losLightPrefetch", false); // the lazy per-square lighting refresh of the squares the player's line-of-sight pass reads, done ahead on the frame workers (one task per chunk level, room / meta hooks deferred; pzopt.LosPrefetch)
   public static final boolean DEV_SCHED_CHECK = bool("devSchedCheck", false); // dev: schedulerClassifyParallel, every worker classification compared with the game thread's own (mismatches in gt_offload=)
   public static final boolean DEV_OUTLINE_TIMING = bool("devOutlineTiming", false); // dev: occluded outlines, every 10 s the hidden mesh / atlas quad counts, the end pass's render-thread time and the frame time with it on / off
   public static final int DEV_OUTLINE_VIEW = integer("devOutlineView", 0); // dev: occluded outlines, 1 = paint the stencil codes instead of the contour (hidden red, seen zombie green, other characters blue)
   public static final int DEV_OUTLINE_ALTERNATE = integer("devOutlineAlternate", 0); // dev: ms; occluded outlines switch off and on every period (a within-run A/B, read with devOutlineTiming)
   public static final String LOOPS = string("loops", "exact"); // loop pass (2026-12-17): the loop rewrites that are on, by item id ("none", "exact" = the 240 items compared with the old code without a difference, "all" = also the approximate X5, G17, E8 and the unreached G13, G15, or a list like "L6,L19,D1"; pzopt.LoopAb); alternated in a run through devGtAlternateKeys=loop:<id>
   /**
    * The conditions pass (2026-12-17, merge-all 2026-12-18): "off" or "checked" = the 120 ideas run in check mode without a difference
    * (pzoptagent.Settings.CHECKED). Applied by the Java agent at premain (pzoptagent.Branches, solo forms), which reads this key itself
    * from -Dpzopt.branches, pzopt.properties and the options file, under enabled and catZombiesEnabled, before this class exists: the
    * value here is for the menu and the settings line. -Dpzopt.branch (the dev modes) wins over it.
    */
   public static final String BRANCHES = string("branches", "checked");
   public static final boolean DEV_LOOP_CHECK = bool("devLoopCheck", false); // dev: the loop rewrites with state of their own compute the old answer too; "loop check" console line and the run summary count the differences (pzopt.LoopCheck)
   public static final String DEV_LOOP_ACTION_KEYS = string("devLoopActionKeys", ""); // dev (2026-12-18): the loop items (ids as in loops, or "all") that the harness's ui_script=loopab switches off and on per repeated UI action instead of by time (pzopt.LoopActionAb, rows in pzopt-loopab.out, harness/loopab.py); "" = none, every item keeps its constant
   public static final boolean DEV_PROCESS_ITEMS = bool("devProcessItems", false); // dev: lengths, adds and compares of IsoCell.processItems / processWorldItems per frame, a line every 10 s (pzopt.ProcessCount)
   public static final int DEV_GT_ALTERNATE = integer("devGtAlternate", 0); // dev: ms; the keys in devGtAlternateKeys switch off and on every period (a within-run A/B: harness/gtab.py)
   public static final String DEV_TORCH_SOURCE_CYCLE = string("devTorchSourceCycle", ""); // dev: torchSource variants taking turns in one run (off,on,hold0,item,stale,noclamp), a per-variant report line (pzopt.TorchSource)
   public static final int DEV_TORCH_SOURCE_PERIOD = integer("devTorchSourcePeriod", 2000); // dev: ms per devTorchSourceCycle variant
   public static final boolean DEV_TORCH_SOURCE_VIEW = bool("devTorchSourceView", false);
   public static final boolean DEV_PPL_LIGHT_LOG = bool("devPplLightLog", false); // dev: every 120th frame, pixelLight's light list (kind, position, direction, cone, reach, strength, level) and the player's vehicle
   public static final boolean DEV_PPL_FRAME_LOG = bool("devPplFrameLog", false); // dev: pixelLight's per-frame state as handed over and as drawn -> pzopt-pplframes.out (PixelLight.FrameLog)
   public static final boolean DEV_VIS_BLINK_TRACE = bool("devVisBlinkTrace", false); // dev: squares whose native visibility bits change and change back within 3 frames, a log line per frame with any (pzopt.VisBlink)
   public static final int DEV_TORCH_SOURCE_PUSH = integer("devTorchSourcePush", 0); // dev: the native's lens pushed this many hundredths of a square along the look (the wall clamp rig)
   public static final boolean DEV_TORCH_SOURCE_CHECK = bool("devTorchSourceCheck", false); // dev: every fast lens solve checked against the reference path (the game's own helpers); counts in the torch source stats line
   public static final boolean TORCH_SOURCE_SELF_SHADOW = bool("torchSourceSelfShadow", false); // torchSource + pixelLight: the carrier's body shades their own carried light (a lantern at the side leaves the other side dark); compiled into the chunk composite at start-up
   public static final int TORCH_SOURCE_BODY_PCT = integer("torchSourceBodyPct", 22); // torchSourceSelfShadow: the body's radius, hundredths of a square
   public static final boolean TORCH_SOURCE_FAST = bool("torchSourceFast", true); // torchSource: the item chain's fixed part cached per model instance, one sin / cos for the world mapping (false: the game's helpers every frame) // dev: torchSource draws the lens (yellow), the beam (orange) and the native's position (cyan)
   public static final String DEV_GT_ALTERNATE_KEYS = string("devGtAlternateKeys", ""); // dev: comma list of the offload keys the alternation switches (or "all")
   public static final int DEV_GT_ALTERNATE2 = integer("devGtAlternate2", 0); // dev: ms; a second, independent alternation group (needs devGtAlternate): its keys flip on their own period, pzopt-gtab.out's phase column = on1 + 2 * on2 (harness/gtabsec.py --group 2)
   public static final String DEV_GT_ALTERNATE_KEYS2 = string("devGtAlternateKeys2", ""); // dev: the keys of the second alternation group
   public static final boolean DEV_TEX_CENSUS = bool("devTexCensus", false); // dev (tail pass): count the textures the render thread creates during play by folder (pzopt.TexCensus, a console line every 10 s)
   public static final boolean DEV_TEX_LOAD_STATS = bool("devTexLoadStats", false); // dev (2026-10-29, Discord texture-atlas suggestion): every texture upload timed on the render thread by source (atlas page / game PNG / mod file / runtime), totals to world ready and in play, slow uploads in play, the file tasks' wall spans, TextureID.totalMemUsed (pzopt.TexLoadStats)
   public static final boolean COMBINER_POOL = bool("combinerPool", false); // tail2 pass 2026-10-13: TextureCombiner's composite textures (zombie / item clothing) pooled under a VRAM budget instead of 100 a size, storage kept on reuse, a reserve made right after the swap (pzopt.CombinerPool)
   public static final boolean COMBINER_KEEP_STORAGE = bool("combinerKeepStorage", true); // combinerPool: a reused composite keeps its storage (stock re-specifies it with glTexImage2D(null) on every reuse although every combine clears it)
   public static final int COMBINER_POOL_MB = integer("combinerPoolMb", 256); // combinerPool: VRAM the free composites may hold beyond stock's 100 a size; scaled down on GPUs under 6 GB (pzopt.CombinerPool.budgetBytes)
   public static final int COMBINER_RESERVE = integer("combinerReserve", 24); // combinerPool: free composites kept ready per size that was asked for, made right after the swap (0 = no reserve)
   public static final int COMBINER_RESERVE_PER_FRAME = integer("combinerReservePerFrame", 2); // combinerPool: at most this many reserve composites made after one swap
   public static final boolean PACING_QUERY_BUFFER = bool("pacingQueryBuffer", false); // tail2 pass 2026-10-13: pzopt.Pacing's per-frame GPU timestamps written into a persistently mapped GL_QUERY_BUFFER and read from client memory instead of polled with glGetQueryObject (a threaded-driver sync every frame; up to 9 ms render-thread stalls)
   public static final int DEV_COMBINER_CHECK = integer("devCombinerCheck", 0); // dev (tail2): every Nth combine into a reused composite drawn again into a stock-specified new one and compared byte for byte (pzopt.CombinerPool.compare; driver syncs, dev only)
   public static final boolean DEV_COMBINER_CENSUS = bool("devCombinerCensus", false); // dev (tail2): TextureCombiner requests / reuses / new / destroyed / pooled per size and its render-thread time, a console line every 10 s
   public static final boolean ZOMBIE_FIRST_SIGHT_SPRITE = bool("zombieFirstSightSprite", true); // f8-sight pass 2026-10-14 (on by default since 2026-10-15, maintainer, round 11; works without zombieLodDynamic since round 11: the crossfade clock and fade run on their own, the lit sprite only for the zombies waiting for their first composite or their model): a zombie whose clothing composite is not made yet is drawn as its lit flat sprite while the composites are spread over frames under zombieCompositeBudgetUs (nearest first), then its model crossfades in like the LOD's (pzopt.FirstSight)
   public static final int ZOMBIE_COMPOSITE_BUDGET_US = Math.max(0, integer("zombieCompositeBudgetUs", 1000)); // zombieFirstSightSprite: render-thread time per frame for first clothing composites (at least one a frame; the count follows the measured cost of one)
   public static final int ZOMBIE_FIRST_SIGHT_MAX_WAIT_MS = Math.max(0, integer("zombieFirstSightMaxWaitMs", 250)); // phasing fix 2026-10-18, zombieFirstSightSprite: a zombie waiting for its first clothing composite (drawn as nothing meanwhile, as stock while a composite is not ready) waits at most this long: the composites a frame rise past zombieCompositeBudgetUs / zombieCompositeMaxPerFrame to the even rate that meets every waiting zombie's deadline (0 = no bound)
   public static final int ZOMBIE_COMPOSITE_MAX_PER_FRAME = Math.max(0, integer("zombieCompositeMaxPerFrame", 3)); // 3 by default since 2026-10-15 (maintainer); zombieFirstSightSprite (f9-burst, timing only): at most this many first clothing composites a frame (0 = only zombieCompositeBudgetUs): each composite also costs ~0.2 ms of GPU, which the render-thread budget does not see (0.6-1.5 ms of GPU in the bursts' heavy frames, gpuSections moving.composite)
   public static final boolean RENDER_PREWARM = bool("renderPrewarm", true); // f8-sight pass 2026-10-14, on by default (maintainer, 2026-10-14): once the world exists, the render thread makes what the first zombie drawn in 3D would make (the horde batch's programs and buffers, the atlas batch's buffer, the composite shaders, the combiner pool's VRAM query) : the Louisville route's first sight was a 27 ms render-thread frame (exact: the same objects, made earlier)
   public static final boolean RENDER_PREWARM_OUTLINES = bool("renderPrewarmOutlines", true); // on by default (maintainer, 2026-10-15) renderPrewarm (tail6 2026-10-14): also the outline pass's three screen-sized framebuffers and three programs (ModelOutlines' lazy setup, a 10-11 ms render-thread frame at its first use on the Louisville route); costs their VRAM from the start even if no outline is ever drawn
   public static final int DEV_PREWARM_PARTS = integer("devPrewarmParts", 15); // dev: renderPrewarm's parts (1 horde batch programs / buffers, 2 atlas batch buffer, 4 combiner pool VRAM query + composite sizes, 8 composite shaders)
   public static final boolean DEV_FIRST_SIGHT_CENSUS = bool("devFirstSightCensus", false); // dev: zombie clothing composites per frame and their render-thread time per frame, grants and deferrals (pzopt.FirstSight), a console line every 10 s
   public static final boolean DEV_FRAME_SECTIONS = bool("devFrameSections", false); // dev (tail pass 2026-10-13): pzopt-gtab.out's per-frame rows and section timers without an alternation (phase column 1), the per-frame source of harness/slowframes.py
   // mc-visible (2026-12-05, "only what can be seen is animated, walked and drawn"; docs/findings-mc-visible-2026-12-05.md): all off by default
   public static final boolean VIS_SQUARE_CULL = bool("visSquareCull", false); // the per-frame walks of world items, corpses and corpse shadows skip a square that lies wholly outside the view (they test the chunk level only; pzopt.VisCull, margins wider than the stock square test; devVisCheck draws the skipped squares and counts quads that touch the screen)
   public static final boolean VIS_SPLASH_CULL = bool("visSplashCull", false); // a rain splash whose quad lies wholly outside the view is not drawn (tested on the quad itself, after the stock random offsets are taken: same random stream, same square state)
   public static final boolean VIS_SPLASH_BATCH = bool("visSplashBatch", false); // a rain splash drawn right after another one (nothing in the draw list between them) skips the shader start and the four GL state calls the previous splash already made, and its texture comes from a per-frame-index array instead of a by-name lookup: the same picture, one batch instead of a shader entry per splash (storm: ~570 splashes a frame)
   public static final boolean VIS_SPLASH_IDLE = bool("visSplashIdle", false); // the per-level rain-splash walk is skipped once it has not rained for 600 frames (stock walks every on-screen chunk level each frame to find nothing); a level loaded since the last rain may resume a few stale splashes for under half a second when the rain returns
   public static final int VIS_ITEM_MIN_PX = Math.max(0, integer("visItemMinPx", 0)); // changes the picture: a world item whose drawn quad is under this many screen pixels on its longer side at the current zoom is not drawn (0 = off; the size is learned from the item's own draw)
   public static final int VIS_TREE_CULL = Math.max(0, integer("visTreeCull", 0)); // changes the picture: a baked tree is left out of a chunk-texture bake when at least this many of the six squares in front of it (towards the camera) hold a tree at least as large (0 = off; 6 = every one)
   public static final int DEV_VIS_CENSUS = Math.max(0, integer("devVisCensus", 0)); // dev: pzopt-vis.out, the per-frame passes by alternation phase (1 = pass timers and cull counters; 2 = also the draw entries each pass adds, off-screen and tiny ones, the walk counters and the per-frame update lists)
   public static final boolean DEV_VIS_CHECK = bool("devVisCheck", false); // dev: visSquareCull / visSplashCull draw what they would skip and count the quads of it that touch the screen (must read 0)
   public static final boolean DEV_GT_ABBA = bool("devGtAbba", true); // devGtAlternate: on, off, off, on periods instead of on, off (cancels a linear scene trend)
   public static final int CHAR_DRAW_THREADS = Math.max(1, integer("charDrawThreads", 14)); // threads of the characters draw pre-pass pool (pzopt.CharDraw; clamped to cores - 2): the ~480 zombies' draw data must finish inside the chunk bakes, eight threads left the game thread waiting 0.2 ms a frame, twelve 0.13
   public static final boolean DEV_SIM_CHECKSUM = bool("devSimChecksum", false); // dev: one line per frame in Zomboid/pzopt-sim.out hashing every zombie's position, target, action state and animation state after postupdate (pzopt.SimChecksum, harness/simdiff.py)
   public static final String THREAD_NICE = string("threadNice", ""); // pzopt.ThreadNice rules "<comm prefix>=<nice|idle|batch>,...": lower the CPU priority of JIT / GC / background threads (empty = off)
   public static final boolean PROFILE_HANDSHAKE = bool("profileHandshake", true); // GameThreadProfile samples with Thread.getStackTrace (handshake with the game thread only) instead of ThreadMXBean.getThreadInfo (a global ThreadDump safepoint per sample in Java 25)
   /** devUiDiff=Type,Type: uiProfile logs what changed between consecutive renders of those top-level UI elements (D lines in pzopt-ui.out). */
   public static final String DEV_UI_DIFF = "," + string("devUiDiff", "") + ",";
   /** pzopt.UiRetained: record each top-level UI element's draw commands and replay them while nothing can have changed it. */
   public static final boolean UI_RETAINED = bool("uiRetained", true);
   /** pzopt.MapStreets: world-map street labels reuse each street's UI length per view and its translated name, and sort without indexOf. */
   /** KahluaTableImpl: a class table remembers what its metatable walk finds per key until any class table changes. */
   public static final boolean LUA_INDEX_CACHE = bool("luaIndexCache", true);
   /** LuaCompiler: string constants of every compiled Lua chunk are interned (table lookups hit on identity). */
   public static final boolean LUA_INTERN_CONSTANTS = bool("luaInternConstants", true);
   /** UIElement: prerender / render / update calls to an empty Lua function (a single RETURN) are skipped. */
   public static final boolean LUA_SKIP_EMPTY = bool("luaSkipEmpty", true);
   /** pzopt.LuaMap (Lua VM pass, 2026-10-25): every Lua table's hash part is a compact insertion-ordered map (same pairs order as the stock LinkedHashMap; the 1..n run found by index). */
   public static final boolean LUA_FAST_TABLE = bool("luaFastTable", false);
   /** pzopt.LuaJit (Lua VM pass, 2026-10-25): hot Lua functions compiled to JVM bytecode on a background thread; the interpreter's frames, pc and errors are kept, so tracebacks and the mod profiler read the same. */
   public static final boolean LUA_JIT = bool("luaJit", false);
   /** luaJit: background compiler threads (functions and luaJavaFast classes are made in parallel; the game thread never waits for them). */
   public static final int LUA_JIT_WORKERS = integer("luaJitWorkers", 1);
   /** luaJit per-file opt-out (gtw-lua 2026-12-04): comma-separated; "mod:<id>" = every file of that mod, else a path suffix ("ISUI/ISPanel.lua", "Places.lua"); such functions always run in the interpreter (pzopt.LuaJit.excluded). */
   public static volatile String LUA_JIT_EXCLUDE; // live (loadLive, GtwLive)
   /** luaJit containment (gtw-lua 2026-12-04, default off): compiled code that fails inside the JVM (a LinkageError: never a Lua error) loses its code, the function interprets from then on, counted; the call reports a Lua error instead of an Error leaving the Lua stack. */
   public static volatile boolean LUA_JIT_CONTAIN; // live (loadLive, GtwLive)
   /** luaJit: calls of a Lua function before it is queued for the compiler. */
   public static final int LUA_JIT_THRESHOLD = integer("luaJitThreshold", 40);
   /**
    * luaJitRateMs (2026-10-26): luaJitThreshold entries count only when they come within this many ms (the first count, from
    * load, starts the clock; a slower count starts over), so a function called a few times a second (a retained UI
    * element's render, a rare handler) keeps the interpreter: its generated class would run in HotSpot's bytecode
    * interpreter / C1 for minutes, slower than Kahlua's own C2-compiled loop. 0 = any rate (calls since load). Default
    * 2000 (lj-h16..h18: mods 0.2339 -> 0.2255 ms against the jit without it, every batch at or under it).
    */
   public static final int LUA_JIT_RATE_MS = integer("luaJitRateMs", 2000);
   /**
    * luaJitTypedArgs (2026-10-26): a compiled call whose arguments include numbers the compiled code holds unboxed passes
    * them to its call site as JVM doubles; an exposed Java method whose numeric parameters all arrive that way takes them
    * without a box (LuaJavaFast's dcallD), any other callee gets them boxed as the compiled code would have boxed them.
    */
   public static final boolean LUA_JIT_TYPED_ARGS = bool("luaJitTypedArgs", false);
   /**
    * luaJitFrameLite (2026-10-26): call-frame bookkeeping that stock does and that provably has nothing to do is skipped: a
    * compiled RETURN of a function without closures does not close upvalues, and clearing Lua stack slots that are
    * already nil writes nothing (Coroutine.stackClear: the same stack afterwards, without a GC store barrier per slot).
    */
   public static final boolean LUA_JIT_FRAME_LITE = bool("luaJitFrameLite", false);
   /** luaJitSlot4 (2026-10-26): a compiled table read site remembers its key's position in four table layouts (luaJitSlot2: two) before a hash lookup. */
   public static final boolean LUA_JIT_SLOT4 = bool("luaJitSlot4", false);
   /**
    * luaJitUiInline (2026-10-26): while a UI render records its reads (uiVerify), a compiled read of a table the site
    * already logged for that recording takes the small inlined path (UiDeps.readSite would log nothing again).
    */
   public static final boolean LUA_JIT_UI_INLINE = bool("luaJitUiInline", false);
   /** luaJit: registers no closure captures live in JVM locals (spilled to the Lua stack only around calls and deopts); false = every register on the Lua stack, as the interpreter. */
   public static final boolean LUA_JIT_LOCALS = bool("luaJitLocals", true);
   /** luaJit: compile functions whose JVM code exceeds HotSpot's 8000-byte limit for JIT compilation (they then run in the JVM interpreter). */
   public static final boolean LUA_JIT_HUGE = bool("luaJitHuge", false);
   /** luaJit: numbers that stay numbers (arithmetic, numeric for loops, comparisons) are kept as unboxed doubles in JVM locals and boxed only where a value leaves as an object. */
   public static final boolean LUA_JIT_NUMBERS = bool("luaJitNumbers", true);
   /** luaJit: reads of constant String keys (globals, fields, methods) remember the key's position in the table's LuaMap (needs luaFastTable). */
   public static final boolean LUA_JIT_IC = bool("luaJitInlineCache", true);
   /**
    * luaJitMissCache (2026-10-26): a compiled constant-key read the table lacks (obj:method() on an instance) remembers its
    * metatable's answer at the site until a class table changes (KahluaTableImpl.pzoptMissGetIc) instead of a lookup in the
    * metatable's chain cache (a HashMap) each time.
    */
   public static final boolean LUA_JIT_MISS_CACHE = bool("luaJitMissCache", true);
   /**
    * luaJitBoxAlloc (2026-10-26): compiled Lua code and the generated Java calls box a number as a new Double (pzopt.LuaBox,
    * escape analysis removes most of them) instead of BoxedStaticValues' shared-object tables (8.6 % of the compiled
    * mods' time in lj-h5). Same values (-0.0 still becomes +0.0); only the identity of integral boxes differs.
    */
   public static final boolean LUA_JIT_BOX_ALLOC = bool("luaJitBoxAlloc", true);
   /**
    * luaJavaConvertCache (2026-10-26): a generated Java call (luaJavaFast) keeps the converter of its last result class
    * (KahluaConverterManager.pzoptEpoch says when the manager's converters changed) instead of the manager's HashMap
    * lookup per call; a game object (no converter but the array one) goes to Lua without a converter call.
    */
   public static final boolean LUA_JAVA_CONVERT_CACHE = bool("luaJavaConvertCache", true);
   /**
    * luaJitUiDeps (2026-10-26): compiled table reads / writes keep their fast paths (position caches, the Java method cache,
    * t[i]) while a retained UI element's render is recorded (uiVerify), logging the reads and writes stock rawget /
    * tableSet log; before, every table access of a recorded render took the stock walk (a third of the compiled code's
    * table time on the 54-mod list). false = the stock paths during recordings.
    */
   public static final boolean LUA_JIT_UI_DEPS = bool("luaJitUiDeps", true);
   /**
    * luaMetaVersionNarrow (2026-10-26, Lua VM pass): setmetatable on a table no table uses as a metatable (an instance:
    * {@code setmetatable(o, self)} in every constructor) no longer bumps KahluaTableImpl.pzoptMetaVersion, the version
    * every class-chain cache (luaIndexCache) and luaJit miss cache is valid under: no cached chain contains such a table
    * (a chain is metatable -> its metatable, all marked), and the miss cache compares the instance's own metatable.
    * uiVerify's chain sums keep seeing every setmetatable through a second counter. false = every setmetatable bumps.
    */
   public static final boolean LUA_META_VERSION_NARROW = bool("luaMetaVersionNarrow", true);
   /**
    * luaMetaKeyVersion (2026-10-26, Lua VM pass): a write to a class table (some table's metatable) bumps a version of its
    * key's bucket (1024 buckets by hash code) instead of the global KahluaTableImpl.pzoptMetaVersion; class-chain caches
    * (luaIndexCache) and luaJit miss caches check both, so a class table that keeps a counter or a timer no longer drops
    * every cached method lookup of every class each time it changes. Metatable changes, wipes and reloads still bump the
    * global version. false = every class-table write bumps the global version.
    */
   public static final boolean LUA_META_KEY_VERSION = bool("luaMetaKeyVersion", true);
   /**
    * luaJitMissPoly (2026-10-26, Lua VM pass): a compiled method-lookup site keeps a second (metatable, answer) entry, so a
    * site that sees instances of two classes (a base-class method called on two subclasses) answers both from its cache.
    */
   public static final boolean LUA_JIT_MISS_POLY = bool("luaJitMissPoly", true);
   /**
    * luaJitGetStrInline (2026-10-26, Lua VM pass): a compiled constant-key read's common case (the key at the site's
    * remembered position, a value there, no UI recording) in a small method C2 inlines into the compiled function, the rest
    * (absent keys, Java objects, recordings) in the old method; the profile showed the read helper as a call of its own.
    */
   public static final boolean LUA_JIT_GET_STR_INLINE = bool("luaJitGetStrInline", true);
   /**
    * luaJitZbTableget (2026-10-26, Lua VM pass): with ZombieBuddy's own tableget patch the only one, a compiled read of an
    * absent key that does not start with "zb" takes luaJit's copy of the stock miss path instead of the patched tableget
    * (which, for such keys, runs the stock body unchanged): pzopt.LuaJit.TABLEGET_ZB_ONLY. false = every absent key
    * through the patched tableget whenever any mod patches it.
    */
   public static final boolean LUA_JIT_ZB_TABLEGET = bool("luaJitZbTableget", true);
   /**
    * luaJitUiReadMemo (2026-10-26, Lua VM pass): while a retained UI render is recorded (uiVerify), a compiled constant-key
    * read site that already logged the same table in the same recording skips the log (UiDeps.readSite): the log keeps
    * one entry per key and its first value, so the entry is already there.
    */
   public static final boolean LUA_JIT_UI_READ_MEMO = bool("luaJitUiReadMemo", true);
   /**
    * luaJitNilCache (2026-10-26, Lua VM pass): a compiled constant-key read whose answer was nil after the whole stock
    * walk (the table, its metatable chain, every __index table) remembers that answer for the table's metatable when every
    * table the walk passed is a class table (one some table uses as its metatable: its writes and metatable changes move the
    * versions the cache compares, KahluaTableImpl.pzoptNilProof), so `obj.missing or default` on an instance no longer
    * walks the class chain again. Never while a UI render is recorded (the walk's reads are logged).
    */
   public static final boolean LUA_JIT_NIL_CACHE = bool("luaJitNilCache", true);
   /**
    * luaJitNilCacheUi (2026-10-26, Lua VM pass): luaJitNilCache while a UI render is recorded too. The proven walk's reads
    * (each metatable's __index, each __index table's key, KahluaTableImpl.pzoptNilChain) are logged as the walk would log
    * them, once per table per recording and site, instead of the walk itself: nil reads of `self.field` in renders walked
    * the class chain on every call (5.8 % of the Lua samples on the 54-mod list, all inside recorded renders).
    */
   public static final boolean LUA_JIT_NIL_CACHE_UI = bool("luaJitNilCacheUi", false);
   /**
    * luaJitNilPoly (2026-10-26, Lua VM pass): a read site keeps its proven nils (luaJitNilCache, luaJitNilCacheUi) for the
    * last two metatables it met instead of one: a render method of a base class reading `self.optional` on instances of
    * two subclasses replaced its one entry, walked and proved again on every call.
    */
   public static final boolean LUA_JIT_NIL_POLY = bool("luaJitNilPoly", false);
   /**
    * luaJitGetJavaInline (2026-10-26, Lua VM pass): a compiled constant-key read of a Java object's method (`obj:getX()`:
    * its class metatable's __index answer, cached per site for the class) is answered in the small inlined part of
    * LuaJit.getStr instead of a call of getStrSlow. Same checks as before (class, thread, the metatable epoch, nothing
    * recorded). Measured negative (lj-h10, 2026-10-26: with it, luaJitNilCache and luaJitSlot2 mods Lua 0.238 -> 0.268 ms a
    * frame over 3 pairs; LuaJit.getStr's own samples 281 -> 517: the larger getStr is inlined into fewer compiled bodies,
    * C2's per-method inlining budget runs out sooner): default off.
    */
   public static final boolean LUA_JIT_GET_JAVA_INLINE = bool("luaJitGetJavaInline", false);
   /**
    * luaJitSlot2 (2026-10-26, Lua VM pass): a compiled constant-key read keeps the key's position in the last two table
    * layouts it met (instances of one class built in two orders), so a site alternating between them finds the key
    * without hashing it.
    */
   public static final boolean LUA_JIT_SLOT2 = bool("luaJitSlot2", true);
   /**
    * luaPatternNoPool (2026-10-26, Lua VM pass): string.find / match / gmatch / gsub take StringLib's pooled matcher
    * state (a synchronized ObjectPool entry, released with its lists on return) only when the stock matcher runs; a
    * pattern luaPatternFast matches, or a plain find, no longer takes and returns one. Errors are wrapped as before.
    */
   public static final boolean LUA_PATTERN_NO_POOL = bool("luaPatternNoPool", true);
   /**
    * luaJitSelfJava (2026-10-26, Lua VM pass): a compiled method lookup (`obj:m()`, Lua's SELF) goes through
    * LuaJit.getSelf: a Java object's method from the site's class entry in its small inlined part, a table straight to the
    * general path (its method is rarely in the instance). Field reads keep LuaJit.getStr (luaJitGetJavaInline put the Java
    * test there and was negative: a larger getStr is inlined less).
    */
   public static final boolean LUA_JIT_SELF_JAVA = bool("luaJitSelfJava", true);
   /** luaJitBoxPlain (2026-10-26, Lua VM pass): with luaJitBoxAlloc, every number boxed as a fresh Double (pzopt.LuaBox.PLAIN). */
   public static final boolean LUA_JIT_BOX_PLAIN = bool("luaJitBoxPlain", false);
   /**
    * luaStringFast (2026-10-26, Lua VM pass): Kahlua's pattern matcher (string.find / match / gmatch / gsub) takes its
    * position objects (StringLib.StringPointer, one per step and clone) from a plain allocation instead of the game's
    * synchronized ObjectPool plus a per-call release list: 70 % of a gsub's time on the 54-mod list was the pool
    * (MiniHealthPlus runs a gsub per enabled mod every player update). Same objects, same results.
    */
   public static final boolean LUA_STRING_FAST = bool("luaStringFast", true);
   /**
    * luaPatternFast (2026-10-26, Lua VM pass): string.find / match / gmatch / gsub run a port of Kahlua's matcher on int
    * positions (pzopt.LuaPattern: the same steps, quirks and error texts, no position object per step). A pattern with a
    * back-reference ('%' and a digit) keeps the stock matcher (luaStringFast still applies there).
    */
   public static final boolean LUA_PATTERN_FAST = bool("luaPatternFast", true);
   /** luaPatternFast (2026-10-26): a pattern of one single-character item (optionally quantified) matched by a scan with the item's answer memoised per character (pzopt.LuaPattern.single). */
   public static final boolean LUA_PATTERN_SINGLE = bool("luaPatternSingle", true);
   /** pzopt.LuaJavaFast (Lua VM pass, 2026-10-25): a hot exposed Java method called from Lua through a generated class with a constant MethodHandle instead of reflection and the pooled argument objects (same checks, conversions, results and error logging; anything unusual takes the stock path). */
   public static final boolean LUA_JAVA_FAST = bool("luaJavaFast", true);
   /**
    * luaJavaFastUiDeps (2026-10-26, Lua VM pass): luaJavaFast's generated calls also run while a retained UI render is
    * recorded (uiVerify) and log each call as MethodCaller does (the same UiDeps.enter / call / threw / exit, the
    * converted arguments and the raw result). The recorded renders' draw calls were Method.invoke: 5 % of the Lua time
    * on the 54-mod list. false = the stock path during recordings.
    */
   public static final boolean LUA_JAVA_FAST_UI_DEPS = bool("luaJavaFastUiDeps", true);
   /** luaJavaFast: calls of one exposed method before its class is generated. */
   public static final int LUA_JAVA_FAST_THRESHOLD = integer("luaJavaFastThreshold", 64);
   /** luaJit: a call of a compiled Lua function from compiled code enters its code from the call site itself (a per-site type profile, so HotSpot can inline small callees) instead of through the shared call helper. */
   public static final boolean LUA_JIT_DIRECT_CALLS = bool("luaJitDirectCalls", true);
   /** luaJit: every CALL of compiled code is an invokedynamic site with an inline cache of up to 4 callees (a compiled Lua function by its prototype, an exposed Java method by its invoker), each entered as a constant HotSpot can inline; wins over luaJitDirectCalls. */
   public static final boolean LUA_JIT_INDY_CALLS = bool("luaJitIndyCalls", true);
   /** luaJit (with luaJitIndyCalls): a CALL with a fixed argument count (up to 8) and fixed results passes its arguments to the site as JVM values: an exposed Java method with a generated call (luaJavaFast) gets them and returns its result without the Lua stack, a Java call frame or the result copy (the frame is pushed only to report an exception, as stock); any other callee gets them written to the Lua stack as before. */
   public static final boolean LUA_JIT_DIRECT_ARGS = bool("luaJitDirectArgs", true);
   /** luaJitIndyCalls: a site that is full (4 callees) or found its callees never get a fast form stays on its miss handler (which then only makes the plain call) instead of being relinked to the plain call: every relink of a site HotSpot has compiled deoptimizes it and walks the whole code cache. */
   public static final boolean LUA_JIT_SITE_NO_GENERIC = bool("luaJitSiteNoGeneric", false);
   /**
    * luaJitIndyCalls: a site that missed more than this many calls before its callee got code is left unlinked (its holder is
    * likely compiled by HotSpot already, so the link costs a deoptimization and a code cache walk); 0 = always link.
    * Default 8 (2026-10-26, lj-h28 / h29: the bench route's 25 s compiled ~96 functions and relinked ~750 sites for ~95 ms;
    * with 8: ~625 relinks, 30 ms, mods 0.2101 ms (4 runs) -> 0.1954 (2 runs); 64: 68 ms, mods 0.2113 (4 runs,
    * neutral); 1: 23 ms, mods 0.1969 (2 runs)).
    */
   public static final int LUA_JIT_SITE_PATIENCE = integer("luaJitSitePatience", 8);
   /** luaJit: a Lua function compiled code calls without code is queued for the compiler after luaJitCalleeThreshold calls instead of luaJitThreshold, so it gets code (and its call sites their link) before HotSpot compiles the caller; 0 = off. */
   public static final int LUA_JIT_CALLEE_THRESHOLD = integer("luaJitCalleeThreshold", 0);
   /** luaJit: on-stack replacement: a function whose loops run long in the interpreter (or that the interpreter took over after a deopt) is queued after luaJitLoopThreshold back-edges and continues in its compiled code at the next loop header. */
   public static final boolean LUA_JIT_OSR = bool("luaJitOsr", true);
   /** luaJitOsr: loop back-edges the interpreter runs in a function before it is queued for the compiler. */
   public static final int LUA_JIT_LOOP_THRESHOLD = integer("luaJitLoopThreshold", 2000);
   /** luaJit: a Lua function without code that compiled code calls runs in an interpreter loop of its own (as when Java calls Lua) instead of handing the caller's frame, and every compiled frame under it, to the interpreter. */
   public static final boolean LUA_JIT_NESTED = bool("luaJitNested", true);
   /** luaJit: a function whose JVM code passes luaJitSplitAbove bytes is compiled as several methods (regions of its instructions, cut where few registers are live and outside loops when possible), each under HotSpot's 8000-byte limit; control passes between them through the Lua stack. */
   public static final boolean LUA_JIT_SPLIT = bool("luaJitSplit", true);
   /** luaJitSplit: the code size (bytes) above which a function is split (HotSpot's limit is 8000; tests set it low to split everything). */
   public static final int LUA_JIT_SPLIT_ABOVE = integer("luaJitSplitAbove", 8000);
   /**
    * luaJitSplit (2026-10-26): a jump from one region of a split function to another hands the numbers the target keeps
    * unboxed over as doubles (KahluaThread.pzoptJitD) instead of boxing each onto the Lua stack and unboxing it again; a
    * hot loop cut across regions boxed every live number at every crossing (JumboTreeIndoorFix.hideTreesWalk: half its
    * time in LuaBox.box).
    */
   public static final boolean LUA_JIT_SPLIT_RAW = bool("luaJitSplitRaw", false);
   /**
    * luaJit numbers (2026-10-26): an unboxed number is not boxed for an arithmetic or a comparison whose other operand is
    * an object (the object alone is checked and unboxed; the slow path boxes the number for the metamethod), nor for a
    * TEST / TESTSET / NOT (a number is true): `(d < 0) and -d or d` boxed -d on every pass. Default on (lj-h22: mods
    * 0.2296 -> 0.2235 ms, the box samples under compiled Lua -15 %).
    */
   public static final boolean LUA_JIT_MIXED_NUM = bool("luaJitMixedNum", true);
   /**
    * luaJitSplit (2026-10-26): a split function's cuts are chosen by what crossing them costs (loop depth, live registers)
    * with each region's size measured per instruction, instead of an even split moved within a window: hideTreesWalk's
    * whole dx loop (4 KB) fits one region, the even split cut it twice inside its innermost loop. Default on with
    * luaJitEntryCompact (lj-h23: mods 0.2457 -> 0.2358 ms, JumboTreeIndoorFix 0.052 -> 0.041, code 1,979 -> 1,784 KB).
    */
   public static final boolean LUA_JIT_SPLIT_DP = bool("luaJitSplitDp", true);
   /**
    * luaJit (2026-10-26): the entries of a compiled function (loop headers the interpreter enters at, a split function's
    * region entries) clear the registers' slots once before the switch instead of each entry clearing the registers dead
    * at its target: ~7 bytes per register per entry (hideTreesWalk's entries were 3.3 KB of 14.5).
    */
   public static final boolean LUA_JIT_ENTRY_COMPACT = bool("luaJitEntryCompact", true);
   /**
    * luaJit numbers (2026-10-26): the result of an arithmetic instruction whose operands the compiler cannot prove numbers
    * (`px + dx` with px read from a table) stays unboxed: the fast path's number is never boxed, the slow path's result is
    * unboxed when it is a number, and anything else (a metamethod's table, -0.0) hands the frame to the interpreter after
    * the instruction. A function whose speculations fail luaJitSpecLimit times is compiled again without them.
    */
   public static final boolean LUA_JIT_SPEC_ARITH = bool("luaJitSpecArith", false);
   /** luaJitSpecArith: failed speculations of one compiled function before it is compiled again without them. */
   public static final int LUA_JIT_SPEC_LIMIT = integer("luaJitSpecLimit", 8);
   /**
    * luaJitSplit (2026-10-26): functions up to this many bytes of JVM code compile whole instead of split (or refused past
    * 8000), for a JVM launched with -XX:-DontCompileHugeMethods (which JIT-compiles such methods). -1 = 32000 when the
    * running JVM has that flag, else 0. Default 0: measured negative (lj-h20: mods 0.2251 -> 0.2461 ms, the game thread's
    * process CPU up: C2 on 8-32 KB methods).
    */
   public static final int LUA_JIT_WHOLE_BELOW = integer("luaJitWholeBelow", 0);
   /** luaJitSplit: at most this many regions (a bigger function is not compiled: such code is a data file's main chunk, run once). */
   public static final int LUA_JIT_SPLIT_MAX = integer("luaJitSplitMax", 32);
   /** luaJit: log every compile (size, time) and every failure. */
   public static final boolean DEV_LUA_JIT_LOG = bool("devLuaJitLog", false);
   /** luaJit dev counters: how the compiled table reads / writes of constant keys resolve (slot hit, hash find, metatable walk, Java object, other), in the luaJit summary. */
   public static final boolean DEV_LUA_JIT_STATS = bool("devLuaJitStats", false);
   /** devLuaJitClassNames: compiled Lua classes named after their function (profiles tell them apart). */
   public static final boolean DEV_LUA_JIT_CLASS_NAMES = bool("devLuaJitClassNames", false);
   /** luaJit rig: loop and region entries also unbox number registers that are dead there, so an entry finds null and hands the frame to the interpreter (exercises that path; LuaJitDiffTest). */
   public static final boolean DEV_LUA_JIT_ENTRY_DEOPT = bool("devLuaJitEntryDeopt", false);
   /** luaJit rig (in-game differential test, pzopt.LuaJitDual): entries 1, 2, 4, 8, ... and every N-th of each compiled function run the compiled code as a shadow (its table writes undone), then the interpreter for real, and compare results, errors and table writes; 0 = off. */
   public static final int DEV_LUA_JIT_DUAL = integer("devLuaJitDual", 0);
   /** devLuaJitDual: the shadow may call exposed Java getters (get / is / has / can ... names, not random / time ones); false = only the pure Lua library functions. */
   public static final boolean DEV_LUA_JIT_DUAL_GETTERS = bool("devLuaJitDualGetters", true);
   /** media/lua/client/pzopt/pzopt_ui_fast.lua: vanilla-identical fast paths for the inventory windows (only while their functions are vanilla). */
   public static final boolean UI_LUA_FAST = bool("uiLuaFast", true);
   /** pzopt.MenuWidth, media/lua/client/pzopt/pzopt_context_menu.lua (2026-12-23): right-click menus measure an option once, not all of them again for each option added. */
   public static final boolean CONTEXT_MENU_FAST = bool("contextMenuFast", true);
   /** pzopt.UiTicks: every top-level UI element's 100 ms Lua update on its own phase instead of all in one frame. */
   public static final boolean UI_TICK_STAGGER = bool("uiTickStagger", true);
   /**
    * Java mod compatibility (pzopt.ModCompat, 2026-10-01): auto = a Java mod that patches a method we edited switches
    * off the features that method holds (unless the mod is on ModCompat.KNOWN); report = only log it
    * (Zomboid/pzopt/mod-compat.txt); off = no scan. Default by modProfile: report (performance), auto (compatibility).
    */
   public static final String MOD_PROFILE = string("modProfile", "performance");
   public static final String MOD_COMPAT = string("modCompat", MOD_COMPAT_DEFAULT);
   /**
    * uiRetained: UI elements a mod draws (a render / prerender / class function from a mod file) replay too; off = stock
    * rate for them. Default by modProfile: on (performance), off (compatibility).
    */
   public static final boolean UI_RETAINED_MODS = bool("uiRetainedMods", !MOD_PROFILE_COMPAT);
   /** dev: pzopt_ui_fast.lua skips its "loaded from the game's own file" test (the behaviour before 2026-10-01), for the fixture A/B. */
   public static final boolean DEV_UI_FAST_NO_ORIGIN = bool("devUiFastNoOrigin", false);
   /**
    * Lua called on a frame worker (a mod's Lua reached from a batched zombie's update, pzopt.LuaGate): the call runs on
    * the game thread (a void call in the update batch joins its Lua replay; others wait for the game thread at its next
    * task or join) instead of on the worker, where Kahlua's one stack broke ("Lua code called from the wrong thread").
    */
   public static final boolean LUA_WORKER_GATE = bool("luaWorkerGate", true);
   public static final boolean MAP_STREET_MEMO = bool("mapStreetMemo", true);
   /** pzopt.MapStreets: the world map reuses the whole street-label layout while its view, options, style and streets are unchanged. */
   public static final boolean MAP_STREET_CACHE = bool("mapStreetCache", true);
   /** WorldMapVisited: the map's visited-area texture rebuilt a row at a time (the same bytes; stock re-derived the row span per texel). */
   public static final boolean MAP_VISITED_FAST = bool("mapVisitedFast", true);
   /** devMapVisitedCheck: the stock loop re-checks every texel mapVisitedFast wrote. */
   public static final boolean DEV_MAP_VISITED_CHECK = bool("devMapVisitedCheck", false);
   /**
    * WorldMapVisited.isCellVisible (2026-11-22, pzopt.MapCells): the map's "is this cell explored" test, asked for every
    * cell in view each frame, reads the packed flag bytes directly (one int a block row) instead of up to 100 getFlags
    * calls; the same answer. Was 40 % of the render thread zoomed out on a large map.
    */
   public static final boolean MAP_CELL_FAST = bool("mapCellFast", true);
   /** devMapCellCheck: stock hasFlags runs beside mapCellFast on every cell and any difference is logged. */
   public static final boolean DEV_MAP_CELL_CHECK = bool("devMapCellCheck", false);
   /** devMapStreetCheck: lay the street labels out on every reuse too and log when the kept layout differs. */
   public static final boolean DEV_MAP_STREET_CHECK = bool("devMapStreetCheck", false);
   /**
    * uiRetained: fresh renders from mouse movement alone, per element and second (clicks, wheel and keys are immediate);
    * 0 = on every frame the pointer moves over it (2026-10-14; was 60). Elements uiVerify can check ignore it.
    */
   public static final int UI_HOVER_HZ = integer("uiHoverHz", 0);
   /** uiRetained: longest time between fresh renders of an element whose output stayed identical. */
   public static final int UI_RETAINED_MAX_MS = integer("uiRetainedMaxMs", 1000);
   /** uiRetained: elements whose fresh render costs less than this (us) keep the stock rate. */
   public static final int UI_RETAINED_CHEAP_US = integer("uiRetainedCheapUs", 10);
   /** uiRetained: child elements (buttons, list panels ...) are recorded and replayed too. */
   public static final boolean UI_RETAINED_CHILDREN = bool("uiRetainedChildren", true);
   /** uiRetained: child elements whose fresh render costs less than this (us) are always rendered fresh. */
   public static final int UI_RETAINED_CHILD_CHEAP_US = integer("uiRetainedChildCheapUs", 2);
   /** uiRetained: identical fresh renders in a row before an element backs off (animations keep their stock rate). */
   public static final int UI_RETAINED_STREAK = integer("uiRetainedStreak", 4);
   /** uiRetained: an element backs off only when its output has not changed for this long (slow fades keep the stock rate). */
   public static final int UI_RETAINED_STATIC_MS = integer("uiRetainedStaticMs", 250);
   /** uiRetained: after a click, key or wheel every element keeps the stock rate this long (its consequences arrive). */
   public static final int UI_RETAINED_SETTLE_MS = integer("uiRetainedSettleMs", 300);
   /** devUiRetainedCheck: render replays fresh anyway and count the ones that would have been stale. */
   public static final boolean DEV_UI_RETAINED_CHECK = bool("devUiRetainedCheck", false);
   /**
    * devUiTruth (2026-10-14, UI latency pass): the UI renders every frame with every top-level element fresh (the ground
    * truth of what the screen should show), while the uiRetained schedule and stock's uiRenderFPS schedule are simulated
    * beside it; each stretch where what a schedule would show differs from the truth is logged with its cause and
    * length (X / Y lines in pzopt-ui.out, harness/uiprof.py --truth).
    */
   public static final boolean DEV_UI_TRUTH = bool("devUiTruth", false);
   /**
    * uiVerify (2026-10-14, UI latency pass): uiRetained elements replay only while their last fresh render's read set
    * (pzopt.UiDeps: the Lua tables it read, the Java getters it called and their results, the pointer position) is
    * unchanged, checked every frame; a change (an item renamed, a stat, the clock, the pointer over it) renders the element
    * fresh in that same frame instead of after the back-off timer (up to uiRetainedMaxMs) or the hover rate (uiHoverHz).
    */
   public static final boolean UI_VERIFY = bool("uiVerify", true);
   /**
    * uiDepsKeyIndex (2026-10-26, Lua VM pass): a recording render's table reads are deduplicated through a hash index once
    * a table has 4 keys read (UiDeps.Log.addKey; the linear scan was 80 % of UiDeps' time and 12 % of all Lua time on the
    * 54-mod list). Same entries, same order; false = the scan (A/B).
    */
   public static final boolean UI_DEPS_KEY_INDEX = bool("uiDepsKeyIndex", true);
   /**
    * uiAnimate: an element whose output changed in its last fresh renders (an animation, smooth scrolling, a drag, the map
    * while panning) renders fresh on every frame instead of at uiRenderFPS.
    */
   public static final boolean UI_ANIMATE = bool("uiAnimate", true);
   /** uiVerify / uiAnimate: UI frames no click, key or UI event caused come at most this often (0 = the display refresh, -1 = every frame). */
   public static final int UI_MAX_HZ = integer("uiMaxHz", 0);
   /**
    * uiSlack: those UI frames' fresh renders only when they fit in the time the frame has left before the frame cap (the
    * game thread's measured work without them); an element left waiting renders at uiRenderFPS at the latest (stock).
    */
   public static final boolean UI_SLACK = bool("uiSlack", true);
   /**
    * uiMoveReplay: a window whose fresh render after a move was its previous commands shifted by the move (learned per
    * window) is replayed shifted while it is dragged, instead of running its Lua every frame; it still renders fresh at
    * uiRenderFPS at the least.
    */
   public static final boolean UI_MOVE_REPLAY = bool("uiMoveReplay", true);
   /** devHotsaveTiming: IsoMetaGrid.save logs its serialize / write time per file (the transfer hitch). */
   public static final boolean DEV_HOTSAVE_TIMING = bool("devHotsaveTiming", false);
   /** pzopt.HotsaveWarmup: the loader serialises the map metadata three times into a scratch buffer, so the first hot save runs JIT-compiled code. */
   public static final boolean HOTSAVE_WARMUP = bool("hotsaveWarmup", true);
   public static final boolean UI_PROFILE = bool("uiProfile", INSTRUMENT); // pzopt.UiProfile: exact UI update / render timing per frame and per top-level element (Zomboid/pzopt-ui.out); on in instrumented runs
   public static final boolean LUA_PROFILE = bool("luaProfile", INSTRUMENT); // pzopt.LuaProfile: the game-thread sampler also names the Lua function it caught (Zomboid/pzopt-lua.out); on in instrumented runs
   public static final String GC_MODE = string("gcMode", "g1"); // pzopt.GcChoice: the next launch's collector. g1 (default, the maintainer's decision 2026-09-23) | auto (G1 on gcG1Cores cores or fewer) | stock (the launcher's own ZGC; undoes our switch)
   public static final int GC_G1_CORES = integer("gcG1Cores", 4);
   /**
    * pzopt.GcChoice: the next launch's C2 compiles without speculative traps (-XX:PerMethodTrapLimit=0
    * -XX:PerBytecodeTrapLimit=0, marker -Dpzopt.jit=steady): every branch is compiled instead of pruning the ones the
    * profile never saw. A walk through the world deoptimized ~2,000 compiled methods per 100 s (unstable_if: a branch
    * never taken while profiling, then taken in a new street) and recompiled 16,600, a compiler thread busy for the whole
    * walk; without the traps the JIT used 0.43 cores instead of 0.83, same game-thread time (the flip, 2026-09-24).
    * Since 2026-10-15 (maintainer) also -XX:-UseTypeSpeculation (f8-resid: the ~45 speculative-type deoptimizations of a
    * Louisville route, IsoPlayer.updateLOS among them at the horde's first sight, gone); run.sh adds the same flags.
    */
   public static final boolean JIT_STEADY = bool("jitSteady", true);
   public static final int GC_PAUSE_MS = integer("gcPauseMs", 0); // -XX:MaxGCPauseMillis added with the G1 switch (0 = auto: 5 ms with gcG1Tuned, else G1's own 200 ms target)
   public static final boolean GC_G1_TUNED = bool("gcG1Tuned", true); // pzopt.GcChoice (2026-10-14, maintainer): with gcMode=g1 the next launch also gets the GC pass's G1 set for frame pacing (small young generation, no survivor copies, mixed collections in small steps, a larger code cache; GcChoice.TUNE_FLAGS, marker -Dpzopt.gctune=), written only on the Java release it was checked on
   public static final String GC_HEAP = string("gcHeap", "auto").toLowerCase(java.util.Locale.ROOT); // pzopt.GcChoice: the next launch's -Xmx: auto (default: gcHeapAutoMb, or gcHeapAutoModsMb with gcHeapAutoMods mods or more) | game (the launcher's own, 3072 MB on Steam) | a size in MB; what it writes is never more than half the RAM; auto never lowers a larger -Xmx and an -Xmx changed by hand stays the player's (2026-10-19)
   public static final int GC_HEAP_AUTO_MB = integer("gcHeapAutoMb", 4096); // gcHeap=auto without a big mod list (vanilla horde: ~2.8 GB live, the launcher's 3 GB 95 % full)
   public static final int GC_HEAP_AUTO_MODS = integer("gcHeapAutoMods", 30); // gcHeap=auto: this many enabled mods (heap peak ~+20 MB a mod: 66 mods filled 4 GB to 3.7 GB on the drive, a horde adds ~0.4 GB) (main menu or the last save, the larger) or more take gcHeapAutoModsMb
   public static final int GC_HEAP_AUTO_MODS_MB = integer("gcHeapAutoModsMb", 8192); // gcHeap=auto with a big mod list (132 mods: ~4 GB live, 4 GB heaps froze in Full GCs)
   public static final boolean LUA_GC_NOOP = bool("luaGcNoop", true); // src/lua/shared/pzopt/pzopt_lua_gc.lua: Lua collectgarbage("collect"/"step") returns at once instead of System.gc() (a ~280 ms Full GC per call)
   public static final boolean GC_HEAP_FIXED = bool("gcHeapFixed", false); // pzopt.GcChoice: -Xms = -Xmx (the heap is never resized)
   public static final boolean GC_PRE_TOUCH = bool("gcPreTouch", false); // pzopt.GcChoice: -XX:+AlwaysPreTouch (heap pages committed at boot)
   public static final String JIT_MODE = string("jitMode", "auto"); // pzopt.JitGovernor: tiered (stock) | c1play (C2 excluded from world start on) | c2idle (C2 threads at SCHED_IDLE from world start, Linux; no measured gain) | auto (default: c1play on jitC1Cores cores or fewer, there with the C2 threads at SCHED_IDLE for what they had already taken; stock above)
   public static final int JIT_C1_CORES = integer("jitC1Cores", 4);
   public static final boolean LIGHTING_VISION_PARALLEL = bool("lightingVisionParallel", false); // pzopt.VisionBatch (off: on the CPU-bound 4-core Dell the workers got no core and the game thread did the batch itself, no fps change): the vision tests of every dirty chunk level on the FrameBatch workers before LightingJNI.updateChunk
   public static final String LIGHT_ENGINE = string("lightEngine", "native"); // which engine computes the light: native = the game's library, java = pzopt.JavaLight, check = both, compared square by square (pzopt.LightEngine)
   public static final int DEV_LIGHT_RECORD = integer("devLightRecord", 0); // dev: MB of the lighting library's calls to record into <cachedir>/pzopt-light.rec.gz (harness/lighting replays them)
   public static final boolean DEV_VISION_CHECK = bool("devVisionCheck", false); // dev: recompute each precomputed vision value on the game thread and count mismatches (log line)
   public static final int RENDER_CHUNK_PREWARM = integer("renderChunkPrewarm", -1); // render chunks (texture + depth + FBO) created when the world loads, so first bakes in play find the pool filled (0 = off, -1 = auto: the most render chunks in use at once in the previous session + 5 %, kept in Zomboid/pzopt/renderchunk-pool.txt; 96 on the first run; a Dell walk used 114)
   public static final int RENDER_CHUNK_TOP_UP = integer("renderChunkTopUp", 32); // keep this many free render chunks for the current zoom's texture size, made a few a frame ahead of need (0 = off)
   public static final int RENDER_CHUNK_TOP_UP_PER_FRAME = Math.max(1, integer("renderChunkTopUpPerFrame", 2)); // renderChunkTopUp: new render chunks per frame at most
   /**
    * Render-thread GL calls that return a value wait for NVIDIA's driver thread to drain its queue (the render thread's
    * late frames on the Rosewood drive: ~40 % of their samples). glNoSync answers them without the driver: texture names
    * from a pool filled in batches while the render thread waits anyway (pzopt.GlNames), the corpse atlas's program from
    * ShaderHelper's record (pzopt.GlState), the tree append's target from the bound render chunk, no framebuffer status
    * check for render-chunk FBOs after the first complete one (TextureFBO).
    */
   public static final boolean GL_NO_SYNC = bool("glNoSync", false);
   public static final int GL_NAME_POOL = Math.max(8, integer("glNamePool", 1024)); // glNoSync: texture names kept ready (1024 since 2026-10-12: on the Louisville horde 256 ran dry in the frames that bring new zombies, 2,327 glGenTextures round trips a run)
   public static final boolean WEATHER_NO_GLGET = bool("weatherNoGlGet", true); // WeatherParticleDrawer takes the current shader program from ShaderHelper's record instead of glGetInteger (a driver sync per call)
   public static final boolean DEV_GL_STATE_CHECK = bool("devGlStateCheck", false); // dev: also query the driver and count disagreements with the recorded program
   public static final boolean PROPERTY_SURFACE_NOALLOC = bool("propertySurfaceNoAlloc", true); // PropertyContainer.initSurface walks its entries without allocating a capturing lambda per call (C1 code, jitMode)
   public static final boolean CHUNK_MAP_FAST = bool("chunkMapFast", true); // IsoChunkMap.getGridSquareDirect without helper calls, calculateZExtentsForChunkMap over the grid width instead of length x length
   public static final boolean SAVE_CELL_ASYNC = bool("saveCellAsync", true); // no effect since 42.21 (its requestSaveCell only queues the cell key, the MapCollisionData thread saves throttled); on 42.20 ZombiePopulationManager.requestSaveCell snapshots without saveLock (held by the MapCollisionData thread through each native cell write) and keeps one pending write per cell (a drive unloads dozens of chunks of the same cell)
   public static final boolean WORLD_SOUND_FAST = bool("worldSoundFast", true); // addSound walks only the loaded chunk grid; FishSchoolManager.addSoundNoise skips a repeat of an identical call in the same game minute (the house alarm adds its sound every frame)
   public static final boolean KEYBOARD_FRESH = bool("keyboardFresh", true); // GameKeyboard reads the keyboard poll it swaps in (stock: the previous one, a frame behind mouse and pad)
   public static final boolean PAD_FRESH = bool("padFresh", true); // 2026-10-24 (osk-lag): Input.updateGameThread takes the pad's button edges from the poll it swaps in (stock: the previous one, so every button (A, B, X, Y, bumpers, Back, Start, sticks' clicks, a button-mapped D-pad) acted a frame after the hat and the sticks)
   public static final boolean TEXT_ENTRY_EARLY = bool("textEntryEarly", true); // 2026-10-24 (osk-lag): the focused text box takes this frame's typed characters right after the keyboard swap, before the UI draws (stock: after the frame's render, so a typed or on-screen-keyboard character showed a frame later)
   public static final boolean OSK_FAST = bool("oskFast", true); // 2026-10-24 (osk-lag): the on-screen keyboard (pzopt_osk_fast.lua): a key highlight follows a pad move at once (stock fades it in over 100 ms, out over 200) and the cursor sits on the default key when it opens (stock: no key lit, row 1 column 1)
   public static final boolean INPUT_LATCH = bool("inputLatch", true); // the game thread gets a fresh event pump + input poll from the render thread right before its input swap (pzopt.InputLatch)
   public static final int INPUT_LATCH_WAIT_US = integer("inputLatchWaitUs", 1500); // longest the game thread waits for that poll
   public static final boolean FOCUS_EVENTS = bool("focusEvents", false); // vid-client 2026-12-11 (pzopt.FocusEvents), X11 / XWayland only: the window's focus from GLFW's focus event plus a question every 500 ms, instead of XGetInputFocus, a round trip to the X server on the render thread every frame (10-44 us a frame, 5-66 frames over 0.5 ms a run)
   public static final int DEV_FOCUS_EVENTS_MS = Math.max(0, integer("devFocusEventsMs", 0)); // dev: focusEvents alternated every this many ms of System.nanoTime (odd periods on), for an in-run A/B with devSwapProbe's focus column (harness/focusprobe.py)
   public static final boolean FRAME_START_GATE = bool("frameStartGate", false); // the game thread waits for pipeline room before it reads input, not after building the frame
   public static final int GPU_MAX_FRAMES = integer("gpuMaxFrames", 0); // frames the render thread lets queue behind the GPU (GL fence after the swap), 0 = the driver's own limit
   public static final boolean CURSOR_LATCH = bool("cursorLatch", false); // the game-drawn cursor (lock cursor to window) moved to the newest pointer position right before the frame is drawn
   public static final int AIM_HOLD_MS = integer("aimHoldMs", 150); // right-mouse hold before the player aims (stock 150: shorter taps open the context menu)
   public static final boolean VBLANK_LOCK = bool("vblankLock", false); // with vsync on: the game starts each frame a measured time before the display's vblank (GLX_NV_delay_before_swap)
   public static final int VBLANK_LOCK_MARGIN_US = integer("vblankLockMarginUs", 1000); // margin over the p95 of go -> swap
   public static final boolean VSYNC_ADAPTIVE = bool("vsyncAdaptive", false); // with vsync on: swap interval -1 (GLX/WGL_EXT_swap_control_tear), a late frame tears instead of waiting for the next refresh
   public static final boolean REFLEX_BOOST = bool("reflexBoost", false); // NVIDIA: hold "prefer maximum performance" (NVML PowerMizer, released when the game exits) while a world is loaded
   public static final boolean REFLEX_SLEEP = bool("reflexSleep", false); // Reflex-style just-in-time sleep before the input sample (pzopt.LowLatency)
   public static final int REFLEX_QUEUE_US = integer("reflexQueueUs", 500); // the frame queue reflexSleep aims for
   public static final int REFLEX_CAP_FPS = integer("reflexCapFps", 0); // with reflexSleep: frame starts no faster than this (-1 = auto with vsync: refresh - refresh^2/3600, 0 = off)
   public static final boolean OCCLUSION_SKIP_LIGHTING_ONLY = bool("occlusionSkipLightingOnly", true);
   public static final boolean LIGHT_INFO_CHUNK_GATE = bool("lightInfoChunkGate", true);
   public static final boolean LIGHT_INFO_ONCE_PER_FRAME = bool("lightInfoOncePerFrame", true);
   public static final int FILE_THREADS = Math.max(1, integer("fileThreads", Math.max(4, Runtime.getRuntime().availableProcessors() / 2)));
   public static final int FILE_INFLIGHT = Math.max(1, integer("fileInflight", 4 * FILE_THREADS));
   public static final boolean PNG_PAETH_FAST = bool("pngPaethFast", true);
   public static final boolean DEPTH_MAP_FAST = bool("depthMapFast", true);
   public static final String TILE_DEPTH_FIX = string("tileDepthFix", "auto").trim().toLowerCase(java.util.Locale.ROOT); // issue #38: fitted depth for the tiles that share a generic box (pzopt.TileDepthFix); auto = while pixelLight / AO / sun shadows / reflections read the depth, on, off
   public static final boolean TILE_DEPTH_CANOPIES = bool("tileDepthCanopies", true); // tileDepthFix for the store canopies too: fitted sloped slabs, depth only on the sprite's own texels (2026-09-29: canopies closer to the features-off look, no frame cost, ~+200 ms once at load)
   public static final boolean TILE_DEPTH_CEILING = bool("tileDepthCeiling", false); // measured and off (2026-09-29): every depth texture's top rows clamped under the ceiling at upload (boot); no visible change on the canopies
   public static final boolean ZONE_EDGE_PREFILTER = bool("zoneEdgePrefilter", true);
   public static final boolean ELECTRICITY_LEVEL_RANGE = bool("electricityLevelRange", true);
   public static final boolean LAZY_OPTIONS_SCREEN = bool("lazyOptionsScreen", true); // the options screen built when first opened, key bindings at once (Lua)
   public static final boolean PREVIEW_CLIPS = bool("previewClips", false); // the options tabs' before / after GIFs in the preview panel; the tick box in each tab's header saves it at once (Lua)
   /** measurement (gtw-lua 2026-12-04): listener coverage per Lua event over the harness route, pzopt-luacoverage.out (pzopt.LuaCoverage). */
   public static final boolean DEV_LUA_COVERAGE = bool("devLuaCoverage", false);
   public static final boolean LUA_EVENT_PROFILE = bool("luaEventProfile", false); // measurement: time every Lua event handler (pzopt.LuaEventProfile)
   // --- Lua event dispatch and the mod tick rate (pzopt.LuaTick, 2026-10-25, from a Discord suggestion: OnTick fires every
   // frame, a big mod list's handlers barrage the game thread). Read docs/override-edits.md "Lua tick" before changing them.
   /** Event.trigger without the per-call profiler key string and the O(n) "still listed" test (stock behaviour, proven by LuaTickTest). */
   public static final boolean LUA_EVENT_DISPATCH_FAST = bool("luaEventDispatchFast", true);
   /** An event handler that is an empty Lua function (one RETURN) is not called (no effect either way). */
   public static final boolean LUA_EVENT_SKIP_EMPTY = bool("luaEventSkipEmpty", true);
   /** 0 = every frame (stock); N = a mod's handler of a capped event (luaTickEvents) runs at most N times a second (default 60: nothing changes at 60 fps or below). */
   public static final int LUA_TICK_HZ = Math.max(0, integer("luaTickHz", 60));
   /** The events whose mod handlers luaTickHz / luaTickAdaptive may space out (OnRenderTick and the UI events never). */
   public static final String LUA_TICK_EVENTS = string("luaTickEvents", "OnTick,OnPlayerUpdate,OnTickEvenPaused");
   /** off | budget (a mod Lua time budget from the game thread's headroom, max-min fair) | aimd (the budget halves / grows). */
   public static final String LUA_TICK_ADAPTIVE = string("luaTickAdaptive", "off").toLowerCase(java.util.Locale.ROOT);
   /** Adaptive target frame rate; 0 = the frame cap in force, else 240 when uncapped. */
   public static final int LUA_TICK_TARGET_FPS = Math.max(0, integer("luaTickTargetFps", 0));
   /** The adaptive budget only shrinks while the game thread is at least this busy (% of the frame on the CPU). */
   public static final int LUA_TICK_BUSY_PCT = Math.max(0, Math.min(100, integer("luaTickBusyPct", 80)));
   /** The smallest adaptive mod Lua budget a frame keeps (µs). */
   public static final int LUA_TICK_MIN_BUDGET_US = Math.max(0, integer("luaTickMinBudgetUs", 1000));
   /** A spaced-out handler still runs at least every N frames ... */
   public static final int LUA_TICK_MAX_STALE_FRAMES = Math.max(1, Math.min(120, integer("luaTickMaxStaleFrames", 4)));
   /** ... and at least every N ms (whichever comes first). */
   public static final int LUA_TICK_MAX_STALE_MS = Math.max(1, integer("luaTickMaxStaleMs", 250));
   /** Spike deferral: a spaced-out handler due on a frame that is already this % of the smoothed frame time long when the event fires waits a frame (within its staleness bound); 0 = off. */
   public static final int LUA_TICK_SPIKE_DEFER_PCT = Math.max(0, integer("luaTickSpikeDeferPct", 0));
   /** Adaptive: handlers whose mean call costs less than this (µs) stay every frame (spacing them out buys the budget nothing). The cap (luaTickHz) spaces them too. */
   public static final int LUA_TICK_CHEAP_US = Math.max(0, integer("luaTickCheapUs", 20));
   /** Spread the spaced-out handlers over the frames of their period (projected-load ring) instead of all on one frame. */
   public static final boolean LUA_TICK_STAGGER = bool("luaTickStagger", true);
   /** The stagger places handlers by their measured cost (largest first, rebalanced) instead of by count. */
   public static final boolean LUA_TICK_COST_AWARE = bool("luaTickCostAware", true);
   /** fps = a spaced-out handler reads the frame-time getters (getMultiplier, getTimeDelta, ...) summed over the frames since its last call; object = the same through perObjectMultiplier; off. */
   public static final String LUA_TICK_TIME_COMP = string("luaTickTimeComp", "fps").toLowerCase(java.util.Locale.ROOT);
   /** Handlers whose code reads input, the camera, the screen or moves characters (pzopt.LuaTickScan) stay every frame. */
   public static final boolean LUA_TICK_SCAN = bool("luaTickScan", true);
   // luaTickScan's kinds of per-frame work: input (keys, mouse, pad), screen (camera, screen coordinates), ui (placing /
   // drawing UI, speech), move (positions, facing, animation variables), ticks (a numberTicks modulo throttle)
   public static final String LUA_TICK_SCAN_KINDS = string("luaTickScanKinds", "input,screen,ui,move,ticks");
   /**
    * A handler whose only per-frame reason is input polling (luaTickScan found input calls and nothing else) is spaced out
    * like the rest, and also runs in every frame where a key, a mouse button or the wheel changed (the frames an
    * isKeyPressed / button edge exists) and every frame while a controller is assigned to a player.
    */
   public static final boolean LUA_TICK_INPUT_WAKE = bool("luaTickInputWake", false);
   /** Mod ids (comma separated) whose handlers always run every frame (the player's per-mod choice; ModLuaTick.KNOWN adds built-in ones). */
   public static final String LUA_TICK_MODS_EVERY_FRAME = string("luaTickModsEveryFrame", "");
   /** Mod ids whose handlers are spaced out even where the scan or the known list would keep them every frame. */
   public static final String LUA_TICK_MODS_CAPPED = string("luaTickModsCapped", "");
   /** The handler argument numberTicks: real (the game's frame count, stock) | own (+1 per call of that handler). */
   public static final String LUA_TICK_TICKS = string("luaTickTicks", "real").toLowerCase(java.util.Locale.ROOT);
   /** Time one in N handler calls for the cost estimate (every call while a handler is new or a recording runs). */
   public static final int LUA_TICK_SAMPLE_EVERY = Math.max(1, integer("luaTickSampleEvery", 4));
   /** Measurement: per-handler table + per-frame rows into the benchmark's results (step-NN-...-luatick.*) and the console. */
   public static final boolean LUA_TICK_STATS = bool("luaTickStats", false);
   /** dev: within-run A/B, the schedule (cap / adaptive), the fast dispatch (devLuaTickAlternateWhat=fast) or all three of schedule, fast dispatch and empty-handler skip (=all) switch off and on every N ms. */
   public static final int DEV_LUA_TICK_ALTERNATE = Math.max(0, integer("devLuaTickAlternate", 0));
   public static final String DEV_LUA_TICK_ALTERNATE_WHAT = string("devLuaTickAlternateWhat", "schedule").toLowerCase(java.util.Locale.ROOT);
   /** 0 = off; N = a Lua error repeated by the same event handler with the same message is printed N times, then counted. */
   public static final int LUA_ERROR_THROTTLE = Math.max(0, integer("luaErrorThrottle", 3));
   public static final boolean MOD_LUA_PROFILE = bool("modLuaProfile", true); // measurement: harness runs record each mod's Lua per frame over the route window (pzopt.HarnessModLua -> ModLuaProfile: pzopt-luaprof.out / pzopt-luaprof-frames.out); no effect outside harness runs (the in-game benchmark has its own modlua plan key)
   public static final boolean DEV_ELECTRICITY_CHECK = bool("devElectricityCheck", false); // dev: count the stock 64-level walk in the same call (instrumented runs)
   public static final int FILE_INFLIGHT_LOAD = Math.max(FILE_INFLIGHT, integer("fileInflightLoad", 128));
   public static final int FILE_THREADS_WAIT = Math.max(1, integer("fileThreadsWait", Runtime.getRuntime().availableProcessors()));
   public static final int TEXTURE_BUFFER_MB = Math.max(1, integer("textureBufferMb", 64));
   public static final boolean PARALLEL_DEPTH_MAPS = bool("parallelDepthMaps", true);
   public static final boolean LOADER_CPU_FIXES = bool("loaderCpuFixes", true);
   /** the file list at start without a question to the system per file; measured on Windows only, so off elsewhere. */
   public static final boolean FILE_LIST_FAST = bool("fileListFast", System.getProperty("os.name", "").startsWith("Win"));
   /** the finished file list, as the game and its mods see it, into Zomboid/pzopt-files.out (pzopt.FileList.dump): on and off give the same file. */
   public static final boolean DEV_FILE_LIST_DUMP = bool("devFileListDump", false);
   public static final boolean SCRIPT_PARSER_FAST = bool("scriptParserFast", true);
   public static final boolean FMOD_ASYNC = bool("fmodAsync", true);
   public static final boolean NO_LOAD_FADE = bool("noLoadFade", true);
   /** new game: show click-to-start as soon as loading is done instead of after the 33 s intro text. */
   public static final boolean NO_INTRO_WAIT = bool("noIntroWait", true);
   /** the loading screen enters the world as soon as it is loaded instead of waiting for "click to start". */
   public static final boolean NO_CLICK_TO_START = bool("noClickToStart", true);
   /** single player: a black screen instead of the loading screen, then the world with no fade from black. */
   public static final boolean NO_LOADING_SCREEN = bool("noLoadingScreen", true);
   /** single player: the initial chunks load nearest-first and the world is entered once the 7 x 7 around the player are in. */
   public static final boolean CENTER_FIRST_LOAD = bool("centerFirstLoad", true);
   public static final int CENTER_FIRST_ENTRY_RADIUS = integer("centerFirstEntryRadius", 3); // chunks around the player handed over before the first world frame (0..3)
   /** exit saves keep the view around the player; Continue shows it with chunks popping in (else the stock loading screen). */
   public static final boolean RESUME_SHOT = bool("resumeShot", true);
   /** how much of the world the exit shot keeps: floors | buildings | world | full (pzopt.ResumeShot.beginCapture) */
   public static final String RESUME_SHOT_DETAIL = string("resumeShotDetail", "full").trim().toLowerCase(java.util.Locale.ROOT);
   public static final boolean BOOT_PUMP = bool("bootPump", true);
   public static final boolean EARLY_MODELS = bool("earlyModels", true);
   public static final boolean LUA_PRECOMPILE = bool("luaPrecompile", true);
   public static final boolean PRELOAD_ANIM_SETS = bool("preloadAnimSets", true);
   public static final boolean TILE_DEF_PRELOAD = bool("tileDefPreload", true);
   public static final boolean SKIP_ID_CHECKS = bool("skipIdChecks", true);
   public static final boolean VORONOI_FAST = bool("voronoiFast", true);
   public static final boolean EARLY_TILE_PACKS = bool("earlyTilePacks", true);
   public static final boolean AOT_CACHE = bool("aotCache", true);
   /** dev: let a harness run drive the aotCache cycle (normally inert there: run.sh owns the launcher JSON). */
   public static final boolean DEV_AOT_CACHE_HARNESS = bool("devAotCacheHarness", false);
   /**
    * aotCache (f9-burst, 2026-10-15): the record / use launches also carry -XX:+UnlockDiagnosticVMOptions
    * -XX:-AOTInvokeDynamicLinking. With the game's Zulu 25.0.1 every recording session's cache assembly (the child JVM the
    * JDK starts at exit) died in ArchiveHeapWriter::compute_ptrmap ("Metadata ... should have been archived": an archived
    * invokedynamic / lambda object refers to a class the AOT cache excludes, the pre-Java-6 trove and lwjgl.util classes),
    * so no player ever got a cache: hs_err_pid*.log in the game folder at every second quit, and the launcher went record
    * -> use (cache missing) -> record forever. Without AOT-linked invokedynamic the assembly succeeds and keeps the classes
    * and all method profiles (28,423 MethodTrainingData from a Louisville session). On by default since 2026-10-15 (maintainer).
    */
   public static final boolean AOT_NO_INDY = bool("aotNoIndy", true); // on by default since 2026-10-15 (maintainer): the players' aotCache gets its cache at last
   /**
    * f9-burst (2026-10-15): the 128 generic zombie bodies of DeadBodyAtlas (the flat sprites of atlas / LOD zombies) are
    * requested a few a frame once the world exists, instead of in the frames a horde first comes into view (pzopt.BodyAtlasPrewarm;
    * exact: the same cached textures, made earlier). On by default since 2026-10-15 (maintainer).
    */
   public static final boolean DEV_ZOMBIE_GROUP_CENSUS = bool("devZombieGroupCensus", false); // dev (f9-burst): ZombieGroupManager's groups / members / timing every 10 s in the console (also on in instrumented runs)
   public static final boolean BODY_ATLAS_PREWARM = bool("bodyAtlasPrewarm", true); // on by default since 2026-10-15 (maintainer)
   public static final int BODY_ATLAS_PREWARM_PER_FRAME = Math.max(1, integer("bodyAtlasPrewarmPerFrame", 2));
   public static final int BODY_ATLAS_PREWARM_DELAY_FRAMES = Math.max(0, integer("bodyAtlasPrewarmDelayFrames", 60));
   public static final boolean ANIM_CLIP_CACHE = bool("animClipCache", true);
   /** auto = honour options.ini (frameRate / uncappedFPS); true / false force the frame cap off / on for a run. */
   public static final String UNCAPPED_FPS = string("uncappedFps", "auto");
   /** Run key: > 0 locks game and menus at exactly this fps for this launch, nothing persisted (A/B runs; the uncappedFps restore dance can leave another cap). */
   public static final int FRAME_CAP_FPS = integer("frameCapFps", 0);
   /**
    * Dev key (game-thread wall pass, gtw-simcap 2026-12-04, a behaviour change, off): > 0 runs the simulation step of
    * GameWindow.logic (loopback packets, input, the in-game state update with physics, the world and every object, the Lua
    * tick events) at most this many times a second and at most once per frame, while every frame still updates the UI and
    * the sound, builds the draw list and presents (pzopt.SimCap). The step's multiplier is the time since the last step,
    * with stock's clamp. No interpolation: the picture moves at the step rate. Single player only; inert while paused and
    * while the frame rate is at or below the cap.
    */
   public static volatile int SIM_RATE_HZ; // live (loadLive, GtwLive)
   /**
    * Part of simRateHz (only acts under the cap): the capped step sees PerformanceSettings' frame lock as the step rate,
    * put back after the step. Stock scales its per-frame chances (Rand.AdjustForFramerate, ~47 sites) and frame counters
    * (thump interval, rain splash timers, sleep speech) by the lock on the assumption that it is the step rate; with it on
    * a capped step is exactly a stock player's step at a frame lock of simRateHz. Off: the lock stays the player's (240 at a
    * 240 lock), so those chances run at simRateHz / lock of their stock rate a second.
    */
   public static volatile boolean SIM_LOCK_FPS; // live (loadLive, GtwLive)
   /**
    * simRateHz (acts only under the cap): a capped step whose measured gap is within 25 % of 1/simRateHz takes the
    * nominal step (multiplier 60 / simRateHz, average fps = simRateHz), as a game locked at simRateHz does; the pacer's
    * debt keeps the steps at simRateHz a second, so game time does not drift.
    */
   public static volatile boolean SIM_STEP_NOMINAL; // live (loadLive, GtwLive)
   /**
    * With simRateHz (off by default, a behaviour change of what is drawn): every frame draws the moving objects (characters,
    * vehicles with their seated characters) and player 0's camera at the blend of the last two completed steps, at the
    * frame's time minus one step interval (pzopt.SimInterp): motion even in time, one step behind. The simulation never
    * reads a blended value (put back right after renderInternal). Poses and facing stay at the step rate.
    */
   public static volatile boolean SIM_INTERP; // live (loadLive, GtwLive)
   /**
    * Extra frames between the game's steps (2026-12-27, docs/brief-extra-frames.md, off by default): the simulation runs
    * {@link #EXTRA_FRAMES_HZ} times a second (or simRateHz, when that is set) and the frames in between are drawn without a
    * step: simInterp for what walks, the cars and the driving camera at the frame's own time (pzopt.VehicleSmooth), and the
    * parts of the drawing that only a step can change are not done again (pzopt.ExtraFrame). Inert where simRateHz is.
    */
   public static volatile boolean EXTRA_FRAMES; // live (loadLive, GtwLive)
   public static final int EXTRA_FRAMES_HZ = 240;
   public static final int DEV_EXTRA_CHECK = Math.max(0, integer("devExtraCheck", 0)); // dev, extraFrames: every Nth frame between two steps works the vision cone's walls out again and compares them with the step's (console)
   public static final boolean DEV_EXTRA_FULL = bool("devExtraFull", false); // dev, extraFrames: the frames between two steps work everything out again (what the shortcuts of pzopt.ExtraFrame save and change)
   /**
    * With simRateHz (on by default since 2026-12-17, nothing without the interval; whole steps in split screen): the capped step updates the zombies within
    * simSliceNear tiles of a player and spreads the others that are due evenly over the frames before the next step
    * (pzopt.SimSlice), at least simSliceMin a frame. Every zombie still gets one update per step, with the step's own values.
    */
   public static volatile boolean SIM_SLICE;
   /** With simSlice: the whole step is spread, not its zombies alone (pzopt.StepFiber, 2026-12-17); off = the 2026-12-15 prototype. */
   public static volatile boolean SIM_SLICE_STEP;
   public static final boolean DEV_FIBER_LOCKS = bool("devFiberLocks", false); // simSlice: the game thread's lock list is read every turn of the loop (pzopt.LockList)
   public static final boolean DEV_FIBER_HOLD_LOCK = bool("devFiberHoldLock", false); // simSlice: the fault of 2026-12-19 again, the loop's lock held around the step: freezes the game
   public static volatile int SIM_SLICE_NEAR;
   public static volatile int SIM_SLICE_MIN;
   /** Dev (gtw-simcap): one row per frame in Zomboid/pzopt-simmotion.out (time, step, blend, camera, four zombies on screen) for harness/simmotion.py. */
   public static final boolean DEV_SIM_MOTION_LOG = bool("devSimMotionLog", false);
   /** Dev (gtw-simcap): a comma list of step rates (0 = every frame) that simRateHz cycles through, each for devSimRateCycleMs (cost of one update against its step size, within one run; harness/simcap.py). */
   public static final String DEV_SIM_RATE_CYCLE = string("devSimRateCycle", "");
   public static final int DEV_SIM_RATE_CYCLE_MS = Math.max(50, integer("devSimRateCycleMs", 700));
   /** Dev (gtw-simcap): one line per frame in Zomboid/pzopt-simcap.out (step or not, rate, wall, logic / render ns, game-thread CPU, step multiplier) even with simRateHz=0 (the reference run). */
   public static final boolean DEV_SIM_CAP_LOG = bool("devSimCapLog", false);
   /** Dev (gtw-simcap): the cap's leak detector (pzopt.SimLeak): simulation state that changes on frames without a step, by field, in pzopt-simleak.out. Needs simRateHz; costs milliseconds a frame. */
   public static final boolean DEV_SIM_LEAK_CHECK = bool("devSimLeakCheck", false);
   /** Dev (gtw-simcap): the showcase=horde rig writes one line per round in Zomboid/pzopt-shotlog.out (pzopt.ShotLog: trigger-down facts, aim error, who lost health, kills, time to the next press); harness/shotlog.py. */
   public static final boolean DEV_SHOT_LOG = bool("devShotLog", false);
   /** Dev (gtw-simcap): the square radius round the player that devSimLeakCheck snapshots (squares and their lighting). */
   public static final int DEV_SIM_LEAK_RADIUS = Math.max(0, integer("devSimLeakRadius", 15));
   /** Variable refresh (pzopt.Pacing, Display): per-frame step / swap timestamps to Zomboid/pzopt-pacing.out (harness/pacing.py). */
   public static final boolean PACING_LOG = bool("pacingLog", INSTRUMENT);
   /** Variable refresh (pzopt.Vrr): auto = act while the kernel reports VRR on (Linux), on = always, off = never. */
   public static final String VRR = string("vrr", "auto");
   /** While VRR is active, keep the frame cap inside its range (refresh - refresh^2/3600) when the player's cap is higher or uncapped. */
   public static final boolean VRR_CAP = bool("vrrCap", true);
   /** > 0: the VRR cap in fps instead of the formula. */
   public static final int VRR_CAP_FPS = integer("vrrCapFps", 0);
   /** macOS on Apple silicon: present through Metal (pzopt.MacPresent) for ProMotion / Adaptive-Sync timing; on | off (auto = on). */
   public static final String MAC_PRESENT = string("macPresent", "off");
   /** macOS: an OpenGL 4.1 core context instead of Apple's legacy 2.1 one, with the fixed-function shim (pzopt.CoreGl); next launch. */
   public static final boolean MAC_GL_CORE = bool("macGlCore", true);
   /** Rig: macGlCore's alpha test as a uniform-driven discard in every fragment shader (the core profile has no GL_ALPHA_TEST); false = no alpha test at all (wrong picture). */
   public static final boolean CORE_ALPHA_INJECT = bool("devCoreAlphaInject", true);
   /** Rig: macGlCore logs GL errors per frame and every unemulated legacy call (first stack trace each). */
   public static final boolean DEV_CORE_GL_TRACE = bool("devCoreGlTrace", false);
   /**
    * macGlCore: GL timer queries (the overlay's GPU load, present pacing's GPU timestamps). Off by default: on Apple's GL over
    * Metal a query per frame cost a third of the frame rate (spin route 106 -> 68 fps, 2026-10-01); the legacy context has none.
    */
   public static final boolean MAC_GL_TIMER_QUERIES = bool("macGlTimerQueries", false);
   /** macPresent: glFinish instead of glFlush before Metal reads the frame (only if the flush hand-off ever shows torn frames). */
   public static final boolean MAC_PRESENT_FINISH = bool("macPresentFinish", false);
   /** macPresent: CAMetalLayer drawables in flight (2 = one shown + one queued; 3 queues ~3 frames of latency at the panel's rate). */
   public static final int MAC_PRESENT_DRAWABLES = integer("macPresentDrawables", 2);
   /** macPresent: shift the game's frame starts so frames are ready just before their panel slot (latency; pzopt.MacPresent.steer). */
   public static final boolean MAC_PRESENT_PHASE = bool("macPresentPhase", true);
   /** macPresent + the borderless option: a native macOS fullscreen Space instead of a screen-sized borderless window. */
   public static final boolean MAC_NATIVE_FULLSCREEN = bool("macNativeFullscreen", true);
   /** Rig: every 1000th bridged frame (5 times), compare the IOSurface rows with the GL back buffer and log whether the picture reaches Metal upright. */
   public static final boolean DEV_MAC_PRESENT_CHECK = bool("devMacPresentCheck", false);
   /**
    * Hold each swap until step start + a high percentile of the recent step-to-ready times, so present gaps equal game-time
    * steps (capped only). off | cpu | gpu | gpufinish | auto (auto = gpu wherever GL timestamp queries exist, cpu only while VRR is active, off under the macOS Metal bridge); see pzopt.Pacing.
    */
   public static final String PRESENT_PACING = string("presentPacing", "auto");
   /** Unattended built-in benchmark at boot (technique 25): off, all, or scenarios[:passes[:ab]] (pzopt.Benchmark). */
   public static final String BENCHMARK_AUTO = string("benchmarkAuto", "off");
   /** dev: the main menu opens a benchmark screen by itself (panel | history | report:<run>) for the UI checks (harness/benchmark-run.sh). */
   public static final String DEV_BENCHMARK_UI = string("devBenchmarkUi", "");
   /** The benchmark pass's capture collectors (pzopt.BenchCapture); false = a pass without them (its A/B). */
   public static final boolean BENCH_CAPTURE = bool("benchCapture", true);
   /** dev: the pass the report page opens on when none is chosen (the report tour of devBenchmarkUi=report); "" = the first. */
   public static final String DEV_REPORT_PASS = string("devReportPass", "").trim();
   public static final int PRESENT_PACING_PCT = Math.max(50, Math.min(100, integer("presentPacingPct", 90)));
   public static final int PRESENT_PACING_MARGIN_US = Math.max(0, integer("presentPacingMarginUs", 200));
   /**
    * Paced frame queue at a frame cap (f8-pace, 2026-10-13; ON by default since 2026-10-15, maintainer: it adds input latency for
    * an even cadence: +3-7 ms step start -> swap over presentPacing, and frameQueueGpu + the decay another 3-5 ms on the
    * Louisville horde / 5-7 ms on the 120 km/h drive (step start -> screen ~20 / 14-17 ms at the 120 cap); only while
    * a world is played, never uncapped, in menus, with vsync on a fixed refresh, on macOS or with reflexSleep: Pacing.queueAllowed). Every capped
    * step serves one slot of the limiter's grid (start + k / cap); the render thread presents frame k at slot k + D, D a high
    * percentile ({@code frameQueuePct}) of how long frames take from their slot to "ready to swap" without the hold (the
    * game thread's hand-off arrival + the render submit), so a slow game step is absorbed by the slack of the frames around
    * it instead of reaching the screen.
    * Replaces presentPacing at the cap while on (pzopt.Pacing).
    */
   public static final boolean FRAME_QUEUE = bool("frameQueue", true);
   public static final int FRAME_QUEUE_PCT = Math.max(50, Math.min(100, integer("frameQueuePct", 99)));
   public static final int FRAME_QUEUE_MARGIN_US = Math.max(0, integer("frameQueueMarginUs", 300));
   /**
    * frameQueue: the longest slot -> present delay D in percent of the cap interval. The three sprite states hold about two
    * frames: past ~230 % the game thread starts to wait at the hand-off (300 %: 1.3 ms a frame on the Louisville cap, run
    * pace-cap-fqdeep) but the share of frames within 9 ms still rose (p97 / 230 %: 81.7 %, p99 / 300 %: 83.3 %).
    */
   public static final int FRAME_QUEUE_MAX_PCT = Math.max(50, Math.min(400, integer("frameQueueMaxPct", 260))); // 260 by default since 2026-10-15 (f8-pace2: above ~2.5 intervals the game thread waits at the hand-off)
   /** frameQueue: the shortest D in percent of the cap interval, at caps of {@code frameQueueFixedMinFps} fps or more. */
   public static final int FRAME_QUEUE_MIN_PCT = Math.max(0, Math.min(400, integer("frameQueueMinPct", 260))); // 260 by default since 2026-10-15 (maintainer): with frameQueueMaxPct 260 a fixed D of 2.6 cap intervals (21.67 ms at 120 fps), the Louisville lock set; only at caps of frameQueueFixedMinFps or more since 2026-10-15 (round 11)
   /**
    * frameQueue (maintainer 2026-10-15, round 11): frameQueueMinPct (the fixed D) applies at frame caps of this many fps or
    * more; below it D's floor is {@code frameQueueLowCapMinPct}, i.e. the adaptive queue of before (D follows the p99 of slot
    * -> ready between that floor and frameQueueMaxPct). 2.6 intervals are 21.7 ms at 120 fps but 43 ms at 60 and 87 ms at 30.
    * 0 = frameQueueMinPct at every cap.
    */
   public static final int FRAME_QUEUE_FIXED_MIN_FPS = Math.max(0, integer("frameQueueFixedMinFps", 100));
   /** frameQueue: the shortest D in percent of the cap interval at caps below {@code frameQueueFixedMinFps} (the adaptive floor, frameQueueMinPct's default until 2026-10-15). */
   public static final int FRAME_QUEUE_LOW_CAP_MIN_PCT = Math.max(0, Math.min(400, integer("frameQueueLowCapMinPct", 60)));
   /**
    * frameQueue at caps below {@code frameQueueFixedMinFps} (2026-10-15, after round 11): how long the frames must have been
    * ready within one cap interval of their slot before D learns from them, after the queue turned on (a world loaded, a menu
    * or the pause menu closed) or the cap changed. Until then D waits at its floor (frameQueueLowCapMinPct) with an empty
    * window, at most 10 s. Round 11 learned from the world's start bursts (slot -> ready 77-411 ms): D began at the 260 %
    * ceiling, 43 ms at a 60 fps cap and 87 ms at 30, and took 20 s / ~67 s to come down. 0 = learn from the first frame.
    */
   public static final int FRAME_QUEUE_LOW_CAP_CALM_MS = Math.max(0, Math.min(10_000, integer("frameQueueLowCapCalmMs", 1000)));
   /**
    * frameQueue at caps below frameQueueFixedMinFps: how fast D may fall, in percent of the cap interval per second (25: 4.2 ms/s
    * at 60 fps, 8.3 ms/s at 30), instead of frameQueueDecayUsPerS's fixed 1 ms/s (12 % of an interval a second at 120 fps,
    * 3 % at 30). 0 = frameQueueDecayUsPerS.
    */
   public static final int FRAME_QUEUE_LOW_CAP_DECAY_PCT = Math.max(0, Math.min(1000, integer("frameQueueLowCapDecayPct", 25)));
   /**
    * frameQueue at caps below frameQueueFixedMinFps: added to D on top of frameQueueMarginUs, in percent of the cap interval
    * (20: 3.3 ms at 60 fps, 6.7 ms at 30). A D that falls within seconds sits close to the frames' p99 and every rise of the
    * slow frames' time came late; replayed through round 11's logged 60 / 30 fps Louisville lags (route window, on-screen
    * intervals): margin 0 / 10 / 15 / 20 % gave 21-29 / 18 / 16 / 14 intervals more than 0.5 ms long at 60 fps (round 11's
    * slow-falling D: 14, D 23.1 ms on the route) and 4 / 1 / 1 / 0 at 30 (round 11: 0, D 63.6 ms); with 20 % D 23.2 / 26.5 ms.
    * frameQueueSlewUs (500 us a frame) stays the slew at low caps too: a slew in percent of the interval (6-12 %) made each rise
    * a run of 1-2 ms longer frames (60 fps p99 17.31 -> 17.78 ms on the Louisville route, run i11f-p60).
    */
   public static final int FRAME_QUEUE_LOW_CAP_MARGIN_PCT = Math.max(0, Math.min(100, integer("frameQueueLowCapMarginPct", 20)));
   /**
    * frameQueue (f8-pace2, 2026-10-15; on by default with the queue since 2026-10-15, maintainer): D's samples include the frame's GPU completion. The swap of an on-time
    * frame goes at its slot + D, but the flip waits for the GPU: on the Louisville cap with the zombie LOD 8 % of the frames were
    * still drawing at their swap call (GPU done 0.7-10 ms after it), so 111 of the 168 on-screen intervals over 9 ms had their
    * swap call on the cadence (run integ6-lod2, present.txt), and the overlay / MangoHud frame time (swap return) blocked with
    * them. A sample is then the frame's slot -> ready time plus how long the GPU took past the end of the render submit (GL
    * timestamp, read a few frames later); without GL timestamps the CPU sample stays.
    */
   public static final boolean FRAME_QUEUE_GPU = bool("frameQueueGpu", true);
   /**
    * frameQueue: the most D may change from one frame to the next, in us (0 = D jumps to each new percentile). A jump of D
    * makes one present interval longer by the jump: 22 of the 63 swap-call intervals over 9 ms of run integ6-lod2 were D rising
    * 1-4 ms at a 15-frame recomputation. 500 keeps every interval within 8.33 +- 0.5 ms while D moves. With a slew the
    * percentile is also recomputed every frame (else every 15), so D starts rising the frame a burst's first samples arrive.
    */
   public static final int FRAME_QUEUE_SLEW_US = Math.max(0, integer("frameQueueSlewUs", 500)); // 500 by default since 2026-10-15 (maintainer)
   /**
    * frameQueue: how fast D may fall, in us per second (0 = D follows the 240-frame percentile down at once). The percentile
    * window forgets a burst in 2 s, so D fell to 7-10 ms in calm stretches and the next slow step was late (27 of the 63
    * late swap calls of integ6-lod2 were game steps past a low D).
    */
   public static final int FRAME_QUEUE_DECAY_US_PER_S = Math.max(0, integer("frameQueueDecayUsPerS", 1000)); // 1000 by default since 2026-10-15 (maintainer)
   /**
    * frameQueue: how long before its swap target the holding render thread stops parking and spins (us; 1000 = the old hold,
    * Pacing.waitUntil). Any other value also sets the render thread's timer slack to 1 ns, so a short spin still wakes on time.
    */
   public static final int FRAME_QUEUE_SPIN_US = Math.max(0, Math.min(5000, integer("frameQueueSpinUs", 1000)));
   public static final int FRAME_QUEUE_RT_HOLD = Math.max(0, Math.min(2, integer("frameQueueRtHold", 0))); // f9-present (timing only): the render thread runs SCHED_FIFO (frameQueueRtPrio) while it holds a frame for its present slot (1; only with frameQueueSpinUs != 1000, i.e. a short spin), or from the hold to the swap's return (2), so a CFS thread on its core cannot make the hold end late (Louisville lock runs: 8-16 holds a run ended 0.2-4.5 ms late); needs RLIMIT_RTPRIO > 0, else it logs once and stays off. In-run A/B: devGtAlternateKeys=frameQueueRtHold
   public static final int FRAME_QUEUE_RT_PRIO = Math.max(1, Math.min(98, integer("frameQueueRtPrio", 1))); // frameQueueRtHold: the SCHED_FIFO priority (any RT priority preempts CFS threads; 1 stays below audio servers' RT threads)
   /**
    * Frame limiter: how many missed slots of the cap grid the next steps make up (they start back to back until the grid is
    * reached again). 0 = stock (`accumulator %= interval`: a step longer than two intervals drops the whole intervals it
    * overran). Raises the mean after a burst by running the next steps back to back, but those catch-up frames arrive late
    * for their slots, so with frameQueue they go out at once instead of on the cadence (trace model on run pace-cap-fq1:
    * catch-up 3 with the queue 79.7 % of frames within 9 ms, the stock limiter 83.8 %).
    */
   public static final int LIMITER_CATCH_UP = Math.max(0, Math.min(240, integer("limiterCatchUp", 0)));
   /**
    * A borderless window covering the monitor is created as a GLFW monitor window at the desktop's own mode (no mode switch,
    * no auto-iconify), so the compositor sees a fullscreen window: KWin / Mutter / gamescope only switch variable refresh on
    * for fullscreen windows. auto = Linux (X11 / XWayland / Wayland), true = every platform, false = stock window.
    */
   public static final String BORDERLESS_FULLSCREEN = string("borderlessFullscreen", "auto");
   /**
    * The frame limiter parks the game thread until limiterSpinUs before the next step instead of spinning it through the
    * whole wait (a core at full clock for nothing: at a 120 fps cap half of the game thread's time on the flip). Default on
    * except on Windows, where a park wakes on the 1 ms timer tick.
    */
   public static final String TEX_COMPRESS = string("texCompress", "auto"); // textureCompression without the driver's CPU compressor (Mesa: the menu at 15-30 fps for up to 30 s after boot): auto = gpu where GL 4.3 compute runs, else worker; worker = file-pool workers encode BC3 (pzopt.TexCompress); gpu = workers build the levels, a compute shader encodes; driver = stock GL_COMPRESSED_RGBA
   public static final boolean TEX_COMPRESS_GPU = bool("texCompressGpu", true); // worker mode: textures made outside the asset pipeline encoded by the GPU (GL 4.3) instead of the driver
   public static final boolean TEX_COMPRESS_CACHE = bool("texCompressCache", false); // BC3 of every compressed pack page kept in ~/Zomboid/pzopt/texcache (deflated, ~330 MB): later boots skip PNG decode, mips and encode (pzopt.TexCache); the first boot encodes on the CPU to fill it
   public static final boolean TEX_COMPRESS_MEASURE_DECODER = bool("texCompressMeasureDecoder", true); // the BC3 encoders fit against this GPU's own decode palette, measured once at the first compressed texture (pzopt.TexBcPalette; GPUs round the interpolated entries their own way)
   public static final boolean TEX_COMPRESS_EARLY_FREE = bool("texCompressEarlyFree", true); // texCompress gpu: a raw-staged image's pixels freed on the worker right after the copy (the decoded-bytes budget the decoders wait on drops at once)
   public static final boolean TEX_COMPRESS_GPU_MIPS = bool("texCompressGpuMips", true); // texCompress gpu: workers stage only the raw level 0, the GPU builds ImageData's mip chain (bit-exact) and premultiplies; a pack page skips its stock initMipMaps
   public static final int TEX_COMPRESS_STAGING_MB = integer("texCompressStagingMb", 128); // texCompress gpu: persistently mapped buffer the workers write the levels into (0 = the render thread copies them); 64 left a tenth of a boot's textures waiting for room on the flip, 128 almost none
   public static final int TEX_COMPRESS_STAGING_WAIT_MS = integer("texCompressStagingWaitMs", 50); // a worker waits this long for staging room before it builds the levels on the CPU
   public static final int TEX_COMPRESS_HQ_THRESHOLD = integer("texCompressHqThreshold", 16); // CPU encoder: squared RGB error a pixel above which a block gets the HQ fit (0 = every block)
   public static final boolean TEX_COMPRESS_HQ = bool("texCompressHq", true); // BC3 fit: principal axis + least squares (true) or the inset bounding box (false, ~5x cheaper, ~2 dB worse)
   public static final boolean DEV_TEX_COMP_TIMING = bool("devTexCompTiming", false); // console line every 2 s while textures load: worker / render-thread / driver counts and times
   public static final boolean LIMITER_SLEEP = bool("limiterSleep", !System.getProperty("os.name", "").startsWith("Win"));
   /** limiterSleep: how long before the step the park ends; the stock loop spins the rest (the game thread's timer slack is 1 ns on Linux). */
   public static final int LIMITER_SPIN_US = Math.max(0, integer("limiterSpinUs", System.getProperty("os.name", "").startsWith("Win") ? 1500 : 200));
   /**
    * Hybrid CPUs (Zen 5 + Zen 5c, Intel P + E, Apple P + E): which cores the game's threads run on (pzopt.CorePlacement).
    * off (stock: the OS decides) | auto (background threads on the efficient cores; the game and render threads there too
    * while they keep the frame cap, moved to the fast cores when they fall short) | efficient (everything on the efficient
    * cores) | performance (game and render threads on the fast cores, everything else on the efficient ones).
    */
   public static final String CORE_PLACEMENT = string("corePlacement", "auto");
   /**
    * macOS: the QoS class of the frame-critical pools whose batches the game thread joins every frame (frame workers, CharDraw,
    * VisPolyAsync; pzopt.CorePlacement.frameCritical): user-initiated | utility (the old class, E cores first; loses its
    * cores to outside load) | user-interactive | default. f11-mac, 2026-10-16, MacBook Pro M1 Pro, Louisville horde
    * uncapped: with 4 busy cores beside the game utility 35 fps, user-initiated 55; quiet 55.5 -> 59.5.
    */
   public static final String WORKER_QOS_MAC = string("workerQosMac", "user-initiated");
   /**
    * The game thread's wait for a player-sight chunk a frame worker claimed (pzopt.PlayerLosBatch.await) spins briefly and then
    * parks in short slices instead of spinning until the worker is done (f11-mac: a worker preempted by outside load kept the
    * game thread spinning on a core the other workers needed). Measured off: in-run A/B under load +2.3 +- 4.1 ms a frame.
    */
   public static final boolean JOIN_SPIN_PARK = bool("joinSpinPark", false);
   /**
    * The machine's logical CPUs, read when Config loads (boot, before corePlacement narrows any thread's affinity: Java's
    * availableProcessors() follows the calling thread's mask, so a pool sized later from the game thread got 8 of 24).
    */
   public static final int CPUS = Runtime.getRuntime().availableProcessors();
   /** NVIDIA: textures and depth buffers are read now and then, so that the driver does not move the unused ones out of graphics memory in one long frame, 10 and 15 minutes after the start (pzopt.TextureKeepAlive). */
   public static final boolean TEXTURE_KEEP_ALIVE = bool("textureKeepAlive", true);
   public static final int TEXTURE_KEEP_ALIVE_SEC = Math.max(10, Math.min(600, integer("textureKeepAliveSec", 120))); // textureKeepAlive: each of them once in this many seconds
   public static final int DEV_GPU_CENSUS_SEC = integer("devGpuCensusSec", 0); // dev: what lies in graphics memory that long after the start
   /**
    * AMD GPUs on Linux: the GPU clock level while a world is on screen (pzopt.GpuPstate): off | auto (the lowest fixed
    * level whose GPU time per frame fits the frame cap, automatic clocks otherwise) | standard | min_sclk | min_mclk | peak.
    */
   public static final String GPU_PSTATE = string("gpuPstate", "auto");
   /** gpuPstate=auto: a level holds while the frame's GPU time p90 stays under this share of the frame interval. */
   public static final int GPU_PSTATE_FIT_PCT = Math.max(30, Math.min(100, integer("gpuPstateFitPct", 95)));
   /** The vision cone's edge blur sums its 25 taps once per vision texel instead of once per world pixel (pzopt.VisBlur; same result). */
   public static final boolean VIS_BLUR_REDUCE = bool("visBlurReduce", true);
   /**
    * The vision cone's shadows drawn at one depth (the early depth test drops every overlapping layer) and its screen pass
    * computing the vision depth plane itself, with a conservative depth bound (pzopt.VisCone; the same picture).
    */
   public static final boolean VIS_CONE_FAST = bool("visConeFast", true);
   /** With visConeFast: the vision cone's wall shadows wholly behind nearer ones are not drawn (pzopt.VisCone.cull; the same coverage). */
   public static final boolean VIS_CONE_CULL = bool("visConeCull", true);
   /** With visConeFast: the blur sums in one compute pass that also lists the screen tiles a shadow covers; the screen pass draws only those (pzopt.VisCone). */
   public static final boolean VIS_CONE_TILES = bool("visConeTiles", true);
   /** With visConeFast and visConeTiles: the remembered places (memoryTint) are drawn from the same tiles; without it they take the stock vision pass (pzopt.VisCone, pzopt.Darkness). */
   public static final boolean VIS_CONE_MEMORY = bool("visConeMemory", false);
   /** The game's 16 cloud pictures blended once into a small tile and laid over the world in one layer (pzopt.CloudLayer; the same picture within a rounding step). */
   public static final boolean CLOUD_FLATTEN = bool("cloudFlatten", true);
   /** The plain screen pass without screen.frag's 3D noise; grain of the same strength from a hash; with HDR output on Linux a program of its own with the expansion behind it, on macOS this one (the gain follows in the alpha) (pzopt.FinishPass). */
   public static final boolean SCREEN_LEAN = bool("screenLean", true);
   /** With screenLean and cloudFlatten: the graded screen pass (colorGrading, with the god rays and brightHue) reads the world once and takes the clouds as well (pzopt.FinishPass). */
   public static final boolean SCREEN_LEAN_GRADED = bool("screenLeanGraded", false);
   /** The ground and buildings kept as a finished picture from frame to frame: the camera's step scrolls it, only the new strip and the chunk textures that changed are drawn again (pzopt.KeepPicture; the camera then moves as with cameraWholePixels). Also under HDR output on Linux and macOS (a Windows test run with HDR asked for draws every frame in full). */
   public static final boolean KEEP_PICTURE = bool("keepPicture", false);
   /** keepPicture with the visual enhancements on: their light and shadows stay in the kept picture, what moves (cloud shadows, haze, sway) is laid over it once a pixel (pzopt.KeepFx). */
   public static final boolean KEEP_EFFECTS = bool("keepEffects", false);
   public static final int DEV_KEEP_WITHOUT = integer("devKeepWithout", 0); // dev, keepEffects: what makes it fall back as it did at first (1 rendered grass, 4 lodImpostors)
   /** a chunk texture whose re-bake (asked for by light, trees or cutaways) would issue the draws it already holds keeps its picture (pzopt.BakeSame) */
   public static final boolean BAKE_SKIP_SAME = bool("bakeSkipSame", false);
   public static final int DEV_BAKE_SAME_CHECK = Math.max(0, integer("devBakeSameCheck", 0)); // dev, with bakeSkipSame: every Nth such bake runs after all and the texture is compared before and after
   /** realTrees and the other plants drawn as models: they are gone through 60 times a second, the frames in between draw the last list again from where the camera is (pzopt.RealTrees.holds). */
   public static final boolean SWAY_ONE_TARGET = bool("swayOneTarget", false); // a drawer of ours inside a bake that draws nothing, or into the first draw buffer alone, leaves the draw buffers as they are (a bush's reset, blood spots, leaves on the ground); false = switched round each of them
   public static final int DEV_SWAY_TARGETS_MS = integer("devSwayTargetsMs", 0); // dev: phases of N ms with and without swayOneTarget, by System.nanoTime (the clock of pzopt-gpusections.out)
   public static final boolean PLANT_HOLD = bool("plantHold", false);
   /** With plantHold: the solid plants of a walk are drawn once into a picture a little larger than the screen, the frames between two walks show that, moved with the camera (pzopt.PlantLayer). */
   public static final boolean PLANT_LAYER = bool("plantLayer", false);
   /** With keepEffects: the pass that moves plants, clouds and haze over the kept picture runs 120 times a second, the frames between show its last picture moved with the camera (pzopt.KeepHold). */
   public static final boolean KEEP_HOLD = bool("keepHold", false);
   public static final int DEV_KEEP_HOLD_HZ = Math.max(1, integer("devKeepHoldHz", 120)); // dev: fewer, so that it is in use at a check's low frame rate
   public static final int DEV_PLANT_LAYER_CHECK = integer("devPlantLayerCheck", 0); // dev: every N frames plantLayer's moved picture is compared with the plants drawn from the camera's place (console)
   /** The camera on whole screen pixels at every zoom, models included (pzopt.DriveCamera). */
   public static final boolean CAMERA_WHOLE_PIXELS = bool("cameraWholePixels", false);
   static final int SCREEN_FRAG_HASH = -526460971; // media/shaders/screen.frag of Build 42.23
   /** The lighting thread parks to its next update instead of LWJGL's sleep + yield-spin (pzopt.LightingSync). */
   public static final boolean LIGHTING_SYNC_PARK = bool("lightingSyncPark", true);
   /**
    * corePlacement: the CPUs background threads may use instead of every efficient core (a list like "4-7,16-19"; empty =
    * the efficient class). Packing them onto fewer cores lets the others reach their deepest idle state.
    */
   public static final int CORE_ISOLATE = Math.max(0, integer("coreIsolate", 0)); // corePlacement on a CPU whose cores are alike: reserve this many physical cores (best boost rank first) for the game and render threads, their SMT siblings idle, every other thread on the rest (0 = off)
   public static final String CORE_BACKGROUND_CPUS = string("coreBackgroundCpus", "");
   /** corePlacement: the CPUs the game / render / GL threads use when they are on the fast class (a list; empty = the fast class). */
   public static final String CORE_CRITICAL_CPUS = string("coreCriticalCpus", "");
   /**
    * corePlacement (f8-flip, 2026-10-15): the CPUs of the frame workers ({@code pzopt-frame-N}, the zombie batches) in a world, a
    * list like "1-3,13-15"; empty = the background class (the efficient cores, every core while frames miss the cap). On the
    * flip the workers otherwise land on the Zen 5c cluster (2.8 GHz, the other L3) while the game thread that waits for them
    * runs on Zen 5. Only where threads run: no result changes.
    */
   public static final String CORE_FRAME_CPUS = string("coreFrameCpus", "");
   /** corePlacement (f8-flip): the CPUs of the game thread alone while the critical class is on the fast cores (empty = the critical class's). */
   public static final String CORE_GAME_CPUS = string("coreGameCpus", "");
   /** corePlacement (f8-flip): with coreGameCpus, no other thread (the GC pause class excepted) runs on the game thread's CPUs or their SMT siblings. */
   public static final boolean CORE_GAME_EXCLUSIVE = bool("coreGameExclusive", false);
   /** corePlacement=auto: the game step's p90 (share of the frame interval) above which the game and render threads move to the fast cores. */
   public static final int CORE_PROMOTE_PCT = Math.max(30, Math.min(100, integer("corePromotePct", 85)));
   /** corePlacement=auto: back to the efficient cores when the work, scaled by the measured fast/slow speed ratio, fits this share of the interval. */
   public static final int CORE_DEMOTE_PCT = Math.max(20, Math.min(95, integer("coreDemotePct", 70)));
   /** corePlacement=auto: the least time (ms) the game and render threads stay on the fast cores before the governor may move them back. */
   public static final int CORE_HOLD_MS = Math.max(250, integer("coreHoldMs", 3000));
   public static final boolean PACK_INDEX = bool("packIndex", true);
   public static final boolean ITEM_PARAM_SWITCH = bool("itemParamSwitch", true);
   // the Minecraft-mods video pass, package gpu (2026-12-11): memory the frame holds for nothing
   public static final boolean EXACT_FRAMEBUFFERS = bool("exactFramebuffers", false); // pzopt.ExactFbo: full-screen framebuffers at the screen's size instead of the next power of two (5120x2160 was 8192x4096)
   public static final boolean EMPTY_LEVEL_SKIP = bool("emptyLevelSkip", false); // pzopt.EmptyLevels: a chunk level pair without a single object gets no chunk texture
   public static final boolean DEV_EMPTY_LEVEL_CHECK = bool("devEmptyLevelCheck", false); // emptyLevelSkip rig: bake them all the same and count what they drew (must be nothing)
   public static final boolean DUMP_ITEMS = bool("dumpItems", false);
   public static final int BOOT_FILE_THREADS = Math.max(1, integer("bootFileThreads", Math.max(4, Runtime.getRuntime().availableProcessors() - 6)));
   public static final int LOAD_WORKERS = clampWorkers(integer("loadWorkers", Math.max(WORKERS, Runtime.getRuntime().availableProcessors() / 2)));
   public static final boolean SHADER_CACHE = bool("shaderCache", true);
   public static final boolean SHADER_WARMUP = bool("shaderWarmup", true); // programs that were built on their first draw, mid-play, built ahead: every model shader the scripts name during the world load (pzopt.ModelShaders.warmup: the first car linked the patched vehicle program, 428 ms), foliage sway's twins with pixelLight's variants (144 ms), god rays' direct volume and wet blood's programs at world entry (40-60 ms); 2026-10-09
   public static final boolean TILE_VERTEX_DEPTH = bool("tileVertexDepth", true); // the tile-depth programs take a tile's depth pair from its vertices: one start for consecutive tiles, tiles on the same texture pages in one draw (pzopt.TileBatch, 2026-10-09)
   public static final boolean TILE_STATE_FOLD = bool("tileStateFold", true); // with tileVertexDepth: shader ends and self-cancelling depth mask / function entries between two merged tiles are dropped, so their quads share a draw (pzopt.TileBatch.fold)
   public static final boolean TEX_PARAM_CACHE = bool("texParamCache", true); // a texture bind sends its min / mag filters only when they differ from the ones last sent to that GL name (TextureID.assignFilteringFlags sent both on every bind)
   public static final boolean PPL_REMAP = bool("pplRemap", true); // pixelLight: the chunk composite's variant / sway twin chosen before the program is bound (one glUseProgram a chunk draw instead of two)
   public static final boolean PPL_VIS_REBAKE_FILTER = bool("pplVisRebakeFilter", false); // pixelLight: a visibility-bit change re-bakes only a square whose bake reads the bits (seen changes, cut walls and the squares south / east of them). WRONG, keep off: the bake also takes each square's fog-of-war fade (darkMulti), which follows the bits: a skipped re-bake left a whole chunk at its old brightness (picture pair dayV6, 2026-10-09)
   public static final int PPL_VIS_REBAKE_SKIP_BITS = integer("pplVisRebakeSkipBits", 6); // pplVisRebakeFilter: the visibility bits whose flips may skip the re-bake of a square without cut walls (2 canSee, 4 couldSee; seen always re-bakes)
   public static final boolean SUN_SHADOW_STATIC_VEHICLES = bool("sunShadowStaticVehicles", true); // sunShadowMeshes: a vehicle that has not moved since its atlas tile was drawn (same sun step) keeps the tile instead of being drawn from the sun again
   public static final boolean TILE_RECORD_MIRRORS = bool("tileRecordMirrors", false); // tileRecordVisuals (x3d-draw, 2026-12-26): a recording thread draws the windows / mirrors / reflective props too; the mirrors take the quads at the splice, in stock order, instead of the game thread drawing the object
   public static final boolean TILE_RECORD_DECALS = bool("tileRecordDecals", false); // tileRecordParallel (x3d-draw, 2026-12-26): a floor decal on a square whose light was not read in this pass is recorded with a copy of that light; the splice compares it with the square's light and draws the decal the stock way when it changed
   public static final boolean TILE_RECORD_VISUALS = bool("tileRecordVisuals", true); // tileRecordParallel also with mirrors / pixelLight / foliage sway on (capturable objects drawn by the game thread, sway's per-frame start thread-safe)
   public static final int DEV_COMPOSITE_EMPTY_SKIP = integer("devCompositeEmptySkip", 0); // dev: pixelLight's composite discards a pixel whose chunk texel block (this mip level) is fully transparent before any other work (measures what empty texels cost)
   public static final boolean CAR_GLASS_NO_GET = bool("carGlassNoGet", true); // car glass: the world framebuffer and viewport from the game's tracked state instead of a glGet a frame (no render scale; NVIDIA's threaded driver drained its queue for it)
   public static final int DEV_CAR_GLASS_GET_CHECK = integer("devCarGlassGetCheck", 0); // dev: every Nth frame the tracked framebuffer / viewport against a real glGet (console mismatches)
   public static final boolean DEV_COMPOSITE_TIMING = bool("devCompositeTiming", false); // dev: render-thread time of each step of a chunk composite draw's start, logged every 10 s (pzopt.CompositeTiming)
   public static final boolean MIPMAP_ARRAYS = bool("mipmapArrays", true);
   public static final boolean PUDDLE_CACHE = bool("puddleCache", true); // FBORenderCell.renderPuddles reuses packed puddle vertices per chunk level (pzopt.PuddleCache)
   public static final int PUDDLE_CACHE_FRAMES = integer("puddleCacheFrames", 60); // backstop rebuild interval of a cached puddle batch, staggered per chunk
   public static final boolean PUDDLE_JIGGLE_DEPTH = bool("puddleJiggleDepth", true); // a cached puddle batch's depth follows the camera jiggle as stock's packing does (it kept its build frame's: up to 1.7e-4 off against the puddle's 1e-4 lift, puddles flickered through flat roofs, 2026-10-05)
   public static final boolean PUDDLE_EARLY_Z = bool("puddleEarlyZ", true); // puddle shaders take their depth from the vertex, no gl_FragDepth write: early depth test rejects occluded wet ground (media/shaders/pzopt_puddles_*)
   public static final boolean RAIN_SPLASHES_FAST = bool("rainSplashesFast", true); // splash starts by geometric skipping with a local generator instead of Rand.NextBool per idle square per frame (pzopt.RainSplashes)
   // --- render-resolution upscaling (docs/plan-upscalers.md, pzopt.RenderScale / pzopt.Upscaler) ---
   public static volatile String UPSCALER; // off | bicubic | fsr1 | dlss | xess: the world pass renders at upscalerQuality's fraction of the screen and is resolved to the screen by this upscaler; the UI, text and the stock screen shader stay native
   public static volatile String UPSCALER_QUALITY; // quality 67 % | balanced 59 % | performance 50 % | ultra 33 % | native 100 % (dlss: DLAA) of the screen size per axis
   public static volatile int UPSCALER_SCALE_PCT; // explicit render scale in percent (10..100) instead of upscalerQuality's preset; 0 = use the preset
   public static volatile int FSR_SHARPNESS_PCT; // RCAS sharpening after EASU as a percentage: 100 = the sharpest (0 stops of attenuation), 0 = 2 stops (the mildest); AMD ships 80-100 in its sample
   public static volatile boolean DLSS_SHARPEN; // dlss: the NGX sharpening flag (a mild extra sharpen; off = plain super resolution)
   public static volatile boolean UPSCALER_OBJECT_MV; // dlss / xess: characters and vehicles write their own motion vectors (a rect masked by the depth band) on top of the camera motion; false = camera motion only
   // --- dynamic resolution (docs/findings-dynamic-resolution-2026-10-03.md, pzopt.DynRes) ---
   public static volatile boolean DYN_RES; // the world's render scale follows the GPU time per frame so it fits the frame cap's interval; between dynResMinPct and dynResMaxPct, resolved by upscaler (dynResUpscaler when upscaler=off)
   public static volatile int DYN_RES_TARGET_PCT; // the share of the frame interval the GPU may fill (the controller's target; the rest is headroom for noise)
   public static volatile int DYN_RES_MIN_PCT; // the lowest render scale per axis
   public static volatile int DYN_RES_MAX_PCT; // the highest render scale per axis (100 = native; above: supersampling with fsr1 / bicubic when the GPU has room at the cap, up to what the offscreen texture holds)
   public static volatile int DYN_RES_FPS; // the frame rate the GPU time is held to; 0 = the frame cap in force (uncapped: the scale stays at dynResMaxPct)
   public static volatile String DYN_RES_CONTROLLER; // model (a filtered cost model: GPU ms = fixed + per-pixel x pixels, the scale solved from it) | pi (integral control on log GPU time) | step (stock-engine style: drop at once when over, creep up when under)
   public static volatile String DYN_RES_UPSCALER; // the resolve dynamic resolution uses when upscaler=off: taau (temporal, the steadiest picture while the size changes: 2026-10-03 seamlessness runs) | fsr1 | bicubic
   public static volatile int DYN_RES_STEP_PX; // render widths are multiples of this many pixels (fewer distinct sizes, steadier image); 1 = any width
   public static volatile int DYN_RES_UP_PER_MILLE; // the most the scale rises per frame, in thousandths
   public static volatile int DYN_RES_DOWN_PER_MILLE; // the most the scale falls per frame, in thousandths
   public static volatile int DYN_RES_DEADBAND_PCT; // a new target closer than this to the scale in use (and not over budget) is ignored
   public static volatile boolean DYN_RES_NATIVE_BYPASS; // at a frame scale of 100 % fsr1 / bicubic skip the resolve (the stock composite, no RCAS)
   public static volatile boolean DYN_RES_SHARPEN_RAMP; // fsr1 under dynRes: RCAS fades out towards native size (none at 100 %, the configured strength from 85 % down), so crossing the native bypass shows no jump in sharpness
   public static volatile boolean DYN_RES_BAKE_FEEDFORWARD; // model controller: the GPU cost of chunk bakes is a term of the model, and a frame that will bake the levels left waiting renders smaller for that frame only
   public static volatile boolean DYN_RES_STARVE_GATE;
   public static volatile boolean DYN_RES_BAKE_TERM; // model controller: each frame's chunk-bake count is a term of the cost model (a bake burst is explained, not taken for a heavier scene); the scale itself is solved for a frame without bakes
   public static volatile boolean DYN_RES_PROBE; // a second pinned at the lowest scale renders 8 frames 30 % larger, so the model can tell whether the pixels are what costs the time (persistent excitation)
   public static volatile boolean DYN_RES_CPU_AWARE;
   public static volatile int DYN_RES_CPU_TARGET_PCT; // when the game thread sets the pace: the share of its interval the GPU may fill (no noise headroom on top) // the GPU's budget is the longer of the cap's interval and the game thread's own time per frame (median of 16): a CPU-bound scene keeps its resolution
   public static volatile boolean DYN_RES_AXES_X; // dynResAxes=x: only the width changes (the frame's pixel fraction spent on the width, the height stays native; not with DLSS)
   public static volatile int DYN_RES_UP_DELAY_FRAMES; // a higher wish must hold this many frames before the scale rises (time hysteresis)
   public static volatile int DYN_RES_SIGMA_PCT; // model controller: the headroom kept under the interval, in hundredths of the robust spread of the GPU time
   public static volatile int DYN_RES_DRIFT_PER_MILLE; // model controller: how fast the cost terms may drift, in thousandths of the frame per sample
   // --- taau: the GLSL temporal upscaler (pzopt.Taau), upscaler=taau or dynResUpscaler=taau ---
   public static volatile int TAAU_MAX_FRAMES; // the most frames of history an output pixel accumulates (1 / the least weight of a new sample)
   public static volatile int TAAU_CLIP_PCT; // history clipped to the 3x3 input neighbourhood's mean +- this many hundredths of a standard deviation (YCoCg)
   public static volatile int TAAU_SAMPLE_SIGMA_PCT; // a new sample's weight falls off with its distance to the output pixel's centre with this sigma, in hundredths of an output pixel (smaller = sharper, slower to converge)
   public static volatile boolean TAAU_JITTER; // the sub-pixel jitter of the world pass (off: no new detail is gathered, A/B only)
   public static volatile boolean TAAU_JITTER_ADAPTIVE;
   public static volatile boolean TAAU_WARM_BYPASS;
   public static volatile int TAAU_WARM_EVERY; // the warm copy runs on every n-th native frame (it cost 0.24-0.36 ms a frame on the flip's 890M at 1080p every frame) // dynRes + taau at the native size (the bypass skips the resolve): the frame is copied into the history (one cheap pass) so a drop below 100 % starts from it instead of a fresh history // the jitter grows as the render scale falls: none at the screen size (crisp pixel art), full from 75 % down
   public static final int DEV_TAAU_VIEW = integer("devTaauView", 0); // dev: 1 the history weight, 2 the new sample's weight, 3 the clip distance // frames where the GPU kept up with the render thread (its time is the CPU's, not pixels) do not lower the scale
   public static final boolean DYN_RES_LOG = bool("dynResLog", INSTRUMENT); // one row per frame to Zomboid/pzopt-dynres.out (harness/dynres.py)
   public static final String DEV_DYN_RES_FORCE = string("devDynResForce", ""); // dev rig: the scale follows "lowPct,highPct,periodSec[,square|sine|ramp]" open-loop (no controller, no rate limit), so how visible a scale change is can be measured on a still scene
   public static final String DEV_DYN_RES_LOAD = string("devDynResLoad", ""); // dev rig: extra per-pixel GPU work in the world pass, "lowIters,highIters,periodSec[,square|sine|ramp]", so the controller's step response is measurable
   public static final boolean DEV_DLSS_GAPS = bool("devDlssGaps", false); // dev: GL timestamps at the DLSS hand-over and after the wait, matched with the evaluation's Vulkan start / end (the GL <-> Vulkan switch cost) in the dlss stats line
   public static final boolean DEV_UPSCALER_STOCK_VIS_BLUR = bool("devUpscalerStockVisBlur", false); // dev A/B: the view-cone blur keeps the stock unscaled displaySize under an upscaler (the 2026-09-23 "second view cone" bug)
   public static final boolean DEV_UPSCALER_LOG = bool("devUpscalerLog", false); // dev: log every upscaler state change, the shared-image import and the first evaluations
   public static volatile String DLSS_PRESET; // dlss: the render preset for every quality level: default (the driver's: transformer K / M / L), e or f (the older convolutional models, half the cost), j, k, l, m. e since 2026-09-23: at 5120x2160 K costs 1.5 ms a frame, more than the render scale saves
   public static volatile int DLSS_OUTPUT_PCT; // dlss: DLSS writes this percentage of the screen size (never below the render size; its cost follows the output pixels) and dlssOutputFilter finishes the upscale; 0 = the screen size. 67 since 2026-09-23: the configuration that beats no upscaler (+22 % in a GPU-bound 4K scene) with a sharper image than full-size DLSS K
   public static volatile String DLSS_OUTPUT_FILTER; // dlss with dlssOutputPct: bicubic = the stock screen shader samples the smaller output directly (no extra pass), fsr1 = EASU + RCAS first, rcas = RCAS alone at the DLSS output size, then the bicubic
   public static final boolean DLSS_FLUSH_AFTER_WAIT = bool("dlssFlushAfterWait", false); // dlss A/B: glFlush right after GL's wait on the DLSS-done semaphore (2026-09-23: no effect, the ~0.2 ms after an evaluation is not unflushed GL work)
   public static final boolean DLSS_FLUSH_AFTER_COMPOSITE = bool("dlssFlushAfterComposite", false); // dlss: also glFlush after the composite quad (A/B)
   public static final boolean DLSS_WAIT_OUTPUT_ONLY = bool("dlssWaitOutputOnly", false); // dlss: GL's wait names only the output image (A/B of the layout hand-back)
   public static final boolean DLSS_DIRECT_COLOR = bool("dlssDirectColor", true); // dlss: the world pass draws straight into the DLSS colour image (its colour attachment swapped for the frame) instead of a copy at the resolve (2026-09-23: same image, +3 %)
   public static volatile boolean DLSS_WATER_CURRENT; // dlss: the water pixels of the DLSS output are this frame's colour (the water shader tags them in the stencil; 2026-09-25: DLSS's history blend halved the ripples' motion, they have no motion vectors)
   public static volatile int DLSS_WATER_HISTORY_PCT; // dlssWaterCurrent: the share of the previous frame's water (camera-reprojected, clamped to the current neighbourhood) mixed into the current one, which averages out DLSS's sub-pixel jitter on the ripples; 0 = the current frame alone (2026-09-25, still river: frame-to-frame change 0 -> 0.257, 50 -> 0.197, 60 -> 0.183, 75 -> 0.152-0.168, stock 0.173; change over 1 s 0.649 at 60 like stock's 0.648, 75 reads 0.60-0.65; no smear walking the shore)
   public static final String DEV_DLSS_WATER_FILTER = string("devDlssWaterFilter", "catmull").trim().toLowerCase(java.util.Locale.ROOT); // dev A/B of dlssWaterCurrent: how the jittered frame is read back, catmull (default) / bilinear / raw (the texel under the pixel, no jitter compensation) / mask (the copied region in red) / none (the pass runs, DLSS output only)
   public static final boolean DLSS_PIPELINE = bool("dlssPipeline", false); // dlss: two image sets, the composite shows the previous frame's evaluation so GL never waits for the evaluation it just submitted (+1 frame of world latency)
   public static final boolean DLSS_AUTO_EXPOSURE = bool("dlssAutoExposure", false); // dlss: the NGX AutoExposure flag (a luminance reduction per frame; the input is LDR at exposure 1, so off by default since 2026-09-23)
   public static final boolean DLSS_DEPTH_INVERTED = bool("dlssDepthInverted", false); // dlss: the scene depth's larger values are nearer (the NGX DepthInverted flag)
   public static final boolean DLSS_JITTER = bool("dlssJitter", true); // dlss: draw the world with the Halton sub-pixel jitter DLSS accumulates from (false = no jitter, an A/B)
   public static final float DLSS_JITTER_SIGN = integer("dlssJitterSign", 1) < 0 ? -1.0F : 1.0F; // dlss: the sign the viewport offset is reported to NGX with (1 or -1, an A/B of the convention)
   public static final float DLSS_MV_SIGN = integer("dlssMvSign", 1) < 0 ? -1.0F : 1.0F; // dlss: the sign of the motion vectors (1 = current to previous position, NGX's convention; -1 the other way)
   public static final boolean STENCIL_MASK_PROGRAM = bool("stencilMaskProgram", true); // the game's default program bound right before IsoCell.drawStencilMask (pzopt.DefaultProgram): a raw-GL pass before it lost the tree cutaway mask (tree flicker 2026-10-25); A/B key
   public static final boolean DEV_STENCIL_PROBE = bool("devStencilProbe", false); // dev: the stencil at the cutaway centre at named points of the frame, logged every 2 s (pzopt.StencilProbe; stalls)
   public static final boolean DEV_REACH_CHECK = bool("devReachCheck", false); // dev: stock tree cutaway, plus occlusion queries round the inside passes of every see-through tree treeCutawayReach would keep baked (reachViolations must stay 0)
   public static final boolean EDGE_TEST_FAST = bool("edgeTestFast", true); // IsoMovingObject.separate asks pzopt.EdgeFast instead of 42.21's lambda-based IsoGridSquare.isBlockedTo (same result)
   public static final boolean DEV_EDGE_FAST_CHECK = bool("devEdgeFastCheck", false); // dev: every edgeTestFast call also asks the game's isBlockedTo and counts differences (console every 10 s)
   public static final boolean TREE_CUTAWAY_REACH = bool("treeCutawayReach", true); // a see-through tree whose sprite stays clear of the cutaway's marked ellipse stays in the bake (FBORenderCell, pzopt.CutawayMask)
   public static final int TREE_CUTAWAY_REACH_PX = integer("treeCutawayReachPx", 256); // treeCutawayReach: a tree leaves the bake this many pixels (tileScale 2) before its sprite box reaches the ellipse
   public static final boolean TREE_REBAKE_LAZY = bool("treeRebakeLazy", true); // 42.21 cutaway while driving: re-bake only when a tree leaves / rejoins the bake, rejoining deferred (FBORenderCell.checkTreeTranslucency)
   public static final int TREE_REBAKE_LINGER_MS = integer("treeRebakeLingerMs", 0); // treeRebakeLazy: longest a tree back from the cutaway stays per frame before its level re-bakes (0 = at the next check; a 3 s stay measured slower, per-frame trees cost more than the re-bake)
   public static final boolean TREE_APPEND = bool("treeAppend", true); // a new chunk's trees are drawn into the finished neighbour textures they reach instead of re-baking those textures (tree pass, issue #5)
   // floor blood decals (pzopt.BloodDecals, 2026-09-29, docs/findings-blood-decals-2026-09-29.md)
   public static final String BLOOD_BAKE = string("bloodBake", "gpu").trim().toLowerCase(java.util.Locale.ROOT); // how a chunk bake draws the floor splats: gpu = one instanced draw per chunk level from a cached per-chunk splat list (stock placement, colour, density, light per square); cpu = the same cache as sprites without the per-splat state (the exact stock picture, any GL); off = stock's walk of nine chunks' queues per bake
   public static final boolean BLOOD_APPEND = bool("bloodAppend", true); // a new splat is drawn into the finished chunk textures it lands in (its chunk's and the neighbours' within a tile of the edge, which stock never re-baked) instead of re-baking its chunk level; hidden by the density option: nothing at all
   public static final int BLOOD_SETTLE_SEC = integer("bloodSettleSec", 30); // with bloodAppend: a level that got appended splats re-bakes once, this many seconds after its first append (stock's exact order: blood under flat floor objects); 0 = never
   public static final boolean BLOOD_FADE_FIX = bool("bloodFadeFix", false); // splats pushed out at the 1,000-per-chunk cap are dropped at the next bake (stock keeps drawing them: their fade counter only runs down per bake, so in chunk textures they never fade)
   public static final int BLOOD_APPEND_BIAS_PCT = integer("bloodAppendBiasPct", 2); // bloodAppend: the floor plane is moved this % of one square's depth toward the camera for the depth test (a wall's foot within that of the floor gets the blood over it: 1 % = 1/800 of a level)
   public static final int BLOOD_REBAKE_COALESCE_MS = integer("bloodRebakeCoalesceMs", 250); // bloodAppend: a splat that must re-bake its level (grass, a body or an item under it) waits this long, so the splats a hit throws over the next frames share one re-bake; 0 = at once (stock)
   public static final boolean BLOOD_APPEND_PLANTS = bool("bloodAppendPlants", true); // bloodAppend: where grass, bushes or floor-attached plants (alone on their squares) lie under a new splat, append it and draw those plants into the texture again over it (stock bakes them after the blood), through the bake's own object path with the depth test; off = those floors re-bake
   public static final boolean BLOOD_APPEND_VEGETATION = bool("bloodAppendVegetation", false); // bloodAppend: also append where vegetation, a body or an item lies under the splat (stock bakes those over the blood; appended, the blood covers them); off = those splats re-bake their level as stock
   public static final int DEV_BLOOD_WET_VIEW = integer("devBloodWetView", 0); // dev: the wet blood layer shows 1 its coverage (magenta), 2 the reflection found (orange + the colour), 3 the sun term, 4 the film normal
   public static final boolean DEV_BLOOD_APPEND_TINT = bool("devBloodAppendTint", false); // dev: appended splats draw solid green (where the appends land and what hides them)
   public static final boolean PUDDLE_VBO = bool("puddleVbo", true); // cached puddle batches kept in per-chunk-level GL buffers, jiggle as a matrix translation (pzopt.PuddleVbo)
   public static final boolean RAIN_TILES = bool("rainTiles", true); // weather particles rendered once as a template and drawn once per screen cell (pzopt.RainTiles)
   public static final int VBO_BATCH_KB = integer("vboBatchKb", 1024); // VBORenderer element buffer (4 = stock): rain particles flush every 28 quads at 4 KB
   public static final boolean VBO_FAST_QUADS = bool("vboFastQuads", true); // VBORenderer.addQuad writes the four vertices with one position advance
   public static final boolean FOG_PASS = bool("fogPass", true); // ImprovedFog as one batch into a scaled, depth-copied fog buffer (pzopt.FogPass)
   public static final int FOG_SCALE_PCT = integer("fogScalePct", 25); // fog buffer size per axis, % of the viewport
   public static volatile boolean AO; // ambient occlusion on the static world: floors, walls, furniture (pzopt.AmbientOcclusion)
   public static final String AO_MODE = string("aoMode", "chunk").toLowerCase(java.util.Locale.ROOT); // chunk: baked into the chunk textures (pzopt.ChunkAo, no per-frame cost); screen: a per-frame pass on the scene (pzopt.AmbientOcclusion)
   public static final boolean AO_SKIP_SLOW_FRAMES = bool("aoSkipSlowFrames", true); // chunk AO: under a cap, computes per frame follow the slack the last frame left (after a frame that missed the cap: aoSlowFrameComputes)
   public static final int AO_SLOW_FRAME_COMPUTES = integer("aoSlowFrameComputes", 0); // chunk AO: deferred computes after a frame that missed the cap (0 = one every 8 such frames)
   public static final int AO_BAKE_BUDGET = integer("aoBakeBudget", 4); // chunk AO: textures whose AO is computed inside their bake per frame at most (new ones, changed objects); cheaper than a deferred one
   public static final boolean AO_ARRIVAL_IN_BAKE = bool("aoArrivalInBake", true); // chunk AO: a texture's first AO is computed inside its bake whatever the frame's slack or aoBakeBudget (the bake scheduler bounds those bakes); false = it queues like the rest (driving fast, grass showed its AO shading late)
   public static final int AO_COMPUTE_BUDGET = integer("aoComputeBudget", 4); // chunk AO: deferred computes per frame at most (under a cap: fewer, by the last frame's slack) (over the bake budget, neighbour refreshes); the rest wait
   public static final boolean AO_CHUNK_FLIP = bool("aoChunkFlip", true); // chunk AO: the bake writes texture rows top-down (FlipY); false = bottom-up
   public static final boolean AO_REUSE = bool("aoReuse", true); // the AO buffer is kept while the camera, zoom and chunk textures stay the same (no AO work on such frames)
   public static volatile int AO_SCALE_PCT; // AO buffer size per axis, % of the viewport (25..100)
   public static final boolean AO_EDGE_SHADE = bool("aoEdgeShade", true); // chunk AO: a texel beside a deeper surface (0.05+ squares behind, 2-4 texels out) takes the darker AO of the two (a leaf's soft edge before a shaded wall showed a light outline round every leaf, Discord 2026-10-04)
   public static final boolean AO_EDGE_SHADE_LEAVES = bool("aoEdgeShadeLeaves", true); // chunk AO: aoEdgeShade only where the texel is on no wall / floor / furniture plane (the fridge's rim took the shade of the wall behind it, a window frame a dotted line; the kitchen, 2026-10-31)
   public static final boolean AO_EDGE_AWARE = bool("aoEdgeAware", false); // measured and off (2026-09-29): the AO multiplied in with a depth-aware read of its half-resolution term; no visible change on the canopies (max zoom shows the mips), small elsewhere
   public static volatile int AO_RADIUS_PCT; // how far occluders reach, % of a square
   public static final int AO_STRENGTH_PCT = integer("aoStrengthPct", 100); // the one darkening strength before 2026-09-25; now only the fallback of the three per-surface strengths below while they are unset
   // darkening strength per receiving surface, % (100 = the computed occlusion), picked in the AO kernel from the normal it snaps
   // to the ground or a wall plane: floors (and flat ground), walls, trees (aoStrengthVegetationPct: neither, a tree's card or
   // crown squares, and the shade crowns cast below them) and plants (neither, on a square with a bush, grass or flowers; both
   // chunk mode only), everything else (furniture, fences, stairs, roofs' edges)
   public static volatile int AO_STRENGTH_FLOOR_PCT;
   public static volatile int AO_STRENGTH_WALL_PCT;
   public static volatile int AO_STRENGTH_OBJECT_PCT;
   public static volatile int AO_STRENGTH_VEGETATION_PCT;
   public static volatile int AO_STRENGTH_PLANT_PCT; // bushes, grass, flowers (issue #40, 2026-09-29); unset: the vegetation strength (one key for all plants before)
   public static final boolean AO_PLANT_LEAF_OCCLUSION = bool("aoPlantLeafOcclusion", false); // chunk AO: a plant's leaves shade the leaves around them (every leaf texel's horizon saw its neighbours: dark speckled bushes, issue #40); false = plants take AO from the ground, walls and objects only
   public static final boolean AO_BORDER_REFRESH = bool("aoBorderRefresh", true); // chunk AO: a bake that changes the objects on a chunk's border squares (a double gate opened, a wall built) also recomputes the neighbour whose AO took them as context; before, a neighbour refreshed only when it had been computed without this chunk, so an opened gate's shading stayed on the next chunk until a zoom out and in (Workshop, 2026-10-11). With sun shadows any caster in the chunk counts
   public static final boolean AO_ROOF_SKIP = bool("aoRoofSkip", true); // chunk AO: no ambient occlusion on roof tiles: a roof sprite's depth is a staircase snapped to the floor / wall planes; the horizon kernel shaded every riser and aoEdgeShade spread it onto the row above, dark horizontal bands across a roof (the sun term skips roofs for the same reason; flip house report 2026-10-05)
   public static final boolean DEV_AO_ROOF_VIEW = bool("devAoRoofView", false); // dev (with devAoView=1): the texels aoRoofSkip takes for roof tiles dark
   public static final boolean AO_WIDE_NORMALS = bool("aoWideNormals", true); // chunk AO: where a texel's normal from 2-texel depth differences snaps to no plane (DEPTH16 steps: half the texels of a wall in diagonal stripes), the 4-texel one is tried (2026-10-31, kitchen)
   public static final boolean AO_JOIN_FACES = bool("aoJoinFaces", true); // chunk AO: a face between two squares that both hold furniture (a counter run: each sprite's depth is a box of its square, its art reaches past the neighbour's box) is taken for the run's front (its depth moved onto that plane): off, every tile of a run had its own corner and the valley between two tiles shaded the next one (2026-10-31, kitchen)
   public static final boolean AO_JOIN_DEPTH = bool("aoJoinDepth", true); // chunk AO, with aoJoinFaces: before the kernel, the context depth has every point inside a closed furniture box (a counter, a fridge: the run's slivers, the floor seen between two tiles) lifted onto where the line of sight leaves the run (its front or top), so the floor before a run no longer took its contact shade in puffs, one per tile
   public static final boolean SUN_FURNITURE_LEVEL = bool("sunFurnitureLevel", true); // chunk AO's sun term: a texel just below a level line (a wall cabinet's top 4 cm under the ceiling, the face under its edge) on or in a square whose lower level holds furniture belongs to that level, not to the level above (outdoors over a single-storey room: a sun shadow on the kitchen's upper cabinets, 2026-10-31); needs aoJoinFaces' furniture map
   public static final boolean AO_FALLOFF = bool("aoFalloff", true); // chunk AO: an occluder sinks towards the surface's plane over the outer 60 % of aoRadiusPct: off, the occlusion of a step ended on a hard line at the radius (2026-10-31, kitchen)
   public static final boolean DEV_AO_BLOCK_LOG = bool("devAoBlockLog", false); // dev (with devAoDumpChunk): the objects of those chunks' squares and whether aoJoinFaces counts them as furniture
   public static final boolean AO_FRONT_THIN = bool("aoFrontThin", true); // chunk AO: a sample far nearer the camera than it is beside the texel (a thing standing in front of the surface, not a surface meeting it) counts with a slab thinned to a fifth of aoThicknessPct: off, a bar stool drew its outline on the counter behind it as a dark halo with a light rim (2026-10-31)
   public static final int AO_THICKNESS_PCT = integer("aoThicknessPct", 60); // how deep a surface is assumed to be behind what the depth shows, % of a square
   // soft sun shadows (pzopt.SunShadow), computed by the chunk AO kernel into the same kept term: live keys (Enhancements tab)
   public static volatile boolean SUN_SHADOWS; // walls, trees, fences, furniture cast soft shadows of the sun onto the outdoor world (the time of day moves them)
   public static volatile int SUN_SHADOW_STRENGTH_PCT; // how much of the outdoor daylight a full shadow takes away, % (on a clear day; clouds and rain thin it)
   public static volatile int SUN_SHADOW_SOFTNESS_PCT; // penumbra: the sun's angular radius, % of 3 degrees (the real sun is ~9 %)
   public static volatile boolean SUN_SHADOW_CHARACTERS; // sunShadows: characters outdoors cast the shadow of their body (ten bone capsules) onto the scene, per frame (pzopt.CapsuleShadow)
   public static volatile boolean SUN_SHADOW_VEHICLES; // sunShadows: vehicles outdoors cast a sun shadow (two body capsules and the cabin) onto the scene, per frame
   public static volatile boolean SUN_SHADOW_TORCHES; // sunShadows: characters and vehicles also cast soft shadows from the torches and headlights in reach, at any hour (pzopt.CapsuleShadow)
   public static volatile boolean SUN_SHADOW_STATIC_LIGHTS; // sunShadows: characters, animals and vehicles also cast soft shadows from the static lights that are on (street lamps, lamps, wall lights, fires) in the dark, the two that light each caster most (pzopt.StaticLightShadow)
   public static volatile boolean SUN_SHADOW_ROOM_LIGHTS; // sunShadowStaticLights: rooms lit by their ceiling light too (IsoRoomLight: the switch on and power), a soft area light just under the ceiling, one point a room rectangle (two or three along a hallway); a room's light shades only who stands in that room (pzopt.StaticLightShadow)
   public static final int SUN_SHADOW_TORCH_PCT = integer("sunShadowTorchPct", 85); // how much of a torch's light a character's shadow takes away in the dark, %
   public static final boolean SUN_SHADOW_ATLAS = bool("sunShadowAtlas", true); // sunShadows, characters: zombies drawn as atlas sprites (no model) cast one upright capsule's shadow
   public static final boolean SUN_SHADOW_SILHOUETTE = bool("sunShadowSilhouette", true); // sunShadows, characters / animals / vehicles: the shadow takes the caster's drawn shape (limbs, hair, weapons, bags, an animal's legs, a car's body): after the moving objects are drawn, each caster's sun ray is marched through the scene depth inside its bounding capsule (pzopt.CapsuleShadow); where the penumbra grows wider than a limb the capsule model takes over; off: the capsules alone, drawn before the characters (2026-09-25)
   public static final boolean SUN_SHADOW_PASS_LATE = bool("sunShadowPassLate", true); // sunShadowSilhouette: the caster pass right before the god rays and the fog (its scene depth read beside theirs; translucent objects receive too); off: right after the moving objects
   public static final int SUN_SHADOW_SILHOUETTE_STEPS = integer("sunShadowSilhouetteSteps", 24); // sunShadowSilhouette: depth samples per pixel along the ray's stretch inside the caster's bounding capsule (at most)
   public static volatile boolean SUN_SHARE_WALL_HEIGHT; // sunShadows, characters / animals / vehicles: whether a wall or fence between a caster and the sun shades it (and so takes its sun shadow away, SunShadow's march) goes by the edge's height measured from the sprite (as sunShadowWallCut): the ray passes over a low fence; off: any wall / fence edge it crosses at any height shades the caster (a hoppable fence up to ~5 squares off under an evening sun put the shadow out on part of every lap round a spot) (live)
   public static volatile boolean SUN_SHADOW_WALL_CUT; // sunShadows, characters / animals / vehicles: the shadow ends at the walls and fences standing between the ground behind them and the sun (their own shadow is there already; it went through fences): the opaque wall / fence edges along each caster's shadow (pzopt.CapsuleShadow, cached per square and sun step, height from the sprite), up to 4 a caster, tested per pixel; off: drawn on whatever lies behind (live)
   public static volatile boolean SUN_SHADOW_MESHES; // sunShadows: characters and animals cast the shadow of their own model: right after its draw the model is drawn again from the sun into its tile of a depth atlas (pzopt.ShadowAtlas, 128 x 128 a caster), the shadow pass reads it with a percentage-closer soft shadow (every limb, hair, clothes, bags, weapons, an animal's legs and tail); off: capsules (+ the depth shell of sunShadowSilhouette) (live)
   public static final boolean SUN_SHADOW_MESH_VEHICLES = bool("sunShadowMeshVehicles", true); // sunShadowMeshes: vehicles too (their body, wheels, doors, bars as drawn); off: their three capsules
   public static final int SUN_SHADOW_MESH_BURST = integer("sunShadowMeshBurst", 6); // sunShadowMeshes, sunShadowRate N a second: redraws come in bursts of at least this many (the atlas flush's fixed cost shared), N a second on average
   public static final int SUN_SHADOW_MESH_BUDGET = integer("sunShadowMeshBudget", 12); // sunShadowMeshes, sunShadowRate N a second: at most this many casters drawn again from the sun a frame (new ones always); the rest keep an earlier pose at their position now
   public static final int SUN_SHADOW_MESH_FRAME_BUDGET = integer("sunShadowMeshFrameBudget", 32); // sunShadowMeshes, sunShadowRate=frame: at most this many casters drawn again from the sun a frame (new ones and players always); past it the casters take turns (a drawn one waits casters / budget frames)
   public static final boolean SUN_SHADOW_MESH_SAME_FRAME = bool("sunShadowMeshSameFrame", true); // sunShadowMeshes, sunShadowRate=frame: the atlas drawn right before the caster pass, so the shadow shows the pose the model shows this frame; off: at the screen composite, read by the next frame's pass (one frame behind the model)
   public static final boolean SUN_SHADOW_LAMP_MESHES = bool("sunShadowLampMeshes", true); // sunShadowMeshes + sunShadowTorches: a character's shadow from a torch or a headlight is its own model too, drawn from the lamp (a perspective view into its atlas tile, the two strongest lamps a character); off: capsules
   public static final int SUN_SHADOW_LAMP_MESH_NEAR_PCT = integer("sunShadowLampMeshNearPct", 100); // sunShadowLampMeshes: the lamp view's shadow is used as is within this many hundredths of a square of the caster
   public static final int SUN_SHADOW_LAMP_MESH_FAR_PCT = integer("sunShadowLampMeshFarPct", 300); // sunShadowLampMeshes: and has faded into the capsules' soft shadow by this distance (a low headlight stretched the legs' shadow into thin torn strands, Discord 2026-10-04); 0 = the lamp view everywhere
   public static final int SUN_SHADOW_LAMP_MESH_GRAZE_NEAR_PCT = integer("sunShadowLampMeshGrazeNearPct", 300); // sunShadowLampMeshFarPct: the fade only where the light grazes the receiver: its ground distance from the lamp over the lamp's height above it (cot of the elevation), hundredths; a street lamp's long shadow (3 squares up) faded into a blob 1-3 squares past the feet (2026-10-27)
   public static final int SUN_SHADOW_LAMP_MESH_GRAZE_FAR_PCT = integer("sunShadowLampMeshGrazeFarPct", 600); // sunShadowLampMeshGrazeNearPct: and the full distance fade from this grazing on; 0 = the distance fade alone (the 2026-10-04 behaviour)
   public static final int SUN_SHADOW_LAMP_MESH_STATIC_GRAZE_NEAR_PCT = integer("sunShadowLampMeshStaticGrazeNearPct", 1200); // sunShadowLampMeshGrazeNearPct for the static lights (street lamps, lamps, fires): their long shadows keep the model's shape this far (a parking-lot lamp 3.6 m up drew the capsules' soft "cylinder" from 4 squares past the feet at 300, 2026-12-18)
   public static final int SUN_SHADOW_LAMP_MESH_STATIC_GRAZE_FAR_PCT = integer("sunShadowLampMeshStaticGrazeFarPct", 2400); // sunShadowLampMeshStaticGrazeNearPct: and the full distance fade from this grazing on
   public static final int SUN_SHADOW_LAMP_SPREAD_PCT = integer("sunShadowLampSpreadPct", 100); // sunShadowTorches: a torch / headlight shadow's quad widens with its cone up to this % of the caster's width near it; the rest fades out at the quad's sides (flip, 8 zombies in a torch beam: 100 ~260 us, 200 ~420-700, 400 ~500-830: the quads are long)
   public static final int SUN_SHADOW_LAMP_BUDGET = integer("sunShadowLampBudget", 8); // sunShadowLampMeshes: at most this many lamp views drawn again a frame (new ones and a lamp that moved round its caster first); the rest keep an earlier pose at their position now
   public static final boolean SUN_SHADOW_SHELL_LIMBS = bool("sunShadowShellLimbs", true); // sunShadowSilhouette: a person's limbs and an animal's legs come from the depth shell alone (the capsules keep the torso and head, an animal's trunk): 2 capsule tests a pixel instead of 10; off: all ten capsules as well
   public static volatile String SUN_SHADOW_RATE; // sunShadowMeshes: how often a caster's shadow pose is drawn again: frame = every frame, in the same frame as the model (2026-09-30, recommended: 15 a second read as choppy next to the character; desktop 40 casters +91 us a frame against +27); a number = that many times a second, one frame behind the model (15: the 2026-09-27 behaviour) (live)
   public static volatile int SUN_SHADOW_RATE_HZ; // sunShadowRate as a rate: 0 every frame, else times a second
   public static volatile int SUN_SHADOW_STOCK_FADE_PCT; // sunShadows: how much of the stock blob shadow under a character or vehicle fades where it casts a real sun shadow (x its sun share; overcast, at night and indoors the stock blob stays), % (live)
   public static volatile boolean SUN_SHADOW_ANIMALS; // sunShadows: animals cast sun shadows too (their bounding capsule from every bone of their skeleton; with sunShadowSilhouette their drawn shape) (live)
   public static final boolean SUN_SHADOW_MARCH = bool("sunShadowMarch", false); // sunShadows, characters: per pixel, a receiver the static world hides from the sun takes no second shadow (8 depth taps); off: per caster (its own sun share)
   public static final int SUN_SHADOW_CHARACTER_REACH = integer("sunShadowCharacterReach", 40); // how far a character's or vehicle's shadow may reach along the ground, squares (the last 30 % fades): a low sun's shadow ends at the caster's own top projected (12 before 2026-10-07: at dusk the cars' shadows ended blunt at 8-12 squares)
   public static final int SUN_SHADOW_CHARACTER_LOD_PCT = integer("sunShadowCharacterLodPct", 150); // past this far from a character's feet (% of a square) its shadow is the bounding capsule's alone (the penumbra is wider than a limb there); 10000 = always the ten body capsules
   public static final int SUN_SHADOW_CHARACTER_PCT = integer("sunShadowCharacterPct", 100); // how dark a character's sun shadow is, % of the sun shadows' strength
   public static final int SUN_SHADOW_LENGTH_PCT = integer("sunShadowLengthPct", 800); // how far a shadow may reach from its caster, % of a square (within the neighbour chunks' textures: at most 8 squares)
   public static final int SUN_SHADOW_THICKNESS_PCT = integer("sunShadowThicknessPct", 100); // how deep a caster is assumed to be behind what the depth shows, % of a square
   public static final boolean SUN_SHADOW_TREES = bool("sunShadowTrees", true); // sunShadows: trees take part as crown proxies (an ellipsoid per tree from its sprite, pzopt.ChunkAo): a crown shades what the sun ray crosses it to (the ground, walls, its own trunk and lower crown, its far side); the flat tree card no longer casts (a line or nothing, depending on the sun) nor takes striped shade; off: trees neither cast nor take sun shadows (before 2026-09-25)
   public static final int AO_TREE_CANOPY_PCT = integer("aoTreeCanopyPct", 25); // chunk AO: the sky the crowns hide, optical depth % per square of crown straight above (times the vegetation AO strength, wherever it lands): a tree's trunk and lower crown, the ground under a tree; 0 = none (before 2026-09-25)
   public static final boolean TREE_SHADE_LEAVES = bool("devTreeShadeLeaves", true); // dev, for A/B: false = every tree shades as in full summer leaf (before 2026-12-23), whatever its sprites show (pzopt.TreeLeaves)
   public static final int SUN_SHADOW_CANOPY_PCT = integer("sunShadowCanopyPct", 35); // sunShadowTrees: foliage optical depth of a crown for the sun, % per square of crown the ray crosses (a big crown is ~6 squares through)
   public static final boolean SUN_SHADOW_BARE_FAR = bool("sunShadowBareFar", true); // sunShadows: a texture with only floor in its 3 x 3 chunks still takes the sun term when a wall, solid object, upper floor, roof or tree stands within the far field's reach (4 chunks): a low sun's long shadow across open ground no longer stops on a bare chunk's edge; off: bare by the 3 x 3 chunks alone (before 2026-09-27)
   public static volatile boolean SUN_SHADOW_TREE_CARDS; // sunShadowTrees: a tree casts the shadow of its own sprite (trunk, branches and leaves as drawn, one continuous shadow from the foot) on a card turned to face the sun (pzopt.TreeSilhouette), softened by distance through the silhouette's mipmaps; the crown proxy stays for the tree's own shading and the sky under it; off: the crown proxies cast (2026-09-25) (live)
   public static final int SUN_SHADOW_TREE_OPACITY_PCT = integer("sunShadowTreeOpacityPct", 90); // sunShadowTreeCards: how much sun a covered texel of a tree's silhouette holds back (leaves let some through), %
   public static final int SUN_SHADOW_TREE_REACH = integer("sunShadowTreeReach", 3); // sunShadowTreeCards: trees this many chunks around a texture whose shadow reaches it take part (a low sun's long tree shadows)
   public static final int SUN_SHADOW_STEPS = integer("sunShadowSteps", 24); // samples along each texel's march towards the sun
   public static final int SUN_AZIMUTH_DEG = integer("sunAzimuthDeg", 0); // turns the sun's path (east at 6 h, south at noon, west at 18 h) clockwise seen from above
   public static final int SUN_MAX_ELEVATION_DEG = integer("sunMaxElevationDeg", 55); // the sun's height at noon (Kentucky in autumn: ~50)
   public static final int SUN_MIN_ELEVATION_DEG = integer("sunMinElevationDeg", 2); // below this the shadows fade out (12 before the far-field march: they would have been cut at the neighbour chunks)
   public static final boolean SUN_SHADOW_FAR = bool("sunShadowFar", true); // sunShadows: past the near march (the neighbour chunks' depth), a coarse march over the squares' column heights out to sunShadowFarSquares: a low sun's long shadows
   public static final int SUN_SHADOW_FAR_SQUARES = integer("sunShadowFarSquares", 96); // how far the far-field march reaches, squares (at most ChunkAo.FAR_MARGIN; the last quarter fades); 32 before 2026-10-07 (a building's dusk shadow faded out mid-lot)
   public static final boolean SUN_SHADOW_REACH_FADE = bool("sunShadowReachFade", true); // sunShadows: the strength fades out while a 3-level caster's shadow outgrows sunShadowFarSquares (85 -> 115 % of it: from ~5 to ~4 deg at 96 squares), so no long shadow is cut at the far field's end; off: the dusk fade alone (2 -> 10 deg)
   public static final boolean SUN_SHADOW_FAR_TREES = bool("sunShadowFarTrees", true); // sunShadowFar + sunShadowTrees: past sunShadowTreeCardFar along the ground the trees cast from the far field (their crowns as soft columns, the same map for every chunk texture): a long tree shadow ran on the chunk lines where a texture stopped taking its card (2026-10-07)
   public static final int SUN_SHADOW_TREE_CARD_FAR = integer("sunShadowTreeCardFar", 16); // sunShadowFarTrees: tree cards cast up to this far along the ground (squares, the last 4 fading into the far field's crowns)
   public static final int SUN_SHADOW_TREE_FAR_DENSITY_PCT = integer("sunShadowTreeFarDensityPct", 35); // sunShadowFarTrees: a far crown's optical depth per square of it the sun ray crosses, %
   public static final int SUN_COMPUTE_BUDGET = integer("sunComputeBudget", 1); // textures recomputed per frame because the sun moved a step (on screen first; none after a frame that missed the cap)
   public static final int SUN_STEP_DEG10 = integer("sunStepDeg10", 15); // tenths of a degree the sun moves before the shadows are computed again (the textures on screen first, a few a frame)
   public static final int SUN_STEP_LOW_PCT = integer("sunStepLowPct", 8); // a low sun steps by at most this % of its elevation (0.4 deg at 5 deg; sunStepDeg10 above ~19 deg): a long shadow's length goes with 1 / tan(elevation), and 1.5 deg steps at dusk made every long shadow jump by a third (2026-10-07); 0 = sunStepDeg10 at any height
   public static final boolean SUN_STRENGTH_FINE = bool("sunStrengthFine", true); // sunShadows: the strength's hysteresis only holds a turn back; a strength going one way (the dusk / dawn fade) moves one 1/32 step at a time, not jumps of two (2026-10-07)
   public static final boolean SUN_STEP_SYNC = bool("sunStepSync", true); // sunShadows: a sun step's recomputes are kept aside (one texture's term a frame, as before) and applied to every texture together once the ones on screen are done: before, the screen was a patchwork of chunk textures under the old and the new step for the frames the trickle took (60+ at dusk, the "flicker between bright and dark", 2026-10-07)
   public static final int SUN_STEP_SYNC_MAX_FRAMES = integer("sunStepSyncMaxFrames", 180); // sunStepSync: apply what is ready after this many frames even if textures on screen still wait (a camera that keeps bringing new ones)
   public static final int SUN_STEP_FADE_MS = integer("sunStepFadeMs", 1500); // sunStepSync with bindless kept terms: a sun step's change eases in over this long in the chunk composite (the term before it is kept for the fade); a long shadow at dusk no longer switches in one frame. 0 = at once
   public static final float DEV_SUN_HOUR = Float.parseFloat(string("devSunHour", "-1")); // dev: the sun stands at this hour whatever the game time (-1: the game's clock)
   public static final boolean DEV_SHADOW_ATLAS_DROP = bool("devShadowAtlasDrop", false); // dev: the sun draw keeps Core.DoPushIsoStuff's -0.48 model offset (the bones say the feet stand at the character's position without it)
   public static final boolean DEV_SHADOW_GL_GET = bool("devShadowGlGet", false); // dev: the caster pass reads the bound framebuffer back every frame (a glGet) instead of the TextureFBO.lastID cache, and logs where they differ
   public static final int DEV_SIL_COST = integer("devSilCost", 0); // dev: the caster pass (sunShadowSilhouette) with every fragment discarded at once (1) or no fragments at all (2): its fixed cost; 8 = the torch / headlight quads tinted (blue outside the lamp's light, red by its share)
   public static final int DEV_SHADOW_ATLAS_DUMP = integer("devShadowAtlasDump", 0); // dev: the Nth frame of the characters' sun shadow atlas into Zomboid/pzopt-shadow-atlas.pgm
   public static volatile boolean ENTITY_SHADOWS; // sunShadows: the player, zombies, animals and cars drawn as models take the static world's sun shadow per pixel (a zombie half behind a wall is half in the shade; pzopt.EntityShadow, the model shaders patched at launch); off: one value for a character's whole body (the CPU march at its chest) and none for cars (live)
   public static volatile int ENTITY_SHADOW_FORM_PCT; // entityShadows: how much a body's facing changes the sun's share of its light (the side to the sun brighter, the far side darker, the mean kept), % (live)
   public static volatile boolean ENTITY_SHADOW_CASTERS; // entityShadows=probe: moving casters shade the entities too (a car's shadow on a zombie, a zombie's on the player): their capsules against each brick they reach, every frame (live)
   public static volatile boolean ENTITY_SHADOW_PER_VERTEX; // entityShadowMethod=probe: the probe tap and the facing once a vertex instead of a pixel (the shade interpolated across a triangle) (live)
   public static volatile boolean ENTITY_SHADOW_SELF; // entityShadows, with sunShadowMeshes: a character's or vehicle's own body shades itself (an arm on the chest, a hat brim on the face, the cabin on the hood) and the limbs' shadows are exact: its tile of the sun depth atlas looked up per pixel (last frame's pose) (live)
   public static volatile int ENTITY_SHADOW_SELF_MAX_ZOOM_PCT; // entityShadowSelf: only at this zoom or closer, % (the game's zoom 0.25 .. 2.5; further out a body is too small to show its own shadows) (live)
   public static final boolean ENTITY_SHADOW_ASYNC = bool("entityShadowAsync", true); // entityShadows: the frame's entity gather (bricks, casters) on a worker while the game thread renders the world, joined before the moving objects draw
   public static final boolean ENTITY_SHADOW_COMPUTE_EARLY = bool("entityShadowComputeEarly", false); // entityShadows=probe: the probe compute at the top of the cell render (eceb5cf2) instead of right before the moving objects; early, the frames it dispatched lost the cutaway mask drawn right after it (a see-through tree drawn whole for a frame, 2026-10-08)
   public static volatile boolean ENTITY_SHADOW_TORCHES; // entityShadows: characters lit by a torch or a car's headlights take the shadow of the people, animals and cars between them and the light (capsules in the model shaders; any hour, indoors too) (live)
   public static volatile int ENTITY_SHADOW_AO_PCT; // entityShadows: the bodies and cars next to a character take this much of the ambient light they hide from it (capsule ambient occlusion; 0 off) (live)
   public static volatile boolean ENTITY_SHADOW_CLOUDS; // entityShadows, with cloudShadows: the clouds' shadows at every vertex of a person and every pixel of a car (a car can straddle a cloud's soft edge) instead of one value an entity (bindless) (live)
   public static volatile int ENTITY_SHADOW_DETAIL; // entityShadows: the moving casters' and the self-shadows only on this many entities nearest the camera (the rest keep the static shade and the facing) (live)
   public static volatile boolean ENTITY_SHADOW_IMPOSTORS; // entityShadows: zombies drawn as atlas sprites (far ones, hordes) take the static world's sun shadow too, one value for the body (the CPU march at the chest) (live)
   public static volatile boolean ENTITY_SHADOW_HYBRID; // entityShadowMethod=probe: people and animals look their brick up once a vertex, vehicles once a pixel (a car's large triangles would smear a shadow's edge across the body) (live)
   public static volatile boolean ENTITY_SHADOW_UNIFORM; // entityShadowMethod=probe: an entity whose brick is all in the sun or all in the shade (the compute's block stats, read back a frame or two later without a sync) draws with its one value: no lookups in its vertices or pixels (live)
   public static final boolean ENTITY_SHADOW_BINDLESS = bool("entityShadowBindless", true); // entityShadows=probe: the model programs read the probe atlases and the brick table through bindless handles (ARB_bindless_texture), no texture binds a draw; off or unsupported: bound to units 42-44 at every draw
   public static volatile String ENTITY_SHADOW_METHOD; // entityShadows: probe = a brick of sun visibility probes per entity (traced on the GPU when it moved), one trilinear tap a pixel; pixel = every fragment walks the occupancy grid towards the sun (+384 us GPU in a 40-zombie crowd); cpu = the one value per body; off = as before (A/B) (live)
   public static final int ENTITY_SHADOW_ROOF_PCT = integer("entityShadowRoofPct", 100); // entityShadows: how much of its level a roof square fills for the sun ray (the god rays take 50: a pitched roof's lower half; the church lot's eaves let the morning sun through to characters the ground shows in the roof's shadow)
   public static final String DEV_ENTITY_SHADOW_CYCLE = string("devEntityShadowCycle", ""); // dev: with devEntityShadowAlternate, one entityShadowMethod per period (e.g. cpu,pixel); GPU section "moving" tagged .es<method>
   public static final int DEV_ENTITY_SHADOW_ALTERNATE = integer("devEntityShadowAlternate", 0); // dev: ms per devEntityShadowCycle entry
   public static volatile int DEV_ENTITY_SHADOW_VIEW; // dev: 1 = the models show their shade factor (green sun, red shade), 2 = their world position's square grid, 3 = the raw visibility, 4 = the chunk top above the pixel, 14 = an occluded draw's ambient occlusion (grey), 13 = a torch-lit draw's visibility of its torch (grey, tinted red by the torch's strength there), 12 = the clouds at the pixel's x, y at the entity's floor (red) against the entity's one value (green)
   public static final boolean DEV_ENTITY_SHADOW_CHECK = bool("devEntityShadowCheck", false); // dev: the first 40 per-pixel binds log the model origin mapped back to the world against the object's position
   public static final int DEV_ENTITY_SHADOW_PROBE_X = integer("devEntityShadowProbeX", 8179), DEV_ENTITY_SHADOW_PROBE_Y = integer("devEntityShadowProbeY", 11499), DEV_ENTITY_SHADOW_PROBE_Z = integer("devEntityShadowProbeZ", 1); // dev: devEntityShadowView=6 reads this square's occupancy
   public static final boolean DEV_ENTITY_SHADOW_DEPTH_COPY = bool("devEntityShadowDepthCopy", false); // dev: the world depth copied before the moving objects every frame (GPU section esDepthCopy): the floor cost of screen-space contact shadows on entities
   public static final boolean DEV_ENTITY_SHADOW_STATS = bool("devEntityShadowStats", false); // dev: the moving objects' vertex / fragment shader invocations every 300 frames (pipeline statistics query)
   public static final int DEV_ENTITY_SHADOW_VIEW_CYCLE = integer("devEntityShadowViewCycle", 0); // dev: ms; devEntityShadowView steps 0, 1, 2 every period (logged with epoch ms)
   public static final int DEV_SUN_ALTERNATE = integer("devSunAlternate", 0); // dev: ms; the capsule shadow pass switches on and off every period (harness/contact/alt.py splits the frames' GPU time by it)
   public static final float DEV_SUN_HOUR_SPEED = Float.parseFloat(string("devSunHourSpeed", "0")); // dev: with devSunHour, the sun moves on at this many hours per real second (a sweep to watch the recompute waves)
   public static final int DEV_DETAIL_TOGGLE_PERIOD = integer("devDetailTogglePeriod", 0); // dev: ms; the detailed shadows (sunShadowMeshes, sunShadowTreeCards, the stock blob's fade, softness 25) and the 09-26 release's (capsules, crown ovals, the blob, softness 100) take turns every period, logged with the epoch (the Workshop card's clip)
   public static final int DEV_SHADOW_TIP_TOGGLE_PERIOD = integer("devShadowTipTogglePeriod", 0); // dev: ms; the characters' sun shadow quads end at the old place (the bounding capsule's axis end: the head's shadow cut flat under a low sun) and at the fixed one (its top) every other period, logged with the epoch (the 2026-10-02 before / after clip)
   public static final int DEV_FAR_SHADE_LOG = integer("devFarShadeLog", 0); // dev: the first N hits of the characters' / vehicles' far shade march (SunShadow.march past 9 squares) into the console
   public static final int DEV_STATIC_LIGHT_LOG = integer("devStaticLightLog", 0); // dev: every Nth frame, the capsule shadow pass's static lights (sunShadowStaticLights: square, radius, colour, height, what lights it) and its line-test counters into the console
   public static final int DEV_CASTER_TRACE = integer("devCasterTrace", 0); // dev: every Nth frame, the local player's sun caster facts (position, facing, sun share, what the shade march hit, its atlas tile) into the console (the 2026-10-02 lost-shadow report)
   public static final int DEV_SUN_TOGGLE_PERIOD = integer("devSunTogglePeriod", 0); // dev: ms; sun shadows flip on / off every period (each switch bakes the chunk pictures again), logged with the epoch (the Workshop card's clip)
   // The real sky (pzopt.Sky, pzopt.CloudShadow; docs/findings-sky-2026-09-26.md), 2026-09-26
   public static final String SKY_PATH = string("skyPath", "astro").trim().toLowerCase(java.util.Locale.ROOT); // astro = the sun and moon where they really stand for the game's date, hour and latitude; arc = the fixed path of before (east 6 h, south noon at sunMaxElevationDeg, west 18 h), no moon
   public static final int SKY_LATITUDE_DEG = integer("skyLatitudeDeg", 0); // 0 = the season's latitude (38 N, Knox County); else this latitude
   public static final int SUN_STEP_MODE_ANGLE = integer("sunStepAngle", 1); // 1 = a new shadow step when the light has turned sunStepDeg10 from the last step's direction (any path); 0 = steps of the arc's hour angle (arc only)
   public static final boolean SUN_STALE_OFFSCREEN = bool("sunStaleOffscreen", false); // sun-step recomputes of textures off screen: false = only when they come on screen (a 1.5 deg step is invisible for the frames it takes); true = drained 1 a frame like before
   public static volatile boolean MOON_SHADOWS; // sunShadows: the moon casts the same shadows at night, as strong as its phase and height and the darkness of the sky allow
   public static volatile int MOON_SHADOW_PCT; // a full moon high in a dark sky: % of sunShadowStrengthPct
   public static volatile boolean CLOUD_SHADOWS; // sunShadows: soft shadows of the clouds drift over the sunlit (or moonlit) outdoors with the wind (the chunk composite; the shaders are patched at launch)
   public static volatile int CLOUD_OPACITY_PCT; // how much of the sun a cloud's thick core holds back, %
   public static volatile int CLOUD_SPEED_PCT; // how fast the cloud shadows drift, % of the wind at the clouds' height
   public static volatile int CLOUD_SCALE_PCT; // cloud size, % of the default (~1 km cumulus)
   public static final int CLOUD_HEIGHT = integer("cloudHeight", 400); // squares above the ground: the cloud shadows sit where the sun ray through the cloud lands (the direction is held while clouds are drawn: they move with the wind, not the sun)
   public static final boolean CLOUD_REPLACE_STOCK = bool("cloudReplaceStock", false); // cloudShadows: the stock screen-space cloud overlay is not drawn while cloud shadows are on
   public static final int CLOUD_FIELD_SIZE = integer("cloudFieldSize", 256); // texels per side of the cloud field (tiled; both layers)
   public static final float DEV_CLOUD_COVER = Float.parseFloat(string("devCloudCover", "-1")); // dev: cloud cover 0..1 for the cloud shadows whatever the weather (-1: the climate's)
   public static final int DEV_CLOUD_VIEW = integer("devCloudView", 0); // dev: 1 = the composite shows the cloud factor on every pixel (white = no change, 0.85 grey = a texture without share / culled), 2 = the direct-sun share alone
   public static final boolean DEV_CLOUD_TIMING = bool("devCloudTiming", false); // dev: GL timer queries around the chunk composite, logged every 5 s (composite us / frame with and without clouds)
   public static final boolean CLOUD_BINDLESS = bool("cloudBindless", true); // cloudShadows: the composite reads each chunk texture's kept term through a bindless handle (GL_ARB_bindless_texture; a uniform per draw) instead of a texture bind per draw (+30-50 us at 5K on NVIDIA: every bind between draws is a GPU state change); off or unsupported: binds
   public static final boolean CLOUD_HANDLE_INTS = bool("cloudHandleInts", true); // cloudBindless: the composite gets the kept terms' handles as two int uniforms each and builds its samplers from them, no bindless sampler uniform in the game's program (with those, AMD's Windows driver drew the screen black for ~0.4 s at every sun step's fade, 2026-10-08); false = the bindless sampler uniforms (launch)
   // AMD's OpenGL driver on Windows (pzopt.AmdSafe, 2026-12-14, issues #101 / #143): auto = on for AMD + Windows only, on / off force
   public static final String AMD_DEPTH_32F = string("amdDepth32f", "auto"); // the scene depth texture as DEPTH32F_STENCIL8 instead of DEPTH24_STENCIL8 (AMD emulates 24-bit depth and converts on every sampled read)
   public static final String AMD_DEPTH_COPY = string("amdDepthCopy", "auto"); // passes that sample the scene depth (sun / lamp capsule shadows, fog, god rays, outlines) read a blitted copy, never the world framebuffer's own attachment (no feedback loop)
   public static final String AMD_CLOUD_NO_BINDLESS = string("amdCloudNoBindless", "auto"); // cloud shadows: the chunk composite binds the kept terms instead of bindless handles (the driver's shader compiler crashed on the patched composite)
   public static final String AMD_TRACE = string("amdTrace", "off"); // the first amdTraceSeconds of the world: glFinish + the name of every pzopt GPU pass to Zomboid/pzopt/gl-trace.txt (finish | log | off; auto = AMD on Windows; off by default since the alpha-test crash was found, 2026-12-15), the last line names the pass a driver crash killed
   public static final int AMD_TRACE_SECONDS = integer("amdTraceSeconds", 60);
   public static final int DEV_STEP_OLD_UNIT = integer("devStepOldUnit", -1); // dev, cloudHandleInts=false: the sun-step fade's old term sampler set to this texture unit instead of its handle (what the AMD / Windows black frames look like; -1 off)
   public static final boolean CLOUD_TERM_MIPS = bool("cloudTermMips", true); // cloudShadows: the composite reads the direct-sun share from levels 1-2 of the kept term (built once per compute) instead of its full size (texture traffic); off: level 0
   public static final int CLOUD_TERM_LOD = integer("cloudTermLod", 1); // cloudTermMips: the level of the kept term the composite reads (explicit, no derivatives)
   public static final boolean CLOUD_CULL = bool("cloudCull", true); // cloudShadows: chunk textures no cloud reaches this frame skip the cloud work in the composite (a coarse max map of the field, per texture on the game thread)
   public static final int DEV_CLOUD_SKIP = integer("devCloudSkip", 0); // dev (cost split): 1 = no kept-term tap (a constant share), 2 = no detail tap (no erosion), 4 = the kept term bound once a frame (wrong picture: the cost of per-draw binds); bits
   public static final int DEV_CLOUD_ALTERNATE = integer("devCloudAlternate", 0); // dev: ms; cloud shadows switch on and off every period (the frames' GPU time split by it)
   public static final boolean DEV_CLOUD_SHORE_OFF = bool("devCloudShoreOff", false); // dev: the shore floors drawn per frame without the cloud (the look before 2026-10-22: a bright ring of shore squares under a cloud)
   // ground without the grid (pzopt.GroundTilingPatch / GroundTiling / GroundTileArt; groundHexTiling): the tiling technique
   // and its cell (the in-run comparison steps through devGroundCycle=hex,hpb,... instead)
   public static final String DEV_GROUND_TILING_MODE = string("devGroundTilingMode", "hpb"); // dev: hex | hpb | bomb | voronoi | two | lap
   public static final int DEV_GROUND_TILING_CELL_PCT = Math.max(50, Math.min(800, integer("devGroundTilingCellPct", 150))); // dev: the tiling cell, % of a square
   public static final boolean DEV_GROUND_TILING_DUMP = bool("devGroundTilingDump", false); // dev: the built art layers as PNGs in Zomboid/pzopt/ground-tiling/
   // ground and grass (2026-10-24, the ground proposal: pzopt.Ground / GroundBake / GroundState / GroundHash / GroundTiles; the
   // features live on their own branches): the Visuals category catGroundEnabled, every switch off by default, all live
   public static volatile boolean GROUND_HEX_TILING; // natural ground (grass, dirt, sand, gravel) baked without its visible tile repeat (hex-tiling, Mikkelsen 2022)
   public static volatile int GROUND_MACRO_PCT; // natural ground: large-scale colour drift and dry patches over tens of squares, strength %; 0 = off
   public static volatile boolean GROUND_HEIGHT_BLEND; // natural ground: grass grows over the dirt edge (height-blended transitions instead of the even alpha fade)
   public static volatile boolean GROUND_HEIGHT_BLEND_SOFT; // height blend: the art's height read smoothed (mip 2) and a wider ramp: the grass / dirt line is a graded edge instead of a per-texel dither, which zoomed in (4 px a texel at zoom 0.25) drew a saw-toothed border (2026-10-31, art-edges); off = the 2026-10-24 per-texel line
   public static volatile boolean GROUND_NORMALS; // groundNormals (pzopt.GroundNormals; with relief): asphalt and concrete take their relief from a made map (cracks, dips, slab joints) instead of their flat art
   public static volatile int GROUND_NORMALS_PCT; // ... the depth of its relief and occlusion, %
   public static volatile int GROUND_CRACKS_PCT; // ... how much of the ground has cracks, %: 200 all of it, 100 half
   public static volatile boolean GROUND_SCATTER; // seasonal ground cover baked into the floor pass: leaves, flowers, litter, frost
   public static volatile int GROUND_SCATTER_DENSITY_PCT; // ground cover: how much of it, %
   public static volatile boolean REAL_TREES; // realTrees: the trees as 3D models that sway by the liquid blood's, the rain's and the hair's wind (pzopt.RealTrees)
   public static volatile boolean REAL_VINES; // realVines: the vines on the walls as 3D models, by the same rules (pzopt.RealTrees)
   public static volatile boolean REAL_GARDEN; // realGarden: the hedges, the clipped bushes and the flowerbeds as 3D models, by the same rules (pzopt.RealTrees)
   public static volatile boolean REAL_PLANTS; // realPlants: the ferns and the wild flowers as 3D models, by the same rules (pzopt.RealTrees)
   public static volatile boolean REAL_CROPS; // realCrops: the fields' wheat, corn and soybeans as 3D models, by the same rules (pzopt.RealTrees)
   public static volatile boolean REAL_BUSHES; // realBushes: the bushes as 3D models, by the same rules (pzopt.RealTrees)
   public static volatile boolean PLANT_LIGHT; // plantLight: the 3D plants in the world's light: pixelLight's light and torches at each leaf, voxelLight, sunShadows and clouds, relief (pzopt.PlantLight); nothing without those
   public static volatile boolean PLANT_AO; // plantAo: with ambientOcclusion, the 3D plants shade the ground and walls they stand by, and are shaded by them (pzopt.PlantAo)
   public static volatile int DEV_PLANT_LIGHT_VIEW; // dev: one part of the plants' light alone: 1 normal, 2 key, 3 open sky, 4 the sun's share here, 5 the light that comes, 6 all of the shading, 7 the colour without it, 8 the sun's strength, 9 how dense the crown is / 5
   public static volatile int DEV_PLANT_AO_VIEW; // dev: 1 the plants' occlusion alone, 2 the same with the plants tinted
   public static volatile int DEV_PLANT_AO_ALTERNATE; // dev: plantAo off and on every N ms
   public static volatile int DEV_REAL_TREES; // dev: what a part of realTrees costs, that part left out: 1 the leaves, 2 the trees out of sight (black), 3 the see-through passes, 4 every pixel (the vertices stay), 5 all but the lightest level; 6 no outlines, the models everywhere; 100: the plants are no part of the liquid (pzopt.LiquidPlants)
   public static final boolean REAL_HAIR_BOOT = bool("realHair", false); // as it was at launch: the model programs carry the hair branch (pzopt.RealHair.patchShader)
   public static volatile boolean REAL_HAIR; // realHair: hair and beards drawn as strips of strands made from the game's own hair models instead of a smooth helmet (pzopt.RealHair)
   public static volatile int REAL_HAIR_NEAR_PCT; // realHair: up to this zoom (100 = the game's 1x, 25 = closest) the full strips
   public static volatile int REAL_HAIR_FAR_PCT; // realHair: up to this zoom the lighter strips, farther out the game's own mesh
   public static volatile boolean REAL_HAIR_PHYSICS; // realHair: the free ends of the strips swing with the head, the steps and the wind (pzopt.HairPhysics)
   public static volatile boolean REAL_HAIR_MODS; // realHair: hair without strips of ours (other mods' styles, plaits) keeps its own mesh and picture and swings as well (pzopt.HairMesh)
   public static final boolean REAL_HAIR_CORPSES = bool("realHairCorpses", true); // realHair: dead bodies' kept pictures too (the lighter strips, once a picture)
   public static volatile boolean LIQUID_BLEEDING; // liquidBleeding: the hurt go on bleeding, the more the less health they have; the dead bleed out into a puddle (pzopt.LiquidBleeding)
   public static volatile int LIQUID_BLEEDING_S; // liquidBleedingSeconds: how long a dead body bleeds, about
   public static volatile boolean LIQUID_CARS; // liquidCars: blood lands on vehicles, runs down and drips from them; rain wets and washes them (pzopt.LiquidCars)
   public static final boolean LIQUID_BODIES_BOOT = bool("liquidBodies", false); // as it was at launch: the model programs carry the wet look (pzopt.LiquidBody.patchShader)
   public static volatile boolean LIQUID_BODIES; // liquidBodies: people, zombies and animals get wet in the rain, keep the blood that hits them and drip (pzopt.LiquidBody)
   public static volatile boolean LIQUID_BLOOD; // wounds bleed a simulated liquid (pzopt.Liquid): looks only, live
   public static volatile boolean LIQUID_PERSIST; // liquidPersist: the liquid's blood stays where it dried, goes into the save and comes back with it (pzopt.LiquidKeep); from the next world on
   public static volatile boolean LIQUID_PLASTER; // liquidPlaster: with liquidBlood, plastering a wall takes the blood off it as painting does (the game's own plastering leaves it)
   public static volatile boolean LIQUID_TRACKS; // liquidTracks: soles, tyres and dragged bodies carry the liquid's blood on and print it on the floor (pzopt.LiquidTracks)
   public static volatile int LIQUID_TRACKS_PCT; // liquidTracksPct: how long such a trail gets
   public static volatile int LIQUID_SOLVER; // liquidSolver=drops|sph|pbf|mpm|flip: how the liquid in the air moves
   public static volatile int LIQUID_FILM; // liquidFilm=stain|film|pipes|lbm: how it moves on floors and walls
   public static volatile int LIQUID_SURFACE; // liquidSurface=sprites|surface|metaballs|march (march: mpm only)
   public static final boolean DEV_LIQUID_PASSES = bool("devLiquidPasses", false); // dev: a GPU section (gpuSections=true) for each pass of the liquid, named by the pass before it
   public static volatile int LIQUID_AMOUNT_PCT, LIQUID_DISTANCE_PCT, LIQUID_WIND_PCT, LIQUID_SPACING_MM, LIQUID_DRY_S, LIQUID_WASH_PCT, LIQUID_SURFACE_SCALE;
   public static volatile int LIQUID_RAIN; // liquidRain=off|drops|splash|full: rain that falls in the world (pzopt.LiquidRainGlsl), crowns where it lands, runoff from the roofs
   public static volatile boolean ROOF_DRIPS; // roofDrips: with liquidRain, sloped roofs drip from their lower edge in the rain and for a while after (pzopt.RoofDrips)
   public static volatile boolean LIQUID_FRONT; // liquidFront: closed curtains and wall cabinets keep the liquid rain behind them, the water on a window is drawn at its window's place
   public static volatile String LIQUID_DEPTH; // liquidDepth: auto | on | off, rain, its splashes and the rain on glass ask the scene's depth in their shaders (off by default since 2026-12-29: the cause was the draw order, LiquidFront; auto: AMD on Windows)
   public static volatile boolean DEV_LIQUID_NO_DEPTH_TEST; // dev: the same passes without the hardware's depth test
   public static volatile boolean LIQUID_GLASS_ROOFS; // liquidGlassRoofs: with liquidGlass also on the glass of roofs, skylights (pzopt.RoofGlass)
   public static volatile int DEV_GLASS_ROOF_ALTERNATE; // dev: every N frames without it, GPU sections liquidGlassSim / liquidGlassDraw .on / .off
   public static volatile boolean LIQUID_GLASS; // liquidGlass: with liquidRain=full the rain runs down windows and glass doors, with liquidCars down a vehicle's windows (pzopt.LiquidGlass)
   public static volatile boolean LIQUID_STREAMS; // liquidStreams: with liquidGround, streets fall to their kerbs and to the south, the water and the blood on them run to the drains (pzopt.LiquidStreets)
   public static volatile boolean LIQUID_GROUND; // liquidGround: puddles are a shallow-water simulation (pzopt.LiquidGroundGlsl)
   public static volatile boolean LIQUID_WATERS; // liquidWaters: rivers, ponds and pools in the same simulation, drawn by the game's water pass (pzopt.LiquidWaters)
   public static volatile int LIQUID_RAIN_DROPS, LIQUID_RAIN_CROWN;
   public static volatile int DEV_LIQUID_VIEW;
   public static volatile boolean GLASS_SHATTER; // breaking house windows throw their glass (pzopt.GlassShatter): looks only, live
   public static volatile int GLASS_SHATTER_MAX; // shards alive at once, the oldest window's go first
   public static volatile boolean GLINTS; // frost, snow and wet asphalt glint under the sun and point lights
   public static volatile boolean GROUND_TRACKS; // tyre ruts, footprints and horde paths that stay on mud, snow and grass (pzopt.GroundState)
   public static volatile boolean GROUND_TRACKS_PERSIST; // tracks: kept in the save (<save>/pzopt/ground/; multiplayer: Zomboid/pzopt/ground/), back when you return
   public static volatile float GROUND_TRACKS_DAYS; // tracks: game days a track takes to fade (0.25..30)
   public static volatile boolean GRASS_REAL; // rendered grass: the painted grass floor tiles replaced by grass rendered from a blade field (pzopt.GrassReal), at every zoom
   public static volatile int DEV_GROUND_VIEW; // dev: ground views (GroundBake: 1 = the bake's world position as a checker, 2 = the class map, 3 = the ground state: ruts blue, berms red, wear green)
   public static final int DEV_GROUND_ALTERNATE = integer("devGroundAlternate", 0); // dev: ms; the ground keys in devGroundAlternateKeys switch off and on every period (within-run A/B: harness/ground/ab.py), or devGroundCycle steps
   public static final String DEV_GROUND_ALTERNATE_KEYS = string("devGroundAlternateKeys", "all"); // dev: comma list of ground keys the alternation switches ("all" = every ground switch)
   public static final String DEV_GROUND_CYCLE = string("devGroundCycle", ""); // dev: comma list of variant names stepped every devGroundAlternate ms (pzopt.Ground.cycle(); a feature reads its own names)
   public static final boolean DEV_GROUND_ALTERNATE_REBAKE = bool("devGroundAlternateRebake", true); // dev: each switch of a bake-time ground key re-bakes the natural ground on screen (so both halves show their picture)
   public static final boolean DEV_GROUND_STATE_TEST = bool("devGroundStateTest", false); // dev: GroundState stamps a test pattern round the player (rig for the upload / persistence path)
   public static final int DEV_GROUND_WALKERS = integer("devGroundWalkers", 0); // dev: GroundState stamps N synthetic walkers circling the player every frame (stamping cost rig)
   public static final int DEV_GROUND_STATE_HZ = integer("devGroundStateHz", 30); // dev: GroundState's stamp batches a second (0: every frame); the GPU pass has a fixed cost per dispatch
   public static final boolean DEV_GROUND_CLASS_ALWAYS = bool("devGroundClassAlways", false); // dev: GroundBake uploads every level-0 bake's classes into the class map, as before the shadow copy skipped unchanged ones (the A/B)
   public static final boolean DEV_GROUND_NOOP = bool("devGroundNoop", false); // dev: no-op floor patches keyed by groundHexTiling and the cycle token (full | nofetch | noupload): what the floor variant itself costs a bake (GroundBake.registerNoopProbes)
   public static final String DEV_GROUND_READBACK = string("devGroundReadback", "pack"); // dev: the ground state's read-backs: pack (a compute pass packs the chunks into a buffer, one copy a batch) | get (glGetTextureSubImage a chunk) | pixels (glReadPixels a chunk) | alternate (pack / get flush by flush, sections ground.rb.*)
   public static final boolean DEV_GROUND_SEAM_STOCK = bool("devGroundSeamStock", false); // dev: the floor variant's chunk-edge seam strips stay stock on every other chunk (before / after in one picture)
   // god rays (pzopt.GodRays, docs/findings-god-rays-2026-09-27.md): light shafts in the haze and the dust of rooms, sun and moon
   // ---- ground cover (pzopt.GroundCover, pzopt.Glints; 2026-10-24): the variants of groundScatter and glints (GROUND_SCATTER,
   // GLINTS above). Every variant below is off or at its measured default.
   public static volatile String GLINT_MODEL; // db23 | db23iso | jamsi | sparkle | explicit (pzopt.GlintGlsl)
   public static volatile String GLINT_PASS; // where glints are drawn: particles (default since gcv-cost-pass4: 18 us GPU worst case vs 101 for diamonds) | compact | diamonds (a floor diamond per masked square in reach, per-pixel model)
   public static volatile int GLINT_PCT; // glints: brightness, %
   public static volatile int GLINT_FLAKES; // glints: facets per square (the density of crystals / aggregate grains)
   public static volatile int GLINT_ROUGH_PCT; // glints: width of the facets' normal distribution, % of each surface's own
   public static volatile int GLINT_TWINKLE_PCT; // glints: the angular cell (how long a glint lives as the light moves), % of each surface's own
   public static volatile boolean GLINT_SUN; // glints: the sun / moon as a light (the iso camera's view vector is fixed: these barely move)
   public static volatile boolean GLINT_POINT; // glints: torches, headlights and lamps as lights
   public static volatile int DEV_GLINT_VIEW; // dev: 1 masks (frost blue, snow white, wet cyan), 2 the lights reaching each square, 3 glints x 20
   public static final int DEV_GLINT_CYCLE = integer("devGlintCycle", 0); // dev: ms; the glint model cycles db23 -> db23iso -> jamsi -> sparkle -> explicit -> off (GPU section ground.glints.<model>)
   public static final int DEV_GLINT_ALTERNATE = integer("devGlintAlternate", 0); // dev: ms; glints switch on and off every period (GPU section ground.glints / ground.glints.off)
   public static volatile int GLINT_HDR_PCT; // glints: with HDR output on, the glints once more into the HDR glint target (past the 8-bit white), x this %; 0 = 8-bit only
   public static final boolean DEV_GLINT_NO_UPLOAD = bool("devGlintNoUpload", false); // dev: glint data uploaded only for the ring's first round (the upload's cost A/B; stale glints)
   public static final int DEV_GLINT_RING = integer("devGlintRing", 3); // dev: glint data textures in the ring (1 = one texture rewritten each frame, the implicit-sync A/B)
   public static final String DEV_GLINT_TRACE = string("devGlintTrace", "").trim(); // dev: first,count (glint frames): one log line a frame with its squares, key light and point lights (the flicker hunt, 2026-10-25)
   public static final String DEV_GLINT_FORCE = string("devGlintForce", "").trim(); // dev: frost | snow | wet: every outdoor floor square in view gets that mask (cost and look rigs)
   public static volatile String GROUND_COVER_PLACEMENT; // ground cover: jitter (6 x 6 jittered grid a square, hashed thresholds) | bluenoise (a progressive blue-noise 4 x 4 square tile, rank-dithered)
   public static volatile String GROUND_COVER_ASSETS; // ground cover: mixed (procedural shapes + the game's leaf-clump and litter decals) | procedural | sprites
   public static volatile boolean GROUND_COVER_FROST; // ground cover: morning frost in the shade (cold clear nights; melts where the sun has shone)
   public static volatile boolean GROUND_COVER_WIND; // ground cover: in autumn wind a few leaves (<= 32) lift off the covered ground and tumble downwind (the one per-frame part of the cover)
   public static final int DEV_WIND_LEAVES_KPH = integer("devWindLeavesKph", -1); // dev: the wind (kph) the wind-blown leaves see
   public static volatile boolean GLINT_ASYNC; // glints: the frame's glint list built on a worker while the game thread renders on (joined before the frame is handed to the render thread); false = built on the game thread
   public static volatile boolean GROUND_COVER_ASYNC; // ground cover: level-0 cover built on a worker (squares gathered on the game thread), prefetched for the loaded chunks; false = built in the bake
   public static volatile int GROUND_REBAKE_PER_FRAME; // ground cover: chunk levels re-baked a frame at a season / frost step
   public static volatile int DEV_GROUND_COVER_VIEW; // dev: 1 cover kinds in flat colours
   public static final int DEV_GROUND_TEMP = integer("devGroundTemp", -999); // dev: the temperature (C) the cover and the frost see
   public static final boolean DEV_FROST_FORCE = bool("devFrostForce", false); // dev: the frost potential at its maximum whatever the weather
   public static volatile boolean FOLIAGE_SWAY; // grass, bushes and trees sway in the wind while they stay baked in the chunk textures (the chunk composite looks each texel up through the wind's displacement; pzopt.Sway)
   public static volatile int FOLIAGE_SWAY_PCT; // foliage sway: how far the plants bend, %
   public static volatile int FOLIAGE_SWAY_TAPS; // foliage sway: 1 = texels move inside their plant's outline only, 2..4 = + 1..3 upwind probes so a plant's leading edge moves over what is behind it
   // issue #41: with the game's own "Wind sprite effects" option on, plants stay baked and foliage sway moves them (the stock
   // option draws every tree, bush and grass tuft per frame: a forest at max zoom 244 -> 154 fps on the flip); pzopt.Sway.windHandoffBegin
   public static volatile boolean WIND_SPRITE_SWAY;
   public static volatile int DEV_SWAY_VIEW; // dev: foliage sway views (composite)
   public static final int DEV_SWAY_ALTERNATE = integer("devSwayAlternate", 0); // dev: ms; the composite's sway switches on and off every period (frame-time A/B within one run; the bakes keep writing the attributes)
   public static final boolean DEV_SWAY_ALTERNATE_ALL = bool("devSwayAlternateAll", false); // dev: the alternation's off half also bakes without sway attributes (the bake side's cost within one run)
   public static final int DEV_GRASS_TRAIL_TINT_PCT = Math.max(-50, Math.min(100, integer("devGrassTrailTintPct", 22))); // dev: rendered grass: how much lighter trodden blades are, %
   public static final boolean DEV_GRASS_CUT_TEST = bool("devGrassCutTest", false); // dev: rendered grass: cuts an arc of the lawn 3 squares from the player every 2 s (a melee swing's stamp)
   public static final int DEV_GRASS_TRAIL_REACH = Math.max(4, Math.min(60, integer("devGrassTrailReach", 32))); // dev: rendered grass: characters and cars this near the player (squares) flatten the lawn they cross
   public static final int DEV_SWAY_LAWN_GAIN_PCT = Math.max(25, Math.min(300, integer("devSwayLawnGainPct", 150))); // dev: grassRealFarForward: the rendered lawn's displacement in the composite, %
   public static final int DEV_SWAY_LAWN_FILL = Math.max(0, Math.min(60, integer("devSwayLawnFill", 0))); // dev: grassRealFarForward: a gap no blade lands on takes the blade landing within this many tenths of a px more (0: the ground)
   public static final boolean DEV_SWAY_LAWN_GATHER = bool("devSwayLawnGather", false); // dev: grassRealFarForward: the search reads two texels' weights per lookup and the clump phase only of a blade that can reach the pixel (same picture, slower: 387 -> 374 fps desktop, 127 -> 123 flip)
   public static final int DEV_SWAY_LAWN_WMAX_PCT = Math.max(5, Math.min(100, integer("devSwayLawnWmaxPct", 45))); // dev: grassRealFarForward: the search reaches this % of a full-weight tip's displacement
   public static final int DEV_SWAY_LAWN_FR_PCT = Math.max(100, Math.min(1000, integer("devSwayLawnFrPct", 170))); // dev: grassRealFarForward: the slope of the blend between two texels, % (100 linear)
   public static final int DEV_GRASS_BLADE_VAR_PCT = Math.max(0, Math.min(200, integer("devGrassBladeVarPct", 100))); // dev: grassRealFar=raster: how much the baked blades differ in brightness from one another, % (0 = the palette alone)
   public static final int DEV_GRASS_ATTR_PCT = Math.max(2, Math.min(100, integer("devGrassAttrPct", 15))); // dev: the coverage (% of a texel) from which a rasterized blade gives the texel its sway weight
   public static final int DEV_SWAY_LAWN_STEPS = Math.max(1, Math.min(40, integer("devSwayLawnSteps", 24))); // dev: grassRealFarForward's longest look upwind (logical px): a blade blown further than this is lost
   public static final int DEV_SWAY_GAIN_PCT = integer("devSwayGainPct", 100); // dev: exaggerates the sway for inspection
   public static final boolean DEV_SWAY_FLIP_Y = bool("devSwayFlipY", false); // dev: the bake's fragment rows counted from the FBO's top instead of its bottom
   public static final String DEV_SWAY_DUMP_DIR = string("devSwayDumpDir", "").trim(); // dev: write each sway twin's sources there (tools/ShaderRegs.java compares the programs the driver builds)
   public static final int DEV_SWAY_SKIP = integer("devSwaySkip", 0); // dev: composite cost bisection (compile time), bits: 4 no gust noise, 8 one fixed-point step inside plants, 32 DLSS motion written as zero (no motion math), 64 the sway function returns at once (a twin / variant that binds and fetches like the stock one)
   public static final boolean DEV_SWAY_VARIANT_STOCK = bool("devSwayVariantStock", false); // dev: the sway variant program is a plain copy of the game's composite and gets no uniforms or textures (what switching programs costs)
   public static final boolean SWAY_DEPTH_CHECK = bool("swayDepthCheck", true); // foliage sway: a texel's sway attribute counts only while its depth is still the plant's (something drawn over it later by a program that does not write the attribute)
   public static final boolean SWAY_OCCLUDER_CHECK = bool("swayOccluderCheck", true); // foliage sway: a plant pixel whose moved texel is something else drawn in front of the plant (a wall corner, a door frame, a window over a bush) keeps its own texel: the lookup pulled that edge into the plant and it swayed with it (2026-10-07, Workshop report)
   public static final boolean SWAY_FLOOR_EXACT = bool("swayFloorExact", true); // foliage sway: floors (flat roofs too) bake with sway off, their depth exactly as stock writes it; the rigid flag (lowest DEPTH16 bit cleared) moved half their texels a step nearer and puddles flickered on corrugated flat roofs (2026-10-05, Discord)
   public static final boolean SWAY_BINDLESS = bool("swayBindless", false); // foliage sway: the composite variant reads its attribute and mask textures through bindless handles (ARB_bindless_texture; launch)
   public static final String SWAY_GUST = string("swayGust", "sines").trim().toLowerCase(java.util.Locale.ROOT); // foliage sway: the gust field, sines (two travelling waves, no fetch) | texture (32 x 32 periodic value noise)
   public static final int SWAY_AUX_BUDGET_MB = integer("swayAuxBudgetMb", 160); // foliage sway: VRAM for the plants' attribute textures above which the ones not shown for 3 s are freed (their chunk re-bakes when it is shown again)
   public static final boolean SWAY_MV = bool("swayMotionVectors", true); // foliage sway: with DLSS, the swaying pixels get their own motion vectors (without them DLSS's history damped the sway ~7x)
   public static final boolean SWAY_MV_FOLD = bool("swayMvFold", true); // foliage sway: its DLSS motion added (and zeroed) in DLSS's own depth + motion pass instead of a full-screen pass of its own
   public static final boolean SWAY_TWIN_REMAP = bool("swayTwinRemap", true); // foliage sway: pixelLight / the sprite filter bind the sway twin of their composite directly (one program start a draw, not two)
   public static final boolean SWAY_MV_IMAGE = bool("swayMvImage", true); // foliage sway: the plant fragments store their DLSS motion in an image (only they write; no second render target in the composite)
   public static final boolean SWAY_LIGHT_UNDISPLACED = bool("swayLightUndisplaced", false); // foliage sway: in pixelLight's composite only the colour and depth come from the moved texel, its light taps keep the pixel's own (no wait on the sway lookup)
   public static final boolean SWAY_TWIN_ALL = bool("swayTwinAll", false); // foliage sway: every chunk draw goes through the twin while sway is on (textures without plants return at a uniform test): no program switch between plant and plain textures
   public static final boolean SWAY_PREFETCH = bool("swayPrefetch", false); // foliage sway: the composite fetches colour and depth at the pixel's own texel with the plant flag; only a moved pixel fetches again (no dependent round trip for every pixel)
   public static final boolean SWAY_AUX_EAGER = bool("swayAuxEager", false); // foliage sway: the attribute texel fetched beside the depth for every pixel of a plant texture (one dependent round trip less for plant pixels, more bandwidth)
   public static final boolean SWAY_MV_NO_BLEND = bool("swayMvNoBlend", true); // foliage sway: the motion attachment is written, never blended (the composite's glEnable(GL_BLEND) covers every draw buffer)
   public static final boolean SWAY_PUSH = bool("swayPush", true); // foliage sway: characters and cars bend the grass and bushes they move through (replaces stock's rustle: its per-frame draw and two re-bakes per bush)
   public static final float DEV_SWAY_PUSH_ORBIT = (float)integer("devSwayPushOrbit", 0); // dev: squares; a pusher circles the camera's character at that radius
   public static final boolean DEV_SWAY_SEAM_OLD = bool("devSwaySeamOld", false); // dev: the sway before 2026-12-27: a tree across the edge of two chunk textures shows a slit as wide as its sway there
   public static final boolean DEV_SWAY_PUSH_OLD = bool("devSwayPushOld", false); // dev: the push kernel before 2026-10-02 (bend sign flips on the pusher's column: a vertical seam above every walker), for same-build A/Bs
   public static final int SWAY_ITERATIONS = integer("swayIterations", 1); // foliage sway: fixed-point steps of the inverse lookup inside a plant (2: the texel's own attribute re-read at the first guess; +1 dependent fetch)
   public static final boolean SWAY_MASK = bool("swayMask", true); // foliage sway: a byte per 16 x 16 texels says whether a plant can reach it (the composite skips the rest with one cached tap)
   public static final boolean DEV_SWAY_VARIANT_ALL = bool("devSwayVariantAll", false); // dev: every chunk composite draw uses the sway variant while sway is on (no program alternation; textures without plants skip the lookup by a uniform)
   public static final boolean DEV_SWAY_NO_PATCH = bool("devSwayNoPatch", false); // dev: no shader patched (the off cost's reference)
   public static final int DEV_SWAY_WIND = integer("devSwayWind", -1); // dev: pins the wind the sway sees (0..100), -1 = the climate's
   // rendered grass (pzopt.GrassReal, GrassRaster, GrassTrails); the blades drawn per frame round the player (grassBlades, released
   // 2026-11-01, off by default) were removed on 2026-12-22: saved grassBlade* keys are not read any more
   public static volatile boolean GRASS_REAL_TRAILS; // grassRealTrails: rendered grass: characters and cars flatten the blades they walk / drive through, the trail stands up again over grassRealTrailSeconds
   public static volatile int GRASS_REAL_TRAIL_SECONDS; // grassRealTrailSeconds: rendered grass: how long a trail takes to stand up again (game-speed seconds)
   public static final boolean GRASS_REAL_CUT = bool("grassRealCut", true); // rendered grass: a melee swing cuts the blades it sweeps; they grow back over grassRealRegrowSeconds
   public static final int GRASS_REAL_REGROW_SECONDS = integer("grassRealRegrowSeconds", 900); // rendered grass: how long cut grass takes to grow back
   public static final int GRASS_REAL_WAVES_PCT = integer("grassRealWavesPct", 100); // rendered grass: how strong the rolling wind waves are over foliage sway's gusts, %
   public static volatile int GRASS_REAL_DENSITY; // rendered grass: blades a square side (14 = 196 blades a square)
   public static volatile int GRASS_REAL_HEIGHT_PCT; // rendered grass: blade height, %
   public static volatile int GRASS_REAL_WIDTH_PCT; // rendered grass: blade width, %
   public static volatile int GRASS_REAL_LEAN_PCT; // rendered grass: how far the clumps lean, %
   public static volatile int GRASS_REAL_GAIN_PCT; // rendered grass: colour gain over the art's own colours, %
   public static volatile boolean GRASS_REAL_TUFTS; // rendered grass: the erosion grass tufts grown as sheaves of blades (their painted sprites left out of the chunk textures)
   public static volatile int GRASS_REAL_TUFT_HEIGHT_PCT; // rendered grass: tuft height, %
   public static volatile int GRASS_REAL_AO_PCT; // rendered grass: darker toward the root, %
   public static volatile String GRASS_REAL_FAR; // rendered grass, how a bake draws the blades: carpet (the blade field marched through every floor texel of a bake: ~4.5 ms of GPU a chunk) | raster (default since 2026-12-21: each bake draws its chunk's blades back to front, the floors read them, pzopt.GrassRaster, ~50-60 us of GPU a chunk; falls back to carpet without GL 4.3) | stock (the painted tiles)
   public static volatile boolean GRASS_REAL_FAR_WAVES; // rendered grass: rolling wind waves (Ghost of Tsushima) on every swaying grass texel of the chunk composite (needs grassRealFarWind)
   public static volatile boolean GRASS_REAL_FAR_WIND; // rendered grass: the carpet's blades sway in the chunk composite (foliage sway's wind on every baked blade)
   public static volatile boolean GRASS_REAL_WAVE_ZERO_MEAN; // rendered grass: the wind waves lean the blades both ways about their mean pose (the baked one); false = always downwind
   public static volatile boolean GRASS_REAL_CALIBRATE; // rendered grass: the palette of each tone is scaled so the rendered lawn has the painted tile's mean colour (a GPU measure of the carpet at the first build and when the knobs change); false = the art's palette as read (darker: the blades' roots and the ground between them)
   public static final boolean GRASS_REAL_RASTER_EXACT = bool("grassRealRasterExact", false); // rendered grass, grassRealFar=raster: each blade fragment takes the march's own crossing and coverage (grHit) instead of the strip's interpolated edge distance (the bake then equals the carpet blade by blade; false: the strip's own 1 px box coverage; parity was the same both ways on 2026-12-21), next launch
   public static final boolean GRASS_REAL_FAR_FORWARD = bool("grassRealFarForward", true); // rendered grass, grassRealFar=raster (2026-12-22): the composite moves every blade on screen by its full sway: a lawn pixel looks upwind for the blade texel whose own displacement lands on it (false: the backwards lookup of foliage sway, which mostly meets a blade's barely moving foot: 0.21 px of motion where the near field has 1.24), next launch
   public static final boolean GRASS_REAL_EDGES = bool("grassRealEdges", true); // rendered grass, grassRealFar=raster (2026-12-21): the grass blend pieces of the map (blends_natural_01 grass edges on dirt, sand, gravel, roads) root blades only where the piece lies and those blades grow over the floor beside it; a road's grass pieces become blades too (false: every partly grassy square roots the whole field and the piece's art colour shows or hides it per texel; a road's grass pieces stay painted), next launch
   public static final int GRASS_REAL_LAYERS = integer("grassRealLayers", 4); // rendered grass: blade crossings the carpet composites a texel from (2..8, front to back; the rest shows the ground), next launch
   public static final int GRASS_REAL_BACK_PCT = integer("grassRealBackPct", 30); // rendered grass: how far behind a ground point the carpet looks for blades leaning over it (% of the tallest blade along x + y; 30 .. the lean bound 130), next launch
   public static final boolean DEV_GRASS_REAL_STATS = bool("devGrassRealStats", false); // dev: rendered grass: blades listed and drawn, every 256th bake (a GPU sync)
   public static final int DEV_GRASS_REAL_VIEW = integer("devGrassRealView", 0); // dev: rendered grass debug views
   public static volatile boolean GOD_RAYS; // light shafts: the sun (or moon) through windows, doors, tree crowns and between buildings, lit in the haze and the dust of rooms (world composite)
   public static volatile int GOD_RAYS_STRENGTH_PCT; // how bright the shafts are, %
   public static volatile int GOD_RAYS_HAZE_PCT; // how hazy the open air is, % of the weather's own (fog, rain, morning mist add to it)
   public static volatile int GOD_RAYS_DUST_PCT; // how dusty rooms are (the shafts through windows), %
   public static volatile int GOD_RAYS_PATCH_PCT; // sunlit patches on floors and walls inside (the light the shaft lands with), %
   public static volatile boolean GOD_RAYS_PATCH_ROLLOFF; // god rays: the light a shaft adds (sunlit patch + dust) rolls off toward the white the stock screen pass shows (world 0.917) instead of clipping (a lit lamp shade in a shaft went flat white); never darkens; reads the picture under the shaft (texture barrier)
   public static volatile int GOD_RAYS_PATCH_KNEE_PCT; // god rays, the roll-off: the world value (% of 1.0, at most 86) above which the light a shaft adds is compressed toward the screen pass's white
   public static volatile String GOD_RAYS_METHOD;
   public static volatile boolean GOD_RAYS_APERTURES;
   public static volatile boolean GOD_RAYS_AP_DIRECT;
   public static volatile boolean GOD_RAYS_MOTES;
   public static volatile int GOD_RAYS_SOFT_PCT; // god rays: how soft the shafts' edges and their sunlit patches are (the penumbra widens with the distance from the window), %; 0 = cut exactly by the frame
   public static volatile int GOD_RAYS_GLINT_PCT; // god rays: dust motes glinting in the shafts, %; 0 = none
   public static volatile String GOD_RAYS_LOCAL_METHOD; // god rays, local lights: analytic (the closed-form airlight, one quad a light) | froxel (injected into the volume with walls' shadows)
   public static volatile String GOD_RAYS_HAZE_MODE; // god rays outdoors: add (the haze's light on top) | shade (the game's fog darkened where the air is in shadow) | auto (shade in the game's fog, add in mist) // god rays: dust motes glint in the shafts through windows
   public static volatile boolean GOD_RAYS_LOCAL; // god rays: torches, headlights and lamps light the dust and the fog around them (their airlight)
   public static volatile int GOD_RAYS_LOCAL_PCT; // how bright the local lights' beams are, %
   public static final boolean GOD_RAYS_LOCAL_AT_NIGHT = true; // (the local lights need no sun) // god rays: the light volumes drawn straight into the world picture (one draw, dual-source blending) instead of a target + composite // god rays: the shafts through windows and doorways and their sunlit patches as light volumes (exact edges) instead of the volume's cells // volume (the view columns integrated once per sun step / change, one tap a pixel) | march (per-pixel march of the visibility volume, blue noise + temporal) | epipolar | minmax | blur (screen-space directional blur of the lit surfaces)
   public static final int GOD_RAYS_CELL_PX = integer("godRaysCellPx", 16); // god rays: screen pixels per volume column (each view ray is a column of the rectified volume)
   public static final int GOD_RAYS_SLICES = integer("godRaysSlicesPerLevel", 8); // god rays: volume slices per level of height
   public static final int GOD_RAYS_LEVELS = integer("godRaysLevels", 4); // god rays: levels of height the haze volume covers (above the lowest visible level)
   // binary greedy meshing of the occupancy (pzopt.GreedyMesher / OccMesh, 2026-11-28)
   public static final String GOD_RAYS_VIS = string("godRaysVis", "mesh").trim().toLowerCase(java.util.Locale.ROOT); // god rays: each cell's key-light visibility: mesh (default since 2026-11-28: the occupancy's greedy mesh drawn from the light into a shadow map, crowns as an opacity map; 4-5x cheaper volume recomputes), dda (2D DDA through the occupancy grid, the old path), mesh-dda (the map, then the DDA for the cells it finds lit)
   public static final int GOD_RAYS_MESH_RES = Math.max(512, Math.min(8192, integer("godRaysMeshRes", 4096))); // godRaysVis=mesh*: the shadow map's texels a side (DEPTH16 over the 256-square window; crowns at a quarter)
   public static final int DEV_GOD_RAYS_VIS_ALTERNATE = integer("devGodRaysVisAlternate", 0); // dev: godRaysVis cycles dda / mesh / mesh-dda every N ms (within-run A/B)
   public static final boolean DEV_OCC_MESH_NAIVE = bool("devOccMeshNaive", false); // dev: the occupancy mesh with one quad per face (greedy merging off): what the merge saves the passes that draw it
   public static final boolean DEV_OCC_MESH_STATS = bool("devOccMeshStats", false); // dev: mesh the occupancy and log the mesher's cost and quad counts even when no pass draws it
   public static final String PPL_SHADOW_CASTERS = string("pplShadowCasters", "hybrid").trim().toLowerCase(java.util.Locale.ROOT); // pplShadowMode=map: what casts into the torch's map: texels (the chunk textures' cells), mesh (the occupancy's greedy mesh: walls, floors, roofs incl. off-screen), both, hybrid (the default since 2026-12-21, docs/findings-greedy-torch-casters-2026-12-21.md: the mesh, and the texel cells that are not on its walls, window / door bands and ceilings: furniture, trees, frames; the picture of both at 0.65-0.85 of the texels' GPU cost; needs the GL 4.3 compute cells, else texels)
   public static final int PPL_SHADOW_MESH_PIECE_PCT = Math.max(25, integer("pplShadowMeshPiecePct", 100)); // pplShadowCasters=mesh | both with an octahedral / paraboloid map: the mesh's quads cut into pieces of at most this many hundredths of a square (those maps bend straight lines; a cube face is drawn whole)
   public static final int DEV_PPL_SHADOW_CASTERS_ALTERNATE = integer("devPplShadowCastersAlternate", 0); // dev: pplShadowCasters cycles texels / mesh / both / hybrid every N ms (within-run A/B; devPplTiming's "torch shadow map build gpu alt:" key m = costMask | mode << 28)
   public static final boolean OCC_MESH = !"dda".equals(GOD_RAYS_VIS) || DEV_GOD_RAYS_VIS_ALTERNATE > 0 || DEV_OCC_MESH_STATS || !"texels".equals(PPL_SHADOW_CASTERS) || DEV_PPL_SHADOW_CASTERS_ALTERNATE > 0; // (derived) a pass would use the occupancy mesh (OccMesh.wanted() adds the live godRays switch)
   public static final int GOD_RAYS_CHUNK_BUDGET_US = integer("godRaysChunkBudgetUs", 400); // god rays: game-thread time a frame for building chunk occupancy (walls, windows, doors, roofs, crowns)
   public static final boolean GOD_RAYS_GL_CACHE = bool("godRaysGlCache", true); // god rays: the world FBO and viewport read back only when the game binds another FBO (no glGet a frame)
   public static final int GOD_RAYS_COARSE = integer("godRaysCoarse", 1); // god rays: the light volumes and local lights shaded once per NxN pixels (NV_shading_rate_image; 1 = every pixel, the default: 2x2 measured the same, the passes are not shading-bound)
   public static final String GOD_RAYS_HAZE_COMPOSITE = string("godRaysHazeComposite", "chunk"); // god rays: chunk = the outdoor haze added by the chunk composite from each fragment's own depth (no buffer, no screen tap; patched at launch), screen = the quarter buffer + the screen composite's tap
   public static final int GOD_RAYS_HAZE_ADD_PCT = integer("godRaysHazeAddPct", 25); // god rays, the haze in the chunk composite: how much of the lit air's light is added (100: the full veil)
   public static final int GOD_RAYS_SHADE_PCT = integer("godRaysShadePct", 100); // god rays, the haze in the chunk composite: the shade of the air in shadow (100: k 2.2, as in the fog)
   public static String GOD_RAYS_FOG_SHADE = string("godRaysFogShade", "lowres"); // god rays in the game's fog: lowres = the shade applied to the fog buffer per texel (no per-pixel fetch), pixel = a tap per screen pixel in the fog composite
   public static final int GOD_RAYS_LOCAL_CORE_PCT = integer("godRaysLocalCorePct", 150); // god rays, local lights: the light's core radius in hundredths of a square (a point light glowed as a white-hot orb at the bulb)
   public static final boolean GOD_RAYS_UNBIND_DEPTH = bool("godRaysUnbindDepth", true); // god rays: the scene depth unbound from our sampler unit after our passes (left bound, the rest of the world's draws saw a feedback loop)
   public static final boolean GOD_RAYS_LATE_DRAW = bool("godRaysLateDraw", false); // god rays: the light volumes and local lights drawn over the finished world at the screen composite (measured: +10 us, the extra FBO switch; off)
   public static final boolean GOD_RAYS_ROOF_RULE = bool("godRaysRoofRule", true); // god rays: a window or doorway whose outside square has a roof, a porch roof or a floor right above it lets no light in (no shaft, no sunlit patch)
   public static final boolean GOD_RAYS_DOOR_GLASS = bool("godRaysDoorGlass", true); // god rays: closed doors with glass (a window in the door, sliding glass doors) let the light through their glass, unless curtained or barricaded
   public static volatile boolean GOD_RAYS_DOOR_LEAF; // god rays: an open door's leaf stands in its doorway's light (pzopt.DoorLight): the shaft and its sunlit patch lose what the leaf shades, a glass door's glass lets its share through (live: loadLive)
   public static volatile int GOD_RAYS_DOOR_SWING_MS; // god rays: a door toggle swings the leaf about its hinge over this many ms for the light (opening: the light sweeps in through the widening gap; closing: it is cut off as the leaf shuts); 0 = at once, as the sprite (live: loadLive)
   public static final boolean GOD_RAYS_DOOR_MERGE = bool("godRaysDoorMerge", true); // god rays: the tiles of one wide open door (a garage door, a double door) let the light in as one opening (each tile kept its frame margins: dark bars across the shaft)
   public static volatile boolean GOD_RAYS_SPILL; // god rays at night: a lit room's light spills out through its open doors and windows into the fog and the rain (its frustum through the opening, soft-edged; pzopt.DoorLight) (live: loadLive)
   public static volatile int GOD_RAYS_SPILL_PCT; // god rays at night: how bright the light spilling out of lit rooms is, % (live: loadLive)
   public static volatile boolean GOD_RAYS_CHAR_SHADOWS; // god rays: people standing in a shaft through a window or a doorway cast their shadow into the lit dust and onto its sunlit patch (two soft capsules each, analytic) (live: loadLive)
   public static volatile int GOD_RAYS_DOOR_DUST_PCT; // god rays: a door opening stirs the dust in its shaft (thicker swirls drifting in with the draft, more motes, settling over a few seconds), %; 0 = none (live: loadLive)
   public static volatile int GOD_RAYS_BOUNCE_PCT; // god rays: the sunlit patch a shaft lays on the floor bounces its light onto the walls and furniture of its room round it, %; 0 = none (the default: measured 2026-10-18, a few levels on the walls for ~17 us at the cap; the game's own room light outweighs it) (live: loadLive)
   public static volatile boolean GOD_RAYS_BOUNCE_OFF; // (the bounce shader did not compile)
   public static final boolean GOD_RAYS_ROOF_EXACT = bool("godRaysRoofExact", false); // god rays: instead of the roof rule's "no light under a porch roof", the light comes in under the roof's edge as the sun's height allows (a low sun reaches in under the porch, a high one does not); off: the maintainer's rule (2026-10-04)
   public static final boolean GOD_RAYS_DOOR_WATCH = bool("godRaysDoorWatch", true); // god rays: the doors (open, curtain) and window curtains round the camera are checked every frame and a change rebuilds that chunk's light at once (42.21 draws doors per frame: a door toggle baked nothing and the shaft came with the 30 s refresh)
   public static final boolean GOD_RAYS_AP_CLIP = bool("godRaysApClip", true); // god rays: a light volume ends at the first wall or the edge of the building at every height of its aperture (one wall test at the aperture's middle let the upper part of a long evening shaft through the far wall onto the street)
   public static final boolean GOD_RAYS_AP_CULL = bool("godRaysApCull", true); // god rays: light volumes only in rooms the game shows (its building cut away, the player's level)
   public static final boolean GOD_RAYS_AP_DEPTH_TEST = bool("godRaysApDepthTest", true); // god rays: the light volumes' faces depth-tested against the scene (behind a roof or wall: never shaded)
   public static final boolean GOD_RAYS_FOG_FUSE = bool("godRaysFogFuse", true); // god rays: in the game's fog the haze's shade rides the fog pass's composite (the world composite's tap is skipped)
   public static final boolean GOD_RAYS_LOW_COMPUTE = bool("godRaysLowCompute", true); // god rays: the god ray buffer by a compute dispatch (no framebuffer switch) instead of a fragment pass
   public static final int GOD_RAYS_BUFFER_DIV = integer("godRaysBufferDiv", 4); // god rays: the god ray buffer the composite reads is 1/N of the view per axis (the haze and, with light volumes off, the rooms' light)
   public static final int GOD_RAYS_MARCH_SAMPLES = integer("godRaysMarchSamples", 8); // god rays, methods march / minmax / epipolar: samples a view column a frame
   public static final boolean GOD_RAYS_TEMPORAL = bool("godRaysTemporal", true); // god rays, methods march / epipolar: accumulate the jittered marches over frames (reprojected by the world column)
   public static final int GOD_RAYS_TEMPORAL_PCT = integer("godRaysTemporalPct", 12); // the new frame's weight in the accumulation, %
   public static final int GOD_RAYS_STEP_FRAMES = integer("godRaysStepFrames", 8); // god rays: a light step recomputes the volume in bands over this many frames (1 = at once); pans and changes always at once
   public static final int DEV_GOD_RAYS_ALTERNATE = integer("devGodRaysAlternate", 0); // dev: ms; god rays switch on and off every period (the screen pass's GPU time split by it)
   public static final boolean DEV_GOD_RAYS_TOUCH_DEPTH = bool("devGodRaysTouchDepth", false); // dev (cost attribution): the off phase of devGodRaysAlternateAll still reads one scene depth texel
   public static final int DEV_GOD_RAYS_SKIP = integer("devGodRaysSkip", 0); // dev (cost attribution): 1 no god ray buffer pass (the last one stays), 2 no composite tap, 4 no volume compute, 8 no fog shade, 16 light volumes read no depth, 32 light volume pass draws nothing, 64 light volumes blend plainly
   public static final int DEV_GOD_RAYS_DOOR_ALTERNATE = integer("devGodRaysDoorAlternate", 0); // dev: ms; the door features (leaf in the shader, the night spill) switch on and off every period (harness/godrays/doorab.py --alt door; devGodRaysTiming splits the passes .d1 / .d0)
   public static final boolean DEV_GOD_RAYS_BOUNCE_VIEW = bool("devGodRaysBounceView", false); // dev: the bounce boxes tinted by why a pixel takes no light (blue: out of reach or below the patch, red: another room) or takes it (green)
   public static final boolean DEV_GOD_RAYS_ALTERNATE_ALL = bool("devGodRaysAlternateAll", false); // dev: the alternation's off half skips every god ray pass (frame-time A/B within one run: harness/godrays/abframes.py)
   public static final boolean DEV_GOD_RAYS_TIMING = bool("devGodRaysTiming", false); // dev: GL timestamps around the volume updates and the screen pass (on / off), medians logged every 5 s
   public static final boolean DEV_GOD_RAYS_SOFT_VIEW = bool("devGodRaysSoftView", false); // dev: the light volumes show their soft cover (red: the mean along the view column, green: the hull's stretch)
   public static final int DEV_GOD_RAYS_AP_LOG = integer("devGodRaysApLog", 0); // dev: log every window / doorway the light volumes consider (side, light, cover) for the first N prism builds
   public static final int DEV_GOD_RAYS_VIEW = integer("devGodRaysView", 0); // dev: 1 the inscatter alone (x8), 2 the sun visibility at the surface, 3 the transmittance, 4 the room flag
   public static final String DEV_GOD_RAYS_DUMP_AT = string("devGodRaysDumpAt", ""); // dev: seconds after the world is up (comma list): colour, depth, occupancy and the frame state to ~/Zomboid/pzopt-godrays/ for harness/godrays/rig.py
   public static final float DEV_GOD_RAYS_HOUR_SPEED = Float.parseFloat(string("devGodRaysHourSpeed", "0")); // dev: game hours a real second the key light sweeps (with devSunHour; the worst case of the volume updates)
   public static final String DEV_SKY_DATE = string("devSkyDate", ""); // dev: YYYY-MM-DD for the sky whatever the game's date (a full-moon night)
   public static final String DEV_FAR_DUMP = string("devFarDump", "").trim(); // dev: "x,y,r": once, the far field's column tops (quarter levels, base 36) of the squares within r of x, y into the console
   public static final int DEV_SUN_VIEW = integer("devSunView", 0); // dev: 1 = the kept term is the sun term alone (with devAoView=1: the shadows as a grey image), 9 / 10 = the texel's x / 8, y / 8 in its chunk (chunk seams, harness/shadow-seams.py), 11 = the sun's visibility alone (no strength), 2 = the exterior mask, 3 = the attached (facing) term, 4 = which branch the sun term took (indoors 0, roof 0.2, clamped wall 0.4, grid wall 0.6, snapped plane 0.8, unsnapped 1, outdoor ones x (0.5 + 0.5 facing)), 5-7 = height / x / y offset, 8 = the far field (sunShadowFar) alone)
   public static final boolean PIXEL_LIGHT = bool("pixelLight", false); // per-pixel lighting (pzopt.PixelLight): the chunk textures bake unlit and the light is composed per pixel from the lattice of the native's corner colours; a light change never re-bakes a texture
   public static final String PPL_MODE = string("pplMode", "composite").toLowerCase(java.util.Locale.ROOT); // pixelLight: composite = the chunk composite shader lights each pixel (no extra pass); pass = a full-screen pass after it
   public static final boolean PPL_DISCARD_CLEAR = bool("pplDiscardClear", true); // pixelLight composite: empty chunk-texture texels (no colour, cleared depth) are discarded instead of blended (same picture)
   public static final boolean PPL_ANALYTIC = bool("pplAnalytic", true); // pixelLight: torches, headlights, lamps and fires drawn per pixel from their own shape (the native keeps deciding where they reach); off: the native per-square light only
   public static final boolean PPL_NORMALS = bool("pplNormals", true); // pixelLight: each dynamic light's share shaded by the surface's facing (normals from the depth; floors unchanged)
   public static final int PPL_WRAP_PCT = integer("pplWrapPct", 35); // pixelLight normals: wrap lighting, % (how far past 90 degrees a face still catches the light; softens the painted sprites' double shading)
   public static final boolean PPL_TORCH_VEHICLE_MIX = bool("pplTorchVehicleMix", true); // pixelLight: where a vehicle light outshines the torch on a square the native never added the torch, so nothing of it is taken out of the base (else the torch lit nothing in a car's beam, Discord 2026-10-04); where the torch outshines it, the vehicle light is put back
   public static final boolean PPL_CLIP_BASE = bool("pplClipBase", true); // pixelLight: a square the torch saturates gets the light it has without the torch from the ambient and its lamps (UnderTorch), not from the night ambient estimate (a street lamp's light vanished round the player: Discord 2026-10-04; black torch shadows by day: 2026-12-30)
   public static final boolean PPL_SHADOWS = bool("pplShadows", false); // pixelLight: the player's torch casts per-pixel shadows (pplShadowMode: map = a shadow map from the chunk textures' depth, read in the same frame; march = the old half-resolution mask marched in the scene depth, read by the next frame's composite reprojected)
   public static final int PPL_EASE_MS = integer("pplEaseMs", 0); // pixelLight (experimental, off: not yet verified in game): a chunk level's light change eases in over this many ms (the native hands vision and light changes over in batches: a lit / dark layout snapped in one frame, floor tiles flashing while turning, 2026-10-03); 0: at once. Global light events (flashes, dusk steps) stay instant; try 120
   public static final boolean PPL_TORCH_FADE = bool("pplTorchFade", false); // pixelLight (experimental, off: no measurable change in the tile-pop rig): a torch cross-fades in over the native's own fade where a square comes into view or into the beam (light / torch 0.5 -> 0.9) instead of switching on at 0.9: floor tiles flashed at the vision cone's edge while turning with a lantern (2026-10-03)
   public static final boolean PPL_SHADOW_DEPTH_TEST = bool("pplShadowDepthTest", true); // pixelLight shadows: a mask texel whose surface is not the pixel's (the previous frame showed another floor: the first frame after a floor change drew the old floor's torch shadows as streaks on the new floor's walls, 2026-09-26) is ignored
   public static final float PPL_SHADOW_SQUARES = integer("pplShadowSquares", 4); // pixelLight shadows: how far towards the light the march looks, squares
   public static final String PPL_SHADOW_MODE = string("pplShadowMode", "map").toLowerCase(java.util.Locale.ROOT); // pixelLight shadows (pzopt.TorchShadowMap, 2026-10-25; map the default since 2026-10-26, harness/torchshadow/LOG.md): march = the half-resolution screen-space mask of the previous frame (the old path); hiz = the same mask traced over a min-depth pyramid of the scene depth (pplShadowHizSquares reach); map = an omnidirectional depth map of the static world seen from the torch, built this frame from the chunk textures' own depth before the composite and read by it (no lag, occluders off screen and behind other chunks)
   public static final int PPL_SHADOW_MAP_RES = pow2Clamp(integer("pplShadowMapRes", 2048), 256, 4096); // pplShadowMode=map: texels across the octahedral map (the lower hemisphere fills its inner diamond)
   public static final String PPL_SHADOW_MAP_PARAM = string("pplShadowMapParam", "oct").toLowerCase(java.util.Locale.ROOT); // pplShadowMode=map: the sphere round the torch in the texture: oct (octahedral, N x N), dp (dual paraboloid, 2N x N), cube (a 3 x 2 cube atlas, 1.5N x N), planar (everything below the torch projected onto its floor, N x N over the range: a straight-down perspective map, uniform on the floor)
   public static final int PPL_SHADOW_MAP_CELL = Math.max(1, Math.min(8, integer("pplShadowMapCell", 2))); // pplShadowMode=map: chunk-texture texels per cell of the caster mesh
   public static final int PPL_SHADOW_MAP_CELLS_PER_SQUARE = Math.max(4, integer("pplShadowMapCellsPerSquare", 24)); // pplShadowMode=map: caster cells across a square (the cell grows with the chunk texture's resolution: zoomed in, 2-texel cells were 2.3 M a frame)
   public static final int PPL_SHADOW_BOX_GAP_PCT = Math.max(0, integer("pplShadowBoxGapPct", 4)); // pplShadowMode=map: a thick cell's box starts this many hundredths of a square behind its surface (the steps between a curved surface's cells shaded the surface: dotted posts)
   public static final int PPL_SHADOW_MAP_SQUARES = Math.max(2, integer("pplShadowMapSquares", 26)); // pplShadowMode=map: the map reaches as far as the torch lights, at most this many squares (past it the shadows fade out). 10 (+ 2) until 2026-12-17: shadows cut off on a circle 12 squares round the player, a hand torch lights 15, the longest item 25
   public static final boolean PPL_SHADOW_BEAM_CULL = bool("pplShadowBeamCull", true); // pplShadowMode=map: only what stands in the torch's beam casts into the map (what is beside it never shades a lit spot); a lantern takes every direction
   public static final String PPL_SHADOW_FILTER = string("pplShadowFilter", "soft").toLowerCase(java.util.Locale.ROOT); // pplShadowMode=map: hard (one texel) | pcf (bilinear 2x2) | pcss (contact-hardening: blocker search, then a filter as wide as the penumbra, 9 + 9 gathers) | soft (the same with 4 + 4 on a rotated grid) | evsm | msm (filtered moment maps)
   public static final int PPL_SHADOW_LENS_PCT = integer("pplShadowLensPct", 4); // pplShadowMode=map, pcss: the torch's lens radius, hundredths of a square (the penumbra's size)
   public static final int PPL_SHADOW_THICK_PCT = Math.max(0, integer("pplShadowThickPct", 50)); // pplShadowMode=map: each caster cell made a box this many hundredths of a square deep along the view at most (the chunk textures keep only front surfaces: a post lit from the side cast a sliver); 0 = the bare surface
   public static final String PPL_SHADOW_CELL_DRAW = string("pplShadowCellDraw", "faces").trim().toLowerCase(java.util.Locale.ROOT); // pplShadowMode=map, compute cells: how the records' boxes are drawn (default faces since 2026-12-21: -22 us on the hybrid map at the torch house, picture equal): instanced (an instance of 12 vertices a record), pull (one non-instanced draw, the vertices pulled by gl_VertexID), faces (one draw of a face list: each record's sheet and the faces of its closed box towards the torch)
   public static final boolean PPL_SHADOW_THICK_NEEDED = bool("pplShadowThickNeeded", true); // pplShadowMode=map, compute cells: a corner's thickness (up to 32 depth fetches) only for the corners of cells that cast (off the floor, in range and beam, not under the hybrid mesh), after a first pass over the tile; the same records (default on since 2026-12-21: -7..-12 us)
   public static final boolean PPL_SHADOW_THICK_AUTO = bool("pplShadowThickAuto", true); // pplShadowMode=map: a cell's depth = the narrower of its surface's runs across and up the screen (a post as deep as it is wide), at most pplShadowThickPct
   public static final boolean PPL_SHADOW_THICK_CORNER = bool("pplShadowThickCorner", true); // pplShadowMode=map: the auto thickness per cell corner (neighbouring cells share their back points: a curved surface's back has no steps), else per cell
   public static final boolean PPL_SHADOW_MAP_GS = bool("pplShadowMapGs", true); // pplShadowMode=map: the cells through a geometry shader (one point a cell, the floor and empty cells emit nothing), else instanced boxes (the cell's work once per box corner)
   public static final boolean PPL_SHADOW_MAP_COMPUTE = bool("pplShadowMapCompute", true); // pplShadowMode=map, GL 4.3: the cells classified by a compute pass (8 x 8 tiles, corners in shared memory) into a list of the casting ones, drawn by one indirect instanced draw; else the geometry-shader cells
   public static final boolean PPL_SHADOW_MAP_CACHE = bool("pplShadowMapCache", true); // pplShadowMode=map: the map kept while the torch, its casters and their bakes stay the same (standing still costs no build)
   public static final boolean PPL_SHADOW_MAP_OFFSCREEN = bool("pplShadowMapOffscreen", true); // pplShadowMode=map: chunks round the torch that are off the screen this frame cast too, from the textures they keep at this zoom
   public static final boolean PPL_SHADOW_SMOOTH = !"cells".equals(string("pplShadowSilhouette", "smooth").toLowerCase(java.util.Locale.ROOT)); // pplShadowMode=map, compute cells: smooth = edge cells cut as marching squares does (a slanted edge drew a staircase of cells), cells = whole cells
   public static final float PPL_SHADOW_HIZ_SQUARES = (float)Math.max(1, integer("pplShadowHizSquares", 8)); // pplShadowMode=hiz: the march's reach (squares) over the min-depth pyramid
   public static final int PPL_SHADOW_BIAS_PCT = integer("pplShadowBiasPct", 150); // pplShadowMode=map: the receiver moved along its normal by this many hundredths of a map texel (self-shadowing)
   public static final String DEV_PPL_SHADOW_DUMP_AT = string("devPplShadowDumpAt", ""); // dev: seconds after the world is up (comma list): the torch shadow map (pplShadowMode=map) as a PGM into the capture folder (Zomboid/pzopt-capture, moved into the run), with its torch and cells in the console
   public static final int PPL_SHADOW_TEMPORAL_PCT = Math.max(0, Math.min(95, integer("pplShadowTemporalPct", 0))); // pixelLight shadows, march / sss: the mask blended with the last frame's, reprojected onto the same surface, this % of history (temporal accumulation; 0 = off)
   public static final int PPL_SHADOW_MAX_STEPS = integer("pplShadowMaxSteps", 64); // pixelLight shadows: most march steps a pixel takes (the samples sit on a 1/8-square screen grid shared by every pixel, doubled past this count; the old fixed 16 cut pole shadows into stripes, 2026-09-30)
   public static final boolean PPL_TORCH_CAN_SEE = bool("pplTorchCanSee", true); // pixelLight: a handheld torch stays off every square the player cannot see (the native lists the torch there but a wall keeps it out; false: only where the square's own light is below the torch's, so a room lit by its own lamp took the torch through the wall, 2026-09-26)
   public static final boolean LAMP_IDS_APART = bool("lampIdsApart", true); // lamps and lit objects take their lighting ids from 1048576 up instead of 1 (LightingJNI): the native keeps one entry per id in a square's light list, so lamp 1 shared player 1's torch id and replaced it on every square it reached; pixelLight then took no torch out there and drew its own on top (a second, paler cone beside the beam, 2026-10-04). Handheld torches stay 1..4095, vehicle lights 4096 + vehicle x 10 + light, room lights 100000 + n
   public static final boolean PPL_OWN_LEVEL_LIGHTS = bool("pplOwnLevelLights", true); // pixelLight: torches, lamps, fires and vehicle lights light only their own level (false: one level up and down as well: a torch's glow on the ground below the player's floor, a lamp's colour on the walls of the floor above, 2026-09-26)
   public static final boolean PPL_TEXEL_POS = bool("pplTexelPos", true); // pixelLight: the torch's facing term takes its normal from the chunk-texture texel the pixel shows and its neighbours (false: screen derivatives, which moved with the camera's sub-pixel offset: the torch light blinked on walls while walking, 2026-09-25)
   public static final boolean PPL_TEXEL_HEIGHT = bool("pplTexelHeight", true); // pixelLight: a composited pixel's height (the level it takes its light from) comes from the chunk-texture texel it shows, its centre and its own depth (false: the pixel centre with the nearest texel's depth, which moved with the upscaler's sub-pixel jitter: flat roofs' tile-edge rows flipped to the level below every frame with DLSS, Spiffo's roof, 2026-09-27)
   public static final boolean PPL_FLOOR_SNAP = bool("pplFloorSnap", true); // pplTexelHeight: a flat floor within the level tolerance of a level is on it (its texels 2 rows above and below at the same height), so the tolerance's brighter-of-two-levels rule for wall tops never lights a roof with the room under it (Spiffo's roof, 2026-09-27)
   public static final boolean PPL_DEPTH_OPAQUE_ONLY = bool("pplDepthOpaqueOnly", true); // pixelLight: baked tiles write their depth only where the sprite is not fully transparent (stock's tileWithDepth writes it in the sprite's gaps too: a shelf's goods overlay stamped its box depth where the shelf shows through, and those texels took the light of a square up to one away, across the wall in the unlit garage: the Fossoil shelf goods shimmered dark, 2026-09-29)
   public static final boolean PPL_SEEN_EDGE = bool("pplSeenEdge", true); // pixelLight: a point just past a square's west / north edge across a wall, in a square the player has never seen (blacked out), takes the light of the seen square before the edge (an object flush against a wall has its depth box's face on the square's edge; the Fossoil shelf goods took the unlit garage's light behind the wall in a dark speckle that moved every frame, 2026-09-29)
   public static final boolean PPL_UNSEEN_AMBIENT = bool("pplUnseenAmbient", true); // pixelLight: a square the player has never seen bakes with its own light (black, as stock draws it) instead of white, a ForceAmbient sprite on it (roofs) with its tint alone, and the composite lights it with the ambient: stock's ambient-lit roofs of undiscovered buildings (drawn black before), and the joined roof tile stock draws per frame over its baked copy (an eave) no longer fights a black copy in the depth test (the eave flickered while walking, 2026-10-10)
   public static final boolean PPL_UNSEEN_BLEND = bool("pplUnseenBlend", true); // pixelLight + pplUnseenAmbient: a never-seen square takes the per-pixel light towards the corners it shares with seen squares (bilinear), over its own baked fade, instead of the ambient everywhere: no hard colour step along the explored area's edge where a light reaches it (the door light on the porch curb, 2026-10-31, art-edges); roofs keep the ambient. Off: the ambient on every never-seen pixel
   public static final boolean JOINED_ROOF_FRONT = bool("joinedRoofFront", true); // the joined roof tile stock draws per frame over its own baked copy (FBORenderCell.renderJoinedRoofTile in the translucent pass: an eave whose roof above is see-through) sits 5e-5 in front of it (stock adds its renderDepthAdjust in the bake only: per frame the two tied exactly): the two copies alternated row by row with the camera's sub-pixel steps, a shimmer wherever the bake adds a term the per-frame copy lacks (AO, sun shadows, relief, pixelLight; 2026-10-10)
   public static final boolean PPL_CUT_EDGE = bool("pplCutEdge", true); // pixelLight: pplSeenEdge also where the wall on that edge is cut away (stock's cutaway): what shows on the edge is then the room's furniture flush against the hidden wall, lit by the room, not by the square outside (a cut-open upper floor at dusk: the bathtub's front face took the dark roof square's light outside the house, a black slab, 2026-10-05)
   public static final boolean PPL_WALL_EDGE = bool("pplWallEdge", true); // pixelLight: a surface above the floor on the wall side of a square whose west / north edge has a wall (window, door frame, wall) never takes the light of the square behind that wall (the native shares its light across a window by day: every window tile's wall face took half the room's darker light, a full-height grey column, 2026-10-03); floors keep the blend
   public static final boolean PPL_JIGGLE = bool("pplJiggle", true); // pixelLight: the point a pixel is lit at takes the camera's jiggle fix into account (the game moves every chunk texture by fixJigglyModels on screen and in depth; without it the point lay up to a tenth of a square off, and a surface at a square's edge took its light from the square beside it every other frame while walking: the goods on the Fossoil shelves against the unlit garage wall went black and back, 2026-09-29)
   public static final int PPL_NORMAL_SPAN = Math.max(1, Math.min(4, integer("pplNormalSpan", 2))); // pplTexelPos: the texel normal's neighbours this many texels away (1: DEPTH16 rounding flipped the snapped plane texel by texel)
   public static final int PPL_NORMAL_SPAN_WIDE = Math.max(0, Math.min(8, integer("pplNormalSpanWide", 4))); // pplTexelPos: a texel normal that did not snap to a floor / wall plane tries neighbours this many texels away and keeps that one when it snaps (DEPTH16 rounding left a dark dot lattice on walls, Discord 2026-10-04); 0 = off
   public static final boolean PPL_EDGE_NORMAL = bool("pplEdgeNormal", true); // voxel lighting (and relief): the plane each chunk texture texel lies on, decided once after the bake by the votes of the texels around it and read in one fetch (pzopt.ReliefAux, a byte a texel, reliefAuxBudgetMb); false: from two neighbours per frame, where two flat faces meet a tie that the DEPTH16 rounding decided anew on every second row: dotted lines round doors, frames, furniture and along wall seams (Discord 2026-12-28)
   public static final boolean PPL_SMOOTH = bool("pplSmooth", true); // pixelLight: smoothstep weights between square centres (C1 light, no Mach bands; still one texture fetch)
   public static final String DEV_PPL_COST_AT = string("devPplCostAt", ""); // dev: t:mask,... seconds after the world is up: parts of the per-pixel shader off (1 lights, 2 edge path, 4 normals, 8 all but the position, 16 all, 32 the texture uploads, 64 the light via its uniform, 128 all the frame's GL work, 256 the stock chunk program, 512 the light-free variant everywhere, 1024 no pass in pass mode, 8192 two identical light-free programs alternating per draw), the composite timer names the mask
   public static final String DEV_PPL_ALTERNATE = string("devPplAlternate", ""); // dev: start,periodSec,maskA,maskB: from start the cost mask flips between A and B every period (256 = the unpatched stock chunk program on the same unlit bakes), the composite timer sums each mask apart: same-scene, drift-cancelling A/B
   public static final boolean DEV_PPL_TINT = bool("devPplTint", false); // dev: every chunk program tints its pixels (light-free green, torch red, lamps blue, torch + lamps / full yellow): which chunk textures took which program
   public static final boolean DEV_PPL_AIR_EMPTY_OLD = bool("devPplAirEmptyOld", false); // dev: pplAirFill before 2026-12-27: only missing squares borrow the light below, empty ones out of sight stay black (half a tree crown beside a building)
   public static final boolean PPL_WET_SPECULAR = bool("pplWetSpecular", true); // pixelLight: wet outdoor ground and walls glint in torch, headlight and lamp light while the rain wets them (and while they dry)
   public static final boolean PPL_POINT_LIGHTS = bool("pplPointLights", true); // per-pixel lighting: lamps and fires shaped per pixel (off: their light is the native's field, interpolated; the chunks they reach keep the light-free program)
   public static final int PPL_SPEC_PCT = integer("pplSpecPct", 60); // pixelLight: strength of the wet glints, %
   public static final boolean PPL_AIR_FILL = bool("pplAirFill", true); // pixelLight: a lattice level without a square at a column (air above the ground, beside a taller building, above the chunk's top) takes the top corners of the column's highest square below, kept up to the tallest neighbour's top; off: black (0) there, and levels above the chunk's top + 1 keep whatever the slot held before (tree crowns black or flickering)
   public static final boolean PPL_PACK_RING = bool("pplPackRing", true); // pixelLight: the lattice also holds the loaded chunks around the on-screen ones (their squares are reached by tree copies in on-screen textures and by the light's bilinear across the border); off: only the on-screen chunks, the rest reads whatever the slot held (a tree at the screen's edge black)
   public static final boolean PPL_VARIANTS = bool("pplVariants", true); // pixelLight: chunk textures no torch, headlight or lamp reaches are composited by a light-free variant of the shader (half the registers: twice the occupancy on RDNA iGPUs)
   public static final boolean RELIEF = bool("relief", false); // relief / "parallax textures" (pzopt.Relief): the art's fine relief (mortar, plank gaps, cobbles) as a height field from the chunk texture's colour, so moving light rakes it (with pixelLight: the torch, lamps, fires, headlights)
   public static final int RELIEF_DEPTH_PCT = Math.max(0, Math.min(400, integer("reliefDepthPct", 150))); // relief: how deep the art's grooves are, %
   public static final String RELIEF_HEIGHT = string("reliefHeight", "mix").trim().toLowerCase(java.util.Locale.ROOT); // relief: the height estimate from the colour: lum (brighter is higher), groove (off the local mean colour is a groove), mix
   public static final int RELIEF_SHADOW_STEPS = Math.max(0, Math.min(12, integer("reliefShadowSteps", 4))); // relief: self-shadowing, texels marched towards the light (0: none)
   public static final int RELIEF_SHADOW_PCT = Math.max(0, Math.min(100, integer("reliefShadowPct", 70))); // relief: how dark the art's own grooves fall in its shadow, %
   public static final int RELIEF_SNAP_PCT = Math.max(50, Math.min(99, integer("reliefSnapPct", 80))); // relief: a texel whose depth normal leans this close to a floor or wall plane (cosine, %) gets that plane's relief
   public static final int RELIEF_GMAX_PCT = Math.max(1, Math.min(1000, integer("reliefGmaxPct", 20))); // relief: the height slope (green per texel, %) at which the soft limit halves it (edges between sprites are not cliffs)
   public static final int RELIEF_SUN_PCT = Math.max(0, Math.min(200, integer("reliefSunPct", 100))); // relief: how much of the direct sun / moonlight the relief relights, % (0: the sun path off; needs sunShadows and cloudShadows, which give the texel's direct-sun share)
   public static final boolean RELIEF_AUX = bool("reliefAux", true); // relief: each chunk texture's relief encoded once after it bakes into a byte per texel (pzopt.ReliefAux), read once per composited fragment (false: derived from the colour and depth in the composite, with the self-shadow ray)
   public static final int RELIEF_AUX_BUDGET = Math.max(1, integer("reliefAuxBudget", 8)); // relief codes: chunk textures encoded a frame at most (on screen)
   public static final int RELIEF_AUX_BUDGET_MB = Math.max(16, integer("reliefAuxBudgetMb", 512)); // relief codes: VRAM above which the codes of textures not drawn for a second are freed (a code + the baked factor = 2 bytes a chunk-texture texel: ~2 MB a texture, ~120 textures at zoom 1 on a 5K screen)
   public static final String RELIEF_SUN_MODE = string("reliefSunMode", "bake").trim().toLowerCase(java.util.Locale.ROOT); // relief under the sun / moon: bake = into the chunk textures at bake time and on the key light's steps (no per-frame cost; needs ambient occlusion's chunk kernel: sunShadows), composite = per fragment in the composite (+86 us at 5K)
   public static final int RELIEF_STEP_BUDGET = Math.max(1, integer("reliefStepBudget", 4)); // relief baked: chunk textures on screen re-lit a frame when the key light steps
   public static final int RELIEF_TORCH_SHADOW_STEPS = Math.max(0, Math.min(8, integer("reliefTorchShadowSteps", 0))); // relief codes: the torch's / lamps' self-shadow ray on the codes, texels (0: none; the baked sun always has its own)
   public static final float RELIEF_MAX_ZOOM = Float.parseFloat(string("reliefMaxZoom", "1.75")); // relief: zoomed out this far or more no relief is baked or read (its detail is under half a pixel), and no codes held for it
   public static final boolean RELIEF_HORIZON = bool("reliefHorizon", false); // relief codes: the torch's / lamps' self-shadow from per-texel horizons (horizon mapping: tan of the relief's horizon along +u, -u, +v, -v, RGBA4 = 2 more bytes a texel, one fetch)
   public static final int RELIEF_HORIZON_STEPS = Math.max(1, Math.min(16, integer("reliefHorizonSteps", 6))); // relief horizons: texels searched along each direction
   public static final boolean RELIEF_OBJECTS = bool("reliefObjects", false); // relief: also on furniture and other objects (their sprites' painted shading reads as relief; off: floors and walls only)
   public static final int DEV_RELIEF_ALTERNATE = integer("devReliefAlternate", 0); // dev: relief on / off every N ms in one run (the same programs; GPU section "composite" split .rlon / .rloff with gpuSections=true)
   public static final int DEV_RELIEF_SKIP = integer("devReliefSkip", 0); // dev: sun relief cost probes, bits: 1 return after the direct-sun share fetch, 2 after the code fetch, 4 no share fetch (0.4)
   public static final boolean DEV_RELIEF_TIMING = bool("devReliefTiming", false); // dev: GPU time of the baked relief's passes (encode, factor, apply, keep) in the log every 300 bakes
   public static final boolean DEV_RELIEF_TRACE = bool("devReliefTrace", false); // dev: log the relief's re-bake requests with what the texture held at its last bake
   public static final int DEV_RELIEF_VIEW = integer("devReliefView", 0); // dev: 1 = every surface lit by a low light from the west (relief over flat), 2 = the relief normal, 3 = that factor alone (grey), 4 = the self-shadow, 5 = the height (pixelLight's composite; needs relief=true)
   public static final int DEV_PPL_VIEW = integer("devPplView", 0); // dev: 1 = the light alone, 2 = the unlit surfaces, 3 = the owner squares as a checkerboard, 4 = the reconstructed normals, 13 = the reconstructed height (red below 0, green z / 6, blue its fraction), 14 = its offset from the nearest level (grey: 0.5 on it, +-0.039 levels), 15 = the level read (red the wall path, green the level, blue lifted by the tolerance), 16 = the lit point unshaded (red fract x, green fract y, blue (x mod 4) * 4 + y mod 4 over 16)
   public static final int DEV_PPL_PROBE = integer("devPplProbe", 0); // dev: per frame, the squares within this many of the player on its level: how many of their native corners / light / vision bits and packed lattice values changed and how many came back to the value of two frames before (A-B-A), one log line (pzopt.PixelLight), the stairs wall flicker rig
   public static final String DEV_SQUARE_TRACE = string("devSquareTrace", ""); // dev: x,y,z[;x,y,z...]: per frame, each listed square's objects with their render layer (baked / per-frame translucent), alphas, whether the chunk baked, the light (pzopt.SquareTrace; the Fossoil shelf blink, 2026-09-29)
   public static final int DEV_SQUARE_TRACE_AT = integer("devSquareTraceAt", 0); // devSquareTrace: seconds after the first world frame before logging
   public static final int DEV_SQUARE_TRACE_FRAMES = integer("devSquareTraceFrames", 600); // devSquareTrace: frames logged
   public static final boolean DEV_PPL_TRACE = bool("devPplTrace", false); // dev: one log line per frame of pixelLight's lattice packs and camera mapping inputs (pzopt.PixelLight), for lining frames up with a devCapture sequence
   public static final int DEV_PPL_EDGE_LOG = integer("devPplEdgeLog", 0); // dev: pplShadowCasters mesh / hybrid logs, at its first 3 cover tables, every edge within N squares of the torch on its level as the occupancy and the game see it (flags, door, open, roof rule)
   public static final int DEV_GOD_RAYS_RAW_CUT_ALTERNATE = integer("devGodRaysRawCutAlternate", 0); // dev: devGodRaysRawCut off / on in turns of N ms, every occupancy slot rebuilt at each switch (within-run A/B; the console logs each switch with its epoch_ms)
   public static final boolean DEV_GOD_RAYS_RAW_CUT = bool("devGodRaysRawCut", false); // dev: GodRays.edgeType's rule before 2026-12-21: a square's cut flag alone makes a wall, so a WallSE corner post closes the open edges of its square (A/B of the fix; god rays, voxel light and the torch's mesh casters read the same occupancy)
   public static final int DEV_PPL_COVER_CYCLE = integer("devPplCoverCycle", 0); // dev: pplShadowCasters=hybrid lets the cover test skip, in turns of N ms: everything, walls only, window / door bands only, ceilings only, nothing (the console logs the first turn's epoch_ms)
   public static final boolean DEV_PPL_TIMING = bool("devPplTiming", false); // dev: GPU time of the pixel-light pass and the lattice uploads in the log every 1000 frames
   public static final String DEV_PPL_TOGGLE_AT = string("devPplToggleAt", ""); // dev: seconds after the world is up at which pixelLight flips on / off (every texture re-baked), for A/Bs of one scene in one run
   public static final String DEV_CAPTURE = string("devCapture", ""); // dev: start,seconds,fps,scalePct: the presented frames read back to ~/Zomboid/pzopt-capture/ (pzopt.FrameCapture), a recorder-free video rig
   public static final String DEV_PPL_DUMP_AT = string("devPplDumpAt", ""); // dev: seconds after the world is up at which the per-square lighting, the light sources and the scene depth + colour go to ~/Zomboid/pzopt-ppl/ (pzopt.PixelLight)
   // voxel lighting (pzopt.VoxelLight, 2026-10-18): the static lights (lamps, room lights), the sky and one bounce traced through
   // the god rays' voxel occupancy into a world-anchored light volume, lit per pixel by pixelLight's chunk composite
   public static final boolean VOXEL_LIGHT = bool("voxelLight", false); // voxel lighting on (needs pixelLight; applies at the next launch)
   public static final int VOXEL_LIGHT_SQUARES = pow2Clamp(integer("voxelLightSquares", 256), 64, 256); // squares per side of the light volume round the camera (power of two, within the occupancy's 256)
   public static final int VOXEL_LIGHT_RES = Math.max(1, Math.min(4, integer("voxelLightRes", 2))); // light volume texels per square across (1, 2 or 4)
   public static final int VOXEL_LIGHT_LEVEL_RES = Math.max(1, Math.min(4, integer("voxelLightLevelRes", 2))); // light volume texels per level of height
   public static final int VOXEL_LIGHT_BRICKS = Math.max(8, integer("voxelLightBricksPerFrame", 256)); // light volume bricks (4 x 4 squares x 1 level) traced a frame at most, nearest first
   public static final int VOXEL_LIGHT_STRENGTH_PCT = integer("voxelLightStrengthPct", 100); // the traced lamps' and room lights' brightness, % of the native's
   public static final String VOXEL_LIGHT_COMBINE = string("voxelLightCombine", "max"); // how lights add up at a point: max (the native's), hue (summed, scaled back under 1 keeping the colour), screen (1 - (1 - a)(1 - b)), add
   public static final boolean VOXEL_LIGHT_SKY = bool("voxelLightSky", true); // the ambient from the open sky, flooded through windows and doorways into rooms (replaces the native's indoor darkening)
   public static final String VOXEL_LIGHT_SKY_METHOD = string("voxelLightSkyMethod", "flood"); // the sky term: flood (open columns flooded through openings) or cones (17 rays a cell through the occupancy, the flood softening them)
   public static final int VOXEL_LIGHT_SKY_DECAY_PCT = integer("voxelLightSkyDecayPct", 72); // sky flood: what is left of the sky light a square further from the open sky, %
   public static final int VOXEL_LIGHT_SKY_FLOOR_PCT = integer("voxelLightSkyFloorPct", 50); // sky flood: the least ambient a room keeps, % of the outdoor ambient (stock lights a room in sight at the full ambient; 20 until 2026-10-22: a deep room by day a fifth of stock, Discord report; in the menu since)
   public static final boolean VOXEL_LIGHT_FOG_OF_WAR = bool("voxelLightFogOfWar", true); // the voxel light x each square's darkMulti (stock's fog of war: 1 in sight, dimmer out of view, 0 never seen; the native's light is 0 there, lamps included); off, everything behind the player was drawn lit (2026-10-23)
   public static final boolean VOXEL_LIGHT_AMBIENT_STRICT = bool("voxelLightAmbientStrict", true); // the outdoor ambient estimated from the outdoor squares in sight that no lamp lights, by the native's own values (off: every explored square, those out of sight at the darkness floor too: with darknessFloorPct on, the outside flickered seen from a room at night; 2026-12-23)
   public static final boolean DEV_AMBIENT_TRACE = bool("devAmbientTrace", false); // dev: a console line whenever the outdoor ambient of the voxel light changes, with what it was estimated from (PixelLight.ambientTrace)
   public static final boolean VOXEL_LIGHT_AMBIENT_MODEL = bool("voxelLightAmbientModel", true); // the sky's outdoor ambient from the game's ambient x colour mods (scaled to the last seen outdoor squares) when no outdoor square was seen lately (off: the last seen value, unknown = no sky light: rooms black by day after loading inside; 2026-10-22)
   public static final boolean VOXEL_LIGHT_AMBIENT_ADD = bool("voxelLightAmbientAdd", false); // the lamps add to the sky's ambient (off: the brighter of the two, as the native)
   public static final boolean VOXEL_LIGHT_BOUNCE = bool("voxelLightBounce", true); // one bounce: the traced light's reflection, flooded through the occupancy (warm spill from lit windows, fill near lamp pools)
   public static final int VOXEL_LIGHT_BOUNCE_PCT = integer("voxelLightBouncePct", 15); // one bounce: the surfaces' albedo, %
   public static final String VOXEL_LIGHT_BOUNCE_METHOD = string("voxelLightBounceMethod", "flood"); // the bounce: flood (the brightest neighbour, non-directional) or cube (six directional fluxes propagated: a wall facing the lit area takes more)
   public static final int VOXEL_LIGHT_CUBE_GAIN_PCT = integer("voxelLightCubeGainPct", 100); // cube: the directional bounce's strength, %
   public static final int VOXEL_LIGHT_BOUNCE_DECAY_PCT = integer("voxelLightBounceDecayPct", 60); // one bounce: what is left a square further, %
   public static final int VOXEL_LIGHT_PROP_ITERS = Math.max(1, integer("voxelLightPropIters", 4)); // flood iterations a frame while the flood has not settled
   public static final int VOXEL_LIGHT_GLASS_PCT = integer("voxelLightGlassPct", 85); // light through a window pane, %
   public static final int VOXEL_LIGHT_FENCE_PCT = integer("voxelLightFencePct", 80); // light through a see-through fence (bars, chain link), %
   public static final int VOXEL_LIGHT_CROWN_PCT = integer("voxelLightCrownPct", 100); // how much tree crowns stop light, %
   public static final int VOXEL_LIGHT_WRAP_PCT = integer("voxelLightWrapPct", 35); // facing to the light: wrap, % (as pplWrapPct)
   public static final String VOXEL_LIGHT_NORMAL = string("voxelLightNormal", "texel"); // the surface normal for the facing: texel (pplTexelPos's), screen (derivatives), none (no facing)
   public static final int DEV_VOXEL_LIGHT_VIEW = integer("devVoxelLightView", 0); // dev (with devPplView != 0 for the dev variant): 1 the traced light, 2 the sky term, 3 the bounce, 4 validity, 5 the facing, 6 the voxel light alone (no native), 7 native vs voxel split screen
   public static final String DEV_VOXEL_LIGHT_VIEW_LIST = string("devVoxelLightViewList", "0,1,2,3,4,5,6,7"); // dev: the views devVoxelLightViewCycle steps through
   public static final int DEV_VOXEL_LIGHT_VIEW_CYCLE = integer("devVoxelLightViewCycle", 0); // dev: every N ms the next dev view (0..7, logged with its epoch; needs devPplView != 0, e.g. 99, for the dev programs)
   public static final boolean DEV_VOXEL_LIGHT_TORCH_LOG = bool("devVoxelLightTorchLog", false); // dev: every torch retrace to the console (epoch ms, position, height, level, the share of its map in shadow; reads the map back)
   public static final String DEV_VOXEL_LIGHT_PROBE = string("devVoxelLightProbe", ""); // dev: x0,y0,x1,y1,z: every 5 s the lights reaching that box and each square's room / roof / occupancy word to the console
   public static final String DEV_VOXEL_LIGHT_DUMP_AT = string("devVoxelLightDumpAt", ""); // dev: seconds after the first voxel frame at which the light volumes are read back to ~/Zomboid/pzopt-voxel/ (A, C as float32, + the frame's mapping)
   public static final String VOXEL_LIGHT_MIXED = string("voxelLightMixed", "off"); // cache, measured and off (2026-10-31, art-ao): mark (a light block whose depth samples span surfaces > 0.45 squares apart is weighed 1/20 in the composite's read, a point on a W / N wall's line lit in the face's room): the dark scallops under cut wall tops come out lighter but 1-px contour lines appear where the read's one-fetch / four-tap paths meet; the scallops themselves follow the volume's resolution (smaller at voxelLightRes=4), not the cache
   public static final int DEV_VOXEL_MIXED_ALTERNATE = integer("devVoxelMixedAlternate", 0); // dev: every N ms voxelLightMixed and off in turn (every layer relit at each switch, logged with its epoch), for same-run captures
   public static final boolean VOXEL_LIGHT_WALL_TOP = bool("voxelLightWallTop", true); // cache (2026-10-31, art-voxel): a light block at the very bottom of a level on a wall line of the level below is that wall's top, lit from the level below (the upper storey's light spread dark blue-grey scallops under every wall top)
   public static final boolean VOXEL_LIGHT_CACHE_MATCH = bool("voxelLightCacheMatch", true); // cache (2026-10-31, art-vx2): a light block whose read reaches a surface another light reaches (another level, a quarter level up or down, behind a wall: a cut wall's cap over the room behind or the storey above, a counter's top over the floor; RELIGHT_CS "clean") is marked, and a footprint holding one is lit by the volume per pixel (the reference) instead of the blocks' bilinear read (blobs under the cut wall tops, smudges on the counters); composite at 5K +11 to +47 us over no marks by run (per pixel everywhere +62 to +156)
   public static final String VOXEL_LIGHT_APPLY = string("voxelLightApply", "pixel"); // how the composite reads it: pixel (the volume per pixel; default since 2026-12-15, issues #110 / #121: the cache's blocks showed as stair-stepped blotches on walls and dark dashes on flat roofs), cache (a light layer per chunk texture, 144 MB, relit by compute when it or the volume changes: one fetch a pixel)
   public static final int VOXEL_LIGHT_CACHE_LAYERS = Math.max(64, integer("voxelLightCacheLayers", 1536)); // cache: light layers (one a chunk texture on screen)
   public static final int VOXEL_LIGHT_CACHE_W = Math.max(32, integer("voxelLightCacheW", 128)); // cache: a layer's texels across (a chunk texture is ~1024-1500 px wide)
   public static final int VOXEL_LIGHT_CACHE_H = Math.max(32, integer("voxelLightCacheH", 96)); // cache: a layer's texels down (a chunk texture is 1024 px tall)
   public static final String VOXEL_LIGHT_PENDING = string("voxelLightPending", "native"); // cache: a chunk texture whose layer is not lit yet (new on screen, a frame or two): native (the native's light, free) or pixel (the volume per pixel, ~+130 us at 5K while any is)
   public static final int VOXEL_LIGHT_RELIGHTS_BAKED = Math.max(1, integer("voxelLightRelightsBaked", 8)); // cache: of those, layers relit only because their chunk re-baked (turning near cut walls re-bakes many)
   public static final int VOXEL_LIGHT_RELIGHTS = Math.max(1, integer("voxelLightRelightsPerFrame", 32)); // cache: layers relit a frame at most (new ones first)
   public static final boolean VOXEL_LIGHT_TORCH_SHADOWS = bool("voxelLightTorchShadows", true); // carried torches cast shadows: a visibility map round each traced through the occupancy every frame it moves (walls, fences, floors, crowns)
   public static final boolean VOXEL_LIGHT_SKIP = bool("voxelLightSkip", true); // traces cross 4 x 4 square blocks with nothing in them in one step (a coarse occupancy)
   public static final String VOXEL_LIGHT_DIRECT = string("voxelLightDirect", "dda"); // the direct light's visibility: dda (each texel marches to each lamp) or maps (a 64 x 64 octahedral visibility map per lamp, marched from the lamp; texels look it up)
   public static final int VOXEL_LIGHT_GATHER_FRAMES = Math.max(1, integer("voxelLightGatherFrames", 10)); // the light list is read every N frames (and when the window moves)
   public static final boolean DEV_VOXEL_LIGHT_TIMING = bool("devVoxelLightTiming", false); // dev: GPU time of the light volume's passes in the log every 5 s
   public static final int DEV_VOXEL_LIGHT_ALTERNATE = integer("devVoxelLightAlternate", 0); // dev: every N ms voxel lighting flips on / off (its passes and the composite term), for within-run frame-time A/Bs
   public static final boolean DEV_VOXEL_LIGHT_FULL = bool("devVoxelLightFull", false); // dev: every brick traced again every frame (the brute-force cost reference)
   public static final boolean DEV_SSR_TIMING = bool("devSsrTiming", false); // dev: GPU time of the water pass in the log every 600 frames, apart for reflections on / off (devSsrAlternate)
   public static final String HORDE_BATCH = string("hordeBatch", "exact"); // exact by default since 2026-10-14 (maintainer): the 3D zombies' model draws in batches on the render thread (pzopt.HordeBatch): one program, a draw record + bone palette per draw in storage buffers, one attribute push / pop per run; off | exact (a run ends at anything drawn between two zombies: the stock order) | defer (the moving pass's zombies drawn at its end, stock order among them); GL 4.3, stock elsewhere
   public static final String HORDE_BATCH_UPLOAD = string("hordeBatchUpload", "mapped"); // hordeBatch's records: mapped (persistent coherent buffers, GL 4.4, four frames in turn behind fences) | subdata (glBufferSubData per run)
   public static final String HORDE_BATCH_VAO = string("hordeBatchVao", "format"); // format by default since 2026-10-14 (maintainer); hordeBatch's vertex array objects: mesh (one per mesh, made at its first draw: ~1 ms wait each on the threaded driver) | format (one per vertex layout, GL 4.3 attribute format, the mesh's buffers bound per draw; horde round 2)
   public static final int HORDE_BATCH_UNITS = integer("hordeBatchUnits", 16); // 16 by default since 2026-10-14 (maintainer); horde round 2: hordeBatch draws a run's character textures from up to N (<= 16) texture units bound once a chunk (pzopt_hordeu programs, the record's unit picks the sampler) instead of one bind before every draw; 0 = off
   public static final String HORDE_BATCH_ORDER = string("hordeBatchOrder", "window"); // window by default since 2026-10-14 (maintainer); horde round 2, with hordeBatch=exact and atlasBatch: stock (a run ends at anything between two zombies) | window (the 3D zombies and the atlas quads between two other commands drawn as two groups, the first-come kind first, a quad or zombie joining only when its screen rectangle overlaps no earlier one of the other kind it would jump over: the same pixels; pzopt.HordeBatch)
   public static final float HORDE_ORDER_BOX_XZ = integer("hordeOrderBoxXZPct", 120) / 100.0F; // hordeBatchOrder=window: a 3D zombie's bounds, half width in model units (x and z; the model is 1.5 tiles a unit)
   public static final float HORDE_ORDER_BOX_Y0 = integer("hordeOrderBoxY0Pct", -60) / 100.0F; // its bottom (model units, y up)
   public static final float HORDE_ORDER_BOX_Y1 = integer("hordeOrderBoxY1Pct", 240) / 100.0F; // its top
   public static final int DEV_HORDE_ORDER_CHECK = integer("devHordeOrderCheck", 0); // dev: every N-th hordeBatchOrder=window window with both groups drawn both ways (groups, then the saved framebuffer put back and every zombie / quad in the stock order) and the framebuffers compared; "horde order:" console line
   public static final boolean ATLAS_BATCH = bool("atlasBatch", true); // on by default since 2026-10-14 (maintainer); horde round 2: the flat atlas zombies' quads (DeadBodyAtlas$BodyTextureDepthDrawer) of the moving pass drawn in runs, stock order and state per quad (pzopt.AtlasBatch); needs hordeBatch's pass markers (hordeBatch != off), GL 4.3
   public static final int DEV_ATLAS_CHECK = integer("devAtlasCheck", 0); // dev: every N-th atlasBatch run of two or more quads drawn both ways (batch, then the saved framebuffer put back and the stock draws) and the framebuffers compared; "atlas batch:" console line
   public static final int DEV_HORDE_CHECK = integer("devHordeCheck", 0); // dev: every N-th frame each hordeBatch run is drawn both ways (batch, then the saved framebuffer put back and the stock draws) and the framebuffers compared; "horde batch:" console line
   public static final boolean DEV_HORDE_CHECK_VARIANTS = bool("devHordeCheckVariants", false); // dev: devHordeCheck's check frames rotate variants of the batch (0 plain, 1 a run per character, 4 every character from the opening state, 8 no palette sharing) to bisect a mismatch
   public static final String DEV_HORDE_MODES = string("devHordeModes", ""); // dev: mode digits cycled per frame over the character model draws of the moving pass, GPU section moving.m<d> (pzopt.HordeDraw: 0 stock, 1 no mesh draw call, 2 palette twice, 3 an extra attrib push / pop, 4 no character draw, 5 hordeBatch=exact, 6 hordeBatch=defer)
   public static final int DEV_HORDE_STATE_DUMP = integer("devHordeStateDump", 0); // dev: at most every N ms per path, the GL state and the Java GL caches read right before and after one hordeBatch flush and one stock zombie draw; the console line "horde state:" lists the keys each path changed (pzopt.HordeStateDump; glGet waits for the driver: never for timing)
   public static final boolean DEV_HORDE_LOG = bool("devHordeLog", false); // dev: pzopt-horde.out, per frame the character draws of the moving pass (characters, mesh draws, indices, palette floats, render-thread ns)
   public static final int DEV_MOVING_PROF = integer("devMovingProf", 0); // dev: pzopt-movingprof.out, the moving pass split per command / sprite texture / drawer class on the render thread (CPU every frame, GPU timestamps at each category change every N-th frame; pzopt.MovingProf, harness/movingprof.py)
   public static final int DEV_SSR_ALTERNATE = integer("devSsrAlternate", 0); // dev: the reflections flip on / off every N ms (same-run A/B of their cost)
   public static final boolean DEV_SSR_BARRIER_OFF = bool("devSsrBarrierOff", false); // dev: devSsrAlternate's off frames still issue the texture barrier
   public static final int DEV_SSR_SKIP = integer("devSsrSkip", 0); // dev: cost probes, bits: 1 no moving-object scatter, 2 no water resolve (strength 0), 4 no barriers before the water, 8 no composite scatter
   public static final boolean DEV_SSR_NO_STENCIL = bool("devSsrNoStencil", false); // dev: the moving-object scatter takes every pixel of the object's depth band again instead of the pixels the models drew (stencil): the 2026-10-01 puddle flicker beside broken glass while walking
   public static final int DEV_SSR_FLOW_ALTERNATE = integer("devSsrFlowAlternate", 0); // dev: reflectionsFlow flips on / off every N ms (same-run A/B of its cost; devSsrTiming then splits the water pass by it)
   public static final int DEV_SSR_FLOW_DEBUG = integer("devSsrFlowDebug", 0); // dev: reflectionsFlow probes, bits: 1 the long waves do not pick another key, 2 a key miss there does not break the image, 4 the source shift is not turned over
   public static final int DEV_SSR_VIEW = integer("devSsrView", 0); // dev: 1 = water and puddles show the reflection term alone, 2 = the water shows reflectionsFlow's inputs (red: current speed, green: waviness, blue: the long waves)
   public static final boolean DEV_SSR_NO_PATCH = bool("devSsrNoPatch", false); // dev: the shaders stay stock (cost of the patched programs with the reflections off)
   public static final boolean DEV_SSR_TRACE = bool("devSsrTrace", false); // dev: one log line per frame of the reflection scatter (map uploads with their water bits, chunk textures near water, composite draws with the scatter on, water draws, render-thread replays) with epoch ms, to line up with a devCapture
   public static final String DEV_SSR_DUMP_AT = string("devSsrDumpAt", ""); // dev: seconds after the world is up at which the world colour + depth before and after the puddles and the water go to ~/Zomboid/pzopt-ssr/ (pzopt.Ssr)
   public static final boolean DEV_HDR_WINDOW_FAIL = bool("devHdrWindowFail", false); // dev: the first HDR (Wayland, FP16) window is destroyed as if glfwCreateWindow had failed, to exercise Display's X11 fallback (hybrid NVIDIA laptops, 2026-10-17)
   public static final boolean DEV_HDR_FRAME_LOG = bool("devHdrFrameLog", false); // dev: one line per HDR world composite into ~/Zomboid/pzopt-hdrframe.out (epoch ms, the bloom / light / aux / glint state and the sun keys the composite reads; the flip one-frame-dark hunt, 2026-10-02)
   public static final String DEV_AO_ALTERNATE = string("devAoAlternate", ""); // dev: start,periodSec,maskA,maskB,...: the chunk AO's dev bits in turn, each change re-bakes every texture (ChunkAo.DEV_*: 1 AO view, 2 class view, 4 AO off, 8 facing view, 16.. kernel variants), logged with its epoch
   public static final String DEV_AO_DEFINES = string("devAoDefines", ""); // dev: preprocessor names (comma separated) defined in the chunk AO / sun kernel, e.g. TREE_NO_CLASS, TREE_NO_SKIP, TREE_NO_SUNPATH, TREE_NO_SKY (in-game ablation of the tree terms)
   public static final String DEV_AO_DUMP_CHUNK = string("devAoDumpChunk", ""); // dev: "wx,wy/wx,wy/...[:N]": the first N (8) chunk AO computes of those chunks (chunk coordinates, any level) dumped like devAoDumpTree's into ~/Zomboid/pzopt-chunkao/<k>/
   public static final int DEV_AO_DUMP_TREE = integer("devAoDumpTree", 0); // dev: the first N chunk AO computes with a tree in reach (sunShadowTrees) or in the chunk are dumped like devAoDumpFrame's into ~/Zomboid/pzopt-chunkao/<k>/ (plus raw4: AO, depth, sun, and the source depths + uniforms for harness/trees/tree_rig.py)
   public static final int DEV_AO_DUMP_FRAME = integer("devAoDumpFrame", 0); // dev: on this AO frame the scene depth + colour go to ~/Zomboid/pzopt-ao-*.bin
   public static final boolean DEV_AO_NO_MIPS = bool("devAoNoMips", false); // dev: a deferred chunk AO does not rebuild the texture's mipmaps (cost probe)
   public static final String DEV_AO_TRACE = string("devAoTrace", ""); // dev: chunks wx,wy;wx,wy (or all) whose every bake (dirty flags, the AO decision) and deferred compute is logged (the gate AO report, 2026-10-11)
   public static final boolean DEV_AO_TIMING = bool("devAoTiming", false); // dev: GPU time of each AO stage in the log every 1000 frames
   public static final int DEV_AO_VARIANT = integer("devAoVariant", 0); // dev: cost probes, 1 = the AO stage reads one depth texel, 2 = none
   public static final int DEV_AO_VIEW = integer("devAoView", 0); // dev: 1 = the scene shows the AO term alone, 2 = the reconstructed normals
   public static final boolean HDR = bool("hdr", false); // HDR output (pzopt.Hdr): FP16 window on Wayland tagged with the output's HDR image description, world highlights expanded, UI at the desktop's white
   public static final boolean HDR_AUTO = bool("hdrAuto", true); // HDR output whenever the screen is HDR (Linux: a Wayland output in HDR mode; macOS: an EDR display), even with hdr=false; hdr=true forces it
   public static final String HDR_ENCODE = string("hdrEncode", "auto").toLowerCase(java.util.Locale.ROOT); // on: ext_linear description + encode pass at the swap (standard, exact roll-off); off: no description, the compositor's own SDR decode shows the FP16 values above 1.0 (KWin; ~0.3 ms a frame cheaper at 4K); auto: off on KDE Plasma, on elsewhere
   public static volatile boolean SSR; // screen-space reflections of the scene in the water and the puddles (pzopt.Ssr)
   public static volatile int SSR_STRENGTH_PCT; // how strongly the water mirrors the scene, % (a deep river at the camera's angle reflects ~6 % physically)
   public static volatile boolean OCCLUDED_OUTLINES; // occluded zombie outlines (pzopt.OccludedOutline, PR #48): the parts of a seen zombie that scenery hides get a contour (live)
   public static volatile boolean RAGDOLL_JOINTS; // pzopt.RagdollJoints: the ragdoll joint table fitted to the skeleton instead of the game's, whose axes are a quarter turn off the bodies (live)
   public static volatile boolean RAGDOLL_SOLID; // pzopt.RagdollSolid: a ragdoll starts clear of the walls and fences beside it, a hit too strong for one body part is spread over the body, so limbs do not end up inside walls and cars (live)
   public static volatile boolean HIT_BRAKING_FIX; // pzopt.HitBraking: a character touching a car brakes it at most 60 times a second instead of once per game update, which brakes harder the higher the frame rate (live)
   public static volatile boolean PHYSICS_ORIGIN_NEAR; // pzopt.PhysicsOrigin: the physics library's zero point beside the player instead of 64,000 squares away, where positions only resolve 8 mm and ragdolls twitch (next world load)
   public static volatile boolean RAGDOLL_FORCE; // pzopt.RagdollForce: a shot pushes a ragdoll with the momentum of every bullet or pellet that hit it, instead of one push from the game's table (live)
   public static volatile int RAGDOLL_FORCE_PCT; // ragdollForce: its strength, % of the built-in scale (live)
   public static volatile boolean RAGDOLL_SETTLE; // pzopt.RagdollTension: a dead zombie's ragdoll ends as soon as its body lies still, instead of after the game's timers, so it can be looted (live)
   public static volatile boolean RAGDOLL_MUSCLES; // pzopt.RagdollTension: the joints of a ragdoll get muscle tone before every physics step (soft ends of their range, a fading pull to the neutral posture), a shot also throws the limbs it did not hit (live)
   public static volatile boolean RAGDOLL_STAIRS; // pzopt.RagdollStairs: a zombie knocked down or killed on stairs falls as a ragdoll (stock: only shots and explosions do), loses its footing and tumbles; brings the fitted joints for every ragdoll, the muscles for those on stairs (live)
   public static volatile int RAGDOLL_SHOVE_FORCE_PCT = 100; // ragdollMelee: how hard a shove pushes the body it fells, % (the push at the blow, or the stumble's motion the ragdoll carries on with) (live)
   public static volatile int RAGDOLL_MELEE_FORCE_PCT = 100; // ragdollMelee: how hard a weapon's blow pushes the body it fells, % (as above) (live)
   public static volatile boolean RAGDOLL_MELEE_AT_BLOW; // ragdollMelee: the ragdoll takes the zombie at the blow itself, shoves and the stumble before the fall included (the first ragdollMelee, 2026-12-17); off: the game's tumble plays first and the ragdoll takes over for the fall (live)
   public static volatile boolean RAGDOLL_MELEE; // pzopt.RagdollMelee: a zombie a melee blow or a shove knocks down or kills falls as a ragdoll pushed with the blow's momentum (stock: one of a few clips); brings the fitted joints for every ragdoll, the muscles for those it fells; damage, knock-downs and the time on the ground stay the game's (live)
   public static volatile boolean RAGDOLL_DRAG; // pzopt.RagdollDrag: the corpse a player drags hangs from their hands as a ragdoll (fitted joints, muscle tone) instead of playing the drag clip; the grapple, its states and places stay the game's (live)
   public static volatile boolean RAGDOLL_LIMBS; // pzopt.RagdollLimbs: a blow too strong for one part tears it off a dead zombie's ragdoll (shotgun close up, explosions, fast cars, heavy blades); body, corpse and the limb on the ground are drawn apart out of the game's own models (live)
   public static volatile int RAGDOLL_LIMBS_PCT = 100; // how much a limb takes before it comes off, % of LimbCut.STRENGTH; lower = more often (live)
   public static volatile boolean RAGDOLL_HALVES; // with ragdollLimbs: a whole shotgun shell into the chest or belly up close, or a blast at its feet, cuts a zombie in two at the waist (the library's pelvis-spine joint let go) (live)
   public static volatile boolean RAGDOLL_MOMENTUM; // pzopt.RagdollRun: a zombie's ragdoll goes on with the speed the zombie ran at, so a sprinter falls forward; the game starts every ragdoll at rest (live)
   public static volatile int RAGDOLL_MOMENTUM_PCT = 100; // ragdollMomentum: how much of that speed, % (live)
   public static volatile boolean RAGDOLL_PILE; // pzopt.RagdollPile: ragdolls land on other ragdolls and on corpses instead of falling through them, and lie there as corpses (the library keeps them apart from each other by its collision groups) (live)
   public static volatile boolean CAR_OCCUPANT_REALTIME; // car glass, carOccupant=impostor: the people inside are drawn again every frame (their pose, light and the car's turn as they are now; under simRateHz every simulation step) instead of when the pose moves, carOccupantMinHz..carOccupantHz times a second (live)
   public static volatile boolean OCCLUDED_OUTLINE_IGNORE_PLANTS; // occluded outlines: grass and bushes in front of a zombie (nothing solid) do not outline its legs (live)
   public static volatile int OCCLUDED_OUTLINE_WIDTH; // occluded outlines: contour width in render pixels, 1..4 (live)
   public static volatile int OCCLUDED_OUTLINE_OPACITY; // occluded outlines: opacity in daylight, % (live)
   public static volatile String OCCLUDED_OUTLINE_COLOUR; // occluded outlines: RGB hex (live)
   public static volatile boolean RIPPLES; // puddle ripples (pzopt.Ripples): footsteps and wheels ring the puddles they cross (the shader patch only when on at launch; off is live)
   public static volatile String RIPPLES_MODE; // puddle ripples: how the rings are found and evaluated: alu (default) | tiled | loop | field | sim | world (live; docs/findings-puddle-ripples-2026-10-10.md)
   public static volatile int RIPPLES_STRENGTH_PCT; // puddle ripples: how far the rings tilt the puddle's surface (live)
   public static volatile boolean RIPPLES_VEHICLES;
   public static volatile int RIPPLES_PER_SEC; // puddle ripples: footstep rings a second at most (a horde: each step passes with budget / rate; your own always) (live) // puddle ripples: the wheels of moving vehicles ring the puddles too (live)
   public static volatile String RIPPLES_RAIN; // puddle ripples: the raindrops' rings on puddles and wet ground: stock (the game's) | none | cells | texture | flipbook | field | sim (live; docs/findings-rain-wakes-2026-10-11.md)
   public static volatile String RIPPLES_WAKE; // puddle ripples: what a car leaves in the puddles: rings (a wheel ring every few squares) | trail | kelvin | particles | sim (live; docs/findings-rain-wakes-2026-10-11.md)
   public static volatile int RIPPLES_RAIN_PCT; // puddle ripples: the raindrops' rings, how strongly they tilt the surface (live)
   // ground tracks (2026-10-24, pzopt.GroundTracks, the "Ground and grass" Visuals): ruts, footprints, worn paths that persist and fade
   public static volatile String GROUND_TRACKS_LOOK; // groundTracksLook: bake (drawn into the chunk textures, 0 a frame) | composite (drawn over the picture each frame where tracks are)
   public static volatile String GROUND_TRACKS_WATER; // groundTracksWater: auto (puddles when ripples patched the puddle program, else bake) | bake (murky water drawn with the look) | puddles (the game's puddle pass fills the ruts, with ripples on) | off
   public static volatile boolean GROUND_TRACKS_POM; // groundTracksPom: relief offset sampling along the fixed view ray (the near wall of a rut hides its floor)
   public static volatile int GROUND_TRACKS_SHADOW_STEPS; // groundTracksShadowSteps: the self-shadow march toward the key light (0 off)
   public static volatile boolean GROUND_TRACKS_AO; // groundTracksAo: the cavity term in ruts
   public static volatile int GROUND_TRACKS_STRENGTH_PCT; // groundTracksStrengthPct: how deep everything presses (100)
   public static volatile int GROUND_TRACKS_REBAKE_MS; // groundTracksRebakeMs: a chunk being stamped re-bakes at most this often (bake look)
   public static volatile int GROUND_TRACKS_REBAKES_PER_SEC; // groundTracksRebakesPerSec: the stamping's chunk re-bakes a second at most (a horde over many chunks stretches the per-chunk interval instead; 0 no cap)
   public static volatile int GROUND_TRACKS_DECAY_MINUTES; // groundTracksDecayMinutes: game minutes between decay passes
   public static volatile boolean GROUND_TRACKS_VEHICLES, GROUND_TRACKS_FEET, GROUND_TRACKS_BODIES; // the stamp sources
   public static volatile int GROUND_TRACKS_FEET_PCT; // groundTracksFeetPct: how many footprints: prints a distance walked, % (100: one each 0.42 squares walking, 0.7 running), people, zombies, animals; a crawler's drag mark is that much fainter / stronger
   public static volatile int GROUND_TRACKS_VEHICLES_PCT; // groundTracksVehiclesPct: how strongly a wheel marks the ground, % (depth, edges, wear), under groundTracksStrengthPct
   // groundTracksOnGrassPct ... OnSnowPct: how strong tracks look on that kind of ground, % of the look (0 not drawn), applied when they are drawn: those already there follow (GroundStrength)
   public static volatile int GROUND_TRACKS_ON_GRASS_PCT, GROUND_TRACKS_ON_DIRT_PCT, GROUND_TRACKS_ON_SAND_PCT, GROUND_TRACKS_ON_GRAVEL_PCT, GROUND_TRACKS_ON_SNOW_PCT;
   public static volatile boolean GROUND_TRACKS_REALTIME; // groundTracksRealtime: what was stamped since a chunk's last bake drawn over the picture each frame, so tracks show at once; the bake stays the store
   public static volatile boolean GROUND_TRACKS_GRASS; // groundTracksGrass: the game's grass objects (erosion grass, overlays) fade and go to straw where trodden
   public static volatile int DEV_GROUND_TRACKS_VIEW; // devGroundTracksView: 1 the height field drawn as colour (blue ruts, red berms); 9 the realtime draw's pixels (red: changed since the bake, blue: tested, alike)
   public static volatile int DEV_GROUND_TRACKS_TIME_SCALE; // devGroundTracksTimeScale: the decay runs this many times faster than the game clock (the recovery in seconds)
   public static volatile int DEV_GROUND_TRACKS_WET_PCT; // devGroundTracksWetPct: the ground's wetness pinned (0..100; -1 = from the rain)
   public static volatile int DEV_GROUND_TRACKS_COMP_BIAS_PCT; // devGroundTracksCompBiasPct: the composite look's diamond, hundredths of a square of x + y toward the camera (the depth test against the floor)
   public static volatile boolean DEV_GROUND_TRACKS_SNOW_ROADS; // devGroundTracksSnowRoads: false = the old rule, no tracks in the snow on roads, pavement and other built floors (the A/B of 2026-12-23)
   public static volatile boolean DEV_GROUND_TRACKS_GRAVEL; // devGroundTracksGravel: the worn-ground tint on gravel worked out from the gravel tiles' own colour instead of the dark dirt's, which turns a worn gravel path blue (on since 2026-12-24, the maintainer's choice; false = the old tint)
   public static volatile int DEV_GROUND_TRACKS_RIG_SECONDS; // devGroundTracksRigSeconds: the look rig stamps for this many seconds, then stops (0: all the run)
   public static volatile int DEV_GROUND_TRACKS_RIG; // devGroundTracksRig: 1 a scripted scene round the player (a car pass with a skid, three walkers, a body, a drag), the look rig
   public static volatile boolean DEV_GROUND_TRACKS_LOG; // devGroundTracksLog: a stats line every 600 frames
   public static volatile boolean DEV_GROUND_MOVERS_SYNC; // devGroundMoversSync: the characters' footprint gather on the game thread again (A/B of GroundMovers' worker)
   public static final int DEV_RAIN_SCALE_PCT = integer("devRainScalePct", 40); // dev: a raindrop's ring against a footstep's (% in space; time sqrt of it); read at launch
   public static final int DEV_RAIN_AMP_PCT = integer("devRainAmpPct", 150); // dev: a raindrop's slope against a footstep's (%); read at launch
   public static final int DEV_RAIN_LIT_PCT = integer("devRainLitPct", 120); // dev: how much a rain ring's / wake's slope brightens / darkens the puddle's final colour (%); read at launch
   public static final String DEV_RAIN_MODES = string("devRainModes", ""); // dev: with devRipplesAlternate, the raindrop modes cycled (GPU section puddles.rain_<mode>), "stock|none|cells"
   public static final String DEV_WAKE_MODES = string("devWakeModes", "");
   public static final boolean DEV_WAKE_NO_DRAW = bool("devWakeNoDraw", false); // dev: the wake passes run (stamps, uploads, gates) but the puddles draw no wake: what the pixels cost
   public static volatile boolean DEV_WAKE_STAMP_CPU = bool("devWakeStampCpu", false); // dev: trail / kelvin: the slabs rasterised on the game thread into a mirror of the trail map and uploaded (no compute pass), instead of a compute dispatch a slab // dev: with devRipplesAlternate, the wake modes cycled (GPU section puddles.wake_<mode>), "rings|trail"
   public static final int DEV_RIPPLES_ALTERNATE = integer("devRipplesAlternate", 0); // dev: ms per phase, cycling off and each devRipplesModes mode (GPU section puddles.off / puddles.<mode>)
   public static final String DEV_RIPPLES_MODES = string("devRipplesModes", ""); // dev: the modes devRipplesAlternate cycles, "loop|tiled" (empty: ripplesMode)
   public static final boolean DEV_RIPPLES_VIEW = bool("devRipplesView", false); // dev: the puddles paint the ring slope (red / green right / down, blue up), every puddle square
   public static final boolean DEV_RIPPLES_WORLD_STAGE = bool("devRipplesWorldStage", false); // dev: world mode lists a young ring with its 0.6 s reach, widened later (measured dearer)
   public static final boolean DEV_RIPPLES_HOOK_TIMING = bool("devRipplesHookTiming", false); // dev: time the zombie hook (System.nanoTime a call: dearer than the hook itself)
   public static final boolean DEV_RIPPLES_BIN_INLINE = bool("devRipplesBinInline", false); // dev: tiled / field bin on the game thread (the A/B of the binning worker)
   public static final int DEV_RIPPLES_STRESS = integer("devRipplesStress", 0); // dev: N walkers round the player ringing every square they step on (a fixed load to measure)
   public static volatile boolean BLOOD_WET; // wet blood (pzopt.BloodWet): fresh floor splats reflect the scene (with reflections on) and catch the sun and the lamps (a GGX sheen; with HDR output, glints above white) until they dry (live)
   public static volatile int BLOOD_WET_MINUTES; // wet blood: game minutes a splat stays wet (drying from its edges in) (live)
   public static volatile int BLOOD_REFLECT_PCT; // wet blood: strength of the reflection in the film, % of the water's Fresnel (live)
   public static volatile int BLOOD_SHEEN_PCT; // wet blood: strength of the SDR sun / lamp sheen, % (live)
   public static volatile int BLOOD_GLINT_PCT; // wet blood: strength of the HDR glints, % (live)
   public static volatile boolean SSR_FLOW; // reflections follow the water: displaced along its flow, as wavy as the water (pzopt.Ssr)
   public static volatile int SSR_FLOW_PCT; // how much the waviness and the current add to the reflection's displacement, %
   public static volatile boolean SSR_PUDDLES; // reflections in the puddles too (once they are big enough to reflect)
   public static final String SSR_MODE = string("ssrMode", "ppr"); // reflections: ppr = pixel-projected (the chunk composite writes each surface into the pixel it mirrors to; the water reads one texel), march = a ray march up the column in the water shader
   public static final int SSR_REACH_PCT = integer("ssrReachPct", 150); // reflections: the reflection fades out between half and all of this height above the water, % of a level
   public static final int SSR_STRIDE = integer("ssrStride", 8); // reflections: px between the march's depth taps up the column
   public static final int SSR_STEPS = integer("ssrSteps", 48); // reflections: taps before the ray gives up (reach = stride x steps px)
   public static final int SSR_REFINE = integer("ssrRefine", 3); // reflections: binary refinements between the last miss and the hit
   public static final int SSR_THICKNESS_PCT = integer("ssrThicknessPct", 150); // reflections: how far behind a surface the ray may pass and still count it as hit, % of a square
   public static final int SSR_DISTORT_PCT = integer("ssrDistortPct", 100); // reflections: how far the waves displace the reflected image
   public static final boolean MIRRORS = bool("mirrors", false); // wall mirrors and windows reflect the room / street in front of them, characters and cars as their real mirrored models (pzopt.Mirrors; next launch)
   public static final boolean MIRRORS_WINDOWS = bool("mirrorsWindows", true); // mirrors: windows reflect too (false: wall mirrors only)
   public static final boolean MIRRORS_WALL_MIRRORS = bool("mirrorsWallMirrors", true); // mirrors: wall mirrors reflect too (mirror tiles, mirrored cabinets and dressers, the gym's mirror props); false = windows / glass props only, the mirror tiles bake and draw as stock (Discord request 2026-10-09: windows without mirrors)
   public static final int MIRRORS_WINDOW_PCT = integer("mirrorsWindowPct", 30); // mirrors: how much of a window pane is its reflection, %
   public static final int MIRRORS_MIRROR_PCT = integer("mirrorsMirrorPct", 90); // mirrors: how much of a mirror's glass is its reflection, % (silvered glass: ~90)
   public static final boolean MIRRORS_MODELS = bool("mirrorsModels", true); // mirrors: characters and vehicles in front of a reflector drawn once more through the mirror plane (their real other side); false = only what the camera sees
   public static final String MIRRORS_STATIC = string("mirrorsStatic", "pass"); // mirrors: the room / street in the reflection. pass = marched once before the characters draw (the static world alone), late = marched by the composite in the finished frame (the characters' camera side in it), off = models only
   public static final int MIRRORS_STEPS = integer("mirrorsSteps", 32); // mirrors: most depth taps along a reflected ray (then 4 refinements)
   public static final int MIRRORS_STEP_PX = integer("mirrorsStepPx", 10); // mirrors: px between the taps (fewer taps on short rays)
   public static final int MIRRORS_STAND_IN_PCT = integer("mirrorsStandInPct", 50); // mirrors: how strongly a stand-in shows, %: the floor guessed where a ray's landing is hidden from the camera (behind a table, a bathtub) is drawn at this share of a real hit's strength, the glass's own look under the rest
   public static final int MIRRORS_CUTAWAY_HOLD_MS = Math.max(0, integer("mirrorsCutawayHoldMs", 750)); // mirrors: a wall carrying a mirror changes its cutaway at most once per this many ms and comes back only after it has not been wanted cut for twice that (stock's own 750 ms cutaway lock, which the fboRenderChunk path skips; the first cut applies at once): at a room corner the cut flag flips every 0.1-0.7 s while the player walks and the wall with its reflection popped in and out (flip save, upstairs bathroom, 2026-10-06); 0 = stock
   public static final boolean MIRRORS_DRAWN_CUT = bool("mirrorsDrawnCut", true); // mirrors: a map wall mirror reflects by the cutaway its wall was last drawn (baked) with, not the live flag the bake follows frames later (the reflection popped off / on ahead of the wall at a corner, flip 2026-10-05); false = the live flag
   public static final boolean MIRRORS_GEOMETRY = bool("mirrorsGeometry", true); // mirrors: a wall mirror's room is rebuilt behind the glass from the game's own tiles (the floor, the furniture drawn with the sprite of its turned facing, so the side the camera never sees, the far wall in the mirror wall's paint), each texel at its depth-map distance; where the frame cannot show what a ray meets (the bathtub's far side, the floor behind it) this stands in instead of a guess
   public static final int MIRRORS_REACH = integer("mirrorsReach", 8); // mirrors: the longest reflected ray, squares
   public static final int MIRRORS_THICKNESS_PCT = integer("mirrorsThicknessPct", 80); // mirrors: how far behind a surface the ray may pass and still hit it, % of a unit of iso depth (x + y + 2z); 80 matched an analytic ray cast best (harness/mirrors/march_sim.py: 1.5 -> 22 % of the pixels wrong, 0.8 -> 5.5 %)
   public static final int MIRRORS_STATIC_REUSE = integer("mirrorsStaticReuse", 30); // mirrors: a pane's static reflection (kept in its own atlas tile: the ortho camera's reflected rays do not move with a pan) is marched again every this many frames, staggered; at once when the pane is new or more of it came on screen (0: every pane every frame)
   public static final boolean MIRRORS_WINDOW_HALF_RES = bool("mirrorsWindowHalfRes", true); // mirrors: a window's static reflection marched for one pixel in each 2x2 block (a quarter of the rays; the pane's tint and the weak reflection hide it), mirrors at every pixel
   public static final int MIRRORS_MODEL_REUSE = integer("mirrorsModelReuse", 3); // mirrors: while the camera and every mirrored model stand still (position, facing, plane), the model layer is kept up to this many frames (the idle animation at a half / third of the rate); 0 or 1: drawn every frame
   public static final int MIRRORS_REFRESH_BUDGET = integer("mirrorsRefreshBudget", 8); // mirrors: most panes re-marched for age in one frame (every 4th frame; new panes and ones coming on screen do not count)
   public static final int MIRRORS_MODEL_RANGE = integer("mirrorsModelRange", 14); // mirrors: characters / vehicles farther than this from the camera's centre (squares) are not mirrored
   public static final int MIRRORS_STATIC_EVERY = integer("mirrorsStaticEvery", 4); // mirrors: the static pass runs at most every this many frames (its fixed cost, the frame made readable, ~20 us at 5K, is paid once for every pane due): a pane new on screen waits as long for its reflection
   public static final boolean MIRRORS_VISIBILITY = bool("mirrorsVisibility", true); // mirrors: the composite counts each pane's visible pixels (read back a few frames later, never waited for); a pane hidden under a roof or behind a building is neither marched nor mirrors anyone
   public static final int MIRRORS_VIEW_LATERAL_PCT = integer("mirrorsViewLateralPct", 0); // mirrors: where a person d squares in front of a mirror shows along it, % of the game camera's true reflection (100: d squares to the side, off a small mirror; 0: straight in front of where they stand, as one sees oneself)
   public static final int MIRRORS_VIEW_DROP_PCT = integer("mirrorsViewDropPct", 50); // mirrors: how much higher a person d squares in front of a mirror shows, % of the camera's true reflection (100: d / 3 levels higher; 0: at their own height, eye level, below the game's high-hung medicine cabinets; 50: the head in a medicine cabinet from the sink)
   public static final int MIRRORS_MODEL_HZ = integer("mirrorsModelHz", 120); // mirrors: the mirrored models are redrawn at most this many times a second (0: every frame); at 240 fps every other frame
   public static final boolean MIRRORS_COMPOSITE_ONCE = bool("mirrorsCompositeOnce", true); // mirrors: one composite after every level's translucent objects instead of one per level (a level's pass costs ~5-9 us fixed; a higher level's translucent object over a lower pane would get the reflection drawn over it)
   public static final boolean MIRRORS_STATIC_FBO = bool("mirrorsStaticFbo", false); // mirrors: the static pass renders the panes' tiles into the atlas framebuffer (tile space) instead of storing into the atlas images (the GL 4.1 path, macOS core, always; elsewhere an A/B)
   public static final boolean MIRRORS_PROPS = bool("mirrorsProps", true); // mirrors: props reflect too (pzopt.Props: glass doors, store-front panes and railings, shower screens, display counters, glass-door fridges, the glass table, screens, the gym's mirrors, steel counters / sinks / appliances, toilets); each glass texel's plane from the game's own depth maps
   public static final String MIRRORS_PROP_CLASSES = string("mirrorsPropClasses", "all"); // mirrors: which prop classes reflect, comma-separated: glass, screen, mirror, steel, ceramic (all = every one)
   public static final int MIRRORS_PROP_GLASS_PCT = integer("mirrorsPropGlassPct", 25); // mirrors: how much of a glass prop's pane (doors, counters, cases, railings) is its reflection, %
   public static final int MIRRORS_PROP_SCREEN_PCT = integer("mirrorsPropScreenPct", 30); // mirrors: how much of a switched-off screen is its reflection, %
   public static final int MIRRORS_PROP_STEEL_PCT = integer("mirrorsPropSteelPct", 45); // mirrors: how much of a steel / chrome surface is its reflection, %
   public static final int MIRRORS_PROP_CERAMIC_PCT = integer("mirrorsPropCeramicPct", 25); // mirrors: how much of glazed ceramic (toilets, sinks) is its reflection, %
   public static final String MIRRORS_PROP_GLOSS = string("mirrorsPropGloss", "mip"); // mirrors: glossy props (steel, ceramic): blur = the reflection blurred over a disc growing with the hit distance (contact hardening, 8 taps), mip = one tap into a mip chain of the reflection atlas at the blur's width (rebuilt after a pass that marched a glossy prop), bake = mirrorsPropGlossRays jittered rays averaged at the static pass (the composite reads one tap), off = mirror-sharp
   public static final int MIRRORS_PROP_GLOSS_RAYS = integer("mirrorsPropGlossRays", 4); // mirrors: mirrorsPropGloss=bake: rays a glossy prop's texel marches at the static pass (jittered round the mirror direction by its roughness, averaged)
   public static final int MIRRORS_PROP_GLOSS_ACCUM_PCT = integer("mirrorsPropGlossAccumPct", 34); // mirrors: mirrorsPropGloss=bake: a refresh's rays blend into the texel's history at this weight (the jitter turns each refresh; the tiles do not move with the camera, no reprojection), 0 = no history
   public static final int MIRRORS_PROP_STEEL_ROUGH_PCT = integer("mirrorsPropSteelRoughPct", 90); // mirrors: steel's blur, % of the hit distance (the disc's radius)
   public static final int MIRRORS_PROP_CERAMIC_ROUGH_PCT = integer("mirrorsPropCeramicRoughPct", 40); // mirrors: glazed ceramic's blur, % of the hit distance
   public static final boolean MIRRORS_PBO_UPLOAD = bool("mirrorsPboUpload", true); // mirrors: the per-pane data rows go up through a persistently mapped unpack buffer (a client-memory texture upload made Mesa's threaded GL wait for its driver thread: ~290 us a composite on the flip)
   public static final boolean MIRRORS_PROP_TOP_MODELS = bool("mirrorsPropTopModels", true); // mirrors: characters and vehicles behind a glass / steel top (counter, table) are mirrored in it too (another plane of the model pass)
   public static final boolean MIRRORS_FLAT_ROWS = bool("mirrorsFlatRows", true); // mirrors: each pane's data rows fetched once per vertex and passed to the fragments flat (false: every fragment fetches them)
   public static final int MIRRORS_GLASS_MODEL_HZ = integer("mirrorsGlassModelHz", 60); // mirrors: with no silvered mirror on screen (windows, glass props, screens and steel reflect at 12-35 %) the mirrored people are redrawn at most this many times a second (0: mirrorsModelHz)
   public static final boolean MIRRORS_PROP_DEPTH_WRITE = bool("mirrorsPropDepthWrite", true); // mirrors: the props' composite hands each texel's surface depth to the hardware depth test (gl_FragDepth) instead of reading the frame's depth as a texture (which made AMD / Mesa decompress the whole depth buffer: ~210 us a frame on the flip)
   public static final boolean MIRRORS_MODEL_SHARE = bool("mirrorsModelShare", true); // mirrors: a character / vehicle mirrored in several windows / prop panes of one orientation is drawn once and copied to each plane at its offset (a true reflection only moves between parallel planes); false = a draw per plane
   public static final boolean MIRRORS_PROP_TIGHT_QUADS = bool("mirrorsPropTightQuads", true); // mirrors: a prop's quad cut down to its reflective texels' box (the composite and the march run over the glass alone)
   public static final int MIRRORS_GLASS_MODEL_SCALE_PCT = integer("mirrorsGlassModelScalePct", 50); // mirrors: with no silvered mirror on screen the mirrored people / cars are drawn at this % of the resolution (a quarter of the pixels at 50; the reflections are 12-35 % strong)
   public static final int MIRRORS_PROP_STATIC_REUSE = integer("mirrorsPropStaticReuse", 240); // mirrors: a prop's static reflection is marched again every this many frames (staggered; at once when new or more of it came on screen)
   public static final int MIRRORS_STATIC_BUDGET_PCT = integer("mirrorsStaticBudgetPct", 3); // mirrors: most pane px marched in one static pass, % of the viewport's px (the rest wait for the next pass frames; 0: no cap)
   public static final boolean MIRRORS_PROP_SKY = bool("mirrorsPropSky", true); // mirrors: an outdoor prop's top (glass table, counter) shows the sky where its ray finds nothing, and the sun when it stands in the top's mirror direction (north-west, 30 degrees up)
   public static final int MIRRORS_PROP_MIN_PX = integer("mirrorsPropMinPx", 600); // mirrors: a prop whose reflective box covers fewer px than this on screen (zoomed out) is neither marched nor composited
   public static final boolean MIRRORS_PROP_MIRROR_AS_MIRROR = bool("mirrorsPropMirrorAsMirror", true); // mirrors: the gym's wall mirrors (props without IsMirror) are treated as mirror tiles: the room rebuilt behind the glass (mirrorsGeometry), people placed as in a mirror (mirrorsView*)
   public static final boolean MIRRORS_PROP_CONSERVATIVE_DEPTH = bool("mirrorsPropConservativeDepth", true); // mirrors: the props' composite quads stand at their square's nearest depth and declare their written depth never nearer (layout(depth_greater)): the hardware keeps its early depth test though each texel writes its own depth
   public static final boolean MIRRORS_HIZ = bool("mirrorsHiZ", false); // mirrors: the static march skips 16 x 16 px blocks where the whole scene stands behind the ray (a block-max of the frame's iso depth built at each static pass)
   public static final boolean MIRRORS_PROP_METAL_BLEND = bool("mirrorsPropMetalBlend", true); // mirrors: steel, ceramic and screens show only the people and cars mirrored in them, as a modulation of their own colour; the static scene stays out (mirrored by a vertical face in the iso view the floor continues the floor beside the prop: blended over, it read as see-through)
   public static final boolean MIRRORS_PROP_DEPTH = bool("mirrorsPropDepth", true); // mirrors: opaque reflective props (screens, steel, ceramic, opaque glass) drawn per frame write their depth as their baked selves did (the translucent pass writes none: a glass table's reflection behind a television was drawn over it)
   public static final int MIRRORS_PROP_REACH = integer("mirrorsPropReach", 6); // mirrors: the longest reflected ray from a prop's top (table, counter), squares
   public static final int MIRRORS_MAX_MODELS = integer("mirrorsMaxModels", 24); // mirrors: most mirrored model draws a frame (nearest first)
   public static final int DEV_MIRRORS_ALTERNATE = integer("devMirrorsAlternate", 0); // dev: mirrors on / off every N ms in one run (GPU sections mirrors.* tagged .mon / .moff)
   public static final int DEV_MIRRORS_VIEW = integer("devMirrorsView", 0); // dev: 1 the reflection alone at full strength, 2 the glass mask (red) and the static hit (green), 3 the hit distance, 4 the model layer alone, 5 how each static ray ended (green floor shortcut, blue marched hit, magenta a marched hit under the pane's own floor, yellow hidden floor landing (the floor seen last stands in), orange the same with the landing pixel, red reach fallback, cyan the room geometry), 6 the room geometry alone (its colour where it has a texel), 7 the raw model layer over every reflector quad, 8 the raw top layer (people mirrored in tops) the same, tinted red, 9 the mirrored people over the glass: green shown, red hidden by something in front, blue none
   public static final int DEV_MIRRORS_RECTS_EVERY = integer("devMirrorsRectsEvery", 120); // dev (devMirrorsLog): the composite's reflector rects (window px, with each one's square and epoch_ms) logged 3 frames in every N (1: every frame)
   public static final int DEV_MIRRORS_VIEW_TOGGLE_MS = integer("devMirrorsViewToggleMs", 0); // dev: devMirrorsView only every other N ms (the two --shot-at captures 2 s apart: N = 2000 shows the view in one and the picture in the other)
   public static final String DEV_MIRRORS_CYCLE = string("devMirrorsCycle", ""); // dev: with devMirrorsAlternate, one entry per period in turn: "off" (mirrors off) or a devMirrorsSkip mask, e.g. off,0,1,2,4 (GPU sections tagged .c<index>)
   public static final int DEV_MIRRORS_SKIP = integer("devMirrorsSkip", 0); // dev: bits 1 no static pass, 2 no model pass, 4 no composite, 8 the composite reads nothing (constant colour), 16 no floor-first shortcut, 32 the static pass stores a constant (no march), 64 the static pass without its texture barrier, 32768 the old no-hit stand-in (the ray end one level under the floor, before 2026-10-04), 65536 a hidden floor landing takes the landing pixel instead of the last floor seen, 131072 no room geometry (mirrorsGeometry off for that moment), 262144 the march starts at the glass (before 2026-10-04 afternoon: the first taps hit the mirror itself, glass-coloured speckle zoomed in), 524288 the room geometry reads its tiles' depth maps the old, wrong way round (far floor halves too near: the reflected player's legs cut), 1048576 people in mirrors placed by the camera's true reflection (mirrorsViewLateralPct / mirrorsViewDropPct 100), 2097152 mirrorsViewDropPct 100 alone, 4194304 people mirrored by every pane in front of them whatever its room (one plane per wall line), 8388608 panes the player never saw reflect, 16777216 the room geometry lit from the per-frame light cache (stale or white for squares not drawn that frame), 33554432 every pane re-marched by age instead of when its room changed (the old ways, before 2026-10-08), 67108864 a mirrored person hidden wherever the static ray hit something nearer (the camera's slanted ray, not the person's own line of sight: before 2026-10-09), 134217728 a full static atlas starts over in the middle of a pass (before 2026-10-10), 268435456 the room geometry's furniture neither wins over a marched hit nor hides the mirrored people (before 2026-10-10), 536870912 a mirrored person drawn for one plane under the union of every plane's panes (a window's copy on the mirror beside it, before 2026-10-12), 1073741824 prop mirrors (the gym's panels) are furniture in each other's room geometry and a tile's overlays (trim, wallpaper) sit at its own distance in the room geometry (before 2026-10-16)
   public static final int DEV_MIRRORS_SKIP2 = integer("devMirrorsSkip2", 0); // dev: more of devMirrorsSkip (its 31 bits are taken): 1 a marched hit nearer than the room geometry by more than its 0.25-square tolerance wins over it (the thickness test's copy of the gym rack beside the geometry's, before 2026-10-16), 2 a full-length mirror places its people at mirrorsViewDropPct too (the head over the glass's top edge, before 2026-10-16), 4 a mirror whose room is closed to the camera (its near walls up: the player left) still lets marched hits that agree with the room geometry win (a see-through glass with a stair-stepped edge, before 2026-10-16), 8 the room geometry leaves a corner wall out entirely (no straight half across the plane: a mirror by the room's corner had no side wall in its room, before 2026-10-16), 16 a prop mirror (the gym's panels) is re-marched on the prop age refresh only, not when its room changes (before 2026-10-16)
   public static final int DEV_MIRRORS_PROP_SKIP = integer("devMirrorsPropSkip", 0); // dev: the reflective props (mirrorsProps): bits 1 props not captured (no prop reflection; still drawn per frame), 2 prop quads not cut to their reflective box, 4 data rows uploaded from client memory (the old upload), 8 no prop composite, 16 mirrored models at full resolution (mirrorsGlassModelScalePct off), 32 mirrorsModelShare off
   public static final int DEV_MIRRORS_TOP_Y_PCT = integer("mirrorsTopModelYPct", 72); // mirrors: a character's mirror in a prop's top, moved down by this /100 model-frame units: the character model's frame stands 0.72 units (its -0.48 x 1.5 offset) off its feet, the image came out 0.31 levels too high without it (layer readback, prop-top9 / -10)
   public static final int DEV_MIRRORS_TOP_Y_VEHICLE_PCT = integer("mirrorsTopModelYVehiclePct", 0); // mirrors: the same for vehicles (their frame has no such offset)
   public static final int DEV_MIRRORS_TOP_TEST = integer("devMirrorsTopTest", 0); // dev: the props' top pass of the model layer: 1 without its scissor, 2 without its depth test and face culling
   public static final boolean DEV_MIRRORS_LOG = bool("devMirrorsLog", false); // dev: the reflectors and planes of every 300th frame logged
   public static final boolean CAR_GLASS = bool("carGlass", false); // car windows reflect the sky, the sun, the lamps and the ground around them and show the cabin behind them (pzopt.CarGlass; the vehicle shaders are patched at launch)
   public static final boolean CAR_GLASS_SNAP = bool("carGlassSnap", true) && "blit".equals(string("carGlassSnapMode", "live")); // car glass: each car's screen rect of the scene copied before the vehicles draw (the ground it reflects, the scene behind it through the far window)
   public static final String CAR_GLASS_SNAP_MODE = string("carGlassSnapMode", "live"); // car glass: live = no copy, the world read as drawn (one barrier a frame with probes, else before each car); pass = each car drawn body first (glass discarded), then a texture barrier and the glass reading the world as drawn (no copies); blit = each car's rect copied before the vehicles draw; live = no copy, a texture barrier before each car and the world read as drawn so far; off = neither (sky, glints, cabin only)
   public static final int CAR_GLASS_SNAP_SCALE_PCT = integer("carGlassSnapScalePct", 100); // car glass: the snapshot copied at most at this % of the screen resolution
   public static final int CAR_GLASS_SNAP_ATLAS = integer("carGlassSnapAtlas", 2048); // car glass: the snapshot atlas' size (px a side, RGBA8)
   public static final int CAR_GLASS_SNAP_MARGIN_PCT = integer("carGlassSnapMarginPct", 40); // car glass: how far beyond the car the snapshot reaches, % of a square
   public static final boolean CAR_GLASS_SKY_TEXTURE = bool("carGlassSkyTexture", true); // car glass: the game's own sky texture (clouds, sunset) in the reflection; false = its gradient alone
   public static volatile int CAR_GLASS_STRENGTH_PCT; // car glass: 0 = the stock window look, 100 = the glass (live)
   public static final int CAR_GLASS_F0_PCT = integer("carGlassF0Pct", 4); // car glass: reflectance head-on, % (4 = glass, n 1.52)
   public static volatile int CAR_GLASS_REFLECT_PCT; // car glass: the Fresnel reflection scaled, % (live)
   public static final int CAR_GLASS_TRANSMIT_PCT = integer("carGlassTransmitPct", 85); // car glass: light through one pane, %
   public static final int CAR_GLASS_TINT_PCT = integer("carGlassTintPct", 100); // car glass: the green-grey tint of the pane, %
   public static final boolean CAR_GLASS_CABIN = bool("carGlassCabin", true); // car glass: the cabin ray-cast behind the glass (seats, occupants, dashboard; false = a flat dark interior)
   public static volatile int CAR_GLASS_INTERIOR_PCT; // car glass: the cabin's light, % (live)
   public static volatile int CAR_GLASS_RAIN_PCT; // car glass: raindrops on the windows of a car outdoors in rain (their curved faces reflect the sky and the glints), % of the rain's intensity (0 = none) (live)
   public static final String CAR_GLASS_SSR_MODE = string("carGlassSsrMode", "probe"); // car glass: probe = a reflection probe per car (octahedral, its directions marched through the scene depth before the vehicles draw), the glass reads it; pixel = every glass pixel marches its own ray
   public static final int CAR_GLASS_PROBE_HEIGHT_PCT = integer("carGlassProbeHeightPct", 80); // car glass: the probe's centre above the floor, % of the car's height
   public static final boolean CAR_GLASS_LIVE_READS = bool("carGlassLiveReads", false); // car glass with probes: the glass also reads the world framebuffer as drawn (the scene behind the car through the far window, the ground it mirrors per pixel); false = the probe gives those too
   public static final boolean CAR_GLASS_COMPACT = bool("carGlassCompact", true); // car glass: the glass program's fragment unit is a compact one (false: the stock vehicle shader with the glass appended, A/B)
   public static final int CAR_GLASS_MIN_PX = integer("carGlassMinPx", 40); // car glass: a car shorter than this on screen (display px) keeps the stock windows (no glass draw, no probe)
   public static final String CAR_OCCUPANT = string("carOccupant", "impostor"); // car glass: who sits in a car shows through its glass. impostor = the game's own model of each occupant, drawn into an offscreen tile before the cars and composited by the glass with the cabin (pzopt.CarOccupant); proxy = an analytic body in the cabin ray-cast (capsules in the occupant's skin, hair and clothing colours); box = the first release's dark torso box and head ball; stock = the game's unused showPassenger path (the model among the moving objects, under the opaque glass); off = no one
   public static final int CAR_OCCUPANT_SCALE_PCT = integer("carOccupantScalePct", 100); // car glass, carOccupant=impostor: the tile's texel density, % of the world view's
   public static final int DEV_CAR_OCCUPANT_Y_PCT = integer("devCarOccupantYPct", 0); // dev: the occupant's depth anchor (its seat origin in the chassis frame) moved up, % of a square
   public static final int DEV_CAR_OCCUPANT_TURN_DEG = integer("devCarOccupantTurnDeg", 0); // dev: the seated model turned about the vertical in the chassis frame, degrees
   public static final boolean DEV_CAR_OCCUPANT_MIRROR = bool("devCarOccupantMirror", false); // dev: the seated model mirrored across the chassis frame's x
   public static final boolean DEV_CAR_OCCUPANT_FBO_CACHE = bool("devCarOccupantFboCache", false); // dev: the occupant pass puts back the framebuffer from ShadowAtlas's cache instead of TextureFBO.lastID (the version whose cars blinked out)
   public static final boolean DEV_CAR_OCCUPANT_FBO_CHECK = bool("devCarOccupantFboCheck", false); // dev: the occupant pass also asks the bound framebuffer (a glGet) and logs where it differs from the one it puts back
   public static final boolean DEV_CAR_OCCUPANT_POSE_LOG = bool("devCarOccupantPoseLog", false); // dev: each 0.5 s the first occupant's action state, playing tracks and the bones that moved most
   public static final int DEV_CAR_OCCUPANT_DUMP = integer("devCarOccupantDump", 0); // dev: every N-th occupant tile (six at most) read back to ~/Zomboid/pzopt-occupant-tile[-k].png (pzopt.CarOccupant)
   public static final boolean CAR_OCCUPANT_OCCLUSION = bool("carOccupantOcclusion", false); // car glass, carOccupant=impostor: the cabin's seats, headrests and floor hide the occupant where they stand between it and the glass (physical: from the iso camera most of a driver then sits behind the seats and the roof); false = the occupant over the cabin wherever the glass shows it (a cutaway)
   public static final int CAR_OCCUPANT_HZ = integer("carOccupantHz", 60); // car glass, carOccupant=impostor: an occupant's tile is drawn again at most this many times a second while the pose moves (at once when the car turns, the zoom or the people change); between, the glass maps its chassis points into the last one
   public static final int CAR_OCCUPANT_MIN_HZ = integer("carOccupantMinHz", 4); // car glass, carOccupant=impostor: a still occupant's tile is drawn again at least this many times a second (the light on them)
   public static final int CAR_OCCUPANT_POSE_EPS_PCT = integer("carOccupantPoseEpsPct", 1); // car glass, carOccupant=impostor: a bone moving more than this (% of a model unit) since the tile was drawn makes the next one due (at most carOccupantHz a second)
   public static final int CAR_OCCUPANT_TURN_DEG = integer("carOccupantTurnDeg", 6); // car glass, carOccupant=impostor: a car that turned (or tilted) this many degrees since its occupants' tile was drawn gets a new one at once (the reprojection's parallax)
   public static final int CAR_OCCUPANT_LIGHT_PCT = integer("carOccupantLightPct", 80); // car glass: the occupants' light inside the cabin, % of what the game lights them with outside (the roof's shade on top, darker low in the cabin)
   public static final boolean CAR_GLASS_EXTRA = bool("carGlassExtra", true); // car glass: glass the artist painted outside the window zones (the CarLuxury coupe's rear quarter windows) and the side mirrors (window-coloured blobs in the door zones) count as glass, found per skin from its diffuse
   public static final boolean CAR_GLASS_VERTEX_ENV = bool("carGlassVertexEnv", false); // car glass: the reflection lookups and Fresnel per vertex (flat panes under the ortho camera: exact), per pixel only under raindrops; measured a loss on the 4090 (the glass draws are too small to hide the vertex fetches), off
   public static final boolean CAR_GLASS_WINDOW_TRIS = bool("carGlassWindowTris", true); // car glass: the glass pass draws only the mesh's window triangles (found once per model from its mask texture); false = the whole mesh, the rest discarded
   static volatile boolean carGlassWindowTrisFailed;
   public static final boolean CAR_GLASS_PROBE_PARALLAX = bool("carGlassProbeParallax", true); // car glass: probe lookups corrected for the texel's offset from the probe centre (the hit distance in the probe's alpha; one more fetch)
   public static final int CAR_GLASS_PROBE_EVERY = integer("carGlassProbeEvery", 8); // car glass: the probes are marched again every N frames (all at once; a moving car's every other frame)
   public static final int CAR_GLASS_PROBE_MOVING_EVERY = integer("carGlassProbeMovingEvery", 4); // car glass: a moving car's probe is marched every N frames
   public static final boolean CAR_GLASS_DEPTH_OFFSET = bool("carGlassDepthOffset", true); // car glass: the glass pass drawn with a polygon offset towards the camera (Mesa compiles the glass copy's depth a rounding step off the stock draw's: the LEQUAL test then failed per pixel, the windows flickered; false = the plain LEQUAL pass, A/B)
   public static final boolean CAR_GLASS_FRAME_BARRIER = bool("carGlassFrameBarrier", false); // car glass (dev): a texture barrier before the vehicles (the live world's coherence for the glass's reads)
   public static final int CAR_GLASS_SSR_STEPS = integer("carGlassSsrSteps", 12); // car glass: screen-space reflection march steps through the scene depth (0 = the sky and the ground plane only)
   public static final int CAR_GLASS_SSR_REACH_PCT = integer("carGlassSsrReachPct", 1000); // car glass: how far the reflected ray is marched, % of a square
   public static final int CAR_GLASS_SSR_THICKNESS_PCT = integer("carGlassSsrThicknessPct", 150); // car glass: how far behind a surface the ray may pass and still hit it (x + y + 2z units), %
   public static volatile int CAR_GLASS_SUN_PCT; // car glass: the sun / moon glint, % (live)
   public static final int CAR_GLASS_SUN_ROUGH_PCT = integer("carGlassSunRoughPct", 4); // car glass: the sun glint's GGX roughness, % (the disk's size on glass)
   public static final int CAR_GLASS_LAMP_ROUGH_PCT = integer("carGlassLampRoughPct", 12); // car glass: the lamps' glint roughness, %
   public static final float CAR_GLASS_SEAT_FWD = integer("carGlassSeatFwd", 1) < 0 ? -1F : 1F; // car glass (dev): the chassis axis the seats face, +1 = +z
   public static final int CAR_GLASS_SEAT_HIP_PCT = integer("carGlassSeatHipPct", 15); // car glass (dev): the seat's hip point above the script's inside position, % of a square
   public static final int CAR_GLASS_CABIN_Y_PCT = integer("carGlassCabinYPct", 0); // car glass (dev): script chassis positions -> render frame, vertical offset, % of a square
   public static final int CAR_GLASS_GROUND_OFFSET_PCT = integer("carGlassGroundOffsetPct", 0); // car glass (dev): the reflected ground plane moved up, % of a square
   public static final int DEV_CAR_GLASS_VIEW = integer("devCarGlassView", 0); // dev: car glass shows 1 normal, 2 reflection, 3 cabin, 4 chassis position, 5 seats, 6 Fresnel x4, 7 snapshot, 8 glints, 9 see-through / drop / probe, 10 every car texel by its glass class (window red, extra glass green, mirror cyan, unmarked blue, other zones grey), 11 the diffuse with the glass tinted
   public static final int DEV_CAR_GLASS_VIEW_CYCLE = integer("devCarGlassViewCycle", 0); // dev: the car glass dev view steps 0..9 every N ms (logged with its epoch)
   public static final String DEV_CAR_GLASS_VIEW_LIST = string("devCarGlassViewList", ""); // dev: with devCarGlassViewCycle, the dev views it steps through (comma-separated) instead of 0..9
   public static final int DEV_CAR_GLASS_SKIP = integer("devCarGlassSkip", 0); // dev: car glass cost probes, bits: 1 no probe pass, 2 the probe framebuffer switch without the draw, 4 the probe draw without world reads, 8 the glass without live world reads, 16 no cabin ray-cast, 32 no probe lookups, 64 no sky texture, 128 no lamp glints, 256 the glass draw alone (constant colour), 512 the environment per pixel (not per vertex), 1024 no occupant impostor pass, 2048 the occupant pass drawn but not read by the glass, 4096 the occupant tile at 50 % density, 8192 the occupant tile drawn every frame (no reuse), 16384 the occupant pass without its model draws (bind + clear), 32768 carOccupantRealtime as it ships (under simRateHz one tile a simulation step)
   public static final String DEV_CAR_GLASS_CYCLE = string("devCarGlassCycle", ""); // dev: with devCarGlassAlternate, one entry per period: off (glass off) or devCarGlassSkip bits; GPU sections tagged .cg<entry>
   public static final int DEV_CAR_GLASS_ALTERNATE = integer("devCarGlassAlternate", 0); // dev: car glass on / off every N ms in one run (GPU sections "moving" / "carGlassSnap" split .cgon / .cgoff with gpuSections=true)
   public static volatile int HDR_UI_NITS; // UI / SDR white on the panel in cd/m², 0 = the desktop's reference white
   public static volatile int HDR_PAPER_PCT; // world paper white, % of the UI white (lower = more room for highlights)
   public static volatile int HDR_PEAK_NITS; // brightest highlight in cd/m², 0 = the panel's peak
   public static volatile int HDR_ITM_PCT; // highlight expansion strength (0 = the SDR picture in an HDR container)
   public static volatile int HDR_BLOOM_PCT; // bloom from the expanded highlights, % strength (0 = off)
   public static final boolean DEV_HDR_MAC_TIMING = bool("devHdrMacTiming", false); // dev: where HdrMac.present spends the render thread's time, a console line every 600 frames
   public static final int DEV_HDR_TRACE_MS = integer("devHdrTraceMs", 0); // dev: every N ms a console line with the player's facing, the world's average light, the night key and the light-map stats
   public static volatile int HDR_LIGHT_PCT; // light-map gain: lit squares (lamps, torches, fire) brightened by their light over the ambient, % strength
   public static volatile int HDR_GLINT_PCT; // sun glints and sky reflections on water and puddles, lamp glints at night, % strength (0 = off)
   public static volatile int HDR_SUN_PCT; // sunlit outdoors on a clear day brighter than the SDR picture by this %, scaled by sun height and clouds (0 = daylight as SDR)
   public static volatile int HDR_SATURATION_PCT; // extra world chroma, %
   public static final boolean HDR_UNTESTED_PLATFORMS = bool("hdrUntestedPlatforms", false); // dev: allow the untested Windows (scRGB) HDR path; HDR is Linux / macOS without it
   public static final String HDR_TUNE = string("hdrTune", "");
   public static final boolean HDR_WIN_FLIP = bool("hdrWinFlip", true); // Windows HDR: write the interop texture upside down (D3D rows run top-down); false if a driver maps it the other way
   public static final String HDR_DUMP_AT = string("hdrDumpAt", ""); // dev: seconds after the world is up at which frames are dumped (with the tune file's [sweep] sets), e.g. "20,35" // dev: tuning file re-read once a second (key=value lines, [sweep] sets for pzopt-hdr.req dumps)
   public static final String VEHICLE_SMOOTH = string("vehicleSmooth", "interp"); // off | interp | extrap: vehicles, their passengers and the driving camera drawn between / past the 100 Hz physics steps (pzopt.VehicleSmooth)
   public static final boolean VEHICLE_LIGHT_HOLD = bool("vehicleLightHold", true); // a moving vehicle takes its light from where it was at the last lighting pass, eased over a pass (stock: the square it is on now, which at speed lies in the headlight beam of the last pass: the car flashes ~10 times a second) (pzopt.VehicleLight)
   public static final boolean DRIVE_CAMERA_LATE = bool("driveCameraLate", false); // the driving camera centred on the driver after the frame's vehicle update (stock: inside the player's update, before the car moved: the car jumps a physics step back and forth on screen)
   public static final boolean DRIVE_LOOK_SMOOTH = bool("driveLookSmooth", true); // the driving look-ahead kept fractional and paced by nanoTime (stock: whole pixels, currentTimeMillis steps) (pzopt.DriveCamera)
   public static final boolean FRAME_CLOCK_SMOOTH = bool("frameClockSmooth", false); // each frame simulates a whole number of display periods (median frame time) instead of the measured previous frame; the wall-clock difference fed back slowly (pzopt.FrameClock)
   public static final boolean CAMERA_SCREEN_PIXELS = bool("cameraScreenPixels", true); // zoomed in (zoom < 1): the camera offset snapped to whole screen pixels, not whole offscreen pixels (2 screen px at zoom 0.5) (pzopt.DriveCamera.snap)
   public static final boolean VSYNC_LOCK = bool("vsyncLock", false); // vsync on + a cap that divides the refresh: swap interval refresh/cap and a limiter 3 % faster, so vsync paces every frame (stock: the CPU limiter drifts against the vblank: 3+1 refresh pairs) (pzopt.VsyncLock)
   public static final int PHYSICS_STEP_HZ = integer("physicsStepHz", 100); // vehicle physics fixed step rate (stock 100 Hz); with physicsStepMode=frame the smallest rate a frame is split at
   public static final String PHYSICS_STEP_MODE = string("physicsStepMode", "fixed"); // fixed (stock: whole steps, remainder carried) | frame (each frame's time in equal steps, nothing carried)
   public static final boolean DEV_VEHICLE_LIGHT = bool("devVehicleLight", false); // measurement: the light the player's vehicle is drawn with, per frame, and the floor light along its way per lighting pass -> pzopt-vehiclelight.out (pzopt.VehicleLightLog)
   public static final boolean DEV_DRIVE_JITTER = bool("devDriveJitter", false); // measurement: per-frame vehicle / camera / physics-step log pzopt-drivejitter.out (pzopt.DriveJitter, harness/drivejitter.py)
   public static final boolean DEV_SWAP_PROBE = bool("devSwapProbe", false); // measurement (f9-present): per-frame segments of Display.update (swap, poll events, focus query...) + /proc samples of the render thread / Xwayland / kwin in long segments -> pzopt-swapprobe.out (pzopt.SwapProbe)
   public static final int DEV_SWAP_PROBE_SAMPLE_US = integer("devSwapProbeSampleUs", 300); // devSwapProbe: a segment is sampled once it has lasted this long
   public static final int DEV_SWAP_PROBE_PERIOD_US = integer("devSwapProbePeriodUs", 100); // devSwapProbe: sample period within a long segment
   // Candidate B (2026-09-26, pzopt.Darkness / pzopt.Grade): darkness floor, remembered places, colour grading. The
   // tab keys are live (loadLive); these are the fixed / dev ones.
   public static final boolean COLOR_GRADING_DITHER = bool("colorGradingDither", false); // triangular dither of one 8-bit step after the LUT; off: the world image is already 8-bit before the grade and the looks barely stretch the darks, and the hash cost ~12 us / frame at 5120x2160
   public static final boolean COLOR_GRADING_FUSED = bool("colorGradingFused", true); // the plain world path of screen.frag as one 65³ table (stock tail + grade): cheaper than the stock shader; false = stock shader + the grade after it
   public static final String DARKNESS_FLOOR_TINT = string("darknessFloorTint", "0.92,0.98,1.12"); // colour of the darkness floor's lift (normalised to luminance 1)
   public static final boolean DEV_VIS_CONE_COLOR_COV = bool("devVisConeColorCov", false); // dev: visConeTiles' own target also gets an R8 colour attachment the sums read (the 13:05 build's form) instead of sampling its depth texture (AMD decompresses a depth target it samples)
   public static final boolean DEV_CLOUD_BLEND = bool("devCloudBlend", false); // dev: cloudFlatten keeps its own full-screen blend (the screen pass never applies the clouds)
   public static final boolean DEV_KEEP_PROBE = bool("devKeepProbe", false); // dev: the cost of putting a kept world picture back, six ways in turn (GPU sections keep.v0..5, after.v0..5), and what changes a frame (pzopt.KeepPicture)
   public static final boolean DEV_KEEP_NO_WINDOWS = bool("devKeepNoWindows", false); // dev: keepEffects draws rectangle by rectangle, as without GL_EXT_window_rectangles
   public static final boolean DEV_KEEP_BLIT = bool("devKeepBlit", false); // dev: keepEffects puts its light into the picture with framebuffer blits, as with Mesa's drivers
   public static final int DEV_KEEP_DUMP = integer("devKeepDump", 0); // dev, with devKeepCheck: (negative: the first -N frames with a patch instead) every N-th compared frame is also written to ~/Zomboid/pzopt-capture/keep-<frame>-{kept,full}.rgba (twelve at most)
   public static final String DEV_KEEP_FILM = string("devKeepFilm", ""); // dev, with devKeepCheck=1: "x,y,w,h,wait s,pairs,ms": a film of that part of the window, the kept picture and the usual composite of the same frames (harness/finish/keepfilm.py)
   public static final int DEV_KEEP_CHECK = integer("devKeepCheck", 0); // dev: every N frames the chunk composite is also drawn the usual way into a buffer of its own and compared with the kept one, colour and depth (pzopt.KeepPicture)
   public static final int DEV_KEEP_GUARD_PX = Math.max(0, Math.min(512, integer("devKeepGuardPx", 64))); // dev: pixels the kept picture reaches past the screen on each side: the strip the camera uncovers is drawn once every so many pixels, not every frame
   public static final int DEV_KEEP_REFRESH = integer("devKeepRefresh", 240); // the kept picture is drawn again band by band in this many frames, whatever changed (0: never)
   public static final int DEV_KEEP_FAIL = integer("devKeepFail", 0); // dev: the kept picture throws in its Nth frame (the way back to the full composite)
   public static final boolean DEV_KEEP_ALWAYS = bool("devKeepAlways", false); // dev: keepEffects never steps aside for the usual composite, however much of the window changes
   public static final boolean DEV_KEEP_PLAIN = bool("devKeepPlain", false); // dev: the frames that are not kept without multi-draws, as on macOS (pzopt.KeepDraw)
   public static final String DEV_KEEP_MODES = string("devKeepModes", ""); // dev: kept / full / skip (no ground) / stock (the game's composite where there is no multi-draw), each for devKeepModeMs in turn within one run
   public static final int DEV_KEEP_MODE_MS = Math.max(50, integer("devKeepModeMs", 500));
   public static final int DEV_KEEP_ALTERNATE = integer("devKeepAlternate", 0); // dev: every N frames keepPicture flips on / off (GPU sections composite / composite.old); negative: keepEffects steps aside and comes back every N frames (does the change show?)
   public static final int DEV_FINISH_ALTERNATE = integer("devFinishAlternate", 0); // dev: every N frames cloudFlatten + screenLean flip on / off (pzopt.FinishPass); devCapture stamps the side
   public static final int DEV_VIS_CONE_ALTERNATE = integer("devVisConeAlternate", 0); // dev: every N frames the vision cone flips between visConeFast and the stock pass; GPU sections vispoly.fast / vispoly.stock
   public static final int DEV_DARK_ALTERNATE = integer("devDarkAlternate", 0); // dev: every N frames the render-side part (grade + remembered-places pass) flips on / off; GPU sections screen.on/off, vispoly.on/off
   public static final int DEV_BRIGHT_HUE_ALTERNATE = integer("devBrightHueAlternate", 0); // dev: every N frames brightHue flips on / off; GPU sections screen.hue / screen.stock
   public static final boolean DEV_DARK_STATS = bool("devDarkStats", false); // dev: a darkness / grading stats line every 10 s
   public static final int DEV_SPRITE_FILTER_ALTERNATE = integer("devSpriteFilterAlternate", 0); // dev: every N frames the sprite filter flips on / off; GPU sections composite.on / composite.off
   public static final boolean DEV_SPRITE_FILTER_SHOT_AB = bool("devSpriteFilterShotAb", false); // dev: with --shot-at, stock until 3 s into the hold: shot-game.png stock, shot2-game.png with spriteFilter
   public static final String DEV_SPRITE_FILTER_CYCLE = string("devSpriteFilterCycle", ""); // dev: with devSpriteFilterAlternate, cycle these entries (stock, nearest, rgss4, rgss4+skip, rgss2, bias, trilinear); GPU section composite.<entry>
   public static final String DEV_SPRITE_FILTER_SHOT_MODES = string("devSpriteFilterShotModes", ""); // dev: with --shot-at, these cycle entries one after the other through the hold, four slots clear of its screenshots (logged; pair with devCapture, harness/spritefilter/modes.py)
   public static final boolean DEV_SPRITE_FILTER_STATS = bool("devSpriteFilterStats", false); // dev: a sprite-filter line every 10 s (mode, frames per zoom regime, variants)
   public static final boolean DEV_GRADE_TRACE = bool("devGradeTrace", false); // dev: a console line per LUT bake (look + weights)
   public static final int DEV_GRADE_ABLATE = integer("devGradeAblate", 0); // dev: cost ablation of the grade shader (0 full, 1 no shaper, 2 no LUT fetch, 3 wrapper only)
   public static final int DEV_GRADE_REBAKE_MS = integer("devGradeRebakeMs", 0); // dev: force a LUT bake + upload this often (upload cost rig)
   public static final String GRADE_TUNE = string("gradeTune", ""); // dev: a looks file re-read once a second (pzopt.Grade.Tune)
   public static final int DEV_MEMORY_DESAT_PCT = integer("devMemoryDesatPct", 90); // remembered places: desaturation of what is out of sight
   public static final int DEV_MEMORY_DIM_PCT = integer("devMemoryDimPct", 78); // remembered places: brightness kept
   public static final int DEV_MEMORY_SOFT_PCT = integer("devMemorySoftPct", 100); // remembered places: edge softness (0 = the stock vision edge)
   public static final int MEMORY_FADE_MS = integer("memoryFadeMs", 0); // remembered places: what goes out of sight turns grey over this long (0 = at once, no pre-pass; 250 costs ~13 us / frame at 5120x2160, run dk-cost4)
   public static final int MEMORY_FADE_SCALE = integer("memoryFadeScale", 4); // remembered places: the fade pre-pass runs at 1/N of the vision texture per axis (1: +22 us / frame at 5120x2160)
   public static final int DEV_MEMORY_RING_TEXELS = integer("devMemoryRingTexels", 6); // remembered places: how far inside the shadow the soft edge reaches, in vision texels
   public static final boolean DEV_FOG_NO_DRAW = bool("devFogNoDraw", false); // measurement: the fog pass does everything but the rectangle draw call
   public static final boolean DEV_FOG_FLAT = bool("devFogFlat", false);
   public static final int DEV_FOG_DEPTH_VIEW = integer("devFogDepthView", 0); // measurement: the composite shows 1 = the scene depth, 2 = the fog texel depth, 3 = the fog buffer alpha (R/G = depth * 255 integer / fraction)
   public static final boolean FOG_DEPTH_COPY = bool("fogDepthCopy", false); // keep the offscreen depth a renderbuffer and copy it for the fog pass (measurement / driver fallback) // measurement: the rectangles with a flat fragment shader (no noise fetches)
   public static final int FOG_MASK_FRAMES = integer("fogMaskFrames", 20); // a chunk's fog masks (which squares take fog) are refreshed this often; 0 = read every square every frame
   // The Profiler tab's keys (the overlay and its game-thread profiler): they apply while the game runs. loadLive()
   // reads them at init and again from reloadLive() when the player changes one (UserOptions.set); pzopt.Overlay and
   // pzopt.GameThreadProfile read them per use or re-derive their state (Overlay.reconfigure). 2026-09-24.
   public static volatile int DARKNESS_FLOOR_PCT; // luminance floor of seen squares, % of full light (0 = off)
   public static volatile boolean DARKNESS_FLOOR_BASEMENTS; // the floor also below ground
   public static volatile boolean MEMORY_TINT; // remembered places: out of sight desaturated / dimmed, remembered rooms kept
   public static volatile int MEMORY_TINT_PCT; // strength of the remembered look
   public static volatile int MEMORY_LIGHT_PCT; // light of remembered rooms the game fades to black, % of full light
   public static volatile boolean COLOR_GRADING; // time-of-day / weather LUT
   public static volatile boolean BRIGHT_HUE; // the screen pass's contrast keeps the hue of what it pushes over 1 instead of cutting each channel (pzopt.HueKeep)
   public static volatile int COLOR_GRADING_PCT; // strength of the grade
   public static volatile int COLOR_GRADING_NIGHT_PCT; // strength of the night-vision (Purkinje) shift within it
   public static volatile boolean TORCH_SOURCE; // torchSource: a carried light shines from the drawn item's lens, not the holder's feet (pzopt.TorchSource)
   public static volatile String TORCH_SOURCE_AIM; // torchSource: the beam's direction, look (stock: where the player looks) or item (the item's own axis)
   public static volatile int TORCH_SOURCE_HOLD; // torchSource: hundredths of a square the lens may sway before the native's position follows while the holder stands still
   public static volatile boolean TORCH_SOURCE_FRESH; // torchSource: the per-pixel consumers re-solve the lens from the pose the frame draws (not the previous frame's)
   public static volatile boolean TORCH_SOURCE_WALL_CLAMP;
   public static volatile boolean TORCH_SOURCE_VEHICLES;
   public static volatile boolean TORCH_SOURCE_PITCH; // torchSource + torchSourceAim=item: pixelLight's beam reach follows the item's tilt (a torch pointed down lights the ground nearer) // torchSource: headlights / tail lights drawn per pixel from where the car is shown this frame (vehicleSmooth), not the last physics step // torchSource: the native's position stays on the holder's side of its square's walls, closed doors and windows
   public static volatile boolean PPL_TORCH_FEET_GLOW; // pixelLight: a handheld torch also lights a small disc round the holder's feet (off: the beam alone; the Workshop report of 2026-09-28 wanted the circle gone)
   // Candidate A (2026-09-26, pzopt.SpriteFilter): how the chunk composite samples the baked world.
   public static volatile String SPRITE_FILTER; // stock | sharp (texel-aware: anti-aliased point sampling zoomed in, supersampled mips zoomed out) | nearest (point sampling at every magnified zoom)
   public static volatile String SPRITE_FILTER_MIN; // sharp, zoomed out: the taps read one mip level, floor(log2(texels a pixel)): rgssa2 (two diagonal taps spread by how far the pixel exceeds that level's texel; default) | rgssa (four rotated-grid taps spread the same way) | floor (one bilinear tap) | rgss4 (the full grid) | rgss2 | bias (one trilinear tap half a level sharp) | trilinear (stock)
   public static volatile int SPRITE_FILTER_SHARPNESS_PCT; // sharp, zoomed in: 100 = a texel edge blended over exactly one screen pixel (box coverage); 200 = half a pixel
   public static volatile boolean SPRITE_FILTER_SPRITES; // sharp: the tiles drawn per frame (outside the chunk textures) get the same filtering
   public static volatile String SPRITE_FILTER_KERNEL; // sharp, zoomed in: box (linear ramp over the edge pixel: exact coverage) | smooth (smoothstep ramp)
   public static volatile boolean SPRITE_FILTER_MIP_TRIM; // sharp: chunk textures build only the mip levels the sharper minification reads (1 instead of 3 at the widest zoom), less GPU per bake
   public static volatile int SPRITE_FILTER_LOD_BIAS_PCT; // sharp, zoomed out: the taps read level floor(log2(texels a pixel) - this / 100); 0 = level 1 from 2x (cheapest), 50 = level 0 up to 2.83x (sharper, more bandwidth)
   public static volatile boolean SPRITE_FILTER_INTEGER_AA; // sharp: the edge blend also at whole-multiple zooms (50 %, 25 %), where point sampling is already exact (smoother sub-pixel glides, a little softer)
   public static volatile boolean SPRITE_FILTER_SHARP_MIPS; // sharp, zoomed out 2x and more: mip level 1 of each baked chunk texture is a Lanczos-2 downsample instead of the 2x2 box (pzopt.SpriteMips)
   public static volatile boolean SPRITE_FILTER_LINEAR_LIGHT; // sharp, zoomed out: the taps (and the sharp mip level) averaged in linear light (gamma 2), so thin bright lines keep their brightness; stock filters the encoded values
   public static volatile boolean SPRITE_FILTER_SKIP_EMPTY; // sharp, zoomed out: one coarse probe skips the taps where the texture is empty
   public static volatile boolean ENHANCEMENTS_ENABLED; // Enhancements tab master switch: false = every enhancement off (GATED), the tab's choices kept
   public static volatile boolean PROFILER_ENABLED; // Profiler tab master switch: false = no overlay, sampling or frame log outside harness runs (GATED)
   public static volatile boolean OVERLAY_SAMPLING; // measure at all (ring, GL timer queries, sampler thread); off by default since 2026-09-21
   public static volatile boolean OVERLAY;
   public static volatile boolean OVERLAY_LOG;
   public static volatile String CONSOLE_LOG; // all | warnings | errors | off: which [pzopt] lines pzopt.Log writes to the console
   // The overlay's elements, each a dropdown on the Profiler options tab: "off" or the element's own options.
   public static volatile String OVERLAY_STATS; // off | fps (the fps line) | tails (+ p99 / jitter lines) | full (+ utilization); tails by default since 2026-09-23 (overlay cost pass)
   public static volatile String OVERLAY_TREE; // the game-thread tree: off | 0 (phases only) | 3 | 5 | 8 sub-phases per phase
   public static volatile String OVERLAY_VERDICT; // off | short ("GPU bound") | detailed (+ the two biggest game-thread sub-phases)
   public static volatile String OVERLAY_GRAPH; // the frame-time graph: off | 240 | 480 | 960 frames
   public static volatile boolean OVERLAY_POWER; // the power line: CPU / GPU / SoC / battery watts and J per frame (pzopt.Power), 2026-09-24
   public static volatile String OVERLAY_FLAME; // the game-thread flame graph: off | right (second column) | right-wide | below (under the game-thread tree); off by default since 2026-09-23 (the heaviest element)
   public static volatile boolean OVERLAY_TEXTURE; // draw the panel into a texture at each 4 Hz refresh, one quad per frame (Overlay.renderToTexture); false = every glyph as a sprite every frame
   public static volatile int OVERLAY_REFRESH_MS; // how often the overlay's numbers, tree and texture are refreshed
   public static volatile int OVERLAY_GRAPH_HZ; // frame-graph redraws per second into the overlay texture; 0 = drawn live every frame (default: 30 Hz measured no cheaper on the Mac)
   public static volatile int OVERLAY_FLAME_DEPTH; // rows of the flame graph (frames from GameWindow.frameStep up)
   public static volatile int GAME_THREAD_PROFILE_HZ; // game-thread stack samples per second (10..1000); sampling runs when the tree, the flame graph, the detailed verdict or the frame log wants it 25 since 2026-09-23: each capture pauses the game thread ~150 us on the Mac, 1.5 % of wall at 100 Hz
   public static volatile String OVERLAY_MODS; // what each mod's Lua costs (pzopt.ModLuaLive): off | 4 | 8 | 12 | 16 | 24 mods listed, biggest first; only with mods on and the overlay shown, 2026-12-20
   public static volatile String OVERLAY_MODS_FUNCTIONS; // the functions listed under each mod: off | 1 | 2 | 3 | 5 | 8
   public static volatile boolean OVERLAY_MODS_FLAME; // the flame graph of the mods' Lua under their table
   public static volatile int OVERLAY_MODS_HZ; // reads of the running Lua stack per second (100..4000), off the game thread
   public static volatile boolean OVERLAY_THREADS; // the game's Java threads over 2 % of a core
   public static volatile boolean OVERLAY_FPS_ONLY; // the overlay shows the fps number alone (2026-12-20); the other elements keep their settings
   public static volatile int OVERLAY_RECORD_SECONDS; // a recording (OverlayRecorder, F8) ends after this long; 0 = when the key is pressed again (an hour at most), 2026-12-20
   public static volatile int OVERLAY_RECORD_DELAY; // seconds between the key and the recording's start (the menu's row waits at least 5)
   public static volatile int OVERLAY_RECORD_AUTO; // 0 = off; else a recording starts by itself this many seconds after a save is running (MangoHud's autostart_log)
   public static volatile String OVERLAY_FONT; // text size: auto (by the screen's height) | small | medium | large | xlarge (Overlay.faceScale; the old UIFont names still work)
   public static volatile String OVERLAY_CORNER;
   public static volatile boolean OVERLAY_FPS_COLOR; // colour-coded values: the fps number (Overlay.fpsColor) and the verdict line; off = monochrome
   public static volatile boolean OVERLAY_FPS_FOLLOW_CAP; // thresholds are % of the cap when one is set; else the fixed fps ones
   public static volatile int OVERLAY_FPS_CAP_BLUE_PCT; // "at the cap": at or above this % of it
   public static volatile int OVERLAY_FPS_CAP_GREEN_PCT;
   public static volatile int OVERLAY_FPS_CAP_YELLOW_PCT; // below: red
   public static volatile int OVERLAY_FPS_BLUE_ABOVE; // uncapped / follow-cap off: fixed fps thresholds
   public static volatile int OVERLAY_FPS_GREEN_ABOVE;
   public static volatile int OVERLAY_FPS_YELLOW_ABOVE; // below: red
   public static volatile String OVERLAY_FPS_COLOR_BLUE; // a name Overlay.color knows or RRGGBB hex
   public static volatile String OVERLAY_FPS_COLOR_GREEN;
   public static volatile String OVERLAY_FPS_COLOR_YELLOW;
   public static volatile String OVERLAY_FPS_COLOR_RED;

   static {
      loadLive();
   }

   private static void loadLive() {
      loadingLive = true;
      // the two tabs' master switches (2026-09-28): off, their feature keys read as off (GATED, raw)
      ENHANCEMENTS_ENABLED = bool("enhancementsEnabled", true);
      PROFILER_ENABLED = bool("profilerEnabled", true);
      for (String master : VISUALS_CATEGORY_MASTERS) {
         bool(master, true); // live like enhancementsEnabled
      }
      // The Enhancements tab's keys (2026-09-25): upscaling, the HDR sliders (not hdr / hdrAuto: on Linux they pick the
      // window the game starts with), ambient occlusion; pzopt.Enhancements applies a change (UserOptions.set)
      UPSCALER = string("upscaler", "off").trim().toLowerCase(java.util.Locale.ROOT);
      UPSCALER_QUALITY = string("upscalerQuality", "quality").trim().toLowerCase(java.util.Locale.ROOT);
      UPSCALER_SCALE_PCT = integer("upscalerScalePct", 0);
      FSR_SHARPNESS_PCT = Math.max(0, Math.min(100, integer("fsrSharpnessPct", 80)));
      DLSS_SHARPEN = bool("dlssSharpen", false);
      UPSCALER_OBJECT_MV = bool("upscalerObjectMv", true);
      DYN_RES = bool("dynRes", false);
      DYN_RES_TARGET_PCT = Math.max(30, Math.min(100, integer("dynResTargetPct", 90)));
      DYN_RES_MIN_PCT = Math.max(25, Math.min(100, integer("dynResMinPct", 50)));
      DYN_RES_MAX_PCT = Math.max(DYN_RES_MIN_PCT, Math.min(200, integer("dynResMaxPct", 100))); // above 100: supersampling (fsr1 / bicubic), capped to the offscreen texture
      DYN_RES_FPS = Math.max(0, integer("dynResFps", 0));
      DYN_RES_CONTROLLER = string("dynResController", "model").trim().toLowerCase(java.util.Locale.ROOT);
      DYN_RES_UPSCALER = string("dynResUpscaler", "taau").trim().toLowerCase(java.util.Locale.ROOT);
      DYN_RES_STEP_PX = Math.max(1, Math.min(64, integer("dynResStepPx", 8)));
      DYN_RES_UP_PER_MILLE = Math.max(1, Math.min(500, integer("dynResUpPerMille", 5)));
      DYN_RES_DOWN_PER_MILLE = Math.max(1, Math.min(500, integer("dynResDownPerMille", 60)));
      DYN_RES_DEADBAND_PCT = Math.max(0, Math.min(20, integer("dynResDeadbandPct", 2)));
      DYN_RES_NATIVE_BYPASS = bool("dynResNativeBypass", true);
      DYN_RES_STARVE_GATE = bool("dynResStarveGate", true);
      DYN_RES_BAKE_TERM = bool("dynResBakeTerm", true);
      DYN_RES_PROBE = bool("dynResProbe", true);
      DYN_RES_CPU_AWARE = bool("dynResCpuAware", true);
      DYN_RES_CPU_TARGET_PCT = Math.max(50, Math.min(100, integer("dynResCpuTargetPct", 95)));
      DYN_RES_AXES_X = "x".equalsIgnoreCase(string("dynResAxes", "both").trim());
      DYN_RES_UP_DELAY_FRAMES = Math.max(0, Math.min(240, integer("dynResUpDelayFrames", 8)));
      DYN_RES_SIGMA_PCT = Math.max(0, Math.min(400, integer("dynResSigmaPct", 100)));
      DYN_RES_DRIFT_PER_MILLE = Math.max(1, Math.min(100, integer("dynResDriftPerMille", 5)));
      TAAU_MAX_FRAMES = Math.max(1, Math.min(64, integer("taauMaxFrames", 16)));
      TAAU_CLIP_PCT = Math.max(25, Math.min(400, integer("taauClipPct", 125)));
      TAAU_SAMPLE_SIGMA_PCT = Math.max(15, Math.min(200, integer("taauSampleSigmaPct", 35)));
      TAAU_JITTER = bool("taauJitter", true);
      TAAU_JITTER_ADAPTIVE = bool("taauJitterAdaptive", true);
      TAAU_WARM_BYPASS = bool("taauWarmBypass", true);
      TAAU_WARM_EVERY = Math.max(1, Math.min(16, integer("taauWarmEvery", 4)));
      DYN_RES_BAKE_FEEDFORWARD = bool("dynResBakeFeedforward", false);
      DYN_RES_SHARPEN_RAMP = bool("dynResSharpenRamp", true);
      DLSS_WATER_CURRENT = bool("dlssWaterCurrent", true);
      DLSS_WATER_HISTORY_PCT = Math.max(0, Math.min(90, integer("dlssWaterHistoryPct", 60)));
      DLSS_PRESET = string("dlssPreset", "e").trim().toLowerCase(java.util.Locale.ROOT);
      DLSS_OUTPUT_PCT = integer("dlssOutputPct", 67);
      DLSS_OUTPUT_FILTER = string("dlssOutputFilter", "rcas").trim().toLowerCase(java.util.Locale.ROOT);
      AO = bool("ambientOcclusion", false);
      AO_SCALE_PCT = integer("aoScalePct", 50);
      AO_RADIUS_PCT = integer("aoRadiusPct", 60);
      AO_STRENGTH_FLOOR_PCT = aoStrength("aoStrengthFloorPct");
      AO_STRENGTH_WALL_PCT = aoStrength("aoStrengthWallPct");
      AO_STRENGTH_OBJECT_PCT = aoStrength("aoStrengthObjectPct");
      AO_STRENGTH_VEGETATION_PCT = aoStrength("aoStrengthVegetationPct");
      String plant = raw("aoStrengthPlantPct");
      AO_STRENGTH_PLANT_PCT = register("aoStrengthPlantPct", plant == null ? AO_STRENGTH_VEGETATION_PCT : parseInt("aoStrengthPlantPct", plant, AO_STRENGTH_VEGETATION_PCT), 100);
      SSR = bool("reflections", false);
      CAR_GLASS_STRENGTH_PCT = Math.max(0, Math.min(400, integer("carGlassStrengthPct", 100)));
      CAR_GLASS_RAIN_PCT = Math.max(0, Math.min(400, integer("carGlassRainPct", 100)));
      CAR_GLASS_SUN_PCT = Math.max(0, Math.min(400, integer("carGlassSunPct", 100)));
      CAR_GLASS_INTERIOR_PCT = Math.max(0, Math.min(400, integer("carGlassInteriorPct", 100)));
      CAR_GLASS_REFLECT_PCT = Math.max(0, Math.min(400, integer("carGlassReflectPct", 100)));
      SSR_STRENGTH_PCT = Math.max(0, Math.min(100, integer("reflectionStrengthPct", 45)));
      SSR_PUDDLES = bool("reflectionPuddles", true);
      SSR_FLOW = bool("reflectionsFlow", true);
      SSR_FLOW_PCT = Math.max(0, Math.min(300, integer("reflectionsFlowPct", 100)));
      OCCLUDED_OUTLINES = bool("occludedZombieOutlines", false);
      RAGDOLL_JOINTS = bool("ragdollJoints", false);
      RAGDOLL_MUSCLES = bool("ragdollMuscles", false);
      RAGDOLL_SOLID = bool("ragdollSolid", false);
      RAGDOLL_SETTLE = bool("ragdollSettle", false);
      HIT_BRAKING_FIX = bool("hitBrakingFix", false);
      PHYSICS_ORIGIN_NEAR = bool("physicsOriginNear", false);
      RAGDOLL_FORCE = bool("ragdollForce", false);
      RAGDOLL_FORCE_PCT = Math.max(25, Math.min(400, integer("ragdollForcePct", 100)));
      RAGDOLL_STAIRS = bool("ragdollStairs", false);
      RAGDOLL_MELEE = bool("ragdollMelee", false);
      RAGDOLL_MELEE_AT_BLOW = bool("ragdollMeleeAtBlow", false);
      RAGDOLL_SHOVE_FORCE_PCT = Math.max(25, Math.min(400, integer("ragdollShoveForcePct", 100)));
      RAGDOLL_MELEE_FORCE_PCT = Math.max(25, Math.min(400, integer("ragdollMeleeForcePct", 100)));
      RAGDOLL_DRAG = bool("ragdollDrag", false);
      RAGDOLL_LIMBS = bool("ragdollLimbs", false);
      RAGDOLL_LIMBS_PCT = Math.max(40, Math.min(250, integer("ragdollLimbsPct", 100)));
      RAGDOLL_HALVES = bool("ragdollHalves", false);
      RAGDOLL_MOMENTUM = bool("ragdollMomentum", false);
      RAGDOLL_MOMENTUM_PCT = Math.max(25, Math.min(200, integer("ragdollMomentumPct", 100)));
      RAGDOLL_PILE = bool("ragdollPile", false);
      CAR_OCCUPANT_REALTIME = bool("carOccupantRealtime", false);
      OCCLUDED_OUTLINE_IGNORE_PLANTS = bool("occludedOutlineIgnorePlants", true);
      OCCLUDED_OUTLINE_WIDTH = Math.max(1, Math.min(4, integer("occludedOutlineWidth", 1)));
      OCCLUDED_OUTLINE_OPACITY = Math.max(0, Math.min(100, integer("occludedOutlineOpacityPct", 70)));
      OCCLUDED_OUTLINE_COLOUR = string("occludedOutlineColour", "FFC740");
      RIPPLES = bool("ripples", false);
      RIPPLES_MODE = string("ripplesMode", "alu").trim().toLowerCase(java.util.Locale.ROOT);
      RIPPLES_STRENGTH_PCT = Math.max(0, Math.min(400, integer("ripplesStrengthPct", 100)));
      RIPPLES_VEHICLES = bool("ripplesVehicles", true);
      RIPPLES_PER_SEC = Math.max(0, integer("ripplesPerSec", 160));
      RIPPLES_RAIN = string("ripplesRain", "flipbook").trim().toLowerCase(java.util.Locale.ROOT);
      RIPPLES_WAKE = string("ripplesWake", "trail").trim().toLowerCase(java.util.Locale.ROOT);
      RIPPLES_RAIN_PCT = Math.max(0, Math.min(400, integer("ripplesRainPct", 100)));
      BLOOD_WET = bool("bloodWet", false);
      BLOOD_WET_MINUTES = Math.max(1, integer("bloodWetMinutes", 120));
      BLOOD_REFLECT_PCT = Math.max(0, Math.min(200, integer("bloodReflectPct", 100)));
      BLOOD_SHEEN_PCT = Math.max(0, Math.min(200, integer("bloodSheenPct", 45)));
      BLOOD_GLINT_PCT = Math.max(0, Math.min(300, integer("bloodGlintPct", 100)));
      SUN_SHADOWS = bool("sunShadows", false);
      SUN_SHADOW_STRENGTH_PCT = integer("sunShadowStrengthPct", 45);
      SUN_SHADOW_SOFTNESS_PCT = integer("sunShadowSoftnessPct", 25); // 25 since 2026-09-27 (detailed shadows: a tree's leaves and a body's limbs stay readable; 100 blurred every shadow past a square from its caster into a blob)
      SUN_SHADOW_CHARACTERS = bool("sunShadowCharacters", true);
      SUN_SHADOW_VEHICLES = bool("sunShadowVehicles", true);
      SUN_SHADOW_TORCHES = bool("sunShadowTorches", true);
      SUN_SHADOW_STATIC_LIGHTS = bool("sunShadowStaticLights", true);
      SUN_SHADOW_ROOM_LIGHTS = bool("sunShadowRoomLights", true);
      SUN_SHADOW_TREE_CARDS = bool("sunShadowTreeCards", true);
      SUN_SHADOW_MESHES = bool("sunShadowMeshes", true);
      SUN_SHADOW_WALL_CUT = bool("sunShadowWallCut", true);
      SUN_SHARE_WALL_HEIGHT = bool("sunShareWallHeight", true);
      SUN_SHADOW_ANIMALS = bool("sunShadowAnimals", true);
      ENTITY_SHADOWS = bool("entityShadows", true);
      ENTITY_SHADOW_FORM_PCT = Math.max(0, Math.min(100, integer("entityShadowFormPct", 50)));
      ENTITY_SHADOW_CASTERS = bool("entityShadowCasters", true);
      ENTITY_SHADOW_PER_VERTEX = bool("entityShadowPerVertex", false);
      ENTITY_SHADOW_UNIFORM = bool("entityShadowUniform", true);
      ENTITY_SHADOW_HYBRID = bool("entityShadowHybrid", true);
      ENTITY_SHADOW_IMPOSTORS = bool("entityShadowImpostors", true);
      ENTITY_SHADOW_SELF = bool("entityShadowSelf", true);
      ENTITY_SHADOW_DETAIL = integer("entityShadowDetail", 16);
      ENTITY_SHADOW_CLOUDS = bool("entityShadowClouds", true);
      ENTITY_SHADOW_TORCHES = bool("entityShadowTorches", true);
      ENTITY_SHADOW_AO_PCT = integer("entityShadowAoPct", 60);
      ENTITY_SHADOW_SELF_MAX_ZOOM_PCT = integer("entityShadowSelfMaxZoomPct", 125);
      ENTITY_SHADOW_METHOD = string("entityShadowMethod", "probe").trim().toLowerCase(java.util.Locale.ROOT);
      DEV_ENTITY_SHADOW_VIEW = integer("devEntityShadowView", 0);
      SUN_SHADOW_STOCK_FADE_PCT = Math.max(0, Math.min(100, integer("sunShadowStockFadePct", 85)));
      SUN_SHADOW_RATE = string("sunShadowRate", "frame").trim().toLowerCase(java.util.Locale.ROOT);
      int rateHz = 0;
      if (!SUN_SHADOW_RATE.equals("frame")) {
         try {
            rateHz = Math.max(1, Math.min(240, Integer.parseInt(SUN_SHADOW_RATE)));
         } catch (NumberFormatException e) {
            rateHz = 0; // unknown: every frame
         }
      }
      SUN_SHADOW_RATE_HZ = rateHz;
      MOON_SHADOWS = bool("moonShadows", true);
      MOON_SHADOW_PCT = integer("moonShadowPct", 100);
      CLOUD_SHADOWS = bool("cloudShadows", true);
      CLOUD_OPACITY_PCT = Math.max(0, Math.min(100, integer("cloudOpacityPct", 85)));
      CLOUD_SPEED_PCT = integer("cloudSpeedPct", 100);
      CLOUD_SCALE_PCT = Math.max(25, Math.min(400, integer("cloudScalePct", 100)));
      GROUND_HEX_TILING = bool("groundHexTiling", false);
      GROUND_MACRO_PCT = Math.max(0, Math.min(200, integer("groundMacroPct", 0)));
      GROUND_HEIGHT_BLEND = bool("groundHeightBlend", false);
      GROUND_HEIGHT_BLEND_SOFT = bool("groundHeightBlendSoft", true);
      GROUND_NORMALS = bool("groundNormals", false);
      GROUND_NORMALS_PCT = Math.max(0, Math.min(200, integer("groundNormalsPct", 100)));
      GROUND_CRACKS_PCT = Math.max(0, Math.min(200, integer("groundCracksPct", 100)));
      GROUND_SCATTER = bool("groundScatter", false);
      GROUND_SCATTER_DENSITY_PCT = Math.max(0, Math.min(400, integer("groundScatterDensityPct", 100)));
      LIQUID_BLOOD = bool("liquidBlood", false);
      LIQUID_PERSIST = bool("liquidPersist", true);
      LIQUID_PLASTER = bool("liquidPlaster", true);
      LIQUID_BODIES = bool("liquidBodies", false);
      LIQUID_CARS = bool("liquidCars", false);
      LIQUID_TRACKS = bool("liquidTracks", false);
      LIQUID_TRACKS_PCT = Math.max(25, Math.min(400, integer("liquidTracksPct", 100)));
      LIQUID_BLEEDING = bool("liquidBleeding", false);
      LIQUID_BLEEDING_S = Math.max(10, Math.min(1800, integer("liquidBleedingSeconds", 120)));
      REAL_TREES = bool("realTrees", false);
      REAL_CROPS = bool("realCrops", false);
      REAL_PLANTS = bool("realPlants", false);
      REAL_GARDEN = bool("realGarden", false);
      REAL_VINES = bool("realVines", false);
      REAL_BUSHES = bool("realBushes", false);
      PLANT_LIGHT = bool("plantLight", true);
      PLANT_AO = bool("plantAo", true);
      DEV_PLANT_LIGHT_VIEW = integer("devPlantLightView", 0);
      DEV_PLANT_AO_VIEW = integer("devPlantAoView", 0);
      DEV_PLANT_AO_ALTERNATE = integer("devPlantAoAlternate", 0);
      DEV_REAL_TREES = integer("devRealTrees", 0);
      REAL_HAIR = bool("realHair", false);
      REAL_HAIR_NEAR_PCT = integer("realHairNearPct", 60);
      REAL_HAIR_FAR_PCT = integer("realHairFarPct", 250);
      REAL_HAIR_PHYSICS = bool("realHairPhysics", true);
      REAL_HAIR_MODS = bool("realHairMods", true);
      LIQUID_SOLVER = Math.max(0, java.util.List.of("drops", "sph", "pbf", "mpm", "flip").indexOf(string("liquidSolver", "flip").trim().toLowerCase(java.util.Locale.ROOT)));
      LIQUID_FILM = Math.max(0, java.util.List.of("stain", "film", "pipes", "lbm").indexOf(string("liquidFilm", "film").trim().toLowerCase(java.util.Locale.ROOT)));
      LIQUID_SURFACE = Math.max(0, java.util.List.of("sprites", "surface", "metaballs", "march", "aniso").indexOf(string("liquidSurface", "aniso").trim().toLowerCase(java.util.Locale.ROOT)));
      LIQUID_WIND_PCT = Math.max(0, Math.min(300, integer("liquidWindPct", 100)));
      LIQUID_AMOUNT_PCT = Math.max(10, Math.min(800, integer("liquidBloodPct", 100))); // 200 = the first releases' 100 (key liquidAmountPct; UserOptions.renamed)
      LIQUID_DISTANCE_PCT = Math.max(10, Math.min(200, integer("liquidDistancePct", 100))); // how far from the wound blood lands, of what the blow gives it (LiquidSource.slower)
      LIQUID_SPACING_MM = Math.max(8, Math.min(40, integer("liquidSpacingMm", 10)));
      LIQUID_DRY_S = Math.max(5, integer("liquidDrySeconds", 120));
      LIQUID_WASH_PCT = Math.max(0, Math.min(1000, integer("liquidWashPct", 100)));
      LIQUID_SURFACE_SCALE = Math.max(1, Math.min(4, integer("liquidSurfaceScale", 1)));
      LIQUID_RAIN = Math.max(0, java.util.List.of("off", "drops", "splash", "full").indexOf(string("liquidRain", "off").trim().toLowerCase(java.util.Locale.ROOT)));
      LIQUID_GROUND = bool("liquidGround", false);
      LIQUID_WATERS = bool("liquidWaters", false);
      LIQUID_STREAMS = bool("liquidStreams", true);
      LIQUID_GLASS = bool("liquidGlass", true);
      ROOF_DRIPS = bool("roofDrips", true);
      LIQUID_FRONT = bool("liquidFront", true);
      LIQUID_DEPTH = string("liquidDepth", "off");
      DEV_LIQUID_NO_DEPTH_TEST = bool("devLiquidNoDepthTest", false);
      LIQUID_GLASS_ROOFS = bool("liquidGlassRoofs", true);
      DEV_GLASS_ROOF_ALTERNATE = integer("devGlassRoofAlternate", 0);
      LIQUID_RAIN_DROPS = Math.max(200, Math.min(60000, integer("liquidRainDrops", 9000)));
      LIQUID_RAIN_CROWN = Math.max(2, Math.min(12, integer("liquidRainCrown", 5)));
      DEV_LIQUID_VIEW = integer("devLiquidView", 0);
      GLASS_SHATTER = bool("glassShatter", false);
      GLASS_SHATTER_MAX = Math.max(80, Math.min(3200, integer("glassShatterMax", 1600)));
      GLINTS = bool("glints", false);
      GROUND_TRACKS = bool("groundTracks", false);
      GROUND_TRACKS_PERSIST = bool("groundTracksPersist", true);
      GROUND_TRACKS_DAYS = Math.max(0.25F, Math.min(30F, decimal("groundTracksDays", string("groundTracksDays", "2"), 2F)));
      GRASS_REAL = bool("grassReal", false);
      GRASS_REAL_TRAILS = bool("grassRealTrails", true);
      GRASS_REAL_TRAIL_SECONDS = Math.max(1, Math.min(3600, integer("grassRealTrailSeconds", 45)));
      GRASS_REAL_DENSITY = integer("grassRealDensity", 14);
      GRASS_REAL_HEIGHT_PCT = integer("grassRealHeightPct", 100);
      GRASS_REAL_WIDTH_PCT = integer("grassRealWidthPct", 100);
      GRASS_REAL_LEAN_PCT = integer("grassRealLeanPct", 100);
      GRASS_REAL_GAIN_PCT = integer("grassRealGainPct", 100);
      GRASS_REAL_TUFTS = bool("grassRealTufts", true);
      GRASS_REAL_TUFT_HEIGHT_PCT = integer("grassRealTuftHeightPct", 100);
      GRASS_REAL_AO_PCT = integer("grassRealAoPct", 100);
      GRASS_REAL_FAR = string("grassRealFar", "raster").trim().toLowerCase(java.util.Locale.ROOT);
      GRASS_REAL_FAR_WIND = bool("grassRealFarWind", true);
      GRASS_REAL_FAR_WAVES = bool("grassRealFarWaves", true);
      GRASS_REAL_CALIBRATE = bool("grassRealCalibrate", true);
      GRASS_REAL_WAVE_ZERO_MEAN = bool("grassRealWaveZeroMean", true);
      DEV_GROUND_VIEW = integer("devGroundView", 0);
      // ground cover (pzopt.GroundCover, pzopt.Glints)
      GLINT_MODEL = string("glintModel", "db23iso").trim().toLowerCase(java.util.Locale.ROOT);
      GLINT_PASS = string("glintPass", "particles").trim().toLowerCase(java.util.Locale.ROOT);
      GLINT_PCT = Math.max(0, Math.min(400, integer("glintPct", 100)));
      GLINT_FLAKES = Math.max(4, Math.min(16384, integer("glintFlakes", 3072)));
      GLINT_ROUGH_PCT = Math.max(25, Math.min(400, integer("glintRoughPct", 100)));
      GLINT_TWINKLE_PCT = Math.max(25, Math.min(400, integer("glintTwinklePct", 100)));
      GLINT_SUN = bool("glintSun", true);
      GLINT_POINT = bool("glintPoint", true);
      GLINT_HDR_PCT = Math.max(0, Math.min(400, integer("glintHdrPct", 100)));
      DEV_GLINT_VIEW = integer("devGlintView", 0);
      GROUND_COVER_PLACEMENT = string("groundCoverPlacement", "bluenoise").trim().toLowerCase(java.util.Locale.ROOT);
      GROUND_COVER_ASSETS = string("groundCoverAssets", "mixed").trim().toLowerCase(java.util.Locale.ROOT);
      GROUND_COVER_FROST = bool("groundCoverFrost", true);
      GLINT_ASYNC = bool("glintAsync", true);
      GROUND_COVER_ASYNC = bool("groundCoverAsync", true);
      GROUND_COVER_WIND = bool("groundCoverWind", false);
      GROUND_REBAKE_PER_FRAME = Math.max(1, Math.min(32, integer("groundRebakePerFrame", 2)));
      DEV_GROUND_COVER_VIEW = integer("devGroundCoverView", 0);
      FOLIAGE_SWAY = bool("foliageSway", false);
      FOLIAGE_SWAY_PCT = Math.max(0, Math.min(400, integer("foliageSwayPct", 100)));
      FOLIAGE_SWAY_TAPS = Math.max(1, Math.min(4, integer("foliageSwayTaps", 1)));
      WIND_SPRITE_SWAY = bool("windSpriteSway", true);
      DEV_SWAY_VIEW = integer("devSwayView", 0);
      GOD_RAYS = bool("godRays", false);
      GOD_RAYS_STRENGTH_PCT = Math.max(0, Math.min(400, integer("godRaysStrengthPct", 100)));
      GOD_RAYS_HAZE_PCT = Math.max(0, Math.min(400, integer("godRaysHazePct", 100)));
      GOD_RAYS_DUST_PCT = Math.max(0, Math.min(400, integer("godRaysDustPct", 100)));
      GOD_RAYS_PATCH_PCT = Math.max(0, Math.min(200, integer("godRaysPatchPct", 100)));
      GOD_RAYS_METHOD = string("godRaysMethod", "volume").trim().toLowerCase(java.util.Locale.ROOT);
      GOD_RAYS_APERTURES = bool("godRaysApertures", true);
      GOD_RAYS_AP_DIRECT = bool("godRaysApDirect", true);
      GOD_RAYS_LOCAL = bool("godRaysLocal", true);
      GOD_RAYS_MOTES = bool("godRaysMotes", true);
      GOD_RAYS_SOFT_PCT = Math.max(0, Math.min(300, integer("godRaysSoftPct", 100)));
      GOD_RAYS_GLINT_PCT = Math.max(0, Math.min(300, integer("godRaysGlintPct", 100)));
      GOD_RAYS_PATCH_ROLLOFF = bool("godRaysPatchRolloff", true); // patch + dust toward the screen pass's white 0.917: the lamp shade in a shaft 54 -> 30 % clipped at 50 % scale, knee 55..85 alike (run art-hdr-r10; the first version aimed at 1.0 and changed nothing, r7 / r9)
      GOD_RAYS_PATCH_KNEE_PCT = Math.max(5, Math.min(95, integer("godRaysPatchKneePct", 70)));
      GOD_RAYS_LOCAL_METHOD = string("godRaysLocalMethod", "analytic").trim().toLowerCase(java.util.Locale.ROOT);
      GOD_RAYS_HAZE_MODE = string("godRaysHazeMode", "auto").trim().toLowerCase(java.util.Locale.ROOT);
      GOD_RAYS_LOCAL_PCT = Math.max(0, Math.min(400, integer("godRaysLocalPct", 100)));
      GOD_RAYS_DOOR_LEAF = bool("godRaysDoorLeaf", true);
      GOD_RAYS_DOOR_SWING_MS = Math.max(0, Math.min(2000, integer("godRaysDoorSwingMs", 350)));
      GOD_RAYS_SPILL = bool("godRaysSpill", true);
      GOD_RAYS_SPILL_PCT = Math.max(0, Math.min(400, integer("godRaysSpillPct", 100)));
      GOD_RAYS_CHAR_SHADOWS = bool("godRaysCharShadows", true);
      GOD_RAYS_DOOR_DUST_PCT = Math.max(0, Math.min(400, integer("godRaysDoorDustPct", 100)));
      GOD_RAYS_BOUNCE_PCT = Math.max(0, Math.min(400, integer("godRaysBouncePct", 0)));
      HDR_UI_NITS = integer("hdrUiNits", 0);
      HDR_PAPER_PCT = integer("hdrPaperPct", 100);
      HDR_PEAK_NITS = integer("hdrPeakNits", 0);
      HDR_ITM_PCT = integer("hdrItmPct", 50);
      HDR_BLOOM_PCT = integer("hdrBloomPct", 30);
      HDR_LIGHT_PCT = integer("hdrLightPct", 100);
      HDR_GLINT_PCT = integer("hdrGlintPct", 100);
      HDR_SUN_PCT = integer("hdrSunPct", 60);
      HDR_SATURATION_PCT = integer("hdrSaturationPct", 0);
      DARKNESS_FLOOR_PCT = integer("darknessFloorPct", 0);
      DARKNESS_FLOOR_BASEMENTS = bool("darknessFloorBasements", false);
      MEMORY_TINT = bool("memoryTint", false);
      MEMORY_TINT_PCT = integer("memoryTintPct", 70);
      MEMORY_LIGHT_PCT = integer("memoryLightPct", 10);
      COLOR_GRADING = bool("colorGrading", false);
      BRIGHT_HUE = bool("brightHue", false);
      COLOR_GRADING_PCT = integer("colorGradingPct", 100);
      COLOR_GRADING_NIGHT_PCT = integer("colorGradingNightPct", 100);
      PPL_TORCH_FEET_GLOW = bool("pplTorchFeetGlow", true);
      TORCH_SOURCE = bool("torchSource", false);
      TORCH_SOURCE_AIM = string("torchSourceAim", "look").trim().toLowerCase(java.util.Locale.ROOT);
      TORCH_SOURCE_HOLD = Math.max(0, integer("torchSourceHold", 15));
      TORCH_SOURCE_FRESH = bool("torchSourceFresh", true);
      TORCH_SOURCE_WALL_CLAMP = bool("torchSourceWallClamp", true);
      TORCH_SOURCE_VEHICLES = bool("torchSourceVehicles", true);
      TORCH_SOURCE_PITCH = bool("torchSourcePitch", true);
      SPRITE_FILTER = string("spriteFilter", "stock").trim().toLowerCase(java.util.Locale.ROOT);
      SPRITE_FILTER_MIN = string("spriteFilterMin", "rgssa2").trim().toLowerCase(java.util.Locale.ROOT);
      SPRITE_FILTER_SHARPNESS_PCT = integer("spriteFilterSharpnessPct", 100);
      SPRITE_FILTER_SKIP_EMPTY = bool("spriteFilterSkipEmpty", true);
      SPRITE_FILTER_LOD_BIAS_PCT = Math.max(0, Math.min(100, integer("spriteFilterLodBiasPct", 0)));
      SPRITE_FILTER_SPRITES = bool("spriteFilterSprites", true);
      SPRITE_FILTER_KERNEL = string("spriteFilterKernel", "box").trim().toLowerCase(java.util.Locale.ROOT);
      SPRITE_FILTER_MIP_TRIM = bool("spriteFilterMipTrim", true);
      SPRITE_FILTER_INTEGER_AA = bool("spriteFilterIntegerAa", false);
      SPRITE_FILTER_SHARP_MIPS = bool("spriteFilterSharpMips", false);
      SPRITE_FILTER_LINEAR_LIGHT = bool("spriteFilterLinearLight", false);
      OVERLAY_SAMPLING = bool("overlaySampling", false);
      OVERLAY = bool("overlay", false);
      OVERLAY_LOG = bool("overlayLog", false);
      CONSOLE_LOG = string("consoleLog", "all");
      Log.setLevel(CONSOLE_LOG);
      OVERLAY_STATS = string("overlayStats", "tails");
      OVERLAY_TREE = string("overlayTree", "5");
      OVERLAY_VERDICT = string("overlayVerdict", "detailed");
      OVERLAY_GRAPH = string("overlayGraph", "240");
      OVERLAY_FLAME = string("overlayFlame", "off");
      OVERLAY_POWER = bool("overlayPower", true);
      OVERLAY_TEXTURE = bool("overlayTexture", true);
      OVERLAY_REFRESH_MS = integer("overlayRefreshMs", 250);
      OVERLAY_GRAPH_HZ = integer("overlayGraphHz", 0);
      OVERLAY_FLAME_DEPTH = integer("overlayFlameDepth", 24);
      GAME_THREAD_PROFILE_HZ = integer("gameThreadProfileHz", 25);
      OVERLAY_MODS = string("overlayMods", "8");
      OVERLAY_MODS_FUNCTIONS = string("overlayModsFunctions", "3");
      OVERLAY_MODS_FLAME = bool("overlayModsFlame", true);
      OVERLAY_MODS_HZ = integer("overlayModsHz", 1000);
      OVERLAY_THREADS = bool("overlayThreads", false);
      OVERLAY_FPS_ONLY = bool("overlayFpsOnly", false);
      OVERLAY_RECORD_SECONDS = integer("overlayRecordSeconds", 0);
      OVERLAY_RECORD_DELAY = integer("overlayRecordDelay", 0);
      OVERLAY_RECORD_AUTO = integer("overlayRecordAuto", 0);
      OVERLAY_FONT = string("overlayFont", "auto");
      OVERLAY_CORNER = string("overlayCorner", "tl");
      OVERLAY_FPS_COLOR = bool("overlayFpsColor", false); // off since 2026-12-20: the panel is monochrome unless asked
      OVERLAY_FPS_FOLLOW_CAP = bool("overlayFpsFollowCap", true);
      OVERLAY_FPS_CAP_BLUE_PCT = integer("overlayFpsCapBluePct", 98);
      OVERLAY_FPS_CAP_GREEN_PCT = integer("overlayFpsCapGreenPct", 90);
      OVERLAY_FPS_CAP_YELLOW_PCT = integer("overlayFpsCapYellowPct", 50);
      OVERLAY_FPS_BLUE_ABOVE = integer("overlayFpsBlueAbove", 300);
      OVERLAY_FPS_GREEN_ABOVE = integer("overlayFpsGreenAbove", 150);
      OVERLAY_FPS_YELLOW_ABOVE = integer("overlayFpsYellowAbove", 100);
      OVERLAY_FPS_COLOR_BLUE = string("overlayFpsColorBlue", "blue");
      OVERLAY_FPS_COLOR_GREEN = string("overlayFpsColorGreen", "green");
      OVERLAY_FPS_COLOR_YELLOW = string("overlayFpsColorYellow", "yellow");
      OVERLAY_FPS_COLOR_RED = string("overlayFpsColorRed", "red");
      GROUND_TRACKS_LOOK = string("groundTracksLook", "bake").trim().toLowerCase(java.util.Locale.ROOT);
      GROUND_TRACKS_WATER = string("groundTracksWater", "auto").trim().toLowerCase(java.util.Locale.ROOT);
      GROUND_TRACKS_POM = bool("groundTracksPom", true);
      GROUND_TRACKS_SHADOW_STEPS = Math.max(0, Math.min(16, integer("groundTracksShadowSteps", 8)));
      GROUND_TRACKS_AO = bool("groundTracksAo", true);
      GROUND_TRACKS_STRENGTH_PCT = Math.max(0, Math.min(300, integer("groundTracksStrengthPct", 100)));
      GROUND_TRACKS_REBAKE_MS = Math.max(0, integer("groundTracksRebakeMs", 300));
      GROUND_TRACKS_REBAKES_PER_SEC = Math.max(0, integer("groundTracksRebakesPerSec", 12));
      GROUND_TRACKS_DECAY_MINUTES = Math.max(1, integer("groundTracksDecayMinutes", 30));
      GROUND_TRACKS_VEHICLES = bool("groundTracksVehicles", true);
      GROUND_TRACKS_FEET = bool("groundTracksFeet", true);
      GROUND_TRACKS_VEHICLES_PCT = Math.max(10, Math.min(300, integer("groundTracksVehiclesPct", 100)));
      GROUND_TRACKS_FEET_PCT = Math.max(25, Math.min(300, integer("groundTracksFeetPct", 100))); // (under 25 a runner's stride passes the gather's jump cut)
      GROUND_TRACKS_BODIES = bool("groundTracksBodies", true);
      GROUND_TRACKS_ON_GRASS_PCT = Math.max(0, Math.min(GroundStrength.MAX_PCT, integer("groundTracksOnGrassPct", 100)));
      GROUND_TRACKS_ON_DIRT_PCT = Math.max(0, Math.min(GroundStrength.MAX_PCT, integer("groundTracksOnDirtPct", 100)));
      GROUND_TRACKS_ON_SAND_PCT = Math.max(0, Math.min(GroundStrength.MAX_PCT, integer("groundTracksOnSandPct", 100)));
      GROUND_TRACKS_ON_GRAVEL_PCT = Math.max(0, Math.min(GroundStrength.MAX_PCT, integer("groundTracksOnGravelPct", 100)));
      GROUND_TRACKS_ON_SNOW_PCT = Math.max(0, Math.min(GroundStrength.MAX_PCT, integer("groundTracksOnSnowPct", 100)));
      GROUND_TRACKS_GRASS = bool("groundTracksGrass", true);
      GROUND_TRACKS_REALTIME = bool("groundTracksRealtime", true);
      DEV_GROUND_TRACKS_VIEW = integer("devGroundTracksView", 0);
      DEV_GROUND_TRACKS_COMP_BIAS_PCT = integer("devGroundTracksCompBiasPct", 5);
      DEV_GROUND_TRACKS_GRAVEL = bool("devGroundTracksGravel", true);
      DEV_GROUND_TRACKS_RIG_SECONDS = integer("devGroundTracksRigSeconds", 0);
      DEV_GROUND_TRACKS_LOG = bool("devGroundTracksLog", false);
      DEV_GROUND_TRACKS_SNOW_ROADS = bool("devGroundTracksSnowRoads", true);
      DEV_GROUND_MOVERS_SYNC = bool("devGroundMoversSync", false);
      DEV_GROUND_TRACKS_RIG = integer("devGroundTracksRig", 0);
      DEV_GROUND_TRACKS_TIME_SCALE = Math.max(1, integer("devGroundTracksTimeScale", 1));
      DEV_GROUND_TRACKS_WET_PCT = integer("devGroundTracksWetPct", -1);
      // The game-thread wall pass's keys (gtw, 2026-12-04; live since 2026-12-06): Performance keys that apply while the game
      // runs. Each class re-reads them per frame or re-derives its state at its own switch-over point (pzopt.GtwLive lists
      // them and does the switch-overs that cannot wait for the next frame). A Performance category switch that gates one of
      // them still acts on the next launch: raw() reads those switches as they were at boot (PERFORMANCE_MASTERS_AT_BOOT).
      WAIT_WAKE = bool("waitWake", false);
      WAIT_TIMER_SLACK_NS = Math.max(0, integer("waitTimerSlackNs", 1000));
      BATCH_INLINE = bool("batchInline", false);
      BATCH_INLINE_US = Math.max(0, integer("batchInlineUs", 50));
      BATCH_INLINE_TASKS = Math.max(0, integer("batchInlineTasks", 0));
      BATCH_WAKE_DIRECT = bool("batchWakeDirect", false);
      BATCH_JOIN_WAKE = bool("batchJoinWake", true);
      BATCH_INLINE_ASYNC = bool("batchInlineAsync", true);
      LUA_SILENT_COMBINED = bool("luaSilentCombined", true);
      ZOMBIE_LADDER = bool("zombieLadder", false);
      ZOMBIE_LADDER_TARGET_FPS = Math.max(0, integer("zombieLadderTargetFps", 0));
      ZOMBIE_LADDER_NEAR = Math.max(0, integer("zombieLadderNear", 8));
      ZOMBIE_LADDER_MAX_DROP = Math.max(0, Math.min(3, integer("zombieLadderMaxDrop", 2)));
      ZOMBIE_OFFSCREEN_MIN = bool("zombieOffscreenMin", false);
      ZOMBIE_OFFSCREEN_TIER = Math.max(0, Math.min(3, integer("zombieOffscreenTier", 2)));
      ZOMBIE_TIER_LATCH = bool("zombieTierLatch", false);
      ZOMBIE_RATE_FLOOR = bool("zombieRateFloor", false);
      ZOMBIE_RATE_FLOOR_HZ = Math.max(1, integer("zombieRateFloorHz", 60));
      ZOMBIE_SEPARATE_SCALE = bool("zombieSeparateScale", false);
      ZOMBIE_GROUP_TICK = bool("zombieGroupTick", false);
      ANIMAL_LOS_SNAPSHOT = bool("animalLosSnapshot", true);
      ANIMAL_LOS_SNAPSHOT_EXACT = bool("animalLosSnapshotExact", false);
      TILE_RECORD_PARALLEL = bool("tileRecordParallel", true);
      LUA_JIT_EXCLUDE = string("luaJitExclude", "");
      LUA_JIT_CONTAIN = bool("luaJitContain", false);
      EXTRA_FRAMES = bool("extraFrames", false);
      int rate = Math.max(0, integer("simRateHz", 0));
      SIM_RATE_HZ = rate == 0 && EXTRA_FRAMES ? EXTRA_FRAMES_HZ : rate;
      SIM_LOCK_FPS = bool("simLockFps", true);
      SIM_STEP_NOMINAL = bool("simStepNominal", true);
      SIM_INTERP = bool("simInterp", false) | EXTRA_FRAMES;
      SIM_SLICE = bool("simSlice", true);
      SIM_SLICE_STEP = bool("simSliceStep", true);
      SIM_SLICE_NEAR = Math.max(0, integer("simSliceNear", 5));
      SIM_SLICE_MIN = Math.max(1, integer("simSliceMin", 32));
      loadingLive = false;
   }

   public static final int OVERLAY_KEY = integer("overlayKey", 67); // LWJGL 2 code, 67 = F9; used when the Lua binding is absent
   public static final int OVERLAY_RECORD_KEY = integer("overlayRecordKey", 66); // 66 = F8: starts / ends a recording when the Lua binding is absent

   private Config() {
   }

   private static Properties load() {
      Properties p = new Properties();
      File f = new File("pzopt.properties"); // cwd is the install dir when launched by ProjectZomboid64.exe
      if (f.isFile()) {
         try (InputStream in = new FileInputStream(f)) {
            p.load(in);
         } catch (Exception e) {
            Log.warn("could not read " + f.getAbsolutePath() + ": " + e);
         }
      }
      // a built-in benchmark pass pins its settings like pzopt.properties (BenchPlan: stock pass, hidden overlay, ...)
      for (java.util.Map.Entry<String, String> e : BenchPlan.configPins().entrySet()) {
         if (p.getProperty(e.getKey()) == null) {
            p.setProperty(e.getKey(), e.getValue());
         }
      }
      return p;
   }

   /** -Dpzopt.<key>, then the install dir's pzopt.properties, then the player's options.ini. */
   private static String raw(String key) {
      String v = System.getProperty("pzopt." + key);
      if (v == null) {
         v = props.getProperty(key);
      }
      if (v != null) {
         return v;
      }
      String[] gate = GATED.get(key);
      if (gate != null) {
         for (int i = 1; i < gate.length; i++) {
            if (!masterOn(gate[i])) {
               return gate[0];
            }
         }
      }
      v = userProps.getProperty(key);
      if (v == null && compatProps != null) {
         v = compatProps.getProperty(key);
      }
      return v != null ? v : governed.get(key);
   }

   /**
    * pzopt.Governor: the value of a live key while nothing above it sets one (null = take it back). Returns whether the
    * value in force moves with it (the caller reloads): false for a key the player, a pin, a category switch or a mod's patches hold.
    */
   static boolean govern(String key, String value) {
      if (!isLive(key)) {
         return false;
      }
      String before = raw(key);
      if (value == null) {
         governed.remove(key);
      } else {
         governed.put(key, value);
      }
      return !java.util.Objects.equals(before, raw(key));
   }

   /** -D, pzopt.properties, then options.ini: a key read before the mod-compat layer exists (modCompat itself). */
   private static String upper(String key) {
      String v = System.getProperty("pzopt." + key);
      if (v == null) {
         v = props.getProperty(key);
      }
      return v != null ? v : userProps.getProperty(key);
   }

   /** A master switch (a group's or a category's), read through the usual order; on unless "false". */
   private static boolean masterOn(String master) {
      Boolean boot = PERFORMANCE_MASTERS_AT_BOOT.get(master); // a Performance category switch: next launch (see the map)
      if (boot != null) {
         return boot;
      }
      String v = raw(master);
      return v == null || !v.trim().equalsIgnoreCase("false");
   }

   private static java.util.Map<String, String[]> gated() {
      java.util.Map<String, String[]> m = new java.util.HashMap<>();
      String[][] groups = {
         // the switch of each feature on the Enhancements tab; the rest of each section only tunes it
         {"enhancementsEnabled", "upscaler", "off", "dynRes", "false", "spriteFilter", "stock", "hdr", "false", "hdrAuto", "false",
            "ambientOcclusion", "false", "sunShadows", "false", "reflections", "false", "ripples", "false", "bloodWet", "false", "glassShatter", "false", "liquidBlood", "false", "liquidRain", "off", "liquidGround", "false", "liquidWaters", "false", "liquidBodies", "false", "liquidCars", "false", "liquidTracks", "false", "liquidBleeding", "false", "occludedZombieOutlines", "false", "ragdollJoints", "false", "ragdollMuscles", "false", "ragdollSolid", "false", "ragdollSettle", "false", "ragdollForce", "false", "ragdollStairs", "false", "ragdollMelee", "false", "ragdollDrag", "false", "ragdollPile", "false", "ragdollLimbs", "false", "ragdollHalves", "false", "ragdollMomentum", "false", "physicsOriginNear", "false", "hitBrakingFix", "false", "darknessFloorPct", "0",
            "memoryTint", "false", "colorGrading", "false", "brightHue", "false", "pixelLight", "false", "godRays", "false", "foliageSway", "false", "relief", "false", "carGlass", "false",
            "torchSource", "false", "mirrors", "false", "voxelLight", "false", "realHair", "false", "realTrees", "false", "realBushes", "false", "realCrops", "false", "realPlants", "false", "realGarden", "false", "realVines", "false", "plantLight", "false", "plantAo", "false",
            "groundHexTiling", "false", "groundMacroPct", "0", "groundHeightBlend", "false", "groundScatter", "false", "glints", "false", "groundTracks", "false", "grassReal", "false", "groundNormals", "false",
            "sound3d", "false"},
         // everything that makes the overlay measure or show (Overlay.configure; harness runs still measure)
         {"profilerEnabled", "overlaySampling", "false", "overlay", "false", "overlayLog", "false"},
         // The Visuals categories: the same feature switches, by category (a key is off when either switch is off)
         {"catImageEnabled", "upscaler", "off", "dynRes", "false", "spriteFilter", "stock", "hdr", "false", "hdrAuto", "false"},
         {"catLightEnabled", "pixelLight", "false", "torchSource", "false", "sunShadows", "false", "ambientOcclusion", "false", "godRays", "false", "voxelLight", "false"},
         {"catReflEnabled", "reflections", "false", "ripples", "false", "mirrors", "false", "carGlass", "false", "bloodWet", "false", "glassShatter", "false", "liquidBlood", "false", "liquidRain", "off", "liquidGround", "false", "liquidWaters", "false", "liquidBodies", "false", "liquidCars", "false", "liquidTracks", "false", "liquidBleeding", "false"},
         {"catAtmosEnabled", "darknessFloorPct", "0", "memoryTint", "false", "colorGrading", "false", "brightHue", "false", "foliageSway", "false", "relief", "false",
            "occludedZombieOutlines", "false", "realTrees", "false", "realBushes", "false", "realCrops", "false", "realPlants", "false", "realGarden", "false", "realVines", "false", "plantLight", "false", "plantAo", "false"},
         {"catCharacterEnabled", "realHair", "false"},
         {"catRagdollEnabled", "ragdollJoints", "false", "ragdollMuscles", "false", "ragdollSolid", "false", "ragdollSettle", "false", "ragdollForce", "false", "ragdollStairs", "false", "ragdollMelee", "false", "ragdollDrag", "false", "ragdollPile", "false", "ragdollLimbs", "false", "ragdollHalves", "false", "ragdollMomentum", "false", "physicsOriginNear", "false", "hitBrakingFix", "false"},
         {"catGroundEnabled", "groundHexTiling", "false", "groundMacroPct", "0", "groundHeightBlend", "false", "groundScatter", "false", "glints", "false", "groundTracks", "false", "grassReal", "false", "groundNormals", "false"},
         {"catSoundEnabled", "sound3d", "false"},
         // The Performance categories: each key at its stock value (the tab's "off = stock" / "0 = stock" entries). Left
         // out: tuning numbers of a gated switch (inert once it is off), the worker pools shared across categories
         // (parallel, workers, loadWorkers, frameThreads, charDrawThreads, fileThreads), guards against races and stock
         // crashes (guardedCallbacks, modelLockPerInstance, entityUpdateSafeStates, ragdollCorpseGuard, ragdollQuitSweep,
         // luaWorkerGate), and what is not an optimization (mod compatibility, the multiplayer checksum, updates, the
         // garbage collector's launcher settings).
         {"catSmoothEnabled", "presentPacing", "off", "limiterSleep", "false", "frameClockSmooth", "false", "borderlessFullscreen", "false",
            "vrr", "off", "vrrCap", "false", "macGlCore", "false", "macPresent", "off", "inputLatch", "false", "keyboardFresh", "false",
            "reflexSleep", "false", "reflexBoost", "false", "reflexCapFps", "0", "vblankLock", "false", "gpuMaxFrames", "0",
            "frameStartGate", "false", "vsyncAdaptive", "false", "cursorLatch", "false", "aimHoldMs", "150",
            "frameQueue", "false", "simRateHz", "0", "extraFrames", "false", "focusEvents", "false", "governor", "false"},
         {"catDriveEnabled", "vehicleSmooth", "off", "driveCameraLate", "false", "driveLookSmooth", "false", "vehicleLightHold", "false", "cameraScreenPixels", "false", "cameraWholePixels", "false",
            "physicsStepHz", "100", "physicsStepMode", "fixed", "wake", "false", "chunkHandoffDivisor", "0", "hotsaveStaged", "false",
            "hotsaveIntervalSec", "0", "chunkGridWidth", "0", "driveTreeCutaway", "true", "treeRebakeLazy", "false", "treeCutawayReach", "false",
            "handoffRecalcFast", "false", "propIdCache", "false", "slackWork", "false",
            "luaLoadStream", "false", "luaLoadPrefilter", "false", "luaLoadBatch", "false", "luaLoadNoopSkip", "false", "mapObjectsFast", "false",
            "handoffBudgetPct", "0", "handoffPreSplit", "false", "handoffMidSplit", "false", "handoffChunkRand", "false",
            "genSkipLater", "false", "genNoiseMemo", "false", "genRegexCache", "false", "genNoiseGpu", "false", "genNoiseAheadCpu", "false",
            "genFastSimplex", "false"},
         {"catWorldEnabled", "treesInChunkTexture", "false", "treeBakePass", "false", "treeAppend", "false", "windowsInChunkTexture", "false",
            "translucentTilesInChunkTexture", "false", "windSpriteSway", "false", "curtainDepthNudgePct", "0", "bakeScheduler", "false",
            "bakeBudgetAdaptive", "false", "occlusionGrantedOnly", "false", "bakeMipLevels", "0", "renderChunkTopUp", "0", "bakeBudget", "0",
            "rebakeBudget", "0", "zoomRetain", "false", "zoomEaseMs", "0", "bloodBake", "off", "bloodAppend", "false", "bloodFadeFix", "false",
            "bloodRebakeCoalesceMs", "0", "fliesToggleFix", "false", "persistentVbo", "false", "persistentVboSlots", "1", "vboBatchKb", "4",
            "vboFastQuads", "false",
            "bakeNoSync", "false", "tileRecordParallel", "false", "tileRecordVisuals", "false",
            // the Minecraft-mod pass's switches (2026-12-06, in the menu since): their tuning numbers are left alone
            "compositeCull", "", "compositeMdi", "false", "keepPicture", "false", "keepEffects", "false", "keepHold", "false", "bakeSkipSame", "false", "plantHold", "false", "plantLayer", "false", "swayOneTarget", "false", "ringSharedIndex", "false", "glViewportMemo", "false", "glNoError", "false", "programCache", "false",
            "shaderParallelCompile", "false", "farLod", "false", "farLodConvert", "false", "chunkShrink", "false", "lodImpostors", "false",
            "lodBeyond", "false", "visSquareCull", "false", "visItemMinPx", "0", "visTreeCull", "0", "bakeAheadMs", "0", "rebakeSettleMs", "0",
            "exactFramebuffers", "false", "emptyLevelSkip", "false", "floorDecalsDry", "false"},
         {"catWeatherEnabled", "cloudFlatten", "false", "screenLean", "false", "screenLeanGraded", "false", "lightInfoChunkGate", "false", "lightInfoOncePerFrame", "false", "lightSwitchCheckFrames", "0",
            "visBlurReduce", "false", "visConeFast", "false", "visConeCull", "false", "visConeTiles", "false", "visConeMemory", "false", "lightingBudget", "0", "lightingRebakeMs", "0", "losLightPrefetch", "false", "cutawayFast", "false",
            "roofHideDebounceFrames", "0", "cutawayRadius", "0", "cutawayVisitPrefilter", "false", "cutawayInvalidateChanged", "false",
            "gridStackInterval", "0", "occlusionSkipLightingOnly", "false", "visPolyAsync", "false", "translucentOrderCache", "false",
            "fogPass", "false", "weatherMaskIdleSkip", "false", "weatherFxScalePct", "100", "rainTiles", "false", "puddleCache", "false",
            "rainSplashesFast", "false", "puddleEarlyZ", "false", "puddleVbo", "false",
            "lightingRelitFarBudget", "0", "checkLightsSet", "false", "visSplashCull", "false", "visSplashBatch", "false", "visSplashIdle", "false", "fireLampShare", "0"},
         {"catZombiesEnabled", "pathAnswerMs", "0", "animBonesParallel", "false", "actionEvalParallel", "false", "charDrawPrep", "false", "animatorParallel", "false",
            "headOnWorker", "false", "animatorPipeline", "false", "animBatchAsync", "false", "lightingReadParallel", "false",
            "separateParallel", "false", "skinTransformsPrecompute", "false", "skinPalettePrecompute", "false", "shadowPrep", "false",
            "aoContextParallel", "false", "playerLosFast", "false", "ecsLookupFast", "false", "actionConditionFast", "false",
            "zombieCullSortFast", "false", "vehicleCull", "false", "zombieSpotFast", "false", "zombieAtlasFast", "false", "separateFast", "false",
            "edgeTestFast", "false", "sleepCheckMemo", "false", "stateParamMemo", "false", "actionGroupCache", "false", "boneIndexCache", "false",
            "lazyPose", "false", "poolStatsBatched", "false", "actionSnapshotFilter", "false", "emitterParamSkip", "false",
            "profilerThreadMemo", "false", "zombieLodDynamic", "false", "zombieSimLodTiles", "0", "zombieCheckSpread", "0",
            "entityUpdateParallel", "false", "entityUpdatePipeline", "false", "emitterDefer", "false", "physicsDefer", "false",
            "animalLosFast", "false", "renderPrepParallel", "false", "pplPackParallel", "false", "pplTorchNearChunk", "false",
            "schedulerClassifyParallel", "false", "zombieStatsFold", "false",
            "postupdateParallel", "false", "randPerWorker", "false", "randWorkerAhead", "false", "playerLosParallel", "false", "schedulerFillParallel", "false",
            "lookupMemo", "false", "nearVehicleGrid", "false", "renderLastFast", "false", "separateEdgeCache", "false", "luaSilentSkip", "false",
            "luaZombieLod", "false", "luaZombieHz", "0", "luaZombieBudgetUs", "0", "luaZombieDirtySkip", "false", "luaZombieBatchApi", "false", "luaZombieCostShare", "false",
            "luaCollideDedupe", "false", "ragdollGate", "false", "bodyModelCache", "false", "hordeBatch", "off", "atlasBatch", "false", "renderPrewarm", "false",
            "bodyAtlasPrewarm", "false", "zombieLodSpriteLight", "0", "zombieFirstSightSprite", "false", "zombieSpawnSpread", "false",
            "burstGovernor", "false", "luaSilentCombined", "false", "animalLosSnapshot", "false", "zombieOffscreenMin", "false",
            "zombieGroupTick", "false",
            "actionEvalChange", "0", "boneMathFast", "false", "conditionDirect", "false", "frameWorkersFewCores", "false", "profilerOffSkip", "false", "unseenNoDraw", "false", "unseenNoBones", "false",
            "zombieUnseenMin", "false", "calmZombies", "false", "zombieCameraCull", "false", "zombieLadder", "false", "zombieTierLatch", "false", "zombieRateFloor", "false",
            "zombieSeparateScale", "false",
            // the three code passes (merge-all 2026-12-18, Zombies and hordes > Faster containers / Faster loops and conditions):
            // containers (each family and dsFast, all of them), loops, conditions (the agent reads catZombiesEnabled itself)
            "dsFast", "false", "dsSnapshot", "false", "dsEcs", "false", "dsReused", "false", "dsMoveMember", "false", "dsActionStack", "false",
            "dsPool", "false", "dsTraits", "false", "dsStats", "false", "dsObjectList", "false", "dsLevelData", "false", "dsVocals", "false",
            "dsItemTags", "false", "dsProgramId", "false", "dsRingOps", "false", "dsSplash", "false", "dsSpriteFlags", "false", "dsBuckets", "false",
            "dsShaderParams", "false", "dsUniforms", "false", "dsTileProps", "false", "dsLuaFunction", "false", "dsOwn", "false",
            "dsChunkLists", "false", "dsShaderById", "false", "dsKeyBindings", "false", "dsScriptBucket", "false", "dsObjectPools", "false",
            "dsMatrixStacks", "false", "dsStreamPools", "false", "dsKeyframes", "false", "dsStateParams", "false", "dsTileProperties", "false",
            "dsSharedTextures", "false", "dsActionTags", "false", "dsActionEvents", "false", "dsAnimEvents", "false", "dsTracks", "false",
            "dsAnimNodes", "false", "dsSharedChunks", "false", "dsMetaRooms", "false", "dsModules", "false", "dsSeparateWalk", "false",
            "dsScriptNames", "false", "dsLookupMemo", "false", "dsListeners", "false", "dsSquareObjects", "false", "dsChunkSounds", "false",
            "dsStaticNames", "false", "dsReplay", "false", "dsBoneMaps", "false", "dsMoodles", "false", "dsRagdollSquares", "false",
            "dsSorts", "false", "dsSubModels", "false", "dsLampWalk", "false",
            "loops", "none", "branches", "off"},
         {"catLoadEnabled", "noLoadingScreen", "false", "resumeShot", "false", "centerFirstLoad", "false", "noLoadFade", "false",
            "noIntroWait", "false", "noClickToStart", "false", "aotCache", "false", "fmodAsync", "false", "preloadAnimSets", "false", "animalPreload", "false",
            "bootPump", "false", "earlyModels", "false", "luaPrecompile", "false", "animClipCache", "false", "packIndex", "false",
            "fileListFast", "false", "scriptParserFast", "false", "itemParamSwitch", "false", "earlyTilePacks", "false", "parallelDepthMaps", "false",
            "loaderCpuFixes", "false", "shaderCache", "false", "shaderWarmup", "false", "mipmapArrays", "false", "tileDefPreload", "false",
            "skipIdChecks", "false", "voronoiFast", "false", "texCompress", "driver", "textureBufferMb", "64",
            "bootSpecsAsync", "false", "bootParseAsync", "false"},
         {"catUiEnabled", "uiRetained", "false", "uiRetainedChildren", "false", "uiTickStagger", "false", "uiLuaFast", "false", "contextMenuFast", "false",
            "hotsaveWarmup", "false", "mapStreetCache", "false", "mapStreetMemo", "false", "mapVisitedFast", "false", "mapCellFast", "false", "luaIndexCache", "false",
            "luaInternConstants", "false", "luaSkipEmpty", "false", "luaJit", "false", "luaJavaFast", "false", "luaFastTable", "false",
            "luaPatternFast", "false", "luaStringFast", "false"},
         {"catSystemEnabled", "corePlacement", "off", "gpuPstate", "off", "jitSteady", "false", "lightingSyncPark", "false",
            "audioLimiter", "false", "soundTickHz", "0", "emitterIdleSkip", "false", "worldSoundCleanupFast", "false", "hearingHoist", "false",
            "soundZoneCache", "false", "worldSoundFast", "false",
            "workerQosMac", "utility",
            "luaEventDispatchFast", "false", "luaEventSkipEmpty", "false", "luaTickHz", "0", "luaTickAdaptive", "off", "luaTickInputWake", "false", "luaErrorThrottle", "0",
            "ferriteKeyframeShare", "false", "ferriteSlotKeys", "false", "allocStreams", "false", "allocBoxing", "false", "allocStrings", "false",
            "allocScratch", "false", "allocItemWeight", "false", "allocOwn", "false", "lightTablesTrim", "false", "textureKeepAlive", "false", "lightEngine", "native"},
      };
      // key -> {value while a master is off, its masters...}
      for (String[] g : groups) {
         for (int i = 1; i < g.length; i += 2) {
            String[] gate = m.get(g[i]);
            if (gate == null) {
               m.put(g[i], new String[] {g[i + 1], g[0]});
            } else if (!gate[0].equals(g[i + 1])) {
               throw new IllegalStateException("gated key " + g[i] + ": " + gate[0] + " under " + gate[1] + ", " + g[i + 1] + " under " + g[0]);
            } else {
               String[] more = java.util.Arrays.copyOf(gate, gate.length + 1);
               more[gate.length] = g[0];
               m.put(g[i], more);
            }
         }
      }
      return m;
   }

   /** The keys a master switch (a group's or a category's) turns off, or null when {@code key} is not one. */
   static java.util.List<String> gatedBy(String key) {
      java.util.List<String> keys = null;
      for (java.util.Map.Entry<String, String[]> e : GATED.entrySet()) {
         String[] gate = e.getValue();
         for (int i = 1; i < gate.length; i++) {
            if (gate[i].equals(key)) {
               if (keys == null) {
                  keys = new java.util.ArrayList<>();
               }
               keys.add(e.getKey());
               break;
            }
         }
      }
      return keys;
   }

   /** The value a gated key reads while one of its masters is off (tests), or null when no master gates it. */
   static String gatedValue(String key) {
      String[] gate = GATED.get(key);
      return gate == null ? null : gate[0];
   }

   private static <T> T register(String key, T effective, T def) {
      REGISTRY.put(key, new String[] {String.valueOf(effective), String.valueOf(def)});
      if (loadingLive) {
         LIVE.add(key);
      }
      return effective;
   }

   private static boolean bool(String key, boolean def) {
      String v = raw(key);
      return register(key, v == null ? def : Boolean.parseBoolean(v.trim()), def);
   }

   private static String string(String key, String def) {
      String v = raw(key);
      return register(key, v == null ? def : v.trim(), def);
   }

   /** {@code v}, the value of {@code key}, as a number that may have a fraction. */
   private static float decimal(String key, String v, float def) {
      try {
         float f = Float.parseFloat(v);
         if (!Float.isNaN(f)) {
            return f;
         }
      } catch (NumberFormatException e) {
         // (below)
      }
      Log.warn("bad number for " + key + ": " + v + "; using " + def);
      return def;
   }

   private static int parseInt(String key, String v, int def) {
      try {
         return Integer.parseInt(v.trim());
      } catch (NumberFormatException e) {
         Log.warn("bad integer for " + key + ": " + v + "; using " + def);
         return def;
      }
   }

   /** A per-surface AO strength: its own key, else the old single {@code aoStrengthPct} (options files from before 2026-09-25). */
   private static int aoStrength(String key) {
      String v = raw(key);
      return register(key, v == null ? AO_STRENGTH_PCT : parseInt(key, v, AO_STRENGTH_PCT), 100);
   }

   private static int[] intList(String csv) {
      if (csv == null || csv.isBlank()) {
         return new int[0];
      }
      String[] parts = csv.split(",");
      int[] out = new int[parts.length];
      for (int i = 0; i < parts.length; i++) {
         out[i] = Integer.parseInt(parts[i].trim());
      }
      return out;
   }

   private static int pow2Clamp(int v, int lo, int hi) {
      int p = lo;
      while (p < hi && p < v) {
         p <<= 1;
      }
      return p;
   }

   private static int integer(String key, int def) {
      String v = raw(key);
      if (v == null) {
         return register(key, def, def);
      }
      try {
         return register(key, Integer.parseInt(v.trim()), def);
      } catch (NumberFormatException e) {
         Log.warn("bad integer for " + key + ": " + v + "; using " + def);
         return register(key, def, def);
      }
   }

   // --- options tab (Options > Optimizations; see UserOptions) --------------------------------

   /** Every key whose value in force differs from the build's default, sorted (the benchmark's settings fingerprint). */
   public static java.util.TreeMap<String, String> nonDefault() {
      java.util.TreeMap<String, String> m = new java.util.TreeMap<>();
      synchronized (Config.class) {
         for (java.util.Map.Entry<String, String[]> e : REGISTRY.entrySet()) {
            if (!java.util.Objects.equals(e.getValue()[0], e.getValue()[1])) {
               m.put(e.getKey(), e.getValue()[0]);
            }
         }
      }
      return m;
   }

   /** Is this one of the keys read at init? */
   public static boolean knows(String key) {
      return key != null && REGISTRY.containsKey(key);
   }

   /** The build's default of a key read at init, null for an unknown key (the benchmark's run comparison). */
   public static String defaultOf(String key) {
      synchronized (Config.class) {
         String[] v = key == null ? null : REGISTRY.get(key);
         return v == null ? null : v[1];
      }
   }

   /** Does a change of this key apply while the game runs ({@link #reloadLive}) rather than on the next launch? */
   public static boolean isLive(String key) {
      return key != null && LIVE.contains(key);
   }

   /**
    * The player changed {@code key} (UserOptions.set, game thread): when it is a live key, re-read every live key
    * through the usual -D > pzopt.properties > options.ini order and return true; the caller then lets the classes
    * that derive state from them know. A key pinned by -D or pzopt.properties keeps its pinned value.
    */
   static synchronized boolean reloadLive(String key) {
      if (!isLive(key)) {
         return false;
      }
      loadLive();
      return true;
   }

   /** The value in force now (since boot for every key but the live ones; before the clamps some keys apply), or null for an unknown key. */
   public static String value(String key) {
      String[] r = key == null ? null : REGISTRY.get(key);
      return r == null ? null : r[0];
   }

   /** The build's default on this machine, or null for an unknown key. */
   public static String defaultValue(String key) {
      String[] r = key == null ? null : REGISTRY.get(key);
      return r == null ? null : r[1];
   }

   /**
    * What pins the key above the player's options.ini: "-Dpzopt.<key>" or "pzopt.properties",
    * or null when the menu choice is what counts.
    */
   public static String pinnedBy(String key) {
      if (key == null) {
         return null;
      }
      if (System.getProperty("pzopt." + key) != null) {
         return "-Dpzopt." + key;
      }
      return props.getProperty(key) != null ? "pzopt.properties" : null;
   }

   /** min(4, cores - 1); 1 on 4 cores or fewer, where a pool only competes with the game, lighting and render threads. */
   static int defaultWorkers(int cores) {
      return cores <= 4 ? 1 : Math.min(4, cores - 1);
   }

   /** At least 1, and never the full processor count: the render thread keeps one core. */
   static int clampWorkers(int requested) {
      int max = Math.max(1, Runtime.getRuntime().availableProcessors() - 1);
      return Math.max(1, Math.min(requested, max));
   }

   /** May the per-frame batches use the frame workers: a chunk pool wider than one, or (frameWorkersFewCores) more than one frame worker. */
   public static boolean frameWorkersOn() {
      return effectiveWorkers() > 1 || FRAME_WORKERS_FEW_CORES && PARALLEL && Overrides.enabled() && Math.min(FRAME_THREADS, CPUS - 1) > 1;
   }

   /** Effective pool width: 1 when parallelism is switched off or the build guard tripped. */
   public static int effectiveWorkers() {
      return PARALLEL && Overrides.enabled() ? WORKERS : 1;
   }

   /** Wake-on-enqueue is also off when the build guard tripped, so a mismatched build is fully stock. */
   public static boolean effectiveWake() {
      return WAKE && Overrides.enabled();
   }

   public static String describe() {
      return "parallel=" + PARALLEL + " workers=" + WORKERS + " (effective " + effectiveWorkers() + ", cores "
            + Runtime.getRuntime().availableProcessors() + ") wake=" + WAKE + " (effective " + effectiveWake() + ") chunkGridWidth=" + CHUNK_GRID_SETTING + " instrument=" + INSTRUMENT + " dev=" + DEV + " luaChecksumExempt=" + LUA_CHECKSUM_EXEMPT
            + " pathAnswerMs=" + PATH_ANSWER_MS + " rebakeSettleMs=" + REBAKE_SETTLE_MS + " randWorkerAhead=" + RAND_WORKER_AHEAD + " translucentCache=" + TRANSLUCENT_CACHE + " hotsaveIntervalSec=" + HOTSAVE_INTERVAL_SEC + " persistentVbo=" + PERSISTENT_VBO + " persistentVboSlots=" + PERSISTENT_VBO_SLOTS + " persistentVboFrameSync=" + PERSISTENT_VBO_FRAME_SYNC + " persistentVboTrustFrames=" + PERSISTENT_VBO_TRUST_FRAMES + " seamSpread=" + SEAM_SPREAD + " fliesToggleFix=" + FLIES_TOGGLE_FIX + " bakeMipLevels=" + BAKE_MIP_LEVELS + " occlusionRetain=" + OCCLUSION_RETAIN + " bakeScheduler=" + BAKE_SCHEDULER + " bakeFrameBudget=" + BAKE_FRAME_BUDGET + " bakeArrivalQuota=" + BAKE_ARRIVAL_QUOTA + " seamDirections=" + SEAM_DIRECTIONS + " chunkHandoffSlack=" + CHUNK_HANDOFF_SLACK + " propIdCache=" + PROP_ID_CACHE + " handoffRecalcFast=" + HANDOFF_RECALC_FAST + " handoffRecalcMemo=" + HANDOFF_RECALC_MEMO + " handoffRecalcParallel=" + HANDOFF_RECALC_PARALLEL + " occlusionGrantedOnly=" + OCCLUSION_GRANTED_ONLY + " occlusionCountParallel=" + OCCLUSION_COUNT_PARALLEL + " kidsRoomMemo=" + KIDS_ROOM_MEMO + " lightingNewChunkBudget=" + LIGHTING_NEW_CHUNK_BUDGET + " bakeBudgetAdaptive=" + BAKE_BUDGET_ADAPTIVE + " bakeFrameBudgetMin=" + BAKE_FRAME_BUDGET_MIN + " bakeBudgetPct=" + BAKE_BUDGET_LOW_PCT + "/" + BAKE_BUDGET_HIGH_PCT + " bakeFrameBudgetHard=" + BAKE_FRAME_BUDGET_HARD + " bakeSmooth=" + BAKE_SMOOTH + "/" + BAKE_SMOOTH_MIN + " bakeDeadlinePct=" + BAKE_DEADLINE_PCT + " bakeMaxWait=" + BAKE_MAX_WAIT_CUTAWAY + "/" + BAKE_MAX_WAIT_ARRIVAL + "/" + BAKE_MAX_WAIT_STRONG + "/" + BAKE_MAX_WAIT_REDRAW + "/" + BAKE_MAX_WAIT_LIGHT + " seamRebakeBudget=" + SEAM_REBAKE_BUDGET + " seamHeavyBakes=" + SEAM_HEAVY_BAKES + " seamMaxFrames=" + SEAM_MAX_FRAMES + " treesInChunkTexture=" + TREES_IN_CHUNK_TEXTURE + " windowsInChunkTexture=" + WINDOWS_IN_CHUNK_TEXTURE + " translucentTilesInChunkTexture=" + TRANSLUCENT_TILES_IN_CHUNK_TEXTURE + " glassTilesPerFrame=" + GLASS_TILES_PER_FRAME + " floorDecalsPerFrame=" + FLOOR_DECALS_PER_FRAME + " translucentGridsPerFrame=" + TRANSLUCENT_GRIDS_PER_FRAME + " treeBakePass=" + TREE_BAKE_PASS + " curtainDepthNudgePct=" + Math.round(CURTAIN_DEPTH_NUDGE * 100.0F) + " bakeBudget=" + BAKE_BUDGET + " lightingBudget=" + LIGHTING_BUDGET + " lightingRebakeMs=" + LIGHTING_REBAKE_MS + " rebakeBudget=" + REBAKE_BUDGET + " rebakeMaxFrames=" + REBAKE_MAX_FRAMES + " lightingRebakeBudget=" + LIGHTING_REBAKE_BUDGET + " lightingRebakeMaxFrames=" + LIGHTING_REBAKE_MAX_FRAMES + " zoomRetain=" + ZOOM_RETAIN + " zoomRebakeBudget=" + ZOOM_REBAKE_BUDGET + " zoomFrameMs=" + Math.round(ZOOM_FRAME_MS) + " zoomPlaceholder=" + ZOOM_PLACEHOLDER + " zoomEaseMs=" + ZOOM_EASE_MS + " zoomEase=" + ZOOM_EASE + " lightingStrongDelta=" + LIGHTING_STRONG_DELTA + " lightingStrongBudget=" + LIGHTING_STRONG_BUDGET + " lightingStrongFrameMs=" + Math.round(LIGHTING_STRONG_FRAME_MS) + " lightingGlobalDeltaPct=" + Math.round(LIGHTING_GLOBAL_DELTA * 100.0F) + " lightingFlush=" + LIGHTING_FLUSH + " lightSwitchCheckFrames=" + LIGHT_SWITCH_CHECK_FRAMES + " cutawayFast=" + CUTAWAY_FAST + " cutawayRadius=" + CUTAWAY_RADIUS + " gridStackInterval=" + GRID_STACK_INTERVAL + " roofHideDebounceFrames=" + ROOF_HIDE_DEBOUNCE_FRAMES + " weatherMaskIdleSkip=" + WEATHER_MASK_IDLE_SKIP + " worldSoundFast=" + WORLD_SOUND_FAST + " keyboardFresh=" + KEYBOARD_FRESH + " inputLatch=" + INPUT_LATCH + " inputLatchWaitUs=" + INPUT_LATCH_WAIT_US + " frameStartGate=" + FRAME_START_GATE + " gpuMaxFrames=" + GPU_MAX_FRAMES + " reflexSleep=" + REFLEX_SLEEP + " reflexBoost=" + REFLEX_BOOST + " reflexQueueUs=" + REFLEX_QUEUE_US + " reflexCapFps=" + REFLEX_CAP_FPS + " vsyncAdaptive=" + VSYNC_ADAPTIVE + " vblankLock=" + VBLANK_LOCK + " vblankLockMarginUs=" + VBLANK_LOCK_MARGIN_US + " aimHoldMs=" + AIM_HOLD_MS + " cursorLatch=" + CURSOR_LATCH + " saveCellAsync=" + SAVE_CELL_ASYNC + " chunkMapFast=" + CHUNK_MAP_FAST + " propertySurfaceNoAlloc=" + PROPERTY_SURFACE_NOALLOC + " weatherNoGlGet=" + WEATHER_NO_GLGET + " glNoSync=" + GL_NO_SYNC + "/" + GL_NAME_POOL + " renderChunkPrewarm=" + RENDER_CHUNK_PREWARM + " renderChunkTopUp=" + RENDER_CHUNK_TOP_UP + " renderChunkTopUpPerFrame=" + RENDER_CHUNK_TOP_UP_PER_FRAME + " lightingVisionParallel=" + LIGHTING_VISION_PARALLEL + " threadNice=" + THREAD_NICE + " profileHandshake=" + PROFILE_HANDSHAKE + " luaProfile=" + LUA_PROFILE + " uiProfile=" + UI_PROFILE + " uiRetained=" + UI_RETAINED + " uiRetainedChildren=" + UI_RETAINED_CHILDREN + " luaIndexCache=" + LUA_INDEX_CACHE + " luaLoadStream=" + LUA_LOAD_STREAM + " luaLoadBudgetUs=" + LUA_LOAD_BUDGET_US + "/" + LUA_LOAD_DRAIN_MS + "/" + LUA_LOAD_MAX_FRAME_PCT + "/" + LUA_LOAD_BURST_PCT + "/" + LUA_LOAD_DEMAND_WINDOW_MS + "/" + LUA_LOAD_BACKLOG + "/" + LUA_LOAD_BACKLOG_MS + " luaLoadNearestFirst=" + LUA_LOAD_NEAREST_FIRST + " mapObjectsFast=" + MAP_OBJECTS_FAST + " luaLoadPrefilter=" + LUA_LOAD_PREFILTER + " luaLoadSigProject=" + LUA_LOAD_SIG_PROJECT + " luaLoadNoopSkip=" + LUA_LOAD_NOOP_SKIP + " luaLoadBatch=" + LUA_LOAD_BATCH + " luaLoadChunkSplit=" + LUA_LOAD_CHUNK_SPLIT + " luaInternConstants=" + LUA_INTERN_CONSTANTS + " luaSkipEmpty=" + LUA_SKIP_EMPTY + " uiLuaFast=" + UI_LUA_FAST + " uiTickStagger=" + UI_TICK_STAGGER + " mapStreetMemo=" + MAP_STREET_MEMO + " mapStreetCache=" + MAP_STREET_CACHE + " uiHoverHz=" + UI_HOVER_HZ + " uiRetainedMaxMs=" + UI_RETAINED_MAX_MS + " uiRetainedCheapUs=" + UI_RETAINED_CHEAP_US + " gcMode=" + GC_MODE + " gcPauseMs=" + GC_PAUSE_MS + " gcHeap=" + GC_HEAP + " gcHeapFixed=" + GC_HEAP_FIXED + " gcPreTouch=" + GC_PRE_TOUCH + " jitMode=" + JIT_MODE + " jitC1Cores=" + JIT_C1_CORES + " vehicleCull=" + VEHICLE_CULL + " playerLosFast=" + PLAYER_LOS_FAST + " zombieSpotFast=" + ZOMBIE_SPOT_FAST + " playerLosNative=" + PLAYER_LOS_NATIVE + " playerLosParallel=" + PLAYER_LOS_PARALLEL + " schedulerFillParallel=" + SCHEDULER_FILL_PARALLEL + " animBonesParallel=" + ANIM_BONES_PARALLEL + " animBatchAsync=" + ANIM_BATCH_ASYNC + " animatorParallel=" + ANIMATOR_PARALLEL + " animatorPipeline=" + ANIMATOR_PIPELINE + " frameSpinUs=" + FRAME_SPIN_US + " workerQosMac=" + WORKER_QOS_MAC + " joinSpinPark=" + JOIN_SPIN_PARK + " frameThreads=" + FRAME_THREADS + " actionEvalParallel=" + ACTION_EVAL_PARALLEL + " actionSnapshotFilter=" + ACTION_SNAPSHOT_FILTER + " emitterParamSkip=" + EMITTER_PARAM_SKIP + " emitterIdleSkip=" + EMITTER_IDLE_SKIP + " worldSoundCleanupFast=" + WORLD_SOUND_CLEANUP_FAST + " hearingHoist=" + HEARING_HOIST + " soundTickHz=" + SOUND_TICK_HZ + " audioLimiter=" + AUDIO_LIMITER + " audioLimiterCeilingDb=" + Math.round(AUDIO_LIMITER_CEILING_DB) + " separateFast=" + SEPARATE_FAST + " ragdollGate=" + RAGDOLL_GATE + " bodyModelCache=" + BODY_MODEL_CACHE + " separateParallel=" + SEPARATE_PARALLEL + " entityUpdateParallel=" + ENTITY_UPDATE_PARALLEL + " entityUpdateLuaReplay=" + ENTITY_UPDATE_LUA_REPLAY + " animalLosFast=" + ANIMAL_LOS_FAST + " entityUpdatePipeline=" + ENTITY_UPDATE_PIPELINE + " emitterDefer=" + EMITTER_DEFER + " physicsDefer=" + PHYSICS_DEFER + " actionGroupCache=" + ACTION_GROUP_CACHE + " profilerThreadMemo=" + PROFILER_THREAD_MEMO + " sleepCheckMemo=" + SLEEP_CHECK_MEMO + " stateParamMemo=" + STATE_PARAM_MEMO + " zombieSimLodTiles=" + ZOMBIE_SIM_LOD_TILES + " zombieSimLodSteps=" + ZOMBIE_SIM_LOD_STEPS + " zombieCheckSpread=" + ZOMBIE_CHECK_SPREAD + " lightingReadParallel=" + LIGHTING_READ_PARALLEL + " zombieCullSortFast=" + ZOMBIE_CULL_SORT_FAST + " skinTransformsPrecompute=" + SKIN_TRANSFORMS_PRECOMPUTE + " skinPalettePrecompute=" + SKIN_PALETTE_PRECOMPUTE + " shadowPrep=" + SHADOW_PREP + " boneIndexCache=" + BONE_INDEX_CACHE + " ecsLookupFast=" + ECS_LOOKUP_FAST + " actionConditionFast=" + ACTION_CONDITION_FAST + " charDrawPrep=" + CHAR_DRAW_PREP + " zombieAtlasFast=" + ZOMBIE_ATLAS_FAST + " charDrawThreads=" + CHAR_DRAW_THREADS + " vehicleSmooth=" + VEHICLE_SMOOTH + " driveCameraLate=" + DRIVE_CAMERA_LATE + " driveLookSmooth=" + DRIVE_LOOK_SMOOTH + " cameraScreenPixels=" + CAMERA_SCREEN_PIXELS + " frameClockSmooth=" + FRAME_CLOCK_SMOOTH + " vsyncLock=" + VSYNC_LOCK + " physicsStepHz=" + PHYSICS_STEP_HZ + " physicsStepMode=" + PHYSICS_STEP_MODE
            + " fileThreads=" + FILE_THREADS + " fileInflight=" + FILE_INFLIGHT + " textureBufferMb=" + TEXTURE_BUFFER_MB + " parallelDepthMaps=" + PARALLEL_DEPTH_MAPS + " loaderCpuFixes=" + LOADER_CPU_FIXES + " loadWorkers=" + LOAD_WORKERS + " fileListFast=" + FILE_LIST_FAST + " scriptParserFast=" + SCRIPT_PARSER_FAST + " fmodAsync=" + FMOD_ASYNC + " noLoadFade=" + NO_LOAD_FADE + " noIntroWait=" + NO_INTRO_WAIT + " noClickToStart=" + NO_CLICK_TO_START + " noLoadingScreen=" + NO_LOADING_SCREEN + " centerFirstLoad=" + CENTER_FIRST_LOAD + " resumeShot=" + RESUME_SHOT + " resumeShotDetail=" + RESUME_SHOT_DETAIL + " bootPump=" + BOOT_PUMP + " earlyModels=" + EARLY_MODELS + " luaPrecompile=" + LUA_PRECOMPILE + " preloadAnimSets=" + PRELOAD_ANIM_SETS + " tileDefPreload=" + TILE_DEF_PRELOAD + " skipIdChecks=" + SKIP_ID_CHECKS + " voronoiFast=" + VORONOI_FAST + " earlyTilePacks=" + EARLY_TILE_PACKS + " aotCache=" + AOT_CACHE + " animClipCache=" + ANIM_CLIP_CACHE + " packIndex=" + PACK_INDEX + " itemParamSwitch=" + ITEM_PARAM_SWITCH + " bootFileThreads=" + BOOT_FILE_THREADS + " shaderCache=" + SHADER_CACHE + " shaderWarmup=" + SHADER_WARMUP + " tileVertexDepth=" + TILE_VERTEX_DEPTH + " mipmapArrays=" + MIPMAP_ARRAYS + " puddleCache=" + PUDDLE_CACHE + " puddleCacheFrames=" + PUDDLE_CACHE_FRAMES + " puddleVbo=" + PUDDLE_VBO + " treeAppend=" + TREE_APPEND + " treeRebakeLazy=" + TREE_REBAKE_LAZY + " treeRebakeLingerMs=" + TREE_REBAKE_LINGER_MS + " puddleEarlyZ=" + PUDDLE_EARLY_Z + " rainSplashesFast=" + RAIN_SPLASHES_FAST + " rainTiles=" + RAIN_TILES + " vboBatchKb=" + VBO_BATCH_KB + " vboFastQuads=" + VBO_FAST_QUADS + " fogPass=" + FOG_PASS + " fogScalePct=" + FOG_SCALE_PCT + " fogMaskFrames=" + FOG_MASK_FRAMES
            + " loops=" + LOOPS + (DEV_LOOP_CHECK ? " devLoopCheck=true" : "")
            + " branches=" + BRANCHES + " (agent " + System.getProperty("pzopt.branch.mode", "off") + ")"
            + " uniformCache=" + UNIFORM_CACHE + " windSpriteSway=" + WIND_SPRITE_SWAY + " compositeShaderRun=" + COMPOSITE_SHADER_RUN + " ambientOcclusion=" + AO + " aoMode=" + AO_MODE + " aoScalePct=" + AO_SCALE_PCT + " aoRadiusPct=" + AO_RADIUS_PCT + " aoStrengthFloorPct=" + AO_STRENGTH_FLOOR_PCT + " aoStrengthWallPct=" + AO_STRENGTH_WALL_PCT + " aoStrengthObjectPct=" + AO_STRENGTH_OBJECT_PCT + " aoStrengthVegetationPct=" + AO_STRENGTH_VEGETATION_PCT + " aoStrengthPlantPct=" + AO_STRENGTH_PLANT_PCT + " aoPlantLeafOcclusion=" + AO_PLANT_LEAF_OCCLUSION + " aoThicknessPct=" + AO_THICKNESS_PCT + " sunShadows=" + SUN_SHADOWS + " sunShadowStrengthPct=" + SUN_SHADOW_STRENGTH_PCT + " skyPath=" + SKY_PATH + " moonShadows=" + MOON_SHADOWS + " moonShadowPct=" + MOON_SHADOW_PCT + " cloudShadows=" + CLOUD_SHADOWS + " cloudOpacityPct=" + CLOUD_OPACITY_PCT + " cloudSpeedPct=" + CLOUD_SPEED_PCT + " cloudScalePct=" + CLOUD_SCALE_PCT + " godRays=" + GOD_RAYS + " godRaysMethod=" + GOD_RAYS_METHOD + " godRaysStrengthPct=" + GOD_RAYS_STRENGTH_PCT + " godRaysHazePct=" + GOD_RAYS_HAZE_PCT + " godRaysDustPct=" + GOD_RAYS_DUST_PCT + " sunShadowSoftnessPct=" + SUN_SHADOW_SOFTNESS_PCT
            + " upscaler=" + UPSCALER + " upscaleNoGlGet=" + UPSCALE_NO_GLGET + " upscalerQuality=" + UPSCALER_QUALITY + " upscalerScalePct=" + UPSCALER_SCALE_PCT + " fsrSharpnessPct=" + FSR_SHARPNESS_PCT + " dlssSharpen=" + DLSS_SHARPEN + " upscalerObjectMv=" + UPSCALER_OBJECT_MV + " dynRes=" + DYN_RES + " dynResController=" + DYN_RES_CONTROLLER + " dynResTargetPct=" + DYN_RES_TARGET_PCT + " dynResMinPct=" + DYN_RES_MIN_PCT + " dynResMaxPct=" + DYN_RES_MAX_PCT + " dynResFps=" + DYN_RES_FPS + " dlssPreset=" + DLSS_PRESET + " dlssAutoExposure=" + DLSS_AUTO_EXPOSURE + " dlssPipeline=" + DLSS_PIPELINE + " dlssOutputPct=" + DLSS_OUTPUT_PCT + " dlssOutputFilter=" + DLSS_OUTPUT_FILTER + " dlssFlushAfterWait=" + DLSS_FLUSH_AFTER_WAIT + " dlssFlushAfterComposite=" + DLSS_FLUSH_AFTER_COMPOSITE + " dlssWaitOutputOnly=" + DLSS_WAIT_OUTPUT_ONLY + " dlssDirectColor=" + DLSS_DIRECT_COLOR + " dlssWaterCurrent=" + DLSS_WATER_CURRENT + " dlssWaterHistoryPct=" + DLSS_WATER_HISTORY_PCT;
   }
}
