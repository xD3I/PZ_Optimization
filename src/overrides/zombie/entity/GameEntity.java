package zombie.entity;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import zombie.GameWindow;
import zombie.UsedFromLua;
import zombie.characters.IsoPlayer;
import zombie.core.Core;
import zombie.core.Translator;
import zombie.core.logger.ExceptionLogger;
import zombie.core.math.PZMath;
import zombie.core.network.ByteBufferReader;
import zombie.core.raknet.UdpConnection;
import zombie.core.utils.ByteBlock;
import zombie.core.utils.ByteBlock.Mode;
import zombie.debug.DebugType;
import zombie.debug.LogSeverity;
import zombie.debug.objects.DebugClassFields;
import zombie.debug.objects.DebugMethod;
import zombie.debug.objects.DebugNonRecursive;
import zombie.entity.components.attributes.AttributeContainer;
import zombie.entity.components.combat.Durability;
import zombie.entity.components.fluids.FluidContainer;
import zombie.entity.components.script.EntityScriptInfo;
import zombie.entity.components.spriteconfig.SpriteConfig;
import zombie.entity.components.ui.UiConfig;
import zombie.entity.events.ComponentEvent;
import zombie.entity.events.ComponentEventType;
import zombie.entity.events.EntityEvent;
import zombie.entity.events.EntityEventType;
import zombie.entity.network.EntityPacketData;
import zombie.entity.network.EntityPacketType;
import zombie.entity.util.BitSet;
import zombie.inventory.InventoryItem;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.objects.IsoFeedingTrough;
import zombie.network.GameClient;
import zombie.network.GameServer;
import zombie.network.IConnection;
import zombie.scripting.entity.GameEntityScript;
import zombie.scripting.objects.Item;
import zombie.vehicles.VehiclePart;

@DebugClassFields
@UsedFromLua
public abstract class GameEntity {
   static { // pzopt: override marker
      pzopt.Overrides.onClassLoadedQuiet("zombie.entity.GameEntity"); // pzopt: override marker
   } // pzopt: override marker

   // pzopt: loops=L2. How many entities have a using player; every write of the field goes through pzoptUse. An entity dropped
   // while somebody still uses it leaves the count too high, which only costs UsingPlayerUpdateSystem its shortcut.
   static final java.util.concurrent.atomic.AtomicInteger pzoptUsing = new java.util.concurrent.atomic.AtomicInteger(); // pzopt: loops=L2

   private void pzoptUse(IsoPlayer player) { // pzopt: loops=L2
      if (pzopt.LoopAb.L2) if ((player != null) != (this.usingPlayer != null)) pzoptUsing.addAndGet(player != null ? 1 : -1); // pzopt: loops=L2
      this.usingPlayer = player; // pzopt: loops=L2
   } // pzopt: loops=L2

   private int[] pzoptAt; // pzopt: loops=L44, the places in the engine's array (0) and in each bucket's (1 + its number)

   /** pzopt: loops=L44, this entity stands at a place of an array; called at every add and for the one a removal moves. */
   void pzoptPlace(int array, int at) { // pzopt: loops=L44
      int[] places = this.pzoptAt; // pzopt: loops=L44
      if (places == null || places.length <= array) this.pzoptAt = places = places == null ? new int[array + 4] : java.util.Arrays.copyOf(places, array + 4); // pzopt: loops=L44
      places[array] = at; // pzopt: loops=L44
   } // pzopt: loops=L44

   /** pzopt: loops=L44, Array.removeValue(entity, true) of an unordered array, from the entity's own place if it still stands there. */
   void pzoptTakeOut(zombie.entity.util.Array<GameEntity> entities, int array) { // pzopt: loops=L44
      int[] places = this.pzoptAt; // pzopt: loops=L44
      int at = places != null && array < places.length ? places[array] : -1; // pzopt: loops=L44
      if (at < 0 || at >= entities.size || entities.get(at) != this || !pzopt.LoopAb.on(pzopt.LoopAb.I_L44)) { // pzopt: loops=L44
         entities.removeValue(this, true); // pzopt: loops=L44
         return; // pzopt: loops=L44
      } // pzopt: loops=L44
      if (pzopt.LoopCheck.ON) pzopt.LoopCheck.count(pzopt.LoopAb.I_L44, entities.indexOf(this, true) == at); // pzopt: loops=L44
      GameEntity last = entities.get(entities.size - 1); // pzopt: loops=L44
      entities.removeIndex(at); // pzopt: loops=L44
      if (last != this) last.pzoptPlace(array, at); // pzopt: loops=L44
   } // pzopt: loops=L44

