package dev.swift.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
    Column(
        Modifier.fillMaxSize().background(SwiftColors.Background).padding(start = side + 12.dp, end = side + 12.dp, top = 10.dp, bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(Gap.block),
    ) {
        TopBar(section, update.info?.version, onUpdate = { showUpdate = true }, onNavigate = { section = it })
        Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Gap.block)) {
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
    val shape = RoundedCornerShape(18.dp)
    Row(
        Modifier.fillMaxWidth().height(52.dp).background(SwiftColors.Surface, shape).border(1.dp, SwiftColors.Border, shape).padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        if (section == Section.Home) {
            Text("SWIFT", color = SwiftColors.Accent, fontSize = 14.sp, fontWeight = FontWeight.Black, letterSpacing = 3.sp, modifier = Modifier.padding(horizontal = 12.dp))
        } else {
            IconButton(Icons.Filled.ArrowBack, "Back", false) { onNavigate(Section.Home) }
            IconButton(Icons.Filled.Home, "Home", false) { onNavigate(Section.Home) }
            Spacer(Modifier.width(8.dp))
            Row(
                Modifier.height(34.dp).background(SwiftColors.Accent.copy(alpha = 0.16f), RoundedCornerShape(50)).padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(section.icon, null, tint = SwiftColors.Accent, modifier = Modifier.size(18.dp))
                Text(section.title, color = SwiftColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        Spacer(Modifier.weight(1f))
        if (updateVersion != null) { UpdatePill(updateVersion, onUpdate); Spacer(Modifier.width(8.dp)) }
        listOf(Section.Performance, Section.Accounts, Section.Download, Section.Settings).forEach { s ->
            IconButton(s.icon, s.title, section == s) { onNavigate(s) }
        }
    }
}

@Composable
private fun IconButton(icon: ImageVector, description: String, active: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(40.dp).background(if (active) SwiftColors.Accent.copy(alpha = 0.16f) else Color.Transparent, RoundedCornerShape(12.dp)).clickableNoRipple(onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, contentDescription = description, tint = if (active) SwiftColors.Accent else SwiftColors.TextSecondary, modifier = Modifier.size(22.dp)) }
}

/** Compact side rail: icon and label side by side so five entries fit a short landscape screen without scrolling. */
@Composable
private fun <T> Rail(items: List<T>, selected: T, label: (T) -> String, icon: (T) -> ImageVector, onSelect: (T) -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Column(
        Modifier.width(150.dp).fillMaxHeight().background(SwiftColors.Surface, shape).border(1.dp, SwiftColors.Border, shape)
            .verticalScroll(rememberScrollState()).padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        items.forEach { item ->
            val on = item == selected
            Row(
                Modifier.fillMaxWidth().height(44.dp).background(if (on) SwiftColors.Accent.copy(alpha = 0.16f) else Color.Transparent, RoundedCornerShape(12.dp))
                    .clickableNoRipple { onSelect(item) }.padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(icon(item), contentDescription = null, tint = if (on) SwiftColors.Accent else SwiftColors.TextSecondary, modifier = Modifier.size(20.dp))
                Text(label(item), fontSize = 14.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (on) SwiftColors.TextPrimary else SwiftColors.TextSecondary, maxLines = 1)
            }
        }
    }
}
