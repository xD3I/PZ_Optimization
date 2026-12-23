package pzopt.launcher

import org.lwjgl.glfw.GLFW.*
import org.lwjgl.glfw.GLFWGamepadState
import org.lwjgl.opengl.GL
import org.lwjgl.opengl.GL11C.*
import org.lwjgl.opengl.GL30C.*
import org.lwjgl.system.MemoryStack
import org.lwjgl.system.MemoryUtil
import org.lwjgl.system.MemoryUtil.NULL
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.system.exitProcess

/**
 * PZ Optimization launcher, prototype. Runs on the game's own JRE with the game's own LWJGL
 * (GLFW + OpenGL 3.2 core + stb_truetype from Build 42's projectzomboid.jar; on Build 41 from the copy Lwjgl.kt keeps): no native file of its own, so it can
 * ship inside the Workshop item as a jar plus a .cmd / .bash starter.
 *
 * Arguments: --game <dir> (the Project Zomboid folder), --offline (no GitHub check),
 * --screenshot <png> (render offscreen to a PNG and quit), --size WxH, --scale S, --mouse x,y (screenshot hover),
 * --keys right,down,enter (screenshot: pressed one after another; up down left right enter space esc back / pgup pgdn home end,
 * click:X:Y = a click there, text:... = typed), --click x,y (short for a click at the end), --state <file> (the launcher's own settings, e.g. the worktree in use),
 * --smoke N (hidden window, the real event loop for N seconds).
 */
