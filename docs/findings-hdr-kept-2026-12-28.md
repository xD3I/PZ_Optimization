# HDR output with the kept ground picture (2026-12-28)

Tree `hdr-kept` (from 2555d5c7). Written from the HDR agent's report; the coordinator recomputed the frame rates from the raw runs and read the code change.

`keepPicture`, `keepEffects`, `screenLean` and `screenLeanGraded` stepped aside whenever HDR was asked for, and `hdrAuto` (on by default) asks for it on an HDR screen under Linux with Wayland. The figures of the e2d49d06 release were all measured with HDR off (`harness/run.sh` pins `hdrAuto=false`).

## What changed
- The ground does not depend on HDR: the expansion happens in the last screen pass and the glints go into a second attachment. The gates are gone on Linux; macOS followed on 2026-12-28 (below); a Windows test run with HDR asked for keeps the full passes.
- The lean screen pass has an HDR variant. The clouds are laid on in that pass, so the glint colour match and the bloom's bright pass blend them in themselves.
- By day, without lightning and without a lamp-lit square, all gains are exactly 1: the bloom and the light-map reads are skipped.
- The light-map worker builds at most one map every 8 ms (99 % of a core before; about 9 % by day and 39 % at night now).

## Numbers
East drive, 120 km/h, 5120x2160, RTX 4090, HDR on, uncapped; fps of the overlay, one figure a run.

| Settings | Before (e2d49d06) | After | HDR off, new code |
|---|---|---|---|
| defaults | 709 / 695 / 713 | 882 / 855 / 885 | 841 |
| all optimizations | 719 / 724 / 687 | 1,418 / 1,406 / 1,423 | 1,508 / 1,504 / 1,478 |
| with effects (no voxel light, no upscaling) | 320 / 345 / 345 | 596 / 582 / 603 | 660 / 662 / 656 |
| the maintainer's settings, voxel light off | 341 | 565 | - |
| effects, short night drive | 337 | 504 | - |

