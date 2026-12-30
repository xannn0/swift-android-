package dev.swift.android.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.swift.android.NativeBridge
import kotlinx.coroutines.delay
import java.io.File

/**
 * The files the game needs that Android lacks: LWJGL, OpenAL and the GL translators.
 * Each download is pinned and hash-checked. Nothing here draws anything yet.
 */
@Composable
fun ComponentsCard() {
    val ctx = LocalContext.current
    val dir = remember { File(ctx.filesDir, "components").path }
    var list by remember { mutableStateOf(NativeBridge.components(dir)) }
    var busy by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableStateOf<NativeBridge.InstallProgress?>(null) }

    LaunchedEffect(busy) { while (busy != null) { progress = NativeBridge.installProgress(); delay(250) } }

    SwiftCard(Modifier.fillMaxWidth(), title = "GAME COMPONENTS") {
        Text("Android builds of the graphics, input and sound libraries Minecraft needs. Required before the game can start.", color = SwiftColors.TextSecondary, fontSize = 12.sp)
        list.forEachIndexed { i, c ->
            if (i > 0) SwiftDivider()
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(c.label, color = SwiftColors.TextPrimary, fontSize = 14.sp)
                    val p = progress
                    if (busy == c.id && p != null && p.total > 0)
                        Text("${p.downloaded * 100 / p.total}%  ${p.downloaded / 1_000_000} / ${p.total / 1_000_000} MB", color = SwiftColors.TextSecondary, fontSize = 12.sp)
                    else Text("about ${maxOf(1L, c.size / 1_000_000)} MB", color = SwiftColors.TextSecondary, fontSize = 12.sp)
                }
                when {
                    c.installed -> Text("Installed", color = SwiftColors.Accent, fontSize = 13.sp)
                    busy == c.id -> Chip("Cancel", false) { NativeBridge.cancelInstall() }
                    else -> Chip("Install", false) {
                        if (busy == null) {
                            busy = c.id; error = null; progress = null
                            Thread {
                                val err = NativeBridge.installComponent(c.id, dir)
                                list = NativeBridge.components(dir)
                                error = if (err == "cancelled") null else err
                                busy = null
                            }.start()
                        }
                    }
                }
            }
        }
        list.firstOrNull { it.id == "gl4es-114" && it.installed }?.let {
            SwiftDivider()
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Render test", color = SwiftColors.TextPrimary, fontSize = 14.sp)
                    Text("Opens a window, starts OpenGL and draws one blue frame. Shows each step's result.", color = SwiftColors.TextSecondary, fontSize = 12.sp)
                }
                Chip("Run", false) {
                    ctx.startActivity(android.content.Intent(ctx, dev.swift.android.RenderTestActivity::class.java)
                        .putExtra(dev.swift.android.RenderTestActivity.GL4ES, File(dir, "gl4es-114/lib/libgl4es_114.so").path))
                }
            }
        }
        val ready = list.any { it.id == "lwjgl-3.3.3" && it.installed } && listOf("gl4es-114", "ng-gl4es", "mobileglues").any { id -> list.any { it.id == id && it.installed } }
        val runtimes = NativeBridge.installedJavaMajors(File(ctx.filesDir, "runtimes").path)
        val javaMajor = runtimes.filter { it >= 17 }.minOrNull()
        val javaHome = javaMajor?.let { NativeBridge.runtimeHome(it, File(ctx.filesDir, "runtimes").path) }
        SwiftDivider()
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Game window test", color = SwiftColors.TextPrimary, fontSize = 14.sp)
                Text(
                    when {
                        !ready -> "Install LWJGL and a renderer first."
                        javaHome == null -> "Install Java 17 or newer in Settings > Game first."
                        else -> "Starts Java ${javaMajor} with LWJGL, opens a window through Swift's graphics bridge and shows its FPS for 5 seconds. Not Minecraft."
                    },
                    color = SwiftColors.TextSecondary, fontSize = 12.sp,
                )
            }
            if (ready && javaHome != null) Chip("Run", false) {
                ctx.startActivity(android.content.Intent(ctx, dev.swift.android.GameWindowTestActivity::class.java)
                    .putExtra(dev.swift.android.GameWindowTestActivity.JAVA_HOME, javaHome))
            }
        }
        LastLog(File(ctx.filesDir, "logs"))
        error?.let { Text("Install failed: $it", color = SwiftColors.Error, fontSize = 13.sp) }
        Text("Source: Zalith Launcher 2 (GPL-3.0), pinned to one commit and checked by SHA-256.", color = SwiftColors.TextSecondary, fontSize = 11.sp)
    }
}

/** The log of the last game window test. If the test screen closed by itself, this shows how far it got. */
@Composable
private fun LastLog(logs: File) {
    // Re-read whenever the app comes back to the front (the test screen runs in another process and may close itself).
    val owner = LocalContext.current as? androidx.lifecycle.LifecycleOwner
    var tick by remember { mutableIntStateOf(0) }
    DisposableEffect(owner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) tick++ }
        owner?.lifecycle?.addObserver(obs)
        onDispose { owner?.lifecycle?.removeObserver(obs) }
    }
    val text = remember(tick) {
        val log = File(logs, "game-window-test.log").takeIf { it.isFile }?.readText()?.takeLast(2500)
        val crash = File(logs, "game-window-test-crash.log").takeIf { it.isFile }?.readText()?.lineSequence()?.take(25)?.joinToString("\n")
        if (log == null) null else log + (if (crash != null) "\n\n--- Java crash report (start) ---\n$crash" else "")
    } ?: return
    SwiftDivider()
    val ctx = LocalContext.current
    var copied by remember(tick) { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("LAST GAME WINDOW TEST LOG", color = SwiftColors.TextSecondary, fontSize = 11.sp, modifier = Modifier.weight(1f))
        Chip(if (copied) "Copied" else "Copy", copied) {
            (ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager)
                .setPrimaryClip(android.content.ClipData.newPlainText("Swift log", text))
            copied = true
        }
    }
    androidx.compose.foundation.text.selection.SelectionContainer {
        Text(text, color = SwiftColors.TextPrimary, fontSize = 11.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
    }
}
