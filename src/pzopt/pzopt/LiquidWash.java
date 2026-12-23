package pzopt;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.WeakHashMap;
import zombie.characterTextures.BloodBodyPartType;
import zombie.characterTextures.BloodClothingType;
import zombie.characters.CharacterTimedActions.BaseAction;
import zombie.characters.CharacterTimedActions.LuaTimedActionNew;
import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoPlayer;
import zombie.characters.WornItems.WornItems;
import zombie.characters.animals.IsoAnimal;
import zombie.core.skinnedmodel.animation.AnimationPlayer;
import zombie.core.skinnedmodel.population.ClothingItem;
import zombie.core.skinnedmodel.visual.HumanVisual;
import zombie.core.skinnedmodel.visual.IHumanVisual;
import zombie.inventory.InventoryItem;
import zombie.inventory.types.Clothing;
import zombie.inventory.types.HandWeapon;
import zombie.inventory.types.InventoryContainer;
import zombie.iso.IsoObject;

/**
 * liquidBodies: washing takes the liquid's blood (pzopt.LiquidBody) off a player's body, clothes, bags and weapons (2026-12-23).
 *
 * <p>Every way to wash there is (the game's timed actions, the washing machine, a mod's action, a server's packet) ends in the
 * game's own blood values: a number for each BloodBodyPartType on the skin and on each garment and bag, one for a weapon. So
 * these are watched ten times a second, and where one falls the patches on that part of that thing fall with it: to nothing at
 * 0, else by the same share. When the last of a thing's blood goes, all its patches go. Nothing else lowers them: rain, drying
 * and healing do not touch these numbers. What is not worn or held is compared with what was last seen on it when it is next.
 *
 * <p>For that each patch on a player belongs to what it fell on: the outermost garment over its body part, or the skin. It leaves
 * and comes back with the garment (COATS), and lies hidden while something is worn over it (State.under for the skin). In single
 * player a patch also puts the least blood the game can count (1/255) on its part where there was none: else the game would
 * not offer to wash what is plainly bloody.
 *
 * <p>While ISWashYourself / ISWashClothing runs its blood is wetted, runs and thins part by part in the action's order, and
 * drops fall from the hands. Game thread.
 */
final class LiquidWash {
   private LiquidWash() {
   }

   static final int PARTS = 18, SKIN = 0, UNKNOWN = -1; // BloodBodyPartType without MAX
   private static final int HAND_L = 0, HAND_R = 1, FORE_L = 2, FORE_R = 3, ARM_L = 4, ARM_R = 5, CHEST = 6, BELLY = 7, HEAD = 8, NECK = 9, GROIN = 10, THIGH_L = 11, THIGH_R = 12, SHIN_L = 13, SHIN_R = 14, FOOT_L = 15, FOOT_R = 16, BACK = 17;
   private static final float LEAST = 1.01F / 255F; // (the game keeps a byte)

   /** What lies on a garment that is off, or below another one, and the game's blood on each of its parts when it was last seen. */
   static final class Coat {
      LiquidBody.State s = new LiquidBody.State();
      float[] seen = new float[PARTS];
   }

   static final HashMap<Integer, Coat> COATS = new HashMap<>();

   /** What a player wears, innermost first, and the game's blood as last seen: on the skin, on each. */
   private static final class Dress {
      InventoryItem[] items = new InventoryItem[0];
      int[] ids = new int[0], covers = new int[0];
      float[][] seen = new float[0][];
      float[] skin = new float[PARTS];
      boolean stale = true; // nobody looked for a while: what is seen next is the start
   }

   private static final WeakHashMap<IsoGameCharacter, Dress> DRESS = new WeakHashMap<>();
   private static double next, nextDry;
   static long washes, drops;

   static String stats() {
      return "washes=" + washes + " wash drops=" + drops + " coats=" + COATS.size() + (frames > 0 ? String.format(java.util.Locale.ROOT, " wash us a frame=%.2f most=%.0f", spent / 1e3 / frames, longest / 1e3) : "");
   }

   static void clear() {
      COATS.clear();
      off();
      next = nextDry = 0.0;
   }

   /** The key is off: nobody watches. */
   static void off() {
      DRESS.clear();
   }

   // ----------------------------------------------------------------------------------------------- without the game's things

