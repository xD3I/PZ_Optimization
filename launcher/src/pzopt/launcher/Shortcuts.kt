package pzopt.launcher

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.Instant
import java.util.concurrent.TimeUnit
import java.util.zip.CRC32

/**
 * Starts of a worktree from outside the launcher: an icon on the desktop, and an entry among the "non-Steam games" of Steam's library.
 *
 * Both run `<launcher> --play <worktree folder>` (Model.playAndWait): what PLAY does, without a window. They point at a copy of the
 * launcher's one file in its own folder (`play/`), since the player may move or delete the download; [refresh] keeps it up to date.
 *
 * Steam keeps its list in userdata/<account>/config/shortcuts.vdf and reads it when it starts, so a change shows after a restart of Steam.
 */
class Shortcuts(private val wts: Worktrees, private val os: String, own: File, private val exe: File?, private val version: String,
                private val steamRoots: () -> List<File>, private val log: (String, Tone) -> Unit, private val wake: () -> Unit) {

    class State(val desktop: Boolean, val steam: Boolean, /** Steam has not read the last change yet. */ val waits: Boolean, /** Why there can be none in Steam. */ val noSteam: String?)

    private val dir = File(own, "play")
    /** The copy the shortcuts start. */
    internal val program = File(dir, when (os) { "windows" -> "PZ-Optimization-Launcher.exe"; "macos" -> "PZ Optimization.app/Contents/MacOS/PZ Optimization"; else -> "PZ-Optimization-Launcher" })
    private val icon = File(dir, "icon.png")

    /** Why this launcher cannot make any; null = it can. */
    val problem: String? get() = if (exe == null) tr("only the packed launcher can make them") else null
    @Volatile var busy = false
        private set

    // --- what is there -----------------------------------------------------------------------------------------

    private val states = HashMap<String, Pair<Long, State>>()
    /** When Steam's list was last changed here. */
    @Volatile private var changed: Instant? = null

    /** Looked up at most every 2 s. */
    fun state(w: Worktree): State = synchronized(states) {
        val now = System.currentTimeMillis()
        states[w.dir.path]?.takeIf { now - it.first < 2000 }?.let { return it.second }
        val (list, no) = try { steamList() to null } catch (e: IOException) { null to e.message }
        val waits = changed?.let { at -> steamStarted()?.isBefore(at) } ?: false
        State(w.shortcut?.exists() == true, list != null && runCatching { read(list).any { it.starts(w.dir) } }.getOrDefault(false), waits, no)
            .also { states[w.dir.path] = now to it }
    }

    /** When the Steam that runs was started; null = none runs. */
    private fun steamStarted(): Instant? = ProcessHandle.allProcesses().filter { p ->
        p.info().command().orElse("").substringAfterLast('/').substringAfterLast('\\').lowercase() in setOf("steam", "steam.exe", "steam_osx")
    }.map { it.info().startInstant().orElse(null) }.toList().filterNotNull().minOrNull()

    // --- changes: on a worker, one at a time -------------------------------------------------------------------

    fun desktop(w: Worktree, on: Boolean) = work(tr("the desktop shortcut of {0}", w.name)) {
        if (on) { val f = make(w); log(tr("{0} is on the desktop: {1}", w.name, Model.home(f)), Tone.GOOD) }
        else { drop(w); log(tr("took {0} off the desktop", w.name), Tone.PLAIN) }
    }

    fun steam(w: Worktree, on: Boolean) = work(tr("{0} in Steam", w.name)) {
        if (on) addToSteam(w) else dropFromSteam(w)
        log((if (on) tr("{0} is in Steam's library", w.name) else tr("took {0} out of Steam's library", w.name)) +
            if (steamStarted() != null) tr(": quit Steam and start it again to see it") else "", if (on) Tone.GOOD else Tone.PLAIN)
    }

    /** The worktree is deleted: so are its shortcuts. */
    fun forget(w: Worktree) {
        runCatching { drop(w) }.onFailure { log(tr("could not remove the desktop shortcut of {0}: {1}", w.name, it.message), Tone.BAD) }
        runCatching { dropFromSteam(w) }.onFailure { if (steamHas(w)) log(tr("could not take {0} out of Steam: {1}", w.name, it.message), Tone.BAD) }
        synchronized(states) { states.clear() }
    }

    private fun steamHas(w: Worktree) = runCatching { read(steamList()).any { it.starts(w.dir) } }.getOrDefault(false)

    private fun work(what: String, f: () -> Unit) {
        if (busy) return
        busy = true
        Thread({
            try { f() } catch (t: Throwable) { log("$what: ${t.message ?: t.javaClass.simpleName}", Tone.BAD) } finally {
                synchronized(states) { states.clear() }
                busy = false
                wake()
            }
        }, "shortcut").apply { isDaemon = false }.start()     // a launcher that is closed lets it finish
    }

    // --- the launcher's copy -----------------------------------------------------------------------------------

    /** This launcher takes the place of an older copy, if there are shortcuts at all. */
    fun refresh() {
        if (exe == null || !program.isFile) return
        runCatching { place() }.onFailure { log(tr("the copy the shortcuts start stays as it is: {0}", it.message), Tone.QUIET) }     // Windows: a game started from one runs
    }

    private fun place(): File {
        val from = exe ?: throw IOException(problem)
        val said = File(dir, "version.txt")
        dir.mkdirs()
        if (!icon.isFile) put(icon, Shortcuts::class.java.getResourceAsStream("/icons/icon.png")!!.use { it.readBytes() })
        if (from.canonicalFile == program.canonicalFile) return program
        if (program.isFile) {
            if (program.length() == from.length() && program.lastModified() == from.lastModified()) return program
            if (SelfUpdate.newer(listOf(said.takeIf { it.isFile }?.readText()?.trim().orEmpty()), version).isNotEmpty()) return program     // an old download was started
        }
        if (os == "macos") {        // the app around it, with what its signature is about
            val a = from.parentFile.parentFile; val b = program.parentFile.parentFile
            a.walkTopDown().filter { it.isFile && it != from }.forEach { put(File(b, it.relativeTo(a).path), it.readBytes()) }
        }
        put(program, from.readBytes(), true)
        program.setLastModified(from.lastModified())
        put(said, version.toByteArray())
        return program
    }

    private fun put(f: File, b: ByteArray, runs: Boolean = false) {
        f.parentFile.mkdirs()
        val part = File(f.path + ".new")
        try {
            part.writeBytes(b)
            if (runs) part.setExecutable(true)
            Files.move(part.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } finally { part.delete() }
    }

    // --- the desktop -------------------------------------------------------------------------------------------

    private fun title(w: Worktree) = "Project Zomboid ${w.name.filter { it >= ' ' }}"

    /** Tests: the desktop's folder. */
    internal var testDesktop: File? = null

    internal fun make(w: Worktree): File {
        val p = place()
        w.shortcut?.takeIf { it.exists() }?.let { return it }
        val made = if (os == "windows") link(p, w) else {
            val at = testDesktop ?: desktopFolder()
            val end = if (os == "macos") "app" else "desktop"
            // a name that is taken is another worktree's: they can live in several folders
            val f = generateSequence(1) { it + 1 }.map { File(at, "Project Zomboid ${w.dir.name}${if (it == 1) "" else " ($it)"}.$end") }.first { !it.exists() }
            if (os == "macos") app(f, p, w) else {
                put(f, entry(title(w), p, w.dir, icon).toByteArray(), true)
                // GNOME starts only what the player has allowed, which this press was; the others do not know the word
                runCatching { ProcessBuilder("gio", "set", f.path, "metadata::trusted", "true").redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start().waitFor(3, TimeUnit.SECONDS) }
            }
            f
        }
        wts.set(w, "shortcut", made.path)
        return made
    }

    private fun desktopFolder(): File {
        val home = File(System.getProperty("user.home"))
        val said = if (os != "linux") null else runCatching {
            val f = File(System.getenv("XDG_CONFIG_HOME")?.takeIf { it.startsWith("/") } ?: "$home/.config", "user-dirs.dirs")
            Regex("^\\s*XDG_DESKTOP_DIR=\"(.*)\"", RegexOption.MULTILINE).find(f.readText())?.groupValues?.get(1)?.replace("\$HOME", home.path)?.let(::File)
        }.getOrNull()
        val d = said ?: File(home, "Desktop")
        if (d.absoluteFile.normalize() == home.absoluteFile.normalize()) throw IOException(tr("this desktop has no folder for icons"))
        d.mkdirs()
        return d
    }

    /** Windows: the launcher's own .exe makes the .lnk (app/start_windows.go) and says where it is. */
    private fun link(p: File, w: Worktree): File {
        val r = ProcessBuilder(p.path, "--make-shortcut", "Project Zomboid ${w.dir.name}", w.dir.path).start()
        r.outputStream.close()
        val out = r.inputStream.readBytes().decodeToString().trim()
        val err = r.errorStream.readBytes().decodeToString().trim()
        if (r.waitFor() != 0 || !File(out).isFile) throw IOException(err.ifEmpty { tr("Windows did not make it") })
        return File(out)
    }

    /** macOS: a small app whose program is a script (a bare script would open a terminal). */
    private fun app(f: File, p: File, w: Worktree) {
        fun x(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        fun q(s: String) = "'" + s.replace("'", "'\\''") + "'"
        val c = File(f, "Contents")
        put(File(c, "MacOS/play"), "#!/bin/sh\nexec ${q(p.path)} --play ${q(w.dir.path)}\n".toByteArray(), true)
        File(p.parentFile.parentFile, "Resources/icon.icns").takeIf { it.isFile }?.let { put(File(c, "Resources/icon.icns"), it.readBytes()) }
        // native: macOS takes a script for an Intel program and would ask for Rosetta
        put(File(c, "Info.plist"), """<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0"><dict>
<key>CFBundleName</key><string>${x(title(w))}</string>
<key>CFBundleIdentifier</key><string>io.github.xd3i.pzopt-play.${w.dir.name.replace(Regex("[^A-Za-z0-9-]"), "-")}</string>
<key>CFBundleExecutable</key><string>play</string>
<key>CFBundleIconFile</key><string>icon</string>
<key>CFBundlePackageType</key><string>APPL</string>
<key>CFBundleShortVersionString</key><string>1.0</string>
<key>LSUIElement</key><true/>
<key>LSRequiresNativeExecution</key><true/>
<key>LSArchitecturePriority</key><array><string>arm64</string><string>x86_64</string></array>
</dict></plist>
""".toByteArray())
    }

    /** Removes what [make] made, and nothing that only has its name now. */
    internal fun drop(w: Worktree) {
        val f = w.shortcut ?: return
        when {
            !f.exists() -> {}
            f.name.endsWith(".lnk") && f.isFile -> Files.delete(f.toPath())
            f.name.endsWith(".desktop") && f.isFile -> { if (exec(program, w.dir) in f.readText()) Files.delete(f.toPath()) }
            f.name.endsWith(".app") && File(f, "Contents/MacOS/play").let { it.isFile && "--play" in it.readText() } -> wts.removeTree(f.toPath(), null)
        }
        if (w.dir.isDirectory) wts.set(w, "shortcut", "")
    }

    // --- Steam's library ---------------------------------------------------------------------------------------

    /** The list of the account that used Steam last. */
    internal fun steamList(): File {
        val roots = steamRoots().filter { File(it, "userdata").isDirectory }
        val root = roots.firstOrNull { FLATPAK !in it.path } ?: throw IOException(
            if (roots.isEmpty()) tr("Steam was not found") else tr("Steam from Flatpak cannot start programs outside of it"))
        val id = runCatching {
            Regex("\"(\\d{17})\"\\s*\\{([^}]*)\\}").findAll(File(root, "config/loginusers.vdf").readText()).maxByOrNull { m ->
                fun value(k: String) = Regex("\"$k\"\\s+\"(\\d+)\"", RegexOption.IGNORE_CASE).find(m.groupValues[2])?.groupValues?.get(1)?.toLong() ?: 0L
                value("MostRecent") * (1L shl 40) + value("Timestamp")
            }?.groupValues?.get(1)?.toLong()?.minus(FIRST_ID)
        }.getOrNull() ?: throw IOException(tr("nobody has logged in to Steam yet"))
        return File(root, "userdata/$id/config/shortcuts.vdf")
    }

    /** The entries of Steam's list. Refuses a file it could not write back as it is. */
    private fun read(f: File): ArrayList<Vdf.Node> {
        if (!f.isFile) return ArrayList()
        val b = f.readBytes()
        val top = try { Vdf.parse(b) } catch (e: RuntimeException) { null }
        if (top == null || top.size != 1 || !top[0].key.equals("shortcuts", true) || top[0].type != 0 || !Vdf.bytes(top).contentEquals(b))
            throw IOException(tr("Steam's list of games is written in a way this launcher does not know; it stays as it is"))
        return top[0].nodes
    }

    private fun write(f: File, list: List<Vdf.Node>) {
        f.parentFile.mkdirs()
        if (f.isFile) Files.copy(f.toPath(), File(f.path + ".pzopt-backup").toPath(), StandardCopyOption.REPLACE_EXISTING)
        list.forEachIndexed { i, n -> n.key = "$i" }
        put(f, Vdf.bytes(listOf(Vdf.Node(0, "shortcuts", ArrayList(list)))))
        changed = Instant.now()
    }

    private fun Vdf.Node.starts(d: File) = nodes.any { it.key.equals("LaunchOptions", true) && it.type == 1 && it.text.startsWith(options(d)) }

    internal fun addToSteam(w: Worktree) {
        val f = steamList()
        val list = read(f)
        val p = place()
        val exe = "\"${p.path}\""
        val name = title(w)
        val id = (CRC32().apply { update((exe + name + w.dir.path).toByteArray()) }.value or 0x80000000L).toInt()
        list.removeAll { it.starts(w.dir) }
        fun s(k: String, v: String) = Vdf.Node(1, k, Vdf.raw(v))
        fun n(k: String, v: Int) = Vdf.Node(2, k, v)
        list += Vdf.Node(0, "", arrayListOf(n("appid", id), s("AppName", name), s("Exe", exe), s("StartDir", "\"${w.dir.path}\""), s("icon", icon.path), s("ShortcutPath", ""),
            s("LaunchOptions", options(w.dir)), n("IsHidden", 0), n("AllowDesktopConfig", 1), n("AllowOverlay", 1), n("OpenVR", 0), n("Devkit", 0), s("DevkitGameID", ""),
            n("DevkitOverrideAppID", 0), n("LastPlayTime", 0), s("FlatpakAppID", ""), Vdf.Node(0, "tags", ArrayList<Vdf.Node>())))
        write(f, list)
        // the pictures Steam has for the game itself, else its tile is a grey box
        val art = f.parentFile.parentFile.parentFile.parentFile.resolve("appcache/librarycache/${Worktrees.APPID}").walkTopDown().maxDepth(2).filter { it.isFile }.toList()
        for ((from, to) in ART) art.firstOrNull { it.name == from }?.let { a -> runCatching { put(File(f.parentFile, "grid/${Integer.toUnsignedString(id)}$to"), a.readBytes()) } }
    }

    internal fun dropFromSteam(w: Worktree) {
        val f = steamList()
        val list = read(f)
        val gone = list.filter { it.starts(w.dir) }
        if (gone.isEmpty()) return
        list.removeAll(gone.toSet())
        write(f, list)
        for (g in gone) (g.nodes.firstOrNull { it.key.equals("appid", true) }?.value as? Int)?.let { id ->
            for ((_, to) in ART) File(f.parentFile, "grid/${Integer.toUnsignedString(id)}$to").delete()
        }
    }

    /** Steam splits this as a shell does on Linux and macOS. */
    private fun options(d: File) = "--play \"" + (if (os == "windows") d.path else d.path.replace(Regex("[\\\\\"`$]")) { "\\" + it.value }) + "\""

    companion object {
        private const val FLATPAK = "com.valvesoftware.Steam"
        private const val FIRST_ID = 76561197960265728L     // account 0 of the 64-bit ids
        private val ART = listOf("library_600x900.jpg" to "p.jpg", "header.jpg" to ".jpg", "library_hero.jpg" to "_hero.jpg", "logo.png" to "_logo.png")

        /** The Exec line's value: quoted as a shell word, its % doubled, then escaped once more as every value of such a file. */
        internal fun exec(p: File, dir: File): String {
            fun q(s: String) = "\"" + s.replace(Regex("[\\\\\"`$]")) { "\\" + it.value }.replace("%", "%%") + "\""
            return "${q(p.path)} --play ${q(dir.path)}".replace("\\", "\\\\")
        }

        internal fun entry(title: String, p: File, dir: File, icon: File): String {
            fun v(s: String) = s.replace("\\", "\\\\")
            return "[Desktop Entry]\nType=Application\nName=${v(title)}\nComment=${v("Starts the worktree in ${dir.path}")}\nExec=${exec(p, dir)}\nIcon=${v(icon.path)}\nTerminal=false\nCategories=Game;\n"
        }
    }
}

/** Steam's binary key-value format: type, key, value; 8 ends a map. Texts are kept as the bytes they are, one per character. */
internal object Vdf {
    class Node(val type: Int, var key: String, val value: Any) {
        @Suppress("UNCHECKED_CAST") val nodes get() = (value as? ArrayList<Node>) ?: ArrayList()
        val text get() = String((value as String).toByteArray(Charsets.ISO_8859_1), Charsets.UTF_8)
    }

    fun raw(s: String) = String(s.toByteArray(), Charsets.ISO_8859_1)

    fun parse(b: ByteArray): ArrayList<Node> {
        var at = 0
        fun text(): String { val from = at; while (b[at] != 0.toByte()) at++; return String(b, from, at++ - from, Charsets.ISO_8859_1) }
        fun number(n: Int): Long { var v = 0L; for (i in 0 until n) v = v or ((b[at++].toLong() and 255) shl (8 * i)); return v }
        fun map(depth: Int): ArrayList<Node> {
            check(depth < 16)
            val out = ArrayList<Node>()
            while (true) {
                val type = b[at++].toInt()
                if (type == 8) return out
                val key = text()
                out += Node(type, key, when (type) { 0 -> map(depth + 1); 1 -> text(); 2, 3, 4, 6 -> number(4).toInt(); 7, 10 -> number(8); else -> error("type $type") })
            }
        }
        return map(0).also { check(at == b.size) }
    }

    fun bytes(top: List<Node>): ByteArray {
        val o = ByteArrayOutputStream()
        fun text(s: String) { o.write(s.toByteArray(Charsets.ISO_8859_1)); o.write(0) }
        fun number(v: Long, n: Int) { for (i in 0 until n) o.write((v shr (8 * i)).toInt() and 255) }
        fun map(l: List<Node>) {
            for (n in l) {
                o.write(n.type); text(n.key)
                when (val v = n.value) { is String -> text(v); is Int -> number(v.toLong(), 4); is Long -> number(v, 8); else -> map(n.nodes) }
            }
            o.write(8)
        }
        map(top)
        return o.toByteArray()
    }
}
