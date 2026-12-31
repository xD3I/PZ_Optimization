package pzopt.launcher

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.system.exitProcess

/** Native images without making one: the checks of the PC on all three systems, the choice of mods, what makes an image out of date, how it is started. */
fun main() {
    val tmp = Files.createTempDirectory("native-test").toFile().canonicalFile
    System.setProperty("user.home", File(tmp, "home").path)
    var failed = 0
    fun check(what: String, ok: Boolean) { println((if (ok) "ok    " else "FAIL  ") + what); if (!ok) failed++ }
    fun put(path: String, text: String = path) = File(tmp, path).apply { parentFile.mkdirs(); writeText(text) }
    fun jar(path: String, vararg files: Pair<String, String>) = File(tmp, path).apply { parentFile.mkdirs(); ZipOutputStream(outputStream()).use { z -> for ((n, t) in files) { z.putNextEntry(ZipEntry(n)); z.write(t.toByteArray(Charsets.ISO_8859_1)); z.closeEntry() } } }

    val core = String(byteArrayOf(0xbb.toByte(), 0, 1, 0x59, 0x10, 42, 0x10, 23), Charsets.ISO_8859_1)
    fun game(rev: String) = jar("trees/one/game/projectzomboid.jar", "zombie/GitVersion.class" to " $rev ", "zombie/core/Core.class" to core)
    game("0123456789")
    put("trees/one/worktree.properties", "name=one\n")
    put("trees/one/game/ProjectZomboid64", "#!/bin/sh\n").setExecutable(true)
    put("trees/one/game/ProjectZomboid64.json", """{"mainClass":"m","classpath":[".","projectzomboid.jar"],"vmArgs":["-Djava.library.path=natives/","-Xmx3072m","-XX:+UseG1GC","-XX:MaxTenuringThreshold=0","-XX:MaxGCPauseMillis=5","-XX:ReservedCodeCacheSize=512m","-javaagent:pzopt/agent/pzopt-agent.jar"],"windows":{"10.0.17134":{"vmArgs":["-XX:+UseZGC","-Dwin=1"]}}}""")
    put("trees/one/game/pzopt/build-info.properties", "commit=aaa")
    put("trees/one/game/pzopt/Config.class", "one")

    // mods as ZombieBuddy reads them
    val z = "trees/one/Zomboid"
    fun mod(id: String, pkg: String?, where: String, jarAt: String, rel: String, vararg classes: Pair<String, String>, more: String = "") {
        put("$z/mods/$id/$where/mod.info", "name=$id mod\nid=$id\n" + (if (pkg != null) "javaJarFile=$rel\njavaPkgName=$pkg\n" else "") + more)
        File(tmp, "$z/mods/$id/42").mkdirs(); File(tmp, "$z/mods/$id/common").mkdirs()
        if (pkg != null) jar("$z/mods/$id/$jarAt", *classes)
    }
    mod("ZombieBuddy", Native.ZOMBIEBUDDY, "42", "libs/ZombieBuddy.jar", "../libs/ZombieBuddy.jar", "net/bytebuddy/agent/X.class" to "x")
    mod("Good", "good", "common", "42/media/java/client/Good.jar", "media/java/client/Good.jar", "good/Main.class" to "nothing special", more = "require=\\ZombieBuddy\n")
    mod("Agent", "agent", "42", "42/media/java/Agent.jar", "media/java/Agent.jar", "agent/Main.class" to "x java/lang/instrument/Instrumentation x")
    mod("Loader", "loads", "42", "42/a.jar", "a.jar", "loads/Main.class" to "x defineClass x")
    mod("viewpoint", "viewpoint", "42", "42/v.jar", "v.jar", "viewpoint/Main.class" to "x defineClass x")
    mod("Server", "srv", "42", "42/media/java/server/S.jar", "media/java/server/S.jar", "srv/Main.class" to "x")
    mod("LuaOnly", null, "42", "", "")
    mod("Off", "off", "42", "42/o.jar", "o.jar", "off/Main.class" to "x")
    fun on(vararg ids: String) { put("$z/mods/default.txt", "VERSION = 1,\nmods\n{\n" + ids.joinToString("") { "    mod = \\$it,\n" } + "}\n") }

    class Fake(os: String, override val arch: String = "x64") : Native.Pc(os) {
        var mem = 32_000_000_000L to (20_000_000_000L as Long?)
        var disk = 100_000_000_000L
        val env = HashMap<String, String>()
        val files = HashMap<String, String>()
        val ran = ArrayList<List<String>>()
        var answer: (List<String>) -> Pair<Int, String> = { 0 to "" }
        override fun env(k: String) = env[k]
        override fun run(cmd: List<String>, dir: File?): Pair<Int, String> { ran += cmd; return answer(cmd) }
        override fun read(path: String) = files[path]
        override fun memory() = mem
        override fun free(dir: File) = disk
        override fun exists(path: String) = path in files
    }
    val lines = ArrayList<String>()
    fun trees(os: String) = Worktrees(os, File(tmp, "home/Zomboid"), File(tmp, "state-$os/launcher.properties"), { emptyList() }, { s, _ -> lines += s }, {}).apply {
        setRoot(File(tmp, "trees")); buildOf = { "42.23" }
    }
    val lin = trees("linux")
    fun one(w: Worktrees = lin): Worktree { w.refresh(); return w.all(null).single { it.name == "one" } }
    lin.set(one(), "sandbox", false)

    // --- the Java mods
    on("Good", "Agent", "Loader", "viewpoint", "Server", "LuaOnly")
    var m = lin.native.javaMods(one())
    check("ZombieBuddy comes in through what a mod requires, before it", m.loader?.id == "ZombieBuddy" && m.fit.map { it.id } == listOf("ZombieBuddy", "Good", "viewpoint"))
    check("the jar in the version's folder for a mod.info in common", m.fit[1].jar.path.endsWith("/Good/42/media/java/client/Good.jar"))
    check("what an image cannot do is left out, by name and reason", m.out.map { it.id } == listOf("Agent", "Loader") && "changes" in m.out[0].problem!! && "makes or loads" in m.out[1].problem!!)
    check("a server's, a Lua mod's and a switched off mod's jar are not asked for", (m.fit + m.out).none { it.id in setOf("Server", "LuaOnly", "Off") })
    on("Agent", "Off")
    m = lin.native.javaMods(one())
    check("without ZombieBuddy no Java mod loads, so none is taken", m.loader == null && m.fit.isEmpty() && m.out.isEmpty())
    val outside = jar("elsewhere/Evil.jar", "evil/Main.class" to "x")
    put("$z/mods/Evil/42/mod.info", "name=Evil\nid=Evil\njavaJarFile=e.jar\njavaPkgName=evil\n")
    Files.createSymbolicLink(File(tmp, "$z/mods/Evil/42/e.jar").toPath(), outside.toPath())
    on("ZombieBuddy", "Evil")
    check("a jar that is a link out of the worktree is not taken", lin.native.javaMods(one()).mods.isEmpty())

    // --- out of date
    on("ZombieBuddy", "Good")
    fun now() = lin.native.fingerprint(one())
    val was = now()
    fun changed(what: String, change: () -> Unit, back: () -> Unit) { change(); val c = lin.native.changes(was, now()); back(); check("out of date: $c", c.size == 1 && what in c[0]) }
    check("nothing changed: it fits", lin.native.changes(was, now()).isEmpty())
    changed("the game was updated", { game("9999999999") }, { game("0123456789") })
    check("the same game again fits", lin.native.changes(was, now()).none { "Java mod" in it })
    val was2 = now()
    changed2(lin, was2, ::now, "PZ Optimization was updated", { put("trees/one/game/pzopt/build-info.properties", "commit=bbb") }, { put("trees/one/game/pzopt/build-info.properties", "commit=aaa") }, ::check)
    changed2(lin, was2, ::now, "PZ Optimization was updated", { put("trees/one/game/pzopt/New.class", "x") }, { File(tmp, "trees/one/game/pzopt/New.class").delete() }, ::check)
    changed2(lin, was2, ::now, "a setting of PZ Optimization", { put("$z/pzopt/options.ini", "branches=off\nzoom=1\n") }, { File(tmp, "$z/pzopt/options.ini").delete() }, ::check)
    changed2(lin, was2, ::now, null, { put("$z/pzopt/options.ini", "zoomRetain=false\n") }, { File(tmp, "$z/pzopt/options.ini").delete() }, ::check)
    val good = File(tmp, "$z/mods/Good/42/media/java/client/Good.jar"); val goodWas = good.readBytes()
    changed2(lin, was2, ::now, "the Java mod Good was updated", { jar(good.relativeTo(tmp).path, "good/Main.class" to "version two") }, { good.writeBytes(goodWas); good.setLastModified(good.lastModified() + 2000) }, ::check)
    changed2(lin, was2, ::now, "the Java mod Good is off", { on("ZombieBuddy") }, { on("ZombieBuddy", "Good") }, ::check)
    changed2(lin, was2, ::now, "the Java mod Agent is new", { on("ZombieBuddy", "Good", "Agent") }, { on("ZombieBuddy", "Good") }, ::check)
    changed2(lin, was2, ::now, null, { on("ZombieBuddy", "Good", "LuaOnly") }, { on("ZombieBuddy", "Good") }, ::check)
    check("another launcher makes other images", "another way" in lin.native.changes(was2, was2 + ("builder" to "x")).single())

    // --- an image that is there: PLAY
    fun image(w: Worktrees) {
        val n = w.native
        val f = n.fingerprint(one(w))
        n.exe(one(w)).apply { parentFile.mkdirs(); writeText("#!/bin/sh\necho Fatal Error: no such thing\nexit 3\n"); setExecutable(true) }
        java.util.Properties().apply { setProperty("made", "2026-12-26T10:00:00"); setProperty("gc", if (w === lin) "G1" else "serial"); setProperty("graalvm", "25.0.3"); setProperty("branch.pzopt.branch.mode", "solo"); for ((k, v) in f) setProperty("from.$k", v)
            File(n.dir(one(w)), Native.PROPS).outputStream().use { store(it, null) } }
        w.set(one(w), "image", true)
    }
    image(lin)
    check("an image that fits is what PLAY starts ", lin.native.plays(one()))
    put("trees/one/game/pzopt/build-info.properties", "commit=ccc"); lines.clear()
    check("one that is out of date is not, and the log says why", !lin.native.plays(one()) && "PZ Optimization was updated" in lines.single() && "with Java" in lines.single())
    put("trees/one/game/pzopt/build-info.properties", "commit=aaa")
    val a = lin.native.arguments(one())
    check("its options: the game's own, those of the collector it has, nothing for Java alone", "-Xmx3072m" in a && "-Djava.library.path=natives/" in a && "-XX:MaxGCPauseMillis=5" in a &&
        "-XX:MaxTenuringThreshold=1" in a && a.none { "UseG1GC" in it || "CodeCache" in it || "javaagent" in it || "ZGC" in it } && "-Dpzopt.branch.mode=solo" in a && "-Dpzopt.luaJit=false" in a)
    val c = lin.command(one(), steam = false, image = true)
    check("started in the game's folder with the worktree's user folder", c.command()[0] == lin.native.exe(one()).path && c.directory() == one().game && "-cachedir=$tmp/trees/one/Zomboid" in c.command() && "-nosteam" in c.command())
    check("without Java's signal library", c.environment()["LD_PRELOAD"].orEmpty().startsWith("libPZXInitThreads64.so"))
    val j = lin.command(one(), steam = false, image = false).command()
    check("Java gets ZombieBuddy's agent, before the game's arguments", j[0].endsWith("game/ProjectZomboid64") && j[1].startsWith("-javaagent:") && "ZombieBuddy.jar=config_dir=" in j[1] && j[2] == "--")
    lines.clear()
    var up = false
    lin.play(one(), false) { up = true }
    val end = System.currentTimeMillis() + 20_000
    while (lin.native.died.isEmpty() && System.currentTimeMillis() < end) Thread.sleep(50)
    Thread.sleep(200)
    check("an image that ends at its start is noticed: ${lin.native.died.values.firstOrNull()}", !up && lin.native.died.values.singleOrNull() == "exit 3: Fatal Error: no such thing" && "Java still works" in lines.last())
    check("and what it said is kept", "no such thing" in File(lin.native.logs(one()), "start.log").readText())
    lin.native.delete(one())
    check("deleted: Java again", !lin.native.dir(one()).exists() && !one().image && lin.native.look(one()) == null)

    // --- the PC: Linux
    fun says(r: Native.Ready, name: String) = r.checks.filter { it.name == name && it.ok == false }.joinToString { it.text }
    val flags = "flags\t\t: fpu aes avx2 bmi1 bmi2 fma f16c movbe pclmulqdq erms 3dnowprefetch"
    val pc = Fake("linux"); pc.files["/proc/cpuinfo"] = flags; pc.files["/etc/os-release"] = "ID=ubuntu\nID_LIKE=debian\n"
    lin.native.pc = pc
    var r = lin.native.ready(one())
    check("a good Linux PC: ${r.checks.map { it.name to it.ok }}", r.ok && r.download?.sha256?.length == 64 && r.checks.single { it.name == "GraalVM" }.let { it.ok == null && "Oracle's licence" in it.text && "0.4 GB" in it.text })
    // memory: the heap follows what is free, between the least that works and what makes the build no faster
    fun heap(all: Double, free: Double?, mods: Boolean = false): Native.Size { pc.mem = (all * 1e9).toLong() to free?.let { (it * 1e9).toLong() }; return lin.native.size(mods) }
    pc.mem = 6_100_000_000L to 5_900_000_000L; r = lin.native.ready(one())
    check("6 GB: ${says(r, "Memory")}", !r.ok && "needs 8 GB" in says(r, "Memory"))
    pc.mem = 8_170_000_000L to 6_600_000_000L; r = lin.native.ready(one())
    check("8 GB with Java mods: ${says(r, "Memory")}", !r.ok && "Without its Java mods 5.9 GB do" in says(r, "Memory"))
    lin.set(one(), "image-mods", false); r = lin.native.ready(one())
    check("8 GB, little running, mods left out: ${r.checks.single { it.name == "Memory" }.text}", r.ok && "Close other programs" in r.checks.single { it.name == "Memory" }.text)
    pc.mem = 8_170_000_000L to 4_000_000_000L; r = lin.native.ready(one())
    check("8 GB with a browser open: ${says(r, "Memory")}", !r.ok && "close" in says(r, "Memory"))
    lin.set(one(), "image-mods", true)
    check("the build never takes more than is free, and leaves the desktop some", listOf(6.0, 6.6, 7.5, 9.0, 12.0).all { heap(16.0, it).limit <= it * 1e9 - 0.4e9 })
    check("more free memory, more heap: ${listOf(6.6, 8.0, 12.0).map { heap(16.0, it).heap }}", heap(16.0, 6.6).heap < heap(16.0, 8.0).heap && heap(16.0, 12.0).heap == 7500 && heap(32.0, 20.0).heap == 10_000)
    check("a Mac does not say what is free: ${heap(8.6, null).heap} with 8 GB, ${heap(17.2, null).heap} with 16", heap(8.6, null).small && !heap(17.2, null).small)
    check("Java mods need more", heap(8.17, 6.5, true).heap > heap(8.17, 6.5).heap)
    pc.mem = 16_700_000_000L to 12_000_000_000L; pc.disk = 1_000_000_000; r = lin.native.ready(one())
    check("no room: ${says(r, "Disk")}", !r.ok && "needed" in says(r, "Disk"))
    pc.disk = 100_000_000_000; pc.answer = { cmd -> if (cmd[0] == "gcc") -1 to "No such file" else 0 to "" }; r = lin.native.ready(one())
    check("no compiler on Ubuntu: ${says(r, "C tools")}", "apt install build-essential" in says(r, "C tools"))
    pc.files["/etc/os-release"] = "ID=steamos\nID_LIKE=arch\n"
    pc.answer = { cmd -> if (cmd[0] == "gcc") 1 to "t.c:2:10: fatal error: zlib.h: No such file or directory" else 0 to "" }
    check("on SteamOS: ${lin.native.toolchain().text}", lin.native.toolchain().let { it.ok == false && "glibc linux-api-headers zlib" in it.text && "zlib.h" in it.text && it.link != null })
    pc.files["/etc/os-release"] = "ID=fedora\n"; pc.answer = { 1 to "x\nld: cannot find -lz: No such file\ncollect2: error: ld returned 1 exit status" }
    check("no zlib on Fedora: ${lin.native.toolchain().text}", lin.native.toolchain().let { it.ok == false && "dnf" in it.text && "ld returned" in it.text })
    pc.answer = { 0 to "" }; pc.files["/proc/cpuinfo"] = "flags : fpu sse4_2 avx"; r = lin.native.ready(one())
    check("an old processor: ${says(r, "Processor")}", "AVX2" in says(r, "Processor"))
    pc.files["/proc/cpuinfo"] = flags
    val o = lin.native.options(File(tmp, "w").apply { mkdirs() }, File(tmp, "w/image"))
    pc.mem = 8_170_000_000L to 6_600_000_000L
    val little = lin.native.options(File(tmp, "w"), File(tmp, "w/image"))
    check("a PC with 8 GB: the serial collector, at most 4 at once, the same image", "-J-XX:+UseSerialGC" in little && "-J-XX:+UseSerialGC" !in o && little.single { it.startsWith("--parallelism") }.substringAfter('=').toInt() <= 4 &&
        little.filter { !it.startsWith("-J") && !it.startsWith("--parallelism") } == o.filter { !it.startsWith("-J") && !it.startsWith("--parallelism") })
    pc.mem = 32_000_000_000L to 20_000_000_000L
    check("a PC with 32 GB gives it more", "-J-Xmx10000m" in lin.native.options(File(tmp, "w"), File(tmp, "w/image")))
    check("Linux: the frame collector, G1 on request, a fixed heap, this processor's extras", "--macro:frame-gc" in o && "-J-Dpzgc.c=true" in o && o.none { it.startsWith("--gc=") } &&
        lin.native.options(File(tmp, "w"), File(tmp, "w/image"), gc = "G1").let { "--gc=G1" in it && "--macro:frame-gc" !in it } && "-J-Xmx7500m" in o && "-H:CPUFeatures=AES,CLMUL,ERMS,AMD_3DNOW_PREFETCH" in o && o.last() == "pzni.Start")

    // --- GraalVM that is there
    fun graal(at: String, version: String, by: String, edition: Boolean = true, bin: String = "native-image") {
        put("$at/release", "IMPLEMENTOR=\"$by\"\nJAVA_VERSION=\"$version\"\n" + if (edition) "GRAALVM_VERSION=\"$version\"\n" else ""); put("$at/bin/$bin"); put("$at/bin/" + if (".cmd" in bin) "javac.exe" else "javac")
    }
    graal("jdk/ce", "25.0.3", "GraalVM Community"); graal("jdk/old", "21.0.1", "Oracle Corporation"); graal("jdk/plain", "25.0.3", "Oracle Corporation", false); graal("jdk/right", "25.0.2", "Oracle Corporation")
    for (n in listOf("ce", "old", "plain")) { pc.env["GRAALVM_HOME"] = "$tmp/jdk/$n"; check("not GraalVM $n", lin.native.graalvm() == null) }
    pc.env["GRAALVM_HOME"] = "$tmp/jdk/right"
    check("Oracle's for Java 25 is used", lin.native.graalvm() == File(tmp, "jdk/right") && lin.native.ready(one()).checks.single { it.name == "GraalVM" }.ok == true)

    // --- for an Android phone
    val pp = Fake("linux"); pp.answer = { -1 to "No such file" }; lin.native.pc = pp                   // no gcc, no NDK, an unknown processor
    lin.set(one(), "image-mods", true)
    r = lin.native.ready(one(), true)
    check("phone: a game without Android's libraries and an old PZ Optimization are refused: ${says(r, "Game")}; ${says(r, "Mod")}", "Android" in says(r, "Game") && "update it" in says(r, "Mod") && r.mods.fit.isEmpty())
    put("trees/one/game/natives/android/arm64-v8a/libRakNet64.so"); put("trees/one/game/pzopt/CoreGl.class", "x legacyGl x")
    r = lin.native.ready(one(), true)
    check("phone: no C tools asked for, Google's linker named with its terms: ${r.checks.map { it.name to it.ok }}", r.ok && r.checks.none { it.name == "C tools" || it.name == "Processor" } && r.checks.single { it.name == "Linker" }.let { it.ok == null && "24 MB" in it.text && it.link == Phone.LICENCE })
    pp.env["GRAALVM_HOME"] = "$tmp/jdk/right"
    check("phone: another GraalVM than ${Native.FRAME_FOR} is not used", lin.native.graalvm() != null && lin.native.ready(one(), true).graal == null)
    check("phone: on Windows and a Mac it says Linux only", listOf("windows" to "x64", "macos" to "aarch64", "linux" to "aarch64").all { (s, a) -> "Linux PC only" in Phone.problem(s, a)!! } && Phone.problem("linux", "x64") == null)
    val po = lin.native.options(File(tmp, "w"), File(tmp, "w/image"), phone = true)
    check("phone: Android's options, nothing of this processor", "--shared" in po && "--libc=bionic" in po && "-H:+ExitAfterRelocatableImageWrite" in po && "-H:+UseCAPCache" in po && "--macro:frame-gc" in po && po.last() == "pzni.Start" &&
        po.none { "march" in it || "CPUFeatures" in it || "pzgc.c" in it || "NativeLinkerOption" in it || "linux-x64" in it } && po.single { it.startsWith("-H:ConfigurationFileDirectories=") }.endsWith("w/meta/phone"))
    check("a PC's image has none of them", lin.native.options(File(tmp, "w"), File(tmp, "w/image")).none { "bionic" in it || "ANDROID" in it || it == "--shared" })
    val pa = Phone.arguments("frame", listOf("-Dx=false"), mapOf("b" to "2", "a" to "1"), "about it")
    check("phone: the collector's options, nothing the host sets itself", "-XX:+FrameRootTable" in pa && "-Da=1" in pa && pa.last() == "-Dpzni.about=about it" && pa.none { it.startsWith("-Xmx") || "user.home" in it || "library.path" in it || "FrameInC" in it } &&
        "-XX:MaxNewSize=64m" in Phone.arguments("serial", emptyList(), emptyMap(), "").also { l -> check("phone: serial without the frame collector's", l.none { "Frame" in it }) })
    val pf = lin.native.fingerprint(one(), true)
    check("phone: mods do not make it out of date, the phone's own parts do", pf.keys.none { it.startsWith("mod.") } && pf["builder"] != lin.native.fingerprint(one())["builder"])

    // its files, and the package
    val g1 = File(tmp, "trees/one/game")
    for (f in listOf("media/shaders/pzopt_a.vert", "media/ui/pzopt/compare/clip.gif", "media/lua/client/pzopt/a \u00e4.lua", "media/evil.so", "pzopt/overrides/A.class")) put("trees/one/game/$f")
    put("trees/one/game/pzopt-installed.txt", "# by install.sh\n" + listOf("media/shaders/pzopt_a.vert", "media/ui/pzopt/compare/clip.gif", "media/lua/client/pzopt/a \u00e4.lua", "media/evil.so", "media/../../secret", "media/gone.txt", "pzopt/overrides/A.class").joinToString("") { "$it 00ff\n" })
    val loose = Phone.files(g1, listOf("media/ui/pzopt/compare/"))
    check("phone: the mod's pictures, shaders and Lua, no classes, no library, no clips: $loose", loose == listOf("media/lua/client/pzopt/a \u00e4.lua", "media/shaders/pzopt_a.vert"))
    val zip = File(tmp, "out/p.zip"); val big = put("big.bin", "0123456789".repeat(300_000))
    Phone.pack(zip, linkedMapOf("format" to 1, "name" to "a \"b\" \\ c", "vmArgs" to listOf("-Dx=\t1")), linkedMapOf("lib/big.so" to big) + loose.associate { "files/$it" to File(g1, it) })
    ZipFile(zip).use { zf ->
        val names = zf.entries().toList().map { it.name }
        val js = Json.parse(zf.getInputStream(zf.getEntry("image.json")).readBytes().decodeToString()) as Map<*, *>
        val e = (js["entries"] as List<*>).map { it as Map<*, *> }
        check("package: image.json first, everything else in it with size and sum", names.first() == "image.json" && names.drop(1) == e.map { it["path"] } && e.all { x -> val b = zf.getInputStream(zf.getEntry(x["path"] as String)).readBytes(); b.size.toDouble() == x["size"] && Phone.sha(b) == x["sha256"] })
        check("package: texts come back as they were", js["name"] == "a \"b\" \\ c" && js["vmArgs"] == listOf("-Dx=\t1") && js["format"] == 1.0)
    }
    var gone = false
    val zipWas = zip.readBytes()
    try { Phone.pack(zip, emptyMap(), mapOf("lib/big.so" to big), { true }) } catch (_: java.util.concurrent.CancellationException) { gone = true }
    check("package: cancelled, the old one stays and nothing half is left", gone && zip.readBytes().contentEquals(zipWas) && zip.parentFile.list()!!.toList() == listOf("p.zip"))

    // the linker's parts out of an archive on a server
    val text = "a part of the archive ".repeat(2000).toByteArray()
    val packed = java.io.ByteArrayOutputStream().also { o -> java.util.zip.DeflaterOutputStream(o, java.util.zip.Deflater(9, true)).use { it.write(text) } }.toByteArray()
    val archive = ByteArray(777) { 7 } + packed + ByteArray(99) { 9 }
    var asked = 0
    val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/ndk.zip") { x -> asked++
            val (f, t0) = x.requestHeaders.getFirst("Range").removePrefix("bytes=").split('-').map { it.toInt() }
            x.sendResponseHeaders(206, (t0 - f + 1).toLong()); x.responseBody.use { it.write(archive, f, t0 - f + 1) } }
        createContext("/whole.zip") { x -> x.sendResponseHeaders(200, archive.size.toLong()); x.responseBody.use { it.write(archive) } }
        start()
    }
    val at = "http://127.0.0.1:${server.address.port}"
    val part = Phone.Part("bin/lld", 777, packed.size, text.size, Phone.sha(text)); val home2 = File(tmp, "own2")
    Phone.fetch(home2, "$at/ndk.zip", listOf(part), { false }) {}
    Phone.fetch(home2, "$at/ndk.zip", listOf(part), { false }) {}
    check("linker: one part taken out of the archive, once, and made executable", asked == 1 && File(home2, "android-linker/bin/lld").let { it.readBytes().contentEquals(text) && it.canExecute() })
    fun fails(url: String, p: Phone.Part) = runCatching { Phone.fetch(File(tmp, "own3"), url, listOf(p), { false }) {} }.exceptionOrNull()?.message.orEmpty()
    check("linker: something else there is refused", "checksum" in fails("$at/ndk.zip", Phone.Part("x", 777, packed.size, text.size, "00")) && "checksum" in fails("$at/ndk.zip", Phone.Part("x", 700, packed.size, text.size, Phone.sha(text))) && "answered 200" in fails("$at/whole.zip", part) && !File(tmp, "own3/android-linker/x").exists())
    server.stop(0)
    check("linker: ${Phone.PARTS.size} parts, ${Phone.DOWNLOAD / 1_000_000} MB, a sum for each", Phone.PARTS.all { it.sha256.length == 64 && it.packed < it.size } && Phone.DOWNLOAD < 30_000_000)

    // the libraries that come with the launcher
    val libs = listOf("liblwjgl.so", "liblwjgl_opengl.so", "liblwjgl_stb.so", "libawt.so").map { n -> File(tmp, "libs/$n").apply { parentFile.mkdirs(); writeBytes(Native::class.java.getResourceAsStream("/native/android/lib/$n")!!.readBytes()) } }
    val elfs = libs.map { Phone.Elf(it) }
    check("the shipped libraries: ARM, 16 KB pages, only Android's own asked for (${elfs.flatMap { it.needed }.distinct()})", elfs.all { e -> e.machine == 183 && e.align.all { it >= 16384 } && e.needed.all { it in setOf("libc.so", "libm.so", "libdl.so", "liblog.so") } } && "Java_org_lwjgl_system_JNI_callV__J" in elfs[0].defined)
    check("a library that is no image is refused: ${Phone.look(libs[3], emptyList())}", "JNI_CreateJavaVM" in Phone.look(libs[3], emptyList())!! && Phone.look(big, emptyList()) != null)

    // a package that is there
    val made1 = lin.native.fingerprint(one(), true)
    put("trees/one/phone/zomdroid-x.zip", "zip")
    java.util.Properties().apply { setProperty("file", "zomdroid-x.zip"); setProperty("name", "x"); setProperty("made", "2026-12-28T10:00:00"); for ((k, v) in made1) setProperty("from.$k", v); File(tmp, "trees/one/phone/${Phone.PROPS}").outputStream().use { store(it, null) } }
    check("a package that fits", lin.native.lookPhone(one())!!.let { it.stale.isEmpty() && it.file.name == "zomdroid-x.zip" })
    put("trees/one/game/pzopt/build-info.properties", "commit=ddd")
    check("out of date after an update: ${lin.native.lookPhone(one())!!.stale}", lin.native.lookPhone(one())!!.stale == listOf("PZ Optimization was updated"))
    lin.native.deletePhone(one())
    check("deleted", lin.native.lookPhone(one()) == null && !File(tmp, "trees/one/phone").exists())
    check("the linker's errors in words", "C tools" !in lin.native.why(1, listOf("lld: error: undefined symbol: foo")))

    // --- Windows, with what vswhere and the compiler would say
    val win = trees("windows")
    val wp = Fake("windows"); win.native.pc = wp
    wp.env["ProgramFiles(x86)"] = "C:\\Program Files (x86)"
    val vs = "C:\\Program Files (x86)\\Microsoft Visual Studio\\2022\\BuildTools"
    wp.answer = { -1 to "Cannot run program" }
    var t = win.native.toolchain()
    check("Windows without Visual Studio: ${t.text}", t.ok == false && t.link == Native.BUILD_TOOLS && "Desktop development with C++" in t.text)
    check("asked as Microsoft says", wp.ran.last().let { it[0] == "C:\\Program Files (x86)\\Microsoft Visual Studio\\Installer\\vswhere.exe" && "Microsoft.VisualStudio.Component.VC.Tools.x86.x64" in it && "-latest" in it })
    wp.answer = { cmd -> if ("vswhere" in cmd[0]) 0 to "\r\n" else 0 to "" }
    check("an installer without the C++ tools", win.native.toolchain().ok == false)
    wp.files["$vs\\VC\\Auxiliary\\Build\\vcvars64.bat"] = ""
    wp.answer = { cmd -> if ("vswhere" in cmd[0]) 0 to "$vs\r\n" else 0 to "t.c\r\n" }
    t = win.native.toolchain()
    check("with them: ${t.text}", t.ok == true && t.text.endsWith("BuildTools") && wp.ran.last() == listOf("cmd.exe", "/c", "t.cmd"))
    wp.answer = { cmd -> if ("vswhere" in cmd[0]) 0 to "$vs\r\n" else 2 to "t.c(1): fatal error C1083: Cannot open include file: 'windows.h'\r\n" }
    t = win.native.toolchain()
    check("without the Windows SDK: ${t.text}", t.ok == false && "windows.h" in t.text && "Windows SDK" in t.text)
    wp.answer = { cmd -> if ("vswhere" in cmd[0]) 0 to "$vs\r\n" else 0 to "" }
    r = win.native.ready(one(win))
    check("a good Windows PC downloads the zip", r.ok && r.download!!.file.endsWith("windows-x64_bin.zip") && r.download!!.url.startsWith("https://download.oracle.com/graalvm/25/archive/"))
    graal("home/x/graalvm-jdk-25", "25.0.3", "Oracle Corporation", bin = "native-image.cmd"); wp.env["JAVA_HOME"] = "$tmp/home/x/graalvm-jdk-25"
    check("or takes the one JAVA_HOME names", win.native.ready(one(win)).graal != null)
    check("Windows on ARM: no GraalVM", !win.native.also { it.pc = Fake("windows", "aarch64") }.ready(one(win)).ok); win.native.pc = wp
    check("the frame collector with the GraalVM it is for, else G1 on Linux and serial on Windows", win.native.collector("25.0.3") == "frame" && win.native.collector("25.0.3+9.1") == "frame" && win.native.collector("25.0.4") == "serial" && lin.native.collector("25.0.3") == "frame" && lin.native.collector("25.0.4") == "G1")
    check("it is told where", win.native.options(File(tmp, "w"), File(tmp, "w/image")).let { it[it.indexOf("--configurations-path") + 1].replace('\\', '/').endsWith("w/src/gc") && Native::class.java.getResource("/native/gc/macros/frame-gc/native-image.properties") != null && "--macro:frame-gc" in it })
    check("Linux: the frame collector with its C part and small cards", lin.native.options(File(tmp, "w"), File(tmp, "w/image"), gc = "frame").let { "--macro:frame-gc" in it && "-J-Dpzgc.c=true" in it && "-J-Dpzgc.card=256" in it && it.any { a -> a.startsWith("-H:CLibraryPath=") && a.replace('\\', '/').endsWith("src/gc/linux-x64") } && it.none { a -> a.startsWith("--gc=") } })
    check("its threads wait awake only with processors to spare", "-XX:-FrameNaps" in lin.native.frame(16) && lin.native.frame(8).none { "Naps" in it || "WakeSpin" in it || "GCThreads" in it })
    check("the VarHandle tables are filled first", lin.native.options(File(tmp, "w"), File(tmp, "w/image")).let { "--features=pzni.slim.Slim,pzfix.VarForms" in it && "-J--add-opens=java.base/java.lang.invoke=ALL-UNNAMED" in it })
    check("a file that is no image: not checked", ImageCheck.hits(File(tmp, "home")) == null && ImageCheck.hits(File("/bin/true")) == null)
    // Windows renames no folder while a file in it is mapped: the look must leave none (the image's folder is renamed right after it)
    File(tmp, "looked").let { d -> d.mkdirs(); File(d, "ProjectZomboid64.exe").writeBytes(ByteArray(4096).also { it[0] = 'M'.code.toByte(); it[1] = 'Z'.code.toByte() })
        check("a Windows image is not checked, and its folder can be renamed after", ImageCheck.hits(File(d, "ProjectZomboid64.exe")) == null && d.renameTo(File(tmp, "looked-moved"))) }
    check("the Windows names for pictures are in the builder's sources", "recorded-windows.json" in Native::class.java.getResource("/native/index.txt")!!.readText().lines())
    System.getenv("PZOPT_IMAGES")?.split(':')?.forEach { println("  look at $it: ${ImageCheck.hits(File(it))}") }      // real images, by hand
    val wo = win.native.options(File(tmp, "w"), File(tmp, "w/image"), gc = "serial")
    check("Windows: serial, no console window, no Linux linker words", "--gc=serial" in wo && "-H:InitialCollectionPolicy=BySpaceAndTime" in wo && "-H:NativeLinkerOption=/SUBSYSTEM:WINDOWS" in wo && wo.none { "-B" in it || "CPUFeatures" in it || "G1" in it })
    image(win)
    check("the image is an .exe", win.native.exe(one(win)).path.endsWith("native/ProjectZomboid64.exe"))
    val wa = win.native.arguments(one(win))
    check("its options: no G1's, the Windows section's too", "-Dwin=1" in wa && "-Xmx6144m" in wa && "-Xmx3072m" !in wa && "-XX:MaxNewSize=64m" in wa && wa.none { "MaxGCPauseMillis" in it || "MaxTenuring" in it })
    val wc = win.command(one(win), steam = true, image = true)
    check("started with the game's C++ runtime in reach and Steam's number", wc.environment()["PATH"]!!.startsWith(File(one(win).game, "jre64\\bin").path + ";") && wc.environment()["SteamAppId"] == "108600" && "-nosteam" !in wc.command())
    check("Java on Windows is the game's own starter", win.command(one(win), false).command()[0].endsWith("ProjectZomboid64.exe"))
    win.native.delete(one(win))

    // --- macOS
    put("trees/mac/worktree.properties", "name=mac\n")
    jar("trees/mac/game/Project Zomboid.app/Contents/Java/projectzomboid.jar", "zombie/GitVersion.class" to "x", "zombie/core/Core.class" to core)
    put("trees/mac/game/Project Zomboid.app/Contents/Info.plist", "<dict><key>JVMOptions</key>\n<array>\n<string>-Xmx3072m</string><string>-Djava.library.path=\$APP_ROOT/Contents/Java</string><string>-XstartOnFirstThread</string></array><key>x</key><array><string>-Dno=1</string></array></dict>")
    val mac = trees("macos")
    val mw = mac.all(null).single { it.name == "mac" }
    val mp = Fake("macos", "aarch64"); mac.native.pc = mp
    check("a good Mac", mac.native.ready(mw).let { it.ok && it.download!!.file.contains("macos-aarch64") })
    mp.answer = { cmd -> if (cmd[0] == "xcode-select") 2 to "error: unable to get active developer directory" else 0 to "" }
    check("without Apple's tools: ${mac.native.toolchain().text}", "xcode-select --install" in mac.native.toolchain().text)
    mp.answer = { 0 to "" }
    check("an Intel Mac: ${mac.native.also { it.pc = Fake("macos") }.ready(mw).checks.first { it.ok == false }.text}", !mac.native.ready(mw).ok)
    mac.native.pc = mp
    check("its Java options come from the app", mac.native.vmArgs(mw.game!!) == listOf("-Xmx3072m", "-Djava.library.path=${mw.copyRoot}/Project Zomboid.app/Contents/Java", "-XstartOnFirstThread"))
    check("Mac: the frame collector, no x86", mac.native.options(File(tmp, "w"), File(tmp, "w/image")).let { "--macro:frame-gc" in it && it.none { a -> a.startsWith("--gc=") } && it.none { a -> "march" in a || "/SUBSYSTEM" in a } })
    check("Mac: without the C part, which is not in its images", mac.native.frame(8).let { "-XX:-FrameNaps" in it && it.none { a -> "FrameInC" in a || "GCThreads" in a } })

    // --- a failure in words
    check("killed for memory", "not enough memory" in lin.native.why(137, listOf("[2/8] Performing analysis")))
    check("ended by its own memory limit", "not enough memory" in lin.native.why(143, listOf("[7/8] Laying out methods...")))
    check("a full disk", "disk is full" in lin.native.why(1, listOf("java.io.IOException: No space left on device")))
    check("the linker", "C tools" in lin.native.why(1, listOf("LINK : fatal error LNK1181: cannot open input file 'x.lib'")))
    check("anything else: its last error line", lin.native.why(1, listOf("Error: Unsupported features", "  at x", "bye")).startsWith("Error: Unsupported features"))

    tmp.deleteRecursively()
    println(if (failed == 0) "all passed" else "$failed failed")
    exitProcess(if (failed == 0) 0 else 1)
}

private fun changed2(w: Worktrees, was: Map<String, String>, now: () -> Map<String, String>, what: String?, change: () -> Unit, back: () -> Unit, check: (String, Boolean) -> Unit) {
    change(); val c = w.native.changes(was, now()); back()
    check(if (what == null) "still fits" else "out of date: $c", if (what == null) c.isEmpty() else c.size == 1 && what in c[0])
}
