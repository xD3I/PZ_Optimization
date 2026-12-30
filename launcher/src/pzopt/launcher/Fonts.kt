package pzopt.launcher

import org.lwjgl.opengl.GL11C.*
import org.lwjgl.opengl.GL12C.GL_CLAMP_TO_EDGE
import org.lwjgl.opengl.GL30C.GL_R8
import org.lwjgl.stb.STBTTFontinfo
import org.lwjgl.stb.STBTTPackContext
import org.lwjgl.stb.STBTTPackedchar
import org.lwjgl.stb.STBTruetype.*
import org.lwjgl.system.MemoryStack
import org.lwjgl.system.MemoryUtil
import java.nio.ByteBuffer

/** A TrueType file from the jar's resources (Martian Mono: the face of the README / Workshop cards). */
class Face(resource: String) {
    val data: ByteBuffer
    val info: STBTTFontinfo = STBTTFontinfo.malloc()
    val ascent: Int
    val capHeight: Int
    val descent: Int          // depth of 'p' below the baseline (font units, positive)

    init {
        val bytes = Face::class.java.getResourceAsStream(resource)?.use { it.readBytes() }
            ?: error("missing font resource $resource")
        data = MemoryUtil.memAlloc(bytes.size).put(bytes).flip()
        check(stbtt_InitFont(info, data)) { "bad font $resource" }
        MemoryStack.stackPush().use { st ->
            val a = st.mallocInt(1); val d = st.mallocInt(1); val g = st.mallocInt(1)
            stbtt_GetFontVMetrics(info, a, d, g)
            ascent = a[0]
            val x0 = st.mallocInt(1); val y0 = st.mallocInt(1); val x1 = st.mallocInt(1); val y1 = st.mallocInt(1)
            stbtt_GetCodepointBox(info, 'H'.code, x0, y0, x1, y1)
            capHeight = y1[0]
            stbtt_GetCodepointBox(info, 'p'.code, x0, y0, x1, y1)
            descent = -y0[0]
        }
    }
}

/** One face at one logical pixel size; its glyphs live in the shared [Atlas]. */
class Font(val face: Face, val size: Float) {
    internal var fallback: SystemGlyphs? = null
    internal val ranges = ArrayList<Pair<IntRange, STBTTPackedchar.Buffer>>()
    private val unitScale = stbtt_ScaleForPixelHeight(face.info, size)
    val cap: Float get() = face.capHeight * unitScale
    val ascent: Float get() = face.ascent * unitScale
    val descent: Float get() = face.descent * unitScale

    internal fun glyph(cp: Int): STBTTPackedchar? {
        for ((r, buf) in ranges) if (cp in r) return buf[cp - r.first]
        if (cp > 255) fallback?.glyph(this, cp)?.let { return it }
        return if (cp != '?'.code) glyph('?'.code) else null
    }
}

/**
 * All fonts packed into one R8 texture with stb_truetype's packer (oversampled for the small sizes, so
 * horizontal sub-pixel positions stay sharp). Rebuilt when the window moves to a monitor of another scale.
 */
class Atlas(private val gfx: Gfx, private val fonts: List<Font>, private val icons: List<Icon> = emptyList()) {
    private val w = 4096
    private val h = 4096
    private val fontRows = 3584      // glyphs above, the icons' marks below
    private var builtScale = -1f
    private val charRanges = listOf(32..255, 0x2010..0x2027, 0x2190..0x2193, 0x2212..0x2212)

    fun ensure(scale: Float) {
        if (scale == builtScale && fonts.firstOrNull()?.fallback?.full != true) return
        builtScale = scale
        val bitmap = MemoryUtil.memCalloc(w * h)
        val pc = STBTTPackContext.malloc()
        check(stbtt_PackBegin(pc, bitmap, w, fontRows, w, 2, MemoryUtil.NULL)) { "stbtt_PackBegin" }
        var bottom = 0
        for (f in fonts) {
            f.ranges.forEach { it.second.free() }
            f.ranges.clear()
            val px = f.size * scale
            val over = if (px <= 28f) 2 else 1
            stbtt_PackSetOversampling(pc, over, over)
            for (r in charRanges) {
                val buf = STBTTPackedchar.malloc(r.last - r.first + 1)
                stbtt_PackFontRange(pc, f.face.data, 0, px, r.first, buf)
                for (i in 0 until buf.capacity()) bottom = maxOf(bottom, buf[i].y1().toInt() and 0xffff)
                f.ranges += r to buf
            }
        }
        stbtt_PackEnd(pc)
        pc.free()
        val fallback = SystemGlyphs(gfx, bottom + 2, fontRows)
        fonts.forEach { it.fallback = fallback }
        // Icons: rasterised at the physical size they are drawn at, shelf-packed under the glyphs.
        var ix = 2; var iy = fontRows + 2; var shelf = 0
        for (ic in icons) {
            val px = Math.round(ic.size * scale).coerceAtLeast(4)
            if (ix + px + 2 > w) { ix = 2; iy += shelf + 2; shelf = 0 }
            check(iy + px <= h) { "icon atlas full" }
            val a = ic.raster(px)
            for (y in 0 until px) for (x in 0 until px) bitmap.put((iy + y) * w + ix + x, a[y * px + x])
            ic.u0 = ix.toFloat() / w; ic.v0 = iy.toFloat() / h
            ic.u1 = (ix + px).toFloat() / w; ic.v1 = (iy + px).toFloat() / h
            ix += px + 2; shelf = maxOf(shelf, px)
        }
        if (gfx.atlasTex == 0) gfx.atlasTex = glGenTextures()
        glBindTexture(GL_TEXTURE_2D, gfx.atlasTex)
        glPixelStorei(GL_UNPACK_ALIGNMENT, 1)
        glTexImage2D(GL_TEXTURE_2D, 0, GL_R8, w, h, 0, GL_RED, GL_UNSIGNED_BYTE, bitmap)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
        MemoryUtil.memFree(bitmap)
        gfx.atlasW = w; gfx.atlasH = h
        gfx.atlasGen++   // the thumbnails in the atlas' foot are gone: Thumbs uploads them again
    }
}

