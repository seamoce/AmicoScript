package org.amicoscript.phase0

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal val cobalt = Color(0xFF2961C5)
/** Recording and destructive fills under white marks. */
internal val recordingRed = Color(0xFFA8322A)
internal val searchMatch = Color(0xFFF6E3A6)
internal val onSearchMatch = Color(0xFF1C2629)
internal val cardShape = RoundedCornerShape(16.dp)

// The iPhone app's bundled faces. Plex Sans is one variable font.
@OptIn(ExperimentalTextApi::class)
private fun plex(weight: FontWeight) = Font(R.font.ibmplexsans, weight,
    variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight)))
internal val plexSans = FontFamily(plex(FontWeight.Normal), plex(FontWeight.Medium), plex(FontWeight.Bold))
internal val plexMono = FontFamily(Font(R.font.ibmplexmono_regular), Font(R.font.ibmplexmono_medium, FontWeight.Medium),
    Font(R.font.ibmplexmono_bold, FontWeight.Bold))

private fun sans(size: Int, line: Int, weight: FontWeight = FontWeight.Normal) =
    TextStyle(fontFamily = plexSans, fontWeight = weight, fontSize = size.sp, lineHeight = line.sp)
internal val notebookType = Typography(
    displayLarge = sans(40, 46, FontWeight.Bold), displayMedium = sans(34, 41, FontWeight.Bold), displaySmall = sans(30, 37, FontWeight.Bold),
    headlineLarge = sans(30, 37, FontWeight.Bold), headlineMedium = sans(28, 34, FontWeight.Bold), headlineSmall = sans(24, 30, FontWeight.Bold),
    titleLarge = sans(20, 26, FontWeight.Bold), titleMedium = sans(17, 23, FontWeight.Bold), titleSmall = sans(15, 20, FontWeight.Medium),
    bodyLarge = sans(17, 23), bodyMedium = sans(16, 22), bodySmall = sans(14, 19),
    labelLarge = sans(17, 23, FontWeight.Bold), labelMedium = sans(14, 19, FontWeight.Medium), labelSmall = sans(13, 18, FontWeight.Medium),
)

internal fun notebookTime(seconds: Double) = timeLabel(seconds).removePrefix("0")

// The iPhone palette (ios/App/Theme.swift) in Material roles:
// surface = canvas, surfaceContainerLow..High = surface (cards, menus, dialogs), secondaryContainer = surfaceAlt.
internal val notebookLight = lightColorScheme(
    primary = cobalt, onPrimary = Color.White,
    primaryContainer = Color(0xFFE3EBF8), onPrimaryContainer = cobalt,
    secondary = Color(0xFF55625F), onSecondary = Color.White,
    secondaryContainer = Color(0xFFE9ECE6), onSecondaryContainer = Color(0xFF1C2629),
    tertiary = Color(0xFF8A5A0E), onTertiary = Color.White,
    background = Color(0xFFF2F3EF), onBackground = Color(0xFF1C2629), surfaceTint = cobalt,
    surface = Color(0xFFF2F3EF), onSurface = Color(0xFF1C2629), onSurfaceVariant = Color(0xFF55625F),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color.White, surfaceContainer = Color.White,
    surfaceContainerHigh = Color.White, surfaceContainerHighest = Color(0xFFE9ECE6),
    outline = Color(0xFFB4BCB4), outlineVariant = Color(0xFFD8DCD5),
    error = recordingRed, onError = Color.White, errorContainer = Color(0xFFE9ECE6), onErrorContainer = recordingRed,
    scrim = Color(0xFF1C2629),
)
internal val notebookDark = darkColorScheme(
    primary = Color(0xFF8DB0F2), onPrimary = Color(0xFF12181A),
    primaryContainer = Color(0xFF1E2F4E), onPrimaryContainer = Color(0xFF8DB0F2),
    secondary = Color(0xFFA7B2AE), onSecondary = Color(0xFF12181A),
    secondaryContainer = Color(0xFF283134), onSecondaryContainer = Color(0xFFECEEE9),
    tertiary = Color(0xFFE3B566), onTertiary = Color(0xFF12181A),
    background = Color(0xFF12181A), onBackground = Color(0xFFECEEE9), surfaceTint = Color(0xFF8DB0F2),
    surface = Color(0xFF12181A), onSurface = Color(0xFFECEEE9), onSurfaceVariant = Color(0xFFA7B2AE),
    surfaceContainerLowest = Color(0xFF1C2427), surfaceContainerLow = Color(0xFF1C2427), surfaceContainer = Color(0xFF1C2427),
    surfaceContainerHigh = Color(0xFF1C2427), surfaceContainerHighest = Color(0xFF283134),
    outline = Color(0xFF5A6769), outlineVariant = Color(0xFF354043),
    error = Color(0xFFF2A198), onError = Color(0xFF1C2427), errorContainer = Color(0xFF283134), onErrorContainer = Color(0xFFF2A198),
    scrim = Color.Black,
)

