package pzopt.launcher

/** Match only the bundled install.ps1 / install.sh messages. Paths, commands and third-party diagnostics are data. */
object InstallerText {
    private const val PREFIX = "installer|"

    // The English side of each template lists its arguments in capture order. All other characters are literal.
    private val templates by lazy {
        val slot = Regex("\\{[0-9]+}")
        Language.catalogue("zh-CN").keys.filter { it.startsWith(PREFIX) }.map { key ->
            val parts = slot.split(key.removePrefix(PREFIX))
            key to Regex(parts.joinToString("(.+?)") { Regex.escape(it) })
        }
    }

    fun display(raw: String): String {
        if (!Language.chinese || raw.isEmpty()) return raw
        val error = raw.startsWith("error:")
        val body = if (error) raw.removePrefix("error:").trim() else raw
        for ((key, pattern) in templates) {
            val match = pattern.matchEntire(body) ?: continue
            val translated = tr(key, *match.groupValues.drop(1).toTypedArray())
            return if (error) tr("error: {0}", translated) else translated
        }
        return raw
    }
}
