# Torch shadows cut off on a circle (2026-12-17)

Discord bug report 1582286964915437578 (flashlight shadows abruptly cut), also seen by the maintainer. Worktree `~/pzopt-wt/torch-shadow-cut`.

**Cause.** The torch's shadow map ended 12 squares from the torch whatever its reach: `TorchShadowMap.collect` used `min(reach + 1, pplShadowMapSquares = 10) + 2`,
and the shader answers "lit" past it. A hand torch lights 15 squares, so longer shadows ended on a circle round the player. Needs `pixelLight` and `pplShadows` (both off by
default); since 5ce491bc (2026-10-26), first release tag b42.21-20261102-2253-154126d0.

**Proof.** In the player's picture six points on the cut edges lie 11.9 squares from the feet. With `pplShadowMapSquares=6` the cut moves to 8 squares (brightness step 59 of 255
there, none at 12); at 10 it is at 12 (34), none at 8. Old and new limit alternating in one run, camera still: step at 12 is 33 old, 2 new.

**Fix.** The map reaches as far as the torch lights; `pplShadowMapSquares` is an upper cap only (10 -> 26, longest vanilla light 25), past it shadows are meant to fade.
To pay for it: `pplShadowBeamCull` (default on) skips casters beside the beam, a tighter scanned area, cells twice as wide for chunks 10 and more squares away.
Dev: `devPplAlternate=6,2,4096,0` switches old / new every 2 s (cost bits 1024 far cells fine, 2048 no beam test, 4096 old range).

| flip (890M), same-run alternation | map rebuild GPU ms | mean frame ms | p99 ms |
|---|---|---|---|
| flashlight, rebuild forced every frame | 1.33 -> 1.52 | 5.61 -> 5.74 | 8.47 -> 8.32 |
| walking, maintainer's settings, map reuse | 1.58 -> 1.29 | 8.65 -> 8.29 | 21.2 -> 21.9 |
| lantern, rebuild forced every frame | 1.22 -> 2.64 | 5.30 -> 5.90 | 8.24 -> 9.22 |

A lantern has no beam to limit its casters: the one clear extra cost, only while the map is rebuilt.

**Checks.** Build, bytecode audit, unit tests incl. `TorchBeamCullTest` and the shader link test (124 programs).
**NVIDIA** (4090, 5120x2160, `tsc-nvidia-20261217-164034`, bench save, maintainer's settings, old / new alternating): the cut is there with the old limit and gone with the new one;
mean frame 9.65 -> 9.67 ms, GPU 9.58 -> 9.60 ms.
**Not checked.** Windows, macOS, a dark interior with walls 12-15 squares away, the 25-square torch, the fade past the cap. Seen, not investigated: with `voxelLight` off a
grey patchy light stays behind the hedge inside the shadow. Runs `tsc-*` (flip).
