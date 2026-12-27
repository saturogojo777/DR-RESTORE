package com.drrestore.app.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * Brand palette, taken from the three design concepts: warm paper in light, charcoal in dark, one
 * indigo primary, and status colours that are only ever used for status.
 *
 * The extra colours Material's scheme does not have — the hero gradient, the evidence chip tints —
 * live in [DrPalette] so a screen asks for "the hero gradient" instead of inventing a fourth blue.
 */
private val Ink = Color(0xFF101418)
private val Paper = Color(0xFFF7F5F2)
private val White = Color(0xFFFFFFFF)
private val Sand = Color(0xFFEFEDE8)
private val Hairline = Color(0xFFE2DED6)
private val Muted = Color(0xFF5F6B76)
private val Indigo = Color(0xFF4B4BE0)
private val IndigoDeep = Color(0xFF2B2B8F)
private val Teal = Color(0xFF0E7C66)
private val TealDeep = Color(0xFF0A5B4C)
private val Mint = Color(0xFFBFE9DC)
private val MintInk = Color(0xFF0B5A47)
private val Amber = Color(0xFFF2B441)
private val AmberInk = Color(0xFF7A4E06)
private val Lime = Color(0xFFB6E55A)
private val LimeDeep = Color(0xFF3F5A0A)
private val Danger = Color(0xFFB3261E)

private val Charcoal = Color(0xFF0E1116)
private val CharcoalRaised = Color(0xFF171C23)
private val CharcoalInset = Color(0xFF1F252E)
private val CharcoalHairline = Color(0xFF2A323C)
private val Chalk = Color(0xFFF2EEE8)
private val ChalkMuted = Color(0xFF98A2B3)
private val AmberBright = Color(0xFFF2B441)
private val LimeBright = Color(0xFFB6E55A)

@Immutable
data class DrPalette(
    val canvas: Color,
    val surface: Color,
    val inset: Color,
    val hairline: Color,
    val muted: Color,
    val heroStart: Color,
    val heroEnd: Color,
    val onHero: Color,
    val mint: Color,
    val onMint: Color,
    val amber: Color,
    val onAmber: Color,
    val lime: Color,
    val onLime: Color,
    val danger: Color,
    val isDark: Boolean,
)

val LightPalette = DrPalette(
    canvas = Paper,
    surface = White,
    inset = Sand,
    hairline = Hairline,
    muted = Muted,
    heroStart = Teal,
    heroEnd = IndigoDeep,
    onHero = White,
    mint = Mint,
    onMint = MintInk,
    amber = Amber,
    onAmber = AmberInk,
    lime = Lime,
    onLime = LimeDeep,
    danger = Danger,
    isDark = false,
)

val DarkPalette = DrPalette(
    canvas = Charcoal,
    surface = CharcoalRaised,
    inset = CharcoalInset,
    hairline = CharcoalHairline,
    muted = ChalkMuted,
    heroStart = Color(0xFF1B2A3A),
    heroEnd = Color(0xFF3A2B12),
    onHero = Chalk,
    mint = Color(0xFF17453A),
    onMint = Color(0xFF9FE3CB),
    amber = AmberBright,
    onAmber = Color(0xFF241703),
    lime = Color(0xFF2C3D12),
    onLime = LimeBright,
    danger = Color(0xFFFF8A80),
    isDark = true,
)

val LightColors = androidx.compose.material3.lightColorScheme(
    primary = Indigo,
    onPrimary = White,
    primaryContainer = Color(0xFFE3E2FF),
    onPrimaryContainer = IndigoDeep,
    secondary = Teal,
    onSecondary = White,
    secondaryContainer = Mint,
    onSecondaryContainer = MintInk,
    tertiary = Amber,
    onTertiary = AmberInk,
    background = Paper,
    onBackground = Ink,
    surface = White,
    onSurface = Ink,
    surfaceVariant = Sand,
    onSurfaceVariant = Muted,
    outline = Hairline,
    error = Danger,
    onError = White,
)

val DarkColors = androidx.compose.material3.darkColorScheme(
    primary = Color(0xFF9C9CFF),
    onPrimary = Color(0xFF14143F),
    primaryContainer = Color(0xFF2A2A66),
    onPrimaryContainer = Color(0xFFE1E0FF),
    secondary = AmberBright,
    onSecondary = Color(0xFF241703),
    secondaryContainer = Color(0xFF3A2B12),
    onSecondaryContainer = AmberBright,
    tertiary = LimeBright,
    onTertiary = Color(0xFF1B2408),
    background = Charcoal,
    onBackground = Chalk,
    surface = CharcoalRaised,
    onSurface = Chalk,
    surfaceVariant = CharcoalInset,
    onSurfaceVariant = ChalkMuted,
    outline = CharcoalHairline,
    error = Color(0xFFFF8A80),
    onError = Color(0xFF3A0906),
)

val LocalDrPalette = staticCompositionLocalOf { LightPalette }

/** Monospace face for hashes, jids, timestamps and anything a user might compare by eye. */
val MonoFamily = androidx.compose.ui.text.font.FontFamily.Monospace
