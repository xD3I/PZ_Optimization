package pzopt;

import java.lang.reflect.Constructor;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;
import java.util.function.IntFunction;
import org.lwjgl.PointerBuffer;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GLCapabilities;
import org.lwjgl.system.CallbackI;
import org.lwjgl.system.FunctionProvider;
import org.lwjgl.system.JNI;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.system.linux.MMAN;

/**
 * devGlCensus (2026-12-05, the Minecraft-mod techniques pass, package draws): what the render thread asks of the driver, by
 * entry point. LWJGL's function table is rebuilt (as pzopt.CoreGl does on macOS) so that every GL entry point the driver has
 * goes through a 14-byte trampoline (lock inc of its own counter, jmp to the driver; Linux x86-64): signature-free, so all
 * ~2,700 entry points are counted, at a cost of about a nanosecond a call. The entry points that set a piece of state the
 * batcher sets again and again (bind texture / buffer / framebuffer / VAO, active unit, use program, enable / disable,
 * blend / depth / alpha function, viewport, scissor, texture parameter, uniform1i / 1f, attribute pointers) additionally go
 * through a libffi callback that compares the call with the value this census last saw: "redundant" = the same value again.
 * Those callbacks are slow (a Java upcall each), so a census run is for counts, never for timing. State the census cannot see
 * change (glPopAttrib, multi-binds, DSA binds) resets its record, so "redundant" is a lower bound.
 * Console line "gl census" every 5 s: calls a frame by entry point, and the redundant share of the checked ones.
 */
public final class GlCensus {
   public static final boolean ON = Config.DEV_GL_CENSUS;
   /**
    * devGlRepeat=glEnable,glActiveTexture,...: the listed entry points (integer arguments only, state setters) go through a
    * trampoline that calls the driver twice with the same arguments while a byte flag is set (RingIndex.frameStart sets it
    * per frame, alternated by devGlAlternateKeys=devGlRepeat): the second call is a same-value repeat by construction, so the
    * measured cost of the doubled frames is the price of that many redundant state calls, the bound of what eliding the
    * census's repeats can return (2026-12-05, package draws, technique 7).
    */
   private static final java.util.Set<String> REPEAT = new java.util.HashSet<>(java.util.Arrays.asList(Config.DEV_GL_REPEAT.replace(" ", "").split(",")));
   private static final java.util.Set<String> REPEAT_OK = new java.util.HashSet<>(java.util.Arrays.asList("glEnable", "glDisable", "glActiveTexture", "glBindTexture",
      "glDepthFunc", "glDepthMask", "glBlendFunc", "glBlendFuncSeparate", "glEnableVertexAttribArray", "glDisableVertexAttribArray", "glVertexAttribPointer", "glBindBuffer",
      "glUseProgram", "glUniform1i", "glStencilFunc", "glStencilMask", "glStencilOp", "glColorMask", "glBindVertexArray", "glBindFramebuffer"));
   public static final boolean REPEAT_ON = !Config.DEV_GL_REPEAT.isBlank();
   private static long repeatFlag;
   private static int repeats;
   private static final int MAX = 8192;
   private static final long CODE_BYTES = MAX * 16L;
   private static final int UNKNOWN = Integer.MIN_VALUE;
   private static long mem;
   private static int n;
   private static final ArrayList<String> names = new ArrayList<>();
   private static final HashMap<String, Long> byName = new HashMap<>();
   private static final HashMap<String, Long> hooks = new HashMap<>();
   private static final ArrayList<Object> keep = new ArrayList<>();
   private static FunctionProvider base;
   private static long[] last = new long[MAX];
   private static boolean active;
   private static long frames, lastLogNs;