   /** The body part of a place on limb {@code limb} (LiquidBody.LIMBS), {@code t} along it (0..1; the head's beyond). */
   static int part(int limb, float t, boolean behind) {
      switch (limb) {
         case 0:
            return behind && t > 0.2F ? BACK : t < 0.12F ? GROIN : t < 0.5F ? BELLY : CHEST;
         case 1:
            return t < 0.35F ? NECK : HEAD;
         case 2:
            return THIGH_L;
         case 3:
            return t > 0.97F ? FOOT_L : SHIN_L;
         case 4:
            return THIGH_R;
         case 5:
            return t > 0.97F ? FOOT_R : SHIN_R;
         case 6:
            return ARM_L;
         case 7:
            return t > 0.95F ? HAND_L : FORE_L;
         case 8:
            return ARM_R;
         case 9:
            return t > 0.95F ? HAND_R : FORE_R;
         default:
            return UNKNOWN;
      }
   }

   /** The outermost of the garments (innermost first) that covers the part; SKIN: none. */
   static int top(int part, int[] ids, int[] covers) {
      for (int k = ids.length - 1; part >= 0 && k >= 0; k--) {
         if ((covers[k] >> part & 1) != 0) {
            return ids[k];
         }
      }
      return SKIN;
   }

   /** One patch taken out of its state. */
   private static final class Patch {
      final LiquidBody.State one = new LiquidBody.State();

      float weight() {
         return this.one.amount[0] * this.one.r[0];
      }
   }

   private static void drain(LiquidBody.State s, ArrayList<Patch> all) {
      for (int i = 0; s != null && i < s.n; i++) {
         Patch p = new Patch();
         LiquidBody.State.copy(s, i, p.one, 0);
         all.add(p);
      }
      if (s != null) {
         s.n = 0;
      }
   }

   private static void add(LiquidBody.State s, Patch p) {
      int k = s.n;
      if (k == LiquidBody.PATCHES) { // full: it takes the faintest one's place
         k = 0;
         for (int i = 1; i < s.n; i++) {
            k = s.amount[i] * s.r[i] < s.amount[k] * s.r[k] ? i : k;
         }
         if (s.amount[k] * s.r[k] > p.weight()) {
            return;
         }
      } else {
         s.n++;
      }
      LiquidBody.State.copy(p.one, 0, s, k);
   }

   private static LiquidBody.State store(LiquidBody.State s, int on, float[] seen) {
      if (on == SKIN) {
         return s.under == null ? s.under = new LiquidBody.State() : s.under;
      }
      Coat c = COATS.get(on);
      if (c == null) {
         COATS.put(on, c = new Coat());
         if (seen != null) {
            System.arraycopy(seen, 0, c.seen, 0, PARTS);
         }
      }
      return c.s;
   }

   /**
    * Somebody dressed or undressed: which patches lie open (in {@code s}), which are below a garment or gone with one. {@code ids}:
    * what is worn now, innermost first; {@code seenOf}: the game's blood on garments as last seen, for those that go.
    */
   static void share(LiquidBody.State s, int[] ids, int[] covers, java.util.Map<Integer, float[]> seenOf) {
      ArrayList<Patch> all = new ArrayList<>(), open = new ArrayList<>();
      drain(s, all);
      drain(s.under, all);
      for (int id : ids) {
         Coat c = COATS.get(id);
         drain(c == null ? null : c.s, all);
      }
      for (Patch p : all) {
         int part = p.one.part[0], on = p.one.on[0], top = top(part, ids, covers);
         if (on == UNKNOWN) {
            p.one.on[0] = on = top;
         }
         int at = -1, over = -1; // its garment, the outermost one
         for (int k = 0; k < ids.length; k++) {
            at = ids[k] == on ? k : at;
            over = ids[k] == top ? k : over;
         }
         if (on != SKIN && at < 0 || over > at) {
            add(store(s, on, seenOf.get(on)), p);
         } else {
            open.add(p);
         }
      }
      open.sort((a, b) -> Float.compare(b.weight(), a.weight()));
      for (int i = 0; i < open.size(); i++) {
         Patch p = open.get(i);
         add(i < LiquidBody.PATCHES ? s : store(s, p.one.on[0], seenOf.get(p.one.on[0])), p);
      }
      if (s.under != null && s.under.n == 0) {
         s.under = null;
      }
      COATS.values().removeIf(c -> c.s.n == 0);
   }

