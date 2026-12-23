package zombie.network;

import fmod.javafmod;
import fmod.fmod.FMODManager;
import fmod.fmod.FMOD_STUDIO_EVENT_DESCRIPTION;
import gnu.trove.list.array.TShortArrayList;
import gnu.trove.map.hash.TShortObjectHashMap;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Map.Entry;
import java.util.concurrent.ConcurrentLinkedQueue;
import org.apache.commons.codec.binary.Base32;
import org.joml.Vector3f;
import se.krka.kahlua.j2se.KahluaTableImpl;
import se.krka.kahlua.vm.KahluaTable;
import se.krka.kahlua.vm.KahluaTableIterator;
import zombie.AmbientStreamManager;
import zombie.GameTime;
import zombie.GameWindow;
import zombie.SandboxOptions;
import zombie.SharedDescriptors;
import zombie.SystemDisabler;
import zombie.ZomboidFileSystem;
import zombie.Lua.LuaEventManager;
import zombie.Lua.LuaManager;
import zombie.Lua.LuaManager.GlobalObject;
import zombie.SharedDescriptors.Descriptor;
import zombie.WorldSoundManager.WorldSound;
import zombie.audio.LoopedRangedWeaponSounds;
import zombie.characters.Capability;
import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;
import zombie.characters.Safety;
import zombie.characters.IsoZombie.ZombieSound;
import zombie.characters.animals.IsoAnimal;
import zombie.characters.skills.PerkFactory.Perks;
import zombie.chat.ChatManager;
import zombie.commands.serverCommands.ListCommand;
import zombie.commands.serverCommands.LogCommand;
import zombie.core.Core;
import zombie.core.ThreadGroups;
import zombie.core.Translator;
import zombie.core.logger.ExceptionLogger;
import zombie.core.math.PZMath;
import zombie.core.network.ByteBufferReader;
import zombie.core.network.ByteBufferWriter;
import zombie.core.properties.IsoPropertyType;
import zombie.core.raknet.UdpConnection;
import zombie.core.raknet.UdpEngine;
import zombie.core.raknet.VoiceManager;
import zombie.core.raknet.VoiceManagerData;
import zombie.core.raknet.VoiceManagerData.RadioData;
import zombie.core.random.Rand;
import zombie.core.textures.ColorInfo;
import zombie.core.utils.UpdateLimit;
import zombie.core.znet.SteamFriends;
import zombie.core.znet.SteamUtils;
import zombie.debug.DebugLog;
import zombie.debug.DebugOptions;
import zombie.debug.DebugType;
import zombie.debug.LogSeverity;
import zombie.erosion.ErosionConfig;
import zombie.inventory.CompressIdenticalItems;
import zombie.inventory.InventoryItem;
import zombie.inventory.InventoryItemFactory;
import zombie.inventory.ItemContainer;
import zombie.inventory.types.Food;
import zombie.inventory.types.HandWeapon;
import zombie.inventory.types.InventoryContainer;
import zombie.inventory.types.Radio;
import zombie.iso.FishSchoolManager;
import zombie.iso.IsoCell;
import zombie.iso.IsoChunk;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoMovingObject;
import zombie.iso.IsoObject;
import zombie.iso.IsoWorld;
import zombie.iso.Vector2;
import zombie.iso.WorldStreamer;
import zombie.iso.areas.NonPvpZone;
import zombie.iso.areas.SafeHouse;
import zombie.iso.areas.isoregion.IsoRegions;
import zombie.iso.objects.IsoCompost;
import zombie.iso.objects.IsoDeadBody;
import zombie.iso.objects.IsoThumpable;
import zombie.iso.objects.IsoWaveSignal;
import zombie.iso.objects.IsoWindow;
import zombie.iso.objects.IsoWorldInventoryObject;
import zombie.iso.objects.IsoZombieGiblets;
import zombie.iso.objects.RainManager;
import zombie.iso.objects.IsoZombieGiblets.GibletType;
import zombie.iso.sprite.IsoSprite;
import zombie.iso.sprite.IsoSpriteManager;
import zombie.iso.weather.ClimateManager;
import zombie.iso.zones.Zone;
import zombie.network.PacketTypes.PacketType;
import zombie.network.fields.hit.TracerInfo;
import zombie.network.packets.AddBrokenGlassPacket;
import zombie.network.packets.INetworkPacket;
import zombie.network.packets.KickedPacket;
import zombie.network.packets.RequestDataPacket;
import zombie.network.packets.RequestTradingPacket;
import zombie.network.packets.SafetyPacket;
import zombie.network.packets.SledgehammerDestroyPacket;
import zombie.network.packets.SyncNonPvpZonePacket;
import zombie.network.packets.TradingUIAddItemPacket;
import zombie.network.packets.TradingUIRemoveItemPacket;
import zombie.network.packets.TradingUIUpdateStatePacket;
import zombie.network.packets.WaveSignalPacket;
import zombie.network.packets.WeatherPacket;
import zombie.network.packets.actions.EatFoodPacket;
import zombie.network.packets.actions.SmashWindowPacket;
import zombie.network.packets.character.PlayerPacket;
import zombie.network.packets.connection.LoadPlayerProfilePacket;
import zombie.network.packets.hit.AttackCollisionCheckPacket;
import zombie.network.packets.hit.VehicleHitAnimalPacket;
import zombie.network.packets.hit.VehicleHitPlayerPacket;
import zombie.network.packets.hit.VehicleHitZombiePacket;
import zombie.network.packets.hit.ZombieHitPlayerPacket;
import zombie.network.packets.sound.PlayWorldSoundPacket;
import zombie.network.packets.sound.StopSoundPacket;
import zombie.network.statistics.StatisticManager;
import zombie.popman.NetworkZombieSimulator;
import zombie.radio.ZomboidRadio;
import zombie.radio.devices.DeviceData;
import zombie.savefile.SavefileThumbnail;
import zombie.util.AddCoopPlayer;
import zombie.util.StringUtils;
import zombie.vehicles.BaseVehicle;
import zombie.vehicles.VehicleInterpolationData;
import zombie.vehicles.VehicleManager;
import zombie.vehicles.VehiclePart;
import zombie.vehicles.BaseVehicle.Authorization;
import zombie.worldMap.WorldMapRemotePlayer;
import zombie.worldMap.WorldMapRemotePlayers;
import zombie.worldMap.network.WorldMapClient;

public class GameClient {
   static {
      pzopt.Overrides.onClassLoadedQuiet("zombie.network.GameClient"); // pzopt
   }

   public static final GameClient instance = new GameClient();
   public static final int DEFAULT_PORT = 16361;
   public static final long REMOTE_PLAYER_TIMEOUT = 5000L;
   public static final int NOT_CONNECTED = -1;
   public static boolean client;
   public static boolean clientSave;
   public static UdpConnection connection;
   public static int count;
   public static String ip = "localhost";
   public static String serverName = "";
   public static String localIP = "";
   public static String password = "testpass";
   public static String googleKey = "";
   public static boolean allChatMuted;
   public static String username = "lemmy101";
   public static String serverPassword = "";
   public static boolean useSteamRelay;
   public static int authType = 1;
   public UdpEngine udpEngine;
   public byte id = -1;
   public float timeSinceKeepAlive;
   UpdateLimit itemSendFrequency = new UpdateLimit(3000L);
   public static int port = GameServer.defaultPort;
   public boolean playerConnectSent;
   private boolean clientStarted;
   private int resetId;
   private boolean connectionLost;
   public static String checksum = "";
   public static boolean checksumValid;
   public static List<Long> pingsList = new ArrayList<>();
   public static String gameMap;
   public static boolean fastForward;
   public static final ClientServerMap[] loadedCells = new ClientServerMap[4];
   public static final int DEBUG_PING = 5;
   public static boolean coopInvite;
   public final ArrayList<IsoPlayer> connectedPlayers = new ArrayList<>();
   private static boolean isPaused;
   private final ArrayList<IsoPlayer> players = new ArrayList<>();
   public boolean idMapDirty = true;
   private final ArrayList<IsoPlayer> playersTemp = new ArrayList<>();
   public static final int sendZombieWithoutNeighbor = 4000;
   public static final int sendZombieWithNeighbor = 200;
   public final UpdateLimit sendZombieTimer = new UpdateLimit(4000L);
   public final UpdateLimit sendZombieRequestsTimer = new UpdateLimit(200L);
   private final UpdateLimit updateChannelsRoamingLimit = new UpdateLimit(3010L);
   private long disconnectTime = System.currentTimeMillis();
   private static final long disconnectTimeLimit = 10000L;
   public static long steamID;
   private long clientCycle = System.currentTimeMillis();
   private long clientCycleLast;
   public static final Map<Short, Vector2> positions = new HashMap<>(ServerOptions.getInstance().getMaxPlayers());
   private static final UpdateLimit requestsFrequency = new UpdateLimit(100L);
   private int safehouseUpdateTimer;
   private final Vector3f vehicle1PositionVector = new Vector3f();
   private final Vector3f vehicle2PositionVector = new Vector3f();
   private final Vector3f vehicle1VelocityVector = new Vector3f();
   private final Vector3f vehicle2VelocityVector = new Vector3f();
   private boolean delayPacket;
   private final ArrayList<Integer> delayedDisconnect = new ArrayList<>();
   private static final TShortArrayList tempShortList = new TShortArrayList();
   private volatile GameClient.RequestState request;
   public KahluaTable serverSpawnRegions;
   private static final ConcurrentLinkedQueue<ZomboidNetData> MainLoopNetDataQ = new ConcurrentLinkedQueue<>();
   private static final ArrayList<ZomboidNetData> MainLoopNetData = new ArrayList<>();
   private static final ArrayList<ZomboidNetData> LoadingMainLoopNetData = new ArrayList<>();
   private static final ArrayList<ZomboidNetData> DelayedCoopNetData = new ArrayList<>();
   public boolean connected;
   public int timeSinceLastUpdate;
   private final ByteBuffer staticTest = ByteBuffer.allocate(20000);
   private final ByteBufferWriter wr = new ByteBufferWriter(this.staticTest);
   private final long startHeartMilli = 0L;
   private final long endHeartMilli = 0L;
   public int ping;
   public static float serverPredictedAhead;
   public static final HashMap<Short, IsoPlayer> IDToPlayerMap = new HashMap<>();
   public static final TShortObjectHashMap<IsoZombie> IDToZombieMap = new TShortObjectHashMap<>();
   public static boolean ingame;
   public static boolean askPing;
   public static boolean askCustomizationData;
   public static boolean sendQR;
   public final ArrayList<String> serverMods = new ArrayList<>();
   public ErosionConfig erosionConfig;
   public static Calendar startAuth;
   public static String poisonousBerry;
   public static String poisonousMushroom;
   private final HashMap<ItemContainer, ArrayList<InventoryItem>> itemsToSend = new HashMap<>();
   private final HashMap<ItemContainer, ArrayList<InventoryItem>> itemsToSendRemove = new HashMap<>();

   public IsoPlayer getPlayerByOnlineID(short id) {
      return IDToPlayerMap.get(id);
   }

   public void init() {
      LoadingMainLoopNetData.clear();
      MainLoopNetDataQ.clear();
      MainLoopNetData.clear();
      DelayedCoopNetData.clear();
      ingame = false;
      IDToPlayerMap.clear();
      IDToZombieMap.clear();
      pingsList.clear();
      this.itemsToSend.clear();
      this.itemsToSendRemove.clear();
      NetworkZombieSimulator.getInstance().reset();
      IDToZombieMap.setAutoCompactionFactor(0.0F);
      this.playerConnectSent = false;
      this.connectionLost = false;
      this.delayedDisconnect.clear();
      GameWindow.serverDisconnected = false;
      this.serverSpawnRegions = null;
      this.startClient();
   }

   public void startClient() {
      if (this.clientStarted) {
         this.udpEngine.Connect(ip, port, serverPassword, useSteamRelay);
      } else {
         try {
            this.udpEngine = new UdpEngine(Rand.Next(10000) + 12345, 0, 1, null, false);
            if (CoopMaster.instance != null && CoopMaster.instance.isRunning()) {
               this.udpEngine.Connect("127.0.0.1", CoopMaster.instance.getServerPort(), serverPassword, false);
            } else {
               this.udpEngine.Connect(ip, port, serverPassword, useSteamRelay);
            }

            this.clientStarted = true;
         } catch (Exception e) {
            DebugType.Network.printException(e, "Exception thrown during GameClient.startClient.", LogSeverity.Error);
         }
      }
   }

   public String generateSecretKey() {
      SecureRandom random = new SecureRandom();
      byte[] bytes = new byte[20];
      random.nextBytes(bytes);
      Base32 base32 = new Base32();
      return base32.encodeToString(bytes);
   }

   public String getGoogleAuthenticatorBarCode(String secretKey, String account, String issuer) {
      try {
         return "otpauth://totp/"
            + URLEncoder.encode(issuer + ":" + account, "UTF-8").replace("+", "%20")
            + "?secret="
            + URLEncoder.encode(secretKey, "UTF-8").replace("+", "%20")
            + "&issuer="
            + URLEncoder.encode(issuer, "UTF-8").replace("+", "%20");
      } catch (UnsupportedEncodingException e) {
         throw new IllegalStateException(e);
      }
   }

   public String getQR(String name, String key) {
      String proj = "Zomboid";
      String barCodeUrl = this.getGoogleAuthenticatorBarCode(key, name, "Zomboid");
      DebugType.General.println(barCodeUrl);
      return barCodeUrl;
   }

   public void Shutdown() {
      if (this.clientStarted) {
         this.udpEngine.Shutdown();
         this.clientStarted = false;
      }
   }

