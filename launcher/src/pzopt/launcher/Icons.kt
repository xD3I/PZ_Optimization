package pzopt.launcher

import java.awt.Color
import java.awt.RenderingHints
import java.awt.geom.Path2D
import java.awt.image.BufferedImage
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * A single-colour mark from the jar's resources (Simple Icons SVGs, 24 x 24 view box), drawn at [size] logical
 * pixels. Rasterised by Java2D (headless) into the glyph atlas, so it draws through the same text path.
 */
class Icon(name: String, val size: Float) {
    internal val path: Path2D.Double
    internal var u0 = 0f; internal var v0 = 0f; internal var u1 = 0f; internal var v1 = 0f

    init {
        val svg = Icon::class.java.getResourceAsStream("/icons/$name.svg")?.use { String(it.readBytes()) }
            ?: error("missing icon $name")
        val d = Regex("\\sd=\"([^\"]+)\"").find(svg)?.groupValues?.get(1) ?: error("no path in $name.svg")
        path = SvgPath.parse(d)
    }

    /** Coverage of the mark in a px x px square: one byte per pixel. */
    internal fun raster(px: Int): ByteArray {
        val img = BufferedImage(px, px, BufferedImage.TYPE_INT_ARGB)
        val g = img.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
        g.scale(px / 24.0, px / 24.0)
        g.color = Color.WHITE
        g.fill(path)
        g.dispose()
        val out = ByteArray(px * px)
        for (y in 0 until px) for (x in 0 until px) out[y * px + x] = (img.getRGB(x, y) ushr 24).toByte()
        return out
    }
}

/** SVG path data -> Java2D path: M L H V C S Q T A Z, absolute and relative, arcs as cubic segments. */
object SvgPath {
    fun parse(d: String): Path2D.Double {
        val p = Path2D.Double(Path2D.WIND_NON_ZERO)
        var i = 0
        var cmd = ' '
        var cx = 0.0; var cy = 0.0          // current point
        var sx = 0.0; var sy = 0.0          // subpath start
        var qx = 0.0; var qy = 0.0          // last control point (S / T reflection)
        var last = ' '

        fun skip() { while (i < d.length && (d[i].isWhitespace() || d[i] == ',')) i++ }
        fun hasNum(): Boolean { skip(); return i < d.length && (d[i].isDigit() || d[i] == '-' || d[i] == '+' || d[i] == '.') }
        fun num(): Double {
            skip()
            val st = i
            if (i < d.length && (d[i] == '-' || d[i] == '+')) i++
            var dot = false
            while (i < d.length) {
                val c = d[i]
                when {
                    c.isDigit() -> i++
                    c == '.' && !dot -> { dot = true; i++ }
                    c == 'e' || c == 'E' -> { i++; if (i < d.length && (d[i] == '-' || d[i] == '+')) i++ }
                    else -> break
                }
            }
            return d.substring(st, i).toDouble()
        }
        // Arc flags are single digits and may be packed without separators ("a1 1 0 01 2 2").
        fun flag(): Boolean { skip(); return d[i++] == '1' }

        while (true) {
            skip()
            if (i >= d.length) break
            if (d[i].isLetter()) cmd = d[i++] else if (cmd == ' ' || cmd == 'z' || cmd == 'Z') error("bad path at $i")
            val rel = cmd.isLowerCase()
            val ox = if (rel) cx else 0.0
            val oy = if (rel) cy else 0.0
            when (cmd.uppercaseChar()) {
                'M' -> {
                    cx = ox + num(); cy = oy + num(); sx = cx; sy = cy
                    p.moveTo(cx, cy)
                    cmd = if (rel) 'l' else 'L'            // further pairs are line-tos
                }
                'L' -> { cx = ox + num(); cy = oy + num(); p.lineTo(cx, cy) }
                'H' -> { cx = ox + num(); p.lineTo(cx, cy) }
                'V' -> { cy = oy + num(); p.lineTo(cx, cy) }
                'C' -> {
                    val x1 = ox + num(); val y1 = oy + num(); val x2 = ox + num(); val y2 = oy + num()
                    cx = ox + num(); cy = oy + num()
                    p.curveTo(x1, y1, x2, y2, cx, cy); qx = x2; qy = y2
                }
                'S' -> {
                    val x1 = if (last == 'C' || last == 'S') 2 * cx - qx else cx
                    val y1 = if (last == 'C' || last == 'S') 2 * cy - qy else cy
                    val x2 = ox + num(); val y2 = oy + num()
                    cx = ox + num(); cy = oy + num()
                    p.curveTo(x1, y1, x2, y2, cx, cy); qx = x2; qy = y2
                }
                'Q' -> {
                    qx = ox + num(); qy = oy + num()
                    cx = ox + num(); cy = oy + num()
                    p.quadTo(qx, qy, cx, cy)
                }
                'T' -> {
                    if (last == 'Q' || last == 'T') { qx = 2 * cx - qx; qy = 2 * cy - qy } else { qx = cx; qy = cy }
                    cx = ox + num(); cy = oy + num()
                    p.quadTo(qx, qy, cx, cy)
                }
                'A' -> {
                    val rx = num(); val ry = num(); val rot = num()
                    val large = flag(); val sweep = flag()
                    val x = ox + num(); val y = oy + num()
                    arc(p, cx, cy, rx, ry, rot, large, sweep, x, y)
                    cx = x; cy = y
                }
                'Z' -> { p.closePath(); cx = sx; cy = sy }
                else -> error("unsupported path command $cmd")
            }
            last = cmd.uppercaseChar()
            if (last == 'Z') continue
            if (!hasNum() && i < d.length && !d[i].isLetter()) error("bad path at $i")
        }
        return p
    }

