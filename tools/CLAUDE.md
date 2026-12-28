# tools/

Standalone Java programs, compiled ad hoc (not part of `scripts/build.sh`).

| File | Use |
|---|---|
| `ClipDecodeBench.java` | times the menu clip decoders on one file (2026-10-20, `harness/clip-format-eval.py` calls it): `.gif` via `pzopt.GifTextures`, `.avif` via javif, `.jxl` via jxlatte, `.webp` via TwelveMonkeys; prints `format= frames= cold_ms= warm_ms= ms_per_frame=`, optional rgb48 dump for exactness checks |
| `OverlayHost.java` | the performance overlay's panel with made-up numbers as a PNG, without the game, at any resolution / text size / corner (2026-12-20; usage in its comment) |
| `JfrSamples.java` | dumps a run's `pzopt.jfr` execution samples and wait events as lines for `harness/attribute.py` and `harness/waits.py` |
| `mac/coreprobe/CoreProbe.java`, `ShaderRig.java` | macOS OpenGL 4.1 core (`macGlCore`, 2026-10-01), run ON the Mac with the game's JRE and jar (`-XstartOnFirstThread --enable-native-access=ALL-UNNAMED -cp ".:<app>/Contents/Java/projectzomboid.jar"`, classes compiled on the desktop with `--release 25` and scp'd): `CoreProbe` makes a 4.1 core context, rebuilds LWJGL's table with Java upcalls and times them (~70 ns) and lists which GLSL versions Apple compiles; `ShaderRig <media/shaders>` translates every `.vert` / `.frag` with `pzopt.CoreGlsl` (copy `CoreGlsl*.class` beside it under `pzopt/`) and compiles them on Apple's compiler (LINKFAIL lines are mostly the rig: the game links multi-unit programs) |
| `GlfwSwapProbe.java` | tests overlay hooks (MangoHud preload, swap hand-off) in seconds using the game's own LWJGL, without launching the game. MangoHud ignores processes named `java`, so run it under a copied JDK launcher (`/tmp/pjdk/bin/pzprobe` pattern) |
| `ShaderRegs.java` | compiles a vertex + fragment shader pair in a hidden GLFW window (compile only) and prints the fragment program's register use from NVIDIA's program binary (`TEMP R0..Rn` of its assembly): `java -cp "<game>/*" tools/ShaderRegs.java <vert> <frag>... [--dump dir]`; pairs with `devSwayDumpDir` (foliage sway's twins) |
| `StaticAudit.java` | static-state audit of the recalc classes (`docs/recalc-static-audit.md`) |
| `build/` | `PzBuild.java`: the Java part of `scripts/build.sh` and `test.sh` in one JVM, with the incremental compile (its rule is in the head of the file); `check.sh history <range>` / `check.sh edits <count> [seed]` + `IncrCheck.java`: every incremental result against a full javac's, over git history and made-up edits. Run it after a change of the rule. |
| `patch/` | the release as patches: our methods and members only, put on the game's own classes at load; and `Move`, which carries them to a new game build (`patch/CLAUDE.md`) |
| `native/` | asm and C++ behind the slow Python tools (2026-12-20), see below |

## tools/native/ (2026-12-20, run analysis 2026-12-27)

The heavy loops of the Python tools. The Python scripts stay the commands to run: they build the source on first use
(`pznative.py`, into `build/native-tools/`, named by the source's hash) and fall back to their own Python when there is no
compiler, on another CPU (asm: x86-64 with AVX2, so never on the Mac; the C++ ones build on any CPU) or with `PZOPT_NO_NATIVE=1`.

| Source | Used by | Measured on the desktop, old -> new |
|---|---|---|
| `px_kernels.S` (asm) + `px_driver.c` | `harness/pxkern.py`: flicker, region-flicker, stairs-flicker, parity-judge, transient-crops, voxel-judge | `flicker.py` on 4 s of 5K: 9.3 -> 5.4 s, 4.4 -> 1.4 GB (the rest is ffmpeg's decode) |
| `pzaudit.cpp` | `scripts/bytecode-audit.py` (the build's gate; reads class files, no `javap`) | see `scripts/CLAUDE.md` |
| `pzmethods.cpp` | `scripts/override-methods.py` | see `scripts/CLAUDE.md` |
| `pzmap.cpp` | `harness/props/findtile.py`, `harness/roofs/area.py find`, `covered.py`, `census.py` | whole-map `findtile.py` 14.6 -> 0.08 s; a census of all 4,065 cells 1.2 s in 60 MB |
| `pzsections.cpp` | `harness/frame-causes.py` | 1.2 -> 0.25 s |
| `pzinstall.cpp` (needs zlib) | `scripts/pzopt.sh reinstall`, the queue's installs on every machine (`native_install` in `harness/queue.sh`: built there on first use) | before every run: desktop 17-30 -> 0.1-0.7 s, Mac 85 -> 0.1-0.8 s |
| `pzrun.cpp` | `harness/runio.py` (tables of numbers, exact sums, GPU sections, captured frames): analyze, gtabsec, slowframes, liquid-cost, sway + relief `sections.py`, `ppl/capture.py`, `grafana/ingest.py`; `queue/check.py` through analyze | CPU: a run into the Grafana DB (parse) 2.1 -> 0.47 s, `slowframes.py` 8.2 -> 0.26 s, `ppl/capture.py` on 600 MB 7.8 s / 4.1 GB -> 0.75 s / 0.65 GB, `liquid-cost.py` 1.37 -> 0.17 s, `analyze.py` 0.15 -> 0.08 s, `check.py` 0.20 -> 0.06 s (most of it the lazy SDK import) |

The run queue's native client is `harness/queue/pzq.cpp` with its own build (`harness/queue/native.sh`: no Python on the way to it); see `harness/CLAUDE.md` "Run queue".

`pzrun.cpp` only answers for plain input: ASCII, decimal numbers of at most 18 digits, rows as the header says. Anything else
(a cut-off or damaged file) returns None and the tool's own Python reads the file, so its errors stay the same too.

A rule lives twice (Python and native): change both, then `tests/native/parity.py [px] [audit] [methods] [map] [sections] [install] [queue] [runs]`
compares their outputs (parts are independent; `--class-dir`, `--cells`, `--run` give it real data).
