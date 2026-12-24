@file:OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)

package com.muxics.app

import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.*
import androidx.compose.ui.unit.sp

/** Design tokens from stitch_muxics_music_streaming_client/muxics/DESIGN.md (dark theme). */
object M {
    val surface = Color(0xFF13131A)
    val lowest = Color(0xFF0E0E15)
    val low = Color(0xFF1B1B22)
    val container = Color(0xFF1F1F26)
    val high = Color(0xFF2A2931)
    val highest = Color(0xFF34343C)
    val onSurface = Color(0xFFE4E1EC)
    val onVariant = Color(0xFFCCC3D7)
    val outline = Color(0xFF958DA1)
    val outlineVariant = Color(0xFF4A4455)
    val primary = Color(0xFFD3BBFF)
    val onPrimary = Color(0xFF3F008D)
    val primaryContainer = Color(0xFF6D28D9)
    val secondary = Color(0xFF5DE6FF)       // cyan accent: progress, active states
    val secondaryContainer = Color(0xFF00CBE6)
    val tertiaryContainer = Color(0xFFAE0059)
    val error = Color(0xFFFFB4AB)
    val errorContainer = Color(0xFF93000A)
    val onErrorContainer = Color(0xFFFFDAD6)
    val danger = Color(0xFFDC2626)
    val success = Color(0xFF4ADE80)
    /** Signature violet → magenta gradient (primary buttons, FAB, app icon). */
    val gradient = Brush.horizontalGradient(listOf(Color(0xFF6D28D9), Color(0xFFDB2777)))
    val gradientDiag = Brush.linearGradient(listOf(Color(0xFF6D28D9), Color(0xFFDB2777)))
}

private fun fam(res: Int, vararg w: Int) =
    FontFamily(w.map { Font(res, FontWeight(it), variationSettings = FontVariation.Settings(FontVariation.weight(it))) })
val Jakarta = fam(R.font.plus_jakarta_sans, 500, 600, 700, 800)
val Inter = fam(R.font.inter, 400, 500, 600)

object Ty {
    val headlineLg = TextStyle(fontFamily = Jakarta, fontSize = 24.sp, lineHeight = 32.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp)
    val headlineMd = TextStyle(fontFamily = Jakarta, fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp)
    val headlineSm = TextStyle(fontFamily = Jakarta, fontSize = 18.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.1).sp)
    val title = TextStyle(fontFamily = Inter, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold)
    val bodyLg = TextStyle(fontFamily = Inter, fontSize = 16.sp, lineHeight = 24.sp)
    val bodyMd = TextStyle(fontFamily = Inter, fontSize = 14.sp, lineHeight = 20.sp)
    val labelLg = TextStyle(fontFamily = Inter, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.1.sp)
    val labelMd = TextStyle(fontFamily = Inter, fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.2.sp)
    val labelSm = TextStyle(fontFamily = Inter, fontSize = 11.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.3.sp)
}

@Composable
fun MuxicsTheme(content: @Composable () -> Unit) {
    val scheme = darkColorScheme(
        primary = M.primary, onPrimary = M.onPrimary, primaryContainer = M.primaryContainer,
        secondary = M.secondary, background = M.surface, onBackground = M.onSurface,
        surface = M.surface, onSurface = M.onSurface, surfaceVariant = M.high, onSurfaceVariant = M.onVariant,
        outline = M.outline, outlineVariant = M.outlineVariant, error = M.error, errorContainer = M.errorContainer,
        surfaceContainerLowest = M.lowest, surfaceContainerLow = M.low, surfaceContainer = M.container,
        surfaceContainerHigh = M.high, surfaceContainerHighest = M.highest,
    )
    MaterialTheme(colorScheme = scheme, content = content)
}
