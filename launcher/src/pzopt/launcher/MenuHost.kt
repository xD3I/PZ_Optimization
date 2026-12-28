package pzopt.launcher

import se.krka.kahlua.j2se.J2SEPlatform
import se.krka.kahlua.luaj.compiler.LuaCompiler
import se.krka.kahlua.vm.JavaFunction
import se.krka.kahlua.vm.KahluaTable
import se.krka.kahlua.vm.KahluaThread
import se.krka.kahlua.vm.LuaCallFrame
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintStream
import java.io.StringReader

/**
 * The other end of [Menu], in a process of its own on the game's Java with the game folder on its classpath: it runs the installed PZ
 * OPTIMIZATION screen (its Lua files, by launcher/menu.lua) in the game's own Lua engine, and the installed pzopt.Config says which
 * settings exist and their defaults on this PC. It writes no file: what an action changes goes back to the launcher.
 *
 * One request a line on stdin (fields between tabs, escaped), one JSON answer a line on stdout; it ends when stdin does.
 */
object MenuHost {
    private val saved = LinkedHashMap<String, String>()
    private var presets = ""
    // what the request at hand changed
    private val set = LinkedHashMap<String, String>()
    private val game = LinkedHashMap<String, String>()
    private val out = LinkedHashMap<String, Any?>()

    private var trial: Map<String, String>? = null      // a preset is only being tried: nothing it sets counts
    private var tried = 0

    private lateinit var registry: Map<String, Array<String>>
    private lateinit var pinnedBy: java.lang.reflect.Method
    private var commit = ""

    @JvmStatic
    fun main(args: Array<String>) {
        val wire = PrintStream(java.io.FileOutputStream(java.io.FileDescriptor.out).buffered(), false, "UTF-8")
        System.setOut(System.err)       // the game's classes print
        fun answer(v: Map<String, Any?>) { wire.println(json(v)); wire.flush() }
        val input = System.`in`.bufferedReader()
        val lua: Lua
        try {
            config()
            lua = Lua(File(args[0]))
            answer(mapOf("result" to mapOf("keys" to registry.size)))
        } catch (t: Throwable) {
            answer(mapOf("error" to why(t)))
            return
        }
        while (true) {
            val f = (input.readLine() ?: return).split('\t').map(::unescape)
            set.clear(); game.clear(); out.clear()
            try {
                when (f[0]) {
                    "options" -> { saved.clear(); f[1].lines().filter { '=' in it }.forEach { saved[it.substringBefore('=')] = it.substringAfter('=') }; presets = f[2] }
                    else -> lua.call(f[0], f.drop(1).map { it.toDoubleOrNull()?.takeIf { _ -> f[0] in NUMBERED && it === f[1] } ?: it })?.let { out["result"] = it }
                }
                lua.taken()
                if (Language.chinese) MenuText.translate(f[0], out, registry.keys)
            } catch (t: Throwable) {
                out["error"] = why(t)
            }
            if (set.isNotEmpty()) out["set"] = LinkedHashMap(set)
            if (game.isNotEmpty()) out["game"] = LinkedHashMap(game)
            answer(out)
        }
    }

    private val NUMBERED = setOf("detail", "act", "pick")

    private fun why(t: Throwable): String = generateSequence(t) { it.cause }.last().let {
        if (it is ClassNotFoundException || it is NoClassDefFoundError) tr("{0} is not in this game folder", it.message) else it.message ?: it.javaClass.simpleName
    }

    /** The installed build's settings: every key with its default here, and what pins one (pzopt.properties, a -Dpzopt. of the game's launch). */
    @Suppress("UNCHECKED_CAST")
    private fun config() {
        val c = Class.forName("pzopt.Config")
        registry = c.getDeclaredField("REGISTRY").apply { isAccessible = true }.get(null) as Map<String, Array<String>>
        pinnedBy = c.getMethod("pinnedBy", String::class.java)
        commit = runCatching { Class.forName("pzopt.BuildInfo").getDeclaredMethod("get", String::class.java).apply { isAccessible = true }.invoke(null, "commit") as? String }.getOrNull().orEmpty()
    }

    private fun pin(k: String) = pinnedBy.invoke(null, k) as? String ?: ""

    private fun host(what: String, a: Any?, b: Any?): Any? {
        val k = a as? String ?: ""
        return when (what) {
            "known" -> k in registry
            "default" -> registry[k]?.get(1) ?: ""
            "pinned" -> pin(k)
            "saved" -> saved[k] ?: ""
            // with no game running: what the next start reads
            "value" -> if (pin(k).isNotEmpty()) registry[k]?.get(0) ?: "" else saved[k]?.takeIf { it.isNotEmpty() } ?: registry[k]?.get(1) ?: ""
            "try" -> if (a == true) { trial = LinkedHashMap(saved); tried = 0; null } else { trial?.let { saved.clear(); saved.putAll(it) }; trial = null; tried.toDouble() }
            "set" -> if (trial != null) { tried++; saved[k] = text(b); null } else { val v = text(b); set[k] = v; if (v.isEmpty()) saved.remove(k) else saved[k] = v; null }
            "game" -> if (trial != null) null else { game[k] = text(b); null }
            "file" -> if (k != "pzopt-presets.ini") null else if (b == null) presets.ifEmpty { null } else { presets = text(b); out["presets"] = presets; true }
            "exportText" -> "# PZ Optimization settings, exported ${java.time.LocalDateTime.now().withNano(0).toString().replace('T', ' ')}${if (commit.isEmpty()) "" else ", build $commit"}\n" + text(a)
            "exported" -> { out["export"] = text(a); "Zomboid/pzopt/settings-export.ini" }
            "clip" -> { out["clipboard"] = text(a); null }
            "now" -> System.currentTimeMillis().toDouble()
            "log" -> { System.err.println(text(a)); null }
            else -> null
        }
    }

