package pzopt.launcher

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Installs, switches and removes PZ Optimization in a game folder by running the project's own installers: install.sh / install.ps1,
 * the ones every release carries, packed into the launcher's jar by build.sh. There is one way PZ Optimization gets into a game
 * and one way out, whoever starts it. They keep the list of what they wrote (pzopt-installed.txt), refuse a release made for
 * another game revision and another mod's classes, and never touch projectzomboid.jar.
 */
class Installer(private val os: String, private val own: File, private val log: (String, Tone) -> Unit, private val wake: () -> Unit) {
    /** What is going on: "installing a3efbdd4"; null = nothing. */
    @Volatile var job: String? = null
        private set
    /** The installer's last line. */
    @Volatile var line = ""
        private set

    /** The command for [args] = (option, value or null), as either installer spells it. */
    fun command(script: File, dir: File, tag: String?, uninstall: Boolean): List<String> =
        if (os == "windows") listOf("powershell.exe", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", script.path, "-Dir", dir.path) +
            (if (uninstall) listOf("-Uninstall") else emptyList()) + (tag?.let { listOf("-Tag", it) } ?: emptyList())
        else listOf("bash", script.path, "--dir", dir.path) +
            (if (uninstall) listOf("--uninstall") else emptyList()) + (tag?.let { listOf("--tag", it) } ?: emptyList())

    fun install(dir: File, tag: String, name: String, done: () -> Unit) = run(tr("installing {0}", name), tr("{0} is installed", name), dir, tag, false, done)

    fun uninstall(dir: File, done: () -> Unit) = run(tr("removing PZ Optimization"), tr("PZ Optimization is removed: this is the stock game again"), dir, null, true, done)

    private fun run(what: String, well: String, dir: File, tag: String?, uninstall: Boolean, done: () -> Unit) {
        if (job != null) return log(tr("wait: {0}", job), Tone.BAD)
        job = what
        line = ""
        Thread({
            try {
                val script = unpack()
                val pb = ProcessBuilder(command(script, dir, tag, uninstall)).directory(script.parentFile).redirectErrorStream(true)
                pb.environment().remove("PZ_DIR")
                val p = pb.start()
                p.outputStream.close()                       // nobody answers a question here
                var why = ""
                p.inputStream.bufferedReader().forEachLine { l ->
                    if (l.isBlank()) return@forEachLine
                    val raw = l.trim()
                    // Parse the script's original error marker, independent of the display language.
                    if (raw.startsWith("error:")) why = raw.removePrefix("error:").trim()
                    line = InstallerText.display(raw)
                    wake()
                }
                val code = p.waitFor()
                if (code == 0) log(well, Tone.GOOD)
                else log(tr("{0} did not work: {1}", what, InstallerText.display(why).ifEmpty { line.ifEmpty { tr("exit {0}", code) } }), Tone.BAD)
            } catch (t: Throwable) {
                log(tr("{0} did not work: {1}", what, t.message), Tone.BAD)
            } finally {
                job = null
                done()
                wake()
            }
        }, "installer").apply { isDaemon = false }.start()   // a launcher that is closed lets it finish
    }

    private fun unpack(): File {
        val name = if (os == "windows") "install.ps1" else "install.sh"
        val out = File(own, "installer/$name")
        out.parentFile.mkdirs()
        val part = File(out.path + ".part")
        (Installer::class.java.getResourceAsStream("/installer/$name") ?: error(tr("the launcher's jar lacks {0}", name))).use { Files.copy(it, part.toPath(), StandardCopyOption.REPLACE_EXISTING) }
        Files.move(part.toPath(), out.toPath(), StandardCopyOption.REPLACE_EXISTING)
        return out
    }
}
