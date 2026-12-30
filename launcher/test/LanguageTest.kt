package pzopt.launcher

import java.io.File
import java.nio.file.Files
import java.util.Locale

/** No window or installed font required. MenuTest exercises the worker with an installed menu. */
fun main() {
    for (tag in listOf("zh", "zh-CN", "zh-SG", "zh-Hans", "zh-Hans-HK"))
        check(Language.isSimplified(Locale.forLanguageTag(tag))) { tag }
    for (tag in listOf("en", "zh-TW", "zh-Hant", "zh-Hant-CN", "zh-HK", "fr"))
        check(!Language.isSimplified(Locale.forLanguageTag(tag))) { tag }
    check(runCatching { Language.select("missing") }.isFailure)
    Language.select("en")
    check(tr("HOME") == "HOME" && tr("{0} ({1})", "{1}", "v") == "{1} (v)")
    Language.select("zh-CN")
    check(Language.tag == "zh-CN" && tr("HOME") == "首页")
    check(tr("{0} ({1})", "测试{1}", "v") == "测试{1}（v）")
    check(tr("New wording {0}", "中文") == "New wording 中文")
    val text = "ＧＰＵ 草地，血脚印 / {0}"
    check(text.all { Language.accepts(it.code) })
    check(listOf(0, 9, 10, 13, 127, 0xd800, 0x10000).none(Language::accepts))
    check(MenuHost.unescape(MenuHost.escape("$text\t\\\n")) == "$text\t\\\n")
    val slot = Regex("\\{[0-9]+}")
    for (file in listOf("zh-CN", "menu-zh-CN", "choices-zh-CN", "tips-zh-CN", "effects-zh-CN", "aliases-zh-CN", "releases-zh-CN", "streets-zh-CN", "traits-zh-CN")) {
        val seen = HashSet<String>()
        val stream = checkNotNull(Language::class.java.getResourceAsStream("/i18n/$file.tsv")) { file }
        stream.bufferedReader(Charsets.UTF_8).useLines { lines ->
            for (line in lines) {
                val fields = line.split('\t')
                check(fields.size == 2 && fields.all { it.isNotBlank() } && seen.add(fields[0])) { "$file: $line" }
                if (file == "zh-CN") check(slot.findAll(fields[1]).all { it.value in fields[0] }) { line }
            }
        }
        check(seen.isNotEmpty())
    }
    check(GameMap.streetLabel("Pattern St") == "帕特恩街")
    check(GameMap.streetLabel("E Maple St") == "东枫树街")
    check(GameMap.streetLabel("Dewey St") == "杜威街")
    check(GameMap.streetLabel("Custom St") == "Custom St")
    Language.select("en")
    check(GameMap.streetLabel("Pattern St") == "Pattern St")
    Language.select("zh-CN")
    val release = Release("unknown", java.time.LocalDateTime.MIN, null, null, "New release. Details.", "", emptySet())
    check(release.translatedNotes == null && release.summary == "New release.")
    val temp = Files.createTempDirectory("launcher-language").toFile()
    try {
        val folder = File(temp, "media/lua/shared/Translate")
        fun write(path: String, body: String) = File(folder, path).apply { parentFile.mkdirs(); writeText(body) }
        write("EN/UI.json", """{"example":"Example","other":"Other"}""")
        write("CN/UI.json", """{"example":"示例"}""")
        check(Words.read(temp, "UI") == mapOf("example" to "示例", "other" to "Other"))
        val w = Worktrees("windows", temp, File(temp, "state"), { emptyList() }, { _, _ -> }, {})
        check(w.slug("测试").matches(Regex("pz-[0-9a-f]{8}")) && w.slug("测试") != w.slug("独立"))
        check(w.slug("My 42.20") == "My-42.20" && w.slug("///").isEmpty())
        Language.select("en")
        check(Words.read(temp, "UI")["example"] == "Example")
    } finally { temp.deleteRecursively() }
    println("ok    locales, catalogues, input, literal placeholders, game text and folder names")
}
