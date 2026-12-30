package pzopt.launcher

import java.io.File
import java.nio.file.Files

fun main() {
    val home = Files.createTempDirectory("launcher-trait-names").toFile()
    try {
        val z = File(home, "Zomboid")
        val wts = Worktrees("windows", z, File(home, "settings"), { listOf(home) }, { _, _ -> }, {})
        val src = Source("test", File(home, "game"), z, null, "42.23")
        val steam = "steamapps/workshop/content/108600"
        fun put(path: String, text: String) = File(home, path).apply { parentFile.mkdirs(); writeText(text) }
        val mod = "$steam/20/mods/Example"
        val translation = "Zomboid/mods/Translation"
        val text = "media/lua/shared/Translate/CN"
        val defs = "media/scripts/generated/characters"
        val prefs = listOf("lifestyle:beachno", "lifestyle:world")
        val ids = prefs + listOf("Other:world", "example:custom", "base:custom", "other:unknown")
        val active = listOf("20/ExampleMod", "Translation")
        val job = "Example:chef"
        fun resolve(list: List<String>) = TraitNames.names(wts, src, list, job, ids)
        put("$mod/42/mod.info", "id=ExampleMod")
        put("$mod/common/$defs/example.txt", """
            character_trait_definition Lifestyle:beachno { UIName = UI_trait_beachno, }
            character_trait_definition Lifestyle:world { UIName = UI_trait_world, }
            character_trait_definition Example:custom { UIName = UI_trait_custom, }
            character_trait_definition base:custom { UIName = UI_trait_custom2, }
            /* character_trait_definition Other:world { UIName = UI_trait_world, } */
            character_profession_definition Example:chef { UIName = UI_prof_Chef, }
        """.trimIndent())
        put("$mod/common/$text/UI_CN.txt", """UI_trait_custom = "共用译文",""")
        put("$mod/42/$text/UI.json", """{"UI_trait_custom":"版本译文","UI_prof_Chef":"厨师"}""")
        put("$translation/42.20/mod.info", "id=Translation")
        put("$translation/42.20/$text/UI.json", """{"UI_trait_world":"偏爱世界音乐","UI_trait_custom2":"\u4f5c\u5bb6","UI_trait_beachno":"Beachno"}""")
        put("$translation/42.24/mod.info", "id=Translation")
        put("$translation/42.24/$text/UI.json", """{"UI_trait_world":"未来版本"}""")
        Language.select("en")
        check(resolve(active).isEmpty())
        Language.select("zh-CN")
        val fallback = mapOf("lifestyle:beachno" to "不喜欢海滩音乐", "lifestyle:world" to "喜欢世界音乐")
        check(Language.catalogue("traits-zh-CN").size == 40)
        check(resolve(emptyList()) == fallback)
        check(resolve(listOf("Translation")) == fallback)
        val withMod = fallback + mapOf("example:custom" to "版本译文", job to "厨师")
        check(resolve(listOf("ExampleMod")) == withMod)
        val translated = withMod + mapOf("lifestyle:world" to "偏爱世界音乐", "base:custom" to "作家")
        check(resolve(active) == translated)
        put("Zomboid/Workshop/Local/Contents/mods/Translation/42/mod.info", "id=Translation")
        put("Zomboid/Workshop/Local/Contents/mods/Translation/42/$text/UI.json", """{"UI_trait_world":"本地译文"}""")
        check(resolve(active) == withMod + ("lifestyle:world" to "本地译文"))
        println("ok    trait and job labels, scoped IDs, active translations, version selection, fallback and English")
    } finally {
        home.deleteRecursively()
    }
}
