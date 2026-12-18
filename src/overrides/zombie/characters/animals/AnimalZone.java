package zombie.characters.animals;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Map;
import org.joml.Vector2f;
import se.krka.kahlua.vm.KahluaTable;
import zombie.GameWindow;
import zombie.core.math.PZMath;
import zombie.core.random.Rand;
import zombie.iso.IsoUtils;
import zombie.iso.zones.Zone;
import zombie.util.SharedStrings;

public final class AnimalZone extends Zone {
   static {
      pzopt.Overrides.onClassLoadedQuiet("zombie.characters.animals.AnimalZone"); // pzopt
   }

   String animalType;
   public String action;
   public ArrayList<AnimalZoneJunction> junctions;
   boolean spawnedAnimals;
   boolean spawnAnimal = true;

   public AnimalZone() {
   }

   public AnimalZone(String name, String type, int x, int y, int z, int w, int h, KahluaTable properties) {
      super(name, type, x, y, z, w, h);
      if (properties != null) {
         if (properties.rawget("Action") instanceof String string) {
            this.action = string;
         }

         if (properties.rawget("AnimalType") instanceof String s) {
            this.animalType = s;
         }

         if (properties.rawget("SpawnAnimals") instanceof Boolean b) {
            this.spawnAnimal = b;
         }
      }
   }

   public AnimalZone(String name, String type, int x, int y, int z, int w, int h, String action, String animalType, boolean spawnAnimal) {
      super(name, type, x, y, z, w, h);
      this.action = action;
      this.animalType = animalType;
      this.spawnAnimal = spawnAnimal;
   }

   @Override
   public void save(ByteBuffer output) {
      super.save(output);
      GameWindow.WriteString(output, this.action);
      GameWindow.WriteString(output, this.animalType);
      output.put((byte)(this.spawnAnimal ? 1 : 0));
      output.put((byte)(this.spawnedAnimals ? 1 : 0));
   }

   @Override
   public void save(ByteBuffer output, Map<String, Integer> stringMap) {
      super.save(output, stringMap);
      GameWindow.WriteString(output, this.action);
      GameWindow.WriteString(output, this.animalType);
      output.put((byte)(this.spawnAnimal ? 1 : 0));
      output.put((byte)(this.spawnedAnimals ? 1 : 0));
   }

   public AnimalZone load(ByteBuffer input, int worldVersion, Map<Integer, String> stringMap, SharedStrings sharedStrings) {
      super.load(input, worldVersion, stringMap, sharedStrings);
      this.action = GameWindow.ReadString(input);
      this.animalType = GameWindow.ReadString(input);
      this.spawnAnimal = input.get() != 0;
      this.spawnedAnimals = input.get() != 0;
      return this;
   }

   public AnimalZone load(ByteBuffer input, int worldVersion) {
      super.load(input, worldVersion);
      this.action = GameWindow.ReadString(input);
      this.animalType = GameWindow.ReadString(input);
      this.spawnAnimal = input.get() != 0;
      this.spawnedAnimals = input.get() != 0;
      return this;
   }

   @Override
   public void Dispose() {
      super.Dispose();
      this.animalType = null;
      this.action = null;
      this.junctions = null;
      this.spawnedAnimals = false;
      this.spawnAnimal = true;
   }

   public int getIndexOfPoint(int x, int y) {
      for (int i = 0; i < this.points.size(); i += 2) {
         int x1 = this.points.get(i);
         int y1 = this.points.get(i + 1);
         if (x1 == x && y1 == y) {
            return i / 2;
         }
      }

      return -1;
   }

   public String getAction() {
      return this.action;
   }

   public void addJunctionsWithOtherZone(AnimalZone other) {
      for (int i = 0; i < this.points.size(); i += 2) {
         int x = this.points.get(i);
         int y = this.points.get(i + 1);
         int index = other.getIndexOfPoint(x, y);
         if (index != -1) {
            this.addJunction(i / 2, other, index);
            other.addJunction(index, this, i / 2);
         }
      }
   }

