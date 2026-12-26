package pzopt.launcher

import java.awt.BasicStroke
import java.awt.Color
import java.awt.RenderingHints
import java.awt.geom.AffineTransform
import java.awt.geom.Path2D
import java.awt.image.BufferedImage
import java.awt.image.DataBufferByte
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.hypot

/**
 * The game's own world map round one place (`media/maps/Muldraugh, KY`: worldmap.xml.bin and its forest, streets.xml, the labels of
 * worldmap-annotations.lua, the towns of regions.lua), drawn in the launcher's greys. One tile is one metre. The map is the game's: a place
 * on a map that a mod adds has no picture here.
 */
class GameMap private constructor(private val shapes: List<Shape>, private val streets: List<Street>, val labels: List<Label>, private val towns: List<Town>) {
    enum class Kind { FOREST, WATER, TRAIL, RAIL, ROAD, STREET, HIGHWAY, BUILDING }
    class Shape(val kind: Kind, val path: Path2D.Float) { val box: java.awt.geom.Rectangle2D = path.bounds2D }
    class Street(val name: String, val xs: FloatArray, val ys: FloatArray)
    class Label(val text: String, val town: Boolean, val x: Float, val y: Float)
    private class Town(val name: String, val x: Float, val y: Float, val w: Float, val h: Float)

    /** Luminance, [w] x [h] pixels, [scale] pixels a tile, (cx, cy) in the middle. */
    fun draw(cx: Float, cy: Float, scale: Float, w: Int, h: Int): ByteArray {
        val img = BufferedImage(w, h, BufferedImage.TYPE_BYTE_GRAY)
        val g = img.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
        val at = AffineTransform(scale, 0f, 0f, scale, w / 2f - cx * scale, h / 2f - cy * scale)
        val view = java.awt.geom.Rectangle2D.Float(cx - w / 2f / scale, cy - h / 2f / scale, w / scale, h / scale)
        for (s in shapes) if (s.box.intersects(view)) {
            g.color = GREY[s.kind.ordinal]
            val p = at.createTransformedShape(s.path)
            g.fill(p)
            // the outline too: far out a road is thinner than a pixel, and a lake is cut at every map cell
            if (scale < 0.5f && s.kind >= Kind.ROAD || s.kind == Kind.WATER || s.kind == Kind.FOREST && scale > 0.3f) { g.stroke = BasicStroke(0.8f); g.draw(p) }
        }
        g.dispose()
        return (img.raster.dataBuffer as DataBufferByte).data
    }

    /** "Main St, Riverside", "1.2 km north of Rosewood". */
    fun where(x: Float, y: Float): String {
        var best = 40f; var street: String? = null
        for (s in streets) for (i in 1 until s.xs.size) {
            val d = distance(x, y, s.xs[i - 1], s.ys[i - 1], s.xs[i], s.ys[i])
            if (d < best) { best = d; street = s.name }
        }
        val town = towns.firstOrNull { x >= it.x && x < it.x + it.w && y >= it.y && y < it.y + it.h }?.name ?: labels.filter { it.town }.minByOrNull { hypot(it.x - x, it.y - y) }?.let { l ->
            val d = hypot(l.x - x, l.y - y)
            if (d < 600f) l.text else {
                val a = Math.toDegrees(kotlin.math.atan2((y - l.y).toDouble(), (x - l.x).toDouble()))
                val dir = listOf("east", "south-east", "south", "south-west", "west", "north-west", "north", "north-east")[Math.floorMod(Math.round(a / 45).toInt(), 8)]
                val dist = if (d < 1000f) "${(d / 50).toInt() * 50} m" else "%.1f km".format(java.util.Locale.ENGLISH, d / 1000f)
                tr("{0} {1} of {2}", dist, tr(dir), l.text)
            }
        }
        return if (Language.chinese) listOfNotNull(town, street).joinToString("，")
            else listOfNotNull(street, town).joinToString(", ")
    }

    /** The streets in view with where their name goes: the middle of their longest straight part, across or down. */
    fun streetNames(x0: Float, y0: Float, x1: Float, y1: Float): List<StreetName> {
        val out = ArrayList<StreetName>()
        for (s in streets) {
            var long = 0f; var one: StreetName? = null
            for (i in 1 until s.xs.size) {
                val ax = s.xs[i - 1].coerceIn(x0, x1); val bx = s.xs[i].coerceIn(x0, x1)
                val ay = s.ys[i - 1].coerceIn(y0, y1); val by = s.ys[i].coerceIn(y0, y1)
                val dx = abs(bx - ax); val dy = abs(by - ay)
                val across = abs(s.ys[i] - s.ys[i - 1]) < 2f && s.ys[i] in y0..y1
                val down = abs(s.xs[i] - s.xs[i - 1]) < 2f && s.xs[i] in x0..x1
                val l = if (across) dx else if (down) dy else 0f
                if (l > long) { long = l; one = StreetName(s.name, (ax + bx) / 2f, (ay + by) / 2f, down, l) }
            }
            one?.let { out += it }
        }
        return out.sortedByDescending { it.length }
    }
    class StreetName(val text: String, val x: Float, val y: Float, val down: Boolean, val length: Float)

