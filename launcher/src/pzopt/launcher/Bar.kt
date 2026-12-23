package pzopt.launcher

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round

/** A choice of a few: the labels, which one holds, what picking one does. */
class Choice(val labels: List<String>, val at: Int, val set: (Int) -> Unit)

/** A text the player writes in place. */
class Field(val get: () -> String, val hint: String, val set: (String) -> Unit)

/**
 * One row. Enter runs [enter] or opens [page]; with a [choice] of two, Enter flips it (Space, where Enter has a page to open).
 * [warn]: Enter has to come twice within four seconds; the text says what the second one does.
 * [value], [desc] and [choice] are asked only for rows on screen.
 */
class Row(
    val id: String, val name: String,
    val desc: () -> String = { "" }, val value: () -> String = { "" },
    val choice: (() -> Choice)? = null, val field: Field? = null,
    val enter: (() -> Unit)? = null, val page: (() -> Page)? = null,
    val warn: String? = null,
    val loud: Boolean = false,          // its description matters now: white
    val off: Boolean = false,           // cannot be used; the description says why
    val picture: java.io.File? = null, val pictured: Boolean = false,
    val progress: (() -> Float)? = null,
)

/** Text under a page's last row. */
class Line(val text: String, val head: Boolean = false)

/** A column of rows. [finds]: [rows] does its own searching with [query]; else a search keeps the rows whose name has the words. */
class Page(val title: String, val empty: () -> String = { "nothing here" }, val finds: Boolean = false, val hint: String = "type to filter",
           var start: String? = null, val body: () -> List<Line> = { emptyList() }, val rows: Page.() -> List<Row>) {
    var query = ""
    internal var list: List<Row> = emptyList()
    internal var sel = 0
    internal var id: String? = null
    internal var pos = 0f
    internal val now: Row? get() = list.getOrNull(sel)

    internal fun refresh() {
        val q = query.trim().lowercase().split(' ').filter { it.isNotEmpty() }
        list = rows().let { r -> if (finds || q.isEmpty()) r else r.filter { row -> q.all { it in row.name.lowercase() } } }
        val want = id ?: start
        val at = if (want == null) -1 else list.indexOfFirst { it.id == want }
        if (at >= 0) { if (id == null || at != sel && abs(pos - sel) < 0.01f) pos = at.toFloat(); sel = at }   // the row it was on, wherever that is now
        else sel = sel.coerceIn(0, max(0, list.size - 1))
        id = now?.id
        start = null
    }

    /** Goes to the row [to], settled. */
    fun select(to: String) { start = to; id = null }
}

/**
 * The cross-media bar (Crossbar's design, docs/media-style.md): the sections on a horizontal bar, the focused one's rows in a
 * column that crosses it. The selected row sits in a fixed band under the bar, earlier rows above the bar, later ones below. A row
 * that opens puts itself on the bar beside its section, which slides left under the black strip; left or Escape goes back.
 */
class Bar(private val g: Gfx, private val t: Text, private val inp: Input, private val sections: List<Page>) {
    private val mono = Face("/fonts/MartianMono-sWdRg.ttf")
    private val fFoot = Font(mono, 13f * EM)
    private val fCaps = Font(mono, 15f * EM)
    private val fBar = Font(mono, 20f * EM)
    private val fItem = Font(mono, 22f * EM)
    private val fFocus = Font(mono, 36f * EM)
    private val fStrip = Font(mono, 56f * EM)
    val fonts = listOf(fFoot, fCaps, fBar, fItem, fFocus, fStrip)
    private val thumbs = Thumbs(g)

    /** Something still moves: keep drawing. */
    var animating = false
        private set
    var wantHand = false
        private set
    /** Letters are text now, not keys. */
    val typing: Boolean get() = searching || editing && page.now?.field != null
    /** Top right, and the foot: what is in use, what happened last. */
    var status: () -> List<String> = { emptyList() }
    var news: () -> Pair<String, Boolean> = { "" to false }