/** Filled actions stay cobalt under white text in both appearances. */
@Composable internal fun cobaltButton() = ButtonDefaults.buttonColors(containerColor = cobalt, contentColor = Color.White)

/** Dropdown menus share the card rounding and normal-weight entries (labelLarge is bold, buttons need it). */
@Composable internal fun NotebookMenu(expanded: Boolean, onDismissRequest: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismissRequest, shape = cardShape, content = content)
}

@Composable internal fun NotebookMenuItem(text: String, modifier: Modifier = Modifier,
    enabled: Boolean = true, color: Color = Color.Unspecified, bold: Boolean = false,
    trailingIcon: @Composable (() -> Unit)? = null, onClick: () -> Unit) {
    DropdownMenuItem(text = { Text(text, style = MaterialTheme.typography.bodyMedium, color = color,
        fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal) },
        onClick = onClick, modifier = modifier, enabled = enabled, trailingIcon = trailingIcon)
}

/** A small label that opens a menu, as low as the tags beside it. Compose widens its touch area to 48 dp by itself. */
@Composable internal fun SmallDropdown(label: String, action: String, color: Color, enabled: Boolean = true, items: @Composable ColumnScope.(close: () -> Unit) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Row(Modifier.clip(RoundedCornerShape(12.dp)).clickable(enabled = enabled, onClickLabel = action, role = Role.DropdownList) { open = true }
            .heightIn(min = 36.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, color = color, style = MaterialTheme.typography.bodySmall, maxLines = 1)
            CompositionLocalProvider(LocalContentColor provides color) { NotebookIcon(Glyph.Dropdown, Modifier.size(16.dp)) }
        }
        NotebookMenu(expanded = open, onDismissRequest = { open = false }) { items { open = false } }
    }
}

