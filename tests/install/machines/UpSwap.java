package pzopt;

import java.nio.file.Path;

/** The installed build's own updater on a zip on disk: UpSwap ZIP GAME REVISION (its download from GitHub is the only part left out). */
public class UpSwap {
   public static void main(String[] a) throws Exception {
      System.out.println("wrote " + Updater.swap(Path.of(a[0]), Path.of(a[1]), a[2]).size() + " files");
      System.exit(0);
   }
}