   public static final String DEFAULT_ENTITY_DISPLAY_NAME = "EC_Entity_DisplayName_Default";
   private ComponentContainer components;
   private boolean addedToWorldOrEquipped;
   boolean addedToEntityManager;
   private static final BitSet dummyBits = new BitSet();
   boolean addedToEngine;
   boolean removingFromEngine;
   boolean scheduledDelayedAddToEngine;
   boolean scheduledForEngineRemoval;
   boolean scheduledForBucketUpdate;
   @DebugNonRecursive
   private IsoPlayer usingPlayer;
   private static final boolean IOverbose = false;

   public static String getDefaultEntityDisplayName() {
      return "EC_Entity_DisplayName_Default";
   }

   @DebugMethod
   @DebugNonRecursive
   public abstract GameEntityType getGameEntityType();

   @DebugMethod
   @DebugNonRecursive
   public abstract IsoGridSquare getSquare();

   @DebugMethod
   public abstract long getEntityNetID();

   @DebugMethod
   public abstract float getX();

   @DebugMethod
   public abstract float getY();

   @DebugMethod
   public abstract float getZ();

   @DebugMethod
   public final int getXi() {
      return PZMath.fastfloor(this.getX());
   }

   @DebugMethod
   public final int getYi() {
      return PZMath.fastfloor(this.getY());
   }

   @DebugMethod
   public final int getZi() {
      return PZMath.fastfloor(this.getZ());
   }

   @DebugMethod
   public abstract boolean isEntityValid();

   public boolean isValidEngineEntity() {
      return this.addedToEngine && !this.scheduledForEngineRemoval && !this.removingFromEngine;
   }

   @DebugMethod
   public boolean isMeta() {
      return false;
   }

   public boolean isOutside() {
      return this.getSquare() == null ? false : this.getSquare().isOutside();
   }

   @DebugMethod
   public String getEntityDisplayName() {
      return this.hasComponent(ComponentType.UiConfig)
         ? this.<UiConfig>getComponent(ComponentType.UiConfig).getEntityDisplayName()
         : Translator.getEntityText("EC_Entity_DisplayName_Default");
   }

   @DebugMethod
   public String getEntityFullTypeDebug() {
      if (this.hasComponent(ComponentType.Script)) {
         EntityScriptInfo script = this.getComponent(ComponentType.Script);
         if (script != null && script.getOriginalScript() != null) {
            return script.getOriginalScript();
         }
      }

      return "<anonymous>";
   }

   public GameEntityScript getEntityScript() {
      if (this.hasComponent(ComponentType.Script)) {
         EntityScriptInfo script = this.getComponent(ComponentType.Script);
         if (script != null && script.getScript() != null) {
            return script.getScript();
         }
      }

      return null;
   }

   public final String getExceptionCompatibleString() {
      if (this instanceof InventoryItem item) {
         if (item.getScriptItem() != null) {
            Item i = item.getScriptItem();
            return "ITEM_ENTITY[id="
               + i.getRegistry_id()
               + ", name="
               + i.getName()
               + ", type="
               + i.getScriptObjectFullType()
               + ", vanilla="
               + item.isVanilla()
               + "]";
         }
      } else {
         if (this instanceof IsoObject) {
            return "ISO_ENTITY[anonymous]";
         }

         if (this instanceof VehiclePart) {
            return "V_PART_ENTITY[anonymous]";
         }
      }

      return "ENTITY[anonymous]";
   }

   public final AttributeContainer attrib() {
      return this.getComponent(ComponentType.Attributes);
   }

   public final AttributeContainer getAttributes() {
      return this.getComponent(ComponentType.Attributes);
   }

   public final FluidContainer getFluidContainer() {
      return this.getComponent(ComponentType.FluidContainer);
   }

   public final Durability getDurabilityComponent() {
      return this.getComponent(ComponentType.Durability);
   }

   public final SpriteConfig getSpriteConfig() {
      return this.getComponent(ComponentType.SpriteConfig);
   }

   public final boolean isAddedOrScheduledForEngine() {
      return this.addedToEngine || this.scheduledDelayedAddToEngine;
   }

