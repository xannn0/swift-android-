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
    private external fun nativeInstallVersion(id: String, url: String, sha1: String, gameDir: String): String
    private external fun nativeInstalledVersions(gameDir: String): String
    private external fun nativeListComponents(dir: String): String
    private external fun nativeInstallComponent(id: String, dir: String): String
    private external fun nativeRunJava(javaHome: String, args: String, log: String): String
    private external fun nativeCheckUpdate(releasesJson: String, current: String): String
    private external fun nativeDownloadUpdate(apkUrl: String, sha256Url: String, apkName: String, dest: String): String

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

    /** [note] is non-empty while a download is failing and retrying, e.g. "attempt 2/5 failed: ...". */
    data class InstallProgress(val running: Boolean, val downloaded: Long, val total: Long, val bytesPerSec: Long, val note: String = "", val filesDone: Long = 0, val filesTotal: Long = 0)

    fun installProgress(): InstallProgress? {
        if (!isAvailable) return null
        return try {
            val o = JSONObject(nativeInstallProgress()).getJSONObject("ok")
            InstallProgress(o.getBoolean("running"), o.getLong("downloaded"), o.getLong("total"), o.getLong("bytes_per_sec"), o.optString("note", ""), o.optLong("files_done"), o.optLong("files_total"))
        } catch (e: Exception) { null }
    }

    fun cancelInstall() { if (isAvailable) runCatching { nativeCancelInstall() } }

    data class UpdateInfo(
        val version: String, val title: String, val notes: String,
        val apkName: String, val apkUrl: String, val apkSize: Long, val sha256Url: String,
    )

    sealed interface UpdateCheck {
        data object UpToDate : UpdateCheck
        data class Available(val info: UpdateInfo) : UpdateCheck
        data class Failed(val message: String) : UpdateCheck
    }

    /** Decides from the GitHub releases JSON whether a newer Swift Android exists. Pure logic, no network. */
    fun checkUpdate(releasesJson: String, currentVersion: String): UpdateCheck {
        if (!isAvailable) return UpdateCheck.Failed("Native core not loaded: ${loadError ?: "unknown"}")
        return try {
            val out = JSONObject(nativeCheckUpdate(releasesJson, currentVersion))
            when {
                out.has("error") -> UpdateCheck.Failed(out.optString("error", "unknown error"))
                out.isNull("ok") -> UpdateCheck.UpToDate
                else -> out.getJSONObject("ok").let {
                    UpdateCheck.Available(UpdateInfo(
                        it.getString("version"), it.getString("title"), it.optString("notes"),
                        it.getString("apk_name"), it.getString("apk_url"), it.optLong("apk_size"), it.getString("sha256_url"),
                    ))
                }
            }
        } catch (e: Exception) { UpdateCheck.Failed(e.message ?: "bridge error") }
    }

    /** Blocking. Downloads the APK to [dest] and verifies its SHA-256. Returns null on success, else an error message. */
    fun downloadUpdate(info: UpdateInfo, dest: String): String? {
        if (!isAvailable) return "Native core not loaded: ${loadError ?: "unknown"}"
        return try {
            val out = JSONObject(nativeDownloadUpdate(info.apkUrl, info.sha256Url, info.apkName, dest))
            if (out.has("ok")) null else out.optString("error", "download failed")
        } catch (e: Exception) { e.message ?: "download failed" }
    }

    data class InstalledVersion(val id: String, val javaMajor: Int)

    /** Versions that finished installing under [gameDir]. */
    fun installedVersions(gameDir: String): List<InstalledVersion> {
        if (!isAvailable) return emptyList()
        return try {
            val arr = JSONObject(nativeInstalledVersions(gameDir)).getJSONArray("ok")
            (0 until arr.length()).map { arr.getJSONObject(it).let { o -> InstalledVersion(o.getString("id"), o.getInt("java_major")) } }
        } catch (e: Exception) { emptyList() }
    }

    /** Blocking. Installs a Minecraft version from Mojang. Returns null on success, "cancelled", or an error message. */
    fun installVersion(v: ManifestRepo.GameVersion, gameDir: String): String? {
        if (!isAvailable) return "Native core not loaded: ${loadError ?: "unknown"}"
        return try {
            val out = JSONObject(nativeInstallVersion(v.id, v.url, v.sha1, gameDir))
            if (out.has("ok")) null else out.optString("error", "install failed")
        } catch (e: Exception) { e.message ?: "install failed" }
    }

    /** Folder of the installed runtime with this Java major, or null. */
    fun runtimeHome(major: Int, runtimesDir: String): String? {
        if (!isAvailable) return null
        return try {
            val arr = JSONObject(nativeListRuntimes(runtimesDir)).optJSONArray("ok") ?: return null
            (0 until arr.length()).map { arr.getJSONObject(it) }.firstOrNull { it.getInt("java_major") == major }?.getString("path")
        } catch (e: Exception) { null }
    }

    /**
     * Starts Java in THIS process and blocks until it ends. Only call from the separate `:jvm` process
     * (see JvmProbeService). Returns the JSON result; the Java output goes to [log].
     */
    fun runJava(javaHome: String, args: List<String>, log: String): String =
        if (!isAvailable) JSONObject().put("error", "Native core not loaded: ${loadError ?: "unknown"}").toString()
        else try { nativeRunJava(javaHome, args.joinToString("\n"), log) } catch (e: Throwable) { JSONObject().put("error", e.toString()).toString() }

    data class Component(val id: String, val label: String, val size: Long, val installed: Boolean)

    fun components(dir: String): List<Component> {
        if (!isAvailable) return emptyList()
        return try {
            val arr = JSONObject(nativeListComponents(dir)).optJSONArray("ok") ?: return emptyList()
            (0 until arr.length()).map { arr.getJSONObject(it).let { o -> Component(o.getString("id"), o.getString("label"), o.getLong("size"), o.getBoolean("installed")) } }
        } catch (e: Exception) { emptyList() }
    }

    /** Blocking download + install of one component. Null on success, else an error message. */
    fun installComponent(id: String, dir: String): String? {
        if (!isAvailable) return "Native core not loaded: ${loadError ?: "unknown"}"
        return try {
            val o = JSONObject(nativeInstallComponent(id, dir))
            if (o.has("error")) o.getString("error") else null
        } catch (e: Exception) { e.message ?: "install failed" }
    }
}
