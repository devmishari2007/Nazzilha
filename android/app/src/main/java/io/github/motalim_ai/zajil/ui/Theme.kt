package io.github.motalim_ai.zajil.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import io.github.motalim_ai.zajil.R
import io.github.motalim_ai.zajil.downloads.AppStyle
import io.github.motalim_ai.zajil.downloads.Look

/**
 * Nazzilha 1.1 colours: a clean neutral ground with one vivid violet
 * accent (the 1.0 nature-glass look was dropped at the user's word).
 */
@Immutable
data class ZajilColors(
    val dark: Boolean,
    /** The screen's background: a vertical gradient from [bg] to [bgBottom]. */
    val bg: Color,
    val bgBottom: Color,
    /** Cards, sheets, the bar and the header's round buttons. */
    val surface: Color,
    /** A soft grey fill: inactive tabs and chips, icon circles, fields. */
    val sunken: Color,
    /** The icons on [sunken]. */
    val softInk: Color,
    val ink: Color,
    val muted: Color,
    /** The second line under a row's title. */
    val faint: Color,
    /** A card's or an option's border. */
    val line: Color,
    /** Between the rows of one card. */
    val lineSoft: Color,
    /** The sheet's handle, a switch's track when off. */
    val outline: Color,
    /** A row's «›» at the end. */
    val chevron: Color,
    /** The primary blue: buttons, the active tab, the hero card. */
    val accent: Color,
    val accentInk: Color,
    /** A text link on the background («تغيير»). */
    val link: Color,
    /** «عرض الكل». */
    val quietLink: Color,
    /** The live total speed under the app's name. */
    val speed: Color,
    /** The hero card's layers behind it, and its slider's knob. */
    val heroInner: Color,
    val heroOuter: Color,
    val heroKnob: Color,
    /** Secondary text on the blue cards. */
    val heroSub: Color,
    /** The status pairs (tint, colour): active, done, waiting, failed. */
    val sel: Color,
    val blue: Color,
    val green: Color,
    val greenBg: Color,
    val amber: Color,
    val amberBg: Color,
    val red: Color,
    val redBg: Color,
    val purple: Color,
    val purpleBg: Color,
    /** A chosen option's fill in a list of choices. */
    val picked: Color,
    /** A thin progress bar's track. */
    val track: Color,
    val scrim: Color,
    val cardShadow: Color,
    val barShadow: Color,
)

private val Light = ZajilColors(
    dark = false,
    bg = Color(0xFFF5F4FA),
    bgBottom = Color(0xFFECEAF6),
    surface = Color(0xFFFFFFFF),
    sunken = Color(0xFFEEECF6),
    softInk = Color(0xFF443E5C),
    ink = Color(0xFF17131F),
    muted = Color(0xFF655F78),
    faint = Color(0xFF8A849C),
    line = Color(0xFFE3DEF2),
    lineSoft = Color(0xFFEFEBF8),
    outline = Color(0xFFCFC8E2),
    chevron = Color(0xFFA49BB8),
    accent = Color(0xFF6543E8),
    accentInk = Color(0xFFFFFFFF),
    link = Color(0xFF5636D6),
    quietLink = Color(0xFF6A5FA3),
    speed = Color(0xFF0E8A5F),
    heroInner = Color(0xFF8A6CFF),
    heroOuter = Color(0xFFC9BBFF),
    heroKnob = Color(0xFF3E249E),
    heroSub = Color(0xFFE3DBFF),
    sel = Color(0xFFECE6FF),
    blue = Color(0xFF5636D6),
    green = Color(0xFF0E8A5F),
    greenBg = Color(0xFFDFF6EC),
    amber = Color(0xFF9A6200),
    amberBg = Color(0xFFFFF0D2),
    red = Color(0xFFC22E3E),
    redBg = Color(0xFFFDE7EA),
    purple = Color(0xFF7B4BD6),
    purpleBg = Color(0xFFF0E8FD),
    picked = Color(0xFFECE6FF),
    track = Color(0xFFE3DEF2),
    scrim = Color(0x7317131F),
    cardShadow = Color(0x2E2A1A66),
    barShadow = Color(0x332A1A66),
)

