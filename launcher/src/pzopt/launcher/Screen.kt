package pzopt.launcher

import java.io.File
import kotlin.math.pow

/**
 * The launcher's one screen in the README / Workshop card template (Martian Mono, white = ours, grey = stock):
 * the black strip on the left (label reading top to bottom, link icons at its foot), the main section in the
 * middle, the play settings in a sidebar on the right with PLAY at its foot.
 */
class Screen(private val ui: Ui, private val model: Model) {
    private val g = ui.g
    private val t = ui.t
    private val thumbs = Thumbs(g)
    private val worktrees = WorktreesPage(ui, model, this)
    private val mods = ModsPage(ui, model, this, worktrees)

    private val mono = Face("/fonts/MartianMono-sWdRg.ttf")
    // Sizes are the cards' sizes at 630 px scaled to the window (x ~4/3).
    private val fStrip = Font(mono, 56f)
    private val fStripSmall = Font(mono, 44f)
    internal val fBig = Font(mono, 40f)
    private val fHero = Font(mono, 60f)
    private val fHeroUnit = Font(mono, 24f)
    private val fPlay = Font(mono, 38f)
    internal val fLine = Font(mono, 16f)
    internal val fName = Font(mono, 16f)
    private val fVal = Font(mono, 17f)
    internal val fCap = Font(mono, 13.5f)
    internal val fDesc = Font(mono, 12f)
    internal val fButton = Font(mono, 14f)
    internal val fLog = Font(mono, 12.5f)
    private val fBtnWait = Font(mono, 24f)
    val fonts = listOf(fStrip, fStripSmall, fBig, fHero, fHeroUnit, fPlay, fLine, fName, fVal, fCap, fDesc, fButton, fLog, fBtnWait)

    private val icGithub = Icon("github", 24f)
    private val icDiscord = Icon("discord", 24f)
    private val icSteam = Icon("steam", 24f)
    private val icSteamPlay = Icon("steam", 34f)
    private val icGithubSmall = Icon("github", 14f)
    internal val icChevron = Icon("chevron", 14f)
    internal val icCheck = Icon("check", 16f)
    val icons = listOf(icGithub, icDiscord, icSteam, icSteamPlay, icGithubSmall, icChevron, icCheck)

    // the preset list: the in-game screen's, then the ones the player saved there (Presets)
    private var presetOpen = false
    private var presetScroll = 0
    private var fieldX = 0f; private var fieldY = 0f; private var fieldW = 0f
    private fun shortName(p: Preset) = p.name.replace("Low-end hardware + ", "Low-end + ").removeSuffix(" upscaling")
    /** Presets and the overlay are settings of PZ Optimization: nothing to set without it. */
    private val hasMod get() = model.state == "ready" || model.state == "stale"

    // The in-game PZ OPTIMIZATION screen's tab row (pzopt_mainscreen_menu.lua TABS / TOP / SPLIT_TABS / MOVED_TABS,
    // the tab layout of 2026-10-20), after the launcher's own HOME. `master`: the options.ini switch that dims the tab
    // when off, as in the game.
    private class Tab(val label: String, val short: String, val title: String, val blurb: String, val master: String? = null)
    private val tabList = listOf(
        Tab("HOME", "HOME", "Home", ""),
        Tab("VERSIONS", "VERSIONS", "Versions", ""),
        Tab("WORKTREES", "WORKTREES", "Game worktrees", ""),
        Tab("MODS", "MODS", "Mods", ""),
        Tab("SAVES", "SAVES", "Saves", ""),
        Tab("OPTIMIZATIONS", "OPTIMIZE", "Optimizations",
            "Faster frames: chunks baked once, lighting, zombies on every core, driving. Each setting applies at the next launch.", "enabled"),
        Tab("LOADING", "LOAD", "Loading", "Faster launches and loads: from launch to the menu, and from Continue to the world.", "catLoadEnabled"),
        Tab("SYSTEM", "SYSTEM", "System", "The PC side: Java memory (heap size), cores and power, the audio mix.", "catSystemEnabled"),
        Tab("ENHANCEMENTS", "ENHANCE", "Enhancements",
            "Visuals the game never had: shadows, per-pixel light, reflections, HDR, upscaling. Each off by default.", "enhancementsEnabled"),
        Tab("PROFILER", "PROFILER", "Profiler", "The performance overlay, the console log, what the game thread spends its time on.", "profilerEnabled"),
        Tab("BENCHMARK", "BENCH", "Benchmark", "Scenes, passes, the stock comparison; past results, comparisons and reports."),
        Tab("UPDATE", "UPDATE", "Update", "How new releases reach you: the offer in the main menu, the download in the background, where it comes from."),
        Tab("MODS & MP", "MODS & MP", "Mods & MP", "How PZ Optimization meets other mods and servers: Java mods that patch the same code, mod Lua, multiplayer."),
        Tab("HELP", "HELP", "Fix a problem", "Pick what goes wrong and get the settings to try, in order."),
    )
    private var tab = 0
    internal fun show(i: Int) { tab = i }

    private class Row(val name: String, val desc: String, val stock: String, val ours: String)

    // The README's "Optimizations" card (harness/feature-list-card.py ROWS_OPT, desktop, 2026-10-06 runs).
    private val rows = listOf(
        Row("Thunderstorms", "rain drawn once, puddles on the GPU", "63", "447 fps"),
        Row("Hordes on every core", "~2,000 zombies on 8 cores", "24", "86 fps"),
        Row("Boot and load", "launch to walking in the world", "17.7", "7.8 s"),
        Row("Zoom", "worst frame zooming out", "375", "25 ms"),
    )

