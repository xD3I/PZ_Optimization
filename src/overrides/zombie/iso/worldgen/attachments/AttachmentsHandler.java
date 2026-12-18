package zombie.iso.worldgen.attachments;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.stream.Stream;
import zombie.core.properties.PropertyContainer;
import zombie.debug.DebugType;
import zombie.iso.IsoCell;
import zombie.iso.IsoChunk;
import zombie.iso.IsoObject;
import zombie.iso.IsoWorld;
import zombie.iso.SpriteDetails.IsoFlagType;
import zombie.iso.sprite.IsoSpriteInstance;
import zombie.iso.sprite.IsoSpriteManager;
import zombie.iso.worldgen.WorldGenChunk;
import zombie.iso.worldgen.WorldGenParams;
import zombie.iso.worldgen.WorldGenUtils;
import zombie.iso.worldgen.utils.Direction;
import zombie.iso.worldgen.utils.SquareCoord;

public class AttachmentsHandler {
   static {
      pzopt.Overrides.onClassLoadedQuiet("zombie.iso.worldgen.attachments.AttachmentsHandler"); // pzopt
   }

   private final Map<String, Map<Direction, List<String>>> attachments = new HashMap<>();

   public void loadAttachments() {
      IsoSpriteManager.instance.namedMap.forEach((k, v) -> {
         PropertyContainer prop = v.getProperties();
         boolean isAttached = prop.has(IsoFlagType.IsFloorAttached);
         String material = prop.get("FloorMaterial");
         if (isAttached) {
            if (material != null && !Objects.equals(material, "null") && !Objects.equals(material, "None")) {
               if (!this.attachments.containsKey(material)) {
                  this.attachments.put(material, new HashMap<>());

                  for (Direction d : Direction.values()) {
                     this.attachments.get(material).put(d, new ArrayList<>());
                  }
               }

               boolean isNorth = prop.has(IsoFlagType.FloorAttachmentN);
               boolean isSouth = prop.has(IsoFlagType.FloorAttachmentS);
               boolean isWest = prop.has(IsoFlagType.FloorAttachmentW);
               boolean isEast = prop.has(IsoFlagType.FloorAttachmentE);
               int location = (isNorth ? 1 : 0) << 0 | (isSouth ? 1 : 0) << 1 | (isEast ? 1 : 0) << 2 | (isWest ? 1 : 0) << 3;

               Direction dir = switch (location) {
                  case 1 -> Direction.NORTH;
                  case 2 -> Direction.SOUTH;
                  default -> throw new IllegalArgumentException();
                  case 4 -> Direction.EAST;
                  case 5 -> Direction.NORTH_EAST;
                  case 6 -> Direction.SOUTH_EAST;
                  case 8 -> Direction.WEST;
                  case 9 -> Direction.NORTH_WEST;
                  case 10 -> Direction.SOUTH_WEST;
               };
               this.attachments.get(material).get(dir).add(k);
            }
         }
      });
      DebugType.WorldGen.debugln(this.attachments);
   }

   public void resetAttachments(IsoChunk chunk) {
      chunk.setAttachmentsDoneFull(false);
      chunk.setAttachmentsState(0, false);
      chunk.setAttachmentsState(1, false);
      chunk.setAttachmentsState(2, false);
      chunk.setAttachmentsState(3, false);
      chunk.setAttachmentsState(4, false);
   }

   public void applyAttachments(IsoChunk chunk) {
      for (int wx = -1; wx <= 1; wx++) {
         for (int wy = -1; wy <= 1; wy++) {
            if (IsoWorld.instance.getCell().getChunk(chunk.wx + wx, chunk.wy + wy) == null) {
               return;
            }
         }
      }

      int minTileX = chunk.wx * 8;
      int minTileY = chunk.wy * 8;
      int maxTileX = (chunk.wx + 1) * 8;
      int maxTileY = (chunk.wy + 1) * 8;
      WorldGenChunk wgChunk = IsoWorld.instance.getWgChunk();
      IsoCell cell = IsoWorld.instance.currentCell;
      if (chunk.attachmentsPartialSize() == null) {
         for (int x = minTileX; x < maxTileX; x++) {
            for (int y = minTileY; y < maxTileY; y++) {
               this.attach(cell, x, y, wgChunk, true);
            }
         }
      } else {
         for (int i = 0; i < chunk.attachmentsPartialSize(); i++) {
            SquareCoord coord = chunk.getAttachmentsPartial(i);
            this.attach(cell, coord.x(), coord.y(), wgChunk, false);
         }
      }

      for (int i = 0; i <= 4; i++) {
         chunk.setAttachmentsState(i, true);
      }

      chunk.setAttachmentsDoneFull(true);

      for (int i = 0; i <= 4; i++) {
         if (!chunk.isAttachmentsDone(i)) {
            chunk.setAttachmentsDoneFull(false);
         }
      }
   }

