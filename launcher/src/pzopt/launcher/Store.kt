package pzopt.launcher

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Every file the worktrees of one folder share, once, under the name of its content, the way pnpm and bun keep packages:
 *
 *     <root>/.store/files/ab/ab12...     one file per content (SHA-256; "-x" behind it when it is executable)
 *     <root>/.store/index                size, time and hash of every source file seen: an unchanged one is not read again
 *     <root>/.store/worktrees/<name>     which content each file of a worktree is: keeps it in the store as long as the worktree is there
 *
 * A worktree's file is a hard link to it: a full file for the game, for a sandbox and for the file manager, on Windows without
 * administrator rights (a symbolic link is neither), and one the worktree can replace without touching the others. Nothing in
 * the store is needed by a worktree that exists: deleting `.store` by hand only means that the next one starts sharing anew.
 *
 * Writing INTO a shared file changes it everywhere, so only files nobody writes into belong here (Worktrees.plan chooses).
 * One that was changed all the same is noticed by its size or time before it is given out again, and replaced.
 */
class Store(private val root: File, private val os: String) {
    private class Seen(val size: Long, val time: Long, val hash: String)

    private val files = File(root, "$NAME/files").toPath()
    private val index = File(root, "$NAME/index")
    private val lists = File(root, "$NAME/worktrees")
    private val rootPath = root.toPath()
    private val seen = ConcurrentHashMap<String, Seen>()
    private val made = ConcurrentHashMap<String, String>()   // of the worktree being made: file -> key
    private val locks = Array(64) { Any() }
    private val parts = AtomicLong()

    /** Bytes of files given out, and those the store had to take up new disk space for. */
    val given = AtomicLong()
    val added = AtomicLong()

    init {
        if (index.isFile) runCatching {
            index.forEachLine { l ->
                val f = l.split('\t', limit = 4)
                if (f.size == 4) seen[f[3]] = Seen(f[0].toLong(), f[1].toLong(), f[2])
            }
        }.onFailure { seen.clear() }
    }

    // --- giving out --------------------------------------------------------------------------------------------

    /**
     * Makes [dst] a link to the content of [src], taking it into the store first when it is new there: as a link to [src] itself
     * when [take] (no disk space; for files that are only ever replaced, like Steam's), else as a copy. [name] is what [dst] is
     * called in its worktree. False: this file cannot be shared (a file can only have so many links), copy it.
     */
    fun give(src: Path, dst: Path, name: String, take: Boolean): Boolean {
        val x = if (os != "windows" && Files.isExecutable(src)) "-x" else ""
        val key = known(src)?.let { it + x }?.takeIf { k -> synchronized(lock(k)) { sound(k) } } ?: takeIn(src, x, take)
        val blob = at(key)
        try {
            Files.createLink(dst, blob)
        } catch (_: java.nio.file.FileAlreadyExistsException) {
            throw IOException(tr("{0} is there already", dst))
        } catch (_: IOException) {
            return false   // NTFS: 1,024 names a file, ext4: 65,000
        }
        made[name] = key
        given.addAndGet(Files.size(blob))
        return true
    }

    /** The worktree in folder [name] has what was given out since this store was opened. */
    fun keep(name: String) {
        if (made.isEmpty()) return
        lists.mkdirs()
        File(lists, name).bufferedWriter().use { w -> for ((n, k) in made) if ('\n' !in n && '\r' !in n) w.append("$k\t$n\n") }
    }

