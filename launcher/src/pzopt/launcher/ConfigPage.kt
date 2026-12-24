package pzopt.launcher

import java.io.File
import kotlin.math.abs

/**
 * The MOD CONFIGURATION tab: the game's own PZ OPTIMIZATION screen, its tabs, settings, switches, choices, texts and presets as [Menu]
 * reads them from the installed one. This file knows how a kind of row looks and nothing about any setting.
 */
class ConfigPage(private val ui: Ui, private val model: Model, private val s: Screen, private val wt: WorktreesPage) {
    private val g = ui.g
    private val t = ui.t
    private val menu get() = model.menu

    /** A list or a dialog is open: it takes the pointer and the keys. */
    val open: Boolean get() = drop != null || question != null || naming != null

    private var tab = ""                         // the tab shown; the search and a problem's page keep it
    private var sub: String? = null              // "problems/<n>": a page under the tab
    private var query = ""
    private val scrolls = HashMap<String, Int>()
    private var goal: Pair<String, String?>? = null  // scroll there once its page is here
    private var cardScroll = 0
    private var cardOf = ""
    private var note: String? = null
    private var noteAt = -100f
    private var time = 0f

    fun page(left: Float, x1: Float, top: Float, h: Float, now: Float) {
        time = now
        val foot = h - 36f
        absent()?.let { (line, more) ->
            val x0 = s.nav.draw("config", left, top, foot, s.nav.games())
            val y = s.head(x0, top, x1 - x0, tr("MOD CONFIGURATION OF {0}", of()))
            for ((k, l) in s.wrap(s.fLine, line, x1 - x0).withIndex()) t.draw(s.fLine, l, x0, y + 34f + k * 22f, Theme.white)
            for ((k, l) in s.wrap(s.fDesc, more, x1 - x0).withIndex()) t.draw(s.fDesc, l, x0, y + 84f + k * 18f, Theme.dim)
            return
        }
        if (menu.busy) ui.animating = true
        menu.said?.let { menu.said = null; note = it; noteAt = now }
        menu.ask?.let { menu.ask = null; question = Question(it) { yes -> menu.answer(yes) }; ui.set("cfgask.open", 0f) }
        menu.entry?.let { menu.entry = null; naming = Naming(it.first, it.second) { v -> menu.typed(v) }; ui.set("cfgask.open", 0f) }
        menu.go?.let { (node, key) -> menu.go = null; query = ""; sub = null; tab = node.substringBefore('/'); goal = node to key }

        val tabs = menu.tabs
        if (tabs.isEmpty()) {
            val x0 = s.nav.draw("config", left, top, foot, s.nav.games())
            t.draw(s.fLine, tr("Reading the game's PZ OPTIMIZATION screen…"), x0, top + 20f, Theme.dim)
            return
        }
        if (tabs.none { it.id == tab }) tab = tabs[0].id
        menu.page?.let { if (tabs.any { t -> t.id == it.id }) outlines[it.id] = it }
        if (!open && !ui.modal) typing()
        val x0 = s.nav.draw("config", left, top, foot, s.nav.games() + contents(tabs)) { x, y, w -> field(x, y, w, 32f, query, tr("SEARCH")) }
        val at = tabs.first { it.id == tab }

        val w = x1 - x0
        var y = s.head(x0, top, w, t.fit(s.fCap, "${if (query.isNotBlank()) tr("SEARCH") else at.label} · ${of()}", w - 20f))
        y = bar(x0, y + 14f, w)
        menu.open(if (query.isNotBlank()) "search" else sub ?: tab, query.takeIf { it.isNotBlank() } ?: "")
        y += 22f
        y = lead(at, x0, y, w)

        val page = menu.page ?: return
        val cardH = 178f
        list(page, x0, y, w, foot - cardH - 24f)
        menu.card?.let { card(it, page, x0, foot - cardH, w, cardH) }
        if (drag != null && !ui.down) drag = null
    }

    /** Whose settings these are. */
    private fun of() = (model.worktree?.name ?: tr("Main game")).uppercase()

    private fun absent(): Pair<String, String>? = when (model.state) {
        "nogame" -> tr("No game folder.") to tr("Choose it in VERSIONS.")
        "other" -> tr("Build {0} has no PZ Optimization.", model.build) to tr("It is made for Build 42.")
        "missing" -> tr("PZ Optimization is not in this game.") to tr("INSTALL on the HOME tab, or a release of your choice in VERSIONS. This page then shows that version's own settings.")
        else -> menu.problem?.let { tr("The PZ OPTIMIZATION screen of this game cannot be shown here.") to tr("{0}. Change the settings in the game, or install the newest release in VERSIONS.", it) }
    }

    // --- head: the preset box --------------------------------------------------------------------

