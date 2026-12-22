package dev.swift.android

import org.json.JSONObject

/**
 * Thin JNI wrapper around the Rust core (`rust/swift-jni`). Every native call returns JSON:
 * `{"ok": ...}` or `{"error": "..."}`. Nothing here throws for a native failure.
 */
object NativeBridge {
    @Volatile var loadError: String? = null
        private set

    val isAvailable: Boolean

    init {
        isAvailable = try {
            System.loadLibrary("swift_android"); true
        } catch (e: UnsatisfiedLinkError) {
            loadError = e.message ?: "native library missing"; false
        }
    }

    private external fun nativeVersion(): String
    private external fun nativePerformanceReport(request: String): String

    fun version(): String? = if (isAvailable) nativeVersion() else null

    sealed interface Result {
        data class Ok(val value: JSONObject) : Result
        data class Err(val message: String) : Result
    }

    fun performanceReport(request: JSONObject): Result {
        if (!isAvailable) return Result.Err("Native core not loaded: ${loadError ?: "unknown"}")
        return try {
            val out = JSONObject(nativePerformanceReport(request.toString()))
            if (out.has("ok")) Result.Ok(out.getJSONObject("ok")) else Result.Err(out.optString("error", "unknown error"))
        } catch (e: Exception) {
            Result.Err(e.message ?: "bridge error")
        }
    }
}