    private var cur = 0
    private val opened = ArrayList<Page>()
    private var scroll = 0f              // the bar's offset
    private var placed = false
    private val page: Page get() = opened.lastOrNull() ?: sections[cur]

    private var searching = false
    private var editing = false          // the selected row's choice or text
    private var text = ""                // the text being edited
    private var fresh = false            // nothing typed yet: the first key replaces it
    private var armed: String? = null
    private var armedUntil = 0f
    private var time = 0f

    // --- where one is ------------------------------------------------------------------------------------------

    private fun names(): List<String> = (if (opened.isEmpty()) sections else listOf(sections[cur]) + opened).map { it.title.uppercase() }
    private fun at() = if (opened.isEmpty()) cur else opened.size
    private fun barX(names: List<String>, i: Int): Float { var x = 0f; for (k in 0 until i) x += t.width(fBar, names[k]) + 64f; return x }

    private fun calm() { armed = null; editing = false; fly = null }

    fun open(p: Page) {
        calm()
        searching = false
        val from = barX(names(), at()) - scroll        // keeps the section where it is; then the bar slides
        opened += p
        scroll = barX(names(), at() - 1) - from
        p.refresh()
    }

    /** Back to the page before; [times] pages at once. */
    fun back(times: Int = 1) {
        calm()
        searching = false
        repeat(times) { if (opened.isNotEmpty()) opened.removeAt(opened.size - 1) }
        scroll = if (opened.isEmpty()) barX(names(), cur) + 64f else barX(names(), at()) + 64f
        page.refresh()
    }

    /** Goes to a section, its pages closed. */
    fun go(title: String) {
        calm()
        searching = false
        opened.clear()
        cur = sections.indexOfFirst { it.title == title }
        scroll = barX(names(), cur)
        page.refresh()
        page.pos = page.sel.toFloat()
    }

    private fun section(to: Int) {
        val n = to.coerceIn(0, sections.size - 1)
        if (n == cur) return
        calm()
        cur = n
        page.refresh()
        page.pos = page.sel.toFloat()          // the new column stands still, only the bar slides
    }

    private fun move(by: Int) {
        val p = page
        val n = (p.sel + by).coerceIn(0, max(0, p.list.size - 1))
        calm()
        if (n != p.sel) { p.sel = n; p.id = p.now?.id }
    }

    // --- keys --------------------------------------------------------------------------------------------------

    private fun key(k: Key) {
        val p = page
        val row = p.now
        val field = row?.field
        if (editing && field != null) {
            when (k) {
                Key.BACKSPACE -> { text = if (fresh) "" else text.dropLast(1); fresh = false }
                Key.ENTER -> { if (text.isNotBlank()) field.set(text.trim()); editing = false }
                Key.ESCAPE -> editing = false
                Key.UP, Key.DOWN -> { if (text.isNotBlank()) field.set(text.trim()); editing = false; key(k) }
                else -> {}
            }
            return
        }
        if (searching) when (k) {
            Key.BACKSPACE -> return find(if (';' in p.query || ',' in p.query) "" else p.query.dropLast(1))   // a server's list goes as a whole
            Key.ESCAPE -> { searching = false; return find("") }
            Key.LEFT, Key.RIGHT, Key.SEARCH, Key.SPACE, Key.FLIP -> if (row?.choice == null || k == Key.SEARCH || !editing) return
            else -> {}
        }
        val choice = row?.choice
        if (editing && choice != null) when (k) {
            Key.LEFT, Key.RIGHT -> choice().let { c -> val n = c.at + if (k == Key.RIGHT) 1 else -1; if (n in c.labels.indices) c.set(n); return }
            Key.ENTER, Key.SPACE, Key.ESCAPE -> { editing = false; return }
            else -> {}
        }
        when (k) {
            Key.UP -> move(-1)
            Key.DOWN -> move(1)
            Key.PAGE_UP -> move(-8)
            Key.PAGE_DOWN -> move(8)
            Key.HOME -> move(-p.list.size)
            Key.END -> move(p.list.size)
            Key.LEFT -> if (opened.isNotEmpty()) back() else section(cur - 1)
            Key.RIGHT -> if (opened.isEmpty()) section(cur + 1)
            Key.ESCAPE, Key.BACKSPACE -> when {
                p.query.isNotEmpty() -> find("")
                opened.isNotEmpty() -> back()
            }
            Key.SEARCH -> { calm(); searching = true }
            Key.FLIP, Key.SPACE -> if (row?.choice != null) flip(row) else if (k == Key.SPACE) activate()
            Key.ENTER -> activate()
        }
    }

