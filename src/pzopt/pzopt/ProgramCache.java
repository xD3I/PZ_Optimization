package pzopt;

import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL41;

/**
 * programCache (2026-12-05, the Minecraft-mod techniques pass; Iris keeps a shader pack's compiled programs): a linked GLSL
 * program is kept on disk as the driver's own binary (glGetProgramBinary) under <cache>/pzopt/programs, and the next launch
 * loads it with glProgramBinary instead of compiling its units and linking. The key is a hash of the driver's vendor /
 * renderer / version strings and, per unit, its type, its attribute bindings and its final source text (after the game's
 * include processing and every pzopt patcher), so a changed setting, shader file, mod or driver is a different entry. The
 * directory is stamped with the pzopt build (pzopt.CacheDir).
 *
 * <p>Game programs: ShaderProgram.compile calls {@link #begin}; each unit's ShaderUnit.compile then hands its
 * glCompileShader to {@link #defer} instead of issuing it; {@link #load} answers after the units' sources are known: a hit
 * loads the binary (the program is then linked: no compile, attach, link or validation), a miss issues the held compiles
 * and lets the stock attach / link / validation run, after which {@link #store} writes the binary. The uniform walk and the
 * compile listeners run the same either way (a program binary restores the state right after the link).
 * pzopt's own programs: {@link #loadPair} / {@link #storePair} from pzopt.Shaders.program.
 *
 * <p>{@code shaderParallelCompile} uses the same hand-over: with KHR_parallel_shader_compile switched on (pzopt.GlContext)
 * the held compiles of a program are all issued before the first status query, so the driver compiles the units side by
 * side. Render thread only.
 */
public final class ProgramCache {
   public static final boolean CACHE = Config.PROGRAM_CACHE && Overrides.enabled();
   private static final boolean NOSTORE = "nostore".equals(Config.DEV_PROGRAM_CACHE);
   private static Object curProgram;
   private static int count;
   private static int[] ids = new int[8], types = new int[8];
   private static String[] sources = new String[8], attribs = new String[8];
   private static String pendingKey, pairKey;
   private static int pendingProgram;
   private static String driver;
   private static File dir;
   private static int formats = -1;
   public static long hits, misses, stores, loadFails, storeFails, bytesRead, bytesStored, loadNs, storeNs;

   private ProgramCache() {
   }

   private static boolean active() {
      return CACHE || GlContext.parallelCompile;
   }

   private static boolean available() {
      if (formats < 0) {
         try {
            boolean has = GL.getCapabilities().OpenGL41 || GL.getCapabilities().GL_ARB_get_program_binary;
            formats = has ? GL11.glGetInteger(GL41.GL_NUM_PROGRAM_BINARY_FORMATS) : 0;
            driver = GL11.glGetString(GL11.GL_VENDOR) + "|" + GL11.glGetString(GL11.GL_RENDERER) + "|" + GL11.glGetString(GL11.GL_VERSION);
            dir = formats > 0 ? CacheDir.open("programs") : null;
            Log.info("program cache: " + (formats > 0 && dir != null ? "on, " + dir : "off, the driver keeps no program binaries") + " (" + formats + " binary formats, " + driver
               + (NOSTORE ? ", read only" : "") + ")");
         } catch (Throwable t) {
            formats = 0;
            Log.warn("program cache: off (" + t + ")");
         }
      }
      return formats > 0 && dir != null;
   }

   /** ShaderProgram.compile: the units of {@code program} that compile next hand their compile over. */
   public static void begin(Object program) {
      count = 0;
      curProgram = active() ? program : null;
   }

