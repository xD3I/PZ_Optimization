package pzopt;

import java.util.Locale;
import zombie.characters.CharacterStat;
import zombie.characters.IsoPlayer;
import zombie.inventory.InventoryItem;
import zombie.inventory.InventoryItemFactory;
import zombie.iso.IsoCell;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoWorld;
import zombie.iso.SpriteDetails.IsoObjectType;
import zombie.iso.objects.IsoDoor;
import zombie.iso.objects.IsoRadio;
import zombie.iso.sprite.IsoSprite;
import zombie.iso.sprite.IsoSpriteManager;

/**
 * Harness rig {@code sound_fix=true} (2026-12-19, the fixes of the stock sound bugs): one after the other, in seconds from the route start,
 * 0 to {@code sound_walk} (12) a radio with a programme stands where the route starts while the route leads away (bug 401: cut off at 16
 * squares), then four squares to the right of the player a wooden door is unlocked with its key and opened, closed, opened, closed, one
 * every 2.5 s (bugs 403, 407), then 10 s of full panic (bug 402). Every sound comes from the game's own calls. Run it with
 * {@code route=E:30 speed=2.5 hold=24} and {@code --record-audio game}; the lines {@code harness: sound fix} carry epoch_ms.
 */
final class SoundFixRig {
   private static long startNs;
   private static IsoRadio radio;
   private static IsoDoor door;
   private static float radioX, radioY;
   private static int second = -1;
   private static int doorStep;
   private static boolean panic;

   private SoundFixRig() {
   }

   static void routeStart(long nowNs) {
      startNs = HarnessFlags.get("sound_fix", "").isBlank() ? 0L : nowNs;
   }

   static void tick(IsoPlayer p, long nowNs) {
      if (startNs == 0L || p == null) {
         return;
      }
      double t = (nowNs - startNs) / 1e9;
      double walk = Double.parseDouble(HarnessFlags.get("sound_walk", "12").trim());
      if (t < walk) {
         radio(p, t);
         return;
      }
      if (radio != null) {
         radio.getDeviceData().setTurnedOnRaw(false);
         radio = null;
         door = door(p);
         say("radio off");
      }
      double d = t - walk - 1.5;
      if (door != null && doorStep < 4 && d > doorStep * 2.5) {
         door.ToggleDoor(p);
         say("door " + (doorStep == 0 ? "unlocked, " : "") + (door.isOpen() ? "open" : "closed") + String.format(Locale.ROOT, " player %.1f,%.1f", p.getX(), p.getY()));
         doorStep++;
      }
      if (d > 11.0) {
         if (!panic) {
            panic = true;
            say("panic");
         }
         p.getStats().set(CharacterStat.PANIC, 100.0F);
      }
   }

   private static void radio(IsoPlayer p, double t) {
      if (radio == null) {
         IsoCell cell = IsoWorld.instance.currentCell;
         IsoGridSquare sq = cell.getGridSquare(p.getX(), p.getY(), p.getZ());
         IsoSprite sprite = IsoSpriteManager.instance.namedMap.get("appliances_radio_01_0");
         if (sq == null || sprite == null) {
            say("no square or sprite for the radio");
            startNs = 0L;
            return;
         }
         radio = new IsoRadio(cell, sq, sprite);
         sq.AddSpecialObject(radio);
         radio.addToWorld();
         radioX = sq.x + 0.5F;
         radioY = sq.y + 0.5F;
         radio.getDeviceData().setIsBatteryPowered(true);
         radio.getDeviceData().setPower(1.0F);
         radio.getDeviceData().setDeviceVolumeRaw(1.0F);
         radio.getDeviceData().setTurnedOnRaw(true);
         say("radio on at " + sq.x + "," + sq.y);
      }
      if ((int)(t * 4.0) != second) {
         second = (int)(t * 4.0);
         radio.getDeviceData().doReceiveSignal(0);
         say(String.format(Locale.ROOT, "radio distance %.2f sounds %b", Math.hypot(p.getX() - radioX, p.getY() - radioY),
            radio.getDeviceData().getEmitter() != null && !radio.getDeviceData().getEmitter().isEmpty()));
      }
   }

   /** A wooden door in a north wall line, four squares to the right on the screen, locked, its key in the player's pocket. */
   private static IsoDoor door(IsoPlayer p) {
      IsoCell cell = IsoWorld.instance.currentCell;
      IsoSprite sprite = null;
      for (int i = 0; i < 64 && sprite == null; i++) {
         IsoSprite s = IsoSpriteManager.instance.namedMap.get("fixtures_doors_01_" + i);
         if (s != null && s.getType() == IsoObjectType.doorN) {
            sprite = s;
         }
      }
      IsoGridSquare sq = cell.getGridSquare(p.getX() + 3.0F, p.getY() - 3.0F, p.getZ());
      if (sq == null || sprite == null) {
         say("no square or sprite for the door");
         return null;
      }
      IsoDoor d = new IsoDoor(cell, sq, sprite, true);
      sq.AddSpecialObject(d);
      d.setKeyId(424242);
      d.setLocked(true);
      d.setLockedByKey(true);
      InventoryItem key = InventoryItemFactory.CreateItem("Base.Key1");
      if (key != null) {
         key.setKeyId(424242);
         p.getInventory().AddItem(key);
      }
      say("door " + sprite.getName() + " at " + sq.x + "," + sq.y + " key " + (key != null));
      return d;
   }

   private static void say(String what) {
      Log.info("harness: sound fix: " + what + " epoch_ms=" + System.currentTimeMillis());
   }
}
