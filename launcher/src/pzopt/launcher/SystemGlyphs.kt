package pzopt.launcher

import org.lwjgl.opengl.GL11C.*
import org.lwjgl.stb.STBTTPackedchar
import org.lwjgl.system.MemoryStack
import java.awt.Color
import java.awt.Font as SystemFont
import java.awt.RenderingHints
import java.awt.font.FontRenderContext
import java.awt.image.BufferedImage
import java.awt.image.DataBufferByte
import kotlin.math.roundToInt

/** Unpacked characters use an installed font. No font files are downloaded or copied. */
internal class SystemGlyphs(private val gfx: Gfx, private var y: Int, private val limit: Int) {
    companion object {
        val face: SystemFont? by lazy {
            runCatching {
                val names = listOf("Microsoft YaHei UI", "Microsoft YaHei", "PingFang SC", "Noto Sans CJK SC",
                    "Source Han Sans SC", "WenQuanYi Micro Hei", "SansSerif")
                names.asSequence().map { SystemFont(it, SystemFont.PLAIN, 12) }
                    .firstOrNull { it.family != "Dialog" && it.canDisplayUpTo("简体中文设置") == -1 }
            }.getOrNull()
        }
    }

    private val fonts = HashMap<Int, SystemFont>()
    private val cache = HashMap<Long, STBTTPackedchar>()
    private val context = FontRenderContext(null, true, false)
    private var x = 2
    private var shelf = 0
    var full = false
        private set

    // Pack below the last Latin glyph, stopping before the icons. Rebuild at a frame boundary if full.
    fun glyph(f: Font, cp: Int): STBTTPackedchar? {
        val base = face ?: return null
        val px = (f.size * gfx.scale).roundToInt().coerceAtLeast(1)
        val key = (px.toLong() shl 32) or cp.toLong()
        cache[key]?.let { return it }
        if (full || !base.canDisplay(cp)) return null
        val font = fonts.getOrPut(px) { base.deriveFont(px.toFloat()) }
        val vector = font.createGlyphVector(context, String(Character.toChars(cp)))
        val b = vector.getPixelBounds(context, 0f, 0f)
        val advance = vector.logicalBounds.width.toFloat()
        if (x + b.width + 2 > gfx.atlasW) { x = 2; y += shelf + 2; shelf = 0 }
        if (y + b.height + 2 > limit) { full = true; return null }
        if (b.width > 0 && b.height > 0) {
            val image = BufferedImage(b.width, b.height, BufferedImage.TYPE_BYTE_GRAY)
            val pen = image.createGraphics()
            try {
                pen.color = Color.WHITE
                pen.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
                pen.drawGlyphVector(vector, -b.x.toFloat(), -b.y.toFloat())
            } finally { pen.dispose() }
            val data = (image.raster.dataBuffer as DataBufferByte).data
            MemoryStack.stackPush().use { stack ->
                val pixels = stack.malloc(data.size).put(data).flip()
                glBindTexture(GL_TEXTURE_2D, gfx.atlasTex)
                glPixelStorei(GL_UNPACK_ALIGNMENT, 1)
                glTexSubImage2D(GL_TEXTURE_2D, 0, x, y, b.width, b.height, GL_RED, GL_UNSIGNED_BYTE, pixels)
            }
        }
        val left = b.x.toFloat()
        val top = b.y + (px * 0.36f - f.cap * gfx.scale / 2).roundToInt().toFloat()
        val p = STBTTPackedchar.create().set(x.toShort(), y.toShort(), (x + b.width).toShort(), (y + b.height).toShort(),
            left, top, advance, left + b.width, top + b.height)
        x += b.width + 2
        shelf = maxOf(shelf, b.height)
        cache[key] = p
        return p
    }
}
