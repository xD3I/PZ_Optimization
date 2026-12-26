package pzopt.launcher

import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt

/** HOME: the save played last. Who it is, where they stand on the game's map, their skills, condition and traits. Only read, on a worker. */
class HomePage(private val ui: Ui, private val model: Model, private val s: Screen) {
    private class Skill(val name: String, val level: Int)
    private class Loaded(val key: String) {
        var who: SaveFile.Character? = null
        var problem: String? = null
        var clock: SaveFile.Clock? = null
        var job = ""
        var traits = ""
        var wounds = ""
        var skills = emptyList<Skill>()
        var map: GameMap? = null
        var where = ""
    }
    /** What the map picture shows: [scale] logical pixels a tile round the character. */
    private data class View(val of: String, val w: Int, val h: Int, val scale: Float, val dpi: Float)

    private val g = ui.g
    private val t = ui.t
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "last-save").apply { isDaemon = true } }
    private val jobs = AtomicInteger()
    /** Something is still being read or drawn (screenshots wait for it). */
    val busy get() = jobs.get() > 0
    @Volatile private var loaded: Loaded? = null
    private var asked = ""
    private var askedAt = 0L
    private var zoom = 3
    private var wanted: View? = null
    private var shown: View? = null
    @Volatile private var picture: Pair<View, ByteArray>? = null
    private var skillScroll = 0

    /** The newest save; the copies the project's own test rig plays (pzopt-bench, pzopt-template-...) are nobody's game. */
    private fun last(): Model.SaveInfo? = model.saveInfos().firstOrNull { !it.dir.name.startsWith("pzopt-") }

    fun page(x0: Float, x1: Float, top: Float, h: Float) {
        val w = x1 - x0
        val foot = h - 36f
        var y = top + notice(x0, x1, top)
        val save = last()
        if (save == null) {
            s.head(x0, y, w, "LAST PLAYED")
            t.draw(s.fBig, "NO SAVE YET", x0, y + 62f, Theme.grey)
            t.draw(s.fLine, t.fit(s.fLine, if (model.gameDir == null) "No game folder: choose it in VERSIONS." else "PLAY starts the game: your character is shown here afterwards.", w), x0, y + 92f, Theme.dim)
            return
        }
        ask(save)
        s.head(x0, y, w, "LAST PLAYED ${s.ago(save.lastPlayed).uppercase()}")
        if (s.secondary("homeSaves", x1, y - s.fCap.cap / 2f, "ALL SAVES")) s.show(Screen.SAVES)
        val l = loaded?.takeIf { it.key == asked }
        val mode = listOfNotNull(save.mode, save.name, if (save.mods > 0) "${save.mods} mod${if (save.mods == 1) "" else "s"}" else null,
            l?.clock?.let(::date)).joinToString(" · ")
        if (l == null) { t.draw(s.fDesc, t.fit(s.fDesc, mode, w), x0, y + 84f, Theme.dim); return }
        val c = l.who
        if (c == null) {
            title(save.name, false, x0, y + 56f, w)
            t.draw(s.fDesc, t.fit(s.fDesc, mode, w), x0, y + 84f, Theme.dim)
            for ((k, line) in s.wrap(s.fLine, l.problem ?: "The server keeps this character: name, place and skills are not in this PC's files.", w).withIndex())
                t.draw(s.fLine, line, x0, y + 124f + k * 22f, Theme.grey)
            return
        }
        title(c.name, c.dead, x0, y + 56f, w)
        val full = c.unread == null
        val story = if (!full) c.unread!! else story(l.job, c)
        val font = if (t.width(s.fLine, story) <= w) s.fLine else s.fDesc
        t.draw(font, t.fit(font, story, w), x0, y + 82f, Theme.white)
        t.draw(s.fDesc, t.fit(s.fDesc, mode, w), x0, y + 102f, Theme.dim)
        y += 118f

        // from the foot up: traits, condition; the map and the skills take what is left
        val traits = if (full) s.wrap(s.fDesc, l.traits.ifEmpty { "None." }, w).let { if (it.size > 4) it.take(3) + t.fit(s.fDesc, it.drop(3).joinToString(" "), w) else it } else emptyList()
        val traitsY = foot - traits.size * 17f - 14f
        val condY = traitsY - 28f - ROWS * ROW - 18f
        val mapH = (if (full) condY - 30f else foot) - y - 40f
        val gap = 24f
        val cw = (w - gap) / 2f
        map(l, c, x0, y, if (full) cw else w, mapH)
        if (!full) return
        skills(l, x0 + cw + gap, y + s.fCap.cap, cw, y + mapH + 40f)

        s.head(x0, condY, w, if (c.dead) "CONDITION AT DEATH" else "CONDITION")
        if (c.asleep) t.right(s.fDesc, "asleep", x1, condY, Theme.dim)
        condition(c, l, x0, condY + 18f, cw, x0 + cw + gap)
        s.head(x0, traitsY, w, "TRAITS")
        for ((k, line) in traits.withIndex()) t.draw(s.fDesc, line, x0, traitsY + 29f + k * 17f, Theme.grey)
    }

    /** What stands between this game and PLAY with PZ Optimization, with the button that settles it; nothing when all is well. */
    private fun notice(x0: Float, x1: Float, top: Float): Float {
        val own = model.self
        if (own.offer != null) {
            val text = if (own.ready) "The new launcher is ready." else if (own.busy) "Downloading the new launcher…" else "A new version of this launcher is out."
            return strip(x0, x1, top, text, if (own.ready) "RESTART" else "UPDATE", !own.busy) { if (!own.ready) own.download() else if (own.restart()) model.quit() }
        }
        val newer = model.fitting?.takeIf { it !== model.installedRelease }
        val job = model.installer.job
        val (text, label) = when {
            job != null -> "$job…" to null
            model.state == "missing" -> "PZ Optimization is not in this game." to if (newer != null) "INSTALL" else null
            model.state == "stale" -> "PZ Optimization is for another version of the game." to if (newer != null) "UPDATE" else null
            model.state == "ready" && newer != null && model.installedRelease != null -> "PZ Optimization ${newer.commit} is out." to "UPDATE"
            else -> return 0f
        }
        if (job != null) ui.animating = true
        return strip(x0, x1, top, text, label ?: "VERSIONS", true, label != null) { if (label != null) model.installRelease(newer!!) else s.show(1) }
    }

    private fun strip(x0: Float, x1: Float, top: Float, text: String, label: String, enabled: Boolean, primary: Boolean = true, act: () -> Unit): Float {
        val y = top - 12f
        g.ring(x0, y, x1 - x0, 40f, Theme.rule, 0f, 1f)
        val bw = 104f
        t.draw(s.fDesc, t.fit(s.fDesc, text, x1 - x0 - bw - 30f), x0 + 14f, y + 20f + s.fDesc.cap / 2f, Theme.white)
        if (s.button("homeFix", x1 - bw - 6f, y + 6f, bw, 28f, label, font = s.fCap, primary = primary, enabled = enabled)) act()
        return 58f
    }

    private fun title(name: String, dead: Boolean, x: Float, y: Float, w: Float) {
        val room = w - if (dead) t.width(s.fBig, "DEAD") + 24f else 0f
        val f = if (t.width(s.fBig, name) <= room) s.fBig else s.fMid
        t.draw(f, t.fit(f, name, room), x, y, if (dead) Theme.grey else Theme.white)
        if (dead) t.right(s.fBig, "DEAD", x + w, y, Theme.white)
    }

    // --- the map ----------------------------------------------------------------------------------------------------

    private fun map(l: Loaded, c: SaveFile.Character, x: Float, y: Float, w: Float, h: Float) {
        val m = l.map
        if (m != null) {
            if (ui.wheel != 0f && !ui.modal && ui.hit(x, y, w, h)) zoom = (zoom + if (ui.wheel > 0) 1 else -1).coerceIn(0, ZOOMS.size - 1)
            val v = View(l.key, w.roundToInt(), h.roundToInt(), ZOOMS[zoom], g.scale)
            if (v != wanted) {
                wanted = v
                work { picture = v to m.draw(c.x, c.y, v.scale * v.dpi, (v.w * v.dpi).roundToInt().coerceIn(1, 4096), (v.h * v.dpi).roundToInt().coerceIn(1, 4096)) }
            }
            picture?.let { (of, px) -> picture = null; g.picture(px, (of.w * of.dpi).roundToInt().coerceIn(1, 4096), (of.h * of.dpi).roundToInt().coerceIn(1, 4096)); shown = of }
            val p = shown?.takeIf { it.of == l.key }
            if (p != null) { g.image(x, y, w, h); names(m, c, p.scale, x, y, w, h) }
        } else t.center(s.fDesc, if (File(model.gameDir, "media/maps").isDirectory) "no map of this version here" else "no map", x + w / 2f, y + h / 2f, Theme.dim)
        // the character
        val mx = g.snap(x + w / 2f); val my = g.snap(y + h / 2f)
        g.ring(mx - 13f, my - 13f, 26f, 26f, Theme.bg.a(0.9f), 13f, 4f)
        g.ring(mx - 12f, my - 12f, 24f, 24f, Theme.white, 12f, 1.5f)
        g.rect(mx - 6f, my - 6f, 12f, 12f, Theme.bg, 6f)
        g.rect(mx - 4f, my - 4f, 8f, 8f, Theme.white, 4f)
        g.ring(x, y, w, h, Theme.rule, 0f, 1f)
        if (m != null) for ((k, sign) in listOf("+", "−").withIndex()) {
            val able = if (k == 0) zoom < ZOOMS.size - 1 else zoom > 0
            if (s.button("homeZoom$k", x + w - 32f, y + 8f + k * 27f, 24f, 24f, sign, font = s.fCap, enabled = able)) zoom += if (k == 0) 1 else -1
        }
        val floor = c.z.toInt().let { if (it < 0) " · basement" else if (it == 0) "" else " · floor ${it + 1}" }
        t.draw(s.fLog, t.fit(s.fLog, l.where.ifEmpty { "Position" }, w), x, y + h + 20f, Theme.white)
        t.draw(s.fDesc, t.fit(s.fDesc, "${c.x.toInt()} x ${c.y.toInt()}$floor", w), x, y + h + 38f, Theme.dim)
    }

    /** Towns and places, then streets where there is room; a name that would touch another or the character is left out. */
    private fun names(m: GameMap, c: SaveFile.Character, scale: Float, x: Float, y: Float, w: Float, h: Float) {
        val taken = arrayListOf(floatArrayOf(x + w / 2f - 16f, y + h / 2f - 16f, 32f, 32f), floatArrayOf(x + w - 36f, y, 36f, 64f))
        fun put(text: String, f: Font, sx: Float, sy: Float, down: Boolean, col: Col) {
            val tw = t.width(f, text) + 8f; val th = f.cap + 8f
            val bw = if (down) th else tw; val bh = if (down) tw else th
            val bx = sx - bw / 2f; val by = sy - bh / 2f
            if (bx < x + 2f || by < y + 2f || bx + bw > x + w - 2f || by + bh > y + h - 2f) return
            if (taken.any { bx < it[0] + it[2] && it[0] < bx + bw && by < it[1] + it[3] && it[1] < by + bh }) return
            taken += floatArrayOf(bx, by, bw, bh)
            g.rect(bx, by, bw, bh, Theme.bg.a(0.72f))
            if (down) t.draw(f, text, bx + 4f, by + 4f, col, rot = -1) else t.draw(f, text, bx + 4f, by + bh - 4f, col)
        }
        for (l in m.labels.sortedByDescending { it.town }) {
            if (!l.town && scale < 0.3f) continue
            put(l.text, if (l.town) s.fCap else s.fDesc, x + w / 2f + (l.x - c.x) * scale, y + h / 2f + (l.y - c.y) * scale, false, if (l.town) Theme.white else Theme.caption)
        }
        if (scale < 0.5f) return
        val rx = w / 2f / scale; val ry = h / 2f / scale
        for (n in m.streetNames(c.x - rx, c.y - ry, c.x + rx, c.y + ry)) if (n.length * scale > t.width(s.fDesc, n.text) + 12f)
            put(n.text, s.fDesc, x + w / 2f + (n.x - c.x) * scale, y + h / 2f + (n.y - c.y) * scale, n.down, Theme.grey)
    }

    // --- skills, condition --------------------------------------------------------------------------------------------

    private fun skills(l: Loaded, x: Float, y: Float, w: Float, bottom: Float) {
        val top = s.head(x, y, w, "SKILLS") + 6f
        val fit = ((bottom - top) / ROW).toInt().coerceAtLeast(1)
        val most = maxOf(0, l.skills.size - fit)
        if (ui.wheel != 0f && !ui.modal && ui.hit(x, top, w, bottom - top)) skillScroll -= if (ui.wheel > 0) 1 else -1
        skillScroll = skillScroll.coerceIn(0, most)
        if (l.skills.isEmpty()) t.draw(s.fDesc, "None yet.", x, top + 14f, Theme.dim)
        if (most > 0) t.right(s.fDesc, (if (skillScroll > 0) "↑ $skillScroll  " else "") + if (skillScroll < most) "↓ ${most - skillScroll}" else "", x + w, y, Theme.dim)
        val pip = 7f; val step = 9f
        val px = x + w - 24f - 10 * step
        for ((k, sk) in l.skills.drop(skillScroll).take(fit).withIndex()) {
            val cy = top + k * ROW + ROW / 2f
            t.draw(s.fDesc, t.fit(s.fDesc, sk.name, px - x - 8f), x, cy + s.fDesc.cap / 2f, Theme.grey)
            for (i in 0 until 10) g.rect(px + i * step, cy - pip / 2f, pip, pip, if (i < sk.level) Theme.white else Theme.rowLine)
            t.right(s.fDesc, "${sk.level}", x + w, cy + s.fDesc.cap / 2f, Theme.white)
        }
    }

    private fun condition(c: SaveFile.Character, l: Loaded, xa: Float, y: Float, w: Float, xb: Float) {
        fun v(k: String) = c.stats[k] ?: 0f
        /** [bad]: where the game first shows a moodle for it; the row is white from there on. */
        fun bar(x: Float, k: Int, name: String, part: Float, bad: Boolean) {
            val cy = y + k * ROW + ROW / 2f
            t.draw(s.fDesc, name, x, cy + s.fDesc.cap / 2f, if (bad) Theme.white else Theme.dim)
            val bx = x + 100f; val bw = w - 100f - 46f
            g.rect(bx, cy - 2f, bw, 4f, Theme.rowLine)
            g.rect(bx, cy - 2f, bw * part.coerceIn(0f, 1f), 4f, if (bad) Theme.white else Theme.rule.mix(Theme.caption, 0.5f))
            t.right(s.fDesc, "${(part.coerceIn(0f, 1f) * 100).roundToInt()} %", x + w, cy + s.fDesc.cap / 2f, if (bad) Theme.white else Theme.grey)
        }
        fun word(x: Float, k: Int, name: String, value: String, bad: Boolean) {
            val cy = y + k * ROW + ROW / 2f
            t.draw(s.fDesc, name, x, cy + s.fDesc.cap / 2f, if (bad) Theme.white else Theme.dim)
            t.right(s.fDesc, t.fit(s.fDesc, value, w - 90f), x + w, cy + s.fDesc.cap / 2f, if (bad) Theme.white else Theme.grey)
        }
        bar(xa, 0, "Health", c.health / 100f, c.health <= 80f)
        bar(xa, 1, "Endurance", v("Endurance"), v("Endurance") <= 0.75f)
        bar(xa, 2, "Hunger", v("Hunger"), v("Hunger") > 0.15f)
        bar(xa, 3, "Thirst", v("Thirst"), v("Thirst") > 0.12f)
        bar(xa, 4, "Tiredness", v("Fatigue"), v("Fatigue") > 0.6f)
        word(xa, 5, "Wounds", l.wounds.ifEmpty { "none" }, l.wounds.isNotEmpty())
        val stress = v("Stress") + v("NicotineWithdrawal")
        bar(xb, 0, "Pain", v("Pain") / 100f, v("Pain") > 10f)
        bar(xb, 1, "Panic", v("Panic") / 100f, v("Panic") > 6f)
        bar(xb, 2, "Stress", stress, stress > 0.25f)
        bar(xb, 3, "Unhappiness", v("Unhappiness") / 100f, v("Unhappiness") > 20f)
        bar(xb, 4, "Boredom", v("Boredom") / 100f, v("Boredom") > 25f)
        word(xb, 5, "Weight, heat", "%.0f kg, %.1f °C".format(java.util.Locale.ENGLISH, c.weight, v("Temperature")), false)
    }

    // --- reading ----------------------------------------------------------------------------------------------------

    private fun work(what: () -> Unit) {
        jobs.incrementAndGet()
        worker.execute { try { what() } catch (e: Throwable) { model.log("last save: ${e.message ?: e.javaClass.simpleName}", Tone.BAD) } finally { jobs.decrementAndGet(); model.wake() } }
    }

    /** Reads the save again when it, or the game, is another one than before; looks at most once a second. */
    private fun ask(save: Model.SaveInfo) {
        val now = System.currentTimeMillis()
        val game = model.gameDir
        if (asked.startsWith("${save.dir.path}|${game?.path}|") && now - askedAt < 1000) return
        askedAt = now
        val key = "${save.dir.path}|${game?.path}|${File(save.dir, "players.db").lastModified()}|${File(save.dir, "map_t.bin").lastModified()}"
        if (key == asked) return
        if (!asked.startsWith(save.dir.path + "|")) skillScroll = 0
        asked = key
        work {
            val l = Loaded(key)
            l.clock = SaveFile.clock(save.dir)
            try { l.who = if (File(save.dir, "players.db").exists()) SaveFile.character(save.dir) else null }
            catch (e: Exception) { l.problem = "The character of this save cannot be read." }
            l.who?.let { c -> if (game != null) fill(l, c, game) }
            loaded = l
        }
    }

    private fun fill(l: Loaded, c: SaveFile.Character, game: File) {
        val ui = Words.read(game, "UI"); val ig = Words.read(game, "IG_UI")
        fun name(ids: Map<String, String>, id: String) = ids[id]?.let { ui[it] } ?: Words.plain(id)
        l.job = job(c, game)
        val traits = Words.ids(game, "character_traits.txt")
        l.traits = c.traits.map { name(traits, it) }.sorted().joinToString(", ")
        l.skills = c.skills.filter { it.value > 0 }.map { (id, n) -> Skill(ig["IGUI_perks_${SKILL_TEXT[id] ?: id}"] ?: Words.plain(id), n) }.sortedWith(compareBy({ -it.level }, { it.name }))
        l.wounds = c.wounds.groupBy { it.what }.entries.joinToString(", ") { (what, all) -> if (all.size == 1) "$what, ${ig["IGUI_health_${PARTS[all[0].part]}"]?.lowercase() ?: ""}".trimEnd(',', ' ') else "${all.size} x $what" }
        runCatching { GameMap.read(game, c.x, c.y) }.getOrNull()?.let { l.map = it; l.where = it.where(c.x, c.y) }
    }

    internal companion object {
        /** "Nurse · 12 days survived · 340 zombies killed". */
        fun story(job: String, c: SaveFile.Character) = listOfNotNull(job.takeIf { it.isNotEmpty() }, "${lived(c.hours)} survived",
            "${"%,d".format(java.util.Locale.ENGLISH, c.kills)} zombie${if (c.kills == 1) "" else "s"} killed").joinToString(" · ")

        fun lived(hours: Double): String {
            val d = (hours / 24).toInt(); val h = hours.toInt() % 24
            fun n(k: Int, one: String) = "$k $one${if (k == 1) "" else "s"}"
            return if (d == 0) n(h, "hour") else if (h == 0 || d >= 10) n(d, "day") else "${n(d, "day")} ${n(h, "hour")}"
        }

        /** The game's own date. */
        fun date(c: SaveFile.Clock) = "%d %s %d, %02d:%02d".format(c.day, MONTHS[c.month - 1], c.year, c.hour, c.minute)

        /** The character's job as [game] calls it. */
        fun job(c: SaveFile.Character, game: File) = if (c.job.isEmpty()) "" else Words.ids(game, "character_professions.txt")[c.job]?.let { Words.read(game, "UI")[it] } ?: Words.plain(c.job)

        private const val ROW = 20f
        private const val ROWS = 6
        private val ZOOMS = floatArrayOf(0.12f, 0.2f, 0.35f, 0.6f, 1f, 1.7f, 3f)
        val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
        /** PerkFactory: the skills whose text has another name than their id. */
        val SKILL_TEXT = mapOf("PlantScavenging" to "Foraging", "Lightfoot" to "Lightfooted", "Sneak" to "Sneaking")
        /** BodyPartType's texts. */
        val PARTS = listOf("Left_Hand", "Right_Hand", "Left_Forearm", "Right_Forearm", "Left_Upper_Arm", "Right_Upper_Arm", "Upper_Torso", "Lower_Torso", "Head", "Neck", "Groin",
            "Left_Thigh", "Right_Thigh", "Left_Shin", "Right_Shin", "Left_Foot", "Right_Foot")
    }
}
