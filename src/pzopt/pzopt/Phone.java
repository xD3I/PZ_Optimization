package pzopt;

/**
 * Android through Zomdroid (it sets {@code zomdroid.renderer} for the game). Everything asked here is false on a PC.
 * <ul>
 * <li>GPU timer queries stay off: the Turnip driver it ships waits for the GPU when it is asked whether a timer is ready (a wait of
 * 0 ms on KGSL lasts until the GPU is done), so the overlay's GPU load cost a fifth of the frame rate (drive, 96 against 120 fps).</li>
 * <li>{@code reflexSleep} stays off: the sleep did not shorten the queue it measures there and grew to 16-29 ms a frame.</li>
 * </ul>
 */
public final class Phone {
   public static final boolean ZOMDROID = System.getProperty("zomdroid.renderer") != null;

   private Phone() {
   }
}
