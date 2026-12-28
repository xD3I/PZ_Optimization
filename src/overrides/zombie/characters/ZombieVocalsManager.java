package zombie.characters;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import zombie.audio.FMODParameterUtils;
import zombie.core.math.PZMath;
import zombie.debug.DebugOptions;
import zombie.debug.LineDrawer;
import zombie.network.GameServer;
import zombie.popman.ObjectPool;
import zombie.util.list.PZArrayUtil;

public final class ZombieVocalsManager {
   // pzopt: marker so the game log shows the loose class was loaded, not the jar's copy
   static {
      pzopt.Overrides.onClassLoadedQuiet("zombie.characters.ZombieVocalsManager");
   }

   public static final int SOUND_RANGE = 70;
   private static final long UPDATE_INTERVAL = 500L;
   public static final ZombieVocalsManager instance = new ZombieVocalsManager();
   private final Set<IsoZombie> added = new HashSet<>();
   private final ObjectPool<ZombieVocalsManager.ObjectWithDistance> objectPool = new ObjectPool<>(
      ZombieVocalsManager.ObjectWithDistance::new, "ZombieVocalsManager.objectPool"
   );
   private final List<ZombieVocalsManager.ObjectWithDistance> objects = new ArrayList<>();
   private final pzopt.ds.KeySort pzoptSort = pzopt.Ds.SORTS ? new pzopt.ds.KeySort() : null; // pzopt: dsSorts
   private final ZombieVocalsManager.Slot[] slots;
   private long updateMs;
   private final Comparator<ZombieVocalsManager.ObjectWithDistance> comp = new Comparator<ZombieVocalsManager.ObjectWithDistance>() {
      public int compare(ZombieVocalsManager.ObjectWithDistance a, ZombieVocalsManager.ObjectWithDistance b) {
         return Float.compare(a.distSq, b.distSq);
      }
   };

   public ZombieVocalsManager() {
      int numSlots = 20;
      this.slots = (ZombieVocalsManager.Slot[])PZArrayUtil.newInstance(ZombieVocalsManager.Slot.class, 20, ZombieVocalsManager.Slot::new);
   }

   private long pzoptCalmRound; // pzopt: calmZombies, the round whose calm zombies were added

   /** pzopt: calmZombies, once a round: the calm zombies that could be among the voices played. */
   public void pzoptCalmRound() { // pzopt
      if (this.pzoptCalmRound != this.pzoptRound) { // pzopt
         this.pzoptCalmRound = this.pzoptRound; // pzopt
         pzopt.Calm.vocals(this, this.slots.length); // pzopt
      } // pzopt
   } // pzopt

   private long pzoptRound = 1L; // pzopt: dsVocals, one a clear of the added set (the manager is a singleton)

   /** pzopt: dsVocals. {@code added.contains(chr)}, and the zombie is in afterwards. */
   private boolean pzoptAddedBefore(IsoZombie chr) { // pzopt
      if (!pzopt.Ds.VOCALS) { // pzopt
         return !this.added.add(chr); // pzopt
      } // pzopt
      long t = pzopt.Ds.COST ? pzopt.Ds.costBegin(pzopt.Ds.S_VOCALS) : 0L; // pzopt: devDsCost
      boolean on = pzopt.Ds.vocalsOn(); // pzopt
      boolean was; // pzopt
      if (on) { // pzopt
         was = chr.pzoptVocalStamp == this.pzoptRound; // pzopt
         chr.pzoptVocalStamp = this.pzoptRound; // pzopt
      } else { // pzopt
         was = this.added.contains(chr); // pzopt
         if (!was) this.added.add(chr); // pzopt
      } // pzopt
      if (pzopt.Ds.COST) pzopt.Ds.costEnd(pzopt.Ds.S_VOCALS, t); // pzopt
      if (pzopt.Ds.KEEP) { // pzopt
         if (on) { // pzopt
            boolean stock = !this.added.add(chr); // pzopt
            if (pzopt.Ds.CHECK) pzopt.Ds.check(pzopt.Ds.F_VOCALS, stock, was, "vocal added"); // pzopt
         } else { // pzopt
            chr.pzoptVocalStamp = this.pzoptRound; // pzopt
         } // pzopt
      } // pzopt
      return was; // pzopt
   } // pzopt

