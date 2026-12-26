package net.bytebuddy.dynamic;

/** Classes ByteBuddy changed call this once when they start, for what it kept back for them. Nothing was (Bake says so if it was), and with this in its place ByteBuddy stays out of the image. */
public final class Nexus {
   private Nexus() { }

   public static void initialize(Class<?> c, int id) { }
}
