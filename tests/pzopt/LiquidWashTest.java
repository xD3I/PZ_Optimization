package pzopt;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.util.Map;

/** Washing (pzopt.LiquidWash): which body part a patch is on, whose it is, what goes with a garment, what washing takes, and that it does not come back from a save. */
public class LiquidWashTest {
   private static final int HAND = 0, FORE = 2, CHEST = 6, BELLY = 7, HEAD = 8, GROIN = 10, THIGH = 11, SHIN = 13, BACK = 17;
   private static final int SHIRT = 101, JACKET = 102, TROUSERS = 103, BAG = 104;
   private static final int TOP = 1 << 2 | 1 << 3 | 1 << 4 | 1 << 5 | 1 << CHEST | 1 << BELLY | 1 << BACK, LEGS = 1 << GROIN | 1 << 11 | 1 << 12 | 1 << 13 | 1 << 14;

   private static void patch(LiquidBody.State s, int on, int part, float amount) {
      int i = s.n++;
      s.on[i] = on;
      s.part[i] = part;
      s.amount[i] = amount;
      s.r[i] = 0.05F;
      s.bone[i] = part;
      s.at[i * 3] = part;
   }

   private static int count(LiquidBody.State s, int on, int part) {
      int n = 0;
      for (int i = 0; s != null && i < s.n; i++) {
         n += (on == LiquidWash.UNKNOWN || s.on[i] == on) && (part < 0 || s.part[i] == part) ? 1 : 0;
      }
      return n;
   }

   private static float[] blood(int... parts) {
      float[] b = new float[LiquidWash.PARTS];
      for (int p : parts) {
         b[p] = 0.4F;
      }
      return b;
   }