   // redundancy bookkeeping (render thread)
   private static final String[] R_NAMES = {"glBindTexture", "glActiveTexture", "glUseProgram", "glEnable", "glDisable", "glBindBuffer", "glBindFramebuffer",
      "glBindVertexArray", "glUniform1i", "glUniform1f", "glBlendFunc", "glBlendFuncSeparate", "glDepthFunc", "glAlphaFunc", "glViewport", "glScissor",
      "glTexParameteri", "glEnableVertexAttribArray", "glDisableVertexAttribArray", "glVertexAttribPointer", "glDepthMask"};
   private static final long[] rCalls = new long[R_NAMES.length], rSame = new long[R_NAMES.length];
   private static int unit, program = UNKNOWN, vao = UNKNOWN, depthFunc = UNKNOWN, alphaFunc = UNKNOWN, depthMask = UNKNOWN, epoch;
   // where the repeats come from: every 256th repeat of a kind records its first three callers outside LWJGL / pzopt.GlCensus
   private static final int[] sampleTick = new int[R_NAMES.length];
   private static final HashMap<String, long[]> sites = new HashMap<>();
   private static final HashMap<Long, long[]> capCalls = new HashMap<>(); // (enable << 32 | cap) -> {calls, repeats}
   private static float alphaRef;
   private static final int[] tex2d = new int[256];
   private static final int[] blend = {UNKNOWN, 0, 0, 0}, viewport = {UNKNOWN, 0, 0, 0}, scissor = {UNKNOWN, 0, 0, 0};
   private static final HashMap<Long, Integer> caps = new HashMap<>(), buffers = new HashMap<>(), fbos = new HashMap<>(), otherTex = new HashMap<>(),
      u1i = new HashMap<>(), u1f = new HashMap<>(), texParam = new HashMap<>(), vaa = new HashMap<>();
   private static final HashMap<Long, long[]> pointers = new HashMap<>();

   private GlCensus() {
   }

   /** Display.create: the capabilities to use (the stock ones unless the census is on and installs). */
   public static GLCapabilities capabilities(GLCapabilities stock) {
      if (!ON && !REPEAT_ON) {
         return stock;
      }
      try {
         String arch = System.getProperty("os.arch", ""), os = System.getProperty("os.name", "").toLowerCase();
         if (!(arch.equals("amd64") || arch.equals("x86_64")) || !os.contains("linux")) {
            Log.warn("gl census: Linux x86-64 only (" + os + " " + arch + "), off");
            return stock;
         }
         GLCapabilities c = install(stock);
         if (REPEAT_ON) {
            Log.info("gl repeat: " + repeats + " entry points doubled while the flag is set: " + Config.DEV_GL_REPEAT);
         }
         Log.info("gl census: " + (ON ? "on" : "off (repeat only)") + ", " + n + " entry points counted, " + hooks.size() + " checked for repeats; OpenGL46 " + c.OpenGL46 + " (stock " + stock.OpenGL46
            + "), bindless " + c.GL_ARB_bindless_texture + " (stock " + stock.GL_ARB_bindless_texture + ")");
         return c;
      } catch (Throwable t) {
         Log.warn("gl census: install failed, off: " + t);
         active = false;
         GL.setCapabilities(stock);
         return stock;
      }
   }

   private static GLCapabilities install(GLCapabilities stock) throws Exception {
      base = GL.getFunctionProvider();
      mem = MMAN.mmap(null, 0L, CODE_BYTES * 2L, MMAN.PROT_READ | MMAN.PROT_WRITE | MMAN.PROT_EXEC, MMAN.MAP_PRIVATE | MMAN.MAP_ANONYMOUS, -1, 0L);
      if (mem == 0L || mem == -1L) {
         throw new IllegalStateException("no executable mapping");
      }
      java.util.Arrays.fill(tex2d, UNKNOWN);
      Set<String> exts = new HashSet<>();
      int major = GL11C.glGetInteger(GL30C.GL_MAJOR_VERSION), minor = GL11C.glGetInteger(GL30C.GL_MINOR_VERSION);
      int[] versions = {11, 12, 13, 14, 15, 20, 21, 30, 31, 32, 33, 40, 41, 42, 43, 44, 45, 46};
      for (int v : versions) {
         if (v / 10 < major || v / 10 == major && v % 10 <= minor) {
            exts.add("OpenGL" + v);
         }
      }
      int count = GL11C.glGetInteger(GL30C.GL_NUM_EXTENSIONS);
      for (int i = 0; i < count; i++) {
         exts.add(GL30C.glGetStringi(GL11C.GL_EXTENSIONS, i));
      }
      repeatFlag = mem + CODE_BYTES * 2L - 64L;
      MemoryUtil.memPutLong(repeatFlag, 0L);
      if (ON) {
         registerHooks();
      }
      FunctionProvider ours = new FunctionProvider() {
         @Override
         public long getFunctionAddress(ByteBuffer name) {
            return address(MemoryUtil.memASCII(MemoryUtil.memAddress(name)));
         }

         @Override
         public long getFunctionAddress(CharSequence cs) {
            return address(cs.toString());
         }
      };
      Constructor<GLCapabilities> ctor = GLCapabilities.class.getDeclaredConstructor(FunctionProvider.class, Set.class, boolean.class, IntFunction.class);
      ctor.setAccessible(true);
      IntFunction<PointerBuffer> bf = PointerBuffer::allocateDirect;
      GLCapabilities c = ctor.newInstance(ours, exts, false, bf);
      GL.setCapabilities(c);
      active = true;
      return c;
   }

