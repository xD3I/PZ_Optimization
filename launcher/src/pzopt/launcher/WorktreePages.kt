package pzopt.launcher

import java.io.File

/** WORKTREES: games of their own, each with its version, mods, saves and settings. */
class WorktreePages(private val s: Screen, private val model: Model) {
    private val wts get() = model.worktrees

    val root = Page("Worktrees") {
        val out = ArrayList<Row>()
        wts.job?.let { out += ModPages.trees(it) }
        for (e in model.envInfos()) {
            val w = e.worktree
            out += Row(w?.dir?.path ?: "main", e.name, desc = { about(e) }, value = {
                when { w != null && wts.running(w) -> "RUNNING"; w?.dir == model.worktree?.dir -> "IN USE"; else -> e.build ?: "?" }
            }, page = { tree(e) })
        }
        out += Row("new", "New worktree", desc = { if (wts.job != null) "one at a time: wait" else "made from a game you have: nothing is downloaded" }, off = wts.job != null, page = { new(null) })
        out
    }

    fun about(e: Model.EnvInfo): String = when {
        e.game == null -> "its game is missing"
        else -> listOfNotNull("build ${e.build ?: "?"}", e.pzopt?.let { "pz optimization ${it.take(8)}" } ?: "stock", s.count(e.modsOn, "mod") + if (e.modsOn == 0) "" else " on", s.count(e.saves, "save"),
            if (e.lastPlayed == 0L) "never played" else "played ${s.day(e.lastPlayed)}").joinToString(", ")
    }

    private fun tree(first: Model.EnvInfo): Page = Page(first.name, body = {
        val e = model.envInfos().firstOrNull { it.worktree?.dir == first.worktree?.dir } ?: first
        val w = e.worktree
        listOf(Line("GAME", true), Line("build ${e.build ?: "?"}, revision ${e.revision ?: "?"}, ${e.pzopt?.let { "PZ Optimization $it" } ?: "no PZ Optimization"}"), Line(e.game?.let { Model.home(it) } ?: "missing"),
            Line("SAVES, MODS, SETTINGS", true), Line(Model.home(e.zomboid))) +
            if (w == null) emptyList() else listOf(Line("MADE", true), Line("from ${w.from}" + (w.created?.let { ", ${s.day(it)}" } ?: "") + if (w.shared > 0) ", ${Model.mb(w.shared)} shared with other worktrees" else ""))
    }) {
        val e = model.envInfos().firstOrNull { it.worktree?.dir == first.worktree?.dir } ?: first
        val w = e.worktree
        val inUse = w?.dir == model.worktree?.dir
        val out = ArrayList<Row>()
        out += Row("use", if (inUse) "Go to play" else "Use it", desc = { if (inUse) "the launcher plays this game" else "play, saves, mods and versions turn to this game" }, value = { if (inUse) "IN USE" else "" }, off = e.game == null,
            enter = { if (!inUse) model.use(w); s.bar.go("Play") })
        out += Row("mods", "Mods", desc = { if (w == null) "those of the workshop, and what is on" else "add, update and remove its own copies, and what is on" }, value = { "${e.modsOn} ON" }, off = e.game == null, enter = { s.modsOf(w) })
        if (w != null) {
            if (model.os == "linux") {
                val bad = model.sandboxProblem
                out += Row("sandbox", "Sandbox", desc = {
                    if (!w.sandbox) "off: its mods and servers can reach your files" else bad ?: "started directly, its mods and servers reach only this worktree"
                }, loud = !w.sandbox || bad != null, choice = { s.onOff(w.sandbox) { model.setWorktree(w, "sandbox", it) } })
                if (w.sandbox && bad == null) {
                    out += Row("network", "Network in the sandbox", desc = { "servers need it. off, nothing gets out either" }, choice = { s.onOff(w.network) { model.setWorktree(w, "network", it) } })
                    out += Row("x11", "X11 in the sandbox", desc = { "only if no window shows without it: it can read other windows' keys" }, choice = { s.onOff(w.x11) { model.setWorktree(w, "x11", it) } })
                }
            }
            out += Row("shop", "Workshop's mods", desc = { if (w.workshopShared) "with steam: the subscribed ones too, and a server's" else "its own mods only. for a server, add its mods or switch this on" },
                choice = { s.onOff(w.workshopShared) { model.shareWorkshop(w, it) } })
        }
        out += Row("from", "New worktree from this", desc = { "with the mods and saves you pick from it" }, off = wts.job != null || e.game == null, page = { new(e) })
        out += Row("show", "Show its folder", desc = { Model.home(w?.dir ?: e.game ?: e.zomboid) }, enter = { model.reveal(w?.dir ?: e.game ?: e.zomboid) })
        if (w != null) {
            val run = wts.running(w)
            val held = model.saves(w.zomboid)
            out += Row("delete", "Delete", desc = {
                if (run) "its game is running: quit it first" else "its game, mods, settings and backups" + if (held.isEmpty()) "; it holds no save" else ", with ${if (held.size == 1) "its save ${held[0].name}" else "its ${held.size} saves"}"
            }, off = run || wts.job != null, warn = "press enter or click again to delete it for good" + if (held.isEmpty()) "" else ", ${s.count(held.size, "save")} included",
                enter = { model.deleteWorktree(w); s.bar.back() })
        }
        out
    }