   public static void main(String[] args) throws Exception {
      Check.check(LiquidWash.part(0, 0.05F, false) == GROIN && LiquidWash.part(0, 0.3F, false) == BELLY && LiquidWash.part(0, 0.8F, false) == CHEST && LiquidWash.part(0, 0.8F, true) == BACK, "the trunk");
      Check.check(LiquidWash.part(1, 0.1F, false) == 9 && LiquidWash.part(1, 1.2F, true) == HEAD, "neck and head");
      Check.check(LiquidWash.part(2, 0.5F, false) == THIGH && LiquidWash.part(3, 0.5F, false) == SHIN && LiquidWash.part(3, 1F, false) == 15 && LiquidWash.part(5, 1F, false) == 16, "legs and feet");
      Check.check(LiquidWash.part(6, 0.5F, false) == 4 && LiquidWash.part(7, 0.5F, false) == FORE && LiquidWash.part(7, 1F, false) == HAND && LiquidWash.part(9, 1F, false) == 1, "arms and hands");

      int[] ids = {SHIRT, TROUSERS, JACKET}, covers = {TOP, LEGS, TOP};
      Check.check(LiquidWash.top(CHEST, ids, covers) == JACKET && LiquidWash.top(THIGH, ids, covers) == TROUSERS && LiquidWash.top(HAND, ids, covers) == LiquidWash.SKIN && LiquidWash.top(-1, ids, covers) == LiquidWash.SKIN, "the outermost garment");

      Check.check(LiquidWash.open(TOP | 1 << HEAD) == TOP && LiquidWash.open(1 << HEAD) == 1 << HEAD, "a hood leaves the face open, a balaclava does not");

      // hands and face washed: the jacket and the trousers keep theirs; part by part when the water runs out
      LiquidBody.State s = new LiquidBody.State();
      patch(s, LiquidWash.SKIN, HAND, 0.9F);
      patch(s, LiquidWash.SKIN, HEAD, 0.9F);
      patch(s, JACKET, CHEST, 0.9F);
      patch(s, JACKET, FORE, 0.9F);
      patch(s, TROUSERS, THIGH, 0.9F);
      float[] seen = blood(HAND, HEAD);
      Check.check(!LiquidWash.washed(s, LiquidWash.SKIN, seen, blood(HAND, HEAD)) && s.n == 5, "nothing washed, nothing gone");
      Check.check(LiquidWash.washed(s, LiquidWash.SKIN, seen, blood(HEAD)) && s.n == 4 && count(s, LiquidWash.SKIN, HAND) == 0 && count(s, LiquidWash.SKIN, HEAD) == 1, "the water ran out after the hands");
      Check.check(LiquidWash.washed(s, LiquidWash.SKIN, seen, blood()) && s.n == 3 && count(s, JACKET, -1) == 2 && count(s, TROUSERS, -1) == 1, "the body is clean, the clothes are not");

      // the washing machine takes it in steps
      float[] j = blood(CHEST, FORE), half = blood(CHEST, FORE);
      half[CHEST] = 0.2F;
      LiquidWash.washed(s, JACKET, j, half);
      Check.check(Math.abs(s.amount[at(s, JACKET, CHEST)] - 0.45F) < 1e-4F && Math.abs(s.amount[at(s, JACKET, FORE)] - 0.9F) < 1e-4F, "half of it");
      half = blood(CHEST, FORE, BELLY);
      LiquidWash.washed(s, JACKET, j, half);
      Check.check(Math.abs(s.amount[at(s, JACKET, CHEST)] - 0.45F) < 1e-4F, "more blood is no washing");

      // the jacket goes off with its blood, the shirt's is there below it
      patch(s, SHIRT, CHEST, 0.6F);
      patch(s, LiquidWash.SKIN, CHEST, 0.5F);
      LiquidWash.share(s, ids, covers, Map.of(JACKET, blood(CHEST, FORE)));
      Check.check(count(s, SHIRT, -1) == 0 && count(s, LiquidWash.SKIN, -1) == 0 && count(s.under, LiquidWash.SKIN, CHEST) == 1 && LiquidWash.COATS.get(SHIRT).s.n == 1, "below the jacket");
      int[] ids2 = {SHIRT, TROUSERS}, covers2 = {TOP, LEGS};
      LiquidWash.share(s, ids2, covers2, Map.of(JACKET, blood(CHEST, FORE)));
      Check.check(count(s, JACKET, -1) == 0 && count(s, SHIRT, CHEST) == 1 && count(s, TROUSERS, THIGH) == 1 && LiquidWash.COATS.get(JACKET).s.n == 2 && !LiquidWash.COATS.containsKey(SHIRT), "the jacket is off, the shirt shows");
      Check.check(LiquidWash.COATS.get(JACKET).seen[CHEST] == 0.4F, "what the game counted on it");

      // saved, loaded
      ByteArrayOutputStream o = new ByteArrayOutputStream();
      LiquidBodySave.write(new DataOutputStream(o), s);
      LiquidBody.State t = LiquidBodySave.read(new DataInputStream(new ByteArrayInputStream(o.toByteArray())), true);
      Check.check(t.n == s.n && count(t, SHIRT, CHEST) == 1 && count(t, TROUSERS, THIGH) == 1 && count(t.under, LiquidWash.SKIN, CHEST) == 1, "whose each patch is, and what is below, in a save");

      // washed while it is off (in a machine, also with the game saved in between), put on again: clean; not washed: as it was
      LiquidWash.share(t, ids, covers, Map.of());
      Check.check(count(t, JACKET, -1) == 2 && !LiquidWash.COATS.containsKey(JACKET) && LiquidWash.COATS.containsKey(SHIRT), "on again with its blood");
      LiquidWash.washed(t, JACKET, blood(CHEST, FORE), blood());
      Check.check(count(t, JACKET, -1) == 0 && count(t, TROUSERS, -1) == 1 && LiquidWash.COATS.get(SHIRT).s.n == 1, "washed: the jacket is clean, what lies on others stays");
      LiquidWash.washed(t, SHIRT, blood(CHEST), blood());
      Check.check(LiquidWash.COATS.get(SHIRT).s.n == 0, "the shirt is washed below the jacket");
      LiquidWash.washed(t, LiquidWash.SKIN, blood(CHEST), blood());
      Check.check(t.under.n == 0, "the skin below the clothes");

      // from a save without that
      LiquidBody.State old = new LiquidBody.State();
      patch(old, LiquidWash.UNKNOWN, CHEST, 0.9F);
      patch(old, LiquidWash.UNKNOWN, HAND, 0.9F);
      LiquidWash.share(old, new int[] {SHIRT, BAG}, new int[] {TOP, 1 << BACK}, Map.of());
      Check.check(old.n == 2 && count(old, SHIRT, CHEST) == 1 && count(old, LiquidWash.SKIN, HAND) == 1, "an older save's patches find what they lie on");

      // more than there is room for: the strongest are shown
      LiquidWash.COATS.clear();
      LiquidBody.State full = new LiquidBody.State();
      for (int i = 0; i < LiquidBody.PATCHES; i++) {
         patch(full, LiquidWash.SKIN, HAND, 0.5F);
      }
      LiquidWash.Coat g = new LiquidWash.Coat();
      for (int i = 0; i < 6; i++) {
         patch(g.s, JACKET, CHEST, 0.9F);
      }
      LiquidWash.COATS.put(JACKET, g);
      LiquidWash.share(full, new int[] {JACKET}, new int[] {TOP}, Map.of());
      Check.check(full.n == LiquidBody.PATCHES && count(full, JACKET, -1) == 6 && full.under.n == 6, "24 at once, the rest waits");

      // a patch on the chest reddens the chin: the washed face pushes it off, the hidden trousers and the hand's do not move
      LiquidBody.State f = new LiquidBody.State();
      patch(f, JACKET, CHEST, 0.9F);
      patch(f, TROUSERS, THIGH, 0.9F);
      patch(f, LiquidWash.SKIN, HAND, 0.9F);
      float[] ys = {0.72F, 0.35F, 0.6F};
      for (int i = 0; i < 3; i++) {
         f.at[i * 3] = i == 2 ? 0.5F : 0.02F;
         f.at[i * 3 + 1] = ys[i];
         f.at[i * 3 + 2] = 0.1F;
         f.out3[i * 4 + 2] = 1F;
         f.out3[i * 4 + 3] = 0.08F;
         f.r[i] = 0.1F;
      }
      f.run[1] = -0.1F;
      float[] face = {0F, 0.88F, 0.03F, 0F, 1.0F, 0.03F, 0.05F};
      LiquidWash.push(f, LiquidWash.SKIN, HEAD, face);
      float edge = f.at[1] + LiquidWash.REACH * f.r[0];
      Check.check(edge < 0.835F && f.r[0] > 0.05F && f.r[0] < 0.1F && f.at[1] < 0.72F && f.run[1] == -0.1F, "off the face: " + edge + " r " + f.r[0]);
      Check.check(f.r[1] == 0.1F && f.at[4] == 0.35F && f.r[2] == 0.1F, "far from it nothing moves");
      float r0 = f.r[0], y0 = f.at[1];
      LiquidWash.push(f, LiquidWash.SKIN, HEAD, face);
      Check.check(Math.abs(f.r[0] - r0) < 1e-4F && Math.abs(f.at[1] - y0) < 1e-3F, "washing again changes nothing");
      f.on[0] = LiquidWash.SKIN; // from the face down the jacket
      f.part[0] = HEAD;
      f.at[1] = 0.95F;
      f.run[1] = -0.3F;
      LiquidWash.push(f, JACKET, CHEST, new float[] {0F, 0.6F, 0.03F, 0F, 0.75F, 0.03F, 0.06F});
      Check.check(f.at[1] + f.run[1] > 0.8F && f.run[1] > -0.2F, "the run onto a washed jacket ends above it: " + f.at[1] + " " + f.run[1]);

      // a weapon
      LiquidBody.State w = new LiquidBody.State();
      patch(w, 0, 0, 0.8F);
      w.level = 0.5F;
      LiquidWash.level(w, 0.75F);
      Check.check(w.n == 1 && w.level == 0.75F, "bloodier");
      LiquidWash.level(w, -1F);
      Check.check(w.n == 1 && w.level == 0.75F, "a thing the game keeps no count of");
      LiquidWash.level(w, 0F);
      Check.check(w.n == 0 && w.level == 0F, "washed");
      System.out.println("LiquidWashTest ok");
   }

   private static int at(LiquidBody.State s, int on, int part) {
      for (int i = 0; i < s.n; i++) {
         if (s.on[i] == on && s.part[i] == part) {
            return i;
         }
      }
      throw new AssertionError(on + "/" + part);
   }
}