   private static long address(String name) {
      if (REPEAT.contains(name)) {
         return repeatTrampoline(name);
      }
      if (!ON) {
         return base.getFunctionAddress(name);
      }
      Long h = hooks.get(name);
      if (h != null) {
         return h;
      }
      return trampoline(name);
   }

   /** The counting trampoline of a driver entry point (0 when the driver has none, as the stock provider answers). */
   private static long trampoline(String name) {
      Long t = byName.get(name);
      if (t != null) {
         return t;
      }
      long target = base.getFunctionAddress(name);
      if (target == 0L || n >= MAX - 8) {
         return target;
      }
      int i = n++;
      long code = mem + i * 16L, counter = mem + CODE_BYTES + i * 16L;
      MemoryUtil.memPutLong(counter, 0L);
      MemoryUtil.memPutLong(counter + 8L, target);
      // lock inc qword ptr [rip + d1]; jmp qword ptr [rip + d2]; nop; nop
      MemoryUtil.memPutByte(code, (byte)0xF0);
      MemoryUtil.memPutByte(code + 1, (byte)0x48);
      MemoryUtil.memPutByte(code + 2, (byte)0xFF);
      MemoryUtil.memPutByte(code + 3, (byte)0x05);
      MemoryUtil.memPutInt(code + 4, (int)(counter - (code + 8L)));
      MemoryUtil.memPutByte(code + 8, (byte)0xFF);
      MemoryUtil.memPutByte(code + 9, (byte)0x25);
      MemoryUtil.memPutInt(code + 10, (int)(counter + 8L - (code + 14L)));
      MemoryUtil.memPutByte(code + 14, (byte)0x90);
      MemoryUtil.memPutByte(code + 15, (byte)0x90);
      names.add(name);
      byName.put(name, code);
      return code;
   }

