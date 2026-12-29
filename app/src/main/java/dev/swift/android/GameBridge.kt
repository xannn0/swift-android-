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

    private external fun nativeIsGrabbing(): Boolean
    private external fun nativeSendKey(key: Int, scancode: Int, action: Int, mods: Int)
    private external fun nativeSendChar(cp: Int)
    private external fun nativeSendButton(button: Int, action: Int, mods: Int)
    private external fun nativeSendCursor(x: Double, y: Double)
    private external fun nativeMoveCursor(dx: Double, dy: Double)
    private external fun nativeSendScroll(dx: Double, dy: Double)
    private external fun nativeFrames(): Long

    /** True while the game has captured the mouse (in the world), false in menus. */
    val grabbing: Boolean get() = loadError == null && nativeIsGrabbing()
    /** Frames the game has swapped so far. */
    val frames: Long get() = if (loadError == null) nativeFrames() else 0
    fun key(glfwKey: Int, down: Boolean) { if (loadError == null) nativeSendKey(glfwKey, 0, if (down) 1 else 0, 0) }
    fun char(codePoint: Int) { if (loadError == null) nativeSendChar(codePoint) }
    fun button(button: Int, down: Boolean) { if (loadError == null) nativeSendButton(button, if (down) 1 else 0, 0) }
    fun cursor(x: Double, y: Double) { if (loadError == null) nativeSendCursor(x, y) }
    fun moveCursor(dx: Double, dy: Double) { if (loadError == null) nativeMoveCursor(dx, dy) }
    fun scroll(dx: Double, dy: Double) { if (loadError == null) nativeSendScroll(dx, dy) }

    fun setSurface(s: Surface?) { if (loadError == null) nativeSetSurface(s) }
    fun setGl4es(path: String) { if (loadError == null) nativeSetGl4es(path) }
}