    private fun find(q: String) {
        val p = page
        p.query = q
        p.sel = 0; p.id = null; p.pos = 0f
        p.refresh()
    }

    private fun flip(r: Row) {
        if (r.off) return
        val c = r.choice!!()
        if (c.labels.size == 2) c.set(1 - c.at) else editing = true
    }

    private fun activate() {
        val r = page.now ?: return
        if (r.off) return
        when {
            r.field != null -> { editing = true; text = r.field.get(); fresh = true }
            r.page != null -> open(r.page.invoke())
            r.choice != null -> flip(r)
            r.warn != null && !armed(r) -> { armed = r.id; armedUntil = time + 4f }
            r.enter != null -> { armed = null; r.enter.invoke() }
        }
    }

    private fun armed(r: Row) = armed == r.id && time < armedUntil

    // --- mouse and touch: a tap, or a drag that carries on ------------------------------------------------------

    private class Fly(val from: Float, val to: Float, val speed: Float)
    private var fly: Fly? = null         // rows moving on after a flick
    private var flyAt = 0f
    private var dragX = 0f; private var dragY = 0f; private var dragFrom = 0f
    private var dragging = 0             // 0 not yet, 1 rows, 2 the bar
    private var held = false
    private var caught = false
    private var lastY = 0f; private var lastT = 0f; private var speed = 0f
    private var wheel = 0f

    private fun pointer() {
        if (inp.wheel != 0f) {
            wheel -= inp.wheel
            val n = wheel.toInt()
            if (n != 0) { wheel -= n; move(n) }
        }
        val p = page
        if (inp.pressed) {
            held = true; dragging = 0; caught = fly != null; speed = 0f
            if (caught) { fly = null; p.sel = round(p.pos).toInt().coerceIn(0, max(0, p.list.size - 1)); p.id = p.now?.id }
            dragX = inp.mx; dragY = inp.my
        }
        if (held && inp.down) {
            if (dragging == 0 && hypot(inp.mx - dragX, inp.my - dragY) > 12f) {
                dragging = if (abs(inp.mx - dragX) > abs(inp.my - dragY)) 2 else 1
                dragX = inp.mx; dragY = inp.my; dragFrom = p.pos; lastY = inp.my; lastT = time
                calm()
            }
            if (dragging == 1 && p.list.isNotEmpty()) {
                p.pos = rubber(dragFrom - (inp.my - dragY) / ROW, 0f, p.list.size - 1f)
                p.sel = round(p.pos).toInt().coerceIn(0, p.list.size - 1); p.id = p.now?.id
                if (time > lastT) { speed += ((lastY - inp.my) / ROW / (time - lastT) - speed) * 0.4f; lastY = inp.my; lastT = time }
                animating = true
            }
        }
        if (inp.released && held) {
            held = false
            when (dragging) {
                0 -> if (!caught) tap(inp.mx, inp.my)
                1 -> if (p.list.isNotEmpty() && abs(speed) > 3f && time - lastT < 0.08f) {
                    val end = round((p.pos + speed * TAU).coerceIn(0f, p.list.size - 1f))
                    if (abs(end - p.pos) > 0.5f) { fly = Fly(p.pos, end, speed); flyAt = time }
                }
                2 -> { val dx = inp.mx - dragX; if (abs(dx) > 60f) if (dx > 0 && opened.isNotEmpty()) back() else if (opened.isEmpty()) section(cur + if (dx > 0) -1 else 1) }
            }
            dragging = 0
        }
    }

