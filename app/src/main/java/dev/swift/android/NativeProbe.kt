package dev.swift.android

/** The C layer (libswiftnative.so). Graphics and input will live here. */
object NativeProbe {
    /** Null when loaded, otherwise why it didn't. */
    val loadError: String? = try { System.loadLibrary("swiftnative"); null } catch (e: UnsatisfiedLinkError) { e.message ?: "missing" }

    private external fun nativeDescribe(): String
    private external fun nativeRenderProbe(surface: android.view.Surface, gl4esPath: String): String

    /** Creates an EGL context on [surface], loads gl4es and draws one frame. Returns a line per step. */
    fun renderProbe(surface: android.view.Surface, gl4esPath: String): String =
        if (loadError != null) "FAIL C layer not loaded: $loadError\n"
        else try { nativeRenderProbe(surface, gl4esPath) } catch (e: Throwable) { "FAIL ${e}\n" }

    /** What the C library was built with, or null if it isn't loaded. */
    fun describe(): String? = if (loadError == null) runCatching { nativeDescribe() }.getOrNull() else null
}
