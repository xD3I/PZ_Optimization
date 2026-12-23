package pzopt.launcher

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption

/**
 * A preset: [set] = the PZ Optimization settings it decides ("" = the build's default), [game] = the game's own Display options.
 * [saved]: the player's, from the game's PZ OPTIMIZATION screen.
 */
class Preset(val name: String, val tip: String, val set: Map<String, String>, val game: Map<String, String> = emptyMap(), val saved: Boolean = false)

/**
 * The presets of the game's PZ OPTIMIZATION screen, applied to its files: the built-in ones as launcher/presets.lua wrote them
 * down from that screen's own code, and the player's saved ones.
 */
object Presets {
    private class Data(val keys: List<String>, val presets: List<Preset>)

    private val data: Data by lazy {
        val text = Presets::class.java.getResourceAsStream("/presets.txt")?.use { it.reader().readText() } ?: ""
        parse(text)
    }
    val builtIn: List<Preset> get() = data.presets

    private fun parse(text: String): Data {
        val keys = ArrayList<String>()
        val out = ArrayList<Preset>()
        var name: String? = null
        var tip = ""
        var set = LinkedHashMap<String, String>()
        var game = LinkedHashMap<String, String>()
        fun end() {
            val n = name ?: return
            // "Recommended (every optimization on)": the part in brackets is what the row says under the name
            val short = n.substringBefore(" (")
            out += Preset(short, SHORT[n] ?: if (short == n) tip.substringBefore(". ").removeSuffix(".").let(::lower) else n.substringAfter(" (").removeSuffix(")"), set, game)
        }
        for (l in text.lines()) when {
            l.startsWith("* ") -> keys += l.substring(2)
            l.startsWith("[") -> { end(); name = l.substring(1, l.length - 1); tip = ""; set = LinkedHashMap(); game = LinkedHashMap() }
            l.startsWith("tip ") -> tip = l.substring(4)
            l.startsWith("set ") -> l.substring(4).let { set[it.substringBefore('=')] = it.substringAfter('=') }
            l.startsWith("game ") -> l.substring(5).let { game[it.substringBefore('=')] = it.substringAfter('=') }
        }
        end()
        return Data(keys, out)
    }

    /** For the ones whose own text starts with something else. */
    private val SHORT = mapOf("Low-end hardware + best look at 60" to "the low-end set with the visuals that cost nothing there",
        "Low-end hardware + FSR 1.0 upscaling" to "the low-end set, the world drawn smaller and scaled up")

    private fun lower(s: String) = s.replaceFirstChar { it.lowercase() }

    /** The player's presets: a `[name]` line, then the settings that differ from the defaults (PzoptSettings.saveUserPreset). */
    fun saved(zomboid: File): List<Preset> {
        val f = File(zomboid, "Lua/pzopt-presets.ini")
        if (!Sandbox.plainFile(f) || f.length() > 1 shl 20) return emptyList()
        val out = ArrayList<Preset>()
        var name: String? = null
        var set = LinkedHashMap<String, String>()
        fun end() {
            val n = name ?: return
            val changed = set.size
            for (k in data.keys) set.putIfAbsent(k, "")     // what it does not name goes back to the default, as in the game
            out += Preset(n, if (changed == 0) "every setting at its default" else "$changed setting${if (changed == 1) "" else "s"} changed", set, saved = true)
        }
        for (l in runCatching { f.readLines() }.getOrDefault(emptyList())) {
            val head = Regex("^\\[(.*)]\\s*$").find(l)
            if (head != null) { end(); name = head.groupValues[1]; set = LinkedHashMap() }
            else if (name != null) Regex("^([\\w.\\-]+)=(.*)$").find(l.trim())?.let { set[it.groupValues[1]] = it.groupValues[2].trim() }
        }
        end()
        return out
    }

    fun options(zomboid: File): Map<String, String> = values(File(zomboid, "pzopt/options.ini"))

    private fun values(f: File): Map<String, String> = if (!Sandbox.plainFile(f)) emptyMap() else runCatching {
        f.readLines().filter { !it.startsWith("#") && '=' in it }.associate { it.substringBefore('=').trim() to it.substringAfter('=').trim() }
    }.getOrDefault(emptyMap())

    /** Does [zomboid] hold this preset? */
    fun holds(p: Preset, options: Map<String, String>): Boolean = p.set.all { (k, v) -> (options[k] ?: "") == v }

    /** Writes it down for the next start. The settings no menu shows stay as they are. */
    fun apply(p: Preset, zomboid: File) {
        change(File(zomboid, "pzopt/options.ini"), zomboid, p.set, "# PZ Optimization options (main menu > PZ OPTIMIZATION); a missing key uses the build's default.")
        if (p.game.isEmpty()) return
        val game = File(zomboid, "options.ini")
        if (game.isFile) change(game, zomboid, p.game, null)   // the game writes a whole one at its first start
        // the in-game frame limit above 244 lives here and would win over the preset's
        val cap = File(zomboid, "pzopt/framecap.ini")
        if ("frameRate" in p.game && cap.isFile) change(cap, zomboid, mapOf("gameFps" to ""), null)
    }

    /**
     * Sets keys of a key=value file, "" removes one; every other line stays. The file is replaced, never written through, and only
     * inside [zomboid]: a worktree's game may have put a link where the launcher writes.
     */
    fun change(f: File, zomboid: File, set: Map<String, String>, head: String?) {
        f.parentFile.mkdirs()
        check(Sandbox.inside(f.parentFile, zomboid)) { "${Model.home(f.parentFile)} is a link out of its folder" }
        val old = if (Sandbox.plainFile(f)) f.readText() else ""
        val eol = if ("\r\n" in old) "\r\n" else "\n"
        val left = LinkedHashMap(set)
        val lines = ArrayList<String>()
        if (old.isEmpty()) head?.let { lines += it }
        for (l in old.lines().dropLastWhile { it.isEmpty() }) {
            val k = if (l.startsWith("#") || '=' !in l) null else l.substringBefore('=').trim()
            if (k == null || k !in set) { lines += l; continue }
            left.remove(k)?.takeIf { it.isNotEmpty() }?.let { lines += "$k=$it" }
        }
        for ((k, v) in left) if (v.isNotEmpty()) lines += "$k=$v"
        val part = File(f.path + ".part")
        Files.deleteIfExists(part.toPath())
        Files.write(part.toPath(), lines.joinToString(eol, postfix = eol).toByteArray(), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)
        Files.move(part.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }
}
