package pzopt.launcher

import se.krka.kahlua.j2se.J2SEPlatform
import se.krka.kahlua.vm.KahluaTable
import java.text.Normalizer

/** Supplements the installed menu's English search. Hits are the original Lua rows, including their actions. */
internal class MenuSearch(private val platform: J2SEPlatform) {
    private data class Doc(val row: KahluaTable, val key: String, val english: String, val title: String,
                           val aliases: String, val section: String, val detail: String, val effects: String) {
        fun weight(term: String): Double = when {
            title == term -> 160.0
            term in title -> (if (title.startsWith(term)) 108.0 else 92.0) + 16.0 / (1 + title.length - term.length)
            " $term " in aliases -> 84.0
            term in aliases -> 72.0
            term in section -> 34.0
            term in detail -> 18.0
            term in effects -> 9.0
            else -> 0.0
        }
    }

    private val tokens = Regex("[\\p{IsHan}]+|[A-Za-z0-9]+")
    private val aliases = Language.catalogue("aliases-zh-CN")
    private var source: KahluaTable? = null
    private var docs = emptyList<Doc>()
    private var original = ""
    private var words = emptyList<String>()
    private var latin = ""

    private fun compact(s: String) = tokens.findAll(s).joinToString("") { it.value }.lowercase()
    private fun KahluaTable.string(key: String) = rawget(key) as? String ?: ""
    private fun KahluaTable.texts(key: String): List<String> {
        val it = (rawget(key) as? KahluaTable)?.iterator() ?: return emptyList()
        return buildList { while (it.advance()) (it.value as? String)?.let(::add) }
    }

    private fun document(row: KahluaTable): Doc? {
        val e = row.rawget("entry") as? KahluaTable ?: return null
        val key = row.string("key")
        val name = e.string("label")
        val path = row.string("where").split(" / ").map { MenuText.label(it) }
        val detail = listOf(MenuText.tip(e.string("tip"), key)) +
            (e.texts("note") + e.texts("choices")).map { MenuText.choice(it, key) }
        return Doc(row, key.lowercase(), name.lowercase(), compact(MenuText.label(name, key)),
            " ${aliases[name].orEmpty().lowercase()} ", path.joinToString("\n"), detail.joinToString("\n"),
            e.texts("why").joinToString("\n") { MenuText.effect(it, key) })
    }

    /** Return the part for the game's own fuzzy search, without feeding it Chinese punctuation. */
    fun query(input: String): String {
        original = Normalizer.normalize(input.trim(), Normalizer.Form.NFKC).lowercase()
        val (han, other) = tokens.findAll(original).map { it.value }.partition { it.first().code >= 0x3400 }
        words = han
        latin = other.joinToString("")
        return if (han.isEmpty()) original else other.joinToString(" ")
    }

    fun matches(rows: KahluaTable, native: KahluaTable?): KahluaTable {
        if (source !== rows) {
            docs = (1..rows.len()).mapNotNull { (rows.rawget(it) as? KahluaTable)?.let(::document) }
            source = rows
        }
        if (docs.size != rows.len()) return native ?: platform.newTable()
        val result = platform.newTable()
        val title = if (words.isEmpty()) null else compact(original)
        for (d in docs) {
            val en = native?.rawget(d.row) as? Double
            val exact = original == d.key || original == d.english || title == d.title
            if (exact) { result.rawset(d.row, 10000.0); continue }
            if (words.isEmpty()) {
                if (en != null) result.rawset(d.row, en)
                continue
            }
            if (en == null && latin.isNotEmpty() && latin !in d.title && latin !in d.aliases) continue
            var score = en ?: 0.0
            for (word in words) {
                val weight = d.weight(word)
                if (weight == 0.0) { score = 0.0; break }
                score += weight
            }
            if (score > 0) result.rawset(d.row, score)
        }
        return result
    }
}
