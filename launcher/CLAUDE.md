# launcher/ (2026-12-06)

A desktop launcher for PZ Optimization in Kotlin (LWJGL 3.4.1: GLFW, OpenGL 3.2 core, stb_truetype). **A program of its own, separate from the mod**
(maintainer, 2026-12-24): one executable for each system with its own Java and LWJGL inside, its own version (`VERSION`) and its own GitHub releases; it needs
no game to run and is not bound to a game's version. See "Distribution".

| Path | What |
|---|---|
| `src/pzopt/launcher/Main.kt` | window, loop (idles at zero frames, capped at the monitor refresh while animating), `--screenshot` / `--smoke` / `--click` test modes |
| `Gfx.kt` | one batched draw a frame: SDF rounded rects, hairline rings, glows, glyph quads (GLSL 1.50) |
| `Fonts.kt` | stb_truetype atlas (rebuilt per monitor scale), text measure / draw, rotated text for the stripe |
| `Ui.kt` | the README / Workshop card palette (monochrome: white = ours, grey = stock; `harness/efficiency-anim.py`), immediate-mode input and eased per-widget animation |
| `Screen.kt` | the layout in the card template, three zones: the black strip (`PZ_Optimization` reading top to bottom; GitHub / Discord / Workshop icon links at its foot with tooltips), the main section (breadcrumbs and the tab row on top: HOME, VERSIONS, WORKTREES, MODS, SAVES, MOD CONFIGURATION, Ctrl+Tab steps; HOME = the save played last, see "Home"; the play sidebar holds the activity log with a secondary REPORT ISSUE button on its head line that opens the report dialog (two steps to try first with a "still happens" tick each, the files to attach with OPEN / SHOW: `pzopt/options.ini`, `mods/default.txt`, the newest save with < > to pick another and ZIP A COPY into `Zomboid/pzopt/reports/`, `console.txt`; a Markdown template for GitHub or Discord with the ticks, versions, mods and system filled in, COPY to the clipboard; OPEN DISCORD and the prefilled GitHub form); VERSIONS: the game folders found (Steam's `libraryfolders.vdf`, CHOOSE FOLDER… = tinyfd's folder picker, USE switches), what is installed (commit from the game folder's `pzopt/build-info.properties`) and whether it fits, then every GitHub release, those that fit the game first, newest first, with its date, the game build / revision it was made for (the release body names one, its `pzopt-<revision>-classes.zip` files say every one it fits: `Release.fits`), fits or not, its first note sentence and an INSTALL column (a button on every release to switch versions; INSTALLED on the one in place; dim with a "made for X, this game is Y" tooltip and refused for another game revision, since BootRepair would remove it), the wheel scrolls, a clicked row's full notes below with ON GITHUB; SAVES: backup settings (back up before playing, keep N per save, the folder: `Zomboid/pzopt/backups/<mode>/<save>/<yyyyMMdd-HHmmss>.zip` or CHOOSE FOLDER…), every save last played first with its monochrome thumbnail, mode, size, mods, backup count and a BACK UP button, the selected save's picture and backups with RESTORE / SHOW / DELETE, a warning while a game process runs), the play sidebar on the right (Steam / Direct, the launcher's own options; PLAY at its foot with the Steam mark when launching through Steam); square, hairline rules |
| `ConfigPage.kt` | the MOD CONFIGURATION tab: draws the rows of the game's own PZ OPTIMIZATION screen; knows kinds of rows, no setting |
| `Menu.kt` | asks the installed screen for them, on a worker: see "Mod configuration" |
| `MenuHost.kt`, `menu.lua` | the process that runs the installed screen's Lua, and the stand-ins it runs with |
| `Settings.kt` | the files that screen saves into (`pzopt/options.ini`, the presets, the export, the game's `options.ini`): replaced, never written through a link |
| `SelfUpdate.kt` | the launcher's own update: see "Distribution" |
| `HomePage.kt` | the HOME tab: see "Home" |
| `SaveFile.kt` | who is played in a save and how they are: `players.db` through a small SQLite reader, `map_t.bin` |
| `GameMap.kt` | the game's world map round a place as a grey picture, streets, towns, "1.2 km south of ..."; `Words`: names from the game's own files |
| `Nav.kt` | the navigation sidebar of the pages: the games, then the page's sections: see "The look" |
| `Installer.kt` | runs the project's own `install.sh` / `install.ps1` (in the jar) on the game in use: install a tag, uninstall |
| `Worktrees.kt` | game worktrees, the engine (no drawing): see "Game worktrees" |
| `Sandbox.kt` | the bubblewrap command a worktree's game runs in (Linux, Direct): see "The sandbox" |
| `Native.kt` | a worktree as a GraalVM native image, the engine (no drawing): see "Native images" |
| `NativePage.kt` | its row in the WORKTREES detail and the NATIVE IMAGE dialog |
| `resources/native/` | the image builder's own Java sources, compiled on the player's PC by the GraalVM there; a recorded list of names; the optimization profile |
| `Phone.kt` | what an image for an Android phone has beside one for a PC: linker, options, the package for Zomdroid: see "Images for an Android phone" |
| `android/` | makes the arm64 parts in `resources/native/android` from source (by hand, not part of a build) |
| `Store.kt` | the files worktrees share, once per content (pnpm / bun style): see "The store" |
| `WorktreesPage.kt` | the WORKTREES tab, the NEW WORKTREE and DELETE dialogs |
| `Shortcuts.kt` | a worktree on the desktop and in Steam's library: see "Shortcuts"; `Vdf`: Steam's binary list |
| `SaveCards.kt` | who is played in a save and its date, read on a worker for the rows in view (NEW WORKTREE dialog, `Nav`'s saves) |
| `Mods.kt` | the mods of a game folder, the engine (no drawing): see "Mods" |
| `ModsPage.kt` | the MODS tab and the ADD MODS dialog |
| `Icons.kt` | SVG path parser (M L H V C S Q T A Z, packed arc flags) + headless Java2D rasteriser: the marks go into the glyph atlas under the fonts |
| `Json.kt` | a small JSON reader for the GitHub API |
| `Thumbs.kt` | save thumbnails (`thumb.png`) as luminance in 16 slots of 256 px at the glyph atlas' foot (rows 3840+), drawn through the glyph path; re-uploaded after an atlas rebuild (`Gfx.atlasGen`) |
| `Model.kt` | game folder (switchable), revision (`zombie/GitVersion.class`) and build (`new GameVersion(42, N)` in `Core.class`) read as data, `pzopt-installed.txt`, the GitHub release list (all of it, in pages of 100; kept in `releases.json` beside `launcher.properties`, so a start asks GitHub for the newest page only: it answers 60 requests an hour from one connection; read whole again after a week or with CHECK AGAIN), the actions, links (xdg-open / open / rundll32) and issue reports: the repo's issue forms with `platform`, `game-version`, `pzopt-version` and `system` (CPU, GL renderer + driver, RAM, OS, display mode; no paths, no user name) prefilled |
| `SteamStart.kt` | Windows, the main game with Steam (2026-12-29, Discord: installed, PLAY did nothing): since Build 42.22 the mod loads through a Java agent, and Steam's own start of the game ends at once without the launch option through `pzopt-launch.cmd`. Reads Steam's `localconfig.vdf`; where the option is missing PLAY starts the game itself, connected to Steam (no overlay), and COPY LAUNCH OPTION gives the line. `ListGuard`: a start without Steam makes the game drop every Workshop mod from its lists; they go back in afterwards. Tests `SteamStartTest`; **never tried on a real Windows** |
| `resources/icons/` | GitHub, Discord, Steam marks (Simple Icons, CC0; `SOURCE.txt`), the dropdown chevron |
| `resources/fonts/` | Martian Mono semi-wide regular (`~/.local/share/fonts/specimens/MartianMono-sWdRg.ttf`, the cards' only face) + its OFL |

Build: `launcher/build.sh` → `build/launcher/pzopt-launcher.jar` (~2 MB: classes, Kotlin stdlib, font), LWJGL for this system beside it in `lib/`.
Needs `kotlinc` (2.5.0 lives in `~/.local/share/kotlinc`). The executables: `launcher/pack.sh [linux]` (go, zstd, mingw's windres).

Run: `build/launcher/release/PZ-Optimization-Launcher-Linux [--offline] [--game <folder>]`. Tests without a window on the shared desktop: `--screenshot out.png [--scale 2] [--mouse x,y] [--click x,y ...]`
and `--smoke N` (hidden window, the real loop for N s). `--backups <dir>` points the save backups at another folder (tests). `--type text` types after the last click. `--click` repeats (12 frames apart; e.g. open the report dialog, then tick a box); `--mouse` is where the pointer moves after the
last click (an opened dropdown with a hovered row). **Always pass `--state <file>` in a test**: the real settings are in the launcher's own folder. The "fits" states of VERSIONS need a game of a released revision: a fake folder
with a `projectzomboid.jar` holding `zombie/GitVersion.class` (the revision string) and `zombie/core/Core.class` (bytes `bb 00 01 59 10 2a 10 <minor>`), passed with `--game`. Screenshot mode prints COPY's text (`clipboard:`) instead of setting it.

## The look (2026-12-23)

The maintainer tried a version after Crossbar (one bar of sections, everything a row; commits 7c558aad, c13a3c1c) and went back to this layout, keeping only its
control for choices: `Screen.choice` / `Screen.switch`, a box with a hairline ring, its parts divided by the same line, the chosen one raised with white text, the rest dim, the
raised part sliding. **Every switch and every choice of a few is that box** (OFF | ON, NO | YES, STEAM | DIRECT, 1 | 3 | 5 | 10 | 20, NONE | ACTIVE | ALL); no knobs, no steppers.
Ticks stay for picking many out of a list. What deletes or replaces something is a `Screen.confirm` button (SURE?, the second press within 4 s) or has a dialog.

**Every surface is black** (`Theme.bg` = `strip` = #000: page, both side zones, dialogs, lists that open, fields); hairlines part them, and a lighter fill only marks what is chosen or
under the pointer. **`Nav.kt` is the navigation sidebar** (200 px, a hairline at its right) of HOME, VERSIONS, MODS, SAVES and MOD CONFIGURATION: on top GAME, the main game and every
worktree, then the page's own part (MODS: the list the switches change; MOD CONFIGURATION: the search, the screen's tabs, the categories and parts of the one shown, or the results).
A click on a game is USE: it changes the game for the whole launcher, PLAY too. WORKTREES has no sidebar, it is that list. The pages have 516 px left at the smallest window (1240): check there.

## Distribution (2026-12-24)

GitHub releases only (maintainer: "this goes outside of" the Workshop; "just have a single executable for the launcher that is not bound to game versions, the launcher
should be a separate program to the mod"). `launcher/pack.sh`, on Linux for all systems, about 3 min, writes `build/launcher/release/`: `PZ-Optimization-Launcher.exe`,
`-Linux`, `-Mac.zip` (Apple silicon), `-Mac-Intel.zip` (an .app with the one file in it), 23-29 MB each. `scripts/release.sh` (the mod) knows nothing of it.

- The executable is `app/main.go` with a payload inside: a small Java (jlink from Eclipse Temurin's jmods, `MODULES` in `pack.sh`: a new `java.*` / `jdk.*` package may need a module
  there), LWJGL and our jar. It unpacks once into `<own folder>/app/<payload id>/` (~100 MB, 0.15 s), removes versions not started for a week, and starts Java: `exec` on
  Linux and macOS, a process of its own on Windows (so the .exe can be replaced). Downloads are pinned by sha256 in `deps.txt`, kept in `~/.cache/pzopt-launcher-build`.
- The jar stays Java 17: `MenuHost` runs in the Java of the game it reads, with that game's classes. Nothing else of a game runs in or for the launcher.
- The main game: `main-game` in `launcher.properties` (CHOOSE FOLDER), else the first in Steam's libraries, else "not found" and everything else still works.
- **A release**: raise `VERSION` (`1.2.3` or `1.2.3-beta.4`), commit, push, `pack.sh`, `gh release create launcher-v<VERSION> <the four files> --latest=false` (and `--prerelease` for a beta).
  **Never let one become "latest"**: the mod's installers download from `releases/latest`. The tag must not start with `b4` or `win-` (`release-settings.py`).
- An update (`SelfUpdate.kt`) looks at the tags `launcher-v*`, takes the newest version (betas only for who has a beta), checks GitHub's sha256 and replaces the one file.
- macOS: the app is signed ad hoc (`rcodesign`): without it a downloaded copy is "damaged". Not notarized (needs a paid Apple account): System Settings > Privacy & Security > Open Anyway.
- Windows: the .exe is not signed: SmartScreen > More info > Run anyway.
- Tests: `test/exe-test.sh` (the real file in an empty home folder, without a game and with every folder in `PZ_GAMES`), `SelfUpdateTest`. Checked 2026-12-24: Linux without a game and with 42.20.4,
  42.21, 42.22.2, 42.23; the Mac (M1); Wine 11 (starts, draws). **Not tested: a real Windows, an Intel Mac, an update from a real release.**

## Home (2026-12-24)

The save played last in the chosen game: the character's name (DEAD beside it), job, time survived, kills, the game's date; the game's map with the
character in the middle (wheel or + / - zooms, street and place names), the skills above 0, CONDITION, TRAITS. INSTALL / UPDATE shows on top only when something
is to do; VERIFY FILES and UNINSTALL are in VERSIONS, the activity log and REPORT ISSUE in the play sidebar (every page).

- The newest folder of `Saves/` whose name does not start with `pzopt-` (the test rig's copies). Read on a worker, again when `players.db` or `map_t.bin` change. Never written.
- Of several local characters the living one counts, else the last to die; without one the hosted game's (`networkPlayers`). A save from someone else's server has none: the page says so.
- `SaveFile.Reader` follows `IsoPlayer.load` field by field (it cannot skip: only item stacks carry their length). **Checked on versions 244 to 253 (42.23).** A game update
  that adds a field breaks it: a version it cannot read, or numbers no character has, gives only the name and the place. Compare `IsoGameCharacter.load`, `BodyDamage.load`,
  `Stats.load`, `HumanVisual.load` after a port; `PZ_SAVES=<Saves folder>` with `SaveTestKt` prints what is read from each save.
- The page does not tell what the game hides: a zombie infection is read past and never shown.
- A row is white from where the game first shows a moodle for it.
- The map is `media/maps/Muldraugh, KY/worldmap*.xml.bin`; a map mod's place and Build 41 have no picture.

## Game worktrees (2026-12-10)

A worktree is a game of its own: a version, mods, saves and settings. `<root>/<name>/` holds `worktree.properties`, `game/`
(a full game folder) and `Zomboid/` (its user folder). The game starts from `game/` with `-cachedir=<worktree>/Zomboid`
(everything under ~/Zomboid moves there; pzopt's own files follow it) and `-modfolders mods` (Workshop subscriptions left
out, unless the worktree was made with "Steam Workshop"); `-nosteam` with Direct.

- Root: the player's choice, else `~/PZWorktrees`, or `<Steam library>/PZWorktrees` when the game is on another disk (so files
  clone). The launcher's own state (root, the worktree in use) is `launcher.properties` in its own folder (`Model.ownFolder`: `~/.local/share/pzopt-launcher`,
  `%LOCALAPPDATA%\pzopt-launcher`, `~/Library/Application Support/pzopt-launcher`; `--state <file>` in tests).
- USE points the whole launcher at it: `Model.gameDir` + `Model.zomboidDir` (SAVES, backups, the report, the presets). PLAY
  starts it (the main game too: through `steam://rungameid/108600`, or `Worktrees.starter` with `-nosteam`).
- Versions come from: the main game, another worktree, a chosen folder, a depot Steam's console downloaded
  (`steamapps/content/app_108600/`). Nothing is downloaded: for another version switch Steam's beta branch, make a worktree,
  switch back.
- Copying: `Files.copy`, which clones on btrfs / ZFS / XFS / APFS with the game's Java 25 (12 GB, 50k files: 0.85 s on the
  desktop). Where the disk cannot clone (ext4, NTFS), or a mod lies on another disk, files go through the store (below).
  Steam replaces files in an update (45k files hard-linked from the install to `pzsrv-stock`, none changed over three
  updates on Linux), so a shared file keeps its old content.
- Mods "Active" = `mods/default.txt` + the ticked saves' `mods.txt` + everything they `require=`. `reset-mods-*.txt` is copied
  too: without it the game empties `default.txt` at its first start.
- A benchmark run (`harness/run.sh`) borrows the main game. A worktree made meanwhile leaves out the harness mod, its flag file and `pzopt_harness_continue.lua`, and takes the
  player's files that the run keeps as `*.pzopt-orig` (`Bench`): the first one made here started the Louisville bench in the player's save copy at each PLAY (2026-12-26).
- Built in `.creating-<name>` and renamed when complete. Delete asks first, refuses while that game runs, and never follows links.

**Build 41 (checked on 41.78, 2026-12-10).** It has no `projectzomboid.jar` (classes lie loose: `Model.isGame` / `classBytes`), runs
Java 17 and an LWJGL without stb: nothing to the launcher, which has its own of both. A 41 worktree leaves out what
PZ Optimization's manifest lists (Steam does not remove it on a branch switch and its Lua would load), and its `options.ini` loses
Build 42's `autozoom=false,...` (41 stops reading the file there: 1280x720, terms again). Saves a version cannot load
are shown but cannot be ticked (`saveProblem`: `map_ver.bin` against `IsoWorld.WorldVersion`; 41.78 = 195). Files other mods put
into the game's `media/` by hand are copied as they are. Free-space checks on ZFS: look at `avail`, `used` counts clones in full.

## Mods (2026-12-23)

The MODS tab works on the game in use (the main game or a worktree). "SAVES" in the sidebar picks the list: new games (`mods/default.txt`) or one save
(its `mods.txt`); a game the player Hosts has its own list in its server settings, set in the game. Switching a mod on switches on what it
`require=`s, switching one off also those that need it. The main game's mods come from Steam, so there only the switches work.

- A worktree holds **copies**: ADD MODS takes them from the Workshop items on this PC and `~/Zomboid/mods`, with what they need; REMOVE; UPDATE
  when the source has changed (`<worktree>/mods.properties` remembers where each came from, outside `Zomboid/`). Staged in `.mods-new`, then
  moved in; links out of the worktree are never followed.
- The search takes a server's `Mods=` / `WorkshopItems=` line and names what this PC lacks. After a refused join the page says which mod the
  server asked for (`required mod "X" not found` in `console.txt`; the game stops at the first).
- **Servers**: the game joins only when each of the server's mods is in its mod folders, on or off. An isolated worktree does not see what Steam
  downloads (`-modfolders mods`), so for Steam servers with Workshop mods switch "Workshop" on in its detail (WORKTREES); with Direct copy them in.
- Host: the game starts the server itself with the worktree's `-cachedir` but without `-modfolders`; with Steam that server takes Steam's version of
  a mod while the client takes the copy. With Direct both take the copy.

### Shortcuts (2026-12-26)

The "Shortcuts" row of a worktree's detail: OFF | ON "on the desktop" and OFF | ON "in Steam". Both start `<own folder>/play/<copy of the launcher> --play "<worktree>"`;
the copy is there because the player may move the download, and a newer launcher replaces it at its start (`Shortcuts.refresh`; never by an older one).

- `--play` (`Model.playAndWait`) is PLAY without a window: backup, sandbox, native image or Java as set for the worktree. It waits until the game ends (Steam then counts the
  time; ~70 MB), shows a message box when it cannot start, changes no launcher setting, and a second press while the game runs is refused (`<worktree>/.playing`).
- Linux: a `.desktop` file (the Exec line is escaped twice; GNOME also wants `metadata::trusted`). Windows: the .exe itself makes the `.lnk` (`--make-shortcut <name> <dir>`,
  `app/start_windows.go`). macOS: a small .app around a script. The path is kept as `shortcut=` in `worktree.properties`; deleting the worktree removes both shortcuts.
- Windows hands Java its arguments in the PC's code page, so letters outside it arrive as "?": the stub passes the paths as `PZOPT_LAUNCHER_EXE` / `PZOPT_LAUNCHER_PLAY`.
- Steam: `userdata/<account used last>/config/shortcuts.vdf`, read by Steam only when it starts ("restart Steam" in the row until then). A file that would not come back byte for
  byte is refused; the one before is kept as `shortcuts.vdf.pzopt-backup`. The game's own pictures are copied to `grid/`. Steam from Flatpak cannot start it: the row says so.
- Tests: `ShortcutsTest`. Checked 2026-12-26 with a stand-in game: the packed Linux file, the Mac (M1, `open` on the .app), Wine 11 (the .lnk, also with a Cyrillic path).
  **Not tested: a real Steam reading the list, a real Windows.** Under Wine, link its user folders out of the real home first: it writes to `~/Desktop` and `~/.local/share`.

### The store (2026-12-17)

`<root>/.store/files/ab/<sha256>[-x]` holds each shared file once, named by its content; a worktree's file is a **hard link** to it, as
in pnpm and bun ("Share files", on by default, shown only when the disk cannot clone). Not symbolic links: Windows wants administrator
rights or Developer Mode for them, the sandbox would not have their target, and an installer writing through one would change it for all.

- Equal files are shared across versions, mods and names. Steam's files (the game, Workshop mods) on the same disk are linked into the
  store, not copied, so they take no space either; the player's own `Zomboid/mods` and other disks' files are copied into it once.
- Shared: the game's `media/`, `jre*/`, native folders and jars, minus what `pzopt-installed.txt` lists; of mods only pictures, models, sounds
  and maps (`SHARED_TYPES`), since a mod may write its settings into its own folder. Never saves, settings or `default.txt`.
  **Only share what is replaced, never written into**: a write goes to every worktree and to Steam's copy. `install.sh` / `.ps1`, the
  updater and BootRepair replace; `scripts/pzopt.sh` writes in place, only to its own (unshared) files.
- `index` remembers size + time + hash of the sources, `worktrees/<name>` what each worktree holds (keeps it in the store; spares the reading
  when one is made from it). A file whose size or time changed is hashed again before it is given out. `prune` runs after every
  creation and deletion. Deleting `.store` by hand harms no worktree.
- A disk without hard links (exFAT) or a file with too many (NTFS 1,024, ext4 65,000): a plain copy.

Measured with cloning switched off on the desktop's ZFS: six worktrees (42.23 four times, two of them with every Workshop mod, 42.21, 42.20)
hold 108 GB and take 2.3 GB beside the games and the Workshop; a 42.23 one 6 s the first time, 1.2 s after that, ~115 MB each. 42.23 played a
route from it with and without the sandbox: none of the 35,823 files changed. ext4 and NTFS themselves are untested.

### The sandbox (2026-12-17)

The game may run hostile code (a Java mod, a server's Lua: the 2026-08-26 chain ended in an arbitrary file write), so on Linux a
worktree's game started with Direct runs in bubblewrap. On by default; `worktree.properties` holds `sandbox`, `network` (both on)
and `x11` (off), switched in the detail of the WORKTREES tab. USE of a sandboxed worktree selects Direct; the line above PLAY says what
protects the game. If bubblewrap is missing or refused, the game does **not** start: only the player switches the sandbox off.

- Read only: `game/` (the game loads loose classes from it first: a writable one would keep an attack across starts) and
  `Zomboid/mods/` except `default.txt`. Writable: `Zomboid/`, and `<worktree>/cache` as `~/.cache`. The home folder is empty, the
  environment a short list (`KEEP`), no session bus, no PipeWire, own process numbers.
- So in a sandboxed game PZ Optimization cannot write `ProjectZomboid64.json` (heap, GC, AOT cache choices) nor update itself.
- Devices: the GPU and `/dev/input`, or only the controllers plugged in at the start when this user can read other input devices
  (the `input` group: a game could log every key; the desktop's user is in it).
- Display: Wayland with the X11 socket and cookie left out when the session and the game (`zomboid.wayland` in its Display class) can;
  else X11, where a game can read other X11 windows' keys. HDR on picks Wayland even with X11 allowed.
- Process 1 is a shell that waits for the last process: "Restart game" starts the next game from a helper that outlives the first.
  No `--die-with-parent`: it would end the game when the launcher closes.
- **Nothing in a worktree's `Zomboid/` is trusted by the launcher**, which runs outside: links in it that lead out are never followed
  (zips, NEW FROM THIS, OPEN / SHOW, thumbnails), backups and report zips go to `<worktree>/backups` and `/reports`, and no launcher
  code or state lives in any Zomboid folder. Keep to this in every new feature that reads or writes there.
- Not covered: Steam (its client connection; started that way the game is not sandboxed), Windows, macOS, the main game, kernel and driver
  exploits (no system call filter), the local network and this PC's own servers while the network is on, PulseAudio's microphone.

Checked on the desktop (queue jobs 17217 and two after it): 42.23 loads a save, draws and plays sound in it on Wayland + HDR and on X11; same
spot, same picture, 448 fps in and 447 out; the process sees 2 processes (739 outside), 1 controller (no keyboard), no X11 socket. "Restart
game" was only tested with a stand-in program.

Multiplayer with the real game: `launcher/test/mp/mp.sh <out dir> [server refused join two host stop clean]` (Linux: as a queue `cmd` job; macOS: by hand
over ssh while its queue is empty; `test/Rig.kt` drives the launcher's own classes). Passed on 2026-12-23 with 42.23 on the desktop
(sandboxed; Wayland) and the Mac (M1 Pro), without Steam: a server refuses a worktree that lacks its mods and MODS names the first one; after ADD MODS (left switched off) it gets
in with the server's mods; two worktrees on one server together; Host. Nothing written outside the worktrees on the Mac. Not tested: Steam servers and the Workshop
switch with a real server, Host with Steam, friends over the internet, Windows.

**macOS**: the app bundle holds `PlugIns/jre-aarch64` and `jre-x86_64`; a worktree is `game/Project Zomboid.app`, cloned in 6 s on APFS, started with
`open -n -a ... --args`. No sandbox there. The main game gets PZ Optimization's agent from the player's Steam launch option (`JAVA_TOOL_OPTIONS`, README), a
worktree does not: `Worktrees.agent` writes it into the worktree's own `Info.plist` before every start. Without it the overrides are off but their Lua files stay, and a
server kicks the player after 60 s ("Lua incorrect checksum"; an admin account is exempt, so test with a normal one).

**Windows**: the agent needs `jre64\bin` on the PATH or the game closes at once; `Worktrees.command` puts it there (as `pzopt-launch.cmd` does for Steam). Untested.

Tests: `launcher/test.sh` (with a hostile stand-in game in the real sandbox; after `build.sh`; a fake game in a temporary folder). Checked once for real on 2026-12-10: cloned
42.23-RC3, started to the menu with and without Steam (queue job 16870; 41.78: 16873, 42.21 beside it: 16871), wrote only inside the worktree except the agent's
`~/Zomboid/pzopt/agent.log` (`src/agent/pzoptagent/Agent.java`: the default folder, unless the launch has `-cachedir=`). Windows starts are untested.
The in-game updater finds no Workshop copy beside a worktree's game, so a worktree keeps its PZ Optimization version.

### Native images (2026-12-26)

An isolated worktree can be converted: its game, PZ Optimization and its Java mods become one program (`<worktree>/native/ProjectZomboid64[.exe]`), compiled
ahead of time by Oracle GraalVM 25.0.3 on the player's PC. The Java game stays as it is; `image=on|off` in `worktree.properties` says which one PLAY starts.
It is for slow PCs with few cores (the numbers in the dialog are measured: `docs` of the 2026-12-26 native image study); never offer it as a general speed-up.

- **Steps** (`Native.build`, all in `<worktree>/.native-work`, output in `<worktree>/native-logs/build.log`): GraalVM (found, or Oracle's archive with the sha256
  in `DOWNLOADS`, unpacked into the launcher's own data folder) → `Base`: the game's jar + our overrides + the agent's branch forms → `Bake`: ZombieBuddy
  itself applies every patch in a throwaway Java, the changed classes are written down → `Finish`: one jar, with stand-ins for what makes classes at run time
  (`image-zb/`) → `Meta`: everything the image must find by name, worked out from the classes and native libraries for the system → `native-image`.
- **Nothing is traced on the player's PC.** `Meta` reads: what Lua gets, JNI (native methods, and class names that stand as text in the .so / .dll), XML-bound classes, the
  foreign calls (`Ffm`), a mod's reflection by its strings. `recorded.json.gz` adds names one run on Linux asked for. A gap shows as
  `Missing...RegistrationError` in `launch.log` (the image runs with `-XX:MissingRegistrationReportingMode=Warn`): fix the rule in `Meta`, not a list.
- **A mod's library must not come along whole.** Registering all constructors of a mod's jar pulled 3,800 Vulkan classes and ByteBuddy in and filled the 7.5 GB heap
  (the build then only collects until `GCTimeLimit` or `Slim` stops it). Only a mod that makes objects by reflection gets constructors.
- **Memory** (`Native.size`): the builder's heap is what is free less 1.9 GB (1.4 for the builder beside its heap, 0.5 for the desktop), at least 3.8 GB (5.3 with Java mods), at most
  7.5, or 10 on PCs with more than 24 GB of which 16 are free. Below 6 GB: serial collector, 400 MB for new objects, at most 4 threads. The image is the same (-O3, profile, G1). On Linux in
  a systemd scope of heap + 1.4 GB without swap, first in line for the OOM killer, idle priority; elsewhere only the heap is bounded.
  An 8 GB laptop (i5-6300HQ, 4 cores, 6.4 GB available) converted a game without Java mods in 17:40 with 4.2 GB of heap, 5.5 GB in all.
- **What the builder's memory was** (full collections forced every few seconds, GraalVM 25.0.3): 1.6 GB in use for most of the build, but 4.8 to 6.0 at the end of the analysis and 4.4 while writing the image. Two causes,
  both off for every PC now (3.4 GB at the worst moment, `LEAST` comes from that):
  - it runs static initialisers itself to have their results in the image, and wrote loops out to 2,000 steps each, nested, before giving up on them: `SimulateClassInitializerMaxLoopIterations=100`
    (it cannot be switched off: the build fails);
  - with a profile it keeps a source line for every machine instruction until the end (1.3 GB), which only debug information reads, and refuses `-H:-TrackNodeSourcePosition`. `resources/native/slim/Slim.java`,
    a `Feature` in the builder, empties a method's list once it is compiled. It uses the builder's inner classes by name: with another GraalVM it may print `pzni.slim: off`, and the build needs the 1.3 GB again.
  - now and then (1 of 13 images with the builder as it is; byte fields, which hardly matter, in every one) a whole kind of `VarHandle` stays unresolved: the builder copied the JDK's table of its methods (`VarForm.memberName_table`) before it was filled. With
    `IsoMovingObject.pzoptSnapshotFrame` hit, every `getX` of a zombie allocates, 137 instead of 200 fps (2026-12-28). `resources/native/slim/pzfix/VarForms.java` (a second `Feature`) fills all tables first;
    `src/ImageCheck.kt` looks at the finished image (5 s at most, Linux on x86-64 only) and `Native.build` compiles once more when it is hit. `PZOPT_IMAGES=<image>:… ` prints the look in `test/NativeTest.kt`.
    `Slim` also ends a build that spends 85 % of two minutes cleaning up a full heap (the serial collector has no such limit itself).
  About half of the analysis goes into fields registered for reflection (30,000, the builder walks all unsafe accesses again for each): time, not memory, and Lua may read any of them.
- Viewpoint + ZombieBuddy: 4.8 GB in use at the worst moment, so 7.2 GB free; an 8 GB PC converts only without its Java mods (LEAVE OUT).
- **The crash at the end on Wayland** (Dell, Intel + NVIDIA, 7 of 7 runs, one with an image from before the memory work): the game's `Display.destroy` frees its GLFW error callback and then closes the
  window; where closing reports an EGL error, GLFW calls what was freed. `Base.callbacks` unhooks it first, in the image only. The Java game makes the same call after the free and survived
  every time so far; the same line belongs into the mod's `Display`. To look at such an end: `SegfaultHandler` in `launch.log` (the harness and the queue call that run fine).
- **Open**: on the same laptop, on Wayland, every image run stands still once for 1.2 to 2.8 s about 1.5 s after the bench route starts; a thread of the graphics driver works meanwhile. Not with Java, not
  on X11, not on the desktop, and the same with images from before the memory work. X11 is no way out: 42 fps there against 72.
- PZ Optimization's settings that are compiled in or cannot work are listed in `resources/native/settings.txt` (no setting is named in the Kotlin, `MenuTest`).
- **Out of date** (`fingerprint` / `changes`): the game's jar, PZ Optimization's files, the settings that are compiled in, each Java mod's jar, the builder's sources.
  An image out of date is never started; PLAY says why and starts Java.
- **Collector** (since 2026-12-28): the project's own, `resources/native/gc` (`Native.collector`; source and licence: `PROVENANCE.txt` there), on all three systems when GraalVM is `FRAME_FOR`; on Windows it plays (2026-12-31), not measured against Serial.
  Otherwise G1 on Linux and Serial elsewhere; `PZOPT_NATIVE_GC=frame|G1|serial` chooses. Desktop against G1: fps +4 %, 1 % low +13 %, typical pause -71 %. Dell (4 cores, 2 runs each): drive 105 / 99 fps,
  longest frame 43 / 97 ms; Louisville level (17.7 / 17.9 fps, 1 % low 3.6 / 3.9). M1 Pro: longest frame 59 ms against 0.9-1.0 s with Serial. What follows is about those two fallbacks:
- G1 exists only in images for Linux, the others get Serial with `SERIAL`'s options and the policy `BySpaceAndTime` (measured on Linux with
  `PZOPT_NATIVE_GC=serial`, bench route at full speed): as native-image sets it, a full collection of 1.2 s in 35 s and 262 ms in between (522 fps), with a smaller young size four of 0.8 s;
  with 64 MB of new objects and 98 % of the time in small collections 20-70 ms once or twice a second (755 fps, G1 750-780), and 1.1 s when the heap is full
  (after 100 s with 3 GB: so at least 4 GB, 6 on PCs with more than 24, 3 on PCs with 8 to 12). No setting shortens that long one: the serial collector walks every live object.
- **Windows, pictures**: `awt.dll` asks Java for other names than Linux' library (`Toolkit.getDefaultToolkit` first; without it `ImageIO` is dead: no cutaway masks, no resume screenshot). `recorded-windows.json`, one entry a line, holds what GraalVM's
  tracing agent saw there for the picture calls the mod makes; `Meta` adds it for Windows. A new kind of picture call may need more.
- **Windows, renaming**: a folder with a mapped file in it cannot be renamed, and Java unmaps only when it collects. Beta 8's `ImageCheck` mapped the new image just before its folder was renamed, so every conversion failed at the last step ("cannot rename image to native").
- **macOS**: native-image has no AWT there, so `ImageIO` throws: `CutawayMask`, `Props`, `Mirrors`' masks, `GifTextures`, `GroundTileArt`, `ResumeShot` do without.
  Built and played on one M1 Pro with 16 GB (8 minutes, 6.4 GB, 170 MB). Oracle has no GraalVM 25.0.3 for Intel Macs.
- **`profile.iprof.gz`** (`launcher/profile.py` makes it from GraalVM's own recordings): without it the image was a third slower. Class and method names, call and
  branch counts; no code. After big changes to the overrides record again.
- The mods' code runs while converting (`Bake`): on Linux in the worktree's sandbox without network. On Windows and macOS as freely as in the game.
- Off in an image: the updater inside the game, the Lua compiler (`luaJit`, `luaJavaFast`), `aotCache`, everything that needs an agent.
- To try things: `PZOPT_KEEP_NATIVE_WORK=1`, `PZOPT_NATIVE_GC=serial`, `PZOPT_NATIVE_HEAP=<MB>`, `PZOPT_NATIVE_OPTIONS` (for native-image), `PZOPT_NATIVE_ARGUMENTS` (for the image);
  `test/Rig.kt` `native | convert | image | play`; `--screenshot <file> --live <s> --click x,y …` works the real pages without a window (without `--live` it is a dry run). First image on a real Windows 2026-12-31 (Windows 11, 16 threads, 33 GB, RTX, Visual Studio Build Tools 2022, no Java mods): 2:52, 201 MB, played the 25 s bench route uncapped at 638-660 fps (Java with ZGC and 3 GB: 560 / 609). `test/NativeTest.kt` and `WorktreesTest.kt` stop early there: they make symbolic links and start shell scripts. An 8 GB Windows PC gets the same small build, with nothing but the heap to bound it (page file instead of compressed swap): not tried.

### Images for an Android phone (2026-12-28)

The NATIVE IMAGE dialog's second target, ANDROID PHONE: the same steps make `<worktree>/phone/zomdroid-<name>.zip`, which the player copies to the phone and imports in Zomdroid
(Optimization > Native image). The format is agreed with Zomdroid (`image.json` format 1, `lib/`, `files/`): `Native.finishPhone` and `Phone.pack` write it. PC image and package of a
worktree are independent (`native/`, `phone/`); the log is `native-logs/build-phone.log`. Java mods are never in it.

- **No NDK, no C compiler, no emulator on the player's PC.** native-image writes one object file and stops (`-H:+ExitAfterRelocatableImageWrite`); what it would ask a C compiler and a phone, the
  sizes of Android's C structures, comes from the jar (`-H:+UseCAPCache`, `native/android/cap`); Google's `lld` links it (`Phone.link`). lld and Android's stub libraries are ten files taken
  out of Google's NDK archive with HTTP ranges (`Phone.PARTS`: offset, sizes, sha256), 25 MB instead of 722, kept in `<launcher's folder>/android-linker` (64 MB, half of it on a disk that compresses).
- **In the jar** (`resources/native/android`, 2.2 MB, 0.6 MB of the download): the static C libraries of OpenJDK and GraalVM (GPL + Classpath Exception), LWJGL 3.4.1's three libraries, an empty `libawt.so`.
  Made by `launcher/android/build.sh` (`build.sh cap` for the answers too), commits pinned there, origin and licences in `PROVENANCE.txt` and `licenses/`. **A launcher release that carries them has to
  publish `build/launcher/android/pzopt-launcher-android-sources.tar.gz` beside it.** After a new `FRAME_FOR` run `build.sh cap` with that GraalVM. SQLite's library comes out of the player's own game jar.
- **Exactly GraalVM `FRAME_FOR`** (the libraries and answers belong to it); any other one here is ignored and that one downloaded.
- **Two classes of the builder are changed** on the player's PC (never shipped) and given to it with `--patch-module`: names of Android's C libraries, and callback code readable too, not only executable
  (`Phone.foreign` in `resources/native/android/build`). `pzni.slim.Android` takes a folder that does not exist out of the builder's list: without it the build ends after the analysis.
- **What Zomdroid changes in the game's classes at run time is changed at build time** (`resources/native/android/build/pzni/build/Phone.java`, its hooks `image/pzni/Phone.java`): no list of the PC's parts, the old
  picture for the menu's video, FMOD loaded by Zomdroid, OpenGL 3.3 reported as absent (the game's 2.1 drawing, as Zomdroid has it on every renderer), one text per shader, two old field names for the network library, the keyboard's file, the controller's A on Build 42.22. The log lists
  them; `NOT CHANGED` there means that the game looks different now. Its performance patches are not carried over.
- **Refused** (dialog, before anything is downloaded): a PZ Optimization that draws a black world with phones' OpenGL, found by a name in its class (`phone-needs` in `android/settings.txt`), not by its version; a
  game without `natives/android`. The builder refuses another LWJGL than 3.4.1.
- **Linux on x86-64 only.** native-image takes `java.base`, so its file system classes, from the Java it runs on, and writes the object format of that system: on Windows and macOS the image would hold Windows' or
  macOS' file code. The choice is hidden there, one line says why. WSL might do on Windows; not tried.
- The finished library is looked at (`Phone.look`): ARM, 16 KB pages, `JNI_CreateJavaVM`, nothing asked for that Android's libraries lack.
- By hand: `test/Rig.kt` `native-phone | convert-phone <worktree>`.Measured on the desktop with 4 of its 16 threads (game 42.23, 2026-12-28): 6:24 with the launcher's own choice
  (7.5 GB heap, peak 7.35 GB), 8:13 with 3.8 GB (peak 5.05 GB, the least the launcher gives it). Library 188 MB, package 103 MB, 217 MB on the phone. It asks for the same 221 functions of Android and exports the same start functions as the image made by hand.
  native-image writes its list of exports only when it calls the linker itself, so `Phone.link` writes its own.
- Open: compiled for every ARM processor (`-march=compatibility`; what phones since 2018 can do more is not used); `java.base` holds a few x86 numbers for file flags (`O_NOFOLLOW` and the like), without harm so
  far; `ImageCheck` reads x86-64 only.

## Mod configuration (2026-12-23)

The in-game PZ OPTIMIZATION screen is the only source: **no setting's name, text, value, default or preset is written down in the launcher** (`MenuTest` fails when a
key is). A setting added to the game's menu is here the moment that build is installed; a worktree shows its own version's.

- **Each game has its own configuration**: the page shows the one of the game chosen in the sidebar (or by CONFIGURE in WORKTREES), read from its own game folder and
  saved into its own `Zomboid/` (settings, own presets, frame rate caps). A running game locks only its own. `MenuTest` checks that nothing reaches another game's files.
- `Menu` starts `MenuHost` on the game's Java (class path: launcher jar, game folder, game jar; working folder: the game's, where the Lua engine looks for `stdlib.lua`).
  It loads the installed `media/lua/client/pzopt/*.lua` unchanged into the game's Lua engine with the stand-ins of `menu.lua`, and asks the installed `pzopt.Config` for keys,
  defaults on this PC and pins. About 0.5 s to start, a page up to 27 ms, answers are JSON lines.
- `menu.lua` appends an export of the screen's local functions to `pzopt_mainscreen_menu.lua` (`L.TAIL`): **rename one of them in the menu
  (`settingsTree`, `titleOf`, `tabPage`, `movedSettings`, `TABS`...) and this page says it cannot be shown.** Run `launcher/test.sh` after changes to the menu's structure.
- The process writes nothing: it answers what changed and `Settings` saves it. It gets the `-Dpzopt.*` of `ProjectZomboid64.json` and a temporary home. It ends 3 s after the tab
  is left, before an install and when it does not answer for 10 s; it starts again when a file of the menu or `pzopt-installed.txt` changes. What the game saves meanwhile is read again.
- It runs the game folder's code outside the sandbox. That folder is read only for a sandboxed game; nothing of `Zomboid/` is run, only read as text.
- Left out: what acts on a running game (show the overlay now, record). Shown, but done in the game: benchmark runs, the check of Java mods, the DLSS files.
- Its controls are those of Crossbar's Quick Settings (`segmented`, `segments`, `slider` in its `crossbar.c`), one column at the right edge, 28 px high, the ring bright on the row
  that is chosen or under the pointer: OFF | ON; names in one box while they fit, else a list; **an amount (three or more choices that are all numbers) is a slider** with its
  value beside it, white while it is dragged. It stops at the menu's own values, evenly spaced, and saves when let go. Arrow keys: up / down the row, left / right its
  control, Enter flips a switch. `--drag x,y` holds the last `--click` and moves it, `--keys down,left,enter` presses keys after the clicks.
- `--no-games` (tests): as if no game runs. `PZ_MENU_GAME=<folder>` points `test.sh` at another game than the shared install (peers reinstall that one all the time): the files of a
  release zip beside links to `projectzomboid.jar`, `jre64`, `stdlib.lua`, `stdlib.lbc`.

## Actions and settings (2026-12-23)

Every button acts. In screenshot mode (`Model.linksDry`) the ones that leave the launcher log what they would do.

- Settings live in `launcher.properties` (`Worktrees.setting` / `keep`): how each game starts, backups (first, how many, where), close on start, check for updates.
- PLAY backs up the save played last when it changed since its last backup (on by default); if that fails the game does not start and ACTIVITY says why.
- RESTORE makes a backup of the save as it is first, unpacks beside it, swaps the folders, and only then removes the old one; an entry that leads out of the save
  refuses the whole zip. Not while a game runs. A save that is gone is still listed from its backups.
- INSTALL / UPDATE / UNINSTALL refuse while that game runs (the installers would wait for it without a word) and for a release of another revision.
- MOD CONFIGURATION can be read but not changed while the game runs (it writes its options at the end).
- macOS: a start by Steam needs the launch option (VERSIONS copies it); Direct brings the agent itself.

Tests: `launcher/test.sh` (`SaveTest`: a save written in the game's order, 4,000 damaged ones; `ActionsTest`: a stand-in game in a temporary folder; `LAUNCHER_NET=1` also installs the newest GitHub release into it and removes it).
Never try INSTALL, RESTORE or presets on the shared main game: use `--game` / a temporary home.

Open: a real Windows PC (see "Distribution"), `install.ps1` from here and game starts on Windows, servers with Steam.
