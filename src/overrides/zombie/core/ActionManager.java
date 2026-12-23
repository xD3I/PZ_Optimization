package zombie.core;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.stream.Collectors;
import se.krka.kahlua.vm.KahluaTable;
import se.krka.kahlua.vm.KahluaTableIterator;
import zombie.GameTime;
import zombie.Lua.LuaManager;
import zombie.characters.IsoPlayer;
import zombie.core.Transaction.TransactionState;
import zombie.core.network.ByteBufferWriter;
import zombie.core.raknet.UdpConnection;
import zombie.debug.DebugType;
import zombie.debug.LogSeverity;
import zombie.inventory.InventoryItem;
import zombie.iso.IsoGridSquare;
import zombie.network.GameClient;
import zombie.network.GameServer;
import zombie.network.PacketTypes.PacketType;
import zombie.network.fields.character.PlayerID;
import zombie.network.packets.BuildActionPacket;
import zombie.network.packets.FishingActionPacket;
import zombie.network.packets.GeneralActionPacket;
import zombie.network.packets.NetTimedActionPacket;
import zombie.network.server.AnimEventEmulator;

public class ActionManager {
   static {
      pzopt.Overrides.onClassLoadedQuiet("zombie.core.ActionManager"); // pzopt
   }

   private static ActionManager instance;
   private static final ConcurrentLinkedQueue<Action> actions = new ConcurrentLinkedQueue<>();

   public static ActionManager getInstance() {
      if (instance == null) {
         instance = new ActionManager();
      }

      return instance;
   }

   public static void start(Action action) {
      DebugType.Action.debugln("ActionManager start action %s", action.getDescription());
      action.start();
      add(action);
   }

   public static void add(Action action) {
      DebugType.Action.debugln("ActionManager add action %s", action.getDescription());
      actions.add(action);
   }

   public static void stop(Action action) {
      DebugType.Action.debugln("ActionManager stop action %s", action.getDescription());
      remove(action.playerId, action.id, true);
   }

   public static void stopPlayerActions(PlayerID playerId) {
      for (Action action : actions) {
         if (action.playerId.getID() == playerId.getID()) {
            stop(action);
         }
      }
   }

   /** pzopt: loops=B1046, the actions with this id of this player, in order: what the stream over the list collects. */
   private static List<Action> pzoptOf(PlayerID playerId, byte id) { // pzopt: loops=B1046
      List<Action> found = new java.util.ArrayList<>(2); // pzopt: loops=B1046
      for (Action action : actions) { // pzopt: loops=B1046
         if (id == action.id && playerId.getID() == action.playerId.getID()) found.add(action); // pzopt: loops=B1046
      } // pzopt: loops=B1046
      return found; // pzopt: loops=B1046
   } // pzopt: loops=B1046

   public static void update() {
      if (pzopt.LoopAb.on(pzopt.LoopAb.I_B1046) && actions.isEmpty()) { // pzopt: loops=B1046, no action runs (most ticks): no streams, no lists
         return; // pzopt: loops=B1046
      } // pzopt: loops=B1046
      if (GameServer.server) {
         for (Action action : actions) {
            if (action.state == TransactionState.Accept && action.endTime <= GameTime.getServerTimeMills()) {
               DebugType.Action.debugln("ActionManager complete %s", action.getDescription());
               if (action.perform()) {
                  action.state = TransactionState.Done;
                  UdpConnection connection = GameServer.getConnectionFromPlayer(action.playerId.getPlayer());
                  if (connection != null && connection.isFullyConnected()) {
                     if (action instanceof BuildAction) {
                        ByteBufferWriter bbw2 = connection.startPacket();
                        PacketType.BuildAction.doPacket(bbw2);
                        action.write(bbw2);
                        PacketType.BuildAction.send(connection);
                     }

                     if (action instanceof NetTimedAction) {
                        ByteBufferWriter bbw2 = connection.startPacket();
                        PacketType.NetTimedAction.doPacket(bbw2);
                        action.write(bbw2);
                        PacketType.NetTimedAction.send(connection);
                     }
                  }
               } else {
                  action.state = TransactionState.Reject;
                  DebugType.Action.noise("ActionManager reject %s", action.getDescription());
                  UdpConnection connection = GameServer.getConnectionFromPlayer(action.playerId.getPlayer());
                  if (connection != null && connection.isFullyConnected() && action instanceof NetTimedAction) {
                     ByteBufferWriter bbw2 = connection.startPacket();
                     PacketType.NetTimedAction.doPacket(bbw2);
                     action.write(bbw2);
                     PacketType.NetTimedAction.send(connection);
                  }
               }
            } else {
               action.update();
            }
         }

         List<Action> transactionForDelete = actions.stream()
            .filter(r -> r.state == TransactionState.Done || r.state == TransactionState.Reject)
            .collect(Collectors.toList());
         actions.removeAll(transactionForDelete);

         for (Action action : transactionForDelete) {
            DebugType.Action.debugln("ActionManager clear action %s", action.getDescription());
            if (action instanceof NetTimedAction netTimedAction) {
               AnimEventEmulator.getInstance().remove(netTimedAction);
            }
         }
      } else if (GameClient.client) {
         actions.forEach(Action::update);
         List<Action> transactionForDelete = actions.stream()
            .filter(t -> t.isUsingTimeout() && GameTime.getServerTimeMills() > t.startTime + AnimEventEmulator.getInstance().getDurationMax())
            .collect(Collectors.toList());
         actions.removeAll(transactionForDelete);

         for (Action action : transactionForDelete) {
            DebugType.Action.debugln("ActionManager clear action %s", action.getDescription());
         }
      }
   }

