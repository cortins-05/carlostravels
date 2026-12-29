package com.cortins.carlostravels.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import com.cortins.carlostravels.R

/**
 * Design A, "Cuaderno": the colours of a screen, by what they are for (docs/modo-oscuro.md).
 * [LightColors] is the notebook by day and [DarkColors] the notebook by night.
 */
@Immutable
data class AppColors(
    val dark: Boolean,
    val paper: Color,
    val card: Color,
    /** Sheets, dialogs and menus. */
    val cardRaised: Color,
    val ink: Color,
    val muted: Color,
    /** A fill, with [onFill] text. */
    val teal: Color,
    /** Teal for text, icons and borders. */
    val tealAccent: Color,
    /** A fill, with [onFill] text. */
    val berry: Color,
    /** Berry for text and thin lines. */
    val berryAccent: Color,
    val sun: Color,
    val onSun: Color,
    val onSunMuted: Color,
    /** Handwriting on teal. */
    val sunOnTeal: Color,
    val tabIdle: Color,
    val dotted: Color,
    val sky: Color,
    val photoFrame: Color,
    val onPhotoFrame: Color,
    /** Text on teal, berry and on a person's colour. */
    val onFill: Color,
    val line: Color,
    val controlBorder: Color,
    /** Around a person's circle, so that the dark colours stand out by night. */
    val memberRing: Color,
    /** By night, around the chosen tab or chip, whose fill alone is hard to tell from the page. */
    val selectedRing: Color,
    /** Behind a photo seen on its own, in both themes. */
    val viewer: Color,
    val onViewer: Color,
)

val LightColors = AppColors(
    dark = false,
    paper = Color(0xFFEAF2EE),
    card = Color.White,
    cardRaised = Color.White,
    ink = Color(0xFF16302B),
    muted = Color(0xFF455F59),
    teal = Color(0xFF0B5D53),
    tealAccent = Color(0xFF0B5D53),
    berry = Color(0xFFB01E52),
    berryAccent = Color(0xFFB01E52),
    sun = Color(0xFFF4D35E),
    onSun = Color(0xFF16302B),
    onSunMuted = Color(0xFF455F59),
    sunOnTeal = Color(0xFFF4D35E),
    tabIdle = Color(0xFFCFE0D9),
    dotted = Color(0xFFB9CCC5),
    sky = Color(0xFFCDE5F0),
    photoFrame = Color.White,
    onPhotoFrame = Color(0xFF16302B),
    onFill = Color.White,
    line = Color(0xFFC5D8D0),
    controlBorder = Color(0xFF455F59),
    memberRing = Color.White,
    selectedRing = Color.Transparent,
    viewer = Color.Black,
    onViewer = Color.White,
)

val DarkColors = LightColors.copy(
    dark = true,
    paper = Color(0xFF0F1F1C),
    card = Color(0xFF1B302C),
    cardRaised = Color(0xFF24403A),
    ink = Color(0xFFEAF2EE),
    muted = Color(0xFFA9C2BA),
    tealAccent = Color(0xFF6CC7B5),
    berryAccent = Color(0xFFFF8FB3),
    sun = Color(0xFFE3C04A),
    onSunMuted = Color(0xFF35504A),
    tabIdle = Color(0xFF1B302C),
    dotted = Color(0xFF3F5C55),
    sky = Color(0xFF1D3D4C),
    photoFrame = Color(0xFFE6E9E4),
    line = Color(0xFF35504A),
    controlBorder = Color(0xFF6F8F86),
    memberRing = Color(0xFFEAF2EE),
    selectedRing = Color(0xFFEAF2EE),
)

private val LocalColors = staticCompositionLocalOf { LightColors }

/** Whether the screen is drawn in dark, once the person's choice is applied: the map needs it. */
val LocalDarkTheme = staticCompositionLocalOf { false }

object Theme {
    val colors: AppColors
        @Composable @ReadOnlyComposable
        get() = LocalColors.current
}

object Palette {
    // Only ui/map still uses these fixed light colours, until it takes them from Theme.colors.
    val Paper = LightColors.paper
    val Berry = LightColors.berry
    val Sky = LightColors.sky
    val Muted = LightColors.muted
    val Dotted = LightColors.dotted
    val White = LightColors.card

    /** Colours a person can pick; all readable with white text on top. */
    val members = listOf("#0B5D53", "#B01E52", "#2E6FA7", "#8A4FBF", "#A34E0E", "#3D6B2C", "#22262B", "#8C2F39")

    fun parse(hex: String): Color = runCatching {
        Color(hex.removePrefix("#").toLong(16) or 0xFF000000)
    }.getOrDefault(LightColors.teal)
}

@OptIn(ExperimentalTextApi::class)
private fun variable(resource: Int, vararg weights: Int) = FontFamily(
    weights.map {
        Font(resource, FontWeight(it), variationSettings = FontVariation.Settings(FontVariation.weight(it)))
    },
)

