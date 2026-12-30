package pzopt.launcher

import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.FileVisitor
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes
import java.time.LocalDateTime
import java.util.Properties
import java.util.concurrent.CancellationException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * A game worktree: one folder holding its own copy of the game (any version), its own mods and its own saves.
 *
 *     <root>/<name>/worktree.properties    name, created, from, shared=<bytes in the store>, workshop=isolated|shared,
 *                                          sandbox=on|off, network=on|off, x11=on|off (see Sandbox),
 *                                          image=on|off, image-mods=on|off (see Native), shortcut=<its icon on the desktop> (see Shortcuts)
 *     <root>/<name>/mods.properties        where each copied mod came from: <its folder>=<Workshop item> (see Mods)
 *     <root>/<name>/game/                  the game folder (macOS: game/Project Zomboid.app)
 *     <root>/<name>/Zomboid/               the user folder (Saves, mods, Lua, options.ini, console.txt, pzopt/)
 *     <root>/<name>/backups/, reports/     the launcher's zips of its saves, where its game cannot reach them
 *     <root>/<name>/cache/                 the sandboxed game's ~/.cache
 *     <root>/<name>/native/, native-logs/  its native image, if it was converted (see Native); not part of a copy of it
 *     <root>/<name>/phone/                 the package for an Android phone, if one was made (see Phone); not part of a copy either
 *     <root>/.store/                       the files worktrees share (see Store), where the disk cannot clone
 *
 * The game runs from game/ with `-cachedir=<...>/Zomboid`, which moves everything it reads and writes under ~/Zomboid, and
 * (workshop=isolated) `-modfolders mods`, which leaves the Workshop subscriptions out of its mod list.
 *
 * Its game may run hostile code (a mod, a server's Lua), so nothing in Zomboid/ is taken at its word: a link there that leads
 * out of it is never followed, or a zip or a new worktree would carry the player's private files to where that code reads them.
 */
class Worktree(val dir: File, p: Properties) {
    val name: String = p.getProperty("name") ?: dir.name
    val created: LocalDateTime? = runCatching { LocalDateTime.parse(p.getProperty("created")) }.getOrNull()
    val from: String = p.getProperty("from") ?: "?"
    /** Bytes of its files that are links into the store. */
    val shared = p.getProperty("shared")?.toLongOrNull() ?: 0L
    val workshopShared = p.getProperty("workshop") == "shared"
    val sandbox = p.getProperty("sandbox") != "off"
    val network = p.getProperty("network") != "off"
    val x11 = p.getProperty("x11") == "on"
    /** PLAY starts its native image, and an image takes the Java mods in (see Native). */
    val image = p.getProperty("image") == "on"
    val imageMods = p.getProperty("image-mods") != "off"
    /** Its icon on the desktop, if one was made; the player may have deleted it since. */
    val shortcut: File? = p.getProperty("shortcut")?.takeIf { it.isNotEmpty() }?.let(::File)
    val copyRoot = File(dir, "game")
    val game: File? = Model.gameIn(copyRoot)
    val zomboid = File(dir, "Zomboid")
    val launchLog = File(dir, "launch.log")
}

/** What a new worktree can be made from: a game folder, and the Zomboid folder its mods, saves and settings come from. */
class Source(val label: String, val game: File, val zomboid: File, val worktree: Worktree?, val build: String? = null) {
    val build41: Boolean get() = build?.startsWith("41.") == true
}

/** A mod on disk: the folder the game lists (holding common/ and 42/), its Workshop item, and what its mod.info says. */
class ModFolder(val id: String, val dir: File, val item: String?, val requires: List<String>, val name: String = id,
                val version: String? = null, val about: String = "", val incompatible: List<String> = emptyList(),
                val originalName: String = name)

enum class ModChoice { NONE, ACTIVE, ALL, WORKSHOP }

class NewWorktree(val name: String, val source: Source, val mods: ModChoice, val saves: List<File>,
                  val settings: Boolean, val share: Boolean)

/** A running creation, deletion or conversion. */
class Job(val verb: String, val name: String) {
    val action: String get() = tr(verb).lowercase()
    @Volatile var stage = ""
    @Volatile var total = 1L
    val done = AtomicLong()
    @Volatile var cancelled = false
    @Volatile var shared = 0L   // bytes a finished creation shares with the others
    val fraction: Float get() = (done.get().toFloat() / maxOf(1L, total)).coerceIn(0f, 1f)
}

open class Worktrees(private val os: String, private val mainZomboid: File, private val stateFile: File,
                private val steamLibraries: () -> List<File>, private val log: (String, Tone) -> Unit, private val wake: () -> Unit) {

    // --- the launcher's own state: where worktrees live, the one in use ----------------------------------------

    private val state = Properties()
    /** Screenshot / test runs read the state but never write it. */
    var readOnly = false

    /** The build of a game folder ("42.23"); Model reads it. */
    internal var buildOf: (File) -> String? = { null }
    val native = Native(this, os, stateFile.absoluteFile.parentFile, { buildOf(it) }, log, wake)

    init { runCatching { stateFile.inputStream().use { state.load(it) } } }

    private fun save() {
        if (readOnly) return
        runCatching {
            val to = stateFile.absoluteFile
            to.parentFile.mkdirs()
            val part = File(to.path + ".part")       // never a half written file
            part.outputStream().use { state.store(it, "PZ Optimization launcher") }
            Files.move(part.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }.onFailure { log(tr("cannot save {0}: {1}", Model.home(stateFile), it.message), Tone.BAD) }
    }

    /** One of the launcher's settings; null = never changed. */
    @Synchronized fun setting(key: String): String? = state.getProperty(key)
    @Synchronized fun keep(key: String, value: String?) { if (value == null) state.remove(key) else state.setProperty(key, value); save() }

    /** The folder of the worktree in use; null = the main game. */
    var currentPath: String?
        get() = state.getProperty("worktree")
        set(v) { if (v == null) state.remove("worktree") else state.setProperty("worktree", v); save() }

    /** Every folder worktrees were made in (a new choice keeps the worktrees of the old one listed). */
    private val roots: List<File> get() = state.getProperty("roots").orEmpty().split('|').filter { it.isNotEmpty() }.map(::File)

    /** Where a new worktree goes: the player's choice, else beside the game: on its disk, so its files can be cloned or linked. */
    fun root(game: File?): File {
        state.getProperty("root")?.let { return File(it) }
        val home = File(System.getProperty("user.home"))
        val lib = generateSequence(game) { it.parentFile }.firstOrNull { it.name == "steamapps" }?.parentFile
        return File(if (lib != null && !sameDisk(lib, home) && Files.isWritable(lib.toPath())) lib else home, "PZWorktrees")
    }

    fun setRoot(dir: File) {
        state.setProperty("root", dir.path)
        remember(dir)
        save()
        list = null
    }

    private fun remember(root: File) {
        if (root !in roots) state.setProperty("roots", (roots + root).joinToString("|") { it.path })
    }

    // --- the list ----------------------------------------------------------------------------------------------

    private var list: List<Worktree>? = null
    private var listAt = 0L
    private var listed: List<File> = emptyList()   // the folders it looked in

    /** Every worktree, by name; re-read at most every 2 s. */
    fun all(game: File?): List<Worktree> {
        val now = System.currentTimeMillis()
        list?.let { if (now - listAt < 2000) return it }
        listAt = now
        listed = (roots + root(game)).distinct()
        return listed.flatMap { r -> (r.listFiles() ?: emptyArray()).toList() }
            .filter { !it.name.startsWith(".") }.mapNotNull(::read).sortedBy { it.name.lowercase() }.also { list = it }
    }

    fun refresh() { list = null }

    fun read(dir: File): Worktree? {
        val f = File(dir, PROPS)
        if (!f.isFile) return null
        val p = Properties()
        runCatching { f.inputStream().use { p.load(it) } }.onFailure { return null }
        return Worktree(dir, p)
    }

    /** Changes one setting of [w] (sandbox, network, x11), kept in its worktree.properties. */
    fun set(w: Worktree, key: String, on: Boolean) = set(w, key, if (on) "on" else "off")

    fun set(w: Worktree, key: String, value: String) {
        val f = File(w.dir, PROPS)
        val p = Properties()
        runCatching {
            f.inputStream().use { p.load(it) }
            p.setProperty(key, value)
            val part = File(w.dir, "$PROPS.part")
            part.outputStream().use { p.store(it, "PZ Optimization launcher: a game worktree") }
            Files.move(part.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }.onFailure { log(tr("cannot change {0}: {1}", w.name, it.message), Tone.BAD) }
        refresh()
    }

    // --- names -------------------------------------------------------------------------------------------------

    /** The folder for a worktree called [name]: plain ASCII, since the game's native starter gets it as an argument. */
    fun slug(name: String): String {
        val ascii = name.trim().replace(Regex("[^A-Za-z0-9._-]+"), "-").trim('-', '.').take(40).trimEnd('-', '.')
        if (ascii.isNotEmpty() || name.none { it.code in 0x3400..0x9fff }) return ascii
        // Keep the display name and give Han-only names a stable ASCII folder, too.
        return "pz-" + name.trim().hashCode().toUInt().toString(16).padStart(8, '0')
    }

    /** Why [name] cannot be used, or null. */
    fun nameProblem(name: String, game: File?): String? {
        val s = slug(name)
        return when {
            s.isEmpty() -> tr("Give it a name: letters or digits.")
            Regex("(?i)(con|prn|aux|nul|com\\d|lpt\\d)(\\..*)?").matches(s) -> tr("Windows keeps that name for itself.")
            File(root(game), s).exists() || all(game).any { it.name.equals(name.trim(), true) } -> tr("There is a worktree called {0} already.", name.trim())
            else -> null
        }
    }

    /** "42.23", or "42.23-2" when there is one. */
    fun suggestName(build: String?, game: File?): String {
        val base = build ?: "worktree"
        return generateSequence(1) { it + 1 }.map { if (it == 1) base else "$base-$it" }.first { nameProblem(it, game) == null }
    }

    // --- mods --------------------------------------------------------------------------------------------------

    private val modCache = ConcurrentHashMap<String, List<ModFolder>>()
    private val modScans = ConcurrentHashMap.newKeySet<String>()

    private val modTimes = ConcurrentHashMap<String, Long>()

    /** The mods [src]'s game lists, scanned on a worker (null until known) and again when older than 10 s: its Zomboid/mods, and the Workshop's. */
    fun mods(src: Source): List<ModFolder>? {
        val key = "${src.zomboid.path}@${src.build}@${src.worktree?.workshopShared}"
        val known = modCache[key]
        if (known != null && System.currentTimeMillis() - (modTimes[key] ?: 0L) < 10_000) return known
        if (modScans.add(key)) worker("mod-scan") {
            val asked = modEpoch.get()
            val found = runCatching { scanMods(src) }.getOrDefault(emptyList())
            if (asked == modEpoch.get()) { modCache[key] = found; modTimes[key] = System.currentTimeMillis() }
            modScans.remove(key)
            wake()
        }
        return known
    }
    private val modEpoch = AtomicLong()

    /** Mods came or went: what is known of them is read again. */
    fun rescanMods() { modEpoch.incrementAndGet(); modTimes.clear() }

    /** The dialog opens: subscriptions may have changed since. */
    fun forgetMods() { modEpoch.incrementAndGet(); modCache.clear(); modTimes.clear(); sizeCache.clear(); sizing.clear() }

    fun scanMods(src: Source): List<ModFolder> {
        val out = LinkedHashMap<String, ModFolder>()
        fun add(dir: File, item: String?) { modFolder(dir, item, src.build)?.let { out.putIfAbsent(it.id.lowercase(), it) } }
        if (src.worktree == null || src.worktree.workshopShared) for (lib in steamLibraries())
            for (item in dirs(File(lib, "steamapps/workshop/content/108600"))) for (d in dirs(File(item, "mods"))) add(d, item.name)
        for (d in dirs(File(src.zomboid, "mods"))) if (d.name != Bench.MOD && !File(d, ".pzopt-run-copy").exists()) add(d, null)
        return out.values.toList()
    }

    /**
     * A mod folder as the game reads it: mod.info in the newest 42.x/ that is not newer than the game ([build]) or in common/
     * (Build 42), in the folder itself (Build 41). null: that game does not list it.
     */
    internal fun selectedModInfo(dir: File, build: String?): File? =
        (if (build?.startsWith("41.") == true) listOf(dir) else versionDirs(dir, build) + File(dir, "common"))
            .map { File(it, "mod.info") }.firstOrNull { it.isFile && it.length() < 1 shl 20 }

    internal fun modFolder(dir: File, item: String?, build: String?): ModFolder? {
        val info = selectedModInfo(dir, build) ?: return null
        val lines = runCatching { info.readText().lines() }.getOrDefault(emptyList())
        fun value(k: String) = lines.firstOrNull { it.substringBefore('=').trim().equals(k, true) && '=' in it }?.substringAfter('=')?.trim()?.ifEmpty { null }
        fun ids(k: String) = value(k).orEmpty().split(',').map(::bareId).filter { it.isNotEmpty() }
        val id = value("id")?.let(::bareId)?.ifEmpty { null } ?: return null
        val originalName = value("name") ?: id
        val labels = Words.modText(dir, info.parentFile)
        val about = labels["description"] ?: lines.filter { it.substringBefore('=').trim().equals("description", true) && '=' in it }.joinToString(" ") { it.substringAfter('=').trim() }
        return ModFolder(id, dir, item, ids("require"), labels["name"] ?: originalName, value("modversion"),
            about.replace(Regex("<[^<>]{1,60}>"), " ").replace(Regex("\\s+"), " ").trim(), ids("incompatible"), originalName)
    }

    /** A mod's 42.x folders the game ([build]) may read, the newest first. */
    internal fun versionDirs(dir: File, build: String?): List<File> = dirs(dir).mapNotNull { d -> number(d.name)?.let { it to d } }
        .filter { (n, _) -> build == null || n <= (number(build) ?: Int.MAX_VALUE) }.sortedByDescending { it.first }.map { it.second }

    /** "42" and "42.13" as numbers that compare; null for a folder that is no version. */
    private fun number(v: String): Int? = Regex("^(\\d{2,3})(?:\\.(\\d{1,4}))?").find(v)?.takeIf { it.range.last == v.length - 1 || v[it.range.last + 1] == '.' }
        ?.let { it.groupValues[1].toInt() * 10_000 + (it.groupValues[2].toIntOrNull() ?: 0) }

    /** The folders to copy for [choice], and the wanted ids no folder was found for. */
    fun pickMods(choice: ModChoice, all: List<ModFolder>, zomboid: File, saves: List<File>): Pair<List<ModFolder>, List<String>> {
        when (choice) {
            ModChoice.NONE -> return emptyList<ModFolder>() to emptyList()
            ModChoice.ALL -> return all to emptyList()
            ModChoice.WORKSHOP -> return all.filter { it.item == null } to emptyList()   // the game finds the Workshop's itself
            ModChoice.ACTIVE -> {}
        }
        val byId = all.associateBy { it.id.lowercase() }
        val out = LinkedHashMap<String, ModFolder>()
        val missing = ArrayList<String>()
        val todo = ArrayDeque((Model.modIds(File(zomboid, "mods/default.txt")) + saves.flatMap { Model.modIds(File(it, "mods.txt")) }).filter { bareId(it) != Bench.MOD })
        while (todo.isNotEmpty()) {
            val id = bareId(todo.removeFirst())
            val k = id.lowercase()
            if (k in out) continue
            val m = byId[k]
            if (m == null) { if (missing.none { it.equals(id, true) }) missing += id; continue }
            out[k] = m
            todo += m.requires
        }
        return out.values.toList() to missing
    }

    internal fun bareId(s: String) = s.trim().trimStart('\\').trim()

    // --- saves --------------------------------------------------------------------------------------------------

    private val worldVersions = ConcurrentHashMap<String, Int>()

    /** The world version a game writes into its saves (IsoWorld.WorldVersion: 195 in Build 41.78); 0 = unknown. */
    fun gameWorld(game: File): Int = worldVersions.computeIfAbsent("${game.path}@${Model.marker(game).lastModified()}") {
        runCatching { Model.classBytes(game, "zombie/iso/IsoWorld.class")?.let { Model.constantInt(it, "WorldVersion") } }.getOrNull() ?: 0
    }

    /** The world version of a save: map_ver.bin starts with it; 0 = unknown. */
    fun saveWorld(save: File): Int = File(save, "map_ver.bin").let { f -> worldVersions.computeIfAbsent("${f.path}@${f.lastModified()}") {
        runCatching { java.io.DataInputStream(f.inputStream()).use { it.readInt() } }.getOrDefault(0)
    } }

    /** Why [game] cannot load [save], or null: the game refuses a save of a newer one, and Build 42 those of Build 41. */
    fun saveProblem(save: File, game: File): String? {
        val sv = saveWorld(save)
        val gv = gameWorld(game)
        return when {
            sv == 0 || gv == 0 -> null
            sv > gv -> if (gv <= WORLD_41) tr("a Build 42 save") else tr("from a newer build")
            sv <= WORLD_41 && gv > WORLD_41 -> tr("a Build 41 save")
            else -> null
        }
    }

    // --- sizes and disk ----------------------------------------------------------------------------------------

    private val sizeCache = ConcurrentHashMap<String, Long>()
    private val sizing = ConcurrentHashMap.newKeySet<String>()
    private val sizer = Executors.newSingleThreadExecutor { Thread(it, "sizes").apply { isDaemon = true } }

    /** The bytes under [dirs], null until every one is known (summed on one worker). */
    fun size(dirs: List<File>): Long? {
        var sum = 0L
        var known = true
        for (d in dirs) {
            val v = sizeCache[d.path]
            if (v != null) { sum += v; continue }
            known = false
            if (sizing.add(d.path)) sizer.execute {
                sizeCache[d.path] = runCatching { bytes(d) }.getOrDefault(0L)
                wake()
            }
        }
        return if (known) sum else null
    }

    private val disks = ConcurrentHashMap<String, Any>()

    /** Are [a] and [b] (or what of them exists) on one disk? */
    fun sameDisk(a: File, b: File): Boolean {
        fun disk(f: File) = disks.computeIfAbsent(f.path) {
            runCatching { Files.getFileStore(generateSequence(f) { it.parentFile }.first { it.exists() }.toPath()) }.getOrDefault("?")
        }
        return disk(a) == disk(b)
    }

    fun freeSpace(dir: File): Long = generateSequence(dir) { it.parentFile }.firstOrNull { it.exists() }?.usableSpace ?: 0L

    private val clones = ConcurrentHashMap<String, Boolean>()
    private val probing = ConcurrentHashMap.newKeySet<String>()

    /** Does copying [game] to [root] clone (btrfs, ZFS, XFS, APFS: no disk used until a file changes)? null until probed. */
    fun canClone(game: File, root: File): Boolean? {
        val key = "${game.path}>${root.path}"
        clones[key]?.let { return it }
        if (probing.add(key)) worker("clone-probe") { clones[key] = probeClone(game, root); wake() }
        return null
    }

    open fun probeClone(game: File, root: File): Boolean = probeFile(Model.marker(game), root)

    /** Can [file] be cloned into [root]? */
    internal fun probeFile(file: File, root: File): Boolean {
        val flag = when (os) { "linux" -> "--reflink=always"; "macos" -> "-c"; else -> return false }
        val at = generateSequence(root) { it.parentFile }.firstOrNull { it.isDirectory } ?: return false
        val probe = File(at, ".pzopt-clone-probe-${java.util.UUID.randomUUID()}")
        return try {
            val p = ProcessBuilder("cp", flag, file.path, probe.path)
                .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
            p.waitFor(20, TimeUnit.SECONDS) && p.exitValue() == 0
        } catch (_: Throwable) {
            false
        } finally {
            probe.delete()
        }
    }

    private val linkers = ConcurrentHashMap<String, Boolean>()

    /** Can the worktrees in [root] share files? */
    fun canShare(root: File): Boolean = linkers.computeIfAbsent(root.path) { Store.works(root) }

    /** The folders of [game] whose files are shared (its jar beside them is small). */
    fun sharedDirs(game: File): List<File> = dirs(game).filter { SHARED_DIRS.matches(it.name) }

    // --- create ------------------------------------------------------------------------------------------------

    @Volatile var job: Job? = null
        private set
    /** The last worktree made, for the page to select. */
    @Volatile var lastMade: String? = null

    /** Runs [what] on a worker as the one job there can be; [failed] says what did not happen. */
    internal fun work(j: Job, failed: String, what: () -> Unit) {
        if (job != null) return log(tr("wait: {0} {1}", job!!.action, job!!.name), Tone.BAD)
        job = j
        worker("worktree-${j.verb.lowercase()}") {
            try { what() }
            catch (_: CancellationException) { log(tr("{0} {1}: cancelled", j.action, j.name), Tone.PLAIN) }
            catch (t: Throwable) { log("$failed: ${t.message ?: t.javaClass.simpleName}", Tone.BAD) }
            finally {
                rescanMods()
                job = null
                refresh()
                wake()
            }
        }
    }

    fun create(n: NewWorktree) {
        if (job != null) return log(tr("wait: {0} {1}", job!!.action, job!!.name), Tone.BAD)
        nameProblem(n.name, n.source.game)?.let { return log(it, Tone.BAD) }
        val j = Job("CREATING", n.name.trim())
        job = j
        worker("worktree-create") {
            try {
                val made = make(n, j)
                lastMade = made.path
                log(tr("worktree {0} is ready: {1}", j.name, Model.home(made)) + if (j.shared > 0) tr(", {0} of it shared", Model.mb(j.shared)) else "", Tone.GOOD)
            } catch (_: CancellationException) {
                log(tr("worktree {0}: cancelled, its files removed", j.name), Tone.PLAIN)
            } catch (t: Throwable) {
                log(tr("worktree {0} not made: {1}", j.name, t.message ?: t.javaClass.simpleName), Tone.BAD)
            } finally {
                job = null
                refresh()
                wake()
            }
        }
    }

    /** Builds the worktree in a hidden folder and renames it when complete, so the list never shows half of one. */
    fun make(n: NewWorktree, j: Job): File {
        val exe = when (os) { "linux" -> "ProjectZomboid64"; "windows" -> "ProjectZomboid64.exe"; else -> null }
        if (exe != null && !File(n.source.game, exe).isFile) throw IOException(tr("{0} is not a whole game: no {1} in it", Model.home(n.source.game), exe))
        if (n.source.worktree != null && running(n.source.worktree)) throw IOException(tr("quit the game of {0} first", n.source.worktree.name))
        val root = root(n.source.game)
        val out = File(root, slug(n.name))
        val part = File(root, ".creating-${out.name}")
        j.stage = "reading"
        if (part.exists()) removeTree(part.toPath(), null)   // a launcher that died half way
        if (!part.mkdirs()) throw IOException(tr("cannot write to {0}", Model.home(root)))
        try {
            val clones = probeClone(n.source.game, root)
            val store = if (n.share && canShare(root)) Store(root, os) else null
            n.source.worktree?.let { if (it.dir.parentFile == root) store?.from(it.dir.name) }
            val plan = plan(n, part) { store != null && !(clones && sameDisk(it, root)) }
            j.total = plan.files.sumOf { it.size } + plan.files.size   // + 1 a file: empty ones move the bar too
            val here = HashMap<Path, Boolean>()   // a folder -> on the store's disk?
            val need = plan.files.filter { f -> !(f.share && (store!!.has(f.src) || f.take && here.getOrPut(f.src.parent) { sameDisk(f.src.parent.toFile(), root) })) }.sumOf { it.size }
            if (need > part.usableSpace && !clones)
                throw IOException(tr("needs {0}, {1} free in {2}", Model.mb(need), Model.mb(part.usableSpace), Model.home(root)))
            run(plan, j, Runtime.version().feature() < 20 && clones, store) { part.toPath().relativize(it).toString() }
            j.stage = "finishing"
            finish(n, part, store?.given?.get() ?: 0L)
            if (j.cancelled) throw CancellationException()
            rename(part, out)
            runCatching { store?.keep(out.name); store?.prune() }   // the worktree is there and whole, whatever becomes of the store
            j.shared = store?.given?.get() ?: 0L
            remember(root)
            save()
            refresh()
            return out
        } catch (t: Throwable) {
            j.stage = "removing what was copied"
            runCatching { removeTree(part.toPath(), null) }
            runCatching { Store(root, os).prune() }
            throw t
        }
    }

    /** [share]: through the store, which may keep [src] itself instead of a copy when [take]. */
    internal class CopyFile(val src: Path, val dst: Path, val size: Long, val stage: String, val share: Boolean = false, val take: Boolean = false)
    internal class Plan {
        val dirs = ArrayList<Path>()
        val files = ArrayList<CopyFile>()
        val links = ArrayList<Pair<Path, Path>>()   // symlink to make -> what it says
    }

    /** [shares]: should files of this folder go through the store? */
    private fun plan(n: NewWorktree, part: File, shares: (File) -> Boolean): Plan {
        val p = Plan()
        // 1. the game. Shared: its media, Java and native libraries, without what PZ Optimization wrote: the game never writes
        // there, Steam's updates put new files in their place, and everything an installer may overwrite is a copy of its own.
        val game = n.source.game.canonicalFile
        val app = macApp(game)
        val from = (app ?: game).toPath()
        val to = File(part, if (app != null) "game/${app.name}" else "game").toPath()
        val shareGame = shares(game)
        val stale = leftovers(game)
        val ours = Model.installedPaths(File(game, "pzopt-installed.txt")).map { game.toPath().resolve(it).normalize() }.toHashSet()
        tree(p, from, to, "game files", skip = { it in stale || Bench.skips(it, game.toPath(), n.source.zomboid) || (it.parent == game.toPath() && JUNK.matches(it.fileName.toString())) },
            share = { f -> shareGame && f.startsWith(game.toPath()) && game.toPath().relativize(f).let { if (it.nameCount == 1) it.toString().endsWith(".jar") else SHARED_DIRS.matches(it.getName(0).toString()) } &&
                f.normalize() !in ours }, take = true)
        for (name in Bench.SWAPPED) File(game, "$name${Bench.ORIG}").let { if (it.isFile) one(p, it, to.resolve(from.relativize(game.toPath().resolve(name))).toFile(), "game files") }
        // 2. the user folder: mods, saves, settings
        val z = n.source.zomboid
        val dz = File(part, "Zomboid")
        val own = n.source.worktree == null   // the player's own links are followed, a worktree's only inside it
        fun ok(f: File) = own || Sandbox.inside(f, z)
        p.dirs.add(dz.toPath())
        val used = HashSet<String>()
        val origin = Properties()
        val before = n.source.worktree?.let { Mods.origins(it) }
        val (mods, _) = pickMods(n.mods, if (n.mods == ModChoice.NONE) emptyList() else scanMods(n.source), z, n.saves)
        for (m in mods) {
            val name = if (used.add(m.dir.name.lowercase())) m.dir.name else "${m.dir.name}-${m.item ?: m.id}".also { used += it.lowercase() }
            // A mod may write its settings into its own folder (getModFileWriter), so only pictures, models and sounds are shared.
            // The player's own mods are edited in place: the store takes a copy of those.
            val share = shares(m.dir)
            (m.item ?: before?.getProperty(m.dir.name))?.let { origin.setProperty(name, it) }
            if (ok(m.dir)) tree(p, m.dir.toPath(), File(dz, "mods/$name").toPath(), "mods", own = own,
                share = { share && it.toString().substringAfterLast('.').lowercase() in SHARED_TYPES }, take = m.item != null || !own)
        }
        if (!origin.isEmpty) File(part, Mods.ORIGINS).outputStream().use { origin.store(it, "where the copied mods came from: folder=Workshop item") }
        for (s in n.saves) if (ok(s)) tree(p, s.toPath(), File(dz, "Saves/${s.parentFile.name}/${s.name}").toPath(), "saves", own = own)
        if (n.settings) {
            for (name in SETTINGS) File(z, name).let { if (!ok(it)) return@let
                if (it.isDirectory) tree(p, it.toPath(), File(dz, name).toPath(), "settings", skip = Bench::flag, own = own)
                else if (it.isFile) one(p, Bench.players(it).takeIf(::ok) ?: it, File(dz, name), "settings") }
            for (f in File(z, "pzopt").listFiles() ?: emptyArray()) if (f.isFile && ok(f) && f.name.endsWith(".ini"))
                one(p, Bench.players(f).takeIf(::ok) ?: f, File(dz, "pzopt/${f.name}"), "settings")
        }
        return p
    }

    /**
     * The files PZ Optimization left in a game folder Steam has since switched to Build 41: it starts stock there, but its
     * Lua would still load and fail. Only what is still the file that was installed; Steam may have put its own in place.
     */
    private fun leftovers(game: File): Set<Path> {
        if (File(game, "projectzomboid.jar").isFile) return emptySet()
        val list = File(game, "pzopt-installed.txt")
        val out = HashSet<Path>()
        val md = java.security.MessageDigest.getInstance("SHA-256")
        for (l in runCatching { list.readLines() }.getOrDefault(emptyList())) {
            if (l.startsWith("#") || ' ' !in l) continue
            val f = File(game, l.substringBeforeLast(' '))
            if (f.isFile && md.digest(f.readBytes()).joinToString("") { "%02x".format(it) }.equals(l.substringAfterLast(' '), true)) out.add(f.toPath())
        }
        if (list.isFile) { out.add(list.toPath()); out.add(File(game, "pzopt").toPath()) }
        return out
    }

    private fun one(p: Plan, src: File, dst: File, stage: String) {
        p.dirs.add(dst.parentFile.toPath())
        p.files += CopyFile(src.toPath(), dst.toPath(), src.length(), stage)
    }

    /**
     * Plans the copy of a tree. A symlink inside it is kept when it points inside; one that leaves it is copied as what it
     * names, or left out where the game could have made it ([own] false).
     */
    internal fun tree(p: Plan, src: Path, dst: Path, stage: String, skip: (Path) -> Boolean = { false },
                     share: (Path) -> Boolean = { false }, take: Boolean = false, depth: Int = 0, own: Boolean = true) {
        val real = if (Files.isSymbolicLink(src)) src.toRealPath() else src
        Files.walkFileTree(real, object : FileVisitor<Path> {
            private fun at(f: Path) = dst.resolve(real.relativize(f).toString())
            override fun preVisitDirectory(d: Path, a: BasicFileAttributes): FileVisitResult {
                if (d != real && skip(d)) return FileVisitResult.SKIP_SUBTREE
                p.dirs.add(at(d))
                return FileVisitResult.CONTINUE
            }
            override fun visitFile(f: Path, a: BasicFileAttributes): FileVisitResult {
                if (skip(f)) return FileVisitResult.CONTINUE
                if (!a.isSymbolicLink) {
                    if (a.isRegularFile) p.files += CopyFile(f, at(f), a.size(), stage, share(f), take)
                    return FileVisitResult.CONTINUE
                }
                val says = Files.readSymbolicLink(f)
                val target = f.parent.resolve(says).normalize()
                if (!says.isAbsolute && target.startsWith(real)) p.links += at(f) to says
                else if (!own) return FileVisitResult.CONTINUE
                else if (Files.isDirectory(f) && depth < 8) tree(p, f, at(f), stage, depth = depth + 1)
                else if (Files.isRegularFile(f)) p.files += CopyFile(f.toRealPath(), at(f), Files.size(f), stage)
                return FileVisitResult.CONTINUE
            }
            override fun visitFileFailed(f: Path, e: IOException): FileVisitResult =
                if (e is NoSuchFileException && f != real) FileVisitResult.CONTINUE else throw e   // gone since the folder was read
            override fun postVisitDirectory(d: Path, e: IOException?) = if (e != null) throw e else FileVisitResult.CONTINUE
        })
    }

    /**
     * Copies on a few threads. Files.copy clones where the file system can, from Java 20 on (Build 42's game brings 25); on
     * Build 41's Java 17 [cp] clones instead, a folder's files at a time.
     */
    internal fun run(p: Plan, j: Job, cp: Boolean, store: Store?, name: (Path) -> String) {
        for (d in p.dirs) Files.createDirectories(d)
        val fail = AtomicReference<Throwable>()
        val pool = Executors.newFixedThreadPool(4) { Thread(it, "worktree-copy").apply { isDaemon = true } }
        val (cloned, copied) = p.files.partition { cp && !it.share && it.src.fileName == it.dst.fileName }
        for (group in cloned.groupBy { it.src.parent to it.dst.parent }.values) for (part in group.chunked(200)) pool.execute {
            if (j.cancelled || fail.get() != null) return@execute
            j.stage = part[0].stage
            if (!cpInto(part)) for (f in part) try { if (Files.exists(f.src)) copy(f) } catch (t: Throwable) { fail.compareAndSet(null, t) }
            j.done.addAndGet(part.sumOf { it.size + 1 })
            wake()
        }
        for (part in copied.chunked(64)) pool.execute {
            for (f in part) {
                if (j.cancelled || fail.get() != null) return@execute
                j.stage = f.stage
                try {
                    if (!f.share || !store!!.give(f.src, f.dst, name(f.dst), f.take)) copy(f)
                } catch (_: NoSuchFileException) {
                    // a log or a temporary file that went away since the folder was read; a game file that did would have
                    // been noticed there
                    if (Files.exists(f.src)) fail.compareAndSet(null, IOException(tr("cannot copy {0}", f.src)))
                } catch (t: Throwable) {
                    fail.compareAndSet(null, t)
                }
                j.done.addAndGet(f.size + 1)
            }
            wake()
        }
        pool.shutdown()
        while (!pool.awaitTermination(200, TimeUnit.MILLISECONDS)) wake()
        fail.get()?.let { throw it }
        if (j.cancelled) throw CancellationException()
        for ((at, says) in p.links) Files.createSymbolicLink(at, says)
    }

    /** The system's cp on files of one folder, cloning where it can; false when one of them failed. */
    private fun cpInto(files: List<CopyFile>): Boolean {
        val how = if (os == "macos") listOf("cp", "-cp") else listOf("cp", "--reflink=auto", "--preserve=mode,timestamps")
        val p = ProcessBuilder(how + "--" + files.map { it.src.toString() } + files[0].dst.parent.toString())
            .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
        return p.waitFor() == 0
    }

    private fun copy(f: CopyFile) {
        Files.copy(f.src, f.dst, StandardCopyOption.COPY_ATTRIBUTES, StandardCopyOption.REPLACE_EXISTING)
    }

    private fun finish(n: NewWorktree, part: File, shared: Long) {
        val dz = File(part, "Zomboid")
        val z = n.source.zomboid
        val mods = File(dz, "mods").apply { mkdirs() }
        fun ok(f: File) = f.isFile && (n.source.worktree == null || Sandbox.inside(f, z))
        // The mods switched on, as in the source. The game empties default.txt at the first start of a release unless its
        // reset-mods-<version>.txt is there.
        if (n.mods != ModChoice.NONE) File(z, "mods/default.txt").let { if (ok(it)) it.copyTo(File(mods, "default.txt"), true) }
        for (l in listOf(File(mods, "default.txt")) + n.saves.map { File(dz, "Saves/${it.parentFile.name}/${it.name}/mods.txt") }) Bench.unlist(l)
        if (n.mods != ModChoice.NONE) for (v in listOf("41_51", "42_00"))   // Build 41.78's and 42's, whichever this game is
            File(mods, "reset-mods-$v.txt").writeText("If this file does not exist, default.txt will be reset to empty (no mods active).")
        for (f in File(z, "mods").listFiles() ?: emptyArray()) if (ok(f) && f.name.startsWith("reset-mods-")) f.copyTo(File(mods, f.name), true)
        // CONTINUE loads the newest save that came along
        n.saves.maxByOrNull { it.lastModified() }?.let { File(dz, "latestSave.ini").writeText("${it.name}\r\n${it.parentFile.name}\r\n") }
        val game = Model.gameIn(File(part, "game")) ?: throw IOException(tr("the copy is not a game"))
        // Build 41 stops reading options.ini at Build 42's autozoom=false,... (it wants player numbers there): the resolution, the
        // language and the accepted terms come after it
        if (n.source.build41) File(part, "Zomboid/options.ini").takeIf { it.isFile }?.let { f ->
            f.writeText(f.readLines().filterNot { it.startsWith("autozoom=") && 'e' in it.substringAfter('=') }.joinToString("\n", postfix = "\n"))
        }
        File(game, "steam_appid.txt").let { if (!it.exists()) it.writeText(APPID) }   // Steam's API starts outside the Steam library with it
        if (os != "windows") (listOf(File(game, "ProjectZomboid64")) + (File(game, "jre64/bin").listFiles() ?: emptyArray()))
            .forEach { if (it.isFile) it.setExecutable(true) }   // a depot downloaded through Steam's console comes without the bit
        val p = Properties()
        p.setProperty("name", n.name.trim())
        p.setProperty("created", LocalDateTime.now().withNano(0).toString())
        p.setProperty("from", n.source.label)
        if (shared > 0) p.setProperty("shared", "$shared")
        p.setProperty("workshop", if (n.mods == ModChoice.WORKSHOP) "shared" else "isolated")
        File(part, PROPS).outputStream().use { p.store(it, "PZ Optimization launcher: a game worktree") }
    }

    internal fun rename(from: File, to: File) {
        repeat(20) {
            if (from.renameTo(to)) return
            Thread.sleep(250)   // Windows: a virus scanner still holds one of the new files
        }
        throw IOException(tr("cannot rename {0} to {1}", from.name, to.name))
    }

    /** The .app a macOS game folder (Project Zomboid.app/Contents/Java) is in. */
    private fun macApp(game: File): File? = game.parentFile?.parentFile?.takeIf { it.name.endsWith(".app") && game.parentFile.name == "Contents" }

    // --- delete ------------------------------------------------------------------------------------------------

    /** [gone] runs (on the worker) when it is out of the list. */
    fun delete(w: Worktree, gone: () -> Unit = {}) {
        if (job != null) return log(tr("wait: {0} {1}", job!!.action, job!!.name), Tone.BAD)
        if (running(w)) return log(tr("quit the game of {0} first", w.name), Tone.BAD)
        // only ever a folder this launcher made, found where it makes them
        if (!File(w.dir, PROPS).isFile || w.dir.parentFile !in listed) return log(tr("not a worktree folder: {0}", Model.home(w.dir)), Tone.BAD)
        val j = Job("DELETING", w.name)
        job = j
        worker("worktree-delete") {
            try {
                val old = File(w.dir.parentFile, ".deleting-${w.dir.name}")
                rename(w.dir, old)   // out of the list first
                refresh()
                gone()
                removeTree(old.toPath(), j)
                runCatching { Store(old.parentFile, os).prune() }   // what only it had
                log(tr("deleted the worktree {0}", w.name), Tone.GOOD)
            } catch (t: Throwable) {
                log(tr("could not delete all of {0}: {1}", w.name, t.message), Tone.BAD)
            } finally {
                job = null
                refresh()
                wake()
            }
        }
    }

    /** Deletes a tree; a link (or a Windows junction) in it goes, what it points at stays. */
    fun removeTree(dir: Path, j: Job?) {
        Files.walkFileTree(dir, object : FileVisitor<Path> {
            override fun preVisitDirectory(d: Path, a: BasicFileAttributes): FileVisitResult {
                if (!a.isOther) return FileVisitResult.CONTINUE
                Files.delete(d)
                return FileVisitResult.SKIP_SUBTREE
            }
            override fun visitFile(f: Path, a: BasicFileAttributes): FileVisitResult {
                // Never clear a read-only flag on a hard link: it is the other name's flag too. Windows refuses to delete a
                // read-only file, so there (only) it goes, and Steam's files do not carry it.
                try { Files.delete(f) } catch (e: java.nio.file.AccessDeniedException) {
                    if (os != "windows" || !Files.isRegularFile(f, LinkOption.NOFOLLOW_LINKS)) throw e
                    f.toFile().setWritable(true)
                    Files.delete(f)
                }
                if (j != null) { j.done.incrementAndGet(); j.total = j.done.get() + 1 }
                return FileVisitResult.CONTINUE
            }
            override fun visitFileFailed(f: Path, e: IOException) = if (e is NoSuchFileException) FileVisitResult.CONTINUE else throw e
            override fun postVisitDirectory(d: Path, e: IOException?): FileVisitResult { if (e != null) throw e; Files.delete(d); return FileVisitResult.CONTINUE }
        })
    }

    // --- play --------------------------------------------------------------------------------------------------

    /** The arguments that keep the game inside the worktree. */
    fun arguments(w: Worktree, steam: Boolean): List<String> = buildList {
        add("-cachedir=${w.zomboid.absolutePath}")
        if (!w.workshopShared) { add("-modfolders"); add("mods") }
        if (!steam) add("-nosteam")
    }

    /** Does [w]'s game run in the sandbox when started this way? Steam's own connection does not work from inside one yet. */
    fun sandboxed(w: Worktree, steam: Boolean) = os == "linux" && w.sandbox && !steam

    /** What stands between [w]'s game and the player's files, for the line above PLAY. */
    fun protection(w: Worktree, steam: Boolean): String = when {
        sandboxed(w, steam) -> tr("sandboxed") + if (w.network) "" else tr(", no network")
        os != "linux" -> tr("not sandboxed: Linux only so far")
        !w.sandbox -> tr("not sandboxed: switched off")
        else -> tr("not sandboxed: Steam")
    }

    /**
     * macOS: PZ Optimization's Java agent in the app's own Info.plist. The main game gets it from the player's Steam launch option,
     * which a worktree's start does not have: its overrides would stay off, and servers refuse the Lua files it has beside the game's.
     */
    fun agent(game: File) {
        val plist = File(macApp(game) ?: return, "Contents/Info.plist")
        if (!plist.isFile || Files.isSymbolicLink(plist.toPath())) return
        val jar = File(game, "pzopt/agent/pzopt-agent.jar")
        val old = plist.readText()
        val bare = old.replace(Regex("[ \\t]*<string>-javaagent:[^<]*pzopt-agent\\.jar</string>\\r?\\n?"), "")
        val path = jar.path.replace("&", "&amp;").replace("<", "&lt;")
        val new = if (!jar.isFile) bare else bare.replaceFirst(Regex("(<key>JVMOptions</key>\\s*<array>[ \\t]*\\r?\\n?)"),
            "$1" + Regex.escapeReplacement("\t\t<string>-javaagent:$path</string>\n"))
        if (new == old) return
        val part = File(plist.path + ".pzopt-new")
        part.writeText(new)
        Files.move(part.toPath(), plist.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
    }

    /** The starter of a worktree's game, ready to run: Java, or its native [image]. */
    fun command(w: Worktree, steam: Boolean, image: Boolean = false): ProcessBuilder {
        val game = w.game ?: throw IOException(tr("no game in {0}", Model.home(w.copyRoot)))
        val exe = if (image) native.exe(w) else File(game, "ProjectZomboid64")
        val args = (if (image) native.arguments(w) else zombieBuddy(w)) + arguments(w, steam)
        val pb = if (image) image(game, exe, args, w.launchLog) else starter(game, args, w.launchLog)
        if (os == "macos") { if (!image) pb.command(listOf("open", "-n", "-a", (macApp(game) ?: game).path, "--args") + args) }
        else if (sandboxed(w, steam)) {
            val env = pb.environment().apply { clear(); putAll(System.getenv()) }   // the sandbox picks from the launcher's own
            pb.command(Sandbox.command(w, game, exe, args, libraries(game), if (image) PRELOAD_IMAGE else PRELOAD, env))
        }
        // Steam's API reads the app id from here when Steam itself did not start the game
        if (steam) { pb.environment()["SteamAppId"] = APPID; pb.environment()["SteamGameId"] = APPID }
        else { pb.environment().remove("SteamAppId"); pb.environment().remove("SteamGameId") }
        return pb
    }

    /** ZombieBuddy's Java agent, when the worktree has it switched on: it loads the Java mods, and only a start can add it. */
    private fun zombieBuddy(w: Worktree): List<String> {
        if (os == "macos") return emptyList()              // its app takes no Java options from a start
        val zb = native.javaMods(w).loader ?: return emptyList()
        return listOf("-javaagent:${zb.jar.path}=config_dir=${native.zombieBuddy(w).path}", "--")
    }

    /** A native image, started in [game] as the game's own starter would be. */
    private fun image(game: File, exe: File, args: List<String>, log: File): ProcessBuilder {
        val pb = ProcessBuilder(listOf(exe.path) + args)
        val env = pb.environment()
        fun prepend(k: String, v: String, sep: String = ":") { env[k] = env[k].let { if (it.isNullOrEmpty()) v else "$v$sep$it" } }
        when (os) {
            "windows" -> prepend("PATH", File(game, "jre64\\bin").path, ";")     // the C++ runtime the game's libraries want
            "macos" -> {}
            else -> { prepend("LD_LIBRARY_PATH", libraries(game)); prepend("LD_PRELOAD", PRELOAD_IMAGE); env.remove("XMODIFIERS") }
        }
        return pb.directory(game).redirectErrorStream(true).redirectOutput(log)
    }

    private fun libraries(game: File) = "$game/${if (File(game, "projectzomboid.jar").isFile) "natives" else "linux64"}:$game:$game/jre64/lib"

    /** [game]'s own starter, with what Steam's start would give it; [log] takes what it prints. */
    fun starter(game: File, args: List<String>, log: File): ProcessBuilder {
        val pb = when (os) {
            // The Java agent PZ Optimization loads through (Build 42.22 on) needs libraries of jre64\\bin, where Windows does not look:
            // without this the game closes at once (what pzopt-launch.cmd does for a start by Steam)
            "windows" -> ProcessBuilder(listOf(File(game, "ProjectZomboid64.exe").path) + args).apply {
                environment()["PATH"] = File(game, "jre64\\bin").path + ";" + environment()["PATH"].orEmpty()
            }
            "macos" -> ProcessBuilder(listOf(File(macApp(game) ?: game, "Contents/MacOS/JavaAppLauncher").path) + args).apply {
                val agent = File(game, "pzopt/agent/pzopt-agent.jar")   // else from the player's Steam launch option
                if (agent.isFile) environment()["JAVA_TOOL_OPTIONS"] = "-javaagent:'${agent.path}'"
            }
            else -> ProcessBuilder(listOf(File(game, "ProjectZomboid64").path) + args).apply {
                // what the game's own projectzomboid.sh sets; its native libraries: natives/ in Build 42, linux64/ in 41
                val env = environment()
                fun prepend(k: String, v: String) { env[k] = env[k].let { if (it.isNullOrEmpty()) v else "$v:$it" } }
                prepend("PATH", "$game/jre64/bin")
                prepend("LD_LIBRARY_PATH", libraries(game))
                prepend("LD_PRELOAD", PRELOAD)
                env.remove("XMODIFIERS")
            }
        }
        return pb.directory(game).redirectErrorStream(true).redirectOutput(log)
    }

    /**
     * Starts the worktree's game; [started] runs (on a worker) once it has stayed up for three seconds. A game that should be
     * sandboxed and cannot be does not start: the player switches the sandbox off, the launcher never does.
     */
    fun play(w: Worktree, steam: Boolean, java: Boolean = false, started: () -> Unit) {
        if (running(w)) return log(tr("{0} is running already", w.name), Tone.BAD)
        worker("play") { if (startNow(w, steam, java) == null) started() }
    }

    /** [play] on this thread: returns when the game has stayed up, or why it did not (which is in the log too). */
    fun startNow(w: Worktree, steam: Boolean, java: Boolean = false): String? {
        fun no(why: String): String { log(why, Tone.BAD); return why }
        try {
            w.zomboid.mkdirs()
            if (os == "macos") w.game?.let { agent(it) }
            if (sandboxed(w, steam)) Sandbox.problem()?.let { return no(tr("{0} not started, no sandbox: {1}. Fix that, or switch SANDBOX off in WORKTREES", w.name, it)) }
            val image = !java && native.plays(w)
            native.died.remove(w.dir.path)
            val p = command(w, steam, image).start()
            log(tr("started {0} ({1}, {2})", w.name, (if (image) tr("native image, ") else "") + (if (steam) "Steam" else tr("no Steam")), protection(w, steam)), if (sandboxed(w, steam)) Tone.GOOD else Tone.PLAIN)
            val ended = p.waitFor(if (image) 15 else 3, TimeUnit.SECONDS)      // what an image lacks shows while the game loads
            if (image) native.noted(w, if (ended) p.exitValue() else null)
            if (ended && image) return if (p.exitValue() == 0) null else tr("The native image of {0} ended while it started. Start it from the launcher once: it offers Java instead", w.name)
            if (ended && (os != "macos" || p.exitValue() != 0)) return no(tr("{0} ended at once (exit {1}): see {2}", w.name, p.exitValue(), Model.home(w.launchLog)))
            return null
        } catch (t: Throwable) {
            return no(tr("cannot start {0}: {1}", w.name, t.message))
        }
    }

    /** The processes of [w]'s game: those whose program is inside the worktree. */
    fun processes(w: Worktree): List<ProcessHandle> {
        val inside = insides(w)
        return ProcessHandle.allProcesses().filter { h -> h.info().command().orElse("").let { p -> inside.any { p.startsWith(it) } } }.toList()
    }

    private fun insides(w: Worktree) = listOf(w.copyRoot, native.dir(w)).map { d -> runCatching { d.canonicalPath }.getOrDefault(d.path) + File.separator }

    private var procs: List<String> = emptyList()
    private var procsAt = 0L

    /** Is this worktree's game running (its executable is inside the worktree; looked up at most once a second)? */
    fun running(w: Worktree): Boolean {
        val now = System.currentTimeMillis()
        if (now - procsAt > 1000) {
            procsAt = now
            procs = ProcessHandle.allProcesses().map { it.info().command().orElse("") }.filter { it.isNotEmpty() }.toList()
        }
        val inside = insides(w)
        return procs.any { p -> inside.any { p.startsWith(it) } }
    }

    // --- game folders to make one from --------------------------------------------------------------------------

    /** Old versions fetched with Steam's console (`download_depot 108600 <depot> <manifest>`) land here. */
    fun depots(): List<File> = steamLibraries().flatMap { dirs(File(it, "steamapps/content/app_108600")) }.mapNotNull(Model::gameIn)

    private fun dirs(d: File): List<File> = (d.listFiles() ?: emptyArray()).filter { it.isDirectory }

    private fun worker(name: String, f: () -> Unit) { Thread(f, name).apply { isDaemon = true }.start() }

    companion object {
        const val PROPS = "worktree.properties"
        const val APPID = "108600"
        private const val PRELOAD = "libjsig.so:libPZXInitThreads64.so"
        private const val PRELOAD_IMAGE = "libPZXInitThreads64.so"      // no Java whose signal handlers want guarding

        /** Is [zomboid] a worktree's user folder, which its game may have filled with links that lead elsewhere? */
        fun untrusted(zomboid: File): Boolean = File(zomboid.absoluteFile.parentFile ?: zomboid, PROPS).isFile

        /** The bytes of the files under [dir]; links inside are not followed. */
        fun bytes(dir: File): Long {
            var sum = 0L
            if (!dir.exists()) return 0L
            Files.walkFileTree(dir.toPath().toRealPath(), object : java.nio.file.SimpleFileVisitor<Path>() {
                override fun visitFile(f: Path, a: BasicFileAttributes): FileVisitResult { if (a.isRegularFile) sum += a.size(); return FileVisitResult.CONTINUE }
                override fun visitFileFailed(f: Path, e: IOException) = FileVisitResult.CONTINUE
            })
            return sum
        }
        private const val WORLD_41 = 195   // IsoWorld.WorldVersion of 41.78, the last Build 41
        private val SHARED_DIRS = Regex("media|jre.*|natives|linux64|win64|win32")
        internal val SHARED_TYPES = setOf("png", "jpg", "jpeg", "gif", "dds", "psd", "pack", "tiles", "fbx", "x", "glb", "gltf", "obj", "blend",
            "ogg", "wav", "mp3", "bank", "bik", "bk2", "lotpack", "lotheader", "zip", "rar")
        private val JUNK = Regex("gc\\.log.*|hs_err_pid.*|replay_pid.*|.*\\.jfr")
        /** Of the user folder: what the player set up in the game (saves and mods have their own choice, caches and logs stay). */
        private val SETTINGS = listOf("options.ini", "Lua", "InputBindings", "joypads", "Sandbox Presets")
    }
}

/**
 * This project's own benchmark runs (harness/run.sh) borrow the main game: a mod that presses CONTINUE and drives the player along a
 * route, the file that tells it which, and settings of their own with the player's kept beside them as *.pzopt-orig. A worktree made
 * meanwhile takes the player's: with the run's it starts that benchmark, in the player's save, whenever it is played (2026-12-26).
 */
internal object Bench {
    const val MOD = "pzopt-harness"
    const val ORIG = ".pzopt-orig"
    /** The files of a game folder a run replaces. */
    val SWAPPED = listOf("ProjectZomboid64.json", "pzopt.properties")
    private val FLAGS = Regex("pzopt-(harness|pad-ready|inputlag-ready).*")

    fun flag(f: Path) = FLAGS.matches(f.fileName.toString())
    fun players(f: File) = File(f.path + ORIG).takeIf { it.isFile } ?: f

    fun skips(f: Path, game: Path, zomboid: File): Boolean {
        val name = f.fileName.toString()
        if (name == "pzopt_harness_continue.lua") return true
        if (f.parent != game) return false
        return name == MOD || name.endsWith(ORIG) || (name in SWAPPED && Files.exists(f.resolveSibling(name + ORIG))) ||
            (name == "pzopt.properties" && File(zomboid, "Lua/pzopt-harness.txt").exists())     // the player has none, else it were kept
    }

    /** Takes the mod out of a list of mods. */
    fun unlist(f: File) {
        if (!f.isFile || MOD !in Model.modIds(f)) return
        f.writeText(f.readText().replace(Regex("(?m)^[ \\t]*mod[ \\t]*=[ \\t]*\\\\?$MOD[ \\t]*,?[ \\t]*(\\r?\\n|$)"), ""))
    }
}
