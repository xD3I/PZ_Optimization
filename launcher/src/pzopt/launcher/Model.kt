package pzopt.launcher

import java.io.File
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.security.MessageDigest
import java.time.Duration
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipFile

/** What the installers wrote: `pzopt-installed.txt` (header `# key=value ...`, then `path sha256` lines). */
class Manifest(val header: Map<String, String>, val files: List<Pair<String, String>>, val writer: String)

/**
 * A GitHub release: its tag (`b<build>-<yyyymmdd>-<hhmm>-<commit>`), when it came out, the game revision and build it was
 * made for (from the body's "for game revision <rev> (Build <b>)."), the notes after that sentence, the classes zip.
 */
class Release(val tag: String, val published: java.time.LocalDateTime, val revision: String?, val build: String?,
              val notes: String, val url: String, val zipName: String?, val zipSize: Long) {
    val commit: String get() = tag.substringAfterLast('-')
    /** The notes' first sentence, for the table. */
    val summary: String get() = notes.lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.removePrefix("- ")?.let {
        val dot = Regex("\\.(\\s|$)").find(it)
        if (dot != null) it.substring(0, dot.range.first + 1) else it
    } ?: ""
}

/** A Project Zomboid folder and what its classes say. */
class GameInstall(val dir: File, val revision: String?, val build: String?, val steam: Boolean)

class LogLine(val time: String, val text: String, val tone: Tone)

enum class Tone { PLAIN, GOOD, BAD }

/**
 * The launcher's state. Everything is read from the game folder (no game class is loaded: the revision and
 * the build number come out of the jar's class files). Every action except Verify, the copies of saves
 * and the worktrees is a dry run in this prototype: it logs what it would do.
 */
class Model(gameDir: File?, private val offline: Boolean, stateFile: File? = null, private val wake: () -> Unit) {
    val os: String = System.getProperty("os.name").lowercase().let {
        when {
            it.contains("win") -> "windows"
            it.contains("mac") -> "macos"
            else -> "linux"
        }
    }
    var gameDir: File? = gameDir
        private set
    var revision: String? = null
    var build: String? = null
    var manifest: Manifest? = null
    /** The commit the installed classes were built from (pzopt/build-info.properties in the game folder). */
    var installedCommit: String? = null
    @Volatile var releases: List<Release> = emptyList()
    val latest: Release? get() = releases.firstOrNull()
    @Volatile var latestState = if (offline) "offline" else "checking"
    @Volatile var verifyDone = 0
    @Volatile var verifyTotal = 0
    @Volatile var verifying = false
    private val logLock = Any()
    private val lines = ArrayList<LogLine>()