   /** ShaderUnit.compile, the source is set: true = do not compile now ({@link #load} decides). */
   public static boolean defer(Object parent, int shaderId, int glType, String source, String attribKey) {
      if (curProgram == null || parent != curProgram) {
         return false;
      }
      if (count == ids.length) {
         ids = java.util.Arrays.copyOf(ids, count * 2);
         types = java.util.Arrays.copyOf(types, count * 2);
         sources = java.util.Arrays.copyOf(sources, count * 2);
         attribs = java.util.Arrays.copyOf(attribs, count * 2);
      }
      ids[count] = shaderId;
      types[count] = glType;
      sources[count] = source;
      attribs[count] = attribKey;
      count++;
      return true;
   }

   private static String key(String salt, int n, int[] t, String[] a, String[] s) throws Exception {
      return keyOf(driver, salt, n, t, a, s);
   }

   /** The cache key of a program: driver strings, salt (game / pzopt), per unit its type, attribute bindings and source. */
   static String keyOf(String driver, String salt, int n, int[] t, String[] a, String[] s) throws Exception {
      MessageDigest md = MessageDigest.getInstance("SHA-256");
      md.update(driver.getBytes(StandardCharsets.UTF_8));
      md.update(salt.getBytes(StandardCharsets.UTF_8));
      for (int i = 0; i < n; i++) {
         md.update(("\0" + t[i] + "\0" + (a == null ? "" : a[i]) + "\0").getBytes(StandardCharsets.UTF_8));
         md.update(s[i].getBytes(StandardCharsets.UTF_8));
      }
      byte[] d = md.digest();
      StringBuilder b = new StringBuilder(40);
      for (int i = 0; i < 20; i++) {
         b.append(Character.forDigit(d[i] >> 4 & 15, 16)).append(Character.forDigit(d[i] & 15, 16));
      }
      return b.toString();
   }

   /**
    * ShaderProgram.compile, after its units went through ShaderUnit.compile. True: {@code programId} is linked from the
    * cache. False: the held compiles are issued (their logs printed as stock does) and the stock path goes on.
    */
   public static boolean load(Object program, int programId, boolean unitsOk) {
      if (curProgram == null) {
         return false;
      }
      curProgram = null;
      pendingKey = null;
      int n = count;
      if (!unitsOk) {
         return false;
      }
      String key = null;
      try {
         if (CACHE && available() && n > 0) {
            key = key("game", n, types, attribs, sources);
            if (loadBinary(programId, new File(dir, key + ".bin"))) {
               hits++;
               clear(n);
               return true;
            }
         }
      } catch (Throwable t) {
         Log.warn("program cache: load: " + t);
         key = null;
      }
      for (int i = 0; i < n; i++) {
         GL20.glCompileShader(ids[i]);
      }
      for (int i = 0; i < n; i++) {
         zombie.core.opengl.ShaderProgram.printLogInfo(ids[i]);
      }
      if (key != null) {
         misses++;
         if (!NOSTORE) {
            GL41.glProgramParameteri(programId, GL41.GL_PROGRAM_BINARY_RETRIEVABLE_HINT, GL11.GL_TRUE);
            pendingKey = key;
            pendingProgram = programId;
         }
      }
      clear(n);
      return false;
   }

   private static void clear(int n) {
      for (int i = 0; i < n; i++) {
         sources[i] = null;
         attribs[i] = null;
      }
      count = 0;
   }

   private static boolean loadBinary(int programId, File f) {
      if (!f.isFile()) {
         return false;
      }
      long t0 = System.nanoTime();
      try {
         byte[] raw = Files.readAllBytes(f.toPath());
         if (raw.length < 8) {
            f.delete();
            return false;
         }
         ByteBuffer buf = ByteBuffer.allocateDirect(raw.length).order(ByteOrder.LITTLE_ENDIAN);
         buf.put(raw).flip();
         int format = buf.getInt();
         GL41.glProgramBinary(programId, format, buf.slice());
         boolean ok = GL20.glGetProgrami(programId, GL20.GL_LINK_STATUS) != 0;
         if (!ok) {
            loadFails++;
            f.delete();
            if (!GlContext.noError) {
               while (GL11.glGetError() != 0) {
               }
            }
         } else {
            bytesRead += raw.length;
         }
         return ok;
      } catch (Throwable t) {
         loadFails++;
         Log.warn("program cache: " + f.getName() + ": " + t);
         return false;
      } finally {
         loadNs += System.nanoTime() - t0;
      }
   }

