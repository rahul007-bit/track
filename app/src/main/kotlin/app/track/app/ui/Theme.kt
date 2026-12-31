package app.track.app.ui

import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import kotlin.math.pow

enum class ThemeGroup(val heading: String) {
    MONEY_PAPER("Money paper"),
    PLAIN_LIGHT("Plain light"),
    PLAIN_DARK("Plain dark"),
}

enum class AppThemePalette(val label: String, val group: ThemeGroup) {
    BAHI_KHATA("Bahi khata", ThemeGroup.MONEY_PAPER),
    BANKNOTE("Banknote", ThemeGroup.MONEY_PAPER),
    LEDGER_PAGE("Ledger page", ThemeGroup.MONEY_PAPER),
    WARM_PAPER("Warm paper", ThemeGroup.PLAIN_LIGHT),
    FRESH_MINT("Fresh mint", ThemeGroup.PLAIN_LIGHT),
    PLAYFUL_POP("Playful pop", ThemeGroup.PLAIN_LIGHT),
    GITHUB_DARK("Graphite", ThemeGroup.PLAIN_DARK),
    SKY_DARK("Sky", ThemeGroup.PLAIN_DARK),
    ONE_DARK("Slate", ThemeGroup.PLAIN_DARK),
    NORD("Nord", ThemeGroup.PLAIN_DARK);

    companion object {
        private const val LEGACY_COZY_DARK = "COZY_DARK"

        fun fromStored(raw: String?): AppThemePalette? = when (raw) {
            null -> null
            LEGACY_COZY_DARK -> BAHI_KHATA
            else -> entries.firstOrNull { it.name == raw }
        }
    }
}

enum class AppAccent(val label: String, internal val rawColor: Color?) {
    THEME("Theme colour", null),
    PEN_BLUE("Pen blue", Color(0xFF2B49C4)),
    COPPER_10("₹10 copper", Color(0xFFE0A070)),
    CITRON_20("₹20 citron", Color(0xFFD3E34F)),
    SKY_50("₹50 sky", Color(0xFF58C7F3)),
    LAVENDER_100("₹100 lavender", Color(0xFFBBAAF2)),
    MARIGOLD_200("₹200 marigold", Color(0xFFFFB636)),
    STONE_500("₹500 stone", Color(0xFFC9CBC4)),
    MAGENTA_2000("₹2000 magenta", Color(0xFFF277B6));

    companion object {
        private val legacyNames = mapOf(
            "NEUTRAL" to THEME,
            "GREEN" to CITRON_20,
            "AMBER" to MARIGOLD_200,
            "VIOLET" to LAVENDER_100,
            "ROSE" to MAGENTA_2000,
        )

        fun fromStored(raw: String?): AppAccent =
            entries.firstOrNull { it.name == raw } ?: legacyNames[raw] ?: THEME
    }
}

enum class CardArtStyle {
    NONE,
    CLOTH,
    ENGRAVED,
    RULED,
}

@Immutable
data class TrackPalette(
    val Background: Color,
    val Surface: Color,
    val SurfaceVariant: Color,
    val Divider: Color,
    val Accent: Color,
    val AccentSoft: Color,
    val OnAccent: Color,
    val TextPrimary: Color,
    val TextSecondary: Color,
    val IncomeGreen: Color,
    val WarningAmber: Color,
    val ErrorRed: Color,
    val isLight: Boolean = false,
    val CardBackground: Color = Surface,
    val CardBorder: Color = Divider,
    val CardTextPrimary: Color = TextPrimary,
    val CardTextSecondary: Color = TextSecondary,
    val CardIncome: Color = IncomeGreen,
    val CardAccent: Color = Accent,
    val CardAccentSoft: Color = AccentSoft,
    val CardChipBackground: Color = SurfaceVariant,
    val CardChipBorder: Color = Divider,
    val CardWarning: Color = WarningAmber,
    val CardArt: CardArtStyle = CardArtStyle.NONE,
)

fun accentPreviewColor(theme: AppThemePalette, accent: AppAccent): Color =
    resolvePalette(theme, accent).Accent

