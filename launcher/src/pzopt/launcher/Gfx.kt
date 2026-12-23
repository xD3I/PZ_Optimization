package pzopt.launcher

import org.lwjgl.opengl.GL11C.*
import org.lwjgl.opengl.GL15C.*
import org.lwjgl.opengl.GL20C.*
import org.lwjgl.opengl.GL30C.*
import org.lwjgl.system.MemoryUtil
import java.nio.FloatBuffer
import kotlin.math.round

/** An sRGB colour, components 0..1. */
data class Col(val r: Float, val g: Float, val b: Float, val a: Float = 1f) {
    fun a(alpha: Float) = Col(r, g, b, a * alpha)
    fun mix(o: Col, t: Float) = Col(r + (o.r - r) * t, g + (o.g - g) * t, b + (o.b - b) * t, a + (o.a - a) * t)

    companion object {
        fun rgb(r: Int, g: Int, b: Int, a: Float = 1f) = Col(r / 255f, g / 255f, b / 255f, a)
        fun hex(rgb: Int, a: Float = 1f) =
            Col(((rgb shr 16) and 255) / 255f, ((rgb shr 8) and 255) / 255f, (rgb and 255) / 255f, a)
    }
}

/**
 * One batched draw for the whole UI: every vertex carries its own primitive kind, so rounded panels, hairline
 * rings, soft glows and glyphs from the font atlas go out in a single GL draw call per frame.
 * Coordinates are logical pixels (top-left origin); [scale] is physical pixels per logical pixel.
 */
class Gfx {
    private val stride = 15                  // pos2 uv2 col4 local2 half2 radius kind param
    private val maxVerts = 6 * 40_000
    private val data: FloatBuffer = MemoryUtil.memAllocFloat(maxVerts * stride)
    private var verts = 0
    private var prog = 0
    private var vao = 0
    private var vbo = 0
    private var uView = 0
    private var uTex = 0
    private var uMap = 0
    private var mapTex = 0
    var atlasTex = 0
    var atlasW = 1
    var atlasH = 1
    var atlasGen = 0
    var viewW = 1f
    var viewH = 1f
    var scale = 1f

    fun init() {
        prog = program(VERT, FRAG)
        uView = glGetUniformLocation(prog, "uView")
        uTex = glGetUniformLocation(prog, "uTex")
        uMap = glGetUniformLocation(prog, "uMap")
        mapTex = glGenTextures()
        picture(ByteArray(1), 1, 1)
        vao = glGenVertexArrays()
        glBindVertexArray(vao)
        vbo = glGenBuffers()
        glBindBuffer(GL_ARRAY_BUFFER, vbo)
        glBufferData(GL_ARRAY_BUFFER, (maxVerts * stride * 4).toLong(), GL_STREAM_DRAW)
        val sizes = intArrayOf(2, 2, 4, 2, 2, 3)
        var off = 0
        for ((i, n) in sizes.withIndex()) {
            glEnableVertexAttribArray(i)
            glVertexAttribPointer(i, n, GL_FLOAT, false, stride * 4, (off * 4).toLong())
            off += n
        }
    }

    fun begin(w: Float, h: Float, s: Float) {
        viewW = w; viewH = h; scale = s
        verts = 0
        data.clear()
    }

    /** Snap a logical coordinate to the physical pixel grid. */
    fun snap(v: Float) = round(v * scale) / scale

    private fun ensure(n: Int) {
        if (verts + n > maxVerts) flush()
    }

    private fun v(x: Float, y: Float, u: Float, w: Float, c: Col, lx: Float, ly: Float, hw: Float, hh: Float,
                  r: Float, kind: Float, p: Float) {
        data.put(x).put(y).put(u).put(w).put(c.r).put(c.g).put(c.b).put(c.a)
            .put(lx).put(ly).put(hw).put(hh).put(r).put(kind).put(p)
        verts++
    }

