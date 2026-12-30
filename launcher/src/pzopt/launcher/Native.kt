package pzopt.launcher

import java.io.File
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.time.Duration
import java.time.LocalDateTime
import java.util.Properties
import java.util.concurrent.CancellationException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile

/**
 * A worktree's game as a native image: its classes, PZ Optimization's and its Java mods' compiled ahead of time by Oracle GraalVM on
 * the player's own PC. Nothing in game/ changes: Java stays what it was, the image is one more way to start it.
 *
 *     <worktree>/native/          the image (ProjectZomboid64[.exe] and the libraries it wants) and native.properties: what it was made from
 *     <worktree>/native-logs/     build.log (everything the last conversion said), start.log (the image's own output)
 *     <worktree>/.native-work/    the conversion's files, gone when it ends
 *     <launcher's folder>/graalvm/   the GraalVM it downloaded, if none was there
 *
 * The builder is Java source in the launcher's jar (resources/native), compiled by that GraalVM and run in steps of its own.
 *
 * The same steps make an image for Zomdroid on an Android phone (see Phone): it is not started here, it becomes a package to copy over.
 *
 *     <worktree>/phone/           <name>.zip and phone.properties: what it was made from; native-logs/build-phone.log
 *     <launcher's folder>/android-linker/   the parts of Google's NDK it needs
 */
class Native(private val wts: Worktrees, private val os: String, private val own: File, private val build: (File) -> String?, private val log: (String, Tone) -> Unit, private val wake: () -> Unit) {

    // --- what an image is made from ----------------------------------------------------------------------------

    /** A Java mod: a jar ZombieBuddy loads. [problem]: why it cannot be in an image. */
    class JavaMod(val id: String, val name: String, val pkg: String, val jar: File, val problem: String?)

    /** [loader]: ZombieBuddy itself, null when it is not switched on (then no Java mod loads). */
    class JavaMods(val loader: JavaMod?, val mods: List<JavaMod>) {
        val fit get() = listOfNotNull(loader) + mods.filter { it.problem == null }
        val out get() = mods.filter { it.problem != null }
    }

    /** The Java mods switched on in [w], in the order of its list. */
    fun javaMods(w: Worktree): JavaMods {
        val game = w.game ?: return JavaMods(null, emptyList())
        val build = buildOf(game)
        val all = wts.scanMods(Source(w.name, game, w.zomboid, w, build)).associateBy { it.id.lowercase() }
        val order = LinkedHashMap<String, ModFolder>()          // as the game loads them: what a mod requires before it
        fun put(id: String) { val m = all[wts.bareId(id).lowercase()] ?: return; if (m.id.lowercase() in order) return; m.requires.forEach(::put); order.putIfAbsent(m.id.lowercase(), m) }
        Model.modIds(File(w.zomboid, "mods/default.txt")).forEach(::put)
        val found = order.values.mapNotNull { m -> jarOf(m, build)?.takeIf { (_, jar) -> !Worktrees.untrusted(w.zomboid) || w.workshopShared || Sandbox.inside(jar, w.zomboid) }
            ?.let { (pkg, jar) -> JavaMod(m.id, m.name, pkg, jar, problem(pkg, jar)) } }
        val zb = found.firstOrNull { it.pkg == ZOMBIEBUDDY }
        return JavaMods(zb, if (zb == null) emptyList() else found.filter { it !== zb })
    }

    /** ZombieBuddy's rule: mod.info in the version's folder with its jar there, else the one in common/ with the jar in the version's folder or beside it. */
    private fun jarOf(m: ModFolder, build: String?): Pair<String, File>? {
        val versions = wts.versionDirs(m.dir, build)
        val common = File(m.dir, "common")
        for (info in versions + common + m.dir) {
            val lines = runCatching { File(info, "mod.info").takeIf { it.isFile && it.length() < 1 shl 20 }?.readLines() }.getOrNull() ?: continue
            fun value(k: String) = lines.firstOrNull { it.substringBefore('=').trim().equals(k, true) && '=' in it }?.substringAfter('=')?.trim()?.ifEmpty { null }
            val pkg = value("javaPkgName") ?: continue
            val rel = value("javaJarFile")?.takeIf { it.endsWith(".jar") && "media/java/server/" !in it } ?: continue
            return (if (info == common) versions + common else listOf(info)).map { File(it, rel) }.firstOrNull { it.isFile }?.let { pkg to it.toPath().normalize().toFile() } ?: continue
        }
        return null
    }

    private val problems = ConcurrentHashMap<String, String>()

    /** What an image cannot do, looked for in the mod's classes: change or make classes while the game runs. */
    private fun problem(pkg: String, jar: File): String? = if (pkg == ZOMBIEBUDDY || pkg in KNOWN_GOOD) null else problems.computeIfAbsent("${jar.path}@${jar.length()}@${jar.lastModified()}") {
        runCatching {
            ZipFile(jar).use { z ->
                for (e in z.entries()) {
                    if (e.name.startsWith("net/bytebuddy/")) return@runCatching tr("brings its own way to change the game's classes")
                    if (!e.name.endsWith(".class")) continue
                    val text = String(z.getInputStream(e).readBytes(), Charsets.ISO_8859_1)
                    if ("java/lang/instrument/" in text) return@runCatching tr("changes the game's classes while it runs")
                    if (listOf("defineClass", "defineHiddenClass", "defineAnonymousClass", "java/net/URLClassLoader").any { it in text }) return@runCatching tr("makes or loads classes while the game runs")
                }
                ""
            }
        }.getOrElse { tr("its jar cannot be read") }
    }.ifEmpty { null }

    private val builds = ConcurrentHashMap<String, String>()
    private fun buildOf(game: File): String? = builds.computeIfAbsent("${game.path}@${Model.marker(game).lastModified()}") { runCatching { build(game) }.getOrNull().orEmpty() }.ifEmpty { null }

    private fun revision(game: File): String = runCatching { Regex("[0-9a-f]{10}").find(String(Model.classBytes(game, "zombie/GitVersion.class")!!, Charsets.ISO_8859_1))?.value }.getOrNull().orEmpty()

    private val hashes = ConcurrentHashMap<String, String>()
    private fun sha(f: File): String = if (!f.isFile) "none" else hashes.computeIfAbsent("${f.path}@${f.length()}@${f.lastModified()}") {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { s -> val b = ByteArray(1 shl 20); while (true) { val n = s.read(b); if (n < 0) break; md.update(b, 0, n) } }
        hex(md.digest())
    }
    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    private fun sha(text: String) = hex(MessageDigest.getInstance("SHA-256").digest(text.toByteArray()))

    /** PZ Optimization's files in [game] by name and size, and what says which build they are. */
    private fun pzopt(game: File): String {
        val dir = File(game, "pzopt")
        if (!dir.isDirectory) return "none"
        val list = dir.walkTopDown().filter { it.isFile }.map { it.relativeTo(game).path.replace('\\', '/') + " " + it.length() }.sorted().joinToString("\n")
        return sha(list + sha(File(dir, "build-info.properties")) + sha(File(dir, "agent/pzopt-agent.jar")))
    }

    /** The settings of PZ Optimization that decide how classes look when they load; the others work in an image as in Java. */
    private fun built(w: Worktree): String = runCatching {
        File(w.zomboid, "pzopt/options.ini").takeIf { Sandbox.plainFile(it) && it.length() < 1 shl 20 }?.readLines()?.map { it.trim() }
            ?.filter { it.substringBefore('=').trim() in settings("built") }?.sorted()?.joinToString(" ")
    }.getOrNull() ?: ""

    /** What decides whether an image still fits: a name the player understands -> what it is now. */
    fun fingerprint(w: Worktree, phone: Boolean = false): Map<String, String> {
        val game = w.game ?: return emptyMap()
        val out = linkedMapOf("game" to sha(Model.marker(game)), "pzopt" to pzopt(game), "settings" to built(w), "builder" to builder)
        if (phone) out["builder"] = phoneBuilder
        else if (w.imageMods) for (m in javaMods(w).let { listOfNotNull(it.loader) + it.mods }) out["mod.${m.id}"] = sha(m.jar)
        return out
    }

    /** What changed since [was] was written, in words. */
    fun changes(was: Map<String, String>, now: Map<String, String>): List<String> = (was.keys + now.keys).distinct().filter { was[it] != now[it] }.map { k ->
        when {
            k == "game" -> tr("the game was updated")
            k == "pzopt" -> if (now[k] == "none") tr("PZ Optimization was removed") else if (was[k] == "none") tr("PZ Optimization was installed") else tr("PZ Optimization was updated")
            k == "settings" -> tr("a setting of PZ Optimization that is built in changed")
            !k.startsWith("mod.") -> tr("this launcher makes images another way now")
            now[k] == null -> tr("the Java mod {0} is off", k.removePrefix("mod."))
            was[k] == null -> tr("the Java mod {0} is new", k.removePrefix("mod."))
            else -> tr("the Java mod {0} was updated", k.removePrefix("mod."))
        }
    }.distinct()

    // --- the image that is there -------------------------------------------------------------------------------

