package pzopt.launcher

import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** What the launcher shows: a section each for playing, saves, mods, worktrees, versions, its settings and help. */
class Screen(gfx: Gfx, text: Text, input: Input, private val model: Model) {
    private val saves = SavePages(this, model)
    private val mods = ModPages(this, model)
    private val trees = WorktreePages(this, model)
    private val versions = VersionPages(this, model)
    private val help = HelpPages(this, model)

    val play = Page("Play", { "no game folder" }) { playRows() }
    val bar = Bar(gfx, text, input, listOf(play, saves.root, mods.root, trees.root, versions.root,
        Page("Settings") { settingRows() }, help.root))
    val fonts get() = bar.fonts

    init {
        bar.status = {
            listOf(model.worktree?.name?.uppercase() ?: "MAIN GAME", "BUILD ${model.build ?: "?"}", when {
                model.inUseRunning() -> "RUNNING"
                else -> when (model.state) { "ready" -> "READY"; "stale" -> "UPDATE"; "nogame" -> "NOT FOUND"; else -> "STOCK GAME" }
            })
        }
        bar.news = {
            val busy = model.installer.job?.let { "$it: ${model.installer.line}" }
            if (busy != null) busy to false else model.lastLine()?.let { it.text to (it.tone == Tone.BAD) } ?: ("" to false)
        }
    }

    fun draw(w: Float, h: Float, time: Float, dt: Float) {
        model.tick()
        bar.frame(w, h, time, dt)
    }

    // --- PLAY --------------------------------------------------------------------------------------------------

    private fun playRows(): List<Row> {
        val out = ArrayList<Row>()
        val w = model.worktree
        val zip = model.zipping != null && model.zipPurpose == "backup"
        out += Row("play", "Play", desc = {
            val at = "${w?.name ?: "main game"}, build ${model.build ?: "?"}"
            when {
                model.state == "nogame" -> "no project zomboid here: choose its folder in versions"
                model.inUseRunning() -> "$at is running"
                model.starting -> "starting $at"
                zip -> "backing up the last save first"
                model.state == "stale" -> "$at. pz optimization is for another one: update it"
                model.state == "missing" -> "$at, the stock game"
                model.state == "other" -> "$at. pz optimization is for build 42"
                else -> at + (model.installedCommit?.let { ", pz optimization ${it.take(8)}" } ?: "")
            } + if (w != null && model.state != "nogame" && !model.inUseRunning()) ", " + model.worktrees.protection(w, model.steam) else ""
        }, loud = model.state == "stale" || model.starting, enter = model::play, off = model.state == "nogame",
            progress = if (zip) ({ model.zipDone.toFloat() / maxOf(1L, model.zipTotal) }) else null)
        val fit = model.fitting
        if (model.installer.job != null) out += Row("installing", "Installing", desc = { model.installer.line.ifEmpty { model.installer.job ?: "" } }, loud = true, off = true)
        else if (fit != null && model.state in setOf("missing", "stale", "ready") && fit !== model.installedRelease && (model.installedRelease != null || model.state != "ready"))
            out += Row("update", if (model.manifest == null) "Install PZ Optimization" else "Update PZ Optimization",
                desc = { "the release of ${day(fit.published)}: ${plain(fit.summary)}" }, value = { fit.commit.uppercase() }, enter = { model.installRelease(fit) })
        out += Row("game", "Game", desc = { "the main game or a worktree with its own version, mods and saves" },
            value = { (w?.name ?: "Main game").uppercase() }, page = { gamePage() })
        out += Row("start", "Start", desc = {
            when {
                w?.workshopShared == false && model.steam -> "with friends and on servers without workshop mods"
                w != null && model.steam -> "playtime, friends and servers"
                w != null -> "single player and servers that do not need steam"
                model.steam -> "overlay, playtime, friends and the workshop's mods"
                else -> "without steam, so without the workshop's mods"
            }
        }, choice = { Choice(listOf("STEAM", "DIRECT"), if (model.steam) 0 else 1) { model.steam = it == 0 } })
        val pzopt = model.state == "ready" || model.state == "stale"
        out += Row("preset", "Preset", desc = { if (pzopt) model.preset()?.tip ?: "your own mix, made in the game's PZ OPTIMIZATION screen" else "pz optimization is not in this game" },
            value = { if (pzopt) (model.preset()?.name ?: "Your own").uppercase() else "" }, page = { presetPage() }, off = !pzopt)
        out += Row("overlay", "Performance overlay", desc = { "frame rate and frame times from the start of the game, f9 switches it" },
            choice = { onOff(model.overlay) { model.overlay = it } }, off = !pzopt)
        return out
    }