   private void attach(IsoCell cell, int x, int y, WorldGenChunk wgChunk, boolean doPriority) {
      int z = 0;
      if (pzopt.LoopAb.on(pzopt.LoopAb.I_D26)) { // pzopt: loops=D26
         this.pzoptAttach(cell, x, y, wgChunk, doPriority); // pzopt: loops=D26
         return; // pzopt: loops=D26
      } // pzopt: loops=D26
      Random rnd = WorldGenParams.INSTANCE.getRandom(x, y);
      IsoObject floor = WorldGenUtils.INSTANCE.doesFloorExit(cell, x, y, 0);
      if (floor != null) {
         String floorMaterial = floor.getSprite().getProperties().get("FloorMaterial");
         Map<Direction, String> materials = new HashMap<>();

         for (Direction dir : Direction.rose()) {
            materials.put(dir, null);
            IsoObject floorRemote = WorldGenUtils.INSTANCE.doesFloorExit(cell, x + dir.x, y + dir.y, 0);
            if (floorRemote != null) {
               if (Direction.cardinals().contains(dir)) {
                  this.deleteCoreAttachments(dir, doPriority, floor, floorRemote);
               }

               materials.put(dir, floorRemote.getSprite().getProperties().get("FloorMaterial"));
            }
         }

         List<String> materialsFound = materials.values().stream().distinct().toList();
         List<String> materialsFoundNotNull = materials.values().stream().distinct().filter(Objects::nonNull).toList();
         if (!materialsFoundNotNull.isEmpty() && (materialsFoundNotNull.size() != 1 || !materialsFoundNotNull.getFirst().equals(floorMaterial))) {
            List<Direction> validDirs = new ArrayList<>(Direction.rose());
            if (materialsFound.size() > 1) {
               for (Direction dir : Direction.diagonals()) {
                  List<String> mat = Stream.of(materials.get(dir), materials.get(dir.prev()), materials.get(dir.next())).distinct().toList();
                  if ((mat.size() != 1 || mat.getFirst() != null) && mat.size() == 1 && !mat.getFirst().equals(floorMaterial)) {
                     validDirs.remove(dir);
                     validDirs.remove(dir.prev());
                     validDirs.remove(dir.next());
                     this.applyAttachment(dir, wgChunk, doPriority, true, rnd, floor, floorMaterial, materials.get(dir));
                  }
               }
            }

            for (Direction dir : Direction.cardinals()) {
               if (materials.containsKey(dir) && materials.get(dir) != null && validDirs.contains(dir)) {
                  IsoObject floorRemote = WorldGenUtils.INSTANCE.doesFloorExit(cell, x + dir.x, y + dir.y, 0);
                  if (floorRemote != null) {
                     validDirs.remove(dir);
                     this.applyAttachment(dir.opposite(), wgChunk, doPriority, false, rnd, floorRemote, materials.get(dir), floorMaterial);
                  }
               }
            }
         }
      }
   }

   private static final Direction[] PZOPT_ROSE = Direction.values(); // pzopt: loops=D26, read only; the order of Direction.rose(), the four cardinals first

   /** pzopt: loops=D26, attach with the neighbours' materials in an array; a square among its own material ends there. */
   private void pzoptAttach(IsoCell cell, int x, int y, WorldGenChunk wgChunk, boolean doPriority) { // pzopt: loops=D26
      IsoObject floor = WorldGenUtils.INSTANCE.doesFloorExit(cell, x, y, 0); // pzopt: loops=D26
      if (floor == null) return; // pzopt: loops=D26
      String floorMaterial = floor.getSprite().getProperties().get("FloorMaterial"); // pzopt: loops=D26
      IsoObject[] floors = new IsoObject[8]; // pzopt: loops=D26
      String[] materials = new String[8]; // pzopt: loops=D26
      for (int i = 0; i < 8; i++) { // pzopt: loops=D26
         Direction dir = PZOPT_ROSE[i]; // pzopt: loops=D26
         IsoObject floorRemote = floors[i] = WorldGenUtils.INSTANCE.doesFloorExit(cell, x + dir.x, y + dir.y, 0); // pzopt: loops=D26
         if (floorRemote != null) { // pzopt: loops=D26
            if (i < 4) this.deleteCoreAttachments(dir, doPriority, floor, floorRemote); // pzopt: loops=D26
            materials[i] = floorRemote.getSprite().getProperties().get("FloorMaterial"); // pzopt: loops=D26
         } // pzopt: loops=D26
      } // pzopt: loops=D26
      int plan = pzoptPlan(materials, floorMaterial); // pzopt: loops=D26
      if (plan == 0) return; // pzopt: loops=D26
      Random rnd = WorldGenParams.INSTANCE.getRandom(x, y); // pzopt: loops=D26
      for (int i = 4; i < 8; i++) { // pzopt: loops=D26
         if ((plan & 1 << i) != 0) this.applyAttachment(PZOPT_ROSE[i], wgChunk, doPriority, true, rnd, floor, floorMaterial, materials[i]); // pzopt: loops=D26
      } // pzopt: loops=D26
      for (int i = 0; i < 4; i++) { // pzopt: loops=D26
         if ((plan & 1 << i) != 0) this.applyAttachment(PZOPT_ROSE[i].opposite(), wgChunk, doPriority, false, rnd, floors[i], materials[i], floorMaterial); // pzopt: loops=D26
      } // pzopt: loops=D26
   } // pzopt: loops=D26

