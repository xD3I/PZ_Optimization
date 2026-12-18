package zombie.worldMap;

import gnu.trove.map.hash.TIntObjectHashMap;
import java.io.BufferedInputStream;
import java.io.EOFException;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ShortBuffer;
import java.util.ArrayList;
import zombie.GameWindow;
import zombie.util.SharedStrings;
import zombie.worldMap.WorldMapGeometry.Type;

public final class WorldMapBinary {
   static {
      pzopt.Overrides.onClassLoadedQuiet("zombie.worldMap.WorldMapBinary"); // pzopt
   }

   private static final int VERSION1 = 1;
   private static final int VERSION2 = 2;
   private static final int VERSION_LATEST = 2;
   private final SharedStrings sharedStrings = new SharedStrings();
   private final TIntObjectHashMap<String> stringTable = new TIntObjectHashMap<>();
   private final WorldMapProperties properties = new WorldMapProperties();
   private final ArrayList<WorldMapProperties> sharedProperties = new ArrayList<>();
   private final java.util.HashMap<WorldMapProperties, WorldMapProperties> pzoptShared = new java.util.HashMap<>(); // pzopt: loops=B1644, the sets of sharedProperties by content (this reader only)

   public boolean read(String filePath, WorldMapData data) throws Exception {
      try (
         FileInputStream fis = new FileInputStream(filePath);
         BufferedInputStream bis = new BufferedInputStream(fis);
      ) {
         int b1 = bis.read();
         int b2 = bis.read();
         int b3 = bis.read();
         int b4 = bis.read();
         if (b1 == 73 && b2 == 71 && b3 == 77 && b4 == 66) {
            int version = this.readInt(bis);
            if (version < 1 || version > 2) {
               throw new IOException("unrecognized version " + version);
            }

            if (version == 1) {
               throw new IOException("version 1 (cell size 300) is not supported");
            }

            int cellSize = this.readInt(bis);
            int width = this.readInt(bis);
            int height = this.readInt(bis);
            if (cellSize != 256) {
               throw new IOException("unsupported cell size %d".formatted(cellSize));
            }

            this.readStringTable(bis);

            for (int y = 0; y < height; y++) {
               for (int x = 0; x < width; x++) {
                  WorldMapCell cell = this.parseCell(bis);
                  if (cell != null) {
                     data.cells.add(cell);
                  }
               }
            }

            return true;
         } else {
            throw new IOException("invalid format (magic doesn't match)");
         }
      }
   }

   private int readByte(InputStream in) throws IOException {
      return in.read();
   }

   private int readInt(InputStream in) throws IOException {
      int ch1 = in.read();
      int ch2 = in.read();
      int ch3 = in.read();
      int ch4 = in.read();
      if ((ch1 | ch2 | ch3 | ch4) < 0) {
         throw new EOFException();
      } else {
         return (ch1 << 0) + (ch2 << 8) + (ch3 << 16) + (ch4 << 24);
      }
   }

   private short readShort(InputStream in) throws IOException {
      int ch1 = in.read();
      int ch2 = in.read();
      if ((ch1 | ch2) < 0) {
         throw new EOFException();
      } else {
         return (short)((ch1 << 0) + (ch2 << 8));
      }
   }

   private void readStringTable(InputStream in) throws IOException {
      ByteBuffer bb = ByteBuffer.allocate(1024);
      byte[] bytes = new byte[1024];
      int numStrings = this.readInt(in);

      for (int i = 0; i < numStrings; i++) {
         bb.clear();
         int length = this.readShort(in);
         bb.putShort((short)length);
         in.read(bytes, 0, length);
         bb.put(bytes, 0, length);
         bb.flip();
         this.stringTable.put(i, GameWindow.ReadString(bb));
      }
   }

   private String readStringIndexed(InputStream in) throws IOException {
      int index = this.readShort(in);
      if (!this.stringTable.containsKey(index)) {
         throw new IOException("invalid string-table index " + index);
      } else {
         return this.stringTable.get(index);
      }
   }

   private WorldMapCell parseCell(InputStream in) throws IOException {
      int x = this.readInt(in);
      if (x == -1) {
         return null;
      }

      int y = this.readInt(in);
      WorldMapCell cell = new WorldMapCell();
      cell.x = x;
      cell.y = y;
      int numFeatures = this.readInt(in);
      cell.features.ensureCapacity(numFeatures);

      for (int i = 0; i < numFeatures; i++) {
         WorldMapFeature feature = this.parseFeature(cell, in);
         cell.features.add(feature);
      }

      cell.features.trimToSize();
      return cell;
   }

   private WorldMapFeature parseFeature(WorldMapCell cell, InputStream in) throws IOException {
      WorldMapFeature feature = new WorldMapFeature(cell);
      feature.geometry = this.parseGeometry(cell, in);
      this.parseFeatureProperties(in, feature);
      return feature;
   }

