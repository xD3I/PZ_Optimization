package pzopt.launcher

private typealias Fields = MutableMap<String, Any?>

/** Translate only the display fields of a detached reply. Never the source Lua, settings, keys, or preset files.
 *  Match the wording actually installed, so a new explanation falls back to English until it has a translation. */
internal object MenuText {
    private val labels = Language.catalogue("menu-zh-CN")
    private val tips by lazy { Language.catalogue("tips-zh-CN") }
    private val effects by lazy { Language.catalogue("effects-zh-CN") }
    private val choices by lazy { Language.catalogue("choices-zh-CN") }
    // Group cards contain only "label: value" lines. Remember the matching setting keys from
    // this worker's menu, including rows hidden after a group is folded.
    private val settingKeys = mutableMapOf<String, String>()

    private fun Map<String, String>.lookup(s: String, key: String) = if (key.isEmpty()) get(s) else get("$key|$s") ?: get(s)
    fun label(s: String, key: String = "") = labels.lookup(s, key) ?: s
    fun tip(s: String, key: String) = tips.lookup(s, key) ?: s
    fun effect(s: String, key: String) = effects.lookup(s, key) ?: s
    fun choice(s: String, key: String) = choices.lookup(s, key) ?: labels[s] ?: s

    private fun path(s: String) = s.split(" / ").joinToString(" → ") { label(it) }
    private fun value(s: String, key: String): String {
        if (!s.endsWith(')') || " (" !in s) return choice(s, key)
        return tr("{0} ({1})", choice(s.substringBefore(" ("), key), choice(s.substringAfter(" (").dropLast(1), key))
    }

    private val group = Regex("(\\d+) settings?(?:, (\\d+) changed from the defaults)?\\. A click on the heading .*?opens it\\.")
    private val pin = Regex("Pinned by (.+), which wins: change it there\\.")
    private val scope = Regex("Matches in (.+)\\. Go to section .+")
    private const val DISABLED = " is off: the value picked here is the one its switch turns on to."

    private fun line(s: String, key: String): String {
        labels.lookup(s, key)?.let { return it }
        if (s.startsWith("Next launch: ") && " / Default: " in s) {
            val next = s.removePrefix("Next launch: ").substringBefore(" / Default: ")
            return tr("Next launch: {0} / Default: {1}", value(next, key), value(s.substringAfter(" / Default: "), key))
        }
        if (s.startsWith("On the page ")) return tr("On the page {0}", path(s.removePrefix("On the page ")))
        if (s.endsWith(DISABLED)) return tr("{0} is off: the value picked here is the one its switch turns on to.", label(s.removeSuffix(DISABLED)))
        pin.matchEntire(s)?.let { return tr("Pinned by {0}, which wins: change it there.", it.groupValues[1]) }
        scope.matchEntire(s)?.let { return tr("Matches in {0}. Go to section opens it on its page.", path(it.groupValues[1])) }
        group.matchEntire(s)?.let {
            val (n, changed) = it.destructured
            return tr("{0} settings. Click the heading to fold or open it.", n) + if (changed.isEmpty()) "" else tr(" {0} changed from the defaults.", changed)
        }
        // A choice list on a leaf, or the labelled values of the settings in a group.
        val raw = s.removeSuffix(" (picked)")
        var i = if (key.isEmpty()) raw.lastIndexOf(": ") else -1
        while (i > 0) {
            val name = raw.substring(0, i)
            val scopeKey = settingKeys[name].orEmpty()
            val cn = labels.lookup(name, scopeKey)
            if (cn != null) return tr("{0}: {1}", cn, value(raw.substring(i + 2), scopeKey))
            i = raw.lastIndexOf(": ", i - 1)
        }
        val result = if (": " in raw) {
            val left = raw.substringBefore(": ")
            val right = raw.substringAfter(": ")
            val name = choice(left, key)
            val description = choice(right, key)
            if (left == name && right == description) raw else tr("{0}: {1}", name, description)
        } else choice(raw, key)
        return if (raw == s) result else tr("{0} (picked)", result)
    }

    private fun detail(s: String, key: String) = s.split("\n\n").joinToString("\n\n") { p ->
        tips.lookup(p, key) ?: labels.lookup(p, key) ?: p.lines().joinToString("\n") { line(it, key) }
    }

