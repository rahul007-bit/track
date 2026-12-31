package app.track.app

import java.io.File
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GmailBackupTest {

    private fun resourceXml(name: String): String {
        val candidates = listOf(
            File("src/main/res/xml/$name"),
            File("app/src/main/res/xml/$name"),
        )
        return candidates.first { it.exists() }.readText()
    }

    @Test
    fun `gmail state prefs file is excluded from system backups and device transfer`() {
        val backup = resourceXml("backup_rules.xml")
        assertTrue(backup.contains("""<exclude domain="sharedpref" path="gmail_state.xml" />"""))
        val extraction = resourceXml("data_extraction_rules.xml")
        val cloud = extraction.substringAfter("<cloud-backup>").substringBefore("</cloud-backup>")
        val transfer = extraction.substringAfter("<device-transfer>").substringBefore("</device-transfer>")
        assertTrue(cloud.contains("""<exclude domain="sharedpref" path="gmail_state.xml" />"""))
        assertTrue(transfer.contains("""<exclude domain="sharedpref" path="gmail_state.xml" />"""))
    }

    @Test
    fun `gmail state lives outside track_prefs that manual backups carry`() {
        assertEquals("gmail_state", GMAIL_STATE_PREFS_NAME)
        val backupSource = listOf(
            File("src/main/kotlin/app/track/app/BackupManager.kt"),
            File("app/src/main/kotlin/app/track/app/BackupManager.kt"),
        ).first { it.exists() }.readText()
        assertFalse(backupSource.contains("gmail_state"))
        assertTrue(backupSource.contains("PREFS_ENTRY = \"track_prefs.xml\""))
        val prefsSource = listOf(
            File("src/main/kotlin/app/track/app/PaymentNotificationSettings.kt"),
            File("app/src/main/kotlin/app/track/app/PaymentNotificationSettings.kt"),
        ).first { it.exists() }.readText()
        assertFalse(prefsSource.contains("gmail_state"))
    }

    private fun assertEquals(expected: String, actual: String) {
        kotlin.test.assertEquals(expected, actual)
    }
}
