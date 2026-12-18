package zombie.audio.parameters;

import java.util.ArrayDeque;
import java.util.ArrayList;
import zombie.AmbientStreamManager;
import zombie.audio.FMODAmbientWallLevelData;
import zombie.audio.FMODGlobalParameter;
import zombie.audio.FMODParameterUtils;
import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoPlayer;
import zombie.core.utils.BooleanGrid;
import zombie.debug.DebugOptions;
import zombie.debug.LineDrawer;
import zombie.iso.IsoCamera;
import zombie.iso.IsoCell;
import zombie.iso.IsoChunkMap;
import zombie.iso.IsoDirections;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoWorld;

public final class ParameterInside extends FMODGlobalParameter {
   static {
      pzopt.Overrides.onClassLoadedQuiet("zombie.audio.parameters.ParameterInside"); // pzopt
   }

   private static final ParameterInside.FloodFill floodFill = new ParameterInside.FloodFill();

   public ParameterInside() {
      super("Inside");
   }

   @Override
   public float calculateCurrentValue() {
      IsoGameCharacter character = FMODParameterUtils.getFirstListener();
      if (character == null) {
         return 0.0F;
      }

      IsoGridSquare current = character.getCurrentSquare();
      if (current == null) {
         return 0.0F;
      }

      int playerIndex = ((IsoPlayer)character).getIndex();
      if (current.isInARoom()) {
         return this.calculateInsideFraction(playerIndex, current);
      }

      if (current.haveRoof) {
         for (int z = current.getZ() - 1; z >= 0; z--) {
            IsoGridSquare square = IsoWorld.instance.currentCell.getGridSquare(current.getX(), current.getY(), z);
            if (square != null && square.getRoom() != null) {
               return this.calculateInsideFraction(playerIndex, current);
            }
         }
      }

      return character.getVehicle() == null ? 0.0F : -1.0F;
   }

   public static void renderDebug() {
      if (DebugOptions.instance.parameterInsideRender.getValue()) {
         if (!FMODAmbientWallLevelData.isOutside(IsoCamera.frameState.camCharacterSquare)) {
            if (IsoCamera.frameState.camCharacterSquare != null) {
               floodFill.reset();
               floodFill.calculate(IsoCamera.frameState.playerIndex, IsoCamera.frameState.camCharacterSquare);
               float f = 0.05F;

               for (int i = 0; i < floodFill.choices.size(); i++) {
                  IsoGridSquare square = floodFill.choices.get(i);
                  if (!floodFill.outsideAdjacent.getValue(floodFill.gridX(square.x), floodFill.gridY(square.y))) {
                     LineDrawer.addRect(square.x + 0.05F, square.y + 0.05F, square.z, 0.9F, 0.9F, 0.5F, 0.5F, 0.5F);
                  } else {
                     IsoGridSquare squareN = square.getAdjacentSquare(IsoDirections.N);
                     IsoGridSquare squareS = square.getAdjacentSquare(IsoDirections.S);
                     IsoGridSquare squareW = square.getAdjacentSquare(IsoDirections.W);
                     IsoGridSquare squareE = square.getAdjacentSquare(IsoDirections.E);
                     if ((!FMODAmbientWallLevelData.isOutside(squareN) || !FMODAmbientWallLevelData.passesSoundNorth(square, true))
                        && (!FMODAmbientWallLevelData.isOutside(squareS) || !FMODAmbientWallLevelData.passesSoundNorth(squareS, true))
                        && (!FMODAmbientWallLevelData.isOutside(squareW) || !FMODAmbientWallLevelData.passesSoundWest(square, true))
                        && (!FMODAmbientWallLevelData.isOutside(squareE) || !FMODAmbientWallLevelData.passesSoundWest(squareE, true))) {
                        LineDrawer.addRect(square.x + 0.05F, square.y + 0.05F, square.z, 0.9F, 0.9F, 1.0F, 1.0F, 1.0F);
                     } else {
                        LineDrawer.addRect(square.x + 0.05F, square.y + 0.05F, square.z, 0.9F, 0.9F, 0.0F, 1.0F, 0.0F);
                     }
                  }
               }
            }
         }
      }
   }

