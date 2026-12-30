package pzopt.launcher

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files

/** Exercise the HOME, SAVES and MODS display data without opening a window or using the player's files. */
fun main() {
    val root = File(System.getProperty("java.io.tmpdir")).canonicalFile
    val tmp = Files.createTempDirectory(root.toPath(), "launcher-display-").toFile()
    val home = System.setProperty("user.home", tmp.path)
    val lang = Language.tag
    try {
        fun put(path: String, body: String) = File(tmp, path).apply { parentFile.mkdirs(); writeText(body) }
        Language.select("zh-CN")
        val z = File(tmp, "Zomboid")
        val save = put("Zomboid/Saves/Sandbox/HOME/map_t.bin", "").parentFile
        put("Zomboid/Saves/Multiplayer/test_1234_${"0".repeat(32)}_crash/map_t.bin", "")
        val model = Model(null, true, File(tmp, "state")) {}
        val list = model.saveInfos()
        val single = list.single { it.dir == save }
        check(single.mode == "Sandbox" && single.modeLabel == "沙盒模式" && single.name == "HOME")
        check(list.single { it.mode == "Multiplayer" }.name == "test:1234（崩溃时的副本）")
        check(saveModeLabel("HOME") == "HOME" && saveModeLabel("Winter is Coming") == "凛冬将至")
        model.testBackups = File(tmp, "backups")
        val backup = put("backups/Sandbox/HOME/20260101-013000.zip", "")
        check(model.backups(single).single().file == backup)
        val lost = put("backups/Multiplayer/old_16261_${"f".repeat(32)}_crash/20260101-013000.zip", "")
        val removed = model.lostSaves().single()
        check(removed.name == "old:16261（崩溃时的副本）" && model.backups(removed).single().file == lost)
        check(removed.dir.name == lost.parentFile.name && removed.modeLabel == "多人游戏")
        check(tr("{0} changed", tr("{0} setting{1}", 3, "s")) == "已改动 3 项设置")
        check(tr("Build {0} · ", "?") == "版本 ? · ")
        val preview = model.reportTemplate(true, false, preview = true)
        val copied = model.reportTemplate(true, false)
        check(preview.startsWith("**实际情况**\n**预期结果**") && "是，仍能复现" in preview && "尚未测试" in preview)
        check("**已启用的模组**　无" in preview && "未安装" in preview && "个线程" in preview)
        check(copied.startsWith("**What happens:** \n**What I expected:** \n**Steps:** 1. \n"))
        check("**Only PZ Optimization enabled:** yes, still happens" in copied && "**Single player:** not tested" in copied)
        check("**Mods:** none" in copied && "threads)" in copied && tmp.path !in copied)
        val mods = put("Zomboid/mods/default.txt", (1..13).joinToString("\n") { "mod = HOME{0}-$it," })
        check("HOME{0}-12，另有 1 个" in model.reportTemplate(false, true, preview = true))
        check("HOME{0}-12 +1 more" in model.reportTemplate(false, true))
        mods.delete()

        val map = "media/maps/Muldraugh, KY"
        val header = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
        header.putInt(0x424D4749).putInt(2).putInt(256).putInt(0).putInt(0).putInt(0)
        put("$map/worldmap.xml.bin", "").writeBytes(header.array())
        put("$map/regions.lua", """{ name = "WestPoint", type = "Region", x = 0, y = 0, width = 10, height = 10, }""")
        put("media/lua/shared/Translate/CN/MapLabel.json", """{"MapLabel_WestPoint":"西点镇"}""")
        fun town() = checkNotNull(GameMap.read(tmp, 1f, 1f)).where(1f, 1f)
        check(town() == "西点镇")

        val dir = "Zomboid/mods/Example"
        val cn = "media/lua/shared/Translate/CN"
        put("$dir/42/mod.info", "name=Sample Cars\nid=VehiclePack\ndescription=Original\nrequire=Lib")
        put("$dir/42.99/mod.info", "id=Future")
        put("$dir/42.99/$cn/Mod.json", """{"name":"不应出现"}""")
        put("$dir/common/$cn/Mod.json", """{"name":"通用名称","description":"小车<LINE>介绍"}""")
        val text = put("$dir/42/$cn/Mod.json", "\uFEFF" + """{"name":"汽车\u5305","description":"","id":"Ignored"}""")
        val w = Worktrees("windows", z, File(tmp, "state"), { emptyList() }, { _, _ -> }, {})
        fun mod() = w.scanMods(Source("Main game", tmp, z, null, "42.20")).single()
        val m = mod()
        check(m.name == "汽车包" && m.about == "小车 介绍" && m.id == "VehiclePack" && m.requires == listOf("Lib"))
        for (q in listOf("汽车", "sample cars", "汽车 cars", "VehiclePack")) check(model.mods.search(listOf(m), q).single() === m)
        text.writeText("{")
        check(mod().name == "通用名称")
        put("$dir/42/$cn/Mod_CN.txt", """Mod_CN = { name = "旧版名称", }""")
        check(mod().name == "旧版名称")
        Language.select("en")
        check(model.reportTemplate(true, false, preview = true) == copied)
        check(saveDisplayName(removed.dir) == "old:16261 (crash copy)")
        check(mod().name == "Sample Cars" && mod().about == "Original" && town() == "West Point")
        check(single.modeLabel == "Sandbox" && saveModeLabel("Winter is Coming") == "Winter is Coming")
    } finally {
        Language.select(lang)
        System.setProperty("user.home", home)
        check(tmp.canonicalFile.parentFile == root && tmp.name.startsWith("launcher-display-"))
        tmp.deleteRecursively()
    }
    println("ok    save modes and paths, crash copies, map towns, mod metadata, mixed search and English fallback")
}