    // The menu shortens built-in preset descriptions to their first sentence. When several
    // builds share it, take the first matching catalogue variant for the installed setting keys.
    private val presetNotes by lazy { labels.filterKeys { it.startsWith("preset.") && '|' in it } }
    private fun presetNote(s: String, settings: Set<String>): String {
        for ((key, translation) in presetNotes) {
            if (key.substringAfter('|') == s && key.substringBefore('|').removePrefix("preset.") in settings) return translation
        }
        return caption(s)
    }

    private val count = Regex("(\\d+) settings?")
    private val changedCount = Regex("(\\d+)(?: settings?)?\\s+\\((\\d+) changed\\)")
    private val found = Regex("(.+), (\\d+) match(?:es)?")
    private val noHits = Regex("Nothing matches \"(.*)\"\\.")
    private val more = Regex("(\\d+) more: type more words to narrow it down\\.")
    private val changed = Regex("(\\d+) settings? changed from the defaults\\.")
    private fun caption(s: String, key: String = ""): String {
        count.matchEntire(s)?.let { return tr("{0} settings", it.groupValues[1]) }
        changedCount.matchEntire(s)?.let { return tr("{0} settings ({1} changed)", it.groupValues[1], it.groupValues[2]) }
        found.matchEntire(s)?.let { return tr("{0}, {1} matches", label(it.groupValues[1]), it.groupValues[2]) }
        noHits.matchEntire(s)?.let { return tr("Nothing matches \"{0}\".", it.groupValues[1]) }
        more.matchEntire(s)?.let { return tr("{0} more: type more words to narrow it down.", it.groupValues[1]) }
        changed.matchEntire(s)?.let { return tr("{0} settings changed from the defaults.", it.groupValues[1]) }
        return label(s, key)
    }

    private const val UNSAVED = " Your current settings are not saved as a preset: SAVE... beside the box keeps them first."
    private val apply = Regex("Apply \"(.*)\"\\? It changes many settings at once \\(saved now\\)\\.")
    private val load = Regex("Load the preset \"(.*)\"\\? Every setting it does not list goes back to the build's default \\(saved now\\)\\.")
    private val delete = Regex("Delete the saved preset \"(.*)\"\\? Your settings stay as they are\\.")
    private val replace = Regex("A preset named \"(.*)\" exists\\. Replace it with the current settings\\?")
    private val reset = Regex("Reset every setting of (.+) to the build's defaults\\?")
    private val restored = Regex("(.+): (\\d+) settings? back to the default\\.")
    private val saved = Regex("Saved the preset \"(.*)\": (.*) Pick it from Preset: to load it again\\.")
    private val applied = Regex("(.+): (\\d+) settings? changed(.*)")
    private val exported = Regex("Settings copied to the clipboard\\. (.*?) Also saved to (.+)\\.")
    private val different = Regex("(\\d+) settings? differs? from the build's defaults\\.")
    private val imported = Regex("(?:(.+: ))?(\\d+) settings? imported(?:, (\\d+) more back to the build's default)?\\. Saved; the Optimizations apply on the next launch\\.(.*)")
    private val moreNames = Regex(" and (\\d+) more\\.(?= Not |$)")