    /** The preset in force and what can be done with the settings as a whole. */
    private fun bar(x0: Float, y: Float, w: Float): Float {
        val hh = 34f
        val bw = 78f; val gap = 8f
        val fx = x0
        val fw = w - 3 * (bw + gap)
        if (dropField("cfgpreset", fx, y, fw, hh, menu.presetName ?: tr("Your own settings"), true, label = if (fw > 230f) tr("PRESET") else null)) {
            drop = Drop(fx, y, w, hh, menu.presets.map { p -> Item(p.head, p.label ?: "", p.note, p.current, p.danger, if (p.pick) ({ menu.pick(p) }) else null) })
        }
        var x = fx + fw + gap
        if (s.button("cfgsave", x, y, bw, hh, tr("SAVE…"), font = s.fCap)) menu.save()
        x += bw + gap
        if (s.button("cfgexport", x, y, bw, hh, tr("EXPORT"), font = s.fCap)) menu.export()
        x += bw + gap
        if (s.button("cfgimport", x, y, bw, hh, tr("IMPORT"), font = s.fCap)) {
            val text = model.pasted()
            if (text.lines().none { '=' in it }) { note = tr("Nothing to import: copy exported settings first, here or on another PC."); noteAt = time }
            else { question = Question(tr("Import the settings in the clipboard? What they do not name goes back to the default.")) { yes -> if (yes) menu.import(text) }; ui.set("cfgask.open", 0f) }
        }
        return y + hh
    }

    /** One line over the list: the answer to the last action, else what the tab is about; at its end what the launcher can add. */
    private fun lead(at: Menu.Tab, x0: Float, y: Float, w: Float): Float {
        val page = menu.page
        val problem = model.optionsProblem()
        var right = 0f
        fun link(id: String, label: String) = s.secondary(id, x0 + w - right, y - s.fDesc.cap / 2f, label).also { right += t.width(s.fCap, label) + 24f }
        when {
            query.isNotBlank() -> if (link("cfgclear", tr("CLEAR  ESC")) || (ui.escape && !open)) query = ""
            sub != null -> if (link("cfgback", tr("BACK TO {0}", at.label))) { sub = null }
            at.id == "bench" -> { val dir = File(model.zomboidDir, "pzopt/benchmark"); if (dir.isDirectory && link("cfgbench", tr("OPEN RESULTS"))) model.openFile(dir) }
            at.id == "update" -> if (link("cfgversions", tr("VERSIONS"))) s.show(1)
            else -> {
                val groups = page?.takeIf { it.id == tab }?.rows?.filter { it.kind == "group" }.orEmpty()
                if (groups.isNotEmpty()) { val all = groups.none { it.open }; if (link("cfgfold", if (all) tr("UNFOLD ALL") else tr("FOLD ALL"))) { menu.foldAll(!all); scrolls.remove(tab) } }
            }
        }
        val fresh = note?.takeIf { time - noteAt < 8f }
        if (fresh != null) ui.animating = true
        val moving = drag?.means?.takeIf { it.isNotEmpty() }
        val text = moving ?: fresh ?: problem?.let { tr("The game is running. Quit it first: it would write its own settings over these.") } ?: when {
            query.isNotBlank() -> ""
            sub != null -> page?.takeIf { it.id == sub }?.head ?: ""
            at.id == "bench" -> tr("Runs restart the game for every pass: start one there, under {0}.", at.label)
            else -> at.note ?: if (page?.rows?.any { it.id.startsWith("problems/") } == true) tr("Click one for the settings that help.") else ""
        }
        t.draw(s.fDesc, t.fit(s.fDesc, text, w - right - 10f), x0, y, if (moving != null || fresh != null || problem != null) Theme.white else Theme.dim)
        return y + 16f
    }

    // --- the list ---------------------------------------------------------------------------------------------------

    private val outlines = HashMap<String, Menu.Page>()      // every tab as last read, for the sidebar

    /** The sidebar under the games: the screen's tabs; of the one shown its categories and the parts of the category at the top of the list. */
    private fun contents(tabs: List<Menu.Tab>): List<Nav.Item> {
        val out = arrayListOf(Nav.Item("find", tr("SETTINGS")))
        val searching = query.isNotBlank()
        if (searching) {
            out += Nav.Item("search", tr("Results"), on = true) { scrolls.remove("search") }
            val rows = menu.page?.takeIf { it.id == "search" }?.rows.orEmpty()
            for ((i, r) in rows.withIndex()) if (r.kind == "cat") out += Nav.Item("hit$i", r.label, 1) { scrolls["search"] = i }
        }
        for (tb in tabs) {
            val here = tb.id == tab && !searching
            out += Nav.Item("tab${tb.id}", name(tb), on = here, dim = tb.off) { tab = tb.id; sub = null; query = ""; goal = null; scrolls.remove(tb.id) }
            if (here) outlines[tb.id]?.let { out += parts(it) }
        }
        return out
    }

