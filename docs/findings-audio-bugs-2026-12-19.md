# Audio bugs in Project Zomboid 42.23 (2026-12-19)

Read-only pass over the stock game's sound code and data, plus our own edits to the same classes. The game was not started.
Lines are lines of `decompiled/` (CFR). "FMOD itself" means: the game's own banks were loaded offline with the game's FMOD
library and the event was asked for, or played and its level measured.

How sure:

- **confirmed**: the code path was read (and checked with `javap` where an operator or a call decides), and the data agree.
- **likely**: the code says so, but whether it can be heard needs a game test. The test is named.

How bad: what a player notices, not how ugly the code is.

| Nr | Bug | Sure | Bad |
|---|---|---|---|
| 1 | Radios and TVs stop dead at 16 squares | confirmed | high |
| 2 | The heartbeat never beats faster with panic | confirmed | high |
| 3 | Unlocking a door plays the opening sound twice | confirmed | medium |
| 4 | Eleven actions are silent: wrong or missing sound names | confirmed | medium |
| 5 | A ringing clock or watch keeps ringing on you after you drop it | likely | medium |
| 6 | Offices and warehouses have the wrong room sound | confirmed | medium |
| 7 | Doors, garage doors, falling trees and curtains sound from the character, not from the object | confirmed | medium |
| 8 | The same window is muffled from one side and clear from the other | likely | medium |
| 9 | Two house alarms share one sound | confirmed | medium |
| 10 | Burnt-out fires take the sound places of real flames | likely | low |
| 11 | A smoke bomb hisses on after you leave the area | likely | low |
| 12 | A cheat-removed or scrapped car keeps its engine, siren or alarm sound | likely | low |
| 13 | Zombies breaking a metal barricade make no breaking sound | confirmed | low |
| 14 | Split screen: a portable radio attracts zombies to the wrong player | confirmed | low |
| 15 | Split screen: flies are doubled | likely | low |
| 16 | The reversing beeper can stay on | likely | low |
| 17 | The power goes off only if an FMOD event plays | confirmed | low |
| 18 | Butcher hook: the sound emitter is never given back | confirmed | low |
| 19 | Small ones | confirmed | low |

All are bugs of the stock game. Our own edits: see "Our own edits".

---

## 1. Radios and TVs stop dead at 16 squares

- **Heard**: walk away from a radio or TV that is on. It gets a little quieter and then is cut off in one frame. Walk back
  and it is suddenly there again, as a newly started sound. Car radios too.
- **Where**: `zombie/radio/devices/DeviceData.java:710-721`

  ```java
  distSq = ... getClosestListenerDistanceSquared(isoObject.getX(), ...);
  if (!this.isTurnedOn || distSq > 256.0f) { ... this.cleanSoundsAndEmitter(); return; }
  ```
- **Why wrong**: 256 is 16 squares. The events reach about twice as far. Measured with FMOD itself, device at full volume:

  | Event | 0 squares | 10 | 15.5 | 20 | 30 |
  |---|---|---|---|---|---|
  | Radio programme | -25.3 dB | -31.1 | -36.9 | -38.8 | -50.7 |
  | Car radio programme | -25.3 dB | -30.3 | -33.5 | -37.4 | -51.0 |
  | Emergency broadcast | -20.5 dB | -27.7 | -30.7 | -34.5 | -46.0 |
  | Radio static | -41.4 dB | -46.9 | -50.6 | -54.1 | -66.3 |

  At the cut a programme is only 8 to 12 dB quieter than right beside the radio: clearly audible.
- **Sure**: confirmed (the 256 in bytecode, levels measured).
- **Bad**: high. This is one of the few steady 3D sources in a house.
- **Fix**: `DeviceData.updateEmitter`: clean up beyond about 40 squares (1600) instead of 16. The sound is silent there by itself.

## 2. The heartbeat never beats faster with panic

- **Heard**: in full panic the heart gets louder, but it beats at the calm rate. The sound designers made a faster, harder
  heart for panic, and nobody ever hears it.
- **Where**: `zombie/characters/IsoPlayer.java:6546-6571` (`updateHeartSound`) and `:6698`; `zombie/audio/parameters/ParameterMoodlePanic.java`

  ```java
  this.heartEventInstance = this.getEmitter().playSoundImpl("HeartBeat", null);   // 6559: no parameter is set
  ...
  this.parameterMoodles.update(this.vocalEvent);                                  // 6698: only the voice gets MoodlePanic
  ```
