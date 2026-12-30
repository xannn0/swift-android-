package dev.swift.android

import java.io.File

/**
 * The OpenGL-to-OpenGL-ES layers the game can draw through. Minecraft 1.17 and newer ask for OpenGL 3.2 or more, which
 * plain gl4es (OpenGL 2.1) cannot give, so those versions need MobileGlues or Krypton (NG-GL4ES).
 */
enum class Renderer(val id: String, val label: String, val summary: String, val component: String, val lib: String) {
    GL4ES("gl4es", "gl4es", "Low-end. OpenGL 2.1, the lightest and fastest. For Minecraft 1.16 and older.", "gl4es-114", "lib/libgl4es_114.so"),
    KRYPTON("krypton", "Krypton (NG-GL4ES)", "Mid-range. OpenGL 3.1 on top of gl4es, lighter than MobileGlues. For 1.17 and newer.", "ng-gl4es", "lib/libng_gl4es.so"),
    MOBILEGLUES("mobileglues", "MobileGlues", "High-end. OpenGL 4.0 on top of OpenGL ES 3, the most compatible. For 1.17 and newer.", "mobileglues", "lib/libmobileglues.so");

    fun file(components: File) = File(components, "$component/$lib")
    fun installed(components: File) = file(components).isFile

    /** Variables the renderer's library reads when the game starts. */
    fun env(filesDir: File): Map<String, String> = when (this) {
        GL4ES -> emptyMap()
        KRYPTON -> mapOf("LIBGL_USE_MC_COLOR" to "1", "LIBGL_GL" to "31", "LIBGL_ES" to "3", "LIBGL_NORMALIZE" to "1", "LIBGL_NOERROR" to "1")
        MOBILEGLUES -> mapOf("LIBGL_ES" to "3", "MG_DIR_PATH" to File(filesDir, "mobileglues").also { it.mkdirs() }.path)
    }

    companion object {
        fun lowEnd(ctx: android.content.Context, profile: String): Boolean {
            if (profile == "low_end") return true
            if (profile != "auto") return false
            val am = ctx.getSystemService(android.content.Context.ACTIVITY_SERVICE) as android.app.ActivityManager
            return android.app.ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }.totalMem < 4L * 1024 * 1024 * 1024
        }

        /** True for versions that need more than OpenGL 2.1: every release from 1.17 on, and all snapshots after it. */
        fun needsModernGl(version: String): Boolean {
            val m = Regex("^1\\.(\\d+)").find(version) ?: return !version.startsWith("1.")
            return m.groupValues[1].toInt() >= 17
        }

        /** The renderer to use: the player's choice, or the best installed one for this version. Null if none is installed. */
        fun choose(pref: String, version: String, components: File, lowEnd: Boolean = false): Renderer? {
            values().firstOrNull { it.id == pref && it.installed(components) }?.let { return it }
            val order = when {
                !needsModernGl(version) -> listOf(GL4ES, KRYPTON, MOBILEGLUES)
                lowEnd -> listOf(KRYPTON, MOBILEGLUES, GL4ES)
                else -> listOf(MOBILEGLUES, KRYPTON, GL4ES)
            }
            return order.firstOrNull { it.installed(components) }
        }
    }

}
