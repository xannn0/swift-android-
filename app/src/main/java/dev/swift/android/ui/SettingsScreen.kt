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
import dev.swift.android.DeviceProbe
import dev.swift.android.Prefs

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
    Pending("Java runtime selection and custom JVM arguments arrive with the Java runtime manager (phase 4).")
}