- **Why wrong**: the event `Character/Foley/Heartbeat` takes its rate from its own `MoodlePanic` parameter (0 to 1). That is a
  parameter of each playing event, not a global one. The game sends it to the voice event only. The old `ParameterMoodlePanic` (a global
  parameter) does nothing: FMOD knows no global parameter of that name (it answers 74, not found). So the heart always has panic 0.
  Measured with FMOD itself:

  | MoodlePanic | beats counted in 12 s (each half counts) | level |
  |---|---|---|
  | 0 (what the game plays) | 38 | -28.7 dB |
  | 0.5 | 48 | -24.6 dB |
  | 1 (full panic) | 63 | -20.8 dB |

  In full panic the heart should be 1.65 times as fast and 8 dB louder than it is.
- **Sure**: confirmed (bytecode of `updateHeartSound` holds no parameter call; both sides measured).
- **Bad**: high.
- **Fix**: in `updateHeartSound`, call `getEmitter().setParameterValueByName(heartEventInstance, "MoodlePanic", panicLevel / 4)`
  every frame the heart plays. Then perhaps soften the Java volume ramp, because the event gets louder too.

## 3. Unlocking a door plays the opening sound twice

- **Heard**: open a locked map door with its key: unlock click, then the opening sound twice at the same moment (about 6 dB
  louder, or hollow). If the door is blocked you hear it open and then hear that it is blocked.
- **Where**: `zombie/iso/objects/IsoDoor.java:1246-1249`, then `1274` (double door), `1290` (garage), `1314` (normal), `1267/1283/1298` (blocked)

  ```java
  this.playDoorSound(chr.getEmitter(), "Unlock");
  this.playDoorSound(chr.getEmitter(), "Open");     // 1247: too early
  ...
  this.setOpen(!this.isOpen());
  if (this.isOpen()) this.playDoorSound(chr.getEmitter(), "Open");   // 1314: again
  ```
- **Why wrong**: there is no `return` between the two. Player-built doors (`IsoThumpable.java:1158`) play only "Unlock" there.
- **Sure**: confirmed in bytecode.
- **Bad**: medium, happens all the time.
- **Fix**: delete line 1247.

## 4. Eleven actions are silent: wrong or missing sound names

Every script sound was looked up in the banks by FMOD itself: 40 point to events that do not exist. Every sound name used by tiles,
items, Lua and Java was looked up in the scripts and in `media/sound`. These are the ones a player can reach; the game writes at most a
warning and plays nothing.

| What is silent | Where | What is wrong | Fix |
|---|---|---|---|
| The cry at severe pain (men and women) | `characters/Moodles/Moodle.java:308`, "PainMoodle" | events `Character/Voice/Male` and `Female/Moodles/SeverePain` are not in the banks | play another pain voice that exists |
| Drinking a hot drink from a mug | `ISDrinkFluidAction.lua:59` `DrinkingFromHotTeaCup` | no such script sound; the event `Character/Survival/Drink/FromHotTeaCup` exists | add the script sound |
| Moving items in or out of cardboard boxes (12 tiles) | tiles `furniture_storage_02_16..`, `trashcontainers_01_24..` | events of `CardboardLargeTransferItem` and `CardboardTransferItem` missing | point both scripts to another container's event |
| Switching a microwave on or off | `iso/objects/IsoStove.java:194` `ToggleMicrowave` | no such sound; `ToggleStove` exists | use `ToggleStove` or add the script |
| Moving items in or out of a large mailbox (4 tiles) | tiles `street_decoration_01_8..` | `MailboxLargeTrasnferItem`, two letters swapped | spell it `MailboxLargeTransferItem` |
| The pinball machine's attract sound (2 tiles) | tiles `recreational_01_25..` | `PinballMachineAmbiance`; the script sound is `PinballMachineAmbience` | one letter |
| A mouse's idle squeak | `scripts/generated/sounds/animals/sounds_animal_mouse.txt:8` | event path `Animals/Mouse/Voice/Idle`; the bank has `Animal/Mouse/Voice/Idle` | one letter |
| Animals ramming a chain-link or wire fence | `ai/states/animals/AnimalAttackState.java:198, 210` `AnimalThumpChainlinkFence` | event missing | play the zombies' chain-link event, which works |
| Dropping, placing or unequipping a corpse item | `scripts/generated/items/normal.txt:8571-8573, 8584-8586` `CorpseDrop` | no such sound; `CorpseDropByArms` / `ByLegs` exist | use one of those |
| Hanging, taking and working at drying racks (leather, herbs, plants) | `entity_leather_prep.txt`, `entity_Drying_Rack.txt`, `entity_Herb_Drying_Rack.txt` | all six `DryingRack...` events missing | other events |
| Multiplayer `/card` and `/roll` | `ChatDrawCard`, `ChatRollDice` | events missing | other events |

