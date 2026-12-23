package pzopt.launcher

/** MODS: what is switched on for new games or for a save, and for a worktree adding, updating and removing its copies. */
class ModPages(private val s: Screen, private val model: Model) {
    private val mods get() = model.mods
    private var saveOf: String? = null       // the list the section changes: a save's folder; null = new games
    val root: Page = list("Mods", { model.modLists().firstOrNull { it.save?.dir?.path == saveOf && saveOf != null } ?: model.modLists()[0] }, true)

    /** The mods of one save, opened from SAVES. */
    fun page(of: SaveSource): Page = list("Mods", { model.modLists().firstOrNull { it.save?.dir?.path == of.save?.dir?.path } ?: model.modLists()[0] }, false)

    private var lacksIn: List<ModFolder>? = null
    private val lacks = HashMap<String, List<String>>()
    private fun lacks(m: ModFolder, all: List<ModFolder>): List<String> {
        if (all !== lacksIn) { lacksIn = all; lacks.clear() }
        return lacks.getOrPut(m.id) { mods.lacks(m, all) }
    }

    private fun problem(): String? = model.worktree?.let { mods.problem(it) }

    private fun list(title: String, target: () -> Model.ModList, whole: Boolean): Page =
        Page(title, { if (model.modSource() == null) "no game folder" else "no mod is called that" }, finds = true, hint = "type a mod's name") {
            val out = ArrayList<Row>()
            val src = model.modSource() ?: return@Page out
            val tree = model.worktree
            val all = model.worktrees.mods(src)
            val to = target()
            val on = mods.read(to.file)
            val onSet = on.mapTo(HashSet()) { it.lowercase() }
            val job = model.worktrees.job
            val stop = problem()
            val finding = query.isNotBlank()
            if (job != null) out += trees(job)
            val want = if (all == null || finding) emptyList() else mods.missed(model.zomboidDir).filter { i -> all.none { it.id.equals(i, true) } }
            if (want.isNotEmpty()) {
                val lib = if (tree != null) model.modLibrary() else null
                val got = lib?.filter { m -> want.any { it.equals(m.id, true) } }.orEmpty()
                out += Row("missed", if (got.isNotEmpty()) "Add what the last game missed" else "Find what the last game missed", desc = { "a server or a save asked for ${some(want)}" }, loud = true,
                    enter = { if (got.isNotEmpty()) model.addMods(got, lib!!, all!!, null) else model.findInWorkshop(want[0]) })
            }
            if (whole && !finding) {
                out += Row("list", "Mod list", desc = { if (to.save == null) "what new games start with. each save has its own" else "this save only. without a mod it loses what that added" },
                    value = { (to.save?.name ?: "New games").uppercase() }, page = { lists() })
                if (tree != null) out += Row("add", "Add mods", desc = { stop?.lowercase() ?: "copies from this pc. a server's mods must be here to join it, on or off" }, off = stop != null, page = { add(to) })
                else out += Row("shop", "Open the Workshop", desc = { "subscribe there. a server's mods come through steam by themselves" }, enter = { model.openUrl("steam://url/SteamWorkshopPage/108600") })
            }
            val newer = if (tree != null && all != null) model.modLibrary()?.let { mods.newer(tree, all, it) } ?: emptyMap() else emptyMap()
            if (newer.isNotEmpty() && !finding) out += Row("newer", "Update ${s.count(newer.size, "mod")}", desc = { stop?.lowercase() ?: "this pc has newer ones of ${some(newer.values.map { it.name })}" }, off = stop != null, enter = { model.updateMods(newer.values.toList()) })
            if (all == null) { out += Row("wait", "Reading the mods", off = true); return@Page out }
            val gone = on.filter { i -> all.none { it.id.equals(i, true) } }
            if (!finding) for (i in gone) out += Row("gone$i", i, desc = { "on, but not here. enter looks for it in the workshop" }, value = { "MISSING" }, enter = { model.findInWorkshop(i) })
            for (m in mods.search(all, query).sortedWith(compareBy({ it.id.lowercase() !in onSet }, { it.name.lowercase() }))) {
                val isOn = m.id.lowercase() in onSet
                val lacks = lacks(m, all)
                out += Row(m.dir.path, m.name, desc = {
                    when {
                        lacks.isNotEmpty() -> "needs ${some(lacks)}, which is not here"
                        m.id.lowercase() in newer -> "a newer one is on this pc"
                        else -> listOfNotNull(m.version, when {
                            m.item != null && tree != null -> "from the workshop, only with steam"
                            m.item != null -> "from the workshop"
                            tree != null -> "a copy of its own"
                            else -> "from the mods folder"
                        }, m.about.ifEmpty { null }).joinToString(", ")
                    }
                }, loud = lacks.isNotEmpty(), choice = { s.onOff(isOn) { model.switchMod(to, all, m, it) } }, page = { mod(m, target) })
            }
            out
        }

    private fun lists(): Page = Page("Mod list", start = saveOf ?: "new") {
        model.modLists().map { l ->
            Row(l.save?.dir?.path ?: "new", l.save?.name ?: "New games", desc = { l.save?.let { "${it.mode.lowercase()}, played ${s.day(it.lastPlayed)}" } ?: "what a new game starts with. hosting has a list of its own, in the game" },
                value = { "${mods.read(l.file).size} ON" }, enter = { saveOf = l.save?.dir?.path; s.bar.back() })
        }
    }