/** First launch has no saved palette, so it follows the system: Bahi khata at night, Warm paper by day. */
fun defaultPaletteFor(isNightMode: Boolean): AppThemePalette =
    if (isNightMode) AppThemePalette.BAHI_KHATA else AppThemePalette.WARM_PAPER

fun paletteForStored(raw: String?, isNightMode: Boolean): AppThemePalette =
    AppThemePalette.fromStored(raw) ?: defaultPaletteFor(isNightMode)

fun accentForStored(raw: String?): AppAccent = AppAccent.fromStored(raw)

/** Raw palettes before accent derivation; plain themes keep their colours and have no card art. */
private fun rawPaletteFor(theme: AppThemePalette): TrackPalette = when (theme) {
    AppThemePalette.BAHI_KHATA -> TrackPalette(
        Background = Color(0xFF111112),
        Surface = Color(0xFF1A1A1C),
        SurfaceVariant = Color(0xFF262629),
        Divider = Color(0xFF313135),
        Accent = Color(0xFFFFB636),
        AccentSoft = Color(0xFF3C311F),
        OnAccent = Color(0xFF1A1206),
        TextPrimary = Color(0xFFF4F1EA),
        TextSecondary = Color(0xFFA9A6A0),
        IncomeGreen = Color(0xFF7BD39B),
        WarningAmber = Color(0xFFF2C14E),
        ErrorRed = Color(0xFFFF8A7A),
        CardBackground = Color(0xFF7A1A24),
        CardBorder = Color(0xFF93313A),
        CardTextPrimary = Color(0xFFFFF4E2),
        CardTextSecondary = Color(0xFFEBC3B4),
        CardIncome = Color(0xFFA3E6BE),
        CardChipBackground = Color(0xFF8A2A32),
        CardChipBorder = Color(0xFFA2404A),
        CardWarning = Color(0xFFF2C14E),
        CardArt = CardArtStyle.CLOTH,
    )

    AppThemePalette.BANKNOTE -> TrackPalette(
        Background = Color(0xFF0C1110),
        Surface = Color(0xFF141B19),
        SurfaceVariant = Color(0xFF1F2826),
        Divider = Color(0xFF29332F),
        Accent = Color(0xFFFFB636),
        AccentSoft = Color(0xFF252E25),
        OnAccent = Color(0xFF1A1206),
        TextPrimary = Color(0xFFEEF3EF),
        TextSecondary = Color(0xFF9FAEA8),
        IncomeGreen = Color(0xFF74D9A2),
        WarningAmber = Color(0xFFF2C14E),
        ErrorRed = Color(0xFFFF8A7A),
        CardBackground = Color(0xFF12302A),
        CardBorder = Color(0xFF23493F),
        CardTextPrimary = Color(0xFFF3F7EF),
        CardTextSecondary = Color(0xFFA9C4B9),
        CardIncome = Color(0xFF74D9A2),
        CardChipBackground = Color(0xFF1C4036),
        CardChipBorder = Color(0xFF2E5A4E),
        CardWarning = Color(0xFFF2C14E),
        CardArt = CardArtStyle.ENGRAVED,
    )

    AppThemePalette.LEDGER_PAGE -> TrackPalette(
        Background = Color(0xFFF2F4EE),
        Surface = Color(0xFFFFFFFF),
        SurfaceVariant = Color(0xFFE8ECE2),
        Divider = Color(0xFF182248).copy(alpha = 0.11f),
        Accent = Color(0xFF2B49C4),
        AccentSoft = Color(0xFFE4E8F5),
        OnAccent = Color(0xFFFFFFFF),
        TextPrimary = Color(0xFF182248),
        TextSecondary = Color(0xFF535A72),
        IncomeGreen = Color(0xFF17683F),
        WarningAmber = Color(0xFF855000),
        ErrorRed = Color(0xFFB3261E),
        isLight = true,
        CardBackground = Color(0xFFFCFDF6),
        CardBorder = Color(0xFF182248).copy(alpha = 0.14f),
        CardTextPrimary = Color(0xFF182248),
        CardTextSecondary = Color(0xFF535A72),
        CardIncome = Color(0xFF17683F),
        CardChipBackground = Color(0xFFECEEE8),
        CardChipBorder = Color(0xFF182248).copy(alpha = 0.14f),
        CardWarning = Color(0xFF855000),
        CardArt = CardArtStyle.RULED,
    )

    AppThemePalette.WARM_PAPER -> TrackPalette(
        Background = Color(0xFFF7F6F3),
        Surface = Color(0xFFFFFFFF),
        SurfaceVariant = Color(0xFFF0EFEC),
        Divider = Color(0xFF1C1A17).copy(alpha = 0.08f),
        Accent = Color(0xFFB4411C),
        AccentSoft = Color(0xFFFBEDE7),
        OnAccent = Color(0xFFFFFFFF),
        TextPrimary = Color(0xFF1C1A17),
        TextSecondary = Color(0xFF5F5B55),
        IncomeGreen = Color(0xFF1F7A46),
        WarningAmber = Color(0xFF965A00),
        ErrorRed = Color(0xFFB3261E),
        isLight = true,
    )

    AppThemePalette.FRESH_MINT -> TrackPalette(
        Background = Color(0xFFF5F8F6),
        Surface = Color(0xFFFFFFFF),
        SurfaceVariant = Color(0xFFEDF2EF),
        Divider = Color(0xFF14201B).copy(alpha = 0.08f),
        Accent = Color(0xFF0B7A55),
        AccentSoft = Color(0xFFE4F4EE),
        OnAccent = Color(0xFFFFFFFF),
        TextPrimary = Color(0xFF14201B),
        TextSecondary = Color(0xFF55615C),
        IncomeGreen = Color(0xFF0B7A55),
        WarningAmber = Color(0xFF965A00),
        ErrorRed = Color(0xFFB3261E),
        isLight = true,
    )

    AppThemePalette.PLAYFUL_POP -> TrackPalette(
        Background = Color(0xFFFAF8F5),
        Surface = Color(0xFFFFFFFF),
        SurfaceVariant = Color(0xFFF3F0F4),
        Divider = Color(0xFF211A26).copy(alpha = 0.08f),
        Accent = Color(0xFFBE185D),
        AccentSoft = Color(0xFFFCE8F0),
        OnAccent = Color(0xFFFFFFFF),
        TextPrimary = Color(0xFF211A26),
        TextSecondary = Color(0xFF5E5766),
        IncomeGreen = Color(0xFF0B7A55),
        WarningAmber = Color(0xFF965A00),
        ErrorRed = Color(0xFFB3261E),
        isLight = true,
    )

    AppThemePalette.GITHUB_DARK -> TrackPalette(
        Background = Color(0xFF0D1117),
        Surface = Color(0xFF161B22),
        SurfaceVariant = Color(0xFF21262D),
        Divider = Color(0xFF30363D),
        Accent = Color(0xFF58A6FF),
        AccentSoft = Color(0xFF1B2C42),
        OnAccent = Color(0xFF0D1117),
        TextPrimary = Color(0xFFF0F6FC),
        TextSecondary = Color(0xFF8B949E),
        IncomeGreen = Color(0xFF3FB950),
        WarningAmber = Color(0xFFD29922),
        ErrorRed = Color(0xFFF85149),
    )

    AppThemePalette.SKY_DARK -> TrackPalette(
        Background = Color(0xFF0D0F12),
        Surface = Color(0xFF16191F),
        SurfaceVariant = Color(0xFF20242C),
        Divider = Color(0xFF282D37),
        Accent = Color(0xFF38BDF8),
        AccentSoft = Color(0xFF132634),
        OnAccent = Color(0xFF06131C),
        TextPrimary = Color(0xFFF3F4F6),
        TextSecondary = Color(0xFF9CA3AF),
        IncomeGreen = Color(0xFF34D399),
        WarningAmber = Color(0xFFFBBF24),
        ErrorRed = Color(0xFFF87171),
    )

    AppThemePalette.ONE_DARK -> TrackPalette(
        Background = Color(0xFF21252B),
        Surface = Color(0xFF282C34),
        SurfaceVariant = Color(0xFF2C313C),
        Divider = Color(0xFF3E4451),
        Accent = Color(0xFF61AFEF),
        AccentSoft = Color(0xFF263B52),
        OnAccent = Color(0xFF1B1F27),
        TextPrimary = Color(0xFFABB2BF),
        TextSecondary = Color(0xFF7F848E),
        IncomeGreen = Color(0xFF98C379),
        WarningAmber = Color(0xFFE5C07B),
        ErrorRed = Color(0xFFE06C75),
    )

    AppThemePalette.NORD -> TrackPalette(
        Background = Color(0xFF2E3440),
        Surface = Color(0xFF3B4252),
        SurfaceVariant = Color(0xFF434C5E),
        Divider = Color(0xFF4C566A),
        Accent = Color(0xFF88C0D0),
        AccentSoft = Color(0xFF2E4452),
        OnAccent = Color(0xFF242933),
        TextPrimary = Color(0xFFECEFF4),
        TextSecondary = Color(0xFFD8DEE9),
        IncomeGreen = Color(0xFFA3BE8C),
        WarningAmber = Color(0xFFEBCB8B),
        ErrorRed = Color(0xFFBF616A),
    )
}

