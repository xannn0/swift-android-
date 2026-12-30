package dev.swift.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import android.content.Intent
import dev.swift.android.GameActivity
import androidx.compose.foundation.clickable
import androidx.compose.ui.platform.LocalContext
import dev.swift.android.NativeBridge
import dev.swift.android.Prefs
import java.io.File

/**
 * Home. Only real state is shown. PLAY starts the selected version in the game process (experimental: no input
 * or sound yet) and is enabled only when the account, version, Java and graphics components are all in place.
 */
@Composable
fun HomeScreen(prefs: Prefs, onNavigate: (Section) -> Unit) {
    val account = prefs.selectedAccount()
    val ctx = LocalContext.current
    val installed = remember { NativeBridge.installedVersions(File(ctx.filesDir, "game").path) }
    var selected by remember { mutableStateOf<String?>(null) }
    val comps = remember { NativeBridge.components(File(ctx.filesDir, "components").path) }
    val runtimes = remember { NativeBridge.installedJavaMajors(File(ctx.filesDir, "runtimes").path) }
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(Gap.block)) {
        Column(
            Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(Gap.card),
        ) {
            SwiftCard(Modifier.fillMaxWidth().pressScale { onNavigate(Section.Accounts) }, title = "ACCOUNT") {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.size(40.dp).background(SwiftColors.Accent.copy(alpha = 0.16f), CircleShape), contentAlignment = Alignment.Center) {
                        Text((account?.name?.take(1) ?: "?").uppercase(), color = SwiftColors.Accent, fontSize = 18.sp, fontWeight = FontWeight.Black)
                    }
                    Column {
                        Text(account?.name ?: "No account", color = SwiftColors.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                        if (account == null) Text("Tap to add one", color = SwiftColors.Warning, fontSize = 12.sp)
                        else Text(if (account.kind == "offline") "Offline account" else account.kind, color = SwiftColors.TextSecondary, fontSize = 12.sp)
                    }
                }
            }
            SwiftCard(Modifier.fillMaxWidth().pressScale { onNavigate(Section.Download) }, title = "GAME") {
                KeyValue("Version", if (installed.isEmpty()) "None installed" else (installed.firstOrNull { it.id == selected } ?: installed[0]).id)
                (installed.firstOrNull { it.id == selected } ?: installed.firstOrNull())?.let { v ->
                    KeyValue("Java", JavaPick.choose(v.javaMajor, runtimes).label())
                }
                KeyValue("Mod loader", "None")
                KeyValue("Downloads", "Idle")
            }
        }
        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Swift", fontSize = 40.sp, fontWeight = FontWeight.Black, color = SwiftColors.TextPrimary)
            Text("Minecraft: Java Edition for Android", color = SwiftColors.TextSecondary, fontSize = 13.sp)
            Spacer(Modifier.height(20.dp))
            val version = installed.firstOrNull { it.id == selected } ?: installed.firstOrNull()
            val pick = version?.let { JavaPick.choose(it.javaMajor, runtimes) }
            val compsDir = File(ctx.filesDir, "components")
            val renderer = version?.let { dev.swift.android.Renderer.choose(prefs.renderer, it.id, compsDir, dev.swift.android.Renderer.lowEnd(ctx, prefs.profile)) }
            val graphicsReady = comps.firstOrNull { it.id == "lwjgl-3.3.3" }?.installed == true && renderer != null
            val javaHome = (pick as? JavaPick.Use)?.let { NativeBridge.runtimeHome(it.major, File(ctx.filesDir, "runtimes").path) }
            val canPlay = account != null && version != null && javaHome != null && graphicsReady
            Box(
                Modifier.fillMaxWidth().height(68.dp)
                    .background(if (canPlay) SwiftColors.Accent else SwiftColors.CardRaised, RoundedCornerShape(22.dp))
                    .then(if (canPlay) Modifier.pressScale {
                        ctx.startActivity(Intent(ctx, GameActivity::class.java).putExtra(GameActivity.JAVA_HOME, javaHome).putExtra(GameActivity.VERSION, version!!.id))
                    } else Modifier),
                contentAlignment = Alignment.Center,
            ) { Text("PLAY", fontSize = 24.sp, fontWeight = FontWeight.Black, color = if (canPlay) SwiftColors.TextPrimary else SwiftColors.Disabled, letterSpacing = 4.sp) }
            Spacer(Modifier.height(6.dp))
            Text(if (canPlay) "Experimental: touch controls on screen, tap the log to dim it" else "Finish the checklist below to play", color = SwiftColors.TextSecondary, fontSize = 11.sp)
            if (installed.size > 1) {
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    installed.take(4).forEach { v -> Chip(v.id, v.id == version?.id) { selected = v.id } }
                }
            }
            Spacer(Modifier.height(6.dp))
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Ready("Account", account != null, account?.name ?: "Add one in Accounts")
                Ready("Game version", version != null, version?.id ?: "Install one in Download")
                Ready("Java", pick is JavaPick.Use, if (pick is JavaPick.Use) "Java ${pick.major}" else if (version == null) "Needs a version" else "Install it in Settings")
                Ready("Sound", comps.firstOrNull { it.id == "openal-soft" }?.installed == true, if (comps.firstOrNull { it.id == "openal-soft" }?.installed == true) "OpenAL" else "Optional: install OpenAL in Settings > Renderer")
                Ready("Graphics", graphicsReady, if (graphicsReady) "LWJGL + ${renderer?.label}" else "Install in Settings > Renderer")
            }
        }
    }
}

/** One line of the pre-launch checklist: a dot, what it is, and its real state. */
@Composable
private fun Ready(label: String, ok: Boolean, detail: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.size(8.dp).background(if (ok) SwiftColors.Accent else SwiftColors.Warning, CircleShape))
        Text(label, color = SwiftColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        Text(detail, color = SwiftColors.TextSecondary, fontSize = 12.sp, maxLines = 1)
    }
}
