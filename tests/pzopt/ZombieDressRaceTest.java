package pzopt;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import zombie.UpdateSchedulerSimulationLevel;
import zombie.ZomboidFileSystem;
import zombie.ai.StateMachine;
import zombie.ai.states.ZombieIdleState;
import zombie.asset.Asset;
import zombie.asset.AssetPath;
import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoZombie;
import zombie.characters.SurvivorDesc;
import zombie.characters.SurvivorFactory;
import zombie.characters.UnderwearDefinition;
import zombie.characters.WornItems.BodyLocationGroup;
import zombie.characters.WornItems.BodyLocations;
import zombie.characters.component.StateMachineComponent;
import zombie.core.Core;
import zombie.core.skinnedmodel.BaseGrappleable;
import zombie.core.skinnedmodel.population.ClothingItem;
import zombie.core.skinnedmodel.population.OutfitManager;
import zombie.core.skinnedmodel.visual.HumanVisual;
import zombie.core.skinnedmodel.visual.ItemVisual;
import zombie.core.skinnedmodel.visual.ItemVisuals;
import zombie.iso.IsoMovingObject;
import zombie.scripting.ScriptManager;
import zombie.scripting.objects.Item;
import zombie.scripting.objects.ItemBodyLocation;

/**
 * Undressed zombies under {@code entityUpdateParallel} (Discord report 2026-12-15, build 42.23, frame 113 of a new character).
 *
 * <p>A game launched with {@code -debug} asks every zombie's outfit name at the top of its update
 * ({@code IsoZombie.updateInternal}), and {@code getOutfitName()} dresses a zombie that has no outfit yet. Dressing works in
 * the game's static scratch (HumanVisual.itemVisualLocations first of all), so two zombies dressed at the same time corrupted
 * each other: IndexOutOfBoundsException on a worker, the same on the game thread's inline phase, and the player was dropped to
 * the main menu. {@link UpdateBatch#batchable} now leaves such a zombie to the game thread.
 *
 * <p>The frame here is the real combined dispatch over real zombies (IsoZombie is final, so they are allocated without a
 * constructor and given the few fields the path reads) and two clothing items registered by hand. A {@link Driver} stands in
 * for each zombie's update and makes the calls of the top of updateInternal: getOutfitName -> ModelManager.dressInRandomOutfit,
 * then UnderwearDefinition.addRandomUnderwear -> HumanVisual.addClothingItem, the first step of
 * ZombiesZoneDefinition.dressInRandomOutfit, whose zone lookup needs a map. Half of the zombies are calm (they would go to the
 * workers), half burn (the inline phase on the game thread), the two threads of the report.
 */
public final class ZombieDressRaceTest {
   private static final String BOTTOM = "Base.TestBottom", TOP = "Base.TestTop";
   private static final int ZOMBIES = 256;
   private static final int FRAMES = 200;
   private static sun.misc.Unsafe unsafe;
   private static final List<Integer> DRESSED = Collections.synchronizedList(new ArrayList<>());
   private static volatile int dressedOnWorker;
   private static StateMachineComponent IDLE;

   /** A zombie's update as far as dressing goes, on whatever thread the batch gives it. */
   private static final class Driver extends IsoMovingObject {
      final IsoZombie zombie;
      final int index;

      Driver(IsoZombie zombie, int index) {
         super(false);
         this.zombie = zombie;
         this.index = index;
      }

      @Override
      public void setCurrentSimulationLevel(UpdateSchedulerSimulationLevel level) {
      }

      @Override
      public void preupdate() {
      }

      @Override
      public void frameStep() {
      }

      @Override
      public void update() {
         if (!Core.debug) {
            return; // updateInternal's own condition
         }
         boolean undressed = this.zombie.shouldDressInRandomOutfit();
         this.zombie.getOutfitName();
         if (undressed) {
            DRESSED.add(this.index);
            if (Thread.currentThread() instanceof FrameBatch.Worker) {
               dressedOnWorker++;
            }
            UnderwearDefinition.addRandomUnderwear(this.zombie);
         }
      }
   }