    // --- a new one ---------------------------------------------------------------------------------------------

    /** What the page is filled in with. */
    private inner class Draft(from: Model.EnvInfo?) {
        var sources = model.worktreeSources()
        var source = sources.firstOrNull { it.game == (if (from != null) from.game else model.gameDir) } ?: sources.firstOrNull()
        var name = ""
        var named = false
        var mods = ModChoice.ACTIVE
        var settings = true
        var share = true
        var saves: List<File> = emptyList()
        val picked = LinkedHashSet<String>()

        init { source?.let { take(it) } }

        fun take(to: Source) {
            val other = saves.isEmpty() || source?.zomboid != to.zomboid
            source = to
            if (!named) name = wts.suggestName(model.gameVersion(to.game).second, model.mainGame)
            if (mods == ModChoice.WORKSHOP && !workshop) mods = ModChoice.ACTIVE
            picked.removeAll { wts.saveProblem(File(it), to.game) != null }
            if (!other) return
            saves = model.saves(to.zomboid)
            picked.clear()
            saves.firstOrNull { wts.saveWorld(it) > 0 && wts.saveProblem(it, to.game) == null }?.let { picked += it.path }   // the last one played it can load
        }
        val workshop get() = source?.let { it.worktree == null || it.worktree.workshopShared } == true
    }

    private fun new(from: Model.EnvInfo?): Page {
        wts.forgetMods()
        val d = Draft(from)
        return Page("New worktree", { "no game folder to make one from: choose one in versions" }) {
            val src = d.source ?: return@Page emptyList()
            val root = wts.root(model.mainGame)
            val all = wts.mods(src)
            val chosen = d.saves.filter { it.path in d.picked }
            val (folders, missing) = if (all == null) emptyList<ModFolder>() to emptyList() else wts.pickMods(d.mods, all, src.zomboid, chosen)
            val clones = wts.canClone(src.game, root)
            val canShare = (clones == false || folders.any { !wts.sameDisk(it.dir, root) }) && wts.canShare(root)
            val shares = canShare && d.share
            val (need, free) = cost(src, folders, all == null, chosen, clones, shares, root)
            val runs = chosen.isNotEmpty() && (src.worktree?.let { wts.running(it) } ?: model.mainRunning())
            val problem = wts.nameProblem(d.name, model.mainGame)?.lowercase() ?: when {
                runs -> "the game is running: quit it, or leave the saves out"
                need != null && need > free && !shares -> "not enough room: ${Model.mb(need)} needed, ${Model.mb(free)} free in ${Model.home(root)}"
                else -> null
            }
            val out = ArrayList<Row>()
            out += Row("create", "Create", desc = {
                problem ?: (when {
                    need == null -> "measuring"
                    clones == true -> "the game takes no room until files change" + if (need > 0) ", mods and saves ${Model.mb(need)}" else ""
                    shares -> "takes up to ${Model.mb(need)}, less what other worktrees have already"
                    else -> "takes ${Model.mb(need)}"
                } + ". ${Model.mb(free)} free in ${Model.home(root)}")
            }, loud = problem != null, off = problem != null, enter = {
                if (model.linksDry) model.log("dry run: would make ${File(root, wts.slug(d.name)).path} from ${src.label}: ${folders.size} mods, ${d.picked.size} saves")
                else wts.create(NewWorktree(d.name, src, d.mods, chosen, d.settings, d.share))
                s.bar.go("Worktrees")
            })
            out += Row("name", "Name", desc = { wts.slug(d.name).let { if (it.isNotEmpty() && it != d.name.trim()) "its folder is $it" else "of the worktree and its folder" } },
                field = Field({ d.name }, "type a name, enter keeps it") { d.name = it; d.named = true })
            out += Row("version", "Game version", desc = { "from ${src.label}, ${Model.home(src.game)}" }, value = { model.gameVersion(src.game).second ?: "?" }, page = { versions(d) })
            val choices = listOf(ModChoice.NONE to "NONE", ModChoice.ACTIVE to "ACTIVE", ModChoice.ALL to "ALL") + if (d.workshop) listOf(ModChoice.WORKSHOP to "WORKSHOP") else emptyList()
            out += Row("mods", "Mods", desc = {
                when {
                    d.mods == ModChoice.NONE -> "none. a save that needs mods will say so"
                    all == null -> "reading the mods"
                    d.mods == ModChoice.ACTIVE -> "copies ${s.count(folders.size, "mod")}: what is on and what the saves need" + if (missing.isEmpty()) "" else ". not found: ${missing.take(3).joinToString(", ")}${if (missing.size > 3) " and ${missing.size - 3} more" else ""}"
                    d.mods == ModChoice.ALL -> "all ${folders.size}, at today's versions"
                    else -> "not isolated: steam's subscribed mods, kept new"
                }
            }, choice = { Choice(choices.map { it.second }, choices.indexOfFirst { it.first == d.mods }) { d.mods = choices[it].first } })
            out += Row("saves", "Saves", desc = { if (d.saves.isEmpty()) "none in ${Model.home(File(src.zomboid, "Saves"))}" else "copies. the ones you have are not touched" }, value = { if (d.saves.isEmpty()) "" else "${d.picked.size} OF ${d.saves.size}" },
                off = d.saves.isEmpty(), page = { saves(d) })
            out += Row("settings", "Game options and keys", desc = { "yours are copied, or it starts with the game's own" }, choice = { s.onOff(d.settings) { d.settings = it } })
            if (canShare) out += Row("share", "Share files", desc = { "kept once for all worktrees. one edited by hand changes in all" }, choice = { s.onOff(d.share) { d.share = it } })
            out
        }
    }