    private fun gamePage() = Page("Game", start = model.worktree?.dir?.path ?: "main") {
        model.envInfos().map { e ->
            val w = e.worktree
            Row(w?.dir?.path ?: "main", e.name, desc = { trees.about(e) }, value = { if (w?.dir == model.worktree?.dir) "IN USE" else e.build ?: "" },
                off = e.game == null, enter = { if (w?.dir != model.worktree?.dir) model.use(w); bar.back() })
        }
    }

    private fun presetPage() = Page("Preset", start = model.preset()?.let { "p${it.name}" }) {
        val now = model.preset()
        model.presets().map { p ->
            Row("p${p.name}", p.name, desc = { p.tip + if (p.saved) ", saved in the game" else "" }, value = { if (p === now) "IN USE" else if (p.saved) "YOURS" else "" },
                enter = { model.applyPreset(p); bar.back() })
        }
    }

    // --- SETTINGS ----------------------------------------------------------------------------------------------

    private fun settingRows(): List<Row> {
        val keep = (listOf(1, 3, 5, 10, 20) + model.keepBackups).distinct().sorted()
        val root = model.worktrees.root(model.mainGame)
        return listOf(
            Row("first", "Back up before playing", desc = { "the save you played last, when it changed since its last backup" }, choice = { onOff(model.backUpFirst) { model.backUpFirst = it } }),
            Row("keep", "Backups to keep", desc = { "of each save. older ones go when a new one is made" },
                choice = { Choice(keep.map { "$it" }, keep.indexOf(model.keepBackups)) { model.keepBackups = keep[it] } }),
            Row("where", "Backup folder", desc = { Model.home(model.backupRoot) }, value = { model.backupTotals().let { (n, b) -> if (n == 0) "EMPTY" else "$n, ${Model.mb(b)}" } }, enter = model::chooseBackupFolder),
            Row("trees", "Worktree folder", desc = { Model.home(root) + ". worktrees made before stay where they are" }, value = { "${Model.mb(model.worktrees.freeSpace(root))} FREE" }, enter = model::chooseWorktreeRoot),
            Row("close", "Close when the game starts", desc = { "the launcher is not needed while you play" }, choice = { onOff(model.closeOnStart) { model.closeOnStart = it } }),
            Row("updates", "Check for updates", desc = { "asks github for new releases when this opens" }, choice = { onOff(model.checkUpdates) { model.checkUpdates = it } }),
        )
    }

    // --- shared ------------------------------------------------------------------------------------------------

    fun onOff(on: Boolean, set: (Boolean) -> Unit) = Choice(listOf("OFF", "ON"), if (on) 1 else 0) { set(it == 1) }

    /** A page of [mods] or [saves], from a worktree's page: the game in use changes to it first. */
    fun modsOf(w: Worktree?) { if (w?.dir != model.worktree?.dir) model.use(w); bar.go("Mods") }

    fun modsOf(list: SaveSource): Page = mods.page(list)

    fun day(t: LocalDateTime): String {
        val d = t.toLocalDate()
        val today = LocalDate.now()
        return when {
            d == today -> "today " + t.format(DateTimeFormatter.ofPattern("HH:mm"))
            d == today.minusDays(1) -> "yesterday " + t.format(DateTimeFormatter.ofPattern("HH:mm"))
            d.year == today.year -> t.format(DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH))
            else -> t.format(DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH))
        }
    }

    fun day(ms: Long): String = if (ms <= 0) "never" else day(LocalDateTime.ofInstant(Instant.ofEpochMilli(ms), ZoneId.systemDefault()))

    fun count(n: Int, what: String) = if (n == 0) "no ${what}s" else "$n $what${if (n == 1) "" else "s"}"

    /** GitHub's Markdown as plain text. */
    fun plain(s: String) = s.replace(Regex("\\[([^\\]]+)]\\([^)]+\\)"), "$1").replace("**", "").replace("`", "")
}

/** A save's own list of mods, or (null) the one for new games. */
class SaveSource(val save: Model.SaveInfo?)

