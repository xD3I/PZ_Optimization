package pzopt;

import java.util.ArrayList;
import java.util.function.UnaryOperator;
import zombie.iso.IsoGridSquare;

/**
 * loops=G3: a room's list of squares (zombie.iso.areas.IsoRoom) that knows its members without a search. Every square the room
 * adds carries the list's mark and its place; while the marked squares are as many as the list is long and nobody else changed
 * the list, a square without the mark is not in it. The list is public and Lua can reach it: a change that did not come from the
 * room shows in modCount (or in set / replaceAll), and from then on the list is searched as the game does, until it is emptied.
 * A plain ArrayList to everyone else; Kahlua finds the methods of the superclass.
 */
public final class RoomSquares extends ArrayList<IsoGridSquare> {
   private RoomMark mark = new RoomMark();
   private int known;
   private boolean foreign;

   private boolean complete() {
      if (this.modCount != this.known) {
         this.foreign = true;
      }
      return !this.foreign && this.mark.count == this.size();
   }

   /** contains(). */
   public boolean has(IsoGridSquare sq) {
      boolean has = sq != null && sq.pzoptRoomMark == this.mark ? this.place(sq) >= 0 || this.contains(sq) : !this.complete() && this.contains(sq);
      if (LoopCheck.ON) {
         LoopCheck.count(LoopAb.I_G3, has == this.contains(sq));
      }
      return has;
   }

   /** The place of a marked square, searched from where it was added downwards (removals only move it down), or -1. */
   private int place(IsoGridSquare sq) {
      for (int i = Math.min(sq.pzoptRoomAt, this.size() - 1); i >= 0; i--) {
         if (this.get(i) == sq) {
            return i;
         }
      }
      return -1;
   }

   /** add() of a square that is not in the list. */
   public void enter(IsoGridSquare sq) {
      this.complete();
      this.add(sq);
      this.known = this.modCount;
      if (sq != null) {
         if (sq.pzoptRoomMark != null) {
            sq.pzoptRoomMark.count--; // the other list is no longer complete and is searched from then on
         }
         sq.pzoptRoomMark = this.mark;
         sq.pzoptRoomAt = this.size() - 1;
         this.mark.count++;
      }
   }

   /** remove(Object); {@code search}: the game's form answers in this half of an alternating run. */
   public void leave(IsoGridSquare sq, boolean search) {
      if (sq == null || sq.pzoptRoomMark != this.mark) {
         // Not one of ours: the game's remove alone. This is also the second goodbye of every square, from IsoChunk.resetForStore on the
         // reuse thread or the streamer, while the game thread may use this list: nothing of the list's own notes is read or written then.
         this.remove(sq); // finds one only in a list that is searched anyway; modCount then tells it from the room's own changes
         return;
      }
      this.complete();
      int at = this.place(sq);
      if (LoopCheck.ON && at >= 0) {
         LoopCheck.count(LoopAb.I_G3, at == this.indexOf(sq));
      }
      if (at < 0 || search) {
         this.remove(sq);
      } else {
         this.remove(at);
      }
      this.known = this.modCount;
      if (at >= 0) {
         sq.pzoptRoomMark = null;
         this.mark.count--;
      }
   }

   /** The room emptied the list: the old marks mean nothing any more. */
   public void emptied() {
      this.mark = new RoomMark();
      this.known = this.modCount;
      this.foreign = false;
   }

   @Override
   public IsoGridSquare set(int index, IsoGridSquare sq) {
      this.foreign = true;
      return super.set(index, sq);
   }

   @Override
   public void replaceAll(UnaryOperator<IsoGridSquare> operator) {
      this.foreign = true;
      super.replaceAll(operator);
   }
}
