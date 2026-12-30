package pzopt.launcher

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption

/**
 * The files the game's PZ OPTIMIZATION screen saves into, in the same form. What a setting is called, means and may be is that
 * screen's own ([Menu] asks it): here a setting is a key and a value.
 */
object Settings {
    private const val HEAD = "# PZ Optimization options (main menu > PZ OPTIMIZATION); a missing key uses the build's default."

    fun options(zomboid: File) = File(zomboid, "pzopt/options.ini")
    private fun presets(zomboid: File) = File(zomboid, "Lua/pzopt-presets.ini")

    /** The saved settings; one that is not there is at the build's default. */
    fun read(zomboid: File): Map<String, String> = text(options(zomboid)).lines().filter { !it.startsWith("#") && '=' in it }
        .associate { it.substringBefore('=').trim() to it.substringAfter('=').trim() }

    /** The file of the player's own presets, as it is. */
    fun readPresets(zomboid: File): String = text(presets(zomboid))

    /** Changes with every save, by the launcher or by the game. */
    fun stamp(zomboid: File): String = listOf(options(zomboid), presets(zomboid)).joinToString { "${it.path} ${it.lastModified()} ${it.length()}" }

    private fun text(f: File): String = if (!Sandbox.plainFile(f) || f.length() > 1 shl 20) "" else runCatching { f.readText() }.getOrDefault("")

    /** What the screen changed: its settings, the game's own Display options, the saved presets, the last export. */
    fun save(zomboid: File, set: Map<String, String>, game: Map<String, String> = emptyMap(), presets: String? = null, export: String? = null) {
        if (set.isNotEmpty()) change(options(zomboid), zomboid, set, HEAD)
        presets?.let { replace(presets(zomboid), zomboid, it) }
        export?.let { replace(File(zomboid, "pzopt/settings-export.ini"), zomboid, it) }
        if (game.isEmpty()) return
        val own = File(zomboid, "options.ini")
        if (own.isFile) change(own, zomboid, game, null)   // the game writes a whole one at its first start
        // the in-game frame limit above 244 lives here and would win over the preset's
        val cap = File(zomboid, "pzopt/framecap.ini")
        if ("frameRate" in game && cap.isFile) change(cap, zomboid, mapOf("gameFps" to ""), null)
    }

    /** Sets keys of a key=value file, "" removes one; every other line stays. */
    fun change(f: File, zomboid: File, set: Map<String, String>, head: String?) {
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
        replace(f, zomboid, lines.joinToString(eol, postfix = eol))
    }

    /**
     * The file is replaced, never written through, and only inside [zomboid]: a worktree's game may have put a link where the
     * launcher writes.
     */
    private fun replace(f: File, zomboid: File, text: String) {
        f.parentFile.mkdirs()
        check(Sandbox.inside(f.parentFile, zomboid)) { tr("{0} is a link out of its folder", Model.home(f.parentFile)) }
        val part = File(f.path + ".part")
        Files.deleteIfExists(part.toPath())
        Files.write(part.toPath(), text.toByteArray(), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)
        Files.move(part.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }
}