fun main(argv: Array<String>) {
    System.setProperty("java.awt.headless", "true")   // Java2D only rasterises the marks; GLFW owns the window
    var game: File? = null
    var shot: File? = null
    var w = 1360
    var h = 880
    var forcedScale = 0f
    var mouse: Pair<Float, Float>? = null
    val steps = ArrayList<String>()
    var offline = false
    var backups: File? = null
    var state: File? = null
    var smoke = 0.0
    var i = 0
    while (i < argv.size) {
        when (argv[i]) {
            "--game" -> game = File(argv[++i])
            "--screenshot" -> shot = File(argv[++i])
            "--size" -> argv[++i].split('x').let { w = it[0].toInt(); h = it[1].toInt() }
            "--scale" -> forcedScale = argv[++i].toFloat()
            "--mouse" -> argv[++i].split(',').let { mouse = it[0].toFloat() to it[1].toFloat() }
            "--click" -> steps += "click:" + argv[++i].replace(',', ':')
            "--keys" -> steps += argv[++i].split(',')
            "--offline" -> offline = true
            "--backups" -> backups = File(argv[++i])   // where save backups go (tests: a scratch folder)
            "--state" -> state = File(argv[++i])
            "--smoke" -> smoke = argv[++i].toDouble()   // hidden window, real loop, quit after N s
            else -> { System.err.println("unknown arg: ${argv[i]}"); exitProcess(2) }
        }
        i++
    }

    check(glfwInit()) { "glfwInit failed" }
    val dirty = java.util.concurrent.atomic.AtomicBoolean(true)     // something to draw
    val model = Model(game ?: Model.findGameDir(), offline, state) { dirty.set(true); glfwPostEmptyEvent() }
    model.worktrees.readOnly = shot != null
    model.testBackups = backups
    model.start()
    if (shot == null && smoke == 0.0) Thread({ runCatching {
        val jar = File(org.lwjgl.Version::class.java.protectionDomain.codeSource.location.toURI())
        if (jar.name == "projectzomboid.jar") Lwjgl.keep(jar, File(Model.ownFolder(model.os), "lwjgl.jar"), model.os)
    } }, "keep-lwjgl").apply { isDaemon = true }.start()

    glfwDefaultWindowHints()
    glfwWindowHint(GLFW_CONTEXT_VERSION_MAJOR, 3)
    glfwWindowHint(GLFW_CONTEXT_VERSION_MINOR, 2)
    glfwWindowHint(GLFW_OPENGL_PROFILE, GLFW_OPENGL_CORE_PROFILE)
    glfwWindowHint(GLFW_OPENGL_FORWARD_COMPAT, GLFW_TRUE)
    glfwWindowHint(GLFW_SCALE_TO_MONITOR, GLFW_TRUE)
    glfwWindowHint(GLFW_COCOA_RETINA_FRAMEBUFFER, GLFW_TRUE)
    glfwWindowHint(GLFW_VISIBLE, if (shot != null || smoke > 0) GLFW_FALSE else GLFW_TRUE)
    val win = glfwCreateWindow(w, h, "PZ Optimization", NULL, NULL)
    check(win != NULL) { "glfwCreateWindow failed (OpenGL 3.2 core needed)" }
    glfwSetWindowSizeLimits(win, 1000, 640, GLFW_DONT_CARE, GLFW_DONT_CARE)
    glfwMakeContextCurrent(win)
    glfwSwapInterval(1)
    GL.createCapabilities()
    model.gpu = "${glGetString(GL_RENDERER)} / OpenGL ${glGetString(GL_VERSION)}"
    glfwGetVideoMode(glfwGetPrimaryMonitor())?.let { model.display = "${it.width()}x${it.height()} @ ${it.refreshRate()} Hz" }
    if (shot != null) model.linksDry = true
    model.clipboard = if (shot != null) { s -> println("clipboard:\n$s") } else { s -> glfwSetClipboardString(win, s) }

    val gfx = Gfx()
    gfx.init()
    val input = Input()
    val screen = Screen(gfx, Text(gfx), input, model)
    val bar = screen.bar
    val atlas = Atlas(gfx, screen.fonts)

    // Physical pixels per logical pixel: the monitor's content scale (Retina 2, Windows 150 % = 1.5).
    fun metrics(): Triple<Int, Int, Float> = MemoryStack.stackPush().use { st ->
        val fw = st.mallocInt(1); val fh = st.mallocInt(1)
        glfwGetFramebufferSize(win, fw, fh)
        val sx = st.mallocFloat(1); val sy = st.mallocFloat(1)
        glfwGetWindowContentScale(win, sx, sy)
        Triple(fw[0], fh[0], if (forcedScale > 0f) forcedScale else maxOf(1f, sx[0]))
    }

    fun render(fbW: Int, fbH: Int, scale: Float, time: Float, dt: Float) {
        atlas.ensure(scale)
        glViewport(0, 0, fbW, fbH)
        glDisable(GL_DEPTH_TEST)
        glEnable(GL_BLEND)
        glBlendFuncSeparate(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ONE_MINUS_SRC_ALPHA)
        glClearColor(0f, 0f, 0f, 1f)
        glClear(GL_COLOR_BUFFER_BIT)
        gfx.begin(fbW / scale, fbH / scale, scale)
        screen.draw(fbW / scale, fbH / scale, time, dt)
        gfx.flush()
        input.clear()
    }

    if (shot != null) {
        // Offscreen: a hidden window's default framebuffer is undefined, so draw into our own.
        val scale = if (forcedScale > 0f) forcedScale else 1f
        val fbW = (w * scale).toInt(); val fbH = (h * scale).toInt()
        val tex = glGenTextures()
        glBindTexture(GL_TEXTURE_2D, tex)
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, fbW, fbH, 0, GL_RGBA, GL_UNSIGNED_BYTE, NULL)
        val fbo = glGenFramebuffers()
        glBindFramebuffer(GL_FRAMEBUFFER, fbo)
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, tex, 0)
        mouse?.let { input.mx = it.first; input.my = it.second }
        val deadline = System.nanoTime() + 8_000_000_000L
        while (!offline && model.latestState == "checking" && System.nanoTime() < deadline) Thread.sleep(50)
        var time = 0f
        fun frames(n: Int) = repeat(n) { render(fbW, fbH, scale, time, 1f / 60f); time += 1f / 60f }
        repeat(20) { frames(2); Thread.sleep(25) }          // what workers read (mods, sizes) arrives
        for (k in steps) {
            if (k.startsWith("click:")) {
                val (x, y) = k.substring(6).split(':').map { it.toFloat() }
                input.mx = x; input.my = y; input.pressed = true; input.down = true; frames(2)
                input.released = true; input.down = false
            } else if (k.startsWith("text:")) input.typed.append(k.substring(5))
            else input.keys += KEY_NAMES[k] ?: error("unknown key $k")
            frames(12)
            Thread.sleep(40)
        }
        repeat(20) { frames(2); Thread.sleep(25) }
        while (model.verifying) Thread.sleep(20)
        frames(4)
        val px = MemoryUtil.memAlloc(fbW * fbH * 4)
        glReadPixels(0, 0, fbW, fbH, GL_RGBA, GL_UNSIGNED_BYTE, px)
        val img = BufferedImage(fbW, fbH, BufferedImage.TYPE_INT_RGB)
        for (y in 0 until fbH) for (x in 0 until fbW) {
            val o = ((fbH - 1 - y) * fbW + x) * 4
            img.setRGB(x, y, ((px[o].toInt() and 255) shl 16) or ((px[o + 1].toInt() and 255) shl 8) or (px[o + 2].toInt() and 255))
        }
        ImageIO.write(img, "png", shot)
        println("wrote $shot (${fbW}x$fbH)")
        glfwTerminate()
        return
    }

    glfwSetCursorPosCallback(win) { wnd, x, y ->
        MemoryStack.stackPush().use { st ->
            val ww = st.mallocInt(1); val wh = st.mallocInt(1)
            glfwGetWindowSize(wnd, ww, wh)
            val (fbW, _, scale) = metrics()
            val k = fbW.toFloat() / maxOf(1, ww[0]) / scale
            input.mx = x.toFloat() * k; input.my = y.toFloat() * k; dirty.set(true)
        }
    }
    glfwSetCursorEnterCallback(win) { _, entered -> if (!entered) { input.mx = -1f; input.my = -1f }; dirty.set(true) }
    glfwSetMouseButtonCallback(win) { _, button, action, _ ->
        if (button == GLFW_MOUSE_BUTTON_LEFT) {
            if (action == GLFW_PRESS) { input.pressed = true; input.down = true }
            if (action == GLFW_RELEASE) { input.released = true; input.down = false }
            dirty.set(true)
        }
    }
    glfwSetScrollCallback(win) { _, _, dy -> input.wheel += dy.toFloat(); dirty.set(true) }
    glfwSetKeyCallback(win) { _, key, _, action, mods ->
        if (action == GLFW_RELEASE) return@glfwSetKeyCallback
        val ctrl = mods and (GLFW_MOD_CONTROL or GLFW_MOD_SUPER) != 0
        val k = when (key) {
            GLFW_KEY_UP -> Key.UP; GLFW_KEY_DOWN -> Key.DOWN; GLFW_KEY_LEFT -> Key.LEFT; GLFW_KEY_RIGHT -> Key.RIGHT
            GLFW_KEY_PAGE_UP -> Key.PAGE_UP; GLFW_KEY_PAGE_DOWN -> Key.PAGE_DOWN; GLFW_KEY_HOME -> Key.HOME; GLFW_KEY_END -> Key.END
            GLFW_KEY_TAB -> if (mods and GLFW_MOD_SHIFT != 0) Key.LEFT else Key.RIGHT
            GLFW_KEY_BACKSPACE -> Key.BACKSPACE
            // a held Enter does not run a row again and again
            GLFW_KEY_ENTER, GLFW_KEY_KP_ENTER -> Key.ENTER.takeIf { action == GLFW_PRESS }
            GLFW_KEY_SPACE -> Key.SPACE.takeIf { action == GLFW_PRESS }
            GLFW_KEY_ESCAPE -> Key.ESCAPE.takeIf { action == GLFW_PRESS }
            else -> if (bar.typing || ctrl) null else when (key) {
                GLFW_KEY_W, GLFW_KEY_K -> Key.UP; GLFW_KEY_S, GLFW_KEY_J -> Key.DOWN
                GLFW_KEY_A, GLFW_KEY_H -> Key.LEFT; GLFW_KEY_D, GLFW_KEY_L -> Key.RIGHT
                else -> null
            }
        }
        if (k != null) input.keys += k
        if (key == GLFW_KEY_F && ctrl && !bar.typing) input.keys += Key.SEARCH
        if (key == GLFW_KEY_V && ctrl) glfwGetClipboardString(win)?.lineSequence()?.firstOrNull()?.filter { it.code in 32..126 }?.let { input.typed.append(it) }
        dirty.set(true)
    }
    glfwSetCharCallback(win) { _, cp ->
        if (bar.typing) { if (cp in 32..126) input.typed.append(cp.toChar()) } else if (cp == '/'.code) input.keys += Key.SEARCH
        dirty.set(true)
    }
    glfwSetWindowRefreshCallback(win) { dirty.set(true) }
    glfwSetFramebufferSizeCallback(win) { _, _, _ -> dirty.set(true) }
    glfwSetWindowFocusCallback(win) { _, _ -> dirty.set(true) }
    val pad = Pad()
    model.onStarted = { if (model.closeOnStart) glfwSetWindowShouldClose(win, true); glfwPostEmptyEvent() }
    val hand = glfwCreateStandardCursor(GLFW_HAND_CURSOR)
    var handOn = false
    val start = glfwGetTime()
    var last = start
    var frames = 0
    var busy = 0
    // Frame cap at the monitor's refresh: vsync is off for hidden windows and on some compositors.
    val refresh = glfwGetVideoMode(glfwGetPrimaryMonitor())?.refreshRate()?.takeIf { it > 0 } ?: 60
    val minFrame = 1.0 / refresh
    var seen = 0.0
    while (!glfwWindowShouldClose(win)) {
        if (smoke > 0 && glfwGetTime() - start > smoke) break
        val now = glfwGetTime()
        // drawn when something moves, came in, or a second went by (dates, sizes, games that start and end)
        if (dirty.getAndSet(false) || bar.animating || now - seen >= 1.0) {
            seen = now
            val dt = (now - last).toFloat().coerceIn(0f, 0.05f)
            last = now
            val (fbW, fbH, scale) = metrics()
            if (fbW > 0 && fbH > 0) {
                render(fbW, fbH, scale, (now - start).toFloat(), dt)
                glfwSwapBuffers(win)
                frames++
            }
            if (bar.wantHand != handOn) { handOn = bar.wantHand; glfwSetCursor(win, if (handOn) hand else NULL) }
        }
        if (bar.animating) {
            busy++
            val spare = minFrame - (glfwGetTime() - now)
            if (spare > 0.001) Thread.sleep((spare * 1000).toLong())
            glfwPollEvents()
        } else glfwWaitEventsTimeout(if (pad.there) 0.016 else 1.0)
        // a controller has no events of its own: it is asked, while the window has the focus
        if (glfwGetWindowAttrib(win, GLFW_FOCUSED) == GLFW_TRUE && pad.read(glfwGetTime(), input.keys)) dirty.set(true)
    }
    if (smoke > 0) println("smoke: $frames frames ($busy animating) in ${"%.1f".format(glfwGetTime() - start)} s, state ${model.state}")
    glfwTerminate()
}

