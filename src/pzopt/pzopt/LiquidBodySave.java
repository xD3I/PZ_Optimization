package pzopt;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;
import zombie.characters.animals.IsoAnimal;
import zombie.inventory.InventoryItem;
import zombie.iso.IsoCell;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoMovingObject;
import zombie.iso.objects.IsoDeadBody;

/**
 * liquidPersist: the wet and the blood on bodies (pzopt.LiquidBody) over a save. The game gives them no number that lasts, so each is
 * found again by what it does save: a player by the name, a thing by its item id, an animal by its own, a zombie and a corpse by their
 * outfit's number at their place. A corpse's also waits here while its chunk is away. It dries meanwhile, and is forgotten when dry.
 * Game thread.
 */
final class LiquidBodySave {
   private LiquidBodySave() {
   }

   private static final int PLAYER = 0, ITEM = 1, ZOMBIE = 2, CORPSE = 3, ANIMAL = 4, GARMENT = 5;
   private static final int VERSION = -2; // in place of the count: with what each patch lies on (pzopt.LiquidWash)
   private static final double SEARCH = 20.0; // seconds after the world's start in which who walks is looked for

   private static final class Rec {
      int kind, id;
      float x, y, z;
      double hours;
      LiquidBody.State s;
      float[] seen; // a garment: the game's blood on each of its parts
   }

   static boolean bloody(float[] seen) {
      for (float v : seen) {
         if (v > 0F) {
            return true;
         }
      }
      return false;
   }

   private static final ArrayList<Rec> waiting = new ArrayList<>();
   private static final HashMap<Integer, Rec> items = new HashMap<>();
   private static double until, next;
   static long found;

   private static double hours() {
      return zombie.GameTime.getInstance().getWorldAgeHours();
   }

   static int outfit(IsoDeadBody b) {
      return b.pzoptOutfit();
   }

   private static int name(IsoPlayer p) {
      return p.getDescriptor() == null ? 0 : (p.getDescriptor().getForename() + " " + p.getDescriptor().getSurname()).hashCode();
   }

   private static Rec rec(int kind, int id, float x, float y, float z, LiquidBody.State s) {
      Rec r = new Rec();
      r.kind = kind;
      r.id = id;
      r.x = x;
      r.y = y;
      r.z = z;
      r.hours = hours();
      r.s = s;
      return r;
   }

   /** A corpse is no longer there: with its chunk (it waits), or carried off, burnt, risen. */
   static void gone(LiquidBody.Corpse d) {
      if (Liquid.keeps() && zombie.iso.IsoWorld.instance.currentCell != null
         && zombie.iso.IsoWorld.instance.currentCell.getGridSquare((int)Math.floor(d.x), (int)Math.floor(d.y), (int)Math.floor(d.z)) == null && waiting.size() < 2000) {
         waiting.add(rec(CORPSE, d.outfit, d.x, d.y, d.z, d.s));
      }
   }

   /** What has happened to it since; false: nothing is left. */
   private static boolean age(Rec r) {
      double s = Math.max(0.0, hours() - r.hours) * zombie.GameTime.getInstance().getMinutesPerDay() * 60.0 / 24.0;
      r.hours = hours();
      return dry(r.s, (float)Math.min(1e6, s));
   }

   static boolean dry(LiquidBody.State s, float seconds) {
      float dry = Math.max(1F, Config.LIQUID_DRY_S);
      s.soak = Math.max(0F, s.soak - seconds / 150F);
      int n = 0;
      for (int i = 0; i < s.n; i++) {
         float age = s.age[i] + seconds, amount = s.amount[i] - 0.5F / dry * Math.max(0F, Math.min(seconds, age - dry));
         if (amount < 0.03F) {
            continue;
         }
         LiquidBody.State.copy(s, i, s, n);
         s.age[n] = age;
         s.amount[n++] = amount;
      }
      s.n = n;
      if (s.under != null && !dry(s.under, seconds)) {
         s.under = null;
      }
      return n > 0 || s.soak > 0.004F || s.under != null;
   }

   static LiquidBody.State item(InventoryItem it) {
      Rec r = items.isEmpty() ? null : items.remove(it.getID());
      if (r == null || !age(r)) {
         return null;
      }
      found++;
      return r.s;
   }

