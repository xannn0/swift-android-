package dev.swift.android.ui

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.swift.android.DeviceProbe
import dev.swift.android.NativeBridge
import dev.swift.android.Prefs
import org.json.JSONObject

private fun profileLabel(id: String) = when (id) {
    "low_end" -> "Low-end"; "balanced" -> "Balanced"; "high_performance" -> "High performance"; else -> id
}

private fun warningText(id: String) = when (id) {
    "low_available_memory" -> "Little free memory right now. Close other apps; Android may stop the game."
    "over_committed" -> "This heap leaves too little memory for Android and the game's native memory."
    "too_small" -> "This heap is very small and Minecraft may not start."
    else -> id
}

/** Request for the Rust performance engine from current device facts + user preferences. */
internal fun buildReportRequest(ctx: Context, prefs: Prefs, probe: JSONObject): JSONObject = JSONObject()
    .put("device", probe)
    .put("profile", if (prefs.profile == "auto") JSONObject.NULL else prefs.profile)
    .put("java_major", 0) // no Java runtime installed yet
    .put("supported_flags", JSONObject.NULL) // runtime not probed, so only heap flags are emitted
    .put("max_heap_mb", if (prefs.maxHeapMb > 0) prefs.maxHeapMb else JSONObject.NULL)

@Composable
fun PerformanceScreen(prefs: Prefs) {
    val ctx = LocalContext.current
    var refresh by remember { mutableIntStateOf(0) }
    val probe = remember(refresh) { DeviceProbe.collect(ctx) }
    val result = remember(refresh, prefs.profile, prefs.maxHeapMb) { NativeBridge.performanceReport(buildReportRequest(ctx, prefs, probe)) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            ScreenTitle("Performance")
            Chip("Refresh", false) { refresh++ }
        }
        when (result) {
            is NativeBridge.Result.Err -> SwiftCard(Modifier.fillMaxWidth(), title = "PERFORMANCE ENGINE UNAVAILABLE") {
                Text(result.message, color = SwiftColors.Error, fontSize = 14.sp)
            }
            is NativeBridge.Result.Ok -> {
                val majors = remember(refresh) { NativeBridge.installedJavaMajors(java.io.File(ctx.filesDir, "runtimes").path) }
                Report(probe, result.value, majors)
            }
        }
    }
}

@Composable
private fun Report(d: JSONObject, r: JSONObject, javaMajors: List<Int>) {
    val heap = r.getJSONObject("heap")
    val warnings = heap.getJSONArray("warnings")
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
        SwiftCard(Modifier.weight(1f), title = "DETECTED HARDWARE") {
            KeyValue("Device", d.optString("model"))
            KeyValue("SoC", d.optString("soc"))
            KeyValue("Architecture", d.optString("abi"))
            KeyValue("CPU cores", d.optInt("cpu_cores").toString())
            KeyValue("Max CPU clock", if (d.isNull("max_freq_khz")) "Unknown" else "%.2f GHz".format(d.getLong("max_freq_khz") / 1_000_000.0))
            KeyValue("RAM (total)", "${d.getLong("total_ram_mb")} MB")
            KeyValue("RAM (free now)", "${d.getLong("available_ram_mb")} MB")
            KeyValue("Android", "API ${d.getInt("android_sdk")}")
            KeyValue("GPU", "Not probed yet", SwiftColors.TextSecondary)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SwiftCard(Modifier.fillMaxWidth(), title = "PROFILE") {
                KeyValue("Active", profileLabel(r.getString("profile")))
                KeyValue("Recommended", profileLabel(r.getString("recommended_profile")))
            }
            SwiftCard(Modifier.fillMaxWidth(), title = "MEMORY") {
                KeyValue("Allocated heap", "${heap.getInt("max_mb")} MB")
                KeyValue("Recommended heap", "${heap.getInt("recommended_max_mb")} MB")
                KeyValue("Held back for Android", "${heap.getInt("reserved_mb")} MB")
                for (i in 0 until warnings.length()) Text(warningText(warnings.getString(i)), color = SwiftColors.Warning, fontSize = 13.sp)
            }
            SwiftCard(Modifier.fillMaxWidth(), title = "RUNTIME") {
                KeyValue("Java runtime", if (javaMajors.isEmpty()) "None installed" else javaMajors.joinToString { "Java $it" })
                KeyValue("Rendering backend", "None yet")
                KeyValue("Optimisation", "Heap sizing only", SwiftColors.TextSecondary)
                val dropped = r.getJSONArray("dropped_jvm_args").length()
                if (dropped > 0) Text("$dropped GC tuning flags wait until a Java runtime is installed and probed.", color = SwiftColors.TextSecondary, fontSize = 12.sp)
            }
        }
    }
}
