package pzopt;

import fmod.fmod.EmitterType;
import fmod.fmod.FMODSoundEmitter;
import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;
import zombie.characters.animals.IsoAnimal;
import zombie.core.properties.PropertyContainer;
import zombie.iso.IsoCell;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoMovingObject;
import zombie.iso.IsoObject;
import zombie.iso.IsoWorld;
import zombie.iso.SpriteDetails.IsoFlagType;
import zombie.iso.objects.IsoCurtain;
import zombie.iso.objects.IsoDoor;
import zombie.iso.objects.IsoThumpable;
import zombie.iso.objects.IsoWindow;

/**
 * Where a sound of a fixed object is (bug fixes 407 and 408).
 *
 * The game plays a door, a window or a falling tree on the emitter of the character who does it, so the sound sits at the
 * character and moves along. The call names the object for most of them (the emitter stores it as the sound's parent and never
 * reads it); for the others {@link #next} names it. The sound stays on the character's emitter, so its handle, its limits, its
 * parameters and what multiplayer sends are unchanged: only the point given to FMOD is the object's.
 *
 * A wall, door or window belongs to the square on one side only. The game asks whether the listener can see the square of the
 * sound, so the same door was clear from that side and fully muffled from the other. {@link #occlusion()} takes the better of the
 * two squares beside it.
 */
public final class SoundPlace {
   public static final boolean ON = BugFixes.SOUND_AT_OBJECT || BugFixes.WALL_OCCLUSION;

   /** The side of its square an object stands on. */
   static final int NONE = 0, N = 1, W = 2, S = 3, E = 4;
   /** What is known of a square: not there, not seen, seen. */
   static final int GONE = -1, HIDDEN = 0, SEEN = 1;

   public final float x;
   public final float y;
   public final float z;
   /** The sound is played at x, y, z; false: at its emitter (a world emitter already stands there). */
   public final boolean moves;
   final int squareX;
   final int squareY;
   final int squareZ;
   final int side;
   /** The occlusion last given to FMOD; NaN: set it anew. */
   public float setOcclusion = Float.NaN;

   private static IsoObject next;
   private static volatile Thread nextBy;

   SoundPlace(float x, float y, int z, int side, boolean moves) {
      this.x = x;
      this.y = y;
      this.z = z;
      this.side = side;
      this.moves = moves;
      // the square the object belongs to: a south or east edge has the coordinate of the square behind it
      this.squareX = (int) Math.floor(side == E ? x - 0.5F : x);
      this.squareY = (int) Math.floor(side == S ? y - 0.5F : y);
      this.squareZ = z;
   }

   /** The sounds this thread starts until {@link #done} belong to this object (for calls that cannot name it). */
   public static void next(IsoObject object) {
      if (ON) {
         next = object;
         nextBy = Thread.currentThread();
      }
   }

   public static void done() {
      if (ON) {
         nextBy = null;
         next = null;
      }
   }

   /** The place of a sound that starts, null = at its emitter as in the game. */
   public static SoundPlace of(FMODSoundEmitter emitter, String sound, IsoObject parent) {
      if (parent == null && nextBy == Thread.currentThread()) {
         parent = next;
      }
      if (emitter.parent instanceof IsoGameCharacter) {
         return parent == null || parent instanceof IsoMovingObject || parent.getSquare() == null ? null : at(parent, BugFixes.SOUND_AT_OBJECT);
      }
      if (BugFixes.WALL_OCCLUSION && parent == null && emitter.parent == null && ofWall(sound)) {
         return beside(emitter.x, emitter.y, emitter.z);
      }
      return null;
   }

   /** The game's sounds of doors, windows and barricades that are played on a square, not on an object. */
   static boolean ofWall(String sound) {
      return sound != null && (sound.equals("SmashWindow") || sound.startsWith("HitBarricade") || sound.startsWith("BreakBarricade")
         || sound.endsWith("DoorBreak"));
   }

   /** The door or window on this square, for a sound that plays in the square's middle. */
   private static SoundPlace beside(float x, float y, float z) {
      IsoGridSquare square = IsoWorld.instance.currentCell == null ? null : IsoWorld.instance.currentCell.getGridSquare(x, y, z);
      if (square == null) {
         return null;
      }
      for (int i = 0; i < square.getSpecialObjects().size(); i++) {
         IsoObject object = square.getSpecialObjects().get(i);
         if (object instanceof IsoDoor || object instanceof IsoWindow || object instanceof IsoThumpable) {
            int side = side(object);
            if (side != NONE) {
               return point(square.x, square.y, square.z, side, false);
            }
         }
      }
      return null;
   }

   static SoundPlace at(IsoObject object, boolean moves) {
      IsoGridSquare square = object.getSquare();
      int side = side(object);
      IsoObject first = null;
      IsoObject last = null;
      if (object instanceof IsoDoor || object instanceof IsoThumpable) { // the middle of a garage door, of a gate's two hinges
         if (IsoDoor.getGarageDoorIndex(object) != -1) {
            first = IsoDoor.getGarageDoorFirst(object);
            last = first;
            IsoObject part = IsoDoor.getGarageDoorNext(first);
            for (int i = 0; part != null && i < 16; i++) {
               last = part;
               part = IsoDoor.getGarageDoorNext(part);
            }
         } else if (IsoDoor.getDoubleDoorIndex(object) != -1) {
            first = IsoDoor.getDoubleDoorObject(object, 1);
            last = IsoDoor.getDoubleDoorObject(object, 4);
         }
      }
      if (first != null && last != null && first != last && first.getSquare() != null && last.getSquare() != null) {
         return between(first.getSquare().x, first.getSquare().y, last.getSquare().x, last.getSquare().y, square.z, side, moves);
      }
      return point(square.x, square.y, square.z, side, moves);
   }

