package app.track.app.ui

import kotlin.test.Test
import kotlin.test.assertTrue

class ThemeContrastTest {

    private enum class SurfaceKind { BACKGROUND, SURFACE, SURFACE_VARIANT, CARD }

    private data class LegacyException(
        val theme: AppThemePalette,
        val token: String,
        val surface: SurfaceKind,
    )

    // Plain themes keep their pre-0.4.5 colours by decision; these pairs predate the card work.
    private val legacyPlainThemeExceptions = setOf(
        LegacyException(AppThemePalette.ONE_DARK, "TextSecondary", SurfaceKind.BACKGROUND),
        LegacyException(AppThemePalette.ONE_DARK, "TextSecondary", SurfaceKind.SURFACE),
        LegacyException(AppThemePalette.ONE_DARK, "TextSecondary", SurfaceKind.SURFACE_VARIANT),
        LegacyException(AppThemePalette.ONE_DARK, "TextSecondary", SurfaceKind.CARD),
        LegacyException(AppThemePalette.ONE_DARK, "ErrorRed", SurfaceKind.SURFACE),
        LegacyException(AppThemePalette.ONE_DARK, "ErrorRed", SurfaceKind.SURFACE_VARIANT),
        LegacyException(AppThemePalette.NORD, "ErrorRed", SurfaceKind.BACKGROUND),
        LegacyException(AppThemePalette.NORD, "ErrorRed", SurfaceKind.SURFACE),
        LegacyException(AppThemePalette.NORD, "ErrorRed", SurfaceKind.SURFACE_VARIANT),
        LegacyException(AppThemePalette.NORD, "ErrorRed", SurfaceKind.CARD),
        LegacyException(AppThemePalette.NORD, "IncomeGreen", SurfaceKind.SURFACE_VARIANT),
    )

    private fun surfaceColor(palette: TrackPalette, kind: SurfaceKind) = when (kind) {
        SurfaceKind.BACKGROUND -> palette.Background
        SurfaceKind.SURFACE -> palette.Surface
        SurfaceKind.SURFACE_VARIANT -> palette.SurfaceVariant
        SurfaceKind.CARD -> palette.CardBackground
    }

    @Test
    fun textTokensClearWcagAaOnEverySurfaceForAllThemes() {
        for (theme in AppThemePalette.entries) {
            val palette = resolvePalette(theme, AppAccent.THEME)
            val tokens = mapOf(
                "TextPrimary" to palette.TextPrimary,
                "TextSecondary" to palette.TextSecondary,
                "IncomeGreen" to palette.IncomeGreen,
                "WarningAmber" to palette.WarningAmber,
                "ErrorRed" to palette.ErrorRed,
            )
            val pageSurfaces = listOf(SurfaceKind.BACKGROUND, SurfaceKind.SURFACE, SurfaceKind.SURFACE_VARIANT)
            for ((tokenName, color) in tokens) {
                for (surface in pageSurfaces) {
                    val exception = LegacyException(theme, tokenName, surface)
                    if (exception in legacyPlainThemeExceptions) continue
                    val ratio = contrastRatio(color, surfaceColor(palette, surface))
                    assertTrue(
                        ratio >= 4.5f,
                        "$theme $tokenName on $surface is %.2f:1".format(ratio),
                    )
                }
            }
            val cardTokens = mapOf(
                "CardTextPrimary" to palette.CardTextPrimary,
                "CardTextSecondary" to palette.CardTextSecondary,
                "CardIncome" to palette.CardIncome,
                "CardWarning" to palette.CardWarning,
            )
            for ((tokenName, color) in cardTokens) {
                val baseToken = when (tokenName) {
                    "CardTextPrimary" -> "TextPrimary"
                    "CardTextSecondary" -> "TextSecondary"
                    "CardIncome" -> "IncomeGreen"
                    "CardWarning" -> "WarningAmber"
                    else -> tokenName
                }
                val exception = LegacyException(theme, baseToken, SurfaceKind.CARD)
                if (theme.group != ThemeGroup.MONEY_PAPER && exception in legacyPlainThemeExceptions) continue
                val ratio = contrastRatio(color, palette.CardBackground)
                assertTrue(
                    ratio >= 4.5f,
                    "$theme $tokenName on card is %.2f:1".format(ratio),
                )
            }
        }
    }

    @Test
    fun legacyExceptionsOnlyApplyToPlainThemes() {
        for (exception in legacyPlainThemeExceptions) {
            val group = exception.theme.group
            assertTrue(group != ThemeGroup.MONEY_PAPER, "$exception should not touch money paper themes")
        }
    }

    @Test
    fun moneyPaperCardTokensAndChipsClearWcagAa() {
        for (theme in AppThemePalette.entries.filter { it.group == ThemeGroup.MONEY_PAPER }) {
            for (accent in AppAccent.entries) {
                val palette = resolvePalette(theme, accent)
                val pairs = listOf(
                    "CardTextPrimary on card" to (palette.CardTextPrimary to palette.CardBackground),
                    "CardTextSecondary on card" to (palette.CardTextSecondary to palette.CardBackground),
                    "CardIncome on card" to (palette.CardIncome to palette.CardBackground),
                    "CardTextPrimary on chip" to (palette.CardTextPrimary to palette.CardChipBackground),
                    "CardTextSecondary on chip" to (palette.CardTextSecondary to palette.CardChipBackground),
                    "CardTextPrimary on accent soft" to (palette.CardTextPrimary to palette.CardAccentSoft),
                    "TextPrimary on accent soft" to (palette.TextPrimary to palette.AccentSoft),
                )
                for ((label, pair) in pairs) {
                    val ratio = contrastRatio(pair.first, pair.second)
                    assertTrue(
                        ratio >= 4.5f,
                        "$theme/$accent $label is %.2f:1".format(ratio),
                    )
                }
            }
        }
    }

    @Test
    fun everyAccentClearsWcagAaOnEveryTheme() {
        for (theme in AppThemePalette.entries) {
            for (accent in AppAccent.entries) {
                val resolved = resolvePalette(theme, accent)
                val surfaces = buildList {
                    add("Background" to resolved.Background)
                    add("Surface" to resolved.Surface)
                    add("SurfaceVariant" to resolved.SurfaceVariant)
                    add("Card" to resolved.CardBackground)
                    if (resolved.isLight) add("AccentSoft" to resolved.AccentSoft)
                }
                for ((surfaceName, surface) in surfaces) {
                    val ratio = contrastRatio(resolved.Accent, surface)
                    assertTrue(
                        ratio >= 4.5f,
                        "$theme/$accent accent on $surfaceName is %.2f:1".format(ratio),
                    )
                }
                val onAccent = contrastRatio(resolved.OnAccent, resolved.Accent)
                assertTrue(
                    onAccent >= 4.5f,
                    "$theme/$accent on-accent ink is %.2f:1".format(onAccent),
                )
            }
        }
    }

    @Test
    fun accentSoftMixesWithSurfaceAndCardSoftMixesWithCard() {
        for (theme in AppThemePalette.entries) {
            for (accent in AppAccent.entries) {
                val resolved = resolvePalette(theme, accent)
                assertTrue(
                    contrastRatio(resolved.TextPrimary, resolved.AccentSoft) >= 4.5f ||
                        theme.group == ThemeGroup.PLAIN_DARK,
                    "$theme/$accent primary text on accent soft",
                )
                assertTrue(resolved.AccentSoft != resolved.Accent)
                assertTrue(resolved.CardAccentSoft != resolved.CardAccent)
            }
        }
    }
}
