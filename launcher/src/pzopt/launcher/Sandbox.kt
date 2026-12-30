package pzopt.launcher

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/**
 * A worktree's game inside bubblewrap (Linux, started without Steam). A mod or a server that gets code to run in the game
 * finds an empty home folder, its own processes and one folder it can write:
 *
 *     read only   the worktree's game/ and Zomboid/mods/ (what runs at the next start), /usr, /etc, /sys
 *     writable    the worktree's Zomboid/ (with mods/default.txt) and cache/ (as ~/.cache: the driver's shader cache)
 *     devices     the GPU and game controllers; never a keyboard, which members of the input group could read
 *     sockets     Wayland and PulseAudio; X11 only when the worktree allows it or there is nothing else
 *     gone        the rest of the home folder, other processes, the session bus, the launcher's environment variables
 *
 * It does not filter system calls, and with the network on the game reaches the local network and this PC's own servers.
 */
object Sandbox {
    /** The first existing bwrap; null = not installed. */
    private val bwrap: File? by lazy {
        listOf("/usr/bin/bwrap", "/usr/local/bin/bwrap", "/bin/bwrap", "/run/current-system/sw/bin/bwrap").map(::File).firstOrNull { it.canExecute() }
    }

    /** bwrap's options that newer versions have. */
    private val help: String by lazy { runCatching { output(listOf(bwrap!!.path, "--help")).second }.getOrDefault("") }

    /** Why this PC cannot run the sandbox, or null. Starts a small program in one, so call it from a worker. */
    fun problem(): String? {
        val b = bwrap ?: return tr("bubblewrap is not installed (package bubblewrap)")
        return try {
            val (exit, out) = output(listOf(b.path) + isolation() + system(false) + listOf("--", "/bin/sh", "-c", "exit 0"))
            if (exit == 0) null else tr("bubblewrap does not work here: {0}", out.trim().lines().lastOrNull().orEmpty().ifEmpty { tr("exit {0}", exit) })
        } catch (t: Throwable) {
            tr("bubblewrap does not start: {0}", t.message)
        }
    }

    private fun output(cmd: List<String>): Pair<Int, String> {
        val p = ProcessBuilder(cmd).redirectErrorStream(true).start()
        p.outputStream.close()
        if (!p.waitFor(10, TimeUnit.SECONDS)) { p.destroyForcibly(); return -1 to tr("no answer") }
        return p.exitValue() to p.inputStream.readBytes().decodeToString()
    }

    /**
     * The command that runs [exe] with [args] for [w] (its game folder is [game]), and the environment for it in [env], which
     * loses everything that is not on the list below. [preload] and [libraries] are LD_PRELOAD and LD_LIBRARY_PATH for the game alone.
     */
    fun command(w: Worktree, game: File, exe: File, args: List<String>, libraries: String, preload: String, env: MutableMap<String, String>): List<String> {
        val home = System.getProperty("user.home")
        val runtime = env["XDG_RUNTIME_DIR"]?.let(::File)?.takeIf { it.isDirectory }
        val wayland = env["WAYLAND_DISPLAY"]?.takeIf { it.isNotEmpty() }?.let { if (it.startsWith("/")) File(it) else File(runtime, it) }?.takeIf { it.exists() }
        val useX11 = w.x11 || wayland == null || !playsOnWayland(game)
        val a = ArrayList<String>()
        fun ro(f: File) { a += listOf("--ro-bind", f.path, f.path) }
        fun rw(f: File, at: String = f.path) { a += listOf("--bind", f.path, at) }

        a += bwrap!!.path
        a += isolation()
        if (!w.network) a += "--unshare-net"
        a += system(w.network)
        for (d in devices()) a += listOf("--dev-bind", d.path, d.path)

        // an empty home folder; the driver's shader cache is kept beside the worktree's Zomboid/, where the launcher never looks
        a += listOf("--tmpfs", home)
        rw(File(w.dir, "cache").apply { mkdirs() }, "$home/.cache")

        if (runtime != null) {
            a += listOf("--perms", "0700", "--tmpfs", runtime.path)
            File(runtime, "pulse/native").takeIf { it.exists() }?.let(::ro)
        }
        if (wayland != null) ro(wayland)
        if (useX11) {
            Regex("^(?:unix)?:(\\d+)").find(env["DISPLAY"].orEmpty())?.let { File("/tmp/.X11-unix/X${it.groupValues[1]}") }?.takeIf { it.exists() }?.let(::ro)
            val cookie = File(env["XAUTHORITY"] ?: "$home/.Xauthority")
            if (cookie.isFile) { ro(cookie); env["XAUTHORITY"] = cookie.path }
        } else {
            env.remove("DISPLAY"); env.remove("XAUTHORITY")
            // the game opens an X11 window unless told otherwise
            env["JAVA_TOOL_OPTIONS"] = listOfNotNull(env["JAVA_TOOL_OPTIONS"]?.ifEmpty { null }, "-Dzomboid.wayland=1").joinToString(" ")
        }

        // the worktree: what the next start runs stays read only
        val mods = File(w.zomboid, "mods").apply { mkdirs() }
        val list = File(mods, "default.txt")
        if (!list.exists()) list.createNewFile()
        ro(game)
        exe.parentFile.takeIf { it != game }?.let(::ro)          // a native image, beside the game
        rw(w.zomboid)
        ro(mods)
        rw(list)   // the mods switched on: the game writes it in place

        env.keys.retainAll { k -> k in KEEP || KEEP_PREFIX.any { k.startsWith(it) } }
        env["HOME"] = home
        env["PATH"] = "$game/jre64/bin:/usr/local/bin:/usr/bin:/bin" + (if (File("/run/current-system/sw/bin").isDirectory) ":/run/current-system/sw/bin" else "")
        // a native image reads no JAVA_TOOL_OPTIONS
        val own = if (exe.parentFile == game) emptyList() else env.remove("JAVA_TOOL_OPTIONS").orEmpty().split(' ').filter { it.startsWith("-D") }
        a += listOf("--chdir", game.path, "--", "/bin/sh", "-c", INIT, "game", libraries, preload, exe.path)
        return a + own + args
    }

