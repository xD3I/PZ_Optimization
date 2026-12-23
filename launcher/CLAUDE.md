# launcher/ (2026-12-06)

A desktop launcher for PZ Optimization in Kotlin, drawn with the game's own LWJGL 3.4 (GLFW, OpenGL 3.2 core,
stb_truetype from `projectzomboid.jar`, natives included for Windows / Linux / macOS). It ships no native file, so it
is one jar + `pzopt-launcher.cmd` / `pzopt-launcher.bash`. Given out through GitHub releases, not the Workshop: see "Distribution".

| Path | What |
|---|---|
| `src/pzopt/launcher/Main.kt` | window, loop (idles at zero frames, capped at the monitor refresh while animating), `--screenshot` / `--smoke` / `--click` test modes |
| `Gfx.kt` | one batched draw a frame: SDF rounded rects, hairline rings, glows, glyph quads (GLSL 1.50) |
| `Fonts.kt` | stb_truetype atlas (rebuilt per monitor scale), text measure / draw, rotated text for the stripe |
| `Ui.kt` | the README / Workshop card palette (monochrome: white = ours, grey = stock; `harness/efficiency-anim.py`), immediate-mode input and eased per-widget animation |
| `Screen.kt` | the layout in the card template, three zones: the black strip (`PZ_Optimization` reading top to bottom; GitHub / Discord / Workshop icon links at its foot with tooltips), the main section (breadcrumbs and the tab row on top: HOME, VERSIONS, WORKTREES, MODS, SAVES, MOD CONFIGURATION, Ctrl+Tab steps; HOME = the save played last, see "Home"; the play sidebar holds the activity log with a secondary REPORT ISSUE button on its head line that opens the report dialog (two steps to try first with a "still happens" tick each, the files to attach with OPEN / SHOW: `pzopt/options.ini`, `mods/default.txt`, the newest save with < > to pick another and ZIP A COPY into `Zomboid/pzopt/reports/`, `console.txt`; a Markdown template for GitHub or Discord with the ticks, versions, mods and system filled in, COPY to the clipboard; OPEN DISCORD and the prefilled GitHub form); VERSIONS: the game folders found (Steam's `libraryfolders.vdf`, CHOOSE FOLDER… = tinyfd's folder picker from the game jar, USE switches), what is installed (commit from the game folder's `pzopt/build-info.properties`) and whether it fits, then every GitHub release newest first with its date, the game build / revision it was made for (the release body names one, its `pzopt-<revision>-classes.zip` files say every one it fits: `Release.fits`), fits or not, its first note sentence and an INSTALL column (a button on every release to switch versions; INSTALLED on the one in place; dim with a "made for X, this game is Y" tooltip and refused for another game revision, since BootRepair would remove it), the wheel scrolls, a clicked row's full notes below with ON GITHUB; SAVES: backup settings (back up before playing, keep N per save, the folder: `Zomboid/pzopt/backups/<mode>/<save>/<yyyyMMdd-HHmmss>.zip` or CHOOSE FOLDER…), every save last played first with its monochrome thumbnail, mode, size, mods, backup count and a BACK UP button, the selected save's picture and backups with RESTORE / SHOW / DELETE, a warning while a game process runs), the play sidebar on the right (Steam / Direct, the launcher's own options; PLAY at its foot with the Steam mark when launching through Steam); square, hairline rules |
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
| `Store.kt` | the files worktrees share, once per content (pnpm / bun style): see "The store" |
| `WorktreesPage.kt` | the WORKTREES tab, the NEW WORKTREE and DELETE dialogs |
| `Mods.kt` | the mods of a game folder, the engine (no drawing): see "Mods" |
| `ModsPage.kt` | the MODS tab and the ADD MODS dialog |
| `Icons.kt` | SVG path parser (M L H V C S Q T A Z, packed arc flags) + headless Java2D rasteriser: the marks go into the glyph atlas under the fonts |
| `Json.kt` | a small JSON reader for the GitHub API |
| `Thumbs.kt` | save thumbnails (`thumb.png`) as luminance in 16 slots of 256 px at the glyph atlas' foot (rows 3840+), drawn through the glyph path; re-uploaded after an atlas rebuild (`Gfx.atlasGen`) |
| `Model.kt` | game folder (switchable), revision (`zombie/GitVersion.class`) and build (`new GameVersion(42, N)` in `Core.class`) read as data, `pzopt-installed.txt`, the GitHub release list (60 newest), the actions, links (xdg-open / open / rundll32) and issue reports: the repo's issue forms with `platform`, `game-version`, `pzopt-version` and `system` (CPU, GL renderer + driver, RAM, OS, display mode; no paths, no user name) prefilled |
| `resources/icons/` | GitHub, Discord, Steam marks (Simple Icons, CC0; `SOURCE.txt`), the dropdown chevron |
| `resources/fonts/` | Martian Mono semi-wide regular (`~/.local/share/fonts/specimens/MartianMono-sWdRg.ttf`, the cards' only face) + its OFL |

Build: `launcher/build.sh` → `build/launcher/pzopt-launcher.jar` (~2 MB: classes, Kotlin stdlib, font) plus the
starters. Needs `kotlinc` (2.5.0 lives in `~/.local/share/kotlinc`). It compiles against only the `org/lwjgl` classes of
the game jar: the game jar also carries a Kotlin **1.4.10** stdlib, so the launcher jar goes first on the run classpath.

Run: `build/launcher/pzopt-launcher.bash [--offline]` (finds the game through Steam's `libraryfolders.vdf`; `PZ_GAME_DIR`
overrides). Tests without a window on the shared desktop: `--screenshot out.png [--scale 2] [--mouse x,y] [--click x,y ...]`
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

GitHub releases only (maintainer: "this goes outside of" the Workshop). `launcher/pack.sh` = build + `build/launcher/release/`: `pzopt-launcher.zip` (jar, starters, README,
icons, both installers), `launcher.ps1`, `launcher.sh`, `assets.txt`; `scripts/release.sh` runs it and uploads them with every release, so `releases/latest/download/...` always works.
Sources of all but the jar and the starters: `launcher/dist/`. Apart from `install.sh` / `install.ps1`, which put PZ Optimization into a game and are not touched by this.

- The player runs one line (`irm .../launcher.ps1 | iex`, `curl ... launcher.sh | bash`) or unpacks the zip and starts the starter. It goes into `<own folder>/app/` with a Start menu
  entry and an entry under Settings > Apps, a `.desktop` file, or `~/Applications/PZ Optimization.app`. No administrator rights. `--uninstall` / `-Uninstall` leaves `launcher.properties`.
- The starters find the game: `PZ_GAME_DIR`, `game.txt` beside them (`--dir`), Steam's libraries (Windows: Steam's folder from the registry).
- **Its version** (`version.txt` in the jar) is the last commit that changed `launcher/`, `install.sh` or `install.ps1`, not the release: a release of an unchanged launcher offers nobody an
  update. The zip's label on GitHub carries it (`...launcher 20261224-0712-855a1a68 (...)`); no label = no offer. A changed tree builds `dev-...`, which never updates itself and which
  `release.sh --publish` refuses. Pre-releases are never offered.
- An update checks GitHub's sha256, replaces the starters, and leaves the jar as `pzopt-launcher.jar.new`; the starter puts it in place, waiting up to 15 s for the old window. On Windows
  an open jar cannot be renamed or deleted **but can be written over** (Java opens it so), which would break the running launcher: always delete or move first.
- `pzopt-launcher.cmd` needs CRLF (`build.sh` converts it).
- Tests: `test/install-test.sh` (Linux, macOS; run by `test.sh` after `pack.sh`), `SelfUpdateTest`. Windows, by hand in Wine 11 with the Windows Java of an old copy of the game: the `.cmd` found the
  game on D: (spaces, `&`), waited for an open launcher, swapped, drew the window. `launcher.ps1` ran in PowerShell 7 on Linux with stand-ins for the shortcut and the registry (PowerShell does
  not run in this Wine). **Not tested: a real Windows, Windows PowerShell 5.1, the shortcut, the Apps entry, SmartScreen.**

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
- Built in `.creating-<name>` and renamed when complete. Delete asks first, refuses while that game runs, and never follows links.

**Build 41 (checked on 41.78, 2026-12-10).** It has no `projectzomboid.jar` (classes lie loose: `Model.isGame` / `classBytes`), runs
Java 17 and an LWJGL without stb, so the launcher is compiled for 17 and takes LWJGL from `lwjgl.jar` in its own folder
(`Lwjgl.kt`: kept the first time the launcher runs on a game of 42.21 or newer; without that copy the starters refuse on 41, and
the launcher crashes at start on 42.20 and older). On Java 17 `Files.copy` does not clone, so `Worktrees.run` uses `cp --reflink`. A 41 worktree leaves out what
PZ Optimization's manifest lists (Steam does not remove it on a branch switch and its Lua would load), and its `options.ini` loses
Build 42's `autozoom=false,...` (41 stops reading the file there: 1280x720, terms again). Saves a version cannot load
are shown but cannot be ticked (`saveProblem`: `map_ver.bin` against `IsoWorld.WorldVersion`; 41.78 = 195). Files other mods put
into the game's `media/` by hand are copied as they are. Free-space checks on ZFS: look at `avail`, `used` counts clones in full.

## Mods (2026-12-23)

The MODS tab works on the game in use (the main game or a worktree). "MODS ON FOR" in the sidebar picks the list: new games (`mods/default.txt`) or one save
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