   boolean hasJunction(int pointIndexSelf, AnimalZone other, int pointIndexOther) {
      if (this.junctions == null) {
         return false;
      }

      for (int i = 0; i < this.junctions.size(); i++) {
         AnimalZoneJunction junction = this.junctions.get(i);
         if (junction.pointIndexSelf == pointIndexSelf && junction.zoneOther == other && junction.pointIndexOther == pointIndexOther) {
            return true;
         }
      }

      return false;
   }

   public void addJunction(int pointIndexSelf, AnimalZone other, int pointIndexOther) {
      if (!this.hasJunction(pointIndexSelf, other, pointIndexOther)) {
         if (pointIndexSelf >= 0 && pointIndexSelf < this.points.size() / 2) {
            if (other != null && other != this && pointIndexOther >= 0 && pointIndexOther < other.points.size() / 2) {
               if (this.junctions == null) {
                  this.junctions = new ArrayList<>();
               }

               this.junctions.add(new AnimalZoneJunction(this, pointIndexSelf, other, pointIndexOther));
            }
         }
      }
   }

   public void addJunction(AnimalZoneJunction junction) {
      if (this.junctions == null) {
         this.junctions = new ArrayList<>();
      }

      if (!this.junctions.contains(junction)) {
         this.junctions.add(junction);
      }
   }

   public void getJunctionsBetween(float t1, float t2, ArrayList<AnimalZoneJunction> junctions) {
      if (pzopt.LoopAb.on(pzopt.LoopAb.I_B574) && !this.pzoptStock) { // pzopt: loops=B574
         junctions.clear(); // pzopt: loops=B574
         float length = this.pzoptLength(); // pzopt: loops=B574
         for (int i = 0, n = this.junctions.size(); i < n; i++) { // pzopt: loops=B574
            AnimalZoneJunction junction = this.junctions.get(i); // pzopt: loops=B574
            float at = junction.distanceFromStart / length; // pzopt: loops=B574
            if (at >= t1 && at <= t2) junctions.add(junction); // pzopt: loops=B574
         } // pzopt: loops=B574
         if (pzopt.LoopCheck.ON) { // pzopt: loops=B574
            ArrayList<AnimalZoneJunction> game = new ArrayList<>(); // pzopt: loops=B574
            this.pzoptStock = true; // pzopt: loops=B574
            this.getJunctionsBetween(t1, t2, game); // pzopt: loops=B574
            this.pzoptStock = false; // pzopt: loops=B574
            pzopt.LoopCheck.count(pzopt.LoopAb.I_B574, game.equals(junctions)); // pzopt: loops=B574
         } // pzopt: loops=B574
         return; // pzopt: loops=B574
      } // pzopt: loops=B574
      junctions.clear();
      float length = this.getPolylineLength();

      for (int i = 0; i < this.junctions.size(); i++) {
         AnimalZoneJunction junction = this.junctions.get(i);
         if (junction.distanceFromStart / length >= t1 && junction.distanceFromStart / length <= t2) {
            junctions.add(junction);
         }
      }
   }

   public float getClosedPolylineLength() {
      if (this.isPolyline() && this.points.size() >= 6) {
         float length = 0.0F;

         for (int i = 0; i < this.points.size(); i += 2) {
            float x1 = this.points.get(i) + 0.5F;
            float y1 = this.points.get(i + 1) + 0.5F;
            float x2 = this.points.get((i + 2) % this.points.size()) + 0.5F;
            float y2 = this.points.get((i + 3) % this.points.size()) + 0.5F;
            length += Vector2f.length(x2 - x1, y2 - y1);
         }

         return length;
      } else {
         return 0.0F;
      }
   }

