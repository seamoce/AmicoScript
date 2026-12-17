package org.amicoscript.phase0

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp

internal val cobalt = Color(0xFF2961C5)
internal val literata = FontFamily(Font(R.font.literata))
internal val robotoMono = FontFamily(Font(R.font.robotomono))
internal fun notebookTime(seconds: Double) = timeLabel(seconds).removePrefix("0")

internal val notebookLight = lightColorScheme(
    primary = cobalt, onPrimary = Color.White,
    primaryContainer = Color(0xFFD9E2FF), onPrimaryContainer = Color(0xFF001945),
    secondaryContainer = Color(0xFFDCE2F9), onSecondaryContainer = Color(0xFF151B2C),
    surface = Color(0xFFFAF8FF), onSurface = Color(0xFF1A1B20), onSurfaceVariant = Color(0xFF44474F),
    surfaceContainerLow = Color(0xFFF1F0F7), surfaceContainer = Color(0xFFEEEDF4),
    surfaceContainerHigh = Color(0xFFE8E7EF), surfaceContainerHighest = Color(0xFFE2E2E9),
    outline = Color(0xFF757780), outlineVariant = Color(0xFFC5C6D0),
    error = Color(0xFFBA1A1A), errorContainer = Color(0xFFFFDAD6), onErrorContainer = Color(0xFF410002),
    scrim = Color(0xFF1A1B20),
)
internal val notebookDark = darkColorScheme(
    primary = Color(0xFFB0C7FF), onPrimary = Color(0xFF002D6C),
    primaryContainer = Color(0xFF234A8A), onPrimaryContainer = Color(0xFFD9E2FF),
    secondaryContainer = Color(0xFF3D475D), onSecondaryContainer = Color(0xFFDCE2F9),
    surface = Color(0xFF121318), onSurface = Color(0xFFE3E2EA), onSurfaceVariant = Color(0xFFC5C6D0),
    surfaceContainerLow = Color(0xFF1A1B22), surfaceContainer = Color(0xFF1E1F26),
    surfaceContainerHigh = Color(0xFF292A31), surfaceContainerHighest = Color(0xFF34353C),
    outline = Color(0xFF8F909A), outlineVariant = Color(0xFF44474F),
)

internal class ReadingPalette(dark: Boolean) {
    val field = if (dark) Color(0xFF12294F) else cobalt
    val onFieldMuted = Color(0xFFDBE6FA)
    val canvas = if (dark) Color(0xFF12181A) else Color(0xFFF2F3EF)
    val paper = if (dark) canvas else Color(0xFFFBFBF9)
    val surfaceAlt = if (dark) Color(0xFF283134) else Color(0xFFE9ECE6)
    val ink = if (dark) Color(0xFFECEEE9) else Color(0xFF1C2629)
    val muted = if (dark) Color(0xFFA7B2AE) else Color(0xFF55625F)
    val accent = if (dark) Color(0xFF8DB0F2) else cobalt
    val highlight = if (dark) Color(0xFF1E2F4E) else Color(0xFFE3EBF8)
}

// Filled Material glyphs on the same 24dp grid as the handoff.
internal enum class Glyph(path: String) {
    Back("M20 11H7.83l5.59-5.59L12 4l-8 8 8 8 1.42-1.41L7.83 13H20z"),
    Clear("M19 6.41 17.59 5 12 10.59 6.41 5 5 6.41 10.59 12 5 17.59 6.41 19 12 13.41 17.59 19 19 17.59 13.41 12z"),
    Search("M15.5 14h-.79l-.28-.27A6.47 6.47 0 0 0 16 9.5 6.5 6.5 0 1 0 9.5 16c1.61 0 3.09-.59 4.23-1.57l.27.28v.79l5 4.99L20.49 19zm-6 0C7.01 14 5 11.99 5 9.5S7.01 5 9.5 5 14 7.01 14 9.5 11.99 14 9.5 14z"),
    Import("M19 9h-4V3H9v6H5l7 7zm-14 9v2h14v-2z"),
    More("M12 8a2 2 0 1 0 0-4 2 2 0 0 0 0 4zm0 2a2 2 0 1 0 0 4 2 2 0 0 0 0-4zm0 6a2 2 0 1 0 0 4 2 2 0 0 0 0-4z"),
    Audio("M12 3v10.55A4 4 0 1 0 14 17V7h5V3z"),
    Mic("M12 14a3 3 0 0 0 3-3V5a3 3 0 0 0-6 0v6a3 3 0 0 0 3 3zm5-3a5 5 0 0 1-10 0H5a7 7 0 0 0 6 6.93V21h2v-3.07A7 7 0 0 0 19 11z"),
    Trash("M6 19c0 1.1.9 2 2 2h8c1.1 0 2-.9 2-2V7H6zm13-15h-3.5l-1-1h-5l-1 1H5v2h14z"),
    Stop("M5 5h14v14H5z"),
    Pause("M6 19h4V5H6zm8-14v14h4V5z"),
    Play("M8 5v14l11-7z"),
    Export("M18 16.08c-.76 0-1.44.3-1.96.77L8.91 12.7a3.3 3.3 0 0 0 0-1.4l7.05-4.11A3 3 0 1 0 15 5c0 .24.03.47.09.7L8.04 9.81A3 3 0 1 0 6 15c.8 0 1.52-.31 2.06-.81l7.12 4.15a2.92 2.92 0 1 0 2.82-2.26z");

    val vector = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
        .addPath(PathParser().parsePathString(path).toNodes(), fill = SolidColor(Color.Black)).build()
}

@Composable internal fun NotebookIcon(glyph: Glyph, modifier: Modifier = Modifier) {
    Icon(rememberVectorPainter(glyph.vector), contentDescription = null, modifier)
}

@Composable internal fun NotebookIconButton(glyph: Glyph, @StringRes label: Int, enabled: Boolean = true, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(48.dp)) {
        Icon(rememberVectorPainter(glyph.vector), stringResource(label))
    }
}
