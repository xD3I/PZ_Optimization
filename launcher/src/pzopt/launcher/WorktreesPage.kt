package pzopt.launcher

import java.io.File
import kotlin.math.abs

/**
 * The WORKTREES tab: the main game and every worktree with its game build, mods and saves; USE turns the whole launcher
 * (PLAY, SAVES, the report) to one; NEW WORKTREE makes one out of a game version, a set of mods and a set of saves.
 */
class WorktreesPage(private val ui: Ui, private val model: Model, private val s: Screen) {
    private val g = ui.g
    private val t = ui.t
    private val wts get() = model.worktrees

    /** A dialog is open: it takes the pointer. */
    val open: Boolean get() = creating || doomed != null || image.open

    private var sel: String? = null     // the selected row: a worktree's folder, null = the main game
    private var scroll = 0

    private val image = NativePage(ui, model, s, this)

    // --- the tab -----------------------------------------------------------------------------------------------

    fun page(x0: Float, x1: Float, top: Float, h: Float) {
        val w = x1 - x0
        wts.lastMade?.let { sel = it; wts.lastMade = null }
        val envs = model.envInfos()
        if (envs.none { it.worktree?.dir?.path == sel }) sel = null

        var y = s.head(x0, top, w, tr("GAME WORKTREES"))
        val bw = 190f
        val job = wts.job
        if (s.button("wtNew", x1 - bw, y + 16f, bw, 40f, tr("NEW WORKTREE"), primary = job == null, enabled = job == null)) openNew(null)
        var ty = y + 28f
        for (line in s.wrap(s.fDesc, tr("Each worktree is a game of its own: its version, its mods, its saves and settings. ") +
            tr("Steam updates only the main game."), w - bw - 40f).take(3)) {
            t.draw(s.fDesc, line, x0, ty, Theme.grey); ty += 18f
        }
        y += 78f
        if (job != null) {
            y = progress(job, x0, y, w)
        } else {
            val root = wts.root(model.mainGame)
            t.draw(s.fDesc, t.fit(s.fDesc, tr("New ones go to {0} · {1} free", Model.home(root), Model.mb(wts.freeSpace(root))), w - 180f), x0, y + 12f, Theme.dim)
            if (s.secondary("wtRoot", x1, y + 8f, tr("CHOOSE FOLDER…"))) model.chooseWorktreeRoot()
            y += 44f
        }

        val less = maxOf(0f, 800f - w)      // a narrow window: the names give way
        val cGame = x0 + 330f - less; val cMods = x0 + 420f - less; val cSaves = x0 + 500f - less; val cPlayed = x0 + 580f - less
        val actW = 96f
        y = s.head(x0, y, w, tr("NAME"))
        t.draw(s.fCap, tr("GAME"), cGame, y - 11f, Theme.caption)
        t.draw(s.fCap, tr("MODS ON"), cMods, y - 11f, Theme.caption)
        t.draw(s.fCap, tr("SAVES"), cSaves, y - 11f, Theme.caption)
        t.draw(s.fCap, tr("PLAYED"), cPlayed, y - 11f, Theme.caption)
        val detailH = DETAIL
        val rowH = 52f
        val fit = ((h - 36f - detailH - 40f - y) / rowH).toInt().coerceAtLeast(1)
        val maxScroll = maxOf(0, envs.size - fit)
        if (ui.wheel != 0f && !ui.modal && ui.hit(x0, y, w, fit * rowH)) scroll -= wheelSteps()
        scroll = scroll.coerceIn(0, maxScroll)
        for ((k, e) in envs.drop(scroll).take(fit).withIndex()) {
            val ry = y + k * rowH
            val cy = ry + rowH / 2f
            val path = e.worktree?.dir?.path
            val inUse = path == model.worktree?.dir?.path
            val isSel = path == sel
            val (hov, click) = ui.interact("wt$path", x0, ry, w - actW - 8f, rowH)
            if (isSel) g.rect(x0, ry, w, rowH, Theme.raised)
            else if (hov > 0.01f) g.rect(x0, ry, w, rowH, Theme.raised.a(hov * 0.6f))
            if (isSel) g.rect(x0, ry, 3f, rowH, Theme.white)
            if (click) sel = path
            t.draw(s.fName, t.fit(s.fName, e.name, cGame - x0 - 28f), x0 + 14f, cy - 2f, if (inUse) Theme.white else Theme.grey.mix(Theme.white, hov))
            val under = if (e.worktree == null) tr("Steam keeps it up to date") else {
                val from = e.worktree.from
                val builtIn = from in setOf("Main game", "Steam download", "Folder") && envs.none { it.worktree?.name == from }
                tr("from {0}", if (builtIn) tr(from) else from) + (e.worktree.created?.let { ", ${s.day(it)}" } ?: "")
            }
            t.draw(s.fDesc, t.fit(s.fDesc, under, cGame - x0 - 28f), x0 + 14f, cy + 15f, Theme.dim)
            val base = cy + s.fLog.cap / 2f
            t.draw(s.fLog, e.build ?: "?", cGame, base, if (inUse) Theme.white else Theme.grey)
            t.draw(s.fLog, if (e.modsOn == 0) "—" else "${e.modsOn}", cMods, base, Theme.grey)
            t.draw(s.fLog, if (e.saves == 0) "—" else "${e.saves}", cSaves, base, Theme.grey)
            val running = e.worktree != null && wts.running(e.worktree)
            t.draw(s.fLog, if (running) tr("running") else if (e.lastPlayed == 0L) tr("never") else s.ago(e.lastPlayed), cPlayed, base,
                if (running) Theme.white else Theme.grey)
            if (inUse) t.center(s.fCap, tr("IN USE"), x1 - actW / 2f, cy + s.fCap.cap / 2f, Theme.white)
            else if (s.button("wtUse$path", x1 - actW, cy - 14f, actW, 28f, tr("USE"), font = s.fCap)) { sel = path; model.use(e.worktree) }
            g.rect(x0, ry + rowH - 1f, w, 1f, Theme.rowLine)
        }
        val shown = minOf(fit, envs.size)
        if (scroll > 0) t.right(s.fDesc, tr("↑ {0} more", scroll), x1, y - 24f, Theme.dim)
        val below = envs.size - scroll - fit
        if (below > 0) t.right(s.fDesc, tr("↓ {0} more", below), x1, y + shown * rowH + 16f, Theme.dim)

        detail(envs.first { it.worktree?.dir?.path == sel }, x0, h - 36f - detailH, w)
    }

