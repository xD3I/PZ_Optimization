package pzopt.launcher

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * Build 41 and Build 42 before 42.21 come with an LWJGL without stb_truetype, which draws this launcher's text. So the first
 * time the launcher runs on a game that has it, it keeps that LWJGL (the classes and this OS's natives, ~3 MB) in
 * the launcher's own folder (Model.ownFolder), where no game writes: the starters run it. They put it before the game's, so the
 * game can then be switched to any version.
 */
object Lwjgl {
    /** Copies LWJGL out of [jar] into [to] unless it is there. */
    fun keep(jar: File, to: File, os: String) {
        if (to.isFile) return
        to.parentFile.mkdirs()
        val part = File(to.path + ".part")
        ZipFile(jar).use { z ->
            if (z.getEntry("org/lwjgl/stb/STBTruetype.class") == null) return
            ZipOutputStream(part.outputStream().buffered()).use { out ->
                for (e in z.entries()) {
                    val lib = e.name.startsWith("org/lwjgl/") || Regex("$os/\\w+/org/lwjgl/.*").matches(e.name)
                    if (!lib || e.isDirectory) continue
                    out.putNextEntry(ZipEntry(e.name))
                    z.getInputStream(e).use { it.copyTo(out) }
                    out.closeEntry()
                }
            }
        }
        to.delete()
        if (!part.renameTo(to)) part.delete()
    }
}