p99 with the effects 7.2-10.1 to 6.3-6.7 ms (HDR off: 5.0-5.1). HDR off is unchanged: released build 1,501 / 1,498 / 1,500 and 660 / 658 / 655.
Runs `harness/runs/hk-b-*` before, `hk-n-*` and `hk-1-opt1` after, `hk-s-*` / `hk-r-*` HDR off new / released. Left out: `hk-n-opt1` (1,141 fps, another session's tests loaded the CPU to 51 %). `hk-1-opt1` is from a build before the 8 ms limit.

## Picture
Float dumps of one held view, new and old way in turn, ten scene set-ups (day, night, lamps, river twice, rain, storm, two held flashes, Louisville): no difference beyond that between two dumps of the same way. Both sides had the 8 ms limit, so its own effect (a moving lamp's gain up to 8 ms late) was not compared. Zoom changes at night and the pier fight were only looked at.

## Left
- The last pass costs 202 us against 76 at night, the bloom 106 us.
- The render thread is at 81-86 % of a core against 33-35 %. HDR needs native Wayland, where NVIDIA's driver has no helper thread; not proven as the cause (without HDR on Wayland: 88 %).
- Not run: AMD, the flip, Windows, a real lightning strike, `full-nv.ini`, the new menu tips on screen.
- In the pier fight the ground was not kept, probably because of the river (reflections of water in sight).

Rig: an `hdrTune` file with `[sweep]` sets `before=0|1|2|3` and `flashPin=`, with `--shot-at`; dumps in `<run>/hdr/`.
Tests: 272, 0 failed (Mac); bytecode audit 0 mismatches.

## macOS (2026-12-28)

M1 Pro, XDR panel (EDR headroom 7.0), 1920x1200, OpenGL 4.1, default settings plus `keepPicture`, `screenLean` and `cloudFlatten`; released = 951b5822.

**East drive, 120 km/h, HDR on, vsync off: 83 / 79 / 81 to 226 / 229 / 228 fps**, p99 21.4 / 20.7 / 18.9 to 10.9 / 10.4 / 11.2 ms (`mac-hkm-f-old*`, `mac-hkm-f-new*`, interleaved).

**The frame rate comes from the way the picture is presented; the kept ground and the lean pass save GPU load and power.** With the new way of presenting and both off: 223 / 225 fps, GPU 91 %, 13.8 W (`mac-hkm-x-off1`, `-off2`). With both on: 226-229 fps, GPU 73 %, 4.4 W. Both on with the old way of presenting: 80 fps, GPU load 73 to 55 % (`mac-hkm-n-hdr1`).
- The Metal layer waited for the display whatever the game's vsync option said. With vsync off it does not wait any more: 114-117 fps (`mac-hkm-n-hdr2`, `-hdr3`).
- Every frame was copied into GL's front buffer for the game's screenshots, and that copy waited 5-6 ms for the GPU. Now only a screenshot asks for it: 224 fps (`mac-hkm-n-hdr4`).

**HDR on, vsync on: 82 / 79 / 79 to 120 / 120 / 120 fps** on the 120 Hz panel, p99 18.7-19.2 to 11.4 ms (`mac-hkm-w-old*`, `mac-hkm-u-new*`). Mean step from one frame time to the next 2.7-3.4 to 2.0-2.1 ms. HDR off with vsync on: 119 fps, p99 14.3 ms (`mac-hkm-u-sdr1`). Vsync off is unchanged: 230 fps (`mac-hkm-u-off1`).
- Cause: a layer that waits for the display holds each of its three drawables (the most it can have) until the picture has been shown, 41 ms at 1920x1200 full screen. 3 / 41 ms is 75 fps, whatever the GPU does: two drawables, a smaller drawable, waiting for GL first or a minimum duration changed nothing (`mac-hkm-x2`). In a 1280x800 window it is 33 ms, and that held 120. Without the front-buffer copy of the released build this was the only wait left, so the first version of this work was slower than the release: 71-77 fps (`mac-hkm-v-new*`, `mac-hkm-w-new*`).
- Now the layer does not wait and the game holds the rate itself (`pzopt.RefreshPace`): each picture is handed over on a slot of the panel's refresh, placed half a refresh before the window server's deadline. The deadline is read from the time each picture reached the glass; it moves with the load, 14-17 ms before the glass.
- Pictures shown one refresh after the one before, blocks of 600 frames: full screen 97-100 %, borderless 95-100 %, a 1280x800 window 92-99 % (the block with the start of the route: 90, 90 and 81 %). With the layer's own wait about half, the other half two refreshes (12.8 ms on average).
- The refresh rate comes from `NSScreen.minimumRefreshInterval` (macOS 12). An older macOS does not have it: the game asks first, and there the layer keeps its own wait.
- **Tearing:** none was measured in the drives, in full screen, borderless or a window (while the game starts and its window changes, 1 to 8 of the first 600 pictures have a time between two refreshes): the window server still puts the picture together and changes it on a refresh only, 10 ms or more after the GPU is done. macOS can show a full screen layer directly, and there a picture handed over without the wait could tear. The pacer notices that by the short way to the glass (under 3/4 of a refresh) and gives the layer its own wait back. That path did not occur here, so the switch is covered by a unit test only. Judged by the display times macOS reports, not by eye.
- **Latency:** from the finished picture to the glass 40 ms with the layer's wait, 18-21 ms now; before that a frame was kept 9-10 ms for a drawable, now 5-6 ms for its slot.
- It also goes back to the layer's wait for 30 s when the panel shows fewer pictures than it says it can (low power mode).

Also changed:
- The screen pass is the plain lean program; the gain goes into the alpha after it, and that pass blends in the clouds itself.
- By day, without lightning and lamps, the gain pass is skipped (every gain is 1). The bloom is not worked out: nothing reads it on macOS.
- **The picture stood still from the first screenshot on with HDR** (released builds too): the game leaves the read buffer at the front buffer. Fixed.
- At night (town drive, lamps on): 212 fps with HDR, 196 without, one drive each. The gain pass does not show in the frame rate.

`keepCheck` in a storm: no frame with a patch, largest colour difference 1 (`mac-hkm-c-storm`). HDR output that fails to start: SDR goes on with the ground kept and the lean pass (`mac-hkm-c-fail`). OpenGL 2.1 fallback: runs, both step aside (`mac-hkm-c-gl21`).
HDR off, vsync off: 229 / 245 fps, released 236 / 239.

Picture, new and released passes in turn in one held view (float dumps of what Metal presents): day, night with lamps, a lit room, a held flash at night, a river shore, a storm. No difference beyond that between two dumps of the same way.

Steps aside on macOS: `keepEffects`, and with it the kept ground whenever one of these is on: per-pixel light, relief, reflections, sun shadows, swaying plants, god rays, ambient occlusion, a sprite filter; also upscaling, two players, the OpenGL 2.1 fallback.

## Mac: repeat of the vsync drives, and a 60 fps limit

HDR on, vsync on, 120 km/h drive: 119.6 / 119.6 fps (`mac-hkm-y-new1`, `-new2`), final build 119.5 (`mac-hkm-z-final1`); released build 78.1 (`mac-hkm-y-old1`). Vsync off: 229.3 (`mac-hkm-y-off`).

A limit of 60 fps with vsync on (`frameCapFps=60`; `frameRate=60` alone loses to the limit saved in the Mac's framecap.ini) is held, but unevenly, before this work too:

| | fps | p99 | frame-to-frame jitter |
|---|---|---|---|
| released, HDR on (`lim60old1`, `lim60old2`) | 59.9 / 59.9 | 29.2 / 32.4 ms | 5.3 / 5.7 ms |
| new, HDR on (`lim60`, `lim60new2`) | 59.9 / 60.0 | 30.6 / 30.6 ms | 7.3 / 7.6 ms |
| new, HDR off (`lim60sdr1`) | 59.9 | 31.5 ms | 7.5 ms |

In the new build 20-26 % of the pictures follow the one before after one refresh, the others after two or more. `RefreshPace` paces to the full refresh rate only; below it the game's own limiter sets the times. Open: pace to every second refresh there.

## Flip (Radeon 890M, 1920x1080, 15 W, power-saver)

`hdr=true`, 120 km/h drive, fps:

| | release e2d49d06, HDR on | 951b5822, HDR on | 951b5822, HDR off |
|---|---|---|---|
| defaults | ~154 | 245 / 237 | ~271 |
| all optimizations | 164 / 152 | 445 / 476 / 452 / 457 / 482 | 579 / 561 |
| with all effects except voxel light | 38 / 30 | 44 / 46 / 46 | 48 / 56 |

The new defaults drives ran after the screen's HDR profile was changed (below), the old ones before. A fourth drive with effects after the change (35.8 fps) is left out.

Pictures (`flip-fh-p-*`: day, night, room, river, storm, flash): new against old differ as much as two captures of the same way do; what differs steadily (0.03-0.26 % of the pixels) lies mostly on the character, plants, hanging leaves and the edges of moving shadows.

Automatic HDR stayed off at first: the screen's HDR colour profile carried no brightness, so KWin reported a peak of 200 nits, and the game asks for 400. With a profile that names 993 nits it turns on by itself, and the kept ground never steps aside (`flip-fh-auto-1`).
