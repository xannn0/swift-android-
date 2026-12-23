package dev.swift.android

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Android-side helpers for self-update. The decision logic lives in Rust (`swift-core::update`). */
object Updater {
    private const val RELEASES_URL = "https://api.github.com/repos/xannn0/swift-android-/releases?per_page=10"
    private const val RECHECK_MS = 15L * 60 * 1000
    private val SAFE_NAME = Regex("^[A-Za-z0-9._-]{1,120}\\.apk$")

    fun currentVersion(ctx: Context): String =
        runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "0.0.0"

    /** Blocking. */
    fun fetchReleases(): String {
        val c = (URL(RELEASES_URL).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000; readTimeout = 20_000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "SwiftAndroid")
        }
        try {
            if (c.responseCode != 200) throw java.io.IOException("GitHub returned HTTP ${c.responseCode}")
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally { c.disconnect() }
    }

    /** Where an update is saved. Null if the file name from the release is not a plain APK name. */
    fun apkFile(ctx: Context, info: NativeBridge.UpdateInfo): File? =
        if (SAFE_NAME.matches(info.apkName)) File(File(ctx.cacheDir, "updates"), info.apkName) else null

    fun deleteOtherDownloads(ctx: Context, keep: String?) {
        File(ctx.cacheDir, "updates").listFiles()?.forEach { if (it.name != keep) it.delete() }
    }

    fun canInstall(ctx: Context): Boolean = ctx.packageManager.canRequestPackageInstalls()

    /** Android's "install unknown apps" page for Swift. */
    fun allowInstallsIntent(ctx: Context): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun installIntent(ctx: Context, apk: File): Intent {
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", apk)
        return Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    fun recheckDue(prefs: Prefs, force: Boolean) = force || System.currentTimeMillis() - prefs.lastUpdateCheck >= RECHECK_MS
}

/** Holds the update state the UI shows. Created once per app start. */
class UpdateController(private val ctx: Context, private val prefs: Prefs) {
    enum class Phase { Idle, Downloading, Ready, Failed }

    val current: String = Updater.currentVersion(ctx)
    var info by mutableStateOf<NativeBridge.UpdateInfo?>(null); private set
    var phase by mutableStateOf(Phase.Idle); private set
    var error by mutableStateOf<String?>(null); private set
    var checking by mutableStateOf(false); private set
    var checkError by mutableStateOf<String?>(null); private set
    var checkedOnce by mutableStateOf(false); private set

    /** Looks for a newer release. Quiet on failure (offline is normal); [checkError] is shown only on the Settings page. */
    suspend fun check(force: Boolean = false) {
        if (checking || phase == Phase.Downloading) return
        checking = true; checkError = null
        val result = withContext(Dispatchers.IO) {
            val cached = if (Updater.recheckDue(prefs, force)) "" else prefs.cachedReleases
            val json = if (cached.isNotEmpty()) cached else try {
                Updater.fetchReleases().also { prefs.cachedReleases = it; prefs.lastUpdateCheck = System.currentTimeMillis() }
            } catch (e: Exception) {
                return@withContext NativeBridge.UpdateCheck.Failed(e.message ?: "network error")
            }
            NativeBridge.checkUpdate(json, current)
        }
        when (result) {
            is NativeBridge.UpdateCheck.Available -> {
                if (info?.version != result.info.version) { phase = Phase.Idle; error = null }
                info = result.info
                withContext(Dispatchers.IO) { Updater.deleteOtherDownloads(ctx, result.info.apkName) }
            }
            is NativeBridge.UpdateCheck.UpToDate -> { info = null; withContext(Dispatchers.IO) { Updater.deleteOtherDownloads(ctx, null) } }
            is NativeBridge.UpdateCheck.Failed -> checkError = result.message
        }
        checkedOnce = true
        checking = false
    }

    fun download() {
        val i = info ?: return
        if (phase == Phase.Downloading) return
        val dest = Updater.apkFile(ctx, i)
        if (dest == null) { error = "The release has an unexpected file name."; phase = Phase.Failed; return }
        phase = Phase.Downloading; error = null
        Thread {
            val err = NativeBridge.downloadUpdate(i, dest.path)
            when {
                err == null -> phase = Phase.Ready
                err == "cancelled" -> phase = Phase.Idle
                else -> { error = err; phase = Phase.Failed }
            }
        }.start()
    }

    fun cancel() { NativeBridge.cancelInstall() }

    fun downloadedFile(): File? = info?.let { Updater.apkFile(ctx, it) }?.takeIf { it.isFile }
}
