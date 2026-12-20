package pzopt;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * FMOD's own C functions that the game's Java binding does not have, called from Java ({@link Sound3D}, {@link EarStage}). No game class in here: the
 * offline rig (tools/sound3d/Bed.java) runs the same code against a system of its own. The library the game has already loaded is used as it is (Windows,
 * Linux, macOS); a failed call is counted by name and returns false, a missing function throws at the start. One thread at a time (the scratch memory).
 */
final class FmodCore {
   static final int LIMITER = 11, SFXREVERB = 17, SEND = 21, RETURN = 22, PAN = 24, THREE_EQ = 25, CONVOLUTION = 28;
   static final int HEAD = -1, TAIL = -3; // FMOD_CHANNELCONTROL_DSP_INDEX: the output end, the input end
   static final int MODE_5POINT1 = 6, MODE_7POINT1 = 7, MODE_7POINT1POINT4 = 8;
   // the panner's parameters
   static final int PAN_MODE = 0, PAN_DIRECTION = 2, PAN_EXTENT = 3, PAN_EXTENT_MODE = 14, PAN_SOUND_SIZE = 15, PAN_MIN_EXTENT = 16, PAN_BLEND = 17, PAN_SPEAKERS = 20, PAN_HEIGHT = 21;

   private static final ValueLayout.OfLong P = ValueLayout.JAVA_LONG;
   private static final ValueLayout.OfInt I = ValueLayout.JAVA_INT;
   private static final ValueLayout.OfFloat F = ValueLayout.JAVA_FLOAT;
   private static final MemoryLayout A = ValueLayout.ADDRESS;

   private final Linker linker = Linker.nativeLinker();
   private final SymbolLookup core, studio;
   private final MemorySegment out = Arena.global().allocate(64, 8), out2 = Arena.global().allocate(64, 8), name = Arena.global().allocate(512);
   private final TreeMap<String, AtomicInteger> errors = new TreeMap<>();
   long system;

   final MethodHandle createDsp, release, setActive, setBypass, setFloat, setInt, setData, getInt, getFloat, getType, setFormat, getFormat, addInput, getOutput, numOutputs, setMix, setMatrix, getDsp, numDsps, addDsp,
         removeDsp, parentOf, groupVolume, setGroupVolume, createGroup, addGroup, numGroups, groupAt, lockDsp, unlockDsp;
   final MethodHandle instState, instGroup, instDescription, instValid, instGet3d, instSet3d, instSetParameter, descIs3d, descCount, descList, busGroup, busLock, busUnlock, busPath, bankBusCount, bankBusList;

