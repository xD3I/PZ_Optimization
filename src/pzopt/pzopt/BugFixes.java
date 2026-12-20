package pzopt;

import java.util.Set;
import java.util.TreeSet;

/**
 * Fixes of the game's own bugs (Build 42.23): one switch each.
 *
 * Config {@code bugFixes}: {@code none} (default, maintainer 2026-12-17) = the game as shipped, {@code all} = every fix,
 * or a comma list of ids: {@code 401,403} = exactly these, {@code all,-403} = all without 403. {@code sound} names the group
 * {@link #SOUND}, the fixes of the sound engine: {@code sound} = only these, {@code all,-sound} = all without them,
 * {@code sound,-408} = the group without 408. The ids are the entry numbers of the bug list (docs/override-edits.md "Sound bug
 * fixes"); a fix that is off runs the jar's own code. Every edit carries {@code // pzopt: bugfix <id>}.
 *
 * This file is the same mechanism as in the bugfixes worktree (ids 1 to 385 and d1, d2, with a group "balance"). To merge: keep
 * that tree's file, add the block "sound" below, the set SOUND and the line of SOUND in {@link #on(String, String, boolean)}.
 */
public final class BugFixes {
   private static final String SETTING = Overrides.enabled() ? Config.BUG_FIXES : "none";

   /** The fixes of the sound engine (docs/findings-audio-bugs-2026-12-19.md): the bug's number there + 400. */
   static final Set<String> SOUND = Set.of(
      "401", "402", "403", "404", "405", "406", "407", "408", "409", "410", "411", "412", "413", "414", "416", "417", "418", "419");

   /** What {@link Sound3D} needs to say where a sound is: these are on with it ({@code -407} still takes one out). */
   private static final Set<String> SOUND3D = Set.of("407", "409", "419");

   // sound
   public static final boolean RADIO_RANGE = on("401", true); // DeviceData: radios and televisions were cut off at 16 squares, 8 to 12 dB below full
   public static final boolean HEART_PANIC = on("402", true); // IsoPlayer: the heartbeat was never told the panic, it stayed at the calm rate
   public static final boolean DOOR_OPEN_TWICE = on("403", true); // IsoDoor: unlocking with the key played the opening sound twice, also for a blocked door
   public static final boolean SOUND_NAMES = on("404", true); // ScriptManager, SoundNames: sounds nobody defines, events that are not in the banks
   public static final boolean CLOCK_FOLLOWS = on("405", true); // AlarmClock, AlarmClockClothing: a ringing clock rang on where it was before it was dropped or picked up
   public static final boolean ROOM_TONES = on("406", true); // ParameterRoomTypeEx: the maps' Office and Warehouse are not in the list of room types
   public static final boolean SOUND_AT_OBJECT = on("407", true); // FMODSoundEmitter, IsoTree, IsoCurtain: doors, windows, falling trees and curtains sounded from the character and moved along
   public static final boolean WALL_OCCLUSION = on("408", true); // FMODSoundEmitter: a door's or window's sound was muffled on the side its square does not lie on
   public static final boolean ALARM_INSTANCES = on("409", true); // AmbientStreamManager: every house alarm moved and stopped one shared sound
   public static final boolean SILENT_FIRES = on("410", true); // IsoFireManager: smoke and embers took the 20 sound places of real flames
   public static final boolean SMOKE_BOMB = on("411", true); // IsoWorld: a smoke bomb's loop went on for ever after its ground unloaded
   public static final boolean REMOVED_CAR = on("412", true); // BaseVehicle: a car removed for good kept its engine, siren or alarm sound
   public static final boolean METAL_BREAKS = on("413", true); // IsoBarricade: no sound when zombies break a metal sheet or bars
   public static final boolean RADIO_OWNER = on("414", true); // DeviceData: the noise of a carried radio was made at the player updated last (split screen)
   public static final boolean BACKUP_BEEPER = on("416", true); // BaseVehicle: the reversing beeper stayed on when the driver left while reversing
   public static final boolean POWER_OFF = on("417", true); // AmbientStreamManager: the grid went off only by a time mark of a sound
   public static final boolean HOOK_EMITTER = on("418", true); // IsoWorld: the butcher hook never gave its sound emitter back
   public static final boolean SOUND_HEIGHTS = on("419", true); // FMODSoundEmitter, FliesSound, GameClient: half a storey too high, the corner instead of the middle, z without its factor 3

   private BugFixes() {
   }

   private static boolean on(String id, boolean def) {
      return on(SETTING, id, def);
   }

   /** Whether fix {@code id} runs under {@code setting}; {@code def} = the fix is part of {@code all}. */
   static boolean on(String setting, String id, boolean def) {
      Set<String> tokens = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
      for (String token : setting.split(",")) {
         tokens.add(token.trim());
      }
      if (Sound3D.ENABLED && SOUND3D.contains(id) && !tokens.contains("-" + id)) {
         return true;
      }
      if (tokens.contains("none") || tokens.contains("-" + id)) {
         return false;
      }
      if (tokens.contains(id)) {
         return true;
      }
      if (SOUND.contains(id)) {
         return !tokens.contains("-sound") && (tokens.contains("sound") || def && tokens.contains("all"));
      }
      return def && tokens.contains("all");
   }
}
