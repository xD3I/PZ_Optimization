package pzopt.launcher

import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/** What a list of saves shows of each beside its name: who is played in it, and the date there. Read on a worker, only for the rows in view. */
class SaveCards(private val model: Model) {
    /** [who] = name, job, time survived, kills, or why there is none; [name] and [lived] (days, or hours) for narrow lists, empty when not known. */
    class Card(val who: String, val date: String?, val name: String = "", val lived: String = "")

    private val cards = ConcurrentHashMap<String, Card>()
    private val asked = HashSet<String>()
    private val reader = Executors.newSingleThreadExecutor { Thread(it, "saves").apply { isDaemon = true } }
    private val reading = AtomicInteger()
    val busy get() = reading.get() > 0

    /** Null until it is read. [game]: whose words name the job. */
    fun of(i: Model.SaveInfo, game: File?): Card? {
        val key = "${i.dir.path}|${i.lastPlayed}|${game?.path}|${File(i.dir, "mods.txt").lastModified()}"
        if (asked.add(key)) {
            reading.incrementAndGet()
            reader.execute { try { cards[key] = read(i, game) } finally { reading.decrementAndGet(); model.wake() } }
        }
        return cards[key]
    }

    private fun read(i: Model.SaveInfo, game: File?): Card {
        val date = SaveFile.clock(i.dir)?.let(HomePage::date)
        if (i.mode == "Multiplayer") return Card(tr("The server keeps this character."), date)
        val c = try { if (File(i.dir, "players.db").exists()) SaveFile.character(i.dir) else null } catch (e: Exception) { return Card(tr("The character of this save cannot be read."), date) }
            ?: return Card(tr("No character yet."), date)
        val name = c.name + if (c.dead) tr(" (dead)") else ""
        if (c.unread != null) return Card(name, date, name)
        val job = if (game == null) "" else runCatching { HomePage.job(c, game, model, i.dir) }.getOrDefault("")
        return Card("$name · ${HomePage.story(job, c)}", date, name, HomePage.lived(c.hours).split(' ').take(2).joinToString(" "))
    }
}