private val KEY_NAMES = mapOf("up" to Key.UP, "down" to Key.DOWN, "left" to Key.LEFT, "right" to Key.RIGHT, "enter" to Key.ENTER, "space" to Key.SPACE,
    "esc" to Key.ESCAPE, "back" to Key.BACKSPACE, "/" to Key.SEARCH, "pgup" to Key.PAGE_UP, "pgdn" to Key.PAGE_DOWN, "home" to Key.HOME, "end" to Key.END)

/** The controllers, as keys: d-pad and left stick move (held: again and again), A opens, B goes back, X searches, Y switches, the bumpers change section. */
private class Pad {
    private val state = GLFWGamepadState.create()
    private var held: Key? = null
    private var again = 0.0
    private var before = 0
    private var looked = -10.0
    private var pads = emptyList<Int>()
    val there get() = pads.isNotEmpty()

    fun read(now: Double, out: MutableList<Key>): Boolean {
        if (now - looked > 1.0) { looked = now; pads = (GLFW_JOYSTICK_1..GLFW_JOYSTICK_LAST).filter { glfwJoystickIsGamepad(it) } }
        var dir: Key? = null
        var buttons = 0
        for (p in pads) {
            if (!glfwGetGamepadState(p, state)) continue
            fun on(b: Int) = state.buttons(b).toInt() == GLFW_PRESS
            val x = state.axes(GLFW_GAMEPAD_AXIS_LEFT_X); val y = state.axes(GLFW_GAMEPAD_AXIS_LEFT_Y)
            dir = dir ?: when {
                on(GLFW_GAMEPAD_BUTTON_DPAD_UP) || y < -0.6f -> Key.UP
                on(GLFW_GAMEPAD_BUTTON_DPAD_DOWN) || y > 0.6f -> Key.DOWN
                on(GLFW_GAMEPAD_BUTTON_DPAD_LEFT) || on(GLFW_GAMEPAD_BUTTON_LEFT_BUMPER) || x < -0.6f -> Key.LEFT
                on(GLFW_GAMEPAD_BUTTON_DPAD_RIGHT) || on(GLFW_GAMEPAD_BUTTON_RIGHT_BUMPER) || x > 0.6f -> Key.RIGHT
                else -> null
            }
            for ((i, b) in BUTTONS.withIndex()) if (on(b.first)) buttons = buttons or (1 shl i)
        }
        val n = out.size
        if (dir != held) { held = dir; again = now + 0.35; dir?.let { out += it } }
        else if (dir != null && now >= again) { again = now + 0.07; out += dir }
        for ((i, b) in BUTTONS.withIndex()) if (buttons and (1 shl i) != 0 && before and (1 shl i) == 0) out += b.second
        before = buttons
        return out.size > n
    }

    private companion object {
        val BUTTONS = listOf(GLFW_GAMEPAD_BUTTON_A to Key.ENTER, GLFW_GAMEPAD_BUTTON_B to Key.ESCAPE, GLFW_GAMEPAD_BUTTON_X to Key.SEARCH, GLFW_GAMEPAD_BUTTON_Y to Key.FLIP)
    }
}