   public final boolean isRemovingFromEngine() {
      return this.removingFromEngine;
   }

   public final boolean isScheduledForEngineRemoval() {
      return this.scheduledForEngineRemoval;
   }

   public final boolean isScheduledForBucketUpdate() {
      return this.scheduledForBucketUpdate;
   }

   BitSet getBucketBits() {
      if (this.components != null) {
         return this.components.getBucketBits();
      }

      DebugType.General.error("Getting bucketBits while no Component data");
      if (Core.debug) {
         throw new RuntimeException();
      }

      dummyBits.clear();
      return dummyBits;
   }

   BitSet getComponentBits() {
      return this.components != null ? this.components.getComponentBits() : null;
   }

   public boolean hasRenderers() {
      return this.components != null && this.components.hasRenderers();
   }

   ComponentOperationHandler getComponentOperationHandler() {
      return this.components != null ? this.components.getComponentOperationHandler() : null;
   }

   void setComponentOperationHandler(ComponentOperationHandler handler) {
      if (this.components != null) {
         this.components.setComponentOperationHandler(handler);
      }
   }

   private void ensureComponents() {
      if (this.components == null) {
         this.components = ComponentContainer.Alloc(this);
      }
   }

   public final boolean hasComponents() {
      return this.components != null && !this.components.isEmpty();
   }

   final boolean addComponent(Component component) {
      if (component == null) {
         DebugType.General.error("Trying to add 'null' component.");
         return false;
      }

      if (this.components != null && this.components.size() >= 127) {
         DebugType.General.error("Maximum component size '127' for entity reached.");
         return false;
      }

      if (!this.hasComponent(component.getComponentType())) {
         this.ensureComponents();
         if (component.getOwner() != null) {
            DebugType.General.warn("Component added has not been removed from previous Entity.");
            component.getOwner().removeComponent(component);
         }

         this.components.add(component);
         component.setOwner(this);
         component.onAddedToOwner();
         if (this.addedToWorldOrEquipped && !this.addedToEntityManager) {
            GameEntityManager.RegisterEntity(this);
         }

         return true;
      } else {
         DebugType.General.error("Trying to add component but component type already exists: " + component.getComponentType());
         return false;
      }
   }

   final boolean releaseComponent(ComponentType componentType) {
      Component component = this.removeComponent(componentType);
      if (component != null) {
         ComponentType.ReleaseComponent(component);
         return true;
      } else {
         return false;
      }
   }

   final boolean releaseComponent(Component component) {
      Component remove = this.removeComponent(component);
      if (remove != null) {
         ComponentType.ReleaseComponent(remove);
         return true;
      } else {
         return false;
      }
   }

   final Component removeComponent(ComponentType componentType) {
      if (!this.hasComponents()) {
         DebugType.General.error("Trying to remove component but has no components: " + componentType);
         return null;
      } else {
         Component removed = this.components.remove(componentType);
         if (removed != null) {
            removed.onRemovedFromOwner();
            removed.setOwner(null);
            return removed;
         } else {
            return null;
         }
      }
   }

   final Component removeComponent(Component component) {
      if (component == null) {
         DebugType.General.error("Trying to remove 'null' component.");
         return null;
      } else if (!this.hasComponents()) {
         DebugType.General.error("Trying to remove component but has no components: " + component.getComponentType());
         return null;
      } else if (this.components.removeComponent(component)) {
         component.onRemovedFromOwner();
         component.setOwner(null);
         return component;
      } else {
         return null;
      }
   }

   public final boolean hasComponent(ComponentType type) {
      return type != null && this.hasComponents() ? this.components.contains(type) : false;
   }

   public final boolean hasComponentAny(ComponentType... types) {
      if (types != null && this.hasComponents()) {
         for (ComponentType type : types) {
            if (this.components.contains(type)) {
               return true;
            }
         }

         return false;
      } else {
         return false;
      }
   }

   public final int componentSize() {
      return this.hasComponents() ? this.components.size() : 0;
   }

   public final Component getComponentForIndex(int index) {
      return this.hasComponents() && index >= 0 && index < this.components.size() ? this.components.getForIndex(index) : null;
   }

   public final <T extends Component> T getComponent(ComponentType type) {
      return (T)(type != null && this.hasComponents() ? this.components.get(type) : null);
   }