    private fun mod(m: ModFolder, target: () -> Model.ModList): Page = Page(m.name, body = {
        val all = model.modSource()?.let { model.worktrees.mods(it) }.orEmpty()
        listOf(Line("ID", true), Line(m.id + (m.version?.let { ", version $it" } ?: ""))) +
            (if (m.requires.isEmpty()) emptyList() else listOf(Line("NEEDS", true), Line(m.requires.joinToString(", ") { r -> all.firstOrNull { it.id.equals(r, true) }?.name ?: "$r (not here)" }))) +
            (if (m.about.isEmpty()) emptyList() else listOf(Line("ABOUT", true), Line(m.about)))
    }) {
        val out = ArrayList<Row>()
        val tree = model.worktree
        val all = model.modSource()?.let { model.worktrees.mods(it) }
        val to = target()
        val stop = problem()
        val isOn = mods.read(to.file).any { it.equals(m.id, true) }
        out += Row("on", "On", desc = { "for ${to.save?.name ?: "new games"}, with what it needs" }, choice = { s.onOff(isOn) { v -> all?.let { model.switchMod(to, it, m, v) } } })
        val from = if (tree != null && all != null) model.modLibrary()?.let { mods.newer(tree, all, it)[m.id.lowercase()] } else null
        if (from != null) out += Row("update", "Update", desc = { stop?.lowercase() ?: "copies the newer one of this pc" }, off = stop != null, enter = { model.updateMods(listOf(from)); s.bar.back() })
        val item = m.item ?: tree?.let { Mods.origins(it).getProperty(m.dir.name) }
        if (item != null) out += Row("page", "Workshop page", desc = { "what its author says about it" }, enter = { model.openUrl("https://steamcommunity.com/sharedfiles/filedetails/?id=${item.filter(Char::isDigit)}") })
        out += Row("show", "Show its folder", desc = { Model.home(m.dir) }, enter = { model.reveal(m.dir) })
        if (tree != null && m.item == null) out += Row("remove", "Remove", desc = { stop?.lowercase() ?: "saves that use it lose what it added" }, off = stop != null,
            warn = "press enter or click again to remove it", enter = { model.removeMod(m); s.bar.back() })
        out
    }

    /** The mods of this PC that the worktree lacks: Enter picks, the first row copies the picked ones. */
    private fun add(to: Model.ModList): Page {
        model.worktrees.forgetMods()
        val picked = LinkedHashSet<String>()
        var turnOn = true
        return Page("Add mods", { "not on this pc: subscribe to it, then add it here" }, finds = true, hint = "a name, or a server's Mods= or WorkshopItems= line") {
            val src = model.modSource()
            val have = src?.let { model.worktrees.mods(it) }
            val lib = model.modLibrary()
            if (have == null || lib == null) return@Page listOf(Row("wait", "Reading the mods", off = true))
            val ids = have.filter { it.item == null }.mapTo(HashSet()) { it.id.lowercase() }
            val free = lib.filter { it.id.lowercase() !in ids }.sortedBy { it.name.lowercase() }
            val shown = mods.search(free, query)
            val picks = free.filter { it.dir.path in picked }
            val out = ArrayList<Row>()
            val (all, missing) = mods.closure(picks, lib, have)
            out += Row("go", if (picks.isEmpty()) "Pick mods to copy" else "Copy ${s.count(all.size, "mod")}", desc = {
                when {
                    missing.isNotEmpty() -> "needed but not on this pc: ${some(missing)}"
                    picks.isEmpty() -> "copies: they stay as they are until you update them"
                    else -> (if (all.size > picks.size) "${all.size - picks.size} more that these need come along. " else "") + (model.worktrees.size(all.map { it.dir })?.let { "${Model.mb(it)}, less where the disk shares files" } ?: "")
                }
            }, loud = missing.isNotEmpty(), off = picks.isEmpty(), enter = { model.addMods(picks, lib, have, if (turnOn) to else null); s.bar.back() })
            out += Row("turn", "Switch them on", desc = { "for ${to.save?.name ?: "new games"}. to join a server, off is enough" }, choice = { s.onOff(turnOn) { turnOn = it } })
            val absent = mods.absent(query, have, lib)
            if (shown.size > 1) { val every = shown.all { it.dir.path in picked }
                out += Row("all", if (query.isBlank()) "All of them" else "All that were found", desc = { s.count(shown.size, "mod") }, choice = { s.onOff(every) { v -> shown.forEach { if (v) picked += it.dir.path else picked -= it.dir.path } } }) }
            for (i in absent) out += Row("absent$i", i, desc = { "not on this pc: subscribe to it, then add it here" }, value = { "FIND" }, enter = {
                if (i.all(Char::isDigit)) model.openUrl("https://steamcommunity.com/sharedfiles/filedetails/?id=$i") else model.findInWorkshop(i) })
            for (m in shown) out += Row(m.dir.path, m.name, desc = { listOfNotNull(m.version, m.about.ifEmpty { null }).joinToString(", ").ifEmpty { m.id } },
                choice = { Choice(listOf("LEAVE", "COPY"), if (m.dir.path in picked) 1 else 0) { if (it == 1) picked += m.dir.path else picked -= m.dir.path } })
            out
        }
    }

    private fun some(l: List<String>) = l.take(3).joinToString(", ") + if (l.size > 3) " and ${l.size - 3} more" else ""

    companion object {
        /** What is being copied or removed right now; Enter twice stops it. */
        fun trees(j: Job): Row {
            val deleting = j.verb == "DELETING"
            return Row("job", "${j.verb.lowercase().replaceFirstChar { it.uppercase() }} ${j.name}", desc = { if (deleting) "${j.done.get()} files" else if (j.cancelled) "stopping" else "${(j.fraction * 100).toInt()} %, ${j.stage}" }, loud = true,
                progress = if (deleting) null else ({ j.fraction }), off = deleting, warn = "press enter or click again to stop it", enter = { j.cancelled = true })
        }
    }
}
