package pzopt;

import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** pzopt.FileList gives the list ZomboidFileSystem makes by asking for every file: same entries, order, kinds and relative names. */
public final class FileListTest {
   private static final boolean WINDOWS = System.getProperty("os.name", "").startsWith("Win");
   private static int fast;
   private static int asked;

   public static void main(String[] args) throws Exception {
      Path tmp = Files.createTempDirectory("file-list").toRealPath();
      Path root = tmp.resolve("Game Folder (é)");
      for (String s : new String[]{"media/a.txt", "media/Upper/CASE.TXT", "media/maps/Town, KY/objects.lua", "media/maps/Town, KY/sub/x.bin", "media/lua/client/b.LUA",
         "media/100%.txt", "media/#x &+=[]{}~'.txt", "media/ünï/ß.txt", "media/日本/語.txt", "media/two  spaces/ lead.txt", "media/.hidden", "media/İ.txt", "media/a..b", "media/..x/y"}) {
         Path p = root.resolve(s);
         Files.createDirectories(p.getParent());
         Files.writeString(p, s);
      }
      Files.createDirectories(root.resolve("media/empty"));
      if (!WINDOWS) {
         Files.createDirectories(root.resolve("media/dot."));
         Files.writeString(root.resolve("media/dot./in.txt"), "x");
         Files.writeString(root.resolve("media/back\\slash"), "x");
      }
      Path outside = Files.createDirectories(tmp.resolve("outside"));
      Files.writeString(outside.resolve("Linked.txt"), "x");
      boolean linked = link(root.resolve("media/joined"), outside);
      if (linked) {
         File[] l = FileList.read(root.resolve("media").toFile());
         for (File f : l) {
            Check.check(!f.getName().equals("joined") || f.getClass() == File.class, "a link asks as before");
         }
      }
      compare(root.toFile(), new File(root.toFile(), "media"));
      Check.check(fast >= 8, "the usual names go the short way: " + fast);
      Check.check(asked >= 5, "the unusual ones ask the game: " + asked);
      Check.check(FileList.read(new File(tmp.toFile(), "not there")) == null, "no such folder: the game's way");
      Check.check(FileList.read(root.resolve("media/a.txt").toFile()) == null, "a file is no folder: the game's way");
      Check.check(FileList.cut("/c:/pz/game/", "C:/PZ/Game/media/A.txt").equals("media/a.txt"), "a drive");
      Check.check(FileList.cut("/c:/pz/game/", "C:/pz/game2/media/a.txt") == null, "another folder that begins the same");
      Check.check(FileList.cut("/c:/pz/game/", "D:/pz/game/media/a.txt") == null, "another drive");
      Check.check(FileList.cut("/home/x/", "/home/X/Media/a").equals("media/a"), "no drive");
      Check.check(FileList.cut("/c:/pz/", "C:/pz/a/../b") == null && FileList.cut("/c:/pz/", "C:/pz/a%b") == null, "dots and percent signs ask the game");

      String pz = System.getenv("PZ_DIR");
      File game = pz == null ? null : new File(pz).getCanonicalFile();
      if (game != null && new File(game, "media").isDirectory()) {
         fast = asked = 0;
         compare(game, new File(game, "media"));
         Check.check(!WINDOWS || fast > 10 * asked, "the game's files go the short way: " + fast + " / " + asked);
         System.out.println("the game's media folder: " + fast + " short, " + asked + " asked");
      }
      System.out.println("FileListTest OK" + (linked ? "" : " (no link could be made)"));
   }

   private static boolean link(Path at, Path to) throws Exception {
      if (WINDOWS) {
         return new ProcessBuilder("cmd", "/c", "mklink", "/J", at.toString(), to.toString()).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start().waitFor() == 0;
      }
      try {
         Files.createSymbolicLink(at, to);
         return true;
      } catch (IOException | UnsupportedOperationException e) {
         return false;
      }
   }

   private static void compare(File root, File media) {
      URI base = new File(root.getPath().toLowerCase(Locale.ENGLISH)).toURI();
      List<String> stock = new ArrayList<>();
      stockSearch(media, stock);
      List<String> ours = new ArrayList<>();
      FileList l = new FileList();
      search(media, ours, l);
      Check.check(stock.equals(ours), "the same paths in the same order: " + stock.size() + " / " + ours.size());
      for (int n = 0; n < stock.size(); n++) {
         String path = stock.get(n);
         if (l.isFile(n)) {
            Check.check(new File(path).isFile() && !new File(path).isDirectory(), "a file: " + path);
         }
         String rel = l.relative(base, n, path);
         if (rel == null) {
            asked++;
         } else {
            fast++;
            Check.check(rel.equals(stockRelative(base, path)), "relative name of " + path + ": " + rel + " / " + stockRelative(base, path));
         }
      }
      stockWalk(media, 0);
   }

   private static void stockWalk(File folder, int depth) {
      File[] a = folder.listFiles();
      File[] b = FileList.read(folder);
      Check.check(a != null && b != null && a.length == b.length, "entries of " + folder);
      for (int i = 0; i < a.length; i++) {
         Check.check(a[i].equals(b[i]) && a[i].getName().equals(b[i].getName()) && a[i].getAbsolutePath().equals(b[i].getAbsolutePath()), "entry " + a[i]);
         Check.check(a[i].isDirectory() == b[i].isDirectory() && a[i].isFile() == b[i].isFile(), "kind of " + a[i]);
         if (a[i].isDirectory() && depth < 12) {
            stockWalk(a[i], depth + 1);
         }
      }
   }

   private static String shown(File f) {
      return f.getAbsolutePath().replace("\\", "/").replace("./", "");
   }

   private static void stockSearch(File f, List<String> out) {
      if (f.isDirectory()) {
         if (shown(f).contains("media/maps/")) {
            out.add(shown(f));
         }
         for (String s : f.list()) {
            stockSearch(new File(f.getAbsolutePath() + File.separator + s), out);
         }
      } else {
         out.add(shown(f));
      }
   }

   private static void search(File f, List<String> out, FileList l) {
      if (f.isDirectory()) {
         if (shown(f).contains("media/maps/")) {
            out.add(shown(f));
            l.added(out.size() - 1, f, shown(f));
         }
         for (File c : FileList.read(f)) {
            search(c, out, l);
         }
      } else {
         out.add(shown(f));
         l.added(out.size() - 1, f, shown(f));
      }
   }

   private static String stockRelative(URI root, String path) {
      URI uri = new File(new File(path).getAbsolutePath().toLowerCase(Locale.ENGLISH)).toURI();
      URI rel = root.relativize(uri);
      if (rel.equals(uri)) {
         return path;
      }
      return path.endsWith("/") && !rel.getPath().endsWith("/") ? rel.getPath() + "/" : rel.getPath();
   }
}
