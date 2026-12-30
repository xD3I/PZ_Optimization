package pzopt.launcher

import java.io.File
import kotlin.math.abs

/**
 * The MODS tab: the mods of the game in use, a switch each for new games or for one save; for a worktree ADD MODS copies more
 * of them in, UPDATE and REMOVE act on its copies. The main game's mods come and go with their Workshop subscription.
 */
class ModsPage(private val ui: Ui, private val model: Model, private val s: Screen, private val wt: WorktreesPage) {
    private val g = ui.g
    private val t = ui.t
    private val mods get() = model.mods

    /** The ADD MODS dialog is open: it takes the pointer and the keys. */
    var open = false
        private set

    private var of: String? = null       // the game the state below is about
    private var list = 0                 // which list the switches change: 0 = new games, then the saves
    private var query = ""
    private var scroll = 0
    private var sel: String? = null
    private var sure = 0f                // REMOVE was pressed: until then a second press does it
    private var time = 0f

    fun page(left: Float, x1: Float, top: Float, h: Float, now: Float) {
        time = now
        val src = model.modSource()
        if (of != model.zomboidDir.path) { of = model.zomboidDir.path; list = 0; query = ""; scroll = 0; sel = null }
        // the game, and which of its lists the switches change
        val lists = if (src == null) emptyList() else model.modLists()
        list = list.coerceIn(0, maxOf(0, lists.size - 1))
        val x0 = s.nav.draw("mods", left, top, h - 36f, s.nav.games() + (if (lists.isEmpty()) emptyList() else listOf(Nav.Item("lists", tr("SAVES")))) +
            lists.mapIndexed { i, l -> Nav.Item("list$i", l.save?.name ?: tr("New games"), on = i == list, save = l.save) { list = i; scroll = 0 } })
        val w = x1 - x0
        var y = s.head(x0, top, w, t.fit(s.fCap, tr("MODS OF {0}", model.worktree?.name ?: tr("the main game")), w - 200f))
        if (src == null) { t.draw(s.fLine, tr("No game folder: choose one in VERSIONS."), x0, y + 30f, Theme.dim); return }
        val all = model.worktrees.mods(src)
        val tree = model.worktree
        val job = model.worktrees.job
        val problem = tree?.let { mods.problem(it) }

        val target = lists[list]
        val on = mods.read(target.file)
        val onSet = on.mapTo(HashSet()) { it.lowercase() }
        val cy = y + 32f
        val bw = 170f
        t.draw(s.fLine, t.fit(s.fLine, target.save?.let { "${it.modeLabel} / ${it.name}" } ?: tr("New games"), w - bw - 20f), x0, cy + s.fLine.cap / 2f, Theme.white)
        if (tree != null) {
            if (s.button("modAdd", x1 - bw, cy - 20f, bw, 40f, tr("ADD MODS"), primary = problem == null, enabled = problem == null)) openAdd()
        } else if (s.button("modShop", x1 - bw, cy - 20f, bw, 40f, tr("WORKSHOP"))) model.openUrl("steam://url/SteamWorkshopPage/108600")
        val about = when {
            target.save != null -> tr("This save's own list. Taking a mod away can cost what it added: back up first.")
            else -> tr("For new games. Each save has its own list, a game you Host too (set in the game).")
        }
        val servers = when {
            tree == null -> tr("Servers: with Steam the game gets a server's Workshop mods itself.")
            tree.workshopShared -> tr("Servers: Steam gets a server's mods itself; with Direct copy them in here.")
            else -> tr("To join a server its mods must be here, on or off. ADD MODS takes its list.")
        }
        y = cy + 40f
        target.save?.let { sv ->
            val c = s.cards.of(sv, model.gameDir)
            t.draw(s.fDesc, t.fit(s.fDesc, listOfNotNull(c?.who ?: tr("reading…"), c?.date).joinToString(" · "), w - 200f), x0, y, Theme.grey)
            if (on.isNotEmpty() && s.secondary("modUse", x1, y - s.fDesc.cap / 2f, tr("USE FOR NEW GAMES"))) model.useList(target)
            y += 17f
        }
        for (l in s.wrap(s.fDesc, about, w) + s.wrap(s.fDesc, servers, w)) { t.draw(s.fDesc, l, x0, y, Theme.dim); y += 17f }
        y += 7f
        if (job != null) y = wt.progress(job, x0, y + 4f, w)
        else y = wants(all ?: emptyList(), all != null, x0, y, w)

        // the search: this page's one text field, so it always takes the keys
        if (!ui.modal) query = typed(query)
        field(x0, y, w, 34f, query, tr("SEARCH"), !ui.modal)
        y += 34f + 26f

        val shown = mods.search(all ?: emptyList(), query).sortedWith(compareBy({ it.id.lowercase() !in onSet }, { it.name.lowercase() }))
        val newer = if (tree != null && all != null) model.modLibrary()?.let { mods.newer(tree, all, it) } ?: emptyMap() else emptyMap()
        val gone = if (all == null) emptyList() else on.filter { i -> all.none { it.id.equals(i, true) } }   // listed, not there

        val cName = x0 + 6f + Screen.TOGGLE + 14f; val far = if (w > 760f) 264f else 180f; val cFrom = x1 - far; val cVer = cFrom - 88f
        y = s.head(x0, y, w, tr("ON"))
        t.draw(s.fCap, tr("NAME"), cName, y - 11f, Theme.caption)
        t.draw(s.fCap, tr("VERSION"), cVer, y - 11f, Theme.caption)
        t.draw(s.fCap, tr("FROM"), cFrom, y - 11f, Theme.caption)
        val head = tr("{0} on, {1} here", on.size - gone.size, all?.size ?: 0)
        if (newer.isNotEmpty() && problem == null) {
            if (s.secondary("modUpAll", x1, y - 11f - s.fCap.cap / 2f, tr("UPDATE {0}", newer.size))) model.updateMods(newer.values.toList())
        } else t.right(s.fDesc, head, x1, y - 11f, Theme.dim)
        val detailH = 176f
        val rowH = 40f
        val fit = ((h - 36f - detailH - 40f - y) / rowH).toInt().coerceAtLeast(1)
        if (ui.wheel != 0f && !ui.modal && ui.hit(x0, y, w, fit * rowH)) scroll -= steps()
        scroll = scroll.coerceIn(0, maxOf(0, shown.size - fit))
        when {
            all == null -> t.draw(s.fLine, tr("Reading the mods…"), x0, y + 30f, Theme.dim)
            all.isEmpty() -> t.draw(s.fLine, t.fit(s.fLine, if (tree != null) tr("No mods here yet. ADD MODS copies some in.") else tr("No mods: subscribe to some in the Workshop."), w), x0, y + 30f, Theme.dim)
            shown.isEmpty() -> t.draw(s.fLine, tr("Nothing found for \"{0}\".", t.fit(s.fLine, query, w - 260f)), x0, y + 30f, Theme.dim)
        }
        if (shown.none { it.dir.path == sel }) sel = shown.firstOrNull()?.dir?.path
        for ((k, m) in shown.drop(scroll).take(fit).withIndex()) {
            val ry = y + k * rowH
            val c = ry + rowH / 2f
            val isOn = m.id.lowercase() in onSet
            val isSel = m.dir.path == sel
            val (hov, click) = ui.interact("mod${m.dir.path}", x0 + 94f, ry, w - 94f, rowH)
            if (isSel) g.rect(x0, ry, w, rowH, Theme.raised)
            else if (hov > 0.01f) g.rect(x0, ry, w, rowH, Theme.raised.a(hov * 0.6f))
            if (click) { sel = m.dir.path; sure = 0f }
            val v = s.switch("modOn$list${m.dir.path}", x0 + 6f, c - 11f, isOn)
            if (v != isOn) model.switchMod(target, all!!, m, v)
            t.draw(s.fName, t.fit(s.fName, m.name, cVer - cName - 14f), cName, c + s.fName.cap / 2f, if (isOn) Theme.white else Theme.grey.mix(Theme.white, hov))
            t.draw(s.fLog, t.fit(s.fLog, m.version ?: "—", cFrom - cVer - 10f), cVer, c + s.fLog.cap / 2f, Theme.grey)
            val lacks = mods.lacks(m, all!!)
            val state = when {
                lacks.isNotEmpty() -> tr("needs {0}{1}", lacks[0], if (lacks.size > 1) " +${lacks.size - 1}" else "")
                m.id.lowercase() in newer -> tr("newer on this PC")
                m.item != null && tree != null -> tr("Workshop, with Steam only")
                m.item != null -> tr("Workshop")
                tree != null -> if (Mods.origins(tree).getProperty(m.dir.name) != null) tr("Workshop copy") else tr("a copy")
                else -> tr("mods folder")
            }
            t.draw(s.fDesc, t.fit(s.fDesc, state, x1 - cFrom - 8f), cFrom, c + s.fDesc.cap / 2f, if (lacks.isNotEmpty() || m.id.lowercase() in newer) Theme.white else Theme.dim)
            g.rect(x0, ry + rowH - 1f, w, 1f, Theme.rowLine)
        }
        val below = shown.size - scroll - fit
        val fy = y + minOf(fit, shown.size) * rowH + 16f
        if (below > 0) t.right(s.fDesc, tr("↓ {0} more", below), x1, fy, Theme.dim)
        if (gone.isNotEmpty()) t.draw(s.fDesc, t.fit(s.fDesc, tr("On in this list but not here: {0}", gone.joinToString(", ")), w - 110f), x0, fy, Theme.white)

        shown.firstOrNull { it.dir.path == sel }?.let { detail(it, newer[it.id.lowercase()], tree, all!!, problem, x0, h - 36f - detailH, w) }
    }

