package pzpatch;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.regex.*;
import java.util.zip.*;

/** Pack GAME_JAR MERGED REVISION PZOPT_DIR: PZOPT_DIR/pzopt.patch and PZOPT_DIR/overrides/ (only the classes the jar does not have). The format: src/agent/pzoptagent/Patches.java. */
public final class Pack {
   private static final Pattern BRANCH = Pattern.compile("pzoptBr(\\d+)[pkc]?_.+");

   public static void main(String[] a) throws Exception {
      Path mer = Path.of(a[1]), out = Path.of(a[3]);
      ByteArrayOutputStream head = new ByteArrayOutputStream(), body = new ByteArrayOutputStream();
      DataOutputStream h = new DataOutputStream(head);
      int patched = 0, added = 0; long result = 0;
      try (ZipFile jar = new ZipFile(a[0]); var w = Files.walk(mer)) {
         List<Path> files = w.filter(p -> p.toString().endsWith(".class")).sorted(Comparator.comparing(Path::toString)).toList();
         h.writeUTF(a[2]); h.writeInt(files.size());
         for (Path f : files) {
            String n = mer.relativize(f).toString().replace('\\', '/'); n = n.substring(0, n.length() - 6);
            byte[] r = Files.readAllBytes(f), s = null, d = new byte[0];
            ZipEntry z = jar.getEntry(n + ".class");
            if (z == null) { Path t = out.resolve("overrides").resolve(n + ".class"); Files.createDirectories(t.getParent()); Files.write(t, r); added++; }
            else {
               s = jar.getInputStream(z).readAllBytes(); d = Delta.write(Delta.ops(s, r), r); patched++; result += r.length;
            }
            TreeSet<Integer> ids = new TreeSet<>();
            for (var m : java.lang.classfile.ClassFile.of().parse(r).methods()) { Matcher x = BRANCH.matcher(m.methodName().stringValue()); if (x.matches()) ids.add(Integer.parseInt(x.group(1))); }
            h.writeUTF(n); h.writeBoolean(z == null); h.writeInt(s == null ? 0 : s.length); h.writeInt(s == null ? 0 : crc(s)); h.writeInt(r.length); h.writeInt(crc(r)); h.writeInt(d.length);
            h.writeUTF(String.join(",", ids.stream().map(String::valueOf).toList()));
            body.write(d);
         }
      }
      body.writeTo(head);
      byte[] raw = head.toByteArray(), buf = new byte[raw.length + 1024];
      Deflater df = new Deflater(9); df.setInput(raw); df.finish(); int k = df.deflate(buf); if (!df.finished()) throw new IOException("deflate");
      Files.createDirectories(out);
      try (DataOutputStream o = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(out.resolve("pzopt.patch"))))) { o.writeInt(0x505A5054); o.writeInt(1); o.writeInt(raw.length); o.writeInt(crc(raw)); o.write(buf, 0, k); }
      System.out.printf("pzopt.patch: %d classes of the game patched, %,d KB for %,d KB of classes; %d classes of our own%n", patched, (k + 16) / 1024, result / 1024, added);
   }
   static int crc(byte[] b) { CRC32 c = new CRC32(); c.update(b); return (int)c.getValue(); }
}
