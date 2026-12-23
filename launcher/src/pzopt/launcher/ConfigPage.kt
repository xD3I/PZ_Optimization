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

    fun page(x0: Float, x1: Float, top: Float, h: Float, now: Float) {
        time = now
        val w = x1 - x0
        absent()?.let { (line, more) ->
            val y = s.head(x0, top, w, "MOD CONFIGURATION")
            t.draw(s.fLine, line, x0, y + 34f, Theme.white)
            for ((k, l) in s.wrap(s.fDesc, more, w).withIndex()) t.draw(s.fDesc, l, x0, y + 60f + k * 18f, Theme.dim)
            return
        }
        if (menu.busy) ui.animating = true
        menu.said?.let { menu.said = null; note = it; noteAt = now }
        menu.ask?.let { menu.ask = null; question = Question(it) { yes -> menu.answer(yes) }; ui.set("cfgask.open", 0f) }
        menu.entry?.let { menu.entry = null; naming = Naming(it.first, it.second) { v -> menu.typed(v) }; ui.set("cfgask.open", 0f) }
        menu.go?.let { (node, key) -> menu.go = null; query = ""; sub = null; tab = node.substringBefore('/'); goal = node to key }

        val tabs = menu.tabs
        if (tabs.isEmpty()) { t.draw(s.fLine, "Reading the game's PZ OPTIMIZATION screen…", x0, top + 20f, Theme.dim); return }
        if (tabs.none { it.id == tab }) tab = tabs[0].id
        val at = tabs.first { it.id == tab }

        var y = tabRow(tabs, x0, top - 12f, w)
        y = presetRow(x0, y + 14f, w)

        if (!open && !ui.modal) typing()
        field(x0, y, w, 34f, query, "SEARCH EVERY SETTING")
        y += 34f
        when {
            query.isNotBlank() -> menu.open("search", query)
            else -> menu.open(sub ?: tab)
        }
        y += 24f
        y = lead(at, x0, y, w)

        val page = menu.page ?: return
        val cardH = 212f
        val bottom = h - 36f - cardH - 24f
        val toc = if (page.id == tab && w >= 760f && page.rows.count { it.kind == "cat" } > 1) 172f else 0f
        if (toc > 0f) contents(page, x0, y, toc - 22f, bottom)
        list(page, x0 + toc, y, w - toc, bottom)
        menu.card?.let { card(it, page, x0, h - 36f - cardH, w, cardH) }
    }

    private fun absent(): Pair<String, String>? = when (model.state) {
        "nogame" -> "No game folder." to "Choose it in VERSIONS."
        "other" -> "Build ${model.build} has no PZ Optimization." to "It is made for Build 42."
        "missing" -> "PZ Optimization is not in this game." to "INSTALL on the HOME tab, or a release of your choice in VERSIONS. This page then shows that version's own settings."
        else -> menu.problem?.let { "The PZ OPTIMIZATION screen of this game cannot be shown here." to "$it. Change the settings in the game, or install the newest release in VERSIONS." }
    }

    // --- head: the screen's tabs, its preset box --------------------------------------------------------------------

    private fun tabRow(tabs: List<Menu.Tab>, x0: Float, y: Float, w: Float): Float {
        val hh = 34f
        fun labels(short: Boolean) = tabs.map { if (short) it.short else it.label }
        fun total(l: List<String>) = l.sumOf { t.width(s.fCap, it).toDouble() }.toFloat()
        val names = labels(false).takeIf { total(it) + tabs.size * 20f <= w } ?: labels(true)
        val pad = ((w - total(names)) / (2 * tabs.size)).coerceIn(4f, 14f)
        g.rect(x0, y + hh - 1f, w, 1f, Theme.rule)
        var x = x0
        for ((i, tb) in tabs.withIndex()) {
            val tw = t.width(s.fCap, names[i]) + 2 * pad
            val (hov, click) = ui.interact("cfgtab${tb.id}", x, y, tw, hh)
            val sel = ui.ease("cfgtab${tb.id}.sel", if (tb.id == tab && query.isBlank()) 1f else 0f, 20f)
            if (sel > 0.01f) g.rect(x + pad, y + hh - 3f, tw - 2 * pad, 2f, Theme.white.a(sel))
            t.draw(s.fCap, names[i], x + pad, y + hh / 2f + s.fCap.cap / 2f, (if (tb.off) Theme.dim else Theme.grey).mix(Theme.white, maxOf(hov, sel)))
            if (click) { tab = tb.id; sub = null; query = ""; goal = null }
            x += tw
        }
        return y + hh
    }

    private fun presetRow(x0: Float, y: Float, w: Float): Float {
        val hh = 34f
        val cy = y + hh / 2f
        t.draw(s.fCap, "PRESET", x0, cy + s.fCap.cap / 2f, Theme.caption)
        val bw = 88f; val gap = 8f
        val fx = x0 + 76f
        val fw = w - 76f - 3 * (bw + gap)
        if (dropField("cfgpreset", fx, y, fw, hh, menu.presetName ?: "Your own settings", true)) {
            drop = Drop(fx, y, w - 76f, hh, menu.presets.map { p -> Item(p.head, p.label ?: "", p.note, p.current, p.danger, if (p.pick) ({ menu.pick(p) }) else null) })
        }
        var x = fx + fw + gap
        if (s.button("cfgsave", x, y, bw, hh, "SAVE…", font = s.fCap)) menu.save()
        x += bw + gap
        if (s.button("cfgexport", x, y, bw, hh, "EXPORT", font = s.fCap)) menu.export()
        x += bw + gap
        if (s.button("cfgimport", x, y, bw, hh, "IMPORT", font = s.fCap)) {
            val text = model.pasted()
            if (text.lines().none { '=' in it }) { note = "Nothing to import: copy exported settings first, here or on another PC."; noteAt = time }
            else { question = Question("Import the settings in the clipboard? What they do not name goes back to the default.") { yes -> if (yes) menu.import(text) }; ui.set("cfgask.open", 0f) }
        }
        return y + hh + 10f
    }

    /** One line over the list: the answer to the last action, else what the tab is about; at its end what the launcher can add. */
    private fun lead(at: Menu.Tab, x0: Float, y: Float, w: Float): Float {
        val page = menu.page
        val problem = model.optionsProblem()
        var right = 0f
        fun link(id: String, label: String) = s.secondary(id, x0 + w - right, y - s.fDesc.cap / 2f, label).also { right += t.width(s.fCap, label) + 24f }
        when {
            query.isNotBlank() -> if (link("cfgclear", "CLEAR  ESC") || (ui.escape && !open)) query = ""
            sub != null -> if (link("cfgback", "BACK TO ${at.label}")) { sub = null }
            at.id == "bench" -> { val dir = File(model.zomboidDir, "pzopt/benchmark"); if (dir.isDirectory && link("cfgbench", "OPEN RESULTS")) model.openFile(dir) }
            at.id == "update" -> if (link("cfgversions", "VERSIONS")) s.show(1)
            else -> {
                val groups = page?.takeIf { it.id == tab }?.rows?.filter { it.kind == "group" }.orEmpty()
                if (groups.isNotEmpty()) { val all = groups.none { it.open }; if (link("cfgfold", if (all) "UNFOLD ALL" else "FOLD ALL")) { menu.foldAll(!all); scrolls.remove(tab) } }
            }
        }
        val fresh = note?.takeIf { time - noteAt < 8f }
        if (fresh != null) ui.animating = true
        val text = fresh ?: problem?.let { "The game is running. Quit it first: it would write its own settings over these." } ?: when {
            query.isNotBlank() -> ""
            sub != null -> page?.takeIf { it.id == sub }?.head ?: ""
            at.id == "bench" -> "Runs restart the game for every pass: start one there, under ${at.label}."
            else -> at.note ?: if (page?.rows?.any { it.id.startsWith("problems/") } == true) "Click one for the settings that help." else ""
        }
        t.draw(s.fDesc, t.fit(s.fDesc, text, w - right - 10f), x0, y, if (fresh != null || problem != null) Theme.white else Theme.dim)
        return y + 16f
    }

    // --- the list ---------------------------------------------------------------------------------------------------

    /** The tab's categories, and the parts of the one at the top of the list; a click scrolls there. */
    private fun contents(page: Menu.Page, x: Float, top: Float, w: Float, bottom: Float) {
        val rows = page.rows
        val first = scrolls[page.id] ?: 0
        val now = rows.take(first + 2).lastOrNull { it.kind == "cat" }?.anchor
        val part = rows.take(first + 2).lastOrNull { it.kind == "group" }?.anchor
        var y = top
        for (r in rows) {
            val cat = r.kind == "cat"
            if (!cat && !(r.kind == "group" && r.anchor?.substringBeforeLast('/') == now)) continue
            val f = if (cat) s.fLog else s.fDesc
            val ix = if (cat) x else x + 12f
            val lines = s.wrap(f, r.label, w - (ix - x))
            if (cat && y > top) y += 6f
            val rh = lines.size * 16f + 6f
            if (y + rh > bottom) break
            val (hov, click) = ui.interact("cfgtoc${r.anchor}", x, y, w, rh)
            val sel = if (cat) r.anchor == now else r.anchor == part
            val c = (if (sel) Theme.white else if (cat) Theme.grey else Theme.dim).mix(Theme.white, hov)
            for ((k, l) in lines.withIndex()) t.draw(f, l, ix, y + 11f + k * 16f + f.cap / 2f, c)
            if (click) scrolls[page.id] = rows.indexOf(r)
            y += rh
        }
    }

    private fun list(page: Menu.Page, x: Float, top: Float, w: Float, bottom: Float) {
        val rows = page.rows
        val fit = ((bottom - top) / ROW).toInt().coerceAtLeast(1)
        val most = maxOf(0, rows.size - fit)
        goal?.let { (node, key) ->
            if (page.id != node.substringBefore('/')) return@let
            goal = null
            val i = rows.indexOfFirst { key != null && it.key == key }.takeIf { it >= 0 } ?: rows.indexOfFirst { it.anchor == node }
            if (i >= 0) { scrolls[page.id] = if (key != null) i - fit / 3 else i; menu.select(rows[i]) }
        }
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
        var taken = false                                      // a control of the row was pressed: the row itself is not
        val head = r.kind == "cat" || r.kind == "master"
        var lx = x + 6f + r.depth * 20f

        if (r.kids || r.kind == "group") {
            t.center(s.fCap, if (if (r.kind == "group") r.open else !r.folded) "−" else "+", lx + 5f, cy + s.fCap.cap / 2f, Theme.dim.mix(Theme.white, hov))
            if (r.kids && ui.interact("$id.fold", lx - 6f, y, 22f, ROW).second) { menu.act(r, "fold"); taken = true }
        }
        if (!head) lx += 18f
        if (r.switch) {
            val on = s.switch("$id.on", lx, cy - 11f, r.on, !r.pinned)
            if (on != r.on) { menu.act(r, "toggle"); taken = true }
            if (ui.hit(lx, cy - 16f, Screen.TOGGLE, 32f)) taken = true
            lx += Screen.TOGGLE + 12f
        }

        // the right end: a value among few in a box, among many in a list; a heading's count and reset
        var rx = x1 - 6f
        if (r.choices.isNotEmpty()) {
            val names = r.choices.map { it.label }
            val at = r.choices.indexOfFirst { it.current }
            val cell = names.maxOf { t.width(s.fDesc, it) } + 16f
            if (names.size in 2..4 && cell * names.size <= 236f) {
                val cw = maxOf(cell, 44f) * names.size
                rx -= cw
                val to = s.choice("$id.v", rx, cy - 11f, cw, 22f, names, at, s.fDesc, !r.pinned)
                if (to != at) menu.act(r, "pick", (to + 1).toString())
            } else {
                rx -= 150f
                if (dropField("$id.v", rx, cy - 12f, 150f, 24f, r.value ?: "", !r.pinned, s.fDesc))
                    drop = Drop(rx - 170f, cy - 12f, 320f, 24f, r.choices.mapIndexed { i, c -> Item(null, c.label, c.note, c.current, false) { menu.act(r, "pick", (i + 1).toString()) } })
            }
            if (ui.hit(rx, cy - 16f, x1 - rx, 32f)) taken = true
        } else if (r.colour != null) {
            rx -= 26f
            r.colour.toIntOrNull(16)?.let { g.rect(rx, cy - 8f, 26f, 16f, Col.hex(it)) }
            g.ring(rx, cy - 8f, 26f, 16f, Theme.caption, 0f, 1f)
        } else {
            if (r.link != null && (hov > 0.01f || sel) && !r.link.startsWith("Go")) {
                if (s.secondary("$id.link", rx + 4f, cy, "RESET")) { menu.act(r, "link"); taken = true }
                rx -= t.width(s.fCap, "RESET") + 24f
            } else if (r.link != null && r.link.startsWith("Go")) {
                if (s.secondary("$id.link", rx + 4f, cy, r.link.uppercase())) { menu.act(r, "link"); taken = true }
                rx -= t.width(s.fCap, r.link.uppercase()) + 24f
            }
            (r.count ?: r.value)?.let { rx -= t.width(s.fDesc, it) + 6f; t.draw(s.fDesc, it, rx, cy + s.fDesc.cap / 2f, if (r.changed) Theme.white else Theme.dim) }
        }

        val f = if (head) s.fName else if (r.kind == "group") s.fCap else s.fLog
        val col = when {
            r.dim -> Theme.dim
            head || sel -> Theme.white
            r.kind == "group" -> Theme.caption
            r.switch && !r.on -> Theme.grey
            else -> Theme.caption
        }.mix(Theme.white, hov)
        val name = t.fit(f, r.label, rx - lx - 22f)
        val adv = t.draw(f, name, lx, cy + f.cap / 2f, col)
        if (r.changed && r.kind == "setting") g.rect(lx + adv + 8f, cy - 2.5f, 5f, 5f, Theme.white)      // not the default
        g.rect(x, y + ROW - 1f, w, 1f, if (head) Theme.rule else Theme.rowLine)

        if (!click || taken) return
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
        if (r != null && c.reset && link("cfgreset", "DEFAULT")) menu.act(r, "reset")
        if (r != null && page.id == "search" && c.key != null && link("cfgopen", "OPEN ITS PAGE")) menu.act(r, "open")
        val from = listOfNotNull(c.key, c.released?.let { if (it.firstOrNull()?.isDigit() == true) "since $it" else it }).joinToString("  ·  ")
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
        for (q in c.why) { put("", Theme.dim); put("${q.axis}: ${q.word}", Theme.caption); put(q.text, Theme.grey) }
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
        if (s.button("cfgcolour", x + 90f, y + 2f, 110f, 26f, "CHANGE…", font = s.fCap, enabled = !r.pinned)) {
            naming = Naming("The colour as six digits, two each for red, green and blue: FF0000 is red.", r.colour!!) { v ->
                val hex = v.trim().removePrefix("#").uppercase()
                if (Regex("[0-9A-F]{6}").matches(hex)) menu.act(r, "colour", hex) else { note = "\"$v\" is not a colour like FFC740: nothing was changed."; noteAt = time }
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
            ask(w, h, "ARE YOU SURE?", q.text, "YES", 0f, {}) { yes -> question = null; q.then(yes) }
        }
        naming?.let { n ->
            if (ui.typed.isNotEmpty()) n.text = (n.text + ui.typed).take(60)
            if (ui.backspace > 0) n.text = n.text.dropLast(ui.backspace)
            ask(w, h, "SETTINGS", n.title, "OK", 60f, { (x, y, cw) -> field(x, y, cw, 40f, n.text, "", true) }) { yes -> naming = null; if (yes) n.then(n.text) }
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
        val no = s.button("cfgno", x, by, bw, 42f, "CANCEL")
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
        g.rect(d.x, top, d.w, room, Theme.raised)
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
        if (d.first > 0) t.right(s.fDesc, "↑ more", d.x + d.w - 14f, top + 16f, Theme.dim)
        if (last < d.items.size) t.right(s.fDesc, "↓ more", d.x + d.w - 14f, top + room - 6f, Theme.dim)
        if (ui.escape || (ui.pressed && !ui.hit(d.x, top, d.w, room))) { drop = null; ui.pressed = false }
        ui.inPopup = false
    }

    // --- parts --------------------------------------------------------------------------------------------------------

    /** A closed list: its value and a chevron; true when pressed. */
    private fun dropField(id: String, x: Float, y: Float, w: Float, h: Float, value: String, enabled: Boolean, font: Font = s.fLog): Boolean {
        val (hov, click) = ui.interact(id, x, y, w, h, enabled)
        g.rect(x, y, w, h, Theme.side.mix(Theme.raisedHi, hov))
        g.ring(x, y, w, h, Theme.rule.mix(Theme.caption, hov), 0f, 1f)
        val cy = y + h / 2f
        val ic = s.icChevron
        t.draw(font, t.fit(font, value, w - 40f), x + 10f, cy + font.cap / 2f, if (enabled) Theme.white else Theme.dim)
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
        g.rect(x, y, w, h, Theme.side)
        g.ring(x, y, w, h, Theme.rule, 0f, 1f)
        var tx = x + 14f
        if (text.isEmpty()) t.draw(s.fCap, label, tx + 8f, cy + s.fCap.cap / 2f, Theme.dim)
        else tx += t.draw(s.fLog, t.fit(s.fLog, text, w - 40f), tx, cy + s.fLog.cap / 2f, Theme.white) + 2f
        if (live) g.rect(tx, cy - 9f, 1.5f, 18f, Theme.white)
    }

    private companion object { const val ROW = 32f }
}