   public void addCharacter(IsoZombie chr) {
      if (!this.pzoptAddedBefore(chr)) { // pzopt: dsVocals
         ZombieVocalsManager.ObjectWithDistance owd = this.objectPool.alloc();
         owd.character = chr;
         this.objects.add(owd);
      }
   }

   public void update() {
      if (!GameServer.server) {
         long ms = System.currentTimeMillis();
         if (ms - this.updateMs >= 500L) {
            this.updateMs = ms;

            for (int i = 0; i < this.slots.length; i++) {
               this.slots[i].playing = false;
            }

            if (this.objects.isEmpty()) {
               this.stopNotPlaying();
            } else {
               for (int i = 0; i < this.objects.size(); i++) {
                  ZombieVocalsManager.ObjectWithDistance owd = this.objects.get(i);
                  IsoZombie chr = owd.character;
                  owd.distSq = FMODParameterUtils.getClosestListenerDistanceSquared(chr.getX(), chr.getY(), chr.getZ());
               }

               if (pzopt.Ds.sortsOn()) { // pzopt: dsSorts, only the nearest ones are played: those first, in order
                  int n = this.objects.size(); // pzopt
                  long[] keys = this.pzoptSort.keys(n); // pzopt
                  for (int i = 0; i < n; i++) { // pzopt
                     keys[i] = pzopt.ds.KeySort.ascending(this.objects.get(i).distSq, i); // pzopt
                  } // pzopt
                  ArrayList<ZombieVocalsManager.ObjectWithDistance> stock = pzopt.ds.KeySort.stock(this.objects, this.comp); // pzopt: devDsCheck
                  this.pzoptSort.first((ArrayList<ZombieVocalsManager.ObjectWithDistance>)this.objects, n, this.slots.length); // pzopt
                  pzopt.ds.KeySort.same(stock, this.objects, PZMath.min(this.slots.length, n), "vocals"); // pzopt
               } else // pzopt
               this.objects.sort(this.comp);
               int count = PZMath.min(this.slots.length, this.objects.size());

               for (int i = 0; i < count; i++) {
                  IsoZombie object = this.objects.get(i).character;
                  if (this.shouldPlay(object)) {
                     int j = this.getExistingSlot(object);
                     if (j != -1) {
                        this.slots[j].playSound(object); object.pzoptVocalSlot = j; // pzopt: dsVocals
                     }
                  }
               }

               for (int i = 0; i < count; i++) {
                  IsoZombie object = this.objects.get(i).character;
                  if (this.shouldPlay(object)) {
                     int j = this.getExistingSlot(object);
                     if (j == -1) {
                        j = this.getFreeSlot();
                        this.slots[j].playSound(object); object.pzoptVocalSlot = j; // pzopt: dsVocals
                     }
                  }
               }

               this.stopNotPlaying();
               this.postUpdate();
               this.added.clear();
               this.pzoptRound++; // pzopt: dsVocals

               for (int i = 0; i < this.objects.size(); i++) {
                  ZombieVocalsManager.ObjectWithDistance owd = this.objects.get(i);
                  owd.character = null;
               }

               this.objectPool.release(this.objects);
               this.objects.clear();
            }
         }
      }
   }

   boolean shouldPlay(IsoZombie chr) {
      return chr.getCurrentSquare() != null;
   }

   int getExistingSlot(IsoZombie chr) {
      if (pzopt.Ds.vocalsOn()) return this.pzoptSlotOf(chr); // pzopt: dsVocals
      for (int i = 0; i < this.slots.length; i++) {
         if (this.slots[i].character == chr) {
            return i;
         }
      }

      return -1;
   }