    companion object {
        /** How far round the place the map is read, in tiles. */
        const val REACH = 2600f
        private val GREY = arrayOf(26, 50, 58, 74, 84, 104, 134, 176).map { Color(it, it, it) }
        private val streetLabels by lazy { Language.catalogue("streets-zh-CN") }

        // Translate a whole name once. The address and every zoom level use the same Street.
        internal fun streetLabel(name: String): String =
            if (Language.chinese) streetLabels[name] ?: name else name

        private fun distance(x: Float, y: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
            val dx = bx - ax; val dy = by - ay
            val l = dx * dx + dy * dy
            val k = if (l == 0f) 0f else (((x - ax) * dx + (y - ay) * dy) / l).coerceIn(0f, 1f)
            return hypot(x - ax - k * dx, y - ay - k * dy)
        }

        /** Null = this game has no map of that kind (Build 41). Slow (a hundred ms): on a worker. */
        fun read(game: File, x: Float, y: Float): GameMap? {
            val dir = File(game, "media/maps/Muldraugh, KY")
            val shapes = ArrayList<Shape>()
            for (f in listOf("worldmap-forest.xml.bin", "worldmap.xml.bin")) if (!features(File(dir, f), x, y, shapes) && f == "worldmap.xml.bin") return null
            shapes.sortBy { it.kind }
            fun text(n: String) = File(dir, n).takeIf { it.isFile && it.length() < (32 shl 20) }?.readText() ?: ""
            val point = Regex("<point x=\"([-0-9.]+)\" y=\"([-0-9.]+)\"")
            val streets = text("streets.xml").split("<street ").drop(1).mapNotNull { s ->
                val p = point.findAll(s).map { it.groupValues[1].toFloat() to it.groupValues[2].toFloat() }.toList()
                val name = s.substringAfter("name=\"", "").substringBefore('"')
                if (name.isEmpty() || p.none { abs(it.first - x) < REACH && abs(it.second - y) < REACH }) null
                else Street(streetLabel(name.replace("&apos;", "'").replace("&amp;", "&")), FloatArray(p.size) { p[it].first }, FloatArray(p.size) { p[it].second })
            }
            val names = Words.read(game, "MapLabel")
            val labels = Regex("addUntranslatedText\\(\"([^\"]*)\", \"text-([a-z-]+)\", (-?\\d+), (-?\\d+)").findAll(text("worldmap-annotations.lua")).map { m ->
                val (s, kind, lx, ly) = m.destructured
                val town = kind == "town"
                val word = (names[s] ?: s.removePrefix("MapLabel_")).replace(Regex("<br>", RegexOption.IGNORE_CASE), " ")
                Label(if (word.none { it.isLowerCase() }) title(word) else word, town, lx.toFloat(), ly.toFloat())
            }.toList()
            val towns = text("regions.lua").lineSequence().filter { !it.trimStart().startsWith("--") && "type = \"Region\"" in it }.mapNotNull { l ->
                fun n(k: String) = Regex("\\b$k\\s*=\\s*(-?\\d+)").find(l)?.groupValues?.get(1)?.toFloat()
                val name = l.substringAfter("name = \"").substringBefore('"')
                if (name == "Jefferson" || name.none { it.isLowerCase() }) return@mapNotNull null  // a county, an army area
                val local = if (Language.chinese) names["MapLabel_$name"]?.takeIf { it.isNotBlank() } else null
                Town(local ?: name.replace(Regex("(?<=[a-z])(?=[A-Z])"), " "), n("x") ?: return@mapNotNull null, n("y") ?: return@mapNotNull null, n("width") ?: return@mapNotNull null, n("height") ?: return@mapNotNull null)
            }.toList()
            return GameMap(shapes, streets, labels, towns)
        }

        private fun title(s: String) = s.lowercase().split(' ').joinToString(" ") { it.replaceFirstChar(Char::uppercase) }

        /** The game's WorldMapBinary, version 2 (cells of 256 tiles, little endian). */
        private fun features(f: File, x: Float, y: Float, out: MutableList<Shape>): Boolean {
            if (!f.isFile || f.length() > (64 shl 20)) return false
            val b = ByteBuffer.wrap(f.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
            if (b.int != 0x424D4749 || b.int != 2 || b.int != 256) return false
            val cells = b.int * b.int
            val words = Array(b.int) { val a = ByteArray(b.short.toInt()); b.get(a); String(a, Charsets.UTF_8) }
            repeat(cells) {
                val cx = b.int
                if (cx == -1) return@repeat
                val cy = b.int
                val ox = cx * 256f; val oy = cy * 256f
                val near = abs(ox + 128 - x) < REACH + 128 && abs(oy + 128 - y) < REACH + 128
                repeat(b.int) {
                    val area = words[b.short.toInt()] == "Polygon"
                    val rings = b.get().toInt() and 255
                    var path: Path2D.Float? = null
                    repeat(rings) {
                        val n = b.short.toInt()
                        if (near && area) {
                            val p = path ?: Path2D.Float(Path2D.WIND_EVEN_ODD).also { path = it }
                            for (i in 0 until n) { val px = ox + b.short; val py = oy + b.short; if (i == 0) p.moveTo(px, py) else p.lineTo(px, py) }
                            if (n > 0) p.closePath()
                        } else b.position(b.position() + 4 * n)
                    }
                    var kind: Kind? = null
                    repeat(b.get().toInt() and 255) {
                        val k = words[b.short.toInt()]; val v = words[b.short.toInt()]
                        when (k) {
                            "natural" -> kind = Kind.FOREST
                            "water" -> kind = Kind.WATER
                            "railway" -> kind = Kind.RAIL
                            "building" -> kind = Kind.BUILDING
                            "highway" -> kind = when (v) { "primary" -> Kind.HIGHWAY; "secondary" -> Kind.STREET; "trail" -> Kind.TRAIL; else -> Kind.ROAD }
                        }
                    }
                    path?.let { p -> kind?.let { k -> out += Shape(k, p) } }
                }
            }
            return true
        }
    }
}

/** The game's localised texts and the names behind its ids. */
object Words {
    private val ENTRY = Regex("\"?([A-Za-z_][\\w.]*)\"?\\s*[:=]\\s*\"((?:[^\"\\\\]|\\\\.)*)\"")

