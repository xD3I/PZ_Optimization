package pzopt;

import java.util.ArrayList;
import zombie.characters.IsoGameCharacter;
import zombie.iso.IsoCell;
import zombie.iso.IsoLightSource;
import zombie.iso.IsoWorld;
import zombie.network.GameClient;
import zombie.network.GameServer;

/**
 * Burning characters share their lamps ({@code fireLampShare}, the fire side of the Minecraft-mods pass, 2026-12-11; off by
 * default, single player).
 *
 * <p>Stock gives every burning character its own lamp (radius 8, one colour) and, each time it steps onto another square,
 * takes that lamp away and adds a new one. Every removal and every addition makes the lighting engine relight a 17x17
 * square box, and at night each chunk texture under it is a strong lighting change that re-bakes at once (up to
 * lightingStrongBudget a frame). Thirty burning zombies in one knot are thirty lamps on a handful of squares.
 *
 * <p>{@code fireLampShare=1}: characters on the same square hold one lamp together. The engine combines lamps by the
 * largest value per colour channel, so the duplicates light nothing; the picture is stock's. {@code fireLampShare=N} (2-4):
 * a burning character keeps the lamp it has, or takes one that is there, while it is at most N - 1 squares away on the
 * same floor: its light stands up to N - 1 squares from it (the flame itself does not move), and most of the steps of a
 * walking one move no lamp.
 *
 * <p>Game thread only: burning characters are updated inline ({@code IsoZombie.pzoptBatchSafe}), and the caller falls back
 * to stock's own code off the game thread.
 */
public final class FireLamps {
   /** A lamp several characters hold; {@code users} 0 = taken off the cell. */
   public static final class Lamp extends IsoLightSource {
      int users;
      final IsoCell cell;

      Lamp(IsoCell cell, int x, int y, int z) {
         super(x, y, z, 0.61F, 0.175F, 0.0F, 8); // IsoGameCharacter.onFireLightSourceCheck's lamp
         this.cell = cell;
      }
   }

   private static final ArrayList<Lamp> lamps = new ArrayList<>();
   /** census: burning characters' lamps added to the cell, shared or stock's own (game thread). */
   public static long added;

   private FireLamps() {
   }

   public static boolean active() {
      return Config.FIRE_LAMP_SHARE > 0 && !GameClient.client && !GameServer.server && Overrides.enabled() && zombie.GameWindow.gameThread == Thread.currentThread();
   }

   /** Within {@code reach} squares (the larger of the two axes) on one floor. */
   static boolean near(int lx, int ly, int lz, int x, int y, int z, int reach) {
      return lz == z && Math.abs(lx - x) <= reach && Math.abs(ly - y) <= reach;
   }

   /**
    * The burning character {@code c} stands at x, y, z: the lamp it holds from here on (its own kept, one within reach, or a
    * new one). Replaces the second half of onFireLightSourceCheck.
    */
   public static void hold(IsoGameCharacter c, int x, int y, int z) {
      IsoCell cell = IsoWorld.instance.currentCell;
      IsoLightSource own = c.onFireLightSource;
      if (own != null && !(own instanceof Lamp)) { // stock's own lamp, from before the key applied
         cell.removeLamppost(own);
         own = null;
      }
      c.onFireLightSource = hold((Lamp)own, cell, x, y, z, Config.FIRE_LAMP_SHARE - 1);
   }

   /** The lamp for a character that holds {@code own} (null = none) and stands at x, y, z. {@code cell} null: the test's, no world. */
   static Lamp hold(Lamp own, IsoCell cell, int x, int y, int z, int reach) {
      if (own != null && own.users > 0 && own.cell == cell && near(own.x, own.y, own.z, x, y, z, reach)) {
         return own; // also when the lighting took it away (out of bounds): as stock, a new one comes with the next move
      }
      if (own != null) {
         release(own);
      }
      Lamp best = null;
      int bestD = Integer.MAX_VALUE;
      for (int i = lamps.size() - 1; i >= 0; i--) {
         Lamp l = lamps.get(i);
         if (l.cell != cell || l.users <= 0 || l.life == 0) { // another world's, or one the lighting took away
            lamps.remove(i);
            continue;
         }
         if (near(l.x, l.y, l.z, x, y, z, reach)) {
            int d = (l.x - x) * (l.x - x) + (l.y - y) * (l.y - y);
            if (d < bestD) {
               bestD = d;
               best = l;
            }
         }
      }
      if (best == null) {
         best = new Lamp(cell, x, y, z);
         if (cell != null) {
            cell.getLamppostPositions().add(best);
         }
         lamps.add(best);
         added++;
      }
      best.users++;
      return best;
   }

   static void release(Lamp l) {
      if (--l.users <= 0) {
         lamps.remove(l);
         if (l.cell != null) {
            l.cell.removeLamppost(l);
         }
      }
   }

   /** {@code c} lets go of its lamp; the last one to do so takes it off the cell. False: stock's own lamp (stock's code removes it). */
   public static boolean release(IsoGameCharacter c) {
      if (!(c.onFireLightSource instanceof Lamp l)) {
         return false;
      }
      c.onFireLightSource = null;
      release(l);
      return true;
   }

   /** The lamps held now (tests). */
   static ArrayList<Lamp> held() {
      return lamps;
   }
}
