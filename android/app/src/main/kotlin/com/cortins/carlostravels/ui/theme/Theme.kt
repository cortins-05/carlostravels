package com.cortins.carlostravels.ui.theme

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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

/** Design A, "Cuaderno". */
object Palette {
    val Paper = Color(0xFFEAF2EE)
    val Ink = Color(0xFF16302B)
    val Teal = Color(0xFF0B5D53)
    val Berry = Color(0xFFB01E52)
    val Sun = Color(0xFFF4D35E)
    val Sky = Color(0xFFCDE5F0)
    val Muted = Color(0xFF455F59)
    val TabIdle = Color(0xFFCFE0D9)
    val Line = Color(0xFFC5D8D0)
    val Dotted = Color(0xFFB9CCC5)
    val White = Color.White

    /** Colours a person can pick; all readable with white text on top. */
    val members = listOf("#0B5D53", "#B01E52", "#2E6FA7", "#8A4FBF", "#A34E0E", "#3D6B2C", "#22262B", "#8C2F39")

    fun parse(hex: String): Color = runCatching {
        Color(hex.removePrefix("#").toLong(16) or 0xFF000000)
    }.getOrDefault(Teal)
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

@Composable
fun CarlosTravelsTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = Palette.Teal,
            onPrimary = Palette.White,
            secondary = Palette.Berry,
            onSecondary = Palette.White,
            secondaryContainer = Palette.Sky,
            onSecondaryContainer = Palette.Ink,
            background = Palette.Paper,
            onBackground = Palette.Ink,
            surface = Palette.Paper,
            onSurface = Palette.Ink,
            onSurfaceVariant = Palette.Muted,
            surfaceContainer = Palette.White,
            surfaceContainerHigh = Palette.White,
            surfaceContainerHighest = Palette.White,
            surfaceContainerLow = Palette.White,
            outline = Palette.Muted,
            outlineVariant = Palette.Line,
        ),
        typography = typography(),
    ) {
        CompositionLocalProvider(
            // Screens draw on plain backgrounds, without a Surface to set the text colour.
            LocalContentColor provides Palette.Ink,
            // Everything is written in Spanish: on a phone set to a language read from right to
            // left, the screens are not mirrored around it.
            LocalLayoutDirection provides LayoutDirection.Ltr,
            content = content,
        )
    }
}