    /** The mods the last game asked for in vain, with the way to get them. */
    private fun wants(all: List<ModFolder>, known: Boolean, x: Float, y: Float, w: Float): Float {
        if (!known) return y
        val want = mods.missed(model.zomboidDir).filter { i -> all.none { it.id.equals(i, true) } }
        if (want.isEmpty()) return y
        val tree = model.worktree
        val lib = if (tree != null) model.modLibrary() else null
        val got = lib?.filter { m -> want.any { it.equals(m.id, true) } }.orEmpty()
        g.ring(x, y, w, 36f, Theme.rule, 0f, 1f)
        g.rect(x, y, 3f, 36f, Theme.white)
        val names = want.take(3).joinToString(", ") + if (want.size > 3) " +${want.size - 3}" else ""
        val label = if (got.isNotEmpty()) tr("ADD {0}", if (got.size == 1) tr("IT") else "${got.size}") else tr("FIND IT")
        t.draw(s.fDesc, t.fit(s.fDesc, tr("The last game (a server or a save) asked for {0}: not here.", names), w - 140f), x + 14f, y + 18f + s.fDesc.cap / 2f, Theme.white)
        if (s.secondary("modWant", x + w - 8f, y + 18f, label)) {
            if (got.isNotEmpty()) model.addMods(got, lib!!, all, null) else model.findInWorkshop(want[0])
        }
        return y + 36f + 14f
    }