   public static boolean isRejected(PlayerID playerId, byte id) {
      if (pzopt.LoopAb.on(pzopt.LoopAb.I_B1046)) { // pzopt: loops=B1046
         for (Action action : actions) { // pzopt: loops=B1046
            if (id == action.id && playerId.getID() == action.playerId.getID() && action.state != TransactionState.Reject) return false; // pzopt: loops=B1046
         } // pzopt: loops=B1046
         return !actions.isEmpty(); // pzopt: loops=B1046
      } // pzopt: loops=B1046
      return !actions.isEmpty()
         && (
            actions.stream().filter(r -> id == r.id && playerId.getID() == r.playerId.getID()).allMatch(r -> r.state == TransactionState.Reject)
               || actions.stream().filter(r -> playerId.getID() == r.playerId.getID()).noneMatch(r -> id == r.id)
         );
   }

   public static boolean isDone(PlayerID playerId, byte id) {
      if (pzopt.LoopAb.on(pzopt.LoopAb.I_B1046)) { // pzopt: loops=B1046
         for (Action action : actions) { // pzopt: loops=B1046
            if (id == action.id && playerId.getID() == action.playerId.getID() && action.state != TransactionState.Done) return false; // pzopt: loops=B1046
         } // pzopt: loops=B1046
         return !actions.isEmpty(); // pzopt: loops=B1046
      } // pzopt: loops=B1046
      return !actions.isEmpty()
         && actions.stream().filter(r -> id == r.id && playerId.getID() == r.playerId.getID()).allMatch(r -> r.state == TransactionState.Done);
   }

   public static boolean isLooped(PlayerID playerId, byte id) {
      if (pzopt.LoopAb.on(pzopt.LoopAb.I_B1046)) { // pzopt: loops=B1046
         for (Action t : actions) { // pzopt: loops=B1046
            if (id == t.id && playerId.getID() == t.playerId.getID()) return t.duration == -1L; // pzopt: loops=B1046
         } // pzopt: loops=B1046
         return false; // pzopt: loops=B1046
      } // pzopt: loops=B1046
      Optional<Action> res = actions.stream().filter(r -> id == r.id && playerId.getID() == r.playerId.getID()).findFirst();
      if (res.isEmpty()) {
         return false;
      }

      Action t = res.get();
      return t.duration == -1L;
   }

   public static int getDuration(PlayerID playerId, byte id) {
      if (pzopt.LoopAb.on(pzopt.LoopAb.I_B1046)) { // pzopt: loops=B1046
         for (Action t : actions) { // pzopt: loops=B1046
            if (id == t.id && playerId.getID() == t.playerId.getID()) return (int)(t.endTime - t.startTime); // pzopt: loops=B1046
         } // pzopt: loops=B1046
         return -1; // pzopt: loops=B1046
      } // pzopt: loops=B1046
      Optional<Action> res = actions.stream().filter(r -> id == r.id && playerId.getID() == r.playerId.getID()).findFirst();
      if (res.isEmpty()) {
         return -1;
      }

      Action t = res.get();
      return (int)(t.endTime - t.startTime);
   }

   public static void remove(PlayerID playerId, byte id, boolean isCanceled) {
      if (GameClient.client) {
         if (id != 0) {
            if (isCanceled) {
               GeneralActionPacket generalAction = new GeneralActionPacket();
               generalAction.setReject(id, playerId.getPlayer());
               ByteBufferWriter bbw2 = GameClient.connection.startPacket();
               PacketType.GeneralAction.doPacket(bbw2);
               generalAction.write(bbw2);
               PacketType.GeneralAction.send(GameClient.connection);
            }

            List<Action> transactionForDelete = pzopt.LoopAb.on(pzopt.LoopAb.I_B1046) ? pzoptOf(playerId, id) : actions.stream().filter(t -> t.id == id && t.playerId.getID() == playerId.getID()).collect(Collectors.toList()); // pzopt: loops=B1046
            actions.removeAll(transactionForDelete);

            for (Action action : transactionForDelete) {
               DebugType.Action.debugln("ActionManager remove action %s", action.getDescription());
            }
         }
      } else if (GameServer.server) {
         List<Action> transactionForDelete = pzopt.LoopAb.on(pzopt.LoopAb.I_B1046) ? pzoptOf(playerId, id) : actions.stream().filter(t -> t.id == id && t.playerId.getID() == playerId.getID()).collect(Collectors.toList()); // pzopt: loops=B1046
         actions.removeAll(transactionForDelete);

         for (Action action : transactionForDelete) {
            DebugType.Action.debugln("ActionManager remove action %s", action.getDescription());
            action.stop();
            if (action instanceof NetTimedAction netTimedAction) {
               AnimEventEmulator.getInstance().remove(netTimedAction);
            }
         }
      }
   }

