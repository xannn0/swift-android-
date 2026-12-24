package dev.swift.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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

/** One spacing scale for the whole app: 12 between big blocks, 10 between cards, 6 inside a card. */
object Gap { val block = 12.dp; val card = 10.dp; val inner = 6.dp }

private val CardShape = RoundedCornerShape(16.dp)

@Composable
fun SwiftCard(modifier: Modifier = Modifier, title: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.background(SwiftColors.Card, CardShape).border(1.dp, SwiftColors.Border, CardShape).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(Gap.inner),
    ) {
        if (title != null) Text(title, color = SwiftColors.TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.2.sp)
        content()
    }
}

@Composable
fun KeyValue(key: String, value: String, valueColor: Color = SwiftColors.TextPrimary) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(key, color = SwiftColors.TextSecondary, fontSize = 13.sp)
        Spacer(Modifier.width(16.dp))
        Text(value, color = valueColor, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}

/** A button-shaped choice. Selected is solid accent; unselected is a raised, outlined pill that reads on any card. */
@Composable
fun Chip(label: String, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    val base = Modifier.height(34.dp)
    val styled = if (selected) base.background(SwiftColors.Accent, shape)
    else base.background(SwiftColors.CardRaised, shape).border(1.dp, SwiftColors.Border, shape)
    Box(styled.clickableNoRipple(onClick).padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
        Text(label, color = if (selected) Color.White else SwiftColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@Composable
fun SwiftDivider() = Box(Modifier.fillMaxWidth().height(1.dp).background(SwiftColors.Border))

/** Small tinted label, e.g. a version type. */
@Composable
fun Badge(text: String, color: Color) {
    Box(Modifier.background(color.copy(alpha = 0.16f), RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 3.dp)) {
        Text(text, color = color, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
fun ScreenTitle(text: String) =
    Text(text, style = MaterialTheme.typography.titleLarge, color = SwiftColors.TextPrimary, fontWeight = FontWeight.Bold)

/** Shown for a section whose feature is not built yet. States what it waits on; has no controls. */
@Composable
fun PendingCard(text: String) = SwiftCard(Modifier.fillMaxWidth()) {
    Badge("NOT BUILT YET", SwiftColors.TextSecondary)
    Text(text, color = SwiftColors.TextSecondary, fontSize = 13.sp, lineHeight = 19.sp)
}
