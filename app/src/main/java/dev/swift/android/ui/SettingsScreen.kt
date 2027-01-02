package dev.swift.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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

/**
 * Settings. A tab lists only options that are wired to something real.
 * Everything else is left out and the tab says which part of the project it waits on.
 */
@Composable
fun SettingsScreen(prefs: Prefs, tab: SettingsTab, update: dev.swift.android.UpdateController, onOpenUpdate: () -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Gap.card)) {
        when (tab) {
            SettingsTab.Game -> GameSettings(prefs)
            SettingsTab.Renderer -> {
                RendererCard(prefs)
                ComponentsCard()
                PendingCard("Resolution scale, refresh rate and Vulkan drivers are not built yet.")
            }
            SettingsTab.Controls -> ControlsSettings()
            SettingsTab.Gamepad -> PendingCard("Gamepad mapping needs the input layer. Not built yet.")
            SettingsTab.Launcher -> {
                LauncherSettings(update, onOpenUpdate)
                NativeLayerCard()
                PendingCard("Language and log options arrive with the Rust settings bridge (phase 3).")
            }
        }
    }
}

@Composable
private fun GameSettings(prefs: Prefs) {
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
    PendingCard("Custom JVM arguments and runtime selection per version arrive with the launch engine (phase 5).")
}

private enum class InstallState { Idle, Installing, Failed }

/** Which Minecraft versions each Java major runs (from Mojang's per-version requirement) and the approximate download. */
private val RUNTIMES = listOf(
    Triple(17, "Minecraft 1.17 to 1.20.4", 22),
    Triple(21, "Minecraft 1.20.5 to 1.21.x", 24),
    Triple(25, "Minecraft 26.1 and newer", 38),
)

/** Installs the runtimes in the catalog and shows what is installed. */
@Composable
private fun JavaRuntimeCard() {
    val ctx = LocalContext.current
    val dir = remember { File(ctx.filesDir, "runtimes").path }
    var installed by remember { mutableStateOf(NativeBridge.installedJavaMajors(dir)) }
    var state by remember { mutableStateOf(InstallState.Idle) }
    var installing by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableStateOf<NativeBridge.InstallProgress?>(null) }
    val supported = remember { Build.SUPPORTED_ABIS.contains("arm64-v8a") }
    var testing by remember { mutableIntStateOf(0) }
    var testOutput by remember { mutableStateOf<String?>(null) }
    val log = remember { File(ctx.filesDir, "logs/java-test.log") }
    LaunchedEffect(testing) {
        if (testing == 0) return@LaunchedEffect
        val done = dev.swift.android.JvmProbeService.resultFile(log)
        var waited = 0
        while (!done.exists() && waited < 120) { delay(500); waited++ }
        val text = runCatching { log.readText() }.getOrDefault("").trim().takeLast(1800)
        val verdict = when {
            done.exists() -> runCatching { org.json.JSONObject(done.readText()) }.getOrNull()?.let { j ->
                if (j.has("error")) "Could not start Java: ${j.getString("error")}"
                else "Java finished with exit code ${j.getJSONObject("ok").getInt("exit")}."
            } ?: "Java finished, but the result was unreadable."
            text.contains("exit=") -> "Java finished."
            else -> "Java stopped without reporting a result. What it printed is below."
        }
        testOutput = verdict + if (text.isNotEmpty()) "\n\n$text" else ""
        testing = 0
    }

    LaunchedEffect(state) {
        while (state == InstallState.Installing) { progress = NativeBridge.installProgress(); delay(250) }
    }

    SwiftCard(Modifier.fillMaxWidth(), title = "JAVA RUNTIMES") {
        KeyValue("Installed", if (installed.isEmpty()) "None" else installed.joinToString { "Java $it" })
        when {
            !NativeBridge.isAvailable -> M3Text("Native core not loaded: ${NativeBridge.loadError ?: "unknown"}", color = SwiftColors.Error, fontSize = 13.sp)
            !supported -> M3Text("This device is not arm64-v8a, so no runtime is available.", color = SwiftColors.Warning, fontSize = 13.sp)
            state == InstallState.Installing -> {
                val p = progress
                val pct = if (p != null && p.total > 0) (p.downloaded * 100 / p.total).toInt() else 0
                KeyValue("Java $installing", "$pct%  ${(p?.downloaded ?: 0) / 1_000_000} / ${(p?.total ?: 0) / 1_000_000} MB  ${(p?.bytesPerSec ?: 0) / 1000} KB/s")
                if (!p?.note.isNullOrEmpty()) M3Text("Retrying. ${p?.note}", color = SwiftColors.Warning, fontSize = 12.sp)
                Chip("Cancel", false) { NativeBridge.cancelInstall() }
            }
            else -> RUNTIMES.forEachIndexed { idx, (major, runs, mb) ->
                if (idx > 0) SwiftDivider()
                Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        M3Text("Java $major", color = SwiftColors.TextPrimary, fontSize = 14.sp)
                        M3Text("$runs · about $mb MB", color = SwiftColors.TextSecondary, fontSize = 12.sp)
                    }
                    if (major in installed) {
                        M3Text("Installed", color = SwiftColors.Accent, fontSize = 13.sp)
                        Spacer(Modifier.width(10.dp))
                        Chip(if (testing == major) "Testing…" else "Test run", false) {
                            if (testing == 0) {
                                val home = NativeBridge.runtimeHome(major, dir)
                                if (home == null) testOutput = "Runtime folder not found."
                                else { testOutput = null; testing = major; dev.swift.android.JvmProbeService.start(ctx, home, log, listOf("-version")) }
                            }
                        }
                    }
                    else Chip("Install", false) {
                        installing = major; state = InstallState.Installing; error = null; progress = null
                        Thread {
                            val err = NativeBridge.installRuntime(major, dir)
                            installed = NativeBridge.installedJavaMajors(dir)
                            error = if (err == "cancelled") null else err
                            state = if (err == null || err == "cancelled") InstallState.Idle else InstallState.Failed
                        }.start()
                    }
                }
            }
        }
        if (state == InstallState.Failed && error != null) M3Text("Install failed: $error", color = SwiftColors.Error, fontSize = 13.sp)
        testOutput?.let {
            SwiftDivider()
            M3Text("TEST RUN: java -version", color = SwiftColors.TextSecondary, fontSize = 11.sp)
            M3Text(it, color = SwiftColors.TextPrimary, fontSize = 12.sp)
        }
        M3Text("Each download is checked against a pinned SHA-256 before it is installed.", color = SwiftColors.TextSecondary, fontSize = 12.sp)
    }
}


