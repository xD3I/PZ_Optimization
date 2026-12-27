package pzopt;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL45;

/** Dev rig (devKeepFilm, with devKeepCheck=1): the kept picture and the usual composite of the same frames, filmed side by side (harness/finish/keepfilm.py). */
final class KeepFilm {
   private KeepFilm() {
   }

   private static int[] box; // x, y (window px from the lower left), width, height, seconds to wait, pairs, ms between two
   private static long filmStart, filmLast;
   private static java.nio.ByteBuffer reel;
   private static final StringBuilder times = new StringBuilder();
   private static int shot;

   /** devKeepFilm: a crop of the kept picture and of the usual composite of the same frame, one pair after the other in memory, written at the end. */
   static void film(int kept, int color, float zoom) {
      long now = System.nanoTime();
      if (box == null) {
         box = java.util.Arrays.stream(Config.DEV_KEEP_FILM.split(",")).mapToInt(s -> Integer.parseInt(s.trim())).toArray();
         filmStart = now + box[4] * 1_000_000_000L;
         reel = org.lwjgl.system.MemoryUtil.memAlloc(Math.multiplyExact(box[2] * box[3] * 8, box[5]));
      }
      if (reel == null || now < filmStart || now - filmLast < box[6] * 1_000_000L) {
         return;
      }
      filmLast = now;
      int one = box[2] * box[3] * 4;
      GL45.glGetTextureSubImage(kept, 0, box[0], box[1], 0, box[2], box[3], 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, reel.slice(shot * 2 * one, one));
      GL45.glGetTextureSubImage(color, 0, box[0], box[1], 0, box[2], box[3], 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, reel.slice((shot * 2 + 1) * one, one));
      times.append((now - filmStart) / 1_000_000.0).append('\n');
      if (++shot < box[5]) {
         return;
      }
      java.nio.ByteBuffer done = reel;
      reel = null;
      Thread w = new Thread(() -> {
         java.io.File d = FrameCapture.dir();
         d.mkdirs();
         try (java.io.FileOutputStream o = new java.io.FileOutputStream(new java.io.File(d, "keepfilm-" + box[2] + "x" + box[3] + ".rgba"))) {
            while (done.hasRemaining()) {
               o.getChannel().write(done);
            }
            java.nio.file.Files.writeString(new java.io.File(d, "keepfilm.txt").toPath(), times.toString());
            Log.info("keepCheck: film written, " + shot + " pairs, zoom " + zoom);
         } catch (java.io.IOException e) {
            Log.warn("keepCheck: " + e);
         } finally {
            org.lwjgl.system.MemoryUtil.memFree(done);
         }
      }, "pzopt-keepfilm");
      w.setDaemon(true);
      w.start();
   }
}
