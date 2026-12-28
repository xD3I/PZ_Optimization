package pzopt.launcher

import java.io.File
import java.nio.file.Files
import kotlin.system.exitProcess

/** The worktree engine on a fake game in a temporary folder: no window, no real game, no real save (launcher/test.sh). */
fun main() {
    val tmp = Files.createTempDirectory("wt-test").toFile()
    System.setProperty("user.home", File(tmp, "home").path)
    var failed = 0
    fun check(what: String, ok: Boolean) { println((if (ok) "ok    " else "FAIL  ") + what); if (!ok) failed++ }
    fun put(path: String, text: String = path) = File(tmp, path).apply { parentFile.mkdirs(); writeText(text) }
    fun link(path: String, to: String) { File(tmp, path).parentFile.mkdirs(); Files.createSymbolicLink(File(tmp, path).toPath(), File(to).toPath()) }

    // a Steam library with the game, PZ Optimization in it, and Workshop mods
    val g = "lib/steamapps/common/ProjectZomboid/projectzomboid"
    put("$g/projectzomboid.jar"); put("$g/ProjectZomboid64", "exe").setExecutable(true); put("$g/jre64/bin/java").setExecutable(true)
    put("$g/media/big.pack"); put("$g/media/lua/client/pzopt/ours.lua"); put("$g/zombie/A.class")
    put("$g/gc.log"); put("$g/hs_err_pid1.log"); put("$g/media/gc.log")
    put("$g/pzopt-installed.txt", "# revision=x\nmedia/lua/client/pzopt/ours.lua abc\nzombie/A.class def\n")
    put("outside/secret.txt"); put("outside/dir/deep.txt")
    link("$g/natives/in.so", "../media/big.pack")
    link("$g/natives/out.txt", File(tmp, "outside/secret.txt").path)
    fun mod(path: String, id: String, req: String = "") = put("$path/mod.info", "name=x\nid=$id\nrequire=$req\n")
    val ws = "lib/steamapps/workshop/content/108600"
    mod("$ws/1/mods/Cars/42", "cars", "\\Lib"); put("$ws/1/mods/Cars/common/media/a.txt"); put("$ws/1/mods/Cars/common/media/a.png")
    mod("$ws/2/mods/Lib/42.13", "lib"); mod("$ws/3/mods/Cars/common", "othercars"); mod("$ws/4/mods/Off", "off")
    // the player's folder
    put("home/Zomboid/mods/default.txt", "mods\n{\n    mod = cars,\n    mod = \\gone,\n}\n"); put("home/Zomboid/mods/reset-mods-42_00.txt")
    mod("outside/dir/Local/42", "local"); put("outside/dir/Local/42/mine.png"); File(tmp, "home/Zomboid/mods").mkdirs(); link("home/Zomboid/mods/Local", File(tmp, "outside/dir/Local").path)
    put("home/Zomboid/Saves/Sandbox/one/map_t.bin"); put("home/Zomboid/Saves/Sandbox/one/mods.txt", "mod = othercars,\nmod = local,\n")
    put("home/Zomboid/Saves/Apocalypse/two/map_t.bin")
    put("home/Zomboid/options.ini"); put("home/Zomboid/Lua/keysB42.ini"); put("home/Zomboid/console.txt"); put("home/Zomboid/pzopt/options.ini"); put("home/Zomboid/pzopt/anims/cache.bin")

    val log = ArrayList<String>()
    val state = File(tmp, "launcher.properties")
    fun engine() = object : Worktrees("linux", File(tmp, "home/Zomboid"), state, { listOf(File(tmp, "lib")) }, { s, _ -> synchronized(log) { log += s } }, {}) {
        override fun probeClone(game: File, root: File) = false   // whatever disk /tmp is on
    }
    val w = engine()
    val game = File(tmp, g)
    val z = File(tmp, "home/Zomboid")
    w.setRoot(File(tmp, "trees"))
    val src = Source("Main game", game, z, null)
    val one = File(z, "Saves/Sandbox/one")

    check("slug keeps ASCII only", w.slug(" My 42.20 tëst / x ") == "My-42.20-t-st-x")
    check("a name of nothing usable is refused", w.nameProblem("///", game) != null && w.nameProblem("..", game) != null)
    check("a Windows device name is refused", w.nameProblem("con", game) != null && w.nameProblem("42.20", game) == null)

    val mods = w.scanMods(src)
    check("mods of Build 42: Workshop and local, 42.x or common", mods.map { it.id }.toSet() == setOf("cars", "lib", "othercars", "local"))
    check("mods of Build 41: mod.info in the folder itself", w.scanMods(Source("41", game, z, null, "41.78")).map { it.id } == listOf("off"))
    val (picked, missing) = w.pickMods(ModChoice.ACTIVE, mods, z, listOf(one))
    check("active = switched on + the save's + what they require", picked.map { it.id }.toSet() == setOf("cars", "lib", "othercars", "local"))
    check("a mod that is nowhere is reported", missing == listOf("gone"))

    val d = w.make(NewWorktree("My 42.20", src, ModChoice.ACTIVE, listOf(one), true, true), Job("CREATING", "x"))
    fun at(p: String) = File(d, p)
    val t = w.all(game).single()
    check("listed under its name", t.name == "My 42.20" && t.dir == d && t.game == at("game") && t.shared > 0 && !t.workshopShared)
    check("the game is there, executable", at("game/projectzomboid.jar").isFile && at("game/ProjectZomboid64").canExecute())
    check("logs and crash dumps stay", !at("game/gc.log").exists() && !at("game/hs_err_pid1.log").exists() && at("game/media/gc.log").exists())
    check("steam_appid.txt written", at("game/steam_appid.txt").readText() == "108600" && !File(game, "steam_appid.txt").exists())
    fun same(p: String) = Files.isSameFile(at("game/$p").toPath(), File(game, p).toPath())
    fun one(a: File, b: File) = Files.isSameFile(a.toPath(), b.toPath())
    check("media, Java and the jar are shared", same("media/big.pack") && same("jre64/bin/java") && same("projectzomboid.jar"))
    check("so are the Workshop's pictures, not what a mod may write", one(at("Zomboid/mods/Cars/common/media/a.png"), File(tmp, "$ws/1/mods/Cars/common/media/a.png")) &&
        !one(at("Zomboid/mods/Cars/common/media/a.txt"), File(tmp, "$ws/1/mods/Cars/common/media/a.txt")) && !one(at("Zomboid/mods/Cars/42/mod.info"), File(tmp, "$ws/1/mods/Cars/42/mod.info")))
    check("the player's own mods are not tied to a worktree", !one(at("Zomboid/mods/Local/42/mine.png"), File(tmp, "outside/dir/Local/42/mine.png")))
    check("nothing writable in the sandbox is shared", !one(at("Zomboid/mods/default.txt"), File(z, "mods/default.txt")) && !one(at("Zomboid/options.ini"), File(z, "options.ini")) && !one(at("Zomboid/Saves/Sandbox/one/map_t.bin"), File(one, "map_t.bin")))
    check("PZ Optimization's files and the classes are copies", !same("media/lua/client/pzopt/ours.lua") && !same("zombie/A.class") && !same("ProjectZomboid64"))
    check("a link inside stays a link", Files.isSymbolicLink(at("game/natives/in.so").toPath()) && at("game/natives/in.so").readText().endsWith("big.pack"))
    check("a link out becomes a copy", !Files.isSymbolicLink(at("game/natives/out.txt").toPath()) && at("game/natives/out.txt").isFile)
    check("mods copied, two folders of one name apart", at("Zomboid/mods/Cars/42/mod.info").isFile && at("Zomboid/mods/Cars-3/common/mod.info").isFile && at("Zomboid/mods/Lib").isDirectory && !at("Zomboid/mods/Off").exists())
    check("a linked mod folder is copied", at("Zomboid/mods/Local/42/mod.info").isFile && !Files.isSymbolicLink(at("Zomboid/mods/Local").toPath()))
    check("mod list and the game's reset marker", at("Zomboid/mods/default.txt").isFile && at("Zomboid/mods/reset-mods-42_00.txt").isFile)
    check("only the ticked save", at("Zomboid/Saves/Sandbox/one/map_t.bin").isFile && !at("Zomboid/Saves/Apocalypse").exists())
    check("CONTINUE loads it", at("Zomboid/latestSave.ini").readText() == "one\r\nSandbox\r\n")
    check("settings, no caches, no console", at("Zomboid/options.ini").isFile && at("Zomboid/Lua/keysB42.ini").isFile && at("Zomboid/pzopt/options.ini").isFile && !at("Zomboid/pzopt/anims").exists() && !at("Zomboid/console.txt").exists())
    check("arguments isolate it", w.arguments(t, true) == listOf("-cachedir=${at("Zomboid")}", "-modfolders", "mods") && w.arguments(t, false).last() == "-nosteam")
    val pb = w.command(t, true)
    check("starts in its own game folder", pb.directory() == at("game") && pb.environment()["LD_LIBRARY_PATH"]!!.startsWith("${at("game")}/natives"))
    check("the same name twice is refused", w.nameProblem("my 42.20", game) != null && w.suggestName("My 42.20", game) == "My 42.20-2")

    // a worktree of a worktree: no mods, no save, vanilla settings, plain copies
    val d2 = w.make(NewWorktree("bare", Source(t.name, t.game!!, t.zomboid, t), ModChoice.NONE, emptyList(), false, false), Job("CREATING", "y"))
    w.refresh()
    check("a bare worktree", File(d2, "game/projectzomboid.jar").isFile && File(d2, "Zomboid/mods").list()!!.none { it == "default.txt" || it == "Cars" } && !File(d2, "Zomboid/Saves").exists() && !File(d2, "Zomboid/options.ini").exists())
    check("its media is its own", !Files.isSameFile(File(d2, "game/media/big.pack").toPath(), File(game, "media/big.pack").toPath()))
    val d3 = w.make(NewWorktree("shared", src, ModChoice.WORKSHOP, emptyList(), false, false), Job("CREATING", "z"))
    w.refresh()
    val t3 = w.all(game).single { it.dir == d3 }
    check("Steam Workshop: local mods copied, subscriptions left to the game", t3.workshopShared && File(d3, "Zomboid/mods/Local").isDirectory && !File(d3, "Zomboid/mods/Cars").exists() && "-modfolders" !in w.arguments(t3, true))
    val w2 = engine()
    check("another launcher finds them", w2.all(game).size == 3)

    // made while a benchmark run borrows the main game: nothing of the run comes along
    run {
        val was = File(z, "mods/default.txt").readText(); val wasSave = File(one, "mods.txt").readText()
        put("home/Zomboid/mods/default.txt", "mods\r\n{\r\n    mod = pzopt-harness,\r\n    mod = cars,\r\n}\r\n"); put("home/Zomboid/Saves/Sandbox/one/mods.txt", "mods\n{\n    mod = \\pzopt-harness,\n    mod = local,\n}\n")
        mod("home/Zomboid/mods/pzopt-harness/42", "pzopt-harness"); mod("home/Zomboid/mods/Borrowed/42", "borrowed"); put("home/Zomboid/mods/Borrowed/.pzopt-run-copy")
        put("home/Zomboid/Lua/pzopt-harness.txt", "route=S:150\n"); put("$g/media/lua/client/pzopt_harness_continue.lua"); put("$g/pzopt.properties", "uncappedFps=true\n")
        put("$g/ProjectZomboid64.json", "run"); put("$g/ProjectZomboid64.json.pzopt-orig", "player"); put("home/Zomboid/options.ini.pzopt-orig", "player")
        val b = w.make(NewWorktree("bench", src, ModChoice.ALL, listOf(one), true, false), Job("CREATING", "b"))
        val all = b.walkTopDown().filter { it.isFile }.map { it.relativeTo(b).path }.toList()
        check("no benchmark comes along: " + all.filter { "harness" in it || "Borrowed" in it || "pzopt-orig" in it }, all.none { "harness" in it || "Borrowed" in it || "pzopt-orig" in it })
        check("not in its lists", File(b, "Zomboid/mods/default.txt").readText() == "mods\r\n{\r\n    mod = cars,\r\n}\r\n" && File(b, "Zomboid/Saves/Sandbox/one/mods.txt").readText() == "mods\n{\n    mod = local,\n}\n")
        check("the player's settings, not the run's", File(b, "game/ProjectZomboid64.json").readText() == "player" && File(b, "Zomboid/options.ini").readText() == "player" && !File(b, "game/pzopt.properties").exists())
        put("$g/pzopt.properties.pzopt-orig", "mine")
        val c = w.make(NewWorktree("bench2", src, ModChoice.ACTIVE, emptyList(), true, false), Job("CREATING", "c"))
        check("a kept pzopt.properties of the player's comes back", File(c, "game/pzopt.properties").readText() == "mine")
        check("the main game keeps all of it", File(z, "Lua/pzopt-harness.txt").isFile && "pzopt-harness" in File(one, "mods.txt").readText() && File(game, "pzopt.properties").readText().startsWith("uncapped"))
        for (f in listOf("home/Zomboid/mods/pzopt-harness", "home/Zomboid/mods/Borrowed", "home/Zomboid/Lua/pzopt-harness.txt", "home/Zomboid/options.ini.pzopt-orig", "$g/media/lua/client/pzopt_harness_continue.lua",
            "$g/pzopt.properties", "$g/pzopt.properties.pzopt-orig", "$g/ProjectZomboid64.json", "$g/ProjectZomboid64.json.pzopt-orig")) File(tmp, f).deleteRecursively()
        File(z, "mods/default.txt").writeText(was); File(one, "mods.txt").writeText(wasSave)
        for (x in listOf(b, c)) w.removeTree(x.toPath(), null)
        w.refresh()
    }

    // the store: one file per content, across versions and worktrees
    val trees = File(tmp, "trees")
    fun blobs() = File(trees, ".store/files").walkTopDown().filter { it.isFile }.toList()
    fun tree(name: String, game: File = File(tmp, g), mods: ModChoice = ModChoice.ALL) = w.make(NewWorktree(name, Source("x", game, z, null), mods, emptyList(), false, true), Job("CREATING", name)).also { w.refresh() }
    val before = blobs().size
    val e1 = tree("e1")
    check("a second one adds nothing to the store", blobs().size == before && one(File(e1, "Zomboid/mods/Local/42/mine.png"), at("Zomboid/mods/Local/42/mine.png")) && blobs().none { it.name.startsWith(".") })
    val g2 = "lib2/ProjectZomboid"
    put("$g2/projectzomboid.jar", "newer"); put("$g2/ProjectZomboid64", "exe").setExecutable(true); put("$g2/media/renamed.pack", "$g/media/big.pack"); put("$g2/media/new.pack")
    put("$g2/natives/run", "same"); put("$g2/natives/run2", "same").setExecutable(true)
    val e2 = tree("e2", File(tmp, g2))
    check("another version shares what is equal, under any name", one(File(e2, "game/media/renamed.pack"), at("game/media/big.pack")) && !one(File(e2, "game/media/new.pack"), at("game/media/big.pack")))
    check("executable and not are two files", !File(e2, "game/natives/run").canExecute() && File(e2, "game/natives/run2").canExecute())
    // Steam's update puts a new file in place: the worktrees keep theirs
    File(game, "media/big.pack").delete(); put("$g/media/big.pack", "42.24")
    check("an update of the main game does not reach them", at("game/media/big.pack").readText().endsWith("big.pack") && one(at("game/media/big.pack"), File(e1, "game/media/big.pack")))
    val e3 = tree("e3")
    check("the next one has the update", File(e3, "game/media/big.pack").readText() == "42.24")
    // an installer replaces a file in one worktree
    File(e3, "game/media/big.pack").delete(); File(e3, "game/media/big.pack").writeText("patched")
    check("replaced in one, it stays in the others and the store", File(game, "media/big.pack").readText() == "42.24" && tree("e4").let { File(it, "game/media/big.pack").readText() == "42.24" })
    // somebody writes into a shared file after all: it is never handed out under the old content's name
    File(e2, "game/media/new.pack").appendText(" SPOILT"); File(tmp, "$g2/media/new.pack").let { it.delete(); it.writeText("$g2/media/new.pack") }
    check("a spoilt one is replaced, not given out", tree("e5", File(tmp, g2)).let { File(it, "game/media/new.pack").readText() == "$g2/media/new.pack" })
    val e5 = w.read(File(trees, "e5"))!!
    val e6 = w.make(NewWorktree("e6", Source("e5", e5.game!!, e5.zomboid, e5), ModChoice.ALL, emptyList(), false, true), Job("CREATING", "e6"))
    check("one made from a worktree shares with it", one(File(e6, "game/media/new.pack"), File(e5.dir, "game/media/new.pack")) && one(File(e6, "Zomboid/mods/Local/42/mine.png"), at("Zomboid/mods/Local/42/mine.png")))
    val gone = File(trees, ".store/index").apply { delete() }
    check("without its index it starts anew and still shares", one(File(tree("e7"), "game/media/big.pack"), File(e5.dir, "../e4/game/media/big.pack")) && one(File(tree("e8"), "Zomboid/mods/Local/42/mine.png"), File(trees, "e7/Zomboid/mods/Local/42/mine.png")) && gone.isFile)
    check("free space: what is in the store counts nothing", Store(trees, "linux").has(File(game, "media/big.pack").toPath()))
    w.refresh(); w.all(game)
    for (n in listOf("e1", "e2", "e3", "e4", "e5", "e6", "e7", "e8")) { w.all(game); w.delete(w.read(File(trees, n))!!); while (w.job != null) Thread.sleep(5) }
    w.refresh()
    check("deleted, only what others still have stays", trees.list()!!.none { it.startsWith("e") } && blobs().none { it.readText() == "42.24" || it.readText() == "newer" })

    // cancelled, failed: nothing left behind
    val j = Job("CREATING", "c").apply { cancelled = true }
    check("a cancelled one leaves nothing", runCatching { w.make(NewWorktree("gone", src, ModChoice.NONE, emptyList(), false, false), j) }.isFailure && File(tmp, "trees").list()!!.none { "gone" in it })
    check("one that fails leaves nothing", runCatching { w.make(NewWorktree("nojar", Source("x", File(tmp, "outside"), z, null), ModChoice.NONE, emptyList(), false, false), Job("CREATING", "n")) }.isFailure && File(tmp, "trees").list()!!.none { "nojar" in it })

    // Build 41: loose classes, no jar, its own native folder, what PZ Optimization left behind, saves it cannot load
    val g41 = "lib41/ProjectZomboid/projectzomboid"
    /** A class file with `static final int WorldVersion = [v]`. */
    fun world(v: Int) = java.io.ByteArrayOutputStream().also { o -> java.io.DataOutputStream(o).run {
        writeInt(0xCAFEBABE.toInt()); writeInt(61); writeShort(5)
        for (u in listOf("WorldVersion", "I", "ConstantValue")) { writeByte(1); writeUTF(u) }
        writeByte(3); writeInt(v)
        writeShort(0); writeShort(0); writeShort(0); writeShort(0); writeShort(1)
        writeShort(0); writeShort(1); writeShort(2); writeShort(1); writeShort(3); writeInt(2); writeShort(4)
    } }.toByteArray()
    put("$g41/zombie/core/Core.class"); put("$g41/zombie/iso/IsoWorld.class").writeBytes(world(195))
    put("$g41/ProjectZomboid64").setExecutable(true); put("$g41/media/stock.lua"); put("$g41/media/kept.lua", "Steam's")
    put("$g41/media/lua/client/pzopt/ours.lua", "ours"); put("$g41/pzopt/A.class")
    fun sha(t: String) = java.security.MessageDigest.getInstance("SHA-256").digest(t.toByteArray()).joinToString("") { "%02x".format(it) }
    put("$g41/pzopt-installed.txt", "# revision=x\nmedia/lua/client/pzopt/ours.lua ${sha("ours")}\nmedia/kept.lua ${sha("not this")}\n")
    val game41 = Model.gameIn(File(tmp, "lib41/ProjectZomboid"))!!
    check("Build 41's folder is a game", game41 == File(tmp, g41) && !Model.isGame(File(tmp, "outside")))
    fun saved(name: String, v: Int) = File(put("home/Zomboid/Saves/Sandbox/$name/x").parentFile, "map_ver.bin").apply { java.io.DataOutputStream(outputStream()).use { it.writeInt(v) } }.parentFile
    val s41 = saved("s41", 195); val s42 = saved("s42", 253)
    check("the world versions are read", w.gameWorld(game41) == 195 && w.saveWorld(s42) == 253)
    check("Build 41 loads its saves, not Build 42's", w.saveProblem(s41, game41) == null && w.saveProblem(s42, game41) == "a Build 42 save")
    put("lib42/projectzomboid.jar").delete()
    java.util.zip.ZipOutputStream(File(tmp, "lib42/projectzomboid.jar").outputStream()).use { it.putNextEntry(java.util.zip.ZipEntry("zombie/iso/IsoWorld.class")); it.write(world(253)) }
    val game42 = File(tmp, "lib42")
    check("Build 42 loads its saves, not Build 41's or a newer one's", w.saveProblem(s42, game42) == null && w.saveProblem(s41, game42) == "a Build 41 save" && w.saveProblem(saved("s43", 260), game42) != null && w.saveProblem(one, game42) == null)
    File(z, "options.ini").appendText("\nautozoom=false,true,false,false\nheight=720\n")
    val d41 = w.make(NewWorktree("b41", Source("Main game", game41, z, null, "41.78"), ModChoice.ACTIVE, listOf(s41), true, false), Job("CREATING", "41"))
    w.refresh()
    val t41 = w.all(game).single { it.dir == d41 }
    check("a Build 41 worktree", t41.game == File(d41, "game") && File(d41, "Zomboid/Saves/Sandbox/s41/map_ver.bin").isFile)
    check("what PZ Optimization left is not in it, Steam's files are", !File(d41, "game/pzopt").exists() && !File(d41, "game/pzopt-installed.txt").exists() && !File(d41, "game/media/lua/client/pzopt/ours.lua").exists() && File(d41, "game/media/kept.lua").isFile && File(d41, "game/media/stock.lua").isFile)
    check("Build 41 gets the options without the one it stops at", File(d41, "Zomboid/options.ini").readLines().let { it.none { l -> l.startsWith("autozoom") } && "height=720" in it })
    check("it starts with Build 41's native folder", w.command(t41, true).environment()["LD_LIBRARY_PATH"]!!.startsWith("${File(d41, "game")}/linux64"))
    check("the mod list survives Build 41's first start", File(d41, "Zomboid/mods/reset-mods-41_51.txt").isFile)

    // the sandbox, with a hostile program in the game's place: what it can read, write and leave behind
    val box = w.make(NewWorktree("box", src, ModChoice.ACTIVE, listOf(one), true, false), Job("CREATING", "box"))
    w.refresh()
    fun boxed() = w.read(box)!!
    check("sandboxed without Steam by default, and only on Linux", w.sandboxed(boxed(), false) && !w.sandboxed(boxed(), true) &&
        !Worktrees("windows", z, state, { emptyList() }, { _, _ -> }, {}).sandboxed(boxed(), false))
    // PZ Optimization's Java agent: Windows needs jre64\\bin on the PATH, a macOS app the argument in its Info.plist
    val windows = Worktrees("windows", z, state, { emptyList() }, { _, _ -> }, {})
    check("Windows: the game's Java is first on the PATH", windows.command(boxed(), false).environment()["PATH"]!!.startsWith(File(boxed().game!!, "jre64\\bin").path + ";"))
    val mac = Worktrees("macos", z, state, { emptyList() }, { _, _ -> }, {})
    val plist = put("app/PZ & Co.app/Contents/Info.plist", "<dict>\n\t<key>JVMOptions</key>\n\t<array>\n\t\t<string>-Xmx3072m</string>\n\t</array>\n</dict>\n")
    val stock = plist.readText()
    val inApp = File(plist.parentFile, "Java").apply { mkdirs() }
    mac.agent(inApp); check("macOS: an app without PZ Optimization is left alone", plist.readText() == stock)
    val jar = put("app/PZ & Co.app/Contents/Java/pzopt/agent/pzopt-agent.jar", "jar")
    mac.agent(inApp); mac.agent(inApp)
    val dom = javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(plist).getElementsByTagName("string")
    check("macOS: with it the app gets the agent, once", (0 until dom.length).map { dom.item(it).textContent } == listOf("-javaagent:${jar.path}", "-Xmx3072m"))
    jar.delete(); mac.agent(inApp); check("macOS: and loses it with it", plist.readText() == stock)
    val secret = put("home/.ssh/id", "PRIVATE")
    val bz = File(box, "Zomboid")
    Files.createSymbolicLink(File(bz, "Saves/Sandbox/one/leak.txt").toPath(), secret.toPath())
    Files.createSymbolicLink(File(bz, "Saves/Sandbox/one/leakdir").toPath(), secret.parentFile.toPath())
    Files.createSymbolicLink(File(bz, "Saves/Sandbox/whole").toPath(), secret.parentFile.toPath())
    Files.createSymbolicLink(File(bz, "mods/Evil").toPath(), File(tmp, "outside/dir/Local").toPath())
    File(bz, "Lua").deleteRecursively(); Files.createSymbolicLink(File(bz, "Lua").toPath(), secret.parentFile.toPath())
    val why = Sandbox.problem()
    if (why != null) println("skip  the sandbox itself: $why") else {
        File(box, "game/ProjectZomboid64").writeText("""#!/bin/sh
            t() { n=${'$'}1; shift; if "${'$'}@" >/dev/null 2>&1; then echo "${'$'}n"; fi; }
            {
              t secret cat '${secret.path}'
              t secretlink cat '${bz.path}/Saves/Sandbox/one/leak.txt'
              t realhome ls '${System.getenv("HOME")}/.config'
              t game touch new.class
              t gamefile sh -c 'echo x >> projectzomboid.jar'
              t mod mkdir '${bz.path}/mods/New'
              t modfile sh -c "echo x >> '${bz.path}/mods/Cars/42/mod.info'"
              t swap mv '${bz.path}/mods/default.txt' '${bz.path}/mods/d'
              t list sh -c "echo x >> '${bz.path}/mods/default.txt'"
              t zomboid touch '${bz.path}/Lua2'
              echo sandbox=off >> '${box.path}/worktree.properties'; mkdir -p '${box.path}/backups' '${tmp.path}/home/made'
              t cache sh -c 'mkdir -p ~/.cache/gl && touch ~/.cache/gl/x'
              t bus ls "${'$'}XDG_RUNTIME_DIR/bus"
              t userns unshare -U true
              for e in /dev/input/event*; do [ -r ${'$'}e ] && [ ! -e /sys/class/input/${'$'}{e##*/}/device/js* ] && echo keyboard; done
              [ -n "${'$'}SECRET_TOKEN" ] && echo token
              [ ${'$'}(ls -d /proc/[0-9]* | wc -l) -gt 8 ] && echo processes
              [ ${'$'}(grep -c : /proc/net/dev) -gt 1 ] && echo network
              echo "args ${'$'}*"
            } > '${bz.path}/probe.txt' 2>/dev/null
            (sleep 1; echo restarted > '${bz.path}/late.txt') &
            exit 3""".trimIndent())
        fun start(): Pair<Int, List<String>> {
            val b = w.command(boxed(), false).apply { if ("SECRET_TOKEN" in environment()) error("the environment is passed on") }
            val p = b.start()
            check("the launcher sees it running", generateSequence { Thread.sleep(50); w.running(boxed()) }.take(30).any { it } || p.waitFor() == 3)
            return p.waitFor() to File(bz, "probe.txt").readLines()
        }
        val (exit, got) = start()
        val may = setOf("list", "zomboid", "cache", "network")
        check("it can write its saves, its cache and the list of active mods, nothing else: ${got.filter { it !in may && !it.startsWith("args") }}", got.filter { !it.startsWith("args") }.toSet() == may)
        check("it gets the game's arguments and its exit code comes back", got.last() == "args -cachedir=$bz -modfolders mods -nosteam" && exit == 3)
        check("what it starts may outlive it (Restart game)", File(bz, "late.txt").isFile)
        check("beside its folders it only writes into the sandbox's own memory", "sandbox=off" !in File(box, Worktrees.PROPS).readText() && !File(box, "backups").exists() && !File(tmp, "home/made").exists())
        check("game and mods are as they were", !File(box, "game/new.class").exists() && !File(bz, "mods/New").exists() && File(bz, "mods/default.txt").readText().endsWith("x\n"))
        w.set(boxed(), "network", false)
        check("the network goes with the switch", !boxed().network && "network" !in start().second && boxed().name == "box")
    }
    w.set(boxed(), "sandbox", false)
    check("switched off, it starts as it is", !w.sandboxed(boxed(), false) && w.command(boxed(), false).command()[0] == "${File(box, "game/ProjectZomboid64")}")

    // links it left behind lead nowhere: not into a zip, not into a worktree made from this one
    val zip = File(tmp, "out.zip")
    val out = Model.zipTree(File(bz, "Saves/Sandbox/one"), zip)
    val entries = java.util.zip.ZipFile(zip).use { f -> f.entries().toList().map { it.name }.sorted() }
    check("a zip leaves links out", out == 2 && entries == listOf("Sandbox/one/map_t.bin", "Sandbox/one/mods.txt"))
    val bait = put("bait.txt", "mine"); zip.delete(); Files.createSymbolicLink(zip.toPath(), bait.toPath())
    Model.zipTree(File(bz, "Saves/Sandbox/one"), zip)
    check("a link waiting where the zip goes is replaced, not written through", bait.readText() == "mine" && !Files.isSymbolicLink(zip.toPath()))
    check("a save that is a link out is not inside", !Sandbox.inside(File(bz, "Saves/Sandbox/whole"), bz) && Sandbox.inside(one, z) && Worktrees.untrusted(bz) && !Worktrees.untrusted(z))
    val heir = w.make(NewWorktree("heir", Source("box", File(box, "game"), bz, boxed()), ModChoice.ALL, listOf(File(bz, "Saves/Sandbox/one"), File(bz, "Saves/Sandbox/whole")), true, false), Job("CREATING", "h"))
    check("a worktree made from it gets none of them", heir.walkTopDown().none { it.isFile && it.readText() == "PRIVATE" } && File(heir, "Zomboid/Saves/Sandbox/one/map_t.bin").isFile &&
        !File(heir, "Zomboid/Lua").exists() && !File(heir, "Zomboid/mods/Local-local").exists())

    // delete: the links in it go, what they point at stays
    Files.createSymbolicLink(File(d, "Zomboid/mods/linked").toPath(), File(tmp, "outside/dir").toPath())
    fun wait(w: Worktrees) { while (w.job != null) Thread.sleep(10) }
    w.refresh(); w.all(game)
    w.delete(t); wait(w)
    check("deleted", !d.exists() && File(tmp, "trees").list()!!.none { it.startsWith(".") && it != ".store" } && w.all(game).none { it.dir == d })
    check("what it linked to is still there", File(tmp, "outside/dir/deep.txt").isFile && File(game, "media/big.pack").readText() == "42.24" && one.isDirectory && File(tmp, "outside/dir/Local").isDirectory)
    w.refresh()
    for (l in w.all(game).filter { it.shared > 0 }) { w.delete(l); wait(w) }
    check("the store goes with the last worktree that shares", !File(trees, ".store").exists() && File(game, "projectzomboid.jar").isFile)
    val stray = put("stray/${Worktrees.PROPS}", "name=stray").parentFile
    w.delete(w.read(stray)!!); wait(w)
    check("a folder outside the worktree folders is not deleted", stray.isDirectory)

    tmp.walkBottomUp().forEach { it.delete() }
    println(if (failed == 0) "all passed" else "$failed FAILED; log: $log")
    exitProcess(if (failed == 0) 0 else 1)
}
