package pzopt.launcher

import java.io.BufferedReader
import java.io.File
import java.io.Writer
import java.nio.file.Files
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * The PZ OPTIMIZATION screen of the game in use, asked for what it shows. [MenuHost] runs it in a process of its own, so what is here
 * is always what that game's screen has: its tabs, settings, texts, choices, defaults and presets. What an action changes is saved
 * here ([Settings]), into the files that screen reads. Requests run one after another on a worker; the page draws the last answers.
 */
class Menu(private val model: Model, private val wake: () -> Unit) {
    class Tab(val id: String, val label: String, val short: String, val title: String, val note: String?, val off: Boolean)
    class Choice(val label: String, val note: String?, val current: Boolean)
    class Row(val i: Int, val id: String, val kind: String, val label: String, val value: String?, val count: String?, val depth: Int, val anchor: String?,
              val key: String?, val switch: Boolean, val on: Boolean, val pinned: Boolean, val changed: Boolean, val dim: Boolean, val kids: Boolean, val folded: Boolean,
              val open: Boolean, val link: String?, val choices: List<Choice>, val numbers: List<Pair<String, String>>, val colour: String?)
    class Page(val id: String, val query: String, val rows: List<Row>, val head: String?)
    class Reason(val axis: String, val level: Int, val word: String, val text: String)
    /** What the screen's card says about a row. */
    class Card(val id: String, val title: String, val text: String, val summary: String?, val why: List<Reason>, val key: String?, val restart: Boolean?,
               val released: String?, val java: String?, val reset: Boolean)
    class Preset(val i: Int, val head: String?, val label: String?, val note: String?, val current: Boolean, val pick: Boolean, val danger: Boolean)

    @Volatile var tabs: List<Tab> = emptyList(); private set
    @Volatile var page: Page? = null; private set
    @Volatile var card: Card? = null; private set
    @Volatile var presets: List<Preset> = emptyList(); private set
    @Volatile var presetName: String? = null; private set
    /** Why there is nothing to show. */
    @Volatile var problem: String? = null; private set

    // what the screen wants of the player; the page takes them
    @Volatile var ask: String? = null
    @Volatile var entry: Pair<String, String>? = null
    @Volatile var go: Pair<String, String?>? = null
    @Volatile var said: String? = null
    @Volatile private var clip: String? = null

    private val waiting = AtomicInteger()
    val busy: Boolean get() = waiting.get() > 0

    private val worker = Executors.newSingleThreadExecutor { Thread(it, "menu").apply { isDaemon = true } }
    @Volatile private var proc: Process? = null
    private var to: Writer? = null
    private var from: BufferedReader? = null
    @Volatile private var tmp: File? = null
    private lateinit var folder: File       // the Zomboid folder of its game: a change goes there, whatever is in use by then
    @Volatile private var deadline = Long.MAX_VALUE

    private var of: String? = null          // the game and build [proc] runs
    private var checkedAt = 0L
    @Volatile private var synced = ""       // the settings files it knows
    @Volatile private var want: Pair<String, String> = "" to ""
    @Volatile private var picked: String? = null
    private var hiddenAt = 0L

    init {
        Thread({
            while (true) {
                Thread.sleep(500)
                if (System.currentTimeMillis() > deadline) { deadline = Long.MAX_VALUE; proc?.destroyForcibly() }   // its reader gets the end of the stream
            }
        }, "menu-watch").apply { isDaemon = true }.start()
        Runtime.getRuntime().addShutdownHook(Thread { proc?.destroyForcibly()?.waitFor(2, TimeUnit.SECONDS); tmp?.deleteRecursively() })
    }

    /** Before each frame. [shown]: the page is open; three seconds after it is not, the process ends (on Windows it holds the game's files). */
    fun tick(shown: Boolean) {
        clip?.let { clip = null; model.clipboard(it) }
        val now = System.currentTimeMillis()
        if (!shown) {
            if (of != null && hiddenAt == 0L) hiddenAt = now
            if (of != null && now - hiddenAt > 3000) close()
            return
        }
        hiddenAt = 0L
        if (now - checkedAt < 500 && of != null) return
        checkedAt = now
        val game = model.gameDir?.takeIf { model.state == "ready" || model.state == "stale" } ?: return close()
        // every file of the screen, and the list an install writes last: read halfway through one, it is read again after it
        val files = File(game, "media/lua/client/pzopt").listFiles().orEmpty().sorted() + File(game, "pzopt/Config.class") + File(game, "pzopt-installed.txt")
        val id = files.joinToString(prefix = "${game.path} ") { "${it.name} ${it.lastModified()}" }
        if (id != of) {
            close()
            of = id
            val zomboid = model.zomboidDir
            job(afresh = true) {
                folder = zomboid
                start(game)
                sync()
                refresh(tabsToo = true)
            }
        } else if (Settings.stamp(model.zomboidDir) != synced && !busy) {
            job { sync(); refresh(tabsToo = true) }
        }
    }