   /** The patches on one part ({@code part} < 0: all) of one thing, {@code keep} of them left. */
   static void rinse(LiquidBody.State s, int on, int part, float keep) {
      for (int i = 0; s != null && i < s.n; i++) {
         if ((on == UNKNOWN || s.on[i] == on) && (part < 0 || s.part[i] == part)) {
            s.amount[i] *= keep;
            if (keep <= 0F) {
               s.remove(i--);
            }
         }
      }
   }

   /**
    * The game's blood on the skin or a garment, before and now: where it fell its patches fall as much, and with its last blood
    * all of them go. {@code seen} becomes {@code now}. True: something was washed.
    */
   static boolean washed(LiquidBody.State s, int on, float[] seen, float[] now) {
      boolean fell = false, left = false;
      java.util.Arrays.fill(CLEAN, false);
      LiquidBody.State hidden = on == SKIN ? s.under : COATS.get(on) instanceof Coat c ? c.s : null;
      for (int i = 0; i < PARTS; i++) {
         if (now[i] < seen[i] - 0.0005F) {
            fell = true;
            float keep = now[i] <= 0F ? 0F : now[i] / seen[i];
            rinse(s, on, i, keep);
            rinse(hidden, on, i, keep);
            CLEAN[i] = keep <= 0F;
         }
         left |= now[i] > 0F;
         seen[i] = now[i];
      }
      if (fell && !left) {
         java.util.Arrays.fill(CLEAN, true);
         rinse(s, on, -1, 0F);
         rinse(hidden, on, -1, 0F);
      }
      return fell;
   }

   /** What is held, the game's blood on it now ({@code now} < 0: it keeps no count). */
   static void level(LiquidBody.State g, float now) {
      if (now >= 0F) {
         if (now < g.level - 0.0005F) {
            rinse(g, UNKNOWN, -1, now <= 0F ? 0F : now / g.level);
            washes++;
         }
         g.level = now;
      }
   }

   // ----------------------------------------------------------------------------------------------------- the game's things

   private static boolean who(IsoGameCharacter c) {
      return c instanceof IsoPlayer && !(c instanceof IsoAnimal);
   }

   private static boolean here(IsoGameCharacter c) {
      for (int i = 0; i < IsoPlayer.numPlayers; i++) {
         if (IsoPlayer.players[i] == c) {
            return true;
         }
      }
      return false;
   }

   private static int id(InventoryItem it) {
      int id = it.getID();
      return id == SKIN || id == UNKNOWN ? 0x5EED : id;
   }

   private static final ArrayList<BloodBodyPartType> LIST = new ArrayList<>();

   private static int parts(InventoryItem it) {
      int bits = 0;
      if (it != null && it.getBloodClothingType() != null) {
         LIST.clear();
         BloodClothingType.getCoveredParts(it.getBloodClothingType(), LIST);
         for (int i = 0; i < LIST.size(); i++) {
            bits |= LIST.get(i).index() < PARTS ? 1 << LIST.get(i).index() : 0;
         }
      }
      return bits;
   }

   /**
    * The body parts a worn thing takes the blood of: a hat or glasses, a mesh of its own on a bone, show none (LiquidBody.put). A hood
    * (what covers the chest as well as the head) leaves the face open: the head stays skin.
    */
   private static int covers(InventoryItem it) {
      ClothingItem c = it == null ? null : it.getClothingItem();
      return c == null || c.isStatic || c.attachBone != null && !c.attachBone.isEmpty() ? 0 : open(parts(it));
   }

   static int open(int parts) {
      return (parts >> CHEST & 1) != 0 ? parts & ~(1 << HEAD) : parts;
   }

   /** The garment a drop on this part falls on; SKIN also for all who are no players. */
   static int top(IsoGameCharacter c, int part) {
      WornItems w = part >= 0 && who(c) ? c.getWornItems() : null;
      for (int k = w == null ? -1 : w.size() - 1; k >= 0; k--) {
         InventoryItem it = w.getItemByIndex(k);
         if (it != null && (covers(it) >> part & 1) != 0) {
            return id(it);
         }
      }
      return SKIN;
   }

   private static void least(InventoryItem it, int part) {
      BloodBodyPartType b = BloodBodyPartType.FromIndex(part);
      if (it.getVisual() != null && it.getBlood(b) <= 0F) {
         it.setBlood(b, LEAST);
         if (it instanceof Clothing c) {
            BloodClothingType.calcTotalBloodLevel(c);
         }
      }
   }