   /** {@code core} / {@code studio} null: the libraries the game loaded. */
   FmodCore(Path coreLib, Path studioLib) {
      this.core = coreLib == null ? loaded("FMOD_DSP_SetChannelFormat", "libfmod.so", "fmod.dll", "libfmod.dylib") : SymbolLookup.libraryLookup(coreLib, Arena.global());
      this.studio = studioLib == null ? loaded("FMOD_Studio_Bus_LockChannelGroup", "libfmodstudio.so", "fmodstudio.dll", "libfmodstudio.dylib") : SymbolLookup.libraryLookup(studioLib, Arena.global());
      this.createDsp = c("FMOD_System_CreateDSPByType", P, I, A);
      this.release = c("FMOD_DSP_Release", P);
      this.setActive = c("FMOD_DSP_SetActive", P, I);
      this.setBypass = c("FMOD_DSP_SetBypass", P, I);
      this.setFloat = c("FMOD_DSP_SetParameterFloat", P, I, F);
      this.setInt = c("FMOD_DSP_SetParameterInt", P, I, I);
      this.setData = c("FMOD_DSP_SetParameterData", P, I, A, I);
      this.getInt = c("FMOD_DSP_GetParameterInt", P, I, A, A, I);
      this.getFloat = c("FMOD_DSP_GetParameterFloat", P, I, A, A, I);
      this.getType = c("FMOD_DSP_GetType", P, A);
      this.setFormat = c("FMOD_DSP_SetChannelFormat", P, I, I, I);
      this.getFormat = c("FMOD_DSP_GetChannelFormat", P, A, A, A);
      this.addInput = c("FMOD_DSP_AddInput", P, P, A, I);
      this.getOutput = c("FMOD_DSP_GetOutput", P, I, A, A);
      this.numOutputs = c("FMOD_DSP_GetNumOutputs", P, A);
      this.setMix = c("FMOD_DSPConnection_SetMix", P, F);
      this.setMatrix = c("FMOD_DSPConnection_SetMixMatrix", P, A, I, I, I);
      this.getDsp = c("FMOD_ChannelGroup_GetDSP", P, I, A);
      this.numDsps = c("FMOD_ChannelGroup_GetNumDSPs", P, A);
      this.addDsp = c("FMOD_ChannelGroup_AddDSP", P, I, P);
      this.removeDsp = c("FMOD_ChannelGroup_RemoveDSP", P, P);
      this.parentOf = c("FMOD_ChannelGroup_GetParentGroup", P, A);
      this.groupVolume = c("FMOD_ChannelGroup_GetVolume", P, A);
      this.setGroupVolume = c("FMOD_ChannelGroup_SetVolume", P, F);
      this.numGroups = c("FMOD_ChannelGroup_GetNumGroups", P, A);
      this.groupAt = c("FMOD_ChannelGroup_GetGroup", P, I, A);
      this.createGroup = c("FMOD_System_CreateChannelGroup", P, A, A);
      this.lockDsp = c("FMOD_System_LockDSP", P);
      this.unlockDsp = c("FMOD_System_UnlockDSP", P);
      this.addGroup = c("FMOD_ChannelGroup_AddGroup", P, P, I, A);
      this.instGroup = s("FMOD_Studio_EventInstance_GetChannelGroup", P, A);
      this.instState = s("FMOD_Studio_EventInstance_GetPlaybackState", P, A);
      this.instDescription = s("FMOD_Studio_EventInstance_GetDescription", P, A);
      this.instValid = s("FMOD_Studio_EventInstance_IsValid", P);
      this.instGet3d = s("FMOD_Studio_EventInstance_Get3DAttributes", P, A);
      this.instSet3d = s("FMOD_Studio_EventInstance_Set3DAttributes", P, A);
      this.instSetParameter = s("FMOD_Studio_EventInstance_SetParameterByName", P, A, F, I);
      this.descIs3d = s("FMOD_Studio_EventDescription_Is3D", P, A);
      this.descCount = s("FMOD_Studio_EventDescription_GetInstanceCount", P, A);
      this.descList = s("FMOD_Studio_EventDescription_GetInstanceList", P, A, I, A);
      this.busGroup = s("FMOD_Studio_Bus_GetChannelGroup", P, A);
      this.busLock = s("FMOD_Studio_Bus_LockChannelGroup", P);
      this.busUnlock = s("FMOD_Studio_Bus_UnlockChannelGroup", P);
      this.busPath = s("FMOD_Studio_Bus_GetPath", P, A, I, A);
      this.bankBusCount = s("FMOD_Studio_Bank_GetBusCount", P, A);
      this.bankBusList = s("FMOD_Studio_Bank_GetBusList", P, A, I, A);
   }

   /** The library the game already runs: by the class loader that loaded it, else by its file in the game's native folders. */
   private static SymbolLookup loaded(String probe, String... files) {
      SymbolLookup l = SymbolLookup.loaderLookup();
      if (l.find(probe).isPresent()) {
         return l;
      }
      Path dir = Path.of(System.getProperty("user.dir"));
      for (String path : (dir.resolve("natives") + java.io.File.pathSeparator + System.getProperty("java.library.path", "") + java.io.File.pathSeparator + dir).split(java.io.File.pathSeparator)) {
         for (String f : files) {
            Path p = path.isEmpty() ? null : Path.of(path).resolve(f);
            if (p != null && Files.isRegularFile(p)) {
               return SymbolLookup.libraryLookup(p.toAbsolutePath(), Arena.global());
            }
         }
      }
      throw new IllegalStateException("FMOD's library not found (" + files[0] + ", " + files[1] + ", " + files[2] + ")");
   }

   MethodHandle c(String f, MemoryLayout... args) {
      return this.handle(this.core, f, args);
   }

   MethodHandle s(String f, MemoryLayout... args) {
      return this.handle(this.studio, f, args);
   }

   private MethodHandle handle(SymbolLookup lib, String f, MemoryLayout... args) {
      return this.linker.downcallHandle(lib.find(f).orElseThrow(() -> new IllegalStateException("FMOD has no " + f)), FunctionDescriptor.of(I, args));
   }

