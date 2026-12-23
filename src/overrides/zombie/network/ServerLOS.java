package zombie.network;

import java.util.ArrayList;
import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoPlayer;
import zombie.characters.VisibilityData;
import zombie.core.math.PZMath;
import zombie.core.textures.ColorInfo;
import zombie.debug.DebugType;
import zombie.debug.LogSeverity;
import zombie.iso.IsoGridSquare;
import zombie.iso.LosUtil;
import zombie.iso.IsoGridSquare.ILighting;
import zombie.iso.IsoGridSquare.ResultLight;
import zombie.iso.LosUtil.PerPlayerData;

public class ServerLOS {
   static {
      pzopt.Overrides.onClassLoadedQuiet("zombie.network.ServerLOS"); // pzopt
   }

   public static ServerLOS instance;
   private ServerLOS.LOSThread thread;
   private final ArrayList<ServerLOS.PlayerData> playersMain = new ArrayList<>();
   private final ArrayList<ServerLOS.PlayerData> playersLos = new ArrayList<>();
   private boolean mapLoading;
   private boolean suspended;
   private static final int PD_SIZE_IN_CHUNKS = 12;
   private static final int PD_SIZE_IN_SQUARES = 96;
   boolean wasSuspended;

   private void noise(String str) {
   }

   public static void init() {
      instance = new ServerLOS();
      instance.start();
   }

   public void start() {
      this.thread = new ServerLOS.LOSThread();
      this.thread.setName("LOS");
      this.thread.setDaemon(true);
      this.thread.start();
   }

   public void addPlayer(IsoPlayer player) {
      synchronized (this.playersMain) {
         if (this.findData(player) != null) {
            return;
         }

         ServerLOS.PlayerData data = new ServerLOS.PlayerData(player);
         this.playersMain.add(data);
         synchronized (this.thread.notifier) {
            this.thread.notifier.notify();
         }
      }
   }

   public void removePlayer(IsoPlayer player) {
      synchronized (this.playersMain) {
         ServerLOS.PlayerData data = this.findData(player);
         this.playersMain.remove(data);
         synchronized (this.thread.notifier) {
            this.thread.notifier.notify();
         }
      }
   }

   public boolean isCouldSee(IsoPlayer player, IsoGridSquare sq) {
      ServerLOS.PlayerData data = this.findData(player);
      if (data != null) {
         int minX = data.px - 48;
         int minY = data.py - 48;
         int minZ = data.pz - LosUtil.sizeZ / 2;
         int x = sq.x - minX;
         int y = sq.y - minY;
         int z = sq.z - minZ;
         if (x >= 0 && x < 96 && y >= 0 && y < 96 && z >= 0 && z < LosUtil.sizeZ) {
            return data.visible[x][y][z];
         }
      }

      return false;
   }

   public void doServerZombieLOS(IsoPlayer player) {
      if (ServerMap.instance.updateLosThisFrame) {
         ServerLOS.PlayerData data = this.findData(player);
         if (data != null) {
            if (data.status == ServerLOS.UpdateStatus.NeverDone) {
               data.status = ServerLOS.UpdateStatus.ReadyInMain;
            }

            if (data.status == ServerLOS.UpdateStatus.ReadyInMain) {
               data.status = ServerLOS.UpdateStatus.WaitingInLOS;
               this.noise("WaitingInLOS playerID=" + player.onlineId);
               synchronized (this.thread.notifier) {
                  this.thread.notifier.notify();
               }
            }
         }
      }
   }

   public void updateLOS(IsoPlayer player) {
      ServerLOS.PlayerData data = this.findData(player);
      if (data != null) {
         if (data.status == ServerLOS.UpdateStatus.ReadyInLOS || data.status == ServerLOS.UpdateStatus.ReadyInMain) {
            if (data.status == ServerLOS.UpdateStatus.ReadyInLOS) {
               this.noise("BusyInMain playerID=" + player.onlineId);
            }

            data.status = ServerLOS.UpdateStatus.BusyInMain;
            player.updateLOS();
            data.status = ServerLOS.UpdateStatus.ReadyInMain;
            synchronized (this.thread.notifier) {
               this.thread.notifier.notify();
            }
         }
      }
   }

   private ServerLOS.PlayerData findData(IsoPlayer player) {
      for (int i = 0; i < this.playersMain.size(); i++) {
         if (this.playersMain.get(i).player == player) {
            return this.playersMain.get(i);
         }
      }

      return null;
   }

   public void suspend() {
      this.mapLoading = true;
      this.wasSuspended = this.suspended;

      while (!this.suspended) {
         try {
            Thread.sleep(1L);
         } catch (InterruptedException var2) {
         }
      }

      if (!this.wasSuspended) {
         this.noise("suspend **********");
      }
   }

   public void resume() {
      this.mapLoading = false;
      synchronized (this.thread.notifier) {
         this.thread.notifier.notify();
      }

      if (!this.wasSuspended) {
         this.noise("resume **********");
      }
   }

