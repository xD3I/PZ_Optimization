package pzopt;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import zombie.GameWindow;
import zombie.WorldSoundManager;
import zombie.characters.IsoPlayer;
import zombie.chat.ChatElement;
import zombie.iso.IsoChunk;
import zombie.iso.IsoChunkMap;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.objects.IsoTree;
import zombie.iso.objects.IsoWindow;

/**
 * What the loop items keep of objects that leave the world while the reuse thread or the streamer resets them: chunks with sounds (X2), a room's
 * squares (G3), a square's object list (L59), elements with a line to show (B9).
 */
public class LoopLifetimeTest {
   public static void main(String[] args) throws Exception {
      System.setProperty("pzopt.loops", "X2,G3,L59,B9");
      System.setProperty("pzopt.devLoopCheck", "true");
      Check.check(LoopAb.X2 && LoopAb.G3 && LoopAb.L59 && LoopAb.B9 && LoopCheck.ON, "items and checks on");
      sounds();
      room();
      objects();
      talkers();
      for (int id : new int[] {LoopAb.I_X2, LoopAb.I_G3}) {
         Check.check(LoopCheck.checks(id) > 0L && LoopCheck.diffs(id) == 0L, LoopAb.name(id) + ": " + LoopCheck.checks(id) + " checked, " + LoopCheck.diffs(id) + " different");
      }
      System.out.println("LoopLifetimeTest: ok");
   }

   /** A chunk's sound list that must not be looked at while the chunk is in no map. */
   private static final class Watched extends ArrayList<WorldSoundManager.WorldSound> {
      volatile boolean closed;

      private void asked() {
         Check.check(!this.closed, "the sound list of a chunk in no map was looked at");
      }

      @Override
      public boolean isEmpty() {
         this.asked();
         return super.isEmpty();
      }

      @Override
      public int size() {
         this.asked();
         return super.size();
      }

      @Override
      public WorldSoundManager.WorldSound get(int i) {
         this.asked();
         return super.get(i);
      }
   }

   private static WorldSoundManager.WorldSound sound(int life) {
      WorldSoundManager.WorldSound s = WorldSoundManager.instance.getNew();
      s.life = life;
      return s;
   }

   /** X2: a chunk leaves the map with sounds, is reset on another thread and comes back. */
   @SuppressWarnings("unchecked")
   private static void sounds() throws Exception {
      LoopWorld world = new LoopWorld(0, 0);
      IsoChunk c = world.chunk;
      IsoChunkMap map = world.cell.chunkMap[0];
      int width = IsoChunkMap.chunkGridWidth;
      IsoChunk[] chunks = map.getChunks();
      int at = 5 * width + 3;
      chunks[0] = null;
      chunks[at] = c;
      c.wx = 3;
      c.wy = 5;
      Watched list = new Watched();
      LoopWorld.put(c, "soundList", list);
      IsoChunkMap other = LoopWorld.make(IsoChunkMap.class); // the second player's
      IsoChunk[] otherChunks = new IsoChunk[width * width];
      LoopWorld.put(other, "chunksSwapA", otherChunks);
      LoopWorld.put(other, "chunksSwapB", otherChunks);
      other.worldX = other.worldY = width / 2;
      world.cell.chunkMap[1] = other;
      IsoPlayer.numPlayers = 1;

      WorldSoundManager m = WorldSoundManager.instance;
      ArrayList<IsoChunk> listed = (ArrayList<IsoChunk>)field(WorldSoundManager.class, "pzoptSoundChunks").get(m);
      Method sweep = WorldSoundManager.class.getDeclaredMethod("pzoptSweepChunks");
      sweep.setAccessible(true);

      list.add(sound(0));
      list.add(sound(7));
      enter(c, listed);
      sweep.invoke(m);
      Check.check(list.size() == 1 && list.get(0).life == 7 && listed.contains(c) && c.pzoptSoundListed, "in the map: the finished sound goes, the chunk stays listed");

      chunks[at] = null; // it leaves with its sound
      list.closed = true;
      sweep.invoke(m);
      Check.check(listed.isEmpty() && !c.pzoptSoundListed, "in no map: dropped, its list not looked at");

      // the reset of the reuse thread beside the sweep: position and list change at any moment
      ArrayList<WorldSoundManager.WorldSound> plain = new ArrayList<>();
      LoopWorld.put(c, "soundList", plain);
      AtomicBoolean stop = new AtomicBoolean();
      Thread reuse = new Thread(() -> {
         for (int i = 0; !stop.get(); i++) {
            plain.add(null);
            c.wx = i & 7;
            if ((i & 15) == 15) plain.clear();
            c.wy = i >> 3 & 7;
         }
      });
      reuse.start();
      try {
         for (int i = 0; i < 200_000; i++) {
            enter(c, listed);
            sweep.invoke(m);
            Check.check(listed.isEmpty() && !c.pzoptSoundListed, "beside the reset, round " + i);
         }
      } finally {
         stop.set(true);
         reuse.join();
      }

      // reused at another place, with its old entry still listed (no sweep in between)
      enter(c, listed);
      list.closed = false;
      list.clear();
      LoopWorld.put(c, "soundList", list);
      c.wx = 8;
      c.wy = 2;
      chunks[2 * width + 8] = c;
      list.add(sound(0));
      sweep.invoke(m);
      Check.check(list.isEmpty() && listed.isEmpty() && !c.pzoptSoundListed, "back in a map: swept again");
      list.add(sound(3));
      enter(c, listed);
      sweep.invoke(m);
      Check.check(list.size() == 1 && listed.size() == 1, "back in a map: listed again");

      // only in the map of a player the game does not count now: not swept, kept, and swept when he counts again
      chunks[2 * width + 8] = null;
      otherChunks[2 * width + 8] = c;
      list.get(0).life = 0;
      sweep.invoke(m);
      Check.check(list.size() == 1 && listed.size() == 1 && c.pzoptSoundListed, "in a map that is not swept: kept");
      IsoPlayer.numPlayers = 2;
      sweep.invoke(m);
      Check.check(list.isEmpty() && listed.isEmpty(), "two players: swept");
      IsoPlayer.numPlayers = 1;
   }