private val Dark = ZajilColors(
    dark = true,
    bg = Color(0xFF100E17),
    bgBottom = Color(0xFF0B0911),
    surface = Color(0xFF1C1829),
    sunken = Color(0xFF282238),
    softInk = Color(0xFFD8D2EA),
    ink = Color(0xFFF2EFFA),
    muted = Color(0xFFA79FC0),
    faint = Color(0xFF8D84A8),
    line = Color(0xFF322B4A),
    lineSoft = Color(0xFF282238),
    outline = Color(0xFF453B66),
    chevron = Color(0xFF7D739E),
    accent = Color(0xFF7A5CFF),
    accentInk = Color(0xFFFFFFFF),
    link = Color(0xFFB7A6FF),
    quietLink = Color(0xFFB7A6FF),
    speed = Color(0xFF4ADE9E),
    heroInner = Color(0xFF5B3ED6),
    heroOuter = Color(0xFF342268),
    heroKnob = Color(0xFF2A1870),
    heroSub = Color(0xFFDCD2FF),
    sel = Color(0xFF2C2152),
    blue = Color(0xFFB7A6FF),
    green = Color(0xFF4ADE9E),
    greenBg = Color(0xFF123528),
    amber = Color(0xFFF3B94D),
    amberBg = Color(0xFF3A2C10),
    red = Color(0xFFFF8A94),
    redBg = Color(0xFF3B161C),
    purple = Color(0xFFC0A6F5),
    purpleBg = Color(0xFF2C2148),
    picked = Color(0xFF2C2152),
    track = Color(0xFF322B4A),
    scrim = Color(0x99000000),
    cardShadow = Color(0x66000000),
    barShadow = Color(0x80000000),
)

val LocalZajilColors = staticCompositionLocalOf { Light }

/** The current colours: `Z.colors.accent`. */
object Z {
    val colors: ZajilColors
        @Composable get() = LocalZajilColors.current
}

/** IBM Plex Sans Arabic, the only family (D5): in the APK, never fetched (OFL, assets/licenses). */
val Plex = FontFamily(
    Font(R.font.plex_arabic_regular, FontWeight.Normal),
    Font(R.font.plex_arabic_medium, FontWeight.Medium),
    Font(R.font.plex_arabic_semibold, FontWeight.SemiBold),
    Font(R.font.plex_arabic_bold, FontWeight.Bold),
)

private fun Typography.inPlex(): Typography {
    fun TextStyle.plex() = copy(fontFamily = Plex)
    return copy(
        displayLarge = displayLarge.plex(), displayMedium = displayMedium.plex(), displaySmall = displaySmall.plex(),
        headlineLarge = headlineLarge.plex(), headlineMedium = headlineMedium.plex(), headlineSmall = headlineSmall.plex(),
        titleLarge = titleLarge.plex(), titleMedium = titleMedium.plex(), titleSmall = titleSmall.plex(),
        bodyLarge = bodyLarge.plex(), bodyMedium = bodyMedium.plex(), bodySmall = bodySmall.plex(),
        labelLarge = labelLarge.plex(), labelMedium = labelMedium.plex(), labelSmall = labelSmall.plex(),
    )
}

private val PlexTypography = Typography().inPlex()

/** Whether the screen is dark: the user's choice, or the system's. */
@Composable
fun isDark(look: Look): Boolean = when (look) {
    Look.System -> isSystemInDarkTheme()
    Look.Light -> false
    Look.Dark -> true
}

@Composable
fun ZajilTheme(look: Look = Look.System, style: AppStyle = AppStyle.Violet, content: @Composable () -> Unit) {
    val base = if (isDark(look)) Dark else Light
    val c = styled(base, style)
    // Material's own parts (switches, menus, the text field) in the same colours.
    val scheme = if (c.dark) {
        darkColorScheme(
            primary = c.accent, onPrimary = c.accentInk, primaryContainer = c.sel, onPrimaryContainer = c.ink,
            secondary = c.accent, background = c.bg, onBackground = c.ink, surface = c.surface, onSurface = c.ink,
            surfaceVariant = c.sunken, onSurfaceVariant = c.muted, surfaceContainer = c.surface,
            surfaceContainerHigh = c.surface, surfaceContainerLow = c.surface, outline = c.outline,
            outlineVariant = c.line, error = c.red,
        )
    } else {
        lightColorScheme(
            primary = c.accent, onPrimary = c.accentInk, primaryContainer = c.sel, onPrimaryContainer = c.ink,
            secondary = c.accent, background = c.bg, onBackground = c.ink, surface = c.surface, onSurface = c.ink,
            surfaceVariant = c.sunken, onSurfaceVariant = c.muted, surfaceContainer = c.surface,
            surfaceContainerHigh = c.surface, surfaceContainerLow = c.surface, outline = c.outline,
            outlineVariant = c.line, error = c.red,
        )
    }
    CompositionLocalProvider(LocalZajilColors provides c) {
        MaterialTheme(colorScheme = scheme, typography = PlexTypography, content = content)
    }
}