   /**
    * The doubling trampoline of {@code name} (64 bytes in the code area, its target in the counter area): while the flag
    * byte is 0 a plain jump to the driver; else rdi..r9 saved, the driver called, restored, and jumped to once more.
    */
   private static long repeatTrampoline(String name) {
      Long t = byName.get(name);
      if (t != null) {
         return t;
      }
      long target = base.getFunctionAddress(name);
      if (target == 0L || !REPEAT_OK.contains(name) || n + 4 >= MAX) {
         if (target != 0L && !REPEAT_OK.contains(name)) {
            Log.warn("gl repeat: " + name + " is not on the list of integer-argument state setters, left alone");
         }
         return target;
      }
      int i = n;
      n += 4; // four 16-byte slots of code, the first counter slot holds the target
      long code = mem + i * 16L, slot = mem + CODE_BYTES + i * 16L;
      MemoryUtil.memPutLong(slot, 0L);
      MemoryUtil.memPutLong(slot + 8L, target);
      long tgt = slot + 8L;
      long p = code;
      // 0: cmp byte [rip + flag], 0
      MemoryUtil.memPutByte(p, (byte)0x80);
      MemoryUtil.memPutByte(p + 1, (byte)0x3D);
      MemoryUtil.memPutInt(p + 2, (int)(repeatFlag - (p + 7L)));
      MemoryUtil.memPutByte(p + 6, (byte)0);
      // 7: je +30 (to the final jump at 39)
      MemoryUtil.memPutByte(p + 7, (byte)0x74);
      MemoryUtil.memPutByte(p + 8, (byte)30);
      // 9: push rdi, rsi, rdx, rcx, r8, r9
      byte[] pushes = {0x57, 0x56, 0x52, 0x51, 0x41, 0x50, 0x41, 0x51};
      for (int b = 0; b < pushes.length; b++) {
         MemoryUtil.memPutByte(p + 9 + b, pushes[b]);
      }
      // 17: sub rsp, 8 (16-byte alignment at the call)
      MemoryUtil.memPutByte(p + 17, (byte)0x48);
      MemoryUtil.memPutByte(p + 18, (byte)0x83);
      MemoryUtil.memPutByte(p + 19, (byte)0xEC);
      MemoryUtil.memPutByte(p + 20, (byte)0x08);
      // 21: call [rip + target]
      MemoryUtil.memPutByte(p + 21, (byte)0xFF);
      MemoryUtil.memPutByte(p + 22, (byte)0x15);
      MemoryUtil.memPutInt(p + 23, (int)(tgt - (p + 27L)));
      // 27: add rsp, 8
      MemoryUtil.memPutByte(p + 27, (byte)0x48);
      MemoryUtil.memPutByte(p + 28, (byte)0x83);
      MemoryUtil.memPutByte(p + 29, (byte)0xC4);
      MemoryUtil.memPutByte(p + 30, (byte)0x08);
      // 31: pop r9, r8, rcx, rdx, rsi, rdi
      byte[] pops = {0x41, 0x59, 0x41, 0x58, 0x59, 0x5A, 0x5E, 0x5F};
      for (int b = 0; b < pops.length; b++) {
         MemoryUtil.memPutByte(p + 31 + b, pops[b]);
      }
      // 39: jmp [rip + target]
      MemoryUtil.memPutByte(p + 39, (byte)0xFF);
      MemoryUtil.memPutByte(p + 40, (byte)0x25);
      MemoryUtil.memPutInt(p + 41, (int)(tgt - (p + 45L)));
      for (int b = 45; b < 64; b++) {
         MemoryUtil.memPutByte(p + b, (byte)0xCC);
      }
      names.add(name + "(x2)");
      names.add("-");
      names.add("-");
      names.add("-");
      byName.put(name, code);
      repeats++;
      return code;
   }

   /** Render thread, RingIndex.frameStart: this frame's repeat flag (devGlRepeat). */
   public static void repeat(boolean on) {
      if (repeatFlag != 0L) {
         MemoryUtil.memPutByte(repeatFlag, (byte)(on ? 1 : 0));
      }
   }

   private static void hook(String name, CallbackI cb) {
      if (base.getFunctionAddress(name) == 0L) {
         return;
      }
      keep.add(cb);
      hooks.put(name, cb.address());
   }

   private static void redundant(int k) {
      rSame[k]++;
      if ((++sampleTick[k] & 255) == 0) {
         StackTraceElement[] st = new Throwable().getStackTrace();
         StringBuilder b = new StringBuilder(R_NAMES[k]).append(" <");
         int got = 0;
         for (StackTraceElement e : st) {
            String c = e.getClassName();
            if (c.startsWith("pzopt.GlCensus") || c.startsWith("org.lwjgl.") || c.startsWith("pzopt.CoreGl")) {
               continue;
            }
            b.append(' ').append(c.substring(c.lastIndexOf('.') + 1)).append('.').append(e.getMethodName()).append(':').append(e.getLineNumber());
            if (++got == 3) {
               break;
            }
         }
         sites.computeIfAbsent(b.toString(), x -> new long[1])[0] += 256L;
      }
   }

   private static int ri(String name) {
      for (int i = 0; i < R_NAMES.length; i++) {
         if (R_NAMES[i].equals(name)) {
            return i;
         }
      }
      throw new IllegalArgumentException(name);
   }

   private static boolean same(HashMap<Long, Integer> m, long key, int v) {
      Integer old = m.put(key, v);
      return old != null && old == v;
   }

   private static void forget() {
      epoch++;
      program = vao = depthFunc = alphaFunc = depthMask = UNKNOWN;
      blend[0] = viewport[0] = scissor[0] = UNKNOWN;
      java.util.Arrays.fill(tex2d, UNKNOWN);
      caps.clear();
      buffers.clear();
      fbos.clear();
      otherTex.clear();
      texParam.clear();
      vaa.clear();
      pointers.clear();
   }