    private fun parts(page: Menu.Page): List<Nav.Item> {
        val rows = page.rows
        val nodes = rows.filter { it.kind == "node" }
        if (nodes.isNotEmpty()) return nodes.map { r ->
            val opens = r.id.startsWith("problems/")
            Nav.Item("at${r.id}", r.label, 1, on = if (opens) sub == r.id else menu.card?.id == r.id) { if (opens) { sub = r.id; scrolls.remove(r.id) } else menu.select(r) }
        }
        val cats = rows.filter { it.kind == "cat" }
        val first = scrolls[page.id] ?: 0
        val seen = rows.take(first + 2)
        val now = seen.lastOrNull { it.kind == "cat" }?.anchor
        val part = seen.lastOrNull { it.kind == "group" }?.anchor
        val flat = cats.size < 2                                  // one category: its parts are the tab's
        val out = ArrayList<Nav.Item>()
        for ((i, r) in rows.withIndex()) {
            if (r.kind == "cat" && !flat) out += Nav.Item("at${r.anchor}", r.label, 1, on = r.anchor == now) { scrolls[page.id] = i }
            if (r.kind == "group" && (flat || r.anchor?.substringBeforeLast('/') == now)) out += Nav.Item("at${r.anchor}", r.label, if (flat) 1 else 2, on = r.anchor == part) { scrolls[page.id] = i }
        }
        return out
    }

    /** "OPTIMIZATIONS" as the sidebar writes it. */
    private fun name(tb: Menu.Tab) = if (tb.label.length < 5 || '&' in tb.label) tb.label.split(' ').joinToString(" ") { if (it.length < 3) it else it.lowercase().replaceFirstChar(Char::uppercase) } else
        tb.label.lowercase().replaceFirstChar(Char::uppercase)

    private fun list(page: Menu.Page, x: Float, top: Float, w: Float, bottom: Float) {
        val rows = page.rows
        val fit = ((bottom - top) / ROW).toInt().coerceAtLeast(1)
        val most = maxOf(0, rows.size - fit)
        if (shown !== page) { shown = page; sent = null }      // the answer to a change is here
        goal?.let { (node, key) ->
            if (page.id != node.substringBefore('/')) return@let
            goal = null
            val i = rows.indexOfFirst { key != null && it.key == key }.takeIf { it >= 0 } ?: rows.indexOfFirst { it.anchor == node }
            if (i >= 0) { scrolls[page.id] = if (key != null) i - fit / 3 else i; menu.select(rows[i]) }
        }
        if (!open && !ui.modal) keys(page, fit)
        var first = scrolls[page.id] ?: 0
        if (ui.wheel != 0f && !ui.modal && ui.hit(x, top, w, fit * ROW)) first -= steps() * 2
        first = first.coerceIn(0, most)
        scrolls[page.id] = first
        for ((k, r) in rows.drop(first).take(fit).withIndex()) row(r, x, top + k * ROW, w - 12f)
        if (most > 0) {      // where in the list this is
            val th = fit * ROW
            val bar = maxOf(24f, th * fit / rows.size)
            g.rect(x + w - 3f, top, 3f, th, Theme.rowLine)
            g.rect(x + w - 3f, top + (th - bar) * first / most, 3f, bar, Theme.rule)
        }
    }

    /** Up / down choose a row, left / right move its control, Enter flips a switch. */
    private fun keys(page: Menu.Page, fit: Int) {
        val rows = page.rows
        val at = rows.indexOfFirst { it.id == menu.card?.id }
        if (ui.stepY != 0) {
            var i = at
            do i += ui.stepY.coerceIn(-1, 1) while (i in rows.indices && (rows[i].kind == "section" || rows[i].kind == "note"))
            if (i in rows.indices) {
                menu.select(rows[i])
                val first = scrolls[page.id] ?: 0
                scrolls[page.id] = first.coerceIn(minOf(i, maxOf(0, i - fit + 1)), i)
            }
            return
        }
        val r = rows.getOrNull(at)?.takeIf { !it.pinned } ?: return
        if (r.switch) {
            if (ui.enter || (ui.stepX > 0 && !r.on) || (ui.stepX < 0 && r.on)) menu.act(r, "toggle")
        } else if (ui.stepX != 0 && r.choices.isNotEmpty()) {
            val order = scale(r) ?: r.choices.indices.toList()
            val now = order.indexOf(chosen(r))
            set(r, order[(now + ui.stepX).coerceIn(order.indices)])
        }
    }

    // --- the controls: Crossbar's (its Quick Settings), all at the right edge -------------------------------------------

