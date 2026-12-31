# The three silent seconds of a start on Windows (`fileListFast`), 2026-12-31

Branch `windows-file-list` from b8e8dcad. Class `pzopt.FileList`, new override `zombie.ZomboidFileSystem`. On by default on Windows, off elsewhere
(not measured there). Next launch; category switch `catLoadEnabled`.

**Cause.** `ZomboidFileSystem.init` lists `media/` (47,582 files, 1,722 folders) by name and asks for every entry whether it is a folder: once in
`searchFolders`, once in `File.toURI` (`getRelativeFile`), once for the trailing separator. 144,000 questions of about 19 us, one after the other on
the game thread. Java: every thread snapshot of the pause is in there. Native image: one thread busy 2,860 of 2,938 ms, 2,703 of them inside Windows, so
an image does not shorten it. `LuaPrecompiler.start` asks another 40,000 through `resolveAllFiles`, most of them for the 17,169 files of
`media/maps`, of which 17 are Lua. `loadMod` does the same for every mod.

**Fix.** A folder's listing on Windows carries the kind of each entry (`Files.walkFileTree`, depth 1). `FileList.list` returns the entries in the order of
`File.list`, as files that answer `isDirectory` / `isFile` themselves; the load list remembers which paths were ordinary files, and their relative name is
cut from the path. Links and junctions, folders, names outside plain ASCII, `%`, and anything that cannot be listed go to the game's own code.

**Start times** (seconds, means of three, on and off in turn, after a warm-up; bench save, no Steam, files in memory; Windows 11, 16 threads, NTFS,
Defender on; runs `fl-java-*`, `fl-image-*`, `fl-mods-all-*`):

| | pause | Lua listing | process start to menu | Continue to world ready | total |
|---|---|---|---|---|---|
| Java, off | 3.15 | 0.78 | 13.56 | 3.35 | 16.91 |
| Java, on | 0.45 | 0.09 | 9.99 | 3.23 | 13.22 |
| native image, off | 2.87 | 0.75 | 8.44 | 2.08 | 10.52 |
| native image, on | 0.28 | 0.08 | 5.18 | 2.14 | 7.31 |
| Java, 32 mods, off (two runs) | 3.09 | 0.85 | 14.94 | 3.71 | 18.65 |
| Java, 32 mods, on (two runs) | 0.44 | 0.13 | 11.49 | 3.44 | 14.93 |

**Same list.** `devFileListDump=true` writes every known file and what the game's walks find to `Zomboid/pzopt-files.out`. On and off, byte for byte the same:
70,535 lines with two test mods (a replaced game file, a version folder over `common`, mixed case, accents, `%`, `#`, a mod behind a junction), 75,304 with
30 Workshop mods on top (13,862 "overrides" messages, same text and order), and the same again in the native image. `FileListTest` compares with
the game's way on made-up folders and on the game's `media`.

**Open.** Linux and macOS; Java mods (ZombieBuddy); joining a server with mods; a first start after a reboot, with nothing in memory; the share of Defender.
