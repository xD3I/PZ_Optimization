package pzopt.launcher

import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/**
 * The launcher's own code on this PC's game, without its window (tests/install/machines/run.sh): a worktree of the game, releases put into it in turn, each
 * started, and out again. INSTALL_DRIVE: root folder, the unpublished zip and the tag it goes by, the class folder of UpSwap; then the steps:
 * new, old:<commit>, oldest, zip, update (the in-game updater's own path to the zip), boot, remove.
 */
fun main(a: Array<String>) {
    val game = File(a[0]); val root = File(a[1]); val zip = File(a[2]); val tag = a[3]; val swap = File(a[4]); val steps = a.drop(5)
    var failed = 0
    fun check(what: String, ok: Boolean, more: String = "") { println((if (ok) "ok    " else "FAIL  ") + what + if (more.isEmpty()) "" else ": $more"); if (!ok) failed++ }
    fun wait(secs: Int, what: () -> Boolean): Boolean { val end = System.currentTimeMillis() + secs * 1000L; while (!what()) { if (System.currentTimeMillis() > end) return false; Thread.sleep(200) }; return true }
    root.mkdirs()
    val m = Model(game, false, File(root, "launcher.properties")) {}
    m.start()
    wait(90) { m.latestState != "checking" }; wait(40) { m.releases.size > 100 }
    Thread.sleep(4000)
    val mine = m.releases.filter { it.fits(m.revision) }
    println("      ${m.os}, game ${m.build} ${m.revision}: ${m.releases.size} releases in the list, ${mine.size} fit; newest ${mine.firstOrNull()?.tag}, oldest ${mine.lastOrNull()?.tag}")
    m.worktrees.setRoot(File(root, "trees"))
    val name = "install-test"
    m.worktreeList().firstOrNull { it.name == name }?.let { w -> m.worktrees.delete(w); wait(300) { m.worktrees.job == null } }
    val t0 = System.currentTimeMillis()
    val dir = m.worktrees.make(NewWorktree(name, Source("the game", game, m.mainZomboid, null, m.build), ModChoice.NONE, emptyList(), true, false), Job("CREATE", name))   // the player's own settings: they hold their answer to the game's terms page, which a new user folder asks again
    val w = m.worktrees.read(dir)!!
    println("      worktree made in ${(System.currentTimeMillis() - t0) / 1000} s")
    m.use(w)
    val g = w.game!!
    val json = File(g, "ProjectZomboid64.json")
    // a benchmark machine's own log option, with a path outside the worktree's sandbox: nothing a player has
    if (json.isFile) json.writeText(json.readText().replace(Regex("\\s*\"-Xlog:gc[^\"]*\",?")) { if (it.value.endsWith(",")) "" else "\n\"-Dx=x\"" })
    fun files() = g.walkTopDown().filter { it.isFile }.associate { it.relativeTo(g).path.replace('\\', '/') to "${it.length()} ${it.lastModified()}" }
    fun busy(what: String): Boolean { val ok = wait(900) { m.installer.job == null }; m.tick(); Thread.sleep(100); return ok && m.lastLines(12).any { what in it.text } }
    if (m.manifest != null) { m.uninstall(); check("what the game had is removed", busy("is removed")) }
    val stock = files(); val stockJson = json.takeIf { it.isFile }?.let { Json.parse(it.readText()) }
    println("      stock game: ${stock.size} files; pzopt left: ${stock.keys.filter { "pzopt" in it }}")

    fun whole(what: String) {
        val list = File(g, "pzopt-installed.txt").readLines().filter { !it.startsWith("#") }.map { it.substringBeforeLast(' ') }.toSet()
        val now = files()
        val stray = now.keys - stock.keys - list - setOf("pzopt-installed.txt")
        check("$what: nothing is left of another version", stray.isEmpty(), stray.take(5).joinToString())
        val lost = stock.filter { (k, v) -> k != "ProjectZomboid64.json" && k !in list && now[k] != v }.keys
        check("$what: the game's own files are as they were", lost.isEmpty(), lost.take(5).joinToString())
        val script = File(Model.ownFolder(m.os), "installer/install.sh")
        val p = ProcessBuilder("bash", script.path, "--dir", g.path, "--status").redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText(); p.waitFor()
        check("$what: every listed file is there and unchanged", "all files present and unchanged" in out, out.lines().filter { "MISSING" in it || "MODIFIED" in it }.take(4).joinToString())
        if (json.isFile) check("$what: the agent once in the launcher file", Regex("pzopt-agent\\.jar").findAll(json.readText()).count() == if (File(g, "pzopt/agent/pzopt-agent.jar").isFile) 1 else 0)
        val info = File(g, "pzopt/build-info.properties").readLines().firstOrNull { it.startsWith("commit=") } ?: "no commit noted"
        println("      $info, ${list.size} files, patches: ${File(g, "pzopt/pzopt.patch").isFile}, our copies of classes: ${File(g, "pzopt/overrides").walkTopDown().count { it.extension == "class" }}")
    }
    fun boot(what: String, pzopt: Boolean) {
        val console = File(w.zomboid, "console.txt"); console.delete(); w.launchLog.delete()
        val why = m.worktrees.startNow(w, false)
        if (why != null) { check("$what: the game starts", false, why + " " + (w.launchLog.takeIf { it.isFile }?.readLines()?.takeLast(5) ?: "")); return }
        fun text() = console.takeIf { it.isFile }?.readText().orEmpty()
        val t = System.currentTimeMillis()
        val menu = wait(150) { val s = text(); if (pzopt) "main menu item" in s || "options tab: " in s else "zombie.gameStates.MainScreenState" in s && "Game booting" in s }
        val secs = (System.currentTimeMillis() - t) / 1000
        Thread.sleep(6000)
        val up = m.worktrees.processes(w).any { it.isAlive }
        val s = text(); val said = w.launchLog.takeIf { it.isFile }?.readText().orEmpty()
        m.worktrees.processes(w).forEach { it.destroy() }
        if (!wait(20) { m.worktrees.processes(w).none { it.isAlive } }) m.worktrees.processes(w).forEach { it.destroyForcibly() }
        val copy = File(root, "log-" + what.replace(Regex("[^a-z0-9]+"), "-")); copy.mkdirs()
        File(copy, "console.txt").writeText(s); File(copy, "launch.log").writeText(said)
        val agent = Regex("\\[pzopt-agent\\].*").findAll(said + s).map { it.value }.distinct().toList()
        val bad = Regex("(NoSuchMethodError|NoSuchFieldError|VerifyError|IncompatibleClassChangeError|AbstractMethodError|LinkageError|NoClassDefFoundError|ClassFormatError|could not patch)[^\n]{0,160}").findAll(said + s).map { it.value }.distinct().toList()
        check("$what: the main menu after $secs s, still running 6 s later", menu && up)
        check("$what: no class error", bad.isEmpty(), bad.take(4).joinToString(" | "))
        val active = Regex("loaded override \\S+ \\(target revision \\w+, active\\)").findAll(s).count()
        if (pzopt) check("$what: PZ Optimization is on", active > 10, "$active edited classes reported") else check("$what: the stock game", "[pzopt]" !in s)
        agent.take(6).forEach { println("      $it") }
        println("      errors in the console: ${s.lines().count { it.startsWith("ERROR") }}; first: ${s.lines().firstOrNull { it.startsWith("ERROR") }?.take(200)}")
    }
    var last = ""
    for (st in steps) {
        val before = failed
        println("== $st")
        val r = when {
            st == "new" -> mine.first()
            st == "oldest" -> mine.last()
            st.startsWith("old:") -> mine.firstOrNull { it.commit == st.substring(4) }
            st == "zip" -> Release(tag, java.time.LocalDateTime.now(), m.revision, m.build, "", "", setOf(m.revision!!))
            else -> null
        }
        when {
            r != null -> { m.installRelease(r); check("the launcher installs ${r.commit}", busy("${r.commit} is installed"), m.lastLines(1).first().text); last = r.commit; if (failed == before) whole(r.commit) }
            st == "update" -> {
                val java = listOf(File(g, "jre64/bin/java"), File(g, "../PlugIns/jre-aarch64/bin/java"), File(g, "../PlugIns/jre-aarch64/Contents/Home/bin/java")).first { it.isFile }
                val p = ProcessBuilder(java.path, "-cp", "${swap.path}:.:projectzomboid.jar", "pzopt.UpSwap", zip.path, g.path, m.revision).directory(g).redirectErrorStream(true).start()
                val out = p.inputStream.bufferedReader().readText(); val code = p.waitFor()
                check("the in-game updater of $last goes to the patches", code == 0, out.lines().filter { it.isNotBlank() }.takeLast(3).joinToString(" | ").take(500)); last = "updated"; m.selectGame(game); m.use(w); if (failed == before) whole("updated")
            }
            st == "boot" -> boot("$last started", last != "stock")
            st == "remove" -> {
                m.uninstall(); check("the launcher removes it", busy("is removed"), m.lastLines(1).first().text); last = "stock"
                val now = files()
                val diff = (now.keys - stock.keys) + stock.keys.filter { it != "ProjectZomboid64.json" && now[it] != stock[it] }
                check("the game folder is as before", diff.isEmpty(), diff.take(6).joinToString())
                if (stockJson != null) check("the launcher file says the same as before", Json.parse(json.readText()) == stockJson)
            }
            else -> check("step $st", false, "no such release or step")
        }
    }
    m.use(null)
    m.worktrees.delete(w); wait(300) { m.worktrees.job == null }
    check("the test's game copy is deleted", !dir.exists())
    println(if (failed == 0) "ALL PASSED" else "$failed FAILED")
    exitProcess(if (failed == 0) 0 else 1)
}