    fun log(text: String, tone: Tone = Tone.PLAIN) {
        synchronized(logLock) {
            lines += LogLine(LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss")), text, tone)
            if (lines.size > 200) lines.removeAt(0)
        }
        wake()
    }

    fun lastLines(n: Int): List<LogLine> = synchronized(logLock) { lines.takeLast(n) }

    fun start() {
        worktrees.currentPath?.let { path ->
            val w = worktrees.read(File(path))?.takeIf { it.game != null }
            if (w != null) enter(w)
            else { log("the worktree in use is gone: ${home(path)}; back to the main game", Tone.BAD); worktrees.currentPath = null }
        }
        readGame()
        if (os == "linux") Thread({ sandboxProblem = Sandbox.problem(); wake() }, "sandbox-check").apply { isDaemon = true }.start()
        if (!offline) Thread({ checkRelease() }, "release-check").apply { isDaemon = true }.start()
    }

    private fun readGame() {
        val dir = gameDir
        revision = null; build = null; manifest = null; installedCommit = null
        if (dir == null || !isGame(dir)) {
            log("no game folder found: pass --game <Project Zomboid folder>", Tone.BAD)
            return
        }
        gameVersion(dir).let { revision = it.first; build = it.second }
        // Steam leaves PZ Optimization's files behind when it switches the game to Build 41, which has no use for them
        manifest = if (otherGame) null else readManifest(File(dir, "pzopt-installed.txt"))
        installedCommit = if (otherGame) null else pzoptCommit(dir)
        log("game: ${home(dir)} · build ${build ?: "?"} · revision ${revision ?: "?"}")
        val m = manifest
        if (otherGame) log("PZ Optimization is for Build 42: this is the stock game")
        else if (m == null) log("PZ Optimization is not installed in this folder", Tone.BAD)
        else log("PZ Optimization: ${"%,d".format(m.files.size)} files listed in pzopt-installed.txt (${m.writer})")
    }

    /** Switches the launcher to another game folder (VERSIONS > GAME); a worktree's comes with its mods and saves. */
    fun selectGame(dir: File) {
        if (dir == gameDir) return
        val w = worktreeList().firstOrNull { it.game == dir }
        if (w != null) return use(w)
        mainGame = dir
        use(null)
    }

    // --- worktrees: the game folder and the Zomboid folder in use ------------------------------------------------

    /** The user folder of the main game: ~/Zomboid on every OS. */
    val mainZomboid = File(System.getProperty("user.home"), "Zomboid")
    /** The main game's folder (Steam's, or a chosen one). */
    var mainGame: File? = gameDir
        private set
    /** The worktree in use; null = the main game. */
    var worktree: Worktree? = null
        private set
    val worktrees = Worktrees(os, mainZomboid, stateFile ?: File(ownFolder(os), "launcher.properties"), ::steamLibraries, ::log, wake)

    val mods = Mods(worktrees, os, ::log, wake)

    /** Why the sandbox cannot run on this PC; null = it can, or it is not known yet. */
    @Volatile var sandboxProblem: String? = null
        private set

    /** Changes a worktree's sandbox setting (sandbox, network, x11) for its next start. */
    fun setWorktree(w: Worktree, key: String, on: Boolean) {
        if (linksDry) return log("dry run: would set $key ${if (on) "on" else "off"} for ${w.name}")
        worktrees.set(w, key, on)
        if (worktree?.dir == w.dir) worktrees.read(w.dir)?.let { worktree = it }
        if (key == "sandbox" && !on) log("${w.name} starts without a sandbox: its mods and servers can reach your files", Tone.BAD)
    }

    /** Does Steam show [w]'s game the subscribed mods too (true), or does it only have its own copies? */
    fun shareWorkshop(w: Worktree, on: Boolean) {
        if (linksDry) return log("dry run: would ${if (on) "open" else "close"} the Workshop for ${w.name}")
        worktrees.set(w, "workshop", if (on) "shared" else "isolated")
        if (worktree?.dir == w.dir) worktrees.read(w.dir)?.let { worktree = it }
        worktrees.rescanMods()
        log(if (on) "${w.name}: with Steam its game has the subscribed mods too, and gets a server's Workshop mods" else "${w.name}: only its own mods")
    }

    // --- the mods of the game in use -----------------------------------------------------------------------------

    /** The game in use, as a place mods are looked for in. */
    fun modSource(): Source? = gameDir?.takeIf(::isGame)?.let { Source(worktree?.name ?: "Main game", it, zomboidDir, worktree, build) }

    /** Where a worktree's new mods come from: the Workshop items on this PC and the main game's mods folder, as the game in use reads them. */
    fun modLibrary(): List<ModFolder>? = gameDir?.let { worktrees.mods(Source("Main game", it, mainZomboid, null, build)) }

    /** A mod list: the one for new games ([save] null) or a save's. */
    class ModList(val file: File, val save: SaveInfo?)

    fun modLists(): List<ModList> = listOf(ModList(modsFile, null)) + saveInfos().filter { it.mode != "Multiplayer" }.map { ModList(File(it.dir, "mods.txt"), it) }

    private fun modsBusy(): String? = worktree?.let { mods.problem(it) } ?: if (worktree == null && gameRunning()) "quit the game first: it writes its own list over this one" else null

    /** Switches [m] on or off in [list], with what goes with it. */
    fun switchMod(list: ModList, all: List<ModFolder>, m: ModFolder, on: Boolean) {
        modsBusy()?.let { return log(it, Tone.BAD) }
        val c = mods.switch(mods.read(list.file), all, m.id, on)
        if (linksDry) return log("dry run: would switch ${m.name} ${if (on) "on" else "off"} in ${home(list.file)}")
        try {
            list.file.parentFile.mkdirs()
            mods.write(list.file, c.ids)
            saveCache = null
            envsAt = 0
            log("${m.name} is ${if (on) "on" else "off"} for ${list.save?.name ?: "new games"}" + if (c.also.isEmpty()) "" else ", so ${if (c.also.size == 1) "is" else "are"} ${c.also.joinToString(", ")}")
            if (c.missing.isNotEmpty()) log("${m.name} needs ${c.missing.joinToString(", ")}, which is not here: the game leaves it out", Tone.BAD)
            if (on) m.incompatible.filter { i -> c.ids.any { it.equals(i, true) } }.takeIf { it.isNotEmpty() }?.let { log("${m.name} says it does not work with ${it.joinToString(", ")}", Tone.BAD) }
        } catch (t: Throwable) {
            log("cannot write ${home(list.file)}: ${t.message}", Tone.BAD)
        }
    }

    /** Copies [picks] and what they need into the worktree in use, and switches them on in [list] (null: leaves them off). */
    fun addMods(picks: List<ModFolder>, library: List<ModFolder>, have: List<ModFolder>, list: ModList?) {
        val w = worktree ?: return log("the main game's mods come from the Workshop: subscribe there", Tone.BAD)
        val (all, missing) = mods.closure(picks, library, have)
        if (missing.isNotEmpty()) log("not on this PC, needed: ${missing.joinToString(", ")}. Subscribe to it in the Workshop, then add it here", Tone.BAD)
        if (linksDry) return log("dry run: would copy ${all.size} mods into ${w.name}")
        mods.add(w, all) { added ->
            if (list != null) {
                var ids = mods.read(list.file)
                for (m in added) ids = mods.switch(ids, have + added, m.id, true).ids
                mods.write(list.file, ids)
                saveCache = null
            }
            envsAt = 0
        }
    }

    fun updateMods(from: List<ModFolder>) {
        val w = worktree ?: return
        if (linksDry) return log("dry run: would update ${from.size} mods of ${w.name}")
        mods.add(w, from, "UPDATING") { mods.forgetNewer(w) }
    }

    fun removeMod(m: ModFolder) {
        val w = worktree ?: return
        if (linksDry) return log("dry run: would remove ${m.name} from ${w.name}")
        mods.remove(w, listOf(m)) { envsAt = 0 }
    }

    /** Workshop search for a mod that is not on this PC. */
    fun findInWorkshop(text: String) =
        openUrl("https://steamcommunity.com/workshop/browse/?appid=108600&searchtext=${URLEncoder.encode(text, Charsets.UTF_8)}")

    fun worktreeList(): List<Worktree> = worktrees.all(mainGame)

    private fun enter(w: Worktree?) {
        worktree = w
        gameDir = if (w != null) w.game else mainGame
        zomboidDir = w?.zomboid ?: mainZomboid
        saveCache = null
        optionsStamp = -2
        options = emptyMap()
        installs = null
        lastZip = null
    }

    /** Every tab and PLAY turn to this worktree (null: the main game), now and the next time the launcher opens. */
    fun use(w: Worktree?) {
        if (w != null && w.game == null) return log("${w.name} has no game in ${home(w.copyRoot)}", Tone.BAD)
        enter(w)
        worktrees.currentPath = w?.dir?.path
        log(if (w == null) "in use: the main game" else "in use: the worktree ${w.name}")
        readGame()
    }

    /** Deletes a worktree with its saves (the page asked first); the one in use gives way to the main game. */
    fun deleteWorktree(w: Worktree) {
        if (linksDry) return log("dry run: would delete ${home(w.dir)}")
        if (worktrees.running(w)) return log("quit the game of ${w.name} first", Tone.BAD)
        if (w.dir == worktree?.dir) use(null)
        worktrees.delete(w)
    }

    /** What a new worktree can be made from: the main game, every worktree, downloaded depots, chosen folders. */
    fun worktreeSources(): List<Source> {
        val out = ArrayList<Source>()
        val seen = HashSet<String>()
        fun add(label: String, game: File?, zomboid: File, w: Worktree? = null) {
            if (game != null && isGame(game) && seen.add(runCatching { game.canonicalPath }.getOrDefault(game.path)))
                out += Source(label, game, zomboid, w, gameVersion(game).second)
        }
        add("Main game", mainGame, mainZomboid)
        for (w in worktreeList()) add(w.name, w.game, w.zomboid, w)
        for (d in worktrees.depots()) add("Steam download", d, mainZomboid)
        for (g in gameInstalls()) add(if (g.steam) "Steam" else "Folder", g.dir, mainZomboid)
        return out
    }

    /** The folder picker for where new worktrees go. */
    fun chooseWorktreeRoot() {
        if (linksDry) return log("would open a folder picker")
        val picked = org.lwjgl.util.tinyfd.TinyFileDialogs.tinyfd_selectFolderDialog("Folder for game worktrees",
            worktrees.root(mainGame).path) ?: return
        worktrees.setRoot(File(picked))
        log("new worktrees go to ${home(picked)}")
    }

    /** Adds a game folder (any version) to make a worktree from; the launcher stays on the one in use. */
    fun addGameFolder(): File? {
        if (linksDry) { log("would open a folder picker"); return null }
        val picked = org.lwjgl.util.tinyfd.TinyFileDialogs.tinyfd_selectFolderDialog("Project Zomboid folder",
            gameDir?.path ?: System.getProperty("user.home")) ?: return null
        val dir = gameIn(File(picked))
        if (dir == null) { log("no Project Zomboid in ${home(picked)}", Tone.BAD); return null }
        chosen += dir
        installs = null
        return dir
    }

    private val jars = HashMap<String, Triple<Long, String?, String?>>()

    /** (revision, build) of a game folder, its jar read again only when it changed. */
    fun gameVersion(dir: File): Pair<String?, String?> {
        val at = marker(dir).lastModified()
        jars[dir.path]?.let { if (it.first == at) return it.second to it.third }
        return readVersion(dir).also { jars[dir.path] = Triple(at, it.first, it.second) }
    }

    /** A line of the WORKTREES table: the main game ([worktree] null) or a worktree, with what it holds. */
    class EnvInfo(val worktree: Worktree?, val name: String, val game: File?, val zomboid: File, val build: String?, val revision: String?,
                  val pzopt: String?, val modsOn: Int, val saves: Int, val lastPlayed: Long)

    private var envs: List<EnvInfo> = emptyList()
    private var envsAt = 0L
    private var envsOf: List<Worktree>? = null

    fun envInfos(): List<EnvInfo> {
        val list = worktreeList()
        val now = System.currentTimeMillis()
        if (list === envsOf && now - envsAt < 2000) return envs
        envsAt = now
        envsOf = list
        envs = (listOf<Worktree?>(null) + list).map { w ->
            val game = if (w == null) mainGame else w.game
            val z = w?.zomboid ?: mainZomboid
            val (rev, b) = game?.let(::gameVersion) ?: (null to null)
            EnvInfo(w, w?.name ?: "Main game", game, z, b, rev, game?.takeIf { b?.startsWith("41.") != true }?.let(::pzoptCommit), modIds(File(z, "mods/default.txt")).size,
                saves(z).size, File(z, "console.txt").lastModified())
        }
        return envs
    }

    private fun pzoptCommit(game: File): String? = runCatching {
        File(game, "pzopt/build-info.properties").readLines().firstOrNull { it.startsWith("commit=") }?.substringAfter('=')?.removeSuffix("-dirty")
    }.getOrNull()

    // --- game folders: Steam's libraries, plus folders the player chose --------------------------------------

    private var installs: List<GameInstall>? = null
    private val chosen = ArrayList<File>()

    /** Every Project Zomboid folder found: the one in use, Steam's libraries (libraryfolders.vdf), chosen ones. */
    fun gameInstalls(): List<GameInstall> {
        installs?.let { return it }
        val steamDirs = steamLibraries().mapNotNull { lib -> gameIn(File(lib, "steamapps/common/ProjectZomboid")) }
        val all = LinkedHashMap<String, GameInstall>()
        for (d in listOfNotNull(gameDir) + steamDirs + chosen) {
            val key = runCatching { d.canonicalPath }.getOrDefault(d.path)
            if (key in all || !isGame(d)) continue
            val (rev, b) = gameVersion(d)
            all[key] = GameInstall(d, rev, b, steamDirs.any { runCatching { it.canonicalPath }.getOrNull() == key })
        }
        return all.values.toList().also { installs = it }
    }

    private fun steamLibraries(): List<File> {
        val h = System.getProperty("user.home")
        val roots = listOf("$h/.local/share/Steam", "$h/.steam/steam", "C:/Program Files (x86)/Steam",
            "$h/Library/Application Support/Steam").map(::File)
        val libs = LinkedHashSet<File>(roots.filter { it.isDirectory })
        for (r in roots) {
            val vdf = File(r, "steamapps/libraryfolders.vdf")
            if (!vdf.isFile) continue
            Regex("\"path\"\\s+\"([^\"]+)\"").findAll(vdf.readText()).forEach { libs += File(it.groupValues[1].replace("\\\\", "/")) }
        }
        return libs.toList()
    }

    /** CHOOSE FOLDER: the OS's folder picker (tinyfd, in the game jar); the folder joins the list and is used. */
    fun chooseFolder() {
        if (linksDry) return log("would open a folder picker")
        val picked = org.lwjgl.util.tinyfd.TinyFileDialogs.tinyfd_selectFolderDialog("Project Zomboid folder",
            gameDir?.path ?: System.getProperty("user.home")) ?: return
        val dir = gameIn(File(picked))
        if (dir == null) return log("no Project Zomboid in ${home(picked)}", Tone.BAD)
        chosen += dir
        installs = null
        selectGame(dir)
    }

    /** INSTALL / ROLL BACK a release into the game folder in use (dry run in this prototype). */
    fun installRelease(r: Release) {
        val dir = gameDir ?: return log("no game folder", Tone.BAD)
        if (r.revision != null && r.revision != revision)
            return log("${r.commit} is for game revision ${r.revision}, this game is ${revision ?: "?"}: not installed", Tone.BAD)
        log("dry run: would download ${r.zipName ?: "the classes zip"} (${mb(r.zipSize)}) of ${r.tag} and install it into ${home(dir)}")
    }

    /** The game in use is Build 41: PZ Optimization is made for Build 42. */
    val otherGame: Boolean get() = build?.startsWith("41.") == true

    val installedRevision: String? get() = manifest?.header?.get("revision")

    val state: String
        get() = when {
            gameDir == null || (revision == null && build == null) -> "nogame"
            otherGame -> "other"
            manifest == null -> "missing"
            installedRevision != null && installedRevision != revision -> "stale"
            else -> "ready"
        }

    // --- the game jar, read as data -------------------------------------------------------------------------

    /** (revision, build) of a game folder. Build 41 carries no revision in its classes, only SVNRevision.txt. */
    private fun readVersion(dir: File): Pair<String?, String?> = try {
        val rev = classBytes(dir, "zombie/GitVersion.class")?.let { Regex("[0-9a-f]{10}").find(String(it, Charsets.ISO_8859_1))?.value }
            ?: File(dir, "SVNRevision.txt").takeIf { it.isFile }?.readText()?.trim()?.takeIf { it.isNotEmpty() }
        rev to classBytes(dir, "zombie/core/Core.class")?.let(::buildFromCore)
    } catch (t: Throwable) {
        log("cannot read the game in ${home(dir)}: ${t.message}", Tone.BAD)
        null to null
    }

    /** Core's static init does `new GameVersion(42, N, "")`: new, dup, bipush 42 (or 41), bipush N. */
    private fun buildFromCore(b: ByteArray): String? {
        for (i in 0 until b.size - 7) {
            if (b[i] == 0xbb.toByte() && b[i + 3] == 0x59.toByte() && b[i + 4] == 0x10.toByte() &&
                b[i + 5] in 41..60 && b[i + 6] == 0x10.toByte()) {
                val minor = b[i + 7].toInt()
                if (minor > 0) return "${b[i + 5]}.$minor"
            }
        }
        return null
    }

    private fun readManifest(f: File): Manifest? {
        if (!f.isFile) return null
        val header = HashMap<String, String>()
        val files = ArrayList<Pair<String, String>>()
        var writer = "release installer"
        f.forEachLine { line ->
            if (line.startsWith("#")) {
                if (line.contains("scripts/pzopt.sh")) writer = "dev build, scripts/pzopt.sh"
                Regex("(\\w+)=(\\S+)").findAll(line).forEach { header[it.groupValues[1]] = it.groupValues[2] }
            } else {
                val sp = line.lastIndexOf(' ')
                if (sp > 0) files += line.substring(0, sp) to line.substring(sp + 1)
            }
        }
        return Manifest(header, files, writer)
    }

    // --- GitHub ---------------------------------------------------------------------------------------------

    private fun checkRelease() {
        try {
            val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(6)).build()
            val req = HttpRequest.newBuilder(URI("https://api.github.com/repos/xD3I/PZ_Optimization/releases?per_page=60"))
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "pzopt-launcher")
                .timeout(Duration.ofSeconds(8)).build()
            val body = client.send(req, HttpResponse.BodyHandlers.ofString()).body()
            @Suppress("UNCHECKED_CAST")
            val list = (Json.parse(body) as? List<Map<String, Any?>>).orEmpty()
            releases = list.filter { it["draft"] != true }.mapNotNull { r ->
                val tag = r["tag_name"] as? String ?: return@mapNotNull null
                val text = (r["body"] as? String ?: "").replace("\r", "")
                val m = Regex("for game revision ([0-9a-f]{10})(?: \\(Build ([\\d.]+)\\))?\\.\\s*").find(text)
                val zip = (r["assets"] as? List<*>).orEmpty().filterIsInstance<Map<String, Any?>>()
                    .firstOrNull { (it["name"] as? String)?.endsWith("-classes.zip") == true }
                val pub = (r["published_at"] as? String)?.let {
                    java.time.LocalDateTime.ofInstant(java.time.Instant.parse(it), java.time.ZoneId.systemDefault())
                } ?: java.time.LocalDateTime.MIN
                Release(tag, pub, m?.groupValues?.get(1), m?.groupValues?.get(2)?.ifEmpty { null },
                    if (m != null) text.substring(m.range.last + 1).trim() else text.trim(),
                    r["html_url"] as? String ?: "$REPO/releases/tag/$tag",
                    zip?.get("name") as? String, (zip?.get("size") as? Double)?.toLong() ?: 0L)
            }.sortedByDescending { it.published }
            if (releases.isEmpty()) {
                latestState = "no release found"
            } else {
                latestState = "ok"
                log("GitHub: ${releases.size} releases, the latest ${latest!!.tag}")
            }
        } catch (t: Throwable) {
            latestState = "offline"
            log("release check failed: ${t.javaClass.simpleName}", Tone.BAD)
        }
        wake()
    }

    // --- presets ---------------------------------------------------------------------------------------------

    /** A preset the player saved in the game's PZ OPTIMIZATION screen: its name and the settings it changes. */
    data class SavedPreset(val name: String, val settings: Int)

    /** The Zomboid user folder (saves, Lua/, pzopt/) in use: ~/Zomboid on every OS, or the worktree's. */
    var zomboidDir = mainZomboid
        private set

    /**
     * Zomboid/Lua/pzopt-presets.ini as the game writes it (PzoptSettings.saveUserPreset): a `[name]` line, then that
     * preset's key=value lines (only the settings off their default).
     */
    fun savedPresets(): List<SavedPreset> {
        val f = File(zomboidDir, "Lua/pzopt-presets.ini")
        if (!f.isFile) return emptyList()
        val out = ArrayList<SavedPreset>()
        var name: String? = null
        var n = 0
        for (line in runCatching { f.readLines() }.getOrDefault(emptyList())) {
            val head = Regex("^\\[(.*)]\\s*$").find(line)
            if (head != null) {
                name?.let { out += SavedPreset(it, n) }
                name = head.groupValues[1]; n = 0
            } else if (name != null && Regex("^[\\w.\\-]+=").containsMatchIn(line)) n++
        }
        name?.let { out += SavedPreset(it, n) }
        return out
    }

    /** A setting as Zomboid/pzopt/options.ini saves it (the game's PZ OPTIMIZATION screen); null = the build's default. */
    fun option(key: String): String? {
        val f = File(zomboidDir, "pzopt/options.ini")
        if (f.lastModified() != optionsStamp) {
            optionsStamp = f.lastModified()
            options = runCatching {
                f.readLines().mapNotNull { l -> l.takeIf { !it.startsWith("#") && '=' in it }?.let { it.substringBefore('=').trim() to it.substringAfter('=').trim() } }.toMap()
            }.getOrDefault(emptyMap())
        }
        return options[key]
    }
    private var options: Map<String, String> = emptyMap()
    private var optionsStamp = -1L

    fun applyPreset(name: String, detail: String) = log("dry run: would apply the preset \"$name\" ($detail) for the next launch")

    // --- links and issue reports ---------------------------------------------------------------------------

    /** Filled in by Main once the GL context exists: renderer, GL version, display mode. */
    var gpu = ""
    var display = ""

    /** The bug form's System field: hardware and software only (no user name, no paths). */
    fun systemInfo(): String {
        val cpu = when (os) {
            "linux" -> runCatching {
                File("/proc/cpuinfo").useLines { l -> l.firstOrNull { it.startsWith("model name") }?.substringAfter(':')?.trim() }
            }.getOrNull()
            "windows" -> System.getenv("PROCESSOR_IDENTIFIER")
            else -> null
        } ?: "?"
        val ram = runCatching {
            val b = (java.lang.management.ManagementFactory.getOperatingSystemMXBean() as com.sun.management.OperatingSystemMXBean).totalMemorySize
            "%.0f GB".format(b / 1e9)
        }.getOrDefault("?")
        return "CPU: $cpu (${Runtime.getRuntime().availableProcessors()} threads)\nGPU / driver: $gpu\nRAM: $ram\n" +
            "OS: ${System.getProperty("os.name")} ${System.getProperty("os.version")} ${System.getProperty("os.arch")}\n" +
            "Resolution / refresh: $display\n(filled in by the launcher)"
    }

    /** Screenshot / test runs: log the link instead of starting a browser on the shared desktop. */
    var linksDry = false

    fun openUrl(url: String) {
        if (linksDry) { println("link: $url"); return log("would open ${url.take(90)}") }
        val cmd = when (os) {
            "windows" -> listOf("rundll32", "url.dll,FileProtocolHandler", url)
            "macos" -> listOf("open", url)
            else -> listOf("xdg-open", url)
        }
        try {
            ProcessBuilder(cmd).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
            log("opened ${url.substringBefore('?')}")
        } catch (t: Throwable) {
            log("cannot open a browser: ${t.message}", Tone.BAD)
        }
    }

    /** A new GitHub issue from the repo's own forms (.github/ISSUE_TEMPLATE), the version fields filled in. */
    fun report(kind: String) {
        fun q(v: String) = URLEncoder.encode(v, Charsets.UTF_8)
        val platform = when (os) { "windows" -> "Windows"; "linux" -> "Linux (native)"; else -> "Other (describe below)" }
        val installed = manifest?.let { m -> m.header["release"] ?: m.header["tag"] ?: "${m.writer}, installed for ${m.header["revision"] ?: "?"}" }
            ?: "not installed"
        val params = when (kind) {
            "bug" -> listOf("template" to "bug.yml", "platform" to platform,
                "game-version" to "${build ?: "?"} (revision ${revision ?: "?"})", "pzopt-version" to installed,
                "system" to systemInfo())
            "suggestion" -> listOf("template" to "suggestion.yml")
            else -> listOf("template" to "question.yml")
        }
        val config = if (kind == "bug") listOf("config" to "Mods enabled (mods/default.txt): " + modList().let {
            if (it.isEmpty()) "none (vanilla)" else it.take(40).joinToString(", ") + if (it.size > 40) ", +${it.size - 40} more" else ""
        }) else emptyList()
        openUrl("$REPO/issues/new?" + (params + config).joinToString("&") { (k, v) -> "$k=${q(v)}" })
    }

    // --- the report dialog's files ---------------------------------------------------------------------------

    /** The settings the game's PZ OPTIMIZATION screen saves. */
    val settingsFile get() = File(zomboidDir, "pzopt/options.ini")
    /** The main menu's active mods (Mods screen): `mod = <id>,` lines. A save keeps its own copy in mods.txt. */
    val modsFile get() = File(zomboidDir, "mods/default.txt")
    /** The last game's log; the next launch starts it over. */
    val consoleFile get() = File(zomboidDir, "console.txt")

    fun modList(): List<String> = modIds(modsFile)

    /** Every save folder (Saves/<mode>/<name>), newest first. */
    fun saves(zomboid: File = zomboidDir): List<File> {
        val strict = Worktrees.untrusted(zomboid)
        return (File(zomboid, "Saves").listFiles() ?: emptyArray()).filter { it.isDirectory }
            .flatMap { mode -> (mode.listFiles() ?: emptyArray()).filter { it.isDirectory && (!strict || Sandbox.inside(it, zomboid)) }.toList() }
            .sortedByDescending { it.lastModified() }
    }

    private val sizes = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** A folder's size in bytes, summed once on a worker (null until it is known). */
    fun folderSize(dir: File): Long? {
        sizes[dir.path]?.let { return if (it < 0) null else it }
        sizes[dir.path] = -1
        Thread({
            sizes[dir.path] = runCatching { Worktrees.bytes(dir) }.getOrDefault(0L)
            wake()
        }, "size").apply { isDaemon = true }.start()
        return null
    }

    @Volatile var zipping: File? = null
    @Volatile var zipDone = 0L
    @Volatile var zipTotal = 0L
    @Volatile var lastZip: File? = null

    /**
     * A copy of [save] as [reportRoot]/<mode>-<name>-<time>.zip, written on a worker; the save is only read.
     * Then the folder holding the zip opens, ready to drag into the issue or Discord.
     */
    fun zipSave(save: File) {
        val out = File(reportRoot, "${save.parentFile.name}-${save.name}-" +
            java.time.LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmm")) + ".zip")
        zipFolder(save, out, "report") {
            lastZip = it
            log("save copied to ${home(it)} (${mb(it.length())})", Tone.GOOD)
            reveal(it)
        }
    }

    /** What the running zip is for: "report" or "backup". */
    @Volatile var zipPurpose = ""

    /** Where the zips for reports go: Zomboid/pzopt/reports; for a worktree beside its Zomboid, out of its game's reach. */
    val reportRoot: File get() = worktree?.let { File(it.dir, "reports") } ?: File(zomboidDir, "pzopt/reports")

    /**
     * Zips [save] (as <mode>/<name>/...) into [out] on a worker, one at a time; the save is only read. A link inside it is left
     * out: hostile code in the game could have pointed one at the player's private files, and these zips are posted in public.
     */
    private fun zipFolder(save: File, out: File, purpose: String, done: (File) -> Unit) {
        if (zipping != null) return log("another copy is running: wait for it", Tone.BAD)
        if (linksDry) return log("dry run: would zip ${home(save)} to ${home(out)}")
        val w = worktree
        if (w != null && worktrees.running(w)) return log("quit the game of ${w.name} first", Tone.BAD)
        zipping = save
        zipPurpose = purpose
        zipDone = 0
        zipTotal = sizes[save.path]?.takeIf { it > 0 } ?: 1
        Thread({
            val part = File(out.path + ".part")
            try {
                check(w == null || Sandbox.inside(save, w.zomboid)) { "it is a link out of the worktree" }
                out.parentFile.mkdirs()
                val links = zipTree(save, part) { zipDone += it; wake() }
                if (links > 0) log("left $links link${if (links == 1) "" else "s"} out of the zip of ${save.name}")
                check(part.renameTo(out)) { "cannot rename ${part.name}" }
                done(out)
            } catch (t: Throwable) {
                part.delete()
                log("cannot zip ${save.name}: ${t.message}", Tone.BAD)
            } finally {
                zipping = null
                wake()
            }
        }, "zip-$purpose").apply { isDaemon = true }.start()
    }

    // --- SAVES: the player's saves and their backups ------------------------------------------------------------

    class SaveInfo(val dir: File, val mode: String, val name: String, val lastPlayed: Long, val thumb: File?, val mods: Int)
    class Backup(val file: File, val time: java.time.LocalDateTime, val size: Long)

    /** Where backups go unless the player chose a folder: Zomboid/pzopt/backups; a worktree's beside its Zomboid, out of its game's reach. */
    var backupRoot: File
        get() = chosenBackupRoot ?: worktree?.let { File(it.dir, "backups") } ?: File(zomboidDir, "pzopt/backups")
        set(v) { chosenBackupRoot = v }
    private var chosenBackupRoot: File? = null
    var keepBackups = 5

    private var saveCache: List<SaveInfo>? = null
    private var saveCacheAt = 0L

    /** Every save, last played first; re-read at most every 5 s. A multiplayer save is named by its server. */
    fun saveInfos(): List<SaveInfo> {
        val now = System.currentTimeMillis()
        saveCache?.let { if (now - saveCacheAt < 5000) return it }
        saveCacheAt = now
        return saves().map { d ->
            val mode = d.parentFile.name
            val name = if (mode == "Multiplayer") Regex("^(.+)_(\\d+)_[0-9a-f]{32}(_crash)?$").find(d.name)
                ?.let { "${it.groupValues[1]}:${it.groupValues[2]}${if (it.groupValues[3].isNotEmpty()) " (crash copy)" else ""}" } ?: d.name
                else d.name
            val nMods = runCatching { File(d, "mods.txt").takeIf(Sandbox::plainFile)!!.readLines().count { Regex("^\\s*mod\\s*=").containsMatchIn(it) } }.getOrDefault(0)
            // the newest file inside: the folder's own time changes only when entries come and go
            val last = maxOf(d.lastModified(), File(d, "map_t.bin").lastModified(), File(d, "players.db").lastModified())
            SaveInfo(d, mode, name, last, File(d, "thumb.png").takeIf(Sandbox::plainFile), nMods)
        }.sortedByDescending { it.lastPlayed }.also { saveCache = it }
    }

    private fun backupDir(s: SaveInfo) = File(backupRoot, "${s.mode}/${s.dir.name}")

    /** A save's backups, newest first: <backups>/<mode>/<save>/<yyyyMMdd-HHmmss>.zip. */
    fun backups(s: SaveInfo): List<Backup> = (backupDir(s).listFiles() ?: emptyArray())
        .filter { it.name.matches(Regex("\\d{8}-\\d{6}\\.zip")) }
        .mapNotNull { f ->
            runCatching { java.time.LocalDateTime.parse(f.name.removeSuffix(".zip"), DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")) }
                .getOrNull()?.let { Backup(f, it, f.length()) }
        }.sortedByDescending { it.time }

    /** BACK UP: zips the save into its backup folder, then keeps the newest [keepBackups]. */
    fun backUp(s: SaveInfo) {
        val out = File(backupDir(s), java.time.LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")) + ".zip")
        zipFolder(s.dir, out, "backup") {
            log("backed up ${s.mode} / ${s.name} (${mb(it.length())})", Tone.GOOD)
            val old = backups(s).drop(keepBackups)
            old.forEach { b -> b.file.delete() }
            if (old.isNotEmpty()) log("removed ${old.size} older backup${if (old.size == 1) "" else "s"} of ${s.name} (keeping $keepBackups)")
        }
    }

    /** RESTORE (dry run): the save as it is moves aside, then the backup unpacks in its place. */
    fun restore(s: SaveInfo, b: Backup) {
        if (gameRunning()) return log("quit the game first: it may have ${s.name} open", Tone.BAD)
        log("dry run: would move ${s.mode}/${s.dir.name} aside to ${s.dir.name}-before-restore and unpack the backup of " +
            b.time.format(DateTimeFormatter.ofPattern("d MMM HH:mm", java.util.Locale.ENGLISH)) + " in its place")
    }

    fun deleteBackup(b: Backup) = log("dry run: would delete the backup ${home(b.file)}")

    /** All backups: count and bytes (for the head line). */
    fun backupTotals(): Pair<Int, Long> {
        val zips = backupRoot.walkTopDown().filter { it.isFile && it.name.endsWith(".zip") }.toList()
        return zips.size to zips.sumOf { it.length() }
    }

    fun chooseBackupFolder() {
        if (linksDry) return log("would open a folder picker")
        val picked = org.lwjgl.util.tinyfd.TinyFileDialogs.tinyfd_selectFolderDialog("Folder for save backups", backupRoot.path) ?: return
        backupRoot = File(picked)
        log("save backups go to ${home(backupRoot)}")
    }

    private var runningAt = 0L
    private var running = false

    /** Is a Project Zomboid game process running (checked at most once a second)? */
    fun gameRunning(): Boolean {
        val now = System.currentTimeMillis()
        if (now - runningAt > 1000) {
            runningAt = now
            running = ProcessHandle.allProcesses().anyMatch { p ->
                // the executable, not any command line that names it (a shell running pgrep would match)
                val exe = p.info().command().orElse("").substringAfterLast('/').substringAfterLast('\\')
                exe.startsWith("ProjectZomboid64") ||
                    (exe == "JavaAppLauncher" && "Project Zomboid.app/" in p.info().command().orElse("")) ||   // macOS
                    (exe.startsWith("java") && p.info().commandLine().orElse("").contains("zombie.gameStates.MainScreenState"))
            }
        }
        return running
    }

    /** Is [f], in a worktree's user folder, a link out of it? Then it is not the game's file it says it is: logs so. */
    private fun leadsOut(f: File): Boolean {
        val z = worktree?.zomboid ?: return false
        if (!f.path.startsWith(z.path + File.separator) || Sandbox.inside(f, z)) return false
        log("${home(f)} is a link out of the worktree: not opened", Tone.BAD)
        return true
    }

    /** Opens [f] with its default app (a text editor for the .ini / .txt files). */
    fun openFile(f: File) {
        if (!f.exists()) return log("not there yet: ${home(f)}", Tone.BAD)
        if (leadsOut(f)) return
        if (linksDry) return log("would open ${home(f)}")
        run(when (os) {
            "windows" -> listOf("cmd", "/c", "start", "", f.path)
            "macos" -> listOf("open", f.path)
            else -> listOf("xdg-open", f.path)
        }, "opened ${home(f)}")
    }

    /** Shows [f] in the file manager (selected where the OS can). */
    fun reveal(f: File) {
        val target = if (f.exists()) f else f.parentFile
        if (leadsOut(target)) return
        if (linksDry) return log("would show ${home(target)}")
        run(when (os) {
            "windows" -> listOf("explorer", "/select,", target.path)
            "macos" -> listOf("open", "-R", target.path)
            else -> listOf("xdg-open", (if (target.isDirectory) target else target.parentFile).path)
        }, "showed ${home(target)}")
    }

    private fun run(cmd: List<String>, done: String) {
        try {
            ProcessBuilder(cmd).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
            log(done)
        } catch (t: Throwable) {
            log("cannot start ${cmd[0]}: ${t.message}", Tone.BAD)
        }
    }

    /** Set by Main: the window's clipboard. */
    var clipboard: (String) -> Unit = {}

    /**
     * The report text for GitHub (a blank issue or the form's boxes) and Discord: Markdown both render, short enough for one
     * Discord message (2,000 characters). Hardware and versions only: no paths, no user name.
     */
    fun reportTemplate(onlyMod: Boolean, singlePlayer: Boolean): String {
        val mods = modList()
        val installed = manifest?.let { m -> m.header["release"] ?: m.header["tag"] ?: "installed for ${m.header["revision"] ?: "?"}" }
            ?: "not installed"
        return listOf(
            "**What happens:** ",
            "**What I expected:** ",
            "**Steps:** 1. ",
            "",
            "**Only PZ Optimization enabled:** ${if (onlyMod) "yes, still happens" else "not tested"}",
            "**Single player:** ${if (singlePlayer) "yes, still happens" else "not tested"}",
            "**Game:** ${build ?: "?"} (revision ${revision ?: "?"}) · **PZ Optimization:** $installed",
            "**Mods:** " + if (mods.isEmpty()) "none" else mods.take(12).joinToString(", ") + if (mods.size > 12) " +${mods.size - 12} more" else "",
            "**System:** " + systemInfo().lines().filter { ':' in it }.joinToString(" · ") { it.substringAfter(':').trim() },
            "**Attached:** options.ini, default.txt, console.txt, save zip",
        ).joinToString("\n")
    }

    // --- actions --------------------------------------------------------------------------------------------

    /** Set by Main: the game has started (called on a worker thread). */
    var onStarted: () -> Unit = {}

    /** PLAY. A worktree's game really starts; the main game's is still a dry run in this prototype. */
    fun play(steam: Boolean) {
        worktree?.let { w ->
            if (linksDry) return log("dry run: would start ${w.name}: ${worktrees.arguments(w, steam).joinToString(" ")}")
            return worktrees.play(w, steam, onStarted)
        }
        val dir = gameDir ?: return log("no game folder", Tone.BAD)
        val cmd = when {
            steam -> "steam://rungameid/108600"
            os == "windows" -> File(dir, "ProjectZomboid64.exe").path
            os == "macos" -> "open -a \"Project Zomboid\""
            else -> (File(dir.parentFile, "projectzomboid.sh").takeIf { it.isFile } ?: File(dir, "ProjectZomboid64")).path
        }
        log("dry run: would start ${home(cmd)}")
    }

    fun update() {
        val r = latest
        if (r == null) return log("dry run: no release information yet ($latestState)")
        log("dry run: would fetch ${r.tag} for revision ${revision ?: "?"} and replace the listed files")
    }

    fun uninstall() {
        val m = manifest ?: return log("nothing to uninstall: no pzopt-installed.txt", Tone.BAD)
        log("dry run: would remove the ${"%,d".format(m.files.size)} listed files and restore ProjectZomboid64.json")
    }

    /** Read-only: hashes every listed file against the manifest. */
    fun verify() {
        val dir = gameDir ?: return
        val m = manifest ?: return log("nothing to verify: no pzopt-installed.txt", Tone.BAD)
        if (verifying) return
        verifying = true
        verifyTotal = m.files.size
        verifyDone = 0
        Thread({
            val bad = AtomicInteger()
            val missing = AtomicInteger()
            val md = MessageDigest.getInstance("SHA-256")
            for ((path, sha) in m.files) {
                val f = File(dir, path)
                if (!f.isFile) missing.incrementAndGet()
                else {
                    val got = md.digest(f.readBytes()).joinToString("") { "%02x".format(it) }
                    if (!got.equals(sha, ignoreCase = true)) bad.incrementAndGet()
                }
                verifyDone++
                if (verifyDone % 64 == 0) wake()
            }
            verifying = false
            if (bad.get() == 0 && missing.get() == 0) log("verified ${"%,d".format(m.files.size)} files: all match", Tone.GOOD)
            else log("verify: ${bad.get()} changed, ${missing.get()} missing of ${"%,d".format(m.files.size)}", Tone.BAD)
        }, "verify").apply { isDaemon = true }.start()
    }

    companion object {
        const val REPO = "https://github.com/xD3I/PZ_Optimization"
        const val DISCORD = "https://discord.gg/wD7T4a53e7"
        const val WORKSHOP = "https://steamcommunity.com/sharedfiles/filedetails/?id=3805285544"

        /**
         * The launcher's own folder: its settings and the LWJGL it keeps (the starters look in the same place). Not in any
         * Zomboid folder: a game writes there, and the launcher runs outside the sandbox.
         */
        fun ownFolder(os: String): File {
            val h = System.getProperty("user.home")
            return when (os) {
                "windows" -> File(System.getenv("LOCALAPPDATA") ?: "$h/AppData/Local", "pzopt-launcher")
                "macos" -> File(h, "Library/Application Support/pzopt-launcher")
                else -> File(System.getenv("XDG_DATA_HOME")?.takeIf { it.startsWith("/") } ?: "$h/.local/share", "pzopt-launcher")
            }
        }

        /** Zips the folder [save] as <its parent's name>/<its name>/... into the new file [part]; how many links it left out. */
        fun zipTree(save: File, part: File, copied: (Long) -> Unit = {}): Int {
            var links = 0
            val root = save.toPath().toRealPath()
            val prefix = "${save.parentFile.name}/${save.name}/"
            java.nio.file.Files.deleteIfExists(part.toPath())
            val new = java.nio.file.Files.newOutputStream(part.toPath(), java.nio.file.StandardOpenOption.CREATE_NEW, java.nio.file.StandardOpenOption.WRITE)
            java.util.zip.ZipOutputStream(new.buffered()).use { z ->
                java.nio.file.Files.walkFileTree(root, object : java.nio.file.SimpleFileVisitor<java.nio.file.Path>() {
                    override fun visitFile(f: java.nio.file.Path, a: java.nio.file.attribute.BasicFileAttributes): java.nio.file.FileVisitResult {
                        if (a.isSymbolicLink) links++
                        if (a.isRegularFile) {
                            z.putNextEntry(java.util.zip.ZipEntry(prefix + root.relativize(f).toString().replace('\\', '/'))
                                .apply { time = a.lastModifiedTime().toMillis() })   // a restore gives the files back their own times
                            java.nio.file.Files.newInputStream(f, java.nio.file.LinkOption.NOFOLLOW_LINKS).use { it.copyTo(z) }
                            z.closeEntry()
                            copied(a.size())
                        }
                        return java.nio.file.FileVisitResult.CONTINUE
                    }
                })
            }
            return links
        }

        /** The game folder inside a Steam ProjectZomboid folder, per OS layout. */
        fun gameIn(root: File): File? = listOf(File(root, "projectzomboid"), root,
            File(root, "Project Zomboid.app/Contents/Java")).firstOrNull(::isGame)

        /** The file that makes [dir] a game: Build 42's jar, or a class of Build 41, which lies loose in the folder. */
        fun marker(dir: File): File = File(dir, "projectzomboid.jar").let { if (it.isFile) it else File(dir, "zombie/core/Core.class") }
        fun isGame(dir: File): Boolean = marker(dir).isFile

        /** A class of the game in [dir], from its jar (Build 42) or the folder (Build 41). */
        fun classBytes(dir: File, path: String): ByteArray? {
            val jar = File(dir, "projectzomboid.jar")
            if (!jar.isFile) return File(dir, path).takeIf { it.isFile }?.readBytes()
            return ZipFile(jar).use { z -> z.getEntry(path)?.let { z.getInputStream(it).readBytes() } }
        }

        /** The value of a `static final int` of a class file. */
        fun constantInt(cls: ByteArray, field: String): Int? = runCatching {
            val d = java.io.DataInputStream(cls.inputStream())
            d.skipBytes(8)
            val n = d.readUnsignedShort()
            val utf = arrayOfNulls<String>(n)
            val ints = IntArray(n)
            var i = 1
            while (i < n) {
                when (val tag = d.readUnsignedByte()) {
                    1 -> utf[i] = d.readUTF()
                    3 -> ints[i] = d.readInt()
                    5, 6 -> { d.skipBytes(8); i++ }
                    7, 8, 16, 19, 20 -> d.skipBytes(2)
                    15 -> d.skipBytes(3)
                    4, 9, 10, 11, 12, 17, 18 -> d.skipBytes(4)
                    else -> error("constant pool tag $tag")
                }
                i++
            }
            d.skipBytes(6)
            d.skipBytes(2 * d.readUnsignedShort())
            repeat(d.readUnsignedShort()) {
                d.skipBytes(2)
                val name = utf[d.readUnsignedShort()]
                d.skipBytes(2)
                repeat(d.readUnsignedShort()) {
                    val attr = utf[d.readUnsignedShort()]
                    val len = d.readInt()
                    if (name == field && attr == "ConstantValue") return@runCatching ints[d.readUnsignedShort()]
                    d.skipBytes(len)
                }
            }
            null
        }.getOrNull()

        /** The ids of a mod list as the game writes it (mods/default.txt, a save's mods.txt): `mod = <id>,` lines. */
        fun modIds(f: File): List<String> = runCatching {
            f.takeIf { it.isFile }!!.readLines().mapNotNull { l ->
                Regex("^\\s*mod\\s*=\\s*\\\\?([^,]+?)\\s*,?\\s*$").find(l)?.groupValues?.get(1)
            }
        }.getOrDefault(emptyList())

        /** The files pzopt-installed.txt lists, relative to the game folder. */
        fun installedPaths(f: File): List<String> = runCatching {
            f.readLines().mapNotNull { l -> l.takeIf { !it.startsWith("#") && ' ' in it }?.substringBeforeLast(' ') }
        }.getOrDefault(emptyList())

        fun mb(b: Long) = when {
            b < 1024 -> "$b B"
            b < 1024 * 1024 -> "${b / 1024} KB"
            b < 1024L * 1024 * 1024 -> "%.1f MB".format(b / 1048576.0)
            else -> "%.2f GB".format(b / 1073741824.0)
        }

        fun home(p: Any): String {
            val h = System.getProperty("user.home")
            val s = p.toString()
            return if (s.startsWith(h)) "~" + s.substring(h.length) else s
        }

        /** The game folder: where LWJGL was loaded from, else the usual Steam paths. */
        fun findGameDir(): File? {
            try {
                val loc = org.lwjgl.Version::class.java.protectionDomain.codeSource.location
                val f = File(loc.toURI())
                if (f.isFile && f.name == "projectzomboid.jar") return f.parentFile
            } catch (_: Throwable) {
            }
            val h = System.getProperty("user.home")
            return listOf(
                "$h/.local/share/Steam/steamapps/common/ProjectZomboid/projectzomboid",
                "$h/.steam/steam/steamapps/common/ProjectZomboid/projectzomboid",
                "C:/Program Files (x86)/Steam/steamapps/common/ProjectZomboid",
                "$h/Library/Application Support/Steam/steamapps/common/ProjectZomboid/Project Zomboid.app/Contents/Java",
            ).map(::File).firstOrNull(::isGame)
        }
    }
}