    private fun wheelSteps() = (if (ui.wheel > 0) 1 else -1) * maxOf(1, abs(ui.wheel).toInt())

    internal fun progress(j: Job, x: Float, y: Float, w: Float): Float {
        ui.animating = true
        val deleting = j.verb == "DELETING"
        val adv = t.draw(s.fCap, "${tr(j.verb)}  ", x, y + 4f, Theme.caption)
        t.draw(s.fCap, t.fit(s.fCap, j.name + "  " + if (deleting) tr("{0} files", j.done.get()) else
            "${(j.fraction * 100).toInt()} %  ${tr(j.stage)}" + if (j.cancelled) tr(", cancelling") else "", w - adv - 110f), x + adv, y + 4f, Theme.white)
        if (!deleting && s.secondary("wtCancel", x + w, y - 2f, tr("CANCEL"))) j.cancelled = true
        g.rect(x, y + 18f, w, 4f, Theme.rowLine)
        if (!deleting) g.rect(x, y + 18f, w * j.fraction, 4f, Theme.white)
        return y + 44f
    }

    /** The selected row: what is in it and what can be done with it. */
    private fun detail(e: Model.EnvInfo, x: Float, top: Float, w: Float) {
        val wt = e.worktree
        var y = s.head(x, top, w, t.fit(s.fCap, e.name, w - 20f)) + 28f
        val lx = x + 130f
        fun line(k: String, v: String, c: Col = Theme.grey) {
            t.draw(s.fDesc, k, x, y, Theme.dim)
            t.draw(s.fDesc, t.fit(s.fDesc, v, w - 130f), lx, y, c)
            y += 22f
        }
        line(tr("Game"), tr("{0} · revision {1} · ", e.build ?: "?", e.revision ?: "?") +
            (e.pzopt?.let { "PZ Optimization $it" } ?: if (e.build?.startsWith("41.") == true) tr("stock: PZ Optimization is for Build 42") else tr("stock, no PZ Optimization")), Theme.white)
        line(tr("Game folder"), (e.game?.let { Model.home(it) } ?: tr("missing")) + when {
            wt == null -> ""
            wt.shared > 0 -> tr(" · {0} shared with other worktrees", Model.mb(wt.shared))
            else -> ""
        })
        line(tr("Saves, mods"), Model.home(e.zomboid))
        if (wt == null) line(tr("Workshop"), tr("the subscribed mods are its mods"))
        else {
            t.draw(s.fDesc, tr("Workshop"), x, y, Theme.dim)
            val v = s.switch("wtShop", lx, y - 15f, wt.workshopShared)
            t.draw(s.fDesc, t.fit(s.fDesc, if (wt.workshopShared) tr("with Steam: the subscribed mods too, and those a server brings") else
                tr("only its own mods; servers that use Workshop mods need this on"), w - 130f - Screen.TOGGLE - 12f), lx + Screen.TOGGLE + 12f, y, if (wt.workshopShared) Theme.white else Theme.grey)
            if (v != wt.workshopShared) model.shareWorkshop(wt, v)
            y += 25f
        }
        if (wt != null) { sandboxRow(wt, x, lx, y, w); y += 25f }
        image.row(wt, x, lx, y, w); y += 25f
        if (wt != null) shortcutRow(wt, x, lx, y, w)
        y = top + DETAIL - 42f
        val gap = 8f; val bw = (w - 4 * gap) / 5f
        if (s.button("wtShow", x, y, bw, 38f, tr("SHOW FOLDER"))) (wt?.dir ?: e.game)?.let { model.reveal(it) }
        if (s.button("wtFrom", x + bw + gap, y, bw, 38f, tr("NEW FROM THIS"), enabled = wts.job == null && e.game != null)) openNew(e)
        if (wt != null && s.button("wtDelete", x + 4 * (bw + gap), y, bw, 38f, tr("DELETE…"), enabled = wts.job == null)) {
            doomed = wt
            ui.set("wtdel.open", 0f)
        }
        if (s.button("wtMods", x + 2 * (bw + gap), y, bw, 38f, tr("MODS"), enabled = e.game != null)) {
            if (wt?.dir != model.worktree?.dir) model.use(wt)
            s.show(Screen.MODS)
        }
        if (s.button("wtConfig", x + 3 * (bw + gap), y, bw, 38f, tr("CONFIGURE"), enabled = e.game != null)) {
            if (wt?.dir != model.worktree?.dir) model.use(wt)
            s.show(Screen.CONFIG)
        }
    }