    private fun detail(m: ModFolder, from: ModFolder?, tree: Worktree?, all: List<ModFolder>, problem: String?, x: Float, top: Float, w: Float) {
        var y = s.head(x, top, w, t.fit(s.fCap, m.name, w - 20f)) + 24f
        fun line(k: String, v: String) {
            t.draw(s.fDesc, k, x, y, Theme.dim)
            t.draw(s.fDesc, t.fit(s.fDesc, v, w - 90f), x + 90f, y, Theme.grey)
            y += 19f
        }
        line(tr("Id"), m.id + (m.version?.let { " · $it" } ?: ""))
        line(tr("Needs"), if (m.requires.isEmpty()) tr("nothing") else m.requires.joinToString(", ") { r -> all.firstOrNull { it.id.equals(r, true) }?.name ?: tr("{0} (not here)", r) })
        line(tr("Folder"), Model.home(m.dir))
        if (m.about.isNotEmpty()) line(tr("About"), m.about)
        val by = top + 176f - 38f
        val gap = 10f; val bw = (w - 3 * gap) / 4f
        var bx = x
        if (s.button("modShow", bx, by, bw, 38f, tr("SHOW FOLDER"))) model.reveal(m.dir)
        bx += bw + gap
        val item = m.item ?: tree?.let { Mods.origins(it).getProperty(m.dir.name) }
        if (item != null) {
            if (s.button("modPage", bx, by, bw, 38f, tr("WORKSHOP PAGE"))) model.openUrl("https://steamcommunity.com/sharedfiles/filedetails/?id=${item.filter(Char::isDigit)}")
            bx += bw + gap
        }
        if (tree == null || m.item != null) return
        if (from != null) {
            if (s.button("modUp", bx, by, bw, 38f, tr("UPDATE"), enabled = problem == null)) model.updateMods(listOf(from))
            bx += bw + gap
        }
        val armed = time < sure
        if (armed) ui.animating = true
        if (s.button("modDel", bx, by, bw, 38f, if (armed) tr("REALLY REMOVE") else tr("REMOVE"), enabled = problem == null)) {
            if (armed) { sure = 0f; model.removeMod(m) } else sure = time + 4f
        }
    }