   private int pzoptSegmentAt(float t) { // pzopt: loops=B574
      float all = this.pzoptLength(); // pzopt: loops=B574
      int k = all <= 0.0F ? -1 : pzoptPiece(this.pzoptLineNow().start, all * PZMath.clampFloat(t, 0.0F, 1.0F)); // pzopt: loops=B574
      if (pzopt.LoopCheck.ON) { // pzopt: loops=B574
         this.pzoptStock = true; // pzopt: loops=B574
         pzopt.LoopCheck.count(pzopt.LoopAb.I_B574, this.getPolylineSegment(t) == (k < 0 ? -1 : k * 2)); // pzopt: loops=B574
         this.pzoptStock = false; // pzopt: loops=B574
      } // pzopt: loops=B574
      return k < 0 ? -1 : k * 2; // pzopt: loops=B574
   } // pzopt: loops=B574

   int getPolylineSegment(float t) {
      if (pzopt.LoopAb.on(pzopt.LoopAb.I_B574) && !this.pzoptStock) return this.pzoptSegmentAt(t); // pzopt: loops=B574
      t = PZMath.clampFloat(t, 0.0F, 1.0F);
      float length = this.getPolylineLength();
      if (length <= 0.0F) {
         return -1;
      }

      float distanceFromStart = length * t;
      float segmentStart = 0.0F;

      for (int i = 0; i < this.points.size() - 2; i += 2) {
         float x1 = this.points.get(i) + 0.5F;
         float y1 = this.points.get(i + 1) + 0.5F;
         float x2 = this.points.get((i + 2) % this.points.size()) + 0.5F;
         float y2 = this.points.get((i + 3) % this.points.size()) + 0.5F;
         float segmentLength = Vector2f.length(x2 - x1, y2 - y1);
         if (segmentStart + segmentLength >= distanceFromStart) {
            return i;
         }

         segmentStart += segmentLength;
      }

      return -1;
   }

   private boolean pzoptPointAt(float t, Vector2f out) { // pzopt: loops=B574
      out.set(0.0F); // pzopt: loops=B574
      float all = this.pzoptLength(); // pzopt: loops=B574
      float distance = all * PZMath.clampFloat(t, 0.0F, 1.0F); // pzopt: loops=B574
      int k = all <= 0.0F ? -1 : pzoptPiece(this.pzoptLine.start, distance); // pzopt: loops=B574
      if (k >= 0) { // pzopt: loops=B574
         float[] xy = this.pzoptLine.xy; // pzopt: loops=B574
         float x1 = xy[k * 5], y1 = xy[k * 5 + 1], x2 = xy[k * 5 + 2], y2 = xy[k * 5 + 3]; // pzopt: loops=B574
         float f = (distance - this.pzoptLine.start[k]) / Vector2f.length(x2 - x1, y2 - y1); // pzopt: loops=B574
         out.set(x1 + (x2 - x1) * f, y1 + (y2 - y1) * f); // pzopt: loops=B574
      } // pzopt: loops=B574
      if (pzopt.LoopCheck.ON) { // pzopt: loops=B574
         Vector2f game = new Vector2f(); // pzopt: loops=B574
         this.pzoptStock = true; // pzopt: loops=B574
         boolean found = this.getPointOnPolyline(t, game); // pzopt: loops=B574
         this.pzoptStock = false; // pzopt: loops=B574
         pzopt.LoopCheck.count(pzopt.LoopAb.I_B574, found == k >= 0 && pzoptSame(game.x, out.x) && pzoptSame(game.y, out.y)); // pzopt: loops=B574
      } // pzopt: loops=B574
      return k >= 0; // pzopt: loops=B574
   } // pzopt: loops=B574

