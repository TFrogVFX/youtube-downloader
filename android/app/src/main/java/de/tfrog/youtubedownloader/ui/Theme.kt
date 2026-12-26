package de.tfrog.youtubedownloader.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp

/** The desktop app's "Dark" theme: neutral greys, one accent colour. */
object C {
    val bg = Color(0xFF1C1C1C)
    val panel = Color(0xFF262626)
    val panel2 = Color(0xFF2F2F2F)
    val border = Color(0xFF3A3A3A)
    val borderHi = Color(0xFF4D4D4D)
    val text = Color(0xFFECECEC)
    val muted = Color(0xFFA8A8A8)
    val accent = Color(0xFF2F6FDB)
    val accentText = Color(0xFF8DB4F5)     // the accent as text on dark grey (readable)
    val error = Color(0xFFFF8A8A)
}

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val body = TextStyle(fontSize = 15.sp, lineHeight = 21.sp)
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = C.accent, onPrimary = Color.White, primaryContainer = C.accent, onPrimaryContainer = Color.White,
            secondary = C.accent, onSecondary = Color.White, background = C.bg, onBackground = C.text,
            surface = C.bg, onSurface = C.text, surfaceVariant = C.panel2, onSurfaceVariant = C.muted,
            surfaceContainer = C.panel, surfaceContainerHigh = C.panel, surfaceContainerHighest = C.panel2,
            outline = C.borderHi, outlineVariant = C.border, error = C.error,
        ),
        typography = Typography(bodyLarge = body, bodyMedium = body),
        content = content,
    )
}