   private int pzoptSlotOf(IsoZombie chr) { // pzopt: the other half of the method above, which stays small enough to be inlined
      if (chr == null) { // pzopt: the stock walk finds a slot without a zombie
         for (int i = 0; i < this.slots.length; i++) if (this.slots[i].character == null) return i; // pzopt
         return -1; // pzopt
      } // pzopt
      { // pzopt: dsVocals, a slot gets its zombie in Slot.playSound, which notes the slot's number on the zombie
         int k = chr.pzoptVocalSlot; // pzopt
         int found = k >= 0 && k < this.slots.length && this.slots[k].character == chr ? k : -1; // pzopt
         if (pzopt.Ds.CHECK) { // pzopt
            int stock = -1; // pzopt
            for (int i = 0; i < this.slots.length && stock < 0; i++) if (this.slots[i].character == chr) stock = i; // pzopt
            pzopt.Ds.check(pzopt.Ds.F_VOCALS, stock == found, "vocal slot", stock, found); // pzopt
         } // pzopt
         return found; // pzopt
      } // pzopt
   } // pzopt

   int getFreeSlot() {
      for (int i = 0; i < this.slots.length; i++) {
         if (!this.slots[i].playing) {
            return i;
         }
      }

      return -1;
   }

   void stopNotPlaying() {
      for (int i = 0; i < this.slots.length; i++) {
         ZombieVocalsManager.Slot slot = this.slots[i];
         if (!slot.playing) {
            slot.stopPlaying();
            slot.character = null;
         }
      }
   }

   public void postUpdate() {
   }

   public void render() {
      if (DebugOptions.instance.zombieVocalsRender.getValue()) {
         for (int i = 0; i < this.slots.length; i++) {
            ZombieVocalsManager.Slot slot = this.slots[i];
            if (slot.playing) {
               IsoZombie chr = slot.character;
               LineDrawer.addRect(chr.getX() - 0.45F, chr.getY() - 0.45F, chr.getZ(), 0.9F, 0.9F, 0.0F, 0.0F, 1.0F);
            }
         }
      }
   }

   public static void Reset() {
      for (int i = 0; i < instance.slots.length; i++) {
         instance.slots[i].stopPlaying();
         instance.slots[i].character = null;
         instance.slots[i].playing = false;
      }

      for (int i = 0; i < instance.objects.size(); i++) {
         instance.objects.get(i).character = null;
      }

      instance.objectPool.releaseAll(instance.objects);
      instance.objects.clear();
      instance.added.clear();
      instance.pzoptRound++; // pzopt: dsVocals
   }

   static final class ObjectWithDistance {
      IsoZombie character;
      float distSq;
   }

   static final class Slot {
      IsoZombie character;
      boolean playing;

      void playSound(IsoZombie chr) {
         if (this.character != null && this.character != chr && this.character.vocalEvent != 0L) {
            this.character.getEmitter().stopSoundLocal(this.character.vocalEvent);
            this.character.vocalEvent = 0L;
         }

         this.character = chr;
         this.playing = true;
         pzopt.Calm.touch(chr); // pzopt: calmZombies, a zombie with a voice is a full one
         if (this.character.vocalEvent == 0L) {
            String soundName = chr.getVoiceSoundName();
            if (!chr.getFMODParameters().parameterList.contains(chr.parameterZombieState)) {
               chr.getFMODParameters().add(chr.parameterCharacterInside);
               chr.getFMODParameters().add(chr.parameterCharacterOnFire);
               chr.getFMODParameters().add(chr.parameterPlayerDistance);
               chr.getFMODParameters().add(chr.parameterZombieState);
               chr.parameterCharacterInside.update();
               chr.parameterCharacterOnFire.update();
               chr.parameterPlayerDistance.update();
               chr.parameterZombieState.update();
            }

            chr.vocalEvent = chr.getEmitter().playVocals(soundName);
         }
      }

      void stopPlaying() {
         if (this.character != null && this.character.vocalEvent != 0L) {
            this.character.getEmitter().stopSoundLocal(this.character.vocalEvent);
            this.character.vocalEvent = 0L;
         }
      }
   }
}