    fun dir(w: Worktree) = File(w.dir, "native")
    fun logs(w: Worktree) = File(w.dir, "native-logs")
    fun exe(w: Worktree) = File(dir(w), if (os == "windows") "ProjectZomboid64.exe" else "ProjectZomboid64")

    /** [stale]: what changed since; empty = it fits. */
    class Image(val made: LocalDateTime?, val size: Long, val mods: List<String>, val out: List<String>, val gc: String, val stale: List<String>)

    private fun props(w: Worktree): Properties? = File(dir(w), PROPS).takeIf { it.isFile && exe(w).isFile }?.let { f -> runCatching { Properties().apply { f.inputStream().use { load(it) } } }.getOrNull() }

    /** Reads files: not for the thread that draws (see [image]). */
    fun look(w: Worktree): Image? {
        val p = props(w) ?: return null
        fun list(k: String) = p.getProperty(k).orEmpty().split('|').filter { it.isNotEmpty() }
        val was = p.stringPropertyNames().filter { it.startsWith("from.") }.associate { it.removePrefix("from.") to p.getProperty(it) }
        return Image(runCatching { LocalDateTime.parse(p.getProperty("made")) }.getOrNull(), Worktrees.bytes(dir(w)), list("mods"), list("left-out"), p.getProperty("gc").orEmpty(), changes(was, fingerprint(w)))
    }

    private class Known(val at: Long, val image: Image?)
    private val known = ConcurrentHashMap<String, Known>()
    private val asking = ConcurrentHashMap.newKeySet<String>()

    /** [w]'s image as last looked at, looked at again every 5 s on a worker. */
    fun image(w: Worktree): Image? {
        val k = known[w.dir.path]
        if ((k == null || System.currentTimeMillis() - k.at > 5000) && asking.add(w.dir.path)) worker("native-look") {
            runCatching { look(w) }.onSuccess { known[w.dir.path] = Known(System.currentTimeMillis(), it) }
            asking.remove(w.dir.path)
            wake()
        }
        return k?.image
    }

    fun forget(w: Worktree) { known.remove(w.dir.path); knownPhone.remove(w.dir.path) }

    /** Removes the image; Java is what starts from then on. */
    fun delete(w: Worktree) {
        if (wts.running(w)) return log(tr("quit the game of {0} first", w.name), Tone.BAD)
        wts.set(w, "image", false)
        runCatching { if (dir(w).exists()) wts.removeTree(dir(w).toPath(), null) }
            .onSuccess { log(tr("{0}: the native image is deleted, its game starts with Java", w.name), Tone.GOOD) }.onFailure { log(tr("cannot delete the native image: {0}", it.message), Tone.BAD) }
        forget(w)
        wake()
    }

    // --- the package for a phone ---------------------------------------------------------------------------------

    fun phoneDir(w: Worktree) = File(w.dir, "phone")

    /** [stale]: what changed since; empty = it fits this worktree. */
    class Package(val file: File, val name: String, val made: LocalDateTime?, val size: Long, val stale: List<String>)

    /** Reads files: not for the thread that draws (see [phone]). */
    fun lookPhone(w: Worktree): Package? {
        val p = File(phoneDir(w), Phone.PROPS).takeIf { it.isFile }?.let { f -> runCatching { Properties().apply { f.inputStream().use { load(it) } } }.getOrNull() } ?: return null
        val zip = File(phoneDir(w), p.getProperty("file", "").substringAfterLast('/')).takeIf { it.isFile } ?: return null
        val was = p.stringPropertyNames().filter { it.startsWith("from.") }.associate { it.removePrefix("from.") to p.getProperty(it) }
        return Package(zip, p.getProperty("name", ""), runCatching { LocalDateTime.parse(p.getProperty("made")) }.getOrNull(), zip.length(), changes(was, fingerprint(w, true)))
    }

    private class KnownPhone(val at: Long, val made: Package?)
    private val knownPhone = ConcurrentHashMap<String, KnownPhone>()

    /** [w]'s package as last looked at, as [image]. */
    fun phone(w: Worktree): Package? {
        val k = knownPhone[w.dir.path]
        if ((k == null || System.currentTimeMillis() - k.at > 5000) && asking.add("phone " + w.dir.path)) worker("phone-look") {
            runCatching { lookPhone(w) }.onSuccess { knownPhone[w.dir.path] = KnownPhone(System.currentTimeMillis(), it) }
            asking.remove("phone " + w.dir.path)
            wake()
        }
        return k?.made
    }

    fun deletePhone(w: Worktree) {
        runCatching { if (phoneDir(w).exists()) wts.removeTree(phoneDir(w).toPath(), null) }
            .onSuccess { log(tr("{0}: the package for the phone is deleted here; what is on the phone stays", w.name), Tone.GOOD) }.onFailure { log(tr("cannot delete the package: {0}", it.message), Tone.BAD) }
        forget(w)
        wake()
    }

    // --- can it be made here? ----------------------------------------------------------------------------------

    /** One line of the list before converting. [ok] null: a note. [link]: where to get what is missing. */
    class Check(val name: String, val ok: Boolean?, val text: String, val link: String? = null)

    /** Everything the dialog shows. */
    class Ready(val checks: List<Check>, val graal: File?, val download: Download?, val mods: JavaMods, /** The small, slow build. */ val little: Boolean = false) {
        val ok get() = checks.none { it.ok == false }
    }

    /** What is asked of the PC, to be faked in tests. */
    open class Pc(val os: String) {
        open val arch: String get() = System.getProperty("os.arch").let { if (it == "amd64" || it == "x86_64") "x64" else it }
        open fun env(k: String): String? = System.getenv(k)
        /** Runs a small command: its exit code and what it said; -1 when it does not start. */
        open fun run(cmd: List<String>, dir: File? = null): Pair<Int, String> = try {
            val p = ProcessBuilder(cmd).directory(dir).redirectErrorStream(true).start()
            p.outputStream.close()
            val out = p.inputStream.readBytes().decodeToString()
            if (p.waitFor(90, TimeUnit.SECONDS)) p.exitValue() to out else { p.destroyForcibly(); -1 to tr("no answer") }
        } catch (t: Throwable) { -1 to (t.message ?: "$t") }
        open fun read(path: String): String? = runCatching { File(path).readText() }.getOrNull()
        /** Bytes of memory: all of it, and what is free for a new program (null: not known). */
        open fun memory(): Pair<Long, Long?> = read("/proc/meminfo")?.let { m ->
            fun kb(k: String) = Regex("(?m)^$k:\\s+(\\d+)").find(m)?.groupValues?.get(1)?.toLong()?.times(1024)
            (kb("MemTotal") ?: 0L) to kb("MemAvailable")
        } ?: runCatching {
            val b = java.lang.management.ManagementFactory.getOperatingSystemMXBean() as com.sun.management.OperatingSystemMXBean
            b.totalMemorySize to if (os == "windows") b.freeMemorySize else null      // macOS counts its file cache as used
        }.getOrDefault(0L to null)
        open fun free(dir: File): Long = generateSequence(dir) { it.parentFile }.firstOrNull { it.exists() }?.usableSpace ?: 0L
        open fun exists(path: String) = File(path).exists()
    }

    var pc = Pc(os)

    /** Looks at the PC for [w] (runs a compiler once: on a worker). [phone]: for an image for a phone, not for this PC. */
    fun ready(w: Worktree, phone: Boolean = false): Ready {
        val c = ArrayList<Check>()
        val mods = if (w.imageMods && !phone) javaMods(w) else JavaMods(null, emptyList())
        val mac = os == "macos"
        val dl = DOWNLOADS["$os-${pc.arch}"]
        val system = when { os == "linux" -> "Linux"; mac -> "macOS"; else -> "Windows" }
        if (dl == null) c += Check("System", false, tr("Oracle has no GraalVM 25 for {0} on {1}", system, if (pc.arch == "x64") tr("an Intel processor") else pc.arch))
        if (!phone) cpu()?.let { c += Check("Processor", false, it) }
        val b42 = w.game?.let { File(it, "projectzomboid.jar").isFile } == true
        if (!b42) c += Check("Game", false, tr("only Build 42 can be converted"))
        if (phone) {
            Phone.problem(os, pc.arch)?.let { c += Check("System", false, it) }
            if (b42) c += forPhone(w.game!!)
        }
        val (all, free) = pc.memory()
        c += when {
            all in 1 until MIN_MEMORY -> Check("Memory", false, tr("{0} in this PC, the conversion needs 8 GB", gb(all)))
            free != null && free < need(mods.fit.isNotEmpty()) -> Check("Memory", false, tr("{0} free, {1} needed: close the game, the browser and other programs", gb(free), gb(need(mods.fit.isNotEmpty()))) + if (mods.fit.isNotEmpty() && all < need(true) + 1_500_000_000L) tr(". Without its Java mods {0} do", gb(need(false))) else "")
            else -> size(mods.fit.isNotEmpty()).let { Check("Memory", true, (if (all > 0) tr("{0}, ", gb(all)) else "") + tr("the conversion uses up to {0} of it", gb(it.limit)) + if (it.small) tr(". Close other programs, it is slower the less is free") else "") }
        }
        val graal = graalvm(if (phone) FRAME_FOR else null)
        val disk = pc.free(w.dir)
        val needs = WORK_DISK + if (graal == null && wts.sameDisk(own, w.dir)) GRAAL_DISK else 0L
        c += Check("Disk", disk >= needs, tr("{0} free, {1} needed while converting, {2} GB after", gb(disk), gb(needs), if (phone) "0.1" else "0.4"))
        if (graal == null && !wts.sameDisk(own, w.dir) && pc.free(own) < GRAAL_DISK) c += Check("Disk", false, tr("{0} free for GraalVM in {1}, {2} needed", gb(pc.free(own)), Model.home(own), gb(GRAAL_DISK)))
        if (!phone) c += toolchain()
        else c += if (Phone.hasLinker(own)) Check("Linker", true, tr("Google's, in {0}", Model.home(Phone.linker(own))))
            else Check("Linker", null, tr("will be downloaded: {0} MB of Google's Android NDK, under its terms", Phone.DOWNLOAD / 1_000_000), Phone.LICENCE)
        if (os == "linux" && w.sandbox) Sandbox.problem()?.let { c += Check("Sandbox", false, tr("{0}. The mods' code runs in it while converting", it)) }
        c += when {
            graal != null -> Check("GraalVM", true, tr("Oracle GraalVM {0} in {1}", version(graal), Model.home(graal)))
            dl != null -> Check("GraalVM", null, tr("will be downloaded from Oracle: {0}, under Oracle's licence (free to use)", gb(dl.size)), LICENCE)
            else -> Check("GraalVM", false, tr("none here"))
        }
        if (wts.running(w)) c += Check("Game", false, tr("quit it first"))
        return Ready(c, graal, dl, mods, size(mods.fit.isNotEmpty()).small)
    }