    private fun rubber(v: Float, lo: Float, hi: Float) = when {
        v < lo -> lo - (1f - exp(-(lo - v) / 1.5f)) * 1.5f
        v > hi -> hi + (1f - exp(-(v - hi) / 1.5f)) * 1.5f
        else -> v
    }

    private var hits: List<Float> = emptyList()   // the selected row's choice: its parts' edges
    private var hitY = 0f
    private var barHits: List<Triple<Float, Float, Int>> = emptyList()
    private var searchHit = 0f to 0f

    private fun rowAt(x: Float, y: Float): Int {
        val p = page
        if (x < ax - 24f || y < topLimit || y > bottom) return -1
        for (i in p.list.indices) {
            val top = rowTop(i - p.pos)
            if (y >= top && y < top + if (i == p.sel) BAND else ROW) return i
        }
        return -1
    }

    private fun tap(x: Float, y: Float) {
        if (y > bottom && x >= searchHit.first && x < searchHit.second) { key(if (searching) Key.ESCAPE else Key.SEARCH); return }
        if (y >= aboveB && y < bandT) {
            val i = barHits.firstOrNull { x >= it.first - 32f && x < it.second + 32f }?.third ?: return
            if (opened.isEmpty()) section(i) else if (i < opened.size) back(opened.size - i)
            return
        }
        val i = rowAt(x, y)
        if (i < 0) return
        val p = page
        val was = i == p.sel
        if (!was) { move(i - p.sel) }
        val r = p.now ?: return
        val c = r.choice
        if (c != null && !r.off) {
            if (was && hits.isNotEmpty() && x >= hits.first() - 12f && y >= hitY - 12f && y < hitY + 42f) {
                val n = (0 until hits.size - 1).firstOrNull { x < hits[it + 1] } ?: (hits.size - 2)
                editing = false
                return c().set(n)
            }
            if (r.page == null) { if (c().labels.size == 2) activate(); return }
        }
        if (editing && was) return
        activate()
    }

    // --- drawing ----------------------------------------------------------------------------------------------

    private var w = 0f; private var h = 0f
    private var ax = 0f; private var catB = 0f; private var bandT = 0f; private var aboveB = 0f; private var bottom = 0f; private var topLimit = 0f

    private fun rowTop(d: Float): Float = when {
        d >= 1f -> bandT + BAND + (d - 1f) * ROW
        d >= 0f -> bandT + d * BAND
        d > -1f -> bandT - d * (aboveB - ROW - bandT)
        else -> aboveB - ROW + (d + 1f) * ROW
    }

    private fun approach(v: Float, to: Float, dt: Float, eps: Float): Float {
        val n = v + (to - v) * (1f - exp(-30f * dt))   // ~75 ms to 90 %
        if (abs(n - to) < eps) return to
        animating = true
        return n
    }

