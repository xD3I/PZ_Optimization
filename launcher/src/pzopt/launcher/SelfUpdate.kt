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
 * The launcher's own update. A release carries pzopt-launcher.zip (launcher/pack.sh) whose label holds the launcher's version,
 * `<yyyymmdd>-<hhmm>-<commit>` of the last change to it; the jar holds the same in version.txt. The new files go beside the running
 * ones; the jar, which Windows keeps locked, as pzopt-launcher.jar.new, which the starter puts in place at the next start.
 */
class SelfUpdate(private val os: String, private val log: (String, Tone) -> Unit, private val wake: () -> Unit) {
    class Offer(val version: String, val url: String, val sha256: String?)

    /** "dev..." = built from a changed tree: never updated. */
    val version: String = SelfUpdate::class.java.getResource("/version.txt")?.readText()?.trim() ?: "dev"
    /** Where the launcher runs from; null = not from an unpacked or installed copy (a build folder has no README). */
    private val dir: File? = runCatching { File(SelfUpdate::class.java.protectionDomain.codeSource.location.toURI()) }.getOrNull()
        ?.takeIf { it.name == JAR }?.parentFile?.takeIf { File(it, starter(os)).isFile && File(it, "README.txt").isFile && Files.isWritable(it.toPath()) }
    @Volatile var offer: Offer? = null
        private set
    @Volatile var busy = false
        private set
    /** Downloaded: the next start is the new version. */
    @Volatile var ready = false
        private set

    fun look(found: List<Offer>) { offer = if (dir == null) null else newest(found, version) }

    fun download() {
        val o = offer ?: return
        val to = dir ?: return
        if (busy || ready) return
        busy = true
        Thread({
            try {
                val client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).connectTimeout(Duration.ofSeconds(10)).build()
                val r = client.send(HttpRequest.newBuilder(URI(o.url)).header("User-Agent", "pzopt-launcher").timeout(Duration.ofMinutes(5)).build(), HttpResponse.BodyHandlers.ofInputStream())
                val zip = r.body().use { check(r.statusCode() == 200) { "GitHub answered ${r.statusCode()}" }; it.readNBytes(MOST + 1) }
                check(zip.size <= MOST) { "the download is too big" }
                apply(zip, o.sha256, to)
                ready = true
                log("the new launcher (${o.version}) is ready: it starts the next time", Tone.GOOD)
            } catch (t: Throwable) {
                log("the launcher's update did not work: ${t.message ?: t.javaClass.simpleName}", Tone.BAD)
            } finally { busy = false; wake() }
        }, "self-update").apply { isDaemon = false }.start()
    }

    /** Starts the new version; the caller closes this one. */
    fun restart(): Boolean = runCatching {
        val s = File(dir!!, starter(os)).path
        ProcessBuilder(if (os == "windows") listOf("cmd", "/c", "start", "/min", "", s) else listOf("bash", s))
            .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start()
    }.onFailure { log("cannot start it again: ${it.message}", Tone.BAD) }.isSuccess

    companion object {
        const val ASSET = "pzopt-launcher.zip"
        private const val JAR = "pzopt-launcher.jar"
        private const val MOST = 64 shl 20
        private const val FROM = "https://github.com/xD3I/PZ_Optimization/releases/download/"
        private val FILES = setOf(JAR, "pzopt-launcher.cmd", "pzopt-launcher.bash", "README.txt", "launcher.sh", "launcher.ps1", "app.png", "app.ico")
        private val VERSION = Regex("\\b(\\d{8}-\\d{4})-[0-9a-f]{7,40}\\b")

        fun starter(os: String) = if (os == "windows") "pzopt-launcher.cmd" else "pzopt-launcher.bash"

        /** The launcher among a release's files (GitHub's JSON); null = it has none, or one without a version. */
        fun offerOf(assets: List<Map<String, Any?>>): Offer? {
            val a = assets.firstOrNull { it["name"] == ASSET } ?: return null
            val v = VERSION.find(a["label"] as? String ?: "")?.value ?: return null
            val url = (a["browser_download_url"] as? String)?.takeIf { it.startsWith(FROM) } ?: return null
            return Offer(v, url, (a["digest"] as? String)?.takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:"))
        }

        /** The newest of [found] when it is newer than [version]: by when it was made, not by the release it came in. */
        fun newest(found: List<Offer>, version: String): Offer? {
            val mine = VERSION.matchEntire(version)?.groupValues?.get(1) ?: return null
            return found.maxByOrNull { it.version.take(13) }?.takeIf { it.version.take(13) > mine }
        }

        /** Checks the zip and puts its files into [dir]: nothing changes unless all of it is right. */
        fun apply(zip: ByteArray, sha256: String?, dir: File) {
            val sum = MessageDigest.getInstance("SHA-256").digest(zip).joinToString("") { "%02x".format(it) }
            check(sha256 == null || sha256.equals(sum, true)) { "the download is damaged" }
            val got = HashMap<String, ByteArray>()
            ZipInputStream(ByteArrayInputStream(zip)).use { z ->
                while (true) {
                    val e = z.nextEntry ?: break
                    val name = e.name.removePrefix("pzopt-launcher/")
                    if (name in FILES) got[name] = z.readNBytes(MOST + 1).also { check(it.size <= MOST) { "$name is too big" } }
                }
            }
            check(got.keys.containsAll(listOf(JAR, "pzopt-launcher.cmd", "pzopt-launcher.bash"))) { "the download is not the launcher" }
            for ((name, b) in got.entries.sortedBy { it.key == JAR }) {
                val part = File(dir, "$name.part").toPath()
                Files.write(part, b)
                if (name.endsWith("sh")) part.toFile().setExecutable(true)
                Files.move(part, File(dir, if (name == JAR) "$JAR.new" else name).toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        }
    }
}