   /** pzopt: loops=D26, the neighbours that take part, one bit each in the order of Direction: a corner whose two sides are of its material, the sides left over. */
   static int pzoptPlan(String[] materials, String floorMaterial) { // pzopt: loops=D26
      boolean other = false, mixed = false; // pzopt: loops=D26
      for (int i = 0; i < 8; i++) { // pzopt: loops=D26
         other |= materials[i] != null && !materials[i].equals(floorMaterial); // pzopt: loops=D26
         mixed |= !Objects.equals(materials[i], materials[0]); // pzopt: loops=D26
      } // pzopt: loops=D26
      if (!other) return 0; // pzopt: loops=D26
      int plan = 0, valid = 15; // pzopt: loops=D26
      if (mixed) { // pzopt: loops=D26
         for (int i = 4; i < 8; i++) { // pzopt: loops=D26
            Direction dir = PZOPT_ROSE[i]; // pzopt: loops=D26
            String m = materials[i]; // pzopt: loops=D26
            int prev = dir.prev().index, next = dir.next().index; // pzopt: loops=D26
            if (m != null && m.equals(materials[prev]) && m.equals(materials[next]) && !m.equals(floorMaterial)) { // pzopt: loops=D26
               valid &= ~(1 << prev | 1 << next); // pzopt: loops=D26
               plan |= 1 << i; // pzopt: loops=D26
            } // pzopt: loops=D26
         } // pzopt: loops=D26
      } // pzopt: loops=D26
      for (int i = 0; i < 4; i++) { // pzopt: loops=D26
         if (materials[i] != null && (valid & 1 << i) != 0) plan |= 1 << i; // pzopt: loops=D26
      } // pzopt: loops=D26
      return plan; // pzopt: loops=D26
   } // pzopt: loops=D26

   private void deleteCoreAttachments(Direction dir, boolean doPriority, IsoObject floor, IsoObject floorRemote) {
      if (!doPriority) {
         int posFloor = this.containsAttachedSpriteInDir(floor, dir);
         int posFloorRemote = this.containsAttachedSpriteInDir(floorRemote, dir.opposite());
         if (posFloor >= 0) {
            floor.attachedAnimSprite.remove(posFloor);
         }

         if (posFloorRemote >= 0) {
            floorRemote.attachedAnimSprite.remove(posFloorRemote);
         }
      }
   }

   private void applyAttachment(
      Direction dir, WorldGenChunk wgChunk, boolean doPriority, boolean priorityOrder, Random rnd, IsoObject floor, String material, String materialRemote
   ) {
      boolean priorityValid = priorityOrder ? wgChunk.priority(material, materialRemote) : wgChunk.priority(materialRemote, material);
      if (!Objects.equals(material, materialRemote) && (!doPriority || priorityValid)) {
         Map<Direction, List<String>> materials = this.attachments.get(materialRemote);
         if (materials == null) {
            return;
         }

         List<String> tiles = materials.get(dir);
         if (tiles == null || tiles.isEmpty()) {
            return;
         }

         String tile = tiles.get(rnd.nextInt(tiles.size()));
         floor.addAttachedAnimSprite(IsoSpriteManager.instance.namedMap.get(tile));
      }
   }

   private int containsAttachedSpriteInDir(IsoObject floor, Direction dir) {
      List<IsoSpriteInstance> attachedAnimSprites = floor.getAttachedAnimSprite();
      if (attachedAnimSprites != null) {
         if (pzopt.LoopAb.on(pzopt.LoopAb.I_D26)) { // pzopt: loops=D26, the place is known when the sprite is found
            IsoFlagType flag = dir == Direction.NORTH ? IsoFlagType.FloorAttachmentN : dir == Direction.SOUTH ? IsoFlagType.FloorAttachmentS : dir == Direction.WEST ? IsoFlagType.FloorAttachmentW : dir == Direction.EAST ? IsoFlagType.FloorAttachmentE : null; // pzopt: loops=D26
            for (int i = 0; i < attachedAnimSprites.size() && flag != null; i++) { // pzopt: loops=D26
               if (attachedAnimSprites.get(i).getParentSprite().getProperties().has(flag)) return i; // pzopt: loops=D26
            } // pzopt: loops=D26
            return -1; // pzopt: loops=D26
         } // pzopt: loops=D26
         for (IsoSpriteInstance animSprite : attachedAnimSprites) {
            PropertyContainer prop = animSprite.getParentSprite().getProperties();
            if (dir == Direction.NORTH && prop.has(IsoFlagType.FloorAttachmentN)
               || dir == Direction.SOUTH && prop.has(IsoFlagType.FloorAttachmentS)
               || dir == Direction.WEST && prop.has(IsoFlagType.FloorAttachmentW)
               || dir == Direction.EAST && prop.has(IsoFlagType.FloorAttachmentE)) {
               return attachedAnimSprites.indexOf(animSprite);
            }
         }
      }

      return -1;
   }
}
