package pzopt;

import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.nio.file.FileVisitOption;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;

/**
 * fileListFast: the game's file list (zombie.ZomboidFileSystem) without a question to the system per file.
 *
 * The game lists a folder by name and then asks for every entry "is this a folder?", up to three times over: 144,000
 * questions for the 49,300 entries of media/, one after the other on the game thread at every start (Windows 11, NTFS, Defender on: 2.8 s;
 * docs/findings-windows-file-list-2026-12-31.md). A folder's listing on Windows says it with each name.
 *
 * {@link #list} gives the same entries in the same order as File.list / File.listFiles, as {@link Entry} files that know what
 * they are. Links and junctions are plain files, which ask as before. An instance remembers which paths of the game's load list
 * were ordinary files, so that their relative name is cut from the path ({@link #relative}). Whatever is unusual (a path outside
 * the root, a name that is not plain ASCII, a folder) goes to the game's own code: null means "ask the game".
 */
public final class FileList {
   /** The paths of the load list that are ordinary files, by index. */
   private final BitSet files = new BitSet();
   private URI root;
   private String rootPath;

   public static boolean enabled() {
      return Config.FILE_LIST_FAST && Overrides.enabled();
   }

   /** A file whose kind came with the folder's listing. */
   static final class Entry extends File {
      private static final long serialVersionUID = 1L;
      private final transient boolean folder;

      Entry(String path, boolean folder) {
         super(path);
         this.folder = folder;
      }

      @Override
      public boolean isDirectory() {
         return folder;
      }

      @Override
      public boolean isFile() {
         return !folder;
      }
   }

   /** What folder.listFiles() gives, or null: ask the game's way (switched off, no such folder, no right to read it). */
   public static File[] list(File folder) {
      return enabled() ? read(folder) : null;
   }

   static File[] read(File folder) {
      List<File> out = new ArrayList<>();
      boolean[] failed = new boolean[1];
      try {
         Path top = folder.toPath();
         // depth 1: every entry comes to visitFile with the attributes the listing carried, folders too
         Files.walkFileTree(top, EnumSet.noneOf(FileVisitOption.class), 1, new SimpleFileVisitor<Path>() {
            @Override
            public FileVisitResult visitFile(Path p, BasicFileAttributes a) {
               if (p.equals(top)) { // a link to a folder, or no folder at all
                  failed[0] = true;
                  return FileVisitResult.TERMINATE;
               }
               String name = p.getFileName().toString();
               boolean plain = a.isDirectory() != a.isRegularFile() && !a.isSymbolicLink() && !a.isOther();
               String path = new File(folder, name).getPath();
               out.add(plain ? new Entry(path, a.isDirectory()) : new File(path));
               return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFileFailed(Path p, IOException e) {
               failed[0] = true;
               return FileVisitResult.TERMINATE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path p, IOException e) {
               failed[0] |= e != null;
               return FileVisitResult.CONTINUE;
            }
         });
      } catch (IOException | RuntimeException e) {
         return null;
      }
      return failed[0] ? null : out.toArray(new File[0]);
   }

   /** devFileListDump: every known file with where it is, and what the game's own walks find, sorted. */
   public static void dump() {
      if (!Config.DEV_FILE_LIST_DUMP) {
         return;
      }
      zombie.ZomboidFileSystem fs = zombie.ZomboidFileSystem.instance;
      List<String> out = new ArrayList<>();
      for (java.util.Map.Entry<String, String> e : fs.activeFileMap.entrySet()) {
         out.add("map " + e.getKey() + " = " + e.getValue());
      }
      java.util.Collections.sort(out);
      for (String s : new String[]{"media/lua", "media/scripts", "media/maps", "media/ui"}) {
         for (String f : fs.resolveAllFiles(s, f -> true, true)) {
            out.add("file " + f);
         }
         for (String f : fs.resolveAllDirectories(s, f -> true, true)) {
            out.add("folder " + f);
         }
      }
      Path to = Path.of(fs.getCacheDir(), "pzopt-files.out");
      try {
         Files.write(to, out);
         Log.info("file list: " + out.size() + " lines in " + to + ", fileListFast=" + enabled());
      } catch (IOException e) {
         Log.warn("file list: " + e);
      }
   }

   /** The game put this file's path into its load list at index. The list is emptied between uses: index 0 starts a new one. */
   public void added(int index, File file, String path) {
      if (index == 0) {
         files.clear();
      }
      // the game's replace("./", "") changes a path with a folder that ends in a dot: such a path is not this file's any more
      files.set(index, file instanceof Entry e && !e.folder && path.length() == file.getPath().length());
   }

   /** Is path n of the load list an ordinary file, as its folder's listing said? */
   public boolean isFile(int n) {
      return files.get(n);
   }

   /** ZomboidFileSystem.getRelativeFile(root, path) for path n of the load list, or null: ask the game. */
   public String relative(URI root, int n, String path) {
      if (!files.get(n)) {
         return null;
      }
      if (root != this.root) {
         this.root = root;
         String p = root.getPath();
         rootPath = p != null && p.endsWith("/") && !p.contains("/.") ? p : null;
      }
      return rootPath == null ? null : cut(rootPath, path);
   }

   /** The lower-case rest of path (with /) after rootPath (lower case, with / at both ends), or null when it is not plainly below it. */
   static String cut(String rootPath, String path) {
      int from = rootPath.charAt(0) == '/' && path.charAt(0) != '/' ? rootPath.length() - 1 : rootPath.length(); // "/c:/pz/" and "C:/pz/..."
      if (path.length() <= from) {
         return null;
      }
      for (int i = from; i < path.length(); i++) {
         char c = path.charAt(i);
         if (c < ' ' || c > '~' || c == '%' || c == '\\' || c == '/' && i + 1 < path.length() && path.charAt(i + 1) == '.') {
            return null;
         }
      }
      String head = path.substring(0, from).toLowerCase(Locale.ENGLISH);
      return rootPath.length() - head.length() <= 1 && rootPath.endsWith(head) ? path.substring(from).toLowerCase(Locale.ENGLISH) : null;
   }
}
