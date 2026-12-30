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
    private external fun nativeBuildLaunch(request: String): String
    private external fun nativeListComponents(dir: String): String
    private external fun nativeInstallComponent(id: String, dir: String): String
    private external fun nativeContentSearchUrl(q: String, kind: String, mc: String, loader: String, offset: Int): String
    private external fun nativeContentVersionsUrl(id: String, mc: String, loader: String, kind: String): String
    private external fun nativeContentParseSearch(body: String): String
    private external fun nativeContentPick(body: String, kind: String): String
    private external fun nativeContentInstall(kind: String, url: String, filename: String, sha512: String, size: Long, dir: String): String
    private external fun nativeContentList(dir: String): String
    private external fun nativeContentRemove(dir: String, name: String): String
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

    /** The Java arguments that start [req]'s installed version. Throws IOException with the reason if it can't be built. */
    fun buildLaunch(req: JSONObject): List<String> {
        if (!isAvailable) throw java.io.IOException("Native core not loaded")
        val r = JSONObject(nativeBuildLaunch(req.toString()))
        if (r.has("error")) throw java.io.IOException(r.getString("error"))
        val a = r.getJSONObject("ok").getJSONArray("args")
        return (0 until a.length()).map { a.getString(it) }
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

    // ---- Modrinth content. Each returns the "ok" value, or throws with the error text. ----
    private fun okOf(json: String): Any {
        val o = JSONObject(json)
        if (o.has("error")) throw java.io.IOException(o.getString("error"))
        return o.get("ok")
    }
    private fun need(): Unit { if (!isAvailable) throw java.io.IOException("Native core not loaded: ${loadError ?: "unknown"}") }

    data class ContentHit(val id: String, val title: String, val description: String, val author: String, val downloads: Long, val iconUrl: String? = null)
    data class ContentPick(val version: String, val url: String, val filename: String, val sha512: String, val size: Long)
    data class ContentFile(val name: String, val size: Long)

    fun contentSearchUrl(query: String, kind: String, mc: String, loader: String, offset: Int): String { need(); return okOf(nativeContentSearchUrl(query, kind, mc, loader, offset)) as String }
    fun contentVersionsUrl(id: String, mc: String, loader: String, kind: String): String { need(); return okOf(nativeContentVersionsUrl(id, mc, loader, kind)) as String }
    fun contentParseSearch(body: String): List<ContentHit> {
        need()
        val a = okOf(nativeContentParseSearch(body)) as org.json.JSONArray
        return (0 until a.length()).map { a.getJSONObject(it).let { o -> ContentHit(o.getString("id"), o.getString("title"), o.optString("description"), o.optString("author"), o.optLong("downloads"), o.optString("icon_url").takeIf { u -> u.isNotEmpty() && u != "null" }) } }
    }
    fun contentPick(body: String, kind: String): ContentPick {
        need()
        val o = okOf(nativeContentPick(body, kind)) as JSONObject
        return ContentPick(o.getString("version"), o.getString("url"), o.getString("filename"), o.getString("sha512"), o.getLong("size"))
    }
    /** Blocking. Progress shows through [installProgress]. */
    fun contentInstall(kind: String, p: ContentPick, dir: String) { need(); okOf(nativeContentInstall(kind, p.url, p.filename, p.sha512, p.size, dir)) }
    fun contentList(dir: String): List<ContentFile> {
        if (!isAvailable) return emptyList()
        return try {
            val a = okOf(nativeContentList(dir)) as org.json.JSONArray
            (0 until a.length()).map { a.getJSONObject(it).let { o -> ContentFile(o.getString("name"), o.getLong("size")) } }
        } catch (e: Exception) { emptyList() }
    }
    fun contentRemove(dir: String, name: String) { need(); okOf(nativeContentRemove(dir, name)) }
}