    private class Drag(val id: String, var at: Int) { var means = "" }      // [means]: the menu's words for the value under the pointer
    private var drag: Drag? = null
    private var sent: Pair<String, Int>? = null      // a choice on its way to the menu, already shown
    private var shown: Menu.Page? = null

    private fun chosen(r: Menu.Row) = sent?.takeIf { it.first == r.id }?.second ?: r.choices.indexOfFirst { it.current }
    private fun set(r: Menu.Row, i: Int) {
        if (i == chosen(r)) return
        if (model.optionsProblem() == null) sent = r.id to i
        menu.act(r, "pick", (i + 1).toString())
    }

    /** The choices of an amount from the smallest to the largest: such a setting gets a slider. Null: they are names. */
    private fun scale(r: Menu.Row): List<Int>? {
        if (r.choices.size < 3) return null
        val n = r.choices.map { AMOUNT.matchEntire(it.label)?.groupValues?.get(1)?.toDouble() ?: return null }
        return n.indices.sortedBy { n[it] }.takeIf { n.toSet().size == n.size }
    }

    /** Named choices in one box, the chosen one raised; returns the one pressed or [at]. */
    private fun segments(id: String, right: Float, cy: Float, labels: List<String>, at: Int, lit: Boolean, enabled: Boolean): Int {
        val cells = labels.map(::cell)
        var x = right - cells.sum()
        val x0 = x; val y = cy - CTL / 2f
        val line = if (lit && enabled) Theme.caption else Theme.rule
        var out = at
        for ((i, l) in labels.withIndex()) {
            val (hov, click) = ui.interact("$id$i", x, cy - ROW / 2f, cells[i], ROW, enabled)
            if (click) out = if (labels.size == 2) 1 - at else i
            if (i == at) g.rect(x, y, cells[i], CTL, if (enabled) CHOSEN else Theme.raised)
            if (i > 0) g.rect(x, y, 1f, CTL, line)
            t.center(s.fDesc, l, x + cells[i] / 2f, cy + s.fDesc.cap / 2f, if (!enabled) Theme.rule.mix(Theme.dim, 0.5f) else if (i == at) Theme.white else Theme.dim.mix(Theme.white, hov))
            x += cells[i]
        }
        g.ring(x0, y, right - x0, CTL, line, 0f, 1f)
        return out
    }
    private fun cell(label: String) = maxOf(40f, t.width(s.fDesc, label) + 24f)

    /** A hairline box filled up to the value, the value beside it; white while it is dragged. It stops at the menu's own values and is saved when let go. */
    private fun slider(id: String, right: Float, cy: Float, r: Menu.Row, order: List<Int>, lit: Boolean) {
        val x = right - VALUE - SLIDER; val y = cy - CTL / 2f; val inset = 4f
        val span = SLIDER - 2 * inset
        val (hov, _) = ui.interact(id, x - 8f, cy - ROW / 2f, SLIDER + 16f, ROW, !r.pinned)
        fun under() = Math.round(((ui.mx - x - inset) / span).coerceIn(0f, 1f) * (order.size - 1))
        if (ui.pressed && !r.pinned && !ui.modal && ui.hit(x - 8f, cy - ROW / 2f, SLIDER + 16f, ROW)) { drag = Drag(id, under()); menu.select(r) }
        val d = drag?.takeIf { it.id == id }
        if (d != null) {
            if (ui.down || ui.released) d.at = under()
            d.means = r.choices[order[d.at]].let { c -> "${r.label}: ${c.label}" + (c.note?.let { " $it" } ?: "") }
            if (ui.released) { drag = null; set(r, order[d.at]) }
        }
        val at = d?.at ?: order.indexOf(chosen(r))
        val part = ui.ease("$id.f", if (at < 0) 0f else at / (order.size - 1f), 30f)
        val ink = if (r.pinned) Theme.rule else if (d != null) Theme.white else if (lit || hov > 0.5f) Theme.caption else Theme.dim
        g.rect(x + inset, y + inset, maxOf(1f, span * part), CTL - 2 * inset, ink)
        g.ring(x, y, SLIDER, CTL, if (r.pinned) Theme.rule else if (d != null) Theme.white else if (lit) Theme.caption else Theme.rule.mix(Theme.caption, hov), 0f, 1f)
        t.right(s.fDesc, if (at < 0) r.value ?: "" else r.choices[order[at]].label, right, cy + s.fDesc.cap / 2f, if (r.pinned) Theme.dim else Theme.white)
    }

