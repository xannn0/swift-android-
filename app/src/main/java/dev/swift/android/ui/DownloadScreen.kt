package dev.swift.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.swift.android.ManifestRepo
import dev.swift.android.NativeBridge
import dev.swift.android.ManifestRepo.Kind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun DownloadScreen(tab: DownloadTab) {
    when (tab) {
        DownloadTab.Game -> GameList()
        DownloadTab.Modpack -> PendingCard("Modpack search (Modrinth and CurseForge) needs the install engine and mod-loader support. Not built yet.")
        DownloadTab.Mod -> PendingCard("Mod search and install (Modrinth and CurseForge) needs an installed game version and a mod loader first. Not built yet.")
        DownloadTab.ResourcePack -> PendingCard("Resource pack downloads need game instances to install into. Not built yet.")
        DownloadTab.Saves -> PendingCard("World management needs game instances. Not built yet.")
    }
}

@Composable
private fun GameList() {
    val ctx = LocalContext.current
    val cache = remember { File(ctx.filesDir, "game/version_manifest_v2.json") }
    var kind by rememberSaveable { mutableStateOf(Kind.Release) }
    var query by rememberSaveable { mutableStateOf("") }
    var reload by remember { mutableIntStateOf(0) }
    var force by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var data by remember { mutableStateOf<ManifestRepo.Loaded?>(null) }
    val gameDir = remember { File(ctx.filesDir, "game") }
    var installed by remember { mutableStateOf(NativeBridge.installedVersions(gameDir.path)) }
    var onlyInstalled by rememberSaveable { mutableStateOf(false) }
    var target by remember { mutableStateOf<ManifestRepo.GameVersion?>(null) }

    LaunchedEffect(reload) {
        loading = true
        val f = force; force = false
        data = withContext(Dispatchers.IO) { ManifestRepo.load(cache, f) }
        loading = false
    }

    val all = data?.versions.orEmpty()
    val installedIds = installed.map { it.id }.toSet()
    val shown = remember(all, kind, query, onlyInstalled, installed) {
        all.filter { (if (onlyInstalled) it.id in installedIds else it.kind == kind) && it.id.contains(query.trim(), ignoreCase = true) }
    }

    InstallDialogHost(target, gameDir, installed, onChanged = { installed = NativeBridge.installedVersions(gameDir.path) }, onDismiss = { target = null })
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Kind.values().forEach { k -> Chip(k.label, !onlyInstalled && k == kind) { kind = k; onlyInstalled = false } }
                Chip("Installed", onlyInstalled) { onlyInstalled = true }
            }
            Row(
                Modifier.width(190.dp).height(42.dp).background(SwiftColors.Surface, RoundedCornerShape(50)).padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Filled.Search, null, tint = SwiftColors.TextSecondary)
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) Text("Search", color = SwiftColors.Disabled, fontSize = 14.sp, maxLines = 1)
                    BasicTextField(
                        value = query, onValueChange = { query = it }, singleLine = true,
                        textStyle = TextStyle(color = SwiftColors.TextPrimary, fontSize = 14.sp),
                        cursorBrush = SolidColor(SwiftColors.Accent), modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            Box(Modifier.size(42.dp).background(SwiftColors.Surface, RoundedCornerShape(50)).clickableNoRipple { force = true; reload++ }, contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Refresh, "Refresh", tint = SwiftColors.TextSecondary)
            }
        }
        val d = data
        if (d != null && d.stale) {
            Text("Offline: showing the saved list (${d.error}).", color = SwiftColors.Warning, fontSize = 12.sp)
        }
        Text("Tap a version to install it. This is Mojang's live version list. Launching isn't built yet.", color = SwiftColors.TextSecondary, fontSize = 12.sp)
        when {
            loading && d == null -> Text("Loading versions…", color = SwiftColors.TextSecondary, fontSize = 14.sp)
            d != null && d.versions.isEmpty() -> SwiftCard(Modifier.fillMaxWidth()) {
                Text("Couldn't load the version list: ${d.error ?: "unknown error"}", color = SwiftColors.Error, fontSize = 14.sp)
            }
            shown.isEmpty() -> Text(if (onlyInstalled && query.isBlank()) "Nothing installed yet." else "No versions match.", color = SwiftColors.TextSecondary, fontSize = 14.sp)
            else -> LazyVerticalGrid(
                GridCells.Fixed(2), Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(shown, key = { it.id }) { v ->
                    Row(
                        Modifier.fillMaxWidth().background(SwiftColors.Card, RoundedCornerShape(14.dp)).border(1.dp, SwiftColors.Border, RoundedCornerShape(14.dp))
                            .clickableNoRipple { target = v }.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(v.id, color = SwiftColors.TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                            Text(v.date, color = SwiftColors.TextSecondary, fontSize = 12.sp)
                        }
                        if (v.id in installedIds) Badge("Installed", SwiftColors.Accent) else Badge(v.kind.label, kindColor(v.kind))
                    }
                }
            }
        }
    }
}

@Composable
private fun InstallDialogHost(target: ManifestRepo.GameVersion?, gameDir: File, installed: List<NativeBridge.InstalledVersion>, onChanged: () -> Unit, onDismiss: () -> Unit) {
    if (target != null) VersionInstallDialog(target, gameDir, installed, onChanged, onDismiss)
}

private fun kindColor(k: Kind) = when (k) {
    Kind.Release -> SwiftColors.Accent
    Kind.Snapshot -> SwiftColors.Warning
    Kind.AprilFools -> androidx.compose.ui.graphics.Color(0xFFB57BFF)
    Kind.Old -> SwiftColors.TextSecondary
}