   private static void storeBinary(int programId, String key) {
      long t0 = System.nanoTime();
      try {
         int len = GL20.glGetProgrami(programId, GL41.GL_PROGRAM_BINARY_LENGTH);
         if (len <= 0) {
            storeFails++;
            return;
         }
         ByteBuffer buf = ByteBuffer.allocateDirect(len).order(ByteOrder.nativeOrder());
         IntBuffer length = ByteBuffer.allocateDirect(4).order(ByteOrder.nativeOrder()).asIntBuffer();
         IntBuffer format = ByteBuffer.allocateDirect(4).order(ByteOrder.nativeOrder()).asIntBuffer();
         GL41.glGetProgramBinary(programId, length, format, buf);
         int got = length.get(0);
         if (got <= 0 || got > len) {
            storeFails++;
            return;
         }
         byte[] out = new byte[4 + got];
         ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN).putInt(format.get(0));
         buf.get(out, 4, got);
         File tmp = new File(dir, key + ".tmp"), dst = new File(dir, key + ".bin");
         Files.write(tmp.toPath(), out);
         Files.move(tmp.toPath(), dst.toPath(), StandardCopyOption.REPLACE_EXISTING);
         stores++;
         bytesStored += out.length;
      } catch (Throwable t) {
         storeFails++;
         Log.warn("program cache: store " + key + ": " + t);
      } finally {
         storeNs += System.nanoTime() - t0;
      }
   }

   /** ShaderProgram.compile, linked and validated from sources: keep the binary. */
   public static void store(int programId, String name) {
      String key = pendingKey;
      pendingKey = null;
      if (key != null && pendingProgram == programId) {
         storeBinary(programId, key);
      }
   }

   /** ShaderProgram.compile, a failure path: nothing is kept. */
   public static void end() {
      pendingKey = null;
      curProgram = null;
   }

   /** pzopt.Shaders.program: a linked program for these sources from the cache, or 0. */
   static int loadPair(String vertexSource, String fragmentSource) {
      pairKey = null;
      if (!CACHE || !available()) {
         return 0;
      }
      try {
         String key = key("pzopt", 2, new int[] {GL20.GL_VERTEX_SHADER, GL20.GL_FRAGMENT_SHADER}, null, new String[] {vertexSource, fragmentSource});
         File f = new File(dir, key + ".bin");
         if (f.isFile()) {
            int program = GL20.glCreateProgram();
            if (loadBinary(program, f)) {
               hits++;
               return program;
            }
            GL20.glDeleteProgram(program);
         }
         misses++;
         if (!NOSTORE) {
            pairKey = key;
         }
      } catch (Throwable t) {
         Log.warn("program cache: load: " + t);
      }
      return 0;
   }

   /** pzopt.Shaders.program, before its link: ask the driver to keep the binary retrievable. */
   static void beforeLinkPair(int program) {
      if (pairKey != null) {
         GL41.glProgramParameteri(program, GL41.GL_PROGRAM_BINARY_RETRIEVABLE_HINT, GL11.GL_TRUE);
      }
   }

   /** pzopt.Shaders.program, linked from sources. */
   static void storePair(int program) {
      String key = pairKey;
      pairKey = null;
      if (key != null) {
         storeBinary(program, key);
      }
   }

   static String summary() {
      return CACHE ? String.format(java.util.Locale.ROOT, "program cache: hits %d (%.1f MB, %.1f ms), misses %d, stored %d (%.1f MB, %.1f ms), load failures %d, store failures %d",
         hits, bytesRead / 1048576.0, loadNs / 1e6, misses, stores, bytesStored / 1048576.0, storeNs / 1e6, loadFails, storeFails) : "program cache: off";
   }
}