    /** The worktree in folder [name] got what was given out since this store was opened, and lost the files [gone] names. */
    fun amend(name: String, gone: (String) -> Boolean) {
        val f = File(lists, name)
        val keep = runCatching { f.readLines() }.getOrDefault(emptyList()).filter { l -> l.substringAfter('\t').let { !gone(it) && !made.containsKey(it) } }
        if (keep.isEmpty() && made.isEmpty()) { f.delete(); return }
        lists.mkdirs()
        val part = File(root, "$NAME/.list-$name")
        part.bufferedWriter().use { w ->
            for (l in keep) w.append(l).append('\n')
            for ((n, k) in made) if ('\n' !in n && '\r' !in n) w.append("$k\t$n\n")
        }
        Files.move(part.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }

    /** Bytes of the files the worktree in folder [name] shares. */
    fun bytes(name: String): Long = runCatching { File(lists, name).useLines { ls -> ls.sumOf { at(it.substringBefore('\t')).toFile().length() } } }.getOrDefault(0L)

    /** A new worktree is made from the one in folder [name]: its files need no reading either, where they are still the store's. */
    fun from(name: String) {
        val at = rootPath.resolve(name)
        runCatching { File(lists, name).forEachLine { l ->
            val hash = l.take(HASH)
            seen[name(files.resolve(l.take(2)).resolve(l.substringBefore('\t')))]?.let { b -> seen[name(at.resolve(l.substringAfter('\t')))] = Seen(b.size, b.time, hash) }
        } }
    }

    private fun takeIn(src: Path, x: String, take: Boolean): String {
        Files.createDirectories(files)
        val part = files.resolve(".part-${ProcessHandle.current().pid()}-${parts.incrementAndGet()}")
        try {
            val linked = take && runCatching { Files.createLink(part, src) }.isSuccess
            if (!linked) Files.copy(src, part, StandardCopyOption.COPY_ATTRIBUTES)
            val before = attributes(part) ?: throw IOException(tr("cannot read {0}", src))
            val hash = hash(part)   // of what the store keeps, so its name is always right
            val key = hash + x
            synchronized(lock(key)) {
                if (!sound(key)) {
                    val blob = at(key)
                    Files.createDirectories(blob.parent)
                    Files.deleteIfExists(blob)
                    Files.move(part, blob)
                    note(blob, before, hash)
                    if (!linked) added.addAndGet(before.size())
                }
            }
            attributes(src)?.let { if (it.size() == before.size() && time(it) == time(before)) note(src, it, hash) }
            return key
        } finally {
            Files.deleteIfExists(part)
        }
    }

    /** Is the content of [key] in the store and still what its name says? */
    private fun sound(key: String): Boolean {
        val blob = at(key)
        val a = attributes(blob) ?: return false
        val hash = key.take(HASH)
        if (known(blob, a) == hash) return true
        if (hash(blob) != hash) return false
        note(blob, a, hash)
        return true
    }

    /** Does giving out [src] take no new disk space? */
    fun has(src: Path): Boolean = known(src)?.let { Files.exists(at(it)) || Files.exists(at("$it-x")) } ?: false

    // --- the index ---------------------------------------------------------------------------------------------

    private fun at(key: String): Path = files.resolve(key.take(2)).resolve(key)
    private fun lock(key: String) = locks[key.take(2).toInt(16) % locks.size]
    /** Paths in the worktree folder are kept relative to it: shorter. */
    private fun name(p: Path): String = if (p.startsWith(rootPath)) rootPath.relativize(p).toString() else p.toString()
    private fun time(a: BasicFileAttributes) = a.lastModifiedTime().to(TimeUnit.NANOSECONDS)
    private fun attributes(p: Path) = runCatching { Files.readAttributes(p, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS) }.getOrNull()?.takeIf { it.isRegularFile }

    private fun known(p: Path, a: BasicFileAttributes? = attributes(p)): String? =
        seen[name(p)]?.takeIf { a != null && it.size == a.size() && it.time == time(a) }?.hash

    private fun note(p: Path, a: BasicFileAttributes, hash: String) {
        val n = name(p)
        if ('\n' !in n && '\r' !in n) seen[n] = Seen(a.size(), time(a), hash)
    }

    private fun hash(p: Path): String {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = buffers.get()
        Files.newInputStream(p).use { s -> while (true) { val n = s.read(buf); if (n < 0) break; md.update(buf, 0, n) } }
        val d = md.digest()
        val c = CharArray(HASH)
        for (i in d.indices) { c[2 * i] = HEX[d[i].toInt() shr 4 and 15]; c[2 * i + 1] = HEX[d[i].toInt() and 15] }
        return String(c)
    }

    // --- clearing up -------------------------------------------------------------------------------------------

    /**
     * Forgets what is gone, removes the content no worktree has any more (pnpm's `store prune`) and writes the index. Returns
     * the bytes of that content; what Steam's folder also holds frees nothing.
     */
    fun prune(): Long {
        if (!files.toFile().isDirectory) return 0L
        val used = HashSet<String>()
        for (l in lists.listFiles() ?: emptyArray())
            if (File(root, l.name).isDirectory) l.forEachLine { used += it.substringBefore('\t') } else l.delete()
        var freed = 0L
        for (d in files.toFile().listFiles() ?: emptyArray()) {
            if (!d.isDirectory) { d.delete(); continue }   // a part of a launcher that died
            for (b in d.listFiles() ?: emptyArray()) if (b.name !in used) {
                val n = b.length()
                if (b.delete()) freed += n
            }
            d.delete()   // only when it is empty
        }
        if (used.isEmpty()) {
            index.delete(); lists.delete(); files.toFile().delete(); index.parentFile.delete()
            return freed
        }
        // of the worktrees only the store's own files: what a worktree has is in its list
        val own = name(files) + File.separator
        val hashes = used.mapTo(HashSet()) { it.take(HASH) }
        seen.entries.removeIf { (n, s) ->
            val p = rootPath.resolve(n)   // an absolute one stays what it is
            val a = if (p.startsWith(rootPath) && !n.startsWith(own)) null else attributes(p)
            s.hash !in hashes || a == null || a.size() != s.size || time(a) != s.time
        }
        val part = File(index.path + ".part")
        part.bufferedWriter().use { w -> for ((n, s) in seen) w.append("${s.size}\t${s.time}\t${s.hash}\t$n\n") }
        Files.move(part.toPath(), index.toPath(), StandardCopyOption.REPLACE_EXISTING)
        return freed
    }

    companion object {
        const val NAME = ".store"
        private const val HASH = 64
        private const val HEX = "0123456789abcdef"
        private val buffers = ThreadLocal.withInitial { ByteArray(1 shl 18) }

        /** Can files in [dir] have more than one name? Not on exFAT, FAT32 and some network folders. */
        fun works(dir: File): Boolean {
            val at = generateSequence(dir) { it.parentFile }.firstOrNull { it.isDirectory } ?: return false
            val a = File(at, ".pzopt-link-probe-${java.util.UUID.randomUUID()}")
            val b = File(a.path + "-2")
            return try { a.writeText("x"); Files.createLink(b.toPath(), a.toPath()); true } catch (_: Exception) { false } finally { b.delete(); a.delete() }
        }
    }
}
