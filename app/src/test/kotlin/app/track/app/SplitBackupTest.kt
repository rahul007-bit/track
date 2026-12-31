package app.track.app

import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * BackupManager zips the whole SQLite database file, so split tables travel with every other
 * table without a per-table list. These tests run that file-level round trip with the backup
 * entry names and check that a v19 backup without split tables restores and migrates on open.
 */
class SplitBackupTest {

    @Test
    fun `backup zip round trip carries split tables and rows`() {
        val dir = Files.createTempDirectory("track-split-backup").toFile()
        try {
            val source = File(dir, "track.db")
            JdbcSupportDatabase(jdbcUrl(source)).use { db ->
                createV11Base(db)
                for (migration in MIGRATIONS_TO_V20) migration.migrate(db)
                db.setUserVersion(20)
                db.execSQL(
                    "INSERT INTO transactions (smsFingerprint, sender, body, amountPaise, dateMs, " +
                        "smsTimeMs, smsType, patternUid, entry, linkLockedByUser, isIncome, " +
                        "excludeFromExpense, categoryLockedByUser, donated) VALUES ('fp-1', 'AD-SYNTH', " +
                        "'Synthetic body', 12000, 1000, 1000, 'transaction', 'rule-1', 'Synthetic Bank', " +
                        "0, 0, 0, 0, 0)",
                )
                db.execSQL(
                    "INSERT INTO split_groups (id, name, createdAtMs, updatedAtMs, deleted) " +
                        "VALUES ('group-1', 'Goa Trip', 1000, 2000, 0)",
                )
                db.execSQL(
                    "INSERT INTO split_members (id, groupId, name, isMe, removed, updatedAtMs, deleted) " +
                        "VALUES ('member-1', 'group-1', 'Aarav', 1, 0, 2000, 0)",
                )
                db.execSQL(
                    "INSERT INTO split_members (id, groupId, name, isMe, removed, updatedAtMs, deleted) " +
                        "VALUES ('member-2', 'group-1', 'Bhavna', 0, 1, 2500, 0)",
                )
                db.execSQL(
                    "INSERT INTO split_expenses (id, groupId, title, amountPaise, dateMs, " +
                        "method, transactionId, updatedAtMs, deleted) VALUES ('expense-1', 'group-1', " +
                        "'Dinner', 120000, 1766000000000, 'EQUAL', 11, 2000, 0)",
                )
                db.execSQL(
                    "INSERT INTO split_expense_parts (expenseId, memberId, value, updatedAtMs, deleted) " +
                        "VALUES ('expense-1', 'member-1', 0, 2000, 0)",
                )
                db.execSQL(
                    "INSERT INTO split_expense_parts (expenseId, memberId, value, updatedAtMs, deleted) " +
                        "VALUES ('expense-1', 'member-2', 0, 2000, 1)",
                )
                db.execSQL(
                    "INSERT INTO split_expense_payers (expenseId, memberId, amountPaise, updatedAtMs, deleted) " +
                        "VALUES ('expense-1', 'member-1', 90000, 2000, 0)",
                )
                db.execSQL(
                    "INSERT INTO split_expense_payers (expenseId, memberId, amountPaise, updatedAtMs, deleted) " +
                        "VALUES ('expense-1', 'member-2', 30000, 2000, 1)",
                )
                db.execSQL(
                    "INSERT INTO split_payments (id, groupId, fromId, toId, amountPaise, dateMs, " +
                        "transactionId, updatedAtMs, deleted) VALUES ('payment-1', 'group-1', " +
                        "'member-2', 'member-1', 30000, 1766000100000, NULL, 3000, 0)",
                )
            }

            val zipFile = File(dir, "track-backup.zip")
            exportZip(source, zipFile, schema = 20)
            val restored = File(dir, "restored.db")
            val info = restoreZip(zipFile, restored)
            assertTrue(info.getValue("backup-info.txt").contains("schema=20"))

            JdbcSupportDatabase(jdbcUrl(restored)).use { db ->
                val backupVersion = db.userVersion()
                assertEquals(20, backupVersion)
                assertTrue(backupVersion <= 20)
                assertEquals(
                    setOf(
                        "split_groups",
                        "split_members",
                        "split_expenses",
                        "split_expense_parts",
                        "split_expense_payers",
                        "split_payments",
                    ),
                    db.tableNames().filter { it.startsWith("split_") }.toSet(),
                )
                val group = db.rows("SELECT * FROM split_groups").single()
                assertEquals("group-1", group["id"])
                assertEquals("Goa Trip", group["name"])
                assertEquals(1_000L, group.number("createdAtMs"))
                assertEquals(2_000L, group.number("updatedAtMs"))
                assertEquals(0L, group.number("deleted"))

                val members = db.rows("SELECT * FROM split_members ORDER BY id").map { it["id"] to it }.toMap()
                assertEquals("Aarav", members.getValue("member-1")["name"])
                assertEquals(1L, members.getValue("member-1").number("isMe"))
                assertEquals(0L, members.getValue("member-1").number("removed"))
                assertEquals("Bhavna", members.getValue("member-2")["name"])
                assertEquals(1L, members.getValue("member-2").number("removed"))

                val expense = db.rows("SELECT * FROM split_expenses").single()
                assertEquals("expense-1", expense["id"])
                assertEquals("Dinner", expense["title"])
                assertEquals(120_000L, expense.number("amountPaise"))
                assertEquals("EQUAL", expense["method"])
                assertFalse("paidById" in expense)
                assertEquals(11L, expense.number("transactionId"))
                assertEquals(0L, expense.number("deleted"))

                val parts = db.rows("SELECT * FROM split_expense_parts ORDER BY memberId")
                assertEquals(2, parts.size)
                assertEquals(0L, parts[0].number("deleted"))
                assertEquals(1L, parts[1].number("deleted"))

                val payers = db.rows("SELECT * FROM split_expense_payers ORDER BY memberId")
                assertEquals(2, payers.size)
                assertEquals("member-1", payers[0]["memberId"])
                assertEquals(90_000L, payers[0].number("amountPaise"))
                assertEquals(0L, payers[0].number("deleted"))
                assertEquals("member-2", payers[1]["memberId"])
                assertEquals(30_000L, payers[1].number("amountPaise"))
                assertEquals(1L, payers[1].number("deleted"))

                val payment = db.rows("SELECT * FROM split_payments").single()
                assertEquals("payment-1", payment["id"])
                assertEquals("member-2", payment["fromId"])
                assertEquals("member-1", payment["toId"])
                assertEquals(30_000L, payment.number("amountPaise"))
                assertEquals(null, payment["transactionId"])
                assertEquals(0L, payment.number("deleted"))

                assertEquals(1, db.rows("SELECT * FROM transactions WHERE smsFingerprint = 'fp-1'").size)
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `old backup without split tables restores and migrates on open`() {
        val dir = Files.createTempDirectory("track-split-old-backup").toFile()
        try {
            val oldDb = File(dir, "track.db")
            JdbcSupportDatabase(jdbcUrl(oldDb)).use { db ->
                createV11Base(db)
                for (migration in MIGRATIONS_TO_V19) migration.migrate(db)
                db.setUserVersion(19)
                db.execSQL(
                    "INSERT INTO transactions (smsFingerprint, sender, body, amountPaise, dateMs, " +
                        "smsTimeMs, smsType, patternUid, entry, linkLockedByUser, isIncome, " +
                        "excludeFromExpense, categoryLockedByUser, donated) VALUES ('old-row', 'AD-SYNTH', " +
                        "'Synthetic body', 12345, 1000, 1000, 'transaction', 'rule-1', 'Synthetic Bank', " +
                        "0, 0, 0, 0, 0)",
                )
                db.execSQL(
                    "INSERT INTO match_suggestions (`key`, kind, parentTxnId, childIdsCsv, status, decidedMs) " +
                        "VALUES ('pass_through:1:2', 'pass_through', 1, '2', 'accepted', 5000)",
                )
                assertFalse(db.tableNames().any { it.startsWith("split_") })
            }

            val zipFile = File(dir, "old-backup.zip")
            exportZip(oldDb, zipFile, schema = 19)
            val restored = File(dir, "restored.db")
            val info = restoreZip(zipFile, restored)
            assertTrue(info.getValue("backup-info.txt").contains("schema=19"))

            JdbcSupportDatabase(jdbcUrl(restored)).use { db ->
                val backupVersion = db.userVersion()
                assertEquals(19, backupVersion)
                val currentVersion = 20
                assertTrue(backupVersion <= currentVersion)
                assertFalse(db.tableNames().any { it.startsWith("split_") })

                // Room runs the pending migration when it opens the restored database.
                MIGRATION_19_20.migrate(db)
                db.setUserVersion(currentVersion)

                assertTrue(
                    db.tableNames().containsAll(
                        setOf(
                            "split_groups",
                            "split_members",
                            "split_expenses",
                            "split_expense_parts",
                            "split_expense_payers",
                            "split_payments",
                        ),
                    ),
                )
                for (table in listOf(
                    "split_groups",
                    "split_members",
                    "split_expenses",
                    "split_expense_parts",
                    "split_expense_payers",
                    "split_payments",
                )) {
                    assertTrue(db.rows("SELECT * FROM $table").isEmpty(), table)
                }
                val row = db.rows("SELECT * FROM transactions WHERE smsFingerprint = 'old-row'").single()
                assertEquals(12_345L, row.number("amountPaise"))
                assertEquals(1_000L, row.number("dateMs"))
                val suggestion = db.rows("SELECT * FROM match_suggestions").single()
                assertEquals("pass_through:1:2", suggestion["key"])
                assertEquals("accepted", suggestion["status"])

                db.execSQL(
                    "INSERT INTO split_groups (id, name, createdAtMs, updatedAtMs, deleted) " +
                        "VALUES ('group-1', 'Goa Trip', 1000, 1000, 0)",
                )
                assertEquals(1, db.rows("SELECT * FROM split_groups").size)
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `v21 backup restores and migrates on open to v22 with activity`() {
        val dir = Files.createTempDirectory("track-split-v21-backup").toFile()
        try {
            val oldDb = File(dir, "track.db")
            JdbcSupportDatabase(jdbcUrl(oldDb)).use { db ->
                createV11Base(db)
                for (migration in MIGRATIONS_TO_V21) migration.migrate(db)
                db.setUserVersion(21)
                db.execSQL(
                    "INSERT INTO split_groups (id, name, createdAtMs, updatedAtMs, deleted) " +
                        "VALUES ('group-1', 'Goa Trip', 1000, 2000, 0)",
                )
                db.execSQL(
                    "INSERT INTO split_members (id, groupId, name, isMe, removed, updatedAtMs, deleted) " +
                        "VALUES ('member-1', 'group-1', 'Aarav', 1, 0, 2000, 0)",
                )
                db.execSQL(
                    "INSERT INTO split_members (id, groupId, name, isMe, removed, updatedAtMs, deleted) " +
                        "VALUES ('member-2', 'group-1', 'Bhavna', 0, 0, 2000, 0)",
                )
                db.execSQL(
                    "INSERT INTO split_expenses (id, groupId, title, amountPaise, dateMs, " +
                        "method, transactionId, updatedAtMs, deleted) VALUES ('expense-1', 'group-1', " +
                        "'Dinner', 120000, 1766000000000, 'EQUAL', NULL, 2000, 0)",
                )
                db.execSQL(
                    "INSERT INTO split_expense_parts (expenseId, memberId, value, updatedAtMs, deleted) " +
                        "VALUES ('expense-1', 'member-1', 0, 2000, 0)",
                )
                db.execSQL(
                    "INSERT INTO split_expense_parts (expenseId, memberId, value, updatedAtMs, deleted) " +
                        "VALUES ('expense-1', 'member-2', 0, 2000, 0)",
                )
                db.execSQL(
                    "INSERT INTO split_expense_payers (expenseId, memberId, amountPaise, updatedAtMs, deleted) " +
                        "VALUES ('expense-1', 'member-1', 120000, 2000, 0)",
                )
                db.execSQL(
                    "INSERT INTO split_payments (id, groupId, fromId, toId, amountPaise, dateMs, " +
                        "transactionId, updatedAtMs, deleted) VALUES ('payment-1', 'group-1', " +
                        "'member-2', 'member-1', 30000, 1766000100000, NULL, 3000, 0)",
                )
                db.execSQL("INSERT INTO split_sync_state (groupId, shared, cursor) VALUES ('group-1', 1, 4)")
                assertTrue("split_activity" !in db.tableNames())
            }

            val zipFile = File(dir, "v21-backup.zip")
            exportZip(oldDb, zipFile, schema = 21)
            val restored = File(dir, "restored.db")
            val info = restoreZip(zipFile, restored)
            assertTrue(info.getValue("backup-info.txt").contains("schema=21"))

            JdbcSupportDatabase(jdbcUrl(restored)).use { db ->
                assertEquals(21, db.userVersion())
                assertTrue(db.userVersion() <= 22)
                MIGRATION_21_22.migrate(db)
                db.setUserVersion(22)
                assertTrue("split_activity" in db.tableNames())
                val rows = db.rows("SELECT * FROM split_activity ORDER BY kind")
                assertEquals(2, rows.size)
                val expense = rows.single { it["kind"] == "expense" }
                assertEquals("expense-1", expense["recordId"])
                assertEquals("added", expense["action"])
                assertEquals(1L, expense.number("kept"))
                assertNull(expense["actorMemberId"])
                assertEquals("member-1,member-2", expense["memberIds"])
                val payment = rows.single { it["kind"] == "payment" }
                assertEquals("payment-1", payment["recordId"])
                assertEquals("added", payment["action"])
                assertEquals(1L, payment.number("kept"))
                assertEquals("member-2", payment["fromId"])
                assertEquals("member-1", payment["toId"])
                val state = db.rows("SELECT * FROM split_sync_state").single()
                assertEquals(4L, state.number("cursor"))
                assertEquals(0L, state.number("activityCursor"))
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun createV11Base(db: JdbcSupportDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS transactions (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "smsFingerprint TEXT NOT NULL, sender TEXT NOT NULL, body TEXT NOT NULL, " +
                "amountPaise INTEGER NOT NULL, dateMs INTEGER NOT NULL, smsTimeMs INTEGER NOT NULL, " +
                "smsType TEXT NOT NULL, pos TEXT, pan TEXT, accountBalancePaise INTEGER, " +
                "networkReferenceId TEXT, transactionType TEXT, transactionCategory TEXT, " +
                "patternUid TEXT NOT NULL, entry TEXT NOT NULL, linkedTxnId INTEGER, linkKind TEXT, " +
                "linkLockedByUser INTEGER NOT NULL, isIncome INTEGER NOT NULL, " +
                "excludeFromExpense INTEGER NOT NULL, category TEXT, " +
                "categoryLockedByUser INTEGER NOT NULL, donated INTEGER NOT NULL)",
        )
        db.execSQL(
            "CREATE UNIQUE INDEX IF NOT EXISTS index_transactions_smsFingerprint " +
                "ON transactions (smsFingerprint)",
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS needs_review (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, smsFingerprint TEXT NOT NULL, " +
                "sender TEXT NOT NULL, body TEXT NOT NULL, reason TEXT NOT NULL, " +
                "smsTimeMs INTEGER NOT NULL, dismissed INTEGER NOT NULL, " +
                "dismissedReason TEXT, donated INTEGER NOT NULL)",
        )
        db.execSQL(
            "CREATE UNIQUE INDEX IF NOT EXISTS index_needs_review_smsFingerprint " +
                "ON needs_review (smsFingerprint)",
        )
    }

    private fun exportZip(dbFile: File, zipFile: File, schema: Int) {
        ZipOutputStream(zipFile.outputStream().buffered()).use { zip ->
            zip.putNextEntry(ZipEntry("track.db"))
            dbFile.inputStream().buffered().use { input -> input.copyTo(zip) }
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("backup-info.txt"))
            zip.write(
                "track backup\nversion=0.4.4\nschema=$schema\ncreated=2026-12-25 00:00\n".toByteArray(),
            )
            zip.closeEntry()
        }
    }

    private fun restoreZip(zipFile: File, dbFile: File): Map<String, String> {
        val textEntries = LinkedHashMap<String, String>()
        ZipInputStream(zipFile.inputStream().buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                when (File(entry.name).name) {
                    "track.db" -> dbFile.outputStream().buffered().use { out -> zip.copyTo(out) }
                    "backup-info.txt" -> textEntries[entry.name] = zip.readBytes().decodeToString()
                }
            }
        }
        return textEntries
    }

    private fun jdbcUrl(file: File): String = "jdbc:sqlite:" + file.absolutePath.replace('\\', '/')

    private fun JdbcSupportDatabase.userVersion(): Int =
        (rows("PRAGMA user_version").single().values.single() as Number).toInt()

    private fun JdbcSupportDatabase.setUserVersion(version: Int) {
        execSQL("PRAGMA user_version = $version")
    }

    private fun Map<String, Any?>.number(column: String): Long = (getValue(column) as Number).toLong()

    private companion object {
        val MIGRATIONS_TO_V19 = listOf(
            MIGRATION_11_12,
            MIGRATION_12_13,
            MIGRATION_13_14,
            MIGRATION_14_15,
            MIGRATION_15_16,
            MIGRATION_16_17,
            MIGRATION_17_18,
            MIGRATION_18_19,
        )
        val MIGRATIONS_TO_V20 = MIGRATIONS_TO_V19 + MIGRATION_19_20
        val MIGRATIONS_TO_V21 = MIGRATIONS_TO_V20 + MIGRATION_20_21
    }
}