/** Touch-control options. Everything here is read by the game screen; the editor moves and resizes the buttons. */
@Composable
private fun ControlsSettings() {
    val ctx = LocalContext.current
    val layout = remember { dev.swift.android.ControlLayout.load(ctx) }
    var opacity by remember { mutableFloatStateOf(layout.opacity) }
    var size by remember { mutableFloatStateOf(layout.scale) }
    var sens by remember { mutableFloatStateOf(layout.sensitivity) }
    var resetDone by remember { mutableStateOf(false) }
    var longPress by remember { mutableFloatStateOf(layout.longPressMs.toFloat()) }
    var gestures by remember { mutableStateOf(layout.gestures) }
    var joystick by remember { mutableStateOf(layout.joystick) }
    var hotbarNative by remember { mutableStateOf(layout.hotbarNative) }
    var slide by remember { mutableStateOf(layout.mouseSlide) }
    var pspeed by remember { mutableFloatStateOf(layout.pointerSpeed) }
    val colors = SliderDefaults.colors(thumbColor = SwiftColors.Accent, activeTrackColor = SwiftColors.Accent)
    fun commit() { layout.opacity = opacity; layout.scale = size; layout.sensitivity = sens; layout.longPressMs = longPress.toInt(); layout.gestures = gestures; layout.joystick = joystick; layout.hotbarNative = hotbarNative; layout.mouseSlide = slide; layout.pointerSpeed = pspeed; layout.save() }

    SwiftCard(Modifier.fillMaxWidth(), title = "BUTTON LAYOUT") {
        Text("Build your own layout: drag buttons, add new ones, choose which key or mouse button each sends, and set it to hold, tap or toggle.", color = SwiftColors.TextSecondary, fontSize = 13.sp)
        androidx.compose.foundation.layout.Box(
            Modifier.fillMaxWidth().height(52.dp)
                .background(SwiftColors.Accent, androidx.compose.foundation.shape.RoundedCornerShape(16.dp))
                .pressScale { commit(); ctx.startActivity(android.content.Intent(ctx, dev.swift.android.ControlsEditorActivity::class.java)) },
            contentAlignment = androidx.compose.ui.Alignment.Center,
        ) { Text("Open layout editor", color = SwiftColors.TextPrimary, fontSize = 15.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip(if (resetDone) "Layout reset" else "Reset layout", resetDone) { layout.resetPositions(); resetDone = true }
        }
    }
    SwiftCard(Modifier.fillMaxWidth(), title = "APPEARANCE") {
        KeyValue("Button opacity", "${(opacity * 100).toInt()}%")
        Slider(value = opacity, onValueChange = { opacity = it }, onValueChangeFinished = { commit() }, valueRange = 0.2f..1f, colors = colors)
        KeyValue("Button size", "${(size * 100).toInt()}%")
        Slider(value = size, onValueChange = { size = it }, onValueChangeFinished = { commit() }, valueRange = 0.7f..1.5f, colors = colors)
    }
    SwiftCard(Modifier.fillMaxWidth(), title = "CAMERA") {
        KeyValue("Look sensitivity", "%.1f".format(sens))
        Slider(value = sens, onValueChange = { sens = it }, onValueChangeFinished = { commit() }, valueRange = 0.4f..4f, colors = colors)
        Text("How far the view turns when you drag. Takes effect the next time you start the game.", color = SwiftColors.TextSecondary, fontSize = 12.sp)
    }
    SwiftCard(Modifier.fillMaxWidth(), title = "MOUSE IN MENUS") {
        Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Touchpad pointer", color = SwiftColors.TextPrimary, fontSize = 14.sp)
                Text(if (slide) "Drag moves the pointer, tap clicks where it is, hold to press and drag. Like Zalith and Pojav." else "The pointer jumps to your finger and a touch clicks there.", color = SwiftColors.TextSecondary, fontSize = 12.sp)
            }
            androidx.compose.material3.Switch(checked = slide, onCheckedChange = { slide = it; commit() })
        }
        if (slide) {
            KeyValue("Pointer speed", "${(pspeed * 100).toInt()}%")
            Slider(value = pspeed, onValueChange = { pspeed = it }, onValueChangeFinished = { commit() }, valueRange = 0.25f..3f, colors = colors)
        }
    }
    SwiftCard(Modifier.fillMaxWidth(), title = "HOTBAR") {
        Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Use Minecraft's own hotbar", color = SwiftColors.TextPrimary, fontSize = 14.sp)
                Text("On: tap the real hotbar to pick a slot, hold to drop, double tap to swap hands. Off: number buttons (1-9) you can place and edit.", color = SwiftColors.TextSecondary, fontSize = 12.sp)
            }
            androidx.compose.material3.Switch(checked = hotbarNative, onCheckedChange = { hotbarNative = it; commit() })
        }
    }
    SwiftCard(Modifier.fillMaxWidth(), title = "MOVEMENT") {
        Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Move stick", color = SwiftColors.TextPrimary, fontSize = 14.sp)
                Text("The stick sits at the bottom left, like Zalith. Push it to the top edge to sprint.", color = SwiftColors.TextSecondary, fontSize = 12.sp)
            }
            androidx.compose.material3.Switch(checked = joystick, onCheckedChange = { joystick = it; commit() })
        }
    }
    SwiftCard(Modifier.fillMaxWidth(), title = "GESTURES") {
        Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Tap to attack, hold to break", color = SwiftColors.TextPrimary, fontSize = 14.sp)
                Text("Off: only the buttons attack or break blocks.", color = SwiftColors.TextSecondary, fontSize = 12.sp)
            }
            androidx.compose.material3.Switch(checked = gestures, onCheckedChange = { gestures = it; commit() })
        }
        if (gestures) {
            KeyValue("Hold delay", "${longPress.toInt()} ms")
            Slider(value = longPress, onValueChange = { longPress = it }, onValueChangeFinished = { commit() }, valueRange = 150f..900f, colors = colors)
        }
    }
    SwiftCard(Modifier.fillMaxWidth(), title = "IN THE GAME") {
        Text("Move stick: drag on the left. Hold it fully forward to sprint.", color = SwiftColors.TextSecondary, fontSize = 13.sp)
        Text("Look: drag anywhere else. Tap to attack, hold to break blocks.", color = SwiftColors.TextSecondary, fontSize = 13.sp)
        Text("In menus the screen is the mouse: tap to click.", color = SwiftColors.TextSecondary, fontSize = 13.sp)
        Text("A hardware keyboard also works.", color = SwiftColors.TextSecondary, fontSize = 13.sp)
    }
}


