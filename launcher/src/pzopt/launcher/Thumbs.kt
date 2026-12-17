package pzopt.launcher

import org.lwjgl.opengl.GL11C.*
import org.lwjgl.system.MemoryUtil
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

/**
 * Save thumbnails (the game's 256 x 256 thumb.png) in monochrome, the brand's only colour: each one's luminance goes into a
 * 256 px slot at the foot of the glyph atlas (rows 3840..4095, under the icons) and draws through the glyph path, white
 * on black. 16 slots, least recently drawn reused; an atlas rebuild (monitor scale change) uploads them again.
 */
class Thumbs(private val g: Gfx) {
    private class Slot(var key: String? = null, var used: Long = 0, var gen: Int = -1)
    private val slots = Array(16) { Slot() }
    private val failed = HashSet<String>()
    private var frame = 0L

    /** Draws [png] as a w x h image at (x, y); false when there is none (the caller draws a placeholder). */
    fun draw(png: File?, x: Float, y: Float, w: Float, h: Float, c: Col = Theme.white): Boolean {
        if (png == null || g.atlasTex == 0) return false
        val key = png.path + "@" + png.lastModified()
        if (key in failed) return false
        frame++
        var i = slots.indexOfFirst { it.key == key }
        if (i < 0 || slots[i].gen != g.atlasGen) {
            if (i < 0) i = slots.indices.minByOrNull { slots[it].used }!!
            if (!upload(png, i)) { failed += key; slots[i].key = null; return false }
            slots[i].key = key; slots[i].gen = g.atlasGen
        }
        slots[i].used = frame
        val u0 = (i * SIZE).toFloat() / g.atlasW
        val v0 = TOP.toFloat() / g.atlasH
        val u1 = ((i + 1) * SIZE).toFloat() / g.atlasW
        val v1 = (TOP + SIZE).toFloat() / g.atlasH
        val x0 = g.snap(x); val y0 = g.snap(y)
        g.glyph(x0, y0, x0 + w, y0, x0 + w, y0 + h, x0, y0 + h, u0, v0, u1, v1, c)
        return true
    }

    private fun upload(png: File, slot: Int): Boolean {
        val src = runCatching { read(png) }.getOrNull() ?: return false
        val img = BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_RGB)
        img.createGraphics().apply {
            setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
            drawImage(src, 0, 0, SIZE, SIZE, null)
            dispose()
        }
        val buf = MemoryUtil.memAlloc(SIZE * SIZE)
        for (yy in 0 until SIZE) for (xx in 0 until SIZE) {
            val p = img.getRGB(xx, yy)
            val l = 0.2126 * (p shr 16 and 255) + 0.7152 * (p shr 8 and 255) + 0.0722 * (p and 255)
            buf.put(yy * SIZE + xx, l.toInt().coerceIn(0, 255).toByte())
        }
        glBindTexture(GL_TEXTURE_2D, g.atlasTex)
        glPixelStorei(GL_UNPACK_ALIGNMENT, 1)
        glTexSubImage2D(GL_TEXTURE_2D, 0, slot * SIZE, TOP, SIZE, SIZE, GL_RED, GL_UNSIGNED_BYTE, buf)
        MemoryUtil.memFree(buf)
        return true
    }

    /** The picture, unless it is far bigger than the game's: a small file can unpack to gigabytes. */
    private fun read(png: File): BufferedImage? = ImageIO.createImageInputStream(png)?.use { s ->
        val r = ImageIO.getImageReaders(s).asSequence().firstOrNull() ?: return null
        r.input = s
        try { if (r.getWidth(0) > 2048 || r.getHeight(0) > 2048) null else r.read(0) } finally { r.dispose() }
    }

    companion object {
        const val SIZE = 256
        const val TOP = 3840
    }
}