    /** SANDBOX, and what it lets through; only games started with Direct run in it. */
    private fun sandboxRow(wt: Worktree, x: Float, lx: Float, y: Float, w: Float) {
        t.draw(s.fDesc, tr("Sandbox"), x, y, Theme.dim)
        if (!model.os.startsWith("linux")) { t.draw(s.fDesc, tr("Linux only so far: its game can reach your files"), lx, y, Theme.grey); return }
        var sx = lx
        fun item(key: String, label: String, on: Boolean) {
            val v = s.switch("wtBox$key", sx, y - 15f, on)
            sx += Screen.TOGGLE + 10f
            sx += t.draw(s.fDesc, t.fit(s.fDesc, label, x + w - sx), sx, y, if (on) Theme.white else Theme.grey) + 26f
            if (v != on) model.setWorktree(wt, key, v)
        }
        item("sandbox", if (wt.sandbox) tr("on with Direct") else tr("off"), wt.sandbox)
        if (!wt.sandbox) { t.draw(s.fDesc, t.fit(s.fDesc, tr("its mods and servers can reach your files"), x + w - sx), sx, y, Theme.white); return }
        val bad = model.sandboxProblem
        if (bad != null) { t.draw(s.fDesc, t.fit(s.fDesc, bad, x + w - sx), sx, y, Theme.white); return }
        item("network", tr("network"), wt.network)
        item("x11", tr("X11 (reads other apps)"), wt.x11)
    }

    /** What starts this worktree without the launcher's window: an icon on the desktop, an entry in Steam's library. */
    private fun shortcutRow(wt: Worktree, x: Float, lx: Float, y: Float, w: Float) {
        t.draw(s.fDesc, tr("Shortcuts"), x, y, Theme.dim)
        val sc = model.shortcuts
        sc.problem?.let { t.draw(s.fDesc, it, lx, y, Theme.grey); return }
        val st = sc.state(wt)
        var sx = lx
        fun item(id: String, label: String, on: Boolean, can: Boolean, change: (Boolean) -> Unit) {
            val v = s.switch("wtCut$id", sx, y - 15f, on, enabled = can && !sc.busy)
            sx += Screen.TOGGLE + 10f
            sx += t.draw(s.fDesc, t.fit(s.fDesc, label, x + w - sx), sx, y, if (on) Theme.white else Theme.grey) + 26f
            if (v != on) change(v)
        }
        item("Desk", tr("on the desktop"), st.desktop, true) { model.shortcut(wt, false, it) }
        item("Steam", if (st.noSteam != null) st.noSteam else if (st.waits) tr("in Steam (restart Steam)") else tr("in Steam"), st.steam, st.noSteam == null) { model.shortcut(wt, true, it) }
    }