   static void update(IsoCell cell, double time) {
      if (waiting.isEmpty() || time < next) {
         return;
      }
      next = time + 0.25;
      boolean walkers = false;
      for (int i = waiting.size() - 1; i >= 0; i--) {
         Rec r = waiting.get(i);
         if (r.kind != CORPSE) {
            if (time > until) {
               waiting.remove(i);
            } else {
               walkers = true;
            }
            continue;
         }
         IsoGridSquare s = cell.getGridSquare((int)Math.floor(r.x), (int)Math.floor(r.y), (int)Math.floor(r.z));
         if (s == null) {
            continue;
         }
         IsoDeadBody b = null;
         for (int k = 0; b == null && k < s.getStaticMovingObjects().size(); k++) {
            if (s.getStaticMovingObjects().get(k) instanceof IsoDeadBody q && q.pzoptLiquid == null && outfit(q) == r.id && Math.abs(q.getX() - r.x) + Math.abs(q.getY() - r.y) < 0.6F) {
               b = q;
            }
         }
         if (b != null || age(r) == false || s.getChunk() != null && s.getChunk().loaded && time > until) { // (its square is there and it is not: gone)
            waiting.remove(i);
            if (b != null && age(r)) {
               LiquidBody.lay(r.s, b);
               found++;
            }
         }
      }
      if (!walkers) {
         return;
      }
      for (int i = 0; i < IsoPlayer.numPlayers; i++) {
         IsoPlayer p = IsoPlayer.players[i];
         if (p != null) {
            wear(p, PLAYER, name(p));
         }
      }
      for (IsoMovingObject o : cell.getObjectList()) {
         if (o instanceof IsoAnimal a) {
            wear(a, ANIMAL, a.getAnimalID());
         } else if (o instanceof IsoZombie z) {
            wear(z, ZOMBIE, z.getPersistentOutfitID());
         }
      }
   }

   private static void wear(IsoGameCharacter c, int kind, int id) {
      if (c.pzoptLiquid != null) {
         return;
      }
      Rec best = null;
      float near = 2.5F;
      for (Rec r : waiting) {
         float d = kind == PLAYER || kind == ANIMAL ? 0F : Math.abs(c.getX() - r.x) + Math.abs(c.getY() - r.y) + 3F * Math.abs(c.getZ() - r.z);
         if (r.kind == kind && r.id == id && d < near) {
            near = d;
            best = r;
         }
      }
      if (best == null) {
         return;
      }
      waiting.remove(best);
      if (age(best)) {
         c.pzoptLiquid = best.s;
         LiquidBody.wet.add(c);
         found++;
      }
   }

   static byte[] save() {
      ArrayList<Rec> all = new ArrayList<>();
      for (IsoGameCharacter c : LiquidBody.wet) {
         if (c.pzoptLiquid instanceof LiquidBody.State s) {
            if (c instanceof IsoPlayer p) {
               all.add(rec(PLAYER, name(p), c.getX(), c.getY(), c.getZ(), s));
            } else if (c instanceof IsoAnimal a) {
               all.add(rec(ANIMAL, a.getAnimalID(), c.getX(), c.getY(), c.getZ(), s));
            } else if (c instanceof IsoZombie z) {
               all.add(rec(ZOMBIE, z.getPersistentOutfitID(), c.getX(), c.getY(), c.getZ(), s));
            }
         }
      }
      for (LiquidBody.Corpse d : LiquidBody.dead) {
         all.add(rec(CORPSE, d.outfit, d.x, d.y, d.z, d.s));
      }
      LiquidBody.ITEMS.forEach((it, s) -> {
         if (it != null && (s.n > 0 || s.soak > 0.004F)) {
            all.add(rec(ITEM, it.getID(), 0F, 0F, 0F, s));
         }
      });
      LiquidWash.COATS.forEach((id, c) -> {
         Rec r = rec(GARMENT, id, 0F, 0F, 0F, c.s);
         r.seen = c.seen;
         all.add(r);
      });
      waiting.removeIf(r -> !age(r));
      items.values().removeIf(r -> !age(r));
      all.addAll(waiting);
      all.addAll(items.values());
      if (all.isEmpty()) {
         return null;
      }
      ByteArrayOutputStream o = new ByteArrayOutputStream();
      try (DataOutputStream out = new DataOutputStream(o)) {
         out.writeInt(VERSION);
         out.writeInt(all.size());
         for (Rec r : all) {
            out.writeByte(r.kind);
            out.writeInt(r.id);
            out.writeFloat(r.x);
            out.writeFloat(r.y);
            out.writeFloat(r.z);
            out.writeDouble(r.hours);
            write(out, r.s);
            for (int i = 0; r.kind == GARMENT && i < LiquidWash.PARTS; i++) {
               out.writeFloat(r.seen[i]);
            }
         }
      } catch (IOException e) {
         throw new IllegalStateException(e);
      }
      return o.toByteArray();
   }

