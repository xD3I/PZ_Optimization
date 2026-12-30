package pzopt.launcher

import java.io.File
import java.nio.file.Files
import kotlin.system.exitProcess

/** Windows' Steam start and the mod lists around a start without Steam. This system plays Windows: a stand-in game, no Steam. */
fun main() {
    val tmp = Files.createTempDirectory("steam-start-test").toFile()
    System.setProperty("user.home", File(tmp, "home").path)
    var failed = 0
    fun check(what: String, ok: Boolean) { println((if (ok) "ok    " else "FAIL  ") + what); if (!ok) failed++ }
    fun put(path: String, text: String = path) = File(tmp, path).apply { parentFile.mkdirs(); writeText(text) }
    fun read(path: String) = File(tmp, path).takeIf { it.isFile }?.readText()
    fun wait(what: () -> Boolean) { val end = System.currentTimeMillis() + 20_000; while (!what() && System.currentTimeMillis() < end) Thread.sleep(20) }

    // --- Steam's file
    fun config(options: String?) = """
"UserLocalConfigStore"
{
	"friends"
	{
		"108600"		{ "LaunchOptions"		"not this" }
		"name"		"a \"quoted\" { name"
	}
	"Software"
	{
		"Valve"
		{
			"Steam"
			{
				"apps"
				{
					"4000"
					{
						"LaunchOptions"		"-other"
					}
					"108600"
					{
						"LastPlayed"		"1"
						"cloud"
						{
							"last_sync_state"		"synchronized"
						}${options?.let { "\n\t\t\t\t\t\t\"LaunchOptions\"\t\t\"${it.replace("\\", "\\\\").replace("\"", "\\\"")}\"" } ?: ""}
					}
				}
			}
		}
	}
}
"""
    val full = "\"C:\\Windows\\System32\\conhost.exe\" --headless \"D:\\Steam\\steamapps\\common\\ProjectZomboid\\pzopt-launch.cmd\" %command% -debug"
    check("launch options are read as they were typed", SteamStart.options(put("c.vdf", config(full)), "108600") == full)
    check("none", SteamStart.options(put("c.vdf", config(null)), "108600") == "")
    check("a file cut off in the middle, or none: not known", SteamStart.options(put("c.vdf", config(full).dropLast(300) + "\"x"), "4001") == null && SteamStart.options(File(tmp, "no"), "108600") == null)
    check("the option is recognised", SteamStart.complete(full) && !SteamStart.complete("-debug"))
    check("arguments", SteamStart.arguments("") == emptyList<String>() && SteamStart.arguments("%command% -agentlib:zbNative --") == listOf("-agentlib:zbNative", "--") &&
        SteamStart.arguments("-debug \"-cachedir=D:\\My Zomboid\"") == listOf("-debug", "-cachedir=D:\\My Zomboid") && SteamStart.arguments("-cachedir=\"D:\\a b\" %command%") == listOf("-cachedir=D:\\a b"))
    check("another program in front is Steam's to start", SteamStart.arguments("\"C:\\tool.exe\" %command%") == null)

    // --- PLAY as on Windows
    System.setProperty("os.name", "Windows 11")
    val game = File(tmp, "game")
    put("game/projectzomboid.jar"); put("game/pzopt-launch.cmd")
    put("game/ProjectZomboid64.json", "{\"vmArgs\": [\"-javaagent:pzopt/agent/pzopt-agent.jar\"]}")
    put("game/ProjectZomboid64.exe", "#!/bin/sh\necho \"$@|\$SteamAppId|\$PATH\" > ${tmp.path}/started\n[ -f ${tmp.path}/drop ] && sh ${tmp.path}/drop\nsleep 1\n").setExecutable(true)
    put("game/jre64/bin/java")
    val steam = "home/.local/share/Steam"
    put("$steam/config/loginusers.vdf", "\"users\"\n{\n\t\"76561197960265729\"\n\t{\n\t\t\"MostRecent\"\t\t\"1\"\n\t}\n}\n")
    fun options(o: String?) = put("$steam/userdata/1/config/localconfig.vdf", config(o))
    fun model() = Model(game, true, File(tmp, "state/launcher.properties")) {}.apply { testGames = emptyList(); steamReady = { true }; backUpFirst = false; start() }
    fun last() = model().lastLines(1)
    options("-debug")
    val m = model()
    check("this is Windows, Steam's start would not work", m.os == "windows" && m.steamOptionMissing() && m.steamOption()!!.endsWith("pzopt-launch.cmd\" %command%"))
    m.play(); wait { File(tmp, "started").isFile && read("started")!!.isNotBlank() }
    check("so the launcher starts it, with Steam, the player's options and Java's folder (${read("started")?.take(60)?.trim()})",
        read("started").orEmpty().let { it.startsWith("-debug|108600|") && "jre64\\bin;" in it })
    wait { !m.starting }
    options(full)
    check("with the option in place Steam starts it", model().let { !it.steamOptionMissing() && it.steamOption() == null })
    put("game/ProjectZomboid64.json", "{\"vmArgs\": []}"); options(null)
    check("the game without our agent needs nothing", !model().steamOptionMissing())
    put("game/ProjectZomboid64.json", "{\"vmArgs\": [\"-javaagent:pzopt/agent/pzopt-agent.jar\"]}")

    // --- the lists
    fun list(vararg ids: String, map: String = "") = "VERSION = 1,\n\nmods\n{\n${ids.joinToString("") { "    mod = $it,\n" }}}\n\nmaps\n{\n$map}\n"
    val zed = "home/Zomboid"
    val save = "$zed/Saves/Sandbox/town"
    put("$zed/mods/Mine/42/mod.info", "name=Mine\nid=Mine\n"); put("$zed/mods/Other/42/mod.info", "name=Other\nid=Other\n")
    put("$save/map_t.bin"); put("$zed/Saves/Sandbox/quiet/map_t.bin")
    val whole = list("ShopA", "Mine", "ShopB", map = "    map = Town,\n")
    fun fresh(log: String) {
        put("$zed/mods/default.txt", whole); put("$save/mods.txt", whole); put("$zed/Saves/Sandbox/quiet/mods.txt", whole)
        File(tmp, "started").delete()
        // the game: drops what it does not see from the lists it writes
        put("drop", "printf '%s' '${list("Mine")}' > '$tmp/$zed/mods/default.txt'\nprintf '%s' '${list("Mine", "Other")}' > '$tmp/$save/mods.txt'\nprintf '$log' > '$tmp/$zed/console.txt'\n")
    }
    fun ids(path: String) = Model.modIds(File(tmp, path))
    fresh("LOG : x\\nLOG  : General      f:0> zomboid.steam=0\\n")
    model().apply { this.steam = false }.play()
    wait { File(tmp, "$zed/console.txt").isFile && read("$zed/mods/default.txt") == whole && "ShopA" in ids("$save/mods.txt") }
    check("after a start without Steam the lists have their Workshop mods again", read("$zed/mods/default.txt") == whole && ids("$save/mods.txt") == listOf("ShopA", "Mine", "ShopB", "Other"))
    check("a list the game left alone stays", read("$zed/Saves/Sandbox/quiet/mods.txt") == whole)
    check("nothing is remembered any more", !File(tmp, "state/mod-lists").exists())
    run {   // by hand: what the player switched off stays off, and a Steam game since then makes the lists the player's
        val mods = m.mods
        val f = File(tmp, "$zed/mods/default.txt"); val g = ListGuard(File(tmp, "g"), mods); val c = File(tmp, "$zed/console.txt")
        f.writeText(whole); g.remember(listOf(f)); f.writeText(list()); c.writeText("zomboid.steam=0\n")
        check("a mod of the mods folder that was switched off stays off", g.mend(c, setOf("mine")) == 1 && mods.read(f) == listOf("ShopA", "ShopB"))
        f.writeText(whole); g.remember(listOf(f)); f.writeText(list("Mine")); c.writeText("zomboid.steam=1\n")
        check("after a game with Steam nothing is touched", g.mend(c, setOf("mine")) == 0 && mods.read(f) == listOf("Mine") && g.mend(c, emptySet()) == 0)
    }

    // --- a save's mods for new games
    put("$zed/mods/default.txt", list()); put("$save/mods.txt", whole)
    val n = model()
    n.useList(n.modLists().first { it.save?.name == "town" })
    check("USE FOR NEW GAMES (${n.lastLines(1).firstOrNull()?.text})", ids("$zed/mods/default.txt") == listOf("ShopA", "Mine", "ShopB"))

    tmp.deleteRecursively()
    println(if (failed == 0) "all passed" else "$failed failed")
    exitProcess(if (failed == 0) 0 else 1)
}
