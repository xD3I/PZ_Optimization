package pzopt.launcher

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit

/**
 * HOME's reader of a save, against one written here in the game's order (python3's sqlite3 makes the database), damaged files, and the
 * game's own map (argument: the game folder). PZ_SAVES=<folder of saves>: prints what is read from each (read only), to compare.
 */
fun main(args: Array<String>) {
    var failed = 0
    fun check(what: String, ok: Boolean) { println((if (ok) "ok    " else "FAIL  ") + what); if (!ok) failed++ }

    System.getenv("PZ_SAVES")?.let { root ->
        for (d in File(root).listFiles()!!.filter { it.isDirectory }.flatMap { it.listFiles()!!.toList() }.filter { File(it, "players.db").isFile }.sorted()) {
            val c = runCatching { SaveFile.character(d) }
            c.onFailure { println("SAVE ${d.name}|ERROR $it") }
            c.getOrNull()?.let { println("SAVE ${d.parentFile.name}/${d.name}|${it.version}|${it.name}|${it.job}|${"%.1f".format(java.util.Locale.ENGLISH, it.hours)}|${it.kills}|${"%.1f".format(java.util.Locale.ENGLISH, it.weight)}|${it.skills.size}|${it.traits.size}|${it.unread ?: ""}") }
        }
        return
    }

    val tmp = Files.createTempDirectory("save-test").toFile()
    val dir = File(tmp, "save").apply { mkdirs() }

    /** What IsoPlayer.save writes, version [v], up to the weight. */
    fun blob(v: Int, items: Int = 3, temperature: Float = 37.5f): ByteArray {
        val bytes = ByteArrayOutputStream(); val o = DataOutputStream(bytes)
        fun str(s: String) { val b = s.toByteArray(); o.writeShort(b.size); o.write(b) }
        fun f(vararg x: Double) = x.forEach { o.writeFloat(it.toFloat()) }
        fun zero(n: Int) = o.write(ByteArray(n))
        zero(2); f(0.0, 0.0, 100.0, 200.0, 0.0); o.writeInt(3)
        o.write(1); o.writeInt(2); o.write(0); str("a"); o.write(1); o.writeDouble(4.0); o.write(0); str("t"); o.write(2); o.writeInt(1); o.write(1); o.writeDouble(1.0); o.write(3); o.write(1)      // Lua data
        o.write(1); o.writeInt(7); str("José"); str("O'Hara"); str(""); o.writeInt(1); str("base:nurse"); o.writeInt(1); o.writeInt(1); str("x"); o.writeInt(1); str("Doctor"); o.writeInt(3)
        if (v >= 208) { str("Voice"); f(0.0); o.writeInt(1) }
        o.write(4 or 32 or 64); zero(3); zero(3); str("skin"); str("hair"); repeat(3) { o.write(2); zero(2) }
        o.write(1); o.write(1 or 16); str("Base.Hat"); str(""); str(""); zero(3); str("decal"); repeat(6) { o.write(1); zero(1) }
        str(""); o.write(4); zero(3)
        str("none"); o.write(1); o.writeShort(items)
        repeat(items) { o.writeInt(it + 1); o.writeInt(5000); zero(5000); zero(4 * it) }
        o.write(0); o.writeInt(50)
        o.write(1); f(8.0)
        for (i in 0 until 24) f(when (i) { 3 -> 0.5; 7 -> 0.25; 18 -> temperature.toDouble(); else -> 0.0 })
        for (p in 0 until 17) {
            o.write(byteArrayOf(0, if (p == 8) 1 else 0, 0, if (p == 1) 1 else 0, 0, 0, 1, 1)); f(if (p == 8) 50.0 else 100.0)
            if (p == 1) f(3.0)
            o.write(if (p == 2) 1 else 0); if (p == 2) f(1.0)
            zero(28); zero(3); zero(4); zero(2); f(if (p == 13) 9.0 else 0.0)
            o.write(if (p == 13) 1 else 0); if (p == 13) f(1.0)
            zero(1 + 4 + 1 + 4); str(""); str(""); zero(12); if (v >= 227) zero(12)
        }
        zero(4 + 1 + 4); if (v >= 222) zero(4); zero(1 + 24)
        o.write(1); zero(28 + (if (v >= 243) 4 else 0) + (if (v >= 249) 4 else 0)); o.writeInt(2); repeat(2) { zero(24 + (if (v >= 241) 4 else 0) + (if (v >= 243) 12 else 0)) }
        o.writeInt(2); str("base:brave"); str("mymod:tallMan"); zero(12)
        o.writeInt(1); str("Doctor"); f(99.0)
        o.writeInt(2); str("Doctor"); o.writeInt(4); str("Axe"); o.writeInt(0)
        o.writeInt(1); str("Axe"); f(1.0); zero(2)
        zero(8 + 1 + 32); o.writeInt(1); str("Book"); o.writeInt(3); zero(4); o.writeInt(1); str("Recipe")
        zero(16 + 6 + 1 + 2 + 2); if (v >= 230) zero(2); zero(2)
        o.writeInt(1); str("Lit"); o.writeInt(3); if (v >= 222) { o.writeInt(1); str("Print") }
        zero(8); if (v >= 231) { o.writeInt(2); zero(2) }
        o.writeDouble(100.5); o.writeInt(1234); o.write(1); str("base:hat"); o.writeShort(0); zero(2 + 2 + 4 + 16); f(71.5)
        zero(500)
        return bytes.toByteArray()
    }
    /** players.db with these rows: name, dead, blob file, version. */
    fun db(vararg rows: List<Any>, table: String = "localPlayers") {
        File(dir, "players.db").delete()
        for ((i, r) in rows.withIndex()) File(tmp, "b$i").writeBytes(r[2] as ByteArray)
        val py = """
import sqlite3,sys
c=sqlite3.connect(sys.argv[1])
c.execute("CREATE TABLE localPlayers (id   INTEGER PRIMARY KEY NOT NULL,name STRING,wx    INTEGER,wy    INTEGER,x    FLOAT,y    FLOAT,z    FLOAT,worldversion    INTEGER,data BLOB,isDead BOOLEAN)")
c.execute("CREATE TABLE networkPlayers (id   INTEGER PRIMARY KEY NOT NULL,world TEXT,username TEXT,playerIndex   INTEGER,name STRING,steamid STRING,x    FLOAT,y    FLOAT,z    FLOAT,worldversion    INTEGER,data BLOB,isDead BOOLEAN)")
for i in range(3,len(sys.argv),3):
    b=open(sys.argv[2]+'/b%d'%(i//3-1),'rb').read()
    if '$table'=='localPlayers': c.execute("insert into localPlayers(name,wx,wy,x,y,z,worldversion,data,isDead) values(?,1,2,6132.5,5238.25,-1.0,?,?,?)",(sys.argv[i],int(sys.argv[i+1]),b,int(sys.argv[i+2])))
    else: c.execute("insert into networkPlayers(world,username,name,x,y,z,worldversion,data,isDead) values('w','u',?,6132.5,5238.25,-1.0,?,?,?)",(sys.argv[i],int(sys.argv[i+1]),b,int(sys.argv[i+2])))
c.commit()"""
        val p = ProcessBuilder(listOf("python3", "-c", py, File(dir, "players.db").path, tmp.path) + rows.flatMap { listOf(it[0].toString(), it[3].toString(), if (it[1] == true) "1" else "0") }).inheritIO().start()
        check(p.waitFor(20, TimeUnit.SECONDS) && p.exitValue() == 0) { "python3" }
    }

    for (v in listOf(244, 249, 253)) {
        db(listOf("José O'Hara", false, blob(v), v))
        val c = SaveFile.character(dir)!!
        check("version $v: name, place, job", c.unread == null && c.name == "José O'Hara" && c.x == 6132.5f && c.y == 5238.25f && c.z == -1f && c.job == "base:nurse" && !c.dead && c.asleep)
        check("version $v: skills, traits", c.skills == mapOf("Doctor" to 4, "Axe" to 0) && c.traits == listOf("base:brave", "mymod:tallMan"))
        check("version $v: hours, kills, weight, condition", c.hours == 100.5 && c.kills == 1234 && c.weight == 71.5f && c.stats["Endurance"] == 0.5f && c.stats["Hunger"] == 0.25f && c.stats["Temperature"] == 37.5f)
        check("version $v: health and wounds, but not the infection", kotlin.math.abs(c.health - 70f) < 0.01f && c.wounds.map { it.part to it.what } == listOf(8 to "bite", 13 to "fracture"))
    }
    db(listOf("Old One", true, blob(253), 253), listOf("New One", false, blob(253, 40), 253), listOf("Third", true, blob(253), 253))
    check("the living character counts", SaveFile.character(dir)!!.name == "New One")
    db(*Array(60) { listOf("P$it", true, blob(253, 1), 253) })
    check("many rows over many pages: the last to die", SaveFile.character(dir)!!.let { it.name == "P59" && it.dead && it.kills == 1234 })
    db(listOf("Host", false, blob(253), 253), table = "networkPlayers")
    check("a hosted game's character", SaveFile.character(dir)!!.let { it.name == "Host" && it.kills == 1234 })
    db(listOf("41", false, ByteArray(300), 195))
    check("an old save: the name and the place", SaveFile.character(dir)!!.let { it.name == "41" && it.x == 6132.5f && it.unread != null && it.skills.isEmpty() })
    db(listOf("Odd", false, blob(253, temperature = 900f), 260))
    check("numbers that make no sense are not shown", SaveFile.character(dir)!!.let { it.name == "Odd" && it.unread != null && it.kills == 0 })
    db()
    check("no character", SaveFile.character(dir) == null)

    // damaged on purpose: an answer or an exception, soon, never a crash
    db(listOf("José O'Hara", false, blob(253), 253), listOf("B", true, blob(253), 253))
    val good = File(dir, "players.db").readBytes()
    val rnd = java.util.Random(7)
    val t0 = System.nanoTime()
    var crash: Throwable? = null; var read = 0
    repeat(4000) { n ->
        val b = good.clone()
        repeat(1 + rnd.nextInt(6)) { b[if (n % 2 == 0) rnd.nextInt(b.size) else rnd.nextInt(6000).coerceAtMost(b.size - 1)] = rnd.nextInt(256).toByte() }
        File(dir, "players.db").writeBytes(if (n % 5 == 0) b.copyOf(rnd.nextInt(b.size)) else b)
        try { SaveFile.character(dir); read++ } catch (e: Exception) {} catch (e: Throwable) { crash = e }
    }
    val s = (System.nanoTime() - t0) / 1e9
    check("4000 damaged files: $read read, the rest refused, ${"%.1f".format(s)} s${crash?.let { ", $it" } ?: ""}", crash == null && s < 60)
    File(dir, "players.db").delete()
    Files.createSymbolicLink(File(dir, "players.db").toPath(), File(tmp, "b0").toPath())
    check("a link is not followed", runCatching { SaveFile.character(dir) }.isFailure)

    // the date
    DataOutputStream(File(dir, "map_t.bin").outputStream()).use { o -> o.writeInt(0x474D544D); o.writeInt(253); o.writeFloat(1f); o.writeInt(3); o.writeInt(750); o.writeFloat(1f); o.writeFloat(14.75f); o.writeInt(22); o.writeInt(6); o.writeInt(1993) }
    check("the date", SaveFile.clock(dir)!!.let { it.day == 23 && it.month == 7 && it.year == 1993 && it.hour == 14 && it.minute == 45 })
    File(dir, "map_t.bin").writeBytes(ByteArray(9))
    check("no date from a damaged file", SaveFile.clock(dir) == null)

    // the game's map
    val game = File(args[0])
    val m = GameMap.read(game, 6265f, 5377f)
    if (m == null) println("skip  no map in $game") else {
        check("where: ${m.where(6265f, 5377f)}", m.where(6265f, 5377f) == "Harbor St, Riverside")
        val far = GameMap.read(game, 8159f, 9000f)!!.where(8159f, 9000f)
        check("outside the towns: $far", Regex("(.+, )?[0-9.]+ km .+ of .+").matches(far))
        val px = m.draw(6265f, 5377f, 0.6f, 300, 280)
        val greys = px.groupBy { it.toInt() and 255 }.mapValues { it.value.size }
        check("a picture with land, water, roads and houses", px.size == 300 * 280 && listOf(0, 50, 104, 176).all { (greys[it] ?: 0) > 200 })
        check("streets in view have names", m.streetNames(6010f, 5150f, 6520f, 5610f).any { it.text == "Kennedy St" })
        Language.select("zh-CN")
        val zh = GameMap.read(game, 10897f, 10051f)!!
        check("Chinese street in the address", zh.where(10897f, 10051f).endsWith("，帕特恩街"))
        val signs = zh.streetNames(10800f, 9950f, 10990f, 10155f)
        check("Chinese vertical streets", signs.filter { it.down }.map { it.text }.containsAll(listOf("杜威街", "东枫树街", "帕特恩街")))
        Language.select("en")
        val en = GameMap.read(game, 10897f, 10051f)!!
        check("English street in the address", en.where(10897f, 10051f) == "Pattern St, Muldraugh")
        check("Translation leaves geometry intact", en.draw(10897f, 10051f, 3f, 306, 320)
            .contentEquals(zh.draw(10897f, 10051f, 3f, 306, 320)))
        check("a place off the map", GameMap.read(game, -5000f, 90000f)!!.draw(-5000f, 90000f, 1f, 50, 50).all { it.toInt() == 0 })
    }
    tmp.deleteRecursively()
    println(if (failed == 0) "all passed" else "$failed failed")
    if (failed > 0) kotlin.system.exitProcess(1)
}