    private fun message(s: String): String {
        if (s.endsWith(UNSAVED)) return message(s.removeSuffix(UNSAVED)) + tr(UNSAVED)
        apply.matchEntire(s)?.let { return tr("Apply \"{0}\"? It changes many settings at once (saved now).", label(it.groupValues[1])) }
        load.matchEntire(s)?.let { return tr("Load the preset \"{0}\"? Every setting it does not list goes back to the build's default (saved now).", it.groupValues[1]) }
        delete.matchEntire(s)?.let { return tr("Delete the saved preset \"{0}\"? Your settings stay as they are.", it.groupValues[1]) }
        replace.matchEntire(s)?.let { return tr("A preset named \"{0}\" exists. Replace it with the current settings?", it.groupValues[1]) }
        reset.matchEntire(s)?.let { return tr("Reset every setting of {0} to the build's defaults?", label(it.groupValues[1])) }
        restored.matchEntire(s)?.let { return tr("{0}: {1} settings back to the default.", label(it.groupValues[1]), it.groupValues[2]) }
        saved.matchEntire(s)?.let { return tr("Saved the preset \"{0}\": {1} Pick it from Preset: to load it again.", it.groupValues[1], caption(it.groupValues[2])) }
        exported.matchEntire(s)?.let {
            val what = it.groupValues[1]
            val summary = different.matchEntire(what)?.let { m -> tr("{0} settings differ from the build's defaults.", m.groupValues[1]) } ?: label(what)
            return tr("Settings copied to the clipboard. {0} Also saved to {1}.", summary, it.groupValues[2])
        }
        // Loading a personal preset prefixes the import report with its literal name, which
        // can itself look like an application report ("Stock game: 1 setting changed").
        imported.matchEntire(s)?.let {
            val (name, n, back, notes) = it.destructured
            val extra = moreNames.replace(notes) { m -> tr(" and {0} more", m.groupValues[1]) + label(".") }
                .replace(" Pinned by pzopt.properties or -D here, left as they are: ", tr(" Pinned by pzopt.properties or -D here, left as they are: "))
                .replace(" Not a true / false value, set to the default: ", tr(" Not a true / false value, set to the default: "))
                .replace(" Not settings of this version, ignored: ", tr(" Not settings of this version, ignored: "))
            return name + tr("{0} settings imported", n) + (if (back.isEmpty()) "" else tr(", {0} more back to the build's default", back)) +
                tr(". Saved; the Optimizations apply on the next launch.") + extra
        }
        applied.matchEntire(s)?.let { return tr("{0}: {1} settings changed", label(it.groupValues[1]), it.groupValues[2]) + label(it.groupValues[3]) }
        return labels[s] ?: tr(s)
    }

    private fun Fields.edit(field: String, fn: (String) -> String) { (get(field) as? String)?.let { put(field, fn(it)) } }
    @Suppress("UNCHECKED_CAST")
    private fun rows(data: Any?, fn: (Fields) -> Unit) { (data as? List<*>)?.forEach { (it as? Fields)?.let(fn) } }

    /** The wire fields not named here are passed through byte for byte, including user-entered text. */
    @Suppress("UNCHECKED_CAST")
    fun translate(command: String, out: Fields, settings: Set<String> = emptySet()) {
        out.edit("ask", ::message)
        out.edit("message", ::message)
        (out["entry"] as? Fields)?.edit("title") { label(it) }
        val result = out["result"]
        if (command == "tabs") rows(result) { tab -> for (field in listOf("label", "short", "title", "note")) tab.edit(field) { label(it) } }
        val data = result as? Fields ?: return
        when (command) {
            "presets" -> {
                if (data["saved"] != true) data.edit("name") { label(it) }
                var personal = false
                rows(data["entries"]) { entry ->
                    if (entry["head"] == "Saved on this PC") personal = true
                    entry.edit("head") { label(it) }
                    entry.edit("note") { if (personal) caption(it) else presetNote(it, settings) }
                    if (!personal || entry["pick"] != true) entry.edit("label") { label(it) }
                    else if (entry["danger"] == true) entry.edit("label") { tr("Delete \"{0}\"", it.removePrefix("Delete \"").removeSuffix("\"")) }
                }
            }
            "page" -> {
                data.edit("head") { label(it) }
                rows(data["rows"]) { row ->
                    val key = row["key"] as? String ?: ""
                    row.edit("label") { name ->
                        if (key.isNotEmpty() && row["kind"] == "setting" && !(row["id"] as? String).orEmpty().startsWith("leaf:")) {
                            settingKeys.merge(name, key) { a, b -> if (a == b) a else "" }
                        }
                        caption(name, key)
                    }
                    row.edit("value") { choice(it, key) }
                    row.edit("count") { caption(it) }
                    rows(row["options"]) { o ->
                        o.edit("label") { choice(it, key) }
                        o.edit("note") { choice(it, key) }
                    }
                    rows(row["numbers"]) { it.edit("label") { s -> label(s) } }
                }
            }
            "detail" -> {
                val key = data["key"] as? String ?: ""
                data.edit("title") { caption(it, key) }
                data.edit("text") { detail(it, key) }
                data.edit("summary") { effect(it, key) }
                data.edit("released") { label(it) }
                data.edit("java") { if (it == "read by pzopt.Config only") label(it) else it }
                rows(data["why"]) { q ->
                    q.edit("axis") { label(it) }
                    q.edit("word") { label(it) }
                    q.edit("text") { effect(it, key) }
                }
            }
        }
    }
}