   private void parseFeatureProperties(InputStream in, WorldMapFeature feature) throws IOException {
      this.properties.clear();
      int numProperties = this.readByte(in);

      for (int i = 0; i < numProperties; i++) {
         String name = this.sharedStrings.get(this.readStringIndexed(in));
         String value = this.sharedStrings.get(this.readStringIndexed(in));
         this.properties.put(name, value);
      }

      feature.properties = this.getOrCreateProperties(this.properties);
   }

   private WorldMapProperties getOrCreateProperties(WorldMapProperties properties) {
      if (pzopt.LoopAb.B1644) return this.pzoptGetOrCreate(properties); // pzopt: loops=B1644

      for (int i = 0; i < this.sharedProperties.size(); i++) {
         if (this.sharedProperties.get(i).equals(properties)) {
            return this.sharedProperties.get(i);
         }
      }

      WorldMapProperties result = new WorldMapProperties();
      result.putAll(properties);
      this.sharedProperties.add(result);
      return result;
   }

   /**
    * pzopt: loops=B1644. The stock search compares the feature's properties with every shared set so far (367 sets and
    * 944k map compares for the 13.7k features of the base map, one set compared 105k times in a forest file); the list
    * never holds two equal sets, so the set equal to them is the one a content-keyed map finds. The sets are not changed
    * while this reader reads (WorldMapFeature.dispose clears them only after the data was published), so their hashes hold.
    */
   private WorldMapProperties pzoptGetOrCreate(WorldMapProperties properties) { // pzopt: loops=B1644
      if (!pzopt.LoopAb.on(pzopt.LoopAb.I_B1644)) return this.pzoptStockGet(properties); // pzopt: loops=B1644, the other half of an alternation
      WorldMapProperties found = this.pzoptShared.get(properties); // pzopt: loops=B1644
      if (pzopt.LoopCheck.ON) pzopt.LoopCheck.count(pzopt.LoopAb.I_B1644, found == this.pzoptStockFind(properties)); // pzopt: loops=B1644
      if (found != null) return found; // pzopt: loops=B1644
      WorldMapProperties result = new WorldMapProperties(); // pzopt: loops=B1644
      result.putAll(properties); // pzopt: loops=B1644
      this.sharedProperties.add(result); // pzopt: loops=B1644
      this.pzoptShared.put(result, result); // pzopt: loops=B1644
      return result; // pzopt: loops=B1644
   }

   private WorldMapProperties pzoptStockFind(WorldMapProperties properties) { // pzopt: loops=B1644, the stock search
      for (int i = 0; i < this.sharedProperties.size(); i++) { // pzopt: loops=B1644
         if (this.sharedProperties.get(i).equals(properties)) return this.sharedProperties.get(i); // pzopt: loops=B1644
      } // pzopt: loops=B1644
      return null; // pzopt: loops=B1644
   }

   private WorldMapProperties pzoptStockGet(WorldMapProperties properties) { // pzopt: loops=B1644, stock's answer, the map kept in step
      WorldMapProperties found = this.pzoptStockFind(properties); // pzopt: loops=B1644
      if (found != null) return found; // pzopt: loops=B1644
      WorldMapProperties result = new WorldMapProperties(); // pzopt: loops=B1644
      result.putAll(properties); // pzopt: loops=B1644
      this.sharedProperties.add(result); // pzopt: loops=B1644
      this.pzoptShared.put(result, result); // pzopt: loops=B1644
      return result; // pzopt: loops=B1644
   }

   private WorldMapGeometry parseGeometry(WorldMapCell cell, InputStream in) throws IOException {
      WorldMapGeometry geometry = new WorldMapGeometry(cell);
      geometry.type = Type.valueOf(this.readStringIndexed(in));
      int numCoordinates = this.readByte(in);
      geometry.points.ensureCapacity(numCoordinates);

      for (int i = 0; i < numCoordinates; i++) {
         WorldMapPoints points = new WorldMapPoints(geometry);
         this.parseGeometryCoordinates(cell, in, points);
         geometry.points.add(points);
      }

      geometry.points.trimToSize();
      geometry.calculateBounds();
      return geometry;
   }

   private void parseGeometryCoordinates(WorldMapCell cell, InputStream in, WorldMapPoints points) throws IOException {
      int numPoints = this.readShort(in);
      ShortBuffer pointBuffer = cell.getPointBuffer(numPoints);
      int firstPoint = pointBuffer.position();
      points.setPoints((short)firstPoint, (short)numPoints);

      for (int i = 0; i < numPoints; i++) {
         pointBuffer.put(this.readShort(in));
         pointBuffer.put(this.readShort(in));
      }
   }
}
