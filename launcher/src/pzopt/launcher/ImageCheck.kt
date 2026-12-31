package pzopt.launcher

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.util.BitSet

/**
 * Looks into a finished image for VarHandle calls the builder left unresolved.
 *
 * GraalVM 25.0.3's native-image sometimes (2 to 3 of 30 images) reads the JDK's shared tables of VarHandle methods before they are filled.
 * Then every handle of one kind goes through MethodHandle.linkToStatic, with an allocation a call: the game ran at 137 instead of 200 fps.
 * native/slim/pzfix/VarForms.java fills the tables first; this is the look afterwards whether it helped.
 *
 * How: the code of such a call loads the address of a java.lang.invoke.MemberName from the image heap, and beside it that of the handle.
 * The heap says which class the handle is for. Needs no symbols. Linux on x86-64 only (ELF, heap base in r14); elsewhere [hits] is null.
 */
object ImageCheck {
    /** Unresolved in every image, and how many places at most: BrGrid (while pictures are loaded), HdrLight. */
    private val KNOWN = mapOf("zombie.core.utils.BooleanGrid" to Int.MAX_VALUE, "zombie.iso.LightingJNI\$JNILighting" to 2)
    private val GAME = Regex("""(zombie|pzopt|org\.lwjglx|se\.krka|astar|fmod)\..*""")

    /** Classes of the game whose handles are unresolved, with the number of places; empty = good, null = this file cannot be checked. */
    fun hits(exe: File): Map<String, Int>? = try { RandomAccessFile(exe, "r").use { look(it) } } catch (e: Exception) { null }

    private class Heap(val b: ByteBuffer) {
        val size = b.capacity(); var base = 0L; var header = 8
        val hubAt get() = if (header == 8) 0 else 4
        fun u32(o: Long): Long = if (o < 0 || o > size - 4) 0 else b.getInt(o.toInt()).toLong() and 0xffffffffL
        fun ref(o: Long): Long = u32(o).let { if (it == 0L) -1 else it * 8 - base }
        fun hub(o: Long): Long = (u32(o + hubAt) shr 5) * 8 - base
        /** The text of the String at [o], if there is one. */
        fun text(o: Long): String? {
            if (o < 0 || o >= size - 32) return null
            for (k in 4L until 24L step 4) {
                val a = ref(o + k)
                if (a < 0 || a >= size - 16) continue
                val n = u32(a + header - 4).toInt()
                if (n in 3..399 && a + header + n <= size) { val s = ByteArray(n) { b.get((a + header + it).toInt()) }; if (s.all { it in 32..126 }) return String(s, Charsets.US_ASCII) }
            }
            return null
        }
        /** Where the 32-bit words are that point at the object at [o]. */
        fun refs(o: Long): List<Long> { val w = ((o + base) / 8).toInt(); val l = ArrayList<Long>(); var i = 0; while (i <= size - 4) { if (b.getInt(i) == w) l += i.toLong(); i += 4 }; return l }
    }

