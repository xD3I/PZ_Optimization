package pzopt.launcher

import kotlin.math.abs

/**
 * The navigation sidebar of a page that is about one game: which game (the main one or a worktree, for the whole launcher), then the
 * page's own sections. WORKTREES has none: it is that list.
 */
class Nav(private val ui: Ui, private val model: Model, private val s: Screen) {
    /** [go] null: a heading. [end]: what stands at the right. [save]: with its picture, who is played in it and when it was. */
    class Item(val id: String, val label: String, val depth: Int = 0, val on: Boolean = false, val end: String? = null, val dim: Boolean = false,
               val save: Model.SaveInfo? = null, val go: (() -> Unit)? = null)

    private val g = ui.g
    private val t = ui.t
    private val scrolls = HashMap<String, Float>()
    private var last = ""

    /** The games to choose from. */
    fun games(): List<Item> {
        val here = model.worktree?.dir?.path
        val out = arrayListOf(Item("games", tr("GAME")))
        for (e in model.envInfos()) {
            val path = e.worktree?.dir?.path
            out += Item("game$path", e.name, on = path == here, end = e.build, dim = e.game == null) { if (path != here) model.use(e.worktree) }
        }
        out += Item("game+", tr("New worktree…"), dim = true) { s.show(Screen.WORKTREES); s.newWorktree() }
        return out
    }

    /** Draws it at [x0] down to [bottom]; returns where the page starts. [field] draws below the heading "find" (34 high). */
    fun draw(page: String, x0: Float, top: Float, bottom: Float, all: List<Item>, field: ((Float, Float, Float) -> Unit)? = null): Float {
        val w = WIDTH - 20f
        g.rect(x0 + WIDTH, top - 12f, 1f, bottom - top + 12f, Theme.rowLine)
        fun font(i: Item) = if (i.go == null) s.fCap else if (i.depth == 0) s.fLog else s.fDesc
        fun indent(i: Item) = 10f + (i.depth - 1).coerceAtLeast(0) * 12f + (if (i.depth > 0) 10f else 0f)
        // what stands at the right gives way to the name
        val items = all.map { i -> if (i.end != null && !i.id.startsWith("game") && t.width(font(i), i.label) + t.width(s.fDesc, i.end) + indent(i) + 16f > w) Item(i.id, i.label, i.depth, i.on, null, i.dim, i.save, i.go) else i }
        val lines = items.map { i -> s.wrap(font(i), i.label, w - indent(i) - (i.end?.let { e -> t.width(s.fDesc, e) + 10f } ?: 0f)).ifEmpty { listOf("") } }
        fun height(k: Int): Float {
            val i = items[k]
            if (i.save != null) return SAVE
            return if (i.go == null) (if (k == 0) 26f else 50f) + (if (i.id == "find" && field != null) 44f else 0f) else lines[k].size * 15f + (if (i.depth == 0) 9f else 6f)
        }
        val heights = items.indices.map(::height)
        val most = maxOf(0f, heights.sum() - (bottom - top))
        var at = scrolls[page] ?: 0f
        if (ui.wheel != 0f && !ui.modal && ui.hit(x0, top, WIDTH, bottom - top)) at -= (if (ui.wheel > 0) 1 else -1) * maxOf(1f, abs(ui.wheel)) * 44f
        val sel = items.indexOfLast { it.on }
        val mark = page + items.getOrNull(sel)?.id
        if (mark != last && sel >= 0) {        // the chosen one moved: keep it in sight
            last = mark
            val y = heights.take(sel).sum()
            at = at.coerceIn(minOf(y, maxOf(0f, y + heights[sel] - (bottom - top))), y)
        }
        at = at.coerceIn(0f, most)
        scrolls[page] = at

        var y = top - at
        for ((k, i) in items.withIndex()) {
            val h = heights[k]
            if (y >= top - 1f && y + h <= bottom + 1f) {
                if (i.go == null) {
                    val by = if (k == 0) y else y + 24f
                    t.draw(s.fCap, i.label, x0, by, Theme.caption)
                    g.rect(x0, by + 10f, w, 1f, Theme.rule)
                    if (i.id == "find") field?.invoke(x0, by + 20f, w)
                } else {
                    val (hov, click) = ui.interact("nav$page${i.id}", x0, y, w, h)
                    if (i.on && i.depth == 0) g.rect(x0, y + 1f, w, h - 2f, Theme.raisedHi) else if (hov > 0.01f) g.rect(x0, y + 1f, w, h - 2f, Theme.raised.a(hov))
                    if (i.on && i.depth == 0) g.rect(x0, y + 1f, 3f, h - 2f, Theme.white)
                    val f = font(i)
                    val c = (if (i.on) Theme.white else if (i.dim || i.depth > 1) Theme.dim else Theme.grey).mix(Theme.white, hov)
                    if (i.save != null) save(i, x0, y, w, c)
                    else {
                        val c0 = y + h / 2f + f.cap / 2f - (lines[k].size - 1) * 7.5f
                        for ((n, l) in lines[k].withIndex()) t.draw(f, t.fit(f, l, w - indent(i)), x0 + indent(i), c0 + n * 15f, c)
                        i.end?.let { t.right(s.fDesc, it, x0 + w - 6f, y + h / 2f + s.fDesc.cap / 2f, if (i.on) Theme.caption else Theme.dim) }
                    }
                    if (click) i.go.invoke()
                }
            }
            y += h
        }
        if (at < most) t.right(s.fDesc, "↓", x0 + WIDTH - 6f, bottom - 2f, Theme.dim)
        if (at > 0f) t.right(s.fDesc, "↑", x0 + WIDTH - 6f, top + 8f, Theme.dim)
        return x0 + WIDTH + 24f
    }

    private fun save(i: Item, x0: Float, y: Float, w: Float, c: Col) {
        val sv = i.save!!
        t.draw(s.fLog, t.fit(s.fLog, i.label, w - 16f), x0 + 10f, y + 19f, c)
        val ts = SAVE - 34f
        if (!s.thumbs.draw(sv.thumb, x0 + 10f, y + 27f, ts, ts, Theme.white.a(0.9f))) g.ring(x0 + 10f, y + 27f, ts, ts, Theme.rowLine, 0f, 1f)
        val card = s.cards.of(sv, model.gameDir)
        val tx = x0 + 10f + ts + 8f
        fun line(k: Int, text: String, col: Col) = t.draw(s.fDesc, t.fit(s.fDesc, text, x0 + w - 4f - tx), tx, y + 37f + k * 15f, col)
        val lines = listOf(if (card == null) tr("reading…") else card.name.ifEmpty { sv.modeLabel }, card?.lived.orEmpty(), s.ago(sv.lastPlayed)).filter { it.isNotEmpty() }
        for ((k, l) in lines.withIndex()) line(k, l, if (k == 0) Theme.grey else Theme.dim)
    }

    companion object {
        const val WIDTH = 200f
        /** How high a save's row is. */
        private const val SAVE = 80f
    }
}
