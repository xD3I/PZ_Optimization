package pzopt.launcher

import java.io.File
import java.text.BreakIterator
import java.util.Locale
import kotlin.math.pow

/**
 * The launcher's one screen in the README / Workshop card template (Martian Mono, white = ours, grey = stock):
 * the black strip on the left (label reading top to bottom, link icons at its foot), the main section in the
 * middle, the play settings in a sidebar on the right with PLAY at its foot.
 */
class Screen(private val ui: Ui, private val model: Model) {
    private val g = ui.g
    private val t = ui.t
    internal val thumbs = Thumbs(g)
    internal val cards = SaveCards(model)
    private val worktrees = WorktreesPage(ui, model, this)
    private val mods = ModsPage(ui, model, this, worktrees)
    internal val nav = Nav(ui, model, this)
    internal val home = HomePage(ui, model, this)
    private val config = ConfigPage(ui, model, this, worktrees)

    private val mono = Face("/fonts/MartianMono-sWdRg.ttf")
    // Sizes are the cards' sizes at 630 px scaled to the window (x ~4/3).
    private val fStrip = Font(mono, 56f)
    private val fStripSmall = Font(mono, 44f)
    internal val fBig = Font(mono, 40f)
    internal val fMid = Font(mono, 27f)
    private val fPlay = Font(mono, 38f)
    internal val fLine = Font(mono, 16f)
    internal val fName = Font(mono, 16f)
    internal val fCap = Font(mono, 13.5f)
    internal val fDesc = Font(mono, 12f)
    internal val fButton = Font(mono, 14f)
    internal val fLog = Font(mono, 12.5f)
    private val fBtnWait = Font(mono, 24f)
    val fonts = listOf(fStrip, fStripSmall, fBig, fMid, fPlay, fLine, fName, fCap, fDesc, fButton, fLog, fBtnWait)

    private val icGithub = Icon("github", 24f)
    private val icDiscord = Icon("discord", 24f)
    private val icSteam = Icon("steam", 24f)
    private val icSteamPlay = Icon("steam", 34f)
    private val icGithubSmall = Icon("github", 14f)
    internal val icChevron = Icon("chevron", 14f)
    internal val icCheck = Icon("check", 16f)
    val icons = listOf(icGithub, icDiscord, icSteam, icSteamPlay, icGithubSmall, icChevron, icCheck)

    private class Tab(val label: String, val short: String, val title: String)
    private val tabList = listOf(
        Tab(tr("HOME"), tr("HOME"), tr("Home")),
        Tab(tr("VERSIONS"), tr("VERSIONS"), tr("Versions")),
        Tab(tr("WORKTREES"), tr("WORKTREES"), tr("Game worktrees")),
        Tab(tr("MODS"), tr("MODS"), tr("Mods")),
        Tab(tr("SAVES"), tr("SAVES"), tr("Saves")),
        Tab(tr("MOD CONFIGURATION"), tr("MOD CONFIG"), tr("Mod configuration")),
    )
    private var tab = 0
    /** Something is still being read (screenshots wait for it). */
    internal val busy get() = home.busy || cards.busy
    internal fun show(i: Int) { tab = i }
    internal fun newWorktree() { if (model.worktrees.job == null) worktrees.openNew(null) }

    fun draw(w: Float, h: Float, time: Float) {
        ui.modal = reportOpen || worktrees.open || mods.open || config.open
        now = time
        model.tick()
        model.menu.tick(tab == CONFIG)
        g.rect(0f, 0f, w, h, Theme.bg)
        val sideX = w - SIDE
        val x0 = STRIP + 36f
        val x1 = sideX - 36f
        crumbs(x0, x1, 40f)
        tabs(x0, x1, 54f, 40f)
        if (tab == 0) {
            home.page(nav.draw("home", x0, 134f, h - 36f, nav.games()), x1, 134f, h)
        } else if (tab == 1) {
            versionsPage(nav.draw("versions", x0, 134f, h - 36f, nav.games()), x1, 134f, h)
        } else if (tab == WORKTREES) {
            worktrees.page(x0, x1, 134f, h)
        } else if (tab == MODS) {
            mods.page(x0, x1, 134f, h, time)
        } else if (tab == SAVES) {
            savesPage(nav.draw("saves", x0, 134f, h - 36f, nav.games()), x1, 134f, h)
        } else {
            config.page(x0, x1, 134f, h, time)
        }
        sidebar(sideX, h)
        strip(h)      // its tooltips draw over the main section
        if (reportOpen) reportDialog(w, h)
        worktrees.dialogs(w, h)
        mods.dialogs(w, h)
        config.dialogs(w, h)
    }

    // --- navigation: breadcrumbs and the tab row, as in the game's screen --------------------------------------

    /** "PZ_Optimization  >  <tab>": the parts before the last are links (the root goes HOME). */
    private fun crumbs(x0: Float, x1: Float, y: Float) {
        val sep = "  >  "
        val root = "PZ_Optimization"
        val last = tabList[tab].title
        if (tab == 0) { t.draw(fCap, root, x0, y, Theme.white); return }
        val rw = t.width(fCap, root)
        val (hov, click) = ui.interact("crumb0", x0, y - fCap.cap - 4f, rw, fCap.cap + 8f)
        t.draw(fCap, root, x0, y, Theme.grey.mix(Theme.white, hov))
        if (hov > 0.01f) g.rect(x0, y + 4f, rw, 1f, Theme.white.a(hov))
        if (click) tab = 0
        var x = x0 + rw
        x += t.draw(fCap, sep, x, y, Theme.dim)
        t.draw(fCap, t.fit(fCap, last, x1 - x), x, y, Theme.white)
    }

    /**
     * The tab row: full labels, else the short ones, else a window of whole tabs round the selected one with < > at its
     * ends (clickable here); a 2 px rule under the row; the selected tab a light fill and a 4 px underline; hover a fainter
     * fill.
     */
    private fun tabs(x0: Float, x1: Float, y0: Float, h: Float) {
        val w = x1 - x0
        g.rect(x0, y0 + h - 2f, w, 2f, Theme.rule)
        val pad = 14f
        fun label(tb: Tab, short: Boolean) = if (short) tb.short else tb.label
        fun widths(short: Boolean) = tabList.map { t.width(fCap, label(it, short)) + 2 * pad }
        var short = false
        var ws = widths(false)
        if (ws.sum() > w) { short = true; ws = widths(true) }
        var first = 0
        var last = tabList.size - 1
        val arrowW = 26f
        if (ws.sum() > w) {
            first = tab; last = tab
            var used = ws[tab]
            val avail = w - 2 * arrowW
            var grew = true
            while (grew) {
                grew = false
                if (last < tabList.size - 1 && used + ws[last + 1] <= avail) { last++; used += ws[last]; grew = true }
                if (first > 0 && used + ws[first - 1] <= avail) { first--; used += ws[first]; grew = true }
            }
        }
        val ty = y0 + (h - 2f) / 2f + fCap.cap / 2f
        var x = x0
        if (first > 0) {
            val (hov, click) = ui.interact("tab<", x, y0, arrowW, h - 2f)
            t.center(fCap, "<", x + arrowW / 2f, ty, Theme.dim.mix(Theme.white, hov))
            if (click) tab = first - 1
            x += arrowW
        }
        for (i in first..last) {
            val tb = tabList[i]
            val (hov, click) = ui.interact("tab$i", x, y0, ws[i], h - 2f)
            val sel = ui.ease("tab$i.sel", if (i == tab) 1f else 0f, 20f)
            if (sel > 0.01f) {
                g.rect(x, y0, ws[i], h - 2f, Theme.raisedHi.a(sel))
                g.rect(x, y0 + h - 5f, ws[i], 4f, Theme.white.a(sel))
            }
            if (hov > 0.01f && i != tab) g.rect(x, y0, ws[i], h - 2f, Theme.raised.a(hov))
            val col = if (i == tab) Theme.white else Theme.grey.mix(Theme.white, hov)
            t.draw(fCap, label(tb, short), x + pad, ty, col)
            if (click) tab = i
            x += ws[i]
        }
        if (last < tabList.size - 1) {
            val (hov, click) = ui.interact("tab>", x, y0, arrowW, h - 2f)
            t.center(fCap, ">", x + arrowW / 2f, ty, Theme.dim.mix(Theme.white, hov))
            if (click) tab = last + 1
        }
        // keyboard: Ctrl+Tab / Ctrl+Shift+Tab, the game's LB / RB
        if (ui.tabStep != 0 && !ui.modal) tab = (tab + ui.tabStep + tabList.size) % tabList.size
    }