/** SAVES: every save with its backups. */
class SavePages(private val s: Screen, private val model: Model) {
    val root = Page("Saves", { "no save in ${Model.home(File(model.zomboidDir, "Saves"))} yet" }) {
        val known = model.saveInfos()
        (known + model.lostSaves()).map { sv ->
            val lost = sv.lastPlayed == 0L
            val busy = model.zipping?.path == sv.dir.path
            Row(sv.dir.path, sv.name, pictured = true, picture = sv.thumb,
                desc = {
                    val b = model.backups(sv)
                    if (busy) if (model.zipPurpose == "restore") "putting the backup in its place" else "copying"
                    else if (lost) "${sv.mode.lowercase()}. the save is gone, ${s.count(b.size, "backup")} left: open it to bring it back"
                    else listOf(sv.mode.lowercase(), s.count(sv.mods, "mod"), if (b.isEmpty()) "no backup" else "last backup ${s.day(b[0].time)}").joinToString(", ")
                },
                value = { if (lost) "GONE" else s.day(sv.lastPlayed).uppercase() },
                loud = busy, progress = if (busy) ({ model.zipDone.toFloat() / maxOf(1L, model.zipTotal) }) else null,
                page = { save(sv, lost) })
        }
    }

    private fun save(first: Model.SaveInfo, gone: Boolean): Page = Page(first.name) {
        val sv = model.saveInfos().firstOrNull { it.dir.path == first.dir.path } ?: first
        val there = sv.dir.isDirectory
        val busy = model.zipping?.path == sv.dir.path
        val out = ArrayList<Row>()
        if (there) {
            out += Row("backup", "Back up now", desc = {
                if (busy) "copying ${Model.mb(model.zipDone)} of ${Model.mb(model.zipTotal)}"
                else if (model.gameRunning()) "a game is running: not while you are in this save" else "a zip in the backup folder. the save is only read"
            }, value = { model.folderSize(sv.dir)?.let { Model.mb(it) } ?: "" }, loud = busy || model.gameRunning(),
                progress = if (busy) ({ model.zipDone.toFloat() / maxOf(1L, model.zipTotal) }) else null, enter = { model.backUp(sv) })
            if (sv.mode != "Multiplayer") out += Row("mods", "Mods of this save", desc = { "its own list. taking a mod away can cost what it added" }, value = { "${sv.mods} ON" }, page = { s.modsOf(SaveSource(sv)) })
            out += Row("show", "Show its folder", desc = { Model.home(sv.dir) }, enter = { model.reveal(sv.dir) })
        }
        for (b in model.backups(sv)) out += Row(b.file.path, "Backup of ${s.day(b.time)}", desc = { "open it to put it back, show or delete it" }, value = { Model.mb(b.size) }, page = { backup(sv, b) })
        out
    }

    private fun backup(sv: Model.SaveInfo, b: Model.Backup) = Page("Backup of ${s.day(b.time)}") {
        val there = sv.dir.isDirectory
        listOf(
            Row("restore", "Put it back", desc = { if (there) "the save as it is now becomes a backup first, so you can undo this" else "the save comes back as it was then" },
                warn = if (there) "press enter or click again to replace the save as it is now" else null, enter = { model.restore(sv, b); s.bar.back(2) }),
            Row("show", "Show the file", desc = { Model.home(b.file) }, value = { Model.mb(b.size) }, enter = { model.reveal(b.file) }),
            Row("delete", "Delete", desc = { "this backup only, the save is not touched" }, warn = "press enter or click again to delete this backup for good",
                enter = { model.deleteBackup(b); s.bar.back() }),
        )
    }
}