   public final <T extends Component> T getComponentAny(ComponentType... types) {
      if (types != null && types.length != 0 && this.hasComponents()) {
         for (ComponentType type : types) {
            if (this.components.contains(type)) {
               return (T)this.components.get(type);
            }
         }

         return null;
      } else {
         return null;
      }
   }

   public final Component getComponentFromID(short id) {
      return this.getComponent(ComponentType.FromId(id));
   }

   public final boolean containsComponent(Component component) {
      return this.hasComponents() ? this.components.contains(component) : false;
   }

   protected final void sendComponentEvent(Component sender, ComponentEventType eventType) {
      ComponentEvent event = ComponentEvent.Alloc(eventType, sender);
      this.sendComponentEvent(sender, event);
   }

   protected final void sendComponentEvent(Component sender, ComponentEvent event) {
      for (int i = 0; i < this.components.size(); i++) {
         if (sender == null || this.components.getForIndex(i) != sender) {
            this.components.getForIndex(i).onComponentEvent(event);
         }
      }

      event.release();
   }

   protected final void sendEntityEvent(EntityEventType eventType) {
      EntityEvent event = EntityEvent.Alloc(eventType, this);
      this.sendEntityEvent(event);
   }

   protected final void sendEntityEvent(EntityEvent event) {
      if (this.components != null) {
         for (int i = 0; i < this.components.size(); i++) {
            this.components.getForIndex(i).onEntityEvent(event);
         }
      }

      event.release();
   }

   protected final void connectComponents() {
      if (this.hasComponents()) {
         for (int i = 0; i < this.components.size(); i++) {
            this.components.getForIndex(i).onConnectComponents();
         }
      }
   }

   protected final void onFirstCreation() {
      if (this.hasComponents()) {
         for (int i = 0; i < this.components.size(); i++) {
            this.components.getForIndex(i).onFirstCreation();
         }
      }
   }

   public void reset() {
      if (this.isAddedOrScheduledForEngine() || this.addedToEntityManager) {
         if (Core.debug) {
            throw new IllegalStateException("Entity should be removed from Engine and Manager at this point.");
         }

         if (GameEntityManager.isEngineProcessing()) {
            throw new IllegalStateException("Fatal entity state.");
         }

         GameEntityManager.UnregisterEntity(this);
         assert !this.addedToEngine;
      }

      this.pzoptUse(null); // pzopt: loops=L2
      this.addedToEngine = false;
      this.removingFromEngine = false;
      this.scheduledDelayedAddToEngine = false;
      this.scheduledForEngineRemoval = false;
      this.scheduledForBucketUpdate = false;
      this.addedToEntityManager = false;
      this.addedToWorldOrEquipped = false;
      if (this.components != null) {
         this.components.release();
         this.components = null;
      }
   }

   public void onEquip() {
      this.onEquip(true);
   }

   public void onEquip(boolean register) {
      if (this.getGameEntityType() == GameEntityType.InventoryItem) {
         if (register) {
            GameEntityManager.RegisterEntity(this);
         }

         this.addedToWorldOrEquipped = true;
      }
   }

   public void onUnEquip() {
      if (this.getGameEntityType() == GameEntityType.InventoryItem) {
         GameEntityManager.UnregisterEntity(this);
         this.addedToWorldOrEquipped = false;
      }
   }

   public void addToWorld() {
      if (this.getGameEntityType() != GameEntityType.InventoryItem) {
         GameEntityManager.RegisterEntity(this);
         this.addedToWorldOrEquipped = true;
         this.sendEntityEvent(EntityEventType.AddedToWorld);
      }
   }

   public void removeFromWorld() {
      this.removeFromWorld(false);
   }

   public final void removeFromWorld(boolean offloadEntityToMeta) {
      if (this.getGameEntityType() != GameEntityType.InventoryItem) {
         GameEntityManager.UnregisterEntity(this, offloadEntityToMeta);
         this.addedToWorldOrEquipped = false;
      }
   }

   public void renderlast() {
   }

   public void renderlastComponents() {
      if (this.hasComponents()) {
         this.components.render();
      }
   }

   public final boolean requiresEntitySave() {
      return this.hasComponents();
   }

