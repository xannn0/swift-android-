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
    private external fun nativeListRuntimes(dir: String): String
    private external fun nativeInstallRuntime(major: Int, arch: String, dir: String): String
    private external fun nativeInstallProgress(): String
    private external fun nativeCancelInstall(): String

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

    /** Installed Java majors (e.g. [17, 21]) under [runtimesDir]. Empty on any failure. */
    fun installedJavaMajors(runtimesDir: String): List<Int> {
        if (!isAvailable) return emptyList()
        return try {
            val arr = JSONObject(nativeListRuntimes(runtimesDir)).optJSONArray("ok") ?: return emptyList()
            (0 until arr.length()).map { arr.getJSONObject(it).getInt("java_major") }.distinct().sorted()
        } catch (e: Exception) { emptyList() }
    }

    /** Blocking download + install of the catalog runtime. Call from a background thread. Returns null on success, else an error message. */
    fun installRuntime(major: Int, runtimesDir: String): String? {
        if (!isAvailable) return "Native core not loaded: ${loadError ?: "unknown"}"
        return try {
            val out = JSONObject(nativeInstallRuntime(major, "arm64-v8a", runtimesDir))
            if (out.has("ok")) null else out.optString("error", "install failed")
        } catch (e: Exception) { e.message ?: "install failed" }
    }

    data class InstallProgress(val running: Boolean, val downloaded: Long, val total: Long, val bytesPerSec: Long)

    fun installProgress(): InstallProgress? {
        if (!isAvailable) return null
        return try {
            val o = JSONObject(nativeInstallProgress()).getJSONObject("ok")
            InstallProgress(o.getBoolean("running"), o.getLong("downloaded"), o.getLong("total"), o.getLong("bytes_per_sec"))
        } catch (e: Exception) { null }
    }

    fun cancelInstall() { if (isAvailable) runCatching { nativeCancelInstall() } }
}