    // --- the dialogs -------------------------------------------------------------------------------------------

    fun dialogs(w: Float, h: Float) {
        if (creating) newDialog(w, h)
        doomed?.let { deleteDialog(it, w, h) }
        if (!creating && doomed == null) image.dialog(w, h)
    }

    /** Test runs: the dialog of the worktree in use. */
    internal fun showImage() { model.worktree?.let { image.show(it) } }

    internal fun sheet(w: Float, h: Float, pw: Float, ph: Float, open: Float): Pair<Float, Float> {
        g.rect(0f, 0f, w, h, Col(0f, 0f, 0f, 0.66f * open))
        val px = (w - pw) / 2f
        val py = (h - ph) / 2f + (1f - open) * 14f
        g.glow(px, py + 12f, pw, ph, Col(0f, 0f, 0f, 0.6f * open), 0f, 40f)
        g.rect(px, py, pw, ph, Theme.bg)
        g.ring(px, py, pw, ph, Theme.rule, 0f, 1f)
        return px to py
    }

    // --- delete ------------------------------------------------------------------------------------------------

    private var doomed: Worktree? = null

    private fun deleteDialog(wt: Worktree, w: Float, h: Float) {
        ui.inPopup = true
        val open = ui.ease("wtdel.open", 1f, 16f)
        val pw = 680f; val ph = 250f; val pad = 36f
        val (px, py) = sheet(w, h, pw, ph, open)
        val x = px + pad
        val cw = pw - 2 * pad
        t.draw(s.fBig, tr("DELETE {0}", t.fit(s.fBig, wt.name, cw - t.width(s.fBig, tr("DELETE {0}", "")))), x, py + pad + 30f, Theme.white)
        val saves = model.saves(wt.zomboid)
        val running = wts.running(wt)
        val text = if (running) tr("Its game is running: quit it first.") else
            tr("Its game, mods, settings, shortcuts and save backups are deleted") + (when (saves.size) {
                0 -> tr("; it holds no save.")
                1 -> tr(", with its save {0}.", saveDisplayName(saves[0]))
                else -> tr(", with its {0} saves: {1}{2}.", saves.size, saves.take(3).joinToString(", ", transform = ::saveDisplayName), if (saves.size > 3) "…" else "")
            }) + tr(" This cannot be undone. The main game and the other worktrees are not touched.")
        var y = py + pad + 70f
        for (l in s.wrap(s.fDesc, text, cw).take(4)) { t.draw(s.fDesc, l, x, y, Theme.grey); y += 19f }
        val by = py + ph - pad - 42f
        val bw = 170f
        if (s.button("wtDelNo", x + cw - 2 * bw - 10f, by, bw, 42f, tr("KEEP IT"), primary = true)) doomed = null
        if (s.button("wtDelYes", x + cw - bw, by, bw, 42f, tr("DELETE"), enabled = !running)) { doomed = null; model.deleteWorktree(wt) }
        val inside = ui.hit(px, py, pw, ph)
        if (ui.escape || (ui.pressed && !inside)) { doomed = null; ui.pressed = false }
        ui.inPopup = false
    }

    // --- new worktree ------------------------------------------------------------------------------------------

    private var creating = false
    private var name = ""
    private var nameTouched = false      // until then the name follows the version, and typing replaces it
    private var sources: List<Source> = emptyList()
    private var src = 0
    private var srcScroll = 0
    private var mods = ModChoice.ACTIVE
    private var saves: List<File> = emptyList()
    private var infos: Map<File, Model.SaveInfo> = emptyMap()
    private val picked = LinkedHashSet<String>()
    private var saveScroll = 0
    private var settings = true
    private var share = true