    fun draw(w: Float, h: Float, time: Float) {
        ui.modal = presetOpen || reportOpen || worktrees.open || mods.open
        now = time
        model.tick()
        g.rect(0f, 0f, w, h, Theme.bg)
        val sideX = w - SIDE
        val x0 = STRIP + 44f
        val x1 = sideX - 44f
        crumbs(x0, x1, 40f)
        tabs(x0, x1, 54f, 40f)
        if (tab == 0) {
            header(x0, x1, 134f)
            hero(x0, 246f, x1 - x0, time)
            table(x0, 398f, x1 - x0)
            buttons(x0, 632f, x1 - x0)
            activity(x0, 728f, x1 - x0)
        } else if (tab == 1) {
            versionsPage(x0, x1, 134f, h)
        } else if (tab == WORKTREES) {
            worktrees.page(x0, x1, 134f, h)
        } else if (tab == MODS) {
            mods.page(x0, x1, 134f, h, time)
        } else if (tab == SAVES) {
            savesPage(x0, x1, 134f, h)
        } else {
            tabPage(x0, x1, 134f, h)
        }
        sidebar(sideX, h)
        strip(h)      // its tooltips draw over the main section
        if (presetOpen) presetMenu(h)   // last: over everything, the only thing taking the pointer
        if (reportOpen) reportDialog(w, h)
        worktrees.dialogs(w, h)
        mods.dialogs(w, h)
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
     * fill; a tab whose master switch is off in dim. The game colours each tab by its group; the brand is monochrome, so
     * the selection is white.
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
            val off = tb.master != null && model.options()[tb.master] == "false"
            val col = if (i == tab) Theme.white else if (off) Theme.dim else Theme.grey.mix(Theme.white, hov)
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

    /** A settings tab (prototype): its name, what it holds, its master switch's state; the settings come next. */
    private fun tabPage(x0: Float, x1: Float, top: Float, h: Float) {
        val tb = tabList[tab]
        val w = x1 - x0
        val state = tb.master?.let { if (model.options()[it] == "false") "OFF" else "ON" }
        val adv = t.draw(fBig, tb.title, x0, top + 54f - 30f, Theme.white)
        if (state != null) t.draw(fBig, " $state", x0 + adv, top + 54f - 30f, if (state == "ON") Theme.grey else Theme.dim)
        var y = top + 54f
        for (line in wrap(fLine, tb.blurb, w)) { t.draw(fLine, line, x0, y, Theme.white); y += 24f }
        y += 28f
        head(x0, y, w, "SETTINGS")
        y += 11f + 30f
        val note = "These settings are changed in the game: main menu, PZ OPTIMIZATION. Here the presets of the sidebar change them all at once."
        for (line in wrap(fDesc, note, w)) { t.draw(fDesc, line, x0, y, Theme.dim); y += 18f }
    }

    internal fun wrap(f: Font, text: String, w: Float): List<String> {
        val out = ArrayList<String>()
        var cur = ""
        for (word in text.split(' ')) {
            val next = if (cur.isEmpty()) word else "$cur $word"
            if (t.width(f, next) > w && cur.isNotEmpty()) { out += cur; cur = word } else cur = next
        }
        if (cur.isNotEmpty()) out += cur
        return out
    }

    // --- VERSIONS: the game folders, every release with what it was built for, install / roll back -------------

    private var relScroll = 0
    private var relSel: String? = null

    private fun versionsPage(x0: Float, x1: Float, top: Float, h: Float) {
        val w = x1 - x0
        // GAME: the folders found, the one in use marked; CHOOSE FOLDER adds one
        var y = head(x0, top, w, "GAME")
        if (secondary("chooseFolder", x1, top - fCap.cap / 2f, "CHOOSE FOLDER…")) model.chooseFolder()
        val installs = model.gameInstalls().take(3)
        val rowG = 40f
        if (installs.isEmpty()) {
            t.draw(fLine, "No Project Zomboid folder found: choose it.", x0, y + 26f, Theme.dim)
            y += rowG
        }
        for ((i, gi) in installs.withIndex()) {
            val cy = y + rowG / 2f
            val inUse = gi.dir == model.gameDir
            val adv = t.draw(fName, gi.build ?: "?", x0, cy + fName.cap / 2f, if (inUse) Theme.white else Theme.grey)
            t.draw(fLog, (if (gi.dir == model.worktree?.game) "worktree" else if (gi.steam) "Steam" else "folder") + " · revision ${gi.revision ?: "?"}", x0 + maxOf(adv, 90f) + 10f, cy + fLog.cap / 2f, Theme.grey)
            t.draw(fDesc, t.fit(fDesc, Model.home(gi.dir), w - 470f), x0 + 380f, cy + fDesc.cap / 2f, Theme.dim)
            if (inUse) t.right(fCap, "IN USE", x1, cy + fCap.cap / 2f, Theme.white)
            else if (button("useGame$i", x1 - 72f, cy - 15f, 72f, 30f, "USE", font = fCap)) { model.selectGame(gi.dir); relScroll = 0 }
            if (i < installs.size - 1) g.rect(x0, y + rowG, w, 1f, Theme.rowLine)
            y += rowG
        }

        // what is installed in the folder in use, and whether it fits the game
        y += 22f
        val rels = model.releases
        val rev = model.revision
        val inst = model.installedCommit
        val instRel = inst?.let { c -> rels.firstOrNull { it.commit.startsWith(c.take(7)) || c.startsWith(it.commit) } }
        val fitting = rels.filter { it.revision != null && it.revision == rev }
        val instFits = model.manifest != null && model.installedRevision == rev
        val (instLead, instWord) = when {
            model.manifest == null && inst == null -> "nothing" to "STOCK GAME"
            instRel != null -> "${instRel.commit} · ${day(instRel.published)} · ${instRel.build ?: instRel.revision}" to if (instFits) "FITS" else "OTHER GAME"
            else -> "${inst ?: "?"} · dev build · ${model.installedRevision ?: "?"}" to if (instFits) "FITS" else "OTHER GAME"
        }
        var ix = x0 + t.draw(fCap, "INSTALLED  ", x0, y, Theme.caption)
        ix += t.draw(fLine, instLead + "  ", ix, y, Theme.grey)
        t.draw(fLine, instWord, ix, y, if (instFits) Theme.white else Theme.caption)
        val option = model.steamOptionMac()
        if (option != null && secondary("macOption", x1, y - fCap.cap / 2f, "COPY STEAM LAUNCH OPTION")) {
            model.clipboard(option)
            model.log("launch option copied: paste it in Steam > Properties > Launch options", Tone.GOOD)
        } else if (option == null && model.latestState !in setOf("ok", "checking") && secondary("relAgain", x1, y - fCap.cap / 2f, "CHECK AGAIN")) model.refreshReleases()
        y += 22f
        val newest = fitting.firstOrNull()
        val hint = when {
            model.installer.job != null -> "${model.installer.job}: ${model.installer.line}"
            model.latestState == "checking" -> "Reading the releases on GitHub…"
            model.otherGame -> "PZ Optimization is for Build 42: Build ${model.build} plays without it."
            rels.isEmpty() -> "No release list: ${model.latestState}."
            newest == null && instFits -> "No release is built for this game (${model.build ?: "?"}, revision ${rev ?: "?"}) yet; the newest is for " +
                "${rels.first().build ?: rels.first().revision}. The installed build fits: keep it."
            newest == null -> "No release is built for this game (${model.build ?: "?"}, revision ${rev ?: "?"}) yet; the newest is for " +
                "${rels.first().build ?: rels.first().revision}. Until one is out the game runs stock: PZ Optimization switches itself off."
            instRel != null && !instFits -> "The installed release is for another game revision: install ${newest.commit}, the newest for this game."
            instRel == newest -> "You have the newest release for this game."
            else -> "${newest.commit} (${day(newest.published)}) is the newest release for this game."
        }
        for (line in wrap(fDesc, hint, w).take(2)) { t.draw(fDesc, line, x0, y, if (newest == null && rels.isNotEmpty()) Theme.caption else Theme.dim); y += 17f }
        y += 26f

        // RELEASES: newest first; a row's click shows its notes below; the wheel scrolls
        val cDate = x0 + 120f; val cGame = x0 + 250f; val cFits = x0 + 340f; val cNotes = x0 + 400f
        val actW = 104f
        y = head(x0, y, w, "RELEASE")
        t.center(fCap, "INSTALL", x1 - actW / 2f, y - 11f, Theme.caption)
        t.draw(fCap, "DATE", cDate, y - 11f, Theme.caption)
        t.draw(fCap, "FOR GAME", cGame, y - 11f, Theme.caption)
        t.draw(fCap, "FITS", cFits, y - 11f, Theme.caption)
        t.draw(fCap, "NOTES", cNotes, y - 11f, Theme.caption)
        val notesH = 150f
        val rowH = 36f
        val tableBottom = h - 36f - notesH - 26f
        val fit = ((tableBottom - y) / rowH).toInt().coerceAtLeast(1)
        val maxScroll = maxOf(0, rels.size - fit)
        if (ui.wheel != 0f && !ui.modal && ui.hit(x0, y, w, fit * rowH))
            relScroll = (relScroll - (if (ui.wheel > 0) 1 else -1) * maxOf(1, kotlin.math.abs(ui.wheel).toInt())).coerceIn(0, maxScroll)
        relScroll = relScroll.coerceIn(0, maxScroll)
        if (relSel == null || rels.none { it.tag == relSel }) relSel = (newest ?: rels.firstOrNull())?.tag
        for ((k, r) in rels.drop(relScroll).take(fit).withIndex()) {
            val ry = y + k * rowH
            val cy = ry + rowH / 2f
            val fits = r.revision != null && r.revision == rev
            val isInst = r === instRel
            val sel = r.tag == relSel
            val (hov, click) = ui.interact("rel${r.tag}", x0, ry, w - actW - 8f, rowH)
            if (sel) g.rect(x0, ry, w, rowH, Theme.raised)
            else if (hov > 0.01f) g.rect(x0, ry, w, rowH, Theme.raised.a(hov * 0.6f))
            if (sel) g.rect(x0, ry, 3f, rowH, Theme.white)
            if (click) relSel = r.tag
            val main = if (fits) Theme.white else Theme.grey
            val base = cy + fLog.cap / 2f
            t.draw(fName, r.commit, x0 + 12f, cy + fName.cap / 2f, main)
            t.draw(fLog, day(r.published), cDate, base, Theme.grey)
            t.draw(fLog, r.build ?: r.revision ?: "?", cGame, base, main)
            if (fits) t.icon(icCheck, cFits + 4f, cy - icCheck.size / 2f, Theme.white) else t.draw(fLog, "×", cFits + 6f, base, Theme.dim)
            t.draw(fDesc, t.fit(fDesc, r.summary.replace("**", ""), x1 - actW - 16f - cNotes), cNotes, cy + fDesc.cap / 2f, Theme.dim)
            // the last column: INSTALL on every release, so any version can be switched to; the one in place says so.
            // A release made for another game revision would only switch itself off (and boot repair removes it at
            // the next launch), so its button is dim and says why instead of installing.
            val ax = x1 - actW
            when {
                isInst -> t.center(fCap, "INSTALLED", ax + actW / 2f, cy + fCap.cap / 2f, Theme.white)
                fits -> if (button("relAct${r.tag}", ax, cy - 14f, actW, 28f, "INSTALL", font = fCap, primary = r === newest && !isInstNewest(instRel, newest)))
                    model.installRelease(r)
                else -> {
                    val (hov, click) = ui.interact("relAct${r.tag}", ax, cy - 14f, actW, 28f)
                    g.ring(ax, cy - 14f, actW, 28f, Theme.rowLine.mix(Theme.rule, hov), 0f, 1f)
                    t.center(fCap, "INSTALL", ax + actW / 2f, cy + fCap.cap / 2f, Theme.dim.mix(Theme.rule, 0.5f))
                    if (hov > 0.01f) {
                        val tip = "made for ${r.build ?: r.revision ?: "another game"}, this game is ${model.build ?: rev ?: "?"}"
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
        if (relScroll > 0) t.right(fDesc, "↑ ${relScroll} newer", x1, y - 24f, Theme.dim)
        val below = rels.size - relScroll - fit
        t.draw(fDesc, "${fitting.size} of ${rels.size} fit this game", x0, y + fit * rowH + 16f, Theme.dim)
        if (below > 0) t.right(fDesc, "↓ $below older", x1, y + fit * rowH + 16f, Theme.dim)

        // NOTES of the selected release
        val r = rels.firstOrNull { it.tag == relSel } ?: return
        val ny = h - 36f - notesH
        var yy = head(x0, ny, w, "NOTES · ${r.tag}")
        if (secondary("relGithub", x1, ny - fCap.cap / 2f, "ON GITHUB", icGithubSmall)) model.openUrl(r.url)
        yy += 22f
        val lines = r.notes.replace("**", "").lines().filter { it.isNotBlank() }.flatMap { wrap(fDesc, it.trim(), w) }
        val room = ((notesH - 30f) / 17f).toInt()
        for (l in lines.take(room)) { t.draw(fDesc, l, x0, yy, Theme.grey); yy += 17f }
        if (lines.size > room) t.draw(fDesc, "… the rest on GitHub", x0, yy, Theme.dim)
    }

    /** The newest release for the game is already installed: then no row is the white call to action. */
    private fun isInstNewest(inst: Release?, newest: Release?) = inst != null && inst === newest

    // --- SAVES: every save with its backups; BACK UP, RESTORE ------------------------------------------------

    private var saveScroll = 0
    private var saveSel: String? = null

    private fun savesPage(x0: Float, x1: Float, top: Float, h: Float) {
        val w = x1 - x0
        // BACKUP: the settings, where they go, how much is kept
        var y = head(x0, top, w, "BACKUP")
        if (secondary("backupFolder", x1, top - fCap.cap / 2f, "CHOOSE FOLDER…")) model.chooseBackupFolder()
        val cy0 = y + 30f
        model.backUpFirst = switch("bbp", x0, cy0 - 11f, model.backUpFirst)
        t.draw(fName, "Back up before playing", x0 + TOGGLE + 14f, cy0 + fName.cap / 2f - 1f, Theme.white)
        val kx = x0 + 380f
        t.draw(fCap, "KEEP", kx, cy0 + fCap.cap / 2f, Theme.caption)
        val keeps = (listOf(1, 3, 5, 10, 20) + model.keepBackups).distinct().sorted()
        val kw = 32f * keeps.size
        val kept = keeps.indexOf(model.keepBackups)
        val kn = choice("keep", kx + 50f, cy0 - 11f, kw, 22f, keeps.map { "$it" }, kept)
        if (kn != kept) model.keepBackups = keeps[kn]
        t.draw(fDesc, "per save", kx + 50f + kw + 14f, cy0 + fDesc.cap / 2f, Theme.dim)
        val (nb, bytes) = model.backupTotals()
        t.draw(fDesc, t.fit(fDesc, Model.home(model.backupRoot) + " · " +
            if (nb == 0) "no backup yet" else "$nb backup${if (nb == 1) "" else "s"}, ${Model.mb(bytes)}", w), x0, cy0 + 34f, Theme.dim)
        y = cy0 + 34f + 34f

        // SAVES: newest first; a click selects (its backups below), the wheel scrolls
        val saves = model.saveInfos() + model.lostSaves()      // the ones only their backups are left of, last
        val less = maxOf(0f, 800f - w)      // a narrow window: the names give way
        val cWhen = x0 + 370f - less; val cSize = x0 + 480f - less; val cMods = x0 + 570f - less; val cBack = x0 + 630f - less
        val actW = 100f
        y = head(x0, y, w, "SAVE")
        t.draw(fCap, "LAST PLAYED", cWhen, y - 11f, Theme.caption)
        t.draw(fCap, "SIZE", cSize, y - 11f, Theme.caption)
        t.draw(fCap, "MODS", cMods, y - 11f, Theme.caption)
        t.draw(fCap, "BACKUPS", cBack, y - 11f, Theme.caption)
        val detailH = 196f
        val rowH = 52f
        val tableBottom = h - 36f - detailH - 40f
        val fit = ((tableBottom - y) / rowH).toInt().coerceAtLeast(1)
        val maxScroll = maxOf(0, saves.size - fit)
        if (ui.wheel != 0f && !ui.modal && ui.hit(x0, y, w, fit * rowH))
            saveScroll = (saveScroll - (if (ui.wheel > 0) 1 else -1) * maxOf(1, kotlin.math.abs(ui.wheel).toInt())).coerceIn(0, maxScroll)
        saveScroll = saveScroll.coerceIn(0, maxScroll)
        if (saveSel == null || saves.none { it.dir.path == saveSel }) saveSel = saves.firstOrNull()?.dir?.path
        if (saves.isEmpty()) t.draw(fLine, "No save in ${Model.home(File(model.zomboidDir, "Saves"))} yet.", x0, y + 30f, Theme.dim)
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
            t.draw(fDesc, s.mode, nx, cy + 15f, Theme.dim)
            val gone = s.lastPlayed == 0L
            t.draw(fLog, if (gone) "gone" else ago(s.lastPlayed), cWhen, cy + fLog.cap / 2f, Theme.grey)
            t.draw(fLog, if (gone) "—" else model.folderSize(s.dir)?.let { Model.mb(it) } ?: "…", cSize, cy + fLog.cap / 2f, Theme.grey)
            t.draw(fLog, if (s.mods == 0) "—" else "${s.mods}", cMods, cy + fLog.cap / 2f, Theme.grey)
            val bs = model.backups(s)
            t.draw(fLog, if (bs.isEmpty()) "none" else "${bs.size}", cBack, cy + fLog.cap / 2f,
                if (bs.isEmpty()) Theme.dim else Theme.white)
            val busy = model.zipping == s.dir
            val prog = if (busy) model.zipDone.toFloat() / maxOf(1L, model.zipTotal) else 0f
            if (busy) ui.animating = true
            val label = if (busy && model.zipPurpose == "restore") "RESTORING" else if (busy) "${(prog * 100).toInt().coerceAtMost(100)} %" else "BACK UP"
            if (!gone && button("backup${s.dir.path}", x1 - actW, cy - 14f, actW, 28f, label, prog, fCap) && !busy) model.backUp(s)
            g.rect(x0, ry + rowH - 1f, w, 1f, Theme.rowLine)
        }
        if (saveScroll > 0) t.right(fDesc, "↑ $saveScroll newer", x1, y - 24f, Theme.dim)
        val tableEnd = y + minOf(fit, saves.size) * rowH
        t.draw(fDesc, "${saves.size} save${if (saves.size == 1) "" else "s"}", x0, tableEnd + 16f, Theme.dim)
        val below = saves.size - saveScroll - fit
        if (below > 0) t.right(fDesc, "↓ $below older", x1, tableEnd + 16f, Theme.dim)

        // the selected save: its picture and its backups
        val s = saves.firstOrNull { it.dir.path == saveSel } ?: return
        val dy = h - 36f - detailH
        var yy = head(x0, dy, w, t.fit(fCap, "BACKUPS · ${s.mode} / ${s.name}", w - 220f))
        if (secondary("showSave", x1, dy - fCap.cap / 2f, "SHOW SAVE FOLDER")) model.reveal(s.dir)
        yy += 14f
        val big = detailH - 40f
        g.rect(x0, yy, big, big, Theme.strip)
        if (!thumbs.draw(s.thumb, x0, yy, big, big)) {
            g.ring(x0, yy, big, big, Theme.rowLine, 0f, 1f)
            t.center(fDesc, "no picture", x0 + big / 2f, yy + big / 2f + fDesc.cap / 2f, Theme.dim)
        }
        val lx = x0 + big + 24f
        val lw = x1 - lx
        val bs = model.backups(s)
        val brow = 32f
        if (bs.isEmpty()) {
            t.draw(fLine, "No backup yet.", lx, yy + 22f, Theme.white)
            for ((i, l) in wrap(fDesc, "BACK UP zips the save into the backup folder; the save itself is only read. " +
                "RESTORE puts a backup back, after backing up the save as it is.", lw).withIndex())
                t.draw(fDesc, l, lx, yy + 46f + i * 17f, Theme.dim)
        }
        for ((i, b) in bs.take(((big - 26f) / brow).toInt()).withIndex()) {
            val ry = yy + i * brow
            val cy = ry + brow / 2f
            t.draw(fName, b.time.format(java.time.format.DateTimeFormatter.ofPattern("d MMM HH:mm", java.util.Locale.ENGLISH)),
                lx, cy + fName.cap / 2f, if (i == 0) Theme.white else Theme.grey)
            t.draw(fLog, Model.mb(b.size), lx + 170f, cy + fLog.cap / 2f, Theme.grey)
            if (i == 0) t.draw(fDesc, "newest", lx + 270f, cy + fDesc.cap / 2f, Theme.dim)
            val bx = x1 - 3 * 84f - 2 * 8f
            if (confirm("restore${b.file.path}", bx, cy - 13f, 84f, 26f, "RESTORE", fCap)) model.restore(s, b)
            if (button("showb${b.file.path}", bx + 92f, cy - 13f, 84f, 26f, "SHOW", font = fCap)) model.reveal(b.file)
            if (confirm("delb${b.file.path}", bx + 184f, cy - 13f, 84f, 26f, "DELETE", fCap)) model.deleteBackup(b)
            g.rect(lx, ry + brow - 1f, lw, 1f, Theme.rowLine)
        }
        if (bs.size > ((big - 26f) / brow).toInt()) t.draw(fDesc, "+${bs.size - ((big - 26f) / brow).toInt()} older", lx, yy + big - 4f, Theme.dim)
        else if (model.gameRunning())
            t.draw(fDesc, t.fit(fDesc, "The game is running: a save it has open may be mid-write. Back up from the main menu.", lw), lx, yy + big - 4f, Theme.caption)
    }

    /** "today 14:02", "yesterday", "5 Dec". */
    internal fun ago(ms: Long): String {
        val d = java.time.LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(ms), java.time.ZoneId.systemDefault())
        val today = java.time.LocalDate.now()
        return when (d.toLocalDate()) {
            today -> "today " + d.format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))
            today.minusDays(1) -> "yesterday"
            else -> day(d) + if (d.year != today.year) " ${d.year}" else ""
        }
    }

    internal fun day(d: java.time.LocalDateTime) = d.format(java.time.format.DateTimeFormatter.ofPattern("d MMM", java.util.Locale.ENGLISH))

    // --- the strip: black, the white label reading top to bottom, the link icons at its foot ---------------

    private fun strip(h: Float) {
        g.rect(0f, 0f, STRIP, h, Theme.strip)
        val links = listOf(Triple(icGithub, "GitHub", Model.REPO), Triple(icDiscord, "Discord", Model.DISCORD),
            Triple(icSteam, "Steam Workshop", Model.WORKSHOP))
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

    // --- header: a caption line, the big two-tone status, one sentence ----------------------------------------

    private fun header(x0: Float, x1: Float, top: Float) {
        val where = model.gameDir?.let { Model.home(it) } ?: "game not found"
        t.draw(fCap, t.fit(fCap, "revision ${model.revision ?: "?"} · $where", x1 - x0), x0, top, Theme.caption)
        val (lead, word, sentence) = when (model.state) {
            "ready" -> Triple("${model.build}", "READY", "PZ_Optimization is installed for this game build.")
            "stale" -> Triple("${model.build}", "UPDATE", "Installed for ${model.installedRevision}: update before playing.")
            "other" -> Triple("${model.build}", "STOCK GAME", "PZ_Optimization is for Build 42: this version plays without it.")
            "missing" -> Triple("${model.build}", "NOT INSTALLED", "This game folder runs the stock game.")
            else -> Triple("", "GAME NOT FOUND", "Start the launcher from the game's folder or pass --game.")
        }
        val adv = if (lead.isEmpty()) 0f else t.draw(fBig, lead, x0, top + 54f, Theme.grey) + t.width(fBig, " ")
        t.draw(fBig, word, x0 + adv, top + 54f, Theme.white)
        t.draw(fLine, t.fit(fLine, sentence, x1 - x0), x0, top + 84f, Theme.white)
    }

    // --- the headline numbers and the optimizations table --------------------------------------------------

    /** The README headline (00-headline-stock-enhanced): stock grey on the left, ours white on the right. */
    private fun hero(x: Float, y: Float, w: Float, time: Float) {
        val k = easeOut(((time - 0.2f) / 1.1f).coerceIn(0f, 1f))
        if (k < 1f) ui.animating = true
        t.draw(fCap, "STOCK", x, y + 14f, Theme.caption)
        t.center(fCap, "120 km/h drive", x + w / 2f, y + 14f, Theme.dim)
        t.right(fCap, "ENHANCED", x + w, y + 14f, Theme.caption)
        val base = y + 82f
        val stock = "${(156 * k).toInt()}"
        val ours = "${(512 * k).toInt()}"
        val unitW = t.width(fHeroUnit, " fps")
        val adv = t.draw(fHero, stock, x, base, Theme.grey)
        t.draw(fHeroUnit, " fps", x + adv, base, Theme.grey)
        t.draw(fHero, ours, x + w - unitW - t.width(fHero, ours), base, Theme.white)
        t.right(fHeroUnit, " fps", x + w, base, Theme.white)
        t.draw(fHeroUnit, "p99 16.5 ms", x, base + 34f, Theme.grey)
        t.right(fHeroUnit, "p99 5.8 ms", x + w, base + 34f, Theme.white)
    }

    private fun table(x: Float, y0: Float, w: Float) {
        val colStock = x + w - 130f
        val colOurs = x + w
        var y = head(x, y0, w, "OPTIMIZATION", listOf(colStock to "STOCK", colOurs to "OURS"))
        val rowH = 42f
        for ((i, r) in rows.withIndex()) {
            val cy = y + rowH / 2f
            t.draw(fName, r.name, x, cy - 1f, Theme.white)
            t.draw(fDesc, t.fit(fDesc, r.desc, colStock - x - 90f), x, cy + 15f, Theme.dim)
            t.right(fVal, r.stock, colStock, cy + 6f, Theme.grey)
            t.right(fVal, r.ours, colOurs, cy + 6f, Theme.white)
            if (i < rows.size - 1) g.rect(x, y + rowH, w, 1f, Theme.rowLine)
            y += rowH
        }
        t.draw(fDesc, t.fit(fDesc, "Ryzen 7 9800X3D, RTX 4090, 5120x2160, Linux, uncapped", w), x, y + 24f, Theme.dim)
    }

    // --- files and issue reports --------------------------------------------------------------------------

    private fun buttons(x: Float, y0: Float, w: Float) {
        val gap = 10f
        val bw = (w - 2 * gap) / 3f
        val y = head(x, y0, w, "FILES") + 12f
        val newer = model.fitting?.takeIf { it !== model.installedRelease }
        val job = model.installer.job
        if (job != null) ui.animating = true
        if (button("update", x, y, bw, 42f, if (job != null) "WORKING…" else if (model.manifest == null) "INSTALL" else if (newer == null && model.installedRelease != null) "UP TO DATE" else "UPDATE",
                enabled = job == null && newer != null)) model.installRelease(newer!!)
        val pct = (100f * model.verifyDone / maxOf(1, model.verifyTotal)).toInt()
        val prog = if (model.verifying) model.verifyDone.toFloat() / maxOf(1, model.verifyTotal) else 0f
        if (button("verify", x + bw + gap, y, bw, 42f, if (model.verifying) "$pct %" else "VERIFY", prog)) model.verify()
        if (confirm("uninstall", x + 2 * (bw + gap), y, bw, 42f, "UNINSTALL", fButton, "REMOVE IT? AGAIN", job == null && model.manifest != null)) model.uninstall()
        if (model.verifying) ui.animating = true
    }

    private var sure: String? = null
    private var sureAt = 0f

    /** A button for what deletes or replaces something: the second press within four seconds does it. */
    internal fun confirm(id: String, x: Float, y: Float, w: Float, h: Float, label: String, font: Font, ask: String = "SURE?", enabled: Boolean = true): Boolean {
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

    // --- activity -------------------------------------------------------------------------------------------

    private fun activity(x: Float, y: Float, w: Float) {
        val top = head(x, y, w, "ACTIVITY")
        // Secondary action on the head line: the bug form on GitHub, prefilled with this machine's versions.
        if (secondary("report", x + w, y - fCap.cap / 2f, "REPORT ISSUE", icGithubSmall)) openReport()
        val lines = model.lastLines(4)
        for ((i, l) in lines.withIndex()) {
            val ly = top + 26f + i * 21f
            val newest = i == lines.size - 1
            t.draw(fLog, l.time, x, ly, Theme.dim)
            val mark = when (l.tone) { Tone.GOOD -> "ok "; Tone.BAD -> "!  "; else -> "" }
            t.draw(fLog, t.fit(fLog, mark + l.text, w - 120f), x + 110f, ly,
                if (newest || l.tone == Tone.GOOD || l.tone == Tone.BAD) Theme.white else Theme.grey)
        }
    }

    // --- the right sidebar: play settings, PLAY at the foot -----------------------------------------------

    private fun sidebar(sx: Float, h: Float) {
        g.rect(sx, 0f, SIDE, h, Theme.side)
        g.rect(sx, 0f, 1f, h, Theme.rowLine)
        val pad = 30f
        val x = sx + pad
        val w = SIDE - 2 * pad

        val steam = model.steam
        var y = head(x, 48f, w, "LAUNCH") + 16f
        val start = choice("launch", x, y, w, 36f, listOf("STEAM", "DIRECT"), if (steam) 0 else 1, fButton)
        if ((start == 0) != steam) model.steam = start == 0
        y += 36f + 24f
        t.draw(fDesc, when {
            model.worktree?.workshopShared == false && steam -> "friends, servers without Workshop mods"
            model.worktree != null && steam -> "playtime, friends and servers"
            model.worktree != null -> "single player, non-Steam servers"
            steam -> "overlay, friends, Workshop mods"
            else -> "no Steam, so no Workshop mods"
        }, x, y, Theme.dim)
        y += 46f

        y = head(x, y, w, "OPTIONS")
        y = settingRow(y, x, w, "Performance overlay", "from the start; F9") { ry ->
            switch("t1", x + w - TOGGLE, ry + 15f, model.overlay, hasMod).let { if (it != model.overlay) model.overlay = it }
        }
        y = settingRow(y, x, w, "Check for updates", "once when this opens") { ry ->
            switch("t2", x + w - TOGGLE, ry + 15f, model.checkUpdates).let { if (it != model.checkUpdates) model.checkUpdates = it }
        }
        y = settingRow(y, x, w, "Close on start", "when the game starts", last = true) { ry ->
            switch("t3", x + w - TOGGLE, ry + 15f, model.closeOnStart).let { if (it != model.closeOnStart) model.closeOnStart = it }
        }
        y += 34f

        y = head(x, y, w, "PRESET") + 16f
        presetField(x, y, w, 40f)
        val preset = model.preset()
        t.draw(fDesc, t.fit(fDesc, if (!hasMod) "PZ Optimization is not installed" else if (preset == null) "your own mix of settings" else preset.tip + if (preset.saved) " · saved in the game" else "", w), x, y + 40f + 24f, Theme.dim)

        val ph = 96f
        val py = h - pad - ph
        val status = when {
            model.state == "nogame" -> "game not found"
            model.zipping != null && model.zipPurpose == "backup" -> "backing up the save first"
            else -> "Build ${model.build} · " + when {
                model.inUseRunning() -> "running"
                model.state == "ready" -> "ready"
                model.state == "stale" -> "update first"
                else -> "stock game"
            }
        }
        t.draw(fCap, status, x, py - 18f, Theme.caption)
        model.worktree?.let { wt ->
            val safe = model.worktrees.sandboxed(wt, steam)
            t.draw(fDesc, t.fit(fDesc, if (safe && model.sandboxProblem != null) "the sandbox does not work here: see WORKTREES"
                else model.worktrees.protection(wt, steam), w), x, py - 42f, if (safe && model.sandboxProblem == null) Theme.dim else Theme.white)
            worktreeLine(wt, x, py - 64f, w)
        }
        play(x, py, w, ph)
    }

    /** Which worktree PLAY starts; a click opens the WORKTREES tab. */
    private fun worktreeLine(wt: Worktree, x: Float, y: Float, w: Float) {
        val (hov, click) = ui.interact("sideWorktree", x, y - fCap.cap - 6f, w, fCap.cap + 12f)
        val adv = t.draw(fCap, "WORKTREE  ", x, y, Theme.caption)
        t.draw(fCap, t.fit(fCap, wt.name, w - adv), x + adv, y, Theme.white)
        if (hov > 0.01f) g.rect(x, y + 5f, w, 1f, Theme.rule.a(hov))
        if (click) tab = WORKTREES
    }

    /** The preset dropdown's closed field: the chosen preset, a chevron; a click opens the list. */
    private fun presetField(x: Float, y: Float, w: Float, h: Float) {
        fieldX = x; fieldY = y; fieldW = w
        val (hov, click) = ui.interact("presetField", x, y, w, h, hasMod)
        val open = ui.ease("preset.open", if (presetOpen) 1f else 0f, 20f)
        g.rect(x, y, w, h, Theme.side.mix(Theme.raised, maxOf(hov, open)))
        g.ring(x, y, w, h, Theme.rule.mix(Theme.caption, maxOf(hov, open)), 0f, 1f)
        val cy = y + h / 2f
        t.draw(fName, t.fit(fName, if (!hasMod) "—" else model.preset()?.let(::shortName) ?: "Your own", w - 56f), x + 14f, cy + fName.cap / 2f, if (hasMod) Theme.white else Theme.dim)
        t.icon(icChevron, x + w - 14f - icChevron.size, cy - icChevron.size / 2f, Theme.caption.mix(Theme.white, hov))
        if (click) {
            presetScroll = 0
            presetOpen = true
        }
    }

    /** The open dropdown: BUILT IN, then SAVED IN THE GAME; scrolls by rows when it does not fit under the field. */
    private fun presetMenu(h: Float) {
        ui.inPopup = true
        val x = fieldX; val w = fieldW
        val top = fieldY + 40f + 4f
        val rowH = 36f; val capH = 30f; val pad = 6f
        // rows: null name = a caption
        val rows = ArrayList<Pair<String?, Preset?>>()
        rows += "BUILT IN" to null
        val (saved, builtIn) = model.presets().partition { it.saved }
        val preset = model.preset()
        builtIn.forEach { rows += null to it }
        rows += "SAVED IN THE GAME" to null
        if (saved.isEmpty()) rows += "none yet: PZ OPTIMIZATION > Save preset" to null else saved.forEach { rows += null to it }
        fun hOf(r: Pair<String?, Preset?>) = if (r.second == null) capH else rowH
        val room = h - 16f - top - 2 * pad
        // the first row shown so the list fits; the wheel moves it
        var first = presetScroll.coerceIn(0, rows.size - 1)
        var lastFit = rows.size
        run {
            var acc = 0f; var i = rows.size - 1
            while (i >= 0 && acc + hOf(rows[i]) <= room) { acc += hOf(rows[i]); i-- }
            val maxFirst = i + 1
            if (ui.wheel != 0f) first = (first - ui.wheel.toInt().let { if (it == 0) (if (ui.wheel > 0) 1 else -1) else it }).coerceIn(0, maxFirst)
            first = first.coerceIn(0, maxFirst)
            presetScroll = first
        }
        var listH = 0f
        for (i in first until rows.size) { if (listH + hOf(rows[i]) > room) { lastFit = i; break }; listH += hOf(rows[i]) }
        val boxH = listH + 2 * pad
        g.glow(x, top + 8f, w, boxH, Col(0f, 0f, 0f, 0.55f), 0f, 26f)
        g.rect(x, top, w, boxH, Theme.raised)
        g.ring(x, top, w, boxH, Theme.rule, 0f, 1f)
        var y = top + pad
        for (i in first until lastFit) {
            val (cap, p) = rows[i]
            if (p == null) {
                if (i > first && cap == "SAVED IN THE GAME") g.rect(x + 14f, y + 2f, w - 28f, 1f, Theme.rule)
                t.draw(fCap, t.fit(fCap, cap!!, w - 28f), x + 14f, y + capH - 10f, if (cap.startsWith("none")) Theme.dim else Theme.caption)
                y += capH
                continue
            }
            val (hov, click) = ui.interact("presetItem$i", x + 1f, y, w - 2f, rowH)
            if (hov > 0.01f) g.rect(x + 1f, y, w - 2f, rowH, Theme.raisedHi.a(hov))
            val chosen = p === preset
            val rightText = if (p.saved) p.tip.removeSuffix(" changed").removePrefix("every setting at its ") else ""
            val rightW = if (rightText.isEmpty()) 0f else t.width(fDesc, rightText) + 10f
            t.draw(fName, t.fit(fName, shortName(p), w - 44f - rightW), x + 14f, y + rowH / 2f + fName.cap / 2f,
                if (chosen) Theme.white else Theme.grey.mix(Theme.white, hov))
            if (rightText.isNotEmpty()) t.right(fDesc, rightText, x + w - 30f, y + rowH / 2f + fDesc.cap / 2f, Theme.dim)
            if (chosen) g.rect(x + w - 20f, y + rowH / 2f - 3f, 6f, 6f, Theme.white)
            if (click) {
                presetOpen = false
                model.applyPreset(p)
            }
            y += rowH
        }
        if (first > 0) t.right(fDesc, "↑ more", x + w - 14f, top + pad + 18f, Theme.dim)
        if (lastFit < rows.size) t.right(fDesc, "↓ more", x + w - 14f, top + boxH - 10f, Theme.dim)
        // a press outside the list or on the field closes it, as does Escape
        val inBox = ui.hit(x, top, w, boxH)
        if (ui.escape || (ui.pressed && !inBox)) presetOpen = false
        if (ui.pressed && !inBox) ui.pressed = false   // the press that closes the list does nothing else
        ui.inPopup = false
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
            t.center(fBtnWait, label, x + w / 2f, y + h / 2f + fBtnWait.cap / 2f, Theme.grey)
            return
        }
        val (hov, click) = ui.interact("play", x, y, w, h, ready)
        val press = ui.ease("play.p", if (ui.isActive("play")) 1f else 0f, 30f)
        g.glow(x, y + 6f, w, h, Col(1f, 1f, 1f, 0.04f + 0.07f * hov), 0f, 22f)
        g.rect(x, y, w, h, Theme.white.mix(Col(1f, 1f, 1f), hov).mix(Theme.caption, press))
        // "PLAY" and, through Steam, the Steam mark beside it: the pair stays centred as the mark slides in.
        val k = ui.ease("play.steam", if (model.steam) 1f else 0f, 14f)
        val gap = 18f
        val textW = t.width(fPlay, "PLAY")
        val total = textW + k * (gap + icSteamPlay.size)
        val tx = x + (w - total) / 2f
        val base = y + h / 2f + fPlay.cap / 2f
        t.draw(fPlay, "PLAY", tx, base, Theme.ink)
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
    private var onlyMod = false
    private var singlePlayer = false
    private var saveList: List<File> = emptyList()
    private var saveIdx = 0
    private var copiedAt = -10f
    private var now = 0f

    private fun openReport() {
        saveList = model.saves()
        saveIdx = 0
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
        t.draw(fBig, "REPORT AN ISSUE", x, y, Theme.white)
        if (secondary("reportClose", x + cw, y - 15f, "CLOSE  ESC")) reportOpen = false
        y += 14f + gapS

        // 1. before you report
        y = head(x, y, cw, "BEFORE YOU REPORT", listOf(x + cw to "STILL HAPPENS?"))
        onlyMod = step(x, y, cw, stepH, "1", "Test with only PZ Optimization",
            "Main menu > Mods: turn every other mod off, restart the game, try again.", "step1", onlyMod)
        g.rect(x, y + stepH, cw, 1f, Theme.rowLine)
        singlePlayer = step(x, y + stepH, cw, stepH, "2", "Test in single player",
            "A single-player save, not a server: a server brings its own mods and settings.", "step2", singlePlayer)
        y += 2 * stepH + gapS

        // 2. the files
        y = head(x, y, cw, "FILES TO ATTACH")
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
            if (button("$id.open", x + cw - 2 * bw - bg, cy - 15f, bw, 30f, "OPEN", font = fCap)) model.openFile(f)
            if (button("$id.show", x + cw - bw, cy - 15f, bw, 30f, "SHOW", font = fCap)) model.reveal(f)
        }
        val settings = model.settingsFile
        fileRow(0, "Settings", Model.home(settings), if (settings.isFile) "${count(settings)} changed" else "all defaults, no file")
        openShow("rf0", settings, y + fileH / 2f); y += fileH
        val mods = model.modsFile
        val nMods = model.modList().size
        fileRow(1, "Mod list", Model.home(mods), if (mods.isFile) "$nMods mod${if (nMods == 1) "" else "s"} on" else "no file: no mods")
        openShow("rf1", mods, y + fileH / 2f); y += fileH

        // the save: < name > to pick another, ZIP A COPY, SHOW the zip
        run {
            val cy = y + fileH / 2f
            t.draw(fName, "Save", x, cy + fName.cap / 2f, Theme.white)
            val save = saveList.getOrNull(saveIdx)
            if (save == null) {
                t.draw(fLog, "no save in ${Model.home(File(model.zomboidDir, "Saves"))}", colPath, cy + fLog.cap / 2f, Theme.dim)
            } else {
                val aw = 22f
                val (hl, cl) = ui.interact("save<", colPath - 6f, cy - 14f, aw, 28f, saveIdx > 0)
                t.draw(fLog, "<", colPath, cy + fLog.cap / 2f, if (saveIdx > 0) Theme.grey.mix(Theme.white, hl) else Theme.rowLine)
                if (cl) saveIdx--
                val label = "${save.parentFile.name} / ${save.name}"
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
                    zip != null -> "copying ${(100 * model.zipDone / maxOf(1L, model.zipTotal)).coerceAtMost(100)} %"
                    size == null -> "${age(save)} · measuring"
                    else -> "${age(save)} · ${Model.mb(size)}"
                }
                t.right(fDesc, t.fit(fDesc, info, infoW), colInfo, cy + fDesc.cap / 2f, Theme.dim)
                val prog = if (zip != null) model.zipDone.toFloat() / maxOf(1L, model.zipTotal) else 0f
                if (zip != null) ui.animating = true
                if (button("rf2.zip", x + cw - 2 * bw - bg, cy - 15f, bw, 30f, if (zip != null) "…" else "ZIP", prog, fCap)) model.zipSave(save)
                val zipFile = model.lastZip ?: model.reportRoot
                if (button("rf2.show", x + cw - bw, cy - 15f, bw, 30f, "SHOW", font = fCap)) model.reveal(zipFile)
            }
            g.rect(x, y + fileH, cw, 1f, Theme.rowLine)
        }
        y += fileH
        val console = model.consoleFile
        fileRow(3, "console.txt", Model.home(console), if (console.isFile) "${Model.mb(console.length())} · ${age(console)}" else "no game run yet", last = true)
        openShow("rf3", console, y + fileH / 2f); y += fileH
        y += 10f
        t.draw(fDesc, t.fit(fDesc, "console.txt is the last game's log: the next launch starts it over, so attach it before playing again.", cw), x, y + 12f, Theme.dim)
        t.draw(fDesc, t.fit(fDesc, "GitHub takes files up to 25 MB, Discord 10 MB: put a bigger save zip on a file host and paste its link.", cw), x, y + 12f + noteH, Theme.dim)
        y += 2 * noteH + gapS

        // 3. the template, copied with its ticks and this machine's versions filled in
        val text = model.reportTemplate(onlyMod, singlePlayer)
        val copied = now - copiedAt < 2f
        if (copied) ui.animating = true
        y = head(x, y, cw, "TEMPLATE FOR GITHUB OR DISCORD")
        if (secondary("reportCopy", x + cw, y - 11f - fCap.cap / 2f, if (copied) "COPIED" else "COPY")) {
            model.clipboard(text)
            copiedAt = now
            model.log("report template copied to the clipboard", Tone.GOOD)
        }
        y += 12f
        val boxBottom = py + ph - pad - footH - gapS
        val boxH = boxBottom - y
        g.rect(x, y, cw, boxH, Theme.side)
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
        if (lines.size > fit) t.right(fDesc, "+${lines.size - fit} lines in the copy", x + cw - 14f, y + boxH - 10f, Theme.dim)

        // footer: where to send it
        val fy = py + ph - pad - footH
        t.draw(fDesc, t.fit(fDesc, "GitHub: versions, system and mods filled in.", cw - 2 * 230f - 30f), x, fy + footH / 2f + fDesc.cap / 2f, Theme.dim)
        if (button("reportDiscord", x + cw - 2 * 220f - 10f, fy, 220f, footH, "OPEN DISCORD")) model.openUrl(Model.DISCORD)
        if (button("reportGithub", x + cw - 220f, fy, 220f, footH, "OPEN GITHUB FORM", primary = true)) model.report("bug")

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
        .let { "$it setting${if (it == 1) "" else "s"}" }

    private fun age(f: File): String {
        val t = java.time.LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(f.lastModified()), java.time.ZoneId.systemDefault())
        val today = java.time.LocalDate.now()
        return when (t.toLocalDate()) {
            today -> "today " + t.format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))
            today.minusDays(1) -> "yesterday"
            else -> t.format(java.time.format.DateTimeFormatter.ofPattern("d MMM", java.util.Locale.ENGLISH))
        }
    }

    private fun easeOut(v: Float) = 1f - (1f - v).pow(3)

    companion object {
        val OFF_ON = listOf("OFF", "ON")
        val NO_YES = listOf("NO", "YES")
        const val STRIP = 108f   // 80 px of the 630 cards, scaled to the window
        const val WORKTREES = 2  // the WORKTREES tab
        const val MODS = 3
        const val SAVES = 4
        const val SIDE = 360f    // the play sidebar
        const val TOGGLE = 82f   // an OFF | ON box
    }
}
