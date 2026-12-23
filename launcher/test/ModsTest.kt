package pzopt.launcher

import java.io.File
import java.nio.file.Files
import kotlin.system.exitProcess

/** The mod manager's engine on a fake game in a temporary folder: no window, no real game (launcher/test.sh). */
fun main() {
    val tmp = Files.createTempDirectory("mods-test").toFile()
    System.setProperty("user.home", File(tmp, "home").path)
    var failed = 0
    fun check(what: String, ok: Boolean) { println((if (ok) "ok    " else "FAIL  ") + what); if (!ok) failed++ }
    fun put(path: String, text: String = path) = File(tmp, path).apply { parentFile.mkdirs(); writeText(text) }
    fun mod(path: String, id: String, req: String = "", more: String = "") = put("$path/mod.info", "name=The $id\nid=$id\nrequire=$req\nmodversion=1.0\n$more")

    val g = "lib/steamapps/common/ProjectZomboid/projectzomboid"
    put("$g/projectzomboid.jar"); put("$g/ProjectZomboid64", "exe").setExecutable(true); put("$g/media/big.pack")
    val ws = "lib/steamapps/workshop/content/108600"
    mod("$ws/1/mods/Cars/42", "Cars", "\\Lib", "description=Fast <RGB:1,0,0> cars.\ndescription=Many.\nincompatible=\\Bikes\n"); put("$ws/1/mods/Cars/common/media/a.png"); put("$ws/1/mods/Cars/42/media/lua/x.lua")
    mod("$ws/2/mods/Lib/42.13", "Lib", "Base"); mod("$ws/3/mods/Base/common", "Base"); mod("$ws/4/mods/Cars/common", "Bikes")
    mod("$ws/5/mods/Lost/42", "Lost", "nowhere"); mod("$ws/6/mods/Future/42.90", "Future"); mod("$ws/6/mods/Both/42.90", "New"); mod("$ws/6/mods/Both/common", "Old")
    mod("home/Zomboid/mods/Mine/42", "Mine"); put("home/Zomboid/mods/default.txt", "mods\n{\n mod = Cars,\n}\n")
    val log = ArrayList<String>()
    val z = File(tmp, "home/Zomboid")
    val game = File(tmp, g)
    val w = object : Worktrees("linux", z, File(tmp, "state"), { listOf(File(tmp, "lib")) }, { t, _ -> synchronized(log) { log += t } }, {}) {
        override fun probeClone(game: File, root: File) = false
    }
    w.setRoot(File(tmp, "trees"))
    val m = Mods(w, "linux", { t, _ -> synchronized(log) { log += t } }, {})
    val main = Source("Main game", game, z, null, "42.20")
    val lib = w.scanMods(main)
    fun by(id: String) = lib.first { it.id == id }

    check("a mod's own folder for a newer build is not this game's", lib.none { it.id == "Future" || it.id == "New" } && lib.any { it.id == "Old" })
    check("name, version, description, incompatible", by("Cars").let { it.name == "The Cars" && it.version == "1.0" && it.about == "Fast cars. Many." && it.incompatible == listOf("Bikes") && it.item == "1" })
    val on = m.switch(emptyList(), lib, "Cars", true)
    check("on brings what it requires, before it", on.ids == listOf("Base", "Lib", "Cars") && on.also == listOf("Base", "Lib") && on.missing.isEmpty())
    check("off takes what requires it along", m.switch(on.ids + "Mine", lib, "base", false).let { it.ids == listOf("Mine") && it.also.toSet() == setOf("Cars", "Lib") })
    check("what is nowhere is said", m.switch(emptyList(), lib, "Lost", true).missing == listOf("nowhere") && m.lacks(by("Lost"), lib) == listOf("nowhere") && m.lacks(by("Cars"), lib).isEmpty())
    check("a mod is not listed twice", m.switch(listOf("cars"), lib, "Cars", true).ids.count { it.equals("cars", true) } == 1)
    check("search: words, a server's Mods= line, its WorkshopItems= line", m.search(lib, "the car").map { it.id } == listOf("Cars") &&
        m.search(lib, "Mods=\\Lib;Bikes").map { it.id }.toSet() == setOf("Lib", "Bikes") && m.search(lib, "WorkshopItems=1;3;").map { it.id }.toSet() == setOf("Cars", "Base"))

    check("what of a server's line this PC lacks is named", m.absent("Mods=\\Lib;\\Nowhere; Else", listOf(), lib) == listOf("Nowhere", "Else") && m.absent("the car", listOf(), lib).isEmpty())

    val list = put("list.txt", "VERSION = 1,\n\nmods\n{\n    mod = Old,\n}\n\nmaps\n{\n    map = Bigtown, KY,\n}\n")
    m.write(list, listOf("A", "B C"))
    check("a list is written as the game does, its maps kept", list.readText().replace("\r", "") == "VERSION = 1,\n\nmods\n{\n    mod = A,\n    mod = B C,\n}\n\nmaps\n{\n    map = Bigtown, KY,\n}\n" && m.read(list) == listOf("A", "B C"))
    val bait = put("bait.txt", "mod = secret,"); list.delete(); Files.createSymbolicLink(list.toPath(), bait.toPath())
    check("a link is not read", m.read(list).isEmpty())
    m.write(list, listOf("A"))
    check("nor written through", bait.readText() == "mod = secret," && Sandbox.plainFile(list))

    // a bare worktree gets mods
    val d = w.make(NewWorktree("box", main, ModChoice.NONE, emptyList(), false, true), Job("CREATING", "box"))
    fun tree() = w.read(d)!!
    fun own() = w.scanMods(Source("box", tree().game!!, tree().zomboid, tree(), "42.20"))
    fun wait() { while (w.job != null) Thread.sleep(5) }
    val (all, miss) = m.closure(listOf(by("Cars")), lib, own())
    check("what comes along", all.map { it.id }.toSet() == setOf("Cars", "Lib", "Base") && miss.isEmpty() && m.closure(listOf(by("Lost")), lib, own()).second == listOf("nowhere"))
    val shared0 = tree().shared
    m.add(tree(), all); wait()
    check("added", own().map { it.id }.toSet() == setOf("Cars", "Lib", "Base") && own().all { it.item == null } && log.last().startsWith("box: added"))
    fun one(a: File, b: File) = Files.isSameFile(a.toPath(), b.toPath())
    check("pictures shared, scripts its own", one(File(d, "Zomboid/mods/Cars/common/media/a.png"), File(tmp, "$ws/1/mods/Cars/common/media/a.png")) && !one(File(d, "Zomboid/mods/Cars/42/media/lua/x.lua"), File(tmp, "$ws/1/mods/Cars/42/media/lua/x.lua")) && tree().shared > shared0)
    check("nothing half done stays", d.list()!!.none { it.startsWith(".") })
    m.add(tree(), listOf(by("Bikes"), by("Mine"))); wait()
    check("two folders of one name", File(d, "Zomboid/mods/Cars-4/common/mod.info").isFile && Mods.origins(tree()).let { it.getProperty("Cars") == "1" && it.getProperty("Cars-4") == "4" && it.getProperty("Mine") == null })

    // newer on this PC
    fun newer(): Map<String, ModFolder> { m.forgetNewer(tree()); m.newer(tree(), own(), w.scanMods(main)); repeat(400) { m.newer(tree(), own(), lib).let { r -> if (r.isNotEmpty()) return r }; Thread.sleep(2) }; return emptyMap() }
    check("copies as they are here are not newer", newer().isEmpty())
    File(d, "Zomboid/mods/Cars/42/settings.txt").writeText("the mod's own")
    check("what the mod wrote does not count", !m.differs(by("Cars").dir.toPath(), File(d, "Zomboid/mods/Cars").toPath()))
    File(tmp, "$ws/1/mods/Cars/42/media/lua/x.lua").let { it.delete(); it.writeText("v2") }; File(tmp, "$ws/1/mods/Cars/common/media/a.png").let { it.delete(); it.writeText("v2 pic") }
    val up = newer()
    check("Steam's update is seen, and does not reach the copy", up.keys == setOf("cars") && File(d, "Zomboid/mods/Cars/42/media/lua/x.lua").readText() != "v2" && File(d, "Zomboid/mods/Cars/common/media/a.png").readText() != "v2 pic")
    m.add(tree(), up.values.toList(), "UPDATING"); wait()
    check("UPDATE takes it, in the same folder", File(d, "Zomboid/mods/Cars/42/media/lua/x.lua").readText() == "v2" && File(d, "Zomboid/mods/Cars/common/media/a.png").readText() == "v2 pic" && newer().isEmpty() && own().count { it.id == "Cars" } == 1)

    // remove
    val def = File(d, "Zomboid/mods/default.txt")
    m.write(def, listOf("Base", "Lib", "Cars", "Mine"))
    fun blobs() = File(tmp, "trees/.store/files").walkTopDown().filter { it.isFile }.map { it.readText() }.toList()
    check("its picture is in the store", "v2 pic" in blobs())
    m.remove(tree(), own().filter { it.id == "Cars" }); wait()
    check("removed, off in its list, out of the store", own().none { it.id == "Cars" } && m.read(def) == listOf("Base", "Lib", "Mine") && "v2 pic" !in blobs() && File(tmp, "$ws/1/mods/Cars/common/media/a.png").isFile)
    m.remove(tree(), listOf(by("Lib"))); wait()
    check("only ever its own copies", File(tmp, "$ws/2/mods/Lib").isDirectory && log.last().startsWith("not a copy"))
    w.refresh()
    val d2 = w.make(NewWorktree("heir", Source("box", tree().game!!, tree().zomboid, tree(), "42.20"), ModChoice.ALL, emptyList(), false, true), Job("CREATING", "heir"))
    check("a worktree made from it knows the items too", Mods.origins(w.read(d2)!!).let { it.getProperty("Cars-4") == "4" && it.getProperty("Lib") == "2" })

    // hostile: links the game left where the launcher writes
    val out = File(tmp, "outside").apply { mkdirs() }
    File(d, "Zomboid/mods").renameTo(File(d, "Zomboid/m2")); Files.createSymbolicLink(File(d, "Zomboid/mods").toPath(), out.toPath())
    m.add(tree(), listOf(by("Cars"))); wait()
    check("a mods folder that leads out gets nothing", out.list()!!.isEmpty() && log.last() == "its mods folder is a link out of the worktree")
    File(d, "Zomboid/mods").delete(); File(d, "Zomboid/m2").renameTo(File(d, "Zomboid/mods"))
    File(d, "Zomboid/console.txt").writeText("WARN : Mod f:0 > required mod \"Cars\" not found\nrequired mod \"\\Tsar's\u0007Lib\" not found\nrequired mod \"Cars\" not found")
    check("what the last game missed", m.missed(File(d, "Zomboid")) == listOf("Cars", "Tsar'sLib"))
    File(d, "Zomboid/console.txt").delete(); Files.createSymbolicLink(File(d, "Zomboid/console.txt").toPath(), put("log2.txt", "required mod \"x\" not found").toPath())
    check("not from a link", m.missed(File(d, "Zomboid")).isEmpty())

    // the Workshop switch: with it the game finds Steam's items, first
    check("isolated: its own mods folder alone", w.arguments(tree(), true).containsAll(listOf("-modfolders", "mods")))
    w.set(tree(), "workshop", "shared")
    check("opened: Steam's too", "-modfolders" !in w.arguments(tree(), true) && own().first { it.id == "Lib" }.item == "2" && tree().name == "box" && tree().sandbox)

    tmp.walkBottomUp().forEach { it.delete() }
    println(if (failed == 0) "all passed" else "$failed FAILED; log: $log")
    exitProcess(if (failed == 0) 0 else 1)
}