   /** From any channel group: the system everything else is made in. */
   void systemOf(long group) {
      try {
         this.ok("GetSystemObject", (int) this.c("FMOD_ChannelGroup_GetSystemObject", P, A).invokeExact(group, this.out));
         this.system = this.out.get(P, 0);
      } catch (Throwable t) {
         throw wrap(t);
      }
   }

   /** Sample rate, speaker mode. */
   int[] mixFormat() {
      try {
         this.ok("GetSoftwareFormat", (int) this.c("FMOD_System_GetSoftwareFormat", P, A, A, A).invokeExact(this.system, this.out, this.out.asSlice(4), this.out.asSlice(8)));
         return new int[]{this.out.get(I, 0), this.out.get(I, 4)};
      } catch (Throwable t) {
         throw wrap(t);
      }
   }

   boolean ok(String what, int result) {
      if (result != 0) {
         synchronized (this.errors) {
            this.errors.computeIfAbsent(what + " " + result, k -> new AtomicInteger()).incrementAndGet();
         }
      }
      return result == 0;
   }

   String errors() {
      synchronized (this.errors) {
         return this.errors.isEmpty() ? "none" : this.errors.toString();
      }
   }

   static RuntimeException wrap(Throwable t) {
      return t instanceof RuntimeException r ? r : new IllegalStateException(t);
   }

   /**
    * An event's channel group and the units in it belong to Studio and are freed when the event ends, on Studio's own thread. FMOD looks at a handle first and
    * takes its lock second, so a pointer used at that moment reads freed memory, and neither FMOD_System_LockDSP nor anything else public keeps Studio out
    * (tools/sound3d Bed "storm", every allocation in a mapping of its own: a crash within seconds). What does: Studio says before and after each of its
    * updates that it is at it ({@link #guard}); from the one to the other it has this lock, and whoever touches an event's group takes it as well.
    */
   private static final java.util.concurrent.locks.ReentrantLock GATE = new java.util.concurrent.locks.ReentrantLock();
   private static volatile long updates;
   private static final int PRE_UPDATE = 1, POST_UPDATE = 2, STUDIO_UPDATE_THREAD = 8;

   /** Also stops the mixer between two blocks: FMOD changes a unit's channel format while the mixer may be inside that unit. The lock comes first, the mixer second. */
   void hold() {
      GATE.lock();
      try {
         if (!NO_MIX_LOCK) this.ok("LockDSP", (int) this.lockDsp.invokeExact(this.system));
      } catch (Throwable t) {
         GATE.unlock();
         throw wrap(t);
      }
   }

   void letGo() {
      try {
         if (!NO_MIX_LOCK) this.ok("UnlockDSP", (int) this.unlockDsp.invokeExact(this.system));
      } catch (Throwable t) {
         throw wrap(t);
      } finally {
         GATE.unlock();
      }
   }

   private static final boolean NO_MIX_LOCK = Boolean.getBoolean("noMixLock"); // the offline rig, to show what it is for

   /** Called by FMOD on Studio's thread. Nothing may be thrown from here: that ends the JVM. */
   @SuppressWarnings("unused")
   private static int studioUpdate(long system, int type, long data, long user) {
      try {
         if (type == PRE_UPDATE) {
            GATE.lock();
            updates++;
         } else if (type == POST_UPDATE && GATE.isHeldByCurrentThread()) {
            GATE.unlock();
         }
      } catch (Throwable t) {
         // the update goes on unguarded
      }
      return 0;
   }

   /** Has Studio take the lock for its updates (true), or stop doing so. */
   void guard(long studioSystem, boolean on) {
      try {
         MemorySegment call = MemorySegment.NULL;
         if (on) {
            call = this.linker.upcallStub(java.lang.invoke.MethodHandles.lookup().findStatic(FmodCore.class, "studioUpdate",
                  java.lang.invoke.MethodType.methodType(int.class, long.class, int.class, long.class, long.class)), FunctionDescriptor.of(I, P, I, P, P), Arena.global());
         }
         int e = (int) this.s("FMOD_Studio_System_SetCallback", P, A, I).invokeExact(studioSystem, call, PRE_UPDATE | POST_UPDATE);
         if (e != 0) {
            throw new IllegalStateException("FMOD_Studio_System_SetCallback: " + e);
         }
      } catch (Throwable t) {
         throw wrap(t);
      }
   }

   /** How many updates have taken the lock so far. */
   static long updates() {
      return updates;
   }

