package pzopt.launcher

import java.io.File
import java.nio.file.Files
import kotlin.system.exitProcess

/**
 * MOD CONFIGURATION: what the launcher shows and saves is the installed game's own PZ OPTIMIZATION screen. The real game's files,
 * linked into a stand-in folder and only read; a Zomboid folder of its own. Arguments: the game folder, the launcher's sources.
 */
fun main(args: Array<String>) {
    val real = File(args[0]); val sources = File(args[1])
    if (!File(real, "media/lua/client/pzopt/pzopt_mainscreen_menu.lua").isFile || !File(real, "projectzomboid.jar").isFile) {
        println("skipped: PZ Optimization is not in ${real.path}")
        return
    }
    val tmp = Files.createTempDirectory("menu-test").toFile()
    System.setProperty("user.home", File(tmp, "home").path)
    var failed = 0
    fun check(what: String, ok: Boolean) { println((if (ok) "ok    " else "FAIL  ") + what); if (!ok) failed++ }
    fun put(path: String, text: String) = File(tmp, path).apply { parentFile.mkdirs(); writeText(text) }
    fun read(path: String) = File(tmp, path).takeIf { it.isFile }?.readText()

    val lua = "media/lua/client/pzopt"
    fun game(at: String) {
        File(tmp, "$at/$lua").mkdirs()
        for (f in real.list()!!) if (f != "media" && f != "ProjectZomboid64.json" && !f.startsWith("hs_err") && !f.startsWith("gc.log")) Files.createSymbolicLink(File(tmp, "$at/$f").toPath(), File(real, f).toPath())
        for (f in File(real, lua).listFiles()!!) if (f.isFile) f.copyTo(File(tmp, "$at/$lua/${f.name}"))
    }
    game("game")
    // an environment of its own beside it
    val two = "home/PZWorktrees/Two"
    game("$two/game")
    put("$two/worktree.properties", "name=Two\nfrom=Main game\ncreated=2026-12-22T10:00:00\n")
    put("$two/Zomboid/pzopt/options.ini", "enabled=false\n")
    val options = "home/Zomboid/pzopt/options.ini"
    val display = "version=9\r\nframeRate=240\r\nvsync=false\r\nfullScreen=true\r\n"
    put(options, "# mine\ndevOwn=7\n")
    put("home/Zomboid/options.ini", display)
    put("home/Zomboid/pzopt/framecap.ini", "menuFps=60\ngameFps=300\n")

    fun model(dry: Boolean = false) = Model(File(tmp, "game"), true, File(tmp, "launcher.properties")) {}.apply { testGames = emptyList(); linksDry = dry; start() }
    val m = model()
    var copied = ""
    m.clipboard = { copied = it }
    val menu = m.menu
    fun settle(on: Model = m) {
        val end = System.currentTimeMillis() + 60_000
        Thread.sleep(550)      // it looks at the files twice a second
        on.menu.tick(true)
        while (on.menu.busy && System.currentTimeMillis() < end) Thread.sleep(5)
        on.menu.tick(true)
    }
    fun page(id: String, query: String = ""): List<Menu.Row> { menu.open(id, query); settle(); return menu.page!!.rows }
    fun row(key: String) = menu.page!!.rows.first { it.key == key }
    fun preset(label: String) = menu.presets.first { it.label == label }

    settle()
    check("the screen is read: ${menu.tabs.joinToString { it.label }}", menu.problem == null && menu.tabs.size >= 9 && m.menu.page!!.rows.size > 100)

    // --- everything is there, and none of it is written down in the launcher
    val rows = menu.tabs.flatMap { page(it.id) }
    val keys = rows.filter { it.kind == "setting" }.mapNotNull { it.key }
    val listed = File(real, "$lua/pzopt_optimizations_options.lua").readText()
    val entries = Regex("\\{ key = \"(\\w+)\"").findAll(listed).map { it.groupValues[1] }.toSet()
    val shown = rows.mapNotNull { it.key }.toSet()
    check("every setting of the menu is on a page: ${keys.toSet().size}; missing: ${(entries - shown).take(8)}", keys.toSet().size > 800 && (entries - shown).isEmpty())
    val twice = rows.filter { it.kind == "setting" && it.key != null }.groupBy { it.key }.filter { it.value.size > 1 }
    // the menu splits a choice that can be off into a switch and, under it, the choice
    check("each once, or as a switch with its choice", twice.values.all { it.size == 2 && it[0].switch && !it[1].switch })
    val bare = rows.filter { it.kind == "setting" && !it.switch && it.choices.isEmpty() && it.numbers.isEmpty() && it.colour == null && it.key != null }
    check("each can be changed (not: ${bare.map { it.key }})", bare.isEmpty())
    val own = sources.walk().filter { it.extension == "kt" || it.extension == "lua" }.joinToString("\n") { it.readText() }
    val written = keys.filter { "\"$it\"" in own }
    check("no setting is named in the launcher ($written)", written.isEmpty())

    // --- changing
    page("vis")
    val off = rows.first { it.kind == "setting" && it.switch && !it.on && !it.pinned && it.key !in twice && it.key in menu.page!!.rows.map { r -> r.key } }.key!!
    menu.act(row(off), "toggle"); settle()
    check("a switch: $off=true is saved, what no menu shows stays", read(options) == "# mine\ndevOwn=7\n$off=true\n" && row(off).on && row(off).changed)
    menu.select(row(off)); settle()
    check("its card has the menu's text", menu.card!!.key == off && menu.card!!.text.length > 20 && menu.card!!.reset)
    menu.act(row(off), "reset"); settle()
    check("back to the default: the line goes", read(options) == "# mine\ndevOwn=7\n" && !row(off).on)
    val many = menu.page!!.rows.first { it.kind == "setting" && it.choices.size > 2 && !it.pinned && it.key !in twice }
    val to = many.choices.indexOfFirst { !it.current }
    menu.act(many, "pick", (to + 1).toString()); settle()
    check("a choice: ${many.key} = ${many.choices[to].label}", "\n${many.key}=" in read(options)!! && row(many.key!!).choices[to].current)
    put(options, "# mine\ndevOwn=7\n$off=true\n"); settle()
    check("what the game saves meanwhile is shown", row(off).on && !row(many.key!!).changed)
    val found = page("search", off)
    check("the search finds it by its key", found.any { it.key == off })

    // --- presets
    menu.pick(preset("Stock game")); settle()
    check("Stock game asks first", menu.ask != null && "enabled=false" !in read(options)!!)
    menu.ask = null; menu.answer(true); settle()
    check("and then is the preset in use", "enabled=false" in read(options)!! && menu.presetName == "Stock game")
    menu.pick(preset("Low-end hardware")); settle()
    if (menu.ask != null) { menu.ask = null; menu.answer(true); settle() }
    check("a low-end preset also sets the game's Display options, the others stay", read("home/Zomboid/options.ini")!!.let { "frameRate=60\r\n" in it && "vsync=true\r\n" in it && "fullScreen=true\r\n" in it && it.startsWith("version=9\r\n") })
    check("a frame limit above 244 does not win over it", read("home/Zomboid/pzopt/framecap.ini") == "menuFps=60\n")
    menu.save(); settle()
    check("saving one asks for its name", menu.entry != null)
    menu.entry = null; menu.typed("Night"); settle()
    check("it is in the file the game reads, and in the list", "[Night]" in read("home/Zomboid/Lua/pzopt-presets.ini")!! && menu.presets.any { it.label == "Night" && it.current })
    menu.export(); settle()
    // Older installed menus use 9 chunks. Newer ones use 11 to allow full vehicle speed.
    val lowEndGrid = read(options)!!.lineSequence().single { it.startsWith("chunkGridWidth=") }
    check("export: the clipboard and the file", lowEndGrid in setOf("chunkGridWidth=9", "chunkGridWidth=11") &&
        lowEndGrid in copied.lineSequence() && read("home/Zomboid/pzopt/settings-export.ini") == copied)
    menu.pick(preset("Recommended")); settle()
    if (menu.ask != null) { menu.ask = null; menu.answer(true); settle() }
    check("Recommended: back to the defaults", read(options)!!.let { "chunkGridWidth" !in it && "devOwn=7" in it })
    menu.import(copied); settle()
    check("import: as it was", lowEndGrid in read(options)!!.lineSequence())

    // --- each game its own configuration
    val mine = read(options); val mineSets = read("home/Zomboid/Lua/pzopt-presets.ini"); val mineGame = read("home/Zomboid/options.ini")
    m.testGames = listOf(File(tmp, "game/ProjectZomboid64").path)      // the main game runs: that locks only its own
    m.use(m.worktreeList().single { it.name == "Two" })
    page("vis")
    check("a worktree shows its own settings", menu.presetName == "Stock game" && !row(off).on)
    menu.act(row(off), "toggle"); settle()
    menu.save(); settle(); menu.entry = null; menu.typed("Only here"); settle()
    check("a change goes into its files", read("$two/Zomboid/pzopt/options.ini") == "enabled=false\n$off=true\n" && "[Only here]" in read("$two/Zomboid/Lua/pzopt-presets.ini")!!)
    check("and into no other game's", read(options) == mine && read("home/Zomboid/Lua/pzopt-presets.ini") == mineSets && read("home/Zomboid/options.ini") == mineGame)
    m.testGames = emptyList()
    m.use(null); page("vis")
    check("back in the main game: its settings, its presets", menu.presetName != "Stock game" && menu.presets.none { it.label == "Only here" })

    // A separate worker, reading the same menu in Chinese. Search must still return the original setting.
    Language.select("zh-CN")
    val cn = model(dry = true)
    try {
        cn.menu.open("vis"); settle(cn)
        val translated = cn.menu.page!!.rows.firstOrNull { it.kind == "setting" && it.key != null && it.label.any { c -> c.code in 0x3400..0x9fff } }
        check("an installed setting has a Chinese label", translated != null)
        if (translated != null) {
            for (term in listOf(translated.label, translated.key!!)) {
                cn.menu.open("search", term); settle(cn)
                check("lookup by $term keeps the original key", cn.menu.page!!.rows.any { it.key == translated.key })
            }
        }
        check("looking it up leaves the settings alone", read(options) == mine)
    } finally {
        cn.menu.close()
        Language.select("en")
    }

    // --- what must not happen
    val before = read(options)
    m.testGames = listOf("/x/ProjectZomboid64")
    page("vis"); menu.act(row(off), "toggle"); settle()
    check("nothing is saved while the game runs, and it says so", read(options) == before && menu.said != null)
    m.testGames = emptyList()
    val dry = model(dry = true)
    dry.menu.open("vis"); settle(dry)
    dry.menu.act(dry.menu.page!!.rows.first { it.key == off }, "toggle"); settle(dry)
    check("a dry run writes nothing, but shows it", read(options) == before)
    dry.menu.close()
    put("outside/options.ini", "secret=1\n")
    File(tmp, "bad").mkdirs(); Files.createSymbolicLink(File(tmp, "bad/pzopt").toPath(), File(tmp, "outside").toPath())
    check("a link out of the Zomboid folder is not written through", runCatching { Settings.save(File(tmp, "bad"), mapOf("a" to "1")) }.isFailure && read("outside/options.ini") == "secret=1\n")
    File(tmp, "bad2/pzopt").mkdirs(); Files.createSymbolicLink(File(tmp, "bad2/pzopt/options.ini").toPath(), File(tmp, "outside/options.ini").toPath())
    Settings.save(File(tmp, "bad2"), mapOf("a" to "1"))
    check("nor is a link in the file's place: it is replaced", read("outside/options.ini") == "secret=1\n" && read("bad2/pzopt/options.ini")!!.endsWith("a=1\n") && "secret" !in read("bad2/pzopt/options.ini")!!)

    // --- the process
    fun hosts() = ProcessHandle.current().descendants().filter { it.isAlive }.count()
    // close() queues the shutdown on each menu worker.
    val until = System.currentTimeMillis() + 5000
    while ((dry.menu.busy || cn.menu.busy) && System.currentTimeMillis() < until) Thread.sleep(10)
    check("one process reads the menu", hosts() == 1L)
    menu.tick(false); Thread.sleep(3200); menu.tick(false); Thread.sleep(1500)
    check("it ends when the page is left", hosts() == 0L)
    val file = File(tmp, "game/$lua/pzopt_mainscreen_menu.lua")
    val good = file.readText()
    file.writeText("while true do end\n"); file.setLastModified(1_000_000)
    val t0 = System.currentTimeMillis(); settle()
    check("a menu that hangs is stopped (${(System.currentTimeMillis() - t0) / 1000} s): ${menu.problem}", menu.problem != null && hosts() == 0L)
    file.writeText("return\n"); file.setLastModified(2_000_000); settle()
    check("a menu that is not one: ${menu.problem}", menu.problem != null)
    file.writeText(good); file.setLastModified(3_000_000); settle()
    check("the next installed one is read again", menu.problem == null && menu.tabs.size >= 9)
    val part = File(tmp, "game/$lua/pzopt_optimizations_layout.lua"); val whole = part.readText()
    part.delete(); settle()
    check("read halfway through an install: ${menu.problem}", menu.problem != null)
    part.writeText(whole); settle()
    check("and again when it is complete", menu.problem == null && menu.tabs.size >= 9)
    // the menu is the only source: its text changed is the launcher's text changed
    file.writeText(good.replace("PROFILER", "XPROFILERX")); File(tmp, "game/$lua/pzopt_optimizations_options.lua").let { it.writeText(it.readText().replace(Regex("key = \"$off\", label = \""), "key = \"$off\", label = \"Renamed ")) }
    file.setLastModified(4_000_000); menu.open("vis"); settle()
    check("a setting renamed in the menu is renamed here: ${row(off).label}", row(off).label.startsWith("Renamed"))
    menu.close(); Thread.sleep(1500)

    Files.walk(tmp.toPath()).use { all -> all.sorted(Comparator.reverseOrder()).forEach { Files.delete(it) } }      // the links, not what they lead to
    println(if (failed == 0) "all passed" else "$failed failed")
    exitProcess(if (failed == 0) 0 else 1)
}
