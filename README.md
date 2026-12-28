<h1 align="center">Project Zomboid without the stutter</h1>

<p align="center">
Class overrides for <b>Project Zomboid Build 42.23.0</b> (Windows, Linux, macOS): smoother frames, faster chunk loading,
a faster boot, and optional modern graphics. <code>projectzomboid.jar</code> is never modified; every change has a switch.
</p>

<p align="center">
<a href="#install"><b>Get the launcher</b></a> ·
<a href="https://github.com/xD3I/PZ_Optimization/releases/latest"><b>Latest release</b></a> ·
<a href="https://discord.gg/wD7T4a53e7"><b>Discord</b></a> ·
<a href="https://pzo.diegov.dev"><b>Live benchmark dashboard</b></a> ·
<a href="docs/guide/install.md"><b>Install guide</b></a>
</p>

<p align="center">
<a href="docs/guide/benchmarks.md"><img src="docs/workshop/images/00-headline-stock-enhanced.avif" width="630" alt="Stock vs PZ_Optimization, 120 km/h through Rosewood: 156 fps / p99 16.5 ms against 512 fps / p99 5.8 ms"></a>
</p>
<p align="center">
<img src="docs/workshop/images/76-optimizations.avif" width="49%" alt="Optimizations: 552 fps, p99 7.9 ms">
<img src="docs/workshop/images/77-optimizations-list.png" width="49%" alt="Optimizations, stock vs ours: driving, thunderstorms, hordes, fog, lightning, zoom, boot and load, smooth driving, house alarms, handhelds, low-end laptops, clean audio">
<img src="docs/workshop/images/78-enhancements.avif" width="49%" alt="Enhancements: 297 fps, p99 14.2 ms">
<img src="docs/workshop/images/79-enhancements-list.png" width="49%" alt="Enhancements, each off by default: sun, moon and cloud shadows, god rays, per-pixel lighting, ambient occlusion, reflections, mirrors and windows, car glass, relief, foliage sway, colour grading, sharp sprites, HDR and upscaling">
</p>

<sub><i>Desktop (Ryzen 7 9800X3D, RTX 4090, 5120x2160, Linux), 120 km/h through Rosewood at 19:00, uncapped. Optimizations:
every optimization at its default. Enhancements: the experimental ones too and every Visuals option but remembered places,
HDR and upscaling. The stock car waits for chunks; its side shows where it passed the same spot.</i>
<a href="https://pzo.diegov.dev/d/pzopt-compare/compare?var-runs=wsf-stock-20261008-184816&var-runs=wsf-opt-20261008-185423&var-runs=wsf-max-20261008-185549&var-base=wsf-stock-20261008-184816">Runs</a></sub>

## Latest numbers

The 2026-12-24 release against the game as it ships, on the same desktop and routes
([every scene and machine](docs/guide/benchmarks.md)):

| Desktop, uncapped | Stock | Optimized, the defaults | Every optimization on | Defaults: GPU / game thread |
|---|---|---|---|---|
| 120 km/h drive | 146 fps · p99 16.7 ms | **714 fps** · 3.2 ms (4.9x) | 817 fps · 3.2 ms (5.6x) | 95 / 64 % |
| 120 km/h drive, thunderstorm + heavy fog | 55 fps · p99 79.2 ms | **494 fps** · 5.4 ms (9.0x) | 543 fps · 5.8 ms (9.9x) | 96 / 86 % |
| Spinning walk through Rosewood, thunderstorm + heavy fog | 30 fps · p99 110 ms | **251 fps** · 10.3 ms (8.3x) | 264 fps · 10.6 ms (8.7x) | 92 / 92 % |
| Horde shootout on the Riverside pier (150 zombies) | 156 fps · p99 15.4 ms | **339 fps** · 6.1 ms (2.2x) | 365 fps · 4.8 ms (2.3x) | 91 / 81 % |
| Downtown Louisville horde (~2,600 zombies) | 35 fps · p99 93.5 ms | **224 fps** · 14.5 ms (6.4x) | 407 fps · 12.1 ms (11.6x) | 58 / 97 % |

