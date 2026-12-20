package pzopt;

import fmod.fmod.FMODSoundEmitter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import zombie.characters.IsoPlayer;
import zombie.iso.IsoCell;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.IsoWorld;
import zombie.iso.areas.IsoBuilding;
import zombie.iso.areas.IsoRoom;
import zombie.iso.objects.IsoDoor;

/**
 * Harness rig (flag {@code sound_scene=S}, S = seconds a place): the player stands in a room of the nearest house with several, and sounds play one after the
 * other at places one can check by ear: in the room, behind a shut door, behind the same door opened, in the next room, outside, upstairs. Starts again with
 * every turn of devSound3dAlternate, so both engines play the same. The log has the places and the times.
 */
final class SoundScene {
   private record Place(String what, String sound, float x, float y, float z, boolean open) {
   }

   private static float seconds;
   private static final List<Place> places = new ArrayList<>();
   private static IsoDoor door;
   private static FMODSoundEmitter emitter;
   private static int at = -1, turn = -1;
   private static long from, nextSound;

   private SoundScene() {
   }

   static void apply() {
      seconds = Float.parseFloat(HarnessFlags.get("sound_scene", "0").trim());
   }

   static boolean on() {
      return seconds > 0;
   }

   static void start(IsoPlayer p) {
      IsoCell cell = IsoWorld.instance.getCell();
      HashMap<IsoBuilding, ArrayList<IsoRoom>> houses = new HashMap<>();
      int px = (int) p.getX(), py = (int) p.getY(), reach = 45;
      for (int y = py - reach; y <= py + reach; y++) {
         for (int x = px - reach; x <= px + reach; x++) {
            IsoGridSquare sq = cell.getGridSquare(x, y, 0);
            IsoRoom r = sq == null ? null : sq.getRoom();
            if (r != null && sq.getBuilding() != null) {
               ArrayList<IsoRoom> l = houses.computeIfAbsent(sq.getBuilding(), b -> new ArrayList<>());
               if (!l.contains(r)) {
                  l.add(r);
               }
            }
         }
      }
      double best = -1;
      IsoRoom mine = null;
      IsoDoor way = null;
      IsoGridSquare beyond = null;
      for (ArrayList<IsoRoom> rooms : houses.values()) {
         if (rooms.size() < 4) {
            continue;
         }
         for (IsoRoom r : rooms) {
            if (r.getSquares().size() < 12 || r.getSquares().size() > 60) {
               continue;
            }
            for (IsoGridSquare sq : new ArrayList<>(r.getSquares())) {
               for (int k = 0; k < sq.getObjects().size(); k++) {
                  if (sq.getObjects().get(k) instanceof IsoDoor d) {
                     IsoGridSquare other = d.getOppositeSquare();
                     if (other != null && other.getRoom() != null && other.getRoom() != r) {
                        double score = 100 - Math.abs(r.getSquares().size() - 25) + 10 * Math.min(6, rooms.size()) - 0.5 * Math.hypot(sq.getX() - px, sq.getY() - py);
                        if (score > best) {
                           best = score;
                           mine = r;
                           way = d;
                           beyond = other;
                        }
                     }
                  }
               }
            }
         }
      }
      if (mine == null) {
         Log.warn("sound scene: no house with a door between two rooms within " + reach + " squares");
         seconds = 0;
         return;
      }
      door = way;
      float[] me = middle(mine), next = middle(beyond.getRoom());
      p.teleportTo(me[0], me[1], 0.0F);
      IsoGridSquare corner = mine.getSquares().get(0);
      for (IsoGridSquare sq : mine.getSquares()) {
         if (sq.DistToProper((int) me[0], (int) me[1]) > corner.DistToProper((int) me[0], (int) me[1])) {
            corner = sq;
         }
      }
      String voice = "MaleZombieVoiceA", hammer = "Hammering";
      places.add(new Place("IN THE ROOM", hammer, corner.getX() + 0.5F, corner.getY() + 0.5F, 0, false));
      places.add(new Place("BEHIND THE SHUT DOOR", hammer, beyond.getX() + 0.5F, beyond.getY() + 0.5F, 0, false));
      places.add(new Place("THE DOOR IS OPEN", hammer, beyond.getX() + 0.5F, beyond.getY() + 0.5F, 0, true));
      places.add(new Place("IN THE NEXT ROOM, DOOR OPEN", voice, next[0], next[1], 0, true));
      for (int d = 5; d < 25; d++) { // outside, up the screen first
         IsoGridSquare sq = cell.getGridSquare((int) me[0] - d * 7 / 10, (int) me[1] - d * 7 / 10, 0);
         if (sq != null && sq.getRoom() == null && sq.isOutside()) {
            places.add(new Place("OUTSIDE THE HOUSE", voice, sq.getX() - 0.5F, sq.getY() - 0.5F, 0, false));
            break;
         }
      }
      IsoGridSquare up = cell.getGridSquare((int) me[0], (int) me[1] - 1, 1);
      if (up != null && up.getRoom() != null) {
         places.add(new Place("UPSTAIRS", hammer, me[0], me[1] - 1, 1, false));
      }
      emitter = new FMODSoundEmitter();
      Log.info("sound scene: player at " + me[0] + "," + me[1] + " in " + mine.getName() + " (" + mine.getSquares().size() + " squares), door at " + door.getX() + "," + door.getY() + " to " + beyond.getRoom().getName()
            + ", " + places);
   }

   private static float[] middle(IsoRoom r) {
      float x = 0, y = 0;
      for (IsoGridSquare s : r.getSquares()) {
         x += s.getX() + 0.5F;
         y += s.getY() + 0.5F;
      }
      x /= r.getSquares().size();
      y /= r.getSquares().size();
      IsoGridSquare best = r.getSquares().get(0);
      for (IsoGridSquare s : r.getSquares()) {
         if (Math.hypot(s.getX() + 0.5F - x, s.getY() + 0.5F - y) < Math.hypot(best.getX() + 0.5F - x, best.getY() + 0.5F - y) && s.isFree(false)) {
            best = s;
         }
      }
      return new float[]{best.getX() + 0.5F, best.getY() + 0.5F};
   }

   static void tick(IsoPlayer p, long now) {
      if (places.isEmpty() || emitter == null) {
         return;
      }
      if (turn != Sound3D.turn()) {
         turn = Sound3D.turn();
         at = -1;
         from = 0;
      }
      if (from == 0 || now - from > (long) (seconds * 1e9)) {
         from = now;
         at = (at + 1) % places.size();
         Place q = places.get(at);
         if (door.IsOpen() != q.open) {
            door.setLockedByKey(false);
            door.ToggleDoorActual(p);
         }
         nextSound = now + 250_000_000L;
         Log.info("sound scene: " + q.what + " epoch_ms=" + System.currentTimeMillis() + (door.IsOpen() != q.open ? " (the door did not move)" : ""));
      }
      if (now >= nextSound && now - from < (long) ((seconds - 0.5F) * 1e9)) {
         Place q = places.get(at);
         emitter.stopAll();
         emitter.setPos(q.x, q.y, q.z);
         emitter.playSoundImpl(q.sound, (IsoObject) null);
         nextSound = now + (q.sound.equals("Hammering") ? 600_000_000L : 3_000_000_000L);
      }
      emitter.tick();
   }
}
