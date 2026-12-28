package pzopt;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * The engine behind {@link Sound3D}, without any game class (tools/sound3d/pzopt/Bed.java runs it offline on the game's banks). One thread calls
 * {@link #look} (cheap: gives a new event its units before its first sample) and {@link #round} (50 times a second: the ways, the filters, the rooms).
 * <p>Per event: its way to the ear from {@link SoundPaths}. FMOD's own 3D position is moved to where the sound seems to come from, as far off as the way
 * is long, so FMOD's distance curves and panner go on doing their work; what the walls take goes into a three band equaliser in front of the panner; a
 * send feeds the reverb of the room the sound is in. With the ears on ({@link EarStage}) the position is always at the listener's height and the height
 * is the ear stage's: the game's events get quieter with the angle up or down, a stand-in for a height nobody could hear.
 */
final class SoundEngine {
   static final float EAR = 0.53F; // of a storey: 1.6 m
   private static final int REVERBS = 4, OUTSIDE = 0;
   private static final float FAST = 0.05F, SLOW = 0.25F; // seconds: a filter or a position towards its new value, a reverb towards its new room

   static final class Voice {
      final long inst;
      volatile float x, y, z; // the true place, z in storeys
      volatile float lift = 0.5F; // of a storey: where on the body or the door it is
      volatile boolean dead;
      volatile float offX, offY, offZ; // FMOD's position minus the true one (FMOD's units)
      private boolean steered;
      private long read;
      boolean watched; // not from an emitter: its place is read from FMOD
      // the worker's from here on
      private int kind; // 0 unknown, 1 3D, 2 left alone
      private boolean around; // the world's ambience: no place of its own
      private boolean attached, solved, quiet;
      private long group, pan, up, eq, send;
      private long first;
      private final long[] nested = new long[16]; // channel groups inside the event that are aimed already
      private final float[] loss = new float[3], set = new float[3];
      private float distance, height, round, level = 1, sent = -1, posX, posY, posZ, upSet = -1;
      private int slot = -1, wanted = -1;
      private final SoundPaths.Way way = new SoundPaths.Way();

      Voice(long inst) {
         this.inst = inst;
      }
   }

   /** One reverb: a channel group with RETURN -> SFXREVERB -> PAN. */
   private static final class Reverb {
      long group, ret, verb, pan;
      int id, voices, idle;
      boolean used;
      float ax, ay, az; // a place in its room
      SoundSpace space;
      float decay = 0.4F, wet = -80, dx, dy, bright = 0.6F, delay = 5;
      final SoundPaths.Way way = new SoundPaths.Way();
   }

   private final FmodCore f;
   final EarStage ears; // null: speakers
   private final boolean walls;
   private final float wallShare, reverbShare;
   private final SoundMap map = new SoundMap();
   private final SoundPaths paths = new SoundPaths(this.map);
   private final SoundPaths[] others = new SoundPaths[3]; // split screen: the other players' ways
   private final SoundSpace.Finder rooms = new SoundSpace.Finder(this.map, this.paths);
   private final Reverb[] reverbs = new Reverb[REVERBS];
   private final long parent;
   private final ConcurrentHashMap<Long, Voice> voices = new ConcurrentHashMap<>();
   private final ConcurrentLinkedQueue<Voice> fresh = new ConcurrentLinkedQueue<>();
   final ConcurrentLinkedQueue<SoundMap.Cells> chunks = new ConcurrentLinkedQueue<>();
   private final ArrayList<Voice> pending = new ArrayList<>(), stale = new ArrayList<>();
   private final java.util.HashMap<Long, Integer> kinds = new java.util.HashMap<>();
   /** The description of the event World/Ambiance: rain, wind, birds, all in one, the listener is always in the middle of it. */
   volatile long ambience;
   /** A player here is in no room (a street, a roof, a balcony, a porch): the ambience is as loud there as on the street, and its echo is the one around them. */
   volatile boolean roomless;
   private volatile float[] listener; // x, y, z (storeys) of every player on this machine
   private float lx, ly, lz;
   private boolean off; // the game's own rules have their turn
   private long last, rounds;
   int attaches, muffled, aroundCorners;
   double attachMs;

   /** {@code parent}: the channel group the reverbs play into. */
   SoundEngine(FmodCore f, EarStage ears, long parent, boolean walls, float wallShare, float reverbShare) {
      this.f = f;
      this.ears = ears;
      this.parent = parent;
      this.walls = walls;
      this.wallShare = wallShare;
      this.reverbShare = reverbShare;
      if (reverbShare > 0) {
         for (int i = 0; i < REVERBS; i++) {
            this.reverbs[i] = this.reverb(i);
         }
      }
   }

   // ---- any thread

   void listen(float[] at) {
      this.listener = at;
   }

   /** An event about to start. */
   Voice starting(long inst, float x, float y, float z, float lift) {
      Voice v = new Voice(inst);
      v.x = x;
      v.y = y;
      v.z = z;
      v.lift = lift;
      this.enter(v);
      return v;
   }

   /** Known at once: the game may move or stop it again before the worker has looked. */
   private void enter(Voice v) {
      Voice old = this.voices.put(v.inst, v);
      if (old != null) {
         old.dead = true;
         this.replaced.add(old);
      }
      this.fresh.add(v);
   }

   /** Another world: the walls known so far are the last one's. */
   void forget() {
      this.chunks.clear();
      this.chunks.add(FORGET);
   }

   private static final SoundMap.Cells FORGET = new SoundMap.Cells(0, 0, 0, 0);
   private final ConcurrentLinkedQueue<Voice> replaced = new ConcurrentLinkedQueue<>();

   /** An event nobody tells about: {@link #look} reads where it is, again and again. */
   void watch(long inst) {
      if (!this.voices.containsKey(inst) && this.watching.add(inst)) {
         Voice v = new Voice(inst);
         v.watched = true;
         this.fresh.add(v);
      }
   }

   private final java.util.Set<Long> watching = ConcurrentHashMap.newKeySet();

   Voice voice(long inst) {
      return this.voices.get(inst);
   }

   // ---- the worker

   /** New events: their way, then their units as soon as Studio has made their channel group. True while some are waited for. */
   boolean look(long now) {
      Voice n;
      while ((n = this.fresh.poll()) != null) {
         if (n.watched && (!this.f.position(n.inst, this.read) || this.voices.putIfAbsent(n.inst, n) != null)) { // an emitter's after all (the fixed house alarm)
            this.watching.remove(n.inst);
            continue;
         }
         n.first = now;
         this.pending.add(n);
      }
      while ((n = this.replaced.poll()) != null) {
         this.pending.remove(n);
         this.stale.add(n);
      }
      for (int i = this.pending.size() - 1; i >= 0; i--) {
         Voice v = this.pending.get(i);
         if (v.dead) {
            this.pending.remove(i);
            continue;
         }
         if (v.kind == 0) {
            long d = this.f.description(v.inst);
            Integer k = this.kinds.get(d);
            if (k == null) {
               k = d != 0L && this.f.is3d(d) ? 1 : 2;
               if (d != 0L) {
                  this.kinds.put(d, k);
               }
            }
            v.kind = k;
            v.around = d != 0L && d == this.ambience;
         }
         if (v.kind == 2 || this.listener != null && this.rounds > 0 && this.attach(v, now)) {
            this.pending.remove(i);
         }
      }
      return !this.pending.isEmpty();
   }

   private boolean attach(Voice v, long now) {
      if (!v.solved && !this.off) {
         this.solve(v, 1);
         this.place(v, true);
         v.solved = true;
      }
      this.f.hold();
      try {
         return this.units(v, now);
      } finally {
         this.f.letGo();
      }
   }

   private boolean units(Voice v, long now) {
      long group = this.group(v);
      if (group == 0L) {
         return v.attached || now - v.first > 2_000_000_000L; // ended; or a virtual one, or its samples still load: round() asks on, 50 times a second
      }
      if (v.attached && group != v.group) {
         this.lose(v);
      }
      if (!v.attached) {
         v.group = group;
         v.attached = true;
         this.attaches++;
         this.attachMs += (now - v.first) / 1e6;
         if (this.reverbShare > 0) {
            v.level = Math.min(1.0F, this.above(group, true) / Math.max(0.0001F, this.above(this.parent, false)));
         }
         v.slot = this.slot(v);
      }
      this.aim(v);
      this.filter(v);
      this.send(v);
      // gunshots have their panners in events inside the event, there a moment after the start
      return v.pan != 0L || now - v.first > 400_000_000L;
   }

   /** The offline rig: units go in before the event is started, so that the file has no unfiltered first block. */
   boolean beforeStart;

   private long group(Voice v) {
      return this.beforeStart ? this.f.groupOfEvent(v.inst) : this.f.groupOfLive(v.inst);
   }

   private void aim(Voice v) {
      if (this.ears != null) {
         v.pan = this.ears.event(v.group, v.up != 0L, v.nested);
      } else if (v.pan == 0L) {
         v.pan = EarStage.panner(this.f, v.group);
      }
   }

   /** The volumes of the groups above this one multiplied: the send leaves the event before the game's buses turn it down, the reverbs enter after them. */
   private float above(long group, boolean skip) {
      float v = 1;
      for (int i = 0; i < 32 && group != 0L; i++) {
         if (!skip) {
            v *= this.f.volume(group);
         }
         skip = false;
         group = this.f.parent(group);
      }
      return v;
   }

   /** Everything once: {@code now} in ns. */
   void round(long now) {
      float[] at = this.listener;
      if (at == null) {
         return;
      }
      float dt = this.last == 0 ? 1 : Math.min(1, (now - this.last) / 1e9F);
      this.last = now;
      this.lx = at[0];
      this.ly = at[1];
      this.lz = at[2];
      this.map.centre(this.lx, this.ly, this.lz);
      SoundMap.Cells c;
      for (int i = 0; i < 200 && (c = this.chunks.poll()) != null; i++) {
         if (c == FORGET) {
            this.map.clear();
            this.map.centre(this.lx, this.ly, this.lz);
         } else {
            this.map.put(c);
         }
      }
      this.paths.listen(this.lx, this.ly, this.lz + EAR);
      for (int i = 1; i < at.length / 3 && i <= 3; i++) {
         if (this.others[i - 1] == null) {
            this.others[i - 1] = new SoundPaths(this.map);
         }
         this.others[i - 1].listen(at[i * 3], at[i * 3 + 1], at[i * 3 + 2] + EAR);
      }
      this.rounds++;
      this.stage(!this.off && at.length <= 3);
      float k = 1 - (float) Math.exp(-dt / FAST);
      boolean aim = this.rounds % 8 == 0;
      this.muffled = this.aroundCorners = 0;
      for (Iterator<Voice> i = this.voices.values().iterator(); i.hasNext(); ) {
         Voice v = i.next();
         // an event that ended without a word from its emitter (the game's sound system shut off) is asked for once a second
         if (v.dead && (v.kind != 1 || !this.f.valid(v.inst)) || (v.watched && v.kind != 0 || (this.rounds + v.inst / 64) % 50 == 0) && !this.f.valid(v.inst)) {
            v.dead = true;
            i.remove();
            this.watching.remove(v.inst);
            this.stale.add(v);
            continue;
         }
         if (v.kind != 1) {
            continue;
         }
         if (!this.off) {
            this.solve(v, k);
            this.place(v, false);
         }
         this.f.hold();
         try {
            long group = this.group(v);
            if (v.attached && group != v.group) { // stopped, or made virtual by Studio: its units are nobody's
               this.lose(v);
            }
            if (!v.attached) {
               if (group != 0L && !this.pending.contains(v)) {
                  v.first = now;
                  this.pending.add(v);
               }
               continue;
            }
            if (this.off) {
               continue;
            }
            if (aim && v.pan != 0L && this.ears != null) {
               this.ears.narrow(v.pan, v.distance);
            }
            this.filter(v);
         } finally {
            this.f.letGo();
         }
         if (v.way.loss[1] > 1) {
            this.muffled++;
         }
         if (v.way.round > 0.5F) {
            this.aroundCorners++;
         }
      }
      this.stale.removeIf(this::release);
      if (this.reverbShare > 0 && !this.off) {
         this.reverbs(dt);
      }
   }

   private final SoundPaths.Way second = new SoundPaths.Way();
   private final float[] read = new float[3];

   /** Where it seems to be and what is left of it; {@code k} = how far towards that in this step. */
   private void solve(Voice v, float k) {
      if (v.watched && this.f.position(v.inst, this.read) && Math.abs(this.read[0] - v.posX) + Math.abs(this.read[1] - v.posY) + Math.abs(this.read[2] - v.posZ) > 0.01F) {
         v.steered = v.posX != 0 && this.rounds - v.read < 50; // it does so all the time (the helicopter): then two would pull at it, only the height is ours
         v.read = this.rounds;
         v.x = this.read[0]; // the game moved it
         v.y = this.read[1];
         v.z = this.read[2] / 3;
      }
      if (v.around && this.roomless) { // the game keeps it on level 0: from a roof the way there would go through the floors, into the rooms' reverb
         Arrays.fill(v.way.loss, 0);
         v.way.round = v.round = 0;
         for (int b = 0; b < 3; b++) {
            v.loss[b] -= v.loss[b] * k;
         }
         v.offX -= v.offX * k;
         v.offY -= v.offY * k;
         v.offZ = this.listener.length > 3 ? 0 : (this.lz - v.z) * 3;
         v.height -= v.height * k;
         v.distance = 0;
         return;
      }
      float x = beside(v.x, this.lx), y = beside(v.y, this.ly), z = this.storey(v), dx = x - this.lx, dy = y - this.ly, dz = (z - this.lz) * 3, true3 = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
      float h = z - (float) Math.floor(z + 0.01F) < 0.02F ? z + v.lift : z;
      boolean sky = dz > 40, phones = this.ears != null && this.ears.on(), split = this.listener.length > 3;
      SoundPaths.Way w = v.way;
      if (this.walls) {
         this.paths.hear(x, y, h, sky, w);
         if (split) { // several ears, one picture: no moved places, the least muffled of them counts
            for (int i = 1; i < this.listener.length / 3 && i <= 3; i++) {
               this.others[i - 1].hear(x, y, h, sky, this.second);
               for (int b = 0; b < 3; b++) {
                  w.loss[b] = Math.min(w.loss[b], this.second.loss[b]);
               }
            }
         }
      } else {
         float ez = (h - this.lz - EAR) * 3, d = (float) Math.sqrt(dx * dx + dy * dy + ez * ez);
         w.loss[0] = w.loss[1] = w.loss[2] = w.round = 0;
         w.distance = d;
         w.free = true;
         w.dirX = d > 0.05F ? dx / d : -0.70710677F;
         w.dirY = d > 0.05F ? dy / d : -0.70710677F;
         w.dirZ = d > 0.05F ? ez / d : 0;
      }
      for (int b = 0; b < 3; b++) {
         v.loss[b] += (w.loss[b] * this.wallShare - v.loss[b]) * k;
      }
      float ox = 0, oy = 0, oz = 0, up = 0;
      if (!split && (phones || w.round > 0.01F)) {
         float ez = (h - this.lz - EAR) * 3, lifted = (float) Math.sqrt(dx * dx + dy * dy + ez * ez);
         float far = sky ? true3 : Math.max(0, w.distance - lifted + true3), flat = (float) Math.hypot(w.dirX, w.dirY);
         // within a step of the listener (the own footsteps and voice) the place under the feet or at the head must not turn into a direction
         float near = Math.max(0, Math.min(1, (true3 - 0.5F) / 1.0F));
         if (near > 0 && flat > 0.02F) {
            float to = (phones ? 1 : flat) * far / flat;
            ox = near * (w.dirX * to - dx);
            oy = near * (w.dirY * to - dy);
         }
         if (phones) {
            oz = -dz;
            up = near * (float) Math.toDegrees(Math.asin(Math.max(-1, Math.min(1, w.dirZ))));
         } else {
            oz = near * (w.dirZ * far - dz);
         }
         if (v.steered) {
            ox = oy = oz = 0;
         }
         v.distance = far;
      } else {
         v.distance = true3;
      }
      oz += (z - v.z) * 3;
      v.round = w.round;
      v.offX += (ox - v.offX) * k;
      v.offY += (oy - v.offY) * k;
      v.offZ = phones ? oz : v.offZ + (oz - v.offZ) * k; // the height is gone at once, the ear stage has it
      v.height += (up - v.height) * k;
   }

   /** The storey a sound is heard from: its own; the world's ambience, which the game keeps on level 0, from the one of a listener in a room upstairs. */
   private float storey(Voice v) {
      return v.around && this.lz > 0.5F ? Math.max(v.z, (float) Math.floor(this.lz + 0.01F)) : v.z;
   }

   /** A sound right on a square's edge (a door, a window) belongs to both sides: it is heard from the listener's. */
   static float beside(float at, float ear) {
      float edge = Math.round(at);
      return Math.abs(at - edge) < 0.05F && Math.abs(ear - edge) > 0.05F ? edge + (ear > edge ? 0.06F : -0.06F) : at;
   }

   private void place(Voice v, boolean first) {
      float x = v.x + v.offX, y = v.y + v.offY, z = v.z * 3 + v.offZ;
      boolean moved = Math.abs(v.offX) + Math.abs(v.offY) + Math.abs(v.offZ) > 0.01F;
      if (!moved && v.quiet || !first && Math.abs(x - v.posX) + Math.abs(y - v.posY) + Math.abs(z - v.posZ) < 0.01F) {
         return; // the game's own place, set by the game
      }
      v.quiet = !moved;
      v.posX = x;
      v.posY = y;
      v.posZ = z;
      if (moved || !first) {
         this.f.position(v.inst, x, y, z);
      }
   }

   private void filter(Voice v) {
      if (!v.attached) {
         return;
      }
      if (this.ears != null && v.pan != 0L && (this.ears.on() || v.up != 0L)) {
         if (v.up == 0L && v.height > 3) {
            v.up = this.ears.lifter(v.group, v.pan);
         }
         if (v.up != 0L && Math.abs(v.height - v.upSet) > 0.5F) {
            this.ears.height(v.up, v.pan, v.height);
            v.upSet = v.height;
         }
      }
      float most = Math.max(v.loss[0], Math.max(v.loss[1], v.loss[2]));
      if (v.eq == 0L) {
         if (most < 0.5F) {
            return;
         }
         v.eq = this.f.dsp(FmodCore.THREE_EQ);
         v.set[0] = v.set[1] = v.set[2] = -1;
         this.gains(v);
         int at = v.pan == 0L ? FmodCore.HEAD : EarStage.index(this.f, v.group, v.pan) + 1; // in front of the panner: one or two channels instead of twelve
         if (!this.f.add(v.group, at, v.eq)) {
            v.eq = this.f.release(v.eq);
         }
         return;
      }
      this.gains(v);
   }

   private void gains(Voice v) {
      for (int b = 0; b < 3; b++) {
         if (Math.abs(v.loss[b] - v.set[b]) > 0.1F) {
            v.set[b] = v.loss[b];
            this.f.set(v.eq, b, -v.loss[b]);
         }
      }
   }

   private void lose(Voice v) {
      Voice husk = new Voice(0L);
      husk.eq = v.eq;
      husk.send = v.send;
      husk.up = v.up;
      this.stale.add(husk);
      v.eq = v.send = v.up = v.pan = v.group = 0L;
      v.attached = v.solved = false;
      v.sent = v.upSet = -1;
      Arrays.fill(v.nested, 0L);
      v.wanted = -1;
   }

   private boolean release(Voice v) {
      v.eq = this.f.release(v.eq);
      v.send = this.f.release(v.send);
      v.up = this.f.release(v.up);
      return v.eq == 0L && v.send == 0L && v.up == 0L;
   }

   // ---- the rooms

   /** Which reverb a voice belongs to: its own room's, else the listener's. */
   private int slot(Voice v) {
      if (this.reverbShare <= 0) {
         return -1;
      }
      if (v.around && this.roomless) {
         return this.own;
      }
      float z = this.storey(v);
      SoundSpace s = this.rooms.at((int) Math.floor(v.x), (int) Math.floor(v.y), (int) Math.floor(z + 0.01F));
      if (s == null || s.outdoors) {
         return OUTSIDE;
      }
      for (int i = 1; i < REVERBS; i++) {
         if (this.reverbs[i].used && this.reverbs[i].space == s) {
            return i;
         }
      }
      this.wish = s;
      this.wishX = v.x;
      this.wishY = v.y;
      this.wishZ = z;
      return this.own;
   }

   private SoundSpace wish; // a room with a sound in it and no reverb yet
   private float wishX, wishY, wishZ;
   private int own; // the listener's

   private void send(Voice v) {
      if (v.slot < 0) {
         return;
      }
      if (v.send == 0L) {
         v.send = this.f.dsp(FmodCore.SEND);
         this.f.set(v.send, 0, this.reverbs[v.slot].id);
         this.f.set(v.send, 1, 0.0F);
         if (!this.f.add(v.group, FmodCore.HEAD, v.send)) {
            v.send = this.f.release(v.send);
            v.slot = -1;
            return;
         }
      }
      // a room answers about as loud everywhere, the sound itself gets quieter with the distance: from far away there is more room in it
      float l = this.off ? 0 : v.level * (v.slot == OUTSIDE ? 0.6F : 1) * Math.max(0.2F, Math.min(1, v.distance / 10));
      if (Math.abs(l - v.sent) > 0.02F) {
         v.sent = l;
         this.f.set(v.send, 1, l);
      }
   }

   private void reverbs(float dt) {
      this.rooms.listen(this.lx, this.ly, this.lz + EAR);
      SoundSpace here = this.rooms.at((int) Math.floor(this.lx), (int) Math.floor(this.ly), (int) Math.floor(this.lz + 0.01F));
      if (here == null) {
         here = this.rooms.outside();
      }
      this.reverbs[OUTSIDE].space = this.rooms.outside();
      this.reverbs[OUTSIDE].used = true;
      for (int i = 0; i < REVERBS; i++) {
         Reverb r = this.reverbs[i];
         r.voices = 0;
         if (i != OUTSIDE && r.used) {
            r.space = this.rooms.at((int) Math.floor(r.ax), (int) Math.floor(r.ay), (int) Math.floor(r.az + 0.01F));
            if (r.space != null && r.space.outdoors) {
               r.space = null;
            }
         }
      }
      int mine = here.outdoors ? OUTSIDE : this.find(here, this.lx, this.ly, this.lz, true);
      this.own = mine;
      if (this.wish != null && this.wish != here) {
         this.find(this.wish, this.wishX, this.wishY, this.wishZ, false);
      }
      this.wish = null;
      for (Voice v : this.voices.values()) {
         if (!v.attached || v.kind != 1 || v.slot < 0 || v.send == 0L) {
            continue;
         }
         if (v.wanted >= 0) { // silent since the last round: over to the other reverb
            v.slot = v.wanted;
            v.wanted = -1;
            v.sent = -1;
            this.f.set(v.send, 0, this.reverbs[v.slot].id);
         } else if ((this.rounds + v.inst / 64) % 10 == 0) {
            int s = this.slot(v);
            if (s != v.slot) {
               v.wanted = s;
               v.sent = 0;
               this.f.set(v.send, 1, 0.0F);
               continue;
            }
         }
         this.send(v);
         this.reverbs[v.slot].voices++;
      }
      float k = 1 - (float) Math.exp(-dt / SLOW);
      for (int i = 0; i < REVERBS; i++) {
         Reverb r = this.reverbs[i];
         r.idle = r.voices > 0 || i == mine ? 0 : r.idle + 1;
         if (r.space != null && r.used) {
            this.tune(r, k, i == mine);
         }
      }
   }

   private int find(SoundSpace s, float x, float y, float z, boolean must) {
      int best = -1;
      for (int i = 1; i < REVERBS; i++) {
         Reverb r = this.reverbs[i];
         if (r.used && r.space == s) {
            if (must) {
               r.ax = x; // the listener's own place is always in it
               r.ay = y;
               r.az = z;
            }
            return i;
         }
         if (!r.used || r.idle > 100 || must) {
            if (best < 0 || !r.used && this.reverbs[best].used || r.used == this.reverbs[best].used && r.idle > this.reverbs[best].idle) {
               best = i;
            }
         }
      }
      if (best > 0) {
         Reverb r = this.reverbs[best];
         r.used = true;
         r.space = s;
         r.ax = x;
         r.ay = y;
         r.az = z;
         r.idle = 0;
         return best;
      }
      return OUTSIDE;
   }

   private Reverb reverb(int i) {
      Reverb b = new Reverb();
      b.group = this.f.newGroup("pzopt reverb " + i, this.parent);
      b.ret = this.f.dsp(FmodCore.RETURN);
      b.verb = this.f.dsp(FmodCore.SFXREVERB);
      b.pan = this.f.dsp(FmodCore.PAN);
      if (b.group == 0L || !this.f.add(b.group, FmodCore.HEAD, b.ret) || !this.f.add(b.group, FmodCore.HEAD, b.verb) || !this.f.add(b.group, FmodCore.HEAD, b.pan)) {
         throw new IllegalStateException("no reverb: " + this.f.errors());
      }
      b.id = this.f.getInt(b.ret, 0);
      this.f.set(b.ret, 1, 3); // takes stereo: the twelve speakers of a send are folded
      this.f.format(b.verb, 2, 3); // stereo: left and right ring differently; with one channel in it answers with one
      this.f.set(b.verb, 11, -80.0F);
      this.f.set(b.verb, 12, -80.0F); // nothing dry
      this.f.set(b.pan, FmodCore.PAN_MODE, 2); // surround
      this.f.set(b.pan, FmodCore.PAN_EXTENT, 360.0F);
      return b;
   }

   /**
    * SFXREVERB's own level for what goes in, measured (harness/sound3d/verb.py): a little louder with the decay time. Taken out again here, so
    * that {@link SoundSpace#level} alone says how loud a room answers.
    */
   static float ownLevel(float decay) {
      return 0.7F + 2.3F * (float) Math.log10(Math.max(0.1F, decay) / 0.5F);
   }

   private void tune(Reverb r, float k, boolean around) {
      SoundSpace s = r.space;
      r.decay += (s.decay - r.decay) * k;
      r.delay += (s.delay - r.delay) * k;
      r.bright += (s.bright - r.bright) * k;
      float wet = Math.max(-80, Math.min(20, BASE + 0.5F * s.level - ownLevel(r.decay) + 20 * (float) Math.log10(this.reverbShare)));
      r.wet += (wet - r.wet) * (r.wet < -70 ? 1 : k);
      this.f.set(r.verb, 0, Math.max(100, Math.min(20000, r.decay * 1000)));
      this.f.set(r.verb, 1, Math.max(0, Math.min(300, r.delay)));
      this.f.set(r.verb, 2, Math.max(0, Math.min(100, r.delay)));
      this.f.set(r.verb, 3, 4000.0F);
      this.f.set(r.verb, 4, r.bright * 100);
      this.f.set(r.verb, 5, s.outdoors ? 40.0F : 90.0F);
      this.f.set(r.verb, 6, s.outdoors ? 40.0F : 90.0F);
      this.f.set(r.verb, 9, s.outdoors ? 4000.0F : 5000 + 6000 * r.bright);
      this.f.set(r.verb, 10, s.outdoors ? 30.0F : 55.0F);
      this.f.set(r.verb, 11, r.wet);
      float dx = 0, dy = 0;
      if (!around && !s.outdoors) { // another room's sound comes out of its door
         this.paths.hear(r.ax, r.ay, (float) Math.floor(r.az + 0.01F) + 0.5F, false, r.way);
         dx = r.way.dirX;
         dy = r.way.dirY;
      }
      r.dx += (dx - r.dx) * k;
      r.dy += (dy - r.dy) * k;
      // the listener looks up the screen: (-1, -1) in squares, (1, -1) is to its right
      float front = (-r.dx - r.dy) * 0.70710677F, right = (r.dx - r.dy) * 0.70710677F, len = Math.min(1, (float) Math.hypot(front, right));
      this.f.set(r.pan, FmodCore.PAN_SPEAKERS, this.ears != null && this.ears.on() ? FmodCore.MODE_7POINT1POINT4 : 0);
      this.f.set(r.pan, FmodCore.PAN_DIRECTION, (float) Math.toDegrees(Math.atan2(right, front)));
      this.f.set(r.pan, FmodCore.PAN_EXTENT, 360.0F - 270.0F * len);
   }

   private static final float BASE = 0; // wet against what is sent, in a common living room; with the send's share 3 squares away that is 10 dB under the sound itself

   // ---- on and off

   /** The ear filters on or off, and every event's panner with them (a second player joins: off). */
   private void stage(boolean want) {
      if (this.ears != null && this.ears.on() != want) {
         this.ears.on(want);
         for (Voice v : this.voices.values()) {
            this.f.hold();
            try {
               if (this.still(v)) {
                  Arrays.fill(v.nested, 0L);
                  this.ears.event(v.group, v.up != 0L, v.nested);
               }
            } finally {
               this.f.letGo();
            }
         }
      }
   }

   /** Whether its units are still its own; with the graph held. */
   private boolean still(Voice v) {
      if (v.attached && this.group(v) != v.group) {
         this.lose(v);
      }
      return v.attached;
   }

   /** The game's own rules (false) or these: for the listening test, and for good when something fails. */
   void on(boolean want) {
      this.off = !want;
      this.stage(want && (this.listener == null || this.listener.length <= 3));
      for (Voice v : this.voices.values()) {
         if (v.kind != 1) {
            continue;
         }
         if (!want) {
            v.offX = v.offY = v.offZ = 0;
            v.quiet = false;
            this.place(v, false);
            Arrays.fill(v.loss, 0);
            v.height = 0;
         }
         this.f.hold();
         try {
            if (this.still(v)) {
               this.filter(v);
               this.send(v);
            }
         } finally {
            this.f.letGo();
         }
      }
   }

   String report() {
      int three = 0, with = 0, eq = 0, up = 0;
      for (Voice v : this.voices.values()) {
         three += v.kind == 1 ? 1 : 0;
         with += v.attached ? 1 : 0;
         eq += v.eq != 0L ? 1 : 0;
         up += v.up != 0L ? 1 : 0;
      }
      StringBuilder s = new StringBuilder();
      for (int i = 0; this.reverbShare > 0 && i < REVERBS; i++) {
         Reverb r = this.reverbs[i];
         if (r.used) {
            s.append(String.format(java.util.Locale.ROOT, " %s%.1fs/%.0fdB/%d", i == this.own ? "*" : "", r.decay, r.wet, r.voices));
         }
      }
      return String.format(java.util.Locale.ROOT, "%d events (%d 3D, %d with units, %d equalised, %d lifted, %d behind something, %d round a corner), %d floods of %d squares, attached after %.0f ms mean of %d, reverbs%s, fmod errors %s",
            this.voices.size(), three, with, eq, up, this.muffled, this.aroundCorners, this.paths.floods, this.paths.settled, this.attachMs / Math.max(1, this.attaches), this.attaches, s.isEmpty() ? " off" : s, this.f.errors());
   }

   /** The listener's surroundings and what is made of the world's ambience (rain, wind, birds), for the log. */
   String place() {
      SoundSpace o = this.rooms.outside(), s = this.reverbShare <= 0 ? null : this.rooms.at((int) Math.floor(this.lx), (int) Math.floor(this.ly), (int) Math.floor(this.lz + 0.01F));
      String t = String.format(java.util.Locale.ROOT, "listener %.1f,%.1f,%.1f %s", this.lx, this.ly, this.lz, s == null ? "nowhere" : s.outdoors ? String.format(java.util.Locale.ROOT, "under the sky, echo %.2f s %.1f dB", o.decay, o.level)
            : String.format(java.util.Locale.ROOT, "in a room of %d squares, %.2f s %.1f dB", s.squares, s.decay, s.level));
      for (int i = 1; this.reverbShare > 0 && i < REVERBS; i++) {
         Reverb r = this.reverbs[i];
         if (r.used && r.space != null) {
            t += String.format(java.util.Locale.ROOT, ", reverb %d at %.1f,%.1f,%.0f of %d squares", i, r.ax, r.ay, r.az, r.space.squares);
         }
      }
      for (Voice v : this.voices.values()) {
         if (v.around) {
            t += ", world ambience: " + this.tell(v.inst);
         }
      }
      return t;
   }

   /** What a test asks of one event. */
   String tell(long inst) {
      Voice v = this.voices.get(inst);
      return v == null ? "gone" : String.format(java.util.Locale.ROOT, "loss %.1f %.1f %.1f, %.1f squares, up %.0f, round %.2f, moved by %.1f %.1f %.1f, reverb %d", v.loss[0], v.loss[1], v.loss[2], v.distance, v.height, v.round, v.offX, v.offY, v.offZ, v.slot);
   }
}
