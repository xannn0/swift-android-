package dev.swift.android

/** The C layer (libswiftnative.so). Graphics and input will live here. */
object NativeProbe {
    /** Null when loaded, otherwise why it didn't. */
    val loadError: String? = try { System.loadLibrary("swiftnative"); null } catch (e: UnsatisfiedLinkError) { e.message ?: "missing" }

    private external fun nativeDescribe(): String

    /** What the C library was built with, or null if it isn't loaded. */
    fun describe(): String? = if (loadError == null) runCatching { nativeDescribe() }.getOrNull() else null
}