private const val SmallTextContrast = 4.5f
private const val AccentMixStep = 0.04f
private const val LightSoftMix = 0.16f
private const val DarkSoftMix = 0.18f

private fun linearChannel(value: Float): Float =
    if (value <= 0.03928f) value / 12.92f else ((value + 0.055f) / 1.055f).pow(2.4f)

private fun relativeLuminance(color: Color): Float =
    0.2126f * linearChannel(color.red) +
        0.7152f * linearChannel(color.green) +
        0.0722f * linearChannel(color.blue)

internal fun contrastRatio(foreground: Color, background: Color): Float {
    val first = relativeLuminance(foreground)
    val second = relativeLuminance(background)
    return (maxOf(first, second) + 0.05f) / (minOf(first, second) + 0.05f)
}

/** The darkest surface accent text sits on: light themes darken until it passes, dark themes lighten against SV and the card. */
private fun legibleAccent(base: TrackPalette, raw: Color): Color {
    if (base.isLight) {
        val darkest = listOf(base.Background, base.Surface, base.SurfaceVariant, base.CardBackground)
            .minBy { relativeLuminance(it) }
        fun passes(color: Color): Boolean =
            contrastRatio(color, darkest) >= SmallTextContrast &&
                contrastRatio(color, lerp(base.Surface, color, LightSoftMix)) >= SmallTextContrast
        for (step in 0..25) {
            val candidate = if (step == 0) raw else lerp(raw, Color.Black, AccentMixStep * step)
            if (passes(candidate)) return candidate
        }
        return Color.Black
    }
    val variant = base.SurfaceVariant
    val card = base.CardBackground
    fun passes(color: Color): Boolean =
        contrastRatio(color, variant) >= SmallTextContrast && contrastRatio(color, card) >= SmallTextContrast
    for (step in 0..25) {
        val candidate = if (step == 0) raw else lerp(raw, Color.White, AccentMixStep * step)
        if (passes(candidate)) return candidate
    }
    return Color.White
}

