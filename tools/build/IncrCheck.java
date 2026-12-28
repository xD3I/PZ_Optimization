import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * PzBuild's incremental compile against a full javac of the same sources: the verdict (compiles or not) and every class file must be equal.
 * tools/build/check.sh starts it.
 *
 *   history REPO JAR WORK FROM..TO [max]   every commit of the range that changes the sources, oldest first, each compiled from the one before it;
 *                                          the tests of each commit too, against its classes
 *   edits   REPO JAR WORK COUNT SEED       made-up edits, each on top of the last one that compiled
 */
public class IncrCheck {
    static Path repo, jar, work;
    static String jarSha;
    static int bad, runs, fullRuns, errors;

    static String git(String... a) throws Exception {
        List<String> l = new ArrayList<>(List.of("git", "-C", repo.toString()));
        l.addAll(Arrays.asList(a));
        Process p = new ProcessBuilder(l).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        String s = new String(p.getInputStream().readAllBytes());
        p.waitFor();
        return s;
    }

    static TreeMap<String, byte[]> at(String commit, String... dirs) throws Exception {
        List<String> l = new ArrayList<>(List.of("git", "-C", repo.toString(), "archive", "--format=zip", "-0", commit, "--"));
        l.addAll(Arrays.asList(dirs));
        Path z = work.resolve("src.zip");
        Files.deleteIfExists(z);
        new ProcessBuilder(l).redirectOutput(z.toFile()).redirectError(ProcessBuilder.Redirect.DISCARD).start().waitFor();
        TreeMap<String, byte[]> m = new TreeMap<>();
        try (var f = new java.util.zip.ZipFile(z.toFile())) {
            for (var it = f.entries(); it.hasMoreElements(); ) {
                var e = it.nextElement();
                if (e.getName().endsWith(".java")) m.put(e.getName(), f.getInputStream(e).readAllBytes());
            }
        }
        return m;
    }

    static PzBuild.Compile compile(String name, TreeMap<String, byte[]> src, Map<String, byte[]> outside) {
        PzBuild.Compile c = new PzBuild.Compile();
        c.name = name;
        c.root = work;
        c.jar = jar;
        c.jarSha = jarSha;
        c.options = name.equals("tests") ? List.of("--release", "25", "-nowarn") : List.of("--release", "25", "-nowarn", "-Xlint:-options", "-parameters", "-g");
        c.src = src;
        c.outside = outside;
        return c;
    }

    /** The full compile's classes, null when it fails. */
    static TreeMap<String, byte[]> check(String what, String name, TreeMap<String, byte[]> src, Map<String, byte[]> outside) throws Exception {
        PzBuild.Compile c = compile(name, src, outside);
        var err = System.err;
        System.setErr(new java.io.PrintStream(java.io.OutputStream.nullOutputStream()));
        Map<String, byte[]> got = null;
        long t0 = System.nanoTime(), t1, t2;
        boolean[] ok = new boolean[1];
        PzBuild.Files2 ref;
        try {
            try { got = c.run().classes; } catch (PzBuild.Fail e) { }
            t1 = System.nanoTime();
            ref = compile(name, src, outside).javac(src.keySet(), List.of(outside), ok);
            t2 = System.nanoTime();
        } finally {
            System.setErr(err);
        }
        runs++;
        if (c.how.startsWith("all ") || got == null) fullRuns++;
        if (!ok[0]) errors++;
        String verdict;
        if (ok[0] != (got != null)) {
            verdict = "DIFFERENT VERDICT: full " + ok[0] + ", incremental " + (got != null);
        } else if (!ok[0]) {
            verdict = "both fail";
        } else {
            TreeSet<String> diff = new TreeSet<>(got.keySet());
            diff.addAll(ref.out.keySet());
            Map<String, byte[]> g = got;
            diff.removeIf(k -> Arrays.equals(g.get(k), ref.out.get(k)));
            verdict = diff.isEmpty() ? "same " + got.size() : "DIFFERENT CLASSES " + diff.size() + ": " + diff.stream().limit(5).toList();
        }
        if (verdict.startsWith("DIFFERENT")) bad++;
        System.out.printf("%-10s %5.1f s / %4.1f s  %s | %s | %s%n", name, (t1 - t0) / 1e9, (t2 - t1) / 1e9, verdict, c.how, what);
        return ok[0] ? new TreeMap<>(ref.out) : null;
    }

    static final String[] MAIN = {"src/overrides", "src/shims", "src/pzopt", "src/vendor"};

    static void history(String range, int max) throws Exception {
        List<String> commits = new ArrayList<>(git("log", "--reverse", "--first-parent", "--format=%H %s", range, "--", "src", "tests").lines().toList());
        if (commits.size() > max) commits = commits.subList(commits.size() - max, commits.size());
        for (String c : commits) {
            String h = c.substring(0, 40), what = c.substring(0, 8) + c.substring(40, Math.min(c.length(), 90));
            TreeMap<String, byte[]> classes = check(what, "main", at(h, MAIN), Map.of());
            if (classes != null) check(what, "tests", at(h, "tests"), classes);
        }
    }