<sub><i>Ryzen 7 9800X3D, RTX 4090, 5120x2160, Linux, Build 42.23.0, max zoom (the shootout at zoom 1), Enhancements off,
release 36d8518f, measured 2026-12-25/26, means of two to four runs a side. "Every optimization on" adds the experimental
ones and a 60 Hz simulation with smoothed motion.</i>
Runs: <a href="https://pzo.diegov.dev/d/pzopt-compare/compare?var-runs=daily-stock4223-31-20261226-092105&var-runs=daily-1224-31-20261226-094829&var-runs=daily-all1224-31-20261226-101529&var-base=daily-stock4223-31-20261226-092105">drive</a> ·
<a href="https://pzo.diegov.dev/d/pzopt-compare/compare?var-runs=dstorm-stock4223-31-20261226-105059&var-runs=dstorm-1224-31-20261226-105319&var-runs=dstorm-all1224-32-20261226-105716&var-base=dstorm-stock4223-31-20261226-105059">storm drive</a> ·
<a href="https://pzo.diegov.dev/d/pzopt-compare/compare?var-runs=dspin-stock4223-31-20261226-111356&var-runs=dspin-1224-31-20261226-111609&var-runs=dspin-all1224-31-20261226-111758&var-base=dspin-stock4223-31-20261226-111356">storm walk</a> ·
<a href="https://pzo.diegov.dev/d/pzopt-compare/compare?var-runs=horde-stock4223-11-20261225-213120&var-runs=horde-1224-11-20261225-214543&var-runs=horde-all1224-2-20261225-215130&var-base=horde-stock4223-11-20261225-213120">shootout</a> ·
<a href="https://pzo.diegov.dev/d/pzopt-compare/compare?var-runs=dlou-stock4223-33-20261226-173548&var-runs=dlou-1224-31-20261226-142039&var-runs=dlou-all1224-31-20261226-142245&var-base=dlou-stock4223-33-20261226-173548">Louisville</a></sub>

<a id="install"></a>

## Install: the launcher

One file, nothing to set up: the PZ Optimization launcher finds your game, installs the release that fits it and starts it.

