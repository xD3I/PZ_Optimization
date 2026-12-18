package zombie.popman.animal;

import java.util.ArrayList;
import zombie.characters.IsoPlayer;
import zombie.characters.animals.IsoAnimal;
import zombie.core.raknet.UdpConnection;
import zombie.debug.DebugType;
import zombie.iso.IsoChunkMap;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoWorld;
import zombie.iso.Vector2;
import zombie.iso.objects.IsoDeadBody;
import zombie.network.IsoObjectID;
import zombie.network.PacketTypes.PacketType;
import zombie.network.packets.INetworkPacket;
import zombie.util.Type;

public class AnimalInstanceManager {
   static {
      pzopt.Overrides.onClassLoadedQuiet("zombie.popman.animal.AnimalInstanceManager"); // pzopt
   }

   private static final AnimalInstanceManager instance = new AnimalInstanceManager();
   private static final Vector2 movement = new Vector2();
   private static final IsoObjectID<IsoAnimal> AnimalMap = new IsoObjectID<>(IsoAnimal.class);

   public static AnimalInstanceManager getInstance() {
      return instance;
   }

   public short allocateID() {
      for (int attempts = 0; attempts < 32767; attempts++) {
         short id = AnimalMap.allocateID();
         if (AnimalMap.get(id) == null) {
            return id;
         }
      }

      throw new IllegalStateException("Failed to allocate unique animal ID");
   }

   public void add(IsoAnimal animal, short onlineID) {
      DebugType.Animal.noise("Animal add id=%d", onlineID);
      AnimalMap.remove(animal);
      animal.setOnlineID(onlineID);
      AnimalMap.put(onlineID, animal);
   }

   public void remove(IsoAnimal animal) {
      DebugType.Animal.noise("Animal remove id=%d", animal.getOnlineID());
      AnimalMap.remove(animal.getOnlineID());
   }

   public IsoAnimal get(short id) {
      return AnimalMap.get(id);
   }

   public IsoObjectID<IsoAnimal> getAnimals() {
      return AnimalMap;
   }

   private void updateLocal(IsoAnimal animal) {
      AnimalSynchronizationManager.getInstance().setSendToClients(animal.getOnlineID());
   }

   private void updateRemote(IsoAnimal animal) {
   }

   public void update(IsoAnimal animal) {
      if (animal.isLocalPlayer()) {
         this.updateLocal(animal);
      } else {
         this.updateRemote(animal);
      }
   }

   public static void removeAnimals(UdpConnection connection) {
      int radius = (IsoChunkMap.chunkGridWidth / 2 + 2) * 8;

      for (IsoPlayer player : connection.players) {
         if (player != null) {
            int x = (int)player.getX();
            int y = (int)player.getY();
            ArrayList<IsoAnimal> removed = new ArrayList<>();

            for (IsoAnimal animal : getInstance().getAnimals()) {
               if (animal != null) {
                  removed.add(animal);
               }
            }

            removed.forEach(IsoAnimal::remove);

            for (int z = 0; z < (pzopt.LoopAb.on(pzopt.LoopAb.I_N1) ? 32 : 64); z++) { // pzopt: loops=N1, no square above level 31
               for (int y1 = y - radius; y1 <= y + radius; y1++) {
                  for (int x1 = x - radius; x1 <= x + radius; x1++) {
                     IsoGridSquare square = IsoWorld.instance.currentCell.getGridSquare(x1, y1, z);
                     if (square != null) {
                        for (int i = square.getStaticMovingObjects().size() - 1; i >= 0; i--) {
                           IsoDeadBody deadBody = Type.tryCastTo(square.getStaticMovingObjects().get(i), IsoDeadBody.class);
                           if (deadBody != null && deadBody.isAnimal()) {
                              INetworkPacket.sendToAll(PacketType.RemoveCorpseFromMap, deadBody);
                              deadBody.removeFromWorld();
                              deadBody.removeFromSquare();
                           }
                        }

                        for (int i = square.getMovingObjects().size() - 1; i >= 0; i--) {
                           if (square.getMovingObjects().get(i) instanceof IsoAnimal animal) {
                              animal.remove();
                           }
                        }
                     }
                  }
               }
            }
         }
      }
   }

   public void stop() {
      ArrayList<IsoAnimal> removed = new ArrayList<>();

      for (IsoAnimal animal : getInstance().getAnimals()) {
         removed.add(animal);
      }

      removed.forEach(IsoAnimal::remove);
   }
}
