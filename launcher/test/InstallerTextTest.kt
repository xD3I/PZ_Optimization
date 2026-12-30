package pzopt.launcher

/** Replay lines emitted by the packaged scripts. This test never runs an installer. */
fun main() {
    val lang = Language.tag
    val path = """D:\游戏\Project Zomboid {1}"""
    val zip = "pzopt-0123456789-classes.zip"
    val release = "b42-20261224-0000-4711a1d5"
    val cases = listOf(
        "downloading $zip from release $release" to "正在从版本 $release 下载 $zip",
        "error: no projectzomboid.jar in $path" to "出错了，在 $path 中找不到 projectzomboid.jar",
        "could not read the game revision from $path" to "无法从 $path 读取游戏修订号",
        "replacing the installed build (for game revision unknown; this game is 42)" to
            "正在替换已安装的版本。旧版适用的游戏修订号未知，当前为 42。",
        "the install stopped at $path (31 of 400 files written): Access denied {0}" to
            "安装在写入 $path 时中断，已写入 31/400 个文件。错误详情为 Access denied {0}",
        "removed 75 files; projectzomboid.jar was never modified" to "已移除 75 个文件，projectzomboid.jar 保持原样",
        "gh release download failed" to "使用 GitHub CLI 下载发布包失败",
        "installing from folder /opt/Project Zomboid" to "正在从文件夹 /opt/Project Zomboid 安装",
    )
    try {
        Language.select("zh-CN")
        for ((raw, expected) in cases) check(InstallerText.display(raw) == expected) { raw }
        for (raw in listOf("", "HOME", "error: HTTP 503", "warning: gh release download failed",
                "gh release download failed (timeout)", "no projectzomboidXjar in $path",
                "\"$path\\pzopt-launch.cmd\" %command%", "JAVA_TOOL_OPTIONS=\"-javaagent:'abc'\" %command%"))
            check(InstallerText.display(raw) == raw) { raw }
        Language.select("en")
        for ((raw, _) in cases) check(InstallerText.display(raw) == raw) { raw }
    } finally {
        Language.select(lang)
    }
    println("ok    installer progress and errors, literal paths, external diagnostics and English fallback")
}