- **Sure**: confirmed. **Bad**: medium together; the pain cry, hot drinks and cardboard boxes are met most often.
- Three letters (pinball, mailbox, mouse) repair three of them with recordings that already ship.
- Also without any sound, but very small: `AlarmClockRingingStop` (`AlarmClock.java:346`) and `VehicleSkid` (`core/physics/CarController.java:720`;
  the skid itself is heard from another event).

## 5. A ringing clock or watch keeps ringing on you after you drop it

- **Heard**: your watch or alarm clock rings. You drop it or put it in a box while it rings. It now rings twice: on the floor, and still
  on you. Switching it off silences only the one on the floor; the other follows you around. The other way round: pick up a ringing clock
  and it rings doubled.
- **Where**: `zombie/inventory/types/AlarmClock.java:148-156`, the same in `AlarmClockClothing.updateSound`

  ```java
  if (this.isInLocalPlayerInventory()) {
      if (!currentEmitter.isPlaying(this.ringSound)) this.ringSound = currentEmitter.playSound(...);
  } else if (!emitter.isPlaying(this.ringSound)) {
      this.ringSound = emitter.playSoundImpl(this.alarmSound, sq);      // the old handle is overwritten, not stopped
  }
  ```
- **Why wrong**: the character's emitter and the item's emitter are two different lists. After the move the other one does not know the
  handle, so a second loop starts and the only reference to the first is lost.
- **Sure**: likely. The bytecode of both classes is like this and there is no stop call in it. **Test**: set a watch, let it ring, drop it,
  walk 20 squares away.
- **Bad**: medium.
- **Fix**: remember which emitter plays `ringSound`; when the owner changes, stop it there first.

## 6. Offices and warehouses have the wrong room sound

- **Heard**: inside buildings the map marks as "Office" (38 marks) or "Warehouse" (30 marks) you get the generic indoor tone. 68 of 7,800 marks.
- **Where**: `zombie/audio/parameters/ParameterRoomTypeEx.java:79, 85` and `zombie/AmbientStreamManager.java:127`

  ```java
  return RoomType.lowercaseMap.getOrDefault(roomTone.enumValue, RoomType.Generic);
  ```
- **Why wrong**: the map files say `Office` and `Warehouse`. The new list of 266 room types only has `Offices`, `Warehousestorage` and
  `IndustrialWarehouse`. The old list (`ParameterRoomType`) does have both names, but that parameter is created and never updated, so FMOD
  never hears of it.
- The old parameter still does something: with the new one at 0, its values 1 to 9 change `World/Ambiance` by about 3.5 dB and to
  another layer (measured). The game now always leaves it at 0.
- **Sure**: confirmed (map data against the enum; bytecode shows no update of the old parameter).
- **Bad**: medium in those buildings, nothing elsewhere.
- **Fix**: in `ParameterRoomTypeEx`, translate `office` to `Offices` and `warehouse` to `Warehousestorage` before the lookup.

## 7. Doors, garage doors, falling trees and curtains sound from the character

- **Heard**: these sounds sit at the character's feet and walk away with them. A long garage door sounds from where you stand, not from the
  door. A felled tree falls at the axe, and if you step back during the fall the sound comes with you. For your own character the
  direction is always "right here".
- **Where**: `IsoDoor.java:3047` and `IsoThumpable.java:2288` (`playDoorSound(chr.getEmitter(), ...)`), `IsoTree.java:726` (`FallingTree`),
  `IsoCurtain`, zombies' `SmashWindow` / `BreakObject`.
- **Why wrong**: a sound played on a character's emitter is moved with the character every tick (`FMODSoundEmitter.java`, the tick of a
  playing event). Only a world emitter stays at the object.
- **Sure**: confirmed in code. The studio may have chosen it for small sounds; for the garage door and the tree it is plainly wrong.
- **Bad**: medium for 3D audio. Any new 3D engine inherits it: rays and head-related filters get the wrong point.
- **Fix**: play them with `IsoWorld.instance.getFreeEmitter(x + 0.5, y + 0.5, z)` at the object. Start with garage doors and trees.

## 8. The same window is muffled from one side and clear from the other