   private static void registerHooks() {
      for (String nm : new String[] {"glBindTexture", "glBindTextureEXT"}) {
         long f = trampoline(nm);
         int k = ri("glBindTexture");
         hook(nm, (CoreGl.VII)(target, id) -> {
            rCalls[k]++;
            if (target == 0x0DE1 && unit < tex2d.length) {
               if (tex2d[unit] == id) {
                  redundant(k);
               }
               tex2d[unit] = id;
            } else if (same(otherTex, (long)unit << 32 | target, id)) {
               redundant(k);
            }
            JNI.callV(target, id, f);
         });
      }
      for (String nm : new String[] {"glActiveTexture", "glActiveTextureARB"}) {
         long f = trampoline(nm);
         int k = ri("glActiveTexture");
         hook(nm, (CoreGl.VI)u -> {
            rCalls[k]++;
            int v = u - 0x84C0;
            if (v == unit) {
               redundant(k);
            }
            unit = v;
            JNI.callV(u, f);
         });
      }
      for (String nm : new String[] {"glUseProgram", "glUseProgramObjectARB"}) {
         long f = trampoline(nm);
         int k = ri("glUseProgram");
         hook(nm, (CoreGl.VI)p -> {
            rCalls[k]++;
            if (p == program) {
               redundant(k);
            }
            program = p;
            JNI.callV(p, f);
         });
      }
      for (int e = 0; e < 2; e++) {
         boolean on = e == 0;
         String nm = on ? "glEnable" : "glDisable";
         long f = trampoline(nm);
         int k = ri(nm);
         hook(nm, (CoreGl.VI)cap -> {
            rCalls[k]++;
            long key = cap == 0x0DE1 ? (long)unit << 32 | cap : cap;
            long[] cc = capCalls.computeIfAbsent((on ? 1L << 32 : 0L) | cap & 0xFFFFFFFFL, x -> new long[2]);
            cc[0]++;
            if (same(caps, key, on ? 1 : 0)) {
               cc[1]++;
               redundant(k);
            }
            JNI.callV(cap, f);
         });
      }
      for (String nm : new String[] {"glBindBuffer", "glBindBufferARB"}) {
         long f = trampoline(nm);
         int k = ri("glBindBuffer");
         hook(nm, (CoreGl.VII)(target, id) -> {
            rCalls[k]++;
            // the element array binding belongs to the vertex array object
            if (same(buffers, target == 0x8893 ? (long)vao << 32 | target : target, id)) {
               redundant(k);
            }
            JNI.callV(target, id, f);
         });
      }
      for (String nm : new String[] {"glBindFramebuffer", "glBindFramebufferEXT"}) {
         long f = trampoline(nm);
         int k = ri("glBindFramebuffer");
         hook(nm, (CoreGl.VII)(target, id) -> {
            rCalls[k]++;
            boolean s;
            if (target == 0x8D40) { // GL_FRAMEBUFFER: both bindings
               boolean a = same(fbos, 0x8CA9L, id), b = same(fbos, 0x8CA8L, id);
               s = a && b;
            } else {
               s = same(fbos, target, id);
            }
            if (s) {
               redundant(k);
            }
            JNI.callV(target, id, f);
         });
      }
      {
         long f = trampoline("glBindVertexArray");
         int k = ri("glBindVertexArray");
         hook("glBindVertexArray", (CoreGl.VI)id -> {
            rCalls[k]++;
            if (id == vao) {
               redundant(k);
            }
            vao = id;
            JNI.callV(id, f);
         });
      }
      for (String nm : new String[] {"glUniform1i", "glUniform1iARB"}) {
         long f = trampoline(nm);
         int k = ri("glUniform1i");
         hook(nm, (CoreGl.VII)(loc, v) -> {
            rCalls[k]++;
            if (same(u1i, (long)program << 32 | loc & 0xFFFFFFFFL, v)) {
               redundant(k);
            }
            JNI.callV(loc, v, f);
         });
      }
      for (String nm : new String[] {"glUniform1f", "glUniform1fARB"}) {
         long f = trampoline(nm);
         int k = ri("glUniform1f");
         hook(nm, (CoreGl.VIF)(loc, v) -> {
            rCalls[k]++;
            if (same(u1f, (long)program << 32 | loc & 0xFFFFFFFFL, Float.floatToRawIntBits(v))) {
               redundant(k);
            }
            JNI.callV(loc, v, f);
         });
      }
      {
         long f = trampoline("glBlendFunc");
         int k = ri("glBlendFunc");
         hook("glBlendFunc", (CoreGl.VII)(s, d) -> {
            rCalls[k]++;
            if (blend[0] == s && blend[1] == d && blend[2] == s && blend[3] == d) {
               redundant(k);
            }
            blend[0] = blend[2] = s;
            blend[1] = blend[3] = d;
            JNI.callV(s, d, f);
         });
      }
      for (String nm : new String[] {"glBlendFuncSeparate", "glBlendFuncSeparateEXT"}) {
         long f = trampoline(nm);
         int k = ri("glBlendFuncSeparate");
         hook(nm, (CoreGl.VIIII)(a, b, c, d) -> {
            rCalls[k]++;
            if (blend[0] == a && blend[1] == b && blend[2] == c && blend[3] == d) {
               redundant(k);
            }
            blend[0] = a;
            blend[1] = b;
            blend[2] = c;
            blend[3] = d;
            JNI.callV(a, b, c, d, f);
         });
      }
      {
         long f = trampoline("glDepthFunc");
         int k = ri("glDepthFunc");
         hook("glDepthFunc", (CoreGl.VI)v -> {
            rCalls[k]++;
            if (v == depthFunc) {
               redundant(k);
            }
            depthFunc = v;
            JNI.callV(v, f);
         });
      }
      {
         long f = trampoline("glAlphaFunc");
         int k = ri("glAlphaFunc");
         hook("glAlphaFunc", (CoreGl.VIF)(fn, ref) -> {
            rCalls[k]++;
            if (fn == alphaFunc && ref == alphaRef) {
               redundant(k);
            }
            alphaFunc = fn;
            alphaRef = ref;
            JNI.callV(fn, ref, f);
         });
      }
      for (int e = 0; e < 2; e++) {
         String nm = e == 0 ? "glViewport" : "glScissor";
         int[] st = e == 0 ? viewport : scissor;
         long f = trampoline(nm);
         int k = ri(nm);
         hook(nm, (CoreGl.VIIII)(a, b, c, d) -> {
            rCalls[k]++;
            if (st[0] == a && st[1] == b && st[2] == c && st[3] == d) {
               redundant(k);
            }
            st[0] = a;
            st[1] = b;
            st[2] = c;
            st[3] = d;
            JNI.callV(a, b, c, d, f);
         });
      }
      {
         long f = trampoline("glTexParameteri");
         int k = ri("glTexParameteri");
         hook("glTexParameteri", (CoreGl.VIII)(target, pname, v) -> {
            rCalls[k]++;
            int id = target == 0x0DE1 && unit < tex2d.length ? tex2d[unit] : UNKNOWN;
            if (id != UNKNOWN && same(texParam, (long)id << 32 | pname, v)) {
               redundant(k);
            }
            JNI.callV(target, pname, v, f);
         });
      }
      for (int e = 0; e < 2; e++) {
         boolean on = e == 0;
         for (String nm : on ? new String[] {"glEnableVertexAttribArray", "glEnableVertexAttribArrayARB"} : new String[] {"glDisableVertexAttribArray", "glDisableVertexAttribArrayARB"}) {
            long f = trampoline(nm);
            int k = ri(on ? "glEnableVertexAttribArray" : "glDisableVertexAttribArray");
            hook(nm, (CoreGl.VI)index -> {
               rCalls[k]++;
               if (same(vaa, (long)vao << 32 | index, on ? 1 : 0)) {
                  redundant(k);
               }
               JNI.callV(index, f);
            });
         }
      }
      for (String nm : new String[] {"glVertexAttribPointer", "glVertexAttribPointerARB"}) {
         long f = trampoline(nm);
         int k = ri("glVertexAttribPointer");
         hook(nm, (CoreGl.VIIIZIP)(index, size, type, norm, stride, ptr) -> {
            rCalls[k]++;
            Integer ab = buffers.get((long)0x8892);
            long[] sig = {size, type, norm ? 1 : 0, stride, ptr, ab == null ? UNKNOWN : ab, epoch};
            long[] old = pointers.put((long)vao << 32 | index, sig);
            if (old != null && java.util.Arrays.equals(old, sig) && ab != null) {
               redundant(k);
            }
            JNI.callPV(index, size, type, norm, stride, ptr, f);
         });
      }
      {
         long f = trampoline("glDepthMask");
         int k = ri("glDepthMask");
         hook("glDepthMask", (CoreGl.VZ)flag -> {
            rCalls[k]++;
            int v = flag ? 1 : 0;
            if (v == depthMask) {
               redundant(k);
            }
            depthMask = v;
            JNI.callV(v, f);
         });
      }
      // state changes the census does not follow: forget what it knew
      for (String nm : new String[] {"glPopAttrib", "glPopClientAttrib"}) {
         long f = trampoline(nm);
         hook(nm, (CoreGl.V0)() -> {
            forget();
            JNI.callV(f);
         });
      }
      for (String nm : new String[] {"glBindTextures", "glBindSamplers"}) {
         long f = trampoline(nm);
         boolean tex = nm.equals("glBindTextures");
         hook(nm, (CoreGl.VIIP)(first, count, p) -> {
            if (tex) {
               for (int i = first; i < first + count && i < tex2d.length; i++) {
                  tex2d[i] = UNKNOWN;
               }
            }
            JNI.callPV(first, count, p, f);
         });
      }
   }