    fun frame(w: Float, h: Float, now: Float, dt: Float) {
        this.w = w; this.h = h; time = now
        animating = false
        wantHand = false
        ax = STRIP + max(PAD + 24f, (w - STRIP) * 0.14f)
        catB = round(h * 0.30f)
        bandT = catB + 30f; aboveB = catB - fBar.cap - 26f
        bottom = h - PAD - fFoot.cap - 22f
        topLimit = PAD + fCaps.cap + 24f

        page.refresh()
        val chars = inp.typed.toString()
        if (chars.isNotEmpty()) when {
            editing && page.now?.field != null -> { text = ((if (fresh) "" else text) + chars).take(40); fresh = false }
            searching -> find((page.query + chars).take(20_000))   // a server's list of mods can be long
            page.finds && chars.length > 3 -> { searching = true; find(chars.take(20_000)) }   // pasted
        }
        for (k in inp.keys.toList()) key(k)
        pointer()
        page.refresh()

        val p = page
        val f = fly
        if (f != null) {
            val k = 1f - exp(-(now - flyAt) / TAU)
            p.pos = f.from + (f.to - f.from) * k
            if (abs(f.to - p.pos) < 0.06f) fly = null
            p.sel = round(p.pos).toInt().coerceIn(0, max(0, p.list.size - 1)); p.id = p.now?.id
            animating = true
        } else if (dragging != 1) p.pos = approach(p.pos, p.sel.toFloat(), dt, 0.002f)
        val names = names()
        val want = barX(names, at())
        if (!placed) { scroll = want; placed = true }
        scroll = approach(scroll, want, dt, 0.3f)
        if (armed != null) if (time >= armedUntil) armed = null else animating = true

        g.rect(0f, 0f, w, h, Theme.bg)
        rows(p)
        bar(names)
        foot(p)
        var x = w - PAD
        for (s in status().asReversed()) { x -= t.width(fCaps, s); t.draw(fCaps, s, x, PAD + fCaps.cap, Theme.caption); x -= 36f }
        g.rect(0f, 0f, STRIP, h, Theme.strip)
        t.draw(fStrip, sections[cur].title, (STRIP - fStrip.cap) / 2f, 27f, Theme.stripText, rot = -1)
    }

    private fun rows(p: Page) {
        val right = w - PAD - 24f
        g.rect(ax - 24f, bandT, w - PAD - (ax - 24f), BAND, Theme.raised)
        hits = emptyList()
        if (p.list.isEmpty()) {
            t.draw(fItem, t.fit(fItem, if (p.query.isEmpty()) p.empty() else if (p.finds) p.empty() else "nothing matches", right - ax), ax, bandT + BAND / 2 + fItem.cap / 2f, Theme.dim)
        }
        val hover = if (inp.down) -1 else rowAt(inp.mx, inp.my)
        if (hover >= 0) wantHand = true
        val pictures = p.list.any { it.pictured }
        val nameX = if (pictures) ax + PICTURE + 20f else ax
        val first = max(0, floor(p.pos).toInt() - 16)
        val last = min(p.list.size - 1, p.pos.toInt() + 48)
        for (i in first..last) {
            val r = p.list[i]
            val top = rowTop(i - p.pos)
            if (top + ROW < topLimit || top > bottom) continue
            if (i == p.sel) { focused(p, r, top, nameX, right); continue }
            val above = i < p.pos
            val al = if (above) min(1f, (top - topLimit) / (ROW * 1.5f)) else min(1f, (bottom - top - ROW) / (ROW * 1.5f) + 0.35f)
            if (al <= 0f) continue
            val base = top + ROW / 2 + fItem.cap / 2f
            val c = (if (i == hover) Theme.caption else if (above || r.off) Theme.dim else Theme.grey).a(al)
            if (!above && i - p.pos > 1.01f) g.rect(ax, top, right - ax, 1f, Theme.rowLine.a(al))
            val v = r.choice?.invoke()?.let { it.labels.getOrNull(it.at) } ?: r.field?.get?.invoke() ?: r.value()
            val vw = if (v.isEmpty()) 0f else t.width(fFoot, v) + 24f
            if (vw > 0f) t.right(fFoot, v, right, base, Theme.dim.a(al))
            if (r.pictured) thumbs.draw(r.picture, ax + (PICTURE - 32f) / 2f, top + (ROW - 32f) / 2f, 32f, 32f, c)
            t.draw(fItem, t.fit(fItem, r.name, right - nameX - vw), nameX, base, c)
            r.progress?.let { g.rect(ax, top + ROW - 2f, (right - ax) * it().coerceIn(0f, 1f), 2f, Theme.caption.a(al)) }
        }
        body(p, right)
    }

