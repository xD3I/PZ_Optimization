# launcher/ (2026-12-06, redesigned after Crossbar 2026-12-23)

A desktop launcher for PZ Optimization in Kotlin, drawn with the game's own LWJGL 3.4 (GLFW, OpenGL 3.2 core,
stb_truetype from `projectzomboid.jar`, natives included for Windows / Linux / macOS). It ships no native file, so it
passes the Workshop validator (`scripts/workshop.sh:22`): one jar + `pzopt-launcher.cmd` / `pzopt-launcher.bash`.

| Path | What |
|---|---|
| `src/pzopt/launcher/Main.kt` | window, loop (draws only when something changed, moves, or once a second; capped at the monitor refresh while animating), keys, controllers (`Pad`: asked every 16 ms while focused), `--screenshot` / `--smoke` / `--keys` test modes |
| `Gfx.kt` | one batched draw a frame: SDF rounded rects, hairline rings, glows, glyph quads (GLSL 1.50) |
| `Fonts.kt` | stb_truetype atlas (rebuilt per monitor scale), text measure / draw, rotated text for the stripe |
| `Ui.kt` | the colours (`Theme`, the cards' roles) and the input of one frame (`Input`, `Key`) |
| `Bar.kt` | the whole look and handling, see "The bar": `Page` / `Row` / `Choice` / `Field` are data, `Bar` draws and drives them. No launcher logic in it |
| `Screen.kt` | the sections PLAY, SAVES, VERSIONS, SETTINGS, HELP as pages |
| `ModPages.kt`, `WorktreePages.kt` | the sections MODS and WORKTREES |
| `Presets.kt` | the presets: the in-game screen's own (`/presets.txt`, written at build time by `presets.lua`, which runs the game screen's Lua with stand-ins, so they never drift) and the player's (`Zomboid/Lua/pzopt-presets.ini`); reads and replaces `pzopt/options.ini` |
| `Installer.kt` | runs the project's own `install.sh` / `install.ps1` (in the jar) on the game in use: install a tag, uninstall |
| `Worktrees.kt` | game worktrees, the engine (no drawing): see "Game worktrees" |
| `Sandbox.kt` | the bubblewrap command a worktree's game runs in (Linux, Direct): see "The sandbox" |
| `Store.kt` | the files worktrees share, once per content (pnpm / bun style): see "The store" |
| `Mods.kt` | the mods of a game folder, the engine (no drawing): see "Mods" |
| `Json.kt` | a small JSON reader for the GitHub API |
| `Thumbs.kt` | save thumbnails (`thumb.png`) as luminance in 16 slots of 256 px at the glyph atlas' foot (rows 3840+), drawn through the glyph path; re-uploaded after an atlas rebuild (`Gfx.atlasGen`) |
| `Model.kt` | game folder (switchable), revision (`zombie/GitVersion.class`) and build (`new GameVersion(42, N)` in `Core.class`) read as data, `pzopt-installed.txt`, the GitHub release list (60 newest), the actions, links (xdg-open / open / rundll32) and issue reports: the repo's issue forms with `platform`, `game-version`, `pzopt-version` and `system` (CPU, GL renderer + driver, RAM, OS, display mode; no paths, no user name) prefilled |
| `resources/fonts/` | Martian Mono semi-wide regular (`~/.local/share/fonts/specimens/MartianMono-sWdRg.ttf`, the cards' only face) + its OFL |

Build: `launcher/build.sh` → `build/launcher/pzopt-launcher.jar` (~2 MB: classes, Kotlin stdlib, font) plus the
starters. Needs `kotlinc` (2.5.0 lives in `~/.local/share/kotlinc`). It compiles against only the `org/lwjgl` classes of
the game jar: the game jar also carries a Kotlin **1.4.10** stdlib, so the launcher jar goes first on the run classpath.

Run: `build/launcher/pzopt-launcher.bash [--offline]` (finds the game through Steam's `libraryfolders.vdf`; `PZ_GAME_DIR`
overrides). Tests without a window on the shared desktop: `--screenshot out.png [--scale 2] [--mouse x,y] [--click x,y ...]`
and `--smoke N` (hidden window, the real loop for N s; prints the frames drawn). `--keys right,down,enter,text:abc,click:X:Y` are pressed one after
another in a screenshot (`up down left right enter space esc back / pgup pgdn home end`), `--backups <dir>` points the save backups at another folder.
**Always pass `--state <file>` in a test**: the real settings are in the launcher's own folder. The "fits" states of VERSIONS need a game of a released revision: a fake folder
with a `projectzomboid.jar` holding `zombie/GitVersion.class` (the revision string) and `zombie/core/Core.class` (bytes `bb 00 01 59 10 2a 10 <minor>`), passed with `--game`. Screenshot mode prints COPY's text (`clipboard:`) instead of setting it.

## The bar (2026-12-23)

After Crossbar (the maintainer's own launcher for the flip, on the PS3's cross media bar): the strip names the section, the bar holds the sections,
one band stays in place and the rows move through it. Everything is a row; there are no tables, dialogs, sidebars or icons.

- The selected row (band, 92 px) shows its name, one line saying what it does, and its value or choice. A description must fit one line at 1000 px
  wide (about 60 characters beside a choice), lower case, no closing full stop. Values are capitals.
- `Row(page = ...)` opens to the right, `enter` acts, `choice` is a segmented switch that Enter / Space steps (with a page too: Space switches, Enter opens),
  `field` takes text, `progress` draws a line under the row. `warn` = asks once more: the second Enter within 4 s does it. Everything that deletes or replaces has one.
- A row's texts are functions, read each frame: they must be cheap (caches with a time in `Model`, sizes and scans on workers; null = not known yet).
- Left / right = sections, up / down = rows, Esc = back, `/` searches the page (MODS: also a pasted `Mods=` / `WorkshopItems=` line), WASD / HJKL, wheel, drag, click.
  Controller: A, B, X = search, Y = switch, bumpers = sections.
- The foot shows the last line of the log; `Tone.QUIET` lines appear in HELP > What the launcher did only.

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

The MODS tab works on the game in use (the main game or a worktree). "Mod list" picks the list: new games (`mods/default.txt`) or one save
(its `mods.txt`); a game the player Hosts has its own list in its server settings, set in the game. Switching a mod on switches on what it
`require=`s, switching one off also those that need it. The main game's mods come from Steam, so there only the switches work.

- A worktree holds **copies**: ADD MODS takes them from the Workshop items on this PC and `~/Zomboid/mods`, with what they need; REMOVE; UPDATE
  when the source has changed (`<worktree>/mods.properties` remembers where each came from, outside `Zomboid/`). Staged in `.mods-new`, then
  moved in; links out of the worktree are never followed.
- The search takes a server's `Mods=` / `WorkshopItems=` line and names what this PC lacks. After a refused join the page says which mod the
  server asked for (`required mod "X" not found` in `console.txt`; the game stops at the first).
- **Servers**: the game joins only when each of the server's mods is in its mod folders, on or off. An isolated worktree does not see what Steam
  downloads (`-modfolders mods`), so for Steam servers with Workshop mods switch "Workshop's mods" on in its page (WORKTREES); with Direct copy them in.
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
and `x11` (off), switched on its page in WORKTREES. USE of a sandboxed worktree selects Direct; the line under Play says what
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

## Actions and settings (2026-12-23)

Every button acts. In screenshot mode (`Model.linksDry`) the ones that leave the launcher log what they would do.

- Settings live in `launcher.properties` (`Worktrees.setting` / `keep`): how each game starts, backups (first, how many, where), close on start, check for updates.
- PLAY backs up the save played last when it changed since its last backup (on by default); if that fails the game does not start and the foot says why.
- RESTORE makes a backup of the save as it is first, unpacks beside it, swaps the folders, and only then removes the old one; an entry that leads out of the save
  refuses the whole zip. Not while a game runs. A save that is gone is still listed from its backups.
- INSTALL / UPDATE / UNINSTALL refuse while that game runs (the installers would wait for it without a word) and for a release of another revision.
- Presets and the overlay switch refuse while the game runs (it writes its options at the end).
- macOS: a start by Steam needs the launch option (VERSIONS > Installed copies it); Direct brings the agent itself.

Tests: `launcher/test.sh` (`ActionsTest`: a stand-in game in a temporary folder; `LAUNCHER_NET=1` also installs the newest GitHub release into it and removes it).
Never try INSTALL, RESTORE or presets on the shared main game: use `--game` / a temporary home.

Open: no packaging (release zip, Workshop, installer entry), Windows never run (`.cmd`, `install.ps1` from here, starts), servers with Steam.
