package app.track.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LauncherIconTest {
    private val manifest = File("src/main/AndroidManifest.xml").readText()

    @Test
    fun droppedIconsFallBackToTheDefault() {
        for (old in listOf("RECEIPT", "WALLET", "PIGGY", "MAGNIFIER", "nonsense", null)) {
            assertEquals(LauncherIcon.GULLAK, LauncherIcon.fromStored(old))
        }
        for (icon in LauncherIcon.entries) assertEquals(icon, LauncherIcon.fromStored(icon.name))
    }

    @Test
    fun manifestDeclaresEveryAliasAndEnablesOnlyTheDefault() {
        val aliases = Regex("<activity-alias\\s+android:name=\"([^\"]+)\"\\s+android:enabled=\"([^\"]+)\"")
            .findAll(manifest)
            .associate { "app.track.app" + it.groupValues[1] to it.groupValues[2].toBoolean() }

        assertEquals((LauncherIcon.entries.map { it.alias } + LauncherIcon.legacyAliases).toSet(), aliases.keys)
        assertEquals(setOf(LauncherIcon.GULLAK.alias), aliases.filterValues { it }.keys)
        assertTrue(LauncherIcon.entries.map { it.alias }.toSet().size == LauncherIcon.entries.size)
    }

    @Test
    fun everyIconHasDistinctNonZeroResources() {
        val icons = LauncherIcon.entries
        val resourceSets = mapOf(
            "background" to icons.map { it.backgroundRes },
            "foreground" to icons.map { it.foregroundRes },
            "notification" to icons.map { it.notificationRes },
        )
        for ((name, resources) in resourceSets) {
            assertTrue("$name resources must be non-zero", resources.all { it != 0 })
            assertEquals("$name resources must be distinct", icons.size, resources.toSet().size)
        }
        assertEquals(icons.size, icons.map { it.label }.toSet().size)
        assertEquals(icons.size, icons.map { it.alias }.toSet().size)
    }

    @Test
    fun pickerGroupsKeepTheirOrder() {
        assertEquals(
            listOf("Gullak", "Hindi \u091F", "Tally marks", "Letter t", "Account book", "Banknote", "Ledger page"),
            LauncherIcon.entries.filter { it.group == LauncherIconGroup.SIMPLE }.map { it.label },
        )
        assertEquals(
            listOf("Elephant", "Parrot", "Owl", "Mooshak", "Cutting chai", "Old coin", "Note bird", "Bus ticket"),
            LauncherIcon.entries.filter { it.group == LauncherIconGroup.FUN }.map { it.label },
        )
        assertEquals(
            LauncherIconGroup.entries.flatMap { group ->
                LauncherIcon.entries.filter { it.group == group }
            },
            LauncherIcon.entries,
        )
    }

    @Test
    fun everyIconHasForegroundAndMipmapResources() {
        val colors = File("src/main/res/values/icon_colors.xml").readText()
        for (icon in LauncherIcon.entries) {
            val key = icon.name.lowercase()
            assertTrue(
                "missing foreground for ${icon.name}",
                File("src/main/res/drawable/ic_icon_${key}_foreground.xml").exists(),
            )
            val mipmap = File("src/main/res/mipmap-anydpi-v26/ic_launcher_${key}.xml")
            assertTrue("missing mipmap for ${icon.name}", mipmap.exists())
            val xml = mipmap.readText()
            assertTrue("${icon.name} mipmap must use its foreground", xml.contains("@drawable/ic_icon_${key}_foreground"))
            assertTrue("${icon.name} background colour must exist", colors.contains("icon_${key}_background"))
        }
        for (icon in listOf(LauncherIcon.GULLAK, LauncherIcon.HINDI_TA, LauncherIcon.TALLY)) {
            val key = icon.name.lowercase()
            assertTrue(
                "missing monochrome for ${icon.name}",
                File("src/main/res/drawable/ic_icon_${key}_monochrome.xml").exists(),
            )
            val xml = File("src/main/res/mipmap-anydpi-v26/ic_launcher_${key}.xml").readText()
            assertTrue("${icon.name} mipmap must use its monochrome", xml.contains("@drawable/ic_icon_${key}_monochrome"))
        }
    }

    @Test
    fun notificationIconsAreWhite24dpSilhouettes() {
        for (icon in LauncherIcon.entries) {
            val file = File("src/main/res/drawable/ic_notif_${icon.name.lowercase()}.xml")
            assertTrue("missing notification icon for ${icon.name}", file.exists())
            val xml = file.readText()
            assertTrue("${icon.name} must be 24dp", xml.contains("android:width=\"24dp\"") &&
                xml.contains("android:height=\"24dp\""))
            assertTrue("${icon.name} must use a 24 viewport",
                xml.contains("android:viewportWidth=\"24\"") && xml.contains("android:viewportHeight=\"24\""))
            assertFalse("${icon.name} must not use clip paths", xml.contains("clip-path"))
            assertFalse("${icon.name} must not use gradients", xml.contains("gradient"))
            val colors = Regex("#[0-9A-Fa-f]{8}").findAll(xml).map { it.value.uppercase() }.toSet()
            assertTrue("${icon.name} must be white on transparent", colors.isNotEmpty() &&
                colors.all { it == "#FFFFFFFF" || it == "#00000000" })
        }
        assertFalse(File("src/main/res/drawable/ic_notif_track.xml").exists())
    }
}