/** The 1.4 styles: the same layout and words, another palette (cartoon: bolder lines and accent). */
private fun styled(c: ZajilColors, style: AppStyle): ZajilColors = when (style) {
    AppStyle.Violet -> c
    AppStyle.Beige -> if (c.dark) c.copy(
        bg = Color(0xFF1B1712), bgBottom = Color(0xFF14100C), surface = Color(0xFF2A231B),
        sunken = Color(0xFF382E22), line = Color(0xFF4A3D2C), accent = Color(0xFFD98E4A),
        link = Color(0xFFF0B27A), quietLink = Color(0xFFF0B27A), sel = Color(0xFF4A3418),
        picked = Color(0xFF4A3418), heroInner = Color(0xFFB96F2E), heroOuter = Color(0xFF5C3D1C),
    ) else c.copy(
        bg = Color(0xFFFBF3E4), bgBottom = Color(0xFFF6E8CF), surface = Color(0xFFFFFDF8),
        sunken = Color(0xFFF3E7D3), softInk = Color(0xFF5C4632), ink = Color(0xFF2B2016),
        muted = Color(0xFF7A6752), faint = Color(0xFFA08B72), line = Color(0xFFEAD9BC),
        lineSoft = Color(0xFFF4E9D2), outline = Color(0xFFDCC49C), accent = Color(0xFFC96A1B),
        link = Color(0xFFB85E14), quietLink = Color(0xFF9A6A3A), sel = Color(0xFFFBE3C2),
        picked = Color(0xFFFBE3C2), heroInner = Color(0xFFE39A4E), heroOuter = Color(0xFFF6D9AE),
        heroKnob = Color(0xFF8A4A10), heroSub = Color(0xFFFFEFD8), track = Color(0xFFEAD9BC),
    )
    AppStyle.Glass -> if (c.dark) c.copy(
        bg = Color(0xFF0D1620), bgBottom = Color(0xFF0A1119), surface = Color(0xFF1B2A38),
        sunken = Color(0xFF24384A), line = Color(0xFF35506A), accent = Color(0xFF3FA9D9),
        link = Color(0xFF8FD3F2), quietLink = Color(0xFF8FD3F2), sel = Color(0xFF1E3E55),
        picked = Color(0xFF1E3E55), heroInner = Color(0xFF2E86B8), heroOuter = Color(0xFF17405C),
    ) else c.copy(
        bg = Color(0xFFEAF4F8), bgBottom = Color(0xFFDCEEF5), surface = Color(0xF2FFFFFF),
        sunken = Color(0xFFDDEBF2), softInk = Color(0xFF2E4A5C), ink = Color(0xFF12242F),
        muted = Color(0xFF54707F), faint = Color(0xFF7E99A8), line = Color(0xFFC4DCE8),
        lineSoft = Color(0xFFDCEBF2), outline = Color(0xFFA8C8D9), accent = Color(0xFF0E7FB8),
        link = Color(0xFF0B6FA3), quietLink = Color(0xFF3E7E9E), sel = Color(0xFFD6EDF8),
        picked = Color(0xFFD6EDF8), heroInner = Color(0xFF4FB3E0), heroOuter = Color(0xFFBEE6F5),
        heroKnob = Color(0xFF075A85), heroSub = Color(0xFFE2F4FC), track = Color(0xFFC4DCE8),
    )
    AppStyle.Cartoon -> if (c.dark) c.copy(
        bg = Color(0xFF171233), bgBottom = Color(0xFF120D29), surface = Color(0xFF251D4D),
        sunken = Color(0xFF33286B), line = Color(0xFF8F7BFF), lineSoft = Color(0xFF4A3B8F),
        outline = Color(0xFFB3A3FF), accent = Color(0xFFFF7A59), sel = Color(0xFF4A2A6B),
        picked = Color(0xFF4A2A6B), heroInner = Color(0xFFFF9A3D), heroOuter = Color(0xFF7A3B8F),
    ) else c.copy(
        bg = Color(0xFFFFF6E8), bgBottom = Color(0xFFFFEBC9), surface = Color(0xFFFFFFFF),
        sunken = Color(0xFFFFEFD2), softInk = Color(0xFF3B2A5C), ink = Color(0xFF241543),
        muted = Color(0xFF6B5A8F), line = Color(0xFF3B2A5C), lineSoft = Color(0xFFE8DCC8),
        outline = Color(0xFF3B2A5C), accent = Color(0xFFF2542D), link = Color(0xFFD63D1A),
        quietLink = Color(0xFF7B4BD6), sel = Color(0xFFFFE3B3), picked = Color(0xFFFFE3B3),
        heroInner = Color(0xFFFF9A3D), heroOuter = Color(0xFFFFD166), heroKnob = Color(0xFFB83A12),
        heroSub = Color(0xFFFFF1DC), track = Color(0xFFE8DCC8),
    )
}