/** Picks the ink drawn on the accent fill (switch thumb, FAB icon, on-primary text): white or a near-black that passes. */
private fun onAccentFor(accent: Color): Color {
    if (contrastRatio(Color.White, accent) >= SmallTextContrast) return Color.White
    val nearBlack = lerp(accent, Color.Black, 0.88f)
    return if (contrastRatio(nearBlack, accent) >= SmallTextContrast) nearBlack else Color.Black
}

private fun applyAccent(base: TrackPalette, raw: Color): TrackPalette {
    val accent = legibleAccent(base, raw)
    val mix = if (base.isLight) LightSoftMix else DarkSoftMix
    return base.copy(
        Accent = accent,
        AccentSoft = lerp(base.Surface, accent, mix),
        OnAccent = onAccentFor(accent),
        CardAccent = accent,
        CardAccentSoft = lerp(base.CardBackground, accent, mix),
    )
}

/** Light themes: near-neutral paper, white surfaces, hairline borders, one dark accent that clears 4.5:1. */
fun paletteFor(theme: AppThemePalette): TrackPalette {
    val base = rawPaletteFor(theme)
    return applyAccent(base, base.Accent)
}

private val LocalTrackPalette = staticCompositionLocalOf { paletteFor(AppThemePalette.WARM_PAPER) }

