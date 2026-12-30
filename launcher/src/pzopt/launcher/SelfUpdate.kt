package pzopt.launcher

import java.io.ByteArrayInputStream
import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.time.Duration
import java.util.zip.ZipInputStream

/**
 * The launcher's own update: it is a program of its own, with its own version (launcher/VERSION) and its own GitHub releases, tagged
 * launcher-v<version>. An update replaces the one file it is (app/main.go says where that is); the next start is the new version.
 */
class SelfUpdate(private val os: String, private val log: (String, Tone) -> Unit, private val wake: () -> Unit) {
    class Offer(val version: String, val url: String, val sha256: String?)

    val version: String = VERSION_HERE
    /** The executable this was started from; null = not from one (a developer's build). */
    val exe: File? = (System.getenv("PZOPT_LAUNCHER_EXE") ?: System.getProperty("pzopt.launcher.exe"))?.let(::File)?.takeIf { it.isFile }
    @Volatile var offer: Offer? = null
        private set
    @Volatile var busy = false
        private set
    /** Downloaded: the next start is the new version. */
    @Volatile var ready = false
        private set

    private val client by lazy { HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).connectTimeout(Duration.ofSeconds(8)).build() }
    private fun request(url: String, limit: Duration) = HttpRequest.newBuilder(URI(url)).header("User-Agent", "pzopt-launcher").timeout(limit).build()

    /** Asks GitHub (a worker): the tags first, since the launcher's releases stand among the many of PZ Optimization. */
    fun look() {
        if (exe == null) return
        val api = "https://api.github.com/repos/xD3I/PZ_Optimization"
        fun get(path: String): Any? {
            val r = client.send(request("$api/$path", Duration.ofSeconds(8)), HttpResponse.BodyHandlers.ofString())
            return if (r.statusCode() == 200) Json.parse(r.body()) else null
        }
        @Suppress("UNCHECKED_CAST")
        for (v in newer((get("git/matching-refs/tags/$TAG") as? List<Map<String, Any?>>).orEmpty().mapNotNull { (it["ref"] as? String)?.removePrefix("refs/tags/$TAG") }, version)) {
            offer = offerOf(get("releases/tags/$TAG$v") as? Map<String, Any?> ?: continue, asset(os, System.getProperty("os.arch"))) ?: continue
            break
        }
        wake()
    }

    fun download() {
        val o = offer ?: return
        val to = exe ?: return
        if (busy || ready) return
        busy = true
        Thread({
            try {
                val r = client.send(request(o.url, Duration.ofMinutes(10)), HttpResponse.BodyHandlers.ofInputStream())
                val got = r.body().use { check(r.statusCode() == 200) { tr("GitHub answered {0}", r.statusCode()) }; it.readNBytes(MOST + 1) }
                put(got, o.sha256, o.url.endsWith(".zip"), to)
                ready = true
                log(tr("the new launcher ({0}) is ready: it starts the next time", o.version), Tone.GOOD)
            } catch (t: Throwable) {
                log(tr("the launcher's update did not work: {0}", t.message ?: t.javaClass.simpleName), Tone.BAD)
            } finally { busy = false; wake() }
        }, "self-update").apply { isDaemon = false }.start()
    }

    /** Starts the new version; the caller closes this one. */
    fun restart(): Boolean = runCatching {
        ProcessBuilder(exe!!.path).redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start()
    }.onFailure { log(tr("cannot start it again: {0}", it.message), Tone.BAD) }.isSuccess

    companion object {
        const val TAG = "launcher-v"
        private val APP = listOf("MacOS/PZ Optimization", "Info.plist", "Resources/icon.icns", "_CodeSignature/CodeResources")
        private const val MOST = 256 shl 20
        private const val FROM = "https://github.com/xD3I/PZ_Optimization/releases/download/$TAG"
        val VERSION_HERE: String = SelfUpdate::class.java.getResource("/version.txt")?.readText()?.trim() ?: "0"
        private val VERSION = Regex("(\\d{1,6})\\.(\\d{1,6})\\.(\\d{1,6})(?:-beta\\.(\\d{1,6}))?")

        /** The file pack.sh makes for this system. */
        fun asset(os: String, arch: String) = when (os) {
            "windows" -> "PZ-Optimization-Launcher.exe"
            "macos" -> if (arch == "aarch64") "PZ-Optimization-Launcher-Mac.zip" else "PZ-Optimization-Launcher-Mac-Intel.zip"
            else -> "PZ-Optimization-Launcher-Linux"
        }

        /** Numbers to compare: 1.2.0-beta.3 comes before 1.2.0. */
        private fun key(v: String): List<Int>? = VERSION.matchEntire(v)?.groupValues?.drop(1)?.map { it.ifEmpty { "${Int.MAX_VALUE}" }.toInt() }

        private val ORDER = Comparator<List<Int>> { a, b -> a.indices.firstOrNull { a[it] != b[it] }?.let { a[it].compareTo(b[it]) } ?: 0 }

        /** Of [found] what is newer than [mine], the newest first; a beta only for the ones who have one. */
        fun newer(found: List<String>, mine: String): List<String> {
            val me = key(mine) ?: return emptyList()
            return found.mapNotNull { v -> key(v)?.let { v to it } }.filter { (v, k) -> ORDER.compare(k, me) > 0 && ("-beta" !in v || "-beta" in mine) }
                .sortedWith { a, b -> ORDER.compare(b.second, a.second) }.map { it.first }
        }

        fun offerOf(release: Map<String, Any?>, asset: String): Offer? {
            val a = (release["assets"] as? List<*>).orEmpty().filterIsInstance<Map<*, *>>().firstOrNull { it["name"] == asset } ?: return null
            val url = (a["browser_download_url"] as? String)?.takeIf { it.startsWith(FROM) } ?: return null
            return Offer((release["tag_name"] as? String ?: return null).removePrefix(TAG), url, (a["digest"] as? String)?.takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:"))
        }

        /** Checks what was downloaded and puts it in the place of [exe]; [zip] = the macOS app. */
        fun put(got: ByteArray, sha256: String?, zip: Boolean, exe: File) {
            check(got.size <= MOST) { tr("the download is too big") }
            val sum = MessageDigest.getInstance("SHA-256").digest(got).joinToString("") { "%02x".format(it) }
            check(sha256 == null || sha256.equals(sum, true)) { tr("the download is damaged") }
            // the macOS app: its program, and beside it what its signature is about
            val app = HashMap<String, ByteArray>()
            if (zip) ZipInputStream(ByteArrayInputStream(got)).use { z ->
                for (e in generateSequence { z.nextEntry }) e.name.substringAfter(".app/Contents/", "").let { if (it in APP) app[it] = z.readNBytes(MOST) }
            }
            val program = if (zip) app.remove(APP[0]) else got
            // a Windows, a Linux or a macOS program, not a page that says no
            fun starts(vararg b: Int) = program != null && program.size > 1 shl 16 && b.indices.all { program[it] == b[it].toByte() }
            check(starts(0x4d, 0x5a) || starts(0x7f, 0x45, 0x4c, 0x46) || starts(0xcf, 0xfa, 0xed, 0xfe)) { tr("the download is not the launcher") }
            fun replace(f: File, b: ByteArray) {
                val part = File(f.path + ".new")
                try {
                    part.writeBytes(b)
                    if (f == exe) part.setExecutable(true)
                    Files.move(part.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING)
                } finally { part.delete() }
            }
            replace(exe, program!!)
            val contents = exe.absoluteFile.parentFile.parentFile
            if (contents?.name == "Contents") for ((n, b) in app) replace(File(contents, n).also { it.parentFile.mkdirs() }, b)
        }
    }
}