    private fun text(v: Any?): String = when (v) {
        null -> ""
        is Double -> if (v == Math.rint(v)) v.toLong().toString() else v.toString()
        else -> v.toString()
    }

    private class Lua(game: File) {
        private val env: KahluaTable
        private val thread: KahluaThread
        private val api: KahluaTable

        init {
            val quiet = PrintStream(ByteArrayOutputStream())
            val platform = J2SEPlatform()
            env = platform.newEnvironment()          // reads stdlib.lua of the working folder: the game's
            thread = KahluaThread(quiet, platform, env)
            val search = if (Language.chinese) MenuSearch(platform) else null
            env.rawset("host", JavaFunction { f: LuaCallFrame, n: Int ->
                fun arg(i: Int) = if (i < n) f.get(i) else null
                f.push(when (val op = arg(0) as String) {
                    "query" -> search?.query(arg(1) as String)
                    "matches" -> search?.matches(arg(1) as KahluaTable, arg(2) as? KahluaTable)
                    else -> host(op, arg(1), arg(2))
                })
                1
            })
            load(MenuHost::class.java.getResourceAsStream("/menu.lua")!!.use { it.reader().readText() }, "menu.lua")
            api = env.rawget("PzoptLauncher") as KahluaTable
            val dir = File(game, "media/lua/client/pzopt")
            for (f in FILES) {
                val file = File(dir, f)
                if (!file.isFile) if (f in NEEDED) error(tr("{0} is not in this game folder", f)) else continue
                load(file.readText() + if (f == SCREEN) api.rawget("TAIL") as String else "", f)
            }
            (call("start", emptyList()) as? String)?.takeIf { it.isNotEmpty() }?.let { error(it) }
        }

        private fun load(source: String, name: String) { run(LuaCompiler.loadis(StringReader(source), name, env), emptyArray(), name) }

        private fun run(f: Any?, args: Array<Any?>, name: String): Any? {
            val r = thread.pcall(f, args)
            if (r[0] != true) error("$name: ${r.getOrNull(1)}")
            return r.getOrNull(1)
        }

        fun call(fn: String, args: List<Any?>): Any? = plain(run(api.rawget(fn) ?: error(tr("no {0}", fn)), args.toTypedArray(), fn))

        /** What the screen wants said, asked or opened since the last request. */
        fun taken() {
            for (k in listOf("message", "ask", "entry", "go")) api.rawget(k)?.let { out[k] = plain(it); api.rawset(k, null) }
        }

        private fun plain(v: Any?): Any? {
            if (v !is KahluaTable) return v
            val n = v.len()
            if (n > 0) return (1..n).map { plain(v.rawget(it)) }
            val m = LinkedHashMap<String, Any?>()
            val it = v.iterator()
            while (it.advance()) m[it.key.toString()] = plain(it.value)
            return m
        }

        private companion object {
            const val SCREEN = "pzopt_mainscreen_menu.lua"
            val NEEDED = setOf("pzopt_optimizations_layout.lua", "pzopt_optimizations_options.lua", SCREEN)
            val FILES = listOf("pzopt_optimizations_layout.lua", "pzopt_optimizations_options.lua", "pzopt_optimizations_classes.lua", "pzopt_optimizations_dates.lua", SCREEN)
        }
    }

    // --- the wire ------------------------------------------------------------------------------------------------

    fun escape(s: String) = s.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n").replace("\r", "\\r")

    fun unescape(s: String): String {
        if ('\\' !in s) return s
        val b = StringBuilder()
        var i = 0
        while (i < s.length) {
            val c = s[i++]
            if (c != '\\' || i == s.length) { b.append(c); continue }
            when (val e = s[i++]) { 't' -> b.append('\t'); 'n' -> b.append('\n'); 'r' -> b.append('\r'); else -> b.append(e) }
        }
        return b.toString()
    }

    private fun json(v: Any?): String = StringBuilder().also { write(it, v) }.toString()

    private fun write(b: StringBuilder, v: Any?) {
        when (v) {
            null -> b.append("null")
            is Boolean -> b.append(v)
            is Number -> b.append(text(v.toDouble()))
            is Map<*, *> -> { b.append('{'); var n = 0; for ((k, x) in v) { if (n++ > 0) b.append(','); write(b, k.toString()); b.append(':'); write(b, x) }; b.append('}') }
            is List<*> -> { b.append('['); for ((n, x) in v.withIndex()) { if (n > 0) b.append(','); write(b, x) }; b.append(']') }
            else -> {
                b.append('"')
                for (c in v.toString()) when {
                    c == '"' || c == '\\' -> b.append('\\').append(c)
                    c < ' ' -> b.append("\\u%04x".format(c.code))
                    else -> b.append(c)
                }
                b.append('"')
            }
        }
    }
}
