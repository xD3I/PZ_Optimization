package pzopt.launcher

/** The colour roles of docs/media-style.md: monochrome. White is what counts now, greys are the rest; no other hue. */
object Theme {
    val strip = Col.hex(0x000000)
    val stripText = Col.hex(0xffffff)
    val bg = Col.rgb(11, 11, 14)
    val raised = Col.rgb(24, 24, 28)        // the selected row's band
    val raisedHi = Col.rgb(34, 34, 39)      // the chosen part of a choice
    val white = Col.rgb(240, 240, 244)      // AFTER
    val grey = Col.rgb(150, 150, 156)       // BEFORE
    val caption = Col.rgb(190, 190, 196)    // CAPTION
    val dim = Col.rgb(120, 120, 126)        // descriptions, values, the foot
    val rowLine = Col.rgb(32, 32, 37)       // between rows
}

enum class Key { UP, DOWN, LEFT, RIGHT, PAGE_UP, PAGE_DOWN, HOME, END, ENTER, SPACE, ESCAPE, BACKSPACE, SEARCH, FLIP }

/** What came in since the last frame. The window's callbacks and the controller fill it, the bar empties it. */
class Input {
    var mx = -1f
    var my = -1f
    var pressed = false        // the button went down
    var released = false       // the button went up
    var down = false
    var wheel = 0f             // scroll steps (+ = up)
    val keys = ArrayList<Key>()
    /** The characters typed: only a text being edited or a search takes them. */
    val typed = StringBuilder()

    fun clear() {
        pressed = false
        released = false
        wheel = 0f
        keys.clear()
        typed.setLength(0)
    }
}