   /** A patch fell there: the game counts some blood too, so that it can be washed (single player: a server keeps its own count). */
   static void mark(IsoGameCharacter c, int on, int part) {
      if (part < 0 || zombie.network.GameClient.client || !who(c) || !here(c)) {
         return;
      }
      if (on == SKIN) {
         HumanVisual v = ((IHumanVisual)c).getHumanVisual();
         BloodBodyPartType b = BloodBodyPartType.FromIndex(part);
         if (v != null && v.getBlood(b) <= 0F) {
            v.setBlood(b, LEAST);
         }
         return;
      }
      WornItems w = c.getWornItems();
      for (int k = 0; k < w.size(); k++) {
         InventoryItem it = w.getItemByIndex(k);
         if (it != null && id(it) == on) {
            least(it, part);
         }
      }
   }

   static void markHeld(IsoGameCharacter c, LiquidBody.State g) {
      if (zombie.network.GameClient.client || !(c.pzoptHeld instanceof LiquidBody.Held[] h) || !who(c) || !here(c)) {
         return;
      }
      for (LiquidBody.Held w : h) {
         if (w != null && w.s == g && w.item != null && level(w.item) == 0F) {
            if (w.item instanceof HandWeapon) {
               w.item.setBloodLevel(LEAST);
            } else {
               least(w.item, Integer.numberOfTrailingZeros(parts(w.item)));
            }
            g.level = Math.max(g.level, level(w.item));
         }
      }
   }

   /** The game's blood on a thing as a whole; -1: it keeps no count of it (a pan, a torch). */
   static float level(InventoryItem it) {
      if (it instanceof HandWeapon) {
         return it.getBloodLevel();
      }
      return it instanceof InventoryContainer || it instanceof Clothing ? parts(it) == 0 || it.getVisual() == null ? -1F : it.getBloodLevel() : -1F;
   }

   private static void read(InventoryItem it, int parts, float[] o) {
      for (int i = 0; i < PARTS; i++) {
         o[i] = (parts >> i & 1) == 0 ? 0F : it.getBlood(BloodBodyPartType.FromIndex(i));
      }
   }

   private static void read(HumanVisual v, float[] o) {
      for (int i = 0; i < PARTS; i++) {
         o[i] = v.getBlood(BloodBodyPartType.FromIndex(i));
      }
   }

   private static final float[] NOW = new float[PARTS];

   static void update(double time, float dt) {
      if (!LiquidRig.active()) {
         watch(time, dt);
         return;
      }
      long t = System.nanoTime();
      watch(time, dt);
      t = System.nanoTime() - t;
      spent += t;
      longest = Math.max(longest, t);
      frames++;
   }

   private static long spent, longest, frames; // the rig's

   private static void watch(double time, float dt) {
      for (int i = 0; i < 4; i++) {
         if (IsoPlayer.players[i] != null) {
            act(IsoPlayer.players[i], i, dt);
         }
      }
      if (time < next) {
         return;
      }
      next = time + 0.1;
      if (time > nextDry) {
         float s = (float)Math.min(5.0, time - nextDry + 1.0);
         nextDry = time + 1.0;
         COATS.values().removeIf(c -> !LiquidBodySave.dry(c.s, s));
         for (int i = 0; i < LiquidBody.wet.size(); i++) {
            if (LiquidBody.wet.get(i).pzoptLiquid instanceof LiquidBody.State w && w.under != null && !LiquidBodySave.dry(w.under, s)) {
               w.under = null;
            }
         }
      }
      for (int i = 0; i < 4; i++) {
         if (IsoPlayer.players[i] != null) {
            check(IsoPlayer.players[i]);
         }
      }
      if (zombie.network.GameClient.client) {
         for (IsoPlayer p : zombie.network.GameClient.instance.getPlayers()) {
            if (p != null && !here(p) && (p.pzoptLiquid != null || !COATS.isEmpty())) {
               check(p);
            }
         }
      }
   }