    /** One translation file: NAME.json, on older builds NAME_EN.txt. */
    fun read(game: File, name: String): Map<String, String> {
        val english = readLanguage(game, name, "EN")
        return if (Language.chinese) english + readLanguage(game, name, "CN") else english
    }

    private fun readLanguage(game: File, name: String, lang: String): Map<String, String> {
        val dir = File(game, "media/lua/shared/Translate/$lang")
        val f = listOf("$name.json", "${name}_$lang.txt").map { File(dir, it) }.firstOrNull { it.isFile && it.length() < (16 shl 20) } ?: return emptyMap()
        return ENTRY.findAll(f.readText()).associate { it.groupValues[1] to it.groupValues[2].replace("\\\"", "\"") }
    }

    /** Display fields supplied by the mod. Look in the chosen build first, then common, never a newer build. */
    fun modText(dir: File, version: File): Map<String, String> {
        if (!Language.chinese) return emptyMap()
        val labels = mutableMapOf<String, String>()
        val roots = if (version == dir || version.name == "common") listOf(version) else listOf(version, File(dir, "common"))
        for (root in roots) for (name in listOf("Mod.json", "Mod_CN.txt")) {
            val file = File(root, "media/lua/shared/Translate/CN/$name")
            if (!Sandbox.plainFile(file) || file.length() !in 1..(1L shl 20) || !Sandbox.inside(file, dir)) continue
            val fields = runCatching {
                val text = file.readText().removePrefix("\uFEFF")
                if (name == "Mod.json") Json.parse(text) as? Map<*, *>
                else ENTRY.findAll(text).associate { it.groupValues[1] to it.groupValues[2].replace("\\\"", "\"") }
            }.getOrNull() ?: continue
            for (key in listOf("name", "description")) {
                val value = (fields[key] as? String)?.replace(Regex("\\s+"), " ")?.trim().orEmpty()
                if (value.isNotEmpty()) labels.putIfAbsent(key, value)
            }
            if (labels.size == 2) return labels
        }
        return labels
    }

    /** `base:fireofficer` → UI_prof_fireoff, from the game's scripts. */
    fun ids(game: File, file: String): Map<String, String> {
        val f = File(game, "media/scripts/generated/characters/$file")
        if (!f.isFile || f.length() > (16 shl 20)) return emptyMap()
        return Regex("_definition\\s+(\\S+)\\s*\\{([^}]*)").findAll(f.readText()).mapNotNull { m ->
            Regex("UIName\\s*=\\s*([^,\\s]+)").find(m.groupValues[2])?.let { m.groupValues[1] to it.groupValues[1] }
        }.toMap()
    }

    /** What an id without a text is called: `mymod:tall_man` → "Tall man". */
    fun plain(id: String) = id.substringAfter(':').replace('_', ' ').replace(Regex("(?<=[a-z])(?=[A-Z])"), " ").replaceFirstChar(Char::uppercase)
}
