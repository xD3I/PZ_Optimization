package pzopt.launcher

import java.io.File
import java.nio.ByteBuffer

/**
 * Who is played in a save and how they are, read from its files (never written, and nothing of the game is run for it): `players.db`
 * (SQLite: one row a character, `data` = what IsoPlayer.save wrote) and `map_t.bin` (the date). The save may come from a worktree, whose
 * game may have written anything: every length is checked against what is there, and what cannot be read is an exception, not a guess.
 */
object SaveFile {
    class Wound(val part: Int, val what: String)

    /** Everything after [z] is null / empty when [unread] says why. */
    class Character(val name: String, val x: Float, val y: Float, val z: Float, val dead: Boolean, val version: Int) {
        var unread: String? = null
        var job = ""
        var traits = emptyList<String>()
        var skills = emptyMap<String, Int>()
        /** The game's CharacterStat.ORDERED_STATS by name. */
        var stats = emptyMap<String, Float>()
        var health = 0f
        var wounds = emptyList<Wound>()
        var weight = 0f
        var hours = 0.0
        var kills = 0
        var asleep = false
    }

    class Clock(val year: Int, val month: Int, val day: Int, val hour: Int, val minute: Int)

    /** The first save version checked against real saves (Build 42.17); 253 is 42.23. Newer ones are read as long as they make sense. */
    const val OLDEST = 244

    fun clock(dir: File): Clock? = runCatching {
        val b = ByteBuffer.wrap(bytes(File(dir, "map_t.bin"), 16 shl 20))
        if (b.getInt(0) != 0x474D544D) return null          // "GMTM"
        b.position(8 + 4 + 4 + 4 + 4)
        val time = b.float; val day = b.int; val month = b.int; val year = b.int
        check(time in 0f..24.01f && day in 0..31 && month in 0..11 && year in 1900..3000)
        Clock(year, month + 1, day + 1, time.toInt().coerceAtMost(23), (time % 1f * 60f).toInt())
    }.getOrNull()

    /** The character last played: the living one, else the last to die; null = this save has none (a server keeps them). */
    fun character(dir: File): Character? {
        val db = Sqlite(bytes(File(dir, "players.db"), 64 shl 20))
        val rows = db.rows("localPlayers").ifEmpty { db.rows("networkPlayers") }
        val r = rows.lastOrNull { !truth(it["isDead"]) } ?: rows.lastOrNull() ?: return null
        fun num(k: String) = (r[k] as? Number)?.toFloat() ?: 0f
        val c = Character(text(r["name"]?.toString() ?: "?"), num("x"), num("y"), num("z"), truth(r["isDead"]), num("worldversion").toInt())
        val data = r["data"] as? ByteArray
        if (data == null || c.version < OLDEST) { c.unread = tr("The save is from an older version of the game: only the name and the place can be read."); return c }
        try { Reader(data, c.version).into(c) } catch (e: Exception) {
            return Character(c.name, c.x, c.y, c.z, c.dead, c.version).also { it.unread = tr("This version of the save cannot be read here: only the name and the place.") }
        }
        return c
    }

    private fun truth(v: Any?) = (v as? Number)?.toInt() == 1 || v == "true"
    private fun text(s: String) = s.filter { it.code >= 32 }.take(80)

    private fun bytes(f: File, most: Int): ByteArray {
        check(Sandbox.plainFile(f) && f.length() <= most) { tr("not a file to read: {0}", f.name) }
        return f.inputStream().use { it.readNBytes(most) }
    }

    private val STATS = ("Anger Boredom Discomfort Endurance Fatigue Fitness FoodSickness Hunger Idleness Intoxication Morale NicotineWithdrawal Pain Panic Poison Sanity " +
        "Sickness Stress Temperature Thirst Unhappiness Wetness ZombieFever ZombieInfection").split(' ')
    /** BodyPartType's order: how much of the health a part is. */
    private val PARTS = floatArrayOf(.1f, .1f, .2f, .2f, .3f, .3f, .35f, .4f, .6f, .7f, .4f, .3f, .3f, .2f, .2f, .2f, .2f)

    /** IsoPlayer.load up to the weight, in the game's order (IsoMovingObject, IsoGameCharacter, SurvivorDesc, HumanVisual, ItemContainer, Stats, BodyDamage, XP). */
    private class Reader(data: ByteArray, val v: Int) {
        val b: ByteBuffer = ByteBuffer.wrap(data)
        fun skip(n: Int) { check(n >= 0 && n <= b.remaining()); b.position(b.position() + n) }
        fun flag() = b.get() != 0.toByte()
        fun count(n: Int): Int { check(n in 0..b.remaining()) { "count $n" }; return n }
        fun str(): String { val a = ByteArray(count(b.short.toInt())); b.get(a); return text(String(a, Charsets.UTF_8)) }
        inline fun <T> list(n: Int, one: () -> T): List<T> { count(n); val out = ArrayList<T>(); repeat(n) { out += one() }; return out }
        fun floats(n: Int) = skip(4 * n)

