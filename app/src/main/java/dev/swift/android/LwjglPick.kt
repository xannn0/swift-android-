package dev.swift.android

import java.io.File

/** Which Android LWJGL a game version needs, judged by the LWJGL its own version file asks for (26.x wants 3.4). */
object LwjglPick {
    const val V333 = "lwjgl-3.3.3"
    const val V341 = "lwjgl-3.4.1"

    fun forVersion(gameDir: File, versionId: String): String {
        val text = runCatching { File(gameDir, "versions/$versionId/$versionId.json").readText() }.getOrNull() ?: return V333
        val m = Regex("org\\.lwjgl:lwjgl:(\\d+)\\.(\\d+)\\.(\\d+)").find(text) ?: return V333
        val (maj, min) = m.groupValues[1].toInt() to m.groupValues[2].toInt()
        return if (maj > 3 || (maj == 3 && min >= 4)) V341 else V333
    }

    /** "3.3.3" or "3.4.1". */
    fun number(component: String) = component.removePrefix("lwjgl-")
}