/** Which OpenGL layer the game draws through. Auto picks the best installed one for the version being played. */
@Composable
private fun RendererCard(prefs: Prefs) {
    val ctx = LocalContext.current
    val comps = remember { File(ctx.filesDir, "components") }
    var choice by remember { mutableStateOf(prefs.renderer) }
    SwiftCard(Modifier.fillMaxWidth(), title = "RENDERER") {
        Text("Minecraft 1.17 and newer need OpenGL 3.2 or more. gl4es only gives 2.1, so newer versions draw wrongly (a black screen) on it.",
            color = SwiftColors.TextSecondary, fontSize = 12.sp, lineHeight = 18.sp)
        val rows = listOf(Triple("auto", "Automatic", "Picks for you: gl4es for 1.16 and older; for 1.17+ MobileGlues, or Krypton on low-end phones.")) +
            dev.swift.android.Renderer.values().map { Triple(it.id, it.label, it.summary) }
        rows.forEach { (id, label, summary) ->
            val r = dev.swift.android.Renderer.values().firstOrNull { it.id == id }
            val have = r?.installed(comps) ?: true
            val on = choice == id
            val shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp)
            Row(
                Modifier.fillMaxWidth()
                    .background(if (on) SwiftColors.Accent.copy(alpha = 0.16f) else SwiftColors.CardRaised, shape)
                    .border(1.dp, if (on) SwiftColors.Accent else SwiftColors.Border, shape)
                    .pressScale { choice = id; prefs.renderer = id }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(label, color = SwiftColors.TextPrimary, fontSize = 14.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
                    Text(summary, color = SwiftColors.TextSecondary, fontSize = 12.sp, lineHeight = 17.sp)
                }
                if (!have) Text("Not installed", color = SwiftColors.TextSecondary, fontSize = 11.sp)
                else if (on) Text("Selected", color = SwiftColors.Accent, fontSize = 11.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
            }
        }
    }
}
