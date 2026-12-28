package dev.swift.android

import android.view.Surface

/**
 * Hands the game's window to libpojavexec, which the patched LWJGL (running in this same process)
 * draws into. Only used in the separate `:jvm` process.
 */
object GameBridge {
    val loadError: String? = try { System.loadLibrary("pojavexec"); null } catch (e: UnsatisfiedLinkError) { e.message ?: "missing" }

    private external fun nativeSetSurface(surface: Surface?)
    private external fun nativeSetGl4es(path: String)

    fun setSurface(s: Surface?) { if (loadError == null) nativeSetSurface(s) }
    fun setGl4es(path: String) { if (loadError == null) nativeSetGl4es(path) }
}