/** VERSIONS: PZ Optimization's releases for the game in use, and which game folder that is. */
class VersionPages(private val s: Screen, private val model: Model) {
    val root = Page("Versions") {
        val out = ArrayList<Row>()
        val inst = model.installedRelease
        val fit = model.fitting
        val job = model.installer.job
        out += Row("installed", when { model.state == "nogame" -> "No game"; model.otherGame -> "Build 41"; model.manifest == null -> "Not installed"; else -> "Installed" }, desc = {
            when {
                job != null -> model.installer.line.ifEmpty { job }
                model.state == "nogame" -> "choose the folder project zomboid is in"
                model.otherGame -> "pz optimization is for build 42: build ${model.build} plays without it"
                model.manifest == null -> "this game is the stock game. pick a release to install it"
                model.state == "stale" -> "made for another revision of the game, so it stays off" + (fit?.let { ": install ${it.commit}" } ?: ". no release fits this game yet")
                inst != null && inst === fit -> "the newest release for this game, of ${s.day(inst.published)}"
                inst != null -> "the release of ${s.day(inst.published)}" + (fit?.let { ". ${it.commit} is newer" } ?: "")
                else -> "a build of your own"
            }
        }, value = { model.installedCommit?.take(8)?.uppercase() ?: "" }, loud = job != null || model.state == "stale", page = { installed() })
        out += Row("folder", "Game folder", desc = { model.gameDir?.let { Model.home(it) } ?: "not found" }, value = { model.build ?: "" }, page = { folders() })
        when {
            model.latestState == "checking" -> out += Row("wait", "Releases", desc = { "asking github" }, off = true)
            model.releases.isEmpty() -> out += Row("wait", "Releases", desc = { "not read from github (${model.latestState}). enter asks again" }, enter = model::refreshReleases)
        }
        for (r in model.releases) {
            val fits = r.revision != null && r.revision == model.revision
            out += Row(r.tag, s.day(r.published).replaceFirstChar { it.uppercase() }, desc = { if (fits) s.plain(r.summary) else "for ${r.build ?: r.revision ?: "another game"}. this game is ${model.build ?: "?"} (${model.revision ?: "?"})" },
                value = { if (r === inst) "INSTALLED" else if (r === fit) "NEWEST FOR THIS GAME" else r.build ?: r.revision ?: "" }, page = { release(r) })
        }
        out
    }

    private fun installed(): Page = Page("Installed", body = {
        val m = model.manifest
        listOf(Line("GAME", true), Line("build ${model.build ?: "?"}, revision ${model.revision ?: "?"}"), Line(model.gameDir?.let { Model.home(it) } ?: "not found")) +
            if (m == null) emptyList() else listOf(Line("PZ OPTIMIZATION", true), Line("${model.installedCommit ?: "?"}, for revision ${model.installedRevision ?: "?"}, ${"%,d".format(m.files.size)} files"))
    }) {
        val out = ArrayList<Row>()
        val fit = model.fitting
        if (fit != null && fit !== model.installedRelease) out += Row("update", if (model.manifest == null) "Install" else "Update", desc = { "to ${fit.commit}, the newest for this game: ${s.plain(fit.summary)}" }, enter = { model.installRelease(fit); s.bar.back() })
        if (model.manifest != null) {
            out += Row("verify", "Check its files", desc = { if (model.verifying) "${model.verifyDone} of ${model.verifyTotal}" else "compares each file with the list of what was installed" }, loud = model.verifying,
                progress = if (model.verifying) ({ model.verifyDone.toFloat() / maxOf(1, model.verifyTotal) }) else null, enter = model::verify)
            model.steamOptionMac()?.let { l -> out += Row("mac", "Copy the Steam launch option", desc = { "for steam > properties > launch options: it needs this line" }, enter = { model.clipboard(l); model.log("launch option copied: paste it in Steam", Tone.GOOD) }) }
            out += Row("remove", "Remove PZ Optimization", desc = { "the stock game again. your settings and saves stay" },
                warn = "press enter or click again to remove it from ${model.worktree?.name ?: "the main game"}", enter = { model.uninstall(); s.bar.back() })
        }
        out += Row("again", "Look for releases", desc = { if (model.latestState == "ok") "${model.releases.size} on github" else model.latestState }, enter = model::refreshReleases)
        out
    }

    private fun release(r: Release): Page = Page(r.commit, body = {
        listOf(Line("WHAT IS NEW", true)) + r.notes.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("|") }.map { l -> s.plain(l.trimStart('#', ' ')).let { Line(if (l.startsWith("#")) it.uppercase() else it, l.startsWith("#")) } }
    }) {
        val fits = r.revision != null && r.revision == model.revision
        val here = r === model.installedRelease
        listOf(
            Row("install", if (here) "Install it again" else "Install", desc = {
                if (!fits) "made for ${r.build ?: r.revision ?: "another game"}, this game is ${model.build ?: "?"}: it would stay off"
                else (if (model.manifest == null || here) "into " else "in the place of the installed one, into ") + (model.worktree?.name ?: "the main game") + ", ${Model.mb(r.zipSize)} to download"
            }, value = { if (here) "INSTALLED" else "" }, off = !fits, enter = { model.installRelease(r); s.bar.back() }),
            Row("github", "Read it on GitHub", desc = { r.tag }, enter = { model.openUrl(r.url) }),
        )
    }

    private fun folders(): Page = Page("Game folder", start = model.gameDir?.path) {
        model.gameInstalls().map { i ->
            val label = if (i.dir == model.worktree?.game) model.worktree!!.name else if (i.steam) "Steam" else i.dir.name
            Row(i.dir.path, label, desc = { Model.home(i.dir) }, value = { if (i.dir == model.gameDir) "IN USE" else i.build ?: "" }, enter = { model.selectGame(i.dir); s.bar.back() })
        } + Row("choose", "Choose another folder", desc = { "any folder with project zomboid in it" }, enter = model::chooseFolder)
    }
}

