package dev.swift.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Search
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.swift.android.Http
import dev.swift.android.NativeBridge
import dev.swift.android.Prefs
import dev.swift.android.Updater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private val LOADERS = listOf("fabric", "quilt", "forge", "neoforge")

private fun folderOf(kind: String) = when (kind) { "mod" -> "mods"; "resourcepack" -> "resourcepacks"; else -> "shaderpacks" }
private fun nounOf(kind: String) = when (kind) { "mod" -> "mods"; "resourcepack" -> "resource packs"; else -> "shader packs" }
private fun count(n: Long) = when { n >= 1_000_000 -> "%.1fM".format(n / 1e6); n >= 1_000 -> "%.1fk".format(n / 1e3); else -> "$n" }
private fun size(b: Long) = if (b >= 1_000_000) "%.1f MB".format(b / 1e6) else "${maxOf(1L, b / 1000)} KB"

/**
 * Search Modrinth and install into a profile. A profile is an installed game version; each one has its own
 * mods, resourcepacks and shaderpacks folders under instances/<version>/.
 */
/** The Minecraft version inside a profile id: "1.21.4" as is, "fabric-loader-0.16.10-1.21.4" gives "1.21.4". */
internal fun mcVersionOf(id: String): String {
    val plain = Regex("^\\d+(\\.\\d+)+(-(pre|rc)\\d+)?$|^\\d{2}w\\d{2}[a-z]$")
    if (plain.matches(id)) return id
    return id.split('-', '_').reversed().firstOrNull { plain.matches(it) } ?: id.substringAfterLast('-')
}

/** The loader a profile id says it has, or null for a plain version. */
internal fun loaderOf(id: String): String? = listOf("neoforge", "fabric", "quilt", "forge").firstOrNull { id.lowercase().contains(it) }