    private fun row(r: Menu.Row, x: Float, y: Float, w: Float) {
        val cy = y + ROW / 2f
        val id = "cfg${r.id}"
        val x1 = x + w
        if (r.kind == "section" || r.kind == "note") {
            t.draw(if (r.kind == "note") s.fDesc else s.fCap, t.fit(s.fDesc, r.label, w), x, cy + s.fDesc.cap / 2f, if (r.kind == "note") Theme.dim else Theme.caption)
            return
        }
        val sel = r.id == menu.card?.id
        val (hov, click) = ui.interact(id, x, y, w, ROW)      // the controls below are drawn later and take their own presses
        if (sel) g.rect(x, y, w, ROW, Theme.raised) else if (hov > 0.01f) g.rect(x, y, w, ROW, Theme.raised.a(0.6f * hov))
        val lit = sel || hov > 0.5f
        val head = r.kind == "cat" || r.kind == "master"
        val right = x1 - 12f
        var rx = right                                         // the left end of what is at the right

        val order = if (r.choices.isEmpty()) null else scale(r)
        when {
            r.switch -> {
                rx -= cell(tr("OFF")) + cell(tr("ON"))
                if (segments("$id.on", right, cy, OFF_ON, if (r.on) 1 else 0, lit, !r.pinned) != (if (r.on) 1 else 0)) { menu.select(r); menu.act(r, "toggle") }
            }
            order != null -> { rx -= VALUE + SLIDER; slider("$id.v", right, cy, r, order, lit) }
            r.choices.isNotEmpty() -> {
                val names = r.choices.map { it.label.uppercase() }
                val wide = names.sumOf { cell(it).toDouble() }.toFloat()
                if (wide <= SLIDER + VALUE + 60f) {
                    rx -= wide
                    val at = chosen(r)
                    val to = segments("$id.v", right, cy, names, at, lit, !r.pinned)
                    if (to != at) { menu.select(r); set(r, to) }
                } else {
                    rx -= SLIDER + VALUE
                    if (dropField("$id.v", rx, cy - CTL / 2f, SLIDER + VALUE, CTL, (r.choices.getOrNull(chosen(r))?.label ?: r.value ?: "").uppercase(), !r.pinned, s.fDesc, lit)) {
                        menu.select(r)
                        drop = Drop(right - 340f, cy - CTL / 2f, 340f, CTL, r.choices.mapIndexed { i, c -> Item(null, c.label, c.note, c.current, false) { set(r, i) } })
                    }
                }
            }
            r.colour != null -> {
                rx -= 40f
                r.colour.toIntOrNull(16)?.let { g.rect(rx + 4f, cy - CTL / 2f + 4f, 32f, CTL - 8f, Col.hex(it)) }
                g.ring(rx, cy - CTL / 2f, 40f, CTL, if (lit) Theme.caption else Theme.rule, 0f, 1f)
            }
        }
        val control = rx
        if (rx < right) rx -= 16f
        if (r.kind == "setting") { if (r.changed) g.rect(rx - 1f, cy - 2.5f, 5f, 5f, Theme.white); rx -= 10f }      // not the default
        (r.count ?: r.value?.takeIf { rx > right - 20f })?.let { rx -= t.width(s.fDesc, it); t.draw(s.fDesc, it, rx, cy + s.fDesc.cap / 2f, if (r.changed) Theme.white else Theme.dim); rx -= 16f }
        var link = false
        if (r.link != null && (lit || r.link.startsWith("Go"))) {
            val label = if (r.link.startsWith("Go")) tr(r.link).uppercase() else tr("RESET")
            if (s.secondary("$id.link", rx, cy, label)) { menu.act(r, "link"); link = true }
            link = link || ui.hit(rx - t.width(s.fCap, label) - 10f, y, t.width(s.fCap, label) + 14f, ROW)
            rx -= t.width(s.fCap, label) + 20f
        }

        var lx = x + 10f + r.depth * 20f
        var fold = false
        if (r.kids || r.kind == "group") {
            t.center(s.fCap, if (if (r.kind == "group") r.open else !r.folded) "−" else "+", lx + 4f, cy + s.fCap.cap / 2f, Theme.dim.mix(Theme.white, hov))
            if (r.kids) { fold = ui.hit(lx - 8f, y, 24f, ROW); if (ui.interact("$id.fold", lx - 8f, y, 24f, ROW).second) menu.act(r, "fold") }
        }
        if (!head) lx += 20f
        val f = if (head) s.fName else if (r.kind == "group") s.fCap else s.fLog
        val col = when {
            r.dim -> Theme.dim
            head || sel -> Theme.white
            r.kind == "group" -> Theme.caption
            else -> Theme.grey
        }.mix(Theme.white, hov)
        val name = if (r.kind == "group") r.label.uppercase() else r.label
        val lines = s.wrap(f, name, rx - lx - 6f).let { if (it.size > 2) listOf(it[0], t.fit(f, it.drop(1).joinToString(" "), rx - lx - 6f)) else it }
        for ((k, l) in lines.withIndex()) t.draw(f, l, lx, cy + f.cap / 2f + (k - (lines.size - 1) / 2f) * 16f, col)
        g.rect(x, y + ROW - 1f, w, 1f, if (head) Theme.rule else Theme.rowLine)

        if (!click || fold || link || (control < right && ui.mx >= control - 8f)) return      // a control was pressed, not the row
        when {
            r.kind == "group" -> menu.act(r, "fold")
            r.id.startsWith("problems/") -> { sub = r.id; scrolls.remove(r.id) }
        }
        menu.select(r)
    }

