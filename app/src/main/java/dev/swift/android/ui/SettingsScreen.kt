package dev.swift.android.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.os.Build
import androidx.compose.material3.Text as M3Text
import kotlinx.coroutines.delay
import dev.swift.android.DeviceProbe
import dev.swift.android.NativeBridge
import dev.swift.android.Prefs
import java.io.File

private enum class Category(val label: String) { General("General"), Java("Java"), Video("Video"), Experimental("Experimental") }

/**
 * Settings. A category lists only options that are wired to something real.
 * Everything else is left out and the category says which part of the project it waits on.
 */
@Composable
fun SettingsScreen(prefs: Prefs) {
    var cat by rememberSaveable { mutableStateOf(Category.Java) }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ScreenTitle("Settings")
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.width(190.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Category.values().forEach { c -> Chip(c.label, c == cat) { cat = c } }
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when (cat) {
                    Category.Java -> JavaSettings(prefs)
                    Category.General -> Pending("Theme, language, download and game-directory options arrive with the Rust settings bridge (phase 3).")
                    Category.Video -> Pending("Resolution scale, FPS cap and renderer choice need the rendering layer (phase 6).")
                    Category.Experimental -> Pending("Experimental options will appear once there are experimental features to switch on. Nothing is hidden here.")
                }
            }
        }
    }
}

@Composable
private fun Pending(text: String) = SwiftCard(Modifier.fillMaxWidth()) {
    Text(text, color = SwiftColors.TextSecondary, fontSize = 14.sp)
}

@Composable
private fun JavaSettings(prefs: Prefs) {
    val ctx = LocalContext.current
    var profile by remember { mutableStateOf(prefs.profile) }
    var heap by remember { mutableIntStateOf(prefs.maxHeapMb) }
    val totalMb = remember { DeviceProbe.collect(ctx).getLong("total_ram_mb") }
    val sliderMax = minOf(totalMb, 8192L).toFloat().coerceAtLeast(1024f)

    SwiftCard(Modifier.fillMaxWidth(), title = "PERFORMANCE PROFILE") {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("auto" to "Automatic", "low_end" to "Low-end", "balanced" to "Balanced", "high_performance" to "High").forEach { (id, label) ->
                Chip(label, profile == id) { profile = id; prefs.profile = id }
            }
        }
        Text("Automatic picks a profile from your RAM, CPU and Android version.", color = SwiftColors.TextSecondary, fontSize = 12.sp)
    }
    SwiftCard(Modifier.fillMaxWidth(), title = "MEMORY") {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("Automatic", heap == 0) { heap = 0; prefs.maxHeapMb = 0 }
            Chip("Custom", heap != 0) { if (heap == 0) { heap = 2048; prefs.maxHeapMb = 2048 } }
        }
        if (heap != 0) {
            KeyValue("Max heap", "$heap MB")
            Slider(
                value = heap.toFloat(), onValueChange = { heap = (it / 128).toInt() * 128 },
                onValueChangeFinished = { prefs.maxHeapMb = heap },
                valueRange = 768f..sliderMax,
                colors = SliderDefaults.colors(thumbColor = SwiftColors.Accent, activeTrackColor = SwiftColors.Accent),
            )
            Text("Too high a value is allowed but flagged on the Performance screen.", color = SwiftColors.TextSecondary, fontSize = 12.sp)
        }
    }
    JavaRuntimeCard()
    Pending("Custom JVM arguments and runtime selection per version arrive with the launch engine (phase 5).")
}

private enum class InstallState { Idle, Installing, Failed }

/** Installs Java 21 (the only runtime in the catalog so far) and shows what is installed. */
@Composable
private fun JavaRuntimeCard() {
    val ctx = LocalContext.current
    val dir = remember { File(ctx.filesDir, "runtimes").path }
    var installed by remember { mutableStateOf(NativeBridge.installedJavaMajors(dir)) }
    var state by remember { mutableStateOf(InstallState.Idle) }
    var error by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableStateOf<NativeBridge.InstallProgress?>(null) }
    val supported = remember { Build.SUPPORTED_ABIS.contains("arm64-v8a") }

    LaunchedEffect(state) {
        while (state == InstallState.Installing) { progress = NativeBridge.installProgress(); delay(250) }
    }

    SwiftCard(Modifier.fillMaxWidth(), title = "JAVA RUNTIME") {
        KeyValue("Installed", if (installed.isEmpty()) "None" else installed.joinToString { "Java $it" })
        when {
            !NativeBridge.isAvailable -> M3Text("Native core not loaded: ${NativeBridge.loadError ?: "unknown"}", color = SwiftColors.Error, fontSize = 13.sp)
            !supported -> M3Text("This device is not arm64-v8a, so no runtime is available.", color = SwiftColors.Warning, fontSize = 13.sp)
            state == InstallState.Installing -> {
                val p = progress
                val pct = if (p != null && p.total > 0) (p.downloaded * 100 / p.total).toInt() else 0
                KeyValue("Downloading", "$pct%  ${(p?.downloaded ?: 0) / 1_000_000} / ${(p?.total ?: 0) / 1_000_000} MB  ${(p?.bytesPerSec ?: 0) / 1000} KB/s")
                Chip("Cancel", false) { NativeBridge.cancelInstall() }
            }
            21 in installed -> M3Text("Java 21 is installed. It runs Minecraft 1.20.5 and newer.", color = SwiftColors.TextSecondary, fontSize = 13.sp)
            else -> {
                M3Text("Java 21 runs Minecraft 1.20.5 and newer. About 24 MB download, checked against a pinned SHA-256.", color = SwiftColors.TextSecondary, fontSize = 13.sp)
                Chip("Install Java 21", false) {
                    state = InstallState.Installing; error = null; progress = null
                    Thread {
                        val err = NativeBridge.installRuntime(21, dir)
                        installed = NativeBridge.installedJavaMajors(dir)
                        error = if (err == "cancelled") null else err
                        state = if (err == null || err == "cancelled") InstallState.Idle else InstallState.Failed
                    }.start()
                }
            }
        }
        if (state == InstallState.Failed && error != null) M3Text("Install failed: $error", color = SwiftColors.Error, fontSize = 13.sp)
    }
}
