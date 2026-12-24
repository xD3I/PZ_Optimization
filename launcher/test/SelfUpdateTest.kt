package pzopt.launcher

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** The launcher's own update: which release it takes, and that only a whole, right download replaces the program. */
fun main() {
    var failed = 0
    fun check(what: String, ok: Boolean) { println((if (ok) "ok    " else "FAIL  ") + what); if (!ok) failed++ }

    fun newer(mine: String, vararg found: String) = SelfUpdate.newer(found.toList(), mine)
    check("newer ones, the newest first, by number", newer("0.9.0", "0.9.1", "0.10.0", "0.9.0", "0.8.7") == listOf("0.10.0", "0.9.1"))
    check("a beta is offered to a beta, and the finished version after it", newer("1.2.0-beta.2", "1.2.0-beta.10", "1.2.0", "1.2.0-beta.1") == listOf("1.2.0", "1.2.0-beta.10"))
    check("a finished version is not offered a beta", newer("1.2.0", "1.3.0-beta.1") == emptyList<String>())
    check("what is no version is left out", newer("1.0.0", "x", "2.0", "9.9.9-rc1", "99999999999.0.0") == emptyList<String>() && newer("0", "1.0.0").isEmpty())

    val base = "https://github.com/xD3I/PZ_Optimization/releases/download/launcher-v1.0.0/"
    val linux = SelfUpdate.asset("linux", "amd64")
    fun release(url: String = base + linux, name: String = linux) = mapOf<String, Any?>("tag_name" to "launcher-v1.0.0",
        "assets" to listOf(mapOf("name" to "other"), mapOf("name" to name, "browser_download_url" to url, "digest" to "sha256:abc")))
    check("a release's file for this system", SelfUpdate.offerOf(release(), linux)?.let { it.version == "1.0.0" && it.sha256 == "abc" && it.url == base + linux } == true)
    check("no file for this system, or one from another place: no offer", SelfUpdate.offerOf(release(name = "x"), linux) == null && SelfUpdate.offerOf(release("https://example.com/$linux"), linux) == null)

    fun sha(b: ByteArray) = java.security.MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
    fun program(vararg head: Int) = ByteArray(100_000).also { b -> head.forEachIndexed { i, v -> b[i] = v.toByte() } }
    fun zip(name: String, b: ByteArray) = ByteArrayOutputStream().also { o -> ZipOutputStream(o).use { z -> z.putNextEntry(ZipEntry("PZ Optimization.app/Contents/Info.plist")); z.closeEntry()
        z.putNextEntry(ZipEntry(name)); z.write(b); z.closeEntry() } }.toByteArray()
    val dir = Files.createTempDirectory("self-update").toFile()
    val exe = File(dir, "launcher").apply { writeText("old") }
    val elf = program(0x7f, 0x45, 0x4c, 0x46); val mac = program(0xcf, 0xfa, 0xed, 0xfe)
    fun refused(b: ByteArray, sum: String?, z: Boolean = false) = runCatching { SelfUpdate.put(b, sum, z, exe) }.isFailure && exe.readText() == "old" && dir.list()!!.size == 1
    check("a damaged download changes nothing", refused(elf, "00"))
    check("a page instead of the program changes nothing", refused("<html>".toByteArray(), null) && refused(ByteArray(100_000), null))
    check("a zip without the program changes nothing", refused(zip("readme", mac), null, true))
    SelfUpdate.put(elf, sha(elf), false, exe)
    check("the program is replaced and can be started", exe.readBytes().contentEquals(elf) && exe.canExecute() && dir.list()!!.size == 1)
    val inApp = File(dir, "My.app/Contents/MacOS/x").apply { parentFile.mkdirs(); writeText("old") }
    SelfUpdate.put(zip("PZ Optimization.app/Contents/MacOS/PZ Optimization", mac), null, true, inApp)
    check("on a Mac it comes out of the app, with what is signed", inApp.readBytes().contentEquals(mac) && File(dir, "My.app/Contents/Info.plist").isFile)
    dir.deleteRecursively()
    println(if (failed == 0) "all passed" else "$failed failed")
    if (failed > 0) kotlin.system.exitProcess(1)
}