    // --- the card of the chosen row -----------------------------------------------------------------------------------

    private class Line(val text: String, val font: Font, val col: Col, val gap: Float = 0f)

    private fun card(c: Menu.Card, page: Menu.Page, x: Float, top: Float, w: Float, h: Float) {
        if (cardOf != c.id) { cardOf = c.id; cardScroll = 0 }
        val r = page.rows.firstOrNull { it.id == c.id }
        var right = 0f
        fun link(id: String, label: String) = s.secondary(id, x + w - right, top - s.fCap.cap / 2f, label).also { right += t.width(s.fCap, label) + 28f }
        if (r != null && c.reset && link("cfgreset", tr("DEFAULT"))) menu.act(r, "reset")
        if (r != null && page.id == "search" && c.key != null && link("cfgopen", tr("OPEN ITS PAGE"))) menu.act(r, "open")
        val room = w - right - t.width(s.fCap, c.title) - 30f       // what does not fit beside the title is left out
        val since = c.released?.let { if (it.firstOrNull()?.isDigit() == true) tr("since {0}", it) else it }
        val from = listOf(listOfNotNull(c.key, since), listOfNotNull(c.key)).map { it.joinToString("  ·  ") }.firstOrNull { t.width(s.fDesc, it) <= room } ?: ""
        val fw = if (from.isEmpty()) 0f else t.width(s.fDesc, from) + 20f
        var y = s.head(x, top, w, t.fit(s.fCap, c.title, w - right - fw - 10f))
        if (from.isNotEmpty()) t.right(s.fDesc, from, x + w - right, top, Theme.dim)
        y += 8f
        if (r != null && r.numbers.isNotEmpty()) y = numbers(r, x, y, w)
        if (r?.colour != null) y = colour(r, x, y)

        val lines = ArrayList<Line>()
        fun put(text: String, col: Col, font: Font = s.fDesc) { for (p in text.split('\n')) if (p.isBlank()) lines += Line("", font, col) else s.wrap(font, p, w - 16f).forEach { lines += Line(it, font, col) } }
        put(c.text, Theme.grey)
        c.summary?.let { put("", Theme.dim); put(it, Theme.white) }
        for (q in c.why) { put("", Theme.dim); put(tr("{0}: {1}", q.axis, q.word), Theme.caption); put(q.text, Theme.grey) }
        c.java?.let { put("", Theme.dim); put(it, Theme.dim) }
        val fit = ((top + h - y) / 17f).toInt().coerceAtLeast(1)
        val most = maxOf(0, lines.size - fit)
        if (ui.wheel != 0f && !ui.modal && ui.hit(x, top, w, h)) cardScroll -= steps() * 2
        cardScroll = cardScroll.coerceIn(0, most)
        for ((k, l) in lines.drop(cardScroll).take(fit).withIndex()) t.draw(l.font, l.text, x, y + 13f + k * 17f, l.col)
        if (most > 0) {
            val th = fit * 17f
            val bar = maxOf(20f, th * fit / lines.size)
            g.rect(x + w - 3f, y, 3f, th, Theme.rowLine)
            g.rect(x + w - 3f, y + (th - bar) * cardScroll / most, 3f, bar, Theme.rule)
        }
    }

    private fun numbers(r: Menu.Row, x: Float, y: Float, w: Float): Float {
        val cw = (w - 16f) / r.numbers.size
        for ((i, n) in r.numbers.withIndex()) {
            val cx = x + i * cw
            t.draw(s.fDesc, t.fit(s.fDesc, n.first, cw - 10f), cx, y + 14f, Theme.dim)
            if (s.button("cfgless$i", cx, y + 22f, 28f, 26f, "−", font = s.fCap, enabled = !r.pinned)) menu.act(r, "less", (i + 1).toString())
            t.center(s.fLog, n.second, cx + 28f + 30f, y + 35f + s.fLog.cap / 2f, Theme.white)
            if (s.button("cfgmore$i", cx + 88f, y + 22f, 28f, 26f, "+", font = s.fCap, enabled = !r.pinned)) menu.act(r, "more", (i + 1).toString())
        }
        return y + 60f
    }