    /** Ends the process: before the game's files change, and when the page is left. */
    fun close() {
        if (of == null) return
        of = null
        page = null; card = null
        waiting.incrementAndGet()
        worker.execute { try { stop() } finally { waiting.decrementAndGet() } }
    }

    // --- what the page does ----------------------------------------------------------------------------------------

    /** Shows a tab, "problems/<n>", or "search" with its words. */
    fun open(id: String, query: String = "") {
        if (want == id to query) return
        want = id to query
        if (of != null) job { if (want == id to query) refresh() }      // typing on: only the last words are looked up
    }

    fun select(row: Row) {
        if (picked == row.id && card != null) return
        picked = row.id
        job { if (picked == row.id) detail() }
    }

    fun act(row: Row, what: String, arg: String = "") {
        if (what !in LOOKS && !free()) return
        job { request("act", row.i.toString(), what, arg); if (what != "open") refresh(tabsToo = row.key != null) }
    }

    fun foldAll(fold: Boolean) = job { request("foldAll", fold.toString()); refresh() }
    fun pick(p: Preset) { if (free()) job { request("pick", p.i.toString()); refresh(tabsToo = true) } }
    fun save() { if (free()) job { request("save") } }
    fun export() = job { request("export") }
    fun import(text: String) { if (free()) job { request("import", text); refresh(tabsToo = true) } }
    fun answer(yes: Boolean) = job { request("answer", if (yes) "yes" else "no"); refresh(tabsToo = true) }
    fun typed(text: String) = job { request("typed", text); refresh(tabsToo = true) }

    private fun free(): Boolean {
        val p = model.optionsProblem() ?: return true
        said = p
        model.log(p, Tone.BAD)
        return false
    }

    // --- the worker ------------------------------------------------------------------------------------------------

    private fun job(afresh: Boolean = false, what: () -> Unit) {
        waiting.incrementAndGet()
        worker.execute {
            try { if (afresh) problem = null; if (problem == null) what() }
            catch (t: Throwable) {
                problem = t.message ?: t.javaClass.simpleName
                model.log(tr("the PZ OPTIMIZATION screen of this game cannot be read: {0}", problem), Tone.BAD)
                stop()
            } finally {
                waiting.decrementAndGet()
                wake()
            }
        }
    }

    private fun start(game: File) {
        val dir = Files.createTempDirectory("pzopt-menu").toFile().also { tmp = it }     // the game's classes put their small files here, not into Zomboid
        val win = model.os == "windows"
        val java = listOf(File(game, if (win) "jre64/bin/java.exe" else "jre64/bin/java")).plus(
            listOf("aarch64", "x86_64").map { File(game.parentFile, "PlugIns/jre-$it/Contents/Home/bin/java") }).firstOrNull { it.canExecute() }?.path
            ?: ProcessHandle.current().info().command().orElse("java")
        val own = File(MenuHost::class.java.protectionDomain.codeSource.location.toURI())
        val cp = listOf(own, game, File(game, "projectzomboid.jar")).joinToString(File.pathSeparator)
        // a -Dpzopt. of the game's own start pins a setting there, so it does here
        val pins = runCatching { Regex("\"(-Dpzopt\\.[\\w.]+=[^\"]*)\"").findAll(File(game, "ProjectZomboid64.json").readText()).map { it.groupValues[1] }.toList() }.getOrDefault(emptyList())
            .filter { !it.startsWith("-Dpzopt.userOptionsFile") }
        val pb = ProcessBuilder(listOf(java, "-Xmx256m", "-XX:+UseSerialGC", "-XX:TieredStopAtLevel=1", "-Djava.awt.headless=true", "-Duser.home=${dir.path}") + pins +
            listOf("-Dpzopt.launcher.lang=${Language.tag}", "-Dpzopt.userOptionsFile=${File(dir, "options.ini").path}", "-cp", cp, "pzopt.launcher.MenuHost", game.path))
        pb.environment().keys.removeAll(setOf("JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS", "JDK_JAVA_OPTIONS"))
        val log = File(dir, "log.txt")
        val p = pb.directory(game).redirectError(log).start()
        proc = p
        to = p.outputStream.writer(Charsets.UTF_8)
        from = p.inputStream.bufferedReader(Charsets.UTF_8)
        try { answer(20_000) }
        catch (t: Throwable) { throw IllegalStateException(t.message + (runCatching { log.readLines().lastOrNull { it.isNotBlank() } }.getOrNull()?.let { " ($it)" } ?: "")) }
    }