   /** The Studio system an event belongs to. */
   long studioOf(long inst) {
      try {
         return this.ok("GetSystem", (int) this.s("FMOD_Studio_EventInstance_GetSystem", P, A).invokeExact(inst, this.out)) ? this.out.get(P, 0) : 0L;
      } catch (Throwable t) {
         throw wrap(t);
      }
   }

   /**
    * Before the game starts FMOD: room for Java on the stack of Studio's update thread (FMOD gives it 96 KB; the JVM ends when a thread that calls in
    * has too little). Its core and priority stay FMOD's own. False: too late or not to be had, then no {@link #guard}.
    */
   static boolean roomForJava(Path coreLib) {
      try {
         SymbolLookup lib = SymbolLookup.libraryLookup(coreLib, Arena.global());
         MethodHandle set = Linker.nativeLinker().downcallHandle(lib.find("FMOD_Thread_SetAttributes").orElseThrow(), FunctionDescriptor.of(I, I, P, I, I));
         return (int) set.invokeExact(STUDIO_UPDATE_THREAD, 0x4000000000000000L, -32769, 1 << 20) == 0;
      } catch (Throwable t) {
         Log.warn("sound3d: the stack of FMOD's Studio thread: " + t);
         return false;
      }
   }

   // ---- DSPs

   long dsp(int type) {
      try {
         int e = (int) this.createDsp.invokeExact(this.system, type, this.out);
         if (e != 0) {
            throw new IllegalStateException("FMOD_System_CreateDSPByType " + type + ": " + e);
         }
         long d = this.out.get(P, 0);
         this.ok("SetActive", (int) this.setActive.invokeExact(d, 1));
         return d;
      } catch (Throwable t) {
         throw wrap(t);
      }
   }

   /** 0 once it is gone; FMOD refuses while the unit is still in a channel group. */
   long release(long dsp) {
      try {
         return dsp == 0L || (int) this.release.invokeExact(dsp) == 0 ? 0L : dsp;
      } catch (Throwable t) {
         throw wrap(t);
      }
   }

   boolean set(long dsp, int index, float v) {
      try {
         return this.ok("SetFloat", (int) this.setFloat.invokeExact(dsp, index, v));
      } catch (Throwable t) {
         throw wrap(t);
      }
   }

   boolean set(long dsp, int index, int v) {
      try {
         return this.ok("SetInt", (int) this.setInt.invokeExact(dsp, index, v));
      } catch (Throwable t) {
         throw wrap(t);
      }
   }

   boolean data(long dsp, int index, MemorySegment v) {
      try {
         return this.ok("SetData", (int) this.setData.invokeExact(dsp, index, v, (int) v.byteSize()));
      } catch (Throwable t) {
         throw wrap(t);
      }
   }

   int getInt(long dsp, int index) {
      try {
         return this.ok("GetInt", (int) this.getInt.invokeExact(dsp, index, this.out, MemorySegment.NULL, 0)) ? this.out.get(I, 0) : 0;
      } catch (Throwable t) {
         throw wrap(t);
      }
   }

   float getFloat(long dsp, int index) {
      try {
         return this.ok("GetFloat", (int) this.getFloat.invokeExact(dsp, index, this.out, MemorySegment.NULL, 0)) ? this.out.get(F, 0) : 0;
      } catch (Throwable t) {
         throw wrap(t);
      }
   }

   int type(long dsp) {
      try {
         return this.ok("GetType", (int) this.getType.invokeExact(dsp, this.out)) ? this.out.get(I, 0) : 0;
      } catch (Throwable t) {
         throw wrap(t);
      }
   }

   /** The channel count a unit is fixed at, 0 = as many as come in. */
   int channels(long dsp) {
      try {
         return this.ok("GetFormat", (int) this.getFormat.invokeExact(dsp, this.out, this.out.asSlice(8), this.out.asSlice(16))) ? this.out.get(I, 8) : 0;
      } catch (Throwable t) {
         throw wrap(t);
      }
   }

   int speakerMode(long dsp) {
      try {
         return this.ok("GetFormat", (int) this.getFormat.invokeExact(dsp, this.out, this.out.asSlice(8), this.out.asSlice(16))) ? this.out.get(I, 16) : 0;
      } catch (Throwable t) {
         throw wrap(t);
      }
   }

   boolean format(long dsp, int channels, int speakerMode) {
      try {
         return this.ok("SetFormat", (int) this.setFormat.invokeExact(dsp, 0, channels, speakerMode));
      } catch (Throwable t) {
         throw wrap(t);
      }
   }