/** Text drawing and measuring on top of [Gfx]; widths in logical pixels. */
class Text(private val g: Gfx) {
    fun width(f: Font, s: String, tracking: Float = 0f): Float {
        var x = 0f
        var n = 0
        s.codePoints().forEach { cp ->
            f.glyph(cp)?.let { x += it.xadvance() / g.scale; n++ }
        }
        return x + tracking * maxOf(0, n - 1)
    }

    /**
     * Draws [s] with its baseline at [y]; returns the advance. [rot] 0 = horizontal, 1 = reads bottom to top,
     * -1 = reads top to bottom (the cards' strip label: letter tops face right).
     */
    fun draw(f: Font, s: String, x: Float, y: Float, c: Col, tracking: Float = 0f, rot: Int = 0): Float {
        val sc = g.scale
        val bx = g.snap(x)
        val by = g.snap(y)
        var pen = 0f
        s.codePoints().forEach { cp ->
            val p = f.glyph(cp) ?: return@forEach
            if (cp != ' '.code) {
                val x0 = pen + p.xoff() / sc; val x1 = pen + p.xoff2() / sc
                val y0 = p.yoff() / sc; val y1 = p.yoff2() / sc
                val u0 = (p.x0().toInt() and 0xffff).toFloat() / g.atlasW
                val u1 = (p.x1().toInt() and 0xffff).toFloat() / g.atlasW
                val v0 = (p.y0().toInt() and 0xffff).toFloat() / g.atlasH
                val v1 = (p.y1().toInt() and 0xffff).toFloat() / g.atlasH
                when (rot) {
                    0 -> g.glyph(bx + x0, by + y0, bx + x1, by + y0, bx + x1, by + y1, bx + x0, by + y1, u0, v0, u1, v1, c)
                    // (dx, dy) along / across the baseline -> screen (x + dy, y - dx): 90 degrees counter-clockwise.
                    1 -> g.glyph(bx + y0, by - x0, bx + y0, by - x1, bx + y1, by - x1, bx + y1, by - x0, u0, v0, u1, v1, c)
                    // -> screen (x - dy, y + dx): 90 degrees clockwise.
                    else -> g.glyph(bx - y0, by + x0, bx - y0, by + x1, bx - y1, by + x1, bx - y1, by + x0, u0, v0, u1, v1, c)
                }
            }
            pen += p.xadvance() / sc + tracking
        }
        return pen - tracking
    }

    /** Draws [ic] with its top-left corner at (x, y), [ic].size logical pixels square. */
    fun icon(ic: Icon, x: Float, y: Float, c: Col) {
        val x0 = g.snap(x); val y0 = g.snap(y)
        g.glyph(x0, y0, x0 + ic.size, y0, x0 + ic.size, y0 + ic.size, x0, y0 + ic.size, ic.u0, ic.v0, ic.u1, ic.v1, c)
    }

    fun right(f: Font, s: String, xr: Float, y: Float, c: Col, tracking: Float = 0f) =
        draw(f, s, xr - width(f, s, tracking), y, c, tracking)

    fun center(f: Font, s: String, cx: Float, y: Float, c: Col, tracking: Float = 0f) =
        draw(f, s, cx - width(f, s, tracking) / 2f, y, c, tracking)

    /** [s] cut to [max] logical pixels with an ellipsis. */
    fun fit(f: Font, s: String, max: Float): String {
        if (width(f, s) <= max) return s
        var t = s
        while (t.isNotEmpty() && width(f, "$t…") > max) t = t.dropLast(1)
        return "$t…"
    }
}
