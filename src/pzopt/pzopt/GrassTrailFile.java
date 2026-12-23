package pzopt;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterInputStream;

/**
 * The trails and the cut grass of the rendered lawn in the save ({@code <save>/pzopt/trails/grass.bin}, 2026-12-23): of each chunk
 * that holds some, how long ago each half square was trodden and cut and the way it was trodden. Ages, not times: a trail goes on
 * standing up where it was when the game was left. No game classes, no OpenGL.
 */
final class GrassTrailFile {
   static final int SIDE = 16, TEXELS = SIDE * SIDE; // half squares a chunk
   static final float NONE = -1F;
   private static final int MAGIC = 0x505A4754, VERSION = 1, MOST = 4096; // "PZGT"

   static final class Chunk {
      final int wx, wy;
      float trodden = NONE, cut = NONE; // the chunk's newest, its neighbours' that reach into it too
      final float[] treadAge = new float[TEXELS], cutAge = new float[TEXELS], heading = new float[TEXELS];

      Chunk(int wx, int wy) {
         this.wx = wx;
         this.wy = wy;
      }
   }

   private GrassTrailFile() {
   }

   /** Nothing to keep: the file goes. */
   static void write(Path f, List<Chunk> chunks) throws IOException {
      if (chunks.isEmpty()) {
         Files.deleteIfExists(f);
         return;
      }
      Files.createDirectories(f.getParent());
      Path t = f.resolveSibling(f.getFileName() + ".tmp");
      try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(new DeflaterOutputStream(Files.newOutputStream(t))))) {
         out.writeInt(MAGIC);
         out.writeInt(VERSION);
         out.writeInt(chunks.size());
         for (Chunk c : chunks) {
            out.writeInt(c.wx);
            out.writeInt(c.wy);
            out.writeFloat(c.trodden);
            out.writeFloat(c.cut);
            for (int i = 0; i < TEXELS; i++) {
               out.writeFloat(c.treadAge[i]);
               out.writeFloat(c.cutAge[i]);
               out.writeFloat(c.heading[i]);
            }
         }
      }
      Files.move(t, f, StandardCopyOption.REPLACE_EXISTING);
   }

   /** Empty: no such file. */
   static List<Chunk> read(Path f) throws IOException {
      List<Chunk> r = new ArrayList<>();
      if (!Files.isRegularFile(f)) {
         return r;
      }
      try (DataInputStream in = new DataInputStream(new BufferedInputStream(new InflaterInputStream(Files.newInputStream(f))))) {
         if (in.readInt() != MAGIC || in.readInt() != VERSION) {
            throw new IOException("another version");
         }
         int n = in.readInt();
         if (n < 0 || n > MOST) {
            throw new IOException(n + " chunks");
         }
         for (; n > 0; n--) {
            Chunk c = new Chunk(in.readInt(), in.readInt());
            c.trodden = in.readFloat();
            c.cut = in.readFloat();
            for (int i = 0; i < TEXELS; i++) {
               c.treadAge[i] = in.readFloat();
               c.cutAge[i] = in.readFloat();
               c.heading[i] = in.readFloat();
            }
            r.add(c);
         }
      }
      return r;
   }

   // ------------------------------------------------------------------------ the trail map (GrassTrails: 256 x 256 texels of 4 floats)

   private static int texel(int wx, int wy, int i) {
      return ((wy * SIDE + i / SIDE & 255) * 256 + (wx * SIDE + i % SIDE & 255)) * 4;
   }

   /** The key a chunk's texels carry (GrassTrails.STAMP, Sway.trailUniform). */
   static float key(int wx, int wy) {
      return (wx * SIDE >> 8 & 255) + 256F * (wy * SIDE >> 8 & 255);
   }

   /** A chunk's part of the map at the time {@code now}; what is older than its limit has gone. */
   static Chunk take(java.nio.FloatBuffer map, int wx, int wy, float now, float treadLimit, float cutLimit) {
      Chunk c = new Chunk(wx, wy);
      float key = key(wx, wy);
      for (int i = 0; i < TEXELS; i++) {
         int o = texel(wx, wy, i);
         boolean mine = map.get(o + 2) == key;
         float a = now - map.get(o), b = now - map.get(o + 1);
         c.treadAge[i] = mine && a >= 0F && a < treadLimit ? a : NONE;
         c.cutAge[i] = mine && b >= 0F && b < cutLimit ? b : NONE;
         c.heading[i] = c.treadAge[i] == NONE ? 0F : map.get(o + 3);
      }
      return c;
   }

   /** The map still holds something of chunk (wx, wy) or of one beside it (a trail blends half a square over the border). */
   static boolean holds(java.nio.FloatBuffer map, int wx, int wy, float now, float treadLimit, float cutLimit) {
      for (int y = wy - 1; y <= wy + 1; y++) {
         for (int x = wx - 1; x <= wx + 1; x++) {
            float key = key(x, y);
            for (int i = 0; i < TEXELS; i++) {
               int o = texel(x, y, i);
               if (map.get(o + 2) == key && (now - map.get(o) < treadLimit || now - map.get(o + 1) < cutLimit)) {
                  return true;
               }
            }
         }
      }
      return false;
   }

   static void put(java.nio.FloatBuffer map, Chunk c, float now) {
      float key = key(c.wx, c.wy);
      for (int i = 0; i < TEXELS; i++) {
         if (c.treadAge[i] < 0F && c.cutAge[i] < 0F) {
            continue; // (the map repeats every 16 chunks: the texel may be another chunk's)
         }
         int o = texel(c.wx, c.wy, i);
         map.put(o, c.treadAge[i] < 0F ? -1e9F : now - c.treadAge[i]);
         map.put(o + 1, c.cutAge[i] < 0F ? -1e9F : now - c.cutAge[i]);
         map.put(o + 2, key);
         map.put(o + 3, c.heading[i]);
      }
   }
}
