package zombie.vehicles;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import zombie.GameTime;
import zombie.Lua.LuaManager;
import zombie.inventory.InventoryItem;
import zombie.inventory.ItemContainer;
import zombie.inventory.types.DrainableComboItem;
import zombie.iso.IsoObject;
import zombie.network.GameClient;
import zombie.radio.ZomboidRadio;
import zombie.scripting.objects.VehicleScript;
import zombie.scripting.objects.VehicleScript.Part;
import zombie.util.StringUtils;
import zombie.util.Type;
import zombie.util.lambda.Invokers.Params2.Boolean.ICallback;
import zombie.util.list.PZArrayList;

public final class VehicleParts {
   static {
      pzopt.Overrides.onClassLoadedQuiet("zombie.vehicles.VehicleParts"); // pzopt
   }

   private VehiclePartOwner owner;
   private final List<VehiclePart> parts = new ArrayList<>();
   private final Map<String, VehiclePart> partsById = new HashMap<>();
   private VehiclePart battery;
   private VehiclePart engine;
   private final VehiclePart[] pzoptNamed = pzopt.LoopAb.F6 ? new VehiclePart[pzopt.PartIds.COUNT] : null; // pzopt: loops=F6, partsById by the number of the named part; written with it in add and clear
   private PzoptFns[] pzoptFns = pzopt.LoopAb.F2 ? new PzoptFns[0] : null; // pzopt: loops=F2

   public void setOwner(VehiclePartOwner owner) {
      VehiclePartOwner ownerOld = this.owner;
      this.owner = owner;
      IsoObject ownerObject = Type.tryCastTo(owner, IsoObject.class);

      for (int i = 0; i < this.parts.size(); i++) {
         VehiclePart part = this.parts.get(i);
         part.vehicle = owner;
         if (part.getItemContainer() instanceof ItemContainer container) {
            container.setParent(ownerObject);
         }

         if (part.engine != null) {
            part.engine.replaceListener(ownerOld, owner);
         }
      }
   }

   public VehiclePartOwner getOwner() {
      return this.owner;
   }

   public BaseVehicle getVehicle() {
      return Type.tryCastTo(this.getOwner(), BaseVehicle.class);
   }

   public VehicleScript getScript() {
      return this.getOwner().getScript();
   }

   public void clear() {
      this.parts.clear();
      this.partsById.clear();
      if (this.pzoptNamed != null) java.util.Arrays.fill(this.pzoptNamed, null); // pzopt: loops=F6
      this.battery = null;
      this.engine = null;
   }

   public int size() {
      return this.getPartCount();
   }

   public boolean isEmpty() {
      return this.getPartCount() == 0;
   }

   public boolean contains(VehiclePart part) {
      return this.parts.contains(part);
   }

   public int indexOf(VehiclePart part) {
      return this.parts.indexOf(part);
   }

   public void add(VehiclePart part) {
      this.parts.add(part);
      if (!StringUtils.isNullOrWhitespace(part.getId()) && !this.partsById.containsKey(part.getId())) {
         this.partsById.put(part.getId(), part);
         int pzoptId = this.pzoptNamed != null ? pzopt.PartIds.of(part.getId()) : -1; // pzopt: loops=F6
         if (pzoptId >= 0) this.pzoptNamed[pzoptId] = part; // pzopt: loops=F6
      }

      if (zombie.scripting.objects.VehiclePart.BATTERY.toString().equals(part.getId())) {
         this.battery = part;
      }

      if (zombie.scripting.objects.VehiclePart.ENGINE.toString().equals(part.getId())) {
         this.engine = part;
      }
   }

   public VehiclePart get(int index) {
      return this.getPartByIndex(index);
   }

   public int getPartCount() {
      return this.parts.size();
   }

   public VehiclePart getPartByIndex(int index) {
      return index >= 0 && index < this.parts.size() ? this.parts.get(index) : null;
   }

   public VehiclePart getPartByPartId(zombie.scripting.objects.VehiclePart id) {
      if (pzopt.LoopAb.F6) return this.pzoptPartById(id); // pzopt: loops=F6
      return id == null ? null : this.getPartById(id.toString());
   }

   public VehiclePart getPartById(String id) {
      if (pzopt.LoopAb.F6) return this.pzoptPartById(id); // pzopt: loops=F6
      return id == null ? null : this.partsById.getOrDefault(id, null);
   }