   private class LOSThread extends Thread {
      public final Object notifier = new Object();

      @Override
      public void run() {
         while (true) {
            try {
               this.runInner();
            } catch (Exception ex) {
               DebugType.General.printException(ex, LogSeverity.Error);
            }
         }
      }

      private void runInner() {
         synchronized (ServerLOS.this.playersMain) {
            ServerLOS.this.playersLos.clear();
            ServerLOS.this.playersLos.addAll(ServerLOS.this.playersMain);
         }

         for (int i = 0; i < ServerLOS.this.playersLos.size(); i++) {
            ServerLOS.PlayerData data = ServerLOS.this.playersLos.get(i);
            if (data.status == ServerLOS.UpdateStatus.WaitingInLOS) {
               data.status = ServerLOS.UpdateStatus.BusyInLOS;
               ServerLOS.this.noise("BusyInLOS playerID=" + data.player.onlineId);
               this.calcLOS(data);
               data.status = ServerLOS.UpdateStatus.ReadyInLOS;
            }

            if (ServerLOS.this.mapLoading) {
               break;
            }
         }

         while (this.shouldWait()) {
            ServerLOS.this.suspended = true;
            synchronized (this.notifier) {
               try {
                  this.notifier.wait();
               } catch (InterruptedException var4) {
               }
            }
         }

         ServerLOS.this.suspended = false;
      }

      private void calcLOS(ServerLOS.PlayerData data) {
         boolean skip = data.px == PZMath.fastfloor(data.player.getX())
            && data.py == PZMath.fastfloor(data.player.getY())
            && data.pz == PZMath.fastfloor(data.player.getZ());
         data.px = PZMath.fastfloor(data.player.getX());
         data.py = PZMath.fastfloor(data.player.getY());
         data.pz = PZMath.fastfloor(data.player.getZ());
         data.player.initLightInfo2();
         if (!skip) {
            int playerIndex = 0;
            PerPlayerData ppd = LosUtil.cachedresults[0];
            ppd.checkSize();
            boolean pzoptChunks = pzopt.LoopAb.on(pzopt.LoopAb.I_B1437); // pzopt: loops=B1437

            if (pzoptChunks) { // pzopt: loops=B1437
               for (byte[][] plane : ppd.cachedresults) { // pzopt: loops=B1437
                  for (byte[] column : plane) java.util.Arrays.fill(column, (byte)0); // pzopt: loops=B1437
               } // pzopt: loops=B1437
            } else for (int x = 0; x < LosUtil.sizeX; x++) { // pzopt: loops=B1437
               for (int y = 0; y < LosUtil.sizeY; y++) {
                  for (int z = 0; z < LosUtil.sizeZ; z++) {
                     ppd.cachedresults[x][y][z] = 0;
                  }
               }
            }

            try {
               IsoPlayer.players[0] = data.player;
               int playerX = data.px;
               int playerY = data.py;
               int playerZ = data.pz;
               int minX = playerX - 48;
               int maxX = minX + 96;
               int minY = playerY - 48;
               int maxY = minY + 96;
               int minZ = playerZ - LosUtil.sizeZ / 2;
               int maxZ = minZ + LosUtil.sizeZ;
               IsoGameCharacter isoGameCharacter = data.player;
               VisibilityData visibilityData = isoGameCharacter.calculateVisibilityData();

               if (pzoptChunks) { // pzopt: loops=B1437
                  for (int x = minX; x < maxX; x++) { // pzopt: loops=B1437
                     zombie.iso.IsoChunk chunk = null; // pzopt: loops=B1437
                     for (int y = minY; y < maxY; y++) { // pzopt: loops=B1437, the same order of squares: one answer feeds the next
                        if (y == minY || (y & 7) == 0) chunk = ServerMap.instance.getChunk(x >> 3, y >> 3); // pzopt: loops=B1437, one chunk for eight columns of sixteen levels
                        boolean[] seen = data.visible[x - minX][y - minY]; // pzopt: loops=B1437
                        int low = minZ; // pzopt: loops=B1437
                        int high = minZ; // pzopt: loops=B1437, levels low .. high - 1 can have a square
                        if (chunk != null && zombie.iso.IsoWorld.instance.isValidSquare(x, y, 0)) { // pzopt: loops=B1437
                           low = Math.max(minZ, Math.max(chunk.getMinLevel(), -32)); // pzopt: loops=B1437
                           high = Math.max(low, Math.min(maxZ, Math.min(chunk.getMaxLevel(), 31) + 1)); // pzopt: loops=B1437
                           if (low >= maxZ) low = high = minZ; // pzopt: loops=B1437
                        } // pzopt: loops=B1437
                        for (int z = minZ; z < maxZ; z++) { // pzopt: loops=B1437
                           IsoGridSquare sq = z >= low && z < high ? chunk.getGridSquare(x & 7, y & 7, z) : null; // pzopt: loops=B1437
                           if (pzopt.LoopCheck.ON) pzopt.LoopCheck.count(pzopt.LoopAb.I_B1437, sq == ServerMap.instance.getGridSquare(x, y, z)); // pzopt: devLoopCheck
                           if (sq != null) { // pzopt: loops=B1437
                              sq.CalcVisibility(0, isoGameCharacter, visibilityData); // pzopt: loops=B1437
                              seen[z - minZ] = sq.isCouldSee(0); // pzopt: loops=B1437
                              sq.checkRoomSeen(0); // pzopt: loops=B1437
                           } else { // pzopt: loops=B1437
                              seen[z - minZ] = false; // pzopt: loops=B1437
                           } // pzopt: loops=B1437
                        } // pzopt: loops=B1437
                     } // pzopt: loops=B1437
                  } // pzopt: loops=B1437
               } else for (int x = minX; x < maxX; x++) { // pzopt: loops=B1437
                  for (int y = minY; y < maxY; y++) {
                     for (int z = minZ; z < maxZ; z++) {
                        IsoGridSquare sq = ServerMap.instance.getGridSquare(x, y, z);
                        if (sq != null) {
                           sq.CalcVisibility(0, isoGameCharacter, visibilityData);
                           data.visible[x - minX][y - minY][z - minZ] = sq.isCouldSee(0);
                           sq.checkRoomSeen(0);
                        } else {
                           data.visible[x - minX][y - minY][z - minZ] = false;
                        }
                     }
                  }
               }
            } finally {
               IsoPlayer.players[0] = null;
            }
         }
      }

