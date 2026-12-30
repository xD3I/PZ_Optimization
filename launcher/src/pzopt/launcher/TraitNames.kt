package pzopt.launcher

import java.io.File

/** Extra display names for the last save. Run on the Home worker, only for IDs absent from the game's own tables. */
internal object TraitNames {
    private val fallback by lazy { Language.catalogue("traits-zh-CN").mapKeys { it.key.lowercase() } }
    private val definition = Regex("""\bcharacter_(trait|profession)_definition\s+([^\s{}]+)\s*\{([^{}]*)}""", RegexOption.IGNORE_CASE)
    private val uiName = Regex("""\bUIName\s*=\s*"?([\w.:-]+)""", RegexOption.IGNORE_CASE)
    private val comments = Regex("""(?s)/\*.*?\*/|//[^\r\n]*|--[^\r\n]*""")

    fun resolve(model: Model, save: File, job: String, traits: List<String>): Map<String, String> {
        if (!Language.chinese || (job.isBlank() && traits.isEmpty())) return emptyMap()
        val src = model.modSource()
        val list = File(save, "mods.txt")
        val active = if (src != null && Sandbox.inside(list, src.zomboid)) model.mods.read(list) else emptyList()
        return names(model.worktrees, src, active, job, traits)
    }

    internal fun names(wts: Worktrees, src: Source?, active: List<String>, job: String, traits: List<String>): Map<String, String> {
        if (!Language.chinese) return emptyMap()
        val wanted = (traits + job).filter { it.isNotBlank() && it.length <= 256 }.distinct()
        if (wanted.isEmpty()) return emptyMap()
        val localized = if (src == null || active.isEmpty()) emptyMap() else runCatching {
            read(activeRoots(wts, src, active), job.lowercase(), traits.mapTo(HashSet()) { it.lowercase() })
        }.getOrDefault(emptyMap())
        // Saves lowercase the namespace. Never guess a translation from the part after the colon.
        return wanted.mapNotNull { id ->
            val key = id.lowercase()
            val value = localized[key] ?: if (id in traits) fallback[key] else null
            value?.let { id to it }
        }.toMap()
    }

    /** Keep the save's load order. Local projects and local mods take precedence over Steam copies of the same ID. */
    private fun activeRoots(wts: Worktrees, src: Source, active: List<String>): List<File> {
        val byId = wts.scanMods(src).associateByTo(HashMap()) { it.id.lowercase() }
        if (src.worktree == null) {
            fun local(parent: File) {
                for (dir in parent.listFiles().orEmpty()) if (dir.isDirectory)
                    wts.modFolder(dir, null, src.build)?.let { byId[it.id.lowercase()] = it }
            }
            local(File(src.zomboid, "mods"))
            for (project in File(src.zomboid, "Workshop").listFiles().orEmpty())
                if (project.isDirectory) local(File(project, "Contents/mods"))
        }
        return active.mapNotNull { raw ->
            val id = wts.bareId(raw).lowercase()
            byId[id] ?: byId[id.substringAfter('/')]?.takeIf { it.item != null && it.item == id.substringBefore('/') }
        }.distinctBy { it.dir }.flatMap { mod ->
            if (src.worktree != null && mod.item == null && !Sandbox.inside(mod.dir, src.zomboid)) return@flatMap emptyList()
            val info = wts.selectedModInfo(mod.dir, src.build) ?: return@flatMap emptyList()
            val roots = if (src.build41) listOf(mod.dir) else listOf(File(mod.dir, "common"), info.parentFile)
            roots.distinct().filter { it.isDirectory && Sandbox.inside(it, mod.dir) }
        }
    }

    /** Definitions and language packs may be in separate mods. Read plain text only, never execute Lua. */
    private fun read(roots: List<File>, job: String, traits: Set<String>): Map<String, String> {
        val keys = HashMap<String, String>()
        val remaining = traits.toMutableSet()
        if (job.isNotBlank()) remaining.add(job)
        // Most mods put character definitions in generated/characters or a named traits file.
        // Check the other scripts only if some IDs are still missing, e.g. a combined scripts.txt.
        val other = ArrayList<Pair<File, File>>()
        fun scan(file: File, root: File) {
            val text = text(file, root, 2 shl 20) ?: return
            if (!text.contains("_definition", ignoreCase = true)) return
            for (match in definition.findAll(comments.replace(text, ""))) {
                val id = match.groupValues[2].lowercase()
                if (id !in remaining) continue
                val trait = match.groupValues[1].equals("trait", true)
                if ((trait && id !in traits) || (!trait && id != job)) continue
                val key = uiName.find(match.groupValues[3])?.groupValues?.get(1) ?: continue
                keys[id] = key
                remaining.remove(id)
            }
        }
        for (root in roots.asReversed()) {
            if (remaining.isEmpty()) break
            val scripts = File(root, "media/scripts")
            if (!scripts.isDirectory) continue
            val files = scripts.walkTopDown().maxDepth(6).onEnter { Sandbox.inside(it, root) }
            for (file in files) {
                if (!file.extension.equals("txt", true)) continue
                val name = file.name.lowercase()
                if ("trait" in name || "profession" in name || file.parentFile.name.equals("characters", true)) scan(file, root)
                else other += file to root
            }
        }
        for ((file, root) in other) {
            if (remaining.isEmpty()) break
            scan(file, root)
        }
        if (keys.isEmpty()) return emptyMap()
        val labels = HashMap<String, String>()
        val patterns = keys.values.distinct().associateWith { key ->
            Regex("""(?<![\w.:-])${Regex.escape(key)}"?\s*[:=]\s*("(?:[^"\\\r\n]|\\.){1,512}+")""")
        }
        for (root in roots.asReversed()) {
            if (labels.size == patterns.size) break
            val folder = File(root, "media/lua/shared/Translate/CN")
            for (name in listOf("UI.json", "UI_CN.txt")) {
                val input = text(File(folder, name), root, 16 shl 20) ?: continue
                for ((key, pattern) in patterns) {
                    if (key in labels) continue
                    val start = input.indexOf(key)
                    if (start == -1) continue
                    val raw = pattern.find(input, start)?.groupValues?.get(1) ?: continue
                    val label = runCatching { Json.parse(raw) as? String }.getOrNull()?.trim() ?: continue
                    if (label.length in 1..160 && label.none { it.isISOControl() } && label.any { it in '\u3400'..'\u9fff' })
                        labels[key] = label
                }
            }
        }
        return keys.mapNotNull { (id, key) -> labels[key]?.let { id to it } }.toMap()
    }

    private fun text(file: File, root: File, limit: Int): String? = runCatching {
        if (!Sandbox.plainFile(file) || !Sandbox.inside(file, root) || file.length() !in 1..limit.toLong()) null
        else file.readText().removePrefix("\uFEFF")
    }.getOrNull()
}