@Composable
fun ContentScreen(kind: String) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { Prefs(ctx) }
    val versions = remember { NativeBridge.installedVersions(File(ctx.filesDir, "game").path) }
    if (versions.isEmpty()) {
        SwiftCard(Modifier.fillMaxWidth(), title = nounOf(kind).uppercase()) {
            Text("Install a game version first (Download > Game). Each version is a profile with its own ${nounOf(kind)}.", color = SwiftColors.TextSecondary, fontSize = 14.sp)
        }
        return
    }
    val appVersion = remember { Updater.currentVersion(ctx) }
    var profile by rememberSaveable { mutableStateOf(versions.first().id) }
    if (versions.none { it.id == profile }) profile = versions.first().id
    var loader by remember(profile) { mutableStateOf(loaderOf(profile) ?: prefs.contentLoader) }
    val mc = mcVersionOf(profile)
    var query by rememberSaveable(kind) { mutableStateOf("") }
    var searchTick by remember(kind) { mutableIntStateOf(0) }
    var hits by remember(kind) { mutableStateOf<List<NativeBridge.ContentHit>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var busyId by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableStateOf<NativeBridge.InstallProgress?>(null) }
    val dir = File(ctx.filesDir, "instances/$profile/${folderOf(kind)}")
    var files by remember(kind, profile) { mutableStateOf(NativeBridge.contentList(dir.path)) }
    var confirm by remember { mutableStateOf<String?>(null) }
    val useLoader = if (kind == "mod") loader else ""

    LaunchedEffect(kind, mc, loader, searchTick) {
        loading = true
        try {
            hits = withContext(Dispatchers.IO) {
                NativeBridge.contentParseSearch(Http.getModrinth(NativeBridge.contentSearchUrl(query, kind, mc, useLoader, 0), appVersion))
            }
            message = if (hits.isEmpty()) "Nothing found for Minecraft $mc${if (useLoader.isNotEmpty()) " with $useLoader" else ""}. Try another loader or search word." else null
        } catch (e: Exception) { hits = emptyList(); message = "Couldn't search: ${e.message}" }
        loading = false
    }
    LaunchedEffect(busyId) { while (busyId != null) { progress = NativeBridge.installProgress(); delay(250) } }

    var showInstalled by rememberSaveable(kind) { mutableStateOf(false) }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(Gap.inner)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Chip("Browse", !showInstalled) { showInstalled = false }
            Chip("Installed (${files.size})", showInstalled) { showInstalled = true }
            Spacer(Modifier.weight(1f))
            Text("Profile: $profile", color = SwiftColors.TextSecondary, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (!showInstalled) Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Gap.inner)) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Profile", color = SwiftColors.TextSecondary, fontSize = 12.sp)
                versions.forEach { v -> Chip(v.id, v.id == profile) { profile = v.id; message = null } }
                if (kind == "mod") {
                    Spacer(Modifier.width(8.dp))
                    Text("Loader", color = SwiftColors.TextSecondary, fontSize = 12.sp)
                    LOADERS.forEach { l -> Chip(l, l == loader) { loader = l; prefs.contentLoader = l } }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier.weight(1f).height(50.dp).background(SwiftColors.Surface, RoundedCornerShape(50)).padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Filled.Search, null, tint = SwiftColors.TextSecondary)
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (query.isEmpty()) Text("Search ${nounOf(kind)}", color = SwiftColors.Disabled, fontSize = 16.sp, maxLines = 1)
                        BasicTextField(
                            value = query, onValueChange = { query = it }, singleLine = true,
                            textStyle = TextStyle(color = SwiftColors.TextPrimary, fontSize = 16.sp), cursorBrush = SolidColor(SwiftColors.Accent),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { searchTick++ }),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                Chip("Search", false) { searchTick++ }
            }
            if (kind == "mod") Text("Searching Minecraft $mc for $loader mods. A mod only runs if $loader is installed in this version; Swift can't install loaders yet.", color = SwiftColors.Disabled, fontSize = 12.sp)
            when {
                loading -> Text("Searching…", color = SwiftColors.TextSecondary, fontSize = 13.sp)
                message != null -> Text(message!!, color = SwiftColors.TextSecondary, fontSize = 13.sp)
            }
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxSize()) {
                items(hits, key = { it.id }) { h ->
                    Row(
                        Modifier.fillMaxWidth().background(SwiftColors.Card, RoundedCornerShape(18.dp)).padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        RemoteIcon(h.iconUrl, h.title, 60.dp)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(h.title, color = SwiftColors.TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(h.description, color = SwiftColors.TextSecondary, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text("${h.author}  ·  ${count(h.downloads)} downloads", color = SwiftColors.Disabled, fontSize = 12.sp, maxLines = 1)
                        }
                        if (busyId == h.id) {
                            val p = progress
                            Text(if (p != null && p.total > 0) "${p.downloaded * 100 / p.total}%" else "…", color = SwiftColors.Accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        } else Box(
                            Modifier.size(46.dp).background(SwiftColors.Accent.copy(alpha = 0.16f), CircleShape)
                                .pressScale {
                                    if (busyId != null) return@pressScale
                                    busyId = h.id; message = null
                                    scope.launch {
                                        try {
                                            val name = withContext(Dispatchers.IO) {
                                                val body = Http.getModrinth(NativeBridge.contentVersionsUrl(h.id, mc, useLoader, kind), appVersion)
                                                val pick = NativeBridge.contentPick(body, kind)
                                                NativeBridge.contentInstall(kind, pick, dir.path)
                                                pick.filename
                                            }
                                            files = NativeBridge.contentList(dir.path)
                                            message = "Installed $name for Minecraft $mc in $profile."
                                        } catch (e: Exception) { message = "Couldn't install ${h.title} for Minecraft $mc${if (useLoader.isNotEmpty()) " ($useLoader)" else ""}: ${e.message?.replace("no version for this game version and loader", "it has no release for this version and loader")}" }
                                        busyId = null
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) { Icon(Icons.Filled.Add, "Install ${h.title}", tint = SwiftColors.Accent) }
                    }
                }
            }
        }
        else Column(Modifier.weight(1f).fillMaxWidth().background(SwiftColors.Card, RoundedCornerShape(20.dp)).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("INSTALLED IN $profile", color = SwiftColors.TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.2.sp)
            if (files.isEmpty()) Text("Nothing yet. Open Browse and tap + on a result to add it.", color = SwiftColors.TextSecondary, fontSize = 15.sp)
            message?.let { Text(it, color = SwiftColors.TextSecondary, fontSize = 13.sp) }
            LazyColumn(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                items(files, key = { it.name }) { f ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Filled.Check, null, tint = SwiftColors.Accent, modifier = Modifier.size(16.dp))
                        Column(Modifier.weight(1f)) {
                            Text(f.name, color = SwiftColors.TextPrimary, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(size(f.size), color = SwiftColors.TextSecondary, fontSize = 12.sp)
                        }
                        if (confirm == f.name) Chip("Remove?", true) {
                            try { NativeBridge.contentRemove(dir.path, f.name); files = NativeBridge.contentList(dir.path) } catch (e: Exception) { message = "Couldn't remove: ${e.message}" }
                            confirm = null
                        } else Box(Modifier.size(42.dp).pressScale { confirm = f.name }, contentAlignment = Alignment.Center) {
                            Icon(Icons.Filled.Delete, "Remove ${f.name}", tint = SwiftColors.TextSecondary, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
    }
}