   /** Has this player dressed, undressed, washed? */
   private static void check(IsoGameCharacter c) {
      WornItems w = who(c) ? c.getWornItems() : null;
      HumanVisual v = w == null ? null : ((IHumanVisual)c).getHumanVisual();
      if (v == null || c.isDead()) {
         return;
      }
      LiquidBody.State s = c.pzoptLiquid instanceof LiquidBody.State q ? q : null;
      Dress d = DRESS.get(c);
      if (d == null) {
         DRESS.put(c, d = new Dress());
      }
      boolean same = d.items.length == w.size();
      for (int k = 0; same && k < d.items.length; k++) {
         same = d.items[k] == w.getItemByIndex(k);
      }
      if (same && s == null) {
         d.stale = true;
         return;
      }
      if (d.stale) {
         read(v, d.skin);
         for (int k = 0; k < d.items.length; k++) {
            read(d.items[k], d.covers[k], d.seen[k]);
         }
         d.stale = false;
      }
      if (!same) {
         s = dress(c, d, w, s);
      }
      if (s == null) {
         d.stale = true;
         return;
      }
      AnimationPlayer p = null;
      boolean found = false;
      for (int i = 0; i < s.n; i++) { // (from a save of before there were parts)
         if (s.part[i] < 0 && (p != null || (p = LiquidBody.player(c)) != null)) {
            s.part[i] = Math.max(0, part(LiquidBody.limb(p, s.bone[i]), 0.6F, false));
            found = true;
         }
      }
      if (found) {
         share(s, d.ids, d.covers, seen(d));
      }
      read(v, NOW);
      boolean fell = washed(s, SKIN, d.skin, NOW);
      if (fell) {
         off(c, s, SKIN, d);
      }
      if (fell && c.pzoptHeld instanceof LiquidBody.Held[] h) { // what the game cannot wash is rinsed with the hands that hold it
         for (LiquidBody.Held t : h) {
            if (t != null && t.item != null && level(t.item) < 0F) {
               t.s.n = 0;
            }
         }
      }
      for (int k = 0; k < d.items.length; k++) {
         if (d.covers[k] != 0 && d.items[k].getVisual() != null) {
            read(d.items[k], d.covers[k], NOW);
            if (washed(s, d.ids[k], d.seen[k], NOW)) {
               fell = true;
               off(c, s, d.ids[k], d);
            }
         }
      }
      washes += fell ? 1 : 0;
   }

   private static java.util.Map<Integer, float[]> seen(Dress d) {
      HashMap<Integer, float[]> m = new HashMap<>();
      for (int k = 0; k < d.ids.length; k++) {
         m.put(d.ids[k], d.seen[k]);
      }
      return m;
   }

   private static LiquidBody.State dress(IsoGameCharacter c, Dress d, WornItems w, LiquidBody.State s) {
      int n = w.size();
      InventoryItem[] items = new InventoryItem[n];
      int[] ids = new int[n], covers = new int[n];
      float[][] seen = new float[n][];
      java.util.Map<Integer, float[]> was = seen(d);
      boolean any = s != null && (s.n > 0 || s.under != null);
      for (int k = 0; k < n; k++) {
         InventoryItem it = items[k] = w.getItemByIndex(k);
         covers[k] = covers(it);
         ids[k] = it == null ? UNKNOWN : id(it);
         seen[k] = was.get(ids[k]);
         if (seen[k] != null || it == null) {
            seen[k] = seen[k] == null ? new float[PARTS] : seen[k];
            continue;
         }
         seen[k] = new float[PARTS];
         read(it, covers[k], seen[k]);
         for (int o = 0; o < d.ids.length; o++) { // a hood put up, a cap turned round: the game makes a new thing with the old one's blood
            if (covers[k] != 0 && java.util.Arrays.equals(seen[k], d.seen[o]) && LiquidBodySave.bloody(seen[k]) && !worn(w, d.ids[o])) {
               for (int i = 0; s != null && i < s.n; i++) {
                  s.on[i] = s.on[i] == d.ids[o] ? ids[k] : s.on[i];
               }
               Coat moved = COATS.remove(d.ids[o]);
               if (moved != null) {
                  rename(moved.s, ids[k]);
                  COATS.put(ids[k], moved);
               }
            }
         }
         Coat t = COATS.get(ids[k]);
         if (t != null) {
            System.arraycopy(t.seen, 0, seen[k], 0, PARTS); // washed while it was off: seen next
            any = true;
         }
      }
      d.items = items;
      d.ids = ids;
      d.covers = covers;
      d.seen = seen;
      if (any) {
         if (s == null) {
            c.pzoptLiquid = s = new LiquidBody.State();
         }
         if (!LiquidBody.wet.contains(c)) {
            LiquidBody.wet.add(c);
         }
         share(s, ids, covers, was);
      }
      return s;
   }

   private static void rename(LiquidBody.State s, int id) {
      for (int i = 0; i < s.n; i++) {
         s.on[i] = id;
      }
   }

   private static boolean worn(WornItems w, int id) {
      for (int k = 0; k < w.size(); k++) {
         if (w.getItemByIndex(k) != null && id(w.getItemByIndex(k)) == id) {
            return true;
         }
      }
      return false;
   }

