package dev.swift.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.swift.android.Prefs

/**
 * Home. Only real state is shown. There is no version install or launch engine yet,
 * so Play is disabled and says why instead of pretending to work.
 * Landscape phones are short, so the left column scrolls instead of squeezing its cards.
 */
@Composable
fun HomeScreen(prefs: Prefs, onNavigate: (Section) -> Unit) {
    val account = prefs.selectedAccount()
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(
            Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SwiftCard(Modifier.fillMaxWidth().clickableNoRipple { onNavigate(Section.Accounts) }, title = "ACCOUNT") {
                if (account == null) {
                    KeyValue("Account", "None")
                    KeyValue("Status", "Tap to add one", SwiftColors.Warning)
                } else {
                    KeyValue("Account", account.name)
                    KeyValue("Type", if (account.kind == "offline") "Offline" else account.kind)
                }
            }
            SwiftCard(Modifier.fillMaxWidth().clickableNoRipple { onNavigate(Section.Download) }, title = "GAME") {
                KeyValue("Version", "None installed")
                KeyValue("Mod loader", "None")
                KeyValue("Downloads", "Idle")
            }
        }
        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Swift", fontSize = 36.sp, fontWeight = FontWeight.Black, color = SwiftColors.TextPrimary)
            Text("Minecraft: Java Edition for Android", color = SwiftColors.TextSecondary, fontSize = 13.sp)
            Spacer(Modifier.height(18.dp))
            Box(
                Modifier.fillMaxWidth().height(76.dp).background(SwiftColors.Disabled.copy(alpha = 0.35f), RoundedCornerShape(24.dp)),
                contentAlignment = Alignment.Center,
            ) { Text("PLAY", fontSize = 26.sp, fontWeight = FontWeight.Black, color = SwiftColors.Disabled, letterSpacing = 4.sp) }
            Spacer(Modifier.height(8.dp))
            Text("Launching isn't implemented yet.", color = SwiftColors.TextSecondary, fontSize = 13.sp)
        }
    }
}