   /**
    * pzopt: loops=B1418, the packets that are due, in order. The stock loop takes each one out of the list on its own and moves all
    * the packets behind it (after the world has loaded that is everything that came in meanwhile, up to thousands at once); here the packets that wait move
    * to the front while the list is walked and the gap goes in one cut. The packet being handled is still in the list, as in the
    * stock loop, packets a handler adds are still reached, and the cut is also made when a handler throws.
    */
   private void pzoptDeal(long time) { // pzopt: loops=B1418
      ArrayList<ZomboidNetData> list = MainLoopNetData; // pzopt: loops=B1418
      int kept = 0; // pzopt: loops=B1418
      int n = 0; // pzopt: loops=B1418
      try { // pzopt: loops=B1418
         for (; n < list.size(); n++) { // pzopt: loops=B1418
            ZomboidNetData data = list.get(n); // pzopt: loops=B1418
            if (data.time + 5L <= time) { // pzopt: loops=B1418
               this.mainLoopDealWithNetData(data); // pzopt: loops=B1418
            } else { // pzopt: loops=B1418
               if (kept != n) list.set(kept, data); // pzopt: loops=B1418
               kept++; // pzopt: loops=B1418
            } // pzopt: loops=B1418
         } // pzopt: loops=B1418
      } finally { // pzopt: loops=B1418
         if (kept < n) list.subList(kept, n).clear(); // pzopt: loops=B1418
      } // pzopt: loops=B1418
   } // pzopt: loops=B1418

   public void update() {
      if (this.safehouseUpdateTimer == 0 && ServerOptions.instance.disableSafehouseWhenOwnerConnected.getValue()) {
         this.safehouseUpdateTimer = 3000;
         SafeHouse.updateSafehousePlayersConnected();
      }

      if (this.safehouseUpdateTimer > 0) {
         this.safehouseUpdateTimer--;
      }

      for (ZomboidNetData data = MainLoopNetDataQ.poll(); data != null; data = MainLoopNetDataQ.poll()) {
         MainLoopNetData.add(data);
      }

      synchronized (this.delayedDisconnect) {
         while (!this.delayedDisconnect.isEmpty()) {
            int packet = this.delayedDisconnect.remove(0);
            switch (packet) {
               case 17:
                  if (!SteamUtils.isSteamModeEnabled()) {
                     LuaEventManager.triggerEvent("OnConnectFailed", null);
                  }
                  break;
               case 18:
                  LuaEventManager.triggerEvent("OnConnectFailed", Translator.getText("UI_OnConnectFailed_AlreadyConnected"));
               case 19:
               case 20:
               case 22:
               case 25:
               case 26:
               case 27:
               case 28:
               case 29:
               case 30:
               case 31:
               default:
                  break;
               case 21:
                  LuaEventManager.triggerEvent("OnDisconnect");
                  break;
               case 23:
                  LuaEventManager.triggerEvent("OnConnectFailed", Translator.getText("UI_OnConnectFailed_Banned"));
                  break;
               case 24:
                  LuaEventManager.triggerEvent("OnConnectFailed", Translator.getText("UI_OnConnectFailed_InvalidServerPassword"));
                  break;
               case 32:
                  LuaEventManager.triggerEvent("OnConnectFailed", Translator.getText("UI_OnConnectFailed_ConnectionLost"));
            }
         }
      }

      if (!this.connectionLost) {
         if (!this.playerConnectSent) {
            for (int n = 0; n < MainLoopNetData.size(); n++) {
               ZomboidNetData data = MainLoopNetData.get(n);
               if (!this.gameLoadingDealWithNetData(data)) {
                  LoadingMainLoopNetData.add(data);
               }
            }

            MainLoopNetData.clear();
            WorldStreamer.instance.updateMain();
         } else {
            if (!LoadingMainLoopNetData.isEmpty()) {
               DebugLog.log(DebugType.Network, "Processing delayed packets...");
               MainLoopNetData.addAll(0, LoadingMainLoopNetData);
               LoadingMainLoopNetData.clear();
            }

            if (!DelayedCoopNetData.isEmpty() && IsoWorld.instance.addCoopPlayers.isEmpty()) {
               DebugLog.log(DebugType.Network, "Processing delayed coop packets...");
               MainLoopNetData.addAll(0, DelayedCoopNetData);
               DelayedCoopNetData.clear();
            }

            long time = System.currentTimeMillis();

            if (pzopt.LoopAb.on(pzopt.LoopAb.I_B1418)) { // pzopt: loops=B1418
               this.pzoptDeal(time); // pzopt: loops=B1418
            } else // pzopt: loops=B1418
            for (int n = 0; n < MainLoopNetData.size(); n++) {
               ZomboidNetData data = MainLoopNetData.get(n);
               if (data.time + 5L <= time) {
                  this.mainLoopDealWithNetData(data);
                  MainLoopNetData.remove(n--);
               }
            }

            if (requestsFrequency.Check()) {
               if (!connection.chunkObjectStateRequests.isEmpty()) {
                  INetworkPacket.send(PacketType.ChunkObjectStateRequest, connection.chunkObjectStateRequests);
                  connection.chunkObjectStateRequests.clear();
               }

               if (!connection.vehicleRequests.isEmpty()) {
                  INetworkPacket.send(PacketType.VehicleRequest, connection.vehicleRequests);
                  connection.vehicleRequests.clear();
               }

               if (!connection.thumpHits.isEmpty()) {
                  INetworkPacket.send(PacketType.ZombieHitThumpable, connection.thumpHits);
                  connection.thumpHits.clear();
               }
            }

            this.timeoutRemotePlayers();

            try {
               this.sendAddedRemovedItems(false);
            } catch (Exception ex) {
               DebugType.General.printException(ex, LogSeverity.Error);
               ExceptionLogger.logException(ex);
            }

            if (this.updateChannelsRoamingLimit.Check()) {
               VoiceManager.getInstance().UpdateChannelsRoaming(connection);
            }

            this.updateVehiclesAnticlipping();
            WorldStreamer.instance.updateMain();
            this.timeSinceKeepAlive = this.timeSinceKeepAlive + GameTime.getInstance().getMultiplier();
            connection.checkReady();
            ChatManager.UpdateClient();
            this.clientCycleLast = this.clientCycle;
            this.clientCycle = System.currentTimeMillis();
            long dif = this.clientCycle - this.clientCycleLast;
            StatisticManager.getInstance().update(dif);
         }
      } else {
         if (!this.playerConnectSent) {
            for (int n = 0; n < MainLoopNetData.size(); n++) {
               ZomboidNetData data = MainLoopNetData.get(n);
               this.gameLoadingDealWithNetData(data);
            }

            MainLoopNetData.clear();
         } else {
            for (int n = 0; n < MainLoopNetData.size(); n++) {
               ZomboidNetData data = MainLoopNetData.get(n);
               if (data.type == PacketType.Kicked) {
                  KickedPacket packet = new KickedPacket();
                  packet.parse(data.buffer, null);
                  GameWindow.kickReason = packet.getMessage();
                  DebugType.Multiplayer.warn("ReceiveKickedDisconnect: " + packet.reason);
               }
            }

            MainLoopNetData.clear();
         }

         GameWindow.serverDisconnected = true;
         connection = null;
         ConnectionManager.getInstance().process();
      }
   }

   private void updateVehiclesAnticlipping() {
      if (DebugOptions.instance.multiplayer.debug.anticlippingAlgorithm.getValue()) {
         Set<BaseVehicle> vehicles = IsoWorld.instance.currentCell.getVehicles();

         for (BaseVehicle vehicle : vehicles) {
            if (vehicle.getCurrentSpeedKmHour() > 0.8F
               && (vehicle.netPlayerAuthorization == Authorization.Remote || vehicle.netPlayerAuthorization == Authorization.RemoteCollide)) {
               VehicleInterpolationData data = vehicle.interpolation.getLastAddedInterpolationPoint();
               if (data != null) {
                  data.getPosition(this.vehicle1PositionVector);
                  data.getVelocity(this.vehicle1VelocityVector);

                  for (BaseVehicle vehicle2 : vehicles) {
                     if (vehicle2 != vehicle && vehicle2.getCurrentSpeedKmHour() > 0.8F && !vehicle2.interpolation.isDelayLengthIncreased()) {
                        VehicleInterpolationData data2 = vehicle2.interpolation.getLastAddedInterpolationPoint();
                        if (data2 != null) {
                           data2.getPosition(this.vehicle2PositionVector);
                           data2.getVelocity(this.vehicle2VelocityVector);
                           float distance = this.vehicle1PositionVector.distance(this.vehicle2PositionVector);
                           float velocity = this.vehicle1VelocityVector.distance(this.vehicle2VelocityVector);
                           if (distance < velocity * 3.5F) {
                              int ping = connection.getLastPing();
                              float delayMultiplexer = 2.0F;
                              if (ping > 290) {
                                 delayMultiplexer = 3.0F;
                              }

                              vehicle.interpolation.setDelayLength(delayMultiplexer);
                              if (vehicle.getVehicleTowing() != null) {
                                 vehicle.getVehicleTowing().interpolation.setDelayLength(delayMultiplexer);
                              }

                              if (vehicle.getVehicleTowedBy() != null) {
                                 vehicle.getVehicleTowedBy().interpolation.setDelayLength(delayMultiplexer);
                              }
                           }
                        }
                     }
                  }
               }
            }
         }
      }
   }

   private void timeoutRemotePlayers() {
      this.playersTemp.clear();
      this.playersTemp.addAll(this.getPlayers());
      long currentTime = System.currentTimeMillis();

      for (IsoPlayer player : this.playersTemp) {
         if (player != null && !player.isLocalPlayer() && currentTime - player.getLastRemoteUpdate() > 5000L) {
            receivePlayerTimeout(player.getOnlineID());
         }
      }
   }

   public void smashWindow(IsoWindow isoWindow) {
      SmashWindowPacket packet = new SmashWindowPacket();
      packet.setSmashWindow(isoWindow);
      ByteBufferWriter b = connection.startPacket();
      PacketType.SmashWindow.doPacket(b);
      packet.write(b);
      PacketType.SmashWindow.send(connection);
   }

   public void removeBrokenGlass(IsoWindow isoWindow) {
      SmashWindowPacket packet = new SmashWindowPacket();
      packet.setRemoveBrokenGlass(isoWindow);
      ByteBufferWriter b = connection.startPacket();
      PacketType.SmashWindow.doPacket(b);
      packet.write(b);
      PacketType.SmashWindow.send(connection);
   }

   public void delayPacket(int x, int y, int z) {
      if (IsoWorld.instance != null) {
         for (int i = 0; i < IsoWorld.instance.addCoopPlayers.size(); i++) {
            AddCoopPlayer acp = IsoWorld.instance.addCoopPlayers.get(i);
            if (acp.isLoadingThisSquare(x, y)) {
               this.delayPacket = true;
               return;
            }
         }
      }
   }

   private void mainLoopDealWithNetData(ZomboidNetData d) {
      int position = d.buffer.position();
      this.delayPacket = false;
      if (d.type == null) {
         ZomboidNetDataPool.instance.discard(d);
      } else {
         try {
            this.mainLoopHandlePacketInternal(d);
            if (this.delayPacket) {
               d.buffer.position(position);
               DelayedCoopNetData.add(d);
               return;
            }
         } catch (Exception ex) {
            DebugType.Network.printException(ex, "Error with packet of type: " + d.type, LogSeverity.Error);
         }

         ZomboidNetDataPool.instance.discard(d);
      }
   }

   private void mainLoopHandlePacketInternal(ZomboidNetData d) throws Exception {
      if (DebugOptions.instance.network.client.mainLoop.getValue()) {
         d.type.onClientPacket(d.buffer);
      }
   }

   public static void receiveAddBrokenGlass(ByteBufferReader bb, short packetType) {
      int x = bb.getInt();
      int y = bb.getInt();
      int z = bb.getInt();
      IsoGridSquare sq = IsoWorld.instance.currentCell.getGridSquare(x, y, z);
      if (sq != null) {
         sq.addBrokenGlass();
      }
   }

   public static void sendBrokenGlass(IsoGridSquare sq) {
      AddBrokenGlassPacket packet = new AddBrokenGlassPacket();
      packet.set(sq);
      ByteBufferWriter b = connection.startPacket();
      PacketType.AddBrokenGlass.doPacket(b);
      packet.write(b);
      PacketType.AddBrokenGlass.send(connection);
   }

   public static void sendPlayerDamage(IsoPlayer player) {
      INetworkPacket.send(PacketType.PlayerDamage, player);
   }

   public static void sendBigWaterSplash(int x, int y, float dx, float dy) {
      ByteBufferWriter b = connection.startPacket();
      PacketType.StartFishSplash.doPacket(b);
      b.putInt(x);
      b.putInt(y);
      b.putFloat(dx);
      b.putFloat(dy);
      PacketType.StartFishSplash.send(connection);
   }

   public static void receiveBigWaterSplash(ByteBufferReader bb, short packetType) {
      int x = bb.getInt();
      int y = bb.getInt();
      float dx = bb.getFloat();
      float dy = bb.getFloat();
      IsoGridSquare sq = IsoWorld.instance.currentCell.getGridSquare(x, y, 0);
      if (sq != null) {
         sq.startWaterSplash(true, dx, dy);
      }
   }

   public static void sendFishingDataRequest() {
      ByteBufferWriter b = connection.startPacket();
      PacketType.FishingData.doPacket(b);
      PacketType.FishingData.send(connection);
   }

   public static void receiveFishingData(ByteBufferReader bb, short packetType) {
      FishSchoolManager.getInstance().receiveFishingData(bb);
   }

   public static boolean IsClientPaused() {
      return isPaused;
   }

   public static void setIsClientPaused(boolean val) {
      isPaused = val;
   }

   public static void receiveChatMessageToPlayer(ByteBufferReader bb, short packetType) {
      ChatManager.getInstance().processChatMessagePacket(bb);
   }

   public static void receivePlayerConnectedToChat(ByteBufferReader bb, short packetType) {
      ChatManager.getInstance().setFullyConnected();
   }

   public static void receivePlayerJoinChat(ByteBufferReader bb, short packetType) {
      ChatManager.getInstance().processJoinChatPacket(bb);
   }