- **Heard**: a window breaks, or a zombie bangs on a wall or door. From one side of the wall the sound is clear, from the other side it is
  muffled, at the same distance. The muffling also switches fully on or off from one step to the next.
- **Where**: `zombie/audio/parameters/ParameterOcclusion.java:45-49`

  ```java
  sqSound = getGridSquare(this.emitter.x, this.emitter.y, this.emitter.z);
  if (sqPlayer != null && sqSound != null && !sqSound.isCouldSee(playerIndex)) occlusion = 1.0f;
  ```
- **Why wrong**: a wall, door or window belongs to one square only, the south or east side of the wall. From that side you can see the square;
  from the other side a wall lies in between, although the window is right in front of you. The value is 0 or 1, never in between.
  Vision is also not hearing: an open door round the corner muffles as much as a concrete wall.
- If the sound's square is not loaded, the value is 0 (clear), while gunshots of other players use 1.0 for the same case
  (`RangedWeaponSoundPacket:89`). One of the two is wrong.
- **Sure**: likely. **Test**: smash the same window from inside and from outside, listening from 3 squares on either side.
- **Bad**: medium; 3,883 of 4,360 events use this value.
- **Fix**: for a sound of a wall object, take the better value of the two squares beside the wall. The ray version in this worktree replaces the rule, but
  it needs the same care: a source exactly in a wall must not be blocked by its own wall.

## 9. Two house alarms share one sound

- **Heard**: two houses ring at once. You hear one alarm only, at the house that was added last. When the first alarm ends, the sound fades
  out and starts again from the beginning at the other house.
- **Where**: `zombie/iso/Alarm.java:28, 53-56, 69-71, 85`: `protected static long inst;`
- **Why wrong**: every `Alarm` moves and stops the same static instance. It is also never released, so each alarm leaves one behind.
- Same class: muffling is only 0.2 instead of 1, only in single player mode (`numPlayers == 1`), and only if you are indoors. House alarms
  do not go through `FMODSoundEmitter`, so a new 3D engine hooked in there does not see them.
- **Sure**: confirmed. **Bad**: medium in multiplayer, rare alone (an alarm lasts 49 seconds).
- **Fix**: make `inst` a normal field, release it after the stop, stop all in `AmbientStreamManager.stop`.

## 10. Burnt-out fires take the sound places of real flames

- **Heard**: in a big fire, or with a smoke bomb beside a fire, flames you can see make no sound.
- **Where**: `zombie/iso/objects/IsoFireManager.java:376-387, 393-404`; `IsoFire.java:400`
- **Why wrong**: there are 20 sound places. The list is sorted by distance and cut to 20 first; only then are fires left out that make no sound (life stage 5, smouldering).
  Smoke-bomb tiles even count as "should play" (line 400) and then play nothing (line 471). With 20 silent tiles
  nearest to you, every real flame behind them is mute.
- **Sure**: likely (bytecode checked). A fire smoulders for roughly the last tenth of its life, so 20 at once needs a big fire.
  **Test**: burn a house, stand at the edge where it started.
- **Bad**: low. **Fix**: sort out smoke and stage 5 in `addFire`.

## 11. A smoke bomb hisses on after you leave the area

- **Where**: `zombie/iso/objects/IsoTrap.java:533-540`: `if (this.noiseStartTime > 0.0f) this.emitter.stopAll();` then the emitter is given back
- **Why wrong**: the stop is done for noise makers only. If the ground unloads while a smoke bomb still smokes, its endless `SmokeBombLoop` goes on
  on an emitter nobody owns. Come back and a second loop starts.
- **Sure**: likely (bytecode checked). **Test**: throw one, drive 100 squares away, come back. **Bad**: low.
- **Fix**: always `stopAll()`.

## 12. A removed car keeps its engine, siren or alarm sound

- **Where**: `zombie/vehicles/BaseVehicle.java:7306-7315` (`removeVehicleSounds`): the sound is kept if the car "should go on in the distance". Only
  `IsoChunk:3025-3028` and `VehiclesDB2:849` then hand it to the list of distant cars.
- **Why wrong**: `permanentlyRemove()` from the mechanics cheat menu, from scrapping a burnt car and from `BaseVehicle:3142` does not hand it over. Nobody updates
  or stops the sound afterwards.
- **Sure**: likely. **Test**: start an engine or siren, remove the car with the cheat menu. **Bad**: low (nearly only with cheats).
- **Fix**: in `permanentlyRemove`, stop the sounds always.

## 13. Zombies breaking a metal barricade make no breaking sound