    /** Does [game] hold what a phone needs? An older PZ Optimization draws a black world there; one is not needed. */
    private fun forPhone(game: File): List<Check> = buildList {
        if (File(game, "natives/android/arm64-v8a").listFiles().orEmpty().none { it.name.endsWith(".so") }) add(Check("Game", false, tr("this version of the game brings no libraries for Android")))
        val (path, name) = settings("phone-needs").first().split(' ')
        add(if (!File(game, "pzopt").isDirectory) Check("Mod", null, tr("PZ Optimization is not in this worktree: the game as it is becomes the image"))
            else if (!Phone.knows(game, path, name)) Check("Mod", false, tr("this PZ Optimization is too old for a phone, the world would be black there: update it in this worktree first"))
            else Check("Mod", true, tr("this PZ Optimization knows the OpenGL of phones")))
    }

    private fun gb(b: Long) = "%.1f GB".format(java.util.Locale.ENGLISH, b / 1e9)

    /** Images are made for x86-64-v3, the processors since 2013 (Intel) and 2015 (AMD). */
    private fun cpu(): String? {
        if (os != "linux") return null            // Windows: an image says so itself when it starts
        val flags = flags() ?: return null
        return if (listOf("avx2", "bmi1", "bmi2", "fma", "f16c", "movbe").all { it in flags }) null else tr("too old: it has no AVX2")
    }
    private fun flags(): Set<String>? = pc.read("/proc/cpuinfo")?.lineSequence()?.firstOrNull { it.startsWith("flags") }?.substringAfter(':')?.trim()?.split(' ')?.toSet()

    /** Is there a C compiler that makes a program? The launcher installs none: that needs the administrator. */
    fun toolchain(): Check = when (os) {
        "windows" -> {
            val vc = vcvars()
            if (vc == null) Check("C++ tools", false, tr("install the Visual Studio Build Tools with \"Desktop development with C++\" (about 4 GB)"), BUILD_TOOLS)
            else tryCompile(vc)?.let { Check("C++ tools", false, tr("found, but they make no program: {0}. In the Visual Studio Installer tick \"Desktop development with C++\" with a Windows SDK", it), BUILD_TOOLS) }
                ?: Check("C++ tools", true, tr("Visual Studio's, in {0}", vc.path.substringBefore("\\VC\\")))
        }
        "macos" -> if (pc.run(listOf("xcode-select", "-p")).first != 0) Check("C tools", false, tr("install Apple's: open Terminal, type xcode-select --install"))
            else tryCompile(null)?.let { Check("C tools", false, tr("Apple's do not work: {0}", it)) } ?: Check("C tools", true, tr("Apple's command line tools"))
        else -> tryCompile(null)?.let { Check("C tools", false, install() + if (it == tr("gcc is missing")) "" else tr(" ({0})", it), if (steamOs()) STEAMOS_TOOLS else null) } ?: Check("C tools", true, tr("gcc, zlib and libstdc++"))
    }

    /** The Linux here and those it is made from, with spaces around: " steamos arch ". */
    private fun like(): String {
        val r = pc.read("/etc/os-release").orEmpty().lines().filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=').trim('"') }
        return " ${r["ID"]} ${r["ID_LIKE"]} "
    }
    private fun steamOs() = " steamos " in like()

    private fun install(): String {
        val like = like()
        return when {
            " steamos " in like -> tr("SteamOS comes without them, GET IT shows how. All four are needed: gcc glibc linux-api-headers zlib")   // its image has no /usr/include: gcc alone does not bring it back
            " debian " in like || " ubuntu " in like -> tr("install them: {0}", "sudo apt install build-essential zlib1g-dev")
            " fedora " in like || " rhel " in like -> tr("install them: {0}", "sudo dnf install gcc-c++ glibc-devel zlib-devel")
            " arch " in like -> tr("install them: {0}", "sudo pacman -S base-devel")
            " suse " in like || " opensuse " in like -> tr("install them: {0}", "sudo zypper install gcc-c++ glibc-devel zlib-devel")
            else -> tr("install gcc and g++, the C library's and zlib's development files")
        }
    }

    /** vcvars64.bat of the newest Visual Studio with the C++ tools, found as Microsoft says: vswhere. */
    fun vcvars(): File? {
        val root = pc.env("ProgramFiles(x86)") ?: "C:\\Program Files (x86)"
        val (exit, out) = pc.run(listOf("$root\\Microsoft Visual Studio\\Installer\\vswhere.exe", "-latest", "-products", "*", "-requires", "Microsoft.VisualStudio.Component.VC.Tools.x86.x64",
            "-property", "installationPath", "-utf8"))
        val at = out.trim().lines().lastOrNull()?.trim().orEmpty()
        return if (exit != 0 || at.isEmpty()) null else File("$at\\VC\\Auxiliary\\Build\\vcvars64.bat").takeIf { pc.exists(it.path) }
    }

    /** Why the compiler here makes no program, or null. */
    private fun tryCompile(vcvars: File?): String? {
        val d = Files.createTempDirectory("pzopt-cc").toFile()
        try {
            File(d, "t.c").writeText(if (os == "windows") "#include <windows.h>\nint main(void) { return GetTickCount() == 1; }\n" else "#include <stdio.h>\n#include <zlib.h>\nint main(void) { return zlibVersion() == 0; }\n")
            val (exit, out) = if (os == "windows") {
                File(d, "t.cmd").writeText("@echo off\r\ncall \"${vcvars!!.path}\" >nul\r\ncl /nologo t.c user32.lib\r\n")
                pc.run(listOf("cmd.exe", "/c", "t.cmd"), d)
            } else pc.run(listOf(if (os == "macos") "cc" else "gcc", "t.c", "-o", "t", "-lz") + (if (os == "linux") listOf("-lstdc++") else emptyList()), d)
            return when {
                exit == 0 -> null
                exit == -1 && os == "linux" -> tr("gcc is missing")
                else -> out.trim().lines().firstOrNull { "error" in it.lowercase() }?.trim()?.take(120) ?: tr("exit {0}", exit)
            }
        } finally { d.deleteRecursively() }
    }

    // --- GraalVM -----------------------------------------------------------------------------------------------

    class Download(val file: String, val size: Long, val sha256: String) { val url get() = "$ORACLE/$file" }