| System | Download |
|---|---|
| Windows 10 / 11 | [PZ-Optimization-Launcher.exe](https://github.com/xD3I/PZ_Optimization/releases/download/launcher-v0.1.0-beta.6/PZ-Optimization-Launcher.exe) |
| Linux (x64) | [PZ-Optimization-Launcher-Linux](https://github.com/xD3I/PZ_Optimization/releases/download/launcher-v0.1.0-beta.6/PZ-Optimization-Launcher-Linux) |
| Mac with Apple silicon | [PZ-Optimization-Launcher-Mac.zip](https://github.com/xD3I/PZ_Optimization/releases/download/launcher-v0.1.0-beta.6/PZ-Optimization-Launcher-Mac.zip) |
| Mac with an Intel processor | [PZ-Optimization-Launcher-Mac-Intel.zip](https://github.com/xD3I/PZ_Optimization/releases/download/launcher-v0.1.0-beta.6/PZ-Optimization-Launcher-Mac-Intel.zip) |

<p align="center">
<img src="docs/media/launcher-install.png" width="49%" alt="The launcher's HOME page: PZ Optimization is not in this game, INSTALL; at the right LAUNCH by Steam or DIRECT, and PLAY">
<img src="docs/media/launcher-versions.png" width="49%" alt="The launcher's VERSIONS page: the game found, every release with its date, the game version it is for, whether it fits, and an INSTALL button">
</p>

1. Close the game, download the launcher, open it. The files are not signed with a paid certificate, so the system asks once:
   - **Windows:** "Windows protected your PC" > More info > **Run anyway**.
   - **Mac:** unzip, move the app to Applications, open it once, then System Settings > Privacy & Security > **Open Anyway**.
   - **Linux:** `chmod +x PZ-Optimization-Launcher-Linux`, then run it.
2. Press **INSTALL** on HOME. (Game not found? VERSIONS > CHOOSE FOLDER.)
3. **Windows and Mac: set the [Steam launch option](#launch-option)** below, once.
4. Press **PLAY**. The game's main menu has a new **PZ OPTIMIZATION** item.

The launcher also updates or removes PZ Optimization, switches between releases, backs up your saves, turns mods on and off,
changes the settings without starting the game, and keeps copies of the game in other versions beside your main one.

> [!NOTE]
> **The launcher is a test version** (0.1.0 beta 5). It was tested on Linux and on a Mac with Apple silicon; on Windows it
> has only run in Wine, never on a real PC, and it has never run on an Intel Mac. Back up saves you care about. Problems:
> REPORT ISSUE in the launcher, or [Discord](https://discord.gg/wD7T4a53e7). If it does not work for you, use the
> [install command](#without-the-launcher).

> **Good to know**
> - **Mods: untested, unsupported.** Other mods may work alongside it; nobody checks them and problems with them are not fixed.
> - **Multiplayer: untested, unsupported.** It installs on your client only; joining a server may work, may not.
> - Something wrong? main menu > PZ OPTIMIZATION > "Stock game" preset, restart, then tell us on [Discord](https://discord.gg/wD7T4a53e7).

<a id="launch-option"></a>

> [!IMPORTANT]
> **Windows and Mac: one Steam launch option.** The game's jar is signed since Build 42.22.1, so PZ Optimization loads
> through a Java agent, and on these two systems a start by Steam needs a launch option for it. In Steam: right-click
> Project Zomboid > **Properties > General > Launch Options**, paste the line. Options you had before
> (`-cachedir=D:\Zomboid`, `-debug`) go at the end, after `%command%`.
>
> **Windows:** INSTALL puts the line on your clipboard; use your own game folder if you type it (both paths in full).
> Without it the game closes at once when Steam starts it. Found and fixed by
> [tieeeeen1994](https://github.com/tieeeeen1994/PZ_Optimization), thank you.
>
> ```
> "C:\Windows\System32\conhost.exe" --headless "C:\Program Files (x86)\Steam\steamapps\common\ProjectZomboid\pzopt-launch.cmd" %command%
> ```
>
> **Mac:** VERSIONS > **COPY STEAM LAUNCH OPTION**. Without it the game runs stock.
>
> ```
> JAVA_TOOL_OPTIONS="-javaagent:'/Users/<you>/Library/Application Support/Steam/steamapps/common/ProjectZomboid/Project Zomboid.app/Contents/Java/pzopt/agent/pzopt-agent.jar'" %command%
> ```
>
> Not needed when the launcher starts the game itself (LAUNCH: **DIRECT**), but then there is no Steam: no overlay, no
> friends, no Workshop mods.
>
> **ZombieBuddy too?** Its part goes last in the same box: [the lines for both](docs/guide/install.md#with-zombiebuddy-too).
>
> **Before or right after uninstalling, clear that box again**: with the line there and the files gone, the game does
> not start. ([Install guide](docs/guide/install.md#windows-the-launch-option))

### Without the launcher

The same files, installed by one command. Close the game first; the launch option above is still needed on Windows and Mac.

Windows (PowerShell):

```powershell
irm https://github.com/xD3I/PZ_Optimization/releases/latest/download/install.ps1 | iex
```

Linux, macOS:

```sh
curl -fsSL https://github.com/xD3I/PZ_Optimization/releases/latest/download/install.sh | bash
```

By hand from the release zip, building from source, checking that it loaded: **[Install guide](docs/guide/install.md)**.

## New! A built-in benchmark, one menu for everything

<p align="center">
<img src="docs/workshop/images/89-new-benchmark-menu.avif" width="49%" alt="The main menu's PZ OPTIMIZATION item, the full-screen settings, Benchmark Setup with the five runs, a horde shooting pass, the report of the desktop's A/B run (Rosewood spin 142 to 481 fps, score 576 to 1,636) and the run comparison">
</p>

## New! Voxel lighting

<p align="center">
<img src="docs/workshop/images/90-new-voxel-lighting.avif" width="49%" alt="A night lot at 01:00, stock against voxel lighting: street lamps and room lights traced through walls, windows and fences light the facades instead of a pale patch on the ground">
</p>

Lamps and room lights traced through walls, windows and fences. Off by default: PZ OPTIMIZATION > Enhancements >
Lighting and shadows > Per-pixel lighting.

## Up to 5x faster in a Louisville horde

<p align="center">
<img src="docs/workshop/images/87-new-louisville-race.avif" width="49%" alt="5x faster Louisville: stock 63 fps against optimized 281 fps on the recorded race">
<img src="docs/workshop/images/88-new-louisville-devices.png" width="49%" alt="Louisville horde on four devices: desktop 35 to 407 fps, Ayaneo Flip 23 to 122, MacBook Pro 28 to 79, Dell laptop 6.7 to 26 with a test build that is not released yet">
</p>

<sub><i>Downtown Louisville, population maxed (~2,000 zombies), uncapped, Enhancements off. Stock: the game as it ships.
Optimized: every optimization on, the experimental ones included (2026-10-15). The race: desktop (Ryzen 7 9800X3D,
RTX 4090, 5120x2160, Linux), both sides recorded, each counter from its own run's frame log on the route clock.</i></sub>

## Features

<p align="center">
<img src="docs/workshop/images/65-feature-fast-boot-load-split.avif" width="49%" alt="Fast boot and load: launch to walking 17.6 s stock, 7.8 s enhanced">
<img src="docs/workshop/images/60-feature-handheld-efficiency.avif" width="49%" alt="Handheld efficiency: 82 fps at 302 mJ a frame on the Ayaneo Flip">
</p>

<sub><i><b>Fast boot and load</b>: desktop (Ryzen 7 9800X3D, RTX 4090, Crucial T705 NVMe, 5120x2160, Linux), launch to the
world on screen, caches warm, means of two runs per side: 17.6 → 7.8 s (boot 7.4 → 5.3 s, load 10.3 → 2.5 s).</i>
<a href="https://pzo.diegov.dev/d/pzopt-compare/compare?var-runs=boot-stock-20261006-205652&var-runs=boot-opt-20261006-205745&var-base=boot-stock-20261006-205652">Runs</a>
<i><b>Handheld efficiency</b>: Ayaneo Flip (Ryzen AI 9 HX 370, Radeon 890M, 1920x1080, Linux), thunderstorm, 120 fps cap:
34 → 78 fps, energy per frame 618 → 315 mJ (defaults + efficient cores).</i>
<a href="https://pzo.diegov.dev/d/pzopt-compare/compare?var-runs=flip-flipw120-storm-stock-20261006-190420&var-runs=flip-flipw120-storm-eff-20261006-190634&var-base=flip-flipw120-storm-stock-20261006-190420">Runs</a></sub>

<p align="center">
<img src="docs/workshop/images/61-feature-macos-opengl41.avif" width="49%" alt="macOS on OpenGL 4.1: 115 fps with the Enhancements on">
<img src="docs/workshop/images/62-feature-low-end-hw-mode.avif" width="49%" alt="Low-end hardware mode on a 4-core laptop">
</p>

<sub><i><b>macOS on OpenGL 4.1</b>: MacBook Pro M1 Pro, a walk round a pond. Stock on Apple's OpenGL 2.1 (113 fps); ours on
OpenGL 4.1 with lighting, shadows, ambient occlusion, reflections and god rays on (115 fps).</i>
<a href="https://pzo.diegov.dev/d/pzopt-compare/compare?var-runs=mac-pondmac-stock-20261006-183159&var-runs=mac-pondmac-core-20261006-181155&var-base=mac-pondmac-stock-20261006-183159">Runs</a>
<i><b>Low-end hardware mode</b>: Dell laptop (Core i5-6300HQ 4 cores, GTX 960M, 1920x1080, Linux), 120 km/h highway drive:
the "Low-end hardware" preset + dynamic resolution held to 60 fps, 29 → 42 fps, p99 93 → 50 ms.</i>
<a href="https://pzo.diegov.dev/d/pzopt-compare/compare?var-runs=dell-delllow-stock-20261006-154553&var-runs=dell-delllow-dr-r2-20261006-162131&var-base=dell-delllow-stock-20261006-154553">Runs</a></sub>

Every feature with its before / after card (driving, hordes, weather, zoom, sound, the UI; per-pixel light, the real sky,
reflections, mirrors, car glass ...): **[Features](docs/guide/features.md)**.

## Against the other performance mods

<p align="center">
<img src="docs/workshop/images/71-vs-other-mods-storm-fog.avif" width="49%" alt="5.8x vs other mods: stock 58 fps, Zed's Better FPS KA 67 fps, PZ_Optimization 386 fps in a storm with heavy fog">
<img src="docs/workshop/images/70-vs-other-mods-table.png" width="49%" alt="Nine Workshop performance mods against stock and PZ_Optimization on a drive, a storm and a horde">
</p>

<sub><i>Desktop (Ryzen 7 9800X3D, RTX 4090, 5120x2160, Linux), Build 42.21, uncapped; every side of a route ran back to back
(2026-10-06/07). On the drive every other mod is within 3 % of stock; the two that gain in the horde do it by changing
the launcher's garbage collector and heap.</i>
<a href="https://pzo.diegov.dev/d/pzopt-compare/compare?var-runs=mx-stormfog120-stock-b1-20261007-001907&var-runs=mx-stormfog120-zedska-b-20261007-002037&var-runs=mx-stormfog120-optg1-b-20261007-002203&var-runs=mx-stormfog120-stock-b2-20261007-002323&var-base=mx-stormfog120-stock-b1-20261007-001907">Runs</a>
· <a href="docs/guide/benchmarks.md#against-the-other-performance-mods">The whole comparison</a></sub>

## Updates, uninstall

Updates arrive in the launcher and in the game's main menu (**PZ OPTIMIZATION > UPDATE**, one click; the item reads "UPDATE AVAILABLE" when
one is offered). After a game update the game runs stock (the overrides only load for the revision they were built for)
until you install a matching release: INSTALL in the launcher, or the install command. **Updating from Build 42.21 to
42.22 or later with an older PZ Optimization installed:** the game stops before the main menu (its jar is signed now and
refuses the old build's files); install the new release (or uninstall) once and it starts again.

**To remove it:** launcher > VERSIONS > **UNINSTALL**, or in the game: main menu > PZ OPTIMIZATION > **Uninstall PZ
Optimization**. Neither works? Steam > Project Zomboid > Manage > **Browse local files**, double-click
**Uninstall-PZ-Optimization.cmd** (Linux, macOS: `bash uninstall-pz-optimization.bash` there), or paste
`irm https://github.com/xD3I/PZ_Optimization/releases/latest/download/uninstall.ps1 | iex` into PowerShell
(Linux, macOS: `curl -fsSL https://github.com/xD3I/PZ_Optimization/releases/latest/download/uninstall.sh | bash`).
"Verify integrity of game files" and unsubscribing from the old Workshop item leave these files in the game folder; the uninstaller removes them.
On Windows and Mac, clear the Launch Options line in Steam too (above).

## More

| Page | What is in it |
|---|---|
| [Install guide](docs/guide/install.md) | the launcher, the other install methods, checking that it loaded, uninstall, the updater, game updates |
| [Benchmarks](docs/guide/benchmarks.md) | every scene on every machine (desktop, Windows, macOS, handheld, old laptop), the other mods, boot and load, frame pacing, latency, audio |
| [Features](docs/guide/features.md) | every optimization and enhancement with its before / after card |
| [Settings](docs/guide/settings.md) | the PZ OPTIMIZATION screen, frame caps, upscaling and DLSS, the performance overlay, `pzopt.properties` |
| [How it works](docs/guide/how-it-works.md) | what each optimization changes in the game, the install without touching the jar, what was measured and dropped |
| [Limitations and roadmap](docs/guide/limitations.md) | what is not tested, known issues, what is next |
| [Benchmark harness](docs/guide/harness.md) | the hands-off run rig, the run queue, its checks and verdicts, the repository layout |
| [Every run, in order](docs/results.md) | the run log since 2026-09-24 ([earlier runs](docs/archive/2026-09-24/)); [every edit to a game class](docs/override-edits.md) in prose |

<sub>Build 42.23.0, game revision <code>bda9fe80f6</code> (the jar is signed: the overrides load through a Java agent, one
launcher argument). They refuse to run against any other revision: they log one line and the game behaves as stock. Project Zomboid is by The Indie Stone. This repository contains no game assets; the
edited class sources under <code>src/overrides/</code> are derived from the shipped jar for the sole purpose of these patches.</sub>
