# HDR output with the kept ground picture (2026-12-28)

Tree `hdr-kept` (from 2555d5c7). Written from the HDR agent's report; the coordinator recomputed the frame rates from the raw runs and read the code change.

`keepPicture`, `keepEffects`, `screenLean` and `screenLeanGraded` stepped aside whenever HDR was asked for, and `hdrAuto` (on by default) asks for it on an HDR screen under Linux with Wayland. The figures of the e2d49d06 release were all measured with HDR off (`harness/run.sh` pins `hdrAuto=false`).

## What changed
- The ground does not depend on HDR: the expansion happens in the last screen pass and the glints go into a second attachment. The gates are gone on Linux; macOS and Windows with HDR asked for keep the full passes.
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
- Not run: AMD, the flip, macOS, Windows, a real lightning strike, `full-nv.ini`, the new menu tips on screen.
- In the pier fight the ground was not kept, probably because of the river (reflections of water in sight).

Rig: an `hdrTune` file with `[sweep]` sets `before=0|1|2|3` and `flashPin=`, with `--shot-at`; dumps in `<run>/hdr/`.
Tests: 272, 0 failed (Mac); bytecode audit 0 mismatches.