   public static void receiveInvMngRemoveItem(ByteBufferReader bb, short packetType) {
      int itemId = bb.getInt();
      InventoryItem item = IsoPlayer.getInstance().getInventory().getItemWithIDRecursiv(itemId);
      if (item == null) {
         DebugLog.log("ERROR: invMngRemoveItem can not find " + itemId + " item.");
      } else {
         IsoPlayer.getInstance().removeWornItem(item);
         if (item.getCategory().equals("Clothing")) {
            LuaEventManager.triggerEvent("OnClothingUpdated", IsoPlayer.getInstance());
         }

         if (item == IsoPlayer.getInstance().getPrimaryHandItem()) {
            IsoPlayer.getInstance().setPrimaryHandItem(null);
            LuaEventManager.triggerEvent("OnClothingUpdated", IsoPlayer.getInstance());
         } else if (item == IsoPlayer.getInstance().getSecondaryHandItem()) {
            IsoPlayer.getInstance().setSecondaryHandItem(null);
            LuaEventManager.triggerEvent("OnClothingUpdated", IsoPlayer.getInstance());
         }

         boolean result = IsoPlayer.getInstance().getInventory().removeItemWithIDRecurse(itemId);
         if (!result) {
            DebugLog.log("ERROR: GameClient.invMngRemoveItem can not remove item " + itemId);
         }
      }
   }

   public static void receiveInvMngGetItem(ByteBufferReader bb, short packetType) throws IOException {
      int caller = bb.getShort();
      InventoryItem item = null;

      try {
         item = InventoryItem.loadItem(bb.bb, 249);
      } catch (Exception ex) {
         DebugType.General.printException(ex, LogSeverity.Error);
      }

      if (item != null) {
         IsoPlayer.getInstance().getInventory().addItem(item);
      }
   }

   public static void receiveInvMngReqItem(ByteBufferReader bb, short packetType) throws IOException {
      int itemId = 0;
      String type = null;
      if (bb.getBoolean()) {
         type = bb.getUTF();
      } else {
         itemId = bb.getInt();
      }

      short askingPlayerId = bb.getShort();
      InventoryItem item;
      if (type == null) {
         item = IsoPlayer.getInstance().getInventory().getItemWithIDRecursiv(itemId);
         if (item == null) {
            DebugLog.log("ERROR: invMngReqItem can not find " + itemId + " item.");
            return;
         }
      } else {
         item = InventoryItemFactory.CreateItem(type);
      }

      if (item != null) {
         if (type == null) {
            IsoPlayer.getInstance().removeWornItem(item);
            if (item.getCategory().equals("Clothing")) {
               LuaEventManager.triggerEvent("OnClothingUpdated", IsoPlayer.getInstance());
            }

            if (item == IsoPlayer.getInstance().getPrimaryHandItem()) {
               IsoPlayer.getInstance().setPrimaryHandItem(null);
               LuaEventManager.triggerEvent("OnClothingUpdated", IsoPlayer.getInstance());
            } else if (item == IsoPlayer.getInstance().getSecondaryHandItem()) {
               IsoPlayer.getInstance().setSecondaryHandItem(null);
               LuaEventManager.triggerEvent("OnClothingUpdated", IsoPlayer.getInstance());
            }

            IsoPlayer.getInstance().getInventory().removeItemWithIDRecurse(item.getID());
         } else {
            IsoPlayer.getInstance().getInventory().RemoveOneOf(type.split("\\.")[1]);
         }

         ByteBufferWriter b = connection.startPacket();
         PacketType.InvMngGetItem.doPacket(b);
         b.putShort(askingPlayerId);
         item.saveWithSize(b.bb, false);
         PacketType.InvMngGetItem.send(connection);
      }
   }

   public static void invMngRequestItem(int itemId, String itemType, short playerID, String username) {
      ByteBufferWriter b = connection.startPacket();
      PacketType.InvMngReqItem.doPacket(b);
      if (b.putBoolean(itemType != null)) {
         b.putUTF(itemType);
      } else {
         b.putInt(itemId);
      }

      b.putShort(IsoPlayer.getInstance().getOnlineID());
      b.putShort(playerID);
      PacketType.InvMngReqItem.send(connection);
   }

   public static void invMngRequestRemoveItem(int itemId, short playerID, String username) {
      ByteBufferWriter b = connection.startPacket();
      PacketType.InvMngRemoveItem.doPacket(b);
      b.putInt(itemId);
      b.putShort(playerID);
      PacketType.InvMngRemoveItem.send(connection);
   }

   public static void invMngRequestUpdateItem(InventoryItem item, short playerID) {
      ByteBufferWriter b = connection.startPacket();
      PacketType.InvMngUpdateItem.doPacket(b);
      b.putShort(playerID);

      try {
         item.saveWithSize(b.bb, true);
         PacketType.InvMngUpdateItem.send(connection);
      } catch (Exception e) {
         connection.cancelPacket();
      }
   }

   public static void receiveChangeTextColor(ByteBufferReader bb, short packetType) {
      short id = bb.getShort();
      IsoPlayer player = IDToPlayerMap.get(id);
      if (player != null) {
         float r = bb.getFloat();
         float g = bb.getFloat();
         float b = bb.getFloat();
         player.setSpeakColourInfo(new ColorInfo(r, g, b, 1.0F));
      }
   }

   public static void receivePlaySoundEveryPlayer(ByteBufferReader bb, short packetType) {
      String name = bb.getUTF();
      int x = bb.getInt();
      int y = bb.getInt();
      int z = bb.getInt();
      DebugLog.log(DebugType.Sound, "sound: received " + name + " at " + x + "," + y + "," + z);
      if (!Core.soundDisabled) {
         FMOD_STUDIO_EVENT_DESCRIPTION eventDescription = FMODManager.instance.getEventDescription(name);
         if (eventDescription == null) {
            return;
         }

         long inst = javafmod.FMOD_Studio_System_CreateEventInstance(eventDescription.address);
         if (inst <= 0L) {
            return;
         }

         javafmod.FMOD_Studio_EventInstance_SetVolume(inst, Core.getInstance().getOptionAmbientVolume() / 20.0F);
         javafmod.FMOD_Studio_EventInstance3D(inst, pzopt.BugFixes.SOUND_HEIGHTS ? x + 0.5F : x, pzopt.BugFixes.SOUND_HEIGHTS ? y + 0.5F : y, pzopt.BugFixes.SOUND_HEIGHTS ? z * 3.0F : z); // pzopt: bugfix 419, a storey is 3 units in FMOD
         if (pzopt.Sound3D.ENABLED) pzopt.Sound3D.watch(inst); // pzopt: sound3d, an event without an emitter
         javafmod.FMOD_Studio_StartEvent(inst);
         javafmod.FMOD_Studio_ReleaseEventInstance(inst);
      }
   }

   public static void receiveAddAlarm(ByteBufferReader bb, short packetType) {
      int x = bb.getInt();
      int y = bb.getInt();
      DebugLog.log(DebugType.Multiplayer, "ReceiveAlarm at [ " + x + " , " + y + " ]");
      IsoGridSquare sq = IsoWorld.instance.currentCell.getGridSquare(x, y, 0);
      if (sq != null && sq.getBuilding() != null && sq.getBuilding().getDef() != null) {
         sq.getBuilding().getDef().alarmed = true;
         AmbientStreamManager.instance.doAlarm(sq.room.def);
      }
   }

   public static void receiveToxicBuilding(ByteBufferReader bb, short packetType) {
      int x = bb.getInt();
      int y = bb.getInt();
      boolean toxic = bb.getBoolean();
      DebugLog.log(DebugType.Multiplayer, "Receive Toxic Building at [ " + x + " , " + y + " Toxic: " + toxic + " ]");
      IsoGridSquare sq = IsoWorld.instance.currentCell.getGridSquare(x, y, 0);
      if (sq != null && sq.getBuilding() != null && sq.getBuilding().getDef() != null) {
         sq.getBuilding().setToxic(toxic);
      }
   }

   static void receiveConstructedZone(ByteBufferReader bb, short packetType) {
      int x = bb.getInt();
      int y = bb.getInt();
      int z = bb.getInt();
      Zone zone = IsoWorld.instance.metaGrid.getZoneAt(x, y, z);
      if (zone != null) {
         zone.setHaveConstruction(true);
      }
   }

   static void receiveZombieDescriptors(ByteBufferReader bb, short packetType) {
      try {
         Descriptor sharedDesc = new Descriptor();
         sharedDesc.load(bb, 249);
         SharedDescriptors.registerPlayerZombieDescriptor(sharedDesc);
      } catch (Exception ex) {
         DebugType.General.printException(ex, LogSeverity.Error);
      }
   }

   public void sendGetAnimalTracks(IsoGameCharacter character) {
      INetworkPacket.send(PacketType.AnimalTracks, character);
   }

   static void receivePing(ByteBufferReader bb, short packetType) {
      String ip = bb.getUTF();
      String users = bb.getInt() - 1 + "/" + bb.getInt();
      LuaEventManager.triggerEvent("ServerPinged", ip, users);
      connection.forceDisconnect("receive-ping");
      askPing = false;
   }

   public static void sendChangeSafety(Safety safety) {
      ByteBufferWriter bbw = connection.startPacket();
      PacketType.ChangeSafety.doPacket(bbw);

      try {
         SafetyPacket packet = new SafetyPacket(safety);
         packet.write(bbw);
         PacketType.ChangeSafety.send(connection);
      } catch (Exception e) {
         connection.cancelPacket();
         DebugType.Multiplayer.printException(e, "SendChangeSafety: failed", LogSeverity.Error);
      }
   }

   public void addDisconnectPacket(int packet) {
      synchronized (this.delayedDisconnect) {
         this.delayedDisconnect.add(packet);
      }

      ConnectionManager.log("disconnect", String.valueOf(packet), connection);
   }

   public void connectionLost() {
      this.connectionLost = true;
      positions.clear();
      WorldMapRemotePlayers.instance.Reset();
   }

   public static void SendCommandToServer(String command) {
      if (ServerOptions.clientOptionsList == null) {
         ServerOptions.initClientCommandsHelp();
      }

      if (command.startsWith("/roll")) {
         try {
            int roll = Integer.parseInt(command.split(" ")[1]);
            if (roll > 100) {
               ChatManager.getInstance().showServerChatMessage(ServerOptions.clientOptionsList.get("roll"));
               return;
            }
         } catch (Exception e) {
            ChatManager.getInstance().showServerChatMessage(ServerOptions.clientOptionsList.get("roll"));
            return;
         }

         if (!IsoPlayer.getInstance().getInventory().contains("Dice") && !connection.getRole().hasCapability(Capability.GeneralCheats)) {
            ChatManager.getInstance().showServerChatMessage(ServerOptions.clientOptionsList.get("roll"));
            return;
         }
      }

      if (command.startsWith("/card")
         && !IsoPlayer.getInstance().getInventory().contains("CardDeck")
         && !connection.getRole().hasCapability(Capability.GeneralCheats)) {
         ChatManager.getInstance().showServerChatMessage(ServerOptions.clientOptionsList.get("card"));
      } else {
         if (command.startsWith("/list")) {
            String[] args = command.split(" ");
            if (args.length == 2) {
               ChatManager.getInstance().showServerChatMessage(ListCommand.List(args[1]));
            }
         }

         if (command.startsWith("/log ")) {
            String tabTitleID = ChatManager.getInstance().getFocusTab().getTitleID();
            if ("UI_chat_admin_tab_title_id".equals(tabTitleID)) {
               ByteBufferWriter b = connection.startPacket();
               PacketType.ReceiveCommand.doPacket(b);
               b.putUTF(command);
               PacketType.ReceiveCommand.send(connection);
            } else if ("UI_chat_main_tab_title_id".equals(tabTitleID)) {
               String[] args = command.split(" ");
               if (args.length == 3) {
                  ChatManager.getInstance().showServerChatMessage(LogCommand.process(args[1], args[2]));
               }
            }
         } else {
            ByteBufferWriter b = connection.startPacket();
            PacketType.ReceiveCommand.doPacket(b);
            b.putUTF(command);
            PacketType.ReceiveCommand.send(connection);
         }
      }
   }

   private boolean gameLoadingDealWithNetData(ZomboidNetData d) {
      try {
         return d.type.onClientLoadingPacket(d.buffer);
      } catch (Exception ex) {
         DebugType.Network.printException(ex, LogSeverity.Error, "Error with packet of type: %s", d.type);
         ZomboidNetDataPool.instance.discard(d);
         return true;
      }
   }

   static void receiveStartRain(ByteBufferReader bb, short packetType) {
      RainManager.setRandRainMin(bb.getInt());
      RainManager.setRandRainMax(bb.getInt());
      RainManager.startRaining();
      RainManager.rainDesiredIntensity = bb.getFloat();
   }

   public static void receiveStopRain(ByteBufferReader bb, short packetType) {
      RainManager.stopRaining();
   }

   public static void receiveWeather(ByteBufferReader bb, short packetType) {
      WeatherPacket packet = new WeatherPacket();
      packet.parse(bb, connection);
   }

   public static void receiveWorldMapPlayerPosition(ByteBufferReader bb, short packetType) {
      tempShortList.clear();
      boolean isFullUpdate = bb.getBoolean();
      int count = bb.getShort();

      for (int i = 0; i < count; i++) {
         short playerID = bb.getShort();
         WorldMapRemotePlayer remotePlayer = WorldMapRemotePlayers.instance.getOrCreatePlayerByID(playerID);
         if (isFullUpdate) {
            short changeCount = bb.getShort();
            String username = bb.getUTF();
            String forename = bb.getUTF();
            String surname = bb.getUTF();
            String accessLevel = bb.getUTF();
            int rolePower = bb.getInt();
            float x = bb.getFloat();
            float y = bb.getFloat();
            boolean invisible = bb.getBoolean();
            boolean disguised = bb.getBoolean();
            boolean seesInvisiblePlayers = bb.getBoolean();
            remotePlayer.setFullData(changeCount, username, forename, surname, accessLevel, rolePower, x, y, invisible, disguised, seesInvisiblePlayers);
            if (positions.containsKey(playerID)) {
               positions.get(playerID).set(x, y);
            } else {
               positions.put(playerID, new Vector2(x, y));
            }

            if (ServerOptions.getInstance().hideDisguisedUserName.getValue() || ServerOptions.getInstance().usernameDisguises.getValue()) {
               IsoPlayer player = IDToPlayerMap.get(playerID);
               if (player != null) {
                  player.updateDisguisedState();
                  remotePlayer.setPlayer(player);
               }
            }
         } else {
            short changeCount = bb.getShort();
            float x = bb.getFloat();
            float y = bb.getFloat();
            if (remotePlayer.getChangeCount() != changeCount) {
               tempShortList.add(playerID);
            } else {
               remotePlayer.setPosition(x, y);
               if (positions.containsKey(playerID)) {
                  positions.get(playerID).set(x, y);
               } else {
                  positions.put(playerID, new Vector2(x, y));
               }
            }
         }
      }

      if (!tempShortList.isEmpty()) {
         ByteBufferWriter b = connection.startPacket();
         PacketType.WorldMapPlayerPosition.doPacket(b);
         b.putShort(tempShortList.size());

         for (int i = 0; i < tempShortList.size(); i++) {
            b.putShort(tempShortList.get(i));
         }

         PacketType.WorldMapPlayerPosition.send(connection);
      }
   }