      private boolean shouldWait() {
         if (ServerLOS.this.mapLoading) {
            return true;
         }

         for (int i = 0; i < ServerLOS.this.playersLos.size(); i++) {
            ServerLOS.PlayerData data = ServerLOS.this.playersLos.get(i);
            if (data.status == ServerLOS.UpdateStatus.WaitingInLOS) {
               return false;
            }
         }

         synchronized (ServerLOS.this.playersMain) {
            if (ServerLOS.this.playersLos.size() != ServerLOS.this.playersMain.size()) {
               return false;
            }
         }

         return true;
      }
   }

   private static final class PlayerData {
      public IsoPlayer player;
      public ServerLOS.UpdateStatus status = ServerLOS.UpdateStatus.NeverDone;
      public int px;
      public int py;
      public int pz;
      public boolean[][][] visible = new boolean[96][96][LosUtil.sizeZ];

      public PlayerData(IsoPlayer player) {
         this.player = player;
      }
   }

   public static final class ServerLighting implements ILighting {
      private static final byte LOS_SEEN = 1;
      private static final byte LOS_COULD_SEE = 2;
      private static final byte LOS_CAN_SEE = 4;
      private static final ColorInfo lightInfo = new ColorInfo();
      private byte los;

      @Override
      public int lightverts(int i) {
         return 0;
      }

      @Override
      public float lampostTotalR() {
         return 0.0F;
      }

      @Override
      public float lampostTotalG() {
         return 0.0F;
      }

      @Override
      public float lampostTotalB() {
         return 0.0F;
      }

      @Override
      public boolean bSeen() {
         return (this.los & 1) != 0;
      }

      @Override
      public boolean bCanSee() {
         return (this.los & 4) != 0;
      }

      @Override
      public boolean bCouldSee() {
         return (this.los & 2) != 0;
      }

      @Override
      public float darkMulti() {
         return 0.0F;
      }

      @Override
      public float targetDarkMulti() {
         return 0.0F;
      }

      @Override
      public ColorInfo lightInfo() {
         lightInfo.r = 1.0F;
         lightInfo.g = 1.0F;
         lightInfo.b = 1.0F;
         return lightInfo;
      }

      @Override
      public void lightverts(int i, int value) {
      }

      @Override
      public void lampostTotalR(float r) {
      }

      @Override
      public void lampostTotalG(float g) {
      }

      @Override
      public void lampostTotalB(float b) {
      }

      @Override
      public void bSeen(boolean seen) {
         if (seen) {
            this.los = (byte)(this.los | 1);
         } else {
            this.los = (byte)(this.los & -2);
         }
      }

      @Override
      public void bCanSee(boolean canSee) {
         if (canSee) {
            this.los = (byte)(this.los | 4);
         } else {
            this.los = (byte)(this.los & -5);
         }
      }

      @Override
      public void bCouldSee(boolean couldSee) {
         if (couldSee) {
            this.los = (byte)(this.los | 2);
         } else {
            this.los = (byte)(this.los & -3);
         }
      }

      @Override
      public void darkMulti(float f) {
      }

      @Override
      public void targetDarkMulti(float f) {
      }

      @Override
      public int resultLightCount() {
         return 0;
      }

      @Override
      public ResultLight getResultLight(int index) {
         return null;
      }

      @Override
      public void reset() {
         this.los = 0;
      }
   }

   enum UpdateStatus {
      NeverDone,
      WaitingInLOS,
      BusyInLOS,
      ReadyInLOS,
      BusyInMain,
      ReadyInMain;
   }
}