   float calculateInsideFraction(int playerIndex, IsoGridSquare playerSquare) {
      if (playerSquare != null && !FMODAmbientWallLevelData.isOutside(playerSquare)) {
         floodFill.reset();
         floodFill.calculate(playerIndex, playerSquare);
         int numOutsideAdjacentSquares = 0;
         int numOutsideExposedSquares = 0;

         for (int i = 0; i < floodFill.choices.size(); i++) {
            IsoGridSquare square = floodFill.choices.get(i);
            if (floodFill.outsideAdjacent.getValue(floodFill.gridX(square.x), floodFill.gridY(square.y))) {
               numOutsideAdjacentSquares++;
               IsoGridSquare squareN = square.getAdjacentSquare(IsoDirections.N);
               IsoGridSquare squareS = square.getAdjacentSquare(IsoDirections.S);
               IsoGridSquare squareW = square.getAdjacentSquare(IsoDirections.W);
               IsoGridSquare squareE = square.getAdjacentSquare(IsoDirections.E);
               if (FMODAmbientWallLevelData.isOutside(squareN) && FMODAmbientWallLevelData.passesSoundNorth(square, false)
                  || FMODAmbientWallLevelData.isOutside(squareS) && FMODAmbientWallLevelData.passesSoundNorth(squareS, false)
                  || FMODAmbientWallLevelData.isOutside(squareW) && FMODAmbientWallLevelData.passesSoundWest(square, false)
                  || FMODAmbientWallLevelData.isOutside(squareE) && FMODAmbientWallLevelData.passesSoundWest(squareE, false)) {
                  numOutsideExposedSquares++;
               }
            }
         }

         return numOutsideAdjacentSquares == 0 ? 1.0F : 1.0F - (float)numOutsideExposedSquares / numOutsideAdjacentSquares;
      } else {
         return 0.0F;
      }
   }

   public static void calculateFloodFill() {
      if (AmbientStreamManager.instance.isParameterInsideTrue()
         && FMODParameterUtils.getFirstListener() instanceof IsoPlayer player
         && player.getCurrentSquare() instanceof IsoGridSquare square) {
         floodFill.calculate(player.getIndex(), square);
      } else {
         floodFill.reset();
      }
   }

   public static boolean isAdjacentToReachableSquare(IsoGridSquare square, boolean north) {
      int x = square.getX();
      int y = square.getY();
      return floodFill.isOutsideAdjacent(x, y) ? true : floodFill.isOutsideAdjacent(north ? x : x - 1, north ? y - 1 : y);
   }

   private static final class FloodFill {
      private IsoChunkMap chunkMap;
      private IsoGridSquare start;
      private static final int FLOOD_SIZE = 16;
      private final BooleanGrid visited = new BooleanGrid(16, 16);
      private final BooleanGrid outsideAdjacent = new BooleanGrid(16, 16);
      private final ArrayDeque<IsoGridSquare> stack = new ArrayDeque<>();
      private final ArrayList<IsoGridSquare> choices = new ArrayList<>(256);
      private final byte[] pzoptFacts = pzopt.LoopAb.L37 ? new byte[256] : null; // pzopt: loops=L37, what is known of each square of the 16 x 16 grid during one fill
      private boolean pzoptKept; // pzopt: loops=L37, what is known of each square of the 16 x 16 grid during one fill

