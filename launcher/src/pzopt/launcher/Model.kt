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
 * made for first (from the body's "for game revision <rev> (Build <b>)."), the notes after that sentence, and the revisions it has a
 * zip for (`pzopt-<revision>-classes.zip`, one per game version; the installers take the one of the game).
 */
class Release(val tag: String, val published: java.time.LocalDateTime, val revision: String?, val build: String?,
              val notes: String, val url: String, val zips: Set<String>) {
    fun fits(game: String?) = game != null && if (zips.isEmpty()) game == revision else game in zips
    val commit: String get() = tag.substringAfterLast('-')
    val translatedNotes by lazy { Language.release(tag, notes) }
    /** The notes' first sentence, for the table. */
    val summary: String get() = (translatedNotes ?: notes).lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.removePrefix("- ")?.let {
        val dot = Regex("\\.(\\s|$)|。").find(it)
        if (dot != null) it.substring(0, dot.range.first + 1) else it
    } ?: ""
}

/** A Project Zomboid folder and what its classes say. */
class GameInstall(val dir: File, val revision: String?, val build: String?, val steam: Boolean)

/** Mode directories are also backup paths. Translate only known display names, never a custom mode or save name. */
fun saveModeLabel(mode: String): String = when (mode) {
    "Sandbox" -> if (Language.chinese) tr("Sandbox mode") else mode
    "Apocalypse", "Survivor", "Builder", "Outbreak", "Rising", "Extinction", "Multiplayer",
    "Survival", "Beginner", "Tutorial", "LastStand", "You Have One Day", "Winter is Coming",
    "A Storm is Coming", "The Descending Fog", "A Really CD DA", "Kingsmouth", "Studio",
    "28 Minutes Later", "Top Of The World", "The Bunker", "Opening Hours", "In The Woods",
    "Custom Start Location Challenge", "Skyscraper Challenge!" -> tr(mode)
    else -> mode
}

private val multiplayerSave = Regex("""(.+)_(\d+)_[0-9a-f]{32}(_crash)?""")

/** Keep folder names intact for all disk operations, even when displaying a server and port. */
fun saveDisplayName(dir: File): String {
    if (dir.parentFile?.name != "Multiplayer") return dir.name
    val match = multiplayerSave.matchEntire(dir.name) ?: return dir.name
    val (server, port, crash) = match.destructured
    return "$server:$port" + if (crash.isEmpty()) "" else tr(" (crash copy)")
}

/** Localize the displayed message only. The original codes stay available to the model. */
internal fun releaseStateLabel(state: String): String {
    if (!Language.chinese) return state
    val limit = "GitHub answers 60 requests an hour from one connection and they are used up"
    if (state == limit) return tr(limit)
    if (state.startsWith("$limit, again in ") && state.endsWith(" min")) {
        state.removePrefix("$limit, again in ").removeSuffix(" min").toLongOrNull()?.let {
            return tr(limit) + tr(", again in {0} min", it)
        }
    }
    if (state.startsWith("GitHub answered with error ")) {
        state.substringAfterLast(' ').toIntOrNull()?.let { return tr("GitHub answered with error {0}", it) }
    }
    return tr(state)
}

class LogLine(val time: String, val text: String, val tone: Tone)

/** QUIET: for the log in HELP only, not for the foot of the window. */
enum class Tone { PLAIN, GOOD, BAD, QUIET }

/**
 * The launcher's state. Everything is read from the game folder (no game class is loaded: the revision and
 * the build number come out of the jar's class files). What is slow runs on workers and says in the log how it went.
 */
class Model(gameDir: File?, private val offline: Boolean, stateFile: File? = null, internal val wake: () -> Unit) {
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

    fun lastLine(): LogLine? = synchronized(logLock) { lines.lastOrNull { it.tone != Tone.QUIET } }

    fun lastLines(n: Int): List<LogLine> = synchronized(logLock) { lines.takeLast(n) }

    fun start() {
        // the main game: the one chosen before, else the first in Steam's libraries
        if (mainGame == null) {
            mainGame = worktrees.setting("main-game")?.let(::File)?.takeIf(::isGame)
                ?: steamLibraries().firstNotNullOfOrNull { gameIn(File(it, "steamapps/common/ProjectZomboid")) }
            gameDir = mainGame
        }
        worktrees.currentPath?.let { path ->
            val w = worktrees.read(File(path))?.takeIf { it.game != null }
            if (w != null) enter(w)
            else { log(tr("the worktree in use is gone: {0}; back to the main game", home(path)), Tone.BAD); worktrees.currentPath = null }
        }
        readGame()
        if (!worktrees.readOnly) Thread({ shortcuts.refresh(); if (!linksDry) mendLists() }, "shortcuts").apply { isDaemon = true }.start()
        if (os == "linux") Thread({ sandboxProblem = Sandbox.problem(); wake() }, "sandbox-check").apply { isDaemon = true }.start()
        if (!offline && checkUpdates) {
            Thread({ checkRelease() }, "release-check").apply { isDaemon = true }.start()
            Thread({ runCatching { self.look() } }, "launcher-check").apply { isDaemon = true }.start()
        }
    }

    @Volatile private var stale = false

    /** Called before each frame: takes in what a worker changed in the game folder. */
    fun tick() {
        if (!stale) return
        stale = false
        installs = null
        envsAt = 0
        readGame()
    }

    /** Asks GitHub for the releases again. */
    fun refreshReleases() {
        if (linksDry || latestState == "checking") return
        latestState = "checking"
        Thread({ checkRelease(true) }, "release-check").apply { isDaemon = true }.start()
    }

    private fun readGame() {
        val dir = gameDir
        revision = null; build = null; manifest = null; installedCommit = null
        if (dir == null || !isGame(dir)) {
            log(tr("Project Zomboid was not found in Steam: choose its folder in VERSIONS"), Tone.BAD)
            return
        }
        gameVersion(dir).let { revision = it.first; build = it.second }
        // Steam leaves PZ Optimization's files behind when it switches the game to Build 41, which has no use for them
        manifest = if (otherGame) null else readManifest(File(dir, "pzopt-installed.txt"))
        installedCommit = if (otherGame) null else pzoptCommit(dir)
        log(tr("game: {0} · build {1} · revision {2}", home(dir), build ?: "?", revision ?: "?"), Tone.QUIET)
        val m = manifest
        if (otherGame) log(tr("PZ Optimization is for Build 42: this is the stock game"), Tone.QUIET)
        else if (m == null) log(tr("PZ Optimization is not installed in this folder"), Tone.QUIET)
        else log(tr("PZ Optimization: {0} files listed in pzopt-installed.txt ({1})", "%,d".format(m.files.size), tr(m.writer)), Tone.QUIET)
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
    val worktrees = Worktrees(os, mainZomboid, stateFile ?: File(ownFolder(os), "launcher.properties"), ::steamLibraries, ::log, wake).also { w ->
        w.buildOf = { classBytes(it, "zombie/core/Core.class")?.let(::buildFromCore) }
    }

    val mods = Mods(worktrees, os, ::log, wake)

    // --- the launcher's own settings, kept in launcher.properties ------------------------------------------------

    private fun flag(key: String, def: Boolean) = worktrees.setting(key)?.let { it == "on" } ?: def
    private fun keep(key: String, on: Boolean) = worktrees.keep(key, if (on) "on" else "off")

    private val launchKey get() = "launch" + (worktree?.let { ":" + it.dir.path } ?: "")
    /** Start through Steam (true) or directly, remembered for each game. A worktree that has a sandbox starts in it until the player picks Steam. */
    var steam: Boolean
        get() = worktrees.setting(launchKey)?.let { it == "steam" } ?: worktree?.let { !worktrees.sandboxed(it, false) } ?: true
        set(v) = worktrees.keep(launchKey, if (v) "steam" else "direct")
    var checkUpdates: Boolean
        get() = flag("check-updates", true)
        set(v) = keep("check-updates", v)
    var closeOnStart: Boolean
        get() = flag("close-on-start", false)
        set(v) = keep("close-on-start", v)
    var backUpFirst: Boolean
        get() = flag("back-up-first", true)
        set(v) = keep("back-up-first", v)

    /** Why the sandbox cannot run on this PC; null = it can, or it is not known yet. */
    @Volatile var sandboxProblem: String? = null
        private set

    /** Changes a worktree's sandbox setting (sandbox, network, x11) for its next start. */
    fun setWorktree(w: Worktree, key: String, on: Boolean) {
        if (linksDry) return log(tr("dry run: would set {0} {1} for {2}", tr(key), if (on) tr("on") else tr("off"), w.name))
        worktrees.set(w, key, on)
        if (worktree?.dir == w.dir) worktrees.read(w.dir)?.let { worktree = it }
        if (key == "sandbox" && !on) log(tr("{0} starts without a sandbox: its mods and servers can reach your files", w.name), Tone.BAD)
    }

    /** Which of [w]'s two games PLAY starts: its native image (true) or Java. */
    fun useImage(w: Worktree, on: Boolean) {
        val mode = if (on) tr("as its native image") else tr("with Java")
        if (linksDry) return log(tr("dry run: would start {0} {1}", w.name, mode))
        setWorktree(w, "image", on)
        worktrees.native.died.remove(w.dir.path)
        log(tr("{0} starts {1}", w.name, mode))
    }

    fun convert(w: Worktree, phone: Boolean = false) { if (linksDry) log("dry run: would convert ${w.name}${if (phone) " for a phone" else ""}") else worktrees.native.convert(w, phone) }
    fun deletePhone(w: Worktree) { if (linksDry) log("dry run: would delete the phone's package of ${w.name}") else worktrees.native.deletePhone(w) }
    fun deleteImage(w: Worktree) {
        if (linksDry) return log(tr("dry run: would delete the native image of {0}", w.name))
        worktrees.native.delete(w)
        if (worktree?.dir == w.dir) worktrees.read(w.dir)?.let { worktree = it }
    }

    /** Does Steam show [w]'s game the subscribed mods too (true), or does it only have its own copies? */
    fun shareWorkshop(w: Worktree, on: Boolean) {
        if (linksDry) return log(tr("dry run: would {0} the Workshop for {1}", if (on) tr("open") else tr("close"), w.name))
        worktrees.set(w, "workshop", if (on) "shared" else "isolated")
        if (worktree?.dir == w.dir) worktrees.read(w.dir)?.let { worktree = it }
        worktrees.rescanMods()
        log(if (on) tr("{0}: with Steam its game has the subscribed mods too, and gets a server's Workshop mods", w.name) else tr("{0}: only its own mods", w.name))
    }

    // --- the mods of the game in use -----------------------------------------------------------------------------

    /** The game in use, as a place mods are looked for in. */
    fun modSource(): Source? = gameDir?.takeIf(::isGame)?.let { Source(worktree?.name ?: "Main game", it, zomboidDir, worktree, build) }

    /** Where a worktree's new mods come from: the Workshop items on this PC and the main game's mods folder, as the game in use reads them. */
    fun modLibrary(): List<ModFolder>? = gameDir?.let { worktrees.mods(Source("Main game", it, mainZomboid, null, build)) }

    /** A mod list: the one for new games ([save] null) or a save's. */
    class ModList(val file: File, val save: SaveInfo?)

    fun modLists(): List<ModList> = listOf(ModList(modsFile, null)) + saveInfos().filter { it.mode != "Multiplayer" }.map { ModList(File(it.dir, "mods.txt"), it) }

    private fun modsBusy(): String? = worktree?.let { mods.problem(it) } ?: if (worktree == null && mainRunning()) tr("quit the game first: it writes its own list over this one") else null

    /** Switches [m] on or off in [list], with what goes with it. */
    fun switchMod(list: ModList, all: List<ModFolder>, m: ModFolder, on: Boolean) {
        modsBusy()?.let { return log(it, Tone.BAD) }
        val c = mods.switch(mods.read(list.file), all, m.id, on)
        if (linksDry) return log(tr("dry run: would switch {0} {1} in {2}", m.name, if (on) tr("on") else tr("off"), home(list.file)))
        try {
            list.file.parentFile.mkdirs()
            mods.write(list.file, c.ids)
            saveCache = null
            envsAt = 0
            log(tr("{0} is {1} for {2}", m.name, if (on) tr("on") else tr("off"), list.save?.name ?: tr("new games")) + if (c.also.isEmpty()) "" else tr(", so {0} {1}", if (c.also.size == 1) "is" else "are", c.also.joinToString(", ")))
            if (c.missing.isNotEmpty()) log(tr("{0} needs {1}, which is not here: the game leaves it out", m.name, c.missing.joinToString(", ")), Tone.BAD)
            if (on) m.incompatible.filter { i -> c.ids.any { it.equals(i, true) } }.takeIf { it.isNotEmpty() }?.let { log(tr("{0} says it does not work with {1}", m.name, it.joinToString(", ")), Tone.BAD) }
        } catch (t: Throwable) {
            log(tr("cannot write {0}: {1}", home(list.file), t.message), Tone.BAD)
        }
    }

    /** Makes a save's mods the ones of the menu and of new games. */
    fun useList(from: ModList) {
        modsBusy()?.let { return log(it, Tone.BAD) }
        val ids = mods.read(from.file)
        if (ids.isEmpty()) return log(tr("{0} has no mods on its list", from.save?.name), Tone.BAD)
        if (linksDry) return log("dry run: would write ${ids.size} mods to ${home(modsFile)}")
        try {
            modsFile.parentFile.mkdirs()
            mods.write(modsFile, ids)
            envsAt = 0
            log(tr("the {0} mods of {1} are on for new games", ids.size, from.save?.name), Tone.GOOD)
        } catch (t: Throwable) {
            log(tr("cannot write {0}: {1}", home(modsFile), t.message), Tone.BAD)
        }
    }

    /** Copies [picks] and what they need into the worktree in use, and switches them on in [list] (null: leaves them off). */
    fun addMods(picks: List<ModFolder>, library: List<ModFolder>, have: List<ModFolder>, list: ModList?) {
        val w = worktree ?: return log(tr("the main game's mods come from the Workshop: subscribe there"), Tone.BAD)
        val (all, missing) = mods.closure(picks, library, have)
        if (missing.isNotEmpty()) log(tr("not on this PC, needed: {0}. Subscribe to it in the Workshop, then add it here", missing.joinToString(", ")), Tone.BAD)
        if (linksDry) return log(tr("dry run: would copy {0} mods into {1}", all.size, w.name))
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
        if (linksDry) return log(tr("dry run: would update {0} mods of {1}", from.size, w.name))
        mods.add(w, from, "UPDATING") { mods.forgetNewer(w) }
    }

    fun removeMod(m: ModFolder) {
        val w = worktree ?: return
        if (linksDry) return log(tr("dry run: would remove {0} from {1}", m.name, w.name))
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
        menu.close()
        installs = null
        lastZip = null
    }

    /** Every tab and PLAY turn to this worktree (null: the main game), now and the next time the launcher opens. */
    fun use(w: Worktree?) {
        if (w != null && w.game == null) return log(tr("{0} has no game in {1}", w.name, home(w.copyRoot)), Tone.BAD)
        enter(w)
        worktrees.currentPath = w?.dir?.path
        log(if (w == null) tr("in use: the main game") else tr("in use: the worktree {0}", w.name))
        readGame()
    }

    /** Deletes a worktree with its saves (the page asked first); the one in use gives way to the main game. */
    fun deleteWorktree(w: Worktree) {
        if (linksDry) return log(tr("dry run: would delete {0}", home(w.dir)))
        if (worktrees.running(w)) return log(tr("quit the game of {0} first", w.name), Tone.BAD)
        if (w.dir == worktree?.dir) use(null)
        worktrees.delete(w) { shortcuts.forget(w) }
    }

    /** An icon on the desktop, or an entry in Steam's library, that starts [w]. */
    fun shortcut(w: Worktree, steam: Boolean, on: Boolean) {
        if (linksDry) {
            val place = if (steam) tr("in Steam") else tr("on the desktop")
            return log(if (on) tr("dry run: would put {0} {1}", w.name, place) else tr("dry run: would take {0} off {1}", w.name, place))
        }
        if (steam) shortcuts.steam(w, on) else shortcuts.desktop(w, on)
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
        if (linksDry) return log(tr("would open a folder picker"))
        val picked = org.lwjgl.util.tinyfd.TinyFileDialogs.tinyfd_selectFolderDialog(tr("Folder for game worktrees"),
            worktrees.root(mainGame).path) ?: return
        worktrees.setRoot(File(picked))
        log(tr("new worktrees go to {0}", home(picked)))
    }

    /** Adds a game folder (any version) to make a worktree from; the launcher stays on the one in use. */
    fun addGameFolder(): File? {
        if (linksDry) { log(tr("would open a folder picker")); return null }
        val picked = org.lwjgl.util.tinyfd.TinyFileDialogs.tinyfd_selectFolderDialog(tr("Project Zomboid folder"),
            gameDir?.path ?: System.getProperty("user.home")) ?: return null
        val dir = gameIn(File(picked))
        if (dir == null) { log(tr("no Project Zomboid in {0}", home(picked)), Tone.BAD); return null }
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
            EnvInfo(w, w?.name ?: tr("Main game"), game, z, b, rev, game?.takeIf { b?.startsWith("41.") != true }?.let(::pzoptCommit), modIds(File(z, "mods/default.txt")).size,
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

    /** Where Steam is installed on Windows (any drive), as it writes into the registry. */
    private val windowsSteam: String? by lazy {
        if (os != "windows") null else runCatching {
            val p = ProcessBuilder("reg", "query", "HKCU\\Software\\Valve\\Steam", "/v", "SteamPath").redirectErrorStream(true).start()
            val out = p.inputStream.bufferedReader().readText()
            Regex("SteamPath\\s+REG_SZ\\s+(.+)").find(out)?.groupValues?.get(1)?.trim()
        }.getOrNull()
    }

    private fun steamRoots(): List<File> {
        val h = System.getProperty("user.home")
        return (listOf("$h/.local/share/Steam", "$h/.steam/steam", "$h/.var/app/com.valvesoftware.Steam/.local/share/Steam", "C:/Program Files (x86)/Steam",
            "$h/Library/Application Support/Steam") + listOfNotNull(windowsSteam)).map(::File)
    }

    private fun steamLibraries(): List<File> {
        val roots = steamRoots()
        val libs = LinkedHashSet<File>(roots.filter { it.isDirectory })
        for (r in roots) {
            val vdf = File(r, "steamapps/libraryfolders.vdf")
            if (!vdf.isFile) continue
            Regex("\"path\"\\s+\"([^\"]+)\"").findAll(vdf.readText()).forEach { libs += File(it.groupValues[1].replace("\\\\", "/")) }
        }
        return libs.toList()
    }

    /** CHOOSE FOLDER: the OS's folder picker (tinyfd); the folder joins the list and is used. */
    fun chooseFolder() {
        if (linksDry) return log(tr("would open a folder picker"))
        val picked = org.lwjgl.util.tinyfd.TinyFileDialogs.tinyfd_selectFolderDialog(tr("Project Zomboid folder"),
            gameDir?.path ?: System.getProperty("user.home")) ?: return
        val dir = gameIn(File(picked))
        if (dir == null) return log(tr("no Project Zomboid in {0}", home(picked)), Tone.BAD)
        chosen += dir
        installs = null
        selectGame(dir)
        if (mainGame == dir) worktrees.keep("main-game", dir.path)
    }

    // --- PZ Optimization in the game in use -----------------------------------------------------------------------

    val self = SelfUpdate(os, ::log, wake)
    val shortcuts = Shortcuts(worktrees, os, (stateFile ?: File(ownFolder(os), "x")).absoluteFile.parentFile, self.exe, self.version, ::steamRoots, ::log, wake)
    /** Closes the window. */
    var quit: () -> Unit = {}
    val installer = Installer(os, ownFolder(os), ::log, wake)

    /** The newest release made for this game. */
    val fitting: Release? get() = releases.firstOrNull { it.fits(revision) }
    val installedRelease: Release? get() = installedCommit?.let { c -> releases.firstOrNull { it.commit.startsWith(c) || c.startsWith(it.commit) } }

    private fun installerProblem(): String? = when {
        gameDir == null -> tr("no game folder")
        installer.job != null -> tr("wait: {0}", installer.job)
        worktrees.job != null -> tr("wait: {0} {1}", worktrees.job!!.action, worktrees.job!!.name)
        inUseRunning() -> tr("quit the game first: its files cannot change while it runs")
        else -> null
    }

    /** Puts a release into the game in use, in the place of the one that is there. */
    fun installRelease(r: Release) {
        installerProblem()?.let { return log(it, Tone.BAD) }
        if (!r.fits(revision))
            return log(tr("{0} is for game revision {1}, this game is {2}: not installed", r.commit, r.zips.ifEmpty { setOf(r.revision ?: "?") }.joinToString(", "), revision ?: "?"), Tone.BAD)
        val dir = gameDir!!
        if (linksDry) return log(tr("dry run: would install {0} into {1}", r.tag, home(dir)))
        menu.close()
        installer.install(dir, r.tag, r.commit) {
            stale = true
            if (steamOption() != null) log(tr("PLAY works now. To start the game from Steam's own library it needs a launch option: COPY STEAM LAUNCH OPTION in VERSIONS"))
        }
    }

    fun uninstall() {
        if (manifest == null) return log(tr("PZ Optimization is not in this game"), Tone.BAD)
        installerProblem()?.let { return log(it, Tone.BAD) }
        val dir = gameDir!!
        if (linksDry) return log(tr("dry run: would remove PZ Optimization from {0}", home(dir)))
        menu.close()
        installer.uninstall(dir) { stale = true }
    }

    /**
     * macOS: the line the main game needs in its Steam launch options, or its PZ Optimization stays off (a worktree, and a direct
     * start, do without); null elsewhere.
     */
    fun steamOptionMac(): String? = gameDir?.takeIf { os == "macos" && worktree == null }?.let { File(it, "pzopt/agent/pzopt-agent.jar") }?.takeIf { it.isFile }
        ?.let { "JAVA_TOOL_OPTIONS=\"-javaagent:'${it.path}'\" %command%" }

    /** Windows: the launch options Steam has for the game (it writes them down with a delay); "" = none, null = not found out. */
    private fun launchOptions(): String? {
        val now = System.currentTimeMillis()
        if (now - optionsAt > 2000) {
            optionsAt = now
            options = runCatching { SteamStart.options(File(shortcuts.steamList().parentFile, "localconfig.vdf"), Worktrees.APPID) }.getOrNull()
        }
        return options
    }
    private var optionsAt = 0L
    private var options: String? = null

    /** Windows: Steam's own start of the main game would end at once, for want of the launch option (see SteamStart). */
    fun steamOptionMissing(): Boolean = agentNeedsOption() && !SteamStart.complete(launchOptions().orEmpty())

    private fun agentNeedsOption(): Boolean {
        val dir = gameDir?.takeIf { os == "windows" && worktree == null } ?: return false
        val json = File(dir, "ProjectZomboid64.json")
        val stamp = json.lastModified()
        if (agentJson != json.path || agentStamp != stamp) {
            agentHere = runCatching { "pzopt-agent.jar" in json.readText() }.getOrDefault(false) && File(dir, "pzopt-launch.cmd").isFile
            agentJson = json.path; agentStamp = stamp
        }
        return agentHere
    }
    private var agentJson: String? = null
    private var agentStamp = 0L
    private var agentHere = false

    /** What the player has to put into Steam's launch options to start the game from Steam's own library, or null. */
    fun steamOption(): String? = steamOptionMac() ?: gameDir?.takeIf { steamOptionMissing() }?.let(SteamStart::line)

    fun copySteamOption() {
        clipboard(steamOption() ?: return)
        log(tr("launch option copied: paste it in Steam > Project Zomboid > Properties > Launch options"), Tone.GOOD)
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
        log(tr("cannot read the game in {0}: {1}", home(dir), t.message), Tone.BAD)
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

    /** GitHub's release list, newest first. */
    fun parseReleases(json: String): List<Release> = releasesOf(releaseMaps(json))

    @Suppress("UNCHECKED_CAST")
    private fun releaseMaps(json: String) = (Json.parse(json) as? List<Map<String, Any?>>).orEmpty()

    private fun releasesOf(list: List<Map<String, Any?>>): List<Release> {
        return list.filter { it["draft"] != true }.mapNotNull { r ->
            val tag = r["tag_name"] as? String ?: return@mapNotNull null
            val text = (r["body"] as? String ?: "").replace("\r", "")
            val m = Regex("for game revision ([0-9a-f]{10})(?: \\(Build ([\\d.]+)\\))?\\.\\s*").find(text)
            val zips = (r["assets"] as? List<*>).orEmpty().filterIsInstance<Map<String, Any?>>()
                .mapNotNull { a -> (a["name"] as? String)?.let { Regex("pzopt-([0-9a-f]{10})-classes\\.zip").matchEntire(it) }?.groupValues?.get(1) }.toSet()
            if (m == null && zips.isEmpty()) return@mapNotNull null       // the launcher's own release: nothing for a game
            val pub = (r["published_at"] as? String)?.let {
                java.time.LocalDateTime.ofInstant(java.time.Instant.parse(it), java.time.ZoneId.systemDefault())
            } ?: java.time.LocalDateTime.MIN
            Release(tag, pub, m?.groupValues?.get(1), m?.groupValues?.get(2)?.ifEmpty { null },
                if (m != null) text.substring(m.range.last + 1).trim() else text.trim(),
                r["html_url"] as? String ?: "$REPO/releases/tag/$tag", zips)
        }.sortedByDescending { it.published }
    }

    /**
     * The releases GitHub named before. GitHub answers 60 requests an hour from one connection and the whole list is three of them:
     * with this file a start asks for the newest page only, and the list is there without a connection too.
     */
    private val releaseFile = File((stateFile ?: File(ownFolder(os), "x")).absoluteFile.parentFile, "releases.json")

    private fun keepReleases(list: Collection<Map<String, Any?>>, whole: Long) {
        fun q(v: Any?) = "\"" + v.toString().map { c -> if (c == '"' || c == '\\' || c < ' ') "\\u%04x".format(c.code) else c.toString() }.joinToString("") + "\""
        val text = list.joinToString(",\n", "{\"whole\":\"$whole\",\"releases\":[", "]}") { r ->
            listOf("tag_name", "published_at", "body", "html_url").filter { r[it] != null }.joinToString(",", "{", "") { q(it) + ":" + q(r[it]) } +
                ",\"assets\":[" + (r["assets"] as? List<*>).orEmpty().mapNotNull { (it as? Map<*, *>)?.get("name") }.joinToString(",") { "{\"name\":${q(it)}}" } + "]}"
        }
        runCatching {
            releaseFile.parentFile.mkdirs()
            val part = File(releaseFile.path + ".part")
            part.writeText(text)
            java.nio.file.Files.move(part.toPath(), releaseFile.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        }
    }

    /** Reads page after page through [ask] (a page's status, text and minutes until GitHub answers again); [all]: also what is known already. */
    internal fun readReleases(all: Boolean, ask: (Int) -> Triple<Int, String, Long?>) {
        val seen = LinkedHashMap<String, Map<String, Any?>>()
        val kept = runCatching { Json.parse(releaseFile.readText()) as Map<*, *> }.getOrNull()
        @Suppress("UNCHECKED_CAST")
        val known = (kept?.get("releases") as? List<Map<String, Any?>>).orEmpty().filter { it["tag_name"] is String }
        val whole = (kept?.get("whole") as? String)?.toLongOrNull() ?: 0L
        fun show(l: Collection<Map<String, Any?>>) { releases = releasesOf(l.toList()); wake() }
        if (known.isNotEmpty()) show(known)
        val now = System.currentTimeMillis()
        val trust = !all && now - whole in 0..7 * 86_400_000L     // a release withdrawn from GitHub leaves the list within a week
        fun merged() = (seen.values + known).distinctBy { it["tag_name"] }
        var state = "ok"
        try {
            for (page in 1..20) {
                val (status, body, minutes) = ask(page)
                if (status != 200) {
                    state = if (status == 403 || status == 429) "GitHub answers 60 requests an hour from one connection and they are used up" + (minutes?.let { ", again in $it min" } ?: "") else "GitHub answered with error $status"
                    break
                }
                val list = releaseMaps(body)
                for (r in list) (r["tag_name"] as? String)?.let { if (r["draft"] != true) seen[it] = r }
                if (list.size < 100) { keepReleases(seen.values, now); show(seen.values); break }        // the whole list
                if (trust && known.any { it["tag_name"] in seen }) { keepReleases(merged(), whole); show(merged()); break }
                show(merged())     // the newest show at once
            }
        } catch (t: Exception) { state = "offline" }
        if (releases.isEmpty() && state == "ok") state = "no release found"
        latestState = state
        if (state == "ok") log(tr("GitHub: {0} releases, the latest {1}", releases.size, latest!!.tag), Tone.QUIET)
        else log(tr("release check: {0}", releaseStateLabel(state)) + if (releases.isEmpty()) "" else tr("; the list may lack releases"), Tone.BAD)
        wake()
    }

    private fun checkRelease(all: Boolean = false) {
        val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(6)).build()
        readReleases(all) { page ->
            val req = HttpRequest.newBuilder(URI("https://api.github.com/repos/xD3I/PZ_Optimization/releases?per_page=100&page=$page"))
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "pzopt-launcher")
                .timeout(Duration.ofSeconds(20)).build()
            val r = client.send(req, HttpResponse.BodyHandlers.ofString())
            Triple(r.statusCode(), r.body(), r.headers().firstValue("x-ratelimit-reset").orElse(null)?.toLongOrNull()
                ?.let { maxOf(1L, (it - System.currentTimeMillis() / 1000 + 59) / 60) })
        }
    }

    // --- settings ---------------------------------------------------------------------------------------------

    /** The Zomboid user folder (saves, Lua/, pzopt/) in use: ~/Zomboid on every OS, or the worktree's. */
    var zomboidDir = mainZomboid
        private set

    /** The game's own PZ OPTIMIZATION screen, for MOD CONFIGURATION. */
    val menu = Menu(this, wake)

    fun optionsProblem(): String? = if (inUseRunning()) tr("quit the game first: it would write its own settings over these") else null

    /** Saves what that screen changed (any thread); false = nothing was written. */
    fun saveSettings(zomboid: File, set: Map<String, String>, game: Map<String, String>, presets: String?, export: String?): Boolean {
        if (linksDry) {
            log(tr("dry run: would save ") + (set.map { "${it.key}=${it.value}" } + game.map { tr("the game's {0}={1}", it.key, it.value) } + listOfNotNull(presets?.let { tr("the presets") }, export?.let { tr("the export") })).joinToString(", "))
            return true
        }
        return runCatching { Settings.save(zomboid, set, game, presets, export) }.onFailure { log(tr("cannot write the settings: {0}", it.message), Tone.BAD) }.isSuccess
    }

    // --- links and issue reports ---------------------------------------------------------------------------

    /** Filled in by Main once the GL context exists: renderer, GL version, display mode. */
    var gpu = ""
    var display = ""

    /** The bug form's System field: hardware and software only (no user name, no paths). */
    fun systemInfo(localized: Boolean = false): String {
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
        val count = Runtime.getRuntime().availableProcessors()
        val threads = if (localized) tr("{0} threads", count) else "$count threads"
        return "CPU: $cpu ($threads)\nGPU / driver: $gpu\nRAM: $ram\n" +
            "OS: ${System.getProperty("os.name")} ${System.getProperty("os.version")} ${System.getProperty("os.arch")}\n" +
            "Resolution / refresh: $display\n(filled in by the launcher)"
    }

    /** Screenshot / test runs: log the link instead of starting a browser on the shared desktop. */
    var linksDry = false

    fun openUrl(url: String) {
        if (linksDry) { println(tr("link: {0}", url)); return log(tr("would open {0}", url.take(90))) }
        val cmd = when (os) {
            "windows" -> listOf("rundll32", "url.dll,FileProtocolHandler", url)
            "macos" -> listOf("open", url)
            else -> listOf("xdg-open", url)
        }
        try {
            ProcessBuilder(cmd).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
            log(tr("opened {0}", url.substringBefore('?')))
        } catch (t: Throwable) {
            log(tr("cannot open a browser: {0}", t.message), Tone.BAD)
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
            log(tr("save copied to {0} ({1})", home(it), mb(it.length())), Tone.GOOD)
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
        if (zipping != null) return log(tr("another copy is running: wait for it"), Tone.BAD)
        if (linksDry) return log(tr("dry run: would zip {0} to {1}", home(save), home(out)))
        val w = worktree
        if (w != null && worktrees.running(w)) return log(tr("quit the game of {0} first", w.name), Tone.BAD)
        zipping = save
        zipPurpose = purpose
        zipDone = 0
        zipTotal = sizes[save.path]?.takeIf { it > 0 } ?: 1
        Thread({
            val part = File(out.path + ".part")
            try {
                check(w == null || Sandbox.inside(save, w.zomboid)) { tr("it is a link out of the worktree") }
                out.parentFile.mkdirs()
                val links = zipTree(save, part) { zipDone += it; wake() }
                if (links > 0) log(tr("left {0} link{1} out of the zip of {2}", links, if (links == 1) "" else "s", save.name))
                check(part.renameTo(out)) { tr("cannot rename {0}", part.name) }
                done(out)
            } catch (t: Throwable) {
                part.delete()
                log(tr("cannot zip {0}: {1}", save.name, t.message), Tone.BAD)
            } finally {
                zipping = null
                wake()
            }
        }, "zip-$purpose").apply { isDaemon = true }.start()
    }

    // --- SAVES: the player's saves and their backups ------------------------------------------------------------

    class SaveInfo(val dir: File, val mode: String, val name: String, val lastPlayed: Long, val thumb: File?, val mods: Int) {
        val modeLabel: String get() = saveModeLabel(mode)
    }
    class Backup(val file: File, val time: java.time.LocalDateTime, val size: Long)

    /** Where backups go unless the player chose a folder: Zomboid/pzopt/backups; a worktree's beside its Zomboid, out of its game's reach. */
    val backupRoot: File get() = testBackups ?: worktrees.setting("backups")?.let(::File) ?: worktree?.let { File(it.dir, "backups") } ?: File(zomboidDir, "pzopt/backups")
    /** Tests: backups go here. */
    var testBackups: File? = null
    var keepBackups: Int
        get() = worktrees.setting("keep-backups")?.toIntOrNull()?.coerceIn(1, 99) ?: 5
        set(v) = worktrees.keep("keep-backups", v.toString())

    private var saveCache: List<SaveInfo>? = null
    private var saveCacheAt = 0L

    /** Every save, last played first; re-read at most every 5 s. A multiplayer save is named by its server. */
    fun saveInfos(): List<SaveInfo> {
        val now = System.currentTimeMillis()
        saveCache?.let { if (now - saveCacheAt < 5000) return it }
        saveCacheAt = now
        return saves().map(::saveInfo).sortedByDescending { it.lastPlayed }.also { saveCache = it }
    }

    /** What the folder of a save says, of whichever game it is. */
    fun saveInfo(d: File): SaveInfo {
        val mode = d.parentFile.name
        val name = saveDisplayName(d)
        val nMods = runCatching { File(d, "mods.txt").takeIf(Sandbox::plainFile)!!.readLines().count { Regex("^\\s*mod\\s*=").containsMatchIn(it) } }.getOrDefault(0)
        // the newest file inside: the folder's own time is when entries came and went, in a copy when it was made
        val last = maxOf(File(d, "map_t.bin").lastModified(), File(d, "players.db").lastModified()).takeIf { it > 0 } ?: d.lastModified()
        return SaveInfo(d, mode, name, last, File(d, "thumb.png").takeIf(Sandbox::plainFile), nMods)
    }

    private fun backupDir(s: SaveInfo) = File(backupRoot, "${s.mode}/${s.dir.name}")

    /** A save's backups, newest first: <backups>/<mode>/<save>/<yyyyMMdd-HHmmss>.zip. */
    fun backups(s: SaveInfo): List<Backup> = (backupDir(s).listFiles() ?: emptyArray())
        .filter { it.name.matches(Regex("\\d{8}-\\d{6}\\.zip")) }
        .mapNotNull { f ->
            runCatching { java.time.LocalDateTime.parse(f.name.removeSuffix(".zip"), DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")) }
                .getOrNull()?.let { Backup(f, it, f.length()) }
        }.sortedByDescending { it.time }

    /** Zips the save into its backup folder, then keeps the newest [keepBackups]; [then] runs on the worker when that is done. */
    fun backUp(s: SaveInfo, then: () -> Unit = {}) {
        zipFolder(s.dir, newBackup(s), "backup") {
            log(tr("backed up {0} ({1})", s.name, mb(it.length())), Tone.GOOD)
            val old = backups(s).drop(keepBackups)
            old.forEach { b -> b.file.delete() }
            if (old.isNotEmpty()) log(tr("backed up {0}, {1} older backup{2} removed (keeping {3})", s.name, old.size, if (old.size == 1) "" else "s", keepBackups), Tone.GOOD)
            then()
        }
    }

    private fun newBackup(s: SaveInfo) = File(backupDir(s), java.time.LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")) + ".zip")

    /** Saves that are gone but have backups here: a backup brings one back. */
    fun lostSaves(): List<SaveInfo> {
        val there = saveInfos().mapTo(HashSet()) { "${it.mode}/${it.dir.name}" }
        return (backupRoot.listFiles() ?: emptyArray()).filter { it.isDirectory }.flatMap { m -> (m.listFiles() ?: emptyArray()).filter { it.isDirectory && "${m.name}/${it.name}" !in there } }
            .map { SaveInfo(File(zomboidDir, "Saves/${it.parentFile.name}/${it.name}"), it.parentFile.name, saveDisplayName(it), 0L, null, 0) }
            .filter { backups(it).isNotEmpty() }
    }

    /**
     * Puts a backup in the save's place. The save as it is becomes a backup of its own first (none is removed for it), so this can be
     * undone; the backup is unpacked beside the save and moved in when it is whole.
     */
    fun restore(s: SaveInfo, b: Backup) {
        val running = if (worktree == null) mainRunning() else inUseRunning()
        if (running) return log(tr("quit the game first: it may have {0} open", s.name), Tone.BAD)
        if (linksDry) return log(tr("dry run: would put the backup {0} in the place of {1}", b.file.name, s.name))
        if (zipping != null) return log(tr("another copy is running: wait for it"), Tone.BAD)
        if (!s.dir.exists()) Thread({ unpack(s, b) }, "restore").start()
        else zipFolder(s.dir, newBackup(s), "backup") { unpack(s, b) }
    }

    private fun unpack(s: SaveInfo, b: Backup) {
        val saves = s.dir.parentFile
        val part = File(zomboidDir, ".pzopt-restoring")
        val old = File(zomboidDir, ".pzopt-replaced")
        zipping = s.dir; zipPurpose = "restore"; zipDone = 0; zipTotal = 1
        try {
            saves.mkdirs()
            check(Sandbox.inside(saves, zomboidDir) && (!s.dir.exists() || Sandbox.inside(s.dir, zomboidDir))) { tr("{0} is a link out of its folder", home(s.dir)) }
            for (d in listOf(part, old)) if (java.nio.file.Files.exists(d.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) worktrees.removeTree(d.toPath(), null)
            unzipTree(b.file, "${s.mode}/${s.dir.name}/", part) { done, all -> zipDone = done; zipTotal = all; wake() }
            if (s.dir.exists()) check(s.dir.renameTo(old)) { tr("cannot move the save aside") }
            if (!part.renameTo(s.dir)) { old.renameTo(s.dir); error(tr("cannot move the backup in; the save is as it was")) }
            if (old.exists()) worktrees.removeTree(old.toPath(), null)
            val format = DateTimeFormatter.ofPattern(if (Language.chinese) "M月d日 HH:mm" else "d MMM, HH:mm", java.util.Locale.ENGLISH)
            log(tr("{0} is back as it was on {1}", s.name, b.time.format(format)), Tone.GOOD)
        } catch (t: Throwable) {
            runCatching { if (part.exists()) worktrees.removeTree(part.toPath(), null) }
            log(tr("cannot restore {0}: {1}", s.name, t.message), Tone.BAD)
        } finally {
            zipping = null
            saveCache = null
            sizes.remove(s.dir.path)
            wake()
        }
    }

    fun deleteBackup(b: Backup) {
        if (linksDry) return log(tr("dry run: would delete {0}", home(b.file)))
        if (b.file.delete()) log(tr("deleted the backup of {0}", b.time.format(DateTimeFormatter.ofPattern("d MMM, HH:mm", java.util.Locale.ENGLISH))))
        else log(tr("cannot delete {0}", home(b.file)), Tone.BAD)
    }

    /** All backups: count and bytes (for the head line). */
    fun backupTotals(): Pair<Int, Long> {
        val zips = backupRoot.walkTopDown().filter { it.isFile && it.name.endsWith(".zip") }.toList()
        return zips.size to zips.sumOf { it.length() }
    }

    fun chooseBackupFolder() {
        if (linksDry) return log(tr("would open a folder picker"))
        val picked = org.lwjgl.util.tinyfd.TinyFileDialogs.tinyfd_selectFolderDialog(tr("Folder for save backups"), backupRoot.path) ?: return
        worktrees.keep("backups", picked)
        log(tr("save backups go to {0}", home(backupRoot)))
    }

    private var runningAt = 0L
    private var games: List<String> = emptyList()
    /** Tests: the games that run. */
    var testGames: List<String>? = null

    /** The programs of the Project Zomboid games that run (looked up at most once a second). */
    private fun games(): List<String> {
        testGames?.let { return it }
        val now = System.currentTimeMillis()
        if (now - runningAt > 1000) {
            runningAt = now
            games = ProcessHandle.allProcesses().map { p ->
                // the executable, not any command line that names it (a shell running pgrep would match)
                val path = p.info().command().orElse("")
                val exe = path.substringAfterLast('/').substringAfterLast('\\')
                path.takeIf { exe.startsWith("ProjectZomboid64") ||
                    (exe == "JavaAppLauncher" && "Project Zomboid.app/" in path) ||   // macOS
                    (exe.startsWith("java") && p.info().commandLine().orElse("").contains("zombie.gameStates.MainScreenState")) } ?: ""
            }.filter { it.isNotEmpty() }.toList()
        }
        return games
    }

    /** Is a game running? */
    fun gameRunning(): Boolean = games().isNotEmpty()

    /** Is a game running that is no worktree's: one that uses ~/Zomboid? */
    fun mainRunning(): Boolean = games().any { p -> worktreeList().none { w -> p.startsWith(runCatching { w.copyRoot.canonicalPath }.getOrDefault(w.copyRoot.path) + File.separator) } }

    fun inUseRunning(): Boolean = worktree?.let { worktrees.running(it) } ?: mainRunning()

    /** Is [f], in a worktree's user folder, a link out of it? Then it is not the game's file it says it is: logs so. */
    private fun leadsOut(f: File): Boolean {
        val z = worktree?.zomboid ?: return false
        if (!f.path.startsWith(z.path + File.separator) || Sandbox.inside(f, z)) return false
        log(tr("{0} is a link out of the worktree: not opened", home(f)), Tone.BAD)
        return true
    }

    /** Opens [f] with its default app (a text editor for the .ini / .txt files). */
    fun openFile(f: File) {
        if (!f.exists()) return log(tr("not there yet: {0}", home(f)), Tone.BAD)
        if (leadsOut(f)) return
        if (linksDry) return log(tr("would open {0}", home(f)))
        run(when (os) {
            "windows" -> listOf("cmd", "/c", "start", "", f.path)
            "macos" -> listOf("open", f.path)
            else -> listOf("xdg-open", f.path)
        }, tr("opened {0}", home(f)))
    }

    /** Shows [f] in the file manager (selected where the OS can). */
    fun reveal(f: File) {
        val target = if (f.exists()) f else f.parentFile
        if (leadsOut(target)) return
        if (linksDry) return log(tr("would show {0}", home(target)))
        run(when (os) {
            "windows" -> listOf("explorer", "/select,", target.path)
            "macos" -> listOf("open", "-R", target.path)
            else -> listOf("xdg-open", (if (target.isDirectory) target else target.parentFile).path)
        }, tr("showed {0}", home(target)))
    }

    private fun run(cmd: List<String>, done: String) {
        try {
            ProcessBuilder(cmd).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
            log(done)
        } catch (t: Throwable) {
            log(tr("cannot start {0}: {1}", cmd[0], t.message), Tone.BAD)
        }
    }

    /** Set by Main: the window's clipboard. */
    var clipboard: (String) -> Unit = {}
    /** What is in the clipboard. */
    var pasted: () -> String = { "" }

    /**
     * The report text for GitHub (a blank issue or the form's boxes) and Discord: Markdown both render, short enough for one
     * Discord message (2,000 characters). Hardware and versions only: no paths, no user name.
     */
    fun reportTemplate(onlyMod: Boolean, singlePlayer: Boolean, preview: Boolean = false): String {
        // Translate the preview only. Keep the clipboard and GitHub form in the maintainers' language.
        val localized = preview && Language.chinese
        fun field(source: String, vararg args: Any?) = Language.format(source, args, localized)
        fun outcome(checked: Boolean) = if (checked) field("yes, still happens") else field("not tested")
        val mods = modList()
        val installed = manifest?.let { m -> m.header["release"] ?: m.header["tag"] ?: field("installed for {0}", m.header["revision"] ?: "?") }
            ?: field("not installed")
        val enabled = if (mods.isEmpty()) field("none") else mods.take(12).joinToString(", ") +
            if (mods.size > 12) field(" +{0} more", mods.size - 12) else ""
        val system = systemInfo(localized).lines().filter { ':' in it }.joinToString(" · ") { it.substringAfter(':').trim() }
        return listOf(
            field("**What happens:** "),
            field("**What I expected:** "),
            field("**Steps:** 1. "),
            "",
            field("**Only PZ Optimization enabled:** {0}", outcome(onlyMod)),
            field("**Single player:** {0}", outcome(singlePlayer)),
            field("**Game:** {0} (revision {1}) · **PZ Optimization:** {2}", build ?: "?", revision ?: "?", installed),
            field("**Mods:** {0}", enabled),
            field("**System:** {0}", system),
            field("**Attached:** options.ini, default.txt, console.txt, save zip"),
        ).joinToString("\n")
    }

    // --- actions --------------------------------------------------------------------------------------------

    /** Set by Main: the game has started (called on a worker thread). */
    var onStarted: () -> Unit = {}

    /** The game was asked to start and is not there yet. */
    @Volatile var starting = false
        private set

    /** PLAY: backs up the save Continue loads when that is wanted and it changed since its last backup, then starts the game in use. */
    fun play() {
        val dir = gameDir ?: return log(tr("no game folder"), Tone.BAD)
        when {
            starting -> return
            inUseRunning() -> return log(tr("the game is running already"), Tone.BAD)
            installer.job != null -> return log(tr("wait: {0}", installer.job), Tone.BAD)
        }
        if (linksDry) return log(tr("dry run: would start {0}", worktree?.name ?: home(dir)))
        mendLists()
        val s = toBackUp() ?: return start(dir)
        backUp(s) { start(dir) }       // without the backup the game does not start: the log says why
    }

    /** The save the game's CONTINUE loads, else the one played last. */
    internal fun nextSave(): SaveInfo? {
        val says = runCatching { File(zomboidDir, "latestSave.ini").readLines().map { it.trim() } }.getOrDefault(emptyList())
        return saveInfos().let { all -> all.firstOrNull { it.dir.name == says.getOrNull(0) && it.mode == says.getOrNull(1) } ?: all.firstOrNull() }
    }

    /** [nextSave], when a backup of it is wanted before playing and it changed since its last one. */
    private fun toBackUp(): SaveInfo? = (if (backUpFirst) nextSave() else null)
        ?.takeIf { s -> (backups(s).firstOrNull()?.file?.lastModified() ?: 0L) < s.lastPlayed }

    /**
     * A shortcut was started (Shortcuts): PLAY for the worktree in [dir], in a launcher without a window. Returns when its game has
     * ended, since Steam counts the time, or why it did not start. It changes none of the launcher's settings.
     */
    fun playAndWait(dir: File): String? {
        val w = worktrees.read(dir)?.takeIf { it.game != null } ?: return tr("There is no game worktree in {0} any more. This shortcut can be deleted.", home(dir))
        java.nio.channels.FileChannel.open(File(w.dir, ".playing").toPath(), java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.WRITE).use { return playLocked(w, it) }
    }

    private fun playLocked(w: Worktree, lock: java.nio.channels.FileChannel): String? {
        // a second press while the first still backs up, or plays
        if (lock.tryLock() == null || worktrees.running(w)) return tr("{0} is starting or running already.", w.name)
        enter(w)
        toBackUp()?.let { s ->
            var done = false
            backUp(s) { done = true }
            while (zipping != null) Thread.sleep(50)
            if (!done) return tr("Not started, since its save could not be backed up first: {0}", synchronized(logLock) { lines.lastOrNull { it.tone == Tone.BAD }?.text })
        }
        worktrees.startNow(w, steam)?.let { return it }
        val until = System.currentTimeMillis() + 60_000
        while (os == "macos" && worktrees.processes(w).isEmpty() && System.currentTimeMillis() < until) Thread.sleep(500)   // `open` does not wait for it
        while (true) {
            var p = worktrees.processes(w).firstOrNull()
            if (p == null) { Thread.sleep(2000); p = worktrees.processes(w).firstOrNull() }     // "Restart game" starts the next one itself
            (p ?: return null).onExit().join()
        }
    }

    private val guard = ListGuard(File((stateFile ?: File(ownFolder(os), "x")).absoluteFile.parentFile, "mod-lists"), mods)

    /** After a start without Steam: the Workshop mods the game dropped from the lists go back in. */
    private fun mendLists() {
        if (mainRunning()) return
        try {
            val local = File(mainZomboid, "mods").listFiles().orEmpty().filter { it.isDirectory }.mapNotNullTo(HashSet()) { worktrees.modFolder(it, null, null)?.id?.lowercase() }
            val n = guard.mend(File(mainZomboid, "console.txt"), local)
            if (n > 0) { saveCache = null; log(tr("the game without Steam had dropped the Workshop mods from {0}: put back", if (Language.chinese) "${n} 个模组列表" else if (n == 1) "a mod list" else "$n mod lists"), Tone.GOOD) }
        } catch (t: Throwable) {
            log(tr("cannot check the mod lists: {0}", t.message), Tone.BAD)
        }
    }

    /** Tests: is Steam there, and logged in? */
    internal var steamReady: () -> Boolean = SteamStart::ready

    /** Windows, without the launch option: the game with Steam, started here. Null when Steam has to do it, or is not there. */
    private fun startWithSteam(dir: File): Process? {
        val args = SteamStart.arguments(launchOptions().orEmpty())
        if (args == null) {
            openUrl("steam://rungameid/${Worktrees.APPID}")
            log(tr("asked Steam to start the game. If it closes at once: its launch options start another program first, and PZ Optimization's own is missing (VERSIONS copies it)"), Tone.BAD)
            return null
        }
        if (!steamReady()) {
            log(tr("starting Steam first"))
            openUrl("steam://open/games")
            val until = System.currentTimeMillis() + 120_000
            while (!steamReady()) { if (System.currentTimeMillis() > until) throw java.io.IOException(tr("Steam is not running, or nobody is logged in")); Thread.sleep(1000) }
            Thread.sleep(3000)
        }
        val pb = worktrees.starter(dir, args, File(ownFolder(os), "launch.log").apply { parentFile.mkdirs() })
        pb.environment()["SteamAppId"] = Worktrees.APPID     // Steam's API reads the app id from here
        pb.environment()["SteamGameId"] = Worktrees.APPID
        return pb.start().also { log(tr("started the main game with Steam")) }
    }

    private fun start(dir: File) {
        val s = steam
        worktree?.let { w -> return worktrees.play(worktrees.read(w.dir) ?: w, s, started = onStarted) }
        starting = true
        Thread({
            try {
                val own = s && steamOptionMissing()
                var p: Process? = null
                if (own) p = startWithSteam(dir)
                else if (s) { openUrl("steam://rungameid/108600"); log(tr("asked Steam to start the game")) }
                else {
                    guard.remember(modLists().map { it.file })
                    p = worktrees.starter(dir, listOf("-nosteam"), File(ownFolder(os), "launch.log").apply { parentFile.mkdirs() }).start()
                    log(tr("started the main game without Steam"))
                    p.onExit().thenRun { Thread.sleep(2000); mendLists(); wake() }      // a closed launcher does it at its next start
                }
                val until = System.currentTimeMillis() + 90_000    // Steam may update it or ask something first
                while (System.currentTimeMillis() < until && !mainRunning() && p?.isAlive != false) Thread.sleep(500)
                if (mainRunning()) { Thread.sleep(3000); if (mainRunning()) onStarted() else log(tr("the game ended at once: see console.txt in HELP"), Tone.BAD) }
                else if (p != null) log(tr("the game did not start: see {0}", home(File(ownFolder(os), "launch.log"))), Tone.BAD)
                else log(tr("Steam has not started the game in 90 seconds. If it closed at once, start it with DIRECT and send a report"), Tone.BAD)
            } catch (t: Throwable) {
                log(tr("cannot start the game: {0}", t.message), Tone.BAD)
            } finally {
                starting = false
                wake()
            }
        }, "play").apply { isDaemon = true }.start()
    }

    /** Read-only: hashes every listed file against the manifest. */
    fun verify() {
        val dir = gameDir ?: return
        val m = manifest ?: return log(tr("nothing to verify: no pzopt-installed.txt"), Tone.BAD)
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
            if (bad.get() == 0 && missing.get() == 0) log(tr("verified {0} files: all match", "%,d".format(m.files.size)), Tone.GOOD)
            else log(tr("verify: {0} changed, {1} missing of {2}", bad.get(), missing.get(), "%,d".format(m.files.size)), Tone.BAD)
            verifying = false        // after the result is in the log
            wake()
        }, "verify").apply { isDaemon = true }.start()
    }

    companion object {
        const val REPO = "https://github.com/xD3I/PZ_Optimization"
        const val DISCORD = "https://discord.gg/wD7T4a53e7"
        const val WORKSHOP = "https://steamcommunity.com/sharedfiles/filedetails/?id=3805285544"

        /**
         * The launcher's own folder: its settings and, unpacked, what its executable carries (app/main.go looks in the same place).
         * Not in any Zomboid folder: a game writes there, and the launcher runs outside the sandbox.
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

        /** Unpacks the entries of [zip] that start with [prefix] into the new folder [to]; none may lead out of it. */
        fun unzipTree(zip: File, prefix: String, to: File, progress: (Long, Long) -> Unit = { _, _ -> }) {
            java.util.zip.ZipFile(zip).use { z ->
                val list = z.entries().toList().filter { it.name.startsWith(prefix) && !it.isDirectory }
                check(list.isNotEmpty()) { tr("{0} does not hold this save", zip.name) }
                val all = maxOf(1L, list.sumOf { it.size })
                val root = to.toPath().toAbsolutePath().normalize()
                java.nio.file.Files.createDirectories(root)
                var done = 0L
                for (e in list) {
                    val out = root.resolve(e.name.removePrefix(prefix)).normalize()
                    check(out.startsWith(root) && out != root) { tr("{0} has a file that leads out of the save", zip.name) }
                    java.nio.file.Files.createDirectories(out.parent)
                    z.getInputStream(e).use { java.nio.file.Files.copy(it, out) }
                    if (e.time >= 0) out.toFile().setLastModified(e.time)
                    done += e.size
                    progress(done, all)
                }
            }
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
    }
}
