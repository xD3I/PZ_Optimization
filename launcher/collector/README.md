# FrameGC

The garbage collector the launcher puts into native images of the game (`resources/native/gc`). Its short pauses use several threads,
and it cleans up old objects in small steps beside the game instead of in one long stop. It is an add-on for an **unmodified**
Oracle GraalVM **25.0.3**: `native-image --configurations-path <folder holding macros/> --macro:frame-gc`.

## Licence and origin

GNU General Public License version 2 with the Classpath Exception (`LICENSE`), as the code it is made from: the serial collector of
GraalVM Community, `substratevm/src/com.oracle.svm.core.genscavenge` of https://github.com/oracle/graal, tag `graal-25.0.3`
(dbf49c84828af03fa88021e71d4ebcf37a78356d), Copyright (c) Oracle and/or its affiliates. Nothing in it comes from Oracle GraalVM.
"Oracle", "Java" and "GraalVM" are names of Oracle; this project has no connection to Oracle.

Changed in December 2026 by the PZ Optimization project:
- every file moved from `com.oracle.svm.core.genscavenge` to the package `pzgc`; the line `package ...` says whether more was changed;
- new: the files with this project's header, i.e. `Worker`, `LongList`, `Frame*`, the `Fetch*`, `PrefetchWrite*`, `ClassCheck*` and
  `UnfilteredWriteBarrier*` nodes in `graal/`, and `native/fgpause.c` (the inner loop of a short pause, Linux x86-64 only).

## Build

    git clone --depth 1 --branch graal-25.0.3 https://github.com/oracle/graal
    ./build.sh <Oracle GraalVM 25.0.3> graal        # out/macros/frame-gc: pzgc.jar, native-image.properties
    native/make.sh 256 out/linux-x64                # libfgpause.a (clang)

The classes come out the same, byte for byte, as those in the launcher's `pzgc.jar`. `test/` holds small programs (`Torture`: checks
every object after thousands of pauses; `Pause`: a benchmark). Tested in the game on Linux and an M1 Mac. **Not tested on Windows.**
The run options the launcher passes are in `Native.kt` (`frame`), all others in `FrameGCOptions.java`.