    private fun colour(r: Menu.Row, x: Float, y: Float): Float {
        t.draw(s.fLog, "#${r.colour}", x, y + 15f + s.fLog.cap / 2f, Theme.white)
        if (s.button("cfgcolour", x + 90f, y + 2f, 110f, 26f, tr("CHANGE…"), font = s.fCap, enabled = !r.pinned)) {
            naming = Naming(tr("The colour as six digits, two each for red, green and blue: FF0000 is red."), r.colour!!) { v ->
                val hex = v.trim().removePrefix("#").uppercase()
                if (Regex("[0-9A-F]{6}").matches(hex)) menu.act(r, "colour", hex) else { note = tr("\"{0}\" is not a colour like FFC740: nothing was changed.", v); noteAt = time }
            }
            ui.set("cfgask.open", 0f)
        }
        return y + 40f
    }

    // --- lists and questions ------------------------------------------------------------------------------------------

    private class Item(val head: String?, val label: String, val note: String?, val current: Boolean, val danger: Boolean, val pick: (() -> Unit)?)
    private class Drop(val x: Float, val y: Float, val w: Float, val h: Float, val items: List<Item>) { var first = 0; var fresh = true }
    private class Question(val text: String, val then: (Boolean) -> Unit)
    private class Naming(val title: String, var text: String, val then: (String) -> Unit)

    private var drop: Drop? = null
    private var question: Question? = null
    private var naming: Naming? = null

    fun dialogs(w: Float, h: Float) {
        drop?.let { dropList(it, h) }
        question?.let { q ->
            ask(w, h, tr("ARE YOU SURE?"), q.text, tr("YES"), 0f, {}) { yes -> question = null; q.then(yes) }
        }
        naming?.let { n ->
            if (ui.typed.isNotEmpty()) n.text = (n.text + ui.typed).take(60)
            if (ui.backspace > 0) n.text = n.text.dropLast(ui.backspace)
            ask(w, h, tr("SETTINGS"), n.title, tr("OK"), 60f, { (x, y, cw) -> field(x, y, cw, 40f, n.text, "", true) }) { yes -> naming = null; if (yes) n.then(n.text) }
        }
    }

    private fun ask(w: Float, h: Float, title: String, text: String, ok: String, room: Float, body: (Triple<Float, Float, Float>) -> Unit, done: (Boolean) -> Unit) {
        ui.inPopup = true
        val o = ui.ease("cfgask.open", 1f, 16f)
        val pad = 32f
        val pw = minOf(620f, w - 144f)
        val cw = pw - 2 * pad
        val lines = s.wrap(s.fLog, text, cw)
        val ph = pad + 40f + lines.size * 20f + room + 24f + 42f + pad
        val (px, py) = wt.sheet(w, h, pw, ph, o)
        val x = px + pad
        t.draw(s.fName, title, x, py + pad + 14f, Theme.white)
        var y = py + pad + 48f
        for (l in lines) { t.draw(s.fLog, l, x, y, Theme.grey); y += 20f }
        body(Triple(x, y, cw))
        val by = py + ph - pad - 42f
        val bw = (cw - 12f) / 2f
        val no = s.button("cfgno", x, by, bw, 42f, tr("CANCEL"))
        val yes = s.button("cfgyes", x + bw + 12f, by, bw, 42f, ok, primary = true) || ui.enter
        val out = ui.pressed && !ui.hit(px, py, pw, ph)
        if (out) ui.pressed = false
        ui.inPopup = false
        if (yes) done(true) else if (no || out || ui.escape) done(false)
    }

