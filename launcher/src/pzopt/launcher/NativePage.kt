package pzopt.launcher

/** A worktree's native images in the WORKTREES tab: the row in the detail, and the dialog that makes, checks and removes the one for this PC and the one for an Android phone (see Native, Phone). */
class NativePage(private val ui: Ui, private val model: Model, private val s: Screen, private val page: WorktreesPage) {
    private val g = ui.g
    private val t = ui.t
    private val wts get() = model.worktrees
    private val native get() = wts.native

    private var shown: Worktree? = null
    val open: Boolean get() = shown != null

    /** The row tr("Native image"): switched on or off when there is one, else the way to it. */
    fun row(wt: Worktree?, x: Float, lx: Float, y: Float, w: Float) {
        t.draw(s.fDesc, tr("Native image"), x, y, Theme.dim)
        val end = x + w
        fun say(text: String, at: Float, to: Float, c: Col = Theme.grey) = t.draw(s.fDesc, t.fit(s.fDesc, text, to - at), at, y, c)
        if (wt == null) { say(tr("for worktrees: NEW FROM THIS makes one of the main game, convert that"), lx, end); return }
        val at = end - t.width(s.fCap, tr("CONVERT…")) - 30f
        val i = native.image(wt)
        val died = native.died[wt.dir.path]
        if (i == null) {
            say(if (native.phone(wt) != null) tr("Java starts it here. The package for the phone is ready") else if (Phone.problem(model.os, native.pc.arch) == null) tr("Java starts it. An image can help a slow PC, or be for an Android phone") else tr("Java starts it. An image can help a slow PC"), lx, at)
            if (s.secondary("wtNative", end, y - 4f, tr("CONVERT…"))) show(wt)
            return
        }
        val on = s.switch("wtNativeOn", lx, y - 15f, wt.image)
        if (on != wt.image) model.useImage(wt, on)
        val tx = lx + Screen.TOGGLE + 12f
        when {
            i.stale.isNotEmpty() -> say(tr("out of date: {0}. Java starts it", i.stale[0]), tx, at, Theme.white)
            died != null -> say(tr("it ended while it started ({0})", died), tx, at, Theme.white)
            wt.image -> say(tr("PLAY starts the image") + (i.made?.let { tr(" of {0}", s.day(it)) } ?: ""), tx, at, Theme.white)
            else -> say(tr("off: Java starts it"), tx, at)
        }
        if (s.secondary("wtNative", end, y - 4f, if (i.stale.isNotEmpty()) tr("CONVERT…") else tr("DETAILS…"))) show(wt)
    }

    private var ready: Native.Ready? = null
    private var looking = false
    private var lookedFor: Any? = null
    /** The dialog is about the image for a phone, not the one for this PC. */
    private var phone = false

    internal fun show(wt: Worktree, phone: Boolean = false) {
        shown = wt
        this.phone = phone
        ready = null; lookedFor = null
        ui.set("native.open", 0f)
    }

    private fun key(wt: Worktree) = Triple(wt.dir.path, wt.imageMods, phone)

    /** The PC is looked at on a worker, again when the choice of mods or of the target changes. */
    private fun look(wt: Worktree) {
        val key = key(wt); val phone = phone
        if (lookedFor == key || looking) return
        lookedFor = key; looking = true
        Thread({
            try { ready = native.ready(wt, phone) } catch (e: Throwable) { model.log(tr("cannot look at this PC: {0}", e.message), Tone.BAD) } finally { looking = false; model.wake() }
        }, "native-ready").apply { isDaemon = true }.start()
    }

