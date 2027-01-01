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
import androidx.compose.material3.Shapes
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
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.painter.Painter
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
// The Material scale: 8, 12, 16 and 28 dp. Anything fully round is a CircleShape.
internal val chipShape = RoundedCornerShape(8.dp)
internal val rowShape = RoundedCornerShape(12.dp)
internal val cardShape = RoundedCornerShape(16.dp)
internal val dialogShape = RoundedCornerShape(28.dp)
internal val sheetShape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
internal val notebookShapes = Shapes(small = chipShape, medium = rowShape, large = cardShape, extraLarge = dialogShape)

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

/** The one main action across a screen or sheet. Every other button is 48 dp, and so is this one in landscape, where height is short. */
@Composable internal fun Modifier.mainButton() = heightIn(min = if (phoneLandscape()) 48.dp else 56.dp)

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
        Row(Modifier.clip(rowShape).clickable(enabled = enabled, onClickLabel = action, role = Role.DropdownList) { open = true }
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

/**
 * Material Symbols Rounded, weight 400: outlined, and filled only for what is on and for the player. Each has the drawing for 24 dp and the one for 20 dp.
 * The last three are ours, on a 24 dp grid.
 */
internal enum class Glyph(private val path: String, private val smallPath: String = path, private val grid: Float = 960f) {
    Back("m313-440 196 196q12 12 11.5 28T508-188q-12 11-28 11.5T452-188L188-452q-6-6-8.5-13t-2.5-15q0-8 2.5-15t8.5-13l264-264q11-11 27.5-11t28.5 11q12 12 12 28.5T508-715L313-520h447q17 0 28.5 11.5T800-480q0 17-11.5 28.5T760-440H313Z",
        "m330-444 176.21 176.21Q517-257 517-242.5t-11 25.98Q495-206 480.5-206t-25.31-10.82L217.4-454.91q-5.4-5.41-7.9-11.72-2.5-6.31-2.5-13.53 0-7.21 2.5-13.53Q212-500 217-505l238-238q11-11 25.67-11 14.66 0 25.33 11 11 10.67 11 25.33 0 14.67-10.84 25.51L330-516h402.02q15.29 0 25.64 10.29Q768-495.42 768-480.21t-10.34 25.71Q747.31-444 732.02-444H330Z"),
    Clear("M480-424 284-228q-11 11-28 11t-28-11q-11-11-11-28t11-28l196-196-196-196q-11-11-11-28t11-28q11-11 28-11t28 11l196 196 196-196q11-11 28-11t28 11q11 11 11 28t-11 28L536-480l196 196q11 11 11 28t-11 28q-11 11-28 11t-28-11L480-424Z",
        "M480-429 316-265q-11 11-25 10.5T266-266q-11-11-11-25.5t11-25.5l163-163-164-164q-11-11-10.5-25.5T266-695q11-11 25.5-11t25.5 11l163 164 164-164q11-11 25.5-11t25.5 11q11 11 11 25.5T695-644L531-480l164 164q11 11 11 25t-11 25q-11 11-25.5 11T644-266L480-429Z"),
    Search("M380-320q-109 0-184.5-75.5T120-580q0-109 75.5-184.5T380-840q109 0 184.5 75.5T640-580q0 44-14 83t-38 69l224 224q11 11 11 28t-11 28q-11 11-28 11t-28-11L532-372q-30 24-69 38t-83 14Zm0-80q75 0 127.5-52.5T560-580q0-75-52.5-127.5T380-760q-75 0-127.5 52.5T200-580q0 75 52.5 127.5T380-400Z",
        "M384.03-336Q284-336 214-406t-70-170q0-100 70-170t170-70q100 0 170 70t70 170.03q0 40.39-12.5 76.18Q599-464 577-434l214 214q11 11 11 25t-11 25q-11 11-25.5 11T740-170L526-383q-30 22-65.79 34.5-35.79 12.5-76.18 12.5Zm-.03-72q70 0 119-49t49-119q0-70-49-119t-119-49q-70 0-119 49t-49 119q0 70 49 119t119 49Z"),
    Import("M465-339.5q-7-2.5-13-8.5L308-492q-12-12-11.5-28t11.5-28q12-12 28.5-12.5T365-549l75 75v-286q0-17 11.5-28.5T480-800q17 0 28.5 11.5T520-760v286l75-75q12-12 28.5-11.5T652-548q11 12 11.5 28T652-492L508-348q-6 6-13 8.5t-15 2.5q-8 0-15-2.5ZM240-160q-33 0-56.5-23.5T160-240v-80q0-17 11.5-28.5T200-360q17 0 28.5 11.5T240-320v80h480v-80q0-17 11.5-28.5T760-360q17 0 28.5 11.5T800-320v80q0 33-23.5 56.5T720-160H240Z",
        "M466.3-353.5Q460-356 455-361L313-503q-11-10.91-10.5-25.45Q303-543 313.52-554q11.48-11 25.98-11t25.5 11l79 80v-306q0-15.3 10.29-25.65Q464.58-816 479.79-816t25.71 10.35Q516-795.3 516-780v306l80-80q10.67-11 25.33-10.5 14.67.5 26.15 11.5Q658-542 658-527.5T647-502L505-361q-5.4 5-11.7 7.5-6.3 2.5-13.5 2.5t-13.5-2.5ZM263.72-192Q234-192 213-213.15T192-264v-36q0-15.3 10.29-25.65Q212.58-336 227.79-336t25.71 10.35Q264-315.3 264-300v36h432v-36q0-15.3 10.29-25.65Q716.58-336 731.79-336t25.71 10.35Q768-315.3 768-300v36q0 29.7-21.16 50.85Q725.68-192 695.96-192H263.72Z"),
    More("M480-160q-33 0-56.5-23.5T400-240q0-33 23.5-56.5T480-320q33 0 56.5 23.5T560-240q0 33-23.5 56.5T480-160Zm0-240q-33 0-56.5-23.5T400-480q0-33 23.5-56.5T480-560q33 0 56.5 23.5T560-480q0 33-23.5 56.5T480-400Zm0-240q-33 0-56.5-23.5T400-720q0-33 23.5-56.5T480-800q33 0 56.5 23.5T560-720q0 33-23.5 56.5T480-640Z",
        "M479.79-192Q450-192 429-213.21t-21-51Q408-294 429.21-315t51-21Q510-336 531-314.79t21 51Q552-234 530.79-213t-51 21Zm0-216Q450-408 429-429.21t-21-51Q408-510 429.21-531t51-21Q510-552 531-530.79t21 51Q552-450 530.79-429t-51 21Zm0-216Q450-624 429-645.21t-21-51Q408-726 429.21-747t51-21Q510-768 531-746.79t21 51Q552-666 530.79-645t-51 21Z"),
    Audio("M287-167q-47-47-47-113t47-113q47-47 113-47 23 0 42.5 5.5T480-418v-382q0-17 11.5-28.5T520-840h160q17 0 28.5 11.5T720-800v80q0 17-11.5 28.5T680-680H560v400q0 66-47 113t-113 47q-66 0-113-47Z",
        "M306-186q-42-42-42-102t42-102q42-42 102-42 20 0 38 5.5t34 14.5v-368q0-15.3 10.33-25.65Q500.67-816 515.94-816h143.78q15.28 0 25.78 10.32 10.5 10.33 10.5 25.59v71.83q0 15.26-10.35 25.76Q675.3-672 660-672H552v384q0 60-42 102t-102 42q-60 0-102-42Z"),
    Mic("M395-435q-35-35-35-85v-240q0-50 35-85t85-35q50 0 85 35t35 85v240q0 50-35 85t-85 35q-50 0-85-35Zm85-205Zm-40 480v-83q-92-13-157.5-78T203-479q-2-17 9-29t28-12q17 0 28.5 11.5T284-480q14 70 69.5 115T480-320q72 0 127-45.5T676-480q4-17 15.5-28.5T720-520q17 0 28 12t9 29q-14 91-79 157t-158 79v83q0 17-11.5 28.5T480-120q-17 0-28.5-11.5T440-160Zm68.5-331.5Q520-503 520-520v-240q0-17-11.5-28.5T480-800q-17 0-28.5 11.5T440-760v240q0 17 11.5 28.5T480-480q17 0 28.5-11.5Z",
        "M395-419q-35-35-35-85v-240q0-50 35-85t85-35q50 0 85 35t35 85v240q0 50-35 85t-85 35q-50 0-85-35Zm85-205Zm-36 444v-63q-88-11-150.5-73.5T219-467q-2-15.34 7.89-26.17 9.89-10.83 25-10.83t25.61 10.5Q288-483 291-468q13 69 66.53 112.5Q411.07-312 479.55-312q69.45 0 122.95-44T669-468q3-15 13.29-25.5t25.5-10.5Q723-504 733-493.17t8 26.17q-12 88-74.5 150.5T516-243v63q0 15.3-10.29 25.65Q495.42-144 480.21-144t-25.71-10.35Q444-164.7 444-180Zm70-289.8q14-13.8 14-34.2v-240q0-20.4-14-34.2-14-13.8-34-13.8t-34 13.8q-14 13.8-14 34.2v240q0 20.4 14 34.2 14 13.8 34 13.8t34-13.8Z"),
    MicOff("M672-377q-14-8-18-24.5t4-30.5q7-11 11.5-23.5T676-481q4-17 15.5-28t28.5-11q17 0 28 12t9 29q-3 23-10.5 45T727-392q-8 14-24.5 18.5T672-377ZM480-594Zm0-286q50 0 85 35t35 85v190q0 20-12.5 30T560-530q-15 0-27.5-10.5T520-571v-189q0-17-11.5-28.5T480-800q-17 0-28.5 11.5T440-760v30q0 20-12.5 30T400-690q-15 0-27.5-10.5T360-731v-29q0-50 35-85t85-35Zm-40 720v-83q-92-12-157.5-77.5T203-479q-2-17 9-29t28-12q17 0 29 11.5t15 28.5q14 71 69 115.5T480-320q34 0 64.5-10.5T600-360l57 57q-29 23-63.5 39T520-243v83q0 17-11.5 28.5T480-120q-17 0-28.5-11.5T440-160Zm324 76L84-764q-11-11-11-28t11-28q11-11 28-11t28 11l680 680q11 11 11 28t-11 28q-11 11-28 11t-28-11Z",
        "M667-375.86q-14-6.85-18-21-4-14.14 3-28.14 5-10 9.5-20.86Q666-456.71 668-468q3-15 14-25.5t26.18-10.5q15.18 0 25 11t7.82 25.45q-3 19.55-8.5 39.05Q727-409 717-391q-7 14-21.5 18t-28.5-2.86ZM477-583Zm3-281q50 0 85 35t35 85v195q0 18-11.25 27T564-513q-13.5 0-24.75-9.22T528-549v-195q0-20.4-14-34.2-14-13.8-34-13.8t-34 13.8q-14 13.8-14 34.2v27q0 18-11.25 27T396-681q-13.5 0-24.75-9.22T360-717v-27q0-50 35-85t85-35Zm-36 684v-63q-87.87-11.41-150.44-73.71Q231-379 219-467q-2-15.34 7.89-26.17 9.89-10.83 25-10.83t25.78 10.35Q288.33-483.3 291-468q13 69 66.5 112.5T480-312q34 0 64.5-13t56.5-35l52 52q-29.3 25.09-64.15 42.55Q554-248 516-243v63q0 15.3-10.29 25.65Q495.42-144 480.21-144t-25.71-10.35Q444-164.7 444-180Zm299 64L115-744q-11-11-11-25t11-25q11-11 25.5-11t25.5 11l628 628q11 11 11 25t-11 25q-11 11-25.5 11T743-116Z"),
    Trash("M280-120q-33 0-56.5-23.5T200-200v-520q-17 0-28.5-11.5T160-760q0-17 11.5-28.5T200-800h160q0-17 11.5-28.5T400-840h160q17 0 28.5 11.5T600-800h160q17 0 28.5 11.5T800-760q0 17-11.5 28.5T760-720v520q0 33-23.5 56.5T680-120H280Zm400-600H280v520h400v-520ZM428.5-291.5Q440-303 440-320v-280q0-17-11.5-28.5T400-640q-17 0-28.5 11.5T360-600v280q0 17 11.5 28.5T400-280q17 0 28.5-11.5Zm160 0Q600-303 600-320v-280q0-17-11.5-28.5T560-640q-17 0-28.5 11.5T520-600v280q0 17 11.5 28.5T560-280q17 0 28.5-11.5ZM280-720v520-520Z",
        "M312-144q-29.7 0-50.85-21.15Q240-186.3 240-216v-480h-12q-15.3 0-25.65-10.29Q192-716.58 192-731.79t10.35-25.71Q212.7-768 228-768h156v-12q0-15.3 10.35-25.65Q404.7-816 420-816h120q15.3 0 25.65 10.35Q576-795.3 576-780v12h156q15.3 0 25.65 10.29Q768-747.42 768-732.21t-10.35 25.71Q747.3-696 732-696h-12v479.57Q720-186 698.85-165T648-144H312Zm336-552H312v480h336v-480ZM445.5-298.35Q456-308.7 456-324v-264q0-15.3-10.29-25.65Q435.42-624 420.21-624t-25.71 10.35Q384-603.3 384-588v264q0 15.3 10.29 25.65Q404.58-288 419.79-288t25.71-10.35Zm120 0Q576-308.7 576-324v-264q0-15.3-10.29-25.65Q555.42-624 540.21-624t-25.71 10.35Q504-603.3 504-588v264q0 15.3 10.29 25.65Q524.58-288 539.79-288t25.71-10.35ZM312-696v480-480Z"),
    Stop("M240-320v-320q0-33 23.5-56.5T320-720h320q33 0 56.5 23.5T720-640v320q0 33-23.5 56.5T640-240H320q-33 0-56.5-23.5T240-320Z",
        "M264-336.06v-288.22Q264-654 285.17-675q21.16-21 50.89-21h288.22Q654-696 675-674.83q21 21.16 21 50.89v288.22Q696-306 674.83-285q-21.16 21-50.89 21H335.72Q306-264 285-285.17q-21-21.16-21-50.89Z"),
    Lock("M240-80q-33 0-56.5-23.5T160-160v-400q0-33 23.5-56.5T240-640h40v-80q0-83 58.5-141.5T480-920q83 0 141.5 58.5T680-720v80h40q33 0 56.5 23.5T800-560v400q0 33-23.5 56.5T720-80H240Zm0-80h480v-400H240v400Zm296.5-143.5Q560-327 560-360t-23.5-56.5Q513-440 480-440t-56.5 23.5Q400-393 400-360t23.5 56.5Q447-280 480-280t56.5-23.5ZM360-640h240v-80q0-50-35-85t-85-35q-50 0-85 35t-35 85v80ZM240-160v-400 400Z",
        "M263.72-96Q234-96 213-117.15T192-168v-384q0-29.7 21.15-50.85Q234.3-624 264-624h24v-96q0-79.68 56.23-135.84 56.22-56.16 136-56.16Q560-912 616-855.84q56 56.16 56 135.84v96h24q29.7 0 50.85 21.15Q768-581.7 768-552v384q0 29.7-21.16 50.85Q725.68-96 695.96-96H263.72Zm.28-72h432v-384H264v384Zm267-141.21q21-21.21 21-51T530.79-411q-21.21-21-51-21T429-410.79q-21 21.21-21 51T429.21-309q21.21 21 51 21T531-309.21ZM360-624h240v-96q0-50-35-85t-85-35q-50 0-85 35t-35 85v96Zm-96 456v-384 384Z"),
    Offline("M260-160q-92 0-156-64T40-380q0-77 47.5-137T210-594q3-8 6-15.5t6-16.5L84-764q-11-11-11-28t11-28q11-11 28-11t28 11l680 680q11 11 11.5 27.5T820-84q-11 11-27.5 11.5T764-83l-78-77H260Zm0-80h346L284-562q-2 11-3 21t-1 21h-20q-58 0-99 41t-41 99q0 58 41 99t99 41Zm185-161Zm419 191-58-56q17-14 25.5-32.5T840-340q0-42-29-71t-71-29h-60v-80q0-83-58.5-141.5T480-720q-27 0-52 6.5T380-693l-58-58q35-24 74.5-36.5T480-800q117 0 198.5 81.5T760-520q69 8 114.5 59.5T920-340q0 39-15 72.5T864-210ZM593-479Z",
        "M240-192q-80.29 0-136.15-55.85Q48-303.71 48-384q0-76 52-131t127-60q3.33-10.78 6.67-20.89Q237-606 242-616L115-743q-11-11-11-25.5t11-25.5q11-11 25.5-11t25.5 11l628 628q11 11 11 25t-11 25q-11 11-25.5 11T743-116l-77-76H240Zm0-72h354L298-560q-4 13-7.5 26.5T283-507l-51 4q-48 4-80 37.68T120-384q0 49.71 35.14 84.86Q190.29-264 240-264Zm206-148Zm394 190-53-52q23-12 38-34.82 15-22.81 15-51.18 0-40.32-27.84-68.16Q784.32-456 744-456h-66l-6-65q-7-74-62-124.5T479.78-696q-24.47 0-47.12 6Q410-684 389-673l-52-52q32-20 67.65-31.5Q440.29-768 480-768q103 0 179 69.5T744-528q70 0 119 49t49 119q0 43-19.5 79T840-222ZM588-474Z"),
    Check("m382-354 339-339q12-12 28-12t28 12q12 12 12 28.5T777-636L410-268q-12 12-28 12t-28-12L182-440q-12-12-11.5-28.5T183-497q12-12 28.5-12t28.5 12l142 143Z",
        "m389-369 299-299q11-11 25.5-11t25.5 11q11 11 11 25.5T739-617L415-292q-11 11-25.5 11T364-292L221-435q-11-11-11-25.5t11-25.5q11-11 25.5-11t25.5 11l117 117Z"),
    Error("M508.5-291.5Q520-303 520-320t-11.5-28.5Q497-360 480-360t-28.5 11.5Q440-337 440-320t11.5 28.5Q463-280 480-280t28.5-11.5Zm0-160Q520-463 520-480v-160q0-17-11.5-28.5T480-680q-17 0-28.5 11.5T440-640v160q0 17 11.5 28.5T480-440q17 0 28.5-11.5ZM480-80q-83 0-156-31.5T197-197q-54-54-85.5-127T80-480q0-83 31.5-156T197-763q54-54 127-85.5T480-880q83 0 156 31.5T763-763q54 54 85.5 127T880-480q0 83-31.5 156T763-197q-54 54-127 85.5T480-80Zm0-80q134 0 227-93t93-227q0-134-93-227t-227-93q-134 0-227 93t-93 227q0 134 93 227t227 93Zm0-320Z",
        "M505.5-298.29q10.5-10.29 10.5-25.5t-10.29-25.71q-10.29-10.5-25.5-10.5t-25.71 10.29q-10.5 10.29-10.5 25.5t10.29 25.71q10.29 10.5 25.5 10.5t25.71-10.29Zm0-144.06Q516-452.7 516-468v-168q0-15.3-10.29-25.65Q495.42-672 480.21-672t-25.71 10.35Q444-651.3 444-636v168q0 15.3 10.29 25.65Q464.58-432 479.79-432t25.71-10.35ZM480.28-96Q401-96 331-126t-122.5-82.5Q156-261 126-330.96t-30-149.5Q96-560 126-629.5q30-69.5 82.5-122T330.96-834q69.96-30 149.5-30t149.04 30q69.5 30 122 82.5T834-629.28q30 69.73 30 149Q864-401 834-331t-82.5 122.5Q699-156 629.28-126q-69.73 30-149 30Zm-.28-72q130 0 221-91t91-221q0-130-91-221t-221-91q-130 0-221 91t-91 221q0 130 91 221t221 91Zm0-312Z"),
    Pause("M640-200q-33 0-56.5-23.5T560-280v-400q0-33 23.5-56.5T640-760q33 0 56.5 23.5T720-680v400q0 33-23.5 56.5T640-200Zm-320 0q-33 0-56.5-23.5T240-280v-400q0-33 23.5-56.5T320-760q33 0 56.5 23.5T400-680v400q0 33-23.5 56.5T320-200Z",
        "M636-228q-29.7 0-50.85-21.15Q564-270.3 564-300v-360q0-29.7 21.15-50.85Q606.3-732 636-732h24q29.7 0 50.85 21.15Q732-689.7 732-660v360q0 29.7-21.15 50.85Q689.7-228 660-228h-24Zm-336 0q-29.7 0-50.85-21.15Q228-270.3 228-300v-360q0-29.7 21.15-50.85Q270.3-732 300-732h24q29.7 0 50.85 21.15Q396-689.7 396-660v360q0 29.7-21.15 50.85Q353.7-228 324-228h-24Z"),
    Play("M320-273v-414q0-17 12-28.5t28-11.5q5 0 10.5 1.5T381-721l326 207q9 6 13.5 15t4.5 19q0 10-4.5 19T707-446L381-239q-5 3-10.5 4.5T360-233q-16 0-28-11.5T320-273Z",
        "M336-282.24v-395.52Q336-694 346.93-704t25.5-10q4.55 0 9.56 1.5 5.01 1.5 9.69 4.37L697-510q8 5.32 12.5 13.31 4.5 7.98 4.5 16.85 0 8.87-4.5 16.86Q705-455 697-450L391.67-251.75q-4.68 2.88-9.84 4.31Q376.68-246 372-246q-14.4 0-25.2-10-10.8-10-10.8-26.24Z"),
    Filter("M440-240q-17 0-28.5-11.5T400-280q0-17 11.5-28.5T440-320h80q17 0 28.5 11.5T560-280q0 17-11.5 28.5T520-240h-80ZM280-440q-17 0-28.5-11.5T240-480q0-17 11.5-28.5T280-520h400q17 0 28.5 11.5T720-480q0 17-11.5 28.5T680-440H280ZM160-640q-17 0-28.5-11.5T120-680q0-17 11.5-28.5T160-720h640q17 0 28.5 11.5T840-680q0 17-11.5 28.5T800-640H160Z",
        "M420-264q-15.3 0-25.65-10.29Q384-284.58 384-299.79t10.35-25.71Q404.7-336 420-336h120q15.3 0 25.65 10.29Q576-315.42 576-300.21t-10.35 25.71Q555.3-264 540-264H420ZM276-444q-15.3 0-25.65-10.29Q240-464.58 240-479.79t10.35-25.71Q260.7-516 276-516h408q15.3 0 25.65 10.29Q720-495.42 720-480.21t-10.35 25.71Q699.3-444 684-444H276Zm-96-180q-15.3 0-25.65-10.29Q144-644.58 144-659.79t10.35-25.71Q164.7-696 180-696h600q15.3 0 25.65 10.29Q816-675.42 816-660.21t-10.35 25.71Q795.3-624 780-624H180Z"),
    List("M320-600q-17 0-28.5-11.5T280-640q0-17 11.5-28.5T320-680h480q17 0 28.5 11.5T840-640q0 17-11.5 28.5T800-600H320Zm0 160q-17 0-28.5-11.5T280-480q0-17 11.5-28.5T320-520h480q17 0 28.5 11.5T840-480q0 17-11.5 28.5T800-440H320Zm0 160q-17 0-28.5-11.5T280-320q0-17 11.5-28.5T320-360h480q17 0 28.5 11.5T840-320q0 17-11.5 28.5T800-280H320ZM160-600q-17 0-28.5-11.5T120-640q0-17 11.5-28.5T160-680q17 0 28.5 11.5T200-640q0 17-11.5 28.5T160-600Zm0 160q-17 0-28.5-11.5T120-480q0-17 11.5-28.5T160-520q17 0 28.5 11.5T200-480q0 17-11.5 28.5T160-440Zm0 160q-17 0-28.5-11.5T120-320q0-17 11.5-28.5T160-360q17 0 28.5 11.5T200-320q0 17-11.5 28.5T160-280Z",
        "M324-600q-15.3 0-25.65-10.29Q288-620.58 288-635.79t10.35-25.71Q308.7-672 324-672h456q15.3 0 25.65 10.29Q816-651.42 816-636.21t-10.35 25.71Q795.3-600 780-600H324Zm0 156q-15.3 0-25.65-10.29Q288-464.58 288-479.79t10.35-25.71Q308.7-516 324-516h456q15.3 0 25.65 10.29Q816-495.42 816-480.21t-10.35 25.71Q795.3-444 780-444H324Zm0 156q-15.3 0-25.65-10.29Q288-308.58 288-323.79t10.35-25.71Q308.7-360 324-360h456q15.3 0 25.65 10.29Q816-339.42 816-324.21t-10.35 25.71Q795.3-288 780-288H324ZM180-600q-14 0-25-11t-11-25.5q0-14.5 11-25t25.5-10.5q14.5 0 25 10.35T216-636q0 14-10.35 25T180-600Zm0 156q-14 0-25-11t-11-25.5q0-14.5 11-25t25.5-10.5q14.5 0 25 10.35T216-480q0 14-10.35 25T180-444Zm0 156q-14 0-25-11t-11-25.5q0-14.5 11-25t25.5-10.5q14.5 0 25 10.35T216-324q0 14-10.35 25T180-288Z"),
    Folder("M160-160q-33 0-56.5-23.5T80-240v-480q0-33 23.5-56.5T160-800h207q16 0 30.5 6t25.5 17l57 57h320q33 0 56.5 23.5T880-640v400q0 33-23.5 56.5T800-160H160Zm0-80h640v-400H447l-80-80H160v480Zm0 0v-480 480Z",
        "M168-192q-29 0-50.5-21.5T96-264v-432q0-29.7 21.5-50.85Q139-768 168-768h185.64q14.35 0 27.36 5 13 5 24 16l75 75h312q29.7 0 50.85 21.15Q864-629.7 864-600v336q0 29-21.15 50.5T792-192H168Zm0-72h624v-336H450l-96-96H168v432Zm0 0v-432 432Z"),
    FolderFilled("M160-160q-33 0-56.5-23.5T80-240v-480q0-33 23.5-56.5T160-800h207q16 0 30.5 6t25.5 17l57 57h320q33 0 56.5 23.5T880-640v400q0 33-23.5 56.5T800-160H160Z",
        "M168-192q-29 0-50.5-21.5T96-264v-432q0-29.7 21.5-50.85Q139-768 168-768h185.64q14.35 0 27.36 5 13 5 24 16l75 75h312q29.7 0 50.85 21.15Q864-629.7 864-600v336q0 29-21.15 50.5T792-192H168Z"),
    NoFolder("M880-640v351q0 20-12.5 30T840-249q-15 0-27.5-10.5T800-290v-350H467q-16 0-30.5-6T411-663l-68-68q-14-14-12.5-30t12.5-27q11-11 27-12.5t30 12.5l68 68h332q33 0 56.5 23.5T880-640ZM160-160q-33 0-56.5-23.5T80-240v-480q0-33 23.5-56.5T160-800l80 80h-80v480h447L56-792q-11-11-11.5-27.5T56-848q11-11 28-11t28 11l736 736q12 12 11.5 28T847-56q-12 11-28 11.5T791-56L687-160H160Zm208-320Zm209-17Z",
        "M864-600.16v315.2Q864-267 852.75-258T828-249q-13.5 0-24.75-9.22T792-285v-315H492.4q-14.4 0-27.4-5-13-5-24-16l-93-93q-11-11.26-9.5-24.13T348-759q8-8 20.87-9.5Q381.74-770 393-759l87 87h312q29.7 0 50.85 21.1Q864-629.79 864-600.16ZM168-192q-29 0-50.5-21.5T96-264v-432q0-29.7 21.5-50.85Q139-768 168-768h24l72 72h-96v432h427L81-777q-11-11-11-25t11-25q11-11 25.5-11t25.5 11l695.66 695.66Q839-120 839-106t-11 25.48Q817-70 803-70t-25-11L667-192H168Zm210-288Zm201-3Z"),
    Tag("M856-390 570-104q-12 12-27 18t-30 6q-15 0-30-6t-27-18L103-457q-11-11-17-25.5T80-513v-287q0-33 23.5-56.5T160-880h287q16 0 31 6.5t26 17.5l352 353q12 12 17.5 27t5.5 30q0 15-5.5 29.5T856-390ZM513-160l286-286-353-354H160v286l353 354ZM260-640q25 0 42.5-17.5T320-700q0-25-17.5-42.5T260-760q-25 0-42.5 17.5T200-700q0 25 17.5 42.5T260-640Zm220 160Z",
        "M843-399 562-117q-11 11-24 16t-27 5q-14 0-27-5t-24-16L116.7-460.3Q106-471 101-483.89T96-511v-281q0-29.7 21.15-50.85Q138.3-864 168-864h281q13.91 0 26.96 5 13.04 5 23.77 15.7L843-500q11 11 16 23.5t5 26.5q0 14-5.02 27.09Q853.96-409.83 843-399ZM511-168l281-281-343-343H168v281l343 343ZM264-636q25 0 42.5-17.5T324-696q0-25-17.5-42.5T264-756q-25 0-42.5 17.5T204-696q0 25 17.5 42.5T264-636Zm216 156Z"),
    Add("M440-440H240q-17 0-28.5-11.5T200-480q0-17 11.5-28.5T240-520h200v-200q0-17 11.5-28.5T480-760q17 0 28.5 11.5T520-720v200h200q17 0 28.5 11.5T760-480q0 17-11.5 28.5T720-440H520v200q0 17-11.5 28.5T480-200q-17 0-28.5-11.5T440-240v-200Z",
        "M444-444H276q-15.3 0-25.65-10.29Q240-464.58 240-479.79t10.35-25.71Q260.7-516 276-516h168v-168q0-15.3 10.29-25.65Q464.58-720 479.79-720t25.71 10.35Q516-699.3 516-684v168h168q15.3 0 25.65 10.29Q720-495.42 720-480.21t-10.35 25.71Q699.3-444 684-444H516v168q0 15.3-10.29 25.65Q495.42-240 480.21-240t-25.71-10.35Q444-260.7 444-276v-168Z"),
    Up("M480-528 324-372q-11 11-28 11t-28-11q-11-11-11-28t11-28l184-184q12-12 28-12t28 12l184 184q11 11 11 28t-11 28q-11 11-28 11t-28-11L480-528Z",
        "M480-525 316-361q-11 11-25.5 11T265-361q-11-11-11-25.5t11-25.5l190-190q11-11 25-11t25 11l190 190q11 11 11 25t-11 25q-11 11-25.5 11T644-362L480-525Z"),
    Down("M465-363.5q-7-2.5-13-8.5L268-556q-11-11-11-28t11-28q11-11 28-11t28 11l156 156 156-156q11-11 28-11t28 11q11 11 11 28t-11 28L508-372q-6 6-13 8.5t-15 2.5q-8 0-15-2.5Z",
        "M466.5-350.5Q460-353 455-358L265-548q-11-11-10.5-25.5T266-599q11-11 25.5-11t25.5 11l163 164 164-164q11-11 25.5-10.5T695-598q11 11 11 25.5T695-547L505-358q-5 5-11.5 7.5T480-348q-7 0-13.5-2.5Z"),
    Dropdown("M459-381 314-526q-3-3-4.5-6.5T308-540q0-8 5.5-14t14.5-6h304q9 0 14.5 6t5.5 14q0 2-6 14L501-381q-5 5-10 7t-11 2q-6 0-11-2t-10-7Z",
        "M461-403 318.88-545.19q-2.94-2.95-4.41-6.38Q313-555 313-558.5q0-7 4.95-12.25T331-576h298q8.1 0 13.05 5.4Q647-565.2 647-558q0 1-5.88 12.77L499-403q-4 4-9 6t-10 2q-5 0-10-2t-9-6Z"),
    Chevron("M504-480 348-636q-11-11-11-28t11-28q11-11 28-11t28 11l184 184q6 6 8.5 13t2.5 15q0 8-2.5 15t-8.5 13L404-268q-11 11-28 11t-28-11q-11-11-11-28t11-28l156-156Z",
        "M522-480 358-644q-11-11-11-25.5t11-25.5q11-11 25.5-11t25.5 11l190 190q5 5 7.5 11.5T609-480q0 7-2.5 13.5T599-455L409-265q-11 11-25 10.5T359-266q-11-11-11-25.5t11-25.5l163-163Z"),
    External("M200-120q-33 0-56.5-23.5T120-200v-560q0-33 23.5-56.5T200-840h240q17 0 28.5 11.5T480-800q0 17-11.5 28.5T440-760H200v560h560v-240q0-17 11.5-28.5T800-480q17 0 28.5 11.5T840-440v240q0 33-23.5 56.5T760-120H200Zm560-584L416-360q-11 11-28 11t-28-11q-11-11-11-28t11-28l344-344H600q-17 0-28.5-11.5T560-800q0-17 11.5-28.5T600-840h200q17 0 28.5 11.5T840-800v200q0 17-11.5 28.5T800-560q-17 0-28.5-11.5T760-600v-104Z",
        "M216-144q-29.7 0-50.85-21.15Q144-186.3 144-216v-528q0-29.7 21.15-50.85Q186.3-816 216-816h228q15.3 0 25.65 10.29Q480-795.42 480-780.21t-10.35 25.71Q459.3-744 444-744H216v528h528v-228q0-15.3 10.29-25.65Q764.58-480 779.79-480t25.71 10.35Q816-459.3 816-444v228q0 29.7-21.15 50.85Q773.7-144 744-144H216Zm528-549L412-361q-11 11-25 10.5T362-362q-11-11-11-25.5t11-25.5l331-331h-81q-15.3 0-25.65-10.29Q576-764.58 576-779.79t10.35-25.71Q596.7-816 612-816h168q15.3 0 25.65 10.35Q816-795.3 816-780v168q0 15.3-10.29 25.65Q795.42-576 780.21-576t-25.71-10.35Q744-596.7 744-612v-81Z"),
    Bookmark("m480-240-168 72q-40 17-76-6.5T200-241v-519q0-33 23.5-56.5T280-840h400q33 0 56.5 23.5T760-760v519q0 43-36 66.5t-76 6.5l-168-72Z",
        "m480-240-141 57q-35 14-67-7.5T240-250v-494q0-30 21-51t51-21h336q30 0 51 21t21 51v494q0 38-32 59.5t-67 7.5l-141-57Z"),
    BookmarkOutline("m480-240-168 72q-40 17-76-6.5T200-241v-519q0-33 23.5-56.5T280-840h400q33 0 56.5 23.5T760-760v519q0 43-36 66.5t-76 6.5l-168-72Zm0-88 200 86v-518H280v518l200-86Zm0-432H280h400-200Z",
        "m480-240-141 57q-35 14-67-7.5T240-250v-494q0-29.7 21.15-50.85Q282.3-816 312-816h336q29.7 0 50.85 21.15Q720-773.7 720-744v494q0 38-32 59.5t-67 7.5l-141-57Zm0-78 168 67v-493H312v493l168-67Zm0-426H312h336-168Z"),
    Note("M200-400q-17 0-28.5-11.5T160-440q0-17 11.5-28.5T200-480h200q17 0 28.5 11.5T440-440q0 17-11.5 28.5T400-400H200Zm0-160q-17 0-28.5-11.5T160-600q0-17 11.5-28.5T200-640h360q17 0 28.5 11.5T600-600q0 17-11.5 28.5T560-560H200Zm0-160q-17 0-28.5-11.5T160-760q0-17 11.5-28.5T200-800h360q17 0 28.5 11.5T600-760q0 17-11.5 28.5T560-720H200Zm320 520v-66q0-8 3-15.5t9-13.5l209-208q9-9 20-13t22-4q12 0 23 4.5t20 13.5l37 37q8 9 12.5 20t4.5 22q0 11-4 22.5T863-380L655-172q-6 6-13.5 9t-15.5 3h-66q-17 0-28.5-11.5T520-200Zm300-223-37-37 37 37ZM580-220h38l121-122-18-19-19-18-122 121v38Zm141-141-19-18 37 37-18-19Z",
        "M228-396q-15.3 0-25.65-10.29Q192-416.58 192-431.79t10.35-25.71Q212.7-468 228-468h216q15.3 0 25.65 10.29Q480-447.42 480-432.21t-10.35 25.71Q459.3-396 444-396H228Zm0-150q-15.3 0-25.65-10.29Q192-566.58 192-581.79t10.35-25.71Q212.7-618 228-618h360q15.3 0 25.65 10.29Q624-597.42 624-582.21t-10.35 25.71Q603.3-546 588-546H228Zm0-150q-15.3 0-25.65-10.29Q192-716.58 192-731.79t10.35-25.71Q212.7-768 228-768h360q15.3 0 25.65 10.29Q624-747.42 624-732.21t-10.35 25.71Q603.3-696 588-696H228Zm300 468v-62.43q0-7.57 3-14.07t8-11.5l199-198q7.26-7.41 16.13-10.71Q763-528 771.76-528q9.55 0 18.31 3.5Q798.83-521 806-514l44 45q6.59 7.26 10.29 16.13Q864-444 864-435.24t-3.29 17.92q-3.3 9.15-10.71 16.32L652-203q-5 5-11.5 8t-14.07 3H564q-15.3 0-25.65-10.35Q528-212.7 528-228Zm288-207-45-45 45 45ZM576-240h45l115-115-22-23-22-22-116 115v45Zm138-138-22-22 44 45-22-23Z"),
    Edit("M200-200h57l391-391-57-57-391 391v57Zm-40 80q-17 0-28.5-11.5T120-160v-97q0-16 6-30.5t17-25.5l505-504q12-11 26.5-17t30.5-6q16 0 31 6t26 18l55 56q12 11 17.5 26t5.5 30q0 16-5.5 30.5T817-647L313-143q-11 11-25.5 17t-30.5 6h-97Zm600-584-56-56 56 56Zm-141 85-28-29 57 57-29-28Z",
        "M216-216h51l375-375-51-51-375 375v51Zm-35.82 72q-15.18 0-25.68-10.3-10.5-10.29-10.5-25.52v-86.85q0-14.33 5-27.33 5-13 16-24l477-477q11-11 23.84-16 12.83-5 27-5 14.16 0 27.16 5t24 16l51 51q11 11 16 24t5 26.54q0 14.45-5.02 27.54T795-642L318-165q-11 11-23.95 16t-27.24 5h-86.63ZM744-693l-51-51 51 51Zm-127.95 76.95L591-642l51 51-25.95-25.05Z"),
    Text("M297.5-177.5Q280-195 280-220v-460H140q-25 0-42.5-17.5T80-740q0-25 17.5-42.5T140-800h400q25 0 42.5 17.5T600-740q0 25-17.5 42.5T540-680H400v460q0 25-17.5 42.5T340-160q-25 0-42.5-17.5Zm360 0Q640-195 640-220v-260h-60q-25 0-42.5-17.5T520-540q0-25 17.5-42.5T580-600h240q25 0 42.5 17.5T880-540q0 25-17.5 42.5T820-480h-60v260q0 25-17.5 42.5T700-160q-25 0-42.5-17.5Z",
        "M302-206q-14-14-14-34v-432H144q-20 0-34-14t-14-34q0-20 14-34t34-14h384q20 0 34 14t14 34q0 20-14 34t-34 14H384v432q0 20-14 34t-34 14q-20 0-34-14Zm360 0q-14-14-14-34v-240h-72q-20 0-34-14t-14-34q0-20 14-34t34-14h240q20 0 34 14t14 34q0 20-14 34t-34 14h-72v240q0 20-14 34t-34 14q-20 0-34-14Z"),
    Person("M367-527q-47-47-47-113t47-113q47-47 113-47t113 47q47 47 47 113t-47 113q-47 47-113 47t-113-47ZM160-240v-32q0-34 17.5-62.5T224-378q62-31 126-46.5T480-440q66 0 130 15.5T736-378q29 15 46.5 43.5T800-272v32q0 33-23.5 56.5T720-160H240q-33 0-56.5-23.5T160-240Zm80 0h480v-32q0-11-5.5-20T700-306q-54-27-109-40.5T480-360q-56 0-111 13.5T260-306q-9 5-14.5 14t-5.5 20v32Zm296.5-343.5Q560-607 560-640t-23.5-56.5Q513-720 480-720t-56.5 23.5Q400-673 400-640t23.5 56.5Q447-560 480-560t56.5-23.5ZM480-640Zm0 400Z",
        "M378-522q-42-42-42-102t42-102q42-42 102-42t102 42q42 42 42 102t-42 102q-42 42-102 42t-102-42ZM192-264v-24q0-23 12.5-43.5T239-366q55-32 116.29-49 61.29-17 124.5-17t124.71 17Q666-398 721-366q22 13 34.5 34t12.5 44v24q0 29.7-21.16 50.85Q725.68-192 695.96-192H263.72Q234-192 213-213.15T192-264Zm72 0h432v-24q0-5.18-3.03-9.41-3.02-4.24-7.97-6.59-46-28-98-42t-107-14q-55 0-107 14t-98 42q-5 4-8 7.72-3 3.73-3 8.28v24Zm267-309.21q21-21.21 21-51T530.79-675q-21.21-21-51-21T429-674.79q-21 21.21-21 51T429.21-573q21.21 21 51 21T531-573.21ZM480-624Zm0 360Z"),
    Export("M680-80q-50 0-85-35t-35-85q0-6 3-28L282-392q-16 15-37 23.5t-45 8.5q-50 0-85-35t-35-85q0-50 35-85t85-35q24 0 45 8.5t37 23.5l281-164q-2-7-2.5-13.5T560-760q0-50 35-85t85-35q50 0 85 35t35 85q0 50-35 85t-85 35q-24 0-45-8.5T598-672L317-508q2 7 2.5 13.5t.5 14.5q0 8-.5 14.5T317-452l281 164q16-15 37-23.5t45-8.5q50 0 85 35t35 85q0 50-35 85t-85 35Zm0-80q17 0 28.5-11.5T720-200q0-17-11.5-28.5T680-240q-17 0-28.5 11.5T640-200q0 17 11.5 28.5T680-160ZM200-440q17 0 28.5-11.5T240-480q0-17-11.5-28.5T200-520q-17 0-28.5 11.5T160-480q0 17 11.5 28.5T200-440Zm508.5-291.5Q720-743 720-760t-11.5-28.5Q697-800 680-800t-28.5 11.5Q640-777 640-760t11.5 28.5Q663-720 680-720t28.5-11.5ZM680-200ZM200-480Zm480-280Z",
        "M648-96q-50 0-85-35t-35-85q0-9 4-29L295-390q-16 14-36.05 22-20.04 8-42.95 8-50 0-85-35t-35-85q0-50 35-85t85-35q23 0 43 8t36 22l237-145q-2-7-3-13.81-1-6.81-1-15.19 0-50 35-85t85-35q50 0 85 35t35 85q0 50-35 85t-85 35q-23 0-43-8t-36-22L332-509q2 7 3 13.81 1 6.81 1 15.19 0 8.38-1 15.19-1 6.81-3 13.81l237 145q16-14 36.05-22 20.04-8 42.95-8 50 0 85 35t35 85q0 50-35 85t-85 35Zm0-72q20.4 0 34.2-13.8Q696-195.6 696-216q0-20.4-13.8-34.2Q668.4-264 648-264q-20.4 0-34.2 13.8Q600-236.4 600-216q0 20.4 13.8 34.2Q627.6-168 648-168ZM216-432q20.4 0 34.2-14 13.8-14 13.8-34t-13.8-34q-13.8-14-34.2-14-20.4 0-34.2 14-13.8 14-13.8 34t13.8 34q13.8 14 34.2 14Zm466-277.8q14-13.8 14-34.2 0-20.4-13.8-34.2Q668.4-792 648-792q-20.4 0-34.2 13.8Q600-764.4 600-744q0 20.4 14 34.2 14 13.8 34 13.8t34-13.8ZM648-216ZM216-480Zm432-264Z"),
    Wave("M2 11a1 1 0 0 1 2 0v2a1 1 0 0 1-2 0zM5 8.5a1 1 0 0 1 2 0v7a1 1 0 0 1-2 0zM8 6a1 1 0 0 1 2 0v12a1 1 0 0 1-2 0zM11 3a1 1 0 0 1 2 0v18a1 1 0 0 1-2 0zM14 8a1 1 0 0 1 2 0v8a1 1 0 0 1-2 0zM17 6a1 1 0 0 1 2 0v12a1 1 0 0 1-2 0zM20 10.5a1 1 0 0 1 2 0v3a1 1 0 0 1-2 0z", grid = 24f),
    /** The whole width between two edges: back from a part to everything. */
    ShowAll("M2 4h2v16H2zM20 4h2v16h-2zM9 7.5 5.3 12 9 16.5V13h6v3.5L18.7 12 15 7.5V11H9z", grid = 24f),
    /** Two fingertips moving apart at a slant, as they rest on the wave. */
    Pinch("M2 22v-6.5L8.5 22zM22 2v6.5L15.5 2zM5.4 15.6a3 3 0 1 0 6 0 3 3 0 1 0-6 0zM12.6 8.4a3 3 0 1 0 6 0 3 3 0 1 0-6 0z", grid = 24f);

    val vector by lazy { draw(path) }
    val small by lazy { if (smallPath == path) vector else draw(smallPath) }

    // Symbols sit above the baseline, from -960 to 0.
    private fun draw(path: String) = ImageVector.Builder(name, 24.dp, 24.dp, grid, grid)
        .addGroup(translationY = if (grid == 960f) grid else 0f)
        .addPath(PathParser().parsePathString(path).toNodes(), fill = SolidColor(Color.Black)).clearGroup().build()
}

/** Takes the drawing made for the size it gets: up to 20 dp the lines are thicker for their space. */
private class GlyphPainter(private val regular: Painter, private val small: Painter) : Painter() {
    private var alpha = 1f
    private var tint: ColorFilter? = null
    override val intrinsicSize get() = regular.intrinsicSize
    override fun applyAlpha(alpha: Float): Boolean { this.alpha = alpha; return true }
    override fun applyColorFilter(colorFilter: ColorFilter?): Boolean { tint = colorFilter; return true }
    override fun DrawScope.onDraw() {
        with(if (size.width <= 20.5f * density) small else regular) { draw(size, alpha, tint) }
    }
}

@Composable internal fun glyphPainter(glyph: Glyph): Painter {
    val regular = rememberVectorPainter(glyph.vector)
    val small = rememberVectorPainter(glyph.small)
    return remember(regular, small) { GlyphPainter(regular, small) }
}

@Composable internal fun NotebookIcon(glyph: Glyph, modifier: Modifier = Modifier) {
    if (glyph == Glyph.Play || glyph == Glyph.Pause) PlayPauseIcon(glyph == Glyph.Pause, modifier)
    else Icon(glyphPainter(glyph), contentDescription = null, modifier)
}

@Composable internal fun NotebookIconButton(glyph: Glyph, @StringRes label: Int, enabled: Boolean = true, onClick: () -> Unit) {
    val touch = remember { MutableInteractionSource() }
    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(48.dp), interactionSource = touch) {
        Icon(glyphPainter(glyph), stringResource(label), Modifier.iconTouch(glyph, touch))
    }
}
