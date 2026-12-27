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
import androidx.compose.ui.platform.LocalContext
import dev.swift.android.NativeBridge
import dev.swift.android.Prefs
import java.io.File

/**
 * Home. Only real state is shown. There is no version install or launch engine yet,
 * so Play is disabled and says why instead of pretending to work.
 */
@Composable
fun HomeScreen(prefs: Prefs, onNavigate: (Section) -> Unit) {
    val account = prefs.selectedAccount()
    val ctx = LocalContext.current
    val installed = remember { NativeBridge.installedVersions(File(ctx.filesDir, "game").path) }
    val runtimes = remember { NativeBridge.installedJavaMajors(File(ctx.filesDir, "runtimes").path) }
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(Gap.block)) {
        Column(
            Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(Gap.card),
        ) {
            SwiftCard(Modifier.fillMaxWidth().clickableNoRipple { onNavigate(Section.Accounts) }, title = "ACCOUNT") {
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
            SwiftCard(Modifier.fillMaxWidth().clickableNoRipple { onNavigate(Section.Download) }, title = "GAME") {
                KeyValue("Version", when (installed.size) { 0 -> "None installed"; 1 -> installed[0].id; else -> "${installed[0].id} +${installed.size - 1}" })
                installed.firstOrNull()?.let { v ->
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
            Box(
                Modifier.fillMaxWidth().height(68.dp).background(SwiftColors.CardRaised, RoundedCornerShape(22.dp)),
                contentAlignment = Alignment.Center,
            ) { Text("PLAY", fontSize = 24.sp, fontWeight = FontWeight.Black, color = SwiftColors.Disabled, letterSpacing = 4.sp) }
            Spacer(Modifier.height(8.dp))
            Spacer(Modifier.height(4.dp))
            val version = installed.firstOrNull()
            val pick = version?.let { JavaPick.choose(it.javaMajor, runtimes) }
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Ready("Account", account != null, account?.name ?: "Add one in Accounts")
                Ready("Game version", version != null, version?.id ?: "Install one in Download")
                Ready("Java", pick is JavaPick.Use, if (pick is JavaPick.Use) "Java ${pick.major}" else if (version == null) "Needs a version" else "Install it in Settings")
                Ready("Launch engine", false, "Not built yet")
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