    // The Chinese line breaker keeps punctuation with its neighbour and Latin words together.
    private val chineseLines by lazy { BreakIterator.getLineInstance(Locale.SIMPLIFIED_CHINESE) }

    internal fun wrap(f: Font, text: String, w: Float): List<String> {
        if (Language.chinese && text.any { it.code >= 0x3000 }) {
            val lines = ArrayList<String>()
            chineseLines.setText(text)
            var start = 0
            var from = chineseLines.first()
            var width = 0f
            while (from < text.length) {
                val to = chineseLines.next()
                val part = text.substring(from, to)
                val advance = t.width(f, part)
                if (from > start && width + advance > w) {
                    lines += text.substring(start, from).trimEnd()
                    start = from
                    width = 0f
                }
                if (advance <= w) width += advance else {
                    // A path or name may be wider than a whole line.
                    var i = from
                    while (i < to) {
                        val end = i + Character.charCount(text.codePointAt(i))
                        val dx = t.width(f, text.substring(i, end))
                        if (i > start && width + dx > w) {
                            lines += text.substring(start, i).trimEnd()
                            start = i
                            width = 0f
                        }
                        width += dx
                        i = end
                    }
                }
                from = to
            }
            if (start < text.length) lines += text.substring(start).trimEnd()
            return lines
        }
        val out = ArrayList<String>()
        var cur = ""
        for (long in text.split(' ')) {
            // a path without a space is broken where the line ends
            var word = long
            while (word.length > 1 && t.width(f, word) > w) {
                if (cur.isNotEmpty()) { out += cur; cur = "" }
                var n = word.length - 1
                while (n > 1 && t.width(f, word.substring(0, n)) > w) n--
                out += word.substring(0, n); word = word.substring(n)
            }
            val next = if (cur.isEmpty()) word else "$cur $word"
            if (t.width(f, next) > w && cur.isNotEmpty()) { out += cur; cur = word } else cur = next
        }
        if (cur.isNotEmpty()) out += cur
        return out
    }

    // --- VERSIONS: the game folders, every release with what it was built for, install / roll back -------------

    private var relScroll = 0
    private var relSel: String? = null
    private var originalNotes = false