    /** Opens the dialog, the source preset to [from] (else the game in use). */
    internal fun openNew(from: Model.EnvInfo?) {
        wts.forgetMods()
        sources = model.worktreeSources()
        if (sources.isEmpty()) return model.log(tr("no game folder to make a worktree from: choose one in VERSIONS"), Tone.BAD)
        val want = if (from != null) from.game else model.gameDir
        srcScroll = 0
        nameTouched = false
        mods = ModChoice.ACTIVE
        settings = true
        share = true
        pickSource(sources.indexOfFirst { it.game == want }.coerceAtLeast(0))
        creating = true
        ui.set("wtnew.open", 0f)
    }

    private fun pickSource(i: Int) {
        val before = sources.getOrNull(src)?.zomboid
        src = i
        val s0 = sources[i]
        if (!nameTouched) name = wts.suggestName(model.gameVersion(s0.game).second, model.mainGame)
        picked.removeAll { wts.saveProblem(File(it), s0.game) != null }
        if (before != s0.zomboid || picked.isEmpty() || !creating) {
            infos = model.saves(s0.zomboid).associateWith(model::saveInfo)
            saves = infos.values.sortedByDescending { it.lastPlayed }.map { it.dir }
            picked.clear()
            saves.firstOrNull { wts.saveWorld(it) > 0 && wts.saveProblem(it, s0.game) == null }?.let { picked += it.path }   // the last one played it can load
            saveScroll = 0
        }
    }