   private VehiclePart pzoptPartById(zombie.scripting.objects.VehiclePart id) { // pzopt: loops=F6
      if (id != null && pzopt.LoopAb.on(pzopt.LoopAb.I_F6)) { // pzopt: loops=F6
         VehiclePart part = this.pzoptNamed[id.ordinal()]; // pzopt: loops=F6
         if (pzopt.LoopCheck.ON) pzopt.LoopCheck.count(pzopt.LoopAb.I_F6, part == this.partsById.get(id.toString())); // pzopt: loops=F6
         return part; // pzopt: loops=F6
      } // pzopt: loops=F6
      return id == null ? null : this.pzoptPartById(id.toString()); // pzopt: loops=F6
   } // pzopt: loops=F6

   private VehiclePart pzoptPartById(String id) { // pzopt: loops=F6
      int pzoptId = id != null && pzopt.LoopAb.on(pzopt.LoopAb.I_F6) ? pzopt.PartIds.of(id) : -1; // pzopt: loops=F6
      if (pzoptId >= 0) { // pzopt: loops=F6
         VehiclePart part = this.pzoptNamed[pzoptId]; // pzopt: loops=F6
         if (pzopt.LoopCheck.ON) pzopt.LoopCheck.count(pzopt.LoopAb.I_F6, part == this.partsById.get(id)); // pzopt: loops=F6
         return part; // pzopt: loops=F6
      } // pzopt: loops=F6
      return id == null ? null : this.partsById.getOrDefault(id, null); // pzopt: loops=F6
   } // pzopt: loops=F6

   public int getPartIndex(String id) {
      if (id == null) {
         return -1;
      }

      for (int i = 0; i < this.parts.size(); i++) {
         Part scriptPart = this.parts.get(i).getScriptPart();
         if (scriptPart != null && id.equals(scriptPart.id)) {
            return i;
         }
      }

      return -1;
   }

   public int getNumberOfPartsWithContainers() {
      if (this.getScript() == null) {
         return 0;
      }

      int count = 0;

      for (int i = 0; i < this.getScript().getPartCount(); i++) {
         if (this.getScript().getPart(i).container != null) {
            count++;
         }
      }

      return count;
   }

   public VehiclePart getBattery() {
      return this.battery;
   }

   public float getBatteryCharge() {
      VehiclePart battery = this.getBattery();
      return battery != null && battery.getInventoryItem() instanceof DrainableComboItem
         ? battery.<InventoryItem>getInventoryItem().getCurrentUsesFloat()
         : 0.0F;
   }

   public VehiclePart getEngine() {
      return this.engine;
   }

   public int getEngineCondition() {
      return this.getEngine() == null ? 0 : this.getEngine().getCondition();
   }

   public boolean isEngineWorking() {
      for (int i = 0; i < this.parts.size(); i++) {
         VehiclePart part = this.parts.get(i);
         String functionName = pzopt.LoopAb.on(pzopt.LoopAb.I_F2) ? this.pzoptFns(i, part).checkEngine : part.getLuaFunction("checkEngine"); // pzopt: loops=F2
         if (functionName != null && !Boolean.TRUE.equals(this.callLuaBoolean(functionName, this.getOwner(), part))) {
            return false;
         }
      }

      return true;
   }

   public VehiclePart getTrunkDoorPart() {
      return this.getPartByPartId(zombie.scripting.objects.VehiclePart.TRUNK_DOOR);
   }

   public VehiclePart getTrunkPart() {
      VehiclePart truckBedPart = this.getPartByPartId(zombie.scripting.objects.VehiclePart.TRUCK_BED);
      return truckBedPart != null ? truckBedPart : this.getPartByPartId(zombie.scripting.objects.VehiclePart.TRUCK_BED_OPEN);
   }

   public VehiclePart getTrailerTrunkPart() {
      return this.getPartByPartId(zombie.scripting.objects.VehiclePart.TRAILER_TRUNK);
   }

   public VehiclePart getPartForSeatContainer(int seat) {
      if (this.getScript() != null && seat >= 0 && seat < this.getScript().getPassengerCount()) {
         for (int i = 0; i < this.getPartCount(); i++) {
            VehiclePart part = this.getPartByIndex(i);
            if (part.getContainerSeatNumber() == seat) {
               return part;
            }
         }

         return null;
      } else {
         return null;
      }
   }