      public void calculate(int playerIndex, IsoGridSquare sq) {
         IsoCell cell = IsoWorld.instance.currentCell;
         this.chunkMap = cell.getChunkMap(playerIndex);
         this.start = sq;
         this.pzoptKept = pzopt.LoopAb.on(pzopt.LoopAb.I_L37); // pzopt: loops=L37
         if (this.pzoptKept) java.util.Arrays.fill(this.pzoptFacts, (byte)0); // pzopt: loops=L37
         this.push(this.start.getX(), this.start.getY());

         while ((sq = this.pop()) != null) {
            int x = sq.getX();
            int y1 = sq.getY();

            while (this.shouldVisit(x, y1, x, y1 - 1, IsoDirections.N)) {
               y1--;
            }

            boolean spanLeft = false;
            boolean spanRight = false;

            do {
               this.visited.setValue(this.gridX(x), this.gridY(y1), true);
               IsoGridSquare sq2 = this.chunkMap.getGridSquare(x, y1, this.start.getZ());
               if (sq2 != null) {
                  this.choices.add(sq2);
               }

               if (!spanLeft && this.shouldVisit(x, y1, x - 1, y1, IsoDirections.W)) {
                  this.push(x - 1, y1);
                  spanLeft = true;
               } else if (spanLeft && !this.shouldVisit(x, y1, x - 1, y1, IsoDirections.W)) {
                  spanLeft = false;
               } else if (spanLeft && !this.shouldVisit(x - 1, y1, x - 1, y1 - 1, IsoDirections.N)) {
                  this.push(x - 1, y1);
               }

               if (!spanRight && this.shouldVisit(x, y1, x + 1, y1, IsoDirections.E)) {
                  this.push(x + 1, y1);
                  spanRight = true;
               } else if (spanRight && !this.shouldVisit(x, y1, x + 1, y1, IsoDirections.E)) {
                  spanRight = false;
               } else if (spanRight && !this.shouldVisit(x + 1, y1, x + 1, y1 - 1, IsoDirections.N)) {
                  this.push(x + 1, y1);
               }

               y1++;
            } while (this.shouldVisit(x, y1 - 1, x, y1, IsoDirections.S));
         }
      }

      /** pzopt: loops=L37, a square's facts, each asked once a fill: 1 asked, 2 no square, 4 outside, 8 / 16 north asked / passes, 32 / 64 west asked / passes. */
      private int pzoptFacts(int at, int x, int y) { // pzopt: loops=L37
         int facts = this.pzoptFacts[at]; // pzopt: loops=L37
         if (facts == 0) { // pzopt: loops=L37
            IsoGridSquare square = this.chunkMap.getGridSquare(x, y, this.start.getZ()); // pzopt: loops=L37
            facts = 1 | (square == null ? 2 : FMODAmbientWallLevelData.isOutside(square) ? 4 : 0); // pzopt: loops=L37
            this.pzoptFacts[at] = (byte)facts; // pzopt: loops=L37
         } // pzopt: loops=L37
         return facts; // pzopt: loops=L37
      } // pzopt: loops=L37

      /** pzopt: loops=L37, shouldVisit with the kept facts. */
      private boolean pzoptVisit(int x1, int y1, int x2, int y2, IsoDirections dir) { // pzopt: loops=L37
         int gx = this.gridX(x2), gy = this.gridY(y2); // pzopt: loops=L37
         if (((gx | gy) & ~15) != 0 || this.visited.getValue(gx, gy)) return false; // pzopt: loops=L37
         int facts = this.pzoptFacts(gy << 4 | gx, x2, y2); // pzopt: loops=L37
         if ((facts & 2) != 0) return false; // pzopt: loops=L37
         int fx = this.gridX(x1), fy = this.gridY(y1); // pzopt: loops=L37
         if ((facts & 4) != 0) { // pzopt: loops=L37
            this.outsideAdjacent.setValue(fx, fy, true); // pzopt: loops=L37
            return false; // pzopt: loops=L37
         } // pzopt: loops=L37
         boolean north = dir == IsoDirections.N || dir == IsoDirections.S; // pzopt: loops=L37
         if (dir == IsoDirections.N || dir == IsoDirections.W) { // pzopt: loops=L37
            x2 = x1; // pzopt: loops=L37
            y2 = y1; // pzopt: loops=L37
            gx = fx; // pzopt: loops=L37
            gy = fy; // pzopt: loops=L37
         } else if (dir != IsoDirections.S && dir != IsoDirections.E) { // pzopt: loops=L37
            throw new IllegalArgumentException("unhandled direction"); // pzopt: loops=L37
         } // pzopt: loops=L37
         int at = gy << 4 | gx; // pzopt: loops=L37
         facts = this.pzoptFacts(at, x2, y2); // pzopt: loops=L37
         int asked = north ? 8 : 32; // pzopt: loops=L37
         if ((facts & asked) == 0) { // pzopt: loops=L37
            IsoGridSquare square = this.chunkMap.getGridSquare(x2, y2, this.start.getZ()); // pzopt: loops=L37
            facts |= asked | ((north ? FMODAmbientWallLevelData.passesSoundNorth(square, false) : FMODAmbientWallLevelData.passesSoundWest(square, false)) ? asked << 1 : 0); // pzopt: loops=L37
            this.pzoptFacts[at] = (byte)facts; // pzopt: loops=L37
         } // pzopt: loops=L37
         return (facts & asked << 1) != 0; // pzopt: loops=L37
      } // pzopt: loops=L37

