package net.interstellarai.leavenow.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.interstellarai.leavenow.Res
import net.interstellarai.leavenow.figtree
import org.jetbrains.compose.resources.Font

/** The design's dark blue: text in the light theme, the background in the dark one. */
val ink = Color(0xFF10162F)

val lightGrey = Color(0xFFF4F6FA)
private val midGrey = Color(0xFFE8ECF3)
val mutedInk = Color(0xFF566078)
private val darkGreen = Color(0xFF08734A)

/** Behind a changed plan, in the light and in the dark theme. `onSurface` is readable on both. */
val amber = Color(0xFFFFB82E)
val darkAmber = Color(0xFF6B4300)

/** Time to leave and buttons are in `primary`, a disruption in `tertiary`. */
private val lightColors = lightColorScheme(
    primary = darkGreen,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDDE8E2),
    onPrimaryContainer = ink,
    inversePrimary = Color(0xFF4FE3A3),
    secondary = mutedInk,
    onSecondary = Color.White,
    secondaryContainer = midGrey,
    onSecondaryContainer = ink,
    tertiary = Color(0xFF8A3B00),
    onTertiary = Color.White,
    tertiaryContainer = midGrey,
    onTertiaryContainer = ink,
    background = Color.White,
    onBackground = ink,
    surface = Color.White,
    onSurface = ink,
    surfaceVariant = midGrey,
    onSurfaceVariant = mutedInk,
    surfaceTint = darkGreen,
    inverseSurface = ink,
    inverseOnSurface = Color.White,
    outline = Color(0xFF6B7488),
    outlineVariant = Color(0xFFE4E8EF),
    surfaceBright = Color.White,
    surfaceDim = Color(0xFFDFE4ED),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = lightGrey,
    surfaceContainer = lightGrey,
    surfaceContainerHigh = lightGrey,
    surfaceContainerHighest = lightGrey,
)

private val raisedInk = Color(0xFF1E2748)
val brightInk = Color(0xFF2C3559)
val mutedWhite = Color(0xFFC4CCE2)
private val lightGreen = Color(0xFF4FE3A3)

private val darkColors = darkColorScheme(
    primary = lightGreen,
    onPrimary = Color(0xFF062B1C),
    primaryContainer = brightInk,
    onPrimaryContainer = Color.White,
    inversePrimary = darkGreen,
    secondary = mutedWhite,
    onSecondary = ink,
    secondaryContainer = brightInk,
    onSecondaryContainer = Color.White,
    tertiary = Color(0xFFFFB77C),
    onTertiary = ink,
    tertiaryContainer = brightInk,
    onTertiaryContainer = Color.White,
    background = ink,
    onBackground = Color.White,
    surface = ink,
    onSurface = Color.White,
    surfaceVariant = brightInk,
    onSurfaceVariant = mutedWhite,
    surfaceTint = lightGreen,
    inverseSurface = Color.White,
    inverseOnSurface = ink,
    outline = Color(0xFF7C88AD),
    outlineVariant = brightInk,
    surfaceBright = brightInk,
    surfaceDim = ink,
    surfaceContainerLowest = ink,
    surfaceContainerLow = raisedInk,
    surfaceContainer = raisedInk,
    surfaceContainerHigh = raisedInk,
    surfaceContainerHighest = raisedInk,
)

@Composable
private fun figtree() = FontFamily(
    listOf(FontWeight.Medium, FontWeight.Bold, FontWeight.ExtraBold).map {
        Font(Res.font.figtree, it, variationSettings = FontVariation.Settings(FontVariation.weight(it.weight)))
    },
)

/** Every digit is equally wide, so that a countdown does not shift the text around it. */
private fun TextStyle.with(family: FontFamily, weight: FontWeight) =
    copy(fontFamily = family, fontWeight = weight, fontFeatureSettings = "tnum", letterSpacing = 0.sp)

private fun typography(figtree: FontFamily): Typography = Typography().run {
    fun TextStyle.figtree(weight: FontWeight) = with(figtree, weight)
    Typography(
        displayLarge = displayLarge.figtree(FontWeight.ExtraBold),
        displayMedium = displayMedium.figtree(FontWeight.ExtraBold),
        displaySmall = displaySmall.figtree(FontWeight.ExtraBold),
        headlineLarge = headlineLarge.figtree(FontWeight.ExtraBold),
        headlineMedium = headlineMedium.figtree(FontWeight.ExtraBold),
        headlineSmall = headlineSmall.figtree(FontWeight.ExtraBold),
        titleLarge = titleLarge.figtree(FontWeight.ExtraBold),
        titleMedium = titleMedium.figtree(FontWeight.Bold).copy(fontSize = 17.sp),
        titleSmall = titleSmall.figtree(FontWeight.Bold),
        bodyLarge = bodyLarge.figtree(FontWeight.Medium),
        bodyMedium = bodyMedium.figtree(FontWeight.Medium),
        bodySmall = bodySmall.figtree(FontWeight.Medium),
        labelLarge = labelLarge.figtree(FontWeight.Bold).copy(fontSize = 15.sp),
        labelMedium = labelMedium.figtree(FontWeight.Bold),
        labelSmall = labelSmall.figtree(FontWeight.Bold),
    )
}

/** The extra small shape is that of text fields, the medium one that of cards. */
private val shapes = Shapes(extraSmall = RoundedCornerShape(12.dp), medium = RoundedCornerShape(20.dp))

/** The app's own look, light or dark as the phone is. */
@Composable
fun LeaveNowTheme(content: @Composable () -> Unit) {
    val figtree = figtree()
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) darkColors else lightColors,
        shapes = shapes,
        typography = remember(figtree) { typography(figtree) },
        content = content,
    )
}
