package pzopt.launcher

import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes
import java.util.Properties
import java.util.concurrent.ConcurrentHashMap

/**
 * The mods of one game: which are there, which are switched on, and for a worktree adding, updating and removing its copies.
 *
 * Switched on means listed. The game keeps one list for its menu and new games (Zomboid/mods/default.txt), and one in every
 * save (mods.txt), which is the one that counts when that save is loaded. A server brings its own list: the game joins only
 * when each of its mods is there, switched on or not.
 *
 * The files are in reach of the worktree's game, which may be hostile (see Worktrees): lists are read only when they are plain
 * files and written by replacing them, mods are put together outside Zomboid/ and moved in.
 */
class Mods(private val wts: Worktrees, private val os: String, private val log: (String, Tone) -> Unit, private val wake: () -> Unit) {

    // --- the lists ---------------------------------------------------------------------------------------------

    /** The ids in a list, in its order. */
    fun read(list: File): List<String> = if (list.length() < 1 shl 20 && Sandbox.plainFile(list)) Model.modIds(list) else emptyList()

    /** Writes [ids] as the game does, keeping the list's map order. */
    fun write(list: File, ids: List<String>) {
        val maps = if (!Sandbox.plainFile(list)) emptyList() else runCatching { list.readText() }.getOrDefault("")
            .let { Regex("(?m)^\\s*map\\s*=\\s*(.+?)\\s*,?\\s*$").findAll(it).map { m -> m.groupValues[1] }.toList() }
        val eol = System.lineSeparator()
        val text = buildString {
            append("VERSION = 1,").append(eol).append(eol)
            for ((block, key, all) in listOf(Triple("mods", "mod", ids), Triple("maps", "map", maps))) {
                append(block).append(eol).append('{').append(eol)
                for (v in all) append("    ").append(key).append(" = ").append(v).append(',').append(eol)
                append('}').append(eol)
                if (block == "mods") append(eol)
            }
        }
        val part = File(list.path + ".part")
        Files.deleteIfExists(part.toPath())   // a link waiting there would be written through
        Files.write(part.toPath(), text.toByteArray(), java.nio.file.StandardOpenOption.CREATE_NEW, java.nio.file.StandardOpenOption.WRITE)
        Files.move(part.toPath(), list.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }

    /** What a switch does to a list: the new one, the other mods that went with it, the ids it needs that are nowhere. */
    class Change(val ids: List<String>, val also: List<String>, val missing: List<String>)

    /** Switches [id] on, with all it requires before it; or off, with every mod that would load it again because it requires it. */
    fun switch(ids: List<String>, all: List<ModFolder>, id: String, on: Boolean): Change {
        val byId = all.associateBy { it.id.lowercase() }
        val also = ArrayList<String>()
        if (!on) {
            val off = hashSetOf(id.lowercase())
            do { val more = ids.filter { it.lowercase() !in off && byId[it.lowercase()]?.requires.orEmpty().any { r -> r.lowercase() in off } }
                also += more; off += more.map { it.lowercase() } } while (more.isNotEmpty())
            return Change(ids.filter { it.lowercase() !in off }, also, emptyList())
        }
        val out = ArrayList(ids)
        val missing = ArrayList<String>()
        val seen = HashSet<String>()
        fun put(i: String) {
            if (!seen.add(i.lowercase())) return
            val m = byId[i.lowercase()] ?: run { missing += i; return }
            m.requires.forEach(::put)
            if (out.none { it.equals(m.id, true) }) { out += m.id; if (!m.id.equals(id, true)) also += m.id }
        }
        put(id)
        return Change(out, also, missing)
    }

    /** What [m] requires, directly or not, and [all] does not have. */
    fun lacks(m: ModFolder, all: List<ModFolder>): List<String> = switch(emptyList(), all, m.id, true).missing

    /** [picks] and everything they require that is in [from] and not in [have]; and what is in neither. */
    fun closure(picks: List<ModFolder>, from: List<ModFolder>, have: List<ModFolder>): Pair<List<ModFolder>, List<String>> {
        val lib = from.associateBy { it.id.lowercase() }
        val there = have.mapTo(HashSet()) { it.id.lowercase() }
        val out = LinkedHashMap<String, ModFolder>()
        val missing = LinkedHashSet<String>()
        val todo = ArrayDeque(picks)
        while (todo.isNotEmpty()) {
            val m = todo.removeFirst()
            if (out.putIfAbsent(m.id.lowercase(), m) != null) continue
            for (r in m.requires) if (r.lowercase() !in there && r.lowercase() !in out) lib[r.lowercase()]?.let { todo += it } ?: missing.add(r)
        }
        return out.values.toList() to missing.toList()
    }

    /** [all] narrowed to a search: words in the name or the id; or, with ; or , in it, a server's `Mods=` / `WorkshopItems=` line. */
    fun search(all: List<ModFolder>, text: String): List<ModFolder> {
        val q = text.trim().lowercase()
        if (q.isEmpty()) return all
        if (';' in q || ',' in q) {
            val ids = line(q).toSet()
            return all.filter { it.id.lowercase() in ids || it.item in ids }
        }
        val words = q.split(' ').filter { it.isNotEmpty() }
        return all.filter { m -> words.all { it in m.name.lowercase() || it in m.originalName.lowercase() || it in m.id.lowercase() || it == m.item } }
    }

    private fun line(text: String): List<String> =
        if (';' !in text && ',' !in text) emptyList() else text.substringAfter('=').split(';', ',').map { wts.bareId(it.trim()) }.filter { it.isNotEmpty() }.distinct()

    /** Of a server's line in the search: what neither [here] nor [library] has (ids or Workshop numbers), so it has to be fetched first. */
    fun absent(text: String, here: List<ModFolder>, library: List<ModFolder>): List<String> {
        val have = (here + library).flatMap { listOf(it.id.lowercase(), it.item) }.toSet()
        return line(text).filter { it.lowercase() !in have }
    }

    // --- what the last game missed -----------------------------------------------------------------------------

    private class Missed(val time: Long, val size: Long, val ids: List<String>)
    private val missed = ConcurrentHashMap<String, Missed>()

    /**
     * The mods the last game asked for and did not find (a server's, a save's), from its log. The game stops at the first one
     * a server has and it has not. Only names come out of the log, and it is a hostile game's to write.
     */
    fun missed(zomboid: File): List<String> {
        val f = File(zomboid, "console.txt")
        val t = f.lastModified()
        missed[f.path]?.let { if (it.time == t && it.size == f.length()) return it.ids }
        val ids = LinkedHashSet<String>()
        if (Sandbox.plainFile(f)) runCatching {
            java.io.RandomAccessFile(f, "r").use { r ->
                val n = minOf(r.length(), 4L shl 20)   // its last 4 MB
                r.seek(r.length() - n)
                val b = ByteArray(n.toInt()); r.readFully(b)
                for (m in Regex("required mod \"([^\"\\n]{1,80})\" not found").findAll(String(b, Charsets.UTF_8))) if (ids.size < 20)
                    wts.bareId(m.groupValues[1]).filter { it.code in 32..126 }.takeIf { it.isNotEmpty() }?.let { ids += it }
            }
        }
        missed[f.path] = Missed(t, f.length(), ids.toList())
        return ids.toList()
    }

    // --- a worktree's copies -----------------------------------------------------------------------------------

    /** Why the mods of [w] cannot be changed now, or null. */
    fun problem(w: Worktree): String? = when {
        wts.job != null -> tr("wait: {0} {1}", wts.job!!.action, wts.job!!.name)
        wts.running(w) -> tr("quit the game of {0} first", w.name)
        !Sandbox.inside(File(w.zomboid, "mods").apply { if (!exists()) mkdirs() }, w.zomboid) -> tr("its mods folder is a link out of the worktree")
        else -> null
    }

    /**
     * Copies [mods] into [w], a mod that is there already being replaced ([replace] = its folder, by id), then calls [done] with
     * the ones that went in. The copies are made beside Zomboid/ and moved in, so a game never sees half of one.
     */
    fun add(w: Worktree, mods: List<ModFolder>, verb: String = "ADDING", done: (List<ModFolder>) -> Unit = {}) {
        problem(w)?.let { return log(it, Tone.BAD) }
        if (mods.isEmpty()) return
        val j = Job(verb, if (mods.size == 1) mods[0].name else tr("{0} mods", mods.size))
        wts.work(j, tr("{0} not added to {1}", j.name, w.name)) {
            place(w, mods, j)
            done(mods)
            val names = mods.take(3).joinToString(", ") { it.name } + if (mods.size > 3) tr(" and {0} more", mods.size - 3) else ""
            log(tr(if (verb == "UPDATING") "{0}: updated {1}" else "{0}: added {1}", w.name, names), Tone.GOOD)
        }
    }

    fun place(w: Worktree, mods: List<ModFolder>, j: Job) {
        val root = w.dir.parentFile
        val into = File(w.zomboid, "mods")
        val stage = File(w.dir, STAGE)
        clear(stage)
        if (!stage.mkdirs()) throw IOException(tr("cannot write to {0}", Model.home(w.dir)))
        try {
            j.stage = "reading"
            val have = into.listFiles().orEmpty().filter { it.isDirectory }.mapNotNull { d -> wts.modFolder(d, null, build(w))?.let { it.id.lowercase() to d } }.toMap()
            val taken = into.list().orEmpty().mapTo(HashSet()) { it.lowercase() }
            val store = if (w.shared > 0 && wts.canShare(root)) Store(root, os) else null
            val origin = origins(w)
            val plan = Worktrees.Plan()
            val names = LinkedHashMap<String, File?>()   // the new folder's name -> the folder it replaces
            for (m in mods) {
                val old = have[m.id.lowercase()]
                val name = old?.name ?: listOf(m.dir.name, "${m.dir.name}-${m.item ?: m.id}").map { it.filter { c -> c.code >= 32 && c !in "/\\:*?\"<>|" } }
                    .firstOrNull { it.isNotEmpty() && !it.startsWith(".") && taken.add(it.lowercase()) } ?: throw IOException(tr("two folders called {0}", m.dir.name))
                names[name] = old
                if (m.item != null) origin.setProperty(name, m.item) else origin.remove(name)
                wts.tree(plan, m.dir.toPath(), File(stage, name).toPath(), "mods",
                    share = { store != null && it.toString().substringAfterLast('.').lowercase() in Worktrees.SHARED_TYPES }, take = m.item != null)
            }
            j.total = plan.files.sumOf { it.size } + plan.files.size
            val clones = mods.all { wts.sameDisk(it.dir, root) } && plan.files.firstOrNull()?.let { wts.probeFile(it.src.toFile(), root) } == true
            val need = plan.files.filter { !(it.share && store!!.has(it.src)) }.sumOf { it.size }
            if (!clones && need > stage.usableSpace) throw IOException(tr("needs {0}, {1} free in {2}", Model.mb(need), Model.mb(stage.usableSpace), Model.home(root)))
            wts.run(plan, j, Runtime.version().feature() < 20 && clones, store) { "Zomboid/mods/" + stage.toPath().relativize(it).toString().replace('\\', '/') }
            j.stage = "finishing"
            val old = File(stage, ".old").apply { mkdirs() }
            for ((name, was) in names) {
                val aside = File(old, name)
                if (was != null) wts.rename(was, aside)
                try { wts.rename(File(stage, name), File(into, name)) }
                catch (t: Throwable) { if (was != null && !was.exists()) aside.renameTo(was); throw t }
            }
            save(w, origin)
            if (store != null) {
                store.amend(w.dir.name) { p -> names.keys.any { n -> p.replace('\\', '/').startsWith("Zomboid/mods/$n/") } }
                store.prune()
                wts.set(w, "shared", "${store.bytes(w.dir.name)}")
            }
        } finally {
            runCatching { clear(stage) }
        }
    }

    /** Takes the copy of [mods] out of [w] and out of its list for new games. What a save lists stays: it needs the mod still. */
    fun remove(w: Worktree, mods: List<ModFolder>, done: () -> Unit = {}) {
        problem(w)?.let { return log(it, Tone.BAD) }
        val own = mods.filter { it.dir.parentFile == File(w.zomboid, "mods") }
        if (own.isEmpty()) return log(tr("not a copy of this worktree: {0}", mods.firstOrNull()?.name), Tone.BAD)
        val j = Job("REMOVING", if (own.size == 1) own[0].name else tr("{0} mods", own.size))
        wts.work(j, tr("{0} not removed from {1}", j.name, w.name)) {
            take(w, own)
            done()
            log(tr("{0}: removed {1}", w.name, own.joinToString(", ") { it.name }), Tone.GOOD)
        }
    }

    fun take(w: Worktree, own: List<ModFolder>) {
        val stage = File(w.dir, STAGE)
        clear(stage)
        stage.mkdirs()
        val list = File(w.zomboid, "mods/default.txt")
        val ids = read(list)
        val rest = ids.filter { i -> own.none { it.id.equals(i, true) } }
        if (rest.size != ids.size) write(list, rest)
        val origin = origins(w)
        for (m in own) { wts.rename(m.dir, File(stage, m.dir.name)); origin.remove(m.dir.name) }
        save(w, origin)
        clear(stage)
        val root = w.dir.parentFile
        if (w.shared > 0) runCatching {
            val store = Store(root, os)
            store.amend(w.dir.name) { p -> own.any { p.replace('\\', '/').startsWith("Zomboid/mods/${it.dir.name}/") } }
            store.prune()
            wts.set(w, "shared", "${store.bytes(w.dir.name)}")
        }
    }

    private fun clear(dir: File) { if (Files.exists(dir.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) wts.removeTree(dir.toPath(), null) }

    private fun build(w: Worktree) = if (w.game?.let { File(it, "projectzomboid.jar").isFile } == false) "41.78" else null

    private fun save(w: Worktree, origin: Properties) =
        File(w.dir, ORIGINS).outputStream().use { origin.store(it, "where the copied mods came from: folder=Workshop item") }

    // --- newer versions ---------------------------------------------------------------------------------------

    private class Newer(val time: Long, val mods: Map<String, ModFolder>)
    private val newer = ConcurrentHashMap<String, Newer>()
    private val comparing = ConcurrentHashMap.newKeySet<String>()

    /**
     * The copies in [w] that differ from what Steam (or the main game's mods folder) has now: id -> what to update from.
     * Compared on a worker, again when older than a minute; empty until known.
     */
    fun newer(w: Worktree, own: List<ModFolder>, library: List<ModFolder>): Map<String, ModFolder> {
        val key = w.dir.path
        val known = newer[key]
        if ((known == null || System.currentTimeMillis() - known.time > 60_000) && wts.job == null && comparing.add(key)) {
            Thread({
                val origin = origins(w)
                val byId = library.groupBy { it.id.lowercase() }
                val found = HashMap<String, ModFolder>()
                for (m in own) if (m.item == null) runCatching {
                    val item = origin.getProperty(m.dir.name)
                    // a copy made from a Workshop item is only ever compared with that item: another one can have a mod of the same id
                    val from = byId[m.id.lowercase()].orEmpty().firstOrNull { item == null || it.item == item } ?: return@runCatching
                    if (differs(from.dir.toPath(), m.dir.toPath())) found[m.id.lowercase()] = from
                }
                newer[key] = Newer(System.currentTimeMillis(), found)
                comparing.remove(key)
                wake()
            }, "mod-compare").apply { isDaemon = true }.start()
        }
        return known?.mods ?: emptyMap()
    }

    fun forgetNewer(w: Worktree) { newer.remove(w.dir.path) }

    /** Does [copy] lack a file of [src], or have it with another content? What only the copy has does not count: the mod may have written it. */
    fun differs(src: Path, copy: Path): Boolean {
        var other = false
        val real = src.toRealPath()
        Files.walkFileTree(real, object : SimpleFileVisitor<Path>() {
            override fun visitFile(f: Path, a: BasicFileAttributes): FileVisitResult {
                if (!a.isRegularFile) return FileVisitResult.CONTINUE
                val c = copy.resolve(real.relativize(f).toString())
                val b = runCatching { Files.readAttributes(c, BasicFileAttributes::class.java, java.nio.file.LinkOption.NOFOLLOW_LINKS) }.getOrNull()
                other = b == null || !b.isRegularFile || b.size() != a.size() ||
                    (b.lastModifiedTime().toMillis() != a.lastModifiedTime().toMillis() && Files.mismatch(f, c) >= 0)   // a shared file has the time of the first
                return if (other) FileVisitResult.TERMINATE else FileVisitResult.CONTINUE
            }
        })
        return other
    }

    companion object {
        const val ORIGINS = "mods.properties"
        private const val STAGE = ".mods-new"

        /** Which Workshop item each mod folder of [w] was copied from. */
        fun origins(w: Worktree): Properties = Properties().apply { runCatching { File(w.dir, ORIGINS).inputStream().use { load(it) } } }
    }
}