internal class ReadingPalette(dark: Boolean) {
    val field = if (dark) Color(0xFF12294F) else cobalt
    val onFieldMuted = Color(0xFFDBE6FA)
    val canvas = if (dark) Color(0xFF12181A) else Color(0xFFF2F3EF)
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
    Wave("M2 11a1 1 0 0 1 2 0v2a1 1 0 0 1-2 0zM5 8.5a1 1 0 0 1 2 0v7a1 1 0 0 1-2 0zM8 6a1 1 0 0 1 2 0v12a1 1 0 0 1-2 0zM11 3a1 1 0 0 1 2 0v18a1 1 0 0 1-2 0zM14 8a1 1 0 0 1 2 0v8a1 1 0 0 1-2 0zM17 6a1 1 0 0 1 2 0v12a1 1 0 0 1-2 0zM20 10.5a1 1 0 0 1 2 0v3a1 1 0 0 1-2 0z"),
    Mic("M12 14a3 3 0 0 0 3-3V5a3 3 0 0 0-6 0v6a3 3 0 0 0 3 3zm5-3a5 5 0 0 1-10 0H5a7 7 0 0 0 6 6.93V21h2v-3.07A7 7 0 0 0 19 11z"),
    MicOff("M19 11h-1.7c0 .74-.16 1.43-.43 2.05l1.23 1.23c.56-.98.9-2.09.9-3.28zm-4.02.17c0-.06.02-.11.02-.17V5a3 3 0 0 0-6 0v.18zM4.27 3 3 4.27l6.01 6.01V11a3 3 0 0 0 3.66 2.94l1.66 1.66a5.1 5.1 0 0 1-7.63-4.6H5a7 7 0 0 0 6 6.93V21h2v-3.07a7.1 7.1 0 0 0 2.54-.9L19.73 21 21 19.73z"),
    Trash("M6 19c0 1.1.9 2 2 2h8c1.1 0 2-.9 2-2V7H6zm13-15h-3.5l-1-1h-5l-1 1H5v2h14z"),
    Stop("M5 5h14v14H5z"),
    Lock("M18 8h-1V6A5 5 0 0 0 7 6v2H6a2 2 0 0 0-2 2v10c0 1.1.9 2 2 2h12a2 2 0 0 0 2-2V10a2 2 0 0 0-2-2zM9 6a3 3 0 0 1 6 0v2H9zm9 14H6V10h12z"),
    Offline("M19.35 10.04A7.49 7.49 0 0 0 12 4c-1.48 0-2.85.43-4.01 1.17l1.46 1.46A5.5 5.5 0 0 1 17.5 11.5v.5H19a3 3 0 0 1 1.79 5.4l1.42 1.42A5 5 0 0 0 19.35 10.04zM3 5.27l2.75 2.74A6 6 0 0 0 6 20h11.73l2 2L21 20.73 4.27 4zM7.73 10l8 8H6a4 4 0 0 1 0-8z"),
    Check("M9 16.17 4.83 12l-1.42 1.41L9 19 21 7l-1.41-1.41z"),
    Error("M12 2a10 10 0 1 0 0 20 10 10 0 0 0 0-20zM11 7h2v6h-2zM11 15h2v2h-2z"),
    Pause("M6 19h4V5H6zm8-14v14h4V5z"),
    Play("M8 5v14l11-7z"),
    Filter("M10 18h4v-2h-4zM3 6v2h18V6zm3 7h12v-2H6z"),
    List("M3 13h2v-2H3zm0 4h2v-2H3zm0-8h2V7H3zm4 4h14v-2H7zm0 4h14v-2H7zM7 7v2h14V7z"),
    Folder("M10 4H4a2 2 0 0 0-2 2v12a2 2 0 0 0 2 2h16a2 2 0 0 0 2-2V8a2 2 0 0 0-2-2h-8z"),
    NoFolder("M9.17 6l2 2H20v10H4V6h5.17M10 4H4c-1.1 0-1.99.9-1.99 2L2 18c0 1.1.9 2 2 2h16c1.1 0 2-.9 2-2V8c0-1.1-.9-2-2-2h-8l-2-2z"),
    Tag("M17.63 5.84C17.27 5.33 16.67 5 16 5L5 5.01C3.9 5.01 3 5.9 3 7v10c0 1.1.9 1.99 2 1.99L16 19c.67 0 1.27-.33 1.63-.84L22 12z"),
    Add("M19 13h-6v6h-2v-6H5v-2h6V5h2v6h6z"),
    Up("M7.41 15.41 12 10.83l4.59 4.58L18 14l-6-6-6 6z"),
    Down("M7.41 8.59 12 13.17l4.59-4.58L18 10l-6 6-6-6z"),
    Dropdown("M7 10l5 5 5-5z"),
    Chevron("M9 6l6 6-6 6 1.4 1.4L17.8 12l-7.4-7.4z"),
    External("M6 17l10-10H8V5h11v11h-2V8L7 18z"),
    Bookmark("M17 3H7c-1.1 0-2 .9-2 2v16l7-3 7 3V5c0-1.1-.9-2-2-2z"),
    BookmarkOutline("M17 3H7c-1.1 0-1.99.9-1.99 2L5 21l7-3 7 3V5c0-1.1-.9-2-2-2zm0 15-5-2.18L7 18V5h10z"),
    /** The whole width between two edges: back from a part to everything. */
    ShowAll("M2 4h2.2v16H2zM19.8 4H22v16h-2.2zM9 7.5 5.3 12 9 16.5V13h6v3.5L18.7 12 15 7.5V11H9z"),
    /** Two fingertips moving apart at a slant, as they rest on the wave. */
    Pinch("M2 22v-6.5L8.5 22zM22 2v6.5L15.5 2zM5.4 15.6a3 3 0 1 0 6 0 3 3 0 1 0-6 0zM12.6 8.4a3 3 0 1 0 6 0 3 3 0 1 0-6 0z"),
    Edit("M3 17.25V21h3.75L17.81 9.94l-3.75-3.75zM20.71 7.04a.996.996 0 0 0 0-1.41l-2.34-2.34a.996.996 0 0 0-1.41 0l-1.83 1.83 3.75 3.75z"),
    Text("M2.5 4v3h5v12h3V7h5V4zm19 5h-9v3h3v7h3v-7h3z"),
    Person("M12 12c2.21 0 4-1.79 4-4s-1.79-4-4-4-4 1.79-4 4 1.79 4 4 4zm0 2c-2.67 0-8 1.34-8 4v2h16v-2c0-2.66-5.33-4-8-4z"),
    Export("M18 16.08c-.76 0-1.44.3-1.96.77L8.91 12.7a3.3 3.3 0 0 0 0-1.4l7.05-4.11A3 3 0 1 0 15 5c0 .24.03.47.09.7L8.04 9.81A3 3 0 1 0 6 15c.8 0 1.52-.31 2.06-.81l7.12 4.15a2.92 2.92 0 1 0 2.82-2.26z");

    val vector = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
        .addPath(PathParser().parsePathString(path).toNodes(), fill = SolidColor(Color.Black)).build()
}

@Composable internal fun NotebookIcon(glyph: Glyph, modifier: Modifier = Modifier) {
    if (glyph == Glyph.Play || glyph == Glyph.Pause) PlayPauseIcon(glyph == Glyph.Pause, modifier)
    else Icon(rememberVectorPainter(glyph.vector), contentDescription = null, modifier)
}

@Composable internal fun NotebookIconButton(glyph: Glyph, @StringRes label: Int, enabled: Boolean = true, onClick: () -> Unit) {
    val touch = remember { MutableInteractionSource() }
    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(48.dp), interactionSource = touch) {
        Icon(rememberVectorPainter(glyph.vector), stringResource(label), Modifier.iconTouch(glyph, touch))
    }
}