- **Where**: `zombie/iso/objects/IsoBarricade.java:356-364`: `BreakBarricadePlank` is played when the number of planks changed. A metal sheet or
  bars never change that number. Weapons do it right (line 442, `BreakBarricadeMetal`).
- **Sure**: confirmed. **Bad**: low, but it is a warning you would want to hear.
- **Fix**: `metalOK` is already read in line 357; play `BreakBarricadeMetal` when it goes from true to false, or when the metal is gone.

## 14. Split screen: a portable radio attracts zombies to the wrong player

- **Where**: `DeviceData.java:830, 900` use `IsoPlayer.getInstance()` (the player being updated) for the noise zombies hear. The audible sound uses the
  real owner.
- **Sure**: confirmed in code. **Bad**: low. **Fix**: use the owner there too.

## 15. Split screen: flies are doubled

- **Where**: `zombie/FliesSound.java:358-366`: one fly loop per player and chunk. FMOD already mixes one sound for all listeners, so two players beside the same
  corpses get two loops.
- **Sure**: likely. **Bad**: low. **Fix**: one emitter per chunk level, kept while any player is near.

## 16. The reversing beeper can stay on

- **Where**: `zombie/core/physics/CarController.java:733-748, 853-860`: it is switched off by the driver's input only.
- **Sure**: likely. **Test**: leave a truck (or die) while it reverses. **Bad**: low. **Fix**: off when there is no driver.

## 17. The power goes off only if an FMOD event plays

- **Where**: `zombie/AmbientStreamManager.java:140-146, 588-591`: in single player and on clients the grid is switched off by a time mark inside the event
  `WorldEventElectricityShutdown`. If the event cannot start, lights and fridges run until the next load. The server uses a plain timer of 2.65 s.
- **Sure**: confirmed in code, rare in practice. **Bad**: low. **Fix**: the same timer as a fallback.

## 18. Butcher hook: the sound emitter is never given back

- **Where**: `zombie/iso/IsoButcherHook.java` (`updateSound` and `removeFromWorld`): `takeOwnershipOfEmitter` where `returnOwnershipOfEmitter` is
  meant. Bytecode: both calls are "take".
- Each bled animal leaves one emitter and one FMOD event behind. Nothing is heard. **Sure**: confirmed. **Bad**: low (leak).

## 19. Small ones