   static void receiveClientCommand(ByteBufferReader bb, short packetType) {
      String module = bb.getUTF();
      String command = bb.getUTF();
      boolean hasArgs = bb.getBoolean();
      KahluaTable tbl = null;
      if (hasArgs) {
         tbl = LuaManager.platform.newTable();

         try {
            TableNetworkUtils.load(tbl, bb);
         } catch (Exception ex) {
            DebugType.General.printException(ex, LogSeverity.Error);
            return;
         }
      }

      LuaEventManager.triggerEvent("OnServerCommand", module, command, tbl);
   }

   public static void receiveWorldMap(ByteBufferReader bb, short packetType) throws IOException {
      WorldMapClient.instance.receive(bb);
   }

   public void setRequest(GameClient.RequestState request) {
      this.request = request;
   }

   public void GameLoadingRequestData() {
      RequestDataPacket packet = new RequestDataPacket();
      this.request = GameClient.RequestState.Start;

      while (this.request != GameClient.RequestState.Complete) {
         if (this.request == GameClient.RequestState.Start) {
            packet.setRequest();
            ByteBufferWriter bb = connection.startPacket();
            PacketType.RequestData.doPacket(bb);
            packet.write(bb);
            PacketType.RequestData.send(connection);
            this.request = GameClient.RequestState.Loading;
         }

         try {
            Thread.sleep(30L);
         } catch (InterruptedException ex) {
            DebugType.Multiplayer.printException(ex, "GameLoadingRequestData sleep error", LogSeverity.Error);
         }
      }
   }

   public static void receiveSendCustomColor(ByteBufferReader bb, short packetType) {
      int x = bb.getInt();
      int y = bb.getInt();
      int z = bb.getInt();
      int index = bb.getInt();
      IsoGridSquare sq = IsoWorld.instance.currentCell.getGridSquare(x, y, z);
      if (sq == null) {
         instance.delayPacket(x, y, z);
      } else {
         if (sq != null && index < sq.getObjects().size()) {
            IsoObject o = sq.getObjects().get(index);
            if (o != null) {
               o.setCustomColor(new ColorInfo(bb.getFloat(), bb.getFloat(), bb.getFloat(), bb.getFloat()));
            }
         }
      }
   }

   public static void receiveUpdateItemSprite(ByteBufferReader bb, short packetType) {
      int bbbb = bb.getInt();
      String spriteName = bb.getUTF();
      int x = bb.getInt();
      int y = bb.getInt();
      int z = bb.getInt();
      int index = bb.getInt();
      IsoGridSquare sq = IsoWorld.instance.currentCell.getGridSquare(x, y, z);
      if (sq == null) {
         instance.delayPacket(x, y, z);
      } else {
         if (sq != null && index < sq.getObjects().size()) {
            try {
               IsoObject o = sq.getObjects().get(index);
               if (o != null) {
                  boolean hitByCar = o.sprite != null
                     && o.sprite.getProperties().has("HitByCar")
                     && o.sprite.getProperties().get(IsoPropertyType.DAMAGED_SPRITE) != null
                     && !o.sprite.getProperties().get(IsoPropertyType.DAMAGED_SPRITE).isEmpty();
                  o.sprite = IsoSpriteManager.instance.getSprite(bbbb);
                  if (o.sprite == null && !spriteName.isEmpty()) {
                     o.setSprite(spriteName);
                  }

                  o.RemoveAttachedAnims();
                  int count = bb.getByte() & 255;

                  for (int i = 0; i < count; i++) {
                     int id = bb.getInt();
                     IsoSprite spr = IsoSpriteManager.instance.getSprite(id);
                     if (spr != null) {
                        o.AttachExistingAnim(spr, 0, 0, false, 0, false, 0.0F);
                     }
                  }

                  if (o instanceof IsoThumpable isoThumpable && hitByCar && (o.sprite == null || !o.sprite.getProperties().has("HitByCar"))) {
                     isoThumpable.setBlockAllTheSquare(false);
                  }

                  sq.RecalcAllWithNeighbours(true);
                  sq.invalidateRenderChunkLevel(256L);
               }
            } catch (Exception var15) {
            }
         }
      }
   }

   private KahluaTable copyTable(KahluaTable orig) {
      KahluaTable copy = LuaManager.platform.newTable();
      KahluaTableIterator it = orig.iterator();

      while (it.advance()) {
         Object key = it.getKey();
         Object value = it.getValue();
         if (value instanceof KahluaTable kahluaTable) {
            copy.rawset(key, this.copyTable(kahluaTable));
         } else {
            copy.rawset(key, value);
         }
      }

      return copy;
   }

   public KahluaTable getServerSpawnRegions() {
      return this.copyTable(this.serverSpawnRegions);
   }

   public static void sendZombieHit(IsoZombie wielder, IsoPlayer target, boolean didDamage, String hitReaction, int bodyPart) {
      boolean targetIsLocal = target.isLocalPlayer();
      boolean wielderIsLocal = !wielder.isRemoteZombie();
      if (wielderIsLocal && targetIsLocal) {
         ByteBufferWriter bbw = connection.startPacket();

         try {
            PacketType.ZombieHitPlayer.doPacket(bbw);
            ZombieHitPlayerPacket packet = new ZombieHitPlayerPacket();
            packet.set(wielder, target, didDamage, hitReaction, bodyPart);
            packet.write(bbw);
            PacketType.ZombieHitPlayer.send(connection);
         } catch (Exception e) {
            connection.cancelPacket();
            DebugType.Multiplayer.printException(e, "SendHitCharacter: failed", LogSeverity.Error);
         }
      }
   }

   public static void sendAttackCollisionCheck(IsoPlayer wielder, HandWeapon weapon, int hitCount) {
      AttackCollisionCheckPacket packet = new AttackCollisionCheckPacket();
      packet.set(wielder, weapon, hitCount);
      ByteBufferWriter bbw = connection.startPacket();
      PacketType.AttackCollisionCheckPacket.doPacket(bbw);
      packet.write(bbw);
      PacketType.AttackCollisionCheckPacket.send(connection);
   }

   public static void sendForageItemFound(IsoPlayer player, String type, float amount) {
      INetworkPacket.send(PacketType.ForageItemFound, player, type, amount);
   }

   public static void sendPlayerHit(
      IsoGameCharacter wielder,
      IsoObject target,
      HandWeapon weapon,
      float damage,
      boolean ignoreDamage,
      float range,
      boolean isCriticalHit,
      List<TracerInfo> tracers,
      boolean helmetFall,
      boolean hitHead,
      boolean hitLegs,
      boolean removeKnife
   ) {
      if (client) {
         if (wielder.isLocal()) {
            if (target == null) {
               INetworkPacket.send(PacketType.PlayerHitSquare, wielder, weapon, ignoreDamage, isCriticalHit, tracers);
            } else if (target instanceof IsoAnimal) {
               INetworkPacket.send(PacketType.PlayerHitAnimal, wielder, weapon, ignoreDamage, isCriticalHit, tracers, target, damage, range, hitHead);
            } else if (target instanceof IsoPlayer) {
               INetworkPacket.send(PacketType.PlayerHitPlayer, wielder, weapon, ignoreDamage, isCriticalHit, tracers, target, damage, range, hitHead, hitLegs);
            } else if (target instanceof IsoZombie) {
               INetworkPacket.send(
                  PacketType.PlayerHitZombie,
                  wielder,
                  weapon,
                  ignoreDamage,
                  isCriticalHit,
                  tracers,
                  target,
                  damage,
                  range,
                  helmetFall,
                  hitHead,
                  hitLegs,
                  removeKnife
               );
            } else if (target instanceof BaseVehicle) {
               INetworkPacket.send(PacketType.PlayerHitVehicle, wielder, weapon, ignoreDamage, isCriticalHit, tracers, target, damage);
            } else {
               INetworkPacket.send(PacketType.PlayerHitObject, wielder, weapon, ignoreDamage, isCriticalHit, tracers, target);
            }
         }
      }
   }

   public static void sendVehicleHit(
      IsoPlayer wielder, IsoGameCharacter target, BaseVehicle vehicle, float damage, boolean isTargetHitFromBehind, float vehicleSpeed
   ) {
      ByteBufferWriter bbw = connection.startPacket();

      try {
         if (target instanceof IsoAnimal isoAnimal) {
            PacketType.VehicleHitAnimal.doPacket(bbw);
            VehicleHitAnimalPacket packet = new VehicleHitAnimalPacket();
            packet.set(wielder, isoAnimal, vehicle, damage, isTargetHitFromBehind, vehicleSpeed);
            packet.write(bbw);
            PacketType.VehicleHitAnimal.send(connection);
         } else if (target instanceof IsoPlayer isoPlayer) {
            PacketType.VehicleHitPlayer.doPacket(bbw);
            VehicleHitPlayerPacket packet = new VehicleHitPlayerPacket();
            packet.set(wielder, isoPlayer, vehicle, damage, isTargetHitFromBehind, vehicleSpeed);
            packet.write(bbw);
            PacketType.VehicleHitPlayer.send(connection);
         } else if (target instanceof IsoZombie isoZombie) {
            PacketType.VehicleHitZombie.doPacket(bbw);
            VehicleHitZombiePacket packet = new VehicleHitZombiePacket();
            packet.set(wielder, isoZombie, vehicle, damage, isTargetHitFromBehind, vehicleSpeed);
            packet.write(bbw);
            PacketType.VehicleHitZombie.send(connection);
         } else {
            DebugType.Multiplayer
               .warn(String.format("SendHitVehicle: unknown target type (wielder=%s, target=%s)", wielder.getClass().getName(), target.getClass().getName()));
         }
      } catch (Exception e) {
         connection.cancelPacket();
         DebugType.Multiplayer.printException(e, "SendHitVehicle: failed", LogSeverity.Error);
      }
   }

   public static void sendEatBody(IsoZombie zombie, IsoMovingObject target) {
      ByteBufferWriter b = connection.startPacket();
      PacketType.EatBody.doPacket(b);

      try {
         b.putShort(zombie.getOnlineID());
         if (target instanceof IsoDeadBody bodyToEat) {
            b.putByte(1);
            b.putBoolean(zombie.getVariableBoolean("onknees"));
            b.putFloat(zombie.getEatSpeed());
            b.putFloat(zombie.getStateEventDelayTimer());
            b.putInt(bodyToEat.getStaticMovingObjectIndex());
            b.putFloat(bodyToEat.getSquare().getX());
            b.putFloat(bodyToEat.getSquare().getY());
            b.putFloat(bodyToEat.getSquare().getZ());
         } else if (target instanceof IsoPlayer isoPlayer) {
            b.putByte(2);
            b.putBoolean(zombie.getVariableBoolean("onknees"));
            b.putFloat(zombie.getEatSpeed());
            b.putFloat(zombie.getStateEventDelayTimer());
            b.putShort(isoPlayer.getOnlineID());
         } else {
            b.putByte(0);
         }

         if (Core.debug) {
            DebugLog.log(DebugType.Multiplayer, "SendEatBody");
         }

         PacketType.EatBody.send(connection);
      } catch (Exception e) {
         DebugType.Multiplayer.printException(e, "SendEatBody: failed", LogSeverity.Error);
         connection.cancelPacket();
      }
   }

   public static void receiveEatBody(ByteBufferReader bb, short packetType) {
      try {
         short zombieID = bb.getShort();
         byte type = bb.getByte();
         if (Core.debug) {
            DebugLog.log(DebugType.Multiplayer, String.format("ReceiveEatBody: zombie=%d type=%d", zombieID, type));
         }

         IsoZombie zombie = IDToZombieMap.get(zombieID);
         if (zombie == null) {
            DebugType.Multiplayer.error("ReceiveEatBody: zombie " + zombieID + " not found");
            return;
         }

         if (type == 1) {
            boolean isOnKnees = bb.getBoolean();
            float eatSpeed = bb.getFloat();
            float stateEventDelayTimer = bb.getFloat();
            int index = bb.getInt();
            float x = bb.getFloat();
            float y = bb.getFloat();
            float z = bb.getFloat();
            IsoGridSquare sq = IsoWorld.instance.currentCell.getGridSquare(x, y, z);
            if (sq == null) {
               DebugType.Multiplayer.error("ReceiveEatBody: incorrect square");
               return;
            }

            if (index >= 0 && index < sq.getStaticMovingObjects().size()) {
               IsoDeadBody isoDeadBody = (IsoDeadBody)sq.getStaticMovingObjects().get(index);
               if (isoDeadBody != null) {
                  zombie.setTarget(null);
                  zombie.setEatBodyTarget(isoDeadBody, true, eatSpeed);
                  zombie.setVariable("onknees", isOnKnees);
                  zombie.setStateEventDelayTimer(stateEventDelayTimer);
               } else {
                  DebugType.Multiplayer.error("ReceiveEatBody: no corpse with index " + index + " on square");
               }
            } else {
               DebugType.Multiplayer.error("ReceiveEatBody: no corpse on square");
            }
         } else if (type == 2) {
            boolean isOnKnees = bb.getBoolean();
            float eatSpeed = bb.getFloat();
            float stateEventDelayTimer = bb.getFloat();
            short playerID = bb.getShort();
            IsoPlayer player = IDToPlayerMap.get(playerID);
            if (player == null) {
               DebugType.Multiplayer.error("ReceiveEatBody: player " + playerID + " not found");
               return;
            }

            zombie.setTarget(null);
            zombie.setEatBodyTarget(player, true, eatSpeed);
            zombie.setVariable("onknees", isOnKnees);
            zombie.setStateEventDelayTimer(stateEventDelayTimer);
         } else {
            zombie.setEatBodyTarget(null, false);
         }
      } catch (Exception e) {
         DebugType.Multiplayer.printException(e, "ReceiveEatBody: failed", LogSeverity.Error);
      }
   }