   private byte sendAction(Action action, PacketType packetType) {
      if (action.isConsistent(GameClient.connection)) {
         add(action);

         try {
            ByteBufferWriter bbw2 = GameClient.connection.startPacket();
            packetType.doPacket(bbw2);
            action.write(bbw2);
            packetType.send(GameClient.connection);
            DebugType.Action.noise("ActionManager send %s", action.getDescription());
            return action.id;
         } catch (Exception e) {
            GameClient.connection.cancelPacket();
            DebugType.Multiplayer.printException(e, "SendAction: failed", LogSeverity.Error);
            return 0;
         }
      } else {
         DebugType.Action.error("ActionManager send FAIL %s", action.getDescription());
         return 0;
      }
   }

   public byte createNetTimedAction(IsoPlayer player, KahluaTable actionTable) {
      NetTimedActionPacket action = new NetTimedActionPacket();
      action.set(player, actionTable);
      return this.sendAction(action, PacketType.NetTimedAction);
   }

   public byte createBuildAction(IsoPlayer player, float x, float y, float z, boolean north, String spriteName, KahluaTable item) {
      BuildActionPacket action = new BuildActionPacket();
      action.set(player, x, y, z, north, spriteName, item);
      return this.sendAction(action, PacketType.BuildAction);
   }

   public byte createFishingAction(IsoPlayer player, InventoryItem item, IsoGridSquare sq, KahluaTable bobber) {
      FishingActionPacket action = new FishingActionPacket();
      action.setStartFishing(player, item, sq, bobber);
      return this.sendAction(action, PacketType.FishingAction);
   }

   public void setStateFromPacket(Action packet) {
      for (Action action : actions) {
         if (packet.id == action.id && packet.playerId.getID() == action.playerId.getID()) {
            action.setState(packet.state);
            if (packet.state == TransactionState.Accept) {
               action.setDuration(packet.duration);
            }
            break;
         }
      }
   }

   public void disconnectPlayer(UdpConnection connection) {
      for (int playerIndex = 0; playerIndex < 4; playerIndex++) {
         IsoPlayer player = connection.players[playerIndex];
         if (player != null) {
            for (Action action : actions) {
               if (action.playerId.getID() == player.getOnlineID()) {
                  action.state = TransactionState.Reject;
               }
            }
         }
      }
   }

   public void replaceObjectInQueuedActions(IsoPlayer player, Object oldItem, Object newItem) {
      KahluaTable table = (KahluaTable)LuaManager.env.rawget("ISTimedActionQueue");
      KahluaTable queues = (KahluaTable)table.rawget("queues");
      KahluaTable queue = (KahluaTable)queues.rawget(player);
      if (queue != null) {
         KahluaTableIterator queueIt = queue.iterator();

         while (queueIt.advance()) {
            if (queueIt.getKey().equals("queue")) {
               KahluaTable actions = (KahluaTable)queueIt.getValue();
               KahluaTableIterator actionsIt = actions.iterator();

               while (actionsIt.advance()) {
                  KahluaTable action = (KahluaTable)actionsIt.getValue();
                  KahluaTableIterator actionIt = action.iterator();

                  while (actionIt.advance()) {
                     if (oldItem == null && this.isItemWithSameID(actionIt.getValue(), newItem)) {
                        action.rawset(actionIt.getKey(), newItem);
                     }

                     if (oldItem != null && actionIt.getValue() == oldItem) {
                        action.rawset(actionIt.getKey(), newItem);
                     }
                  }
               }
            }
         }
      }
   }

   private boolean isItemWithSameID(Object actionObject, Object newObject) {
      return actionObject instanceof InventoryItem actionItem && newObject instanceof InventoryItem newItem && actionItem.getID() == newItem.getID();
   }

   public static NetTimedAction getAction(byte id, PlayerID playerId) {
      for (Action action : actions) {
         if (action instanceof NetTimedAction netAction && netAction.id == id && netAction.playerId.getID() == playerId.getID()) {
            return netAction;
         }
      }

      return null;
   }
}
