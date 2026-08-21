package com.techube.vpnbridge.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

// one palette, always dark: this app is a utility panel, not a document reader
val Accent      = Color(0xFFFF7A18)
val AccentSoft  = Color(0x33FF7A18)
val AccentDim   = Color(0xFFB35510)
val UploadBlue  = Color(0xFF5B8CFF)
val Background  = Color(0xFF0F1115)
val PanelColor  = Color(0xFF12151D)
val PanelSoft   = Color(0xFF161A22)
val LineColor   = Color(0xFF1E2432)
val TextMain    = Color(0xFFE7EAF0)
val TextMuted   = Color(0xFF8B93A7)
val Danger      = Color(0xFFFF5A5A)
val Ok          = Color(0xFF4ADE80)

private val scheme = darkColorScheme(
    primary = Accent,
    onPrimary = Color(0xFF10121A),
    secondary = UploadBlue,
    background = Background,
    onBackground = TextMain,
    surface = PanelColor,
    onSurface = TextMain,
    surfaceVariant = PanelSoft,
    onSurfaceVariant = TextMuted,
    outline = LineColor,
    error = Danger,
)

private val typography = Typography(
    titleLarge = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
    bodyMedium = TextStyle(fontSize = 13.sp),
    bodySmall = TextStyle(fontSize = 11.5.sp),
    labelLarge = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium),
)

@Composable
fun VpnBridgeTheme(content: @Composable () -> Unit) {
    @Suppress("UNUSED_EXPRESSION") isSystemInDarkTheme()   // panel stays dark by design
    MaterialTheme(colorScheme = scheme, typography = typography, content = content)
}