   public final void saveEntity(ByteBuffer output) throws IOException {
      output.put(this.hasComponents() ? (byte)this.components.size() : 0);
      if (this.hasComponents()) {
         for (int i = 0; i < this.components.size(); i++) {
            Component component = this.components.getForIndex(i);
            ByteBlock block = ByteBlock.Start(output, Mode.Save);
            output.putShort(component.getComponentType().GetID());
            component.save(output);
            ByteBlock.End(output, block);
         }
      }
   }

   public final void loadEntity(ByteBuffer input, int worldVersion) throws IOException {
      this.loadEntity(input, worldVersion, null);
   }

   public final void loadEntity(ByteBuffer input, int worldVersion, List<Component> loaded) throws IOException {
      if (loaded != null) {
         loaded.clear();
      }

      int componentCount = input.get();
      if (componentCount > 0) {
         for (int i = 0; i < componentCount; i++) {
            ByteBlock block = ByteBlock.Start(input, Mode.Load);
            block.safelyForceSkipOnEnd(true);

            try {
               short componentID = input.getShort();
               ComponentType componentType = ComponentType.FromId(componentID);
               Component component = this.getComponent(componentType);
               boolean componentExists = true;
               if (component == null) {
                  component = componentType.CreateComponent();
                  componentExists = false;
               }

               if (component != null) {
                  component.load(input, worldVersion);
                  if (!componentExists) {
                     this.addComponent(component);
                  }

                  if (loaded != null) {
                     loaded.add(component);
                  }
               } else if (Core.debug) {
                  throw new IOException("Component with id '" + componentID + "' not found.");
               }
            } catch (Exception e) {
               ExceptionLogger.logException(e);
            }

            ByteBlock.End(input, block);
         }

         this.connectComponents();
      }
   }

   public boolean isUsingPlayer(IsoPlayer target) {
      if (this.getUsingPlayer() == null) {
         return false;
      } else {
         return target == null ? false : this.getUsingPlayer() == target;
      }
   }

   public IsoPlayer getUsingPlayer() {
      return this.usingPlayer;
   }

   public void setUsingPlayer(IsoPlayer player) {
      if (this.usingPlayer != player) {
         this.pzoptUse(player); // pzopt: loops=L2
         if ((GameClient.client || GameServer.server) && this.getGameEntityType() == GameEntityType.IsoObject) {
            this.sendUpdateUsingPlayer();
         }
      }
   }

   protected final void sendServerEntityPacketTo(IsoPlayer player, EntityPacketData data) {
      GameEntityNetwork.sendPacketDataTo(player, data, this, null);
   }

   protected final void sendClientEntityPacket(EntityPacketData data) {
      GameEntityNetwork.sendPacketData(data, this, null, null, true);
   }

   protected final void sendServerEntityPacket(EntityPacketData data, UdpConnection ignoreConnection) {
      GameEntityNetwork.sendPacketData(data, this, null, ignoreConnection, true);
   }

   protected final boolean onReceiveEntityPacket(ByteBufferReader input, EntityPacketType type, IConnection senderConnection) throws IOException {
      switch (type) {
         case UpdateUsingPlayer:
            this.receiveUpdateUsingPlayer(input, senderConnection);
            return true;
         case SyncGameEntity:
            this.receiveSyncEntity(input, senderConnection);
            return true;
         case RequestSyncGameEntity:
            this.receiveRequestSyncGameEntity(input, senderConnection);
            return true;
         default:
            throw new IOException("Packet type not found: " + type);
      }
   }

   protected final void sendUpdateUsingPlayer() {
      EntityPacketData data = GameEntityNetwork.createPacketData(EntityPacketType.UpdateUsingPlayer);
      data.bb.put((byte)(this.usingPlayer != null ? 1 : 0));
      if (this.usingPlayer != null) {
         GameWindow.WriteString(data.bb, this.usingPlayer.getUsername());
         data.bb.putShort(this.usingPlayer.getOnlineID());
      }

      if (GameClient.client) {
         this.sendClientEntityPacket(data);
      } else {
         this.sendServerEntityPacket(data, null);
      }
   }

   protected final void receiveUpdateUsingPlayer(ByteBufferReader input, IConnection senderConnection) {
      if (input.getBoolean()) {
         String username = input.getUTF();
         short onlineID = input.getShort();
         if (GameClient.client) {
            this.pzoptUse(GameClient.instance.getPlayerByOnlineID(onlineID)); // pzopt: loops=L2
         } else if (GameServer.server) {
            IsoPlayer player = GameServer.getPlayerByUserName(username);
            if (this.usingPlayer == null) {
               this.pzoptUse(player); // pzopt: loops=L2
            }
         }
      } else {
         this.pzoptUse(null); // pzopt: loops=L2
      }

      if (GameServer.server) {
         this.sendUpdateUsingPlayer();
      }
   }

