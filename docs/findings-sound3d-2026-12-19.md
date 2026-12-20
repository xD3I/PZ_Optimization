# 3D sound (`sound3d`), 2026-12-19

A 3D sound engine for Build 42.23 out of FMOD's own parts and Java. On headphones one hears where a sound is, how far, behind what and in what room.
Off by default, next launch (PZ OPTIMIZATION > Enhancements > 3D sound). No library of ours, nothing of ours on FMOD's mixer thread.

**What a measurement can say and what not.** Below are times, levels and spectra. Whether it *sounds* three-dimensional only ears can tell:
the listening files and the blind test are for that.

## How it works

1. **A sound starts.** `FMODSoundEmitter` tells `Sound3D`. The worker finds its way to the ear and gives
   the event its filters as soon as Studio has made its channel group, before the first sample.
2. **The way** (`SoundMap`, `SoundPaths`). The squares round the player are a grid of edges: wall, door, window, floor, each with dB it takes in three
   bands. One flood from the listener over 104 x 104 squares and 6 storeys finds the cheapest way to every square at once (a search over
   the grid, no rays). For each sound two routes count: straight through the walls, and round through openings. Their energies add. When the way round
   carries more, the sound comes from its first corner (the open door) and is as far off as that way is long.
3. **The place.** FMOD's own 3D position is moved to where the sound seems to come from, so FMOD's distance curves keep working.
4. **The ears** (`EarStage`, headphones only). FMOD's panner aims at virtual speakers (8 on the ground, 4 overhead) instead of 5.1. Every bus under
   `bus:/InGame` carries them to one place, where each speaker goes through a pair of measured ear filters (FMOD's convolution, 160 samples).
   The result enters the master bus as plain left and right, in front of the game's master effects and our limiter, which stays last. Music and the
   interface are on other buses and never get there. Nothing is panned twice.
5. **The room** (`SoundSpace`). Squares one can reach without passing a wall, door or window are one room. Volume, surfaces and openings give the decay
   time (Eyring's formula). Four of FMOD's reverbs: outside, the listener's room, two more rooms with sounds in them. A sound rings in its own
   room; another room's reverb comes out of its door. The game's preset reverbs are muted and its `Occlusion` is held at 0.

Alarm, helicopter and thunder start their events themselves: the worker asks FMOD for their instances. Admin sounds have one hook line.

### Decisions

| Question | Choice | Why |
|---|---|---|
| Where is "in front"? | up the screen | as the game has it; one line to change (`SoundEngine` / the listener's direction) |
| Height | from the ear filters, not from FMOD | the game's events get quieter with the angle up or down (a shout one square away and half a storey up: -13 dB). FMOD gets the sound at ear height, the four ceiling speakers give the height |
| Below the listener | no height | FMOD has no speakers below; a sound downstairs is muffled by the floor and comes level |
| How much a wall takes | 9-16 dB in the middle, 20-32 high | far less than a real wall (30-50): the horde next door must stay audible. The game's own "behind a wall" is -10 to -17 for a zombie, -1 to -2 for a door |
| Least width of a sound | 30 degrees, size 3 squares at most | doors, containers and car doors ask for 180 degrees and 9 squares: from everywhere |
| Speakers | no ear filters | they only work when each ear hears its own side |
| Split screen | ear filters off, nothing moved, the least muffled of the players counts, reverb of player one | one output for several pairs of ears |

### Whose ears

Two sets fit the licence: MIT KEMAR (Gardner and Martin 1994: free, authors to be cited) and SADIE II D1, the Neumann KU 100 (University of York, Apache 2.0).
Eleven measured pairs used as they are leave holes between the speakers (1.7-3.5 dB mean error against the measured head). So the pairs are fitted to the whole
measurement over FMOD's real panning gains (`harness/sound3d/ears.py`): 0.8-1.3 dB (KEMAR), 1.0-1.5 (KU 100). KEMAR is the default: 0.75 ms between the ears
at the side (KU 100: 0.84). Straight behind is made 3 dB duller above 4 kHz than measured. Only the 7 kB results ship, with `NOTICE.txt`.

## Measured offline

The game's FMOD and banks without the game (`tools/sound3d/pzopt/Bed.java` runs the shipped classes; noise into the event in front of its panner).

| Pass mark | Result |
|---|---|
| time between the ears at the side 0.5-0.8 ms | 0.73 (zombie voice), 0.71 (door). **House alarm 0.37: not reached**, a wide sound |
| far ear 10-20 dB down | filters -14.0 dB; door -14.6, alarm -11.1. **Zombie voice -5.7: not reached**: 30 degrees wide and mostly bass, which goes round a head |
| behind and above differ by 3 dB in some band | filters: behind -6.6 dB at 8-15 kHz, +3.6 below 800 Hz; 45 degrees up +9.1 dB at 5-8 kHz |
| level within 3 dB of stock round the circle | zombie -0.1 to +2.8, door -2.9 to -1.1, alarm -2.5 to -0.6; 45 degrees up -1.7 to +1.3. With 1 dB added to all; without it the door and the alarm were up to 3.9 dB too quiet |
| distance curve within 1 dB (2, 5, 10, 20, 30 m) | against stock -2.0, -1.2, -1.1, -1.1, -1.1 dB in front (before that 1 dB): the curve itself is off by 0.9 dB at most, at 2 m |
| no clicks while moving | a 440 Hz tone round the head in 2 s: above 3 kHz -67.5 dB, stock -68.3; at 50 degrees up -63.9, stock -62.6 |
| first sample filtered | 150 starts in real time: none heard before the filters were in when the worker looks every 5 ms or less; at 25 ms one |
| switching off gives the game's sound back | same level (0.0 dB), time and spectrum as stock in 12 of 12 takes, also after four turns on and off |
| music and interface not filtered | by construction: their buses are outside `bus:/InGame`. A few 2D events inside it (power cut) pass as the front speakers |

Two traps in these numbers. Noise at full volume sits in the limiter, which evens out levels and hides half of what the far ear loses: measure at
`-Dvolume=.03`. And the two files of a pair pause differently between places, so `points.py` uses one window length for both.

Cost of FMOD, share of one core, stock / with the engine: 1 sound 0.6 / 2.2, 10 sounds 1.3 / 3.9, 30 sounds 2.4 / 7.1, 100 sounds 3.7 / 15.2 (all behind walls).
One flood 1.9 ms, a sound's way 0.7 us.

## In the game (MacBook Pro M1 Pro, macOS, 2026-12-20)

First runs of the engine in the game; none on the desktop yet. The game mixes 32 kHz 5.1 there as on Linux, the device has 2 channels. Both modes in one run by turns
(`devSound3dAlternate`), numbers from FMOD's own counters (`devSoundMeter`, `harness/sound3d/mix.py <run>`).

| Scene | FMOD's mixer, share of one core, game / engine | Game thread a tick | Worker, share of one core |
|---|---|---|---|
| a shop with a door, no zombies (`snd3d-mac-scene1`) | 7.3 / 10.0 % | 0.067 ms | 1-3 % |
| Louisville horde, house alarm, 2 shots a second (`-horde4`) | 11.2 / 13.9, 11.0 / 15.2 % | 0.068 ms | 4-15 % |
| fast drive through a town (`-drive1`) | 12.3 / 14.0 % | 0.04 ms | 8 % |

- Aim was under 0.1 ms and about 5 %: met. The scan of the squares was at 0.1 ms in the horde with two chunks a tick; now the second one only follows a quick first one.
- No gap over 42 ms between finished samples and the wall clock in any run, in both modes; no block at 0 dB or above (the limiter holds -2).
- The level is the same in both modes: -44 dB in Louisville before the alarm, -13 and -12 with it.
- It attaches, switches over and quits without an FMOD error.
- With the two locks of the next section, `-horde5`: 32 switches, one every 2 s, no error, no gap over 19 ms, the same cost.
- Offline the sound is the same as before these locks: zombie -0.8 to +1.7 dB against stock round the circle, door -2.9 to +0.7, 0.71-0.72 ms between the ears at the side.

**Not told by this:** how it sounds, and anything about the desktop's cost, its sound device or PipeWire.

## Who may touch an event's units, and when (2026-12-20)

- An event's channel group and its units belong to Studio and are freed on Studio's own thread when the event ends. FMOD looks at a handle first and takes its lock second. A pointer used in
  that moment reads freed memory. With the normal allocator that is a refused call now and then (10 in 3,000 starts); with every allocation in a mapping of its own
  (`GLIBC_TUNABLES=glibc.malloc.mmap_threshold=300:...`, Bed `storm`) a crash within seconds.
- `FMOD_System_LockDSP` alone does not help: crash after 13 s all the same. Nothing else public keeps Studio out.
- What does: `FMOD_Studio_System_SetCallback` before and after each of Studio's updates. Studio's thread takes a Java lock for its update; the worker takes it round the work on
  one event (`FmodCore.guard`, `hold`, `letGo`). 180 s, 29,693 starts, strict allocator: no crash, no refused call.
- Java may run on that thread only with enough stack, and the stack can only be set before FMOD starts: `GameWindow` calls `Sound3D.beforeFmod` (1 MB for that one thread, its core and
  priority stay FMOD's). Without it the engine does not start. FMOD's mixer thread stays free of Java: a callback there ended the JVM ("Could not attach thread for upcall").
- **Both locks are needed.** FMOD changes a unit's channel format at once, also while its mixer is inside that unit. On the Mac, offline, switching the engine every 200 ms
  (Bed `-DturnMs=200`): without `LockDSP` 4 crashes in 4 runs after 3 to 27 s, in FMOD's own mixing code; with it none in 4 runs of 45 s. On Linux neither crashed. The order is always
  our lock first, the mixer second; the work inside is one event, or once per switch all buses.

## Rigs

- `tools/sound3d/pzopt/Bed.java`: scenarios `points`, `circle`, `demo`, `house` (the engine on a house built by hand), `crowd`, `race`, `verb`, `chain`.
- `harness/sound3d/`: `pangains.py` + `ears.py` (the filters), `points.py` (levels, times, spectra), `race.py`, `verb.py`, `blind.py` (the listening test), `label.sh`.
- In the game: `--prop devSound3dAlternate=S` (the game's sound and the engine in turns), `--flag sound_scene=S` (a house with sounds behind doors).
- `--prop devSoundMeter=true` + `harness/sound3d/mix.py <run>`: FMOD's CPU share, level, peaks and gaps without a recording (any platform). `--prop devSound3dLog=true`: a line every 5 s.
- Bed `storm <seconds> <starts a second>`: events that begin, move and end at random, also inside one tick and without a word to the engine, switching and new worlds in between.
- Tests: `SoundPathsTest` (line, way round, rooms), `Sound3dTest` (filters, kinds of walls), `Sound3dEngineTest` (the game's FMOD: short sounds, sounds nobody reports as ended, a new
  world, Studio under the lock).

## Open

- Ears differ. A player who hears front and back alike can try the other head; more heads or a choice by measurement is possible.
- Trees, fences, furniture and cars take nothing away. Sitting in a closed car muffles nothing.
- Curtains count as open. A sliding or garage door counts as a door.
- Beyond 48 squares and below or above the six storeys there are no walls.
- Windows: the same calls and the library name `fmod.dll`, **not run there**. If something is missing the log says `sound3d: off, the game's own sound goes on: ...`.
- Not run in the game: split screen, a second world in one session, the desktop.
- Nobody has judged by ear that it sounds three-dimensional.