val Bricolage = variable(R.font.bricolage_grotesque, 500, 800)
val Nunito = variable(R.font.nunito_sans, 500, 700, 800)
val Caveat = variable(R.font.caveat, 600)

object Type {
    fun heading(size: Int) = TextStyle(
        fontFamily = Bricolage, fontWeight = FontWeight.ExtraBold,
        fontSize = size.sp, lineHeight = (size * 1.15f).sp,
    )

    fun hand(size: Int) = TextStyle(
        fontFamily = Caveat, fontWeight = FontWeight.SemiBold,
        fontSize = size.sp, lineHeight = (size * 1.2f).sp,
    )

    val body = TextStyle(fontFamily = Nunito, fontWeight = FontWeight.Medium, fontSize = 16.sp, lineHeight = 21.sp)
    val bold = body.copy(fontWeight = FontWeight.ExtraBold)
    val small = TextStyle(fontFamily = Nunito, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp, lineHeight = 17.sp)
}

/** Figures of equal width, so that the columns of a ticket line up. */
val Tabular = TextStyle(fontFeatureSettings = "tnum")

private fun typography(): Typography {
    val base = Typography()
    fun TextStyle.nunito() = copy(fontFamily = Nunito)
    return Typography(
        headlineMedium = base.headlineMedium.copy(fontFamily = Bricolage, fontWeight = FontWeight.ExtraBold),
        headlineSmall = base.headlineSmall.copy(fontFamily = Bricolage, fontWeight = FontWeight.ExtraBold),
        titleLarge = base.titleLarge.copy(fontFamily = Bricolage, fontWeight = FontWeight.ExtraBold),
        titleMedium = base.titleMedium.nunito(),
        bodyLarge = base.bodyLarge.nunito(),
        bodyMedium = base.bodyMedium.nunito(),
        bodySmall = base.bodySmall.nunito(),
        labelLarge = base.labelLarge.copy(fontFamily = Nunito, fontWeight = FontWeight.ExtraBold),
        labelMedium = base.labelMedium.nunito(),
        labelSmall = base.labelSmall.nunito(),
    )
}

private fun lightScheme(c: AppColors) = lightColorScheme(
    primary = c.tealAccent,
    onPrimary = c.onFill,
    secondary = c.berryAccent,
    onSecondary = c.onFill,
    secondaryContainer = c.sky,
    onSecondaryContainer = c.ink,
    background = c.paper,
    onBackground = c.ink,
    surface = c.paper,
    onSurface = c.ink,
    onSurfaceVariant = c.muted,
    surfaceContainer = c.card,
    surfaceContainerHigh = c.cardRaised,
    surfaceContainerHighest = c.cardRaised,
    surfaceContainerLow = c.cardRaised,
    outline = c.controlBorder,
    outlineVariant = c.line,
)

/** By night every role is named, so that no dialog or picker falls back to Material's own colours. */
private fun darkScheme(c: AppColors) = darkColorScheme(
    primary = c.tealAccent,
    onPrimary = c.paper,
    primaryContainer = c.sky,
    onPrimaryContainer = c.ink,
    inversePrimary = c.tealAccent,
    secondary = c.berryAccent,
    onSecondary = c.paper,
    secondaryContainer = c.sky,
    onSecondaryContainer = c.ink,
    tertiary = c.berryAccent,
    onTertiary = c.paper,
    error = c.berryAccent,
    onError = c.paper,
    background = c.paper,
    onBackground = c.ink,
    surface = c.paper,
    onSurface = c.ink,
    surfaceVariant = c.card,
    onSurfaceVariant = c.muted,
    surfaceTint = c.tealAccent,
    surfaceBright = c.cardRaised,
    surfaceDim = c.paper,
    surfaceContainerLowest = c.card,
    // Bottom sheets, menus, dialogs and the date picker.
    surfaceContainerLow = c.cardRaised,
    surfaceContainer = c.cardRaised,
    surfaceContainerHigh = c.cardRaised,
    surfaceContainerHighest = c.cardRaised,
    // Snackbars.
    inverseSurface = c.cardRaised,
    inverseOnSurface = c.ink,
    outline = c.controlBorder,
    outlineVariant = c.line,
)

@Composable
fun CarlosTravelsTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val colors = if (dark) DarkColors else LightColors
    MaterialTheme(colorScheme = if (dark) darkScheme(colors) else lightScheme(colors), typography = typography()) {
        // Screens draw on plain backgrounds, without a Surface to set the text colour.
        CompositionLocalProvider(
            LocalColors provides colors,
            LocalDarkTheme provides dark,
            LocalContentColor provides colors.ink,
            // Everything is written in Spanish: on a phone set to a language read from right to
            // left, the screens are not mirrored around it.
            LocalLayoutDirection provides LayoutDirection.Ltr,
            content = content,
        )
    }
}

/** A yellow note: paper in both themes, so what is written on it is dark in both. */
@Composable
fun OnSun(content: @Composable () -> Unit) =
    CompositionLocalProvider(LocalContentColor provides Theme.colors.onSun, content = content)