   public <T> PZArrayList<ItemContainer> getVehicleItemContainers(T paramToCompare, ICallback<T, ItemContainer> isValidPredicate) {
      PZArrayList<ItemContainer> containerList = new PZArrayList<>(ItemContainer.class, 10);
      return this.getVehicleItemContainers(paramToCompare, isValidPredicate, containerList);
   }

   public <T> PZArrayList<ItemContainer> getVehicleItemContainers(
      T paramToCompare, ICallback<T, ItemContainer> isValidPredicate, PZArrayList<ItemContainer> containerList
   ) {
      for (int i = 0; i < this.parts.size(); i++) {
         VehiclePart part = this.parts.get(i);
         ItemContainer partContainer = part.getItemContainer();
         if (partContainer != null) {
            boolean canStore = isValidPredicate.accept(paramToCompare, partContainer);
            if (canStore) {
               containerList.addUniqueReference(partContainer);
            }
         }
      }

      return containerList;
   }

   public void createParts() {
      for (int i = 0; i < this.parts.size(); i++) {
         VehiclePart part = this.parts.get(i);
         if (this.isPartMissingUninstallableItem(part)) {
            part.created = false;
         }

         if (this.shouldPartHaveNoItem(part)) {
            part.item = null;
         }

         if (!part.created) {
            part.created = true;
            String functionName = part.getLuaFunction("create");
            if (functionName == null) {
               part.setRandomCondition(null);
            } else {
               this.callLuaVoid(functionName, this.getOwner(), part);
               if (part.getCondition() == -1) {
                  part.setRandomCondition(null);
               }
            }
         }
      }
   }

   private boolean isPartMissingUninstallableItem(VehiclePart part) {
      List<String> itemType = part.getItemType();
      return part.created && itemType != null && !itemType.isEmpty() && part.getInventoryItem() == null && part.getTable("install") == null;
   }

   private boolean shouldPartHaveNoItem(VehiclePart part) {
      List<String> itemType = part.getItemType();
      return itemType == null || itemType.isEmpty();
   }

   public void initParts() {
      for (int i = 0; i < this.parts.size(); i++) {
         VehiclePart part = this.parts.get(i);
         String functionName = part.getLuaFunction("init");
         if (functionName != null) {
            this.callLuaVoid(functionName, this.getOwner(), part);
         }
      }
   }

   public void setScript(VehicleScript script) {
      if (script == null) {
         this.clear();
      } else {
         ArrayList<VehiclePart> oldParts = new ArrayList<>(this.parts);
         this.clear();

         for (int i = 0; i < script.getPartCount(); i++) {
            Part scriptPart = script.getPart(i);
            VehiclePart part = null;

            for (int j = 0; j < oldParts.size(); j++) {
               VehiclePart oldPart = oldParts.get(j);
               if (oldPart.getScriptPart() != null && scriptPart.id.equals(oldPart.getScriptPart().id)) {
                  part = oldPart;
                  break;
               }

               if (oldPart.partId != null && scriptPart.id.equals(oldPart.partId)) {
                  part = oldPart;
                  break;
               }
            }

            if (part == null) {
               part = new VehiclePart(this.getOwner());
            }

            part.setScriptPart(scriptPart);
            part.category = scriptPart.category;
            part.specificItem = scriptPart.specificItem;
            part.setDurability(scriptPart.getDurability());
            if (scriptPart.container != null && scriptPart.container.contentType == null) {
               if (part.getItemContainer() == null) {
                  ItemContainer container = new ItemContainer(scriptPart.id, null, this.getVehicle());
                  part.setItemContainer(container);
                  container.id = 0;
               }

               part.getItemContainer().capacity = scriptPart.container.capacity;
            } else {
               part.setItemContainer(null);
            }

            if (scriptPart.door == null) {
               part.door = null;
            } else if (part.door == null) {
               part.door = new VehicleDoor(part);
               part.door.init(scriptPart.door);
            }

            if (zombie.scripting.objects.VehiclePart.ENGINE.toString().equals(part.getId())) {
               if (part.engine == null) {
                  part.engine = new VehicleEngine(part);
                  part.engine.addListener(this.getOwner());
               }
            } else {
               part.engine = null;
            }

            if (scriptPart.window == null) {
               part.window = null;
            } else if (part.window == null) {
               part.window = new VehicleWindow(part);
               part.window.init(scriptPart.window);
            } else {
               part.window.openable = scriptPart.window.openable;
            }

            part.parent = null;
            if (part.children != null) {
               part.children.clear();
            }

            this.add(part);
         }

         for (int i = 0; i < script.getPartCount(); i++) {
            VehiclePart part = this.parts.get(i);
            Part scriptPart = part.getScriptPart();
            if (scriptPart.parent != null) {
               part.parent = this.getPartById(scriptPart.parent);
               if (part.parent != null) {
                  part.parent.addChild(part);
               }
            }
         }

         for (int i = 0; i < script.getPartCount(); i++) {
            VehiclePart part = this.parts.get(i);
            part.setInventoryItem(part.item);
         }
      }
   }

