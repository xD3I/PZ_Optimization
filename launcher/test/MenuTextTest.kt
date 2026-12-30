package pzopt.launcher

/** Detached replies from the menu worker. No game files, window or settings writes. */
fun main() {
    fun fields(vararg pairs: Pair<String, Any?>) = mutableMapOf(*pairs)
    fun result(command: String, vararg pairs: Pair<String, Any?>) = fields(*pairs).also {
        MenuText.translate(command, fields("result" to it))
    }
    fun message(text: String) = fields("message" to text).also { MenuText.translate("answer", it) }["message"] as String

    val lang = Language.tag
    Language.select("zh-CN")
    try {
        val cat = fields("kind" to "cat", "count" to "1 setting  (1 changed)", "link" to "Reset to defaults")
        val group = fields("kind" to "group", "count" to "12  (3 changed)")
        val rain = fields("kind" to "setting", "key" to "liquidRain", "label" to "Liquid rain")
        val sound = fields("kind" to "setting", "key" to "sound3dOutput", "label" to "3D sound: listening on")
        val ease = fields("label" to "ease", "current" to true)
        val both = fields("label" to "ease-in-out")
        val custom = fields("value" to "custom", "options" to listOf(ease, both))
        result("page", "rows" to listOf(cat, group, rain, sound, custom))
        check(cat["count"] == "1 项（已更改 1 项）" && cat["link"] == "Reset to defaults")
        check(group["count"] == "12 项（已更改 3 项）" && rain["key"] == "liquidRain")
        check(custom["value"] == "自定义" && ease["label"] == "标准缓动" && both["label"] == "缓入缓出")
        check(ease["current"] == true)

        // A folded group no longer sends its child rows. Group cards have no key, and
        // “full” has a different meaning for rain than for the profiler.
        result("page", "rows" to listOf(fields("kind" to "group", "count" to "12")))
        val card = result("detail", "text" to "Liquid rain: full\n3D sound: listening on: speakers")
        check(card["text"] == "动态雨水　完整效果（含表面水流）\n3D 空间音效：播放设备　扬声器")
        val leaf = result("detail", "key" to "liquidRain", "java" to "read by pzopt.Config only",
            "text" to "full (picked)\n\nNext launch: full / Default: off (default)\n\nOn the page Mods & MP")
        check(leaf["java"] == "仅由 pzopt.Config 读取")
        check(leaf["text"] == "完整效果（含表面水流）（已选）\n\n下次启动  完整效果（含表面水流）  /  默认值  关闭（默认）\n\n所在页面  模组与联机")
        check(result("detail", "key" to "test", "text" to "On: every platform (picked)")["text"] == "开启　所有平台（已选）")
        check(result("detail", "java" to "example.Config", "text" to "New wording") ==
            mapOf("java" to "example.Config", "text" to "New wording"))
        check(message("Optimizations: 1 setting back to the default.") == "“性能优化”中有 1 项设置已恢复默认值。")
        check(message("Optimizations: 0 settings back to the default.") == "“性能优化”中有 0 项设置已恢复默认值。")
        check(message("Stock game: Optimizations were already off.") == "性能优化已经关闭，无需更改。")

        val builtIn = fields("label" to "Stock game", "pick" to true)
        val personal = fields("label" to "Stock game", "pick" to true, "note" to "1 setting changed from the defaults.")
        val delete = fields("label" to "Delete \"Stock game\"", "pick" to true, "danger" to true)
        val presets = result("presets", "name" to "Stock game", "saved" to true,
            "entries" to listOf(builtIn, fields("head" to "Saved on this PC"), personal, delete))
        check(presets["name"] == "Stock game" && builtIn["label"] == "原版游戏" && personal["label"] == "Stock game")
        check(personal["note"] == "有 1 项与默认值不同。" && delete["label"] == "删除“Stock game”")
        val name = "Stock game: 1 setting changed {0} and 5 more."
        val report = message("$name: 1 setting imported, 2 more back to the build's default. Saved; the Optimizations apply on the next launch." +
            " Not a true / false value, set to the default: x=bad and 3 more. Not settings of this version, ignored: olderKey and 4 more.")
        check(report.startsWith("$name: 已导入 1 项设置，另有 2 项恢复默认值。"))
        check("x=bad，另有 3 个。" in report && report.endsWith("olderKey，另有 4 个。"))
        check(message("New preset message") == "New preset message")
    } finally {
        Language.select(lang)
    }
    println("ok    menu counts, folded groups, choices, reset and import reports, literal preset names and fallback")
}