    private fun shape(x: Float, y: Float, w: Float, h: Float, c: Col, r: Float, kind: Float, p: Float) {
        if (c.a <= 0.001f || w <= 0f || h <= 0f) return
        ensure(6)
        val pad = if (kind == 3f) p * 1.6f else 1.5f
        val hw = w / 2f; val hh = h / 2f; val cx = x + hw; val cy = y + hh
        val x0 = x - pad; val y0 = y - pad; val x1 = x + w + pad; val y1 = y + h + pad
        val rr = r.coerceAtMost(minOf(hw, hh))
        fun corner(px: Float, py: Float) = v(px, py, 0f, 0f, c, px - cx, py - cy, hw, hh, rr, kind, p)
        corner(x0, y0); corner(x1, y0); corner(x1, y1)
        corner(x0, y0); corner(x1, y1); corner(x0, y1)
    }

    fun rect(x: Float, y: Float, w: Float, h: Float, c: Col, r: Float = 0f) = shape(x, y, w, h, c, r, 0f, 0f)
    fun ring(x: Float, y: Float, w: Float, h: Float, c: Col, r: Float = 0f, width: Float = 1f) =
        shape(x, y, w, h, c, r, 2f, width)
    fun glow(x: Float, y: Float, w: Float, h: Float, c: Col, r: Float, blur: Float) = shape(x, y, w, h, c, r, 3f, blur)

    /** A glyph quad; corners given explicitly so rotated text uses the same path. */
    fun glyph(ax: Float, ay: Float, bx: Float, by: Float, cx: Float, cy: Float, dx: Float, dy: Float,
              u0: Float, v0: Float, u1: Float, v1: Float, c: Col) {
        ensure(6)
        v(ax, ay, u0, v0, c, 0f, 0f, 0f, 0f, 0f, 1f, 0f)
        v(bx, by, u1, v0, c, 0f, 0f, 0f, 0f, 0f, 1f, 0f)
        v(cx, cy, u1, v1, c, 0f, 0f, 0f, 0f, 0f, 1f, 0f)
        v(ax, ay, u0, v0, c, 0f, 0f, 0f, 0f, 0f, 1f, 0f)
        v(cx, cy, u1, v1, c, 0f, 0f, 0f, 0f, 0f, 1f, 0f)
        v(dx, dy, u0, v1, c, 0f, 0f, 0f, 0f, 0f, 1f, 0f)
    }

    /** The one grey picture beside the atlas (the map of HOME): [w] x [h] luminance. Drawn by [image]. */
    fun picture(px: ByteArray, w: Int, h: Int) {
        flush()                                   // what was queued shows the picture before
        val buf = MemoryUtil.memAlloc(w * h)
        buf.put(px, 0, w * h).flip()
        glActiveTexture(GL_TEXTURE1)
        glBindTexture(GL_TEXTURE_2D, mapTex)
        glPixelStorei(GL_UNPACK_ALIGNMENT, 1)
        glTexImage2D(GL_TEXTURE_2D, 0, GL_R8, w, h, 0, GL_RED, GL_UNSIGNED_BYTE, buf)
        for ((k, v) in listOf(GL_TEXTURE_MIN_FILTER to GL_LINEAR, GL_TEXTURE_MAG_FILTER to GL_LINEAR, GL_TEXTURE_WRAP_S to GL_CLAMP_TO_EDGE, GL_TEXTURE_WRAP_T to GL_CLAMP_TO_EDGE)) glTexParameteri(GL_TEXTURE_2D, k, v)
        glActiveTexture(GL_TEXTURE0)
        MemoryUtil.memFree(buf)
    }

    fun image(x: Float, y: Float, w: Float, h: Float) {
        ensure(6)
        val x0 = snap(x); val y0 = snap(y)
        fun c(px: Float, py: Float, u: Float, w: Float) = v(px, py, u, w, Theme.white, 0f, 0f, 0f, 0f, 0f, 4f, 0f)
        c(x0, y0, 0f, 0f); c(x0 + w, y0, 1f, 0f); c(x0 + w, y0 + h, 1f, 1f)
        c(x0, y0, 0f, 0f); c(x0 + w, y0 + h, 1f, 1f); c(x0, y0 + h, 0f, 1f)
    }