   public boolean updatePart(VehiclePart part) {
      part.updateSignalDevice();
      VehicleLight light = part.getLight();
      if (light != null && part.getId().contains("Headlight")) {
         part.setLightActive(this.getOwner().getHeadlightsOn() && part.getInventoryItem() != null && this.getBatteryCharge() > 0.0F);
      }

      String functionName = part.getLuaFunction("update");
      if (functionName == null) {
         return false;
      } else {
         float worldAgeHours = (float)GameTime.getInstance().getWorldAgeHours();
         part.setLastUpdated(GameTime.checkHours(part.getLastUpdated(), worldAgeHours));
         float elapsedHours = worldAgeHours - part.getLastUpdated();
         if ((int)(elapsedHours * 60.0F) > 0) {
            part.setLastUpdated(worldAgeHours);
            this.callLuaVoid(functionName, this.getOwner(), part, (double)(elapsedHours * 60.0F));
            return true;
         } else {
            return false;
         }
      }
   }

   /** pzopt: loops=F2, the two per-frame functions of a part script's function map; a script load replaces the map, never edits it. */
   private record PzoptFns(Object map, String update, String checkEngine) { // pzopt: loops=F2
      static final PzoptFns NONE = new PzoptFns(null, null, null); // pzopt: loops=F2
   } // pzopt: loops=F2

   /** pzopt: loops=F2, the functions of the part at a place, taken again when the part there has another map. */
   private PzoptFns pzoptFns(int i, VehiclePart part) { // pzopt: loops=F2
      Part script = part.getScriptPart(); // pzopt: loops=F2
      Object map = script == null ? null : script.luaFunctions; // pzopt: loops=F2
      if (map == null) return PzoptFns.NONE; // pzopt: loops=F2
      PzoptFns[] all = this.pzoptFns; // pzopt: loops=F2
      if (i >= all.length) this.pzoptFns = all = java.util.Arrays.copyOf(all, Math.max(i + 1, this.parts.size())); // pzopt: loops=F2
      PzoptFns fns = all[i]; // pzopt: loops=F2
      if (fns == null || fns.map != map) all[i] = fns = new PzoptFns(map, script.luaFunctions.get("update"), script.luaFunctions.get("checkEngine")); // pzopt: loops=F2
      if (pzopt.LoopCheck.ON) { // pzopt: loops=F2
         pzopt.LoopCheck.count(pzopt.LoopAb.I_F2, java.util.Objects.equals(fns.update, part.getLuaFunction("update")) // pzopt: loops=F2
            && java.util.Objects.equals(fns.checkEngine, part.getLuaFunction("checkEngine"))); // pzopt: loops=F2
      } // pzopt: loops=F2
      return fns; // pzopt: loops=F2
   } // pzopt: loops=F2