    /** What it takes (null: not measured yet), and what is free. */
    private fun cost(src: Source, folders: List<ModFolder>, reading: Boolean, saves: List<File>, clones: Boolean?, shares: Boolean, root: File): Pair<Long?, Long> {
        val game = wts.size(listOf(src.game))
        val shared = if (shares && wts.sameDisk(src.game, root)) wts.size(wts.sharedDirs(src.game)) else 0L
        // what cannot be cloned is copied: everything, or only what comes from another disk
        fun costs(d: File) = clones != true || !wts.sameDisk(d, root)
        fun free(m: ModFolder) = shares && wts.sameDisk(m.dir, root) && (m.item != null || src.worktree != null)   // all but its scripts
        val mods = if (reading) null else wts.size(folders.filter { costs(it.dir) && !free(it) }.map { it.dir })
        val save = wts.size(saves.filter(::costs))
        val need = if (game == null || shared == null || mods == null || save == null) null else (if (clones == true) 0L else maxOf(0L, game - shared)) + mods + save
        return need to wts.freeSpace(root)
    }

    private fun versions(d: Draft): Page = Page("Game version", start = d.source?.game?.path) {
        d.sources.map { so ->
            val (rev, build) = model.gameVersion(so.game)
            Row(so.game.path, "${build ?: "?"}  ${so.label}", desc = { Model.home(so.game) }, value = { rev ?: "" }, enter = { d.take(so); s.bar.back() })
        } + listOf(
            Row("folder", "Choose a folder", desc = { "any folder with project zomboid in it" }, enter = { model.addGameFolder()?.let { dir -> d.sources = model.worktreeSources(); d.sources.firstOrNull { it.game == dir }?.let { d.take(it); s.bar.back() } } }),
            Row("steam", "Get another version", desc = { "steam's betas: let one download, make a worktree of it, switch back" }, enter = { model.openUrl("steam://gameproperties/108600") }),
        )
    }

    private fun saves(d: Draft): Page = Page("Saves to copy") {
        d.saves.map { f ->
            val no = wts.saveProblem(f, d.source!!.game)
            Row(f.path, f.name, pictured = true, picture = File(f, "thumb.png").takeIf(Sandbox::plainFile), desc = { no ?: (f.parentFile.name.lowercase() + (wts.size(listOf(f))?.let { ", ${Model.mb(it)}" } ?: "")) },
                off = no != null, choice = { Choice(listOf("LEAVE", "COPY"), if (f.path in d.picked) 1 else 0) { if (it == 1) d.picked += f.path else d.picked -= f.path } })
        }
    }
}