- `SoundManager.java:308`: pause calls the channel function on a channel group. Sounds that are not from the banks (mods' ogg files) are not
  paused. Same family in multiplayer: muting the game does not mute mods' ogg files.
- `AmbientStreamManager.java:798-810`: distant ambient noises (dogs, shots) ignore the volume and radius they are given.
- `GameClient.java:658`: sounds sent by admin commands use `z` where every other sound uses `z * 3`. Wrong height on upper floors.
- `FMODSoundEmitter.java:435`: a sound played on a square is half a storey higher with one method (`z + 0.5`) than with its
  sister method (`z`, and the square's corner instead of its middle). About 1.5 FMOD units in height, half a square sideways.
- Event parameters the banks ask for and the game never sends: `WeaponAttachmentPoint` (always "back", in 568 events), `CharacterInjury`, `Exertion`,
  `MaskMuffle`, `FireIgnitionType`. Those variants were recorded and are never heard.
- `CharacterSoundEmitter.java:125-151`: footsteps ignore the volume they are given. Sneaking and the light-footed skill change how far zombies hear you, not what
  you hear. May be on purpose, the event has its own parameters for speed.
- Stopping a sound by name is not sent to other players (multiplayer).

---

## What matters most for a 3D engine

1. Nr 7: many sounds are placed at the character and not at the object.
2. Nr 8: the muffling rule is on / off and depends on the side of the wall.
3. Nr 9 and others: house alarm, helicopter, thunder, music and the admin sounds create their FMOD events themselves
   (`Alarm:71`, `Helicopter:273`, `ThunderStorm:269, 282`, `SoundManager:465, 1070`, `GameClient:652`). A hook in `FMODSoundEmitter` does not see them.
4. Nr 19: heights differ by half a storey depending on which method plays the sound.
5. All of a character's sounds (voice, steps, hands) come from the feet (`CharacterSoundEmitter`). The voice should be about half a storey higher.

## Our own edits

Read: every `// pzopt` line that touches sound in `FMODSoundEmitter`, `AmbientStreamManager`, `ObjectAmbientEmitters`, `FMODAmbientWalls`, `FliesSound`,
`ZombieVocalsManager`, `VehicleSounds`, `ParameterInside`, `ParameterShoeType`, `ParameterRoomTypeEx`, `ParameterZone`, `ParameterZoneWaterSide`,
`IsoGameCharacter.updateEmitter`, `pzopt.SoundTick`, and the sound lines of `IsoWorld`, `IsoZombie`, `IsoChunk`, `WorldSoundManager`.

**No audible bug of ours was found.** Points that were checked because they looked risky:

- `soundTickHz`: one decision per frame, so the wall emitters and the "inside" flood fill always run in the same frame. A frame that starts a
  character's sound always takes fresh values.
- `emitterIdleSkip`: every way a sound enters a character's emitter sets the busy flag. The position is set before the first tick.
- `fliesToggleFix` is right; it fixes a stock flicker of the "has flies" mark.
- `ParameterZoneWaterSide` near search: the chunk range covers everything within 40 squares.
- Our overrides carry the stock bugs above unchanged (heartbeat in `IsoPlayer`, room types, butcher hook and so on).

## Already known (fixed in `~/pzopt-wt/bugfixes` or noted in `br-shared/bugs-raw.tsv`)

Skid parameter's minimum (#136), silent voice at a light fall because of a leading blank (#175), radio range test with "or" (#288), alarm clock
packet (#303), sound packet surfaces (#310), radio transmissions (#7, #318, #320, #321), clock (#356), chunk ambient emitters (#42). Noted only: speed of
listener and file sounds always 0 (no Doppler), `setPitch` changes every sound of the emitter, bus pause check asks for mute, voice chat leak, sound of zombies eating at a
car never positioned, no "out of fuel" start sound, alarm and horn not copied between vehicle scripts.

## Checked and found fine

Suspected and proved wrong, so nobody has to look again:

- A house alarm does **not** go on in the main menu: `SoundManager.stop` stops all channels and the event ends (tried with FMOD itself).
- Adding ingredients to a drink is not silent: `ISAddItemInRecipe.lua:37` swaps the missing name for one that exists.
- `thumpa2`, `PZ_MetalSnap`, `PZ_Saw` have no script but have ogg files. Zombies on chain-link fences: FMOD paths ignore upper and lower case.
- All 62 looping sounds started from Lua actions have a stop in both `stop` and `perform`.
- The ambience emitter at height 0 and the water distance capped at 40: no measurable difference.
- Listener position and direction, also with two players.

Read in full: `FMODSoundEmitter`, `FMODManager`, `SoundListener`, `GameSound`, `GameSoundClip`, `GameSounds`, `GameSoundScript`, `SoundManager`,
`AmbientStreamManager`, `AmbientSoundManager`, `ObjectAmbientEmitters`, `FMODAmbientWalls`, `FMODAmbientWallLevelData`, all of `audio/parameters`,
`CharacterSoundEmitter` and its dummy, `ItemSoundManager`, `AlarmClock`, `AlarmClockClothing`, `Alarm`, `Helicopter`, `ThunderStorm`, `FliesSound`,
`TreeSoundManager`, zombie and animal vocal / footstep / thump managers, `SoundInstanceLimiter`, `LoopedRangedWeaponSounds`, `VehicleHitCharacterSounds`,
`VehicleRunOverBodySounds`, all of `vehicleSound`, `VirtualVehicle`, the packets `PlaySound`, `PlayWorldSound`, `RangedWeaponSound`, `StopSound`.

Read in their sound parts: `IsoPlayer`, `IsoGameCharacter`, `IsoZombie`, `BaseVehicle`, `IsoWorld` emitters, `DeviceData`, `IsoGenerator`, `IsoStove`,
`IsoTrap`, `IsoFire`, `IsoFireManager`, `IsoFireplace`, `IsoBarbecue`, washers and dryers, battery charger, `IsoWindow`, `IsoBarricade`, `IsoCurtain`, `IsoTree`, `IsoDoor`,
`IsoThumpable`, bent and broken fences, `AnimalAttackState`.

## Not read

Music choice (`MusicIntensity*`, `MusicThreat*`), the old radio story sounds, voice chat (`VoiceManager`), the animals' own sound state, the climbing and
window states beyond their play calls, most of `CombatManager`, `LoopedRangedWeaponSoundPacket`, `WorldSoundPacket`, and the native library that sets up the mixer.
Mods were not looked at.

Scripts of this pass: `/tmp/pzaudio` (`lab.py` plays an event offline and measures it, `getev.py` checks every script sound against the banks).
