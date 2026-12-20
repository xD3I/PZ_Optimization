package pzopt;

import fmod.fmod.FMODManager;
import fmod.fmod.FMODSoundEmitter;
import java.nio.ByteBuffer;
import zombie.SoundManager;
import zombie.characters.IsoPlayer;
import zombie.core.Core;
import zombie.iso.Alarm;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.IsoWorld;
import zombie.iso.SpriteDetails.IsoFlagType;
import zombie.network.GameServer;

/**
 * Bug fix 409: a house alarm with its own sound. The game's Alarm keeps the FMOD event in a static field, so two alarms move one
 * sound about and the first that ends stops it. Everything else (the time it lasts, what zombies hear, the save) is the game's
 * Alarm. The sound goes through an FMODSoundEmitter like every other sound, so that what is hooked in there sees it, and it stands
 * in the middle of the house's room, not at the corner of a square.
 */
public final class HouseAlarm extends Alarm {
   private int x;
   private int y;
   private FMODSoundEmitter emitter;
   private long sound;
   private float muffling = Float.NaN;

   private HouseAlarm(int x, int y) {
      super(x, y);
      this.x = x;
      this.y = y;
   }

   public static Alarm create(int x, int y) {
      return BugFixes.ALARM_INSTANCES ? new HouseAlarm(x, y) : new Alarm(x, y);
   }

   @Override
   public void update() {
      super.update();
      if (this.finished) {
         this.silence();
      }
   }

   @Override
   protected void updateSound() {
      if (GameServer.server || Core.soundDisabled || this.finished || FMODManager.instance.getNumListeners() == 0) {
         return;
      }
      if (this.emitter == null) {
         this.emitter = new FMODSoundEmitter();
         this.emitter.setPos(this.x + 0.5F, this.y + 0.5F, 0.0F);
      }
      if (!this.emitter.isPlaying(this.sound)) {
         this.sound = this.emitter.playSoundImpl("HouseAlarm", (IsoObject) null);
         this.muffling = Float.NaN;
      }
      float now = Sound3D.on() ? 0.0F : this.muffling();
      if (now != this.muffling) {
         this.muffling = now;
         this.emitter.setParameterValueByName(this.sound, "Occlusion", now);
      }
      this.emitter.tick();
   }

   /** The game's own rule, for every player instead of for a single one: 0.2 indoors, 0 outdoors and in the house that rings. */
   private float muffling() {
      float value = 0.2F;
      IsoGridSquare here = null;
      for (int i = 0; i < IsoPlayer.numPlayers && value > 0.0F; i++) {
         IsoPlayer player = IsoPlayer.players[i];
         if (player == null) {
            continue;
         }
         IsoGridSquare square = player.getCurrentSquare();
         if (square == null || square.has(IsoFlagType.exterior)) {
            return 0.0F;
         }
         here = here != null ? here : IsoWorld.instance.getCell().getGridSquare(this.x, this.y, 0);
         if (here != null && here.getBuilding() == square.getBuilding()) {
            return 0.0F;
         }
      }
      return value;
   }

   private void silence() {
      if (this.emitter != null) {
         this.emitter.stopAll();
         SoundManager.instance.unregisterEmitter(this.emitter);
         this.emitter = null;
         this.sound = 0L;
      }
   }

   /** AmbientStreamManager.stop drops its alarms without stopping them. */
   public static void stopAll(Iterable<Alarm> alarms) {
      if (BugFixes.ALARM_INSTANCES) {
         for (Alarm alarm : alarms) {
            if (alarm instanceof HouseAlarm mine) {
               mine.silence();
            }
         }
      }
   }

   @Override
   public void load(ByteBuffer bb, int worldVersion) {
      int at = bb.position();
      this.x = bb.getInt();
      this.y = bb.getInt();
      bb.position(at);
      super.load(bb, worldVersion);
   }
}
