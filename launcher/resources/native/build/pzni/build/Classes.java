package pzni.build;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.stream.Stream;
import java.util.zip.*;

/** Files by their name in a jar, and jars made of them. */
final class Classes {
   private Classes() { }

   /** Writes changed methods; the classes their stack maps name are looked up as files on the class path, never loaded. */
   static final java.lang.classfile.ClassFile WRITER = java.lang.classfile.ClassFile.of(java.lang.classfile.ClassFile.ClassHierarchyResolverOption.of(
      java.lang.classfile.ClassHierarchyResolver.ofResourceParsing(Classes.class.getClassLoader()).orElse(java.lang.classfile.ClassHierarchyResolver.defaultResolver())));

   static Path path(Properties p, String k) { return Path.of(p.getProperty(k)); }

   static Properties read(Path f) throws IOException {
      Properties p = new Properties();
      try (var r = Files.newBufferedReader(f)) { p.load(r); }
      return p;
   }

   /** Every file under [dir], as [prefix]<its path>. */
   static void folder(Map<String, byte[]> to, Path dir, String prefix) throws IOException {
      if (!Files.isDirectory(dir)) return;
      try (Stream<Path> s = Files.walk(dir)) {
         for (Path f : (Iterable<Path>) s::iterator)
            if (Files.isRegularFile(f)) to.put(prefix + dir.relativize(f).toString().replace('\\', '/'), Files.readAllBytes(f));
      }
   }

   static void put(ZipOutputStream z, String name, byte[] b) throws IOException {
      ZipEntry e = new ZipEntry(name);
      CRC32 crc = new CRC32();
      crc.update(b);
      e.setMethod(ZipEntry.STORED); e.setSize(b.length); e.setCrc(crc.getValue()); e.setTime(315532800000L);
      z.putNextEntry(e); z.write(b); z.closeEntry();
   }

   static byte[] of(ZipFile z, ZipEntry e) throws IOException {
      try (var in = z.getInputStream(e)) { return in.readAllBytes(); }
   }

   /** The mods of the build: mod.0.jar, mod.0.pkg, mod.0.id, ... */
   record Mod(String id, String pkg, Path jar) { }

   static List<Mod> mods(Properties p) {
      List<Mod> l = new ArrayList<>();
      for (int i = 0; p.getProperty("mod." + i + ".jar") != null; i++)
         l.add(new Mod(p.getProperty("mod." + i + ".id"), p.getProperty("mod." + i + ".pkg"), Path.of(p.getProperty("mod." + i + ".jar"))));
      return l;
   }
}