   /** Render thread, once a frame (RingStats.end of the world state). */
   public static void frame() {
      if (!active || !ON) {
         return;
      }
      frames++;
      long now = System.nanoTime();
      if (now - lastLogNs < 5_000_000_000L) {
         return;
      }
      int count = n;
      long[] delta = new long[count];
      Integer[] order = new Integer[count];
      long total = 0L;
      for (int i = 0; i < count; i++) {
         long c = MemoryUtil.memGetLong(mem + CODE_BYTES + i * 16L);
         delta[i] = c - last[i];
         last[i] = c;
         total += delta[i];
         order[i] = i;
      }
      if (lastLogNs != 0L && frames > 0) {
         java.util.Arrays.sort(order, (a, b) -> Long.compare(delta[b], delta[a]));
         double fr = frames;
         StringBuilder sb = new StringBuilder(4096);
         sb.append(String.format(java.util.Locale.ROOT, "gl census: epoch_ms=%d frames=%d calls/f=%.1f |", System.currentTimeMillis(), frames, total / fr));
         for (int i = 0; i < count && i < 70; i++) {
            int j = order[i];
            if (delta[j] * 100L < frames) { // under 0.01 a frame
               break;
            }
            sb.append(String.format(java.util.Locale.ROOT, " %s=%.2f", names.get(j), delta[j] / fr));
         }
         sb.append(" | same value again/f (of calls/f):");
         for (int i = 0; i < R_NAMES.length; i++) {
            if (rCalls[i] > 0) {
               sb.append(String.format(java.util.Locale.ROOT, " %s=%.2f(%.2f)", R_NAMES[i], rSame[i] / fr, rCalls[i] / fr));
            }
         }
         Log.info(sb.toString());
         StringBuilder cb = new StringBuilder("gl census caps/f (calls, repeats):");
         capCalls.entrySet().stream().sorted((x, y) -> Long.compare(y.getValue()[0], x.getValue()[0])).limit(12).forEach(e -> cb.append(String.format(java.util.Locale.ROOT,
            " %s 0x%x=%.1f(%.1f)", (e.getKey() >>> 32) != 0 ? "en" : "dis", e.getKey() & 0xFFFFFFFFL, e.getValue()[0] / fr, e.getValue()[1] / fr)));
         Log.info(cb.toString());
         StringBuilder rb = new StringBuilder("gl census repeat sites/f:");
         sites.entrySet().stream().sorted((x, y) -> Long.compare(y.getValue()[0], x.getValue()[0])).limit(25).forEach(e -> rb.append(String.format(java.util.Locale.ROOT, " [%s]=%.1f",
            e.getKey(), e.getValue()[0] / fr)));
         Log.info(rb.toString());
      }
      capCalls.clear();
      sites.clear();
      java.util.Arrays.fill(rCalls, 0L);
      java.util.Arrays.fill(rSame, 0L);
      lastLogNs = now;
      frames = 0L;
   }
}
