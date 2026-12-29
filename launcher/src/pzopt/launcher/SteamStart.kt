package pzopt.launcher

import java.io.File
import java.util.Properties
import java.util.concurrent.TimeUnit

/**
 * Windows: starting the main game with Steam. From Build 42.22 on PZ Optimization loads through a Java agent, whose library needs
 * those of jre64\bin; Steam's start does not look there, so the game closes at once and writes no log, unless its launch options
 * go through pzopt-launch.cmd. Where they do not, the launcher starts the game itself, connected to Steam (found 2026-12-29:
 * the launcher installed the mod and never said a word about the option).
 */
object SteamStart {
    /** The launch options of [app] in Steam's localconfig.vdf: "" = none, null = the file cannot be read. */
    fun options(config: File, app: String): String? = runCatching { if (config.isFile) find(config.readText(), app) else null }.getOrNull()

    private fun find(text: String, app: String): String {
        val path = ArrayList<String>()
        var key: String? = null
        var at = 0
        while (at < text.length) {
            when (text[at]) {
                '"' -> {
                    val s = StringBuilder()
                    at++
                    while (text[at] != '"') {
                        if (text[at] == '\\') { at++; s.append(when (text[at]) { 'n' -> '\n'; 't' -> '\t'; else -> text[at] }) } else s.append(text[at])
                        at++
                    }
                    val k = key
                    if (k == null) key = s.toString()
                    else {
                        if (k.equals("LaunchOptions", true) && path.size >= 2 && path.last() == app && path[path.size - 2].equals("apps", true)) return s.toString()
                        key = null
                    }
                }
                '{' -> { path += key ?: ""; key = null }
                '}' -> { path.removeLastOrNull(); key = null }
            }
            at++
        }
        return ""
    }

    /** Do these options start the game the way PZ Optimization needs? */
    fun complete(options: String) = "pzopt-launch.cmd" in options.lowercase()

    /** The game's own arguments in [options]; null = they put another program in front of the game, which only Steam can start. */
    fun arguments(options: String): List<String>? {
        val at = options.indexOf("%command%", ignoreCase = true)
        if (at < 0) return split(options)
        val before = options.substring(0, at).trim()
        if (before.isNotEmpty() && !before.startsWith("-")) return null
        return split(before) + split(options.substring(at + "%command%".length))
    }

    /** Words as Windows splits a command line, as far as launch options need it: quotes hold blanks together. */
    private fun split(s: String): List<String> =
        Regex("(?:[^\\s\"]|\"[^\"]*\"?)+").findAll(s).map { it.value.replace("\"", "") }.filter { it.isNotEmpty() }.toList()

    /** What belongs into the launch options of the game in [dir]. */
    fun line(dir: File): String =
        "\"${System.getenv("SystemRoot") ?: "C:\\Windows"}\\System32\\conhost.exe\" --headless \"${dir.path.trimEnd('\\', '/')}${File.separator}pzopt-launch.cmd\" %command%"

    /** Does Steam run, with somebody logged in? */
    fun ready(): Boolean {
        val runs = ProcessHandle.allProcesses().anyMatch { it.info().command().orElse("").substringAfterLast('\\').equals("steam.exe", true) }
        if (!runs) return false
        return runCatching {
            val p = ProcessBuilder("reg", "query", "HKCU\\Software\\Valve\\Steam\\ActiveProcess", "/v", "ActiveUser").redirectErrorStream(true).start()
            val out = p.inputStream.bufferedReader().readText()
            p.waitFor(5, TimeUnit.SECONDS)
            Regex("0x([0-9a-fA-F]+)").find(out)?.let { it.groupValues[1].toLong(16) != 0L } ?: true
        }.getOrDefault(true)
    }
}

/**
 * The player's mod lists across a start of the main game without Steam. There the game does not see Workshop mods and drops
 * them from every list it writes: the list for new games, and that of each save it loads. After such a game they go back in.
 */
class ListGuard(private val dir: File, private val mods: Mods) {
    private val index = File(dir, "lists.properties")

    /** Before a start without Steam. */
    @Synchronized fun remember(lists: List<File>) {
        dir.deleteRecursively()
        val p = Properties()
        for (f in lists) if (mods.read(f).isNotEmpty()) {
            dir.mkdirs()
            val name = "${p.size}.txt"
            f.copyTo(File(dir, name), true)
            p.setProperty(name, f.absolutePath)
        }
        if (p.size > 0) index.outputStream().use { p.store(it, "mod lists as they were before the last start without Steam") }
    }

    /**
     * Once no game runs: puts back what the game could not see. [console] tells whether the last game was that one; if Steam's has
     * run since, the lists are the player's again. [local] = the ids in the mods folder, which a game without Steam does see: one of
     * those that is gone was switched off by the player. Returns how many lists it mended.
     */
    @Synchronized fun mend(console: File, local: Set<String>): Int {
        if (!index.isFile) return 0
        val direct = runCatching { console.bufferedReader().use { r -> generateSequence { r.readLine() }.take(400).any { it.trimEnd().endsWith("zomboid.steam=0") } } }.getOrDefault(false)
        var n = 0
        if (direct) {
            val p = Properties().apply { index.inputStream().use { load(it) } }
            for (name in p.stringPropertyNames()) {
                val list = File(p.getProperty(name))
                if (!list.isFile) continue                      // that save is gone
                val was = mods.read(File(dir, name))
                val now = mods.read(list)
                val have = now.mapTo(HashSet()) { it.lowercase() }
                if (was.all { it.lowercase() in have || it.lowercase() in local }) continue
                val old = was.mapTo(HashSet()) { it.lowercase() }
                val extra = now.filter { it.lowercase() !in old }
                val kept = was.filter { it.lowercase() in have || it.lowercase() !in local }
                // the old file as it was brings its map order back too
                if (extra.isEmpty() && kept.size == was.size) File(dir, name).copyTo(list, true) else mods.write(list, kept + extra)
                n++
            }
        }
        dir.deleteRecursively()
        return n
    }
}
