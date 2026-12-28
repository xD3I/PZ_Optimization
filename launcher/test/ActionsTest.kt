package pzopt.launcher

import java.io.File
import java.nio.file.Files
import kotlin.system.exitProcess

/** What the launcher does to a game and its saves: settings, backups, installing. A stand-in game, no real save (launcher/test.sh). */
fun main() {
    val net = System.getenv("LAUNCHER_NET") == "1"
    val tmp = Files.createTempDirectory("actions-test").toFile()
    System.setProperty("user.home", File(tmp, "home").path)
    var failed = 0
    fun check(what: String, ok: Boolean) { println((if (ok) "ok    " else "FAIL  ") + what); if (!ok) failed++ }
    fun put(path: String, text: String = path) = File(tmp, path).apply { parentFile.mkdirs(); writeText(text) }
    fun read(path: String) = File(tmp, path).takeIf { it.isFile }?.readText()
    fun wait(what: () -> Boolean) { val end = System.currentTimeMillis() + 120_000; while (!what() && System.currentTimeMillis() < end) Thread.sleep(20) }

    // a game of the revision the newest release is for: its jar holds the two classes the launcher and install.sh read
    val revision = System.getenv("LAUNCHER_REVISION") ?: "0123456789"
    val game = File(tmp, "game")
    fun jar(rev: String) {
        game.mkdirs()
        java.util.zip.ZipOutputStream(File(game, "projectzomboid.jar").outputStream()).use { z ->
            z.putNextEntry(java.util.zip.ZipEntry("zombie/GitVersion.class")); z.write(" $rev ".toByteArray()); z.closeEntry()
            z.putNextEntry(java.util.zip.ZipEntry("zombie/core/Core.class")); z.write(byteArrayOf(0xbb.toByte(), 0, 1, 0x59, 0x10, 42, 0x10, 23)); z.closeEntry()
        }
    }
    jar(revision)
    put("game/ProjectZomboid64", "exe").setExecutable(true)
    val json = "{\n\t\"mainClass\": \"zombie/gameStates/MainScreenState\",\n\t\"classpath\": [\n\t\t\".\",\n\t\t\"projectzomboid.jar\"\n\t],\n\t\"vmArgs\": [\n\t\t\"-Xmx3072m\"\n\t]\n}"
    put("game/ProjectZomboid64.json", json)

    val state = File(tmp, "launcher.properties")
    fun model() = Model(game, true, state) {}.apply { testGames = emptyList(); start() }
    val m = model()
    fun last() = m.lastLines(1).firstOrNull()?.text.orEmpty()

    // --- settings
    check("the first start: Steam, a backup before playing, five kept, stays open", m.steam && m.backUpFirst && m.keepBackups == 5 && !m.closeOnStart && m.checkUpdates)
    m.steam = false; m.backUpFirst = false; m.keepBackups = 3; m.closeOnStart = true; m.checkUpdates = false
    val again = model()
    check("they are kept", !again.steam && !again.backUpFirst && again.keepBackups == 3 && again.closeOnStart && !again.checkUpdates)

    // --- backups
    val sv = "home/Zomboid/Saves/Sandbox/My town"
    put("$sv/map_t.bin", "day 1"); put("$sv/map/1/2.bin", "house"); put("$sv/mods.txt", "mod = cars,\n")
    File(tmp, "$sv/map/1/2.bin").setLastModified(1_700_000_000_000)
    fun save() = m.saveInfos().first { it.name == "My town" }
    m.backUp(save()); wait { m.zipping == null && m.backups(save()).size == 1 }
    val first = m.backups(save()).single()
    check("a backup is made", first.size > 0)
    Thread.sleep(1100)                                 // backups are named by the second
    put("$sv/map_t.bin", "day 9"); put("$sv/new.bin")
    m.testGames = listOf("/x/ProjectZomboid64")
    m.restore(save(), first)
    check("no restore while the game runs", read("$sv/map_t.bin") == "day 9" && m.zipping == null)
    m.testGames = emptyList()
    m.restore(save(), first); wait { "is back as it was" in last() || "cannot" in last() }; wait { m.zipping == null }
    check("restore: the save as it was then, nothing newer left in it", read("$sv/map_t.bin") == "day 1" && read("$sv/map/1/2.bin") == "house" && read("$sv/new.bin") == null)
    check("with the files' own times", File(tmp, "$sv/map/1/2.bin").lastModified() / 2000 == 1_700_000_000_000 / 2000)
    check("and the save as it was before is a backup too", m.backups(save()).size == 2)
    check("nothing half done is left", File(tmp, "home/Zomboid").list()!!.none { it.startsWith(".pzopt-") })
    val before = m.backups(save()).first()
    Thread.sleep(1100)
    m.restore(save(), before); wait { m.zipping == null && read("$sv/map_t.bin") == "day 9" }
    check("so it can be undone", read("$sv/map_t.bin") == "day 9" && read("$sv/new.bin") != null)
    // a zip that is not this save's, or leads out
    val evil = File(m.backupRoot, "Sandbox/My town/20200101-000000.zip")
    java.util.zip.ZipOutputStream(evil.outputStream()).use { z -> z.putNextEntry(java.util.zip.ZipEntry("Sandbox/My town/../../../../../evil.txt")); z.write(1); z.closeEntry() }
    Thread.sleep(1100)
    m.restore(save(), m.backups(save()).last()); wait { "cannot restore" in last() }; wait { m.zipping == null }
    check("a backup that leads out of the save is refused, the save stays", !File(tmp, "evil.txt").exists() && !File(tmp, "home/evil.txt").exists() && read("$sv/map_t.bin") == "day 9")
    m.deleteBackup(m.backups(save()).last())
    check("a backup is deleted", !evil.exists() && m.backups(save()).isNotEmpty())
    File(tmp, sv).deleteRecursively()
    Thread.sleep(5100)                                 // the list of saves is read again every five seconds
    val lost = m.lostSaves().singleOrNull()
    check("a save that is gone is offered from its backups", lost?.name == "My town")
    lost?.let { m.restore(it, m.backups(it).last()) }; wait { "is back as it was" in last() && m.zipping == null && File(tmp, "$sv/map_t.bin").isFile }
    check("and comes back", read("$sv/map_t.bin") == "day 1")
    m.keepBackups = 2
    repeat(3) { Thread.sleep(1100); put("$sv/map_t.bin", "later $it"); m.backUp(save()); wait { m.zipping == null } }
    check("older backups go", m.backups(save()).size == 2)

    // --- playing: the stand-in game notes how it was started
    put("game/ProjectZomboid64", "#!/bin/sh\necho \"$@|\$LD_PRELOAD|\$PWD\" > ${tmp.path}/started\nsleep 1\n").setExecutable(true)
    val p = model()
    var up = false
    p.onStarted = { up = true }
    p.steam = false
    p.backUpFirst = true
    Thread.sleep(1100)
    put("$sv/map_t.bin", "played"); File(tmp, sv).setLastModified(System.currentTimeMillis())
    val old = p.backups(p.saveInfos().first()).first().file.path
    p.play(); wait { File(tmp, "started").isFile && read("started")!!.isNotBlank() }
    check("play backs up the last save first", p.backups(p.saveInfos().first()).first().file.path != old)
    check("then starts the game as Direct does (${read("started")?.trim()})", read("started")!!.let { it.startsWith("-nosteam|libjsig.so:") && it.trim().endsWith(game.canonicalPath) })
    p.testGames = listOf(File(game, "ProjectZomboid64").canonicalPath)
    wait { up }
    check("and says when it is up", up)
    File(tmp, "started").delete(); wait { !p.starting }
    p.play(); Thread.sleep(500)
    check("not a second time while it runs", !File(tmp, "started").exists())
    p.testGames = emptyList()
    val count = p.backups(p.saveInfos().first()).first().file.path
    p.play(); wait { File(tmp, "started").isFile }
    check("no new backup of a save that did not change", p.backups(p.saveInfos().first()).first().file.path == count)

    // --- installing
    val rel = Release("b42.23.0-20261223-2117-2a45b00f", java.time.LocalDateTime.now(), "aaaaaaaaaa", "42.99", "", "", emptySet())
    m.installRelease(rel)
    check("a release for another revision is refused", m.installer.job == null && "not installed" in last())
    check("the commands", Installer("linux", tmp, { _, _ -> }, {}).command(File("/i.sh"), File("/g"), "t", false) == listOf("bash", "/i.sh", "--dir", "/g", "--tag", "t") &&
        Installer("windows", tmp, { _, _ -> }, {}).command(File("i.ps1"), File("g"), null, true).takeLast(3) == listOf("-Dir", "g", "-Uninstall"))
    // what an earlier install left, removed by the project's own installer
    put("game/pzopt/Config.class", "pzopt/Config"); put("game/zombie/iso/IsoWorld.class", "pzopt/Overrides"); put("game/zombie/other/Mod.class", "someone else's")
    put("game/pzopt-installed.txt", "# files\n# revision=$revision installed=x\npzopt/Config.class abc\nzombie/iso/IsoWorld.class def\n")
    val u = model()
    check("an install is seen", u.state == "ready")
    u.uninstall(); wait { u.installer.job == null }; u.tick()
    check("removed: ours gone, another mod's class and the game left (${u.lastLines(1)[0].text})", u.state == "missing" && !File(game, "pzopt").exists() && !File(game, "zombie/iso").exists() && File(game, "zombie/other/Mod.class").isFile && File(game, "projectzomboid.jar").isFile)

    // --- releases: one zip per game version, or one zip as before
    fun release(tag: String, day: Int, vararg zips: String) = """{"tag_name":"$tag","published_at":"2026-12-${day}T10:00:00Z","body":"Built from x for game revision aaaaaaaaaa (Build 42.23.0).\n\nNotes.","assets":[""" +
        (zips.map { "pzopt-$it-classes.zip" } + "install.sh" + "pzopt-dddddddddd-classes-test.zip").joinToString(",") { """{"name":"$it"}""" } + "]}"
    val rs = m.parseReleases("[" + release("b42-1-new", 24, "bbbbbbbbbb", "aaaaaaaaaa") + "," + release("b42-1-old", 20, "aaaaaaaaaa") + "," + release("b42-1-none", 10) + """,{"tag_name":"launcher-v1.0.0","published_at":"2026-12-25T10:00:00Z","body":"Try it.","assets":[{"name":"PZ-Optimization-Launcher.exe"}]}]""")
    check("a release of the launcher is not one for a game", rs.size == 3)
    check("a release with several zips fits each of its games", rs[0].fits("aaaaaaaaaa") && rs[0].fits("bbbbbbbbbb") && !rs[0].fits("cccccccccc") && !rs[0].fits("dddddddddd") && !rs[0].fits(null))
    check("one zip, or none listed: its own game only", rs.drop(1).all { it.fits("aaaaaaaaaa") && !it.fits("bbbbbbbbbb") } && rs[0].notes == "Notes.")

    // --- the list from GitHub: 60 requests an hour, three pages
    run {
        val all = (0 until 250).map { release("b42-$it-c$it", 27 - it / 15, if (it < 200) "bbbbbbbbbb" else "aaaaaaaaaa") }
        var list = all; var asked = 0; var refuseFrom = 99
        fun pages(m: Model, again: Boolean = false) { asked = 0; m.readReleases(again) { p -> asked++
            if (p >= refuseFrom) Triple(403, """{"message":"API rate limit exceeded"}""", 12L)
            else Triple(200, list.drop((p - 1) * 100).take(100).joinToString(",", "[", "]"), null) } }
        fun fresh() = Model(game, true, File(tmp, "rel/launcher.properties")) {}
        val file = File(tmp, "rel/releases.json"); file.parentFile.deleteRecursively()
        refuseFrom = 1; fresh().let { pages(it); check("refused with nothing known: said (${it.latestState})", it.releases.isEmpty() && "60 requests" in it.latestState && "12 min" in it.latestState && !file.exists()) }
        refuseFrom = 3; fresh().let { pages(it); check("refused half way: what was read is listed, and not kept as the whole list", it.releases.size == 200 && it.latestState != "ok" && !file.exists()) }
        refuseFrom = 99; fresh().let { pages(it); check("the whole list, back to the first release", asked == 3 && it.releases.size == 250 && it.latestState == "ok" && it.releases.count { r -> r.fits("aaaaaaaaaa") } == 50) }
        list = listOf(release("b42-new-cnew", 28, "aaaaaaaaaa")) + all
        fresh().let { pages(it); check("the next start asks once and has them all", asked == 1 && it.releases.size == 251 && it.latest!!.commit == "cnew" && it.releases.last().notes == "Notes." && it.latestState == "ok") }
        refuseFrom = 1; fresh().let { pages(it); check("refused with a list known: the known one", it.releases.size == 251 && "60 requests" in it.latestState) }
        fresh().let { it.readReleases(false) { throw java.io.IOException("no network") }; check("no network: the known one", it.releases.size == 251 && it.latestState == "offline") }
        refuseFrom = 99; list = all.drop(1); fresh().let { pages(it, true); check("CHECK AGAIN reads it all: a withdrawn release is gone", asked == 3 && it.releases.size == 249) }
        file.writeText("{broken"); fresh().let { pages(it); check("a broken file is read anew", asked == 3 && it.releases.size == 249) }
    }

    if (net) {
        val n = Model(game, false, File(tmp, "net.properties")) {}.apply { testGames = emptyList(); start() }
        wait { n.latestState !in setOf("checking") }
        val r = n.releases.first { it.revision != null }
        jar(r.revision!!); n.use(null)
        check("the newest release fits a game of its revision", n.fitting === r)
        n.installRelease(r); wait { n.installer.job == null }; n.tick()
        check("installed from GitHub: ${n.lastLines(3).joinToString(" | ") { it.text }}", n.state == "ready" && n.installedRelease === r && "pzopt-agent.jar" in read("game/ProjectZomboid64.json")!!)
        n.verify(); wait { !n.verifying }
        check("its files are whole (${n.lastLines(1)[0].text})", "all match" in n.lastLines(1)[0].text)
        n.uninstall(); wait { n.installer.job == null }; n.tick()
        check("and removed again", n.state == "missing" && !File(game, "pzopt").exists() && "pzopt" !in read("game/ProjectZomboid64.json")!!)
    }

    tmp.deleteRecursively()
    println(if (failed == 0) "all passed" else "$failed failed")
    exitProcess(if (failed == 0) 0 else 1)
}
