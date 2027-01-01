package com.insta360wear.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

// Official brand tokens from values/colors.xml (brand_main_default = #FFD400).
val BrandYellow = Color(0xFFFFD400)
val BrandYellowPressed = Color(0xFFE5BF00)
val BrandYellowDisabled = Color(0x66FFD400)
val BrandCardGrey = Color(0xFFF2F4F6)
val BrandPageGrey = Color(0xFFF5F5F5)

/**
 * Semantic surface/content palette so every screen keeps sufficient contrast
 * in Light, Dark and Follow-System themes.
 */
data class AppPalette(
    val dark: Boolean,
    val pageBg: Color,        // base screen background
    val groupBg: Color,       // grouped-list page background (Me)
    val cardBg: Color,        // cards, dialogs, sheets
    val cardAltBg: Color,     // secondary cards, chips, pills
    val textPrimary: Color,   // main titles / labels
    val textSecondary: Color, // subtitles / hints (>= 4.5:1 on pageBg & cardBg)
    val iconTint: Color,      // tint for monochrome icons
    val accentText: Color,    // accent-colored text readable on cardBg
    val onAccent: Color,      // text/icon on top of BrandYellow fill
    val danger: Color,        // destructive/error text readable on cardBg
    val divider: Color,
)

val LightPalette = AppPalette(
    dark = false,
    pageBg = Color(0xFFF5F5F5),
    groupBg = Color(0xFFF5F5F5),
    cardBg = Color(0xFFFFFFFF),
    cardAltBg = Color(0xFFF2F4F6),
    textPrimary = Color(0xFF0F0F0D),
    textSecondary = Color(0xFF5F6368),
    iconTint = Color(0xFF000000),
    accentText = Color(0xFF7A5800),
    onAccent = Color(0xFF0F0F0D),
    danger = Color(0xFFC62828),
    divider = Color(0x14000000),
)

val DarkPalette = AppPalette(
    dark = true,
    pageBg = Color(0xFF000000),
    groupBg = Color(0xFF000000),
    cardBg = Color(0xFF1C1C1E),
    cardAltBg = Color(0xFF2C2C2E),
    textPrimary = Color(0xFFF5F5F7),
    textSecondary = Color(0xFFABABB3),
    iconTint = Color(0xFFF5F5F7),
    accentText = Color(0xFFFFD400),
    onAccent = Color(0xFF0F0F0D),
    danger = Color(0xFFFF6B60),
    divider = Color(0x1FFFFFFF),
)

val LocalAppPalette = staticCompositionLocalOf { LightPalette }
val LocalIsDarkTheme = staticCompositionLocalOf { false }

private val Dark = darkColorScheme(
    primary = BrandYellow,
    onPrimary = DarkPalette.onAccent,
    background = DarkPalette.pageBg,
    onBackground = DarkPalette.textPrimary,
    surface = DarkPalette.cardBg,
    onSurface = DarkPalette.textPrimary,
    surfaceVariant = DarkPalette.cardAltBg,
    onSurfaceVariant = DarkPalette.textSecondary,
    outline = DarkPalette.textSecondary,
)

private val Light = lightColorScheme(
    primary = BrandYellow,
    onPrimary = LightPalette.onAccent,
    background = LightPalette.pageBg,
    onBackground = LightPalette.textPrimary,
    surface = LightPalette.cardBg,
    onSurface = LightPalette.textPrimary,
    surfaceVariant = LightPalette.cardAltBg,
    onSurfaceVariant = LightPalette.textSecondary,
    outline = LightPalette.textSecondary,
)

@Composable
fun Insta360WearTheme(
    darkTheme: Boolean = false,
    content: @Composable () -> Unit,
) {
    val palette = if (darkTheme) DarkPalette else LightPalette
    CompositionLocalProvider(
        LocalAppPalette provides palette,
        LocalIsDarkTheme provides darkTheme,
    ) {
        MaterialTheme(
            colorScheme = if (darkTheme) Dark else Light,
            content = content,
        )
    }
}
