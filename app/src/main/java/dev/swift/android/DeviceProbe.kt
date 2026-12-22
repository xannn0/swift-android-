package dev.swift.android

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import org.json.JSONObject
import java.io.File

/** Collects device facts for the Rust performance engine. GPU details are not probed yet (needs a GL context). */
object DeviceProbe {
    fun collect(ctx: Context): JSONObject {
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val soc = if (Build.VERSION.SDK_INT >= 31) Build.SOC_MODEL else Build.HARDWARE
        return JSONObject()
            .put("model", "${Build.MANUFACTURER} ${Build.MODEL}")
            .put("soc", soc)
            .put("abi", Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown")
            .put("android_sdk", Build.VERSION.SDK_INT)
            .put("cpu_cores", Runtime.getRuntime().availableProcessors())
            .put("max_freq_khz", maxFreqKhz() ?: JSONObject.NULL)
            .put("total_ram_mb", mi.totalMem / (1024 * 1024))
            .put("available_ram_mb", mi.availMem / (1024 * 1024))
    }

    /** Highest per-core max frequency (kHz). Null when sysfs is not readable on this device. */
    private fun maxFreqKhz(): Long? = runCatching {
        File("/sys/devices/system/cpu").listFiles { f -> f.name.matches(Regex("cpu\\d+")) }
            ?.mapNotNull { File(it, "cpufreq/cpuinfo_max_freq").takeIf(File::canRead)?.readText()?.trim()?.toLongOrNull() }
            ?.maxOrNull()
    }.getOrNull()
}