   public boolean getPointOnPolyline(float t, Vector2f out) {
      if (pzopt.LoopAb.on(pzopt.LoopAb.I_B574) && !this.pzoptStock) return this.pzoptPointAt(t, out); // pzopt: loops=B574
      t = PZMath.clampFloat(t, 0.0F, 1.0F);
      out.set(0.0F);
      float length = this.getPolylineLength();
      if (length <= 0.0F) {
         return false;
      }

      float distanceFromStart = length * t;
      float segmentStart = 0.0F;

      for (int i = 0; i < this.points.size() - 2; i += 2) {
         float x1 = this.points.get(i) + 0.5F;
         float y1 = this.points.get(i + 1) + 0.5F;
         float x2 = this.points.get((i + 2) % this.points.size()) + 0.5F;
         float y2 = this.points.get((i + 3) % this.points.size()) + 0.5F;
         float segmentLength = Vector2f.length(x2 - x1, y2 - y1);
         if (segmentStart + segmentLength >= distanceFromStart) {
            float f = (distanceFromStart - segmentStart) / segmentLength;
            out.set(x1 + (x2 - x1) * f, y1 + (y2 - y1) * f);
            return true;
         }

         segmentStart += segmentLength;
      }

      return false;
   }

   boolean pickRandomPointOnPolyline(Vector2f out) {
      return this.getPointOnPolyline(Rand.Next(0.0F, 1.0F), out);
   }

   /** pzopt: loops=L51, per piece of the line x1, y1, x2, y2 and its length, and the squared length in double; the points are only ever added to, while the zone is made. */
   private static final class PzoptLine { // pzopt: loops=L51
      final int points; // pzopt: loops=L51
      final float[] xy; // pzopt: loops=L51
      final double[] square; // pzopt: loops=L51
      final float[] start; // pzopt: loops=B574, the length of the line up to each point, summed in the game's order

      PzoptLine(gnu.trove.list.array.TIntArrayList p) { // pzopt: loops=L51
         this.points = p.size(); // pzopt: loops=L51
         int n = Math.max(0, (this.points - 1) / 2); // pzopt: loops=L51
         this.xy = new float[n * 5]; // pzopt: loops=L51
         this.square = new double[n]; // pzopt: loops=L51
         this.start = new float[n + 1]; // pzopt: loops=B574
         for (int i = 0, k = 0; i < this.points - 2; i += 2, k++) { // pzopt: loops=L51
            float x1 = p.get(i) + 0.5F, y1 = p.get(i + 1) + 0.5F, x2 = p.get((i + 2) % this.points) + 0.5F, y2 = p.get((i + 3) % this.points) + 0.5F; // pzopt: loops=L51
            this.xy[k * 5] = x1; // pzopt: loops=L51
            this.xy[k * 5 + 1] = y1; // pzopt: loops=L51
            this.xy[k * 5 + 2] = x2; // pzopt: loops=L51
            this.xy[k * 5 + 3] = y2; // pzopt: loops=L51
            this.xy[k * 5 + 4] = Vector2f.distance(x1, y1, x2, y2); // pzopt: loops=L51
            this.square[k] = Math.pow(x2 - x1, 2.0) + Math.pow(y2 - y1, 2.0); // pzopt: loops=L51
            this.start[k + 1] = this.start[k] + Vector2f.length(x2 - x1, y2 - y1); // pzopt: loops=B574
         } // pzopt: loops=L51
      } // pzopt: loops=L51
   } // pzopt: loops=L51

   private PzoptLine pzoptLine; // pzopt: loops=L51

   private PzoptLine pzoptLineNow() { // pzopt: loops=B574
      PzoptLine line = this.pzoptLine; // pzopt: loops=B574
      if (line == null || line.points != this.points.size()) { // pzopt: loops=B574
         this.pzoptLine = line = new PzoptLine(this.points); // pzopt: loops=B574
      } // pzopt: loops=B574
      return line; // pzopt: loops=B574
   } // pzopt: loops=B574

   /** The whole line's length, as getPolylineLength. */ // pzopt: loops=B574
   private float pzoptLength() { // pzopt: loops=B574
      if (!this.isPolyline() || this.points.isEmpty()) return 0.0F; // pzopt: loops=B574
      float[] start = this.pzoptLineNow().start; // pzopt: loops=B574
      return start[start.length - 1]; // pzopt: loops=B574
   } // pzopt: loops=B574