   // ------------------------------------------------------------------------------------------------------ while it washes

   private static final float IN_ALL = 0.35F; // litres a very bloody wash leaves in the water (it is seen, and thins)

   private static final class Act {
      BaseAction a;
      int kind; // 0 none, 1 the body, 2 a thing
      int[] order = new int[PARTS];
      int n, thing;
      float last, bloody, owed, given;
      zombie.iso.IsoGridSquare sink; // where the water it washes with stands
      boolean left;
   }

   private static final Act[] ACTS = {new Act(), new Act(), new Act(), new Act()};

   private static void act(IsoGameCharacter c, int player, float dt) {
      Act t = ACTS[player];
      BaseAction a = c.getCharacterActions().isEmpty() ? null : c.getCharacterActions().firstElement();
      if (a != t.a) {
         start(t, a, c);
      }
      if (t.kind == 0) {
         return;
      }
      float f = Math.max(t.last, Math.min(1F, a.getJobDelta())), was = t.last;
      t.last = f;
      if (f <= 0F || f >= 1F) {
         return;
      }
      LiquidBody.State s = c.pzoptLiquid instanceof LiquidBody.State q ? q : null;
      if (s != null && f > was) {
         for (int k = 0; t.kind == 1 && k < t.n; k++) {
            thin(s, SKIN, t.order[k], was * t.n - k, f * t.n - k);
         }
         if (t.kind == 2) {
            thin(s, t.thing, -1, was, f);
         }
      }
      t.owed += t.bloody <= 0F || !Liquid.on() ? 0F : dt * 7F;
      if (t.owed >= 1F) {
         t.owed -= 1F;
         AnimationPlayer p = LiquidBody.player(c);
         if (p != null) {
            t.left = !t.left;
            LiquidBody.rinsed(c, p, s, t.left ? 0 : 1, Math.random() < (0.12F + 0.4F * Math.min(1F, t.bloody)) * (1F - 0.8F * f));
            if (t.sink != null) { // a river, a pond, a pool: what comes off goes in, most of it first
               float x = Math.max(t.sink.x + 0.3F, Math.min(t.sink.x + 0.7F, c.getX())), y = Math.max(t.sink.y + 0.3F, Math.min(t.sink.y + 0.7F, c.getY())), g = f * (2F - f);
               LiquidWaters.taint(x, y, t.sink.z, IN_ALL * Math.min(1F, t.bloody * 0.4F) * (g - t.given));
               t.given = g;
            }
            drops++;
         }
      }
   }

   private static void start(Act t, BaseAction a, IsoGameCharacter c) {
      t.a = a;
      t.kind = t.n = 0;
      t.last = t.owed = t.bloody = t.given = 0F;
      t.sink = null;
      String type = a instanceof LuaTimedActionNew l ? l.getMetaType() : null;
      if (type == null) {
         return;
      }
      LuaTimedActionNew l = (LuaTimedActionNew)a;
      t.sink = l.getTable().rawget("sink") instanceof IsoObject o ? o.getSquare() : null;
      LiquidBody.State s = c.pzoptLiquid instanceof LiquidBody.State q ? q : null;
      if (type.equals("ISWashYourself") && who(c)) {
         HumanVisual v = ((IHumanVisual)c).getHumanVisual();
         float water = l.getTable().rawget("sink") instanceof IsoObject o ? o.getFluidAmount() : 1000F;
         for (int i = 0; i < PARTS; i++) { // (complete() stops at the part that takes the last of the water)
            BloodBodyPartType b = BloodBodyPartType.FromIndex(i);
            if (v.getBlood(b) + v.getDirt(b) > 0F) {
               t.order[t.n++] = i;
               t.bloody += v.getBlood(b) + (s == null ? 0F : sum(s, SKIN, i));
               if (t.n >= water) {
                  break;
               }
            }
         }
         t.kind = 1;
      } else if (type.equals("ISWashClothing") && l.getTable().rawget("item") instanceof InventoryItem it) {
         t.thing = id(it);
         float now = level(it);
         Coat k = COATS.get(t.thing);
         LiquidBody.State g = LiquidBody.ITEMS.get(it);
         t.bloody = (it instanceof Clothing ? now / 100F : Math.max(0F, now)) + (s == null ? 0F : sum(s, t.thing, -1)) + (k == null ? 0F : sum(k.s, t.thing, -1)) + (g == null ? 0F : sum(g, UNKNOWN, -1));
         t.kind = 2;
      }
   }