/** HELP: reporting a problem with the files it needs, the links, what the launcher did. */
class HelpPages(private val s: Screen, private val model: Model) {
    val root = Page("Help") {
        listOf(
            Row("report", "Report a problem", desc = { "two things to try, the files to attach, the text to send" }, page = { report() }),
            Row("discord", "Discord", desc = { "questions, help and every new release" }, enter = { model.openUrl(Model.DISCORD) }),
            Row("github", "GitHub", desc = { "the source, the releases, the known problems" }, enter = { model.openUrl(Model.REPO) }),
            Row("workshop", "Steam Workshop", desc = { "what it does, with comparisons" }, enter = { model.openUrl(Model.WORKSHOP) }),
            Row("log", "What the launcher did", desc = { "since it was opened" }, page = { log() }),
        )
    }

    private fun log() = Page("Log", { "nothing yet" }) {
        model.lastLines(200).reversed().mapIndexed { i, l -> Row("l$i", l.text, desc = { l.text }, value = { l.time }) }
    }

    private var onlyMod = false
    private var alone = false
    private var save: String? = null

    private fun report(): Page = Page("Report", body = { listOf(Line("WHAT THE COPY SAYS", true)) + model.reportTemplate(onlyMod, alone).lines().map { Line(it.replace("**", "")) } }) {
        val sv = model.saveInfos().let { l -> l.firstOrNull { it.dir.path == save } ?: l.firstOrNull() }
        fun tried(v: Boolean, set: (Boolean) -> Unit) = Choice(listOf("NOT TRIED", "STILL HAPPENS"), if (v) 1 else 0) { set(it == 1) }
        fun file(id: String, name: String, f: File, what: String) = Row(id, name, desc = { what }, value = { if (f.isFile) Model.mb(f.length()) else "NOT THERE" }, enter = { model.reveal(f) })
        listOfNotNull(
            Row("only", "Try it without other mods", desc = { "only pz optimization on, the game started again" }, choice = { tried(onlyMod) { onlyMod = it } }),
            Row("alone", "Try it in single player", desc = { "a server brings its own mods and settings" }, choice = { tried(alone) { alone = it } }),
            file("options", "Attach your settings", model.settingsFile, "options.ini, shown in its folder"),
            file("mods", "Attach your list of mods", model.modsFile, "default.txt, shown in its folder"),
            file("console", "Attach the game's log", model.consoleFile, "console.txt, the last game's: before you play again"),
            sv?.let {
                val busy = model.zipping?.path == it.dir.path
                Row("save", "Attach a save", desc = { if (busy) "copying" else "${it.name}, zipped and shown. discord takes 10 MB, github 25 MB" }, value = { it.name.uppercase() }, loud = busy,
                    progress = if (busy) ({ model.zipDone.toFloat() / maxOf(1L, model.zipTotal) }) else null, page = { pick() })
            },
            Row("copy", "Copy the text", desc = { "versions, mods and system filled in. no names, no paths" }, enter = {
                model.clipboard(model.reportTemplate(onlyMod, alone)); model.log("the report's text is copied: paste it and fill in what happens", Tone.GOOD) }),
            Row("form", "Open GitHub's form", desc = { "versions, system and mods filled in" }, enter = { model.report("bug") }),
            Row("discord", "Open Discord", desc = { "paste the text there and drop the files in" }, enter = { model.openUrl(Model.DISCORD) }),
        )
    }

    private fun pick(): Page = Page("Save", { "no save yet" }, start = save) {
        model.saveInfos().map { sv ->
            Row(sv.dir.path, sv.name, pictured = true, picture = sv.thumb, desc = { "zips it for the report, the save is only read" }, value = { model.folderSize(sv.dir)?.let { Model.mb(it) } ?: "" },
                enter = { save = sv.dir.path; model.zipSave(sv.dir); s.bar.back() })
        }
    }
}
