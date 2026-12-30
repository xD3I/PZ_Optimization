package pzopt.launcher

fun main() {
    val original = Language.tag
    try {
        Language.select("zh-CN")
        check(tr("COPY LAUNCH OPTION") == "复制启动选项")
        check(tr("USE FOR NEW GAMES") == "用于新游戏")
        check(tr("ANDROID PHONE") == "安卓手机")
        check(tr("the {0} mods of {1} are on for new games", 3, "存档{0}").contains("存档{0}"))
        Language.select("en")
        check(tr("SHOW FILE") == "SHOW FILE")
    } finally { Language.select(original) }
}
