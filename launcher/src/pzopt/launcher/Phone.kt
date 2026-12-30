package pzopt.launcher

import java.io.ByteArrayOutputStream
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
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.concurrent.CancellationException
import java.util.zip.CRC32
import java.util.zip.Inflater
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * What a native image for an Android phone has that one for this PC has not: the linker, the builder's options, the package Zomdroid imports
 * (one ZIP: image.json, lib/, files/). The steps themselves are Native's.
 *
 * Nothing on the PC makes ARM code but GraalVM: it writes one object file (-H:+ExitAfterRelocatableImageWrite) with the sizes of Android's C
 * structures from the launcher's jar (native/android/cap), and Google's linker puts it together with Java's own C code (native/android/static).
 * So no NDK, no C compiler and no ARM emulator are asked for. How the parts in the jar are made: launcher/android/build.sh.
 */
internal object Phone {
    /** A file inside Google's NDK archive: where its data lies. Only these are fetched, 25 of 722 MB. */
    class Part(val path: String, val at: Long, val packed: Int, val size: Int, val sha256: String)

    const val NDK = "https://dl.google.com/android/repository/android-ndk-r28c-linux.zip"
    const val LICENCE = "https://developer.android.com/studio/terms"
    /** The Android version whose C library is linked against: 11. */
    const val API = 30
    /** The game's LWJGL the libraries in native/android/lib are built from; the builder refuses another. */
    const val LWJGL = "3.4.1"
    const val PROPS = "phone.properties"
    private const val SYSROOT = "sysroot/usr/lib/aarch64-linux-android/$API"
    private const val CLANG = "lib/clang/19/lib/linux"

    /** android-ndk-r28c/toolchains/llvm/prebuilt/linux-x86_64/..., as measured in Google's archive (sha256 dfb20d39...552f). */
    val PARTS = listOf(
        Part("bin/lld", 510_029_860, 24_079_152, 60_914_016, "0bb0398c038e4c8b5e01e61061f6d9349961fb495efb4cbf2552e36058acf0be"),
        Part("lib/libxml2.so.2", 132_393_612, 642_834, 1_567_368, "4fc24be34c419b1041b4648c3fe52f6375df4bbac2a81463c5c0473dd46ce250"),
        Part("$CLANG/libclang_rt.builtins-aarch64-android.a", 256_380_067, 56_394, 494_764, "9c94855d5c2e6db3797dc4b45fc4122927bd508944ac8ca4f4519c68a58f2ab1"),
        Part("$CLANG/aarch64/libunwind.a", 275_340_617, 23_046, 91_152, "cee1176cb585dbd90891470f8c40ae913922515edb225698d819290fc0132787"),
        Part("$SYSROOT/crtbegin_so.o", 393_628_664, 1_080, 3_648, "a587f0e6d22f128663e4585c2cafeff5fa897c51a70f6dff86f4e4e472bc9f1a"),
        Part("$SYSROOT/crtend_so.o", 393_633_573, 231, 840, "60ac71634f21a7b2ba70e0c60deaaeee2058f4aa06b7000dc63677771a87c3b6"),
        Part("$SYSROOT/libc.so", 393_533_473, 81_419, 240_296, "73ff2a95bf0d41580e916bcbd3098e9caf37ea92801a41a820f187370a70c2de"),
        Part("$SYSROOT/libm.so", 393_494_694, 17_018, 53_704, "b9399e8d5e054f8fc5052c354500470e857950cc88f45816c6c46b9ebab454aa"),
        Part("$SYSROOT/libdl.so", 393_615_054, 2_623, 12_808, "6b7c20127519af57a28f6e033c1edd4462401c9b683147225926669d34366f46"),
        Part("$SYSROOT/libz.so", 393_513_256, 6_978, 23_200, "0c5c6c292a86ae0c7c1833013415bea90f1246175709b65cdc250d2d9b5789de"))
    val DOWNLOAD = PARTS.sumOf { it.packed.toLong() }

    /** Why no image for a phone can be made on this system, or null. The builder puts the file code of the system it runs on into the image. */
    fun problem(os: String, arch: String): String? = if (os == "linux" && arch == "x64") null else tr("images for a phone can be made on a Linux PC only")

    fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    fun sha(b: ByteArray) = hex(MessageDigest.getInstance("SHA-256").digest(b))

    // --- the linker ----------------------------------------------------------------------------------------------

    fun linker(own: File) = File(own, "android-linker")
    /** By size only: each was checked when it was written, and written under another name first. */
    fun hasLinker(own: File) = PARTS.all { File(linker(own), it.path).length() == it.size.toLong() }

    /** Gets what is missing out of Google's archive. */
    fun fetch(own: File, url: String = NDK, parts: List<Part> = PARTS, cancelled: () -> Boolean, at: (Long) -> Unit) {
        val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20)).followRedirects(HttpClient.Redirect.NORMAL).build()
        var sum = 0L
        for (p in parts) {
            val to = File(linker(own), p.path)
            if (to.length() == p.size.toLong()) { sum += p.packed; at(sum); continue }
            val r = client.send(HttpRequest.newBuilder(URI(url)).header("User-Agent", "pzopt-launcher").header("Range", "bytes=${p.at}-${p.at + p.packed - 1}").build(), HttpResponse.BodyHandlers.ofInputStream())
            r.body().use { s ->
                if (r.statusCode() != 206) throw IOException(tr("Google's server answered {0} for a part of its linker", r.statusCode()))
                val packed = ByteArrayOutputStream(p.packed); val buf = ByteArray(1 shl 18)
                while (packed.size() <= p.packed) {
                    if (cancelled()) throw CancellationException()
                    val n = s.read(buf); if (n < 0) break
                    packed.write(buf, 0, n); at(sum + packed.size())
                }
                val out = inflate(packed.toByteArray(), p.size)
                if (out == null || sha(out) != p.sha256) throw IOException(tr("the linker's download is not the file Google published (wrong checksum: {0})", p.path))
                to.parentFile.mkdirs()
                val part = File(to.path + ".part")
                part.writeBytes(out)
                if (p.path.startsWith("bin/")) part.setExecutable(true)
                Files.move(part.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            }
            sum += p.packed
        }
    }

    /** Exactly [size] bytes, or null. */
    private fun inflate(b: ByteArray, size: Int): ByteArray? {
        val i = Inflater(true)
        return try {
            i.setInput(b)
            val out = ByteArray(size); var n = 0
            while (n < size) { val k = i.inflate(out, n, size - n); if (k == 0) break; n += k }
            if (n == size && (i.finished() || i.inflate(ByteArray(1)) == 0)) out else null
        } catch (_: java.util.zip.DataFormatException) { null } finally { i.end() }
    }

    // --- the image -----------------------------------------------------------------------------------------------

    /** What native-image is told beside what it is told for a PC; [parts] = native/android, unpacked. */
    fun options(work: File, parts: File): List<String> = listOf(
        "-J-Dsvm.platform=org.graalvm.nativeimage.Platform\$ANDROID_AARCH64", "-J-Djdk.internal.foreign.CABI=LINUX_AARCH_64", "-J--patch-module=org.graalvm.nativeimage.foreign=${File(work, "foreign")}",
        "--libc=bionic", "-H:-CheckToolchain", "-H:+ForeignAPISupport", "-H:-UseContainerSupport", "-H:CLibraryPath=${File(parts, "static")}",
        "-H:+UseCAPCache", "-H:-NewCAPCache", "-H:CAPCacheDir=${File(parts, "cap")}",       // the answers a C compiler and a phone would give
        "-H:+ExitAfterRelocatableImageWrite", "--shared")

    /** From the object file native-image left in its temporary folder to libpzgame.so, as clang calls the linker for Android; 16 KB pages are asked for by newer phones. */
    fun link(own: File, parts: File, svm: File, to: File): List<String> {
        // what native-image names when it calls the linker itself; the rest, all of Java's own C functions, stays inside
        val exports = File(svm, "exports").apply { writeText("{ global: JNI_CreateJavaVM; JNI_GetCreatedJavaVMs; JNI_GetDefaultJavaVMInitArgs; JNU_*; jio_*; graal_*; JVM_IsStaticallyLinked; __svm_*; IsolateEnterStub__*; run_main; sbom*; local: *; };\n") }
        val l = linker(own); val sys = File(l, SYSROOT); val static = File(parts, "static")
        return listOf(File(l, "bin/lld").path, "-flavor", "gnu", "-EL", "--fix-cortex-a53-843419", "-z", "now", "-z", "relro", "-z", "max-page-size=16384", "-z", "noexecstack", "-z", "text", "--hash-style=gnu", "--eh-frame-hdr",
            "-m", "aarch64linux", "-shared", "-soname", to.name, "--gc-sections", "--no-undefined", "-s", "--version-script=$exports", "-u", "JNI_CreateJavaVM", "-o", to.path,
            File(sys, "crtbegin_so.o").path, File(svm, "libpzgame.o").path) +
            listOf("libchelper", "extnet", "nio", "net", "management_ext", "management", "java", "zip", "jvm").map { File(static, "lib$it.a").path } +
            listOf("-L$sys", "-lz", "-ldl", "-lc", "--as-needed", "-lm", "--no-as-needed", File(l, "$CLANG/libclang_rt.builtins-aarch64-android.a").path, File(l, "$CLANG/aarch64/libunwind.a").path, File(sys, "crtend_so.o").path)
    }

    /** What is wrong with a finished library, or null: ARM, 16 KB pages, the two ways in, nothing asked for that Android's own libraries (or [stubs]) do not have. */
    fun look(so: File, stubs: List<File>): String? = try {
        val e = Elf(so)
        val known = stubs.flatMap { Elf(it).defined }.toSet()
        val missing = e.undefined - known
        when {
            e.machine != 183 -> tr("it is not for ARM")
            e.align.any { it < 16384 } -> tr("its parts lie closer than 16 KB")
            "JNI_CreateJavaVM" !in e.defined -> tr("it cannot be started: JNI_CreateJavaVM is not in it")
            missing.isNotEmpty() -> tr("Android has no {0}", missing.sorted().take(5).joinToString())
            else -> null
        }
    } catch (t: Exception) { tr("it cannot be read ({0})", t.message) }

    /** The names a 64-bit library gives and asks for. */
    class Elf(f: File) {
        val machine: Int
        val align = ArrayList<Long>()
        val needed = ArrayList<String>()
        val defined = HashSet<String>()
        val undefined = HashSet<String>()
        init {
            java.io.RandomAccessFile(f, "r").use { r ->
                val head = at(r, 0, 64)
                if (head.getInt(0) != 0x464c457f || head.get(4).toInt() != 2) throw IOException(tr("no 64-bit library"))
                machine = head.getShort(18).toInt()
                val ph = at(r, head.getLong(32), head.getShort(56) * 56)
                for (i in 0 until head.getShort(56)) if (ph.getInt(i * 56) == 1) align += ph.getLong(i * 56 + 48)
                val n = head.getShort(60).toInt()
                val sh = at(r, head.getLong(40), n * 64)
                fun section(i: Int) = at(r, sh.getLong(i * 64 + 24), sh.getLong(i * 64 + 32).toInt())
                for (i in 0 until n) {
                    val type = sh.getInt(i * 64 + 4)
                    if (type != 11 && type != 6) continue               // the dynamic symbols, the dynamic section
                    val names = section(sh.getInt(i * 64 + 40)); val s = section(i)
                    fun name(o: Int): String { var k = o; while (names.get(k).toInt() != 0) k++; return String(names.array(), o, k - o, Charsets.ISO_8859_1) }
                    if (type == 6) { for (k in 0 until s.capacity() / 16) if (s.getLong(k * 16) == 1L) needed += name(s.getLong(k * 16 + 8).toInt()) }
                    else for (k in 1 until s.capacity() / 24) if (s.getShort(k * 24 + 6).toInt() != 0) defined += name(s.getInt(k * 24)) else if (s.get(k * 24 + 4).toInt() shr 4 != 2) undefined += name(s.getInt(k * 24))      // 2: weak
                }
            }
        }
        private fun at(r: java.io.RandomAccessFile, o: Long, n: Int): java.nio.ByteBuffer {
            if (n < 0 || o < 0 || o + n > r.length()) throw IOException(tr("cut off"))
            r.seek(o); return java.nio.ByteBuffer.wrap(ByteArray(n).also { r.readFully(it) }).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        }
    }

    /** The package's vmArgs. The host adds the heap, its folders and where the libraries are, after these. [off]: settings no image can have. */
    fun arguments(gc: String, off: List<String>, branch: Map<String, String>, about: String): List<String> =
        (if (gc == "frame") listOf("-XX:FrameReserveChunks=64", "-XX:+FrameRootTable", "-XX:+FrameParallelStacks", "-XX:FrameHoleBatch=8") else Native.SERIAL) + listOf(
            "-XX:MissingRegistrationReportingMode=Warn", "-Djava.awt.headless=true", "-Dzomboid.steam=0", "-Dzomboid.znetlog=1", "-Dorg.lwjgl.system.allocator=system",
            "-Dorg.lwjgl.util.NoHashChecks=true",                              // the libraries are the launcher's own builds
            "-Dcom.sun.xml.bind.v2.bytecode.ClassTailor.noOptimize=true") + off + branch.toSortedMap().map { "-D${it.key}=${it.value}" } + "-Dpzni.about=$about"

    // --- the package ---------------------------------------------------------------------------------------------

    /** PZ Optimization's files the game reads from its folder (pictures, shaders, Lua): [out] = starts of paths left out. Its classes are in the image. */
    fun files(game: File, out: List<String>): List<String> {
        val list = File(game, "pzopt-installed.txt").takeIf { it.isFile } ?: return emptyList()
        return list.readLines().map { it.substringBeforeLast(' ').trim().replace('\\', '/') }.filter { p ->
            p.startsWith("media/") && ".." !in p.split('/') && !p.endsWith(".so") && out.none { p.startsWith(it) } && File(game, p).isFile
        }.distinct().sorted()
    }

    /**
     * Writes the ZIP: [head] = image.json without its entries, [files] = path in the package -> file. image.json comes first, so a wrong package
     * is refused at once. Under another name until it is complete.
     */
    fun pack(to: File, head: Map<String, Any?>, files: Map<String, File>, cancelled: () -> Boolean = { false }, at: (Double) -> Unit = {}) {
        val part = File(to.parentFile, ".${to.name}.part")
        val total = files.values.sumOf { it.length() }.coerceAtLeast(1) * 2
        var sum = 0L
        fun read(f: File, each: (ByteArray, Int) -> Unit) = f.inputStream().use { s ->
            val b = ByteArray(1 shl 20)
            while (true) { if (cancelled()) throw CancellationException(); val n = s.read(b); if (n < 0) break; each(b, n); sum += n; at(sum.toDouble() / total) }
        }
        to.parentFile.mkdirs()
        try {
            val sums = files.mapValues { (_, f) -> val md = MessageDigest.getInstance("SHA-256"); val crc = CRC32(); read(f) { b, n -> md.update(b, 0, n); crc.update(b, 0, n) }; hex(md.digest()) to crc.value }
            val json = Json.text(head + ("entries" to files.map { (p, f) -> mapOf("path" to p, "size" to f.length(), "sha256" to sums[p]!!.first) })) + "\n"
            ZipOutputStream(part.outputStream().buffered(1 shl 20)).use { z ->
                fun entry(name: String) = ZipEntry(name).apply { time = 315_532_800_000L }
                z.putNextEntry(entry("image.json")); z.write(json.toByteArray()); z.closeEntry()
                for ((p, f) in files) { z.putNextEntry(entry(p)); read(f) { b, n -> z.write(b, 0, n) }; z.closeEntry() }
            }
            Files.move(part.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } finally { part.delete() }
    }

    fun now(): String = Instant.now().truncatedTo(ChronoUnit.SECONDS).toString()

    /** Is [text] in the class [path] of [game]? Says whether the mod there knows a thing, without asking for its version. */
    fun knows(game: File, path: String, text: String): Boolean = runCatching { text in String(File(game, path).readBytes(), Charsets.ISO_8859_1) }.getOrDefault(false)
}
