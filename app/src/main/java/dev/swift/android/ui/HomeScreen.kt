package dev.swift.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Home. Only real state is shown: there is no account, version install or launch engine yet,
 * so Play is disabled and says why instead of pretending to work.
 */
@Composable
fun HomeScreen(onOpenPerformance: () -> Unit) {
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.Center) {
                Text("Swift", fontSize = 44.sp, fontWeight = FontWeight.Black, color = SwiftColors.TextPrimary)
                Text("Minecraft: Java Edition for Android", color = SwiftColors.TextSecondary, fontSize = 14.sp)
            }
            SwiftCard(Modifier.fillMaxWidth(), title = "ACCOUNT") {
                KeyValue("Account", "None")
                KeyValue("Status", "Sign-in not available yet", SwiftColors.Warning)
            }
            SwiftCard(Modifier.fillMaxWidth(), title = "GAME") {
                KeyValue("Version", "None installed")
                KeyValue("Mod loader", "None")
                KeyValue("Downloads", "Idle")
            }
        }
        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                Modifier.fillMaxWidth().height(84.dp).background(SwiftColors.Disabled.copy(alpha = 0.35f), RoundedCornerShape(24.dp)),
                contentAlignment = Alignment.Center,
            ) { Text("PLAY", fontSize = 26.sp, fontWeight = FontWeight.Black, color = SwiftColors.Disabled, letterSpacing = 4.sp) }
            Spacer(Modifier.height(10.dp))
            Text("Launching isn't implemented yet.", color = SwiftColors.TextSecondary, fontSize = 13.sp)
            Spacer(Modifier.height(14.dp))
            Chip("View device performance", selected = false, onClick = onOpenPerformance)
        }
    }
}