    private fun home(root: File) = File(root, "Contents/Home").takeIf { it.isDirectory } ?: root
    private fun version(g: File) = release(g)["GRAALVM_VERSION"] ?: "?"
    private fun release(g: File): Map<String, String> = runCatching { File(g, "release").readLines().filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=').trim('"') } }.getOrDefault(emptyMap())

    /** Oracle's GraalVM for Java 25 (the community one has neither G1 nor the profile). */
    private fun fits(g: File): Boolean = File(g, "bin/native-image" + if (os == "windows") ".cmd" else "").isFile && File(g, "bin/javac" + if (os == "windows") ".exe" else "").isFile &&
        release(g).let { it["GRAALVM_VERSION"] != null && it["JAVA_VERSION"].orEmpty().startsWith("25") && it["IMPLEMENTOR"].orEmpty().startsWith("Oracle") }

    /** One on this PC: the launcher's own, the one the environment names, or where systems put Javas. */
    fun graalvm(exactly: String? = null): File? {
        val user = System.getProperty("user.home")
        val places = listOf(File(own, "graalvm")) + when (os) {
            "windows" -> listOf(File(pc.env("ProgramFiles") ?: "C:\\Program Files", "Java"))
            "macos" -> listOf(File("/Library/Java/JavaVirtualMachines"), File(user, "Library/Java/JavaVirtualMachines"))
            else -> listOf(File("/usr/lib/jvm"), File("/opt"), File(user, ".sdkman/candidates/java"))
        }
        return (listOfNotNull(pc.env("GRAALVM_HOME"), pc.env("JAVA_HOME")).map(::File) + places.flatMap { d -> (d.listFiles() ?: emptyArray()).filter { it.isDirectory && !it.name.startsWith(".") }.sortedDescending() })
            .map(::home).firstOrNull { fits(it) && (exactly == null || version(it).substringBefore('+') == exactly) }
    }

    /** Downloads Oracle's archive, checks it against the sum this launcher was built with, unpacks it into the launcher's folder. */
    private fun fetch(d: Download, j: Job, b: Build): File {
        val dir = File(own, "graalvm").apply { mkdirs() }
        val part = File(dir, ".${d.file}")
        val tmp = File(dir, ".unpacking")
        try {
            val md = MessageDigest.getInstance("SHA-256")
            val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20)).followRedirects(HttpClient.Redirect.NORMAL).build()
            val r = client.send(HttpRequest.newBuilder(URI(d.url)).header("User-Agent", "pzopt-launcher").build(), HttpResponse.BodyHandlers.ofInputStream())
            if (r.statusCode() != 200) throw IOException(tr("Oracle's server answered {0} for {1}", r.statusCode(), d.file))
            r.body().use { s -> part.outputStream().use { o ->
                val buf = ByteArray(1 shl 20); var sum = 0L
                while (true) {
                    if (j.cancelled) throw CancellationException()
                    val n = s.read(buf); if (n < 0) break
                    o.write(buf, 0, n); md.update(buf, 0, n); sum += n
                    b.at(sum.toDouble() / d.size, tr("{0} of {1} MB", sum / 1_000_000, d.size / 1_000_000))
                }
            } }
            if (hex(md.digest()) != d.sha256) throw IOException(tr("the GraalVM download is not the file Oracle published (wrong checksum)"))
            if (tmp.exists()) wts.removeTree(tmp.toPath(), null)
            tmp.mkdirs()
            if (d.file.endsWith(".zip")) unzip(part, tmp) else b.run(listOf("tar", "-xzf", part.path, "-C", tmp.path), tmp, null)
            val root = tmp.listFiles()?.singleOrNull { it.isDirectory } ?: throw IOException(tr("the GraalVM archive holds something else"))
            val to = File(dir, root.name)
            if (to.exists()) wts.removeTree(to.toPath(), null)
            wts.rename(root, to)
            return home(to).also { if (!fits(it)) throw IOException(tr("the GraalVM archive holds something else")) }
        } finally {
            part.delete()
            runCatching { if (tmp.exists()) wts.removeTree(tmp.toPath(), null) }
        }
    }

    private fun unzip(zip: File, to: File) = ZipFile(zip).use { z ->
        for (e in z.entries()) {
            val f = to.toPath().resolve(e.name).normalize()
            if (!f.startsWith(to.toPath())) throw IOException(tr("the archive leads out of its folder"))
            if (e.isDirectory) Files.createDirectories(f) else { Files.createDirectories(f.parent); z.getInputStream(e).use { Files.copy(it, f, StandardCopyOption.REPLACE_EXISTING) } }
        }
    }

    // --- converting --------------------------------------------------------------------------------------------

    /** The builder's sources, and one name for them all: another launcher makes other images. */
    private val sources: List<String> by lazy { text("index.txt").lines().filter { it.isNotBlank() && !it.startsWith(ANDROID) } }
    /** What only an image for a phone needs beside them. */
    private val phoneSources: List<String> by lazy { text("index.txt").lines().filter { it.startsWith(ANDROID) } }
    private val phoneBuilder: String by lazy { sha(builder + phoneSources.joinToString("\n") { it + " " + Phone.sha(bytes(it)) }) }
    val builder: String by lazy { sha("$VERSION\n" + sources.joinToString("\n") { it + " " + sha(String(bytes(it), Charsets.ISO_8859_1)) }) }
    /** The names of settings.txt: [kind] built = compiled in, off = not possible in an image. */
    private fun settings(kind: String) = String(bytes(if (kind.startsWith("phone-")) "${ANDROID}settings.txt" else "settings.txt")).lines().filter { it.startsWith("$kind ") }.map { it.substringAfter(' ').trim() }
    private fun bytes(name: String) = (Native::class.java.getResourceAsStream("/native/$name") ?: throw IOException(tr("the launcher's jar lacks native/{0}", name))).use { it.readBytes() }
    private fun text(name: String) = String(bytes(name))

    /** A step's place in the bar, and the processes that run for it. */
    private inner class Build(val j: Job, val out: File, val box: (List<String>, File) -> List<String>) {
        var work: File? = null
        val began = System.currentTimeMillis()
        private var step = ""
        private var from = 0.0; private var to = 0.0
        private var said = ""
        init { j.total = 1000; out.parentFile.mkdirs(); out.writeText("") }

        fun say(line: String) = out.appendText(line + "\n")
        fun step(n: Int, what: String, from: Double, to: Double) {
            this.step = tr("step {0} of 5: {1}", n, tr(what)); this.from = from; this.to = to; said = ""
            out.appendText("\n=== ${time()} step $n of 5: $what\n")
            at(0.0, "")
        }
        fun time() = ((System.currentTimeMillis() - began) / 1000).let { "%d:%02d".format(it / 60, it % 60) }
        fun at(part: Double, say: String) {
            said = say
            j.done.set(((from + (to - from) * part.coerceIn(0.0, 1.0)) * 1000).toLong())
            tell()
        }
        private fun tell() { j.stage = step + (if (said.isEmpty()) "" else tr(", {0}", said)) + " · ${time()}"; wake() }

        /** Runs [cmd] with its output in build.log; [line] sees each line. Throws with a reason when it fails, stops it when cancelled. */
        fun run(cmd: List<String>, dir: File, inside: File?, env: Map<String, String> = emptyMap(), line: (String) -> Unit = {}) {
            if (j.cancelled) throw CancellationException()
            val all = if (inside != null) box(cmd, inside) else cmd
            out.appendText("> ${all.joinToString(" ") { if (' ' in it) "'$it'" else it }}\n")
            val pb = ProcessBuilder(all).directory(dir).redirectErrorStream(true)
            pb.environment().putAll(env)
            for (k in listOf("JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS", "JDK_JAVA_OPTIONS", "NATIVE_IMAGE_OPTIONS", "CLASSPATH", "LD_PRELOAD")) pb.environment().remove(k)
            val p = pb.start()
            // closing the launcher ends the build too, and takes its files away
            val end = Thread {
                p.descendants().toList().forEach { it.destroyForcibly() }; p.destroyForcibly()
                runCatching { p.waitFor(5, TimeUnit.SECONDS); work?.takeIf { pc.env("PZOPT_KEEP_NATIVE_WORK") == null }?.let { wts.removeTree(it.toPath(), null) } }
            }
            runCatching { Runtime.getRuntime().addShutdownHook(end) }
            p.outputStream.close()
            val last = ArrayDeque<String>()
            val reader = Thread({
                runCatching { java.io.FileOutputStream(out, true).use { o -> p.inputStream.bufferedReader().forEachLine { l ->
                    o.write((l + "\n").toByteArray())
                    synchronized(last) { last.addLast(l); if (last.size > 400) last.removeFirst() }
                    line(l)
                } } }
            }, "native-log").apply { isDaemon = true; start() }
            try {
                while (!p.waitFor(500, TimeUnit.MILLISECONDS)) {
                    if (j.cancelled) throw CancellationException()
                    tell()
                }
            } finally {
                if (p.isAlive) { p.descendants().toList().forEach { it.destroyForcibly() }; p.destroyForcibly(); p.waitFor(20, TimeUnit.SECONDS) }
                reader.join(5000)
                runCatching { Runtime.getRuntime().removeShutdownHook(end) }
            }
            if (j.cancelled) throw CancellationException()
            if (p.exitValue() != 0) throw IOException(why(p.exitValue(), synchronized(last) { last.toList() }))
        }
    }

    /** What went wrong, for a player: from the exit code and the last lines of a step. */
    internal fun why(exit: Int, last: List<String>): String {
        val text = last.joinToString("\n")
        return when {
            exit == 137 || exit == 143 || exit == 9 || "OutOfMemoryError" in text || "killed by" in text && "memory" in text || "There is insufficient memory" in text ->
                tr("not enough memory: close other programs and try again")
            "No space left on device" in text || "not enough space on the disk" in text -> tr("the disk is full")
            "unresolved external symbol" in text || "undefined reference" in text || "ld returned" in text || "LINK : fatal" in text -> tr("the C tools could not put the program together")
            "lld: error" in text -> tr("the parts of the program do not fit together: ") + last.first { "lld: error" in it }.substringAfter("error: ").take(120)
            else -> last.lastOrNull { it.startsWith("Error:") || it.startsWith("Fatal error") || "Exception" in it && !it.trimStart().startsWith("at ") || ": error:" in it }?.trim()?.take(200) ?: tr("exit {0}", exit)
        } + tr(" (all of it is in the log)")
    }

    /** Converts [w]: checks again, downloads GraalVM when there is none, builds, and switches the image on. The image that was there stays until the new one is done. */
    fun convert(w: Worktree, phone: Boolean = false) {
        val j = Job(if (phone) "CONVERTING FOR THE PHONE" else "CONVERTING", w.name)
        val fails = if (phone) failedPhone else failed
        wts.work(j, tr("{0} is not converted", w.name)) {
            fails.remove(w.dir.path)
            try { build(w, j, phone) } catch (t: Throwable) { fails[w.dir.path] = if (t is CancellationException) "" else t.message ?: "$t"; throw t } finally { forget(w) }
        }
    }

    /** The last conversion's failure; "" = cancelled, null = none. */
    val failed = ConcurrentHashMap<String, String>()
    val failedPhone = ConcurrentHashMap<String, String>()

    private fun build(w: Worktree, j: Job, phone: Boolean) {
        val game = w.game ?: throw IOException(tr("no game in {0}", Model.home(w.copyRoot)))
        val work = File(w.dir, ".native-work")
        if (work.exists()) wts.removeTree(work.toPath(), null)
        j.stage = tr("looking at this PC"); wake()
        val r = ready(w, phone)
        r.checks.firstOrNull { it.ok == false }?.let { throw IOException(tr("{0}: {1}", tr(it.name), it.text)) }
        val was = fingerprint(w, phone)
        val mods = r.mods.fit
        File(work, "tmp").mkdirs()
        val size = size(mods.isNotEmpty())
        val scope = scope(size)
        var graal: File? = r.graal
        val b = Build(j, File(logs(w), if (phone) "build-phone.log" else "build.log")) { cmd, dir ->
            val inner = if (os == "linux" && w.sandbox) Sandbox.tool(cmd, dir, listOfNotNull(game, graal, Phone.linker(own).takeIf { phone && it.isDirectory }) + (if (w.game != null) listOf(File(w.zomboid, "mods"), File(w.zomboid, "pzopt")) else emptyList()) + mods.map { it.jar.parentFile }, work) else cmd
            scope + inner
        }
        b.work = work
        try {
            b.out.appendText("PZ Optimization launcher, native image of a worktree${if (phone) " for an Android phone" else ""}, ${LocalDateTime.now().withNano(0)}\nsystem $os ${pc.arch} ${System.getProperty("os.version")}, ${pc.memory()}\n" +
                r.checks.joinToString("") { "${if (it.ok == false) "NO " else "ok "} ${it.name}: ${it.text}\n" } + "Java mods in: ${mods.joinToString { it.id }}; left out: ${r.mods.out.joinToString { "${it.id} (${it.problem})" }}\nbuilder: ${size.heap} MB heap, ${size.limit / 1_000_000} MB in all\n")
            val linker = phone && !Phone.hasLinker(own)
            b.step(1, "GraalVM", 0.0, if (graal == null) 0.25 else 0.0)
            if (graal == null) graal = fetch(r.download!!, j, b)
            val g = graal!!
            val base1 = if (r.graal == null) 0.25 else 0.0
            val base0 = if (linker) base1 + 0.02 else base1
            if (linker) {
                b.step(1, "Google's linker for Android", base1, base0)
                Phone.fetch(own, cancelled = { j.cancelled }) { b.at(it.toDouble() / Phone.DOWNLOAD, tr("{0} of {1} MB", it / 1_000_000, Phone.DOWNLOAD / 1_000_000)) }
            }
            fun part(p: Double) = base0 + (1 - base0) * p
            val gc = collector(version(g))
            fun bin(n: String) = File(g, "bin/$n" + if (os == "windows") ".exe" else "").path

            // the builder itself
            b.step(2, "the game and PZ Optimization", part(0.0), part(0.01))
            val parts = File(work, "src/$ANDROID")
            for (s in sources + if (phone) phoneSources else emptyList()) File(work, "src/$s").let { f -> f.parentFile.mkdirs(); f.writeBytes(bytes(s)) }
            fun src(d: String) = File(work, "src/$d").walkTopDown().filter { it.extension == "java" }.map { it.path }.sorted().toList()
            val out = File(work, "bin").apply { mkdirs() }
            val agent = File(game, "pzopt/agent/pzopt-agent.jar")
            val hasPzopt = File(game, "pzopt/overrides").isDirectory && agent.isFile
            b.run(listOf(bin("javac"), "-proc:none", "-nowarn", "-d", out.path) + (if (hasPzopt) listOf("-cp", agent.path) else emptyList()) + (src("build") + if (phone) src("${ANDROID}build") else emptyList()).filter { hasPzopt || "pzoptagent" !in it }, work, work)
            b.run(listOf(bin("javac"), "-proc:none", "-nowarn", "-d", File(work, "slim").path) + src("slim") + (if (phone) src("${ANDROID}slim") else emptyList()), work, work)
            val spec = File(work, "spec.properties")
            val p = Properties()
            p["game"] = game.path; p["work"] = work.path; p["os"] = os; p["pzopt"] = "$hasPzopt"
            for ((n, m) in mods.withIndex()) { p["mod.$n.id"] = m.id; p["mod.$n.pkg"] = m.pkg; p["mod.$n.jar"] = m.jar.path }
            val sep = File.pathSeparator
            if (phone) { p["graalvm"] = g.path; p["lwjgl"] = Phone.LWJGL }
            spec.outputStream().use { p.store(it, null) }
            fun java(cp: List<String>, main: String, vararg opts: String) = listOf(bin("java"), "-Xmx3g", "-XX:+UseSerialGC", "-Djava.io.tmpdir=${File(work, "tmp")}", "-Djava.awt.headless=true", "-Duser.home=$work", *opts, "-cp", cp.joinToString(sep), "pzni.build.$main", spec.path)
            b.run(java(listOf(out.path) + (if (hasPzopt) listOf(agent.path, File(game, "pzopt/overrides").path) else emptyList()) + File(game, "projectzomboid.jar").path, "Base", "-Dpzopt.userOptionsFile=${File(w.zomboid, "pzopt/options.ini")}"), game, work)

            // the mods' changes
            b.step(3, if (mods.isEmpty()) "what the game looks up by name" else "the Java mods", part(0.01), if (mods.isEmpty()) part(0.02) else part(0.18))
            val jars = mods.map { it.jar.path }
            val base = File(work, "base.jar").path
            if (mods.isNotEmpty()) {
                val aj = File(work, "agent.jar")
                val mf = java.util.jar.Manifest().apply { mainAttributes.putValue("Manifest-Version", "1.0"); mainAttributes.putValue("Premain-Class", "pzni.build.Bake"); mainAttributes.putValue("Can-Redefine-Classes", "true"); mainAttributes.putValue("Can-Retransform-Classes", "true") }
                java.util.jar.JarOutputStream(aj.outputStream(), mf).use { z ->
                    for (f in out.walkTopDown().filter { it.isFile }) { z.putNextEntry(java.util.zip.ZipEntry(f.relativeTo(out).path.replace('\\', '/'))); z.write(f.readBytes()); z.closeEntry() }
                }
                var n = 0
                b.run(java(listOf(aj.path, base) + jars, "Bake", "-javaagent:${aj.path}", "--enable-native-access=ALL-UNNAMED", "--add-exports=java.base/jdk.internal.misc=ALL-UNNAMED"), work, work) { if ("Transformed: " in it) b.at(++n / 260.0, tr("{0} classes", n)) }
            }
            val shim = File(work, "shim").apply { mkdirs() }
            b.run(listOf(bin("javac"), "-proc:none", "-nowarn", "-cp", (listOf(base) + jars).joinToString(sep), "-d", shim.path) + src("image") + (if (phone) src("${ANDROID}image") else emptyList()) + (if (mods.isNotEmpty()) src("image-zb") else emptyList()), work, work)
            b.run(java(listOf(out.path, base) + jars, "Finish"), work, work)
            if (phone) {
                b.run(java(listOf(out.path, File(work, "app.jar").path), "Phone"), work, work)
                p["game"] = File(work, "libs").path                          // Meta reads the libraries' texts: the phone's
                spec.outputStream().use { p.store(it, null) }
            }
            b.run(java(listOf(out.path, File(work, "app.jar").path), "Meta"), work, work)
            File(work, "meta/recorded").mkdirs()
            File(work, "meta/recorded/reachability-metadata.json").writeBytes(java.util.zip.GZIPInputStream(File(work, "src/recorded.json.gz").inputStream()).use { it.readBytes() })

            b.step(4, "compiling", if (mods.isEmpty()) part(0.02) else part(0.18), part(0.98))
            val made = File(work, "image").apply { mkdirs() }
            val args = File(work, "image.args")
            args.writeText(options(work, made, size, gc, phone).joinToString("\n") { quote(it) } + "\n")
            val env = mapOf("MALLOC_ARENA_MAX" to "2", "TMPDIR" to File(work, "tmp").path, "TMP" to File(work, "tmp").path, "TEMP" to File(work, "tmp").path)
            val cmd = if (os != "windows") listOf(File(g, "bin/native-image").path, "@${args.path}") else {
                // the C++ tools' environment first; idle priority, which what it starts inherits
                val bat = File(work, "image.cmd")
                bat.writeText("@echo off\r\nchcp 65001 >nul\r\ncall \"${vcvars()!!.path}\" >nul\r\nstart \"\" /low /b /wait cmd /c \"\"${File(g, "bin/native-image.cmd")}\" @\"${args.path}\"\"\r\nexit /b %errorlevel%\r\n")
                listOf("cmd.exe", "/c", bat.path)
            }
            if (phone) return finishPhone(w, game, work, parts, cmd, env, gc, version(g), was, b, ::part)
            val exe = File(made, exe(w).name)
            for (go in 1..2) {
                b.run(cmd, work, work, env) { l -> Regex("^\\[(\\d)/8] ").find(l)?.let { m -> m.groupValues[1].toInt().let { b.at(PHASES[it].first, tr(PHASES[it].second)) } } }
                if (!exe.isFile) throw IOException(tr("no program came out (all of it is in build.log)"))
                // the builder leaves a kind of VarHandle unresolved now and then: such an image plays a third slower (ImageCheck)
                b.at(1.0, tr("looking it over"))
                val hits = ImageCheck.hits(exe)
                b.out.appendText("look at the image: ${if (hits == null) "not possible for this system" else if (hits.isEmpty()) "good" else "slow VarHandles of ${hits.entries.joinToString { "${it.key} (${it.value})" }}"}\n")
                if (hits.isNullOrEmpty()) break
                if (go == 2) { log(tr("{0}: the native image came out slower than it could be, twice; converting it again may help", w.name), Tone.BAD); break }
                exe.delete(); b.step(4, "compiling once more, the first one came out slow", if (mods.isEmpty()) part(0.02) else part(0.18), part(0.98))
            }

            b.step(5, "putting it in place", part(0.98), 1.0)
            exe.setExecutable(true)
            for (f in made.listFiles()!!) if (f.isDirectory || f.extension in setOf("txt", "h", "pdb", "json")) { if (f.isDirectory) wts.removeTree(f.toPath(), null) else f.delete() }   // the builder's reports
            val branch = Properties().apply { File(work, "branch.properties").takeIf { it.isFile }?.inputStream()?.use { load(it) } }
            val q = Properties()
            q["made"] = LocalDateTime.now().withNano(0).toString(); q["gc"] = gc; q["graalvm"] = version(g)
            q["mods"] = mods.joinToString("|") { it.name }; q["left-out"] = r.mods.out.joinToString("|") { it.name }
            for ((k, v) in branch) q["branch.$k"] = v
            for ((k, v) in was) q["from.$k"] = v
            File(made, PROPS).outputStream().use { q.store(it, "PZ Optimization launcher: what this native image was made from") }
            if (dir(w).exists()) wts.removeTree(dir(w).toPath(), null)
            wts.rename(made, dir(w))
            wts.set(w, "image", true)
            b.at(1.0, "")
            b.out.appendText("\ndone in ${b.time()}\n")
            died.remove(w.dir.path)
            log(tr("{0} is a native image now, made in {1}: PLAY starts it, Java stays one switch away", w.name, b.time()), Tone.GOOD)
        } catch (t: Throwable) {
            runCatching { b.out.appendText("\n${if (t is CancellationException) "cancelled" else "failed: ${t.message}"} after ${b.time()}\n") }
            throw t
        } finally {
            if (pc.env("PZOPT_KEEP_NATIVE_WORK") == null) runCatching { wts.removeTree(work.toPath(), null) }
        }
    }

    /** The end of the way for a phone: native-image writes an object file, the linker makes the library of it, and the package is put together. */
    private fun finishPhone(w: Worktree, game: File, work: File, parts: File, cmd: List<String>, env: Map<String, String>, gc: String, graalvm: String, was: Map<String, String>, b: Build, part: (Double) -> Double) {
        fun props(f: File) = Properties().apply { f.takeIf { it.isFile }?.inputStream()?.use { load(it) } }
        b.run(cmd, work, work, env) { l -> Regex("^\\[(\\d)/8] ").find(l)?.let { m -> m.groupValues[1].toInt().let { b.at(PHASES[it].first, PHASES[it].second) } } }
        val svm = File(work, "tmp").listFiles().orEmpty().firstOrNull { File(it, "libpzgame.o").isFile } ?: throw IOException(tr("no program came out (all of it is in build-phone.log)"))
        b.at(1.0, tr("linking"))
        val lib = File(work, "phone/lib").apply { mkdirs() }
        val so = File(lib, "libpzgame.so")
        b.run(Phone.link(own, parts, svm, so), work, work)
        File(svm, "libpzgame.o").delete()
        val stubs = File(Phone.linker(own), "sysroot").walkTopDown().filter { it.extension == "so" }.toList()
        Phone.look(so, stubs)?.let { throw IOException(tr("the image is not usable: {0}", it)) }
        File(parts, "lib").listFiles().orEmpty().forEach { it.copyTo(File(lib, it.name), true) }

        b.step(5, "packing", part(0.98), 1.0)
        val build = props(File(game, "pzopt/build-info.properties"))
        val version = props(File(work, "phone.properties")).getProperty("version")
        val commit = build.getProperty("commit")?.removeSuffix("-dirty")?.take(8)
        val name = version + when { !File(game, "pzopt").isDirectory -> ""; commit == null -> " + PZ Optimization"; else -> " + PZ Optimization $commit" }
        val branch = props(File(work, "branch.properties")).let { q -> q.stringPropertyNames().associateWith { q.getProperty(it) } }
        val files = LinkedHashMap<String, File>()
        for (f in lib.listFiles().orEmpty().sortedBy { it.name != "libpzgame.so" }) files["lib/${f.name}"] = f
        for (p in Phone.files(game, settings("phone-leave"))) files["files/$p"] = File(game, p)
        val head = linkedMapOf<String, Any?>("format" to 1, "type" to "zomdroid-native-image", "name" to name, "madeBy" to "PZ Optimization Launcher ${SelfUpdate.VERSION_HERE}", "madeAt" to Phone.now(),
            "game" to linkedMapOf("version" to version, "revision" to revision(game), "jarSha256" to sha(File(game, "projectzomboid.jar"))),
            "abi" to "arm64-v8a", "minSdk" to Phone.API, "library" to "lib/libpzgame.so", "mainClass" to "pzni/Start",
            "vmArgs" to Phone.arguments(gc, (settings("off") + settings("phone-off")).map { "-Dpzopt.$it=false" } + settings("phone-set").map { "-Dpzopt.$it" }, branch, "made ${LocalDateTime.now().withNano(0)} with GraalVM $graalvm, $gc"),
            "minHeapMb" to 2048, "heapMb" to 3072)
        val made = File(work, "package").apply { mkdirs() }
        val file = "zomdroid-" + name.lowercase().replace(Regex("[^a-z0-9.]+"), "-") + ".zip"
        Phone.pack(File(made, file), head, files, { b.j.cancelled }) { b.at(it, "") }
        val q = Properties()
        q["made"] = LocalDateTime.now().withNano(0).toString(); q["gc"] = gc; q["graalvm"] = graalvm; q["file"] = file; q["name"] = name
        for ((k, v) in was) q["from.$k"] = v
        File(made, Phone.PROPS).outputStream().use { q.store(it, "PZ Optimization launcher: what this package was made from") }
        if (phoneDir(w).exists()) wts.removeTree(phoneDir(w).toPath(), null)
        wts.rename(made, phoneDir(w))
        b.at(1.0, "")
        b.say("\n${files.size} files, ${File(phoneDir(w), file).length() / 1_000_000} MB: phone/$file\ndone in ${b.time()}")
        log(tr("{0}: the package for the phone is ready, made in {1}. SHOW it in WORKTREES, copy it to the phone and import it in Zomdroid", w.name, b.time()), Tone.GOOD)
    }

    private fun quote(s: String) = if (s.any { it.isWhitespace() || it == '"' || it == '\\' }) "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\"" else s

    /** Low priority, and on Linux a memory limit of its own: the build dies before the PC does. */
    private fun scope(size: Size): List<String> {
        if (os == "windows") return emptyList()      // its heap is fixed, its priority set in image.cmd
        val a = ArrayList<String>()
        fun has(n: String) = listOf("/usr/bin/", "/bin/", "/run/current-system/sw/bin/").any { pc.exists(it + n) }
        if (os == "linux") {
            val limit = listOf("systemd-run", "--user", "--scope", "--quiet", "--collect", "-p", "MemoryMax=${size.limit}", "-p", "MemorySwapMax=0", "--")
            if (has("systemd-run") && pc.run(limit + "true").first == 0) a += limit
            if (has("choom")) a += listOf("choom", "-n", "800", "--")
            if (has("ionice")) a += listOf("ionice", "-c", "3")
        }
        if (has("nice")) a += listOf("nice", "-n", "19")
        return a
    }

    /**
     * The image's garbage collector. "frame" is the project's own (native/gc, made from GraalVM's GPL serial one): it collects with several
     * threads and cleans up old objects beside the game, on every system, but it fits one GraalVM only. G1 exists only in images for Linux.
     * The serial one is what is left. PZOPT_NATIVE_GC=frame|G1|serial: to try another.
     */
    internal fun collector(graalvm: String): String {
        val fits = graalvm.substringBefore('+') == FRAME_FOR
        return when (pc.env("PZOPT_NATIVE_GC")) {
            "serial" -> "serial"
            "G1" -> if (os == "linux") "G1" else "serial"
            "frame" -> if (fits) "frame" else throw IOException("the frame collector is for GraalVM $FRAME_FOR, not $graalvm")
            else -> if (fits) "frame" else if (os == "linux") "G1" else "serial"
        }
    }

    /** The builder's memory: [heap] MB for its objects, and [limit] bytes for all of it, where the system can hold it to that. */
    class Size(val heap: Int, val limit: Long) {
        /** Little memory: it collects often, with the collector that needs least itself. */
        val small get() = heap < 6000
    }

    /** As much as the PC can spare, up to what makes the build no faster. Below the least it would only collect and never finish. */
    internal fun size(mods: Boolean): Size {
        val (all, free) = pc.memory()
        val most = if (all > 24_000_000_000L && (free ?: 0L) > 16_000_000_000L) 10_000 else 7_500            // many Java mods can need more than 7.5 GB
        val spare = (free ?: (all * 3 / 4)) - BESIDE
        val heap = pc.env("PZOPT_NATIVE_HEAP")?.toIntOrNull() ?: ((spare / 1_048_576).toInt() / 100 * 100).coerceIn(least(mods), most)
        return Size(heap, heap * 1_048_576L + OUTSIDE)
    }
    private fun least(mods: Boolean) = if (mods) LEAST_MODS else LEAST
    private fun need(mods: Boolean) = least(mods) * 1_048_576L + BESIDE

    /** What native-image is told. */
    internal fun options(work: File, made: File, size: Size = size(false), gc: String = collector(FRAME_FOR), phone: Boolean = false): List<String> = buildList {
        val linux = os == "linux" && !phone
        add("-J-Xmx${size.heap}m"); add("-J-XX:+UseCompactObjectHeaders")
        if (size.small) for (o in listOf("-XX:-UseParallelGC", "-XX:+UseSerialGC", "-Xmn400m")) add("-J$o")
        add("-J-XX:GCTimeLimit=80"); add("-J-XX:GCHeapFreeLimit=5")
        for (o in listOf("--add-opens=java.base/java.lang.invoke", "--add-opens=jdk.graal.compiler/jdk.graal.compiler.code", "--add-exports=org.graalvm.nativeimage.builder/com.oracle.svm.hosted", "--add-exports=org.graalvm.nativeimage.builder/com.oracle.svm.hosted.code") + if (phone) listOf("--add-exports=org.graalvm.nativeimage.builder/com.oracle.svm.hosted.c") else emptyList()) add("-J$o=ALL-UNNAMED")
        add("--no-fallback"); add("-cp"); add(File(work, "app.jar").path + File.pathSeparator + File(work, "slim").path)
        add("-H:+UnlockExperimentalVMOptions")
        // the two that made the build need 9 GB instead of 5: a static initialiser it tried to run itself, with loops written out to
        // millions of steps before it gave up, and a source line kept for every machine instruction (Slim.java lets go of them)
        add("-H:SimulateClassInitializerMaxLoopIterations=100"); add("--features=pzni.slim.Slim,pzfix.VarForms" + if (phone) ",pzni.slim.Android" else "")
        add("-H:ConfigurationFileDirectories=" + (listOf("generated", "recorded") + if (phone) listOf("phone") else emptyList()).joinToString(",") { File(work, "meta/$it").path })
        add("-H:TempDirectory=" + File(work, "tmp").path)
        add("--enable-native-access=ALL-UNNAMED"); add("--add-exports=java.base/jdk.internal.misc=ALL-UNNAMED")
        add("--initialize-at-build-time=org.xml.sax.helpers.DefaultHandler,org.xml.sax.helpers.LocatorImpl")
        add("-H:+AddAllCharsets"); add("--enable-url-protocols=http,https,jar"); add("-H:+ReportExceptionStackTraces")
        add("-O3")
        if (phone) addAll(Phone.options(work, File(work, "src/$ANDROID")))
        else if (pc.arch == "x64") add("-march=x86-64-v3")            // "native" and v4 compute some of the game's floats differently
        if (linux) {
            val have = flags().orEmpty()
            CPU.filter { it.second in have }.takeIf { it.isNotEmpty() }?.let { add("-H:CPUFeatures=" + it.joinToString(",") { f -> f.first }) }
            crt(File(work, "crt"))?.let { add("-H:NativeLinkerOption=-B${it.path}/") }
        }
        if (os == "windows") for (o in listOf("/SUBSYSTEM:WINDOWS", "/ENTRY:mainCRTStartup", "/STACK:8388608")) add("-H:NativeLinkerOption=$o")    // no console window
        when (gc) {
            "G1" -> add("--gc=G1")
            "frame" -> {
                add("--configurations-path"); add(File(work, "src/gc").path); add("--macro:frame-gc")
                if (linux && pc.arch == "x64") {        // as measured (2026-12-28): the inner loop of a pause in C, smaller cards, objects fetched ahead
                    add("-J-Dpzgc.card=256"); add("-J-Dpzgc.c=true"); add("-H:CLibraryPath=" + File(work, "src/gc/linux-x64").path)
                    add("-H:FrameFetchLoops=2"); add("-H:FrameFetchDepth=2"); add("-H:+FrameClassTable")
                }
            }
            else -> { add("--gc=serial"); add("-H:InitialCollectionPolicy=BySpaceAndTime") }      // the policy SERIAL's options are for
        }
        if (File(work, "src/profile.iprof.gz").isFile) {
            val f = File(work, "game.iprof")
            f.writeBytes(java.util.zip.GZIPInputStream(File(work, "src/profile.iprof.gz").inputStream()).use { it.readBytes() })
            add("--pgo=${f.path}")
        }
        pc.env("PZOPT_NATIVE_OPTIONS")?.let { addAll(it.split(' ')) }            // for trying things out
        add("--parallelism=${Runtime.getRuntime().availableProcessors().coerceIn(2, if (size.small) 4 else 8)}")
        add("-o"); add(File(made, if (phone) "libpzgame" else "ProjectZomboid64").path)
        add("pzni.Start")
    }

    /** The C library's start files without the note of the processor they were built for: with it another PC may refuse the image. */
    private fun crt(to: File): File? {
        to.mkdirs()
        for (n in listOf("Scrt1.o", "crt1.o", "crti.o", "crtn.o")) {
            val at = pc.run(listOf("gcc", "-print-file-name=$n")).second.trim()
            if (!at.startsWith("/") || pc.run(listOf("objcopy", "--remove-section", ".note.gnu.property", at, File(to, n).path)).first != 0) return null
        }
        return to
    }

    // --- playing -----------------------------------------------------------------------------------------------

    /** Images that ended by themselves right after their start: worktree folder -> what happened. The page asks what to do. */
    val died = ConcurrentHashMap<String, String>()

    /** Does PLAY start the image? Reads files. When it is switched on and does not fit any more the log says so: Java starts. */
    fun plays(w: Worktree): Boolean {
        if (!w.image) return false
        val i = look(w)
        if (i == null) { log(tr("{0}: its native image is gone, starting with Java", w.name), Tone.BAD); return false }
        if (i.stale.isEmpty()) return true
        log(tr("{0}: {1}{2}, so its native image is out of date. Starting with Java; convert again in WORKTREES", w.name, i.stale[0],
            if (i.stale.size > 1) tr(" (+{0} more)", i.stale.size - 1) else ""), Tone.BAD)
        return false
    }

    /** An image was started: [exit] when it ended within its first seconds. Keeps what it said where the player finds it. */
    fun noted(w: Worktree, exit: Int?) {
        val at = File(logs(w), "start.log")
        runCatching { at.parentFile.mkdirs(); if (exit != null) Files.copy(w.launchLog.toPath(), at.toPath(), StandardCopyOption.REPLACE_EXISTING) }
        if (exit == null || exit == 0) return
        val said = runCatching { at.useLines { l -> l.lastOrNull { "Exception" in it && !it.trimStart().startsWith("at ") || it.startsWith("Fatal") || "Error:" in it || "CPU" in it && "feature" in it } } }.getOrNull()?.trim()?.take(160)
        died[w.dir.path] = tr("exit {0}", exit) + if (said == null) "" else tr(": {0}", said)
        log(tr("the native image of {0} ended while it started ({1}). Java still works: see WORKTREES", w.name, died[w.dir.path]), Tone.BAD)
        wake()
    }

    /** The image's own options, for what Java gets in the game's starter file. */
    fun arguments(w: Worktree): List<String> {
        val p = props(w) ?: throw IOException(tr("no native image in {0}", Model.home(dir(w))))
        val g1 = p.getProperty("gc") == "G1"
        val a = ArrayList<String>()
        for (o in vmArgs(w.game!!)) when {
            o.startsWith("-D") -> a += o
            o.startsWith("-Xms") || o.startsWith("-Xmx") -> a += o
            g1 && o.startsWith("-XX:") && o.drop(4).trimStart('+', '-').substringBefore('=') in G1 -> a += if (o == "-XX:MaxTenuringThreshold=0") "-XX:MaxTenuringThreshold=1" else o
        }
        if (!g1) {
            if (p.getProperty("gc") != "frame") a += SERIAL else a += frame(Runtime.getRuntime().availableProcessors())
            // the long stop comes when the heap is full: as much of it as the PC has to spare
            val least = pc.memory().first.let { if (it > 24_000_000_000L) 6144 else if (it > 12_000_000_000L) 4096 else 3072 }
            val i = a.indexOfLast { it.startsWith("-Xmx") }
            if (i < 0) a += "-Xmx${least}m" else if (mb(a[i].drop(4)) < least) a[i] = "-Xmx${least}m"
        }
        // the last one counts; a start size above it would end the image before its first line
        a.lastOrNull { it.startsWith("-Xmx") }?.let { max -> a.removeAll { it.startsWith("-Xms") && mb(it.drop(4)) > mb(max.drop(4)) } }
        pc.env("PZOPT_NATIVE_ARGUMENTS")?.let { a += it.split(' ') }
        a += "-XX:MissingRegistrationReportingMode=Warn"
        a += "-Dcom.sun.xml.bind.v2.bytecode.ClassTailor.noOptimize=true"
        // what makes classes while the game runs has nothing to do here; an update would not reach the image
        for (k in settings("off")) a += "-Dpzopt.$k=false"
        for (k in p.stringPropertyNames().filter { it.startsWith("branch.") }.sorted()) a += "-D${k.removePrefix("branch.")}=${p.getProperty(k)}"
        a += "-Dpzni.about=made ${p.getProperty("made")} with GraalVM ${p.getProperty("graalvm")}, ${p.getProperty("gc")}"
        a += "-Dpzni.zombiebuddy=policy=allow-all,config_dir=${zombieBuddy(w).path}"
        return a
    }

    /** The frame collector's options, as measured on Linux and macOS (2026-12-28). With processors to spare its threads wait awake for the next pause; on a small PC they sleep. */
    internal fun frame(processors: Int): List<String> = buildList {
        addAll(listOf("-XX:FrameReserveChunks=64", "-XX:+FrameRootTable", "-XX:+FrameParallelStacks", "-XX:FrameHoleBatch=8"))
        if (os == "linux" && pc.arch == "x64") addAll(listOf("-XX:+FrameInC", "-XX:FrameCFetch=3"))
        if (processors >= 12 && os == "linux") add("-XX:FrameGCThreads=16")
        if (processors >= if (os == "macos") 8 else 12) addAll(listOf("-XX:-FrameNaps", "-XX:FrameWakeSpin=1000"))
    }

    private fun mb(size: String): Long {
        val n = size.dropLastWhile { !it.isDigit() }.toLongOrNull() ?: return Long.MAX_VALUE
        return when (size.last().lowercaseChar()) { 'g' -> n * 1024; 'm' -> n; 'k' -> n / 1024; else -> n shr 20 }
    }

    /** Where a worktree's ZombieBuddy keeps its files: in its own user folder, not in the player's home. */
    fun zombieBuddy(w: Worktree) = File(w.zomboid, "zombie_buddy")

    /** The Java options in [game]'s starter: ProjectZomboid64.json, on macOS the app's Info.plist. */
    internal fun vmArgs(game: File): List<String> {
        if (os == "macos") {
            val app = game.parentFile.parentFile
            val plist = runCatching { File(app, "Contents/Info.plist").readText() }.getOrDefault("")
            val list = Regex("<key>JVMOptions</key>\\s*<array>(.*?)</array>", RegexOption.DOT_MATCHES_ALL).find(plist)?.groupValues?.get(1).orEmpty()
            return Regex("<string>(.*?)</string>").findAll(list).map { it.groupValues[1].replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&").replace("\$APP_ROOT", app.path) }.toList()
        }
        val j = runCatching { Json.parse(File(game, "ProjectZomboid64.json").readText()) }.getOrNull()
        val out = ArrayList<String>()
        fun walk(v: Any?) {
            if (v !is Map<*, *>) return
            (v["vmArgs"] as? List<*>)?.forEach { if (it is String) out += it }
            v.values.forEach(::walk)                       // "windows": {"10.0.17134": {"vmArgs": [...]}}
        }
        walk(j)
        return out
    }

    private fun worker(name: String, f: () -> Unit) { Thread(f, name).apply { isDaemon = true }.start() }

    companion object {
        const val PROPS = "native.properties"
        /** The folder of the jar's native/ only an image for a phone needs. */
        private const val ANDROID = "android/"
        /** Raise it when [options] or the steps change what an image is: images made before are out of date then. */
        private const val VERSION = 1
        const val ZOMBIEBUDDY = "me.zed_0xff.zombie_buddy"
        /** Java mods seen working in an image although they name what one cannot do. */
        private val KNOWN_GOOD = setOf("viewpoint")
        private const val LEAST = 3_800                      // MB of heap: 3,400 of them are in use at the worst moment
        private const val LEAST_MODS = 5_300                 // Viewpoint: 4,820
        private const val OUTSIDE = 1_400_000_000L           // what the builder needs beside its heap: its own code, the C tools
        private const val BESIDE = OUTSIDE + 500_000_000L    // and what the desktop keeps
        private const val MIN_MEMORY = 7_000_000_000L        // an "8 GB" PC shows 7.3 to 8.6e9
        private const val WORK_DISK = 4_000_000_000L
        private const val GRAAL_DISK = 1_800_000_000L
        const val LICENCE = "https://www.oracle.com/downloads/licenses/graal-free-license.html"
        const val STEAMOS_TOOLS = "https://github.com/xD3I/PZ_Optimization/blob/master/docs/guide/install.md#c-tools-on-a-steam-deck"
        const val BUILD_TOOLS = "https://visualstudio.microsoft.com/visual-cpp-build-tools/"
        private const val ORACLE = "https://download.oracle.com/graalvm/25/archive"
        /** GraalVM 25.0.3, the sums Oracle publishes beside the files (2026-12-26). There is none for Intel Macs. */
        val DOWNLOADS = mapOf(
            "linux-x64" to Download("graalvm-jdk-25.0.3_linux-x64_bin.tar.gz", 380_030_696, "1b5296613c3d12521d594e1c99302df88d8e1f07d74ab7983dbf572000b92c7c"),
            "windows-x64" to Download("graalvm-jdk-25.0.3_windows-x64_bin.zip", 362_006_770, "8678e147a7e3c32eca47f1466d199b5c7346c9aad2ee55b51ebdf504d6ea7c72"),
            "macos-aarch64" to Download("graalvm-jdk-25.0.3_macos-aarch64_bin.tar.gz", 354_857_012, "a3f02287883d76b18b2b80de56b0be5729acb3c04b81d4b0b0fdfcfd935228f3"))
        /** After each of native-image's eight phases: how much is done, and what comes next (it names a phase when it is over). */
        private val PHASES = listOf(0.0 to "starting", 0.015 to "reading what the game can reach", 0.33 to "preparing", 0.35 to "parsing methods", 0.45 to "inlining methods",
            0.46 to "compiling methods", 0.91 to "laying out", 0.97 to "writing the program", 1.0 to "")
        private val CPU = listOf("AES" to "aes", "CLMUL" to "pclmulqdq", "ADX" to "adx", "ERMS" to "erms", "AMD_3DNOW_PREFETCH" to "3dnowprefetch")
        /** The GraalVM native/gc is compiled for: it uses the builder's inner classes. */
        const val FRAME_FOR = "25.0.3"
        private val G1 = setOf("MaxGCPauseMillis", "MaxTenuringThreshold", "G1UseAdaptiveIHOP", "InitiatingHeapOccupancyPercent", "G1MixedGCCountTarget", "G1HeapWastePercent", "AlwaysPreTouch")
        /**
         * For images with the serial collector, measured on Linux (2026-12-26, bench route at full speed): as native-image sets it, it stopped
         * the game for 0.8 to 1.2 s one to four times in 35 s. Told to look at the time it spends and with few new objects at once: 20 to 70 ms
         * once or twice a second, and 1.1 s only when the heap is full, after 100 s with 3 GB. Smaller stops come more often: 32 MB 22 ms,
         * 64 MB 29 ms, 128 MB 46 ms, 1 GB 266 ms in the middle.
         */
        val SERIAL = listOf("-XX:MaxNewSize=64m", "-XX:PercentTimeInIncrementalCollection=98")
    }
}