    private fun stop() {
        runCatching { to?.close() }
        proc?.let { if (!it.waitFor(1, TimeUnit.SECONDS)) it.destroyForcibly().waitFor(2, TimeUnit.SECONDS) }
        proc = null; to = null; from = null
        tmp?.deleteRecursively(); tmp = null
        synced = ""
    }

    private fun request(vararg fields: String): Any? {
        val w = to ?: error(tr("it is not running"))
        w.write(fields.joinToString("\t", transform = MenuHost::escape) + "\n")
        w.flush()
        val m = answer(10_000)
        @Suppress("UNCHECKED_CAST")
        fun strings(k: String) = (m[k] as? Map<String, Any?>)?.mapValues { it.value.toString() }.orEmpty()
        val set = strings("set"); val game = strings("game")
        val presets = m["presets"] as? String; val export = m["export"] as? String
        if (set.isNotEmpty() || game.isNotEmpty() || presets != null || export != null) {
            if (model.saveSettings(folder, set, game, presets, export)) synced = Settings.stamp(folder) else sync()
        }
        (m["clipboard"] as? String)?.let { clip = it }
        (m["message"] as? String)?.let { said = it; model.log(it) }
        (m["ask"] as? String)?.let { ask = it }
        (m["entry"] as? Map<*, *>)?.let { entry = it["title"].toString() to it["text"].toString() }
        (m["go"] as? Map<*, *>)?.let { go = it["node"].toString() to it["key"] as? String }
        return m["result"]
    }

    @Suppress("UNCHECKED_CAST")
    private fun answer(ms: Long): Map<String, Any?> {
        deadline = System.currentTimeMillis() + ms
        val line = try { from!!.readLine() } finally { deadline = Long.MAX_VALUE }
        val m = Json.parse(line ?: error(tr("it ended or did not answer"))) as Map<String, Any?>
        (m["error"] as? String)?.let { error(it) }
        return m
    }

    private fun sync() {
        synced = Settings.stamp(folder)
        request("options", Settings.read(folder).entries.joinToString("\n") { "${it.key}=${it.value}" }, Settings.readPresets(folder))
    }

    private fun refresh(tabsToo: Boolean = false) {
        if (tabsToo) {
            tabs = list(request("tabs")).map { Tab(it.s("id")!!, it.s("label")!!, it.s("short") ?: it.s("label")!!, it.s("title") ?: "", it.s("note"), it["off"] == true) }
            val p = request("presets") as Map<*, *>
            presetName = p["name"] as? String
            presets = list(p["entries"]).map { Preset(it.n("i"), it.s("head"), it.s("label"), it.s("note"), it["current"] == true, it["pick"] == true, it["danger"] == true) }
        }
        val (id, query) = want.let { if (it.first.isEmpty()) (tabs.firstOrNull()?.id ?: return) to "" else it }
        val r = request("page", id, query) as Map<*, *>
        page = Page(id, query, list(r["rows"]).map(::row), r["head"] as? String)
        detail()
    }

    private fun detail() {
        val rows = page?.rows ?: return
        val r = rows.firstOrNull { it.id == picked } ?: rows.firstOrNull { it.kind == "setting" || it.kind == "node" } ?: rows.firstOrNull()
        if (r == null) { card = null; return }
        picked = r.id
        val d = request("detail", r.i.toString()) as? Map<*, *> ?: return
        card = Card(r.id, d.s("title") ?: r.label, d.s("text") ?: "", d.s("summary"), list(d["why"]).map { Reason(it.s("axis")!!, it.n("level"), it.s("word")!!, it.s("text")!!) },
            d.s("key"), d["restart"] as? Boolean, d.s("released"), d.s("java"), d["reset"] == true)
    }

    private fun row(m: Map<*, *>) = Row(m.n("i"), m.s("id") ?: "row${m.n("i")}", m.s("kind") ?: "note", m.s("label") ?: "", m.s("value"), m.s("count"), m.n("depth"), m.s("anchor"), m.s("key"),
        m["switch"] == true, m["on"] == true, m["pinned"] == true, m["changed"] == true, m["dim"] == true, m["kids"] == true, m["folded"] == true, m["open"] == true, m.s("link"),
        list(m["options"]).map { Choice(it.s("label") ?: "", it.s("note"), it["current"] == true) }, list(m["numbers"]).map { it.s("label")!! to it.s("value")!! }, m.s("colour"))

    private fun list(v: Any?): List<Map<*, *>> = (v as? List<*>)?.map { it as Map<*, *> } ?: emptyList()
    private fun Map<*, *>.s(k: String) = this[k] as? String
    private fun Map<*, *>.n(k: String) = (this[k] as? Double)?.toInt() ?: 0

    private companion object {
        val LOOKS = setOf("fold", "open")      // these change what is shown, no setting
    }
}