   public static void main(String[] args) throws Throwable {
      zombie.core.random.RandStandard.INSTANCE.init(); // before 42.23 the random generators are empty until the game starts them
      zombie.core.random.RandStandard.INSTANCE.Next(1); // seeded before GameServer's class init draws from it
      Field uf = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe");
      uf.setAccessible(true);
      unsafe = (sun.misc.Unsafe) uf.get(null);
      dressingCallers();
      wardrobe();
      StateMachine idle = (StateMachine) unsafe.allocateInstance(StateMachine.class);
      set(StateMachine.class, idle, "currentState", ZombieIdleState.instance());
      IDLE = (StateMachineComponent) unsafe.allocateInstance(StateMachineComponent.class);
      set(StateMachineComponent.class, IDLE, "stateMachine", idle);

      // without -debug the update never dresses a zombie, so an undressed one (every zombie no camera saw yet) stays on the workers
      Core.debug = false;
      Check.check(UpdateBatch.batchable(zed(true)), "without -debug an undressed calm zombie still updates on a worker");

      Core.debug = true;
      for (int frame = 0; frame < FRAMES; frame++) {
         Driver[] zeds = new Driver[ZOMBIES];
         for (int i = 0; i < ZOMBIES; i++) {
            zeds[i] = new Driver(zed((i & 1) == 0), i);
         }
         DRESSED.clear();

         try {
            frame(zeds);
         } catch (Throwable t) {
            throw new AssertionError("FAILED: frame " + frame + ": a zombie's update threw on the game thread (the player is dropped to the main menu)"
                  + (UpdateBatch.hasFailed() ? "; another one had thrown on a worker" : ""), t);
         }
         Check.check(!UpdateBatch.hasFailed(), "frame " + frame + ": no zombie's update threw on a worker");
         for (Driver z : zeds) {
            Check.check(clothes(z.zombie).equals(List.of(BOTTOM, TOP)),
                  "frame " + frame + ": zombie " + z.index + " wears the bottom and the top, wears " + clothes(z.zombie));
         }
         Check.check(dressedOnWorker == 0, "frame " + frame + ": no zombie was dressed on a worker, " + dressedOnWorker + " were");
         for (int i = 0; i < ZOMBIES; i++) {
            Check.check(DRESSED.get(i) == i, "frame " + frame + ": the zombies are dressed in the bucket's order, as stock does");
         }

         long batched = UpdateBatch.batched;
         frame(zeds); // the next frame: everyone is dressed, the calm ones go back to the workers
         Check.check(UpdateBatch.batched - batched == ZOMBIES / 2, "frame " + frame + ": the dressed calm zombies are batched again");
      }
      System.out.println("ZombieDressRaceTest ok (" + FRAMES + " frames of " + ZOMBIES + " undressed zombies)");
   }

   /**
    * Where IsoZombie dresses itself, in the game's class and in ours: the update's outfit name check (-debug only, the case
    * UpdateBatch keeps inline), the key lookup at death and the fake-dead render, both on the game thread. A game update that
    * adds a caller fails here: check whether a zombie's update reaches it before adding it to the list.
    */
   private static void dressingCallers() throws Exception {
      java.util.Set<String> known = java.util.Set.of("updateInternal", "shouldZombieHaveKey", "getOutfitName", "render");
      int copies = 0;
      for (java.net.URL url : Collections.list(ZombieDressRaceTest.class.getClassLoader().getResources("zombie/characters/IsoZombie.class"))) {
         byte[] bytes;
         try (java.io.InputStream in = url.openStream()) {
            bytes = in.readAllBytes();
         }
         copies++;
         java.util.Set<String> callers = new java.util.TreeSet<>();
         for (java.lang.classfile.MethodModel m : java.lang.classfile.ClassFile.of().parse(bytes).methods()) {
            m.code().ifPresent(code -> {
               for (java.lang.classfile.CodeElement e : code) {
                  if (e instanceof java.lang.classfile.instruction.InvokeInstruction call && (call.name().equalsString("getOutfitName")
                        || call.name().equalsString("dressInRandomOutfit") && call.owner().asInternalName().endsWith("/ModelManager"))) {
                     callers.add(m.methodName().stringValue().replaceFirst("^pzoptBr\\d+[a-z]?_", "")); // a conditions-pass form (pzoptBr<id>[c]_<name>) is a copy of <name>
                  }
               }
            });
         }
         Check.check(callers.equals(known), "IsoZombie's methods that may dress it are " + new java.util.TreeSet<>(known) + ", found " + callers + " in " + url);
      }
      Check.check(copies >= 1, "IsoZombie.class found on the class path");
   }

   /** One combined frame: the bucket's choice per zombie, then MovingObjectUpdateScheduler.pzoptUpdate's dispatch, inline phase and join. */
   private static void frame(Driver[] zeds) {
      UpdateBatch.latchFrame(true);
      try {
         for (Driver z : zeds) {
            if (UpdateBatch.batchable(z.zombie)) {
               UpdateBatch.add(z, 0);
            } else {
               UpdateBatch.queueInline(z, 0);
            }
         }
      } finally {
         try {
            UpdateBatch.dispatchCombined();
            UpdateBatch.runInlinePhase();
         } finally {
            UpdateBatch.joinPending();
         }
      }
   }

   private static List<String> clothes(IsoZombie z) {
      List<String> types = new ArrayList<>();
      ItemVisuals visuals = z.getItemVisuals();
      for (int i = 0; i < visuals.size(); i++) {
         ItemVisual v = (ItemVisual) visuals.get(i);
         types.add(v == null ? "null" : v.getItemType());
      }
      return types;
   }