   /** The rig: how much lies where, as part:amount by thing, and the game's own numbers. */
   static String describe(IsoGameCharacter c) {
      StringBuilder b = new StringBuilder();
      LiquidBody.State s = c.pzoptLiquid instanceof LiquidBody.State q ? q : null;
      list(b, "open", s, c);
      list(b, "under", s == null ? null : s.under, c);
      COATS.forEach((id, k) -> list(b, "coat", k.s, c));
      if (c.pzoptHeld instanceof LiquidBody.Held[] h) {
         for (LiquidBody.Held w : h) {
            if (w != null && w.item != null) {
               b.append(" held ").append(w.item.getType()).append(' ').append(w.s.n).append(" patches level ").append(level(w.item));
            }
         }
      }
      b.append(" | wears");
      for (int k = 0; k < c.getWornItems().size(); k++) {
         b.append(' ').append(c.getWornItems().getItemByIndex(k).getType());
      }
      b.append(" | game: skin");
      float[] o = new float[PARTS];
      read(((IHumanVisual)c).getHumanVisual(), o);
      numbers(b, o);
      for (InventoryItem it : c.getInventory().getItems()) {
         if (parts(it) != 0) {
            read(it, parts(it), o);
            if (LiquidBodySave.bloody(o)) {
               b.append(' ').append(it.getType()).append(c.getWornItems().contains(it) ? "" : "(off)");
               numbers(b, o);
            }
         } else if (it instanceof HandWeapon && it.getBloodLevel() > 0F) {
            b.append(' ').append(it.getType()).append(' ').append(it.getBloodLevel());
         }
      }
      return b.toString();
   }

   private static void numbers(StringBuilder b, float[] o) {
      for (int i = 0; i < PARTS; i++) {
         if (o[i] > 0F) {
            b.append(' ').append(BloodBodyPartType.FromIndex(i)).append(String.format(java.util.Locale.ROOT, ":%.3f", o[i]));
         }
      }
   }

   private static void list(StringBuilder b, String name, LiquidBody.State s, IsoGameCharacter c) {
      b.append(' ').append(name).append('[');
      java.util.TreeMap<String, float[]> m = new java.util.TreeMap<>();
      for (int i = 0; s != null && i < s.n; i++) {
         String on = s.on[i] == SKIN ? "skin" : "?" + s.on[i];
         for (InventoryItem it : c.getInventory().getItems()) {
            on = id(it) == s.on[i] ? it.getType() : on;
         }
         float[] v = m.computeIfAbsent(on + "/" + BloodBodyPartType.FromIndex(Math.max(0, s.part[i])), z -> new float[2]);
         v[0]++;
         v[1] += s.amount[i];
      }
      m.forEach((k, v) -> b.append(k).append(String.format(java.util.Locale.ROOT, " %.0fx%.2f, ", v[0], v[1])));
      b.append(']');
   }

   /** What washed() found: the parts that are clean now. */
   static final boolean[] CLEAN = new boolean[PARTS];
   private static final float[] SEG = new float[7];

   /**
    * A patch is a ball: one on the chest of a jacket reddens the chin too. So what lies on other things is pushed off the
    * parts that were washed, and made smaller for it; also what is on clothes not worn now.
    */
   private static void off(IsoGameCharacter c, LiquidBody.State s, int on, Dress d) {
      AnimationPlayer p = LiquidBody.player(c);
      for (int i = 0; p != null && i < PARTS; i++) {
         if (CLEAN[i] && top(i, d.ids, d.covers) == on && LiquidBody.rest(p, LIMB[i], FROM[i], TO[i], SEG)) {
            push(s, on, i, SEG);
            push(s.under, on, i, SEG);
            for (Coat t : COATS.values()) {
               push(t.s, on, i, SEG);
            }
         }
      }
   }

   private static final int[] LIMB = {7, 9, 7, 9, 6, 8, 0, 0, 1, 1, 0, 2, 4, 3, 5, 3, 5, 0}; // each part's bone (LiquidBody.LIMBS), from where to where on it
   private static final float[] FROM = {1F, 1F, 0F, 0F, 0F, 0F, 0.5F, 0.12F, 0.35F, 0F, 0F, 0F, 0F, 0F, 0F, 1F, 1F, 0.2F}, TO = {1.5F, 1.5F, 0.95F, 0.95F, 1F, 1F, 0.95F, 0.5F, 1.6F, 0.35F, 0.12F, 1F, 1F, 0.95F, 0.95F, 1.1F, 1.1F, 0.95F};