    private fun versionsPage(x0: Float, x1: Float, top: Float, h: Float) {
        val w = x1 - x0
        // GAME: the folders found, the one in use marked; CHOOSE FOLDER adds one
        var y = head(x0, top, w, tr("FOLDER OF THE MAIN GAME"))
        if (secondary("chooseFolder", x1, top - fCap.cap / 2f, tr("CHOOSE FOLDER…"))) model.chooseFolder()
        val trees = model.worktreeList().mapNotNull { it.game }
        val installs = model.gameInstalls().filter { it.dir !in trees }.take(3)      // the worktrees are in the sidebar
        val rowG = 40f
        if (installs.isEmpty()) {
            t.draw(fLine, tr("No Project Zomboid folder found: choose it."), x0, y + 26f, Theme.dim)
            y += rowG
        }
        for ((i, gi) in installs.withIndex()) {
            val cy = y + rowG / 2f
            val inUse = gi.dir == model.gameDir
            val adv = t.draw(fName, gi.build ?: "?", x0, cy + fName.cap / 2f, if (inUse) Theme.white else Theme.grey)
            t.draw(fLog, (if (gi.steam) "Steam" else tr("folder")) + tr(" · revision {0}", gi.revision ?: "?"), x0 + maxOf(adv, 90f) + 10f, cy + fLog.cap / 2f, Theme.grey)
            if (w > 560f) t.draw(fDesc, t.fit(fDesc, Model.home(gi.dir), w - 440f), x0 + 350f, cy + fDesc.cap / 2f, Theme.dim)
            if (inUse) t.right(fCap, tr("IN USE"), x1, cy + fCap.cap / 2f, Theme.white)
            else if (button("useGame$i", x1 - 72f, cy - 15f, 72f, 30f, tr("USE"), font = fCap)) { model.selectGame(gi.dir); relScroll = 0 }
            if (i < installs.size - 1) g.rect(x0, y + rowG, w, 1f, Theme.rowLine)
            y += rowG
        }

        // what is installed in the folder in use, and whether it fits the game
        y += 22f
        val rev = model.revision
        val rels = model.releases.sortedByDescending { it.fits(rev) }       // this game's first, each part newest first
        val inst = model.installedCommit
        val instRel = inst?.let { c -> rels.firstOrNull { it.commit.startsWith(c.take(7)) || c.startsWith(it.commit) } }
        val fitting = rels.filter { it.fits(rev) }
        val instFits = model.manifest != null && model.installedRevision == rev
        val (instLead, instWord) = when {
            model.manifest == null && inst == null -> tr("nothing") to tr("STOCK GAME")
            instRel != null -> "${instRel.commit} · ${day(instRel.published)} · ${(if (instFits) model.build else null) ?: instRel.build ?: instRel.revision}" to if (instFits) tr("FITS") else tr("OTHER GAME")
            else -> tr("{0} · dev build · {1}", inst ?: "?", model.installedRevision ?: "?") to if (instFits) tr("FITS") else tr("OTHER GAME")
        }
        var ix = x0 + t.draw(fCap, tr("INSTALLED  "), x0, y, Theme.caption)
        val instFont = if (w > 600f) fLine else fLog
        ix += t.draw(instFont, instLead + "  ", ix, y, Theme.grey)
        t.draw(instFont, instWord, ix, y, if (instFits) Theme.white else Theme.caption)
        val option = model.steamOption()
        if (option != null && secondary("macOption", x1, y - fCap.cap / 2f, tr("COPY STEAM LAUNCH OPTION"))) model.copySteamOption()
        else if (option == null && model.latestState !in setOf("ok", "checking") && secondary("relAgain", x1, y - fCap.cap / 2f, tr("CHECK AGAIN"))) model.refreshReleases()
        y += 22f
        val newest = fitting.firstOrNull()
        val hint = when {
            model.installer.job != null -> tr("{0}: {1}", model.installer.job.orEmpty(), model.installer.line)
            model.latestState == "checking" -> tr("Reading the releases on GitHub…")
            model.otherGame -> tr("PZ Optimization is for Build 42: Build {0} plays without it.", model.build)
            rels.isEmpty() -> tr("No release list: {0}.", releaseStateLabel(model.latestState))
            newest == null && instFits -> tr("No release is built for this game ({0}, revision {1}) yet; the newest is for ", model.build ?: "?", rev ?: "?") +
                tr("{0}. The installed build fits: keep it.", rels.first().build ?: rels.first().revision)
            newest == null -> tr("No release is built for this game ({0}, revision {1}) yet; the newest is for ", model.build ?: "?", rev ?: "?") +
                tr("{0}. Until one is out the game runs stock: PZ Optimization switches itself off.", rels.first().build ?: rels.first().revision)
            instRel != null && !instFits -> tr("The installed release is for another game revision: install {0}, the newest for this game.", newest.commit)
            instRel == newest -> tr("You have the newest release for this game.")
            else -> tr("{0} ({1}) is the newest release for this game.", newest.commit, day(newest.published))
        }
        for (line in wrap(fDesc, hint, w).take(2)) { t.draw(fDesc, line, x0, y, if (newest == null && rels.isNotEmpty()) Theme.caption else Theme.dim); y += 17f }
        val pct = (100f * model.verifyDone / maxOf(1, model.verifyTotal)).toInt()
        val prog = if (model.verifying) model.verifyDone.toFloat() / maxOf(1, model.verifyTotal) else 0f
        if (model.verifying || model.installer.job != null) ui.animating = true
        if (button("verify", x0, y - 4f, 130f, 28f, if (model.verifying) "$pct %" else tr("VERIFY FILES"), prog, fCap, enabled = model.manifest != null)) model.verify()
        if (confirm("uninstall", x0 + 138f, y - 4f, 130f, 28f, tr("UNINSTALL"), fCap, tr("AGAIN: REMOVE"), model.installer.job == null && model.manifest != null)) model.uninstall()
        y += 56f

        // RELEASES: newest first; a row's click shows its notes below; the wheel scrolls
        val cDate = x0 + 120f; val cGame = x0 + 250f; val cFits = x0 + 340f; val cNotes = x0 + 400f
        val actW = 104f
        y = head(x0, y, w, tr("RELEASE"))
        t.center(fCap, tr("INSTALL"), x1 - actW / 2f, y - 11f, Theme.caption)
        t.draw(fCap, tr("DATE"), cDate, y - 11f, Theme.caption)
        t.draw(fCap, tr("FOR GAME"), cGame, y - 11f, Theme.caption)
        t.draw(fCap, tr("FITS"), cFits, y - 11f, Theme.caption)
        val notes = x1 - actW - 16f - cNotes > 80f
        if (notes) t.draw(fCap, tr("NOTES"), cNotes, y - 11f, Theme.caption)
        val notesH = 150f
        val rowH = 36f
        val tableBottom = h - 36f - notesH - 26f
        val fit = ((tableBottom - y) / rowH).toInt().coerceAtLeast(1)
        val maxScroll = maxOf(0, rels.size - fit)
        if (ui.wheel != 0f && !ui.modal && ui.hit(x0, y, w, fit * rowH))
            relScroll = (relScroll - (if (ui.wheel > 0) 1 else -1) * maxOf(1, kotlin.math.abs(ui.wheel).toInt())).coerceIn(0, maxScroll)
        relScroll = relScroll.coerceIn(0, maxScroll)
        if (relSel == null || rels.none { it.tag == relSel }) {
            relSel = (newest ?: rels.firstOrNull())?.tag
            originalNotes = false
        }
        for ((k, r) in rels.drop(relScroll).take(fit).withIndex()) {
            val ry = y + k * rowH
            val cy = ry + rowH / 2f
            val fits = r.fits(rev)
            val isInst = r === instRel
            val sel = r.tag == relSel
            val (hov, click) = ui.interact("rel${r.tag}", x0, ry, w - actW - 8f, rowH)
            if (sel) g.rect(x0, ry, w, rowH, Theme.raised)
            else if (hov > 0.01f) g.rect(x0, ry, w, rowH, Theme.raised.a(hov * 0.6f))
            if (sel) g.rect(x0, ry, 3f, rowH, Theme.white)
            if (click && !sel) { relSel = r.tag; originalNotes = false }
            val main = if (fits) Theme.white else Theme.grey
            val base = cy + fLog.cap / 2f
            t.draw(fName, r.commit, x0 + 12f, cy + fName.cap / 2f, main)
            t.draw(fLog, day(r.published), cDate, base, Theme.grey)
            t.draw(fLog, (if (fits) model.build else null) ?: r.build ?: r.revision ?: "?", cGame, base, main)
            if (fits) t.icon(icCheck, cFits + 4f, cy - icCheck.size / 2f, Theme.white) else t.draw(fLog, "×", cFits + 6f, base, Theme.dim)
            if (notes) t.draw(fDesc, t.fit(fDesc, r.summary.replace("**", ""), x1 - actW - 16f - cNotes), cNotes, cy + fDesc.cap / 2f, Theme.dim)
            // the last column: INSTALL on every release, so any version can be switched to; the one in place says so.
            // A release made for another game revision would only switch itself off (and boot repair removes it at
            // the next launch), so its button is dim and says why instead of installing.
            val ax = x1 - actW
            when {
                isInst -> t.center(fCap, tr("INSTALLED"), ax + actW / 2f, cy + fCap.cap / 2f, Theme.white)
                fits -> if (button("relAct${r.tag}", ax, cy - 14f, actW, 28f, tr("INSTALL"), font = fCap, primary = r === newest && !isInstNewest(instRel, newest)))
                    model.installRelease(r)
                else -> {
                    val (hov, click) = ui.interact("relAct${r.tag}", ax, cy - 14f, actW, 28f)
                    g.ring(ax, cy - 14f, actW, 28f, Theme.rowLine.mix(Theme.rule, hov), 0f, 1f)
                    t.center(fCap, tr("INSTALL"), ax + actW / 2f, cy + fCap.cap / 2f, Theme.dim.mix(Theme.rule, 0.5f))
                    if (hov > 0.01f) {
                        val tip = tr("made for {0}, this game is {1}", r.build ?: r.revision ?: tr("another game"), model.build ?: rev ?: "?")
                        val tw = t.width(fDesc, tip) + 24f
                        val tx = ax - 8f - tw + 6f * (1f - hov)
                        g.rect(tx, cy - 13f, tw, 26f, Theme.raisedHi.a(hov))
                        g.ring(tx, cy - 13f, tw, 26f, Theme.rule.a(hov), 0f, 1f)
                        t.draw(fDesc, tip, tx + 12f, cy + fDesc.cap / 2f, Theme.white.a(hov))
                    }
                    if (click) model.installRelease(r)
                }
            }
            g.rect(x0, ry + rowH - 1f, w, 1f, Theme.rowLine)
        }
        if (relScroll > 0) t.right(fDesc, tr("↑ {0} above", relScroll), x1, y - 24f, Theme.dim)
        val below = rels.size - relScroll - fit
        t.draw(fDesc, tr("{0} of {1} fit this game", fitting.size, rels.size), x0, y + fit * rowH + 16f, Theme.dim)
        if (below > 0) t.right(fDesc, tr("↓ {0} below", below), x1, y + fit * rowH + 16f, Theme.dim)

        // NOTES of the selected release
        val r = rels.firstOrNull { it.tag == relSel } ?: return
        val ny = h - 36f - notesH
        val translation = r.translatedNotes
        val github = tr("ON GITHUB")
        val linkX = x1 - t.width(fCap, github) - icGithubSmall.size - 32f
        val toggle = if (originalNotes) tr("CHINESE SUMMARY") else tr("ORIGINAL")
        val roomForTitle = linkX - x0 - if (translation == null) 4f else t.width(fCap, toggle) + 28f
        var yy = head(x0, ny, w, t.fit(fCap, tr("NOTES · {0}", r.tag), roomForTitle))
        if (secondary("relGithub", x1, ny - fCap.cap / 2f, github, icGithubSmall)) model.openUrl(r.url)
        if (translation != null && secondary("relLanguage", linkX, ny - fCap.cap / 2f, toggle)) originalNotes = !originalNotes
        yy += 22f
        val text = if (originalNotes) r.notes else translation ?: r.notes
        val lines = text.replace("**", "").lines().filter { it.isNotBlank() }.flatMap { wrap(fDesc, it.trim(), w) }
        val room = ((notesH - 30f) / 17f).toInt()
        for (l in lines.take(room)) { t.draw(fDesc, l, x0, yy, Theme.grey); yy += 17f }
        if (lines.size > room) t.draw(fDesc, tr("… the rest on GitHub"), x0, yy, Theme.dim)
    }

    /** The newest release for the game is already installed: then no row is the white call to action. */
    private fun isInstNewest(inst: Release?, newest: Release?) = inst != null && inst === newest

