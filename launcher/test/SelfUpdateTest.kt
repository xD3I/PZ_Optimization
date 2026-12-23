package pzopt.launcher

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** The launcher's own update: which release it takes, and that only a whole, right download changes anything. */
fun main() {
    var failed = 0
    fun check(what: String, ok: Boolean) { println((if (ok) "ok    " else "FAIL  ") + what); if (!ok) failed++ }
    val base = "https://github.com/xD3I/PZ_Optimization/releases/download/"
    fun asset(v: String?, url: String = base + "t/pzopt-launcher.zip", name: String = "pzopt-launcher.zip") =
        mapOf<String, Any?>("name" to name, "label" to v?.let { "PZ Optimization launcher $it (Windows, Linux, macOS)" }, "browser_download_url" to url, "digest" to "sha256:abc")

    val o = SelfUpdate.offerOf(listOf(asset("20261224-0100-aaaaaaa", name = "install.sh"), asset("20261224-0712-855a1a68")))
    check("a release's launcher is known by its label", o?.version == "20261224-0712-855a1a68" && o.sha256 == "abc")
    check("no label, a build of a changed tree, another place: no offer", listOf(asset(null), asset("dev-x"), asset("20261224-0712-855a1a68", "https://example.com/pzopt-launcher.zip")).all { SelfUpdate.offerOf(listOf(it)) == null })
    fun of(vararg v: String) = v.map { SelfUpdate.Offer(it, base, null) }
    check("the newest wins, whatever release it came in", SelfUpdate.newest(of("20261220-0100-aaaaaaa", "20261225-0100-bbbbbbb", "20261224-0100-ccccccc"), "20261224-0712-855a1a68")?.version == "20261225-0100-bbbbbbb")
    check("the same or an older one is no update", SelfUpdate.newest(of("20261224-0712-855a1a68", "20261220-0100-aaaaaaa"), "20261224-0712-855a1a68") == null)
    check("a developer's build is left alone", SelfUpdate.newest(of("20991224-0712-855a1a68"), "dev-20261224-0712-855a1a68") == null)

    fun zip(vararg e: Pair<String, String>) = ByteArrayOutputStream().also { b -> ZipOutputStream(b).use { z -> for ((n, t) in e) { z.putNextEntry(ZipEntry(n)); z.write(t.toByteArray()); z.closeEntry() } } }.toByteArray()
    fun sha(b: ByteArray) = java.security.MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
    val tmp = Files.createTempDirectory("self-update").toFile()
    val dir = File(tmp, "app").apply { mkdirs() }
    for (n in listOf("pzopt-launcher.jar", "pzopt-launcher.cmd", "pzopt-launcher.bash", "README.txt")) File(dir, n).writeText("old")
    File(dir, "game.txt").writeText("mine")
    fun now() = dir.listFiles()!!.sortedBy { it.name }.joinToString { "${it.name}=${it.readText()}" }
    val before = now()
    val good = zip("pzopt-launcher/pzopt-launcher.jar" to "new", "pzopt-launcher/pzopt-launcher.cmd" to "new", "pzopt-launcher/pzopt-launcher.bash" to "new", "pzopt-launcher/README.txt" to "new",
        "../evil" to "x", "pzopt-launcher/../../evil" to "x", "pzopt-launcher/game.txt" to "x")
    check("a damaged download changes nothing", runCatching { SelfUpdate.apply(good, "00", dir) }.isFailure && runCatching { SelfUpdate.apply(good.copyOf(good.size / 2), null, dir) }.isFailure && now() == before)
    check("a download without the launcher changes nothing", runCatching { SelfUpdate.apply(zip("pzopt-launcher/README.txt" to "new"), null, dir) }.isFailure && now() == before)
    SelfUpdate.apply(good, sha(good), dir)
    check("the files are new, the jar waits beside the one in use, the player's file stays",
        now() == "README.txt=new, game.txt=mine, pzopt-launcher.bash=new, pzopt-launcher.cmd=new, pzopt-launcher.jar=old, pzopt-launcher.jar.new=new")
    check("nothing outside the folder", tmp.listFiles()!!.map { it.name } == listOf("app") && File(dir, "pzopt-launcher.bash").canExecute())
    tmp.deleteRecursively()
    println(if (failed == 0) "all passed" else "$failed failed")
    if (failed > 0) kotlin.system.exitProcess(1)
}