    /** [cmd], run in [dir] without network or home folder: it sees [read] and the system, and writes only [write] (see Native: the builder runs mods' code). */
    fun tool(cmd: List<String>, dir: File, read: List<File>, write: File): List<String> {
        val a = ArrayList(listOf(bwrap!!.path) + isolation() + "--die-with-parent" + "--unshare-net" + system(false) + listOf("--tmpfs", System.getProperty("user.home")))
        for (f in read.filter { it.exists() }.distinct()) a += listOf("--ro-bind", f.path, f.path)
        a += listOf("--bind", write.path, write.path, "--chdir", dir.path, "--")
        return a + cmd
    }

    /** Own users, processes, shared memory and host name; no way to make another user namespace inside; no terminal. */
    private fun isolation() = listOf("--unshare-user", "--unshare-pid", "--unshare-ipc", "--unshare-uts", "--unshare-cgroup-try", "--new-session", "--as-pid-1") +
        (if ("--disable-userns" in help) listOf("--disable-userns") else emptyList())

    /** The system, read only, with fresh /proc, /dev and /tmp. */
    private fun system(network: Boolean): List<String> {
        val a = ArrayList<String>()
        for (d in listOf("/usr", "/etc", "/sys", "/nix/store", "/run/current-system", "/run/opengl-driver", "/run/opengl-driver-32"))
            if (File(d).exists()) a += listOf("--ro-bind", d, d)
        for (n in listOf("/bin", "/sbin", "/lib", "/lib32", "/lib64", "/libx32")) {
            val p = Path.of(n)
            if (Files.isSymbolicLink(p)) a += listOf("--symlink", Files.readSymbolicLink(p).toString(), n)
            else if (Files.isDirectory(p)) a += listOf("--ro-bind", n, n)
        }
        // systemd-resolved and NetworkManager keep the real file under /run
        if (network) runCatching { Path.of("/etc/resolv.conf").toRealPath() }.getOrNull()?.takeIf { !it.startsWith("/etc") && !it.startsWith("/usr") }
            ?.let { a += listOf("--ro-bind", "$it", "$it") }
        return a + listOf("--proc", "/proc", "--dev", "/dev", "--tmpfs", "/tmp")
    }

    /** The GPU's and the controllers' device files. */
    private fun devices(): List<File> {
        val gpu = listOf(File("/dev/dri")) + (File("/dev").listFiles { f -> f.name.startsWith("nvidia") } ?: emptyArray()).sorted()
        val input = File("/dev/input")
        val pads = (File("/sys/class/input").listFiles { f -> f.name.matches(Regex("js\\d+")) } ?: emptyArray())
            .flatMap { js -> listOf(js.name) + (File(js, "device").list()?.filter { it.startsWith("event") } ?: emptyList()) }.map { File(input, it) }
        // The whole folder lets a controller plugged in later work. Where this user can read other devices too (the input
        // group), that would hand over every key typed anywhere: then only the controllers that are there now.
        val others = (input.listFiles { f -> f.name.startsWith("event") } ?: emptyArray()).filter { it !in pads }
        return (gpu + if (others.any { it.canRead() }) pads else listOf(input)).filter { it.exists() }
    }

    /** Can [game] open a Wayland window (Build 42 from some version on)? */
    private fun playsOnWayland(game: File): Boolean = runCatching {
        Model.classBytes(game, "org/lwjglx/opengl/Display.class")?.let { "zomboid.wayland" in String(it, Charsets.ISO_8859_1) }
    }.getOrNull() ?: false

    /** Is [f], with every link in its path followed, inside [root]? */
    fun inside(f: File, root: File): Boolean = runCatching { f.toPath().toRealPath().startsWith(root.toPath().toRealPath()) }.getOrDefault(false)

    /** A file itself: not a link to one, not a pipe. */
    fun plainFile(f: File): Boolean = Files.isRegularFile(f.toPath(), LinkOption.NOFOLLOW_LINKS)

    /**
     * Process 1 of the sandbox, which ends with it: so it waits for the last process, not only for the game it started. The
     * in-game "Restart game" starts the next game from a helper that outlives the first.
     */
    private const val INIT = "l=\$1; p=\$2; shift 2; LD_LIBRARY_PATH=\$l LD_PRELOAD=\$p \"\$@\"; r=\$?; " +
        "while set -- /proc/[0-9]*; [ \$# -gt 1 ]; do sleep 0.5; done; exit \$r"

    /** The environment the game gets: the session, the language, the graphics drivers' switches. The rest can hold passwords. */
    private val KEEP = setOf("USER", "LOGNAME", "LANG", "LANGUAGE", "TZ", "XDG_RUNTIME_DIR", "XDG_SESSION_TYPE", "XDG_CURRENT_DESKTOP", "WAYLAND_DISPLAY",
        "DISPLAY", "XAUTHORITY", "XCURSOR_THEME", "XCURSOR_SIZE", "DRI_PRIME", "JAVA_TOOL_OPTIONS", "vblank_mode", "mesa_glthread")
    private val KEEP_PREFIX = listOf("LC_", "__GL_", "__GLX_", "__EGL_", "__NV_", "MESA_", "GALLIUM_", "LIBGL_", "RADV_", "AMD_")
}