    // --- SAVES: every save with its backups; BACK UP, RESTORE ------------------------------------------------

    private var saveScroll = 0
    private var saveSel: String? = null

    private fun savesPage(x0: Float, x1: Float, top: Float, h: Float) {
        val w = x1 - x0
        // BACKUP: the settings, where they go, how much is kept
        var y = head(x0, top, w, tr("BACKUP"))
        if (secondary("backupFolder", x1, top - fCap.cap / 2f, tr("CHOOSE FOLDER…"))) model.chooseBackupFolder()
        val cy0 = y + 30f
        model.backUpFirst = switch("bbp", x0, cy0 - 11f, model.backUpFirst)
        t.draw(fName, tr("Back up before playing"), x0 + TOGGLE + 14f, cy0 + fName.cap / 2f - 1f, Theme.white)
        val tight = w < 690f
        val kx = if (tight) x0 else x0 + 380f
        val cyk = if (tight) cy0 + 34f else cy0
        t.draw(fCap, tr("KEEP"), kx, cyk + fCap.cap / 2f, Theme.caption)
        val keeps = (listOf(1, 3, 5, 10, 20) + model.keepBackups).distinct().sorted()
        val kw = 32f * keeps.size
        val kept = keeps.indexOf(model.keepBackups)
        val kn = choice("keep", kx + 50f, cyk - 11f, kw, 22f, keeps.map { "$it" }, kept)
        if (kn != kept) model.keepBackups = keeps[kn]
        t.draw(fDesc, tr("per save"), kx + 50f + kw + 14f, cyk + fDesc.cap / 2f, Theme.dim)
        val (nb, bytes) = model.backupTotals()
        t.draw(fDesc, t.fit(fDesc, Model.home(model.backupRoot) + " · " +
            if (nb == 0) tr("no backup yet") else tr("{0} backup{1}, {2}", nb, if (nb == 1) "" else "s", Model.mb(bytes)), w), x0, cyk + 34f, Theme.dim)
        y = cyk + 34f + 34f

        // SAVES: newest first; a click selects (its backups below), the wheel scrolls
        val saves = model.saveInfos() + model.lostSaves()      // the ones only their backups are left of, last
        val actW = 100f
        val cBack = x1 - actW - 76f; val cMods = cBack - 56f; val cSize = (if (tight) cBack else cMods) - 86f; val cWhen = cSize - 112f
        y = head(x0, y, w, tr("SAVE"))
        t.draw(fCap, tr("LAST PLAYED"), cWhen, y - 11f, Theme.caption)
        t.draw(fCap, tr("SIZE"), cSize, y - 11f, Theme.caption)
        if (!tight) t.draw(fCap, tr("MODS"), cMods, y - 11f, Theme.caption)
        t.draw(fCap, tr("BACKUPS"), cBack, y - 11f, Theme.caption)
        val detailH = 196f
        val rowH = 52f
        val tableBottom = h - 36f - detailH - 40f
        val fit = ((tableBottom - y) / rowH).toInt().coerceAtLeast(1)
        val maxScroll = maxOf(0, saves.size - fit)
        if (ui.wheel != 0f && !ui.modal && ui.hit(x0, y, w, fit * rowH))
            saveScroll = (saveScroll - (if (ui.wheel > 0) 1 else -1) * maxOf(1, kotlin.math.abs(ui.wheel).toInt())).coerceIn(0, maxScroll)
        saveScroll = saveScroll.coerceIn(0, maxScroll)
        if (saveSel == null || saves.none { it.dir.path == saveSel }) saveSel = saves.firstOrNull()?.dir?.path
        if (saves.isEmpty()) t.draw(fLine, tr("No save in {0} yet.", Model.home(File(model.zomboidDir, "Saves"))), x0, y + 30f, Theme.dim)
        for ((k, s) in saves.drop(saveScroll).take(fit).withIndex()) {
            val ry = y + k * rowH
            val cy = ry + rowH / 2f
            val sel = s.dir.path == saveSel
            val (hov, click) = ui.interact("save${s.dir.path}", x0, ry, w - actW - 8f, rowH)
            if (sel) g.rect(x0, ry, w, rowH, Theme.raised)
            else if (hov > 0.01f) g.rect(x0, ry, w, rowH, Theme.raised.a(hov * 0.6f))
            if (sel) g.rect(x0, ry, 3f, rowH, Theme.white)
            if (click) saveSel = s.dir.path
            val ts = rowH - 12f
            g.rect(x0 + 10f, ry + 6f, ts, ts, Theme.strip)
            if (!thumbs.draw(s.thumb, x0 + 10f, ry + 6f, ts, ts, Theme.white.a(0.9f))) g.ring(x0 + 10f, ry + 6f, ts, ts, Theme.rowLine, 0f, 1f)
            val nx = x0 + 10f + ts + 14f
            t.draw(fName, t.fit(fName, s.name, cWhen - nx - 16f), nx, cy - 2f, Theme.white)
            t.draw(fDesc, t.fit(fDesc, s.modeLabel + if (tight && s.mods > 0) tr(", {0} mod{1}", s.mods, if (s.mods == 1) "" else "s") else "", cWhen - nx - 16f), nx, cy + 15f, Theme.dim)
            val gone = s.lastPlayed == 0L
            t.draw(fLog, if (gone) tr("gone") else ago(s.lastPlayed), cWhen, cy + fLog.cap / 2f, Theme.grey)
            t.draw(fLog, if (gone) "—" else model.folderSize(s.dir)?.let { Model.mb(it) } ?: "…", cSize, cy + fLog.cap / 2f, Theme.grey)
            if (!tight) t.draw(fLog, if (s.mods == 0) "—" else "${s.mods}", cMods, cy + fLog.cap / 2f, Theme.grey)
            val bs = model.backups(s)
            t.draw(fLog, if (bs.isEmpty()) tr("none") else "${bs.size}", cBack, cy + fLog.cap / 2f,
                if (bs.isEmpty()) Theme.dim else Theme.white)
            val busy = model.zipping == s.dir
            val prog = if (busy) model.zipDone.toFloat() / maxOf(1L, model.zipTotal) else 0f
            if (busy) ui.animating = true
            val label = if (busy && model.zipPurpose == "restore") tr("RESTORING") else if (busy) "${(prog * 100).toInt().coerceAtMost(100)} %" else tr("BACK UP")
            if (!gone && button("backup${s.dir.path}", x1 - actW, cy - 14f, actW, 28f, label, prog, fCap) && !busy) model.backUp(s)
            g.rect(x0, ry + rowH - 1f, w, 1f, Theme.rowLine)
        }
        if (saveScroll > 0) t.right(fDesc, tr("↑ {0} above", saveScroll), x1, y - 24f, Theme.dim)
        val tableEnd = y + minOf(fit, saves.size) * rowH
        if (saves.isNotEmpty()) t.draw(fDesc, tr("{0} save{1}", saves.size, if (saves.size == 1) "" else "s"), x0, tableEnd + 16f, Theme.dim)
        val below = saves.size - saveScroll - fit
        if (below > 0) t.right(fDesc, tr("↓ {0} below", below), x1, tableEnd + 16f, Theme.dim)

        // the selected save: its picture and its backups
        val s = saves.firstOrNull { it.dir.path == saveSel } ?: return
        val dy = h - 36f - detailH
        var yy = head(x0, dy, w, t.fit(fCap, tr("BACKUPS · {0} / {1}", s.modeLabel, s.name), w - 220f))
        if (secondary("showSave", x1, dy - fCap.cap / 2f, tr("SHOW SAVE FOLDER"))) model.reveal(s.dir)
        yy += 14f
        val big = detailH - 40f
        val picture = w > 620f
        if (picture && !thumbs.draw(s.thumb, x0, yy, big, big)) {
            g.ring(x0, yy, big, big, Theme.rowLine, 0f, 1f)
            t.center(fDesc, tr("no picture"), x0 + big / 2f, yy + big / 2f + fDesc.cap / 2f, Theme.dim)
        }
        val lx = if (picture) x0 + big + 24f else x0
        val lw = x1 - lx
        val bs = model.backups(s)
        val brow = 32f
        if (bs.isEmpty()) {
            t.draw(fLine, tr("No backup yet."), lx, yy + 22f, Theme.white)
            for ((i, l) in wrap(fDesc, tr("BACK UP zips the save into the backup folder; the save itself is only read. ") +
                tr("RESTORE puts a backup back, after backing up the save as it is."), lw).withIndex())
                t.draw(fDesc, l, lx, yy + 46f + i * 17f, Theme.dim)
        }
        for ((i, b) in bs.take(((big - 26f) / brow).toInt()).withIndex()) {
            val ry = yy + i * brow
            val cy = ry + brow / 2f
            t.draw(fName, b.time.format(java.time.format.DateTimeFormatter.ofPattern(if (Language.chinese) "M月d日 HH:mm" else "d MMM HH:mm", java.util.Locale.ENGLISH)),
                lx, cy + fName.cap / 2f, if (i == 0) Theme.white else Theme.grey)
            t.draw(fLog, Model.mb(b.size), lx + 124f, cy + fLog.cap / 2f, Theme.grey)
            if (i == 0 && lw > 540f) t.draw(fDesc, tr("newest"), lx + 200f, cy + fDesc.cap / 2f, Theme.dim)
            val bx = x1 - 3 * 84f - 2 * 8f
            if (confirm("restore${b.file.path}", bx, cy - 13f, 84f, 26f, tr("RESTORE"), fCap)) model.restore(s, b)
            if (button("showb${b.file.path}", bx + 92f, cy - 13f, 84f, 26f, tr("SHOW"), font = fCap)) model.reveal(b.file)
            if (confirm("delb${b.file.path}", bx + 184f, cy - 13f, 84f, 26f, tr("DELETE"), fCap)) model.deleteBackup(b)
            g.rect(lx, ry + brow - 1f, lw, 1f, Theme.rowLine)
        }
        if (bs.size > ((big - 26f) / brow).toInt()) t.draw(fDesc, tr("+{0} older", bs.size - ((big - 26f) / brow).toInt()), lx, yy + big - 4f, Theme.dim)
        else if (model.gameRunning())
            t.draw(fDesc, t.fit(fDesc, tr("The game is running: a save it has open may be mid-write. Back up from the main menu."), lw), lx, yy + big - 4f, Theme.caption)
    }