   /** The first piece that ends at or after the distance, -1 = none; a piece's end is the sum the game's walk has there. */ // pzopt: loops=B574
   private static int pzoptPiece(float[] start, float distance) { // pzopt: loops=B574
      int lo = 0, hi = start.length - 1; // pzopt: loops=B574
      while (lo < hi) { // pzopt: loops=B574
         int mid = lo + hi >>> 1; // pzopt: loops=B574
         if (start[mid + 1] >= distance) hi = mid; // pzopt: loops=B574
         else lo = mid + 1; // pzopt: loops=B574
      } // pzopt: loops=B574
      return lo == start.length - 1 ? -1 : lo; // pzopt: loops=B574
   } // pzopt: loops=B574

   private static boolean pzoptSame(float a, float b) { // pzopt: devLoopCheck
      return Float.floatToIntBits(a) == Float.floatToIntBits(b); // pzopt: loops=B574
   } // pzopt: loops=B574

   private float pzoptClosest(float px, float py, Vector2f out) { // pzopt: loops=L51
      PzoptLine line = this.pzoptLine; // pzopt: loops=L51
      if (line == null || line.points != this.points.size()) { // pzopt: loops=L51
         this.pzoptLine = line = new PzoptLine(this.points); // pzopt: loops=L51
      } // pzopt: loops=L51
      float[] xy = line.xy; // pzopt: loops=L51
      float closestDist = Float.MAX_VALUE, distanceFromStart = 0.0F, length = 0.0F; // pzopt: loops=L51
      for (int k = 0, i = 0; k < line.square.length; k++, i += 5) { // pzopt: loops=L51
         float x1 = xy[i], y1 = xy[i + 1], x2 = xy[i + 2], y2 = xy[i + 3], segmentLength = xy[i + 4]; // pzopt: loops=L51
         double u = ((px - x1) * (x2 - x1) + (py - y1) * (y2 - y1)) / line.square[k]; // pzopt: loops=L51
         double xu = x1 + u * (x2 - x1); // pzopt: loops=L51
         double yu = y1 + u * (y2 - y1); // pzopt: loops=L51
         if (u <= 0.0) { // pzopt: loops=L51
            xu = x1; // pzopt: loops=L51
            yu = y1; // pzopt: loops=L51
            u = 0.0; // pzopt: loops=L51
         } else if (u >= 1.0) { // pzopt: loops=L51
            xu = x2; // pzopt: loops=L51
            yu = y2; // pzopt: loops=L51
            u = 1.0; // pzopt: loops=L51
         } // pzopt: loops=L51
         float dist = IsoUtils.DistanceToSquared(px, py, (float)xu, (float)yu); // pzopt: loops=L51
         if (dist < closestDist) { // pzopt: loops=L51
            closestDist = dist; // pzopt: loops=L51
            out.set(xu, yu); // pzopt: loops=L51
            distanceFromStart = length + (float)(u * segmentLength); // pzopt: loops=L51
         } // pzopt: loops=L51
         length += segmentLength; // pzopt: loops=L51
      } // pzopt: loops=L51
      return distanceFromStart / length; // pzopt: loops=L51
   } // pzopt: loops=L51

   private boolean pzoptStock; // pzopt: devLoopCheck