      boolean shouldVisit(int x1, int y1, int x2, int y2, IsoDirections dir) {
         if (this.pzoptKept) { // pzopt: loops=L37
            boolean visit = this.pzoptVisit(x1, y1, x2, y2, dir); // pzopt: loops=L37
            if (pzopt.LoopCheck.ON) { // pzopt: loops=L37
               this.pzoptKept = false; // pzopt: loops=L37
               pzopt.LoopCheck.count(pzopt.LoopAb.I_L37, visit == this.shouldVisit(x1, y1, x2, y2, dir)); // pzopt: loops=L37
               this.pzoptKept = true; // pzopt: loops=L37
            } // pzopt: loops=L37
            return visit; // pzopt: loops=L37
         } // pzopt: loops=L37
         if (this.gridX(x2) < 16 && this.gridX(x2) >= 0) {
            if (this.gridY(y2) < 16 && this.gridY(y2) >= 0) {
               if (this.visited.getValue(this.gridX(x2), this.gridY(y2))) {
                  return false;
               }

               IsoGridSquare square2 = this.chunkMap.getGridSquare(x2, y2, this.start.getZ());
               if (square2 == null) {
                  return false;
               }

               if (FMODAmbientWallLevelData.isOutside(square2)) {
                  this.outsideAdjacent.setValue(this.gridX(x1), this.gridY(y1), true);
                  return false;
               }

               IsoGridSquare square1 = this.chunkMap.getGridSquare(x1, y1, this.start.getZ());
               switch (dir) {
                  case N:
                     return FMODAmbientWallLevelData.passesSoundNorth(square1, false);
                  case S:
                     return FMODAmbientWallLevelData.passesSoundNorth(square2, false);
                  case W:
                     return FMODAmbientWallLevelData.passesSoundWest(square1, false);
                  case E:
                     return FMODAmbientWallLevelData.passesSoundWest(square2, false);
                  default:
                     throw new IllegalArgumentException("unhandled direction");
               }
            } else {
               return false;
            }
         } else {
            return false;
         }
      }

      void push(int x, int y) {
         IsoGridSquare sq = this.chunkMap.getGridSquare(x, y, this.start.getZ());
         if (sq != null) {
            this.stack.push(sq);
         }
      }

      IsoGridSquare pop() {
         return this.stack.isEmpty() ? null : this.stack.pop();
      }

      int gridX(int x) {
         return x - (this.start.getX() - 8);
      }

      int gridY(int y) {
         return y - (this.start.getY() - 8);
      }

      boolean isOutsideAdjacent(int x, int y) {
         return this.outsideAdjacent.getValue(this.gridX(x), this.gridY(y));
      }

      public void reset() {
         this.choices.clear();
         this.stack.clear();
         this.visited.clear();
         this.outsideAdjacent.clear();
      }
   }
}