    // --- ADD MODS ----------------------------------------------------------------------------------------------

    private val picked = LinkedHashSet<String>()
    private var find = ""
    private var addScroll = 0
    private var turnOn = true

    private fun openAdd() {
        model.worktrees.forgetMods()
        picked.clear(); find = ""; addScroll = 0; turnOn = true
        open = true
        ui.set("modadd.open", 0f)
    }

    fun dialogs(w: Float, h: Float) {
        if (!open) return
        val tree = model.worktree
        val src = model.modSource()
        if (tree == null || src == null) { open = false; return }
        ui.inPopup = true
        val o = ui.ease("modadd.open", 1f, 16f)
        val pw = minOf(940f, w - 2 * 72f); val ph = minOf(780f, h - 40f); val pad = 36f
        val (px, py) = wt.sheet(w, h, pw, ph, o)
        val x = px + pad
        val cw = pw - 2 * pad
        val have = model.worktrees.mods(src)
        val lib = model.modLibrary()
        val haveIds = have.orEmpty().filter { it.item == null }.mapTo(HashSet()) { it.id.lowercase() }
        val free = lib.orEmpty().filter { it.id.lowercase() !in haveIds }.sortedBy { it.name.lowercase() }

        var y = py + pad + 30f
        t.draw(s.fBig, tr("ADD MODS"), x, y, Theme.white)
        var close = s.secondary("modaddClose", x + cw, y - 15f, tr("CLOSE  ESC"))
        y += 32f
        for (l in s.wrap(s.fDesc, tr("Copies of the Workshop items and the main game's own mods on this PC. They stay as they are until you update them. ") +
            tr("For a server, paste its Mods= or WorkshopItems= line here."), cw).take(2)) { t.draw(s.fDesc, l, x, y, Theme.dim); y += 18f }
        y += 8f
        find = typed(find)
        field(x, y, cw, 38f, find, tr("SEARCH"), true)
        y += 38f + 26f

        val shown = mods.search(free, find)
        y = s.head(x, y, cw, tr("MOD") + if (picked.isEmpty()) "" else tr("  {0} picked", picked.size))
        val allOn = shown.isNotEmpty() && shown.all { it.dir.path in picked }
        if (shown.isNotEmpty() && s.secondary("modaddAll", x + cw, y - 11f - s.fCap.cap / 2f, if (allOn) tr("NONE") else tr("ALL {0}", shown.size)))
            shown.forEach { if (allOn) picked -= it.dir.path else picked += it.dir.path }
        val fy = py + ph - pad - 42f
        val rowH = 34f
        val fit = ((fy - 74f - y) / rowH).toInt().coerceAtLeast(1)
        if (ui.wheel != 0f && ui.hit(x, y, cw, fit * rowH)) addScroll -= steps()
        addScroll = addScroll.coerceIn(0, maxOf(0, shown.size - fit))
        val note = when {
            lib == null || have == null -> tr("Reading the mods…")
            lib.isEmpty() -> tr("No mods on this PC: subscribe to some in the Workshop, let Steam download them.")
            free.isEmpty() -> tr("Every mod on this PC is in this worktree already.")
            shown.isEmpty() -> tr("Not on this PC. Subscribe to it in the Workshop, let Steam download it, then add it here.")
            else -> null
        }
        if (note != null) t.draw(s.fDesc, t.fit(s.fDesc, note, cw), x, y + 26f, Theme.dim)
        for ((k, m) in shown.drop(addScroll).take(fit).withIndex()) {
            val ry = y + k * rowH
            val c = ry + rowH / 2f
            val on = m.dir.path in picked
            val (hov, click) = ui.interact("modadd${m.dir.path}", x, ry, cw, rowH)
            if (hov > 0.01f) g.rect(x, ry, cw, rowH, Theme.raised.a(hov))
            wt.tick(x + 2f, c, on, hov)
            t.draw(s.fLog, t.fit(s.fLog, m.name, cw - 430f), x + 30f, c + s.fLog.cap / 2f, if (on) Theme.white else Theme.grey.mix(Theme.white, hov))
            t.draw(s.fDesc, t.fit(s.fDesc, m.id, 210f), x + cw - 390f, c + s.fDesc.cap / 2f, Theme.dim)
            t.right(s.fDesc, if (m.item != null) tr("Workshop {0}", m.item) else tr("mods folder"), x + cw, c + s.fDesc.cap / 2f, Theme.dim)
            if (click) { if (on) picked -= m.dir.path else picked += m.dir.path }
            g.rect(x, ry + rowH - 1f, cw, 1f, Theme.rowLine)
        }
        val below = shown.size - addScroll - fit
        if (below > 0) t.right(s.fDesc, tr("↓ {0} more", below), x + cw, y + fit * rowH + 16f, Theme.dim)

        // foot: switched on or not, what comes along, ADD
        val picks = free.filter { it.dir.path in picked }
        val (all, missing) = mods.closure(picks, lib.orEmpty(), have.orEmpty())
        turnOn = s.switch("modaddOn", x, fy - 40f, turnOn)
        val lists = model.modLists()
        val target = lists[list.coerceIn(0, lists.size - 1)]
        t.draw(s.fLog, t.fit(s.fLog, tr("Switch them on for {0}", target.save?.name ?: tr("new games")), cw - 300f), x + Screen.TOGGLE + 14f, fy - 29f + s.fLog.cap / 2f, Theme.white)
        val size = if (all.isEmpty()) 0L else model.worktrees.size(all.map { it.dir })
        val also = all.size - picks.size
        val absent = if (lib == null || have == null) emptyList() else mods.absent(find, have, lib)
        if (absent.isNotEmpty() && s.secondary("modaddFind", x + cw, fy - 29f, tr("FIND {0}", absent[0].take(24))))
            if (absent[0].all(Char::isDigit)) model.openUrl("https://steamcommunity.com/sharedfiles/filedetails/?id=${absent[0]}") else model.findInWorkshop(absent[0])
        val foot = when {
            absent.isNotEmpty() -> tr("{0} of that list not on this PC: {1}{2}. Subscribe in the Workshop, let Steam download, then add them here.", absent.size, absent.take(4).joinToString(", "), if (absent.size > 4) ", …" else "")
            missing.isNotEmpty() -> tr("Not on this PC, needed: {0}. The mods that need it stay out of the game.", missing.joinToString(", "))
            picks.isEmpty() -> tr("Tick the mods to copy.")
            else -> (if (also > 0) tr("{0} more they need come along. ", also) else "") + (size?.let { "${Model.mb(it)}, " } ?: "") + tr("less where the disk shares files.")
        }
        val bw = 200f
        for ((k, l) in s.wrap(s.fDesc, foot, cw - bw - 30f).take(2).withIndex()) t.draw(s.fDesc, l, x, fy + 18f + k * 17f, if (missing.isNotEmpty() || absent.isNotEmpty()) Theme.white else Theme.dim)
        val ok = picks.isNotEmpty() && have != null
        if (s.button("modaddGo", x + cw - bw, fy, bw, 42f, if (all.isEmpty()) tr("ADD") else tr("ADD {0}", all.size), primary = ok, enabled = ok) || (ok && ui.enter)) {
            model.addMods(picks, lib!!, have!!, if (turnOn) target else null)
            close = true
        }
        val inside = ui.hit(px, py, pw, ph)
        if (ui.escape || (ui.pressed && !inside)) { close = true; ui.pressed = false }
        if (close) open = false
        ui.inPopup = false
    }

    // --- parts -------------------------------------------------------------------------------------------------

    private fun steps() = (if (ui.wheel > 0) 1 else -1) * maxOf(1, abs(ui.wheel).toInt())

    private fun typed(v: String): String {
        var out = v
        if (ui.typed.isNotEmpty()) { out = (out + ui.typed).take(20_000); scroll = 0; addScroll = 0 }   // a server's list can be long
        if (ui.backspace > 0) out = if (';' in out) "" else out.dropLast(ui.backspace)
        return out
    }

    private fun field(x: Float, y: Float, w: Float, h: Float, text: String, label: String, live: Boolean) {
        val cy = y + h / 2f
        g.rect(x, y, w, h, Theme.bg)
        g.ring(x, y, w, h, Theme.rule, 0f, 1f)
        var tx = x + 14f
        if (text.isEmpty()) t.draw(s.fCap, label, tx + 8f, cy + s.fCap.cap / 2f, Theme.dim)
        else tx += t.draw(s.fLog, t.fit(s.fLog, text, w - 40f), tx, cy + s.fLog.cap / 2f, Theme.white) + 2f
        if (live) g.rect(tx, cy - 9f, 1.5f, 18f, Theme.white)
    }
}