    private fun dropList(d: Drop, h: Float) {
        ui.inPopup = true
        fun notes(i: Item) = i.note?.let { n -> s.wrap(s.fDesc, n, d.w - 44f).let { l -> if (l.size > 2) listOf(l[0], t.fit(s.fDesc, l.drop(1).joinToString(" "), d.w - 44f)) else l } }.orEmpty()
        fun hOf(i: Item) = if (i.head != null) 28f else if (i.note != null) 28f + notes(i).size * 15f else 30f
        val pad = 6f
        val all = d.items.sumOf { hOf(it).toDouble() }.toFloat() + 2 * pad
        val below = h - 16f - (d.y + d.h + 4f)
        val above = d.y - 4f - 16f
        val down = all <= below || below >= above
        val room = minOf(all, if (down) below else above)
        val top = if (down) d.y + d.h + 4f else d.y - 4f - room
        if (d.fresh) { d.fresh = false; d.first = 0 }
        var last = d.items.size
        run { var acc = 0f; var i = d.items.size - 1; while (i >= 0 && acc + hOf(d.items[i]) <= room - 2 * pad) { acc += hOf(d.items[i]); i-- }
            if (ui.wheel != 0f) d.first -= steps()
            d.first = d.first.coerceIn(0, i + 1) }
        g.glow(d.x, top + 8f, d.w, room, Col(0f, 0f, 0f, 0.55f), 0f, 26f)
        g.rect(d.x, top, d.w, room, Theme.bg)
        g.ring(d.x, top, d.w, room, Theme.rule, 0f, 1f)
        var y = top + pad
        for (i in d.first until d.items.size) {
            val it = d.items[i]
            val rh = hOf(it)
            if (y + rh > top + room - pad + 1f) { last = i; break }
            if (it.head != null) t.draw(s.fCap, it.head.uppercase(), d.x + 14f, y + rh - 9f, Theme.caption)
            else {
                val (hov, click) = ui.interact("cfgdrop$i", d.x + 1f, y, d.w - 2f, rh, it.pick != null)
                if (hov > 0.01f) g.rect(d.x + 1f, y, d.w - 2f, rh, Theme.raisedHi.a(hov))
                val base = y + (if (it.note != null) 17f else rh / 2f + s.fLog.cap / 2f)
                t.draw(s.fLog, t.fit(s.fLog, it.label, d.w - 44f), d.x + 14f, base, if (it.pick == null) Theme.dim else if (it.current) Theme.white else Theme.grey.mix(Theme.white, hov))
                for ((k, n) in notes(it).withIndex()) t.draw(s.fDesc, n, d.x + 14f, base + 16f + k * 15f, Theme.dim)
                if (it.current) g.rect(d.x + d.w - 20f, base - s.fLog.cap / 2f - 3f, 6f, 6f, Theme.white)
                if (click) { drop = null; it.pick!!() }
            }
            y += rh
        }
        if (d.first > 0) t.right(s.fDesc, tr("↑ more"), d.x + d.w - 14f, top + 16f, Theme.dim)
        if (last < d.items.size) t.right(s.fDesc, tr("↓ more"), d.x + d.w - 14f, top + room - 6f, Theme.dim)
        if (ui.escape || (ui.pressed && !ui.hit(d.x, top, d.w, room))) { drop = null; ui.pressed = false }
        ui.inPopup = false
    }

    // --- parts --------------------------------------------------------------------------------------------------------

    /** A closed list: its value and a chevron; true when pressed. */
    private fun dropField(id: String, x: Float, y: Float, w: Float, h: Float, value: String, enabled: Boolean, font: Font = s.fLog, lit: Boolean = false, label: String? = null): Boolean {
        val (hov, click) = ui.interact(id, x, y, w, h, enabled)
        g.rect(x, y, w, h, Theme.bg.mix(Theme.raisedHi, hov))
        g.ring(x, y, w, h, if (lit && enabled) Theme.caption else Theme.rule.mix(Theme.caption, hov), 0f, 1f)
        val cy = y + h / 2f
        val ic = s.icChevron
        val lx = label?.let { t.draw(s.fCap, it, x + 12f, cy + s.fCap.cap / 2f, Theme.dim) + 12f } ?: 0f
        t.draw(font, t.fit(font, value, w - 42f - lx), x + 12f + lx, cy + font.cap / 2f, if (enabled) Theme.white else Theme.dim)
        t.icon(ic, x + w - 10f - ic.size, cy - ic.size / 2f, Theme.caption.mix(Theme.white, hov))
        return click
    }

    private fun steps() = (if (ui.wheel > 0) 1 else -1) * maxOf(1, abs(ui.wheel).toInt())

    private fun typing() {
        if (ui.typed.isNotEmpty()) { query = (query + ui.typed).take(80); scrolls.remove("search") }
        if (ui.backspace > 0) { query = query.dropLast(ui.backspace); scrolls.remove("search") }
    }

    private fun field(x: Float, y: Float, w: Float, h: Float, text: String, label: String, live: Boolean = !ui.modal) {
        val cy = y + h / 2f
        g.rect(x, y, w, h, Theme.bg)
        g.ring(x, y, w, h, Theme.rule, 0f, 1f)
        var tx = x + 14f
        if (text.isEmpty()) t.draw(s.fCap, label, tx + 8f, cy + s.fCap.cap / 2f, Theme.dim)
        else tx += t.draw(s.fLog, t.fit(s.fLog, text, w - 40f), tx, cy + s.fLog.cap / 2f, Theme.white) + 2f
        if (live) g.rect(tx, cy - 9f, 1.5f, 18f, Theme.white)
    }

    private companion object {
        const val ROW = 42f
        const val CTL = 28f         // a control's height
        const val SLIDER = 170f
        const val VALUE = 62f       // the number beside a slider
        val OFF_ON = listOf(tr("OFF"), tr("ON"))
        val CHOSEN = Theme.raisedHi.mix(Theme.rule, 0.45f)
        val AMOUNT = Regex("([+-]?\\d+(?:\\.\\d+)?)\\s?\\D{0,4}")
    }
}
