package dev.swift.android.ui

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import dev.swift.android.NativeBridge
import dev.swift.android.NativeProbe

/** Settings > Launcher: whether the native libraries loaded on this phone. */
@Composable
fun NativeLayerCard() {
    val ctx = LocalContext.current
    val ver = try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName } catch (e: Exception) { "?" }
    SwiftCard(Modifier.fillMaxWidth(), title = "NATIVE LAYER") {
        KeyValue("Launcher version", ver ?: "?")
        KeyValue("Rust core", if (NativeBridge.isAvailable) "Loaded" else "Not loaded")
        KeyValue("C layer", if (NativeProbe.loadError == null) "Loaded" else "Not loaded")
        NativeProbe.describe()?.let { Text("C layer built with $it", color = SwiftColors.TextSecondary, fontSize = 12.sp) }
        NativeProbe.loadError?.let { Text(it, color = SwiftColors.Warning, fontSize = 12.sp) }
    }
}
