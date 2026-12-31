package dev.swift.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import dev.swift.android.Prefs
import dev.swift.android.UpdateController

enum class Section(val title: String, val icon: ImageVector) {
    Home("Home", Icons.Filled.Home),
    Download("Download", SwiftIcons.Download),
    Accounts("Accounts", Icons.Filled.AccountCircle),
    Settings("Settings", Icons.Filled.Settings),
    Performance("Performance", Icons.Filled.Info),
}

enum class DownloadTab(val label: String, val icon: ImageVector) {
    Game("Game", Icons.Filled.PlayArrow),
    Modpack("Modpack", Icons.Filled.List),
    Mod("Mod", Icons.Filled.Build),
    ResourcePack("Resource Pack", Icons.Filled.Face),
    ShaderPack("Shader Pack", Icons.Filled.Create),
    Saves("Saves", Icons.Filled.Star),
}

enum class SettingsTab(val label: String, val icon: ImageVector) {
    Renderer("Renderer", SwiftIcons.Display),
    Game("Game", Icons.Filled.PlayArrow),
    Controls("Controls", SwiftIcons.Mouse),
    Gamepad("Gamepad", SwiftIcons.Gamepad),
    Launcher("Launcher", Icons.Filled.Settings),
}

/**
 * Landscape shell: a top bar (back, home, current-section pill, section shortcuts) over an optional
 * left rail and the content. The layout follows Zalith Launcher 2's structure; the look is Swift's own.
 */
@Composable
fun SwiftApp(prefs: Prefs) {
    var section by rememberSaveable { mutableStateOf(Section.Home) }
    var downloadTab by rememberSaveable { mutableStateOf(DownloadTab.Game) }
    var settingsTab by rememberSaveable { mutableStateOf(SettingsTab.Game) }

    val ctx = LocalContext.current
    val update = remember { UpdateController(ctx, prefs) }
    var showUpdate by remember { mutableStateOf(false) }
    // Look for a newer release every time the app opens. A failure (offline, rate limit) stays silent here.
    LaunchedEffect(Unit) { update.check() }

    BackHandler(enabled = section != Section.Home) { section = Section.Home }

    // The camera cut-out only pads one side. Use the same margin on both sides so the layout looks centred.
    val density = LocalDensity.current
    val dir = LocalLayoutDirection.current
    val cutout = WindowInsets.displayCutout
    val side = with(density) { maxOf(cutout.getLeft(density, dir), cutout.getRight(density, dir)).toDp() }
    Row(
        Modifier.fillMaxSize().background(SwiftColors.Background).padding(start = side, end = side),
    ) {
        NavRail(section, onNavigate = { section = it })
        Column(Modifier.weight(1f).fillMaxHeight().padding(start = 4.dp, end = 14.dp, top = 12.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Header(section, update.info?.version, onUpdate = { showUpdate = true })
            when (section) {
                Section.Download -> Tabs(DownloadTab.values().toList(), downloadTab, { it.label }) { downloadTab = it }
                Section.Settings -> Tabs(SettingsTab.values().toList(), settingsTab, { it.label }) { settingsTab = it }
                else -> {}
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when (section) {
                    Section.Home -> HomeScreen(prefs, onNavigate = { section = it })
                    Section.Download -> DownloadScreen(downloadTab)
                    Section.Accounts -> AccountsScreen(prefs)
                    Section.Settings -> SettingsScreen(prefs, settingsTab, update, onOpenUpdate = { showUpdate = true })
                    Section.Performance -> PerformanceScreen(prefs)
                }
            }
        }
    }
    if (showUpdate) UpdateDialog(update, onDismiss = { showUpdate = false })
}

/** Slim icon rail on the left: always there, one tap to anywhere. */
@Composable
private fun NavRail(section: Section, onNavigate: (Section) -> Unit) {
    Column(
        Modifier.width(84.dp).fillMaxHeight().background(SwiftColors.Surface).verticalScroll(rememberScrollState()).padding(vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text("SWIFT", color = SwiftColors.Accent, fontSize = 12.sp, fontWeight = FontWeight.Black, letterSpacing = 3.sp, modifier = Modifier.padding(bottom = 8.dp))
        listOf(Section.Home, Section.Download, Section.Accounts, Section.Performance, Section.Settings).forEach { s ->
            val on = section == s
            Column(
                Modifier.width(68.dp).background(if (on) SwiftColors.Accent.copy(alpha = 0.16f) else Color.Transparent, RoundedCornerShape(16.dp))
                    .clickableNoRipple { onNavigate(s) }.padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Icon(s.icon, contentDescription = s.title, tint = if (on) SwiftColors.Accent else SwiftColors.TextSecondary, modifier = Modifier.size(24.dp))
                Text(s.title, fontSize = 10.sp, maxLines = 1, color = if (on) SwiftColors.TextPrimary else SwiftColors.TextSecondary, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal)
            }
        }
    }
}

@Composable
private fun Header(section: Section, updateVersion: String?, onUpdate: () -> Unit) {
    Row(Modifier.fillMaxWidth().height(36.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(if (section == Section.Home) "Play" else section.title, color = SwiftColors.TextPrimary, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.weight(1f))
        if (updateVersion != null) UpdatePill(updateVersion, onUpdate)
    }
}

/** Plain text tabs with an underline for the current one. */
@Composable
private fun <T> Tabs(items: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(22.dp)) {
        items.forEach { item ->
            val on = item == selected
            Column(Modifier.clickableNoRipple { onSelect(item) }, horizontalAlignment = Alignment.CenterHorizontally) {
                Text(label(item), fontSize = 14.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (on) SwiftColors.TextPrimary else SwiftColors.TextSecondary, maxLines = 1, modifier = Modifier.padding(vertical = 6.dp))
                Box(Modifier.height(2.dp).width(28.dp).background(if (on) SwiftColors.Accent else Color.Transparent, RoundedCornerShape(2.dp)))
            }
        }
    }
}
