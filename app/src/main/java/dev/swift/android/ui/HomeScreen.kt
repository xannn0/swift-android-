package dev.swift.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.graphics.Color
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
import dev.swift.android.LwjglPick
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
    val version = installed.firstOrNull { it.id == selected } ?: installed.firstOrNull()
    val pick = version?.let { JavaPick.choose(it.javaMajor, runtimes) }
    val compsDir = File(ctx.filesDir, "components")
    val renderer = version?.let { dev.swift.android.Renderer.choose(prefs.renderer, it.id, compsDir, dev.swift.android.Renderer.lowEnd(ctx, prefs.profile)) }
    val lwjglId = version?.let { LwjglPick.forVersion(File(ctx.filesDir, "game"), it.id) } ?: LwjglPick.V333
    val graphicsReady = comps.firstOrNull { it.id == lwjglId }?.installed == true && renderer != null
    val javaHome = (pick as? JavaPick.Use)?.let { NativeBridge.runtimeHome(it.major, File(ctx.filesDir, "runtimes").path) }
    val canPlay = account != null && version != null && javaHome != null && graphicsReady
    val soundReady = comps.firstOrNull { it.id == "openal-soft" }?.installed == true

    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
        // Left: who is playing, what they are playing, and what it will run on.
        Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Gap.card)) {
            Row(
                Modifier.fillMaxWidth().background(SwiftColors.Card, RoundedCornerShape(20.dp)).clickable { onNavigate(Section.Accounts) }.padding(14.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Box(Modifier.size(48.dp).background(SwiftColors.Accent.copy(alpha = 0.16f), CircleShape), contentAlignment = Alignment.Center) {
                    Text((account?.name?.take(1) ?: "?").uppercase(), color = SwiftColors.Accent, fontSize = 20.sp, fontWeight = FontWeight.Black)
                }
                Column(Modifier.weight(1f)) {
                    Text(account?.name ?: "No account", color = SwiftColors.TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    Text(if (account == null) "Tap to add one" else if (account.kind == "offline") "Offline account" else account.kind,
                        color = if (account == null) SwiftColors.Warning else SwiftColors.TextSecondary, fontSize = 12.sp)
                }
            }
            SwiftCard(Modifier.fillMaxWidth(), title = "Version") {
                if (installed.isEmpty()) {
                    Text("Nothing installed yet.", color = SwiftColors.TextSecondary, fontSize = 13.sp)
                    Chip("Get a version", false) { onNavigate(Section.Download) }
                } else {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        installed.forEach { v -> Chip(v.id, v.id == version?.id) { selected = v.id } }
                    }
                    if (pick != null) KeyValue("Java", pick.label())
                    renderer?.let { KeyValue("Graphics", it.label) }
                    KeyValue("Sound", if (soundReady) "On" else "Off")
                }
            }
        }
        // Right: the one big thing to press, and only the problems that stop it.
        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Swift", fontSize = 36.sp, fontWeight = FontWeight.Black, color = SwiftColors.TextPrimary)
            Text(version?.id?.let { "Minecraft $it" } ?: "Minecraft: Java Edition", color = SwiftColors.TextSecondary, fontSize = 13.sp)
            Spacer(Modifier.height(18.dp))
            Box(
                Modifier.fillMaxWidth().height(64.dp)
                    .background(if (canPlay) SwiftColors.Accent else SwiftColors.CardRaised, RoundedCornerShape(32.dp))
                    .then(if (canPlay) Modifier.pressScale {
                        ctx.startActivity(Intent(ctx, GameActivity::class.java).putExtra(GameActivity.JAVA_HOME, javaHome).putExtra(GameActivity.VERSION, version!!.id))
                    } else Modifier),
                contentAlignment = Alignment.Center,
            ) { Text("Play", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = if (canPlay) Color.White else SwiftColors.Disabled) }
            Spacer(Modifier.height(10.dp))
            if (canPlay) {
                Text("Ready. Edit your touch buttons in Settings > Controls.", color = SwiftColors.TextSecondary, fontSize = 12.sp)
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    if (account == null) Ready("Account", false, "Add one in Accounts")
                    if (version == null) Ready("Game version", false, "Install one in Download")
                    else if (pick !is JavaPick.Use) Ready("Java", false, "Install it in Settings")
                    if (!graphicsReady) Ready("Graphics", false, "Install ${LwjglPick.number(lwjglId).let { "LWJGL $it" }} in Settings > Renderer")
                }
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
