package dev.swift.android.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.swift.android.ManifestRepo
import dev.swift.android.NativeBridge
import kotlinx.coroutines.delay
import java.io.File

private enum class InstallPhase { Idle, Installing, Failed }

/** Confirm, download and verify one Minecraft version, with live progress. Installing again resumes a failed attempt. */
@Composable
fun VersionInstallDialog(
    version: ManifestRepo.GameVersion, gameDir: File, installed: List<NativeBridge.InstalledVersion>, onChanged: () -> Unit, onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    val done = installed.firstOrNull { it.id == version.id }
    var phase by remember { mutableStateOf(InstallPhase.Idle) }
    var error by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableStateOf<NativeBridge.InstallProgress?>(null) }
    val runtimes = remember(done) { NativeBridge.installedJavaMajors(File(ctx.filesDir, "runtimes").path) }

    LaunchedEffect(phase) { while (phase == InstallPhase.Installing) { progress = NativeBridge.installProgress(); delay(250) } }

    fun start() {
        phase = InstallPhase.Installing; error = null; progress = null
        Thread {
            val err = NativeBridge.installVersion(version, gameDir.path)
            onChanged()
            when (err) {
                null -> phase = InstallPhase.Idle
                "cancelled" -> phase = InstallPhase.Idle
                else -> { error = err; phase = InstallPhase.Failed }
            }
        }.start()
    }

    AlertDialog(
        onDismissRequest = { if (phase != InstallPhase.Installing) onDismiss() },
        containerColor = SwiftColors.Surface,
        title = { Text("Minecraft ${version.id}", color = SwiftColors.TextPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when {
                    phase == InstallPhase.Installing -> {
                        val p = progress
                        val pct = if (p != null && p.total > 0) (p.downloaded * 100 / p.total).toInt() else 0
                        KeyValue("Downloading", "$pct%  ${(p?.downloaded ?: 0) / 1_000_000} / ${(p?.total ?: 0) / 1_000_000} MB")
                        KeyValue("Files", "${p?.filesDone ?: 0} / ${p?.filesTotal ?: 0}")
                        KeyValue("Speed", "${(p?.bytesPerSec ?: 0) / 1000} KB/s")
                        if (!p?.note.isNullOrEmpty()) Text("Retrying. ${p?.note}", color = SwiftColors.Warning, fontSize = 12.sp)
                    }
                    done != null -> {
                        Text("Installed.", color = SwiftColors.TextPrimary, fontSize = 14.sp)
                        val need = done.javaMajor
                        val have = if (need <= 8) 8 in runtimes else runtimes.any { it >= need }
                        KeyValue("Needs", "Java $need")
                        if (have) Text("A compatible Java is installed.", color = SwiftColors.TextSecondary, fontSize = 13.sp)
                        else if (need <= 8) Text("Java 8 isn't available in Swift yet, so this version can't run yet.", color = SwiftColors.Warning, fontSize = 13.sp)
                        else Text("Install Java $need (or newer) in Settings > Game before launching.", color = SwiftColors.Warning, fontSize = 13.sp)
                        Text("Launching isn't built yet.", color = SwiftColors.TextSecondary, fontSize = 12.sp)
                    }
                    else -> Text(
                        "Downloads the game files from Mojang and checks each one. Recent versions are several hundred MB, so use Wi-Fi. If it stops, tap Install again and it continues.",
                        color = SwiftColors.TextSecondary, fontSize = 13.sp,
                    )
                }
                if (phase == InstallPhase.Failed) Text("Install failed: ${error ?: "unknown error"}", color = SwiftColors.Error, fontSize = 13.sp)
            }
        },
        confirmButton = {
            when {
                phase == InstallPhase.Installing -> TextButton({ NativeBridge.cancelInstall() }) { Text("Cancel", color = SwiftColors.TextSecondary) }
                done == null -> TextButton({ start() }) { Text(if (phase == InstallPhase.Failed) "Try again" else "Install", color = SwiftColors.Accent) }
                else -> TextButton(onDismiss) { Text("Close", color = SwiftColors.Accent) }
            }
        },
        dismissButton = { if (phase != InstallPhase.Installing && done == null) TextButton(onDismiss) { Text("Not now", color = SwiftColors.TextSecondary) } },
    )
}