   private static IsoZombie zed(boolean calm) throws Exception {
      IsoZombie z = (IsoZombie) unsafe.allocateInstance(IsoZombie.class);
      z.dressInRandomOutfit = true;
      set(IsoZombie.class, z, "humanVisual", new HumanVisual(z));
      set(IsoZombie.class, z, "itemVisuals", new ItemVisuals());
      set(IsoZombie.class, z, "pzoptStateMachineComponent", IDLE);
      set(IsoGameCharacter.class, z, "persistentOutfitInit", true);
      set(IsoGameCharacter.class, z, "descriptor", unsafe.allocateInstance(SurvivorDesc.class));
      set(IsoGameCharacter.class, z, "grappleable", new BaseGrappleable());
      set(IsoGameCharacter.class, z, "onFire", !calm);
      return z;
   }

   /** Two clothing items, a body location group and one underwear definition (always picked), as the scripts and the Lua make them. */
   private static void wardrobe() throws Exception {
      SurvivorFactory.MaleForenames.add("Test");
      SurvivorFactory.FemaleForenames.add("Test");
      OutfitManager outfits = (OutfitManager) unsafe.allocateInstance(OutfitManager.class);
      set(OutfitManager.class, outfits, "cachedClothingItems", new java.util.Hashtable<>());
      OutfitManager.instance = outfits;
      zombie.FileGuidTable guids = new zombie.FileGuidTable();
      set(ZomboidFileSystem.class, ZomboidFileSystem.instance, "fileGuidTable", guids);
      BodyLocationGroup human = BodyLocations.getGroup("Human");
      item(BOTTOM, ItemBodyLocation.LEGS1, outfits, guids, human);
      item(TOP, ItemBodyLocation.NECK, outfits, guids, human);
      guids.loaded();

      Class<?> chance = Class.forName("zombie.characters.UnderwearDefinition$StringChance");
      Constructor<?> make = chance.getDeclaredConstructor(String.class, float.class);
      make.setAccessible(true);
      ArrayList<Object> tops = new ArrayList<>(List.of(make.newInstance(TOP, 100.0F)));
      Constructor<?> define = UnderwearDefinition.OutfitUnderwearDefinition.class.getDeclaredConstructors()[0];
      @SuppressWarnings("unchecked")
      ArrayList<Object> definitions = (ArrayList<Object>) field(UnderwearDefinition.class, "m_outfitDefinition").get(null);
      definitions.add(define.newInstance(tops, BOTTOM, 100, "male"));
      definitions.add(define.newInstance(tops, BOTTOM, 100, "female"));
      field(UnderwearDefinition.class, "baseChance").setInt(null, 100);
      UnderwearDefinition.instance.dirty = false;
   }

   @SuppressWarnings("unchecked")
   private static void item(String type, ItemBodyLocation where, OutfitManager outfits, zombie.FileGuidTable guids, BodyLocationGroup human) throws Exception {
      String name = type.substring(type.indexOf('.') + 1), guid = "guid-" + name, path = "media/clothing/clothingItems/" + name + ".xml";
      ClothingItem asset = new ClothingItem(new AssetPath(path), null);
      asset.guid = guid;
      asset.mame = name;
      set(Asset.class, asset, "isDefered", true); // isReady()
      zombie.FileGuidPair pair = new zombie.FileGuidPair();
      pair.guid = guid;
      pair.path = path;
      guids.files.add(pair);
      Class<?> entryClass = Class.forName("zombie.core.skinnedmodel.population.OutfitManager$ClothingItemEntry");
      Object entry = unsafe.allocateInstance(entryClass);
      set(entryClass, entry, "item", asset);
      ((java.util.Hashtable<String, Object>) field(OutfitManager.class, "cachedClothingItems").get(outfits)).put(guid, entry);

      Item script = (Item) unsafe.allocateInstance(Item.class);
      set(Item.class, script, "moduleDotType", type);
      script.clothingItem = name;
      script.setClothingItemAsset(asset);
      script.setBodyLocation(where);
      Object items = field(ScriptManager.class, "items").get(ScriptManager.instance);
      ((zombie.scripting.ScriptBucketCollection<Item>) items).getFullTypeToScriptMap().put(type, script);
      ((java.util.HashMap<String, String>) field(ScriptManager.class, "clothingToItemMap").get(ScriptManager.instance)).put(name, type);
      human.getOrCreateLocation(where);
   }

   private static Field field(Class<?> type, String name) throws Exception {
      Field f = type.getDeclaredField(name);
      f.setAccessible(true);
      return f;
   }

   private static void set(Class<?> type, Object target, String name, Object value) throws Exception {
      Field f = type.getDeclaredField(name);
      long at = unsafe.objectFieldOffset(f); // final fields too
      if (value instanceof Boolean b) {
         unsafe.putBoolean(target, at, b);
      } else {
         unsafe.putObject(target, at, value);
      }
   }
}