    private fun newDialog(w: Float, h: Float) {
        ui.inPopup = true
        val open = ui.ease("wtnew.open", 1f, 16f)
        val pad = 36f
        val pw = minOf(940f, w - 2 * 72f)
        val srcRows = minOf(3, sources.size)
        val rowS = 36f; val rowV = 64f
        val fixed = pad + 44f + 24f + 60f + (11f + srcRows * rowS + 24f + 30f) + (11f + 12f + 34f + 24f + 30f) + (11f + 32f) + (11f + 46f + 20f) + 42f + pad
        val vRows = ((h - 40f - fixed) / rowV).toInt().coerceIn(2, 5)
        val ph = fixed + vRows * rowV
        val (px, py) = sheet(w, h, pw, ph, open)
        val x = px + pad
        val cw = pw - 2 * pad
        val source = sources[src]

        var y = py + pad + 30f
        t.draw(s.fBig, tr("NEW WORKTREE"), x, y, Theme.white)
        var close = s.secondary("wtnewClose", x + cw, y - 15f, tr("CLOSE  ESC"))
        y += 14f + 24f

        nameField(x, y, cw, 38f)
        y += 60f

        // the game version: the folders known, one row each
        val hy = y + s.fCap.cap
        y = s.head(x, hy, cw, tr("GAME VERSION"))
        if (s.secondary("wtSrcAdd", x + cw, hy - s.fCap.cap / 2f, tr("CHOOSE FOLDER…"))) model.addGameFolder()?.let { dir ->
            sources = model.worktreeSources()
            pickSource(sources.indexOfFirst { it.game == dir }.coerceAtLeast(0))
            srcScroll = maxOf(0, src - srcRows + 1)
        }
        if (ui.wheel != 0f && ui.hit(x, y, cw, srcRows * rowS)) srcScroll -= wheelSteps()
        srcScroll = srcScroll.coerceIn(0, sources.size - srcRows)
        for (k in 0 until srcRows) {
            val i = srcScroll + k
            val so = sources[i]
            val cy = y + rowS / 2f
            val (hov, click) = ui.interact("wtSrc$i", x, y, cw, rowS)
            if (hov > 0.01f) g.rect(x, y, cw, rowS, Theme.raised.a(hov))
            dot(x + 2f, cy, i == src, hov)
            val on = if (i == src) Theme.white else Theme.grey.mix(Theme.white, hov)
            val (rev, build) = model.gameVersion(so.game)
            t.draw(s.fName, build ?: "?", x + 30f, cy + s.fName.cap / 2f, on)
            t.draw(s.fLog, t.fit(s.fLog, if (so.worktree == null) tr(so.label) else so.label, 200f), x + 120f, cy + s.fLog.cap / 2f, on)
            t.draw(s.fDesc, t.fit(s.fDesc, Model.home(so.game), cw - 340f - 120f), x + 340f, cy + s.fDesc.cap / 2f, Theme.dim)
            t.right(s.fDesc, rev ?: "", x + cw, cy + s.fDesc.cap / 2f, Theme.dim)
            if (click) pickSource(i)
            g.rect(x, y + rowS - 1f, cw, 1f, Theme.rowLine)
            y += rowS
        }
        val more = sources.size - srcScroll - srcRows
        t.draw(s.fDesc, t.fit(s.fDesc, (if (more > 0) tr("↓ {0} more. ", more) else "") +
            tr("Another version: Steam > Properties > Betas, let it download, then make a worktree of it."), cw - 130f), x, y + 18f, Theme.dim)
        if (s.secondary("wtSteam", x + cw, y + 14f, tr("OPEN STEAM"))) model.openUrl("steam://gameproperties/108600")
        y += 24f + 30f

        // mods
        val all = wts.mods(source)
        val pickedSaves = saves.filter { it.path in picked }
        val (folders, missing) = if (all == null) emptyList<ModFolder>() to emptyList() else wts.pickMods(mods, all, source.zomboid, pickedSaves)
        y = s.head(x, y + s.fCap.cap - 11f, cw, tr("MODS")) + 12f
        val sharedOk = source.worktree == null || source.worktree.workshopShared
        val choices = listOf(ModChoice.NONE to tr("NONE"), ModChoice.ACTIVE to tr("ACTIVE"), ModChoice.ALL to tr("ALL")) +
            if (sharedOk) listOf(ModChoice.WORKSHOP to tr("STEAM WORKSHOP")) else emptyList()
        mods = choices[s.choice("wtMods", x, y, cw, 34f, choices.map { it.second }, choices.indexOfFirst { it.first == mods }.coerceAtLeast(0), s.fButton)].first
        y += 34f
        val modNote = when {
            all == null && mods != ModChoice.NONE -> tr("reading the mods…")
            mods == ModChoice.NONE -> tr("A vanilla game. A save that needs mods will say so.")
            mods == ModChoice.ACTIVE -> tr("Copies {0} mod{1}: the ones switched on, the ticked saves' and what they need.", folders.size, plural(folders.size)) +
                if (missing.isNotEmpty()) tr(" Not found: {0}{1}.", missing.take(3).joinToString(", "), if (missing.size > 3) ", +${missing.size - 3}" else "") else ""
            mods == ModChoice.ALL -> tr("Copies all {0} mods; they stay at today's versions, whatever the Workshop updates.", folders.size)
            else -> tr("Not isolated: every subscribed mod, updated by Steam. For servers that bring Workshop mods.")
        }
        t.draw(s.fDesc, t.fit(s.fDesc, modNote, cw), x, y + 22f, Theme.dim)
        y += 24f + 30f

        // saves: a tick each
        y = s.head(x, y + s.fCap.cap - 11f, cw, tr("SAVES") + if (saves.isEmpty()) "" else tr("  {0} of {1}", picked.size, saves.size))
        val loadable = saves.filter { wts.saveProblem(it, source.game) == null }
        if (loadable.isNotEmpty() && s.secondary("wtAll", x + cw, y - 11f - s.fCap.cap / 2f, if (picked.size == loadable.size) tr("NONE") else tr("ALL"))) {
            if (picked.size == loadable.size) picked.clear() else loadable.forEach { picked += it.path }
        }
        val rest = saves.size - saveScroll - vRows
        if (rest > 0) t.right(s.fDesc, tr("↓ {0} more", rest), x + cw - 70f, y - 12f, Theme.dim)
        if (saves.isEmpty()) t.draw(s.fDesc, tr("No save in {0}.", Model.home(File(source.zomboid, "Saves"))), x, y + 22f, Theme.dim)
        if (ui.wheel != 0f && ui.hit(x, y, cw, vRows * rowV)) saveScroll -= wheelSteps()
        saveScroll = saveScroll.coerceIn(0, maxOf(0, saves.size - vRows))
        for ((k, sv) in saves.drop(saveScroll).take(vRows).withIndex()) {
            val ry = y + k * rowV
            val cy = ry + rowV / 2f
            val on = sv.path in picked
            val no = wts.saveProblem(sv, source.game)   // this version cannot load it
            val (hov, click) = ui.interact("wtSave${sv.path}", x, ry, cw, rowV, no == null)
            if (hov > 0.01f) g.rect(x, ry, cw, rowV, Theme.raised.a(hov))
            if (no == null) tick(x + 2f, cy, on, hov)
            val i = infos.getValue(sv)
            val faint = Theme.dim.mix(Theme.rule, 0.5f)
            val ts = rowV - 12f
            if (!s.thumbs.draw(i.thumb, x + 30f, ry + 6f, ts, ts, Theme.white.a(if (no != null) 0.35f else 0.9f))) g.ring(x + 30f, ry + 6f, ts, ts, Theme.rowLine, 0f, 1f)
            val sx = x + 30f + ts + 16f
            val end = no ?: wts.size(listOf(sv))?.let { Model.mb(it) } ?: "…"
            t.right(s.fDesc, end, x + cw, ry + 20f, Theme.dim)
            t.draw(s.fLog, t.fit(s.fLog, i.name, x + cw - sx - t.width(s.fDesc, end) - 20f), sx, ry + 20f,
                if (no != null) faint else if (on) Theme.white else Theme.grey.mix(Theme.white, hov))
            val c = s.cards.of(i, source.game)
            t.draw(s.fDesc, t.fit(s.fDesc, c?.who ?: tr("reading…"), x + cw - sx), sx, ry + 37f, if (no != null || c == null) faint else Theme.grey)
            t.draw(s.fDesc, t.fit(s.fDesc, listOfNotNull(i.modeLabel, tr("played {0}", s.ago(i.lastPlayed)), c?.date, if (i.mods > 0) tr("{0} mod{1}", i.mods, plural(i.mods)) else null).joinToString(" · "), x + cw - sx),
                sx, ry + 53f, if (no != null) faint else Theme.dim)
            if (click) { if (on) picked -= sv.path else picked += sv.path }
            g.rect(x, ry + rowV - 1f, cw, 1f, Theme.rowLine)
        }
        y += vRows * rowV
        y += 32f

        // the rest: settings; the store for what the disk cannot clone
        val root = wts.root(model.mainGame)
        val clones = wts.canClone(source.game, root)
        y = s.head(x, y + s.fCap.cap - 11f, cw, tr("ALSO"))
        settings = s.switch("wtSettings", x, y + 12f, settings)
        t.draw(s.fLog, tr("Game options and key bindings"), x + Screen.TOGGLE + 14f, y + 23f + s.fLog.cap / 2f, Theme.white)
        val far = folders.any { !wts.sameDisk(it.dir, root) }
        val canShare = (clones == false || far) && wts.canShare(root)
        if (canShare) {
            val x2 = x + cw / 2f
            share = s.switch("wtLink", x2, y + 12f, share)
            t.draw(s.fLog, t.fit(s.fLog, tr("Share files, saves disk space"), cw / 2f - Screen.TOGGLE - 14f), x2 + Screen.TOGGLE + 14f, y + 23f + s.fLog.cap / 2f, Theme.white)
            if (ui.hit(x2, y + 4f, cw / 2f, 38f)) tip(tr("Equal files are kept once for all worktrees: one edited by hand changes in all."), x + cw, y + 2f)
        }
        val shares = canShare && share

        // foot: what it takes, CREATE
        val fy = py + ph - pad - 42f
        val bw = 200f
        val gameSize = wts.size(listOf(source.game))
        val sharedSize = if (shares && wts.sameDisk(source.game, root)) wts.size(wts.sharedDirs(source.game)) else 0L
        // what cannot be cloned is copied: everything, or only what comes from another disk
        fun costs(d: File) = clones != true || !wts.sameDisk(d, root)
        fun free(m: ModFolder) = shares && wts.sameDisk(m.dir, root) && (m.item != null || source.worktree != null)   // all but its scripts
        val modSize = if (all == null) null else wts.size(folders.filter { costs(it.dir) && !free(it) }.map { it.dir })
        val saveSize = wts.size(pickedSaves.filter(::costs))
        val free = wts.freeSpace(root)
        val need = if (gameSize == null || sharedSize == null || modSize == null || saveSize == null) null
            else (if (clones == true) 0L else maxOf(0L, gameSize - sharedSize)) + modSize + saveSize
        val sourceRuns = pickedSaves.isNotEmpty() && (source.worktree?.let { wts.running(it) } ?: model.gameRunning())
        val problem = wts.nameProblem(name, model.mainGame) ?: when {
            sourceRuns -> tr("The game is running: quit it, or leave the saves out.")
            need != null && need > free && !shares -> tr("Not enough room: {0} needed, {1} free in {2}.", Model.mb(need), Model.mb(free), Model.home(root))
            else -> null
        }
        val foot = problem ?: (when {
            need == null -> tr("Measuring…")
            clones == true -> tr("The game takes no room until files change") + if (need > 0) tr(", mods and saves {0}", Model.mb(need)) else ""
            shares -> tr("Takes up to {0}, less what other worktrees have already", Model.mb(need))
            else -> tr("Takes {0}", Model.mb(need))
        } + tr(" · {0} free in {1}", Model.mb(free), Model.home(root)))
        for ((k, l) in s.wrap(s.fDesc, foot, cw - bw - 30f).take(2).withIndex())
            t.draw(s.fDesc, l, x, fy + 18f + k * 17f, if (problem != null) Theme.white else Theme.dim)
        val ok = problem == null
        val create = s.button("wtCreate", x + cw - bw, fy, bw, 42f, tr("CREATE"), primary = ok, enabled = ok) || (ok && ui.enter)
        if (create) {
            if (model.linksDry) model.log(tr("dry run: would make {0} from {1}: {2} mods, {3} saves", File(root, wts.slug(name)).path, if (source.worktree == null) tr(source.label) else source.label, folders.size, picked.size))
            else wts.create(NewWorktree(name, source, mods, pickedSaves, settings, share))
            close = true
        }

        val inside = ui.hit(px, py, pw, ph)
        if (ui.escape || (ui.pressed && !inside)) { close = true; ui.pressed = false }
        if (close) creating = false
        ui.inPopup = false
    }