    private fun look(f: RandomAccessFile): Map<String, Int>? {
        // read, not mapped: Windows renames no folder with a mapped file in it, and a mapping stays until Java collects it (the image's folder is renamed next)
        if (f.length() < 64) return null
        val h = ByteBuffer.wrap(ByteArray(64).also(f::readFully)).order(ByteOrder.LITTLE_ENDIAN)
        if (h.getInt(0) != 0x464c457f || h.getShort(18).toInt() != 62) return null
        val n = h.getShort(60).toInt()
        val t = f.channel.map(FileChannel.MapMode.READ_ONLY, h.getLong(40), 64L * n).order(ByteOrder.LITTLE_ENDIAN)
        fun part(name: String): ByteBuffer? {
            val names = t.getLong(64 * h.getShort(62) + 24)
            for (i in 0 until n) { val s = ByteArray(name.length + 1); f.seek(names + t.getInt(64 * i)); if (f.read(s) == s.size && String(s, Charsets.ISO_8859_1) == name + "\u0000") return f.channel.map(FileChannel.MapMode.READ_ONLY, t.getLong(64 * i + 24), t.getLong(64 * i + 32)).order(ByteOrder.LITTLE_ENDIAN) }
            return null
        }
        val heap = Heap(part(".svm_heap") ?: return null); val code = part(".text") ?: return null; val b = heap.b

        // class names in the heap: the byte arrays, by which the heap base and the header's size are found
        val want = "java.lang.invoke.MemberName"; val texts = ArrayList<Int>(); val mine = ArrayList<Int>(); val seen = BitSet()
        var i = 0
        while (i < heap.size - 40) {
            if (i % 4 == 0) { val w = b.getInt(i); if (w in 1..0x3ffffff) seen.set(w) }
            if (b.get(i) == 'j'.code.toByte() && b.get(i + 1) == 'a'.code.toByte() && b.get(i + 2) == 'v'.code.toByte() && b.get(i + 3) == 'a'.code.toByte() && b.get(i + 4) == '.'.code.toByte() && i >= 16) {
                val len = b.getInt(i - 4)
                if (len in 12..60 && i + len < heap.size && (5 until len).all { val c = b.get(i + it).toInt().toChar(); c.isLetterOrDigit() || c == '.' || c == '$' || c == '_' }) {
                    texts += i; if (len == want.length && want.indices.all { b.get(i + it).toInt() == want[it].code }) mine += i
                }
            }
            i++
        }
        val some = texts.filterIndexed { k, _ -> k % maxOf(1, texts.size / 300) == 0 }
        if (some.size < 100) return null
        var best = 0
        for (header in intArrayOf(8, 12)) for (k in 0 until 0x5000) {
            val at = k * 0x1000L; if ((some[0] - header) % 8 != 0) break
            val c = some.count { seen.get(((it - header + at) / 8).toInt()) }
            if (c > best) { best = c; heap.base = at; heap.header = header }
        }
        if (best < some.size * 0.95) return null

        // the class object of MemberName, and where a class object keeps its name
        var member = -1L; var nameAt = 0L
        search@ for (a in mine) for (r in heap.refs(a.toLong() - heap.header)) for (k in 4L until 24L step 4) for (q in heap.refs(r - k).takeIf { (r - k + heap.base) % 8 == 0L } ?: continue) for (off in 8L until 0x100L step 4) {
            val o = q - off
            if (o >= 0 && (o + heap.base) % 8 == 0L && heap.text(heap.ref(heap.hub(o) + off)) == "java.lang.Class") { member = o; nameAt = off; break@search }
        }
        if (member < 0) return null
        val names = HashMap<Long, String?>()
        fun name(hub: Long) = names.getOrPut(hub) { if (hub in 0 until heap.size - 0x100L) heap.text(heap.ref(hub + nameAt)) else null }

        // lea reg, [r14 + disp32] of a MemberName; the handle is loaded a few instructions beside it
        val hits = java.util.TreeMap<String, Int>(); val last = ArrayDeque<Pair<Int, Long>>(); val open = ArrayList<Pair<Int, ArrayList<Pair<Int, Long>>>>()
        fun handle(at: Int, near: List<Pair<Int, Long>>) {
            val o = near.filter { kotlin.math.abs(it.first - at) < 96 }.firstOrNull { name(heap.hub(it.second)).orEmpty().contains("VarHandle") }?.second ?: return
            val of = (8L until 64L step 4).firstNotNullOfOrNull { k -> name(heap.ref(o + k))?.takeIf { '.' in it } } ?: return
            val c = of.trimStart('[').removePrefix("L")
            if (GAME.matches(c)) hits.merge(c, 1, Int::plus)
        }
        var p = 0; val end = code.capacity() - 8
        while (p < end) {
            val rex = code.get(p).toInt() and 0xff
            if ((rex == 0x49 || rex == 0x4d) && code.get(p + 1).toInt() and 0xff == 0x8d && code.get(p + 2).toInt() and 0xc7 == 0x86) {
                val o = (code.getInt(p + 3).toLong()) - heap.base
                if (o >= 0 && o < heap.size - 64 && o % 8 == 0L) {
                    while (open.isNotEmpty() && p - open[0].first >= 96) handle(open[0].first, open.removeAt(0).second)
                    if (heap.hub(o) == member) open += p to ArrayList(last.reversed()) else for (x in open) x.second += p to o
                    last.addLast(p to o); if (last.size > 6) last.removeFirst()
                }
            }
            p++
        }
        for (x in open) handle(x.first, x.second)
        return hits.filter { (c, k) -> k > (KNOWN[c] ?: 0) }
    }
}
