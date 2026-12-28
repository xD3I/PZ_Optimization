package pzopt.launcher

import java.io.File
import java.nio.file.Files
import java.util.Properties

/** Exercise beta.4 display paths without a game, Steam, a shortcut or an image build. */
fun main() {
    val tmp = Files.createTempDirectory("launcher-beta4-text-").toFile().canonicalFile
    val home = System.setProperty("user.home", tmp.path)
    val old = Language.tag
    try {
        val model = Model(null, true, File(tmp, "state")) {}
        model.worktrees.readOnly = true
        val absent = File(tmp, "副本{0}")
        val tree = Worktree(absent, Properties())
        fun shortcuts() = Shortcuts(model.worktrees, "windows", tmp, null, "beta.4", { emptyList() }, { _, _ -> }, {})
        val native = model.worktrees.native
        val clock = SaveFile.Clock(1993, 7, 9, 9, 3)
        val person = SaveFile.Character("测试", 0f, 0f, 0f, false, 253).apply { hours = 49.0; kills = 1 }
        Language.select("zh-CN")
        check(HomePage.lived(49.0) == "2 天 1 小时")
        check(HomePage.date(clock) == "1993年7月9日 09:03")
        check(HomePage.story("护士", person) == "护士 · 已生存 2 天 1 小时 · 已击杀 1 只僵尸")
        check(model.playAndWait(absent)!!.endsWith("副本{0} 中已没有游戏副本，可删除该快捷方式。"))
        check(shortcuts().problem == "请使用打包好的独立启动器创建快捷方式")
        check(shortcuts().state(tree).noSteam == "找不到 Steam")
        check(native.changes(mapOf("game" to "old"), mapOf("game" to "new")) == listOf("游戏已更新"))
        check(native.changes(emptyMap(), mapOf("mod.示例{0}" to "new")) == listOf("新增 Java 模组 示例{0}"))
        check(native.why(137, listOf("[2/8] Performing analysis")) == "内存不足，请关闭其他程序后重试（详见 build.log）")
        check(native.why(1, listOf("java.io.IOException: No space left on device")) == "磁盘空间已满（详见 build.log）")
        check(native.why(1, listOf("Error: Unsupported features", "  at x", "bye")).startsWith("Error: Unsupported features"))
        Language.select("en")
        check(HomePage.lived(49.0) == "2 days 1 hour")
        check(HomePage.story("Nurse", person) == "Nurse · 2 days 1 hour survived · 1 zombie killed")
        check(model.playAndWait(absent)!!.endsWith("副本{0} any more. This shortcut can be deleted."))
        check(shortcuts().problem == "only the packed launcher can make them")
        check(shortcuts().state(tree).noSteam == "Steam was not found")
        check(native.changes(mapOf("game" to "old"), mapOf("game" to "new")) == listOf("the game was updated"))
        check(native.why(1, listOf("No space left on device")) == "the disk is full (all of it is in build.log)")
        check(!absent.exists())
        println("ok    beta.4 save cards, shortcuts, native image diagnostics and English fallback")
    } finally {
        Language.select(old)
        System.setProperty("user.home", home)
        tmp.deleteRecursively()
    }
}
