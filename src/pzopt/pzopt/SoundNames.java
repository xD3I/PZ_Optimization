package pzopt;

import fmod.fmod.FMODManager;
import zombie.GameSounds;
import zombie.audio.GameSound;
import zombie.audio.GameSoundClip;

/**
 * Bug fix 404: names that lead to no sound. Some places of the game ask for a sound no script defines, some scripts name an event that is not in the
 * sound banks (the events were moved or renamed). Once after the scripts are loaded, only what is missing is repaired: a name a script
 * defines (the game's after an update, a mod's) stays as it is, and so does an event the banks have. The game's files are not touched.
 */
public final class SoundNames {
   /** {name somebody asks for, the sound it is made like, its event (null: the same)}. */
   static final String[][] NAMES = {
      {"DrinkingFromHotTeaCup", "DrinkingFromMug", "Character/Survival/Drink/FromHotTeaCup"}, // ISDrinkFluidAction, the event is in the banks
      {"ToggleMicrowave", "ToggleStove", null}, // IsoStove.Toggle
      {"MailboxLargeTrasnferItem", "MailboxLargeTransferItem", null}, // four tiles, letters swapped
      {"PinballMachineAmbiance", "PinballMachineAmbience", null}, // two tiles
      {"CorpseDrop", "CorpseDropByArms", null}, // the corpse items
   };
   /** {sound, the event its script names, the event that is in the banks}. */
   static final String[][] EVENTS = {
      {"VoiceMalePainMoodle", "Character/Voice/Male/Moodles/SeverePain", "Character/Voice/Male/Pain/FromGlassCut"}, // no own recording ships; the quietest of the eight cries (-12 to -20 dB, the others -1 to -9)
      {"VoiceFemalePainMoodle", "Character/Voice/Female/Moodles/SeverePain", "Character/Voice/Female/Pain/FromGlassCut"},
      {"CardboardTransferItem", "Object/LargeContainers/Cardboard/TransferItem", "Object/LargeContainers/Cardboard/StoreItem"},
      {"CardboardLargeTransferItem", "Object/LargeContainers/CardboardLarge/TransferItem", "Object/LargeContainers/CardboardLarge/StoreItem"},
      {"AnimalVoiceMouseIdle", "Animals/Mouse/Voice/Idle", "Animal/Mouse/Voice/Idle"},
      {"AnimalThumpChainlinkFence", "Animal/Foley/Thump/ChainlinkFence", "Zombie/Thump/ChainlinkFence/Hit"},
      {"DryingRackLeatherCraft", "Character/Survival/Crafting/DryingRack/Leather/Craft", "Character/Survival/Crafting/Workstations/DryingRack/Leather/Craft"},
      {"DryingRackLeatherInsert", "Character/Survival/Crafting/DryingRack/Leather/Insert", "Character/Survival/Crafting/Workstations/DryingRack/Leather/Insert"},
      {"DryingRackLeatherRemove", "Character/Survival/Crafting/DryingRack/Leather/Remove", "Character/Survival/Crafting/Workstations/DryingRack/Leather/Remove"},
      {"DryingRackPlantsCraft", "Character/Survival/Crafting/DryingRack/Plants/Craft", "Character/Survival/Crafting/Workstations/DryingRack/Plants/Craft"},
      {"DryingRackPlantsInsert", "Character/Survival/Crafting/DryingRack/Plants/Insert", "Character/Survival/Crafting/Workstations/DryingRack/Plants/Insert"},
      {"DryingRackPlantsRemove", "Character/Survival/Crafting/DryingRack/Plants/Remove", "Character/Survival/Crafting/Workstations/DryingRack/Plants/Remove"},
      {"ChatDrawCard", "Meta/DrawCard", "Character/Survival/Playing/Cards/Draw"},
      {"ChatRollDice", "Meta/RollDice", "Character/Survival/Playing/Dice/Roll/Single"},
   };

   private SoundNames() {
   }

   /** Repairs what is missing; returns how many sounds that were. For the client, after GameSounds.ScriptsLoaded. */
   public static int repair() {
      int repaired = 0;
      for (String[] e : EVENTS) {
         if (GameSounds.isKnownSound(e[0])) {
            for (GameSoundClip clip : GameSounds.getSound(e[0]).clips) {
               if (clip.eventDescription == null && e[1].equals(clip.event) && point(clip, e[2])) {
                  repaired++;
               }
            }
         }
      }
      for (String[] n : NAMES) {
         if (GameSounds.isKnownSound(n[0]) || !GameSounds.isKnownSound(n[1])) {
            continue; // a mod has the name
         }
         GameSound like = GameSounds.getSound(n[1]);
         if (like.clips.isEmpty() || like.clips.get(0).event == null) {
            continue;
         }
         GameSound sound = new GameSound();
         sound.name = n[0];
         sound.category = like.category;
         sound.loop = like.loop;
         sound.is3d = like.is3d;
         sound.master = like.master;
         sound.maxInstancesPerEmitter = like.maxInstancesPerEmitter;
         sound.setUserVolume(like.getUserVolume());
         for (GameSoundClip from : like.clips) {
            GameSoundClip clip = new GameSoundClip(sound);
            clip.file = from.file;
            clip.volume = from.volume;
            clip.pitch = from.pitch;
            clip.distanceMin = from.distanceMin;
            clip.distanceMax = from.distanceMax;
            clip.reverbMaxRange = from.reverbMaxRange;
            clip.reverbFactor = from.reverbFactor;
            clip.priority = from.priority;
            clip.initFlags = from.initFlags;
            if (point(clip, n[2] == null ? from.event : n[2])) {
               sound.clips.add(clip);
            }
         }
         if (!sound.clips.isEmpty()) {
            GameSounds.addSound(sound);
            repaired++;
         }
      }
      Log.info("bugfix 404: " + repaired + " sounds without a recording have one");
      return repaired;
   }

   private static boolean point(GameSoundClip clip, String event) {
      FMODManager fmod = FMODManager.instance;
      if (event == null || fmod.getEventDescription("event:/" + event) == null) {
         return false;
      }
      clip.event = event;
      clip.eventDescription = fmod.getEventDescription("event:/" + event);
      clip.eventDescriptionMp = fmod.getEventDescription("event:/Remote/" + event);
      return true;
   }
}