    /** "today 14:02", "yesterday", "5 Dec". */
    internal fun ago(ms: Long): String {
        val d = java.time.LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(ms), java.time.ZoneId.systemDefault())
        val today = java.time.LocalDate.now()
        return when (d.toLocalDate()) {
            today -> tr("today ") + d.format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))
            today.minusDays(1) -> tr("yesterday")
            else -> if (d.year == today.year) day(d) else if (Language.chinese) "${d.year}年${day(d)}" else "${day(d)} ${d.year}"
        }
    }

    internal fun day(d: java.time.LocalDateTime) = d.format(java.time.format.DateTimeFormatter.ofPattern(if (Language.chinese) "M月d日" else "d MMM", java.util.Locale.ENGLISH))

    // --- the strip: black, the white label reading top to bottom, the link icons at its foot ---------------

    private fun strip(h: Float) {
        g.rect(0f, 0f, STRIP, h, Theme.strip)
        g.rect(STRIP - 1f, 0f, 1f, h, Theme.rowLine)
        val links = listOf(Triple(icGithub, "GitHub", Model.REPO), Triple(icDiscord, "Discord", Model.DISCORD),
            Triple(icSteam, tr("Steam Workshop"), Model.WORKSHOP))
        val b = 52f
        val gap = 8f
        val top = h - 28f - links.size * b - (links.size - 1) * gap

        val label = "PZ_Optimization"
        val f = if (t.width(fStrip, label) <= top - 27f - 28f) fStrip else fStripSmall
        // Rotated clockwise the baseline is a vertical line and the letters stand to its right: centre the ink
        // (cap height to the right, descender to the left) on the strip, as chrome() does with the label's bbox.
        t.draw(f, label, STRIP / 2f - (f.cap - f.descent) / 2f, 27f, Theme.stripText, rot = -1)

        for ((i, l) in links.withIndex()) {
            val (ic, name, url) = l
            val bx = (STRIP - b) / 2f
            val by = top + i * (b + gap)
            val (hov, click) = ui.interact("link$i", bx, by, b, b)
            g.rect(bx, by, b, b, Theme.strip.mix(Theme.raisedHi, hov))
            g.ring(bx, by, b, b, Theme.rowLine.mix(Theme.rule, hov), 0f, 1f)
            t.icon(ic, bx + (b - ic.size) / 2f, by + (b - ic.size) / 2f, Theme.caption.mix(Theme.white, hov))
            if (hov > 0.01f) {
                // Tooltip to the right of the strip: the name, then where it goes.
                val tw = t.width(fButton, name) + 28f
                val tx = STRIP + 10f - 6f * (1f - hov)
                g.rect(tx, by + 8f, tw, b - 16f, Theme.raisedHi.a(hov))
                g.ring(tx, by + 8f, tw, b - 16f, Theme.rule.a(hov), 0f, 1f)
                t.draw(fButton, name, tx + 14f, by + b / 2f + fButton.cap / 2f, Theme.white.a(hov))
            }
            if (click) model.openUrl(url)
        }
    }

    // --- controls ------------------------------------------------------------------------------------------

    private var sure: String? = null
    private var sureAt = 0f

    /** A button for what deletes or replaces something: the second press within four seconds does it. */
    internal fun confirm(id: String, x: Float, y: Float, w: Float, h: Float, label: String, font: Font, ask: String = tr("SURE?"), enabled: Boolean = true): Boolean {
        val armed = sure == id && now - sureAt < 4f
        if (!button(id, x, y, w, h, if (armed) ask else label, font = font, primary = armed, enabled = enabled)) return false
        sure = if (armed) null else id
        sureAt = now
        return armed
    }

    /**
     * A secondary button: caption-sized text in CAPTION (white on hover), an optional mark before it, a hairline ring
     * that shows on hover; right-aligned at [xr], vertically centred on [cy].
     */
    internal fun secondary(id: String, xr: Float, cy: Float, label: String, ic: Icon? = null): Boolean {
        val h = 26f
        val padX = 10f
        val icW = if (ic != null) ic.size + 8f else 0f
        val w = padX * 2 + icW + t.width(fCap, label)
        val x = xr - w
        val y = cy - h / 2f
        val (hov, click) = ui.interact(id, x, y, w, h)
        if (hov > 0.01f) {
            g.rect(x, y, w, h, Theme.raised.a(hov))
            g.ring(x, y, w, h, Theme.rule.a(hov), 0f, 1f)
        }
        val c = Theme.caption.mix(Theme.white, hov)
        if (ic != null) t.icon(ic, x + padX, cy - ic.size / 2f, c)
        t.draw(fCap, label, x + padX + icW, cy + fCap.cap / 2f, c)
        return click
    }

    /** A caption head with the rule under it; returns the y where rows start. */
    internal fun head(x: Float, y: Float, w: Float, text: String, right: List<Pair<Float, String>> = emptyList()): Float {
        t.draw(fCap, text, x, y, Theme.caption)
        for ((rx, s) in right) t.right(fCap, s, rx, y, Theme.caption)
        g.rect(x, y + 10f, w, 1f, Theme.rule)
        return y + 11f
    }

    /** An outlined button; [primary] = the white block of PLAY, for the one action a dialog leads to. */
    internal fun button(id: String, x: Float, y: Float, w: Float, h: Float, label: String, progress: Float = 0f,
                       font: Font = fButton, primary: Boolean = false, enabled: Boolean = true): Boolean {
        val (hov, click) = ui.interact(id, x, y, w, h, enabled)
        if (!enabled) {
            g.ring(x, y, w, h, Theme.rowLine, 0f, 1f)
            t.center(font, t.fit(font, label, w - 12f), x + w / 2f, y + h / 2f + font.cap / 2f, Theme.dim)
            return false
        }
        if (primary) {
            g.rect(x, y, w, h, Theme.white.mix(Col(1f, 1f, 1f), hov).mix(Theme.caption, if (ui.isActive(id)) 1f else 0f))
            t.center(font, t.fit(font, label, w - 12f), x + w / 2f, y + h / 2f + font.cap / 2f, Theme.ink)
            return click
        }
        g.rect(x, y, w, h, Theme.bg.mix(Theme.raised, hov))
        if (progress > 0f) g.rect(x, y, w * progress, h, Theme.raisedHi)
        g.ring(x, y, w, h, Theme.rule.mix(Theme.caption, hov), 0f, 1f)
        t.center(font, t.fit(font, label, w - 12f), x + w / 2f, y + h / 2f + font.cap / 2f, Theme.white)
        return click
    }

    // --- the right sidebar: play settings, PLAY at the foot -----------------------------------------------

    private fun sidebar(sx: Float, h: Float) {
        g.rect(sx, 0f, SIDE, h, Theme.bg)
        g.rect(sx, 0f, 1f, h, Theme.rowLine)
        val pad = 22f
        val x = sx + pad
        val w = SIDE - 2 * pad

        val steam = model.steam
        var y = head(x, 48f, w, tr("LAUNCH")) + 16f
        val start = choice("launch", x, y, w, 36f, listOf(tr("STEAM"), tr("DIRECT")), if (steam) 0 else 1, fButton)
        if ((start == 0) != steam) model.steam = start == 0
        y += 36f + 24f
        t.draw(fDesc, when {
            model.worktree?.workshopShared == false && steam -> tr("friends, servers without Workshop mods")
            model.worktree != null && steam -> tr("playtime, friends and servers")
            model.worktree != null -> tr("single player, non-Steam servers")
            steam && model.steamOptionMissing() -> tr("friends, Workshop mods")      // started from here: Steam's overlay is not in it
            steam -> tr("overlay, friends, Workshop mods")
            else -> tr("no Steam, so no Workshop mods")
        }, x, y, Theme.dim)
        y += 46f

        y = head(x, y, w, tr("OPTIONS"))
        y = settingRow(y, x, w, tr("Check for updates"), tr("once when this opens")) { ry ->
            switch("t2", x + w - TOGGLE, ry + 15f, model.checkUpdates).let { if (it != model.checkUpdates) model.checkUpdates = it }
        }
        y = settingRow(y, x, w, tr("Close on start"), tr("when the game starts"), last = true) { ry ->
            switch("t3", x + w - TOGGLE, ry + 15f, model.closeOnStart).let { if (it != model.closeOnStart) model.closeOnStart = it }
        }

        val ph = 96f
        val py = h - pad - ph
        val option = steam && model.steamOptionMissing()
        activity(x, y + 40f, w, py - (if (model.worktree != null || option) 96f else 50f))
        val status = when {
            model.state == "nogame" -> tr("game not found")
            model.zipping != null && model.zipPurpose == "backup" -> tr("backing up the save first")
            else -> tr("Build {0} · ", model.build ?: "?") + when {
                model.inUseRunning() -> tr("running")
                model.state == "ready" -> tr("ready")
                model.state == "stale" -> tr("update first")
                else -> tr("stock game")
            }
        }
        t.draw(fCap, status, x, py - 18f, Theme.caption)
        if (option) {
            t.draw(fDesc, t.fit(fDesc, tr("From Steam's library it needs a launch option"), w), x, py - 64f, Theme.white)
            if (secondary("sideOption", x + w, py - 42f - fDesc.cap / 2f, tr("COPY LAUNCH OPTION"))) model.copySteamOption()
        }
        model.worktree?.let { wt ->
            val safe = model.worktrees.sandboxed(wt, steam)
            t.draw(fDesc, t.fit(fDesc, if (safe && model.sandboxProblem != null) tr("the sandbox does not work here: see WORKTREES")
                else model.worktrees.protection(wt, steam), w), x, py - 42f, if (safe && model.sandboxProblem == null) Theme.dim else Theme.white)
            worktreeLine(wt, x, py - 64f, w)
        }
        play(x, py, w, ph)
    }

    /** What the launcher did, the newest first; REPORT ISSUE opens the bug report with this machine's versions filled in. */
    private fun activity(x: Float, y0: Float, w: Float, bottom: Float) {
        var y = head(x, y0, w, tr("ACTIVITY")) + 24f
        if (secondary("report", x + w, y0 - fCap.cap / 2f, tr("REPORT ISSUE"), icGithubSmall)) openReport()
        for ((i, l) in model.lastLines(12).reversed().withIndex()) {
            val mark = when (l.tone) { Tone.GOOD -> tr("ok "); Tone.BAD -> "!  "; else -> "" }
            val text = wrap(fDesc, mark + l.text, w).let { if (it.size > 3) it.take(2) + t.fit(fDesc, it.drop(2).joinToString(" "), w) else it }
            if (y + 17f * text.size > bottom) break
            t.draw(fDesc, l.time, x, y, Theme.dim)
            for (line in text) { y += 17f; t.draw(fDesc, line, x, y, if (i == 0 || l.tone == Tone.BAD) Theme.white else Theme.grey) }
            y += 25f
        }
    }

    /** Which worktree PLAY starts; a click opens the WORKTREES tab. */
    private fun worktreeLine(wt: Worktree, x: Float, y: Float, w: Float) {
        val (hov, click) = ui.interact("sideWorktree", x, y - fCap.cap - 6f, w, fCap.cap + 12f)
        val adv = t.draw(fCap, tr("WORKTREE  "), x, y, Theme.caption)
        t.draw(fCap, t.fit(fCap, wt.name, w - adv), x + adv, y, Theme.white)
        if (hov > 0.01f) g.rect(x, y + 5f, w, 1f, Theme.rule.a(hov))
        if (click) tab = WORKTREES
    }

    private fun settingRow(y: Float, x: Float, w: Float, name: String, desc: String, last: Boolean = false,
                           control: (Float) -> Unit): Float {
        val h = 54f
        t.draw(fName, name, x, y + 26f, Theme.white)
        t.draw(fDesc, t.fit(fDesc, desc, w - TOGGLE - 14f), x, y + 43f, Theme.dim)
        control(y)
        if (!last) g.rect(x, y + h, w, 1f, Theme.rowLine)
        return y + h
    }

    private fun play(x: Float, y: Float, w: Float, h: Float) {
        val zip = model.zipping != null && model.zipPurpose == "backup"
        val label = if (model.inUseRunning()) "RUNNING" else if (model.starting) "STARTING" else if (zip) "BACKING UP" else "PLAY"
        val ready = label == "PLAY" && model.gameDir != null
        if (!ready) {          // nothing to press now: the block steps back
            g.rect(x, y, w, h, Theme.raisedHi)
            if (zip) { g.rect(x, y + h - 3f, w * model.zipDone / maxOf(1L, model.zipTotal), 3f, Theme.white); ui.animating = true }
            t.center(fBtnWait, tr(label), x + w / 2f, y + h / 2f + fBtnWait.cap / 2f, Theme.grey)
            return
        }
        val (hov, click) = ui.interact("play", x, y, w, h, ready)
        val press = ui.ease("play.p", if (ui.isActive("play")) 1f else 0f, 30f)
        g.glow(x, y + 6f, w, h, Col(1f, 1f, 1f, 0.04f + 0.07f * hov), 0f, 22f)
        g.rect(x, y, w, h, Theme.white.mix(Col(1f, 1f, 1f), hov).mix(Theme.caption, press))
        // "PLAY" and, through Steam, the Steam mark beside it: the pair stays centred as the mark slides in.
        val k = ui.ease("play.steam", if (model.steam) 1f else 0f, 14f)
        val gap = 18f
        val textW = t.width(fPlay, tr("PLAY"))
        val total = textW + k * (gap + icSteamPlay.size)
        val tx = x + (w - total) / 2f
        val base = y + h / 2f + fPlay.cap / 2f
        t.draw(fPlay, tr("PLAY"), tx, base, Theme.ink)
        if (k > 0.01f) {
            val ix = tx + textW + gap - (1f - k) * 10f
            t.icon(icSteamPlay, ix, y + (h - icSteamPlay.size) / 2f, Theme.ink.a(k))
        }
        if (click) model.play()
    }

    /**
     * The one control for a choice, an OFF | ON included: a box with a hairline ring, its parts divided by the same line, the chosen one
     * raised with white text, the rest dim; the raised part slides. A box of two flips wherever it is pressed.
     */
    internal fun choice(id: String, x: Float, y: Float, w: Float, h: Float, labels: List<String>, at: Int, font: Font = fCap, enabled: Boolean = true): Int {
        var out = at
        val bw = w / labels.size
        val line = if (enabled) Theme.caption else Theme.rule
        val pos = ui.ease("$id.at", at.toFloat(), 20f)
        val lit = Theme.raisedHi.mix(Theme.rule, 0.45f)
        if (at >= 0) g.rect(x + pos * bw, y, bw, h, if (enabled) lit else Theme.raised)
        for (i in 1 until labels.size) g.rect(x + i * bw, y, 1f, h, line)
        g.ring(x, y, w, h, line, 0f, 1f)
        for ((i, l) in labels.withIndex()) {
            val pad = if (h < 30f) 5f else 0f          // small ones are easier to hit than they look
            val (hov, click) = ui.interact("$id$i", x + i * bw, y - pad, bw, h + 2 * pad, enabled)
            if (click) out = if (labels.size == 2) 1 - at else i
            t.center(font, t.fit(font, l, bw - 6f), x + (i + 0.5f) * bw, y + h / 2f + font.cap / 2f,
                if (!enabled) Theme.dim.mix(Theme.rule, 0.5f) else if (i == at) Theme.white else Theme.dim.mix(Theme.white, hov))
        }
        return out
    }

    /** OFF | ON (or [labels]), TOGGLE wide. */
    internal fun switch(id: String, x: Float, y: Float, value: Boolean, enabled: Boolean = true, labels: List<String> = OFF_ON): Boolean =
        choice(id, x, y, TOGGLE, 22f, labels, if (value) 1 else 0, enabled = enabled) == 1

    // --- the report dialog: what to try first, the files to attach, a template for GitHub / Discord -----------

    private var reportOpen = false
    private var originalReport = false
    private var onlyMod = false
    private var singlePlayer = false
    private var saveList: List<File> = emptyList()
    private var saveIdx = 0
    private var copiedAt = -10f
    private var now = 0f

    private fun openReport() {
        saveList = model.saves()
        saveIdx = 0
        originalReport = false
        reportOpen = true
        ui.set("report.open", 0f)
    }

    private fun reportDialog(w: Float, h: Float) {
        ui.inPopup = true
        val open = ui.ease("report.open", 1f, 16f)
        g.rect(0f, 0f, w, h, Col(0f, 0f, 0f, 0.66f * open))

        val pad = 36f
        val stepH = 52f; val fileH = 40f; val noteH = 17f; val gapS = 24f; val footH = 42f
        val templateLines = 11
        val fixed = pad + 44f + gapS + (11f + 2 * stepH) + gapS + (11f + 4 * fileH + 10f + 2 * noteH) + gapS + 11f + 12f + gapS + footH + pad
        val natural = fixed + templateLines * 17f + 24f
        val pw = minOf(940f, w - 2 * 72f)
        val ph = minOf(h - 40f, natural)
        val px = (w - pw) / 2f
        val py = (h - ph) / 2f + (1f - open) * 14f
        val x = px + pad
        val cw = pw - 2 * pad

        g.glow(px, py + 12f, pw, ph, Col(0f, 0f, 0f, 0.6f * open), 0f, 40f)
        g.rect(px, py, pw, ph, Theme.bg)
        g.ring(px, py, pw, ph, Theme.rule, 0f, 1f)

        // title + close
        var y = py + pad + 30f
        t.draw(fBig, tr("REPORT AN ISSUE"), x, y, Theme.white)
        if (secondary("reportClose", x + cw, y - 15f, tr("CLOSE  ESC"))) reportOpen = false
        y += 14f + gapS

        // 1. before you report
        y = head(x, y, cw, tr("BEFORE YOU REPORT"), listOf(x + cw to tr("STILL HAPPENS?")))
        onlyMod = step(x, y, cw, stepH, "1", tr("Test with only PZ Optimization"),
            tr("Main menu > Mods: turn every other mod off, restart the game, try again."), "step1", onlyMod)
        g.rect(x, y + stepH, cw, 1f, Theme.rowLine)
        singlePlayer = step(x, y + stepH, cw, stepH, "2", tr("Test in single player"),
            tr("A single-player save, not a server: a server brings its own mods and settings."), "step2", singlePlayer)
        y += 2 * stepH + gapS

        // 2. the files
        y = head(x, y, cw, tr("FILES TO ATTACH"))
        val bw = 72f; val bg = 8f
        val colPath = x + 150f
        val infoW = 210f
        val colInfo = x + cw - 2 * bw - bg - 20f
        fun fileRow(i: Int, name: String, path: String, info: String, last: Boolean = false) {
            val cy = y + fileH / 2f
            t.draw(fName, name, x, cy + fName.cap / 2f, Theme.white)
            t.draw(fLog, t.fit(fLog, path, colInfo - colPath - infoW - 10f), colPath, cy + fLog.cap / 2f, Theme.grey)
            t.right(fDesc, t.fit(fDesc, info, infoW), colInfo, cy + fDesc.cap / 2f, Theme.dim)
            if (!last) g.rect(x, y + fileH, cw, 1f, Theme.rowLine)
        }
        fun openShow(id: String, f: File, cy: Float) {
            if (button("$id.open", x + cw - 2 * bw - bg, cy - 15f, bw, 30f, tr("OPEN"), font = fCap)) model.openFile(f)
            if (button("$id.show", x + cw - bw, cy - 15f, bw, 30f, tr("SHOW"), font = fCap)) model.reveal(f)
        }
        val settings = model.settingsFile
        fileRow(0, tr("Settings"), Model.home(settings), if (settings.isFile) tr("{0} changed", count(settings)) else tr("all defaults, no file"))
        openShow("rf0", settings, y + fileH / 2f); y += fileH
        val mods = model.modsFile
        val nMods = model.modList().size
        fileRow(1, tr("Mod list"), Model.home(mods), if (mods.isFile) tr("{0} mod{1} on", nMods, if (nMods == 1) "" else "s") else tr("no file: no mods"))
        openShow("rf1", mods, y + fileH / 2f); y += fileH

        // the save: < name > to pick another, ZIP A COPY, SHOW the zip
        run {
            val cy = y + fileH / 2f
            t.draw(fName, tr("Save"), x, cy + fName.cap / 2f, Theme.white)
            val save = saveList.getOrNull(saveIdx)
            if (save == null) {
                t.draw(fLog, tr("no save in {0}", Model.home(File(model.zomboidDir, "Saves"))), colPath, cy + fLog.cap / 2f, Theme.dim)
            } else {
                val aw = 22f
                val (hl, cl) = ui.interact("save<", colPath - 6f, cy - 14f, aw, 28f, saveIdx > 0)
                t.draw(fLog, "<", colPath, cy + fLog.cap / 2f, if (saveIdx > 0) Theme.grey.mix(Theme.white, hl) else Theme.rowLine)
                if (cl) saveIdx--
                val label = "${saveModeLabel(save.parentFile.name)} / ${saveDisplayName(save)}"
                val lw = colInfo - colPath - infoW - 10f - 2 * aw
                val shown = t.fit(fLog, label, lw)
                t.draw(fLog, shown, colPath + aw, cy + fLog.cap / 2f, Theme.white)
                val rx = colPath + aw + t.width(fLog, shown) + 10f
                val more = saveIdx < saveList.size - 1
                val (hr, cr) = ui.interact("save>", rx - 6f, cy - 14f, aw, 28f, more)
                t.draw(fLog, ">", rx, cy + fLog.cap / 2f, if (more) Theme.grey.mix(Theme.white, hr) else Theme.rowLine)
                if (cr) saveIdx++
                val size = model.folderSize(save)
                val zip = model.zipping
                val info = when {
                    zip != null -> tr("copying {0} %", (100 * model.zipDone / maxOf(1L, model.zipTotal)).coerceAtMost(100))
                    size == null -> tr("{0} · measuring", age(save))
                    else -> "${age(save)} · ${Model.mb(size)}"
                }
                t.right(fDesc, t.fit(fDesc, info, infoW), colInfo, cy + fDesc.cap / 2f, Theme.dim)
                val prog = if (zip != null) model.zipDone.toFloat() / maxOf(1L, model.zipTotal) else 0f
                if (zip != null) ui.animating = true
                if (button("rf2.zip", x + cw - 2 * bw - bg, cy - 15f, bw, 30f, if (zip != null) "…" else tr("ZIP"), prog, fCap)) model.zipSave(save)
                val zipFile = model.lastZip ?: model.reportRoot
                if (button("rf2.show", x + cw - bw, cy - 15f, bw, 30f, tr("SHOW"), font = fCap)) model.reveal(zipFile)
            }
            g.rect(x, y + fileH, cw, 1f, Theme.rowLine)
        }
        y += fileH
        val console = model.consoleFile
        fileRow(3, "console.txt", Model.home(console), if (console.isFile) "${Model.mb(console.length())} · ${age(console)}" else tr("no game run yet"), last = true)
        openShow("rf3", console, y + fileH / 2f); y += fileH
        y += 10f
        t.draw(fDesc, t.fit(fDesc, tr("console.txt is the last game's log: the next launch starts it over, so attach it before playing again."), cw), x, y + 12f, Theme.dim)
        t.draw(fDesc, t.fit(fDesc, tr("GitHub takes files up to 25 MB, Discord 10 MB: put a bigger save zip on a file host and paste its link."), cw), x, y + 12f + noteH, Theme.dim)
        y += 2 * noteH + gapS

        // 3. the template, copied with its ticks and this machine's versions filled in
        val copied = now - copiedAt < 2f
        if (copied) ui.animating = true
        y = head(x, y, cw, tr("TEMPLATE FOR GITHUB OR DISCORD"))
        val copyLabel = if (copied) tr("COPIED") else if (Language.chinese) tr("COPY IN ENGLISH") else tr("COPY")
        val cy = y - 11f - fCap.cap / 2f
        if (Language.chinese && secondary("reportLanguage", x + cw - t.width(fCap, copyLabel) - 32f, cy,
                if (originalReport) tr("CHINESE PREVIEW") else tr("ORIGINAL"))) originalReport = !originalReport
        val text = model.reportTemplate(onlyMod, singlePlayer, preview = !originalReport)
        if (secondary("reportCopy", x + cw, cy, copyLabel)) {
            model.clipboard(model.reportTemplate(onlyMod, singlePlayer))
            copiedAt = now
            model.log(tr("report template copied to the clipboard"), Tone.GOOD)
        }
        y += 12f
        val boxBottom = py + ph - pad - footH - gapS
        val boxH = boxBottom - y
        g.rect(x, y, cw, boxH, Theme.bg)
        g.ring(x, y, cw, boxH, Theme.rowLine, 0f, 1f)
        val lines = text.lines().flatMap { if (it.isEmpty()) listOf("") else wrap(fLog, it, cw - 32f + 4 * t.width(fLog, "*")) }
        val fit = ((boxH - 24f) / 17f).toInt().coerceAtLeast(1)
        // shown as it reads once posted: the **label** white, the rest grey (the copy keeps the Markdown)
        for ((i, l) in lines.take(fit).withIndex()) {
            var lx = x + 16f
            val ly = y + 12f + 13f + i * 17f
            for ((j, part) in l.split("**").withIndex()) if (part.isNotEmpty())
                lx += t.draw(fLog, part, lx, ly, if (j % 2 == 1) Theme.white else Theme.grey)
        }
        if (lines.size > fit) t.right(fDesc, tr("+{0} lines in the copy", lines.size - fit), x + cw - 14f, y + boxH - 10f, Theme.dim)

        // footer: where to send it
        val fy = py + ph - pad - footH
        t.draw(fDesc, t.fit(fDesc, tr("GitHub: versions, system and mods filled in."), cw - 2 * 230f - 30f), x, fy + footH / 2f + fDesc.cap / 2f, Theme.dim)
        if (button("reportDiscord", x + cw - 2 * 220f - 10f, fy, 220f, footH, tr("OPEN DISCORD"))) model.openUrl(Model.DISCORD)
        if (button("reportGithub", x + cw - 220f, fy, 220f, footH, tr("OPEN GITHUB FORM"), primary = true)) model.report("bug")

        // Escape or a press outside the dialog closes it (the press does nothing else)
        val inside = ui.hit(px, py, pw, ph)
        if (ui.escape || (ui.pressed && !inside)) reportOpen = false
        if (ui.pressed && !inside) ui.pressed = false
        ui.inPopup = false
    }

    /** A step to try first: its number, what to do, and NO | YES for "it still happens" that goes into the template. */
    private fun step(x: Float, y: Float, w: Float, h: Float, n: String, name: String, desc: String, id: String, value: Boolean): Boolean {
        t.draw(fBig, n, x, y + h / 2f + fBig.cap / 2f, Theme.grey)
        val tx = x + 48f
        t.draw(fName, name, tx, y + h / 2f - 3f, Theme.white)
        t.draw(fDesc, t.fit(fDesc, desc, w - 48f - 90f), tx, y + h / 2f + 16f, Theme.dim)
        return switch(id, x + w - TOGGLE, y + (h - 22f) / 2f, value, labels = NO_YES)
    }

    /** Lines that set something in an ini (key=value, no comments). */
    private fun count(f: File) = runCatching { f.readLines().count { '=' in it && !it.trimStart().startsWith("#") } }.getOrDefault(0)
        .let { tr("{0} setting{1}", it, if (it == 1) "" else "s") }

    private fun age(f: File): String {
        val t = java.time.LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(f.lastModified()), java.time.ZoneId.systemDefault())
        val today = java.time.LocalDate.now()
        return when (t.toLocalDate()) {
            today -> tr("today ") + t.format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))
            today.minusDays(1) -> tr("yesterday")
            else -> t.format(java.time.format.DateTimeFormatter.ofPattern(if (Language.chinese) "M月d日" else "d MMM", java.util.Locale.ENGLISH))
        }
    }

    private fun easeOut(v: Float) = 1f - (1f - v).pow(3)

    companion object {
        val OFF_ON = listOf(tr("OFF"), tr("ON"))
        val NO_YES = listOf(tr("NO"), tr("YES"))
        const val STRIP = 108f   // 80 px of the 630 cards, scaled to the window
        const val WORKTREES = 2  // the WORKTREES tab
        const val MODS = 3
        const val SAVES = 4
        const val CONFIG = 5
        const val SIDE = 320f    // the play sidebar
        const val TOGGLE = 82f   // an OFF | ON box
    }
}