        fun table(depth: Int = 0) {
            check(depth < 64)
            repeat(count(b.int)) { value(depth); value(depth) }
        }
        fun value(depth: Int) { when (b.get().toInt()) { 0 -> str(); 1 -> b.double; 2 -> table(depth + 1); 3 -> b.get(); else -> error("lua type") } }

        fun lists(n: Int) = repeat(n) { skip(b.get().toInt()) }
        fun looks() {
            var f = b.get().toInt()
            for (k in intArrayOf(4, 2, 8)) if (f and k != 0) skip(3)
            skip(3)
            for (k in intArrayOf(64, 16, 32)) if (f and k != 0) str()
            lists(3)
            repeat(count(b.get().toInt())) {
                val i = b.get().toInt()
                str(); str(); str()
                if (i and 1 != 0) skip(3)
                if (i and 2 != 0) skip(1)
                if (i and 4 != 0) skip(1)
                if (i and 8 != 0) skip(4)
                if (i and 16 != 0) str()
                lists(6)
            }
            str()
            f = b.get().toInt()
            for (k in intArrayOf(4, 2)) if (f and k != 0) skip(3)
        }

        fun into(c: Character) {
            skip(2)
            skip(5 * 4 + 4)
            if (flag()) table()
            check(flag())
            b.int
            check(str().isNotEmpty() or str().isNotEmpty())
            str(); b.int
            c.job = str()
            if (b.int == 1) list(b.int) { str() }
            list(b.int) { str(); b.int }
            if (v >= 208) { str(); skip(8) }
            looks()
            // the inventory: every stack says how long it is
            str(); skip(1)
            repeat(count(b.short.toInt())) { val same = b.int; skip(b.int); check(same in 1..1_000_000); skip(4 * (same - 1)) }
            skip(1 + 4)
            c.asleep = flag(); skip(4)
            c.stats = STATS.associateWith { b.float }
            body(c)
            c.traits = list(b.int) { str() }
            skip(12)
            list(b.int) { str(); b.float }
            c.skills = list(b.int) { str() to b.int }.toMap()
            list(b.int) { str(); skip(6) }
            skip(8); skip(1); floats(8)
            list(b.int) { str(); b.int }
            floats(1)
            list(b.int) { str() }
            skip(16)
            skip(6 + (if (v >= 202) 1 else 0) + (if (v >= 217) 2 else 0) + 2 + (if (v >= 230) 2 else 0) + 2)      // the cheats, sneaking
            list(b.int) { str(); b.int }
            if (v >= 222) list(b.int) { str() }
            skip(8)
            if (v >= 231) skip(b.int)
            c.hours = b.double
            c.kills = b.int
            repeat(count(b.get().toInt())) { str(); b.short }
            skip(2 + 2 + 4 + 16)
            c.weight = b.float
            // a layout that moved gives numbers no character has
            check(c.stats.values.all { it in -1.01f..100.01f } && c.stats["Temperature"]!! in 19f..41f && c.skills.values.all { it in 0..10 })
            check(c.hours in 0.0..1e7 && c.kills in 0..100_000_000 && c.weight in 10f..400f)
        }

        fun body(c: Character) {
            var lost = 0f
            val wounds = ArrayList<Wound>()
            for (p in PARTS.indices) {
                val cut = flag(); val bitten = flag(); val scratched = flag(); val bandaged = flag(); val bleeding = flag(); val deep = flag()
                skip(2)                                      // infected or not: the game does not tell the player either
                val health = b.float
                check(health in 0f..100.01f)
                lost += (100f - health) * PARTS[p]
                if (bandaged) skip(4)
                if (flag()) skip(4)
                floats(7)
                skip(3); skip(4); skip(2)
                val broken = b.float > 0f
                if (flag()) skip(4)
                val bullet = flag()
                val burnt = b.float > 0f
                skip(1 + 4)
                str(); str()
                floats(3)
                if (v >= 227) floats(3)
                for ((k, on) in listOf("bite" to bitten, "deep wound" to deep, "bullet" to bullet, "fracture" to broken, "burn" to burnt, "laceration" to cut, "scratch" to scratched))
                    if (on) wounds += Wound(p, k)
                if (bleeding && wounds.lastOrNull()?.part != p) wounds += Wound(p, "bleeding")
            }
            c.wounds = wounds
            c.health = (100f - lost).coerceIn(0f, 100f)
            floats(1); skip(1); floats(1)
            if (v >= 222) skip(4)
            skip(1); floats(6)
            if (flag()) {
                floats(7 + (if (v >= 243) 1 else 0) + (if (v >= 249) 1 else 0))
                repeat(count(b.int)) { floats(6 + (if (v >= 241) 1 else 0) + (if (v >= 243) 3 else 0)) }
            }
        }
    }
}

