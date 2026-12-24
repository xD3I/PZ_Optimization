package pzopt.launcher

import java.security.MessageDigest
import java.util.HexFormat
import java.util.Locale

/** Select once at startup, before making the model and starting the menu worker. */
object Language {
    fun isSimplified(locale: Locale) = locale.language == "zh" && (locale.script == "Hans" ||
        (locale.script.isEmpty() && locale.country in setOf("", "CN", "SG")))

    var chinese = isSimplified(System.getProperty("pzopt.launcher.lang")?.let(Locale::forLanguageTag)
        ?: Locale.getDefault(Locale.Category.DISPLAY))
        private set
    val tag: String get() = if (chinese) "zh-CN" else "en"

    fun select(tag: String) {
        require(tag.equals("en", true) || tag.equals("zh-CN", true)) { "--lang en | zh-CN" }
        chinese = isSimplified(Locale.forLanguageTag(tag))
    }

    // Input fields edit one UTF-16 unit at a time. Keep controls and surrogate halves out.
    fun accepts(cp: Int) = cp in 32..126 || cp in 0x3000..0x303f || cp in 0x3400..0x9fff ||
        cp in 0xf900..0xfaff || cp in 0xff01..0xff5e || cp in 0x2010..0x2027 || cp == 0xb7

    internal fun catalogue(name: String): Map<String, String> {
        val input = javaClass.getResourceAsStream("/i18n/$name.tsv") ?: return emptyMap()
        fun decode(s: String) = s.replace("\\n", "\n").replace("\\s", " ")
        return input.bufferedReader(Charsets.UTF_8).useLines { lines ->
            lines.filter { '\t' in it }.associate { decode(it.substringBefore('\t')) to decode(it.substringAfter('\t')) }
        }
    }

    private val releases by lazy { catalogue("releases-zh-CN") }

    // A release can be edited after publication. Only show a summary of the exact notes it was written for.
    internal fun release(tag: String, notes: String): String? {
        if (!chinese) return null
        val digest = MessageDigest.getInstance("SHA-256").digest(notes.toByteArray(Charsets.UTF_8))
        return releases["$tag|${HexFormat.of().formatHex(digest)}"]
    }

    private val labels by lazy { catalogue("zh-CN") }
    private val slot = Regex("\\{([0-9]+)}")

    internal fun format(english: String, args: Array<out Any?>, localize: Boolean = chinese): String {
        val label = if (localize) labels[english] ?: english else english
        if (args.isEmpty()) return label
        // Replace once. A path or player name containing braces is literal data.
        return slot.replace(label) { args[it.groupValues[1].toInt()].toString() }
    }
}

fun tr(english: String, vararg args: Any?) = Language.format(english, args)