   public final void sendSyncEntity(UdpConnection ignoreConnection) {
      if (GameServer.server) {
         EntityPacketData data = GameEntityNetwork.createPacketData(EntityPacketType.SyncGameEntity);

         try {
            data.bb.put((byte)(this.usingPlayer != null ? 1 : 0));
            if (this.usingPlayer != null) {
               data.bb.putShort(this.usingPlayer.getOnlineID());
            }

            data.bb.put(this.hasComponents() ? (byte)this.components.size() : 0);
            if (this.hasComponents()) {
               for (int i = 0; i < this.components.size(); i++) {
                  Component component = this.components.getForIndex(i);
                  data.bb.putShort(component.getComponentType().GetID());
                  component.saveSyncData(data.bb);
               }
            }
         } catch (Exception e) {
            DebugType.General.printException(e, LogSeverity.Error);
            EntityPacketData.release(data);
            return;
         }

         if (GameClient.client) {
            this.sendClientEntityPacket(data);
         } else {
            this.sendServerEntityPacket(data, ignoreConnection);
         }
      }
   }

   public final void sendRequestSyncGameEntity() {
      if (!GameClient.client) {
         DebugType.General.warn("Can only call on client.");
      } else {
         if (this.hasComponent(ComponentType.MetaTag)) {
            this.sendClientEntityPacket(GameEntityNetwork.createPacketData(EntityPacketType.RequestSyncGameEntity));
         }
      }
   }

   protected final void receiveSyncEntity(ByteBufferReader input, IConnection senderConnection) {
      if (!GameClient.client) {
         DebugType.General.warn("Can only call on client.");
      } else {
         try {
            if (input.getBoolean()) {
               short onlineID = input.getShort();
               this.pzoptUse(GameClient.instance.getPlayerByOnlineID(onlineID)); // pzopt: loops=L2
            } else {
               this.pzoptUse(null); // pzopt: loops=L2
            }

            ArrayList<ComponentType> syncedTypes = new ArrayList<>();
            int size = input.getByte();
            if (size > 0) {
               for (int i = 0; i < size; i++) {
                  short componentID = input.getShort();
                  ComponentType type = ComponentType.FromId(componentID);
                  syncedTypes.add(type);
                  Component component = this.getComponent(type);
                  if (component == null) {
                     component = type.CreateComponent();
                     this.addComponent(component);
                  }

                  component.loadSyncData(input.bb);
                  component.onAddedToOwner();
               }
            }

            int i = 0;

            while (i < this.components.size()) {
               Component component = this.components.getForIndex(i);
               ComponentType type = component.getComponentType();
               if (!syncedTypes.contains(type)) {
                  this.removeComponent(component);
               } else {
                  i++;
               }
            }

            if (this instanceof IsoFeedingTrough feedingTrough) {
               feedingTrough.checkContainer();
            }
         } catch (Exception e) {
            DebugType.General.printException(e, LogSeverity.Error);
         }
      }
   }

   protected final void receiveRequestSyncGameEntity(ByteBufferReader input, IConnection senderConnection) {
      if (GameServer.server) {
         EntityPacketData data = GameEntityNetwork.createPacketData(EntityPacketType.SyncGameEntity);

         try {
            data.bb.put((byte)(this.usingPlayer != null ? 1 : 0));
            if (this.usingPlayer != null) {
               data.bb.putShort(this.usingPlayer.getOnlineID());
            }

            data.bb.put(this.hasComponents() ? (byte)this.components.size() : 0);
            if (this.hasComponents()) {
               for (int i = 0; i < this.components.size(); i++) {
                  Component component = this.components.getForIndex(i);
                  data.bb.putShort(component.getComponentType().GetID());
                  component.saveSyncData(data.bb);
               }
            }
         } catch (Exception e) {
            DebugType.General.printException(e, LogSeverity.Error);
            EntityPacketData.release(data);
            return;
         }

         GameEntityNetwork.sendPacketData(data, this, null, senderConnection, false);
      }
   }

   public void onFluidContainerUpdate() {
   }
}