   static void load(byte[] was, double time) {
      waiting.clear();
      items.clear();
      until = time + SEARCH;
      next = 0.0;
      if (was == null) {
         return;
      }
      try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(was))) {
         int head = in.readInt();
         boolean on = head == VERSION;
         for (int n = on ? in.readInt() : head; n > 0; n--) {
            Rec r = new Rec();
            r.kind = in.readByte();
            r.id = in.readInt();
            r.x = in.readFloat();
            r.y = in.readFloat();
            r.z = in.readFloat();
            r.hours = in.readDouble();
            r.s = read(in, on);
            if (r.kind == GARMENT) {
               LiquidWash.Coat c = new LiquidWash.Coat();
               c.s = r.s;
               for (int i = 0; i < LiquidWash.PARTS; i++) {
                  c.seen[i] = in.readFloat();
               }
               if (age(r)) {
                  LiquidWash.COATS.put(r.id, c);
                  found++;
               }
            } else if (r.kind == ITEM) {
               items.put(r.id, r);
            } else {
               waiting.add(r);
            }
         }
      } catch (IOException | RuntimeException e) {
         Log.warn("liquid: what was on the bodies of this save is not readable: " + e);
      }
   }

   static void write(DataOutputStream out, LiquidBody.State s) throws IOException {
      out.writeFloat(s.soak);
      out.writeFloat(s.scale);
      out.writeFloat(s.level);
      out.writeByte(s.n);
      for (int i = 0; i < s.n; i++) {
         for (int k = 0; k < 3; k++) {
            out.writeFloat(s.at[i * 3 + k]);
            out.writeFloat(s.run[i * 3 + k]);
         }
         for (int k = 0; k < 4; k++) {
            out.writeFloat(s.out3[i * 4 + k]);
         }
         out.writeFloat(s.r[i]);
         out.writeFloat(s.amount[i]);
         out.writeFloat(s.age[i]);
         out.writeInt(s.bone[i]);
         out.writeInt(s.on[i]);
         out.writeByte(s.part[i]);
      }
      out.writeBoolean(s.under != null);
      if (s.under != null) {
         write(out, s.under);
      }
   }

   /** {@code on}: with what each patch lies on; without (saves of 2026-12-23's first release) it is found out. */
   static LiquidBody.State read(DataInputStream in, boolean on) throws IOException {
      LiquidBody.State s = new LiquidBody.State();
      s.soak = in.readFloat();
      s.scale = in.readFloat();
      s.level = in.readFloat();
      int n = in.readByte();
      if (n < 0 || n > LiquidBody.PATCHES) {
         throw new IOException("patches " + n);
      }
      s.n = n;
      for (int i = 0; i < n; i++) {
         for (int k = 0; k < 3; k++) {
            s.at[i * 3 + k] = in.readFloat();
            s.run[i * 3 + k] = in.readFloat();
         }
         for (int k = 0; k < 4; k++) {
            s.out3[i * 4 + k] = in.readFloat();
         }
         s.r[i] = in.readFloat();
         s.amount[i] = in.readFloat();
         s.age[i] = in.readFloat();
         s.bone[i] = in.readInt();
         s.on[i] = on ? in.readInt() : LiquidWash.UNKNOWN;
         s.part[i] = on ? in.readByte() : LiquidWash.UNKNOWN;
      }
      s.under = on && in.readBoolean() ? read(in, true) : null;
      return s;
   }
}