   public static void receiveSyncRadioData(ByteBufferReader bb, short packetType) {
      short onlineId = bb.getShort();
      VoiceManagerData d = VoiceManagerData.get(onlineId);
      synchronized (d.radioData) {
         d.isCanHearAll = bb.getBoolean();
         int radioDataSize = (short)bb.getInt();
         d.radioData.clear();

         for (int i = 0; i < radioDataSize / 4; i++) {
            int freq = bb.getInt();
            int distance = bb.getInt();
            int x = bb.getInt();
            int y = bb.getInt();
            d.radioData.add(new RadioData(freq, distance, x, y));
         }
      }
   }

   public void sendWorldSound(WorldSound sound) {
      INetworkPacket.send(PacketType.WorldSoundPacket, sound);
   }

   public void sendLoginQueueRequest() {
      ByteBufferWriter bb2 = connection.startPacket();
      PacketType.LoginQueueRequest.doPacket(bb2);
      PacketType.LoginQueueRequest.send(connection);
      ConnectionManager.log("send-packet", "login-queue-request", connection);
   }

   public void sendLoginQueueDone(long dt) {
      INetworkPacket.send(PacketType.LoginQueueDone, dt);
      ConnectionManager.log("send-packet", "login-queue-done", connection);
   }

   public static boolean canSeePlayerStats() {
      return connection.getRole().hasCapability(Capability.CanSeePlayersStats);
   }

   public void sendPersonalColor(IsoPlayer player) {
      ByteBufferWriter b = connection.startPacket();
      PacketType.ChangeTextColor.doPacket(b);
      b.putShort(player.getIndex());
      b.putFloat(Core.getInstance().getMpTextColor().r);
      b.putFloat(Core.getInstance().getMpTextColor().g);
      b.putFloat(Core.getInstance().getMpTextColor().b);
      PacketType.ChangeTextColor.send(connection);
   }

   public void sendChangedPlayerStats(IsoPlayer otherPlayer) {
      ByteBufferWriter b = connection.startPacket();
      PacketType.ChangePlayerStats.doPacket(b);
      otherPlayer.createPlayerStats(b, username);
      PacketType.ChangePlayerStats.send(connection);
   }

   public static void receiveChangePlayerStats(ByteBufferReader bb, short packetType) {
      short id = bb.getShort();
      IsoPlayer player = IDToPlayerMap.get(id);
      if (player != null) {
         String adminUserName = bb.getUTF();
         player.setPlayerStats(bb, adminUserName);
         allChatMuted = player.isAllChatMuted();
      }
   }

   public void sendPlayerConnect(IsoPlayer player) {
      player.setOnlineID((short)-1);
      connection.setUserName(player.username);
      INetworkPacket.send(PacketType.PlayerConnect, player);
      allChatMuted = player.isAllChatMuted();
      sendPerks(player);
      player.updateEquippedRadioFreq();
      this.playerConnectSent = true;
      INetworkPacket.send(PacketType.TimeSync);
      ConnectionManager.log("send-packet", "player-connect", connection);
   }

   public static void sendCreatePlayer(byte playerIndex) {
      INetworkPacket.send(PacketType.CreatePlayer, playerIndex);
   }

   public void sendPlayer2(IsoPlayer isoPlayer) {
      if (client && isoPlayer.isLocalPlayer()) {
         if (isoPlayer.getNetworkCharacterAI().isReliable()) {
            this.sendPlayer(isoPlayer);
         }

         PlayerPacket packet = isoPlayer.getNetworkCharacterAI().getPlayerPacket();
         PacketType packetType = packet.set(isoPlayer);
         if (packetType != null) {
            packet.sendToServer(packetType);
         }
      }
   }

   public void sendPlayer(IsoPlayer isoPlayer) {
      isoPlayer.getNetworkCharacterAI().needToUpdate();
   }

   public void heartBeat() {
      count++;
   }

   public static IsoZombie getZombie(short id) {
      return IDToZombieMap.get(id);
   }

   public static void sendPlayerExtraInfo(IsoPlayer p) {
      INetworkPacket.send(PacketType.ExtraInfo, p);
   }

   public void setResetID(int resetId) {
      this.resetId = 0;
      this.loadResetID();
      if (this.resetId != resetId) {
         ArrayList<String> preserveFiles = new ArrayList<>();
         preserveFiles.add("map_symbols.bin");
         preserveFiles.add("map_visited.bin");
         preserveFiles.add("recorded_media.bin");

         for (int i = 0; i < preserveFiles.size(); i++) {
            try {
               File srcFile = ZomboidFileSystem.instance.getFileInCurrentSave(preserveFiles.get(i));
               if (srcFile.exists()) {
                  File dstFile = new File(ZomboidFileSystem.instance.getCacheDir() + File.separator + preserveFiles.get(i));
                  if (dstFile.exists()) {
                     dstFile.delete();
                  }

                  srcFile.renameTo(dstFile);
               }
            } catch (Exception ex) {
               ExceptionLogger.logException(ex);
            }
         }

         DebugLog.log("server was reset, deleting " + Core.gameMode + File.separator + Core.gameSaveWorld);
         GlobalObject.deleteSave(Core.gameMode + File.separator + Core.gameSaveWorld);
         GlobalObject.createWorld(Core.gameSaveWorld);

         for (int i = 0; i < preserveFiles.size(); i++) {
            try {
               File srcFile = ZomboidFileSystem.instance.getFileInCurrentSave(preserveFiles.get(i));
               File dstFile = new File(ZomboidFileSystem.instance.getCacheDir() + File.separator + preserveFiles.get(i));
               if (dstFile.exists()) {
                  dstFile.renameTo(srcFile);
               }
            } catch (Exception ex) {
               ExceptionLogger.logException(ex);
            }
         }
      }

      this.resetId = resetId;
      this.saveResetID();
   }

   public void loadResetID() {
      File inFile = ZomboidFileSystem.instance.getFileInCurrentSave("serverid.dat");
      if (inFile.exists()) {
         FileInputStream inStream = null;

         try {
            inStream = new FileInputStream(inFile);
         } catch (FileNotFoundException e) {
            DebugType.General.printException(e, LogSeverity.Error);
         }

         DataInputStream input = new DataInputStream(inStream);

         try {
            this.resetId = input.readInt();
         } catch (IOException e) {
            DebugType.General.printException(e, LogSeverity.Error);
         }

         try {
            inStream.close();
         } catch (IOException e) {
            DebugType.General.printException(e, LogSeverity.Error);
         }
      }
   }

   private void saveResetID() {
      File inFile = ZomboidFileSystem.instance.getFileInCurrentSave("serverid.dat");
      FileOutputStream inStream = null;

      try {
         inStream = new FileOutputStream(inFile);
      } catch (FileNotFoundException e) {
         DebugType.General.printException(e, LogSeverity.Error);
      }

      DataOutputStream input = new DataOutputStream(inStream);

      try {
         input.writeInt(this.resetId);
      } catch (IOException e) {
         DebugType.General.printException(e, LogSeverity.Error);
      }

      try {
         inStream.close();
      } catch (IOException e) {
         DebugType.General.printException(e, LogSeverity.Error);
      }
   }

   public ArrayList<IsoPlayer> getPlayers() {
      if (!this.idMapDirty) {
         return this.players;
      }

      this.players.clear();
      this.players.addAll(IDToPlayerMap.values());
      this.idMapDirty = false;
      return this.players;
   }

   public static void receiveSyncIsoObject(ByteBufferReader bb, short packetType) {
      if (DebugOptions.instance.network.client.syncIsoObject.getValue()) {
         int x = bb.getInt();
         int y = bb.getInt();
         int z = bb.getInt();
         byte index = bb.getByte();
         byte exist = bb.getByte();
         byte state = bb.getByte();
         if (exist != 2) {
         }

         if (exist == 1) {
            IsoGridSquare sq = IsoWorld.instance.currentCell.getGridSquare(x, y, z);
            if (sq == null) {
               return;
            }

            if (index >= 0 && index < sq.getObjects().size()) {
               sq.getObjects().get(index).syncIsoObject(true, state, null, bb);
            } else {
               DebugType.Network.warn("SyncIsoObject: index=" + index + " is invalid x,y,z=" + x + "," + y + "," + z);
            }
         }
      }
   }

   private static void skipPacket(ByteBuffer bb, short packetType) {
   }

   public static void receivePlayerTimeout(short playerID) {
      WorldMapRemotePlayers.instance.removePlayerByID(playerID);
      positions.remove(playerID);
      IsoPlayer p = IDToPlayerMap.get(playerID);
      if (p != null) {
         DebugType.DetailedInfo.trace("Received timeout for player " + p.username + " id " + p.onlineId);
         NetworkZombieSimulator.getInstance().clearTargetAuth(p);
         if (p.getVehicle() != null) {
            int seat = p.getVehicle().getSeat(p);
            if (seat != -1) {
               p.getVehicle().clearPassenger(seat);
            }

            VehicleManager.instance.sendVehicleRequest(p.getVehicle().vehicleId, (short)2);
         }

         p.removeFromWorld();
         p.removeFromSquare();
         IDToPlayerMap.remove(p.onlineId);
         instance.idMapDirty = true;

         try {
            LoopedRangedWeaponSounds.INSTANCE.disconnectPlayer(playerID);
         } catch (Exception e) {
            DebugType.Sound.printException(e, "LoopedRangedWeaponSounds exception", LogSeverity.Error);
         }

         LuaEventManager.triggerEvent("OnMiniScoreboardUpdate");
      }
   }

   public void disconnect(boolean doResetDisconnectTimer) {
      if (doResetDisconnectTimer) {
         this.resetDisconnectTimer();
      }

      this.connected = false;
      if (IsoPlayer.getInstance() != null) {
         IsoPlayer.getInstance().setOnlineID((short)-1);
      }
   }

   public void resetDisconnectTimer() {
      this.disconnectTime = System.currentTimeMillis();
   }

   public String getReconnectCountdownTimer() {
      return String.valueOf((int)Math.ceil((10000L - System.currentTimeMillis() + this.disconnectTime) / 1000L));
   }

   public boolean canConnect() {
      return System.currentTimeMillis() - this.disconnectTime > 10000L;
   }

   public void addIncoming(short id, ByteBufferReader bb) {
      if (connection != null) {
         if (id == PacketType.SentChunk.getId()) {
            WorldStreamer.instance.receiveChunkPart(bb);
         } else if (id == PacketType.NotRequiredInZip.getId()) {
            WorldStreamer.instance.receiveNotRequired(bb);
         } else if (id == PacketType.ChunkNotReady.getId()) {
            connection.getPacket(PacketType.ChunkNotReady).parse(bb, connection);
         } else if (id == PacketType.LoadPlayerProfile.getId()) {
            LoadPlayerProfilePacket packet = new LoadPlayerProfilePacket();
            packet.parse(bb, connection);
            packet.processClient(connection);
         } else {
            ZomboidNetData d;
            if (bb.remaining() > 2048) {
               d = ZomboidNetDataPool.instance.getLong(bb.remaining());
            } else {
               d = ZomboidNetDataPool.instance.get();
            }

            d.read(id, bb, connection);
            d.time = System.currentTimeMillis();
            MainLoopNetDataQ.add(d);
         }
      }
   }

   public void doDisconnect(String string) {
      if (connection != null) {
         try {
            if (Thread.currentThread() == GameWindow.gameThread) {
               SavefileThumbnail.createForMP(connection.getIP(), port, username);
            }
         } catch (Exception ex) {
            ExceptionLogger.logException(ex);
         }

         connection.forceDisconnect(string);
         this.connected = false;
         connection = null;
         client = false;
      } else {
         instance.Shutdown();
      }
   }

   public void removeZombieFromCache(IsoZombie z) {
      if (IDToZombieMap.containsKey(z.onlineId)) {
         IDToZombieMap.remove(z.onlineId);
      }
   }

   public void sendWorldMessage(String line) {
      ChatManager.getInstance().showInfoMessage(line);
   }

   private void convertGameSaveWorldDirectory(String oldDir, String newDir) {
      File dir = new File(oldDir);
      if (dir.isDirectory()) {
         File newDirFile = new File(newDir);
         boolean res = dir.renameTo(newDirFile);
         if (res) {
            DebugLog.log("CONVERT: The GameSaveWorld directory was renamed from " + oldDir + " to " + newDir);
         } else {
            DebugLog.log("ERROR: The GameSaveWorld directory cannot rename from " + oldDir + " to " + newDir);
         }
      }
   }

   public void doConnect(
      String user, String pass, String serverIP, String localIP, String port, String serverPassword, String serverName, boolean useSteamRelay, int authType
   ) {
      this.doConnect(user, pass, serverIP, localIP, port, serverPassword, serverName, useSteamRelay, authType, "");
   }

   public void doConnect(
      String user,
      String pass,
      String serverIP,
      String localIP,
      String port,
      String serverPassword,
      String serverName,
      boolean useSteamRelay,
      int authType,
      String googleKey
   ) {
      username = user.trim();
      password = pass.trim();
      ip = serverIP.trim();
      GameClient.localIP = localIP.trim();
      GameClient.port = Integer.parseInt(port.trim());
      GameClient.serverPassword = serverPassword.trim();
      GameClient.serverName = serverName.trim();
      GameClient.useSteamRelay = useSteamRelay;
      GameClient.authType = authType;
      GameClient.googleKey = googleKey;
      instance.init();
      Core.gameSaveWorld = ip + "_" + GameClient.port + "_" + ServerWorldDatabase.encrypt(user);
      this.convertGameSaveWorldDirectory(
         ZomboidFileSystem.instance.getGameModeCacheDir() + File.separator + ip + "_" + GameClient.port + "_" + user,
         ZomboidFileSystem.instance.getCurrentSaveDir()
      );
      if (CoopMaster.instance != null && CoopMaster.instance.isRunning()) {
         Core.gameSaveWorld = CoopMaster.instance.getPlayerSaveFolder(CoopMaster.instance.getServerName());
      }
   }

