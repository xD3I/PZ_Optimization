package pzopt.launcher

import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/**
 * The launcher's engine by hand, for tests with the real game (its window cannot be driven over ssh):
 *
 *     Rig --state <file> [--root <dir>] [--game <dir>] make <name> none|active|all [save folder ...]
 *     Rig --state <file> mods <worktree>                 | add <worktree> <id,id,...> [off] | on|off <worktree> <id> | remove <worktree> <id>
 *     Rig --state <file> set <worktree> <key> <value>    | play <worktree> direct|steam     | status | delete <worktree>
 *     Rig --state <file> native-phone <worktree>         | convert-phone <worktree> [...]     the same for an Android phone
 *     Rig --state <file> native <worktree>               what the dialog would say | convert <worktree> [CANCEL after so many seconds, or at the stage with this text] | image <worktree> on|off|delete
 *
 * `play` goes through the same Worktrees.play as the PLAY button.
 */
fun main(argv: Array<String>) {
    val a = ArrayDeque(argv.toList())
    var state: File? = null; var root: File? = null; var game: File? = null
    while (a.firstOrNull()?.startsWith("--") == true) when (a.removeFirst()) {
        "--state" -> state = File(a.removeFirst()); "--root" -> root = File(a.removeFirst()); "--game" -> game = File(a.removeFirst())
    }
    val model = Model(game, true, state!!) {}
    root?.let { model.worktrees.setRoot(it) }
    val wts = model.worktrees
    model.start()
    fun tree(name: String) = model.worktreeList().firstOrNull { it.name == name } ?: error("no worktree $name")
    fun wait() { while (wts.job != null) Thread.sleep(20) }
    fun <T> known(f: () -> T?): T { while (true) { f()?.let { return it }; Thread.sleep(20) } }
    fun use(name: String): List<ModFolder> { model.use(tree(name)); return wts.scanMods(model.modSource()!!) }
    when (val cmd = a.removeFirst()) {
        "make" -> {
            val name = a.removeFirst(); val choice = ModChoice.valueOf(a.removeFirst().uppercase())
            wts.create(NewWorktree(name, model.worktreeSources()[0], choice, a.map(::File), true, true)); wait()
        }
        "mods" -> { val m = use(a.removeFirst()); val on = model.modList(); m.forEach { println("${if (on.any { i -> i.equals(it.id, true) }) "on " else "off"} ${it.id}\t${it.name}\t${it.dir}") } }
        "add" -> { val have = use(a.removeFirst()); val ids = a.removeFirst(); val lib = known { model.modLibrary() }
            model.addMods(model.mods.search(lib, "$ids;"), lib, have, if (a.isEmpty()) model.modLists()[0] else null); wait() }
        "on", "off" -> { val m = use(a.removeFirst()); val id = a.removeFirst(); model.switchMod(model.modLists()[0], m, m.first { it.id.equals(id, true) }, cmd == "on") }
        "remove" -> { val m = use(a.removeFirst()); val id = a.removeFirst(); model.removeMod(m.first { it.id.equals(id, true) }); wait() }
        "set" -> wts.set(tree(a.removeFirst()), a.removeFirst(), a.removeFirst())
        "play" -> { val l = CountDownLatch(1); val t = tree(a.removeFirst()); wts.play(t, a.removeFirst() == "steam", a.firstOrNull() == "java") { l.countDown() }; l.await(if (t.image) 20 else 8, TimeUnit.SECONDS); Thread.sleep(1200); println("running: ${wts.running(t)}") }
        "native", "native-phone" -> { val t = tree(a.removeFirst()); val r = wts.native.ready(t, cmd == "native-phone")
            wts.native.lookPhone(t)?.let { println("package: ${it.name}, made ${it.made}, ${it.size / 1_000_000} MB, stale ${it.stale}: ${it.file}") }
            r.checks.forEach { println("${when (it.ok) { true -> "ok  "; false -> "NO  "; else -> "note" }} ${it.name}: ${it.text}${it.link?.let { l -> " <$l>" } ?: ""}") }
            println("mods in: ${r.mods.fit.map { it.name }}; out: ${r.mods.out.map { it.name + " (" + it.problem + ")" }}")
            println("image: ${wts.native.look(t)?.let { "made ${it.made}, ${it.size / 1_000_000} MB, ${it.gc}, mods ${it.mods}, out ${it.out}, stale ${it.stale}" } ?: "none"}; on: ${t.image}; plays: ${wts.native.plays(t)}") }
        "convert", "convert-phone" -> { val t = tree(a.removeFirst()); val until = a.removeFirstOrNull(); val stop = until?.toLongOrNull(); wts.native.convert(t, cmd == "convert-phone")
            var said = ""; val at = System.currentTimeMillis()
            while (true) { val j = wts.job ?: break
                if (stop != null && System.currentTimeMillis() - at > stop * 1000 || until != null && until in j.stage) j.cancelled = true
                val now = "${(j.fraction * 100).toInt()} % ${j.stage}"; if (now.substringBefore(" · ") != said) { println(now); said = now.substringBefore(" · ") }; Thread.sleep(200) } }
        "image" -> { val t = tree(a.removeFirst()); when (val v = a.removeFirst()) { "delete" -> model.deleteImage(t); else -> model.useImage(t, v == "on") } }
        // the main game itself, as PLAY starts it: play-main direct|steam
        "play-main" -> { val l = CountDownLatch(1); model.steam = a.removeFirst() == "steam"; model.onStarted = { l.countDown() }; model.play(); println("up: ${l.await(100, TimeUnit.SECONDS)}"); println("running: ${model.mainRunning()}") }
        "status" -> model.worktreeList().forEach { println("${it.name}\trunning=${wts.running(it)}\tgame=${it.game}\tmissed=${model.mods.missed(it.zomboid)}") }
        "delete" -> { wts.delete(tree(a.removeFirst())); wait() }
    }
    model.lastLines(12).forEach { println("${it.tone} ${it.text}") }
    exitProcess(0)
}