    private fun focused(p: Page, r: Row, top: Float, nameX: Float, right: Float) {
        val mid = top + BAND / 2
        val typing = editing && r.field != null
        val c = r.choice?.invoke()
        val v = when {
            typing -> ""
            r.field != null -> r.field.get()
            c != null -> ""
            else -> r.value().ifEmpty { if (p.list.size > 1) "${p.sel + 1} / ${p.list.size}" else "" }
        }
        val base = top + 18f + fFocus.cap
        var used = 0f
        if (c != null) used = segments(right, mid, c, editing) + 24f
        else if (v.isNotEmpty()) { t.right(fFoot, v, right, base, Theme.dim); used = t.width(fFoot, v) + 32f }
        val room = right - nameX - used
        if (r.pictured && !thumbs.draw(r.picture, ax, mid - PICTURE / 2f, PICTURE, PICTURE)) g.rect(ax, mid - PICTURE / 2f, PICTURE, PICTURE, Theme.raisedHi)
        if (typing) {
            val s = tail(fFocus, text, room - 30f)
            val tw = t.width(fFocus, s)
            if (fresh && s.isNotEmpty()) g.rect(nameX - 3f, base - fFocus.cap - 7f, tw + 6f, fFocus.cap + 14f, Theme.raisedHi)
            t.draw(fFocus, s, nameX, base, Theme.white)
            g.rect(nameX + tw + 5f, base - fFocus.cap, 17f, fFocus.cap, Theme.white)
        } else t.draw(fFocus, t.fit(fFocus, r.name, room), nameX, base, if (r.off) Theme.grey else Theme.white)
        val arm = armed(r)
        val d = when {
            typing -> r.field!!.hint
            arm -> r.warn!!
            else -> r.desc()
        }
        t.draw(fCaps, t.fit(fCaps, d, room), nameX, base + 28f, if (arm || typing || r.loud || editing) Theme.white else Theme.dim)
        r.progress?.let { g.rect(ax - 24f, top + BAND - 2f, (w - PAD - (ax - 24f)) * it().coerceIn(0f, 1f), 2f, Theme.white) }
    }

    /** A choice at the right: the chosen part in raised high, or white while it is changed. Returns its width. */
    private fun segments(right: Float, mid: Float, c: Choice, edit: Boolean): Float {
        val hgt = 30f
        val ws = c.labels.map { round(t.width(fFoot, it) + 28f) }
        val x = round(right - ws.sum()); val y = round(mid - hgt / 2)
        val line = if (edit) Theme.white else Theme.caption
        val edges = ArrayList<Float>()
        var cx = x
        for (sw in ws) { edges += cx; cx += sw }
        edges += cx
        hits = edges; hitY = y
        if (c.at in ws.indices) g.rect(edges[c.at], y, ws[c.at], hgt, if (edit) Theme.white else Theme.raisedHi)
        g.ring(x, y, cx - x, hgt, line, 0f, 1f)
        for ((i, l) in c.labels.withIndex()) {
            if (i > 0) g.rect(edges[i], y, 1f, hgt, line)
            t.draw(fFoot, l, edges[i] + 14f, y + hgt / 2 + fFoot.cap / 2f, if (i != c.at) Theme.dim else if (edit) Theme.bg else Theme.white)
        }
        return cx - x
    }

    private fun body(p: Page, right: Float) {
        val lines = p.body()
        if (lines.isEmpty() || p.list.isEmpty()) return
        val last = p.list.size - p.pos
        var y = (if (last >= 1f) rowTop(last) else bandT + BAND) + 14f + fCaps.cap
        for (l in lines) for (s in if (l.text.isEmpty()) listOf("") else wrap(fCaps, l.text, right - ax)) {
            if (l.head) y += 10f
            if (y > bottom) return
            t.draw(fCaps, s, ax, y, (if (l.head) Theme.caption else Theme.dim).a(min(1f, (bottom - y) / 40f + 0.2f)))
            y += 23f
        }
    }

