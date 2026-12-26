package rig;

/** Loads one copy of the library for the class loader this class was defined by. */
public final class Loader {
   public static void load(String lib) {
      // the JNI functions bind through the loader that loaded the library: this one's, as LightingJNI beside it
      System.load(lib);
   }
}
