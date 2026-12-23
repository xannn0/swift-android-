package dev.swift.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun SwiftCard(modifier: Modifier = Modifier, title: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.background(SwiftColors.Card, RoundedCornerShape(18.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (title != null) Text(title, color = SwiftColors.TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp)
        content()
    }
}

@Composable
fun KeyValue(key: String, value: String, valueColor: Color = SwiftColors.TextPrimary) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(key, color = SwiftColors.TextSecondary, fontSize = 14.sp)
        Spacer(Modifier.width(16.dp))
        Text(value, color = valueColor, fontSize = 14.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
fun Chip(label: String, selected: Boolean, onClick: () -> Unit) {
    val bg = if (selected) SwiftColors.Accent else SwiftColors.Surface
    val fg = if (selected) Color.White else SwiftColors.TextSecondary
    Box(
        Modifier.background(bg, RoundedCornerShape(50)).clickableNoRipple(onClick).padding(horizontal = 16.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) { Text(label, color = fg, fontSize = 13.sp, fontWeight = FontWeight.Medium) }
}

@Composable
fun ScreenTitle(text: String) =
    Text(text, style = MaterialTheme.typography.headlineSmall, color = SwiftColors.TextPrimary, fontWeight = FontWeight.Bold)

/** Shown for a section whose feature is not built yet. States what it waits on; has no controls. */
@Composable
fun PendingCard(text: String) = SwiftCard(Modifier.fillMaxWidth()) {
    Text(text, color = SwiftColors.TextSecondary, fontSize = 14.sp)
}