   /** The connection made, or 0. */
   long connect(long to, long from) {
      try {
         return this.ok("AddInput", (int) this.addInput.invokeExact(to, from, this.out, 0)) ? this.out.get(P, 0) : 0L;
      } catch (Throwable t) {
         throw wrap(t);
      }
   }

   int outputs(long dsp) {
      try {
         return this.ok("GetNumOutputs", (int) this.numOutputs.invokeExact(dsp, this.out)) ? this.out.get(I, 0) : 0;
      } catch (Throwable t) {
         throw wrap(t);
      }
   }

   /** The connection of a unit's output {@code i}. */
   long output(long dsp, int i) {
      try {
         return this.ok("GetOutput", (int) this.getOutput.invokeExact(dsp, i, this.out, this.out2)) ? this.out2.get(P, 0) : 0L;
      } catch (Throwable t) {
         throw wrap(t);
      }
   }

   void mix(long connection, float gain) {
      try {
         this.ok("SetMix", (int) this.setMix.invokeExact(connection, gain));
      } catch (Throwable t) {
         throw wrap(t);
      }
   }

   void matrix(long connection, MemorySegment m, int outs, int ins) {
      try {
         this.ok("SetMixMatrix", (int) this.setMatrix.invokeExact(connection, m, outs, ins, ins));
      } catch (Throwable t) {
         throw wrap(t);
      }
   }

   // ---- channel groups

   int size(long group) {
      try {
         return this.ok("GetNumDSPs", (int) this.numDsps.invokeExact(group, this.out)) ? this.out.get(I, 0) : 0;
      } catch (Throwable t) {
         throw wrap(t);
      }
   }

   long dspAt(long group, int index) {
      try {
         return this.ok("GetDSP", (int) this.getDsp.invokeExact(group, index, this.out)) ? this.out.get(P, 0) : 0L;
      } catch (Throwable t) {
         throw wrap(t);
      }
   }

   boolean add(long group, int index, long dsp) {
      try {
         return this.ok("AddDSP", (int) this.addDsp.invokeExact(group, index, dsp));
      } catch (Throwable t) {
         throw wrap(t);
      }
   }

   boolean remove(long group, long dsp) {
      try {
         return (int) this.removeDsp.invokeExact(group, dsp) == 0;
      } catch (Throwable t) {
         throw wrap(t);
      }
   }

   long parent(long group) {
      try {
         return this.ok("GetParentGroup", (int) this.parentOf.invokeExact(group, this.out)) ? this.out.get(P, 0) : 0L;
      } catch (Throwable t) {
         throw wrap(t);
      }
   }

   int groups(long group) {
      try {
         return this.ok("GetNumGroups", (int) this.numGroups.invokeExact(group, this.out)) ? this.out.get(I, 0) : 0;
      } catch (Throwable t) {
         throw wrap(t);
      }
   }

   long groupAt(long group, int i) {
      try {
         return this.ok("GetGroup", (int) this.groupAt.invokeExact(group, i, this.out)) ? this.out.get(P, 0) : 0L;
      } catch (Throwable t) {
         throw wrap(t);
      }
   }

   float volume(long group) {
      try {
         return this.ok("GetVolume", (int) this.groupVolume.invokeExact(group, this.out)) ? this.out.get(F, 0) : 1;
      } catch (Throwable t) {
         throw wrap(t);
      }
   }

   void volume(long group, float v) {
      try {
         this.ok("SetVolume", (int) this.setGroupVolume.invokeExact(group, v));
      } catch (Throwable t) {
         throw wrap(t);
      }
   }

   long newGroup(String title, long under) {
      try {
         MemorySegment n = Arena.global().allocateFrom(title);
         if (!this.ok("CreateChannelGroup", (int) this.createGroup.invokeExact(this.system, n, this.out))) {
            return 0L;
         }
         long g = this.out.get(P, 0);
         this.ok("AddGroup", (int) this.addGroup.invokeExact(under, g, 1, MemorySegment.NULL));
         return g;
      } catch (Throwable t) {
         throw wrap(t);
      }
   }

   // ---- Studio

   /** An event's channel group; 0 while Studio has not made it, or once it is gone. */
   long groupOfEvent(long inst) {
      try {
         return (int) this.instGroup.invokeExact(inst, this.out) == 0 ? this.out.get(P, 0) : 0L;
      } catch (Throwable t) {
         throw wrap(t);
      }
   }