    private fun plural(n: Int) = if (n == 1) "" else "s"

    /** The name: the dialog's one text field, so it always takes the keys. */
    private fun nameField(x: Float, y: Float, w: Float, h: Float) {
        if (ui.typed.isNotEmpty()) { name = ((if (nameTouched) name else "") + ui.typed).take(40); nameTouched = true }
        if (ui.backspace > 0) { name = if (nameTouched) name.dropLast(ui.backspace) else ""; nameTouched = true }
        val lw = 80f
        val cy = y + h / 2f
        t.draw(s.fCap, tr("NAME"), x, cy + s.fCap.cap / 2f, Theme.caption)
        g.rect(x + lw, y, w - lw, h, Theme.bg)
        g.ring(x + lw, y, w - lw, h, Theme.rule, 0f, 1f)
        val tx = x + lw + 14f
        val base = cy + s.fName.cap / 2f
        val tw = t.width(s.fName, name)
        if (!nameTouched && name.isNotEmpty()) g.rect(tx - 3f, cy - 11f, tw + 6f, 22f, Theme.rule)   // selected: typing replaces it
        t.draw(s.fName, name, tx, base, Theme.white)
        if (nameTouched || name.isEmpty()) g.rect(tx + tw + 2f, cy - 10f, 1.5f, 20f, Theme.white)
        val slug = wts.slug(name)
        if (slug.isNotEmpty() && slug != name.trim()) t.right(s.fDesc, tr("folder {0}", slug), x + w - 14f, cy + s.fDesc.cap / 2f, Theme.dim)
    }

