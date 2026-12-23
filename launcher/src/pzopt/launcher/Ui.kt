package pzopt.launcher

import kotlin.math.abs
import kotlin.math.exp

/**
 * The README / Workshop card template (harness/efficiency-anim.py, feature-list-card.py): monochrome, square,
 * hairlines. White is ours, grey is stock; no other hue.
 */
object Theme {
    val strip = Col.hex(0x000000)
    val stripText = Col.hex(0xffffff)
    val bg = Col.hex(0x000000)              // every surface is black: hairlines part them, a fill only marks what is chosen or pointed at
    val raised = Col.rgb(24, 24, 28)        // the highlighted row of the mods table
    val raisedHi = Col.rgb(34, 34, 39)
    val white = Col.rgb(240, 240, 244)      // AFTER: ours, names, values
    val grey = Col.rgb(150, 150, 156)       // BEFORE: stock
    val caption = Col.rgb(190, 190, 196)    // CAPTION: heads, column titles
    val dim = Col.rgb(120, 120, 126)        // descriptions, footers
    val rule = Col.rgb(60, 60, 66)          // the rule under a head
    val rowLine = Col.rgb(32, 32, 37)       // between rows
    val ink = Col.rgb(11, 11, 14)           // text on white
}

/** Immediate-mode input + per-widget animation state. */
class Ui(val g: Gfx, val t: Text) {
    var mx = -1f
    var my = -1f
    var pressed = false        // button went down this frame
    var released = false       // button went up this frame
    var down = false
    var dt = 0f
    var animating = false      // some value still moving: keep drawing frames
    var wantHand = false
    var wheel = 0f             // scroll steps this frame (+ = up)
    var escape = false         // Escape pressed this frame
    val typed = StringBuilder() // characters typed this frame
    var backspace = 0          // backspaces this frame (held: repeats)
    var enter = false          // Enter pressed this frame
    var stepX = 0              // arrow keys this frame: right +1, left -1 (held: repeats)
    var stepY = 0              // down +1, up -1
    var tabStep = 0            // Ctrl+Tab (+1) / Ctrl+Shift+Tab (-1) this frame
    var modal = false          // a popup is open: only controls drawn while inPopup take the pointer
    var inPopup = false
    private var active: String? = null
    private val anim = HashMap<String, Float>()

    fun beginFrame(dt: Float) {
        this.dt = dt
        animating = false
        wantHand = false
    }

    fun endFrame() {
        if (released) active = null
        pressed = false
        released = false
        wheel = 0f
        escape = false
        tabStep = 0
        stepX = 0
        stepY = 0
        typed.setLength(0)
        backspace = 0
        enter = false
    }

    fun hit(x: Float, y: Float, w: Float, h: Float) = mx >= x && mx < x + w && my >= y && my < y + h

    /** Returns (hover 0..1 eased, clicked this frame). */
    fun interact(id: String, x: Float, y: Float, w: Float, h: Float, enabled: Boolean = true): Pair<Float, Boolean> {
        val over = enabled && hit(x, y, w, h) && (!modal || inPopup)
        if (over) wantHand = true
        if (over && pressed) active = id
        val click = over && released && active == id
        val hov = ease("$id.h", if (over) 1f else 0f)
        return hov to click
    }

    fun isActive(id: String) = active == id && down

    /** Puts a named value somewhere (the start of an ease: a popup fading in from 0). */
    fun set(id: String, v: Float) { anim[id] = v }

    /** Exponential approach of a named value to [target]. */
    fun ease(id: String, target: Float, speed: Float = 16f): Float {
        val cur = anim[id] ?: target
        var n = cur + (target - cur) * (1f - exp(-speed * dt))
        if (abs(n - target) < 0.002f) n = target else animating = true
        anim[id] = n
        return n
    }
}