val TrackColors: TrackPalette
    @Composable
    @ReadOnlyComposable
    get() = LocalTrackPalette.current

private val BaseTypography = Typography()

val TabularAmountStyle: TextStyle
    get() = BaseTypography.titleMedium.copy(fontFeatureSettings = "tnum")

/** Radii: cards 16, controls 10, chips 8; nested inner corners step down to 8. */
val CardShape = RoundedCornerShape(16.dp)
val ControlShape = RoundedCornerShape(10.dp)
val ChipShape = RoundedCornerShape(8.dp)

fun groupedItemShape(index: Int, count: Int): RoundedCornerShape {
    if (count <= 1) return CardShape
    return when (index) {
        0 -> RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp, bottomStart = 2.dp, bottomEnd = 2.dp)
        count - 1 -> RoundedCornerShape(topStart = 2.dp, topEnd = 2.dp, bottomStart = 16.dp, bottomEnd = 16.dp)
        else -> RoundedCornerShape(2.dp)
    }
}

/**
 * Resolves the user's palette + accent choice with one shared derivation: accents are darkened on
 * light themes or lightened on dark themes until they clear WCAG AA, the soft tint mixes with
 * Surface, and on-accent ink is white or near-black.
 */
fun resolvePalette(paletteType: AppThemePalette, accentType: AppAccent): TrackPalette {
    val base = rawPaletteFor(paletteType)
    val raw = accentType.rawColor ?: base.Accent
    return applyAccent(base, raw)
}

@Composable
fun TrackTheme(
    paletteType: AppThemePalette = AppThemePalette.WARM_PAPER,
    accentType: AppAccent = AppAccent.THEME,
    content: @Composable () -> Unit,
) {
    val palette = resolvePalette(paletteType, accentType)
    val colorScheme = if (palette.isLight) lightColorScheme(
        primary = palette.Accent,
        onPrimary = palette.OnAccent,
        primaryContainer = palette.AccentSoft,
        onPrimaryContainer = palette.TextPrimary,
        secondary = palette.Accent,
        onSecondary = palette.OnAccent,
        secondaryContainer = palette.SurfaceVariant,
        onSecondaryContainer = palette.TextPrimary,
        background = palette.Background,
        onBackground = palette.TextPrimary,
        surface = palette.Surface,
        onSurface = palette.TextPrimary,
        surfaceVariant = palette.SurfaceVariant,
        onSurfaceVariant = palette.TextSecondary,
        outline = palette.Divider,
        outlineVariant = palette.Divider,
        error = palette.ErrorRed,
    ) else darkColorScheme(
        primary = palette.Accent,
        onPrimary = palette.OnAccent,
        primaryContainer = palette.AccentSoft,
        onPrimaryContainer = palette.TextPrimary,
        secondary = palette.Accent,
        onSecondary = palette.OnAccent,
        secondaryContainer = palette.SurfaceVariant,
        onSecondaryContainer = palette.TextPrimary,
        background = palette.Background,
        onBackground = palette.TextPrimary,
        surface = palette.Surface,
        onSurface = palette.TextPrimary,
        surfaceVariant = palette.SurfaceVariant,
        onSurfaceVariant = palette.TextSecondary,
        outline = palette.Divider,
        outlineVariant = palette.Divider,
        error = palette.ErrorRed,
    )
    CompositionLocalProvider(LocalTrackPalette provides palette) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = BaseTypography,
            content = content,
        )
    }
}