/** Reads the rows of a table in an SQLite file held in memory: the table b-tree, nothing else of SQLite. */
class Sqlite(private val f: ByteArray) {
    private val b = ByteBuffer.wrap(f)
    private val page: Int
    private val usable: Int
    init {
        check(f.size >= 512 && String(f, 0, 15, Charsets.US_ASCII) == "SQLite format 3") { "not a database" }
        page = (b.getShort(16).toInt() and 0xffff).let { if (it == 1) 65536 else it }
        usable = page - (f[20].toInt() and 255)
        check(page in 512..65536 && Integer.bitCount(page) == 1 && usable >= 480)
    }

    fun rows(table: String): List<Map<String, Any?>> {
        val sql = tree(1).firstOrNull { it.second.getOrNull(0) == "table" && it.second.getOrNull(1) == table }?.second ?: return emptyList()
        val names = (sql.getOrNull(4) as? String ?: "").substringAfter('(').substringBeforeLast(')').split(',').map { it.trim().substringBefore(' ').trim('"', '`', '[', ']') }
        val key = names.indexOf("id")
        return tree((sql.getOrNull(3) as? Number)?.toInt() ?: return emptyList()).map { (row, v) -> names.indices.associate { i -> names[i] to (v.getOrNull(i) ?: row.takeIf { i == key }) } }
    }

    private fun tree(root: Int): List<Pair<Long, List<Any?>>> {
        val out = ArrayList<Pair<Long, List<Any?>>>()
        var pages = 0
        fun walk(no: Int, depth: Int) {
            check(depth < 20 && ++pages < 100_000 && no in 1..(f.size / page) && out.size < 100_000) { "page $no" }
            val at = (no - 1) * page
            val head = if (no == 1) at + 100 else at
            val cells = b.getShort(head + 3).toInt() and 0xffff
            val kind = f[head].toInt()
            check(kind == 5 || kind == 13) { "page kind $kind" }
            val ptr = head + if (kind == 5) 12 else 8
            for (i in 0 until cells) {
                val c = at + (b.getShort(ptr + 2 * i).toInt() and 0xffff)
                if (kind == 5) walk(b.getInt(c), depth + 1) else out += cell(c)
            }
            if (kind == 5) walk(b.getInt(head + 8), depth + 1)
        }
        walk(root, 0)
        return out
    }

    private var pos = 0
    private var read = 0L
    private fun varint(a: ByteArray): Long {
        var v = 0L
        for (i in 0 until 9) {
            val x = a[pos++].toLong()
            if (i == 8) return (v shl 8) or (x and 255)
            v = (v shl 7) or (x and 127)
            if (x >= 0) return v
        }
        return v
    }

    private fun cell(at: Int): Pair<Long, List<Any?>> {
        pos = at
        val size = varint(f)
        val row = varint(f)
        read += size
        check(size in 1..f.size.toLong() && read <= 2L * f.size) { "rows bigger than the file" }
        val n = size.toInt()
        // what does not fit in the page goes on in a chain of overflow pages
        val most = usable - 35
        val least = (usable - 12) * 32 / 255 - 23
        val here = if (n <= most) n else (least + (n - least) % (usable - 4)).let { if (it <= most) it else least }
        val data = ByteArray(n)
        System.arraycopy(f, pos, data, 0, here)
        var got = here
        var next = if (here < n) b.getInt(pos + here) else 0
        while (got < n) {
            check(next in 1..(f.size / page)) { "overflow page $next" }
            val p = (next - 1) * page
            val k = minOf(usable - 4, n - got)
            System.arraycopy(f, p + 4, data, got, k)
            got += k
            next = b.getInt(p)
        }
        return row to record(data)
    }

    private fun record(d: ByteArray): List<Any?> {
        val bb = ByteBuffer.wrap(d)
        pos = 0
        val head = varint(d).toInt()
        val types = ArrayList<Long>()
        while (pos < head) types += varint(d)
        var o = head
        fun int(n: Int): Long { var v = d[o].toLong(); for (i in 1 until n) v = (v shl 8) or (d[o + i].toLong() and 255); o += n; return v }
        return types.map { t ->
            when {
                t == 0L -> null
                t in 1..4 -> int(t.toInt())
                t == 5L -> int(6)
                t == 6L -> int(8)
                t == 7L -> bb.getDouble(o).also { o += 8 }
                t == 8L -> 0L
                t == 9L -> 1L
                t >= 12 -> {
                    val n = ((t - 12) / 2).toInt()
                    check(n >= 0 && n <= d.size - o)
                    val a = d.copyOfRange(o, o + n)
                    o += n
                    if (t % 2 == 0L) a else String(a, Charsets.UTF_8)
                }
                else -> error("type $t")
            }
        }
    }
}