   /** pzopt: loops=F2, updatePart for every part; a part with no device, no light and no function has nothing to do, the clock is read once between callbacks. */
   private boolean pzoptUpdateParts() { // pzopt: loops=F2
      boolean didUpdate = false; // pzopt: loops=F2
      float now = -1.0F; // pzopt: loops=F2
      boolean clock = false; // pzopt: loops=F2
      for (int i = 0; i < this.parts.size(); i++) { // pzopt: loops=F2
         VehiclePart part = this.parts.get(i); // pzopt: loops=F2
         if (part.getDeviceData() != null) { // pzopt: loops=F2
            part.updateSignalDevice(); // pzopt: loops=F2
            clock = false; // pzopt: loops=F2
         } // pzopt: loops=F2
         if (part.getLight() != null && part.getId().contains("Headlight")) { // pzopt: loops=F2
            part.setLightActive(this.getOwner().getHeadlightsOn() && part.getInventoryItem() != null && this.getBatteryCharge() > 0.0F); // pzopt: loops=F2
         } // pzopt: loops=F2
         String functionName = this.pzoptFns(i, part).update; // pzopt: loops=F2
         if (functionName == null) continue; // pzopt: loops=F2
         if (!clock) { // pzopt: loops=F2
            now = (float)GameTime.getInstance().getWorldAgeHours(); // pzopt: loops=F2
            clock = true; // pzopt: loops=F2
         } else if (pzopt.LoopCheck.ON) { // pzopt: loops=F2
            pzopt.LoopCheck.count(pzopt.LoopAb.I_F2, now == (float)GameTime.getInstance().getWorldAgeHours()); // pzopt: loops=F2, devLoopCheck
         } // pzopt: loops=F2
         part.setLastUpdated(GameTime.checkHours(part.getLastUpdated(), now)); // pzopt: loops=F2
         float elapsedHours = now - part.getLastUpdated(); // pzopt: loops=F2
         if ((int)(elapsedHours * 60.0F) > 0) { // pzopt: loops=F2
            part.setLastUpdated(now); // pzopt: loops=F2
            this.callLuaVoid(functionName, this.getOwner(), part, (double)(elapsedHours * 60.0F)); // pzopt: loops=F2
            clock = false; // pzopt: loops=F2
            didUpdate = true; // pzopt: loops=F2
         } // pzopt: loops=F2
      } // pzopt: loops=F2
      return didUpdate; // pzopt: loops=F2
   } // pzopt: loops=F2

   public boolean update() {
      if (!GameClient.client && pzopt.LoopAb.on(pzopt.LoopAb.I_F2)) return this.pzoptUpdateParts(); // pzopt: loops=F2
      if (!GameClient.client) {
         boolean didUpdate = false;

         for (int i = 0; i < this.getPartCount(); i++) {
            VehiclePart part = this.getPartByIndex(i);
            if (this.updatePart(part) && !didUpdate) {
               didUpdate = true;
            }
         }

         return didUpdate;
      } else {
         for (int i = 0; i < this.getPartCount(); i++) {
            VehiclePart part = this.getPartByIndex(i);
            part.updateSignalDevice();
         }

         return false;
      }
   }

   public void addToWorld() {
      for (int i = 0; i < this.parts.size(); i++) {
         VehiclePart part = this.parts.get(i);
         if (part.getItemContainer() != null) {
            part.getItemContainer().addItemsToProcessItems();
         }

         if (part.getDeviceData() != null) {
            ZomboidRadio.getInstance().RegisterDevice(part);
         }
      }
   }

   public void removeFromWorld() {
      for (int i = 0; i < this.parts.size(); i++) {
         VehiclePart part = this.parts.get(i);
         if (part.getItemContainer() != null) {
            part.getItemContainer().removeItemsFromProcessItems();
         }

         if (part.getDeviceData() != null) {
            part.getDeviceData().cleanSoundsAndEmitter();
            ZomboidRadio.getInstance().UnRegisterDevice(part);
         }
      }
   }

   private void callLuaVoid(String functionName, Object arg1, Object arg2) {
      Object functionObj = LuaManager.getFunctionObject(functionName);
      if (functionObj != null) {
         LuaManager.caller.protectedCallVoid(LuaManager.thread, functionObj, arg1, arg2);
      }
   }

   private void callLuaVoid(String functionName, Object arg1) {
      Object functionObj = LuaManager.getFunctionObject(functionName);
      if (functionObj != null) {
         LuaManager.caller.protectedCallVoid(LuaManager.thread, functionObj, arg1);
      }
   }

   private void callLuaVoid(String functionName, Object arg1, Object arg2, Object arg3) {
      Object functionObj = LuaManager.getFunctionObject(functionName);
      if (functionObj != null) {
         LuaManager.caller.protectedCallVoid(LuaManager.thread, functionObj, arg1, arg2, arg3);
      }
   }

   private Boolean callLuaBoolean(String functionName, Object arg, Object arg2) {
      Object functionObj = LuaManager.getFunctionObject(functionName);
      return functionObj == null ? null : LuaManager.caller.protectedCallBoolean(LuaManager.thread, functionObj, arg, arg2);
   }

   private Boolean callLuaBoolean(String functionName, Object arg, Object arg2, Object arg3) {
      Object functionObj = LuaManager.getFunctionObject(functionName);
      return functionObj == null ? null : LuaManager.caller.protectedCallBoolean(LuaManager.thread, functionObj, arg, arg2, arg3);
   }
}