   /** {@link #groupOfEvent} for one that has been started and has not ended; with the graph held it stays until {@link #letGo}. */
   long groupOfLive(long inst) {
      try {
         return (int) this.instState.invokeExact(inst, this.out) == 0 && this.out.get(I, 0) != 2 ? this.groupOfEvent(inst) : 0L;
      } catch (Throwable t) {
         throw wrap(t);
      }
   }

   long description(long inst) {
      try {
         return (int) this.instDescription.invokeExact(inst, this.out) == 0 ? this.out.get(P, 0) : 0L;
      } catch (Throwable t) {
         throw wrap(t);
      }
   }

   boolean is3d(long description) {
      try {
         return (int) this.descIs3d.invokeExact(description, this.out) == 0 && this.out.get(I, 0) != 0;
      } catch (Throwable t) {
         throw wrap(t);
      }
   }

   boolean valid(long inst) {
      try {
         return (int) this.instValid.invokeExact(inst) != 0;
      } catch (Throwable t) {
         throw wrap(t);
      }
   }

   /** Where the event is: x, y, z in {@code into}. */
   boolean position(long inst, float[] into) {
      try {
         if ((int) this.instGet3d.invokeExact(inst, this.out) != 0) {
            return false;
         }
      } catch (Throwable t) {
         throw wrap(t);
      }
      into[0] = this.out.get(F, 0);
      into[1] = this.out.get(F, 4);
      into[2] = this.out.get(F, 8);
      return true;
   }

   /** Moves the event; everything else of its attributes (which way a stereo sound faces) stays as the game set it. */
   void position(long inst, float x, float y, float z) {
      MemorySegment a = this.out2; // FMOD_3D_ATTRIBUTES: position, velocity, forward, up
      try {
         if ((int) this.instGet3d.invokeExact(inst, a) == 0) {
            a.set(F, 0, x);
            a.set(F, 4, y);
            a.set(F, 8, z);
            this.ok("Set3D", (int) this.instSet3d.invokeExact(inst, a));
         }
      } catch (Throwable t) {
         throw wrap(t);
      }
   }

   void parameter(long inst, MemorySegment parameter, float v) {
      try {
         int ignored = (int) this.instSetParameter.invokeExact(inst, parameter, v, 1); // an event without it answers "not found"
      } catch (Throwable t) {
         throw wrap(t);
      }
   }

   /** The live instances of an event, at most {@code max}. */
   long[] instances(long description, int max) {
      try {
         if ((int) this.descCount.invokeExact(description, this.out) != 0 || this.out.get(I, 0) == 0) {
            return NONE;
         }
         MemorySegment list = this.name; // 64 pointers
         int n = Math.min(max, 64);
         if ((int) this.descList.invokeExact(description, list, n, this.out) != 0) {
            return NONE;
         }
         long[] r = new long[Math.min(n, this.out.get(I, 0))];
         for (int i = 0; i < r.length; i++) {
            r[i] = list.get(P, i * 8L);
         }
         return r;
      } catch (Throwable t) {
         throw wrap(t);
      }
   }

   static final long[] NONE = new long[0];

   /** Every bus a bank holds. */
   long[] buses(long bank) {
      try (Arena a = Arena.ofConfined()) {
         if ((int) this.bankBusCount.invokeExact(bank, this.out) != 0 || this.out.get(I, 0) == 0) {
            return NONE;
         }
         int n = this.out.get(I, 0);
         MemorySegment list = a.allocate(8L * n, 8);
         if ((int) this.bankBusList.invokeExact(bank, list, n, this.out) != 0) {
            return NONE;
         }
         return list.asSlice(0, 8L * Math.min(n, this.out.get(I, 0))).toArray(P);
      } catch (Throwable t) {
         throw wrap(t);
      }
   }

   boolean lock(long bus, boolean on) {
      try {
         return (int) (on ? this.busLock : this.busUnlock).invokeExact(bus) == 0;
      } catch (Throwable t) {
         throw wrap(t);
      }
   }

   long groupOfBus(long bus) {
      try {
         return (int) this.busGroup.invokeExact(bus, this.out) == 0 ? this.out.get(P, 0) : 0L;
      } catch (Throwable t) {
         throw wrap(t);
      }
   }

   String path(long bus) {
      try {
         return (int) this.busPath.invokeExact(bus, this.name, 512, this.out) == 0 ? this.name.getString(0) : "";
      } catch (Throwable t) {
         throw wrap(t);
      }
   }
}
