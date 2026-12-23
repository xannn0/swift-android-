package dev.swift.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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

    Column(
        Modifier.fillMaxSize().background(SwiftColors.Background).windowInsetsPadding(WindowInsets.displayCutout).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        TopBar(section, update.info?.version, onUpdate = { showUpdate = true }, onNavigate = { section = it })
        Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            when (section) {
                Section.Download -> Rail(DownloadTab.values().toList(), downloadTab, { it.label }, { it.icon }) { downloadTab = it }
                Section.Settings -> Rail(SettingsTab.values().toList(), settingsTab, { it.label }, { it.icon }) { settingsTab = it }
                else -> {}
            }
            Box(Modifier.weight(1f).fillMaxHeight()) {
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

@Composable
private fun TopBar(section: Section, updateVersion: String?, onUpdate: () -> Unit, onNavigate: (Section) -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(54.dp).background(SwiftColors.Surface, RoundedCornerShape(20.dp)).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (section == Section.Home) {
            Text("SWIFT", color = SwiftColors.Accent, fontSize = 14.sp, fontWeight = FontWeight.Black, letterSpacing = 3.sp, modifier = Modifier.padding(horizontal = 12.dp))
        } else {
            IconButton(Icons.Filled.ArrowBack, "Back", false) { onNavigate(Section.Home) }
            IconButton(Icons.Filled.Home, "Home", false) { onNavigate(Section.Home) }
            Spacer(Modifier.width(6.dp))
            Box(Modifier.background(SwiftColors.Accent.copy(alpha = 0.16f), RoundedCornerShape(50)).padding(horizontal = 16.dp, vertical = 7.dp)) {
                Text(section.title, color = SwiftColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        Spacer(Modifier.weight(1f))
        if (updateVersion != null) { UpdatePill(updateVersion, onUpdate); Spacer(Modifier.width(6.dp)) }
        listOf(Section.Performance, Section.Accounts, Section.Download, Section.Settings).forEach { s ->
            IconButton(s.icon, s.title, section == s) { onNavigate(s) }
        }
    }
}

@Composable
private fun IconButton(icon: ImageVector, description: String, active: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(42.dp).background(if (active) SwiftColors.Accent.copy(alpha = 0.16f) else Color.Transparent, RoundedCornerShape(14.dp)).clickableNoRipple(onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, contentDescription = description, tint = if (active) SwiftColors.Accent else SwiftColors.TextSecondary) }
}

@Composable
private fun <T> Rail(items: List<T>, selected: T, label: (T) -> String, icon: (T) -> ImageVector, onSelect: (T) -> Unit) {
    Column(
        Modifier.width(112.dp).fillMaxHeight().background(SwiftColors.Surface, RoundedCornerShape(22.dp)).verticalScroll(rememberScrollState()).padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        items.forEach { item ->
            val on = item == selected
            Column(
                Modifier.fillMaxWidth().background(if (on) SwiftColors.Accent.copy(alpha = 0.16f) else Color.Transparent, RoundedCornerShape(14.dp))
                    .clickableNoRipple { onSelect(item) }.padding(vertical = 10.dp, horizontal = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(icon(item), contentDescription = label(item), tint = if (on) SwiftColors.Accent else SwiftColors.TextSecondary)
                Text(label(item), fontSize = 11.sp, color = if (on) SwiftColors.TextPrimary else SwiftColors.TextSecondary, maxLines = 1)
            }
        }
    }
}