   public void doConnectCoop(String serverSteamID) {
      username = SteamFriends.GetPersonaName();
      password = "";
      ip = serverSteamID;
      localIP = "";
      port = 0;
      serverPassword = "";
      this.init();
      if (CoopMaster.instance != null && CoopMaster.instance.isRunning()) {
         Core.gameSaveWorld = CoopMaster.instance.getPlayerSaveFolder(CoopMaster.instance.getServerName());
      }
   }

   public static void receiveAddAmbient(ByteBufferReader bb, short packetType) {
      String name = bb.getUTF();
      int x = bb.getInt();
      int y = bb.getInt();
      int radius = bb.getInt();
      float volume = bb.getFloat();
      DebugLog.log(DebugType.Sound, "ambient: received " + name + " at " + x + "," + y + " radius=" + radius);
      AmbientStreamManager.instance.addAmbient(name, x, y, radius, volume);
   }

   public void sendClientCommand(IsoPlayer player, String module, String command, KahluaTable args) {
      ByteBufferWriter b = connection.startPacket();
      PacketType.ClientCommand.doPacket(b);
      b.putByte(player != null ? player.playerIndex : -1);
      b.putUTF(module);
      b.putUTF(command);
      if (b.putBoolean(args != null && !args.isEmpty())) {
         try {
            KahluaTableIterator it = args.iterator();

            while (it.advance()) {
               if (!TableNetworkUtils.canSave(it.getKey(), it.getValue())) {
                  DebugLog.log("ERROR: sendClientCommand: can't save key,value=" + it.getKey() + "," + it.getValue());
               }
            }

            TableNetworkUtils.save(args, b);
         } catch (IOException e) {
            DebugType.General.printException(e, LogSeverity.Error);
         }
      }

      PacketType.ClientCommand.send(connection);
   }

   public void sendClientCommandV(IsoPlayer player, String module, String command, Object... objects) {
      if (objects.length == 0) {
         this.sendClientCommand(player, module, command, null);
      } else if (objects.length % 2 != 0) {
         DebugLog.log("ERROR: sendClientCommand called with wrong number of arguments (" + module + " " + command + ")");
      } else {
         KahluaTable t = LuaManager.platform.newTable();

         for (int i = 0; i < objects.length; i += 2) {
            Object v = objects[i + 1];
            if (v instanceof Float f) {
               t.rawset(objects[i], f.doubleValue());
            } else if (v instanceof Integer integer) {
               t.rawset(objects[i], integer.doubleValue());
            } else if (v instanceof Short s) {
               t.rawset(objects[i], s.doubleValue());
            } else {
               t.rawset(objects[i], v);
            }
         }

         this.sendClientCommand(player, module, command, t);
      }
   }

   public void sendAttachedItem(IsoGameCharacter character, String location, InventoryItem item) {
      INetworkPacket.send(PacketType.GameCharacterAttachedItem, character, location, item);
   }

   public void sendVisual(IsoPlayer player) {
      if (player != null && player.onlineId != -1) {
         INetworkPacket.send(PacketType.HumanVisual, player);
      }
   }

   public static void receiveBloodSplatter(ByteBufferReader bb, short packetType) {
      String weaponType = bb.getUTF();
      float x = bb.getFloat();
      float y = bb.getFloat();
      float z = bb.getFloat();
      float hitDirX = bb.getFloat();
      float hitDirY = bb.getFloat();
      boolean isCloseKilled = bb.getBoolean();
      boolean isRadial = bb.getBoolean();
      byte splatNumber = bb.getByte();
      IsoCell cell = IsoWorld.instance.currentCell;
      IsoGridSquare sq = cell.getGridSquare(x, y, z);
      if (sq == null) {
         instance.delayPacket(PZMath.fastfloor(x), PZMath.fastfloor(y), PZMath.fastfloor(z));
      } else if (isRadial && SandboxOptions.instance.bloodLevel.getValue() > 1) {
         for (int sx = -1; sx <= 1; sx++) {
            for (int sy = -1; sy <= 1; sy++) {
               if (sx != 0 || sy != 0) {
                  new IsoZombieGiblets(GibletType.A, cell, x, y, z, sx * Rand.Next(0.25F, 0.5F), sy * Rand.Next(0.25F, 0.5F));
               }
            }
         }

         new IsoZombieGiblets(GibletType.Eye, cell, x, y, z, hitDirX * 0.8F, hitDirY * 0.8F);
      } else {
         if (SandboxOptions.instance.bloodLevel.getValue() > 1) {
            for (int n = 0; n < splatNumber; n++) {
               sq.splatBlood(3, 0.3F);
            }

            sq.getChunk().addBloodSplat(x, y, PZMath.fastfloor(z), Rand.Next(20));
            new IsoZombieGiblets(GibletType.A, cell, x, y, z, hitDirX * 1.5F, hitDirY * 1.5F);
         }

         int rand = 3;
         int rand2 = 0;
         int nbRepeat = 1;
         switch (SandboxOptions.instance.bloodLevel.getValue()) {
            case 1:
               nbRepeat = 0;
               break;
            case 2:
               nbRepeat = 1;
               rand = 5;
               rand2 = 2;
            case 3:
            default:
               break;
            case 4:
               nbRepeat = 3;
               rand = 2;
               break;
            case 5:
               nbRepeat = 10;
               rand = 0;
         }

         for (int i = 0; i < nbRepeat; i++) {
            if (Rand.Next(isCloseKilled ? 8 : rand) == 0) {
               new IsoZombieGiblets(GibletType.A, cell, x, y, z, hitDirX * 1.5F, hitDirY * 1.5F);
            }

            if (Rand.Next(isCloseKilled ? 8 : rand) == 0) {
               new IsoZombieGiblets(GibletType.A, cell, x, y, z, hitDirX * 1.5F, hitDirY * 1.5F);
            }

            if (Rand.Next(isCloseKilled ? 8 : rand) == 0) {
               new IsoZombieGiblets(GibletType.A, cell, x, y, z, hitDirX * 1.8F, hitDirY * 1.8F);
            }

            if (Rand.Next(isCloseKilled ? 8 : rand) == 0) {
               new IsoZombieGiblets(GibletType.A, cell, x, y, z, hitDirX * 1.9F, hitDirY * 1.9F);
            }

            if (Rand.Next(isCloseKilled ? 4 : rand2) == 0) {
               new IsoZombieGiblets(GibletType.A, cell, x, y, z, hitDirX * 3.5F, hitDirY * 3.5F);
            }

            if (Rand.Next(isCloseKilled ? 4 : rand2) == 0) {
               new IsoZombieGiblets(GibletType.A, cell, x, y, z, hitDirX * 3.8F, hitDirY * 3.8F);
            }

            if (Rand.Next(isCloseKilled ? 4 : rand2) == 0) {
               new IsoZombieGiblets(GibletType.A, cell, x, y, z, hitDirX * 3.9F, hitDirY * 3.9F);
            }

            if (Rand.Next(isCloseKilled ? 4 : rand2) == 0) {
               new IsoZombieGiblets(GibletType.A, cell, x, y, z, hitDirX * 1.5F, hitDirY * 1.5F);
            }

            if (Rand.Next(isCloseKilled ? 4 : rand2) == 0) {
               new IsoZombieGiblets(GibletType.A, cell, x, y, z, hitDirX * 3.8F, hitDirY * 3.8F);
            }

            if (Rand.Next(isCloseKilled ? 4 : rand2) == 0) {
               new IsoZombieGiblets(GibletType.A, cell, x, y, z, hitDirX * 3.9F, hitDirY * 3.9F);
            }

            if (Rand.Next(isCloseKilled ? 9 : 6) == 0) {
               new IsoZombieGiblets(GibletType.Eye, cell, x, y, z, hitDirX * 0.8F, hitDirY * 0.8F);
            }
         }
      }
   }

   public static void receiveZombieSound(ByteBufferReader bb, short packetType) {
      short id = bb.getShort();
      byte sid = bb.getByte();
      ZombieSound sound = bb.getEnum(ZombieSound.class);
      DebugLog.log(DebugType.Sound, "sound: received " + sid + " for zombie " + id);
      IsoZombie zom = IDToZombieMap.get(id);
      if (zom != null && zom.getCurrentSquare() != null) {
         float radius = sound.radius();
         switch (sound) {
            case Burned: {
               String t = zom.getDescriptor().getVoicePrefix() + "Death";
               zom.getEmitter().playVocals(t);
               break;
            }
            case DeadCloseKilled: {
               zom.getEmitter().playSoundImpl("HeadStab", null);
               String t = zom.getDescriptor().getVoicePrefix() + "Death";
               zom.getEmitter().playVocals(t);
               zom.getEmitter().tick();
               break;
            }
            case DeadNotCloseKilled: {
               if (zom.isKilledBySlicingWeapon()) {
                  zom.getEmitter().playSoundImpl("HeadSlice", null);
               } else {
                  zom.getEmitter().playSoundImpl("HeadSmash", null);
               }

               String t = zom.getDescriptor().getVoicePrefix() + "Death";
               zom.getEmitter().playVocals(t);
               zom.getEmitter().tick();
               break;
            }
            case Hurt:
               zom.playHurtSound();
               break;
            case Idle: {
               String t = zom.getDescriptor().getVoicePrefix() + "Idle";
               zom.getEmitter().playVocals(t);
               break;
            }
            case Lunge: {
               String t = zom.getDescriptor().getVoicePrefix() + "Attack";
               zom.getEmitter().playVocals(t);
               break;
            }
            default:
               DebugLog.log("unhandled zombie sound " + sound);
         }
      }
   }

   public void eatFood(IsoPlayer player, Food food, float percentage) {
      EatFoodPacket packet = new EatFoodPacket();
      packet.set(player, food, percentage);
      ByteBufferWriter b = connection.startPacket();
      PacketType.EatFood.doPacket(b);
      packet.write(b);
      PacketType.EatFood.send(connection);
   }

   public void drink(IsoPlayer player, float drink) {
      ByteBufferWriter b = connection.startPacket();
      PacketType.Drink.doPacket(b);
      b.putByte(player.playerIndex);
      b.putFloat(drink);
      PacketType.Drink.send(connection);
   }

   public void addToItemRemoveSendBuffer(IsoObject parent, ItemContainer container, InventoryItem item) {
      if (parent instanceof IsoWorldInventoryObject isoWorldInventoryObject) {
         InventoryItem containerItem = isoWorldInventoryObject.getItem();
         if (item == null
            || containerItem == null
            || !(containerItem instanceof InventoryContainer inventoryContainer)
            || container != inventoryContainer.getInventory()) {
            DebugLog.log("ERROR: addToItemRemoveSendBuffer parent=" + parent + " item=" + item);
            if (Core.debug) {
               throw new IllegalStateException();
            } else {
               return;
            }
         }
      } else if (parent instanceof BaseVehicle) {
         if (container.vehiclePart == null || container.vehiclePart.getItemContainer() != container || container.vehiclePart.getVehicle() != parent) {
            DebugLog.log("ERROR: addToItemRemoveSendBuffer parent=" + parent + " item=" + item);
            if (Core.debug) {
               throw new IllegalStateException();
            }

            return;
         }
      } else if (parent instanceof IsoDeadBody) {
         if (item == null || container != parent.getContainer()) {
            DebugLog.log("ERROR: addToItemRemoveSendBuffer parent=" + parent + " item=" + item);
            if (Core.debug) {
               throw new IllegalStateException();
            }

            return;
         }
      } else if (parent == null || item == null || parent.getContainerIndex(container) == -1) {
         DebugLog.log("ERROR: addToItemRemoveSendBuffer parent=" + parent + " item=" + item);
         if (Core.debug) {
            throw new IllegalStateException();
         }

         return;
      }

      if (!SystemDisabler.doWorldSyncEnable) {
         if (this.itemsToSend.containsKey(container)) {
            ArrayList<InventoryItem> items = this.itemsToSend.get(container);
            if (items.remove(item)) {
               if (items.isEmpty()) {
                  this.itemsToSend.remove(container);
               }

               return;
            }
         }

         if (this.itemsToSendRemove.containsKey(container)) {
            this.itemsToSendRemove.get(container).add(item);
         } else {
            ArrayList<InventoryItem> items = new ArrayList<>();
            items.add(item);
            this.itemsToSendRemove.put(container, items);
         }
      } else {
         INetworkPacket.send(PacketType.RemoveInventoryItemFromContainer, container, item);
      }
   }

   public void sendAddedRemovedItems(boolean force) {
      boolean sendFrequencyCheck = force || this.itemSendFrequency.Check();
      if (!SystemDisabler.doWorldSyncEnable && !this.itemsToSendRemove.isEmpty() && sendFrequencyCheck) {
         for (Entry<ItemContainer, ArrayList<InventoryItem>> pair : this.itemsToSendRemove.entrySet()) {
            ItemContainer container = pair.getKey();
            ArrayList<InventoryItem> items = pair.getValue();
            IsoObject o = container.getParent();
            if (container.getContainingItem() != null && container.getContainingItem().getWorldItem() != null) {
               o = container.getContainingItem().getWorldItem();
            }

            if (o != null && o.square != null) {
               try {
                  INetworkPacket.send(PacketType.RemoveInventoryItemFromContainer, container, items);
               } catch (Exception ex) {
                  DebugLog.log("sendAddedRemovedItems: itemsToSendRemove container:" + container + "." + o + " items:" + items);
                  if (items != null) {
                     for (int n = 0; n < items.size(); n++) {
                        if (items.get(n) == null) {
                           DebugLog.log("item:null");
                        } else {
                           DebugLog.log("item:" + items.get(n).getName());
                        }
                     }

                     DebugLog.log("itemSize:" + items.size());
                  }

                  DebugType.General.printException(ex, LogSeverity.Error);
                  connection.cancelPacket();
               }
            }
         }

         this.itemsToSendRemove.clear();
      }

      if (!this.itemsToSend.isEmpty() && sendFrequencyCheck) {
         for (Entry<ItemContainer, ArrayList<InventoryItem>> pair : this.itemsToSend.entrySet()) {
            ItemContainer container = pair.getKey();
            ArrayList<InventoryItem> items = pair.getValue();
            IsoObject o = container.getParent();
            if (container.getContainingItem() != null && container.getContainingItem().getWorldItem() != null) {
               o = container.getContainingItem().getWorldItem();
            }

            if (o != null && o.square != null) {
               try {
                  INetworkPacket.send(PacketType.AddInventoryItemToContainer, container, items);
               } catch (Exception ex) {
                  DebugLog.log("sendAddedRemovedItems: itemsToSend container:" + container + "." + o + " items:" + items);
                  if (items != null) {
                     for (int n = 0; n < items.size(); n++) {
                        if (items.get(n) == null) {
                           DebugLog.log("item:null");
                        } else {
                           DebugLog.log("item:" + items.get(n).getName());
                        }
                     }

                     DebugLog.log("itemSize:" + items.size());
                  }

                  DebugType.General.printException(ex, LogSeverity.Error);
                  connection.cancelPacket();
               }
            }
         }

         this.itemsToSend.clear();
      }
   }

