package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.example.data.model.ThemeMode

private val SpendWiseDarkColorScheme = darkColorScheme(
    primary = EmeraldPrimaryDark,
    onPrimary = EmeraldObsidian,
    primaryContainer = EmeraldSoftDark,
    onPrimaryContainer = Color(0xFFA7F3D0),
    secondary = GoldAccentDark,
    onSecondary = EmeraldObsidian,
    secondaryContainer = GoldSoftDark,
    onSecondaryContainer = Color(0xFFFDE68A),
    tertiary = ExpenseCoralDark,
    onTertiary = EmeraldObsidian,
    error = ExpenseCoralDark,
    errorContainer = ExpenseSoftDark,
    onErrorContainer = Color(0xFFFECDD3),
    background = EmeraldObsidian,
    onBackground = DarkOnSurface,
    surface = EmeraldSurfaceDark,
    onSurface = DarkOnSurface,
    surfaceVariant = EmeraldSurfaceVariantDark,
    onSurfaceVariant = DarkOnSurfaceMuted,
    outline = DarkOutline,
    outlineVariant = Color(0xFF183630)
)

private val SpendWiseLightColorScheme = lightColorScheme(
    primary = EmeraldPrimaryLight,
    onPrimary = Color.White,
    primaryContainer = EmeraldSoftLight,
    onPrimaryContainer = Color(0xFF064E3B),
    secondary = GoldAccentLight,
    onSecondary = Color.White,
    secondaryContainer = GoldSoftLight,
    onSecondaryContainer = Color(0xFF78350F),
    tertiary = ExpenseCoralLight,
    onTertiary = Color.White,
    error = ExpenseCoralLight,
    errorContainer = ExpenseSoftLight,
    onErrorContainer = Color(0xFF881337),
    background = LightBackground,
    onBackground = LightOnSurface,
    surface = LightSurface,
    onSurface = LightOnSurface,
    surfaceVariant = LightSurfaceVariant,
    onSurfaceVariant = LightOnSurfaceMuted,
    outline = LightOutline,
    outlineVariant = Color(0xFFDAE6E3)
)

val SpendWiseShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun SpendWiseTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    content: @Composable () -> Unit
) {
    val darkTheme = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }

    val colorScheme = if (darkTheme) SpendWiseDarkColorScheme else SpendWiseLightColorScheme

    MaterialTheme(
        colorScheme = colorScheme,
        typography = SpendWiseTypography,
        shapes = SpendWiseShapes,
        content = content
    )
}