    /** SVG endpoint arc (spec F.6.5) as cubic Béziers of at most 90 degrees each. */
    private fun arc(p: Path2D.Double, x0: Double, y0: Double, rx0: Double, ry0: Double, angDeg: Double,
                    large: Boolean, sweep: Boolean, x: Double, y: Double) {
        if (x0 == x && y0 == y) return
        var rx = abs(rx0); var ry = abs(ry0)
        if (rx == 0.0 || ry == 0.0) { p.lineTo(x, y); return }
        val phi = Math.toRadians(angDeg)
        val cs = cos(phi); val sn = sin(phi)
        val dx = (x0 - x) / 2; val dy = (y0 - y) / 2
        val x1p = cs * dx + sn * dy; val y1p = -sn * dx + cs * dy
        val lam = x1p * x1p / (rx * rx) + y1p * y1p / (ry * ry)
        if (lam > 1) { rx *= sqrt(lam); ry *= sqrt(lam) }
        val num = rx * rx * ry * ry - rx * rx * y1p * y1p - ry * ry * x1p * x1p
        val den = rx * rx * y1p * y1p + ry * ry * x1p * x1p
        var coef = sqrt(max(0.0, num / den))
        if (large == sweep) coef = -coef
        val cxp = coef * rx * y1p / ry; val cyp = -coef * ry * x1p / rx
        val ccx = cs * cxp - sn * cyp + (x0 + x) / 2; val ccy = sn * cxp + cs * cyp + (y0 + y) / 2
        fun ang(ux: Double, uy: Double, vx: Double, vy: Double) = atan2(ux * vy - uy * vx, ux * vx + uy * vy)
        val th1 = ang(1.0, 0.0, (x1p - cxp) / rx, (y1p - cyp) / ry)
        var dth = ang((x1p - cxp) / rx, (y1p - cyp) / ry, (-x1p - cxp) / rx, (-y1p - cyp) / ry)
        if (!sweep && dth > 0) dth -= 2 * Math.PI
        if (sweep && dth < 0) dth += 2 * Math.PI
        val n = max(1, ceil(abs(dth) / (Math.PI / 2)).toInt())
        val step = dth / n
        val k = 4.0 / 3.0 * tan(step / 4)
        fun mx(ux: Double, uy: Double) = ccx + rx * ux * cs - ry * uy * sn
        fun my(ux: Double, uy: Double) = ccy + rx * ux * sn + ry * uy * cs
        var t = th1
        repeat(n) {
            val c1 = cos(t); val s1 = sin(t); val c2 = cos(t + step); val s2 = sin(t + step)
            val ax = c1 - k * s1; val ay = s1 + k * c1
            val bx = c2 + k * s2; val by = s2 - k * c2
            p.curveTo(mx(ax, ay), my(ax, ay), mx(bx, by), my(bx, by), mx(c2, s2), my(c2, s2))
            t += step
        }
    }
}