    fun dialog(w: Float, h: Float) {
        // an image that ended at its start: the player pressed PLAY, so the answer comes to them
        model.worktree?.let { if (shown == null && native.died[it.dir.path] != null && told.add(it.dir.path + native.died[it.dir.path])) show(it) }
        val wt = shown?.let { o -> model.worktreeList().firstOrNull { it.dir == o.dir } } ?: run { shown = null; return }
        val can = Phone.problem(model.os, native.pc.arch) == null
        if (!can) phone = false
        look(wt)
        ui.inPopup = true
        val open = ui.ease("native.open", 1f, 16f)
        val pad = 36f; val rowH = 24f; val lineH = 18f
        val pw = minOf(860f, w - 2 * 72f)
        val cw = pw - 2 * pad
        val r = ready?.takeIf { lookedFor == key(wt) && !looking }
        val i = if (phone) null else native.image(wt)
        val pack = if (phone) native.phone(wt) else null
        val died = if (phone) null else native.died[wt.dir.path]
        val linux = model.os == "linux"
        val system = if (model.os == "windows") "Windows" else "macOS"

        val about = s.wrap(s.fDesc, if (phone) tr("Compiles this worktree's game, with PZ Optimization, for an Android phone with Zomdroid. Everything goes into one file; nothing changes on this PC. ") +
            tr("EXPERIMENTAL.") else tr("Compiles this worktree's game, with PZ Optimization and its Java mods, into one program ahead of time, on this PC. ") +
            tr("The game with Java stays as it is, and you can switch back at any time."), cw)
        val worth = s.wrap(s.fDesc, if (phone) tr("Copy the file to the phone, with a cable or over your home network. In Zomdroid open \"Optimization\", choose an instance with the same game version, ") +
            tr("tap \"Import…\" under \"Native image\" and pick the file. Zomdroid 1.6.0 cannot do that yet: it needs a newer version. The file holds the game's code: keep it to yourself.") else tr("It is for slow PCs with few cores: on a laptop with 4 cores the game ran about twice as fast in the first minutes and 28 % faster after five (Linux). ") +
            tr("On a fast PC it is no faster, and with many mods it was slower."), cw)
        val warn = if (linux || phone) emptyList() else s.wrap(s.fDesc, (if (model.os == "macos") tr("EXPERIMENTAL: tried on one Mac only. What PZ Optimization reads from picture files stays off in it (clips in the menu, reflections on props). ")
            else tr("EXPERIMENTAL: not tested on {0} yet. ", system)) + tr(PAUSES), cw)
        val dead = if (died == null) emptyList() else s.wrap(s.fDesc, tr("The image ended while the game started: {0}. Its output is in start.log. START WITH JAVA works as before.", died), cw).take(4)
        val checks = r?.checks.orEmpty()
        val texts = checks.map { c -> s.wrap(s.fDesc, c.text, cw - 150f - 20f - if (c.link != null) 70f else 0f).take(2) }
        val checkH = if (r == null) rowH else texts.sumOf { (it.size * 17f + 9f).toDouble() }.toFloat()
        val modLines = when {
            phone -> listOf(tr("Not in the image for a phone, and Zomdroid loads none beside it. Lua mods work as they are."))
            !wt.imageMods -> listOf(tr("Built without them: in the image they do nothing. Lua mods work as they are."))
            r == null -> listOf(tr("reading the mods…"))
            r.mods.loader == null -> listOf(tr("None is switched on. Lua mods work as they are."))
            else -> s.wrap(s.fDesc, tr("Built in: {0}. Lua mods work as they are.", r.mods.fit.joinToString(", ") { it.name }), cw).take(3) +
                r.mods.out.take(4).flatMap { s.wrap(s.fDesc, tr("Left out: {0}, it {1}.", it.name, it.problem), cw).take(2) }
        }
        val hasMods = !phone && (r?.mods?.loader != null || !wt.imageMods)
        val targetH = if (can) 44f else 0f
        val only = if (can) emptyList() else s.wrap(s.fDesc, tr("An image for an Android phone (Zomdroid) can be made on a Linux PC only."), cw)
        val ph = pad + 44f + 24f + targetH + (if (can) 0f else only.size * lineH + 6f) + (dead.size * lineH + if (dead.isEmpty()) 0f else 12f) + (about.size + worth.size + warn.size) * lineH + 12f + (if (warn.isEmpty()) 0f else 8f) + 22f +
            11f + 10f + checkH + 26f + 11f + 10f + modLines.size * lineH + (if (hasMods) 40f else 0f) + 34f + 42f + 26f + pad
        val (px, py) = page.sheet(w, h, pw, ph, open)
        val x = px + pad
        var y = py + pad + 30f
        val closeW = 140f
        t.draw(s.fBig, t.fit(s.fBig, tr("NATIVE IMAGE"), cw - closeW), x, y, Theme.white)
        var close = s.secondary("nativeClose", x + cw, y - 15f, tr("CLOSE  ESC"))
        t.right(s.fDesc, t.fit(s.fDesc, wt.name, cw - closeW), x + cw, y + 14f, Theme.dim)
        y += 14f + 26f
        if (can) {
            val v = s.choice("nativeTarget", x, y - 12f, 320f, 28f, listOf(tr("THIS PC"), tr("ANDROID PHONE")), if (phone) 1 else 0, enabled = native.died[wt.dir.path] == null)
            phone = v == 1
            y += targetH
        }
        fun lines(l: List<String>, c: Col) { for (a in l) { t.draw(s.fDesc, a, x, y, c); y += lineH } }
        if (dead.isNotEmpty()) { lines(dead, Theme.white); y += 12f }
        lines(about, Theme.grey); y += 6f
        lines(worth, Theme.grey); y += 6f
        if (warn.isNotEmpty()) { lines(warn, Theme.white); y += 8f }
        if (only.isNotEmpty()) { lines(only, Theme.dim); y += 6f }
        y += 14f

        y = s.head(x, y, cw, tr("THIS PC")) + 10f
        if (r == null) { t.draw(s.fDesc, tr("looking…"), x, y + 12f, Theme.dim); ui.animating = true; y += rowH }
        else for ((k, c) in checks.withIndex()) {
            val base = y + 13f
            val bad = c.ok == false
            t.draw(s.fDesc, if (bad) tr("NO") else if (c.ok == true) if (Language.chinese) tr("YES") else "OK" else "·", x, base, if (bad) Theme.white else Theme.dim)
            t.draw(s.fDesc, tr(c.name), x + 34f, base, if (bad) Theme.white else Theme.grey)
            for ((n, l) in texts[k].withIndex()) t.draw(s.fDesc, l, x + 150f, base + n * 17f, if (bad) Theme.white else Theme.grey)
            if (c.link != null && s.secondary("nativeLink$k", x + cw, base - 4f, if (bad) tr("GET IT") else tr("READ"))) model.openUrl(c.link)
            y += texts[k].size * 17f + 9f
        }
        y += 26f

        y = s.head(x, y, cw, tr("JAVA MODS")) + 10f
        for (l in modLines) { t.draw(s.fDesc, l, x, y + 13f, Theme.grey); y += lineH }
        if (hasMods) {
            val v = s.choice("nativeMods", x, y + 12f, 260f, 28f, listOf(tr("LEAVE OUT"), tr("BUILD IN")), if (wt.imageMods) 1 else 0)
            if ((v == 1) != wt.imageMods) model.setWorktree(wt, tr("image-mods"), v == 1)
            y += 40f
        }

        val busy = wts.job != null
        val fy = py + ph - pad - 42f
        val failed = (if (phone) native.failedPhone else native.failed)[wt.dir.path].orEmpty()
        val state = when {
            failed.isNotEmpty() -> tr("Last time it did not work: {0}", failed)
            busy -> tr("wait: {0} {1}", wts.job?.action, wts.job?.name)
            pack != null && pack.stale.isNotEmpty() -> tr("The file is out of date: {0}.", pack.stale.joinToString(", "))
            pack != null -> tr("{0}, made {1}, {2}. SHOW FILE opens its folder.", pack.name, pack.made?.let { s.day(it) } ?: "", Model.mb(pack.size))
            i == null && r?.little == true -> tr("Takes 20 to 40 minutes with this little free memory. Close other programs and do not play meanwhile.")
            i == null -> tr("Takes 5 to 15 minutes at low priority; do not play meanwhile.")
            i.stale.isNotEmpty() -> tr("The image is out of date: {0}.", i.stale.joinToString(", "))
            else -> tr("Made {0}, {1}{2}. It fits.", i.made?.let { s.day(it) } ?: "", Model.mb(i.size),
                if (i.mods.isEmpty()) tr(", without Java mods") else tr(", with {0}", i.mods.joinToString(", ")))
        }
        t.draw(s.fDesc, t.fit(s.fDesc, state, cw), x, fy - 16f, if (failed.isNotEmpty()) Theme.white else Theme.dim)
        val gap = 10f; val bw = (cw - 3 * gap) / 4f
        if (s.button("nativeLogs", x, fy, bw, 42f, tr("SHOW LOGS"), enabled = native.logs(wt).isDirectory)) model.reveal(native.logs(wt))
        if (phone) { if (s.confirm("nativeDelete", x + bw + gap, fy, bw, 42f, tr("DELETE FILE"), s.fButton, enabled = pack != null && !busy)) model.deletePhone(wt) }
        else if (s.confirm("nativeDelete", x + bw + gap, fy, bw, 42f, tr("DELETE IMAGE"), s.fButton, enabled = i != null && !busy)) model.deleteImage(wt)
        if (phone) { if (s.button("nativeShow", x + 2 * (bw + gap), fy, bw, 42f, tr("SHOW FILE"), primary = pack?.stale?.isEmpty() == true, enabled = pack != null)) model.reveal(pack!!.file) }
        else if (s.button("nativeJava", x + 2 * (bw + gap), fy, bw, 42f, tr("START WITH JAVA"), primary = died != null, enabled = !busy && !wts.running(wt))) {
            native.died.remove(wt.dir.path)
            if (wt.image) model.useImage(wt, false)
            if (wt.dir != model.worktree?.dir) model.use(wt)
            model.play()
            close = true
        }
        val ok = r?.ok == true && !busy
        val fits = if (phone) pack?.stale?.isEmpty() else i?.stale?.isEmpty()          // null: there is none
        if (s.button("nativeGo", x + 3 * (bw + gap), fy, bw, 42f, if (fits == null) tr("CONVERT") else tr("CONVERT AGAIN"), primary = ok && died == null && fits != true, enabled = ok)) {
            model.convert(wt, phone); close = true
        }
        val inside = ui.hit(px, py, pw, ph)
        if (ui.escape || (ui.pressed && !inside)) { close = true; ui.pressed = false }
        if (close) shown = null
        ui.inPopup = false
    }

    private val told = HashSet<String>()

    companion object {
        private const val PAUSES = "Images for this system clean up their memory with the game stopped: in tests on Linux 20 to 70 ms once or twice a second, and about one second every few minutes."
    }
}
