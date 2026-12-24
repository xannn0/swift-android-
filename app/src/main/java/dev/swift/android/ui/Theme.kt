package dev.swift.android.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

object SwiftColors {
    val Background = Color(0xFF070B14)
    val Surface = Color(0xFF0E1522)
    val Card = Color(0xFF131C2E)
    val CardRaised = Color(0xFF1B263D)
    val Border = Color(0xFF223049)
    val Accent = Color(0xFF2D7DFF)
    val TextPrimary = Color(0xFFF2F5FA)
    val TextSecondary = Color(0xFF9AA7BD)
    val Disabled = Color(0xFF4A5670)
    val Warning = Color(0xFFFFB454)
    val Error = Color(0xFFFF6B6B)
}

private val scheme = darkColorScheme(
    primary = SwiftColors.Accent,
    onPrimary = Color.White,
    background = SwiftColors.Background,
    onBackground = SwiftColors.TextPrimary,
    surface = SwiftColors.Surface,
    onSurface = SwiftColors.TextPrimary,
    surfaceVariant = SwiftColors.Card,
    onSurfaceVariant = SwiftColors.TextSecondary,
    error = SwiftColors.Error,
)

private val shapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
)

@Composable
fun SwiftTheme(content: @Composable () -> Unit) =
    MaterialTheme(colorScheme = scheme, shapes = shapes, content = content)
