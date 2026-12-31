package app.track.app.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ThemeDefaultTest {

    @Test
    fun nightModeStartsInBahiKhata() {
        assertEquals(AppThemePalette.BAHI_KHATA, defaultPaletteFor(isNightMode = true))
    }

    @Test
    fun daytimeStartsInWarmPaper() {
        assertEquals(AppThemePalette.WARM_PAPER, defaultPaletteFor(isNightMode = false))
    }

    @Test
    fun newThemesLeadThePickerAndCozyDarkIsGone() {
        assertEquals(
            listOf(
                AppThemePalette.BAHI_KHATA,
                AppThemePalette.BANKNOTE,
                AppThemePalette.LEDGER_PAGE,
            ),
            AppThemePalette.entries.take(3),
        )
        assertTrue(AppThemePalette.entries.none { it.name == "COZY_DARK" })
        assertEquals(10, AppThemePalette.entries.size)
    }

    @Test
    fun themeGroupsAndRenamedLabels() {
        assertEquals("Money paper", ThemeGroup.MONEY_PAPER.heading)
        assertEquals("Plain light", ThemeGroup.PLAIN_LIGHT.heading)
        assertEquals("Plain dark", ThemeGroup.PLAIN_DARK.heading)
        assertEquals(
            listOf(AppThemePalette.BAHI_KHATA, AppThemePalette.BANKNOTE, AppThemePalette.LEDGER_PAGE),
            AppThemePalette.entries.filter { it.group == ThemeGroup.MONEY_PAPER },
        )
        assertEquals(
            listOf(AppThemePalette.WARM_PAPER, AppThemePalette.FRESH_MINT, AppThemePalette.PLAYFUL_POP),
            AppThemePalette.entries.filter { it.group == ThemeGroup.PLAIN_LIGHT },
        )
        assertEquals(
            listOf(
                AppThemePalette.GITHUB_DARK,
                AppThemePalette.SKY_DARK,
                AppThemePalette.ONE_DARK,
                AppThemePalette.NORD,
            ),
            AppThemePalette.entries.filter { it.group == ThemeGroup.PLAIN_DARK },
        )
        assertEquals("Graphite", AppThemePalette.GITHUB_DARK.label)
        assertEquals("Slate", AppThemePalette.ONE_DARK.label)
    }

    @Test
    fun cozyDarkAndUnknownThemeNamesMapSafely() {
        assertEquals(AppThemePalette.BAHI_KHATA, paletteForStored("COZY_DARK", isNightMode = false))
        assertEquals(AppThemePalette.BAHI_KHATA, paletteForStored("COZY_DARK", isNightMode = true))
        assertEquals(AppThemePalette.BAHI_KHATA, paletteForStored("NO_SUCH_THEME", isNightMode = true))
        assertEquals(AppThemePalette.WARM_PAPER, paletteForStored("NO_SUCH_THEME", isNightMode = false))
        assertEquals(AppThemePalette.WARM_PAPER, paletteForStored(null, isNightMode = false))
        for (theme in AppThemePalette.entries) {
            assertEquals(theme, paletteForStored(theme.name, isNightMode = false))
        }
        assertNull(AppThemePalette.fromStored("NO_SUCH_THEME"))
    }

    @Test
    fun savedAccentsMapToNotesAndUnknownsFallBack() {
        assertEquals(AppAccent.THEME, accentForStored("NEUTRAL"))
        assertEquals(AppAccent.CITRON_20, accentForStored("GREEN"))
        assertEquals(AppAccent.MARIGOLD_200, accentForStored("AMBER"))
        assertEquals(AppAccent.LAVENDER_100, accentForStored("VIOLET"))
        assertEquals(AppAccent.MAGENTA_2000, accentForStored("ROSE"))
        assertEquals(AppAccent.THEME, accentForStored("NO_SUCH_ACCENT"))
        assertEquals(AppAccent.THEME, accentForStored(null))
        for (accent in AppAccent.entries) {
            assertEquals(accent, accentForStored(accent.name))
        }
        assertEquals("Theme colour", AppAccent.THEME.label)
        assertEquals("₹200 marigold", AppAccent.MARIGOLD_200.label)
        assertEquals("₹2000 magenta", AppAccent.MAGENTA_2000.label)
        assertEquals(
            listOf(
                AppAccent.THEME,
                AppAccent.PEN_BLUE,
                AppAccent.COPPER_10,
                AppAccent.CITRON_20,
                AppAccent.SKY_50,
                AppAccent.LAVENDER_100,
                AppAccent.MARIGOLD_200,
                AppAccent.STONE_500,
                AppAccent.MAGENTA_2000,
            ),
            AppAccent.entries,
        )
    }

    @Test
    fun themeColourUsesEachThemesOwnAccent() {
        assertEquals(
            resolvePalette(AppThemePalette.BAHI_KHATA, AppAccent.MARIGOLD_200).Accent,
            resolvePalette(AppThemePalette.BAHI_KHATA, AppAccent.THEME).Accent,
        )
        assertEquals(
            resolvePalette(AppThemePalette.BANKNOTE, AppAccent.MARIGOLD_200).Accent,
            resolvePalette(AppThemePalette.BANKNOTE, AppAccent.THEME).Accent,
        )
        assertEquals(
            resolvePalette(AppThemePalette.LEDGER_PAGE, AppAccent.PEN_BLUE).Accent,
            resolvePalette(AppThemePalette.LEDGER_PAGE, AppAccent.THEME).Accent,
        )
        val githubTheme = resolvePalette(AppThemePalette.GITHUB_DARK, AppAccent.THEME)
        assertFalse(githubTheme.Accent == androidx.compose.ui.graphics.Color(0xFFE6EDF3))
        assertTrue(contrastRatio(githubTheme.Accent, githubTheme.Background) >= 4.5f)
    }

    @Test
    fun moneyPaperThemesCarryCardArtAndPlainThemesDoNot() {
        assertEquals(CardArtStyle.CLOTH, paletteFor(AppThemePalette.BAHI_KHATA).CardArt)
        assertEquals(CardArtStyle.ENGRAVED, paletteFor(AppThemePalette.BANKNOTE).CardArt)
        assertEquals(CardArtStyle.RULED, paletteFor(AppThemePalette.LEDGER_PAGE).CardArt)
        for (theme in AppThemePalette.entries.filter { it.group != ThemeGroup.MONEY_PAPER }) {
            val palette = resolvePalette(theme, AppAccent.THEME)
            assertEquals(CardArtStyle.NONE, palette.CardArt, "$theme")
            assertEquals(palette.Surface, palette.CardBackground, "$theme")
            assertEquals(palette.Divider, palette.CardBorder, "$theme")
            assertEquals(palette.TextPrimary, palette.CardTextPrimary, "$theme")
            assertEquals(palette.TextSecondary, palette.CardTextSecondary, "$theme")
            assertEquals(palette.IncomeGreen, palette.CardIncome, "$theme")
            assertEquals(palette.SurfaceVariant, palette.CardChipBackground, "$theme")
        }
        assertTrue(paletteFor(AppThemePalette.BAHI_KHATA).CardBackground != paletteFor(AppThemePalette.BAHI_KHATA).Surface)
        assertNotNull(paletteFor(AppThemePalette.LEDGER_PAGE).CardBackground)
    }

    @Test
    fun plainLightAndDarkThemesKeepTheirOriginalSurfacesAndText() {
        val warm = paletteFor(AppThemePalette.WARM_PAPER)
        assertEquals(androidx.compose.ui.graphics.Color(0xFFF7F6F3), warm.Background)
        assertEquals(androidx.compose.ui.graphics.Color(0xFFFFFFFF), warm.Surface)
        assertEquals(androidx.compose.ui.graphics.Color(0xFFF0EFEC), warm.SurfaceVariant)
        assertEquals(androidx.compose.ui.graphics.Color(0xFF1C1A17), warm.TextPrimary)
        assertEquals(androidx.compose.ui.graphics.Color(0xFF5F5B55), warm.TextSecondary)
        assertTrue(warm.isLight)

        val github = paletteFor(AppThemePalette.GITHUB_DARK)
        assertEquals(androidx.compose.ui.graphics.Color(0xFF0D1117), github.Background)
        assertEquals(androidx.compose.ui.graphics.Color(0xFF161B22), github.Surface)
        assertEquals(androidx.compose.ui.graphics.Color(0xFF21262D), github.SurfaceVariant)
        assertEquals(androidx.compose.ui.graphics.Color(0xFFF0F6FC), github.TextPrimary)
        assertEquals(androidx.compose.ui.graphics.Color(0xFF8B949E), github.TextSecondary)
        assertFalse(github.isLight)

        val one = paletteFor(AppThemePalette.ONE_DARK)
        assertEquals(androidx.compose.ui.graphics.Color(0xFF21252B), one.Background)
        assertEquals(androidx.compose.ui.graphics.Color(0xFF7F848E), one.TextSecondary)
        val nord = paletteFor(AppThemePalette.NORD)
        assertEquals(androidx.compose.ui.graphics.Color(0xFF2E3440), nord.Background)
        assertEquals(androidx.compose.ui.graphics.Color(0xFFBF616A), nord.ErrorRed)
    }
}
