# Install

[Back to the README](../../README.md)

Four ways to get the same files into the game folder. A, the launcher, is the one to use; B is one
command; C is copying them by hand; D is for changing the code. The game reads the files at start,
so **close the game first** whichever method you pick.

> **Turn off Steam's in-game performance monitor** (Settings > In Game > "In-game
> performance monitor", the newer overlay, not the classic Shift+Tab one). It hooks every
> GL call and serialises the render thread: with it on the optimized game stops at about
> 160 fps and the headroom these patches recover is hidden (164 vs 237 fps on the 120 km/h
> route, `docs/archive/2026-09-24/results.md` 2026-09-19). Use the build's own overlay
> ([F9 / L3 + R3](settings.md#performance-overlay-f9--l3--r3)), MangoHud or RivaTuner instead.

## Requirements

- Project Zomboid on Steam on **Build 42.23.0** (revision `bda9fe80f6`, the default branch since 2026-12-14; right-click
  the game, Properties, Betas: none). The Windows, Linux and macOS depots all work; the jar is the same. **Windows and
  macOS need one Steam launch option** on top of the install: [Windows](#windows-the-launch-option),
  [macOS](#macos-the-launch-option).
- Windows: Windows PowerShell 5.1 or newer (built in). Linux and macOS: `bash`, `curl` or
  the `gh` CLI, and `unzip` (or `python3`); a stock Mac has all of them, no Xcode or Homebrew
  needed. No JDK anywhere.
- Nothing is compiled; nothing is written outside the game folder and `Zomboid/pzopt/`. The launcher keeps its own files
  in one folder of its own ([below](#method-a-the-launcher)).

Every installer below does the same thing: locate the game through Steam's library list
(or `-Dir` / `--dir <folder>` / `PZ_DIR`), read the game revision from the jar, check that
the launcher classpath loads loose classes, record every file in `pzopt-installed.txt` so the
uninstall is exact, then copy the files next to `projectzomboid.jar` (on macOS that is
`Project Zomboid.app/Contents/Java`) and add one argument to the launcher file `ProjectZomboid64.json`:
`-javaagent:pzopt/agent/pzopt-agent.jar`. Since 42.22.1 the jar is signed and the game refuses loose game classes
beside it, so the agent hands our classes to the JVM as the jar's classes load
([how it works](how-it-works.md#how-the-install-works-without-touching-the-jar)). The jar is never touched. The list is written before the
copy, so an install that stopped half-way (an antivirus blocking a file, a closed window) is
replaced by the next run or removed by the uninstall; files of ours that an older unfinished
install left without a list are replaced too.

## Method A: the launcher

A program of its own: one file with everything it needs inside, not bound to a version of the game. It finds the game,
runs the same installer as Method B for you and starts the game.

| System | Download |
|---|---|
| Windows 10 / 11 | [PZ-Optimization-Launcher.exe](https://github.com/xD3I/PZ_Optimization/releases/download/launcher-v0.1.0-beta.8/PZ-Optimization-Launcher.exe) |
| Linux (x64) | [PZ-Optimization-Launcher-Linux](https://github.com/xD3I/PZ_Optimization/releases/download/launcher-v0.1.0-beta.8/PZ-Optimization-Launcher-Linux) |
| Mac with Apple silicon | [PZ-Optimization-Launcher-Mac.zip](https://github.com/xD3I/PZ_Optimization/releases/download/launcher-v0.1.0-beta.8/PZ-Optimization-Launcher-Mac.zip) |
| Mac with an Intel processor | [PZ-Optimization-Launcher-Mac-Intel.zip](https://github.com/xD3I/PZ_Optimization/releases/download/launcher-v0.1.0-beta.8/PZ-Optimization-Launcher-Mac-Intel.zip) |

**It is a test version** (0.1.0 beta 5): tested on Linux and on a Mac with Apple silicon; on Windows it has only run
in Wine, never on a real PC, and it has never run on an Intel Mac. If it does not work for you, use Method B and tell us
(REPORT ISSUE in the launcher, or [Discord](https://discord.gg/wD7T4a53e7)).

![The install: press INSTALL in the launcher, set the Steam launch option on Windows and Mac, press PLAY (animated)](../media/launcher-install.gif)

<sub><i>A real install, filmed on Linux, the download shown faster; the page with the launch options is drawn. The lines to copy:
[Windows](#windows-the-launch-option), [Mac](#macos-the-launch-option). You use ZombieBuddy too?
[Its own version is below](#with-zombiebuddy-too).</i></sub>

1. Close the game, open the launcher. The files are not signed with a paid certificate, so the system asks once.
   Windows: "Windows protected your PC" > More info > Run anyway. Mac: unzip, move the app to Applications, open it once,
   then System Settings > Privacy & Security > Open Anyway. Linux: `chmod +x PZ-Optimization-Launcher-Linux`, then run it.
2. HOME says "PZ Optimization is not in this game": press **INSTALL**. The launcher looks in Steam's libraries; for a game
   elsewhere use VERSIONS > CHOOSE FOLDER.
3. Windows and Mac: set the Steam launch option once ([Windows](#windows-the-launch-option), INSTALL puts the line on the
   clipboard; [Mac](#macos-the-launch-option), VERSIONS > COPY STEAM LAUNCH OPTION).
4. Press **PLAY**. The main menu has a **PZ OPTIMIZATION** item ([check that it loaded](#check-that-it-loaded)).

**STEAM or DIRECT** (LAUNCH, at the right): STEAM starts the game through Steam, with overlay, friends and Workshop mods.
DIRECT starts it without Steam and needs no launch option, but Workshop mods are not there.

**Another release**: VERSIONS lists them all with the game version each is for; INSTALL on a row switches to it. VERIFY FILES
checks the installed files, UNINSTALL removes them. All of these wait until the game is closed.

![The launcher's VERSIONS page: the game found, every release, whether it fits, INSTALL](../media/launcher-versions.png)

### For a slow PC: a native image

The launcher can compile the game, with PZ Optimization and its Java mods, into one program that needs no Java. **It is for slow
PCs with few cores; a fast PC gains nothing.** On a laptop with 4 cores (Linux) the game ran about twice as fast in short tests,
and an earlier version was 28 % faster after five minutes.

![Making a native image: WORKTREES, NEW FROM THIS, CREATE, USE, CONVERT, PLAY (animated)](../media/launcher-native-image.avif)

<sub><i>A real conversion, filmed on Linux on a fast PC; the wait is shown 43 times faster.</i></sub>

1. **WORKTREES > NEW FROM THIS > CREATE**: a copy of your game. Your main game stays as it is.
2. **USE** on the new row: PLAY now starts this copy.
3. **CONVERT…** in its row "Native image". The launcher checks your PC and says what is missing; then press **CONVERT**.
   It takes 3 to 20 minutes.
4. **PLAY** starts the image. The switch in the row "Native image" goes back to Java at any time.

- **Memory**: about 6 GB must be free, so close other programs on a PC with 8 GB; about 7.5 GB with Java mods such as Viewpoint.
- **Also needed**: a C compiler (gcc on Linux, Apple's command line tools on a Mac, the Visual Studio Build Tools on Windows,
  about 4 GB; [on a Steam Deck](#c-tools-on-a-steam-deck)). GraalVM (0.4 GB) is downloaded from Oracle the first time.
- After an update of the game, of PZ Optimization or of a Java mod, press CONVERT again; until then Java starts the game.
- **Known problem**: on the laptop we tested, the game stopped once for 1 to 3 seconds shortly after the start of each run.
- **Windows: never tried yet.** Mac with Apple silicon: tried on one, as fast as Java there. Not possible on a Mac with an Intel
  processor. Back up saves you care about first.

The launcher updates itself from GitHub. To remove it, delete the file and its folder: `%LOCALAPPDATA%\pzopt-launcher`
(Windows), `~/.local/share/pzopt-launcher` (Linux), `~/Library/Application Support/pzopt-launcher` (Mac). The game, your
saves and PZ Optimization itself stay.

**Linux: the launcher and the installer need the Linux version of the game**; they stop if Steam runs the Windows version through Proton.

> [!IMPORTANT]
> **Switching from Proton to the Linux version: copy your saves yourself.** The two versions keep them in different
> folders, and Steam does not move them, so your worlds do not show up in the Linux version until you copy them:
>
> - from (Windows version under Proton): `<Steam library>/steamapps/compatdata/108600/pfx/drive_c/users/steamuser/Zomboid/Saves`
> - to (Linux version): `~/Zomboid/Saves`
>
> Copy, do not move, and keep the old folder until your worlds load. To switch: Steam > right-click Project Zomboid >
> Properties > Compatibility, untick "Force the use of a specific Steam Play compatibility tool", let Steam download the
> Linux version, start it once and quit, copy the saves, then run the installer.

#### C tools on a Steam Deck

SteamOS comes without a compiler and without the C header files, also those of the packages it has. So `gcc` alone, or `base-devel`,
is not enough (`fatal error: zlib.h`). In Desktop Mode, in Konsole (set a password with `passwd` first if you never did):

```bash
sudo steamos-readonly disable
sudo pacman-key --init
sudo pacman-key --populate archlinux holo
sudo pacman -Sy gcc glibc linux-api-headers zlib
sudo steamos-readonly enable
```

Then open CONVERT… again. This changes the system partition (about 230 MB), and the next SteamOS update removes it again: an image you
already made should keep working, for a new one repeat the commands. Checked with the system files of SteamOS 3.9.8 on a PC; nobody has reported a whole
conversion on a Deck yet.

## Method B: installer script from the GitHub release

One line, no path to type. The script downloads `pzopt-<revision>-classes.zip` for your game's revision from the matching
release (a copy left by the old Steam Workshop item is used when it fits the game). A running game is waited for. Run over an
existing install (an older build, or a build for the game before its last update), it replaces it.

**Windows** (Start menu, type `powershell`):

```powershell
irm https://github.com/xD3I/PZ_Optimization/releases/latest/download/install.ps1 | iex
```

**Linux and macOS** (Terminal):

```sh
curl -fsSL https://github.com/xD3I/PZ_Optimization/releases/latest/download/install.sh | bash
```

Options go after the script: `& ([scriptblock]::Create((irm <url>))) -Status` on Windows,
`curl -fsSL <url> | bash -s -- --status` on Linux and macOS. Or download the file and run it
(`powershell -ExecutionPolicy Bypass -File install.ps1`, `bash install.sh`).

On macOS the script finds `Project Zomboid.app` through Steam's library list and installs
into its `Contents/Java`; nothing in the app is edited, so the agent needs the launch option below.

## Windows: the launch option

Since Build 42.22 the overrides load through a Java agent (`-javaagent:pzopt/agent/pzopt-agent.jar` in
`ProjectZomboid64.json`). Java loads the agent's `instrument.dll` before anything else, and that DLL needs `java.dll` and
`jli.dll` from the game's `jre64\bin`. Steam starts `ProjectZomboid64.exe` from the game folder, where Windows does not
look for them, so the game closes at once and writes no `console.txt` (from a console window the error reads
`Could not find agent library instrument on the library path, with error: Can't find dependent libraries`). Every
install since this release puts `pzopt-launch.cmd` in the game folder: it adds `jre64\bin` to the search path for that
one launch and starts the game. Found and fixed by [tieeeeen1994](https://github.com/tieeeeen1994/PZ_Optimization)
in their fork; thank you.

1. In Steam, right-click Project Zomboid > **Properties > General > Launch Options**.
2. Paste the line `install.ps1` printed at its end (it is also on the clipboard). For the default Steam library it is

   ```
   "C:\Windows\System32\conhost.exe" --headless "C:\Program Files (x86)\Steam\steamapps\common\ProjectZomboid\pzopt-launch.cmd" %command%
   ```

   Use your own game folder in the middle (Steam > Manage > Browse local files shows it). Both paths must be full
   paths: Steam does not search Windows' folders for the first word. Options you already had go at the
   end, after `%command%` (for example `... %command% -debug -cachedir=D:\Zomboid`; a folder with spaces in quotes and
   without a backslash before the last one: `-cachedir="D:\My Games\Zomboid"`). An option in front of the whole line
   keeps Steam from starting anything. `--headless` hides the console window; without the `conhost`
   part the game works too, with a console window open while you play.
3. Start the game. The main menu has a **PZ OPTIMIZATION** item ([check that it loaded](#check-that-it-loaded)).

**When you uninstall, clear the box again**: the uninstall removes `pzopt-launch.cmd`, and Steam cannot start a missing
file. Clearing the box is then the whole fix. Without PZ Optimization installed the line still starts the plain game, as
long as the file is there.

## macOS: the launch option

The Mac app starts Java from `Contents/MacOS/JavaAppLauncher`, which takes its options from the bundle's `Info.plist`
(editing that would break the app's signature), so there is no launcher file for the installer to add the agent to.
Steam's launch options can hand it to Java instead. After any install method above:

1. In Steam, right-click Project Zomboid > **Properties > General > Launch Options**.
2. Paste the line the installer printed at its end (one line). For the default Steam library it is

   ```
   JAVA_TOOL_OPTIONS="-javaagent:'/Users/<you>/Library/Application Support/Steam/steamapps/common/ProjectZomboid/Project Zomboid.app/Contents/Java/pzopt/agent/pzopt-agent.jar'" %command%
   ```

   with `<you>` your macOS user name (Finder's home folder name; `echo $HOME` in Terminal prints the start of the
   path). The quotes are needed: the path has spaces.
3. Close the window and start the game. `~/Zomboid/console.txt` starts with `Picked up JAVA_TOOL_OPTIONS: ...` and
   then the `[pzopt] loaded override ... active` lines ([check that it loaded](#check-that-it-loaded)).

Without the line the game runs stock; nothing breaks. **Before uninstalling, clear the box again**: with the line
there and `pzopt-agent.jar` gone, Java stops at start (`Error opening zip file or JAR manifest missing`). If that
already happened, clearing the box is the whole fix. A game update leaves the line harmless: an agent built for
another revision loads nothing and the game runs stock until a matching release is installed. Not yet tested on a Mac
(the same quoted form was checked against the game's own Java on Linux).

## With ZombieBuddy too

[ZombieBuddy](https://github.com/zed-0xff/ZombieBuddy) (the loader many Java mods need) starts through a Java agent as well. Both
work together when **PZ Optimization's agent comes first**. The other way round ZombieBuddy has already loaded classes we
replace: the game then runs without PZ Optimization, and `Zomboid/pzopt/agent.log` says so.

![The same install with ZombieBuddy: its part goes after PZ Optimization's in the Steam launch option (animated)](../media/launcher-install-zombiebuddy.gif)

1. Install ZombieBuddy [the way its guide says](https://github.com/zed-0xff/ZombieBuddy/blob/master/doc/Installation.md), so that its files are in the game folder.
   Its Windows installer asks what to change: pick **Normal Launch**, then **Steam launch options**.
2. Install PZ Optimization (INSTALL in the launcher).
3. Set the Steam launch option to one of these lines, whole, in place of what is there. The `--` at the end belongs to it; the game's own
   options (`-debug`, `-cachedir=...`) go after it.

   Windows, with your own game folder:

   ```
   "C:\Windows\System32\conhost.exe" --headless "C:\Program Files (x86)\Steam\steamapps\common\ProjectZomboid\pzopt-launch.cmd" %command% -agentlib:zbNative --
   ```

   Mac, with your own user name:

   ```
   JAVA_TOOL_OPTIONS="-javaagent:'/Users/<you>/Library/Application Support/Steam/steamapps/common/ProjectZomboid/Project Zomboid.app/Contents/Java/pzopt/agent/pzopt-agent.jar'" %command% -javaagent:ZombieBuddy.jar --
   ```

   Linux (PZ Optimization itself needs none there):

   ```
   -javaagent:ZombieBuddy.jar --
   ```

If ZombieBuddy's installer wrote itself into `ProjectZomboid64.json` instead, it stands first there: press INSTALL in our launcher
again (or run the install command again), which puts PZ Optimization in front, and leave ZombieBuddy's part out of the launch option.

What was tested (2026-12-25, Build 42.23.0, ZombieBuddy 2.3.4): that both agents load, and in which order, with the game's own starter on
Linux, with the game's Windows Java and `zbNative.dll` in Wine, and with the Mac line's form on Linux. Whole game sessions with both
only on Linux (Build 42.22.2). **Not tested: a real Windows PC, a Mac, or these lines typed into Steam.** Tell us on
[Discord](https://discord.gg/wD7T4a53e7) how it goes.

## Options of the install scripts

Both scripts take the same options: `-Status` / `--status` (installed for which revision,
any `MISSING` / `MODIFIED` file, the contents of `pzopt.properties` if present),
`-Uninstall` / `--uninstall`, `-Dir` / `--dir <game folder>`, `-Zip` / `--zip <file>` to
install a zip you already have, `-From` / `--from <folder>` to install an unpacked tree.

## Method C: copy the files by hand

No command at all.

1. Download `pzopt-bda9fe80f6-classes.zip` (about 64 MB) from the
   [release page](https://github.com/xD3I/PZ_Optimization/releases/latest) and unpack it into a folder of its own.
2. In Steam, right-click Project Zomboid, **Manage > Browse local files**: that opens the game
   folder (`...\steamapps\common\ProjectZomboid`). If an older version of PZ Optimization is installed there, double-click
   `Uninstall-PZ-Optimization.cmd` in that folder first: copying over it keeps its old files, and the new build can fail beside them.
3. Copy everything you unpacked into the game folder, beside `projectzomboid.jar`. Skip any
   file that already exists. (Linux: the jar is one folder down, in `ProjectZomboid/projectzomboid`. macOS: see below.)
4. **Add the agent to the launcher file** (Build 42.22 and later; without it the game runs stock). Open
   `ProjectZomboid64.json`, the file beside `projectzomboid.jar`, in a text editor (Notepad: right-click, Open with) and
   add `"-javaagent:pzopt/agent/pzopt-agent.jar",` as the first line inside `"vmArgs": [`, comma included:

   ```json
   "vmArgs": [
       "-javaagent:pzopt/agent/pzopt-agent.jar",
       "-Djava.awt.headless=true",
       ...
   ```

   Save it. macOS has no such file: use the [launch option](#macos-the-launch-option) instead. A Steam
   "Verify integrity of game files" or a game update rewrites `ProjectZomboid64.json`; add the line again afterwards.
   If the `"classpath"` list names `"pzopt/aot/pzopt.jar"` (left by a build before 42.22), make it
   `"classpath": [".", "projectzomboid.jar"]`: that jar stops the game on 42.22.
5. **Windows: set the [Steam launch option](#windows-the-launch-option)**, or the game closes at once.
6. Start the game: the main menu has a **PZ OPTIMIZATION** item. `~/Zomboid/console.txt` (Windows:
   `%UserProfile%\Zomboid\console.txt`) has `[pzopt] loaded override ... active` lines ([check that it
   loaded](#check-that-it-loaded)).

On macOS the game folder is inside the app bundle: in
`~/Library/Application Support/Steam/steamapps/common/ProjectZomboid`, right-click
`Project Zomboid.app`, Show Package Contents, `Contents/Java`. The zip carries `pzopt-files.txt`, the list of everything
it adds, and `Uninstall-PZ-Optimization.cmd` / `uninstall-pz-optimization.bash`. The revision in the zip's name must
match your game (42.23.0 is `bda9fe80f6`); a build for another revision loads nothing and the game runs stock.

To remove a hand-copied install, run the uninstaller beside `projectzomboid.jar` (it also takes the agent line out of
`ProjectZomboid64.json`), or run either installer's uninstall. Removing it by hand instead: **first** delete the
`"-javaagent:pzopt/agent/pzopt-agent.jar",` line from `ProjectZomboid64.json` (macOS: clear the launch option), then
the files listed in `pzopt-files.txt` and the empty folders they leave. With the line still there and
`pzopt-agent.jar` gone, Java stops at start (`Error opening zip file or JAR manifest missing`); deleting the line is
the whole fix.

## Method D: build from source (Linux)

For changing the code. Needs a JDK 25 or newer (`javac`, `javap`, `jar`), Python 3, `git`, `bash`, `unzip`.

```sh
sudo pacman -S jdk-openjdk            # Arch / CachyOS
sudo apt install openjdk-25-jdk       # Debian / Ubuntu (or the newest available)
sudo dnf install java-latest-openjdk-devel   # Fedora

git clone https://github.com/xD3I/PZ_Optimization.git
cd PZ_Optimization
scripts/build.sh          # compiles src/ against your jar; checks signatures, bytecode parity, the integrity report;
                          # on the signed jar also builds pzopt/agent/pzopt-agent.jar
scripts/pzopt.sh install  # copies build/classes/ in, records pzopt-installed.txt,
                          # adds -javaagent:pzopt/agent/pzopt-agent.jar to ProjectZomboid64.json
scripts/pzopt.sh status   # must say installed: yes, agent: in ProjectZomboid64.json vmArgs, no MISSING / MODIFIED
```

If the game is not in `/games/steamapps/common/ProjectZomboid`, export `PZ_ROOT` first
(the folder that contains `projectzomboid/` with the jar and `ProjectZomboid64.json`):
`export PZ_ROOT="$HOME/.local/share/Steam/steamapps/common/ProjectZomboid"`. On 42.23.0 `build.sh` ends
with `built N class files into build/classes for game revision bda9fe80f6` and then
`projectzomboid.jar is signed: the overrides load through the agent`: the game's classes move to
`build/classes/pzopt/overrides/` and the agent jar is built beside them. It fails loudly on a revision,
signature or bytecode-parity mismatch. `pzopt.sh status` prints `agent: MISSING from ProjectZomboid64.json vmArgs`
when the launcher lost the argument (a Steam verify or a game update rewrites the file): the game then runs stock,
and `scripts/pzopt.sh reinstall` puts it back. The final check is the game itself: `~/Zomboid/console.txt` has the
`[pzopt] loaded override ... active` lines ([check that it loaded](#check-that-it-loaded)). `scripts/test.sh` runs the JVM-only unit tests
(no game needed); `scripts/release.sh` builds the release zip. `scripts/pzopt.sh` and
`install.sh` read the same manifest, so either can uninstall what the other installed.

On Windows the repository is not needed to play; if you clone it, use a short path
(`C:\Users\<you>\PZ_Optimization`, some files sit ten folders deep) and the build scripts
do not run there.

## Check that it loaded

Start the game from Steam as usual. The first boot is slower (caches are written under
`Zomboid/pzopt/`). Once at the main menu, `Zomboid/console.txt` (Windows
`%USERPROFILE%\Zomboid`, Linux and macOS `~/Zomboid`) shows one `[pzopt] loaded override ... active`
line per class in its first seconds:

```powershell
Select-String -Path "$env:USERPROFILE\Zomboid\console.txt" -Pattern "\[pzopt\] loaded override" | Measure-Object | Select-Object -ExpandProperty Count
```

```sh
grep -c '\[pzopt\] loaded override' ~/Zomboid/console.txt
```

| You see | Meaning |
|---|---|
| dozens of lines | the overrides are active. the main menu has a **PZ OPTIMIZATION** item and Options > Display has the **Uncapped** entry. Done. |
| `0` | the class files did not load. Check that `<game>\pzopt\agent\pzopt-agent.jar` exists, that `ProjectZomboid64.json` has `-javaagent:pzopt/agent/pzopt-agent.jar` under `vmArgs` (macOS: the [launch option](#macos-the-launch-option)) and lists `"."` before `"projectzomboid.jar"` under `classpath`. Steam's "Verify integrity of game files" puts the stock JSON back: run the installer again. |
| `[pzopt-agent] the overrides were built for revision ...` | your game is not 42.23.0 / `bda9fe80f6`; the game runs as stock. Switch Steam to that branch or wait for a matching release. |
| Windows: the game closes at once, no `console.txt` written, no `agent.log` | the [Steam launch option](#windows-the-launch-option) is missing. Set it, or take the `-javaagent` line out of `ProjectZomboid64.json` to get the stock game back. (`agent.log` is always under `%USERPROFILE%\Zomboid\pzopt\`, even when your Zomboid folder is elsewhere.) |
| the game stops before the main menu after updating to 42.22 | an install from before 42.22 (loose game classes beside the now signed jar). Run the install command again, or the uninstall command. |
| the game stops at start with `NoClassDefFoundError: pzopt/...` | an unfinished install: some override classes are in the game folder without the `pzopt` folder they call. Run the installer again (it replaces what is there), or run it with `-Uninstall` / `--uninstall`. |
| the game closes at start after a game update, or Uninstall in the menu removed nothing | builds since 2026-10-07 fix both at the next start (`Zomboid/pzopt/boot-repair.log`). Older installs: double-click `Uninstall-PZ-Optimization.cmd` in the game folder if it is there, else the `uninstall.ps1` / `uninstall.sh` line above. |

## Uninstall

**In the launcher:** VERSIONS > **UNINSTALL**.

**In the game:** main menu > PZ OPTIMIZATION > **Uninstall PZ Optimization**. The
game closes; once it has, a helper removes every file the installer or the updater recorded,
the DLSS files the Visuals page fetched and the AOT cache, and the launcher settings it
changed are put back (log: `Zomboid/pzopt/uninstall.log`). If the files are still there at the
next start, the game removes them then and restarts stock (`Zomboid/pzopt/boot-repair.log`).
Unsubscribing from the old Workshop item and Steam's "Verify integrity of game files" leave the
installed files in the game folder. **Windows: clear the Steam launch option** that names `pzopt-launch.cmd` afterwards
(every uninstall removes that file).

**Without starting the game:** double-click `Uninstall-PZ-Optimization.cmd` in the game folder
(Steam: Project Zomboid > Manage > Browse local files; Linux / macOS: `bash
uninstall-pz-optimization.bash` there). Every install since 2026-10-07 leaves it there, with its
own copy of the installer under `pzopt/uninstall/`.

**After a game update** the agent finds a jar of another revision, loads nothing, and the game runs stock until
you install a matching release. (Before 42.22 the first start removed the old build itself; with the signed jar that
repair runs inside our own classes, which are not loaded then.)

**From a terminal** (the game may be running; the script waits for it to close):

```powershell
irm https://github.com/xD3I/PZ_Optimization/releases/latest/download/uninstall.ps1 | iex
```

```sh
curl -fsSL https://github.com/xD3I/PZ_Optimization/releases/latest/download/uninstall.sh | bash
scripts/pzopt.sh uninstall      # Linux, from-source install
```

Without a list of installed files (an install that stopped early) the uninstallers still find
PZ Optimization's files: paths with `pzopt` in them, classes that call the `pzopt` package, and
files identical to the Workshop copy's. Another Java mod's class in the way of an install is
refused by name; `-Force` / `--force` moves it to `Zomboid/pzopt/replaced-files/` first.

A local copy works the same (`install.ps1 -Uninstall`, `install.sh --uninstall`). The jar was never modified, so no Steam file verification
is needed. Each removes exactly the files it recorded and the empty folders they leave. The caches and
settings under `Zomboid/pzopt/` (`options.ini`, `framecap.ini`, `anims/`, `packs/`) can be
deleted by hand; without the overrides the game uses whatever its own `options.ini` holds.

## Updating the mod

Once installed by the launcher or the script, the game updates it
by itself: the main menu has an **PZ OPTIMIZATION UPDATE** item between CREDITS and QUIT,
styled like the stock ones, greyed out while your build is current. Once per boot the menu
checks the GitHub releases and, when a newer build for your game revision exists, the item
lights up. It opens a dialog with the installed and offered builds and
the release notes; **Update now** replaces the files that changed (only files listed in
`pzopt-installed.txt`; the game's own files are never touched, saves and options stay) and
offers **Restart game**, because the classes already loaded stay the old ones until the next
start: the game closes and starts again by itself with the update.

The update is near instant. The check runs while the game boots (a cached, conditional
request: usually ~70 ms and no data), so its answer is there when the menu appears. Releases
differ in a few files, and the updater reads which from the end of the release zip and fetches
only those entries (a release apart: ~60 KB instead of 59 MB); that happens in the background
as soon as an update is offered, so Update now only writes them (1 ms on the desktop, 5 ms on
a MacBook, instead of 1.2-2.4 s). Without range support it downloads the whole zip in parallel
parts. Measurements: `docs/findings-updater-2026-09-26.md`.
With a controller the lit item is one more row of the menu's D-pad list (A opens the dialog;
there A is the first button, B the second one or close, the D-pad scrolls the notes).
Only the changed entries are fetched before that click (`updatePrefetch`, capped at 16 MB;
the whole zip never); the check itself is one request to `api.github.com` (the release page
when the API's hourly limit is used up) and can be switched off in PZ OPTIMIZATION > Optimizations > System, sound and mods >
Updates (`updateCheck=false`). A copy unpacked by hand (Method C, no `pzopt-installed.txt`) only
gets a link to the release page from the item.

The check also looks at a copy the old Steam Workshop item may have left in the Steam library, and offers it when it is
newer than your build. Switch: PZ OPTIMIZATION > Optimizations > System, sound and mods > Updates, `updateFromWorkshop`
(default on).

## After a game update

Since 42.22.2: the agent loads the classes only for the revision they were built for; after an update the game runs
stock until you install a matching release (INSTALL in the launcher, or the install command). The rest of this section is about installs from
before 42.22.

The classes are compiled against one exact jar. They switch their own changes off on another
revision, but they still stand in for the game's copies of the classes they replace, and a game
update that removes or changes what those old copies call stops the game at start: Build 42.21
(2026-09-28) closes before the main menu with a build for 42.20.4 installed, so neither the
in-game updater nor the Uninstall button can be reached. Run the install command again (above)
once a release for the new revision is out: it replaces the old build (since the 42.21 release;
older installers asked for `-Uninstall` / `--uninstall` first). The uninstall command alone
gives back the vanilla game at any time. From source, on an unchanged revision (a Steam re-verify, for example) just
`scripts/pzopt.sh uninstall && scripts/build.sh && scripts/pzopt.sh install`; if
`build.sh` reports a mismatch the game changed and the overrides need porting
(`scripts/regen-overrides.sh`, `.claude/skills/game-update`).
