package dev.swift.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.swift.android.Prefs

private enum class Dest(val label: String, val icon: ImageVector) {
    Home("Home", Icons.Filled.Home),
    Performance("Performance", Icons.Filled.Info),
    Settings("Settings", Icons.Filled.Settings),
}

/** Landscape shell: slim navigation rail on the left, content on the right. */
@Composable
fun SwiftApp(prefs: Prefs) {
    var dest by rememberSaveable { mutableStateOf(Dest.Home) }
    Row(
        Modifier.fillMaxSize().background(SwiftColors.Background).windowInsetsPadding(WindowInsets.displayCutout).padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Rail(dest) { dest = it }
        Box(Modifier.weight(1f).fillMaxHeight()) {
            when (dest) {
                Dest.Home -> HomeScreen(onOpenPerformance = { dest = Dest.Performance })
                Dest.Performance -> PerformanceScreen(prefs)
                Dest.Settings -> SettingsScreen(prefs)
            }
        }
    }
}

@Composable
private fun Rail(selected: Dest, onSelect: (Dest) -> Unit) {
    Column(
        Modifier.width(92.dp).fillMaxHeight().background(SwiftColors.Surface, RoundedCornerShape(22.dp)).padding(vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("SWIFT", color = SwiftColors.Accent, fontSize = 13.sp, letterSpacing = 3.sp, modifier = Modifier.padding(bottom = 10.dp))
        Dest.values().forEach { d ->
            val on = d == selected
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp)
                    .background(if (on) SwiftColors.Accent.copy(alpha = 0.16f) else androidx.compose.ui.graphics.Color.Transparent, RoundedCornerShape(14.dp))
                    .clickableNoRipple { onSelect(d) }.padding(vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(d.icon, contentDescription = d.label, tint = if (on) SwiftColors.Accent else SwiftColors.TextSecondary)
                Text(d.label, fontSize = 10.sp, color = if (on) SwiftColors.TextPrimary else SwiftColors.TextSecondary)
            }
        }
    }
}