   static SoundPlace point(int x, int y, int z, int side, boolean moves) {
      return between(x, y, x, y, z, side, moves);
   }

   /** The middle of a row of squares, on the given side of them. */
   static SoundPlace between(int x1, int y1, int x2, int y2, int z, int side, boolean moves) {
      float x = (x1 + x2) / 2.0F + 0.5F;
      float y = (y1 + y2) / 2.0F + 0.5F;
      return new SoundPlace(side == W ? x - 0.5F : side == E ? x + 0.5F : x, side == N ? y - 0.5F : side == S ? y + 0.5F : y, z, side, moves);
   }

   /** The side of its square a door, window, curtain, wall or fence stands on; NONE for everything else. */
   static int side(IsoObject object) {
      if (object instanceof IsoDoor door) {
         return door.north ? N : W;
      }
      if (object instanceof IsoWindow window) {
         return window.isNorth() ? N : W;
      }
      if (object instanceof IsoCurtain curtain) {
         return switch (curtain.getType()) {
            case curtainN -> N;
            case curtainS -> S;
            case curtainW -> W;
            case curtainE -> E;
            default -> NONE;
         };
      }
      if (object instanceof IsoThumpable thumpable && (thumpable.isDoor() || thumpable.isWindow())) {
         return thumpable.north ? N : W;
      }
      PropertyContainer props = object.getProperties();
      if (props == null) {
         return NONE;
      }
      boolean north = props.has(IsoFlagType.collideN);
      boolean west = props.has(IsoFlagType.collideW);
      return north == west ? NONE : north ? N : W;
   }

   /** The game's occlusion value (0 clear, 1 muffled) for this place: the best of all players. */
   public float occlusion() {
      float value = 1.0F;
      for (int i = 0; i < IsoPlayer.numPlayers && i < 4; i++) {
         IsoPlayer player = IsoPlayer.players[i];
         if (player != null) {
            IsoGridSquare at = player.getCurrentSquare();
            int index = i;
            value = Math.min(value, at == null ? 0.0F : this.occlusion(at.getRoom() == null, (x, y, z) -> state(index, x, y, z)));
         }
      }
      return value;
   }

   private static int state(int playerIndex, int x, int y, int z) {
      IsoCell cell = IsoWorld.instance.currentCell;
      IsoGridSquare square = cell == null ? null : cell.getGridSquare(x, y, z);
      return square == null ? GONE : square.isCouldSee(playerIndex) ? SEEN : HIDDEN;
   }

   interface Squares {
      int at(int x, int y, int z);
   }

   /**
    * Clear when the listener can see a square on either side. A square that is not loaded decides nothing; with none loaded the
    * sound is clear, as in the game. Beside an upper floor's outer wall there is only air, no square: a listener outdoors then
    * hears it clear if he can see the ground (or the roof) below that air.
    */
   float occlusion(boolean listenerOutdoors, Squares squares) {
      int own = squares.at(this.squareX, this.squareY, this.squareZ);
      if (own == SEEN) {
         return 0.0F;
      }
      int other = GONE;
      if (this.side != NONE) {
         int x = this.squareX + (this.side == W ? -1 : this.side == E ? 1 : 0);
         int y = this.squareY + (this.side == N ? -1 : this.side == S ? 1 : 0);
         other = squares.at(x, y, this.squareZ);
         for (int z = this.squareZ - 1; other == GONE && listenerOutdoors && z >= 0 && z >= this.squareZ - 8; z--) {
            other = squares.at(x, y, z);
         }
      }
      return other == SEEN || own == GONE && other == GONE ? 0.0F : 1.0F;
   }

   /**
    * How far above its z a sound really is, in storeys: a voice comes from the head, steps from the feet, a door from its
    * middle. NOT for FMOD's own position: the game's events fade a sound by the angle above or below the listener (a shout 1.5
    * units above the listener's point is 13 dB quieter at one square and silent at none), so the stock mix needs listener and
    * sources at floor height. It is for an engine that places sounds itself (rays, head-related filters).
    */
   public static float lift(FMODSoundEmitter emitter, boolean voice, SoundPlace place) {
      if (place != null) {
         return place.side == NONE ? 0.2F : 0.4F;
      }
      if (!(emitter.parent instanceof IsoGameCharacter character)) {
         return 0.0F;
      }
      if (emitter.emitterType == EmitterType.Footstep) {
         return 0.0F;
      }
      float head = head(character);
      return voice || emitter.emitterType == EmitterType.Voice ? head : head * 0.6F;
   }

   /** The height of a character's head in storeys (a storey is about 3 squares high): 0.5 standing. */
   public static float head(IsoGameCharacter character) {
      if (character instanceof IsoAnimal animal) {
         return Math.max(0.05F, Math.min(0.5F, 0.35F * animal.getAnimalSize()));
      }
      if (character instanceof IsoZombie zombie && zombie.isCrawling() || character.isOnFloor() || character.isKnockedDown() || character.isDead()) {
         return 0.1F;
      }
      if (character.isSitOnGround()) {
         return 0.25F;
      }
      if (character.isSittingOnFurniture() || character.getVehicle() != null) {
         return 0.4F;
      }
      return character.isSneaking() ? 0.35F : 0.5F;
   }

   /** Whether an event is a voice, by its path in the banks ("Character/Voice/Male/Cough", "Zombie/Voice/MaleA"). */
   public static boolean isVoice(String event) {
      return event != null && event.contains("/Voice/");
   }
}