    fun flush() {
        if (verts == 0) return
        data.flip()
        glUseProgram(prog)
        glUniform2f(uView, viewW, viewH)
        glUniform1i(uTex, 0)
        glUniform1i(uMap, 1)
        glActiveTexture(GL_TEXTURE1)
        glBindTexture(GL_TEXTURE_2D, mapTex)
        glActiveTexture(GL_TEXTURE0)
        glBindTexture(GL_TEXTURE_2D, atlasTex)
        glBindVertexArray(vao)
        glBindBuffer(GL_ARRAY_BUFFER, vbo)
        glBufferSubData(GL_ARRAY_BUFFER, 0L, data)
        glDrawArrays(GL_TRIANGLES, 0, verts)
        data.clear()
        verts = 0
    }

    private fun program(vs: String, fs: String): Int {
        fun sh(type: Int, src: String): Int {
            val s = glCreateShader(type)
            glShaderSource(s, src)
            glCompileShader(s)
            if (glGetShaderi(s, GL_COMPILE_STATUS) == 0) error("shader: " + glGetShaderInfoLog(s))
            return s
        }
        val p = glCreateProgram()
        glAttachShader(p, sh(GL_VERTEX_SHADER, vs))
        glAttachShader(p, sh(GL_FRAGMENT_SHADER, fs))
        listOf("aPos", "aUv", "aCol", "aLocal", "aHalf", "aMisc").forEachIndexed { i, n -> glBindAttribLocation(p, i, n) }
        glBindFragDataLocation(p, 0, "frag")
        glLinkProgram(p)
        if (glGetProgrami(p, GL_LINK_STATUS) == 0) error("link: " + glGetProgramInfoLog(p))
        return p
    }

    companion object {
        // GLSL 1.50 = the GL 3.2 core profile, the newest macOS offers next to Linux and Windows.
        private const val VERT = """#version 150
in vec2 aPos; in vec2 aUv; in vec4 aCol; in vec2 aLocal; in vec2 aHalf; in vec3 aMisc;
uniform vec2 uView;
out vec2 vUv; out vec4 vCol; out vec2 vLocal; flat out vec2 vHalf; flat out vec3 vMisc;
void main() {
    vUv = aUv; vCol = aCol; vLocal = aLocal; vHalf = aHalf; vMisc = aMisc;
    gl_Position = vec4(aPos.x / uView.x * 2.0 - 1.0, 1.0 - aPos.y / uView.y * 2.0, 0.0, 1.0);
}"""
        private const val FRAG = """#version 150
uniform sampler2D uTex;
uniform sampler2D uMap;
in vec2 vUv; in vec4 vCol; in vec2 vLocal; flat in vec2 vHalf; flat in vec3 vMisc;
out vec4 frag;
float box(vec2 p, vec2 b, float r) {
    vec2 q = abs(p) - b + vec2(r);
    return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;
}
void main() {
    float kind = vMisc.y;
    if (kind > 3.5) { frag = vec4(vec3(texture(uMap, vUv).r), vCol.a); return; }
    float a;
    if (kind > 0.5 && kind < 1.5) {
        a = pow(texture(uTex, vUv).r, 0.82);           // light text on black reads thin at linear coverage
    } else {
        float d = box(vLocal, vHalf, vMisc.x);
        float fw = max(fwidth(d), 1e-4);
        if (kind < 0.5) {
            a = clamp(0.5 - d / fw, 0.0, 1.0);
        } else if (kind < 2.5) {
            a = clamp(0.5 - d / fw, 0.0, 1.0) - clamp(0.5 - (d + vMisc.z) / fw, 0.0, 1.0);
        } else {
            a = 1.0 - smoothstep(-vMisc.z * 0.4, vMisc.z, d);
            a *= a;
        }
    }
    frag = vec4(vCol.rgb, vCol.a * a);
}"""
    }
}
