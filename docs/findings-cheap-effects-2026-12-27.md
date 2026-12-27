# The visual Enhancements nearly free (2026-12-27)

Branch `cheap-effects`. Keys `keepEffects` and `bakeSkipSame`, both off by default, on top of `keepPicture`. Desktop, RTX 4090, 5120x2160, uncapped, no upscaling, every Enhancement but HDR.

**Result.** 120 km/h highway drive 350 -> 671 fps (three interleaved runs a side: 350 / 348 / 353 against 675 / 654 / 683), p99 7.5 -> 6.8 ms, p99.9 13.1 -> 11.5, 1 % low 133 -> 149. Town route 322 -> 445 fps (two a side), p99 13.9 -> 12.7 ms, now limited by the game thread (90 %). Alone on the highway, one run each: per-pixel light 721 -> 1,021, sun shadows 611 -> 977, sway 679 -> 1,122. Without `bakeSkipSame`: 607 (one run).

**Where the time was.** About 300 chunk textures lie over the screen 4-5 deep, and every Enhancement worked in each layer's pixels, every frame. GPU a frame, before -> after: world 2,728 -> 1,177 us, composite 1,395 -> 338, chunk bakes 731 -> 294.

**`keepEffects`.** `keepPicture`'s ring picture also holds the light. Changed rectangles are drawn by the Enhancements' own programs into the world buffer inside `GL_EXT_window_rectangles` and copied to the ring. One pass a pixel then adds sway, the sun step's easing, cloud shadows and haze. For that the ring keeps two more textures: the share of direct sun with the step's old / new ratio (RG16F), and the plant attribute (RG8). Changed light is found by comparing per-pixel light's uploaded squares with the last ones, and by a number per texture for the lamps that reach it.

**`bakeSkipSame`.** The recorded draws of a re-bake are compared with those the texture was last drawn from; equal, they are taken out of the frame. The game thread still records them, and the comparison costs about 13 us. With AO or sun shadows on, only re-bakes asked for by light alone qualify, because the others compute the shadow term anew. A term applied outside a bake drops the record: the ratio blend ends at 2 and works on 8 bits, so such a texture must be baked again. On the highway 74 % of the candidates were the same (about 14,300 of 38,500 bakes). Check: 934 textures against a real bake, at most 29 pixels different in one.

**Picture.** Kept against full in the same frame. Outside plants almost nothing differs. Swaying plants are read from the finished picture, so they differ by a sub-pixel resample: 0.35-5 % of all pixels above 8 steps by day in woods, up to 0.23 % at night. Plain linear reading softened moving leaves by 13-17 % across; a Catmull-Rom across leaves 5-8 %. At 1:1 the composite's own filter is used. No blinking standing still.

**Falls back to the usual composite.** HDR, upscaling, voxel light, 3D grass, reflections with water or puddles in sight, relief lit in the composite, two players, `pplEaseMs`, macOS, a moving zoom.

**Open.** HDR, AMD, laptops and Windows not run. Rain with reflections gains nothing. `keepPicture`'s whole-pixel camera is not approved as a default. Older fault, also without these keys: a cut-away tree that returns can keep a black half along a chunk seam (`WALK=3 HOLD=8 harness/finish/effects.sh <suffix> hold ... all`, start 8100,11600).

**Rigs.** `devKeepCheck=N` + `devKeepDump=N` + `harness/finish/keepdiff.py`; `devBakeSameCheck=N` (`bakeSame check:` lines); `harness/finish/effects.sh`.