   public void checkAddedRemovedItems(IsoObject aboutToRemove) {
      if (aboutToRemove != null) {
         if (!this.itemsToSend.isEmpty() || !this.itemsToSendRemove.isEmpty()) {
            if (aboutToRemove instanceof IsoDeadBody) {
               if (this.itemsToSend.containsKey(aboutToRemove.getContainer()) || this.itemsToSendRemove.containsKey(aboutToRemove.getContainer())) {
                  this.sendAddedRemovedItems(true);
               }
            } else if (aboutToRemove instanceof IsoWorldInventoryObject isoWorldInventoryObject) {
               if (isoWorldInventoryObject.getItem() instanceof InventoryContainer inventoryContainer) {
                  ItemContainer container = inventoryContainer.getInventory();
                  if (this.itemsToSend.containsKey(container) || this.itemsToSendRemove.containsKey(container)) {
                     this.sendAddedRemovedItems(true);
                  }
               }
            } else if (!(aboutToRemove instanceof BaseVehicle)) {
               for (int i = 0; i < aboutToRemove.getContainerCount(); i++) {
                  ItemContainer container = aboutToRemove.getContainerByIndex(i);
                  if (this.itemsToSend.containsKey(container) || this.itemsToSendRemove.containsKey(container)) {
                     this.sendAddedRemovedItems(true);
                     return;
                  }
               }
            }
         }
      }
   }

   public static void sendRemoveItemFromContainer(ItemContainer container, InventoryItem item) {
      INetworkPacket.send(PacketType.SyncItemDelete, container, item);
   }

   public void sendItemStats(InventoryItem item) {
      if (item != null) {
         if (item.getWorldItem() != null && item.getWorldItem().getWorldObjectIndex() != -1) {
            IsoObject o = item.getWorldItem();
            INetworkPacket.send(PacketType.ItemStats, item.getContainer(), item);
         } else if (item.getContainer() == null) {
            DebugLog.log("ERROR: sendItemStats(): item is neither in a container nor on the ground");
            if (Core.debug) {
               throw new IllegalStateException();
            }
         } else {
            ItemContainer container = item.getContainer();
            IsoObject o = container.getParent();
            if (container.getContainingItem() != null && container.getContainingItem().getWorldItem() != null) {
               o = container.getContainingItem().getWorldItem();
            }

            IsoObject parent = o;
            if (parent instanceof IsoWorldInventoryObject isoWorldInventoryObject) {
               if (!(isoWorldInventoryObject.getItem() instanceof InventoryContainer inventoryContainer && container == inventoryContainer.getInventory())) {
                  DebugLog.log("ERROR: sendItemStats() parent=" + parent + " item=" + item);
                  if (Core.debug) {
                     throw new IllegalStateException();
                  }

                  return;
               }
            } else if (parent instanceof BaseVehicle) {
               if (container.vehiclePart == null || container.vehiclePart.getItemContainer() != container || container.vehiclePart.getVehicle() != parent) {
                  DebugLog.log("ERROR: sendItemStats() parent=" + parent + " item=" + item);
                  if (Core.debug) {
                     throw new IllegalStateException();
                  }

                  return;
               }
            } else if (parent instanceof IsoDeadBody) {
               if (container != parent.getContainer()) {
                  DebugLog.log("ERROR: sendItemStats() parent=" + parent + " item=" + item);
                  if (Core.debug) {
                     throw new IllegalStateException();
                  }

                  return;
               }
            } else if (parent == null || parent.getContainerIndex(container) == -1) {
               DebugLog.log("ERROR: sendItemStats() parent=" + parent + " item=" + item);
               if (Core.debug) {
                  throw new IllegalStateException();
               }

               return;
            }

            INetworkPacket.send(PacketType.ItemStats, container, item);
         }
      }
   }

   public void PlayWorldSound(String name, int x, int y, byte z) {
      PlayWorldSoundPacket packet = new PlayWorldSoundPacket();
      packet.set(name, x, y, z, -1);
      ByteBufferWriter b = connection.startPacket();
      PacketType.PlayWorldSound.doPacket(b);
      packet.write(b);
      PacketType.PlayWorldSound.send(connection);
   }

   public void StopSound(IsoMovingObject object, String soundName, boolean trigger) {
      ByteBufferWriter bbw = connection.startPacket();
      PacketType.StopSound.doPacket(bbw);
      StopSoundPacket packet = new StopSoundPacket();
      packet.set(object, soundName, trigger);
      packet.write(bbw);
      PacketType.StopSound.send(connection);
   }

   public void startLocalServer() throws Exception {
      client = true;
      clientSave = true;
      ip = "127.0.0.1";
      Thread serverThread = new Thread(
         ThreadGroups.Workers,
         () -> {
            String separator = System.getProperty("file.separator");
            String classpath = System.getProperty("java.class.path");
            String path = System.getProperty("java.home") + separator + "bin" + separator + "java";
            ProcessBuilder processBuilder = new ProcessBuilder(
               path,
               "-Xms2048m",
               "-Xmx2048m",
               "-Djava.library.path=../natives/",
               "-cp",
               "lwjgl.jar;lwjgl_util.jar;sqlitejdbc-v056.jar;../bin/",
               "zombie.network.GameServer"
            );
            processBuilder.redirectErrorStream(true);
            Process process = null;

            try {
               process = processBuilder.start();
            } catch (IOException e) {
               DebugType.General.printException(e, LogSeverity.Error);
            }

            Reader reader = new InputStreamReader(process.getInputStream());
            boolean bDone = false;

            try {
               while (!reader.ready()) {
                  int ch;
                  try {
                     while ((ch = reader.read()) != -1) {
                        System.out.print((char)ch);
                     }
                  } catch (IOException e) {
                     DebugType.General.printException(e, LogSeverity.Error);
                  }

                  try {
                     reader.close();
                  } catch (IOException e) {
                     DebugType.General.printException(e, LogSeverity.Error);
                  }
               }
            } catch (IOException e) {
               DebugType.General.printException(e, LogSeverity.Error);
            }
         }
      );
      serverThread.setUncaughtExceptionHandler(GameWindow::uncaughtException);
      serverThread.start();
   }

   public static void sendPing() {
      if (client) {
         ByteBufferWriter bb = connection.startPingPacket();
         PacketTypes.doPingPacket(bb);
         bb.putLong(System.currentTimeMillis());
         bb.putLong(0L);
         connection.endPingPacket();
      }
   }

   public IsoPlayer getPlayerFromUsername(String username) {
      if (username != null) {
         ArrayList<IsoPlayer> players = this.getPlayers();

         for (int i = 0; i < players.size(); i++) {
            IsoPlayer player = players.get(i);
            if (player.getUsername().equals(username)) {
               return player;
            }
         }
      }

      return null;
   }

   public static void destroy(IsoObject obj) {
      if (ServerOptions.instance.allowDestructionBySledgehammer.getValue()) {
         SledgehammerDestroyPacket packet = new SledgehammerDestroyPacket();
         packet.set(obj);
         ByteBufferWriter bb = connection.startPacket();
         PacketType.SledgehammerDestroy.doPacket(bb);
         packet.write(bb);
         PacketType.SledgehammerDestroy.send(connection);
         obj.getSquare().RemoveTileObject(obj);
      }
   }

   public static void sendStopFire(IsoGridSquare sq) {
      INetworkPacket.send(PacketType.StopFire, sq);
   }

   public static void receiveRadioDeviceDataState(ByteBufferReader bb, short packetType) {
      byte deviceType = bb.getByte();
      if (deviceType == 1) {
         int x = bb.getInt();
         int y = bb.getInt();
         int z = bb.getInt();
         int index = bb.getInt();
         IsoGridSquare sq = IsoWorld.instance.currentCell.getGridSquare(x, y, z);
         if (sq != null && index >= 0 && index < sq.getObjects().size()) {
            IsoObject obj = sq.getObjects().get(index);
            if (obj instanceof IsoWaveSignal isoWaveSignal) {
               DeviceData deviceData = isoWaveSignal.getDeviceData();
               if (deviceData != null) {
                  try {
                     deviceData.receiveDeviceDataStatePacket(bb, null);
                  } catch (Exception e) {
                     System.out.print(e.getMessage());
                  }
               }
            }
         }
      } else if (deviceType == 0) {
         short onlineIndex = bb.getShort();
         IsoPlayer player = IDToPlayerMap.get(onlineIndex);
         int hand = bb.getByte();
         if (player != null) {
            Radio radio = null;
            if (hand == 1 && player.getPrimaryHandItem() instanceof Radio) {
               radio = (Radio)player.getPrimaryHandItem();
            } else if (hand == 2 && player.getSecondaryHandItem() instanceof Radio) {
               radio = (Radio)player.getSecondaryHandItem();
            } else if (hand == 0) {
               int id = bb.getInt();
               InventoryItem item = player.getInventory().getItemWithID(id);
               if (item instanceof Radio) {
                  radio = (Radio)item;
               }
            }

            if (radio != null && radio.getDeviceData() != null) {
               try {
                  radio.getDeviceData().receiveDeviceDataStatePacket(bb, connection);
               } catch (Exception e) {
                  System.out.print(e.getMessage());
               }
            }
         }
      } else if (deviceType == 2) {
         short vehicleID = bb.getShort();
         short partIndex = bb.getShort();
         BaseVehicle vehicle = VehicleManager.instance.getVehicleByID(vehicleID);
         if (vehicle != null) {
            VehiclePart part = vehicle.getPartByIndex(partIndex);
            if (part != null) {
               DeviceData deviceData = part.getDeviceData();
               if (deviceData != null) {
                  try {
                     deviceData.receiveDeviceDataStatePacket(bb, null);
                  } catch (Exception e) {
                     System.out.print(e.getMessage());
                  }
               }
            }
         }
      }
   }

   public static void sendRadioServerDataRequest() {
      ByteBufferWriter bb = connection.startPacket();
      PacketType.RadioServerData.doPacket(bb);
      PacketType.RadioServerData.send(connection);
   }

   public static void receiveRadioServerData(ByteBufferReader bb, short packetType) {
      ZomboidRadio radio = ZomboidRadio.getInstance();
      int size = bb.getInt();

      for (int i = 0; i < size; i++) {
         String cat = bb.getUTF();
         int catsize = bb.getInt();

         for (int j = 0; j < catsize; j++) {
            int freq = bb.getInt();
            String name = bb.getUTF();
            radio.addChannelName(name, freq, cat);
         }
      }

      radio.setHasRecievedServerData(true);
      ZomboidRadio.postRadioSilence = bb.getBoolean();
   }

   public static void receiveRadioPostSilence(ByteBufferReader bb, short packetType) {
      ZomboidRadio.postRadioSilence = bb.getBoolean();
   }

   public static void sendIsoWaveSignal(
      int sourceX, int sourceY, int channel, String msg, String guid, String codes, float r, float g, float b, int signalStrength, boolean isTV
   ) {
      ByteBufferWriter bb = connection.startPacket();
      PacketType.WaveSignal.doPacket(bb);

      try {
         WaveSignalPacket packet = new WaveSignalPacket();
         packet.set(sourceX, sourceY, channel, msg, guid, codes, r, g, b, signalStrength, isTV);
         packet.write(bb);
         PacketType.WaveSignal.send(connection);
      } catch (Exception e) {
         connection.cancelPacket();
         DebugType.Multiplayer.printException(e, "SendIsoWaveSignal: failed", LogSeverity.Error);
      }
   }

   public static void sendPlayerListensChannel(int channel, boolean listenmode, boolean isTV) {
      ByteBufferWriter bb = connection.startPacket();
      PacketType.PlayerListensChannel.doPacket(bb);
      bb.putInt(channel);
      bb.putBoolean(listenmode);
      bb.putBoolean(isTV);
      PacketType.PlayerListensChannel.send(connection);
   }

   public static void sendCompost(IsoCompost isoCompost) {
      ByteBufferWriter bb = connection.startPacket();
      PacketType.SyncCompost.doPacket(bb);
      bb.putInt(isoCompost.getSquare().getX());
      bb.putInt(isoCompost.getSquare().getY());
      bb.putInt(isoCompost.getSquare().getZ());
      bb.putUTF(isoCompost.getSpriteName());
      bb.putFloat(isoCompost.getCompost());
      PacketType.SyncCompost.send(connection);
   }

   static void receiveSyncCompost(ByteBufferReader bb, short packetType) {
      int x = bb.getInt();
      int y = bb.getInt();
      int z = bb.getInt();
      IsoGridSquare sq = IsoWorld.instance.currentCell.getGridSquare(x, y, z);
      String spriteName = bb.getUTF();
      if (sq != null) {
         IsoCompost compost = sq.getCompost();
         if (compost == null) {
            compost = new IsoCompost(sq.getCell(), sq, spriteName);
            sq.AddSpecialObject(compost);
         }

         compost.setCompost(bb.getFloat());
         compost.updateSprite();
      }
   }

   public void requestUserlog(String username) {
      if (connection.getRole().hasCapability(Capability.ReadUserLog)) {
         INetworkPacket.send(PacketType.RequestUserLog, username);
      }
   }

   public void addUserlog(String user, String type, String text) {
      if (connection.getRole().hasCapability(Capability.AddUserlog)) {
         INetworkPacket.send(PacketType.AddUserlog, user, type, text);
      }
   }