   static final float REACH = 2.1F; // of a patch's radius: its last spatter (LiquidBody.BLOOD)

   /** Patches of others than {@code on} give way to its part, a capsule (both ends, radius) in the rest pose. */
   static void push(LiquidBody.State s, int on, int part, float[] seg) {
      float[] away = new float[3];
      for (int i = 0; s != null && i < s.n; i++) {
         int q = s.part[i];
         if (s.on[i] == on || q == part || q == BACK && (part == CHEST || part == BELLY) || part == BACK && (q == CHEST || q == BELLY)) {
            continue;
         }
         int a = i * 3;
         float d = apart(s, i, 0F, seg, away), reach = REACH * s.r[i];
         if (d < reach) {
            float r = Math.max(0.4F * s.r[i], Math.min(s.r[i], (reach + d) / (2F * REACH))), go = REACH * r - d;
            s.at[a] += away[0] * go;
            s.at[a + 1] += away[1] * go;
            s.at[a + 2] += away[2] * go;
            s.r[i] = r;
            reach = REACH * r;
         }
         for (int k = 0; k < 12 && apart(s, i, 1F, seg, away) < reach * 0.98F; k++) { // what ran down onto it
            float f = k < 11 ? 0.7F : 0F;
            s.run[a] *= f;
            s.run[a + 1] *= f;
            s.run[a + 2] *= f;
         }
      }
   }

   /** How far patch i, at so much of its run, is from the capsule, as the shader sees it (not counting out of the body), and the way from it. */
   private static float apart(LiquidBody.State s, int i, float t, float[] g, float[] away) {
      float best = 1e9F, w = s.out3[i * 4 + 3];
      for (int k = 0; k <= 6; k++) {
         float f = k / 6F, l = 0F, h = 0F;
         float[] v = new float[3];
         for (int j = 0; j < 3; j++) {
            v[j] = s.at[i * 3 + j] + s.run[i * 3 + j] * t - g[j] - (g[3 + j] - g[j]) * f;
            h += v[j] * s.out3[i * 4 + j];
         }
         h = Math.max(-w, Math.min(w, h));
         for (int j = 0; j < 3; j++) {
            v[j] -= h * s.out3[i * 4 + j];
            l += v[j] * v[j];
         }
         l = (float)Math.sqrt(l);
         if (l < best) {
            best = l;
            for (int j = 0; j < 3; j++) {
               away[j] = v[j] / Math.max(l, 1e-5F);
            }
         }
      }
      return best - g[6];
   }

   /** What a patch at the edge of a part reddens beside it, -1: nothing. The game has to count blood there too, to wash it. */
   static int beside(int limb, float t) {
      switch (limb) {
         case 0:
            return t > 0.7F ? HEAD : t < 0.3F ? THIGH_L : -1;
         case 1:
            return CHEST;
         case 2:
         case 4:
            return t < 0.3F ? BELLY : -1;
         case 7:
            return t > 0.95F ? FORE_L : t > 0.55F ? HAND_L : -1;
         case 9:
            return t > 0.95F ? FORE_R : t > 0.55F ? HAND_R : -1;
         default:
            return -1;
      }
   }

   private static float sum(LiquidBody.State s, int on, int part) {
      float a = 0F;
      for (int i = 0; i < s.n; i++) {
         a += (on == UNKNOWN || s.on[i] == on) && (part < 0 || s.part[i] == part) ? s.amount[i] : 0F;
      }
      return a;
   }

   /** Its blood gets wet again, runs and thins, from {@code was} to {@code now} of the time that washing it takes. */
   private static void thin(LiquidBody.State s, int on, int part, float was, float now) {
      was = Math.max(0F, Math.min(1F, was));
      now = Math.max(0F, Math.min(1F, now));
      if (now <= was) {
         return;
      }
      float wet = 0.12F * Math.max(1F, Config.LIQUID_DRY_S), keep = (float)Math.pow((1F - now) / (1F - was), 1.6);
      for (int i = 0; i < s.n; i++) {
         if (s.on[i] == on && (part < 0 || s.part[i] == part)) {
            s.age[i] = Math.min(s.age[i], wet);
            s.amount[i] = Math.max(0.031F, s.amount[i] * keep); // (it goes when the game says so)
         }
      }
   }
}
