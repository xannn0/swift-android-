package dev.swift.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.swift.android.NativeBridge
import dev.swift.android.UpdateController
import dev.swift.android.UpdateController.Phase
import dev.swift.android.Updater
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Release notes are Markdown on GitHub. This shows them as plain text: no `**`, `#` or backticks, and real bullets. */
internal fun plainNotes(md: String): String = md.lines().joinToString("\n") { line ->
    line.trimEnd().replace(Regex("^\\s*#{1,6}\\s+"), "").replace(Regex("^(\\s*)[-*]\\s+"), "$1\u2022 ").replace("**", "").replace("`", "")
}.trim()

/** The accent pill in the top bar. Only exists while a newer version is available. */
@Composable
fun UpdatePill(version: String, onClick: () -> Unit) {
    Box(Modifier.background(SwiftColors.Accent, RoundedCornerShape(50)).clickableNoRipple(onClick).padding(horizontal = 14.dp, vertical = 8.dp)) {
        Text("Update $version", color = androidx.compose.ui.graphics.Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}

/** What's new, then download, verify, and hand over to Android's installer. */
@Composable
fun UpdateDialog(update: UpdateController, onDismiss: () -> Unit) {
    val info = update.info ?: run { onDismiss(); return }
    val ctx = LocalContext.current
    var progress by remember { mutableStateOf<NativeBridge.InstallProgress?>(null) }
    var needsPermission by remember { mutableStateOf(false) }

    LaunchedEffect(update.phase) {
        while (update.phase == Phase.Downloading) { progress = NativeBridge.installProgress(); delay(250) }
    }
    // Once the file is verified, open Android's installer. It asks the user to confirm; nothing installs silently.
    LaunchedEffect(update.phase) {
        if (update.phase == Phase.Ready) update.downloadedFile()?.let { ctx.startActivity(Updater.installIntent(ctx, it)) }
    }

    AlertDialog(
        onDismissRequest = { if (update.phase != Phase.Downloading) onDismiss() },
        containerColor = SwiftColors.Surface,
        title = { Text("Swift Android ${info.version}", color = SwiftColors.TextPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("You have ${update.current}. Download size ${info.apkSize / 1_000_000} MB.", color = SwiftColors.TextSecondary, fontSize = 13.sp)
                Column(Modifier.heightIn(max = 160.dp).verticalScroll(rememberScrollState())) {
                    Text(plainNotes(info.notes).ifBlank { "No release notes." }, color = SwiftColors.TextPrimary, fontSize = 13.sp)
                }
                when (update.phase) {
                    Phase.Downloading -> {
                        val p = progress
                        val pct = if (p != null && p.total > 0) (p.downloaded * 100 / p.total).toInt() else 0
                        KeyValue("Downloading", "$pct%  ${(p?.downloaded ?: 0) / 1_000_000} / ${(p?.total ?: 0) / 1_000_000} MB")
                        // If the network is failing, say so and say why, instead of sitting at 0%.
                        if (!p?.note.isNullOrEmpty()) Text("Retrying. ${p?.note}", color = SwiftColors.Warning, fontSize = 12.sp)
                    }
                    Phase.Ready -> Text("Downloaded and checked against the published SHA-256. Android will ask you to confirm the install.", color = SwiftColors.TextSecondary, fontSize = 13.sp)
                    Phase.Failed -> Text("Update failed: ${update.error ?: "unknown error"}", color = SwiftColors.Error, fontSize = 13.sp)
                    Phase.Idle -> {}
                }
                if (update.phase == Phase.Idle || update.phase == Phase.Ready) Text(
                    "Android may show a Play Protect notice because Swift doesn't come from the Play Store. This is expected for apps installed from outside it. Tap \"Install anyway\".",
                    color = SwiftColors.TextSecondary, fontSize = 12.sp,
                )
                if (needsPermission) Text(
                    "Android needs your permission to let Swift open the installer. Turn on \"Allow from this source\", come back, and tap again.",
                    color = SwiftColors.Warning, fontSize = 13.sp,
                )
            }
        },
        confirmButton = {
            when (update.phase) {
                Phase.Downloading -> TextButton({ update.cancel() }) { Text("Cancel", color = SwiftColors.TextSecondary) }
                Phase.Ready -> TextButton({ update.downloadedFile()?.let { ctx.startActivity(Updater.installIntent(ctx, it)) } }) { Text("Install", color = SwiftColors.Accent) }
                else -> TextButton({
                    if (Updater.canInstall(ctx)) { needsPermission = false; update.download() }
                    else { needsPermission = true; ctx.startActivity(Updater.allowInstallsIntent(ctx)) }
                }) { Text(if (update.phase == Phase.Failed) "Try again" else "Download and install", color = SwiftColors.Accent) }
            }
        },
        dismissButton = { if (update.phase != Phase.Downloading) TextButton(onDismiss) { Text("Later", color = SwiftColors.TextSecondary) } },
    )
}

/** Settings > Launcher: the version you run and a manual check. */
@Composable
fun LauncherSettings(update: UpdateController, onOpenUpdate: () -> Unit) {
    val scope = rememberCoroutineScope()
    SwiftCard(Modifier.fillMaxWidth(), title = "APP VERSION") {
        KeyValue("Swift Android", update.current)
        val info = update.info
        when {
            update.checking -> Text("Checking for updates…", color = SwiftColors.TextSecondary, fontSize = 13.sp)
            info != null -> {
                Text("Version ${info.version} is available.", color = SwiftColors.TextPrimary, fontSize = 13.sp)
                Chip("View update", true, onOpenUpdate)
            }
            else -> {
                if (update.checkError != null) Text("Couldn't check: ${update.checkError}", color = SwiftColors.Warning, fontSize = 13.sp)
                else if (update.checkedOnce) Text("You're up to date.", color = SwiftColors.TextSecondary, fontSize = 13.sp)
                Chip("Check for updates", false) { scope.launch { update.check(force = true) } }
            }
        }
    }
}