    private fun bar(names: List<String>) {
        val at = at()
        val hit = ArrayList<Triple<Float, Float, Int>>()
        val p = page
        for ((i, n) in names.withIndex()) {
            val x = ax + barX(names, i) - scroll
            val nw = t.width(fBar, n)
            hit += Triple(x, x + nw, i)
            if (x > w || x + nw < STRIP) continue
            val on = i == at
            if ((searching || p.query.isNotEmpty()) && i > at) continue
            val s = if (on) t.fit(fBar, n, w - PAD - x) else n
            t.draw(fBar, s, x, catB, if (on) Theme.white else Theme.dim)
            if (on) g.rect(x, catB + 12f, t.width(fBar, s), 2f, Theme.white)
            if (on && (searching || p.query.isNotEmpty())) {
                val qx = x + nw + 24f
                val room = w - PAD - qx - 40f
                val q = tail(fBar, p.query, room)
                val qw = t.width(fBar, q)
                if (q.isNotEmpty()) t.draw(fBar, q, qx, catB, Theme.white) else t.draw(fBar, t.fit(fBar, p.hint, room), qx + 16f, catB, Theme.dim)
                if (searching) g.rect(qx + qw + if (q.isEmpty()) 0f else 3f, catB - fBar.cap, 10f, fBar.cap, Theme.white.a(if (q.isEmpty()) 0.6f else 1f))
            }
        }
        barHits = hit
        if (inp.my >= aboveB && inp.my < bandT && hit.any { inp.mx >= it.first - 32f && inp.mx < it.second + 32f && it.third != at }) wantHand = true
    }

    private fun foot(p: Page) {
        val y = h - PAD
        val r = p.now
        val keys = ArrayList<String>()
        if (r != null && !r.off) {
            if (r.choice != null && r.page != null) keys += "SPACE  SWITCH"
            when {
                editing && r.field != null -> keys += "ENTER  KEEP"
                editing -> keys += "LEFT RIGHT  CHANGE"
                r.page != null -> keys += "ENTER  OPEN"
                r.choice != null || r.field != null -> keys += "ENTER  CHANGE"
                r.enter != null -> keys += "ENTER  GO"
            }
        }
        if (opened.isNotEmpty() || editing) keys += "ESC  BACK"
        val find = if (searching) "ESC  ALL" else "/  SEARCH"
        var x = w - PAD - 24f - t.width(fFoot, find)
        searchHit = x - 12f to w - PAD
        val over = inp.my > bottom && inp.mx >= searchHit.first && inp.mx < searchHit.second
        if (over) wantHand = true
        t.draw(fFoot, find, x, y, if (over) Theme.white else Theme.dim)
        for (k in keys.asReversed()) { x -= t.width(fFoot, k) + 30f; t.draw(fFoot, k, x, y, Theme.dim) }
        val (n, bad) = news()
        t.draw(fFoot, t.fit(fFoot, n, x - ax - 40f), ax, y, if (bad) Theme.white else Theme.dim)
    }

    /** The end of [s] that fits: what is typed stays in sight. */
    private fun tail(f: Font, s: String, room: Float): String {
        var o = s.takeLast(400)
        while (o.isNotEmpty() && t.width(f, o) > room) o = o.drop(1)
        return o
    }

    private val wrapped = LinkedHashMap<String, List<String>>()
    private fun wrap(f: Font, s: String, room: Float): List<String> = wrapped.getOrPut("$room\u0000$s") {
        if (wrapped.size > 400) wrapped.clear()
        val out = ArrayList<String>()
        var line = ""
        for (word in s.split(' ')) {
            val next = if (line.isEmpty()) word else "$line $word"
            if (t.width(f, next) <= room || line.isEmpty()) line = next else { out += line; line = word }
        }
        out += line
        out.map { t.fit(f, it, room) }
    }

    companion object {
        const val STRIP = 108f
        const val PAD = 35f
        private const val BAND = 92f
        private const val ROW = 46f
        private const val PICTURE = 64f
        private const val TAU = 0.33f
        private const val EM = 1.19f          // the guide gives em sizes, stb_truetype takes ascent + descent
    }
}
