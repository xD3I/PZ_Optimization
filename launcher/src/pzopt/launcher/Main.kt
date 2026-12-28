package pzopt.launcher

import org.lwjgl.glfw.GLFW.*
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
 * PZ Optimization launcher: a program of its own, one executable for each system with its own Java and LWJGL (GLFW, OpenGL 3.2 core,
 * stb_truetype) inside; it needs no game to run and is not bound to a game's version (app/main.go, pack.sh).
 *
 * Arguments: --lang <en|zh-CN> (default: system language), --game <dir> (the Project Zomboid folder), --offline (no GitHub check),
 * --screenshot <png> (render offscreen to a PNG and quit), --size WxH, --scale S, --mouse x,y (screenshot hover),
 * --click x,y (screenshot: click there at frame 100; repeat it for more clicks, 12 frames apart),
 * --type text (screenshot: typed after the clicks), --state <file> (the launcher's own settings, e.g. the worktree in use),
 * --play <worktree folder> (no window: starts its game and ends with it; what a shortcut runs, see Shortcuts),
 * --smoke N (hidden window, the real event loop for N seconds).
 */
fun main(argv: Array<String>) {
    try { launcher(argv) } catch (t: Throwable) {
        // Started from a menu there is no terminal: say it in a window, keep the details in the launcher's own folder
        t.printStackTrace()
        val os = System.getProperty("os.name").lowercase()
        val f = File(Model.ownFolder(if (os.contains("win")) "windows" else if (os.contains("mac")) "macos" else "linux"), "crash.log")
        runCatching { f.parentFile.mkdirs(); f.writeText("$os ${System.getProperty("os.arch")}, Java ${System.getProperty("java.version")}\n${t.stackTraceToString()}") }
        if ("--screenshot" !in argv && "--smoke" !in argv) say(tr("The launcher cannot start: {0}\nDetails: {1}", t.message ?: t.javaClass.simpleName, f.path))
        exitProcess(1)
    }
}

/** A message of its own window. */
private fun say(text: String) {
    runCatching { org.lwjgl.util.tinyfd.TinyFileDialogs.tinyfd_messageBox("PZ Optimization", text.replace(Regex("[\"'`$]"), " "), "ok", "error", 1) }
}

private fun launcher(argv: Array<String>) {
    System.setProperty("java.awt.headless", "true")   // Java2D rasterises icons and fallback glyphs; GLFW owns the window
    var game: File? = null
    var shot: File? = null
    var w = 1360
    var h = 880
    var forcedScale = 0f
    var mouse: Pair<Float, Float>? = null
    val clicks = ArrayList<Pair<Float, Float>>()
    var offline = false
    var backups: File? = null
    var state: File? = null
    var type = ""
    var keys = emptyList<String>()
    var drag: Pair<Float, Float>? = null
    var alone = false
    var smoke = 0.0
    var live = 0
    var play: File? = null
    var i = 0
    while (i < argv.size) {
        when (argv[i]) {
            "--lang" -> Language.select(argv[++i])
            "--game" -> game = File(argv[++i])
            "--screenshot" -> shot = File(argv[++i])
            "--size" -> argv[++i].split('x').let { w = it[0].toInt(); h = it[1].toInt() }
            "--scale" -> forcedScale = argv[++i].toFloat()
            "--mouse" -> argv[++i].split(',').let { mouse = it[0].toFloat() to it[1].toFloat() }
            "--click" -> argv[++i].split(',').let { clicks += it[0].toFloat() to it[1].toFloat() }
            "--offline" -> offline = true
            "--backups" -> backups = File(argv[++i])   // where save backups go (tests: a scratch folder)
            "--state" -> state = File(argv[++i])
            "--type" -> type = argv[++i]
            "--keys" -> keys = argv[++i].split(',')    // up, down, left, right, enter, one after another after the clicks
            "--drag" -> argv[++i].split(',').let { drag = it[0].toFloat() to it[1].toFloat() }   // the last click is held and moved here
            "--no-games" -> alone = true               // as if no game runs (tests: a scratch game and home folder)
            "--live" -> live = argv[++i].toInt()       // with --screenshot: the clicks really act, and the picture is taken after so many seconds
            "--play" -> play = File(argv[++i].let { System.getenv("PZOPT_LAUNCHER_PLAY") ?: it })     // app/main.go
            "--smoke" -> smoke = argv[++i].toDouble()   // hidden window, real loop, quit after N s
            else -> { System.err.println(tr("unknown arg: {0}", argv[i])); exitProcess(2) }
        }
        i++
    }

    if (play != null) {
        val model = Model(null, true, state) {}
        model.worktrees.readOnly = true
        model.testBackups = backups
        val why = model.playAndWait(play) ?: exitProcess(0)
        System.err.println(why)
        say(why)
        exitProcess(1)
    }

    if (Language.chinese && SystemGlyphs.face == null) {
        System.err.println("No Simplified Chinese font found, falling back to English.")
        Language.select("en")
    }
    check(glfwInit()) { tr("glfwInit failed") }
    val model = Model(game, offline, state) { glfwPostEmptyEvent() }
    model.worktrees.readOnly = shot != null
    model.testBackups = backups
    if (alone) model.testGames = emptyList()
    model.start()
    glfwDefaultWindowHints()
    glfwWindowHint(GLFW_CONTEXT_VERSION_MAJOR, 3)
    glfwWindowHint(GLFW_CONTEXT_VERSION_MINOR, 2)
    glfwWindowHint(GLFW_OPENGL_PROFILE, GLFW_OPENGL_CORE_PROFILE)
    glfwWindowHint(GLFW_OPENGL_FORWARD_COMPAT, GLFW_TRUE)
    glfwWindowHint(GLFW_SCALE_TO_MONITOR, GLFW_TRUE)
    glfwWindowHint(GLFW_COCOA_RETINA_FRAMEBUFFER, GLFW_TRUE)
    glfwWindowHint(GLFW_VISIBLE, if (shot != null || smoke > 0) GLFW_FALSE else GLFW_TRUE)
    // What the desktop knows the window by: a menu entry's StartupWMClass
    glfwWindowHintString(GLFW_X11_CLASS_NAME, "pzopt-launcher")
    glfwWindowHintString(GLFW_X11_INSTANCE_NAME, "pzopt-launcher")
    glfwWindowHintString(GLFW_WAYLAND_APP_ID, "pzopt-launcher")
    val win = glfwCreateWindow(w, h, "PZ Optimization", NULL, NULL)
    check(win != NULL) { tr("glfwCreateWindow failed (OpenGL 3.2 core needed)") }
    glfwSetWindowSizeLimits(win, 1240, 860, GLFW_DONT_CARE, GLFW_DONT_CARE)
    glfwMakeContextCurrent(win)
    glfwSwapInterval(1)
    GL.createCapabilities()
    model.gpu = "${glGetString(GL_RENDERER)} / OpenGL ${glGetString(GL_VERSION)}"
    glfwGetVideoMode(glfwGetPrimaryMonitor())?.let { model.display = "${it.width()}x${it.height()} @ ${it.refreshRate()} Hz" }
    if (shot != null && live == 0) model.linksDry = true
    model.clipboard = if (shot != null) { s -> println("clipboard:\n$s") } else { s -> glfwSetClipboardString(win, s) }

    if (shot == null) model.pasted = { glfwGetClipboardString(win) ?: "" }

    if (glfwGetPlatform() == GLFW_PLATFORM_WIN32 || glfwGetPlatform() == GLFW_PLATFORM_X11) windowIcon(win)

    val gfx = Gfx()
    gfx.init()
    val ui = Ui(gfx, Text(gfx))
    val screen = Screen(ui, model)
    val atlas = Atlas(gfx, screen.fonts, screen.icons)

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
        ui.beginFrame(dt)
        gfx.begin(fbW / scale, fbH / scale, scale)
        screen.draw(fbW / scale, fbH / scale, time)
        gfx.flush()
        ui.endFrame()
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
        if (clicks.isEmpty()) mouse?.let { ui.mx = it.first; ui.my = it.second }
        val deadline = System.nanoTime() + 8_000_000_000L
        while (!offline && model.latestState == "checking" && System.nanoTime() < deadline) Thread.sleep(50)
        var time = 0f
        val lastClick = 100 + 12 * maxOf(0, clicks.size - 1)
        repeat(lastClick + 50 + 6 * keys.size) { f ->
            for ((k, c) in clicks.withIndex()) {
                val at = 100 + 12 * k
                if (f == at && live > 0) Thread.sleep(2000)          // what the page before it looks up is there
                if (f == at) { ui.mx = c.first; ui.my = c.second; ui.pressed = true; ui.down = true }
                if (f == at + 2) if (drag != null && k == clicks.size - 1) { ui.mx = drag!!.first; ui.my = drag!!.second } else { ui.released = true; ui.down = false }
            }
            if (clicks.isNotEmpty() && f == lastClick + 4) mouse?.let { ui.mx = it.first; ui.my = it.second }   // --mouse = where the pointer goes after the clicks
            keys.getOrNull((f - lastClick - 8) / 6)?.takeIf { f >= lastClick + 8 && (f - lastClick - 8) % 6 == 0 }?.let {
                when (it) { "up" -> ui.stepY = -1; "down" -> ui.stepY = 1; "left" -> ui.stepX = -1; "right" -> ui.stepX = 1; "enter" -> ui.enter = true }
            }
            if (f == lastClick + 6) ui.typed.append(type)
            if (f == lastClick + 10) while (model.verifying) Thread.sleep(20)   // let a clicked Verify finish
            if (f > 90) while (model.menu.busy || screen.busy) Thread.sleep(5)
            render(fbW, fbH, scale, time, 1f / 60f); time += 1f / 60f
            if (f % 5 == 0) Thread.sleep(25)          // what workers read (mods, sizes) arrives
        }
        repeat(live * 20) { render(fbW, fbH, scale, time, 0.05f); time += 0.05f; Thread.sleep(50) }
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
            ui.mx = x.toFloat() * k; ui.my = y.toFloat() * k
        }
    }
    glfwSetCursorEnterCallback(win) { _, entered -> if (!entered) { ui.mx = -1f; ui.my = -1f } }
    glfwSetMouseButtonCallback(win) { _, button, action, _ ->
        if (button == GLFW_MOUSE_BUTTON_LEFT) {
            if (action == GLFW_PRESS) { ui.pressed = true; ui.down = true }
            if (action == GLFW_RELEASE) { ui.released = true; ui.down = false }
        }
    }
    glfwSetScrollCallback(win) { _, _, dy -> ui.wheel += dy.toFloat() }
    glfwSetKeyCallback(win) { _, key, _, action, mods ->
        if (action == GLFW_PRESS && key == GLFW_KEY_ESCAPE) ui.escape = true
        if (action == GLFW_PRESS && (key == GLFW_KEY_ENTER || key == GLFW_KEY_KP_ENTER)) ui.enter = true
        if (action != GLFW_RELEASE && key == GLFW_KEY_BACKSPACE) ui.backspace++
        if (action != GLFW_RELEASE) when (key) {
            GLFW_KEY_LEFT -> ui.stepX--
            GLFW_KEY_RIGHT -> ui.stepX++
            GLFW_KEY_UP -> ui.stepY--
            GLFW_KEY_DOWN -> ui.stepY++
        }
        if (action != GLFW_RELEASE && key == GLFW_KEY_V && mods and (GLFW_MOD_CONTROL or GLFW_MOD_SUPER) != 0)
            glfwGetClipboardString(win)?.lineSequence()?.firstOrNull()?.filter { Language.accepts(it.code) }?.let { ui.typed.append(it) }
        if (action != GLFW_RELEASE && key == GLFW_KEY_TAB && mods and GLFW_MOD_CONTROL != 0)
            ui.tabStep = if (mods and GLFW_MOD_SHIFT != 0) -1 else 1
    }
    glfwSetCharCallback(win) { _, cp -> if (Language.accepts(cp)) ui.typed.append(cp.toChar()) }
    model.quit = { glfwSetWindowShouldClose(win, true); glfwPostEmptyEvent() }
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
    while (!glfwWindowShouldClose(win)) {
        if (smoke > 0 && glfwGetTime() - start > smoke) break
        val now = glfwGetTime()
        val dt = (now - last).toFloat().coerceIn(0f, 0.1f)
        last = now
        val (fbW, fbH, scale) = metrics()
        if (fbW > 0 && fbH > 0) {
            render(fbW, fbH, scale, (now - start).toFloat(), dt)
            glfwSwapBuffers(win)
            frames++
        }
        if (ui.wantHand != handOn) { handOn = ui.wantHand; glfwSetCursor(win, if (handOn) hand else NULL) }
        // Idle at zero frames: draw only while something animates or an event arrives.
        if (ui.animating) busy++
        val spare = minFrame - (glfwGetTime() - now)
        if (spare > 0.001 && ui.animating) Thread.sleep((spare * 1000).toLong())
        if (ui.animating || ui.pressed || ui.released) glfwPollEvents() else glfwWaitEventsTimeout(1.0)
    }
    if (smoke > 0) println("smoke: $frames frames ($busy animating) in ${"%.1f".format(glfwGetTime() - start)} s, state ${model.state}")
    glfwTerminate()
}

/** The icon in the task bar and the window's corner; Wayland and macOS take it from the menu entry. */
private fun windowIcon(win: Long) {
    runCatching {
        val src = ImageIO.read(Model::class.java.getResource("/icons/icon.png")!!)
        val bufs = ArrayList<java.nio.ByteBuffer>()
        org.lwjgl.glfw.GLFWImage.malloc(2).use { imgs ->
            for ((k, n) in listOf(64, 24).withIndex()) {
                val im = BufferedImage(n, n, BufferedImage.TYPE_INT_ARGB)
                im.createGraphics().apply { drawImage(src.getScaledInstance(n, n, java.awt.Image.SCALE_AREA_AVERAGING), 0, 0, null); dispose() }
                val b = MemoryUtil.memAlloc(n * n * 4).also { bufs += it }
                for (y in 0 until n) for (x in 0 until n) { val c = im.getRGB(x, y); b.put((c shr 16).toByte()).put((c shr 8).toByte()).put(c.toByte()).put((c ushr 24).toByte()) }
                b.flip()
                imgs.position(k).width(n).height(n).pixels(b)
            }
            glfwSetWindowIcon(win, imgs.position(0))
        }
        bufs.forEach(MemoryUtil::memFree)
    }
}