   public void removeUserlog(String user, String type, String text) {
      if (connection.getRole().hasCapability(Capability.WorkWithUserlog)) {
         INetworkPacket.send(PacketType.RemoveUserlog, user, type, text);
      }
   }

   public void addWarningPoint(String user, String reason, int amount) {
      if (connection.getRole().hasCapability(Capability.AddUserlog)) {
         INetworkPacket.send(PacketType.AddWarningPoint, user, reason, amount);
      }
   }

   public ArrayList<IsoPlayer> getConnectedPlayers() {
      return this.connectedPlayers;
   }

   public static void sendNonPvpZone(NonPvpZone nonPvpZone, boolean remove) {
      PacketType packetType = PacketType.SyncNonPvpZone;
      SyncNonPvpZonePacket packet = (SyncNonPvpZonePacket)connection.getPacket(packetType);
      packet.set(nonPvpZone, remove);
      packet.sendToServer(packetType);
   }

   public static void getBannedIPs() {
      ByteBufferWriter bb = connection.startPacket();
      PacketType.ViewBannedIPs.doPacket(bb);
      PacketType.ViewBannedIPs.send(connection);
   }

   static void receiveViewBannedIPs(ByteBufferReader bb, short packetType) {
      ArrayList<DBBannedIP> result = new ArrayList<>();
      int size = bb.getInt();

      for (int i = 0; i < size; i++) {
         DBBannedIP newBannedIP = new DBBannedIP(bb.getUTF(), bb.getUTF(), bb.getUTF());
         result.add(newBannedIP);
      }

      LuaEventManager.triggerEvent("ViewBannedIPs", result);
   }

   public static void getBannedSteamIDs() {
      ByteBufferWriter bb = connection.startPacket();
      PacketType.ViewBannedSteamIDs.doPacket(bb);
      PacketType.ViewBannedSteamIDs.send(connection);
   }

   static void receiveViewBannedSteamIDs(ByteBufferReader bb, short packetType) {
      ArrayList<DBBannedSteamID> result = new ArrayList<>();
      int size = bb.getInt();

      for (int i = 0; i < size; i++) {
         DBBannedSteamID newBannedSteamID = new DBBannedSteamID(bb.getUTF(), bb.getUTF());
         result.add(newBannedSteamID);
      }

      LuaEventManager.triggerEvent("ViewBannedSteamIDs", result);
   }

   public static boolean sendItemListNet(IsoPlayer sender, ArrayList<InventoryItem> items, IsoPlayer receiver, String sessionID, String custom) {
      ByteBufferWriter bb = connection.startPacket();
      PacketType.SendItemListNet.doPacket(bb);
      if (bb.putBoolean(receiver != null)) {
         bb.putShort(receiver.getOnlineID());
      }

      if (bb.putBoolean(sender != null)) {
         bb.putShort(sender.getOnlineID());
      }

      bb.putUTF(sessionID);
      if (bb.putBoolean(custom != null)) {
         bb.putUTF(custom);
      }

      try {
         CompressIdenticalItems.save(bb.bb, items, null);
      } catch (Exception e) {
         DebugType.General.printException(e, LogSeverity.Error);
         connection.cancelPacket();
         return false;
      }

      PacketType.SendItemListNet.send(connection);
      return true;
   }

   public static void receiveSendItemListNet(ByteBufferReader bb, short packetType) {
      IsoPlayer receiver = null;
      if (bb.getBoolean()) {
         receiver = IDToPlayerMap.get(bb.getShort());
      }

      IsoPlayer sender = null;
      if (bb.getBoolean()) {
         sender = IDToPlayerMap.get(bb.getShort());
      }

      String sessionID = bb.getUTF();
      String custom = null;
      if (bb.getBoolean()) {
         custom = bb.getUTF();
      }

      int itemCount = bb.getShort();
      ArrayList<InventoryItem> items = new ArrayList<>(itemCount);

      try {
         for (int i = 0; i < itemCount; i++) {
            InventoryItem item = InventoryItem.loadItem(bb.bb, 249);
            if (item != null) {
               items.add(item);
            }
         }
      } catch (IOException e) {
         DebugType.General.printException(e, LogSeverity.Error);
      }

      LuaEventManager.triggerEvent("OnReceiveItemListNet", sender, items, receiver, sessionID, custom);
   }

   public void requestTrading(IsoPlayer you, IsoPlayer other) {
      RequestTradingPacket packet = new RequestTradingPacket();
      packet.ask(you, other);
      ByteBufferWriter bb = connection.startPacket();
      PacketType.RequestTrading.doPacket(bb);
      packet.write(bb);
      PacketType.RequestTrading.send(connection);
   }

   public void acceptTrading(IsoPlayer you, IsoPlayer other, boolean accept) {
      RequestTradingPacket packet = new RequestTradingPacket();
      if (accept) {
         packet.accept(you, other);
      } else {
         packet.reject(you, other);
      }

      ByteBufferWriter bb = connection.startPacket();
      PacketType.RequestTrading.doPacket(bb);
      packet.write(bb);
      PacketType.RequestTrading.send(connection);
   }

   public void tradingUISendAddItem(IsoPlayer you, IsoPlayer other, InventoryItem item) {
      TradingUIAddItemPacket packet = new TradingUIAddItemPacket();
      packet.set(you, other, item);
      ByteBufferWriter bb = connection.startPacket();
      PacketType.TradingUIAddItem.doPacket(bb);
      packet.write(bb);
      PacketType.TradingUIAddItem.send(connection);
   }

   public void tradingUISendRemoveItem(IsoPlayer you, IsoPlayer other, InventoryItem item) {
      TradingUIRemoveItemPacket packet = new TradingUIRemoveItemPacket();
      packet.set(you, other, item);
      ByteBufferWriter bb = connection.startPacket();
      PacketType.TradingUIRemoveItem.doPacket(bb);
      packet.write(bb);
      PacketType.TradingUIRemoveItem.send(connection);
   }

   public void tradingUISendUpdateState(IsoPlayer you, IsoPlayer other, int state) {
      TradingUIUpdateStatePacket packet = new TradingUIUpdateStatePacket();
      packet.set(you, other, (byte)state);
      ByteBufferWriter bb = connection.startPacket();
      PacketType.TradingUIUpdateState.doPacket(bb);
      packet.write(bb);
      PacketType.TradingUIUpdateState.send(connection);
   }

   public static void receiveSpawnRegion(ByteBufferReader bb, short packetType) {
      if (instance.serverSpawnRegions == null) {
         instance.serverSpawnRegions = LuaManager.platform.newTable();
      }

      int index = bb.getInt();
      KahluaTable newReg = LuaManager.platform.newTable();

      try {
         newReg.load(bb.bb, 249);
      } catch (Exception e) {
         DebugType.General.printException(e, LogSeverity.Error);
      }

      instance.serverSpawnRegions.rawset(index, newReg);
   }

   public static void receiveClimateManagerPacket(ByteBufferReader bb, short packetType) {
      ClimateManager cm = ClimateManager.getInstance();
      if (cm != null) {
         try {
            cm.receiveClimatePacket(bb, null);
         } catch (Exception e) {
            DebugType.General.printException(e, LogSeverity.Error);
         }
      }
   }

   public static void receiveIsoRegionServerPacket(ByteBufferReader bb, short packetType) {
      IsoRegions.receiveServerUpdatePacket(bb);
   }

   public static void sendIsoRegionDataRequest() {
      ByteBufferWriter bb = connection.startPacket();
      PacketType.IsoRegionClientRequestFullUpdate.doPacket(bb);
      PacketType.IsoRegionClientRequestFullUpdate.send(connection);
   }

   public void sendSandboxOptionsToServer(SandboxOptions options) {
      ByteBufferWriter bbw = connection.startPacket();
      PacketType.SandboxOptions.doPacket(bbw);

      try {
         options.save(bbw.bb);
      } catch (IOException ex) {
         ExceptionLogger.logException(ex);
      } finally {
         PacketType.SandboxOptions.send(connection);
      }
   }

   public static void receiveSandboxOptions(ByteBufferReader bb, short packetType) {
      try {
         SandboxOptions.instance.load(bb.bb);
         SandboxOptions.instance.applySettings();
         SandboxOptions.instance.toLua();
      } catch (Exception ex) {
         ExceptionLogger.logException(ex);
      }
   }

   public static void receiveChunkObjectState(ByteBufferReader bb, short packetType) {
      short wx = bb.getShort();
      short wy = bb.getShort();
      IsoChunk chunk = IsoWorld.instance.currentCell.getChunk(wx, wy);
      if (chunk != null) {
         try {
            chunk.loadObjectState(bb.bb);
         } catch (Throwable t) {
            ExceptionLogger.logException(t);
         }
      }
   }

   public static void receivePlayerLeaveChat(ByteBufferReader bb, short packetType) {
      ChatManager.getInstance().processLeaveChatPacket(bb);
   }

   public static void receiveInitPlayerChat(ByteBufferReader bb, short packetType) {
      ChatManager.getInstance().processInitPlayerChatPacket(bb);
   }

   public static void receiveAddChatTab(ByteBufferReader bb, short packetType) {
      ChatManager.getInstance().processAddTabPacket(bb);
   }

   public static void receiveRemoveChatTab(ByteBufferReader bb, short packetType) {
      ChatManager.getInstance().processRemoveTabPacket(bb);
   }

   public static void receivePlayerNotFound(ByteBufferReader bb, short packetType) {
      String destPlayerName = bb.getUTF();
      ChatManager.getInstance().processPlayerNotFound(destPlayerName);
   }

   public static void sendPerks(IsoPlayer player) {
      ByteBufferWriter b = connection.startPacket();
      PacketType.SyncPerks.doPacket(b);
      b.putByte(player.playerIndex);
      b.putInt(player.getPerkLevel(Perks.Sneak));
      b.putInt(player.getPerkLevel(Perks.Strength));
      b.putInt(player.getPerkLevel(Perks.Fitness));
      PacketType.SyncPerks.send(connection);
   }

   public static void receiveSyncPerks(ByteBufferReader bb, short packetType) {
      short id = bb.getShort();
      int sneakLvl = bb.getInt();
      int strLvl = bb.getInt();
      int fitLvl = bb.getInt();
      IsoPlayer p = IDToPlayerMap.get(id);
      if (p != null && !p.isLocalPlayer()) {
         p.remoteSneakLvl = sneakLvl;
         p.remoteStrLvl = strLvl;
         p.remoteFitLvl = fitLvl;
      }
   }

   public static void sendEquippedRadioFreq(IsoPlayer plyr) {
      ByteBufferWriter bb = connection.startPacket();
      PacketType.SyncEquippedRadioFreq.doPacket(bb);
      bb.putByte(plyr.playerIndex);
      bb.putInt(plyr.invRadioFreq.size());

      for (int i = 0; i < plyr.invRadioFreq.size(); i++) {
         bb.putInt(plyr.invRadioFreq.get(i));
      }

      PacketType.SyncEquippedRadioFreq.send(connection);
   }

   public static void receiveSyncEquippedRadioFreq(ByteBufferReader bb, short packetType) {
      short id = bb.getShort();
      int size = bb.getInt();
      IsoPlayer p = IDToPlayerMap.get(id);
      if (p != null) {
         p.invRadioFreq.clear();

         for (int i = 0; i < size; i++) {
            p.invRadioFreq.add(bb.getInt());
         }

         for (int i = 0; i < p.invRadioFreq.size(); i++) {
            System.out.println(p.invRadioFreq.get(i));
         }
      }
   }

   public static void rememberPlayerPosition(IsoPlayer player, float x, float y) {
      if (player != null && !player.isLocalPlayer()) {
         if (positions.containsKey(player.getOnlineID())) {
            positions.get(player.getOnlineID()).set(x, y);
         } else {
            positions.put(player.getOnlineID(), new Vector2(x, y));
         }

         WorldMapRemotePlayer remotePlayer = WorldMapRemotePlayers.instance.getPlayerByID(player.getOnlineID());
         if (remotePlayer != null) {
            remotePlayer.setPosition(x, y);
         }

         player.setLastRemoteUpdate(System.currentTimeMillis());
      }
   }

   public static KahluaTable sortBrowserList(KahluaTableImpl table, String sortType, boolean sortDown, KahluaTableImpl filterTable) {
      KahluaTable newTable = LuaManager.platform.newTable();
      ArrayList<Server> sortedList = new ArrayList<>();
      KahluaTableIterator it = table.iterator();
      boolean filterVersion = filterTable.rawgetBool("version");
      boolean filterEmpty = filterTable.rawgetBool("empty");
      boolean filterWhitelist = filterTable.rawgetBool("whitelist");
      boolean filterPassword = filterTable.rawgetBool("password");
      boolean filterFull = filterTable.rawgetBool("full");
      boolean filterModded = filterTable.rawgetBool("modded");
      String filterName = filterTable.rawgetStr("name").toLowerCase();

      while (it.advance()) {
         Server server = (Server)it.getValue();
         if ((StringUtils.isNullOrEmpty(filterName) || server.getName().toLowerCase().contains(filterName))
            && (filterVersion || server.getVersion().equals(Core.getInstance().getVersionNumber()))
            && (filterEmpty || Integer.parseInt(server.getPlayers()) > 0)
            && (filterWhitelist || server.isOpen())
            && (filterPassword || !server.isPasswordProtected())
            && (filterFull || Integer.parseInt(server.getPlayers()) < Integer.parseInt(server.getMaxPlayers()))
            && (filterModded || StringUtils.isNullOrEmpty(server.getMods()))) {
            sortedList.add(server);
         }
      }
      Comparator<Server> comparator = switch (sortType) {
         case "player" -> Comparator.comparingInt(a -> Integer.parseInt(a.getPlayers()));
         case "ping" -> Comparator.comparingInt(a -> Integer.parseInt(a.getPing()));
         default -> Comparator.comparing(Server::getName);
      };
      sortedList.sort(sortDown ? comparator.reversed() : comparator);
      int size = sortedList.size();

      for (int i = 0; i < size; i++) {
         Server server = sortedList.get(i);
         newTable.rawset(server.getIp() + server.getName() + Rand.Next(0, 10000), server);
      }

      return newTable;
   }

   public enum RequestState {
      Start,
      Loading,
      Complete;
   }
}