   public float getClosestPointOnPolyline(float px, float py, Vector2f out) {
      if (!this.isPolyline() && this.points.size() < 6) {
         return -1.0F;
      }
      if (pzopt.LoopAb.on(pzopt.LoopAb.I_L51) && !this.pzoptStock) { // pzopt: loops=L51
         float t = this.pzoptClosest(px, py, out); // pzopt: loops=L51
         if (pzopt.LoopCheck.ON) { // pzopt: loops=L51
            Vector2f at = new Vector2f(out); // pzopt: loops=L51
            this.pzoptStock = true; // pzopt: loops=L51
            float stock = this.getClosestPointOnPolyline(px, py, at); // pzopt: loops=L51
            this.pzoptStock = false; // pzopt: loops=L51
            pzopt.LoopCheck.count(pzopt.LoopAb.I_L51, Float.floatToRawIntBits(stock) == Float.floatToRawIntBits(t) && at.equals(out)); // pzopt: loops=L51
         } // pzopt: loops=L51
         return t; // pzopt: loops=L51
      } // pzopt: loops=L51

      float closestDist = Float.MAX_VALUE;
      float distanceFromStart = 0.0F;
      float length = 0.0F;

      for (int i = 0; i < this.points.size() - 2; i += 2) {
         float x1 = this.points.get(i) + 0.5F;
         float y1 = this.points.get(i + 1) + 0.5F;
         float x2 = this.points.get((i + 2) % this.points.size()) + 0.5F;
         float y2 = this.points.get((i + 3) % this.points.size()) + 0.5F;
         float segmentLength = Vector2f.distance(x1, y1, x2, y2);
         double u = ((px - x1) * (x2 - x1) + (py - y1) * (y2 - y1)) / (Math.pow(x2 - x1, 2.0) + Math.pow(y2 - y1, 2.0));
         double xu = x1 + u * (x2 - x1);
         double yu = y1 + u * (y2 - y1);
         if (u <= 0.0) {
            xu = x1;
            yu = y1;
            u = 0.0;
         } else if (u >= 1.0) {
            xu = x2;
            yu = y2;
            u = 1.0;
         }

         float dist = IsoUtils.DistanceToSquared(px, py, (float)xu, (float)yu);
         if (dist < closestDist) {
            closestDist = dist;
            out.set(xu, yu);
            distanceFromStart = length + (float)(u * segmentLength);
         }

         length += segmentLength;
      }

      return distanceFromStart / length;
   }

   public float getDistanceOfPointFromStart(int pointIndex) {
      if (pzopt.LoopAb.on(pzopt.LoopAb.I_B574) && !this.pzoptStock && pointIndex >= 0 && pointIndex <= (this.points.size() - 1) / 2) { // pzopt: loops=B574
         float at = this.pzoptLineNow().start[pointIndex]; // pzopt: loops=B574
         if (pzopt.LoopCheck.ON) { // pzopt: loops=B574
            this.pzoptStock = true; // pzopt: loops=B574
            pzopt.LoopCheck.count(pzopt.LoopAb.I_B574, pzoptSame(this.getDistanceOfPointFromStart(pointIndex), at)); // pzopt: loops=B574
            this.pzoptStock = false; // pzopt: loops=B574
         } // pzopt: loops=B574
         return at; // pzopt: loops=B574
      } // pzopt: loops=B574
      float length = 0.0F;

      for (int i = 0; i < pointIndex * 2; i += 2) {
         float x1 = this.points.get(i) + 0.5F;
         float y1 = this.points.get(i + 1) + 0.5F;
         float x2 = this.points.get((i + 2) % this.points.size()) + 0.5F;
         float y2 = this.points.get((i + 3) % this.points.size()) + 0.5F;
         length += Vector2f.length(x2 - x1, y2 - y1);
      }

      return length;
   }

   public boolean getDirectionOnPolyline(float t, Vector2f out) {
      int i = this.getPolylineSegment(t);
      if (i == -1) {
         return false;
      }

      float x1 = this.points.get(i) + 0.5F;
      float y1 = this.points.get(i + 1) + 0.5F;
      float x2 = this.points.get((i + 2) % this.points.size()) + 0.5F;
      float y2 = this.points.get((i + 3) % this.points.size()) + 0.5F;
      out.set(x2 - x1, y2 - y1).normalize();
      return true;
   }

   @Override
   public String toString() {
      StringBuilder sb = new StringBuilder(super.toString());
      sb.append("{");
      sb.append("action='").append(this.action).append('\'');
      sb.append(", animal_type=").append(this.animalType).append('\'');
      sb.append("}");
      return sb.toString();
   }
}
