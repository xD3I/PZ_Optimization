package pzopt.launcher

import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/** Shortcuts to a worktree on a made-up Steam, desktop and game in a temporary folder (launcher/test.sh). */
fun main() {
    val tmp = Files.createTempDirectory("short cuts-test").toFile()
    System.setProperty("user.home", File(tmp, "home").path)
    var failed = 0
    fun check(what: String, ok: Boolean) { println((if (ok) "ok    " else "FAIL  ") + what); if (!ok) failed++ }
    fun put(path: String, text: String = path) = File(tmp, path).apply { parentFile.mkdirs(); writeText(text) }

    // --- Steam's format
    fun s(k: String, v: String) = Vdf.Node(1, k, Vdf.raw(v))
    val theirs = Vdf.Node(0, "0", arrayListOf(Vdf.Node(2, "appid", -1234567), s("appname", "Ёлка"), s("exe", "\"/opt/x\""), s("LaunchOptions", ""), Vdf.Node(7, "new", Long.MIN_VALUE + 5),
        Vdf.Node(0, "tags", arrayListOf(s("0", "favorite")))))
    val before = Vdf.bytes(listOf(Vdf.Node(0, "shortcuts", arrayListOf(theirs))))
    check("the bytes Steam writes", Vdf.bytes(listOf(Vdf.Node(0, "shortcuts", arrayListOf(Vdf.Node(0, "0", arrayListOf(Vdf.Node(2, "appid", 258), s("AppName", "a"))))))).joinToString("") { "%02x".format(it) } ==
        "0073686f72746375747300" + "003000" + "02617070696400" + "02010000" + "014170704e616d6500" + "6100" + "08" + "08" + "08")
    check("read and written back, it is the same", Vdf.bytes(Vdf.parse(before)).contentEquals(before) && Vdf.parse(before)[0].nodes[0].nodes[1].text == "Ёлка")

    // --- a worktree, a launcher, a Steam with two accounts
    val sh = put("dl/Launcher \$x", "#!/bin/sh\nfor a in \"\$@\"; do printf '%s\\n' \"\$a\"; done > \"\$OUT\"\n").apply { setExecutable(true) }
    val odd = "trees 100% \$HOME `id` \"q\" 'a' \\b"
    fun tree(root: String, name: String): Worktree { put("$root/$name/worktree.properties", "name=$name\n"); return Worktree(File(tmp, "$root/$name"), java.util.Properties().apply { load(File(tmp, "$root/$name/worktree.properties").inputStream()) }) }
    val steam = File(tmp, "steam")
    put("steam/config/loginusers.vdf", "\"users\"\n{\n\t\"76561197960265738\"\n\t{\n\t\t\"MostRecent\"\t\t\"0\"\n\t\t\"Timestamp\"\t\t\"1800000000\"\n\t}\n\t\"76561197960265739\"\n\t{\n\t\t\"MostRecent\"\t\t\"1\"\n\t\t\"Timestamp\"\t\t\"1700000000\"\n\t}\n}\n")
    val list = File(steam, "userdata/11/config/shortcuts.vdf").apply { parentFile.mkdirs(); writeBytes(before) }
    put("steam/appcache/librarycache/108600/library_600x900.jpg", "tall"); put("steam/appcache/librarycache/108600/ab12/logo.png", "logo")
    val log = ArrayList<String>()
    val wts = Worktrees("linux", File(tmp, "home/Zomboid"), File(tmp, "own/launcher.properties"), { emptyList() }, { l, _ -> log += l }, {})
    fun cuts(exe: File?, version: String = "0.1.0-beta.2", os: String = "linux", root: File = steam) = Shortcuts(wts, os, File(tmp, "own"), exe, version, { listOf(root) }, { l, _ -> log += l }, {}).apply { testDesktop = File(tmp, "Desktop") }
    fun again(w: Worktree) = wts.read(w.dir)!!
    val c = cuts(sh)
    check("not from a developer's build", cuts(null).problem != null && c.problem == null)

    // --- the desktop
    var w = tree(odd, "one")
    val f = c.make(w)
    check("a file on the desktop, which the worktree knows", f == File(tmp, "Desktop/Project Zomboid one.desktop") && f.canExecute() && again(w).shortcut == f && c.state(again(w)).desktop)
    fun run(cmd: List<String>): List<String> {
        val out = File(tmp, "out"); out.delete()
        ProcessBuilder(cmd).apply { environment()["OUT"] = out.path }.redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start().waitFor(10, TimeUnit.SECONDS)
        val end = System.currentTimeMillis() + 5000; while (!out.isFile && System.currentTimeMillis() < end) Thread.sleep(20)
        Thread.sleep(50)
        return out.takeIf { it.isFile }?.readLines().orEmpty()
    }
    fun has(p: String) = System.getenv("PATH").split(':').any { File(it, p).canExecute() }
    if (has("gio")) check("the desktop starts the launcher's copy with the worktree, whatever its folder is called", run(listOf("gio", "launch", f.path)) == listOf("--play", w.dir.path))
    if (has("desktop-file-validate")) check("and calls the file valid", ProcessBuilder("desktop-file-validate", f.path).inheritIO().start().waitFor() == 0)
    val twin = tree("elsewhere", "one")
    check("another worktree of this name gets a file of its own", c.make(twin).name == "Project Zomboid one (2).desktop" && f.isFile)
    c.drop(again(twin))
    check("off: only its own goes", !File(tmp, "Desktop/Project Zomboid one (2).desktop").exists() && f.isFile && again(twin).shortcut == null)
    f.writeText("mine now"); c.drop(again(w))
    check("a file that is something else by now stays", f.readText() == "mine now")

    // --- Steam
    w = again(w)
    c.addToSteam(w)
    val after = Vdf.parse(list.readBytes())[0].nodes
    fun text(k: String) = after[1].nodes.first { it.key == k }.text
    check("one more entry, the player's is as it was", after.size == 2 && after[1].key == "1" && Vdf.bytes(listOf(after[0])).contentEquals(Vdf.bytes(listOf(theirs))))
    check("with its name and the launcher's copy", text("AppName") == "Project Zomboid one" && text("Exe") == "\"${c.program.path}\"")
    check("Steam's shell starts the same", run(listOf("sh", "-c", (text("Exe").replace("\$", "\\\$")) + " " + text("LaunchOptions"))) == listOf("--play", w.dir.path))
    val id = Integer.toUnsignedString(after[1].nodes[0].value as Int)
    check("a number of a non-Steam game", id.toLong() >= 0x80000000L)
    check("the game's own pictures, those there are", File(list.parentFile, "grid").list()!!.toSet() == setOf("${id}p.jpg", "${id}_logo.png"))
    check("the list before is kept beside it", File(list.path + ".pzopt-backup").readBytes().contentEquals(before))
    c.addToSteam(w)
    check("twice is once", Vdf.parse(list.readBytes())[0].nodes.size == 2 && cuts(sh).state(w).steam && !cuts(sh).state(twin).steam)
    c.dropFromSteam(w)
    check("off: the list is what it was, the pictures are gone", list.readBytes().contentEquals(before) && File(list.parentFile, "grid").list()!!.isEmpty())
    list.delete(); c.addToSteam(w)
    check("a Steam without a list gets one", Vdf.parse(list.readBytes())[0].nodes.single().key == "0")
    list.writeBytes(before + 1)
    check("a list it does not understand is not touched", runCatching { c.addToSteam(w) }.isFailure && list.readBytes().contentEquals(before + 1) && !cuts(sh).state(w).steam)
    check("no Steam: it says so", cuts(sh, root = File(tmp, "none")).state(w).noSteam == "Steam was not found")
    list.writeBytes(before)

    // --- the copy they start
    sh.appendText("# newer\n"); cuts(sh, "0.1.0-beta.3").refresh()
    check("a new launcher takes the copy's place", c.program.readText() == sh.readText() && c.program.canExecute())
    val old = put("dl/old", "#!/bin/sh\n# old\n"); cuts(old, "0.1.0-beta.1").refresh()
    check("an old one does not", c.program.readText() == sh.readText())
    File(tmp, "own/play").deleteRecursively(); cuts(sh).refresh()
    check("without shortcuts there is no copy", !File(tmp, "own/play").exists())

    // --- macOS: an app with a script in it
    val macExe = put("PZ Optimization.app/Contents/MacOS/PZ Optimization", sh.readText()).apply { setExecutable(true) }
    put("PZ Optimization.app/Contents/Resources/icon.icns"); put("PZ Optimization.app/Contents/Info.plist")
    val mac = cuts(macExe, os = "macos")
    val app = mac.make(tree(odd, "two"))
    check("macOS: the app starts the launcher's copy with the worktree", run(listOf(File(app, "Contents/MacOS/play").path)) == listOf("--play", File(tmp, "$odd/two").path) && File(app, "Contents/Resources/icon.icns").isFile)
    check("which is a whole app", File(tmp, "own/play/PZ Optimization.app/Contents/Info.plist").isFile && mac.program.canExecute())

    // --- a deleted worktree takes its shortcuts along
    val gone = wts.read(File(tmp, "$odd/two"))!!
    mac.addToSteam(gone)
    gone.dir.deleteRecursively(); mac.forget(gone)
    check("deleted: no app, no entry, no folder made again", !app.exists() && list.readBytes().contentEquals(before) && !gone.dir.exists())

    // --- what a shortcut runs
    val game = "trees/play/game/projectzomboid"
    put("$game/projectzomboid.jar"); put("$game/ProjectZomboid64", "#!/bin/sh\necho \"\$@\" > \"\$(dirname \"\$0\")/../../args\"\nsleep 3.5\n").setExecutable(true)
    put("trees/play/worktree.properties", "name=play\nsandbox=off\n"); put("trees/play/Zomboid/Saves/Sandbox/town/map_t.bin")
    val state = put("state/launcher.properties", "launch\\:${File(tmp, "trees/play").path.replace(" ", "\\ ")}=direct\nworktree=/somewhere/else\n")
    val was = state.readText()
    fun model() = Model(null, true, state) {}.apply { worktrees.readOnly = true }
    val dir = File(tmp, "trees/play")
    check("--play: the game runs with the worktree's folders", model().playAndWait(dir) == null && File(dir, "args").readText().trim() == "-cachedir=${File(dir, "Zomboid").path} -modfolders mods -nosteam")
    check("the save was backed up first", File(dir, "backups/Sandbox/town").list()!!.count { it.endsWith(".zip") } == 1)
    run {   // two saves, copied just now: the one CONTINUE loads is backed up, whatever the other's dates are
        File(dir, "Zomboid/Saves").deleteRecursively(); File(dir, "backups").deleteRecursively()
        for ((n, at) in listOf("a" to 1_700_000_000_000L, "b" to 1_600_000_000_000L)) File(dir, "Zomboid/Saves/Sandbox/$n/map_t.bin").apply { parentFile.mkdirs(); writeText(n); setLastModified(at) }
        val m = model()
        check("--play with saves", m.playAndWait(dir) == null)
        check("no latestSave.ini: the one played last by its files is backed up", File(dir, "backups/Sandbox").list()?.toList() == listOf("a"))
        File(dir, "Zomboid/latestSave.ini").writeText("b\r\nSandbox\r\n")
        check("--play again", model().playAndWait(dir) == null)
        check("the save CONTINUE loads is backed up", File(dir, "backups/Sandbox/b").list()?.size == 1 && File(dir, "backups/Sandbox/a").list()?.size == 1)
        File(dir, "Zomboid/Saves").deleteRecursively(); File(dir, "backups").deleteRecursively()
    }
    check("the launcher's settings are as they were", state.readText() == was)
    File(dir, "game/projectzomboid/ProjectZomboid64").writeText("#!/bin/sh\nexit 7\n")
    check("a game that ends at once is said", model().playAndWait(dir)?.contains("exit 7") == true)
    check("so is a worktree that is gone", model().playAndWait(File(tmp, "nowhere"))?.contains("any more") == true)

    tmp.deleteRecursively()
    println(if (failed == 0) "all passed" else "$failed FAILED")
    exitProcess(if (failed == 0) 0 else 1)
}