   private static void enter(IsoChunk c, ArrayList<IsoChunk> listed) { // as addSound does
      if (!c.pzoptSoundListed) {
         c.pzoptSoundListed = true;
         listed.add(c);
      }
   }

   /** G3: every square says goodbye twice, the second time on the reuse thread while the room's list is in use. */
   private static void room() throws Exception {
      RoomSquares room = new RoomSquares();
      ArrayList<IsoGridSquare> gone = new ArrayList<>();
      for (int i = 0; i < 300; i++) {
         IsoGridSquare s = LoopWorld.make(IsoGridSquare.class);
         room.enter(s);
         gone.add(s);
      }
      for (IsoGridSquare s : gone) room.leave(s, false);
      AtomicBoolean stop = new AtomicBoolean();
      Thread reuse = new Thread(() -> {
         while (!stop.get()) {
            for (IsoGridSquare s : gone) room.leave(s, false);
         }
      });
      reuse.start();
      Field foreign = field(RoomSquares.class, "foreign");
      try {
         for (int round = 0; round < 300; round++) {
            ArrayList<IsoGridSquare> in = new ArrayList<>();
            for (int i = 0; i < 100; i++) {
               IsoGridSquare s = LoopWorld.make(IsoGridSquare.class);
               Check.check(!room.has(s), "a new square");
               room.enter(s);
               in.add(s);
            }
            for (IsoGridSquare s : in) Check.check(room.has(s), "a square of the room");
            for (IsoGridSquare s : in) room.leave(s, false);
            Check.check(room.isEmpty() && !foreign.getBoolean(room), "the second goodbye is no change by somebody else");
         }
      } finally {
         stop.set(true);
         reuse.join();
      }
   }

   /** L59: the game thread asks while another thread fills or empties the list; after the hand-over the answer is right. */
   private static void objects() throws Exception {
      GameWindow.gameThread = Thread.currentThread();
      IsoObject plain = LoopWorld.make(IsoObject.class), tree = LoopWorld.make(IsoTree.class), window = LoopWorld.make(IsoWindow.class);
      for (int round = 0; round < 4000; round++) {
         ObjectList list = new ObjectList(2);
         list.add(plain);
         int kind = round & 3;
         Thread loader = new Thread(() -> {
            list.add(tree);
            list.add(plain);
            if (kind == 1) list.remove(tree);
            if (kind == 2) list.set(0, window);
            if (kind == 3) list.clear();
         });
         loader.start();
         while (loader.isAlive()) {
            try {
               list.kinds();
            } catch (IndexOutOfBoundsException | NullPointerException e) {
               // the game's own walk over a list that shrinks beside it ends the same way
            }
         }
         loader.join();
         Check.check(list.tree() == (kind == 1 || kind == 3 ? null : tree), "the tree after round " + round);
         Check.check(list.without(IsoWindow.class) == (kind != 2), "the window after round " + round);
      }
   }

   /** B9: a radio that left the world with a line up does not count for ever. */
   private static void talkers() throws Exception {
      ChatElement stays = talker();
      talker();
      Field has = field(ChatElement.class, "hasChatToDisplay");
      Check.check(ChatElement.pzoptAnyChat(), "lines up");
      has.setBoolean(stays, false);
      boolean any = true;
      for (int i = 0; i < 50 && any; i++) {
         System.gc();
         Thread.sleep(10L);
         any = ChatElement.pzoptAnyChat();
      }
      Check.check(!any, "the owner is gone, its line too");
      has.setBoolean(stays, true);
      talks(stays);
      Check.check(ChatElement.pzoptAnyChat(), "a new line of the one that stayed");
   }

   private static ChatElement talker() throws Exception {
      ChatElement c = LoopWorld.make(ChatElement.class);
      field(ChatElement.class, "hasChatToDisplay").setBoolean(c, true);
      talks(c);
      return c;
   }

   private static void talks(ChatElement c) throws Exception {
      Method talks = ChatElement.class.getDeclaredMethod("pzoptTalks");
      talks.setAccessible(true);
      talks.invoke(c);
   }

   private static Field field(Class<?> c, String name) throws NoSuchFieldException {
      Field f = c.getDeclaredField(name);
      f.setAccessible(true);
      return f;
   }
}