    static final Pattern FIELD = Pattern.compile("(?m)^( {3,8}|\\t)((?:public |private |protected |static |final |volatile )*)(int|long|float|double|boolean) (\\w+)( = [^;\\n]+)?;");
    static final Pattern METHOD = Pattern.compile("(?m)^( {3,8}|\\t)((?:public |private |protected |static |final |synchronized )*)(void|int|long|float|double|boolean|[A-Z]\\w*) (\\w+)\\(([^()\\n]*)\\)( throws [\\w, ]+)? \\{");
    static final Pattern TYPE = Pattern.compile("(?m)^((?:public |abstract |final )*)(class|interface|enum) (\\w+)[^{\\n]*\\{");

    static String pick(Random r, Pattern p, String t, int group) {
        List<String> l = new ArrayList<>();
        for (Matcher m = p.matcher(t); m.find(); ) l.add(m.group(group));
        return l.isEmpty() ? null : l.get(r.nextInt(l.size()));
    }

    static void edits(int count, long seed) throws Exception {
        TreeMap<String, byte[]> src = at("HEAD", MAIN);
        if (check("HEAD", "main", src, Map.of()) == null) throw new IllegalStateException("HEAD does not compile");
        List<String> files = new ArrayList<>(src.keySet());
        files.removeIf(f -> f.contains("/vendor/"));
        Random r = new Random(seed);
        String[] kinds = {"body", "constant", "newField", "newPrivateField", "newMethod", "overload", "privateOverload", "removeMethod", "removeField", "widenReturn", "access", "abstract", "final",
            "newClass", "nested", "removeFile", "enumConstant", "throws", "generic", "twoFiles", "hideField"};
        for (int i = 0; i < count; i++) {
            String kind = kinds[i % kinds.length];
            TreeMap<String, byte[]> now = new TreeMap<>(src);
            String file = null, note = null;
            for (int tries = 0; note == null && tries < 400; tries++) {
                file = files.get(r.nextInt(files.size()));
                if (!now.containsKey(file)) continue;
                String t = new String(now.get(file)), other = new String(now.getOrDefault(files.get(r.nextInt(files.size())), new byte[0]));
                Matcher type = TYPE.matcher(t);
                if (!type.find()) continue;
                int top = type.end();
                String cls = type.group(3), u = null;
                boolean itf = type.group(2).equals("interface"), en = type.group(2).equals("enum");
                if (en != kind.equals("enumConstant") || itf && !kind.equals("abstract")) continue;
                List<java.util.regex.MatchResult> fields = FIELD.matcher(t).results().toList(), methods = METHOD.matcher(t).results().toList();
                java.util.regex.MatchResult f = fields.isEmpty() ? null : fields.get(r.nextInt(fields.size())), m = methods.isEmpty() ? null : methods.get(r.nextInt(methods.size()));
                String fname = pick(r, FIELD, other, 4), mname = pick(r, METHOD, other, 4);
                switch (kind) {
                    case "body", "twoFiles" -> { if (m != null) { u = t.substring(0, m.end()) + " if (System.nanoTime() == " + i + "L) { System.gc(); }" + t.substring(m.end()); note = "in " + m.group(4); } }
                    case "constant" -> { if (f != null && f.group(2).contains("static final") && f.group(5) != null && f.group(5).matches(" = \\d+[fL]?")) { u = t.substring(0, f.start(5)) + " = 7" + t.substring(f.end(5)); note = f.group(4); } }
                    case "newField" -> { if (fname != null) { u = t.substring(0, top) + " public static int " + fname + " = 3;" + t.substring(top); note = fname; } }
                    case "newPrivateField" -> { if (fname != null) { u = t.substring(0, top) + " private int " + fname + ";" + t.substring(top); note = fname; } }
                    case "newMethod" -> { if (mname != null) { u = t.substring(0, top) + " public int " + mname + "(Object[][] nb) { return 1; }" + t.substring(top); note = mname; } }
                    case "overload", "privateOverload" -> {
                        if (m != null && !m.group(5).isBlank() && !m.group(5).contains("<") && !m.group(5).contains("[")) {
                            String[] ps = m.group(5).split(",\\s*");
                            StringBuilder p = new StringBuilder();
                            for (int k = 0; k < ps.length; k++) {
                                String[] w = ps[k].replace("final ", "").trim().split("\\s+");
                                String ty = switch (w[0]) { case "int" -> "short"; case "float" -> "int"; case "double" -> "float"; case "boolean" -> "boolean"; case "long" -> "int"; default -> "Object"; };
                                p.append(k == 0 ? "" : ", ").append(ty).append(" p").append(k);
                            }
                            boolean st = m.group(2).contains("static");
                            String ret = m.group(3).length() == 1 ? "void" : m.group(3);
                            u = t.substring(0, top) + (kind.equals("overload") ? " public " : " private ") + (st ? "static " : "") + ret + " " + m.group(4) + "(" + p + ") { throw new IllegalStateException(); }" + t.substring(top);
                            note = m.group(4) + "(" + p + ")";
                        }
                    }
                    case "removeMethod" -> {
                        if (m != null) {
                            int d = 1, e = m.end();
                            while (d > 0 && e < t.length()) { char ch = t.charAt(e++); d += ch == '{' ? 1 : ch == '}' ? -1 : 0; }
                            u = t.substring(0, m.start()) + t.substring(e);
                            note = m.group(4);
                        }
                    }
                    case "removeField" -> { if (f != null) { u = t.substring(0, f.start()) + t.substring(f.end()); note = f.group(4); } }
                    case "widenReturn" -> { if (m != null && m.group(3).equals("int")) { u = t.substring(0, m.start(3)) + "long" + t.substring(m.end(3)); note = m.group(4); } }
                    case "access" -> { if (m != null && m.group(2).contains("private ")) { u = t.substring(0, m.start(2)) + m.group(2).replace("private ", "public ") + t.substring(m.end(2)); note = m.group(4); } }
                    case "abstract" -> { u = t.substring(0, top) + (itf ? " void nbAbstract();" : "") + t.substring(top); if (itf) note = "nbAbstract"; }
                    case "final" -> { if (m != null && m.group(2).contains("public ") && !m.group(2).contains("final")) { u = t.substring(0, m.start(2)) + "final " + t.substring(m.start(2)); note = m.group(4); } }
                    case "newClass" -> {
                        String dir = file.substring(0, file.lastIndexOf('/') + 1), n = pick(r, TYPE, other, 3);   // a class of the same name in another package: hides a same-package or * import
                        if (n != null && !now.containsKey(dir + n + ".java")) {
                            String pkg = Pattern.compile("(?m)^package [^;]+;").matcher(t).results().map(x -> x.group()).findFirst().orElse("");
                            now.put(dir + n + ".java", (pkg + "\npublic class " + n + " { public int nb; }\n").getBytes());
                            u = t; note = dir + n;
                        }
                    }
                    case "nested" -> { String n = pick(r, TYPE, other, 3); if (n != null) { u = t.substring(0, top) + " public static class " + n + " { }" + t.substring(top); note = n; } }
                    case "removeFile" -> { String ff = file; if (r.nextInt(3) == 0 || !t.contains("extends")) { now.remove(ff); u = ""; note = "removed"; } }
                    case "enumConstant" -> { Matcher k = Pattern.compile("(?m)^( +)([A-Z]\\w*)([,(])").matcher(t); if (k.find(top)) { u = t.substring(0, k.start()) + k.group(1) + "NB" + i + (k.group(3).equals(",") ? "," : t.substring(k.start(3), t.indexOf(')', k.start(3)) + 1) + ",") + "\n" + t.substring(k.start()); note = "NB" + i; } }
                    case "throws" -> { if (m != null && m.group(6) == null) { u = t.substring(0, m.end() - 2) + " throws java.io.IOException {" + t.substring(m.end()); note = m.group(4); } }
                    case "generic" -> { if (m != null && m.group(3).length() > 3 && m.group(2).contains("public")) { u = t.substring(0, m.start(3)) + "<NB> " + t.substring(m.start(3)); note = m.group(4); } }
                    case "hideField" -> { // a field of a supertype, declared again: x.name means another one for whoever has the subtype
                        Matcher x = Pattern.compile("class " + cls + " extends (\\w+)").matcher(t);
                        if (x.find()) for (String k : files) if (k.endsWith("/" + x.group(1) + ".java") && now.containsKey(k)) { fname = pick(r, FIELD, new String(now.get(k)), 4); if (fname != null) { u = t.substring(0, top) + " public int " + fname + ";" + t.substring(top); note = fname; } break; }
                    }
                    default -> throw new IllegalStateException(kind);
                }
                if (note == null) continue;
                if (kind.equals("twoFiles")) {
                    String f2 = files.get(r.nextInt(files.size()));
                    if (now.containsKey(f2)) now.put(f2, (new String(now.get(f2)) + "\n// nb " + i + "\n").getBytes());
                }
                if (now.containsKey(file)) now.put(file, u.getBytes());
            }
            if (note == null) continue;
            if (check(kind + " " + file + ": " + note, "main", now, Map.of()) != null) {
                src = now;
            } else {   // back to the last one that compiles: the kept pack is of that one
            }
        }
    }

    public static void main(String[] a) throws Exception {
        repo = Path.of(a[1]);
        jar = Path.of(a[2]);
        work = Path.of(a[3]);
        Files.createDirectories(work);
        jarSha = PzBuild.sha(Files.readAllBytes(jar));
        if (a[0].equals("history")) history(a[4], a.length > 5 ? Integer.parseInt(a[5]) : 1000);
        else edits(Integer.parseInt(a[4]), Long.parseLong(a[5]));
        System.out.printf("%s: %d compiles, %d of them full ones, %d that do not compile either way, %d DIFFERENT%n", a[0], runs, fullRuns, errors, bad);
        System.exit(bad == 0 ? 0 : 1);
    }
}
