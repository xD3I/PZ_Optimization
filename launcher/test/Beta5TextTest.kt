package pzopt.launcher

import java.io.File
import java.nio.file.Files

/** Exercise paged release loading with synthetic responses only and a private cache directory. */
fun main() {
    val tmp = Files.createTempDirectory("launcher-beta5-text-").toFile().canonicalFile
    val home = System.setProperty("user.home", tmp.path)
    val original = Language.tag
    var passed = 0
    fun check(name: String, ok: Boolean) { check(ok) { name }; println("ok    $name"); passed++ }
    try {
        Language.select("zh-CN")
        val game = File(tmp, "game")
        val m = Model(null, true, File(tmp, "launcher.properties")) {}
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
            val file = File(tmp, "rel/releases.json")
            refuseFrom = 1; fresh().let { pages(it); check("refused with nothing known: said (${it.latestState})", it.releases.isEmpty() && "60 requests" in it.latestState && "12 min" in it.latestState && !file.exists())
                check("Chinese retry time", "12 分钟后可重试" in releaseStateLabel(it.latestState)) }
            refuseFrom = 3; fresh().let { pages(it); check("refused half way: what was read is listed, and not kept as the whole list", it.releases.size == 200 && it.latestState != "ok" && !file.exists())
                check("Chinese retry time", "12 分钟后可重试" in releaseStateLabel(it.latestState)) }
            fresh().let { m -> m.readReleases(false) { Triple(429, "", null) }
                check("429 without a time", releaseStateLabel(m.latestState).endsWith("额度已用完")) }
            fresh().let { m -> m.readReleases(false) { Triple(404, "", null) }
                check("404 status", releaseStateLabel(m.latestState) == "GitHub 返回错误代码 404") }
            refuseFrom = 99; fresh().let { pages(it); check("the whole list, back to the first release", asked == 3 && it.releases.size == 250 && it.latestState == "ok" && it.releases.count { r -> r.fits("aaaaaaaaaa") } == 50) }
            list = listOf(release("b42-new-cnew", 28, "aaaaaaaaaa")) + all
            fresh().let { pages(it); check("the next start asks once and has them all", asked == 1 && it.releases.size == 251 && it.latest!!.commit == "cnew" && it.releases.last().notes == "Notes." && it.latestState == "ok") }
            refuseFrom = 1; fresh().let { pages(it); check("refused with a list known: the known one", it.releases.size == 251 && "60 requests" in it.latestState && "版本列表可能不完整" in it.lastLines(1).last().text) }
            fresh().let { it.readReleases(false) { throw java.io.IOException("no network") }; check("no network: the known one", it.releases.size == 251 && it.latestState == "offline" && releaseStateLabel(it.latestState) == "离线") }
            refuseFrom = 99; list = all.drop(1); fresh().let { pages(it, true); check("CHECK AGAIN reads it all: a withdrawn release is gone", asked == 3 && it.releases.size == 249) }
            file.writeText("{broken"); fresh().let { pages(it); check("a broken file is read anew", asked == 3 && it.releases.size == 249) }
        }

        check("above and below", tr("↑ {0} above", 103) == "↑ 上方还有 103 项" && tr("↓ {0} below", 7) == "↓ 下方还有 7 项")
        val quota = "GitHub answers 60 requests an hour from one connection and they are used up, again in 12 min"
        check("unknown state", releaseStateLabel("network {2}") == "network {2}")
        val short = "Every optimization on, the experimental ones too; enhancements at their defaults."
        fun note(vararg settings: String): String {
            val entry = mutableMapOf<String, Any?>("label" to "All optimizations", "note" to short)
            MenuText.translate("presets", mutableMapOf("result" to mutableMapOf("entries" to listOf(entry))), settings.toSet())
            return entry["note"].toString()
        }
        check("preset before zombie sleeping", "休眠" !in note())
        check("sleep only", "休眠" in note("calmZombies") && "60 步" !in note("calmZombies"))
        check("sleep and fixed time step", "60 步" in note("calmZombies", "extraFrames"))
        val cases = listOf(
            "downloading pzopt-data.zip-classes.zip" to "正在下载 pzopt-data.zip-classes.zip",
            "release data.zip has no 404 (your game revision is a123456789)" to "版本 data.zip 中没有 404，当前游戏修订号为 a123456789。",
            "could not download data.zip from GitHub: 404" to "无法从 GitHub 下载 data.zip，错误详情为 404",
            "could not download data.zip from GitHub:" to "无法从 GitHub 下载 data.zip。",
            "Nothing was changed; run the installer again." to "未做任何更改，请重新运行安装程序。",
            "could not download data.zip from GitHub (answer none); nothing was changed, run the installer again" to "无法从 GitHub 下载 data.zip，未收到响应。未做任何更改，请重新运行安装程序。",
            "could not download data.zip from GitHub (answer , cut short); nothing was changed, run the installer again" to "从 GitHub 下载 data.zip 时连接中断。未做任何更改，请重新运行安装程序。",
            "could not download data.zip from GitHub (answer 404, cut short); nothing was changed, run the installer again" to "从 GitHub 下载 data.zip 时连接中断，响应码为 404。未做任何更改，请重新运行安装程序。",
            "could not download data.zip from GitHub (answer 404); nothing was changed, run the installer again" to "无法从 GitHub 下载 data.zip，响应码为 404。未做任何更改，请重新运行安装程序。",
            "could not list releases of data.zip (GitHub answers 60 requests an hour from one connection; the installed build is as it was)" to "无法获取 data.zip 的发布版本列表。GitHub 对同一网络连接每小时最多响应 60 次请求，已安装的版本保持不变。",
        )
        for ((raw, cn) in cases) check("installer $raw", InstallerText.display(raw) == cn)
        Language.select("en")
        check("English fallback", releaseStateLabel(quota) == quota && cases.all { InstallerText.display(it.first) == it.first })
        println("$passed beta.5 checks passed")
    } finally {
        Language.select(original)
        System.setProperty("user.home", home)
        tmp.deleteRecursively()
    }
}