    private fun dot(x: Float, cy: Float, on: Boolean, hov: Float) {
        g.ring(x, cy - 8f, 16f, 16f, Theme.rule.mix(Theme.caption, maxOf(hov, if (on) 1f else 0f)), 0f, 1f)
        if (on) g.rect(x + 4f, cy - 4f, 8f, 8f, Theme.white)
    }

    internal fun tick(x: Float, cy: Float, on: Boolean, hov: Float) {
        if (on) g.rect(x, cy - 8f, 16f, 16f, Theme.white)
        else g.ring(x, cy - 8f, 16f, 16f, Theme.rule.mix(Theme.caption, hov), 0f, 1f)
        if (on) t.icon(s.icCheck, x + 8f - s.icCheck.size / 2f, cy - s.icCheck.size / 2f, Theme.ink)
    }

    private fun tip(text: String, xr: Float, yb: Float) {
        val tw = t.width(s.fDesc, text) + 24f
        g.rect(xr - tw, yb - 28f, tw, 26f, Theme.raisedHi)
        g.ring(xr - tw, yb - 28f, tw, 26f, Theme.rule, 0f, 1f)
        t.draw(s.fDesc, text, xr - tw + 12f, yb - 15f + s.fDesc.cap / 2f, Theme.white)
    }

    private companion object { const val DETAIL = 261f }
}
