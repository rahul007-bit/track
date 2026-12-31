package app.track.app

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteTransactionListener
import android.os.CancellationSignal
import android.util.Pair
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteQuery
import androidx.sqlite.db.SupportSQLiteStatement
import java.sql.Connection
import java.sql.DriverManager
import java.sql.SQLException
import java.time.LocalDate
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Runs the real Room migration objects (v11 -> v18) and the rescan/manual-edit
 * UPDATE statements against an in-memory SQLite database on the JVM.
 *
 * Robolectric, androidx.test and room-testing are not in the offline Gradle
 * cache, so [JdbcSupportDatabase] implements the slice of SupportSQLiteDatabase
 * the migrations use. Room's own schema validation (expected SQLite schema vs
 * generated entity schema) is therefore not exercised here; this test proves
 * the DDL executes on real SQLite, old rows survive, and every schema object
 * the migrations promise exists.
 */
class StoreMigrationTest {

    @Test
    fun `v11 to v12 adds note and keeps rows`() {
        JdbcSupportDatabase().use { db ->
            db.createV11Schema()
            db.insertTransactionRow(fingerprint = "fp-1", amountPaise = 12_345, dateMs = 1_700_000_000_000)
            db.insertReviewRow(fingerprint = "review-1")
            db.insertReminderRow(merchantKey = "netflix")

            MIGRATION_11_12.migrate(db)

            val note = db.tableColumns("transactions").getValue("note")
            assertEquals("TEXT", note.type)
            assertTrue(note.nullable)

            val row = db.rows("SELECT * FROM transactions").single()
            assertEquals("fp-1", row["smsFingerprint"])
            assertEquals(12_345L, row.number("amountPaise"))
            assertEquals(1_700_000_000_000L, row.number("dateMs"))
            assertEquals(null, row["note"])
            assertEquals(1, db.rows("SELECT * FROM needs_review").size)
            assertEquals(1, db.rows("SELECT * FROM recurring_reminders").size)
        }
    }

    @Test
    fun `v12 to v13 creates bill_alert_paid with its unique index and keeps rows`() {
        JdbcSupportDatabase().use { db ->
            db.createV11Schema()
            MIGRATION_11_12.migrate(db)
            db.insertTransactionRow(fingerprint = "fp-1")
            db.insertReviewRow(fingerprint = "review-1")
            db.insertReminderRow(merchantKey = "netflix")

            MIGRATION_12_13.migrate(db)

            assertEquals(
                setOf("id", "sourceType", "sourceId", "paidAtMs", "linkedTxnId", "evidenceText"),
                db.tableColumns("bill_alert_paid").keys,
            )
            assertTrue("index_bill_alert_paid_sourceType_sourceId" in db.indexes("bill_alert_paid"))

            db.execSQL(
                db.bind(
                    "INSERT INTO bill_alert_paid (sourceType, sourceId, paidAtMs) VALUES (:type, :id, :paidAt)",
                    mapOf("type" to "transaction", "id" to 7L, "paidAt" to 1_000L),
                ),
            )
            assertFailsWith<SQLException> {
                db.execSQL(
                    db.bind(
                        "INSERT INTO bill_alert_paid (sourceType, sourceId, paidAtMs) VALUES (:type, :id, :paidAt)",
                        mapOf("type" to "transaction", "id" to 7L, "paidAt" to 2_000L),
                    ),
                )
            }

            assertEquals(1, db.rows("SELECT * FROM transactions").size)
            assertEquals(1, db.rows("SELECT * FROM needs_review").size)
            assertEquals(1, db.rows("SELECT * FROM recurring_reminders").size)
        }
    }

    @Test
    fun `v13 to v14 adds the lock and marks existing manual rows as user dated`() {
        JdbcSupportDatabase().use { db ->
            db.createV11Schema()
            MIGRATION_11_12.migrate(db)
            MIGRATION_12_13.migrate(db)
            db.insertTransactionRow(fingerprint = "rule-row", patternUid = "rule-1")
            db.insertTransactionRow(fingerprint = "manual-row", patternUid = "manual")

            MIGRATION_13_14.migrate(db)

            val column = db.tableColumns("transactions").getValue("dateLockedByUser")
            assertEquals("INTEGER", column.type)
            assertTrue(column.notNull)
            assertEquals("0", column.defaultValue)

            val rows = db.rows("SELECT smsFingerprint, dateMs, dateLockedByUser FROM transactions")
                .associateBy { it["smsFingerprint"] }
            assertEquals(0L, rows.getValue("rule-row").number("dateLockedByUser"))
            assertEquals(1L, rows.getValue("manual-row").number("dateLockedByUser"))
            assertEquals(1_000L, rows.getValue("rule-row").number("dateMs"))
            assertEquals(1_000L, rows.getValue("manual-row").number("dateMs"))

            db.insertTransactionRow(fingerprint = "after-migration", patternUid = "rule-2")
            assertEquals(
                0L,
                db.rows("SELECT dateLockedByUser FROM transactions WHERE smsFingerprint = 'after-migration'")
                    .single().number("dateLockedByUser"),
            )
        }
    }

    @Test
    fun `v14 to v15 adds nullable bodyHash columns with indexes and keeps rows`() {
        JdbcSupportDatabase().use { db ->
            db.createV11Schema()
            MIGRATION_11_12.migrate(db)
            MIGRATION_12_13.migrate(db)
            MIGRATION_13_14.migrate(db)
            db.insertTransactionRow(fingerprint = "fp-1")
            db.insertReviewRow(fingerprint = "review-1")

            MIGRATION_14_15.migrate(db)

            val txBodyHash = db.tableColumns("transactions").getValue("bodyHash")
            assertEquals("TEXT", txBodyHash.type)
            assertTrue(txBodyHash.nullable)
            val reviewBodyHash = db.tableColumns("needs_review").getValue("bodyHash")
            assertEquals("TEXT", reviewBodyHash.type)
            assertTrue(reviewBodyHash.nullable)
            assertTrue("index_transactions_bodyHash" in db.indexes("transactions"))
            assertTrue("index_needs_review_bodyHash" in db.indexes("needs_review"))
            assertEquals(1, db.rows("SELECT * FROM transactions").size)
            assertEquals(1, db.rows("SELECT * FROM needs_review").size)
            assertEquals(
                null,
                db.rows("SELECT bodyHash FROM transactions WHERE smsFingerprint = 'fp-1'").single()["bodyHash"],
            )
            // Backfill/filter queries can find and update the legacy rows.
            db.execSQL(
                db.bind(
                    "UPDATE needs_review SET bodyHash = :hash WHERE id = :id AND bodyHash IS NULL",
                    mapOf("hash" to "abc123", "id" to db.rows("SELECT id FROM needs_review").single().number("id")),
                ),
            )
            assertEquals(
                "abc123",
                db.rows("SELECT bodyHash FROM needs_review WHERE smsFingerprint = 'review-1'").single()["bodyHash"],
            )
        }
    }

    @Test
    fun `v15 to v16 creates account_profiles keyed by entry and pan and keeps rows`() {
        JdbcSupportDatabase().use { db ->
            db.createV11Schema()
            MIGRATION_11_12.migrate(db)
            MIGRATION_12_13.migrate(db)
            MIGRATION_13_14.migrate(db)
            MIGRATION_14_15.migrate(db)
            db.insertTransactionRow(fingerprint = "fp-1")
            db.insertReviewRow(fingerprint = "review-1")

            MIGRATION_15_16.migrate(db)

            val columns = db.tableColumns("account_profiles")
            assertEquals(setOf("entry", "pan", "role", "answeredMs"), columns.keys)
            assertTrue(columns.getValue("entry").notNull)
            assertTrue(columns.getValue("pan").notNull)
            assertTrue(columns.getValue("role").notNull)
            assertTrue(columns.getValue("answeredMs").notNull)
            assertEquals("TEXT", columns.getValue("role").type)
            assertEquals("INTEGER", columns.getValue("answeredMs").type)
            val primaryKey = db.rows("PRAGMA table_info(account_profiles)")
                .filter { (it["pk"] as Number).toInt() > 0 }
                .sortedBy { (it["pk"] as Number).toInt() }
                .map { it["name"] }
            assertEquals(listOf("entry", "pan"), primaryKey)

            db.execSQL(
                db.bind(
                    "INSERT INTO account_profiles (entry, pan, role, answeredMs) VALUES (:entry, :pan, :role, :answeredMs)",
                    mapOf(
                        "entry" to "Synthetic Bank",
                        "pan" to "1234",
                        "role" to "business",
                        "answeredMs" to 1_000L,
                    ),
                ),
            )
            assertFailsWith<SQLException> {
                db.execSQL(
                    db.bind(
                        "INSERT INTO account_profiles (entry, pan, role, answeredMs) VALUES (:entry, :pan, :role, :answeredMs)",
                        mapOf(
                            "entry" to "Synthetic Bank",
                            "pan" to "1234",
                            "role" to "personal",
                            "answeredMs" to 2_000L,
                        ),
                    ),
                )
            }
            db.execSQL(
                db.bind(
                    "INSERT OR REPLACE INTO account_profiles (entry, pan, role, answeredMs) " +
                        "VALUES (:entry, :pan, :role, :answeredMs)",
                    mapOf(
                        "entry" to "Synthetic Bank",
                        "pan" to "1234",
                        "role" to "personal",
                        "answeredMs" to 3_000L,
                    ),
                ),
            )
            val profile = db.rows("SELECT * FROM account_profiles").single()
            assertEquals("Synthetic Bank", profile["entry"])
            assertEquals("1234", profile["pan"])
            assertEquals("personal", profile["role"])
            assertEquals(3_000L, profile.number("answeredMs"))
            assertEquals(1, db.rows("SELECT * FROM transactions").size)
            assertEquals(1, db.rows("SELECT * FROM needs_review").size)
        }
    }

    @Test
    fun `v16 to v17 adds scope column and payee_scope_rules and keeps rows`() {
        JdbcSupportDatabase().use { db ->
            db.createV11Schema()
            MIGRATION_11_12.migrate(db)
            MIGRATION_12_13.migrate(db)
            MIGRATION_13_14.migrate(db)
            MIGRATION_14_15.migrate(db)
            MIGRATION_15_16.migrate(db)
            db.insertTransactionRow(fingerprint = "fp-1")
            db.insertReviewRow(fingerprint = "review-1")

            MIGRATION_16_17.migrate(db)

            val scope = db.tableColumns("transactions").getValue("scope")
            assertEquals("TEXT", scope.type)
            assertTrue(scope.nullable)
            assertEquals(
                null,
                db.rows("SELECT scope FROM transactions WHERE smsFingerprint = 'fp-1'").single()["scope"],
            )

            val columns = db.tableColumns("payee_scope_rules")
            assertEquals(setOf("payeeKey", "scope", "createdMs"), columns.keys)
            assertTrue(columns.getValue("payeeKey").notNull)
            assertTrue(columns.getValue("scope").notNull)
            assertTrue(columns.getValue("createdMs").notNull)
            val primaryKey = db.rows("PRAGMA table_info(payee_scope_rules)")
                .filter { (it["pk"] as Number).toInt() > 0 }
                .sortedBy { (it["pk"] as Number).toInt() }
                .map { it["name"] }
            assertEquals(listOf("payeeKey"), primaryKey)

            db.execSQL(
                db.bind(
                    "INSERT INTO payee_scope_rules (payeeKey, scope, createdMs) VALUES (:payeeKey, :scope, :createdMs)",
                    mapOf("payeeKey" to "synthetic supplier", "scope" to "business", "createdMs" to 1_000L),
                ),
            )
            assertFailsWith<SQLException> {
                db.execSQL(
                    db.bind(
                        "INSERT INTO payee_scope_rules (payeeKey, scope, createdMs) VALUES (:payeeKey, :scope, :createdMs)",
                        mapOf("payeeKey" to "synthetic supplier", "scope" to "personal", "createdMs" to 2_000L),
                    ),
                )
            }
            db.execSQL(
                db.bind(
                    "INSERT OR REPLACE INTO payee_scope_rules (payeeKey, scope, createdMs) " +
                        "VALUES (:payeeKey, :scope, :createdMs)",
                    mapOf("payeeKey" to "synthetic supplier", "scope" to "personal", "createdMs" to 3_000L),
                ),
            )
            val rule = db.rows("SELECT * FROM payee_scope_rules").single()
            assertEquals("synthetic supplier", rule["payeeKey"])
            assertEquals("personal", rule["scope"])
            assertEquals(3_000L, rule.number("createdMs"))

            // Rescans must not wipe an explicit per-transaction scope override.
            db.execSQL("UPDATE transactions SET scope = 'business' WHERE smsFingerprint = 'fp-1'")
            db.execSQL(
                db.bind(
                    BACKFILL_V2_METADATA_SQL,
                    mapOf(
                        "fingerprint" to "fp-1",
                        "smsTimeMs" to 5_000L,
                        "dateMs" to 9_000L,
                        "smsType" to "transaction",
                        "pos" to "Synthetic Shop",
                        "transactionType" to "upi",
                        "transactionCategory" to "debit",
                        "category" to "Shopping",
                        "pan" to null,
                        "accountBalancePaise" to null,
                        "networkReferenceId" to null,
                    ),
                ),
            )
            val row = db.rows("SELECT scope, pos FROM transactions WHERE smsFingerprint = 'fp-1'").single()
            assertEquals("business", row["scope"])
            assertEquals("Synthetic Shop", row["pos"])
            assertEquals(1, db.rows("SELECT * FROM needs_review").size)
        }
    }

    @Test
    fun `v17 to v18 creates income_sources keyed by payerKey and keeps rows`() {
        JdbcSupportDatabase().use { db ->
            db.createV11Schema()
            MIGRATION_11_12.migrate(db)
            MIGRATION_12_13.migrate(db)
            MIGRATION_13_14.migrate(db)
            MIGRATION_14_15.migrate(db)
            MIGRATION_15_16.migrate(db)
            MIGRATION_16_17.migrate(db)
            db.insertTransactionRow(fingerprint = "fp-1")
            db.insertReviewRow(fingerprint = "review-1")

            MIGRATION_17_18.migrate(db)

            val columns = db.tableColumns("income_sources")
            assertEquals(
                setOf("payerKey", "label", "displayName", "answeredMs", "snoozedUntilMs"),
                columns.keys,
            )
            assertTrue(columns.getValue("payerKey").notNull)
            assertEquals("TEXT", columns.getValue("payerKey").type)
            assertTrue(columns.getValue("label").nullable)
            assertEquals("TEXT", columns.getValue("label").type)
            assertTrue(columns.getValue("displayName").notNull)
            assertEquals("TEXT", columns.getValue("displayName").type)
            assertTrue(columns.getValue("answeredMs").notNull)
            assertEquals("INTEGER", columns.getValue("answeredMs").type)
            assertTrue(columns.getValue("snoozedUntilMs").nullable)
            assertEquals("INTEGER", columns.getValue("snoozedUntilMs").type)
            val primaryKey = db.rows("PRAGMA table_info(income_sources)")
                .filter { (it["pk"] as Number).toInt() > 0 }
                .sortedBy { (it["pk"] as Number).toInt() }
                .map { it["name"] }
            assertEquals(listOf("payerKey"), primaryKey)

            db.execSQL(
                db.bind(
                    "INSERT INTO income_sources (payerKey, label, displayName, answeredMs, snoozedUntilMs) " +
                        "VALUES (:key, :label, :name, :answeredMs, :snoozedUntilMs)",
                    mapOf(
                        "key" to "acme payroll",
                        "label" to "salary",
                        "name" to "ACME PAYROLL",
                        "answeredMs" to 1_000L,
                        "snoozedUntilMs" to null,
                    ),
                ),
            )
            assertFailsWith<SQLException> {
                db.execSQL(
                    db.bind(
                        "INSERT INTO income_sources (payerKey, label, displayName, answeredMs, snoozedUntilMs) " +
                            "VALUES (:key, :label, :name, :answeredMs, :snoozedUntilMs)",
                        mapOf(
                            "key" to "acme payroll",
                            "label" to "family",
                            "name" to "ACME PAYROLL",
                            "answeredMs" to 1_500L,
                            "snoozedUntilMs" to null,
                        ),
                    ),
                )
            }
            db.execSQL(
                db.bind(
                    "INSERT OR REPLACE INTO income_sources " +
                        "(payerKey, label, displayName, answeredMs, snoozedUntilMs) " +
                        "VALUES (:key, :label, :name, :answeredMs, :snoozedUntilMs)",
                    mapOf(
                        "key" to "acme payroll",
                        "label" to null,
                        "name" to "ACME PAYROLL",
                        "answeredMs" to 2_000L,
                        "snoozedUntilMs" to 9_000L,
                    ),
                ),
            )
            val row = db.rows("SELECT * FROM income_sources").single()
            assertEquals("acme payroll", row["payerKey"])
            assertNull(row["label"])
            assertEquals("ACME PAYROLL", row["displayName"])
            assertEquals(2_000L, row.number("answeredMs"))
            assertEquals(9_000L, row.number("snoozedUntilMs"))

            db.execSQL(
                db.bind(
                    "DELETE FROM income_sources WHERE payerKey = :key",
                    mapOf("key" to "acme payroll"),
                ),
            )
            assertTrue(db.rows("SELECT * FROM income_sources").isEmpty())
            assertEquals(1, db.rows("SELECT * FROM transactions").size)
            assertEquals(1, db.rows("SELECT * FROM needs_review").size)
        }
    }

    @Test
    fun `regular income answer SQL flags credits and respects locked categories`() {
        JdbcSupportDatabase().use { db ->
            db.createV11Schema()
            MIGRATION_11_12.migrate(db)
            MIGRATION_12_13.migrate(db)
            MIGRATION_13_14.migrate(db)
            MIGRATION_14_15.migrate(db)
            MIGRATION_15_16.migrate(db)
            MIGRATION_16_17.migrate(db)
            MIGRATION_17_18.migrate(db)

            fun insertRow(fingerprint: String, category: String?, locked: Boolean, isIncome: Boolean = false) {
                db.insertTransactionRow(fingerprint = fingerprint)
                db.execSQL(
                    db.bind(
                        "UPDATE transactions SET category = :category, categoryLockedByUser = :locked, " +
                            "isIncome = :isIncome WHERE smsFingerprint = :fingerprint",
                        mapOf(
                            "category" to category,
                            "locked" to if (locked) 1 else 0,
                            "isIncome" to if (isIncome) 1 else 0,
                            "fingerprint" to fingerprint,
                        ),
                    ),
                )
            }
            fun idOf(fingerprint: String): Long =
                db.rows("SELECT id FROM transactions WHERE smsFingerprint = ?", fingerprint).single().number("id")
            fun statement(fingerprint: String): Map<String, Any?> =
                db.rows("SELECT * FROM transactions WHERE smsFingerprint = ?", fingerprint).single()

            insertRow("salary-loose", "Refund", locked = false)
            insertRow("salary-locked", "Custom", locked = true)
            insertRow("income-credits", "Credits", locked = false)
            insertRow("income-blank", null, locked = false)
            insertRow("income-uncat", "Uncategorized", locked = false)
            insertRow("income-locked", "Credits", locked = true)
            insertRow("income-custom", "Custom", locked = false)
            insertRow("income-salary", "Salary", locked = false)

            for (fp in listOf("salary-loose", "salary-locked")) {
                db.execSQL(db.bind(SET_SALARY_INCOME_CREDITS_SQL, mapOf("ids" to idOf(fp))))
            }
            for (fp in listOf(
                "income-credits",
                "income-blank",
                "income-uncat",
                "income-locked",
                "income-custom",
                "income-salary",
            )) {
                db.execSQL(db.bind(SET_REGULAR_INCOME_CREDITS_SQL, mapOf("ids" to idOf(fp))))
            }

            statement("salary-loose").let {
                assertEquals(1L, it.number("isIncome"))
                assertEquals("Salary", it["category"])
            }
            statement("salary-locked").let {
                assertEquals(1L, it.number("isIncome"))
                assertEquals("Custom", it["category"])
            }
            for (fp in listOf("income-credits", "income-blank", "income-uncat")) {
                statement(fp).let {
                    assertEquals(1L, it.number("isIncome"), fp)
                    assertEquals("Income", it["category"], fp)
                }
            }
            statement("income-locked").let {
                assertEquals(1L, it.number("isIncome"))
                assertEquals("Credits", it["category"])
            }
            statement("income-custom").let {
                assertEquals(1L, it.number("isIncome"))
                assertEquals("Custom", it["category"])
            }
            statement("income-salary").let {
                assertEquals(1L, it.number("isIncome"))
                assertEquals("Income", it["category"])
            }

            for (fp in listOf("income-credits", "salary-loose", "salary-locked", "income-salary")) {
                db.execSQL(db.bind(CLEAR_REGULAR_INCOME_CREDITS_SQL, mapOf("ids" to idOf(fp))))
            }
            for (fp in listOf("income-credits", "salary-loose", "income-salary")) {
                statement(fp).let {
                    assertEquals(0L, it.number("isIncome"), fp)
                    assertEquals("Credits", it["category"], fp)
                }
            }
            statement("salary-locked").let {
                assertEquals(0L, it.number("isIncome"))
                assertEquals("Custom", it["category"])
            }
            assertEquals(8L, db.rows("SELECT COUNT(*) AS c FROM transactions").single().number("c"))
        }
    }

    @Test
    fun `clearing income learning drops the income default and income categories only`() {
        JdbcSupportDatabase().use { db ->
            db.createV11Schema()
            fun insertBehavior(key: String, category: String) {
                db.execSQL(
                    db.bind(
                        "INSERT INTO merchant_behaviors (merchantKey, category, incomeDefault, excludeExpenseDefault) " +
                            "VALUES (:key, :category, 1, 1)",
                        mapOf("key" to key, "category" to category),
                    ),
                )
            }
            fun behavior(key: String): Map<String, Any?> =
                db.rows("SELECT * FROM merchant_behaviors WHERE merchantKey = ?", key).single()

            insertBehavior("synthetic income payer", "Income")
            insertBehavior("synthetic salary payer", "Salary")
            insertBehavior("synthetic interest payer", "Interest")

            for (key in listOf("synthetic income payer", "synthetic salary payer", "synthetic interest payer")) {
                db.execSQL(db.bind(CLEAR_INCOME_LEARNING_SQL, mapOf("merchantKey" to key)))
            }

            assertNull(behavior("synthetic income payer")["category"])
            assertNull(behavior("synthetic salary payer")["category"])
            assertEquals("Interest", behavior("synthetic interest payer")["category"])
            for (key in listOf("synthetic income payer", "synthetic salary payer", "synthetic interest payer")) {
                assertNull(behavior(key)["incomeDefault"], key)
                assertEquals(1L, behavior(key).number("excludeExpenseDefault"), key)
            }
        }
    }

    @Test
    fun `full chain v11 to v20 reaches the current tables`() {
        JdbcSupportDatabase().use { db ->
            db.createV11Schema()
            db.insertTransactionRow(fingerprint = "old-row")

            MIGRATION_11_12.migrate(db)
            MIGRATION_12_13.migrate(db)
            MIGRATION_13_14.migrate(db)
            MIGRATION_14_15.migrate(db)
            MIGRATION_15_16.migrate(db)
            MIGRATION_16_17.migrate(db)
            MIGRATION_17_18.migrate(db)
            MIGRATION_18_19.migrate(db)
            MIGRATION_19_20.migrate(db)

            assertEquals(EXPECTED_V18_TRANSACTION_COLUMNS, db.tableColumns("transactions").keys)
            assertEquals(
                setOf(
                    "transactions",
                    "needs_review",
                    "merchant_behaviors",
                    "recurring_reminders",
                    "bill_alert_paid",
                    "account_profiles",
                    "payee_scope_rules",
                    "income_sources",
                    "match_suggestions",
                    "split_groups",
                    "split_members",
                    "split_expenses",
                    "split_expense_parts",
                    "split_expense_payers",
                    "split_payments",
                ),
                db.tableNames(),
            )
            assertTrue("bodyHash" in db.tableColumns("needs_review"))
            assertTrue("scope" in db.tableColumns("transactions"))
            assertEquals(
                setOf("payerKey", "label", "displayName", "answeredMs", "snoozedUntilMs"),
                db.tableColumns("income_sources").keys,
            )
            assertEquals(
                setOf("key", "kind", "parentTxnId", "childIdsCsv", "status", "decidedMs"),
                db.tableColumns("match_suggestions").keys,
            )
            assertEquals(
                setOf("id", "name", "createdAtMs", "updatedAtMs", "deleted"),
                db.tableColumns("split_groups").keys,
            )
            assertEquals(
                setOf("id", "groupId", "name", "isMe", "removed", "updatedAtMs", "deleted"),
                db.tableColumns("split_members").keys,
            )
            assertEquals(
                setOf(
                    "id", "groupId", "title", "amountPaise", "dateMs", "method",
                    "transactionId", "updatedAtMs", "deleted",
                ),
                db.tableColumns("split_expenses").keys,
            )
            assertEquals(
                setOf("expenseId", "memberId", "value", "updatedAtMs", "deleted"),
                db.tableColumns("split_expense_parts").keys,
            )
            assertEquals(
                setOf("expenseId", "memberId", "amountPaise", "updatedAtMs", "deleted"),
                db.tableColumns("split_expense_payers").keys,
            )
            assertEquals(
                setOf(
                    "id", "groupId", "fromId", "toId", "amountPaise", "dateMs", "transactionId",
                    "updatedAtMs", "deleted",
                ),
                db.tableColumns("split_payments").keys,
            )
            assertTrue("index_transactions_bodyHash" in db.indexes("transactions"))
            assertTrue("index_needs_review_bodyHash" in db.indexes("needs_review"))
            assertTrue("index_split_members_groupId" in db.indexes("split_members"))
            assertTrue("index_split_expenses_groupId" in db.indexes("split_expenses"))
            assertTrue("index_split_expense_parts_expenseId" in db.indexes("split_expense_parts"))
            assertTrue("index_split_expense_payers_expenseId" in db.indexes("split_expense_payers"))
            assertTrue("index_split_payments_groupId" in db.indexes("split_payments"))
            val row = db.rows("SELECT * FROM transactions WHERE smsFingerprint = 'old-row'").single()
            assertEquals(1_000L, row.number("dateMs"))
            assertEquals(0L, row.number("dateLockedByUser"))
            assertEquals(null, row["bodyHash"])
            assertEquals(null, row["scope"])
        }
    }

    @Test
    fun `v19 to v20 creates additive split tables with indexes and keeps rows`() {
        JdbcSupportDatabase().use { db ->
            db.createV11Schema()
            MIGRATION_11_12.migrate(db)
            MIGRATION_12_13.migrate(db)
            MIGRATION_13_14.migrate(db)
            MIGRATION_14_15.migrate(db)
            MIGRATION_15_16.migrate(db)
            MIGRATION_16_17.migrate(db)
            MIGRATION_17_18.migrate(db)
            MIGRATION_18_19.migrate(db)
            db.insertTransactionRow(fingerprint = "fp-1")
            db.insertReviewRow(fingerprint = "review-1")
            db.execSQL(
                db.bind(
                    "INSERT INTO match_suggestions (`key`, kind, parentTxnId, childIdsCsv, status, decidedMs) " +
                        "VALUES (:key, :kind, :parent, :children, :status, :decidedMs)",
                    mapOf(
                        "key" to "pass_through:1:2",
                        "kind" to "pass_through",
                        "parent" to 1L,
                        "children" to "2",
                        "status" to "accepted",
                        "decidedMs" to 1_000L,
                    ),
                ),
            )

            MIGRATION_19_20.migrate(db)

            val groups = db.tableColumns("split_groups")
            assertEquals(setOf("id", "name", "createdAtMs", "updatedAtMs", "deleted"), groups.keys)
            for ((name, column) in groups) {
                assertTrue(column.notNull, "split_groups.$name")
                assertEquals(if (name == "id" || name == "name") "TEXT" else "INTEGER", column.type)
            }
            assertEquals(listOf("id"), db.primaryKeyColumns("split_groups"))

            val members = db.tableColumns("split_members")
            assertEquals(setOf("id", "groupId", "name", "isMe", "removed", "updatedAtMs", "deleted"), members.keys)
            for ((name, column) in members) {
                assertTrue(column.notNull, "split_members.$name")
                assertEquals(if (name in setOf("id", "groupId", "name")) "TEXT" else "INTEGER", column.type)
            }
            assertEquals(listOf("id"), db.primaryKeyColumns("split_members"))
            assertEquals(setOf("index_split_members_groupId"), db.indexes("split_members") - "sqlite_autoindex_split_members_1")
            assertEquals(listOf("groupId"), db.indexColumns("index_split_members_groupId"))

            val expenses = db.tableColumns("split_expenses")
            assertEquals(
                setOf(
                    "id", "groupId", "title", "amountPaise", "dateMs", "method",
                    "transactionId", "updatedAtMs", "deleted",
                ),
                expenses.keys,
            )
            for ((name, column) in expenses) {
                if (name == "transactionId") {
                    assertTrue(column.nullable)
                    assertEquals("INTEGER", column.type)
                } else {
                    assertTrue(column.notNull, "split_expenses.$name")
                    assertEquals(
                        if (name in setOf("id", "groupId", "title", "method")) "TEXT" else "INTEGER",
                        column.type,
                    )
                }
            }
            assertEquals(listOf("id"), db.primaryKeyColumns("split_expenses"))
            assertEquals(listOf("groupId"), db.indexColumns("index_split_expenses_groupId"))

            val parts = db.tableColumns("split_expense_parts")
            assertEquals(setOf("expenseId", "memberId", "value", "updatedAtMs", "deleted"), parts.keys)
            for ((name, column) in parts) {
                assertTrue(column.notNull, "split_expense_parts.$name")
                assertEquals(if (name == "expenseId" || name == "memberId") "TEXT" else "INTEGER", column.type)
            }
            assertEquals(listOf("expenseId", "memberId"), db.primaryKeyColumns("split_expense_parts"))
            assertEquals(listOf("expenseId"), db.indexColumns("index_split_expense_parts_expenseId"))

            val payers = db.tableColumns("split_expense_payers")
            assertEquals(setOf("expenseId", "memberId", "amountPaise", "updatedAtMs", "deleted"), payers.keys)
            for ((name, column) in payers) {
                assertTrue(column.notNull, "split_expense_payers.$name")
                assertEquals(
                    if (name == "expenseId" || name == "memberId") "TEXT" else "INTEGER",
                    column.type,
                )
            }
            assertEquals(listOf("expenseId", "memberId"), db.primaryKeyColumns("split_expense_payers"))
            assertEquals(
                setOf("index_split_expense_payers_expenseId"),
                db.indexes("split_expense_payers").filterNot { it.startsWith("sqlite_autoindex") }.toSet(),
            )
            assertEquals(listOf("expenseId"), db.indexColumns("index_split_expense_payers_expenseId"))

            val payments = db.tableColumns("split_payments")
            assertEquals(
                setOf(
                    "id", "groupId", "fromId", "toId", "amountPaise", "dateMs", "transactionId",
                    "updatedAtMs", "deleted",
                ),
                payments.keys,
            )
            for ((name, column) in payments) {
                if (name == "transactionId") {
                    assertTrue(column.nullable)
                    assertEquals("INTEGER", column.type)
                } else {
                    assertTrue(column.notNull, "split_payments.$name")
                    assertEquals(
                        if (name in setOf("id", "groupId", "fromId", "toId")) "TEXT" else "INTEGER",
                        column.type,
                    )
                }
            }
            assertEquals(listOf("id"), db.primaryKeyColumns("split_payments"))
            assertEquals(listOf("groupId"), db.indexColumns("index_split_payments_groupId"))

            db.execSQL(
                db.bind(
                    "INSERT INTO split_groups (id, name, createdAtMs, updatedAtMs, deleted) " +
                        "VALUES (:id, :name, :created, :updated, 0)",
                    mapOf("id" to "g-1", "name" to "Synthetic Trip", "created" to 1_000L, "updated" to 1_000L),
                ),
            )
            db.execSQL(
                db.bind(
                    "INSERT INTO split_members (id, groupId, name, isMe, removed, updatedAtMs, deleted) " +
                        "VALUES (:id, :group, :name, :me, 0, :updated, 0)",
                    mapOf("id" to "m-1", "group" to "g-1", "name" to "Aarav", "me" to 1L, "updated" to 1_000L),
                ),
            )
            db.execSQL(
                db.bind(
                    "INSERT INTO split_expenses (id, groupId, title, amountPaise, dateMs, " +
                        "method, transactionId, updatedAtMs, deleted) VALUES (:id, :group, :title, " +
                        ":amount, :date, :method, :txn, :updated, 0)",
                    mapOf(
                        "id" to "e-1", "group" to "g-1", "title" to "Dinner", "amount" to 12_000L,
                        "date" to 2_000L, "method" to "EQUAL", "txn" to 7L, "updated" to 2_000L,
                    ),
                ),
            )
            db.execSQL(
                db.bind(
                    "INSERT INTO split_expense_parts (expenseId, memberId, value, updatedAtMs, deleted) " +
                        "VALUES (:expense, :member, :value, :updated, 0)",
                    mapOf("expense" to "e-1", "member" to "m-1", "value" to 0L, "updated" to 2_000L),
                ),
            )
            assertFailsWith<SQLException> {
                db.execSQL(
                    db.bind(
                        "INSERT INTO split_expense_parts (expenseId, memberId, value, updatedAtMs, deleted) " +
                            "VALUES (:expense, :member, :value, :updated, 0)",
                        mapOf("expense" to "e-1", "member" to "m-1", "value" to 0L, "updated" to 3_000L),
                    ),
                )
            }
            db.execSQL(
                db.bind(
                    "INSERT INTO split_expense_payers (expenseId, memberId, amountPaise, updatedAtMs, " +
                        "deleted) VALUES (:expense, :member, :amount, :updated, 0)",
                    mapOf("expense" to "e-1", "member" to "m-1", "amount" to 8_000L, "updated" to 2_000L),
                ),
            )
            db.execSQL(
                db.bind(
                    "INSERT INTO split_expense_payers (expenseId, memberId, amountPaise, updatedAtMs, " +
                        "deleted) VALUES (:expense, :member, :amount, :updated, 0)",
                    mapOf("expense" to "e-1", "member" to "m-2", "amount" to 4_000L, "updated" to 2_000L),
                ),
            )
            assertFailsWith<SQLException> {
                db.execSQL(
                    db.bind(
                        "INSERT INTO split_expense_payers (expenseId, memberId, amountPaise, updatedAtMs, " +
                            "deleted) VALUES (:expense, :member, :amount, :updated, 0)",
                        mapOf("expense" to "e-1", "member" to "m-1", "amount" to 6_000L, "updated" to 3_000L),
                    ),
                )
            }
            db.execSQL(
                db.bind(
                    "INSERT INTO split_payments (id, groupId, fromId, toId, amountPaise, dateMs, transactionId, " +
                        "updatedAtMs, deleted) VALUES (:id, :group, :from, :to, :amount, :date, :txn, :updated, 0)",
                    mapOf(
                        "id" to "p-1", "group" to "g-1", "from" to "m-2", "to" to "m-1", "amount" to 4_000L,
                        "date" to 3_000L, "txn" to null, "updated" to 3_000L,
                    ),
                ),
            )
            assertEquals("Synthetic Trip", db.rows("SELECT name FROM split_groups").single()["name"])
            assertEquals(1, db.rows("SELECT * FROM split_members").size)
            assertEquals(1, db.rows("SELECT * FROM split_expenses").size)
            assertEquals(1, db.rows("SELECT * FROM split_expense_parts").size)
            assertEquals(2, db.rows("SELECT * FROM split_expense_payers").size)
            assertEquals(1, db.rows("SELECT * FROM split_payments").size)

            assertEquals(1, db.rows("SELECT * FROM transactions").size)
            assertEquals(1, db.rows("SELECT * FROM needs_review").size)
            assertEquals(1, db.rows("SELECT * FROM match_suggestions").size)
        }
    }

    @Test
    fun `v20 to v21 adds sync columns and state table and keeps rows`() {
        JdbcSupportDatabase().use { db ->
            db.createV11Schema()
            MIGRATION_11_12.migrate(db)
            MIGRATION_12_13.migrate(db)
            MIGRATION_13_14.migrate(db)
            MIGRATION_14_15.migrate(db)
            MIGRATION_15_16.migrate(db)
            MIGRATION_16_17.migrate(db)
            MIGRATION_17_18.migrate(db)
            MIGRATION_18_19.migrate(db)
            MIGRATION_19_20.migrate(db)
            db.insertTransactionRow(fingerprint = "fp-1")
            db.execSQL(
                "INSERT INTO split_groups (id, name, createdAtMs, updatedAtMs, deleted) " +
                    "VALUES ('g-1', 'Synthetic Trip', 1000, 1000, 0)",
            )
            db.execSQL(
                "INSERT INTO split_members (id, groupId, name, isMe, removed, updatedAtMs, deleted) " +
                    "VALUES ('m-1', 'g-1', 'Aarav', 1, 0, 1000, 0)",
            )
            db.execSQL(
                "INSERT INTO split_expenses (id, groupId, title, amountPaise, dateMs, method, " +
                    "transactionId, updatedAtMs, deleted) VALUES ('e-1', 'g-1', 'Dinner', 12000, " +
                    "2000, 'EQUAL', 7, 2000, 0)",
            )
            db.execSQL(
                "INSERT INTO split_payments (id, groupId, fromId, toId, amountPaise, dateMs, " +
                    "transactionId, updatedAtMs, deleted) VALUES ('p-1', 'g-1', 'm-2', 'm-1', " +
                    "4000, 3000, NULL, 3000, 0)",
            )

            MIGRATION_20_21.migrate(db)

            val groups = db.tableColumns("split_groups")
            assertEquals(setOf("id", "name", "createdAtMs", "updatedAtMs", "deleted", "pending"), groups.keys)
            assertTrue(groups.getValue("pending").notNull)
            assertEquals("INTEGER", groups.getValue("pending").type)

            val members = db.tableColumns("split_members")
            assertEquals(
                setOf("id", "groupId", "name", "isMe", "removed", "updatedAtMs", "deleted", "userId", "pending"),
                members.keys,
            )
            assertTrue(members.getValue("userId").nullable)
            assertEquals("TEXT", members.getValue("userId").type)
            assertTrue(members.getValue("pending").notNull)
            assertEquals("INTEGER", members.getValue("pending").type)

            val expenses = db.tableColumns("split_expenses")
            assertEquals(
                setOf(
                    "id", "groupId", "title", "amountPaise", "dateMs", "method", "transactionId",
                    "updatedAtMs", "deleted", "pending",
                ),
                expenses.keys,
            )
            assertTrue(expenses.getValue("pending").notNull)

            val payments = db.tableColumns("split_payments")
            assertEquals(
                setOf(
                    "id", "groupId", "fromId", "toId", "amountPaise", "dateMs", "transactionId",
                    "updatedAtMs", "deleted", "pending",
                ),
                payments.keys,
            )
            assertTrue(payments.getValue("pending").notNull)

            assertEquals(
                setOf("expenseId", "memberId", "value", "updatedAtMs", "deleted"),
                db.tableColumns("split_expense_parts").keys,
            )
            assertEquals(
                setOf("expenseId", "memberId", "amountPaise", "updatedAtMs", "deleted"),
                db.tableColumns("split_expense_payers").keys,
            )

            val state = db.tableColumns("split_sync_state")
            assertEquals(setOf("groupId", "shared", "cursor"), state.keys)
            assertTrue(state.values.all { it.notNull })
            assertEquals("TEXT", state.getValue("groupId").type)
            assertEquals("INTEGER", state.getValue("shared").type)
            assertEquals("INTEGER", state.getValue("cursor").type)
            assertEquals(listOf("groupId"), db.primaryKeyColumns("split_sync_state"))

            val group = db.rows("SELECT * FROM split_groups").single()
            assertEquals("Synthetic Trip", group["name"])
            assertEquals(0L, (group.getValue("pending") as Number).toLong())
            val member = db.rows("SELECT * FROM split_members").single()
            assertEquals("Aarav", member["name"])
            assertNull(member["userId"])
            assertEquals(0L, (member.getValue("pending") as Number).toLong())
            val expense = db.rows("SELECT * FROM split_expenses").single()
            assertEquals(7L, (expense.getValue("transactionId") as Number).toLong())
            assertEquals(0L, (expense.getValue("pending") as Number).toLong())
            val payment = db.rows("SELECT * FROM split_payments").single()
            assertEquals(0L, (payment.getValue("pending") as Number).toLong())
            assertTrue(db.rows("SELECT * FROM split_sync_state").isEmpty())

            db.execSQL("UPDATE split_members SET userId = 'u-1', pending = 1 WHERE id = 'm-1'")
            val linked = db.rows("SELECT * FROM split_members WHERE id = 'm-1'").single()
            assertEquals("u-1", linked["userId"])
            assertEquals(1L, (linked.getValue("pending") as Number).toLong())
            db.execSQL("INSERT INTO split_sync_state (groupId, shared, cursor) VALUES ('g-1', 1, 4)")
            assertEquals(
                4L,
                (db.rows("SELECT cursor FROM split_sync_state").single().getValue("cursor") as Number).toLong(),
            )
            assertFailsWith<SQLException> {
                db.execSQL("INSERT INTO split_sync_state (groupId, shared, cursor) VALUES ('g-1', 0, 0)")
            }

            assertTrue("index_split_members_groupId" in db.indexes("split_members"))
            assertTrue("index_split_expenses_groupId" in db.indexes("split_expenses"))
            assertTrue("index_split_expense_parts_expenseId" in db.indexes("split_expense_parts"))
            assertTrue("index_split_expense_payers_expenseId" in db.indexes("split_expense_payers"))
            assertTrue("index_split_payments_groupId" in db.indexes("split_payments"))
            assertEquals(1, db.rows("SELECT * FROM transactions WHERE smsFingerprint = 'fp-1'").size)
        }
    }

    @Test
    fun `v21 to v22 creates activity table backfills events and adds activity cursor`() {
        JdbcSupportDatabase().use { db ->
            db.createV11Schema()
            MIGRATION_11_12.migrate(db)
            MIGRATION_12_13.migrate(db)
            MIGRATION_13_14.migrate(db)
            MIGRATION_14_15.migrate(db)
            MIGRATION_15_16.migrate(db)
            MIGRATION_16_17.migrate(db)
            MIGRATION_17_18.migrate(db)
            MIGRATION_18_19.migrate(db)
            MIGRATION_19_20.migrate(db)
            MIGRATION_20_21.migrate(db)
            db.insertTransactionRow(fingerprint = "fp-1")

            db.execSQL(
                "INSERT INTO split_groups (id, name, createdAtMs, updatedAtMs, deleted) " +
                    "VALUES ('g-local', 'Synthetic Trip', 1000, 1000, 0)",
            )
            db.execSQL(
                "INSERT INTO split_groups (id, name, createdAtMs, updatedAtMs, deleted) " +
                    "VALUES ('g-shared', 'Shared Trip', 1000, 1000, 0)",
            )
            db.execSQL(
                "INSERT INTO split_members (id, groupId, name, isMe, removed, updatedAtMs, deleted) " +
                    "VALUES ('m-me', 'g-local', 'Aarav', 1, 0, 1000, 0)",
            )
            db.execSQL(
                "INSERT INTO split_members (id, groupId, name, isMe, removed, updatedAtMs, deleted) " +
                    "VALUES ('m-other', 'g-local', 'Bhavna', 0, 0, 1000, 0)",
            )
            db.execSQL(
                "INSERT INTO split_members (id, groupId, name, isMe, removed, updatedAtMs, deleted) " +
                    "VALUES ('m-sme', 'g-shared', 'Aarav', 1, 0, 1000, 0)",
            )
            db.execSQL(
                "INSERT INTO split_members (id, groupId, name, isMe, removed, updatedAtMs, deleted) " +
                    "VALUES ('m-sother', 'g-shared', 'Bhavna', 0, 0, 1000, 0)",
            )
            db.execSQL(
                "INSERT INTO split_expenses (id, groupId, title, amountPaise, dateMs, method, " +
                    "transactionId, updatedAtMs, deleted) VALUES ('e-1', 'g-local', 'Dinner', 12000, " +
                    "2000, 'EQUAL', 7, 2500, 0)",
            )
            db.execSQL(
                "INSERT INTO split_expenses (id, groupId, title, amountPaise, dateMs, method, " +
                    "transactionId, updatedAtMs, deleted) VALUES ('e-2', 'g-local', 'Deleted', 5000, " +
                    "1000, 'EQUAL', NULL, 3000, 1)",
            )
            db.execSQL(
                "INSERT INTO split_expenses (id, groupId, title, amountPaise, dateMs, method, " +
                    "transactionId, updatedAtMs, deleted) VALUES ('e-3', 'g-shared', 'Tea', 8000, " +
                    "1000, 'EQUAL', NULL, 4000, 0)",
            )
            db.execSQL(
                "INSERT INTO split_expense_parts (expenseId, memberId, value, updatedAtMs, deleted) " +
                    "VALUES ('e-1', 'm-me', 0, 2500, 0)",
            )
            db.execSQL(
                "INSERT INTO split_expense_parts (expenseId, memberId, value, updatedAtMs, deleted) " +
                    "VALUES ('e-1', 'm-other', 0, 2500, 0)",
            )
            db.execSQL(
                "INSERT INTO split_expense_parts (expenseId, memberId, value, updatedAtMs, deleted) " +
                    "VALUES ('e-1', 'm-ghost', 0, 2500, 1)",
            )
            db.execSQL(
                "INSERT INTO split_expense_payers (expenseId, memberId, amountPaise, updatedAtMs, deleted) " +
                    "VALUES ('e-1', 'm-me', 12000, 2500, 0)",
            )
            db.execSQL(
                "INSERT INTO split_expense_parts (expenseId, memberId, value, updatedAtMs, deleted) " +
                    "VALUES ('e-3', 'm-sme', 0, 4000, 0)",
            )
            db.execSQL(
                "INSERT INTO split_expense_payers (expenseId, memberId, amountPaise, updatedAtMs, deleted) " +
                    "VALUES ('e-3', 'm-sme', 8000, 4000, 0)",
            )
            db.execSQL(
                "INSERT INTO split_payments (id, groupId, fromId, toId, amountPaise, dateMs, " +
                    "transactionId, updatedAtMs, deleted) VALUES ('p-1', 'g-local', 'm-other', 'm-me', " +
                    "5000, 1500, NULL, 3500, 0)",
            )
            db.execSQL(
                "INSERT INTO split_payments (id, groupId, fromId, toId, amountPaise, dateMs, " +
                    "transactionId, updatedAtMs, deleted) VALUES ('p-2', 'g-local', 'm-other', 'm-me', " +
                    "1000, 1500, NULL, 3600, 1)",
            )
            db.execSQL(
                "INSERT INTO split_payments (id, groupId, fromId, toId, amountPaise, dateMs, " +
                    "transactionId, updatedAtMs, deleted) VALUES ('p-3', 'g-shared', 'm-sme', 'm-sother', " +
                    "1000, 1500, NULL, 4500, 0)",
            )
            db.execSQL("INSERT INTO split_sync_state (groupId, shared, cursor) VALUES ('g-shared', 1, 7)")

            MIGRATION_21_22.migrate(db)

            val activityColumns = db.tableColumns("split_activity")
            assertEquals(
                setOf(
                    "id", "groupId", "serverSeq", "atMs", "actorMemberId", "action", "kind", "recordId",
                    "text", "previousText", "amountPaise", "previousAmountPaise", "memberIds", "fromId",
                    "toId", "changed", "kept",
                ),
                activityColumns.keys,
            )
            assertEquals("TEXT", activityColumns.getValue("groupId").type)
            assertTrue(activityColumns.getValue("groupId").notNull)
            assertTrue(activityColumns.getValue("serverSeq").nullable)
            assertEquals("INTEGER", activityColumns.getValue("serverSeq").type)
            assertEquals("TEXT", activityColumns.getValue("actorMemberId").type)
            assertTrue(activityColumns.getValue("actorMemberId").nullable)
            assertTrue(activityColumns.getValue("kept").notNull)
            assertEquals(listOf("id"), db.primaryKeyColumns("split_activity"))
            assertTrue("index_split_activity_groupId" in db.indexes("split_activity"))
            assertTrue("index_split_activity_groupId_serverSeq" in db.indexes("split_activity"))
            assertTrue("index_split_activity_atMs" in db.indexes("split_activity"))
            assertEquals(
                listOf("groupId", "serverSeq"),
                db.indexColumns("index_split_activity_groupId_serverSeq"),
            )

            val syncColumns = db.tableColumns("split_sync_state")
            assertEquals(setOf("groupId", "shared", "cursor", "activityCursor"), syncColumns.keys)
            assertEquals("INTEGER", syncColumns.getValue("activityCursor").type)
            assertTrue(syncColumns.getValue("activityCursor").notNull)
            assertEquals("0", syncColumns.getValue("activityCursor").defaultValue)
            val state = db.rows("SELECT * FROM split_sync_state WHERE groupId = 'g-shared'").single()
            assertEquals(7L, state.number("cursor"))
            assertEquals(0L, state.number("activityCursor"))
            db.execSQL("INSERT INTO split_sync_state (groupId, shared, cursor) VALUES ('g-new', 0, 3)")
            assertEquals(
                0L,
                db.rows("SELECT activityCursor FROM split_sync_state WHERE groupId = 'g-new'")
                    .single().number("activityCursor"),
            )

            val rows = db.rows("SELECT * FROM split_activity ORDER BY recordId").associateBy {
                it["recordId"] as String
            }
            assertEquals(setOf("e-1", "e-3", "p-1", "p-3"), rows.keys)

            val e1 = rows.getValue("e-1")
            assertEquals("g-local", e1["groupId"])
            assertNull(e1["serverSeq"])
            assertEquals(2_500L, e1.number("atMs"))
            assertEquals("m-me", e1["actorMemberId"])
            assertEquals(SplitActivityActions.ADDED, e1["action"])
            assertEquals(SplitKinds.EXPENSE, e1["kind"])
            assertEquals("Dinner", e1["text"])
            assertNull(e1["previousText"])
            assertEquals(12_000L, e1.number("amountPaise"))
            assertNull(e1["previousAmountPaise"])
            assertEquals("m-me,m-other", e1["memberIds"])
            assertNull(e1["fromId"])
            assertNull(e1["toId"])
            assertEquals("", e1["changed"])
            assertEquals(1L, e1.number("kept"))

            val e3 = rows.getValue("e-3")
            assertNull(e3["actorMemberId"])
            assertEquals(4_000L, e3.number("atMs"))
            assertEquals("Tea", e3["text"])
            assertEquals(8_000L, e3.number("amountPaise"))
            assertEquals("m-sme", e3["memberIds"])
            assertEquals(1L, e3.number("kept"))

            val p1 = rows.getValue("p-1")
            assertEquals("g-local", p1["groupId"])
            assertEquals(3_500L, p1.number("atMs"))
            assertEquals("m-me", p1["actorMemberId"])
            assertEquals(SplitActivityActions.ADDED, p1["action"])
            assertEquals(SplitKinds.PAYMENT, p1["kind"])
            assertNull(p1["text"])
            assertEquals(5_000L, p1.number("amountPaise"))
            assertEquals("", p1["memberIds"])
            assertEquals("m-other", p1["fromId"])
            assertEquals("m-me", p1["toId"])
            assertEquals(1L, p1.number("kept"))

            val p3 = rows.getValue("p-3")
            assertNull(p3["actorMemberId"])
            assertEquals(4_500L, p3.number("atMs"))
            assertEquals("m-sme", p3["fromId"])
            assertEquals("m-sother", p3["toId"])
            assertEquals(1_000L, p3.number("amountPaise"))
            assertEquals(1L, p3.number("kept"))

            // Unique (groupId, serverSeq) rejects a duplicate while multiple local nulls are fine.
            db.execSQL(
                "INSERT INTO split_activity (groupId, serverSeq, atMs, action, kind, recordId, " +
                    "memberIds, changed, kept) VALUES ('g-local', 42, 9000, 'added', 'expense', 'e-9', '', '', 0)",
            )
            assertFailsWith<SQLException> {
                db.execSQL(
                    "INSERT INTO split_activity (groupId, serverSeq, atMs, action, kind, recordId, " +
                        "memberIds, changed, kept) VALUES ('g-local', 42, 9000, 'added', 'expense', 'e-10', '', '', 0)",
                )
            }
            db.execSQL(
                "INSERT INTO split_activity (groupId, serverSeq, atMs, action, kind, recordId, " +
                    "memberIds, changed, kept) VALUES ('g-local', NULL, 9000, 'added', 'expense', 'e-11', '', '', 0)",
            )
            assertEquals(1, db.rows("SELECT * FROM transactions WHERE smsFingerprint = 'fp-1'").size)
        }
    }

    @Test
    fun `v18 to v19 creates match_suggestions keyed by key and keeps rows`() {
        JdbcSupportDatabase().use { db ->
            db.createV11Schema()
            MIGRATION_11_12.migrate(db)
            MIGRATION_12_13.migrate(db)
            MIGRATION_13_14.migrate(db)
            MIGRATION_14_15.migrate(db)
            MIGRATION_15_16.migrate(db)
            MIGRATION_16_17.migrate(db)
            MIGRATION_17_18.migrate(db)
            db.insertTransactionRow(fingerprint = "fp-1")
            db.insertReviewRow(fingerprint = "review-1")

            MIGRATION_18_19.migrate(db)

            val columns = db.tableColumns("match_suggestions")
            assertEquals(
                setOf("key", "kind", "parentTxnId", "childIdsCsv", "status", "decidedMs"),
                columns.keys,
            )
            for (name in listOf("key", "kind", "parentTxnId", "childIdsCsv", "status", "decidedMs")) {
                assertTrue(columns.getValue(name).notNull, name)
            }
            assertEquals("TEXT", columns.getValue("key").type)
            assertEquals("TEXT", columns.getValue("kind").type)
            assertEquals("INTEGER", columns.getValue("parentTxnId").type)
            assertEquals("TEXT", columns.getValue("childIdsCsv").type)
            assertEquals("TEXT", columns.getValue("status").type)
            assertEquals("INTEGER", columns.getValue("decidedMs").type)
            val primaryKey = db.rows("PRAGMA table_info(match_suggestions)")
                .filter { (it["pk"] as Number).toInt() > 0 }
                .sortedBy { (it["pk"] as Number).toInt() }
                .map { it["name"] }
            assertEquals(listOf("key"), primaryKey)

            db.execSQL(
                db.bind(
                    "INSERT INTO match_suggestions (`key`, kind, parentTxnId, childIdsCsv, status, decidedMs) " +
                        "VALUES (:key, :kind, :parent, :children, :status, :decidedMs)",
                    mapOf(
                        "key" to "pass_through:3:1,2",
                        "kind" to "pass_through",
                        "parent" to 3L,
                        "children" to "1,2",
                        "status" to "declined",
                        "decidedMs" to 1_000L,
                    ),
                ),
            )
            assertFailsWith<SQLException> {
                db.execSQL(
                    db.bind(
                        "INSERT INTO match_suggestions (`key`, kind, parentTxnId, childIdsCsv, status, decidedMs) " +
                            "VALUES (:key, :kind, :parent, :children, :status, :decidedMs)",
                        mapOf(
                            "key" to "pass_through:3:1,2",
                            "kind" to "pass_through",
                            "parent" to 3L,
                            "children" to "1,2",
                            "status" to "accepted",
                            "decidedMs" to 2_000L,
                        ),
                    ),
                )
            }
            db.execSQL(
                db.bind(
                    "INSERT OR REPLACE INTO match_suggestions " +
                        "(`key`, kind, parentTxnId, childIdsCsv, status, decidedMs) " +
                        "VALUES (:key, :kind, :parent, :children, :status, :decidedMs)",
                    mapOf(
                        "key" to "pass_through:3:1,2",
                        "kind" to "pass_through",
                        "parent" to 3L,
                        "children" to "1,2",
                        "status" to "snoozed",
                        "decidedMs" to 3_000L,
                    ),
                ),
            )
            val row = db.rows("SELECT * FROM match_suggestions").single()
            assertEquals("pass_through:3:1,2", row["key"])
            assertEquals("pass_through", row["kind"])
            assertEquals(3L, row.number("parentTxnId"))
            assertEquals("1,2", row["childIdsCsv"])
            assertEquals("snoozed", row["status"])
            assertEquals(3_000L, row.number("decidedMs"))
            assertEquals(1, db.rows("SELECT * FROM transactions").size)
            assertEquals(1, db.rows("SELECT * FROM needs_review").size)
        }
    }

    @Test
    fun `rescan keeps a locked date and fills an unlocked row`() {
        JdbcSupportDatabase().use { db ->
            db.createV11Schema()
            MIGRATION_11_12.migrate(db)
            MIGRATION_12_13.migrate(db)
            MIGRATION_13_14.migrate(db)
            db.insertTransactionRow(fingerprint = "locked", patternUid = "rule-1")
            db.insertTransactionRow(fingerprint = "unlocked", patternUid = "rule-1")
            db.execSQL("UPDATE transactions SET dateLockedByUser = 1 WHERE smsFingerprint = 'locked'")

            fun rescan(fingerprint: String, ruleDateMs: Long?) {
                db.execSQL(
                    db.bind(
                        BACKFILL_V2_METADATA_SQL,
                        mapOf(
                            "fingerprint" to fingerprint,
                            "smsTimeMs" to 5_000L,
                            "dateMs" to ruleDateMs,
                            "smsType" to "transaction",
                            "pos" to "Shop",
                            "transactionType" to "upi",
                            "transactionCategory" to "debit",
                            "category" to "Shopping",
                            "pan" to null,
                            "accountBalancePaise" to null,
                            "networkReferenceId" to null,
                        ),
                    ),
                )
            }

            rescan("locked", ruleDateMs = 9_000L)
            rescan("unlocked", ruleDateMs = 9_000L)

            val rows = db.rows(
                "SELECT smsFingerprint, dateMs, smsTimeMs, pos, category FROM transactions",
            ).associateBy { it["smsFingerprint"] }
            assertEquals(1_000L, rows.getValue("locked").number("dateMs"))
            assertEquals(9_000L, rows.getValue("unlocked").number("dateMs"))
            // Only the date is protected; the locked row still adopts the other metadata.
            assertEquals(1_000L, rows.getValue("locked").number("smsTimeMs"))
            assertEquals("Shop", rows.getValue("locked")["pos"])
            assertEquals("Shopping", rows.getValue("locked")["category"])

            // A rule with no explicit date must not wipe either stored date.
            rescan("locked", ruleDateMs = null)
            rescan("unlocked", ruleDateMs = null)
            val afterNull = db.rows("SELECT smsFingerprint, dateMs FROM transactions")
                .associateBy { it["smsFingerprint"] }
            assertEquals(1_000L, afterNull.getValue("locked").number("dateMs"))
            assertEquals(9_000L, afterNull.getValue("unlocked").number("dateMs"))
        }
    }

    @Test
    fun `manual entries are born with a user-locked date`() {
        val entity = ManualTransactionDraft(
            amountPaise = 1_000,
            kind = ManualTxKind.SPEND,
            date = LocalDate.of(2026, 1, 2),
            note = "Cafe",
            category = "Dining",
            entry = "Cash",
        ).toEntity()

        assertTrue(entity.dateLockedByUser)
    }

    @Test
    fun `editing a manual entry updates the date and locks it`() {
        JdbcSupportDatabase().use { db ->
            db.createV11Schema()
            MIGRATION_11_12.migrate(db)
            MIGRATION_12_13.migrate(db)
            MIGRATION_13_14.migrate(db)
            db.insertTransactionRow(fingerprint = "manual-new", patternUid = "manual")
            val id = db.rows("SELECT id FROM transactions").single().number("id")

            db.execSQL(
                db.bind(
                    UPDATE_MANUAL_TRANSACTION_SQL,
                    mapOf(
                        "id" to id,
                        "amountPaise" to 4_500L,
                        "dateMs" to 7_000L,
                        "pos" to "Cafe",
                        "entry" to "Cash",
                        "transactionType" to "upi",
                        "isIncome" to 0,
                        "category" to "Dining",
                        "categoryLockedByUser" to 1,
                        "pan" to null,
                    ),
                ),
            )

            val row = db.rows(
                "SELECT amountPaise, dateMs, dateLockedByUser, pos, category FROM transactions WHERE id = ?",
                id,
            ).single()
            assertEquals(4_500L, row.number("amountPaise"))
            assertEquals(7_000L, row.number("dateMs"))
            assertEquals(1L, row.number("dateLockedByUser"))
            assertEquals("Cafe", row["pos"])
            assertEquals("Dining", row["category"])
        }
    }

    private fun JdbcSupportDatabase.createV11Schema() {
        execSQL(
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
        execSQL(
            "CREATE UNIQUE INDEX IF NOT EXISTS index_transactions_smsFingerprint " +
                "ON transactions (smsFingerprint)",
        )
        execSQL(
            "CREATE TABLE IF NOT EXISTS needs_review (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, smsFingerprint TEXT NOT NULL, " +
                "sender TEXT NOT NULL, body TEXT NOT NULL, reason TEXT NOT NULL, " +
                "smsTimeMs INTEGER NOT NULL, dismissed INTEGER NOT NULL, " +
                "dismissedReason TEXT, donated INTEGER NOT NULL)",
        )
        execSQL(
            "CREATE UNIQUE INDEX IF NOT EXISTS index_needs_review_smsFingerprint " +
                "ON needs_review (smsFingerprint)",
        )
        execSQL(
            "CREATE TABLE IF NOT EXISTS merchant_behaviors (" +
                "merchantKey TEXT NOT NULL PRIMARY KEY, category TEXT, " +
                "incomeDefault INTEGER, excludeExpenseDefault INTEGER)",
        )
        execSQL(
            "CREATE TABLE IF NOT EXISTS recurring_reminders (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, merchantKey TEXT NOT NULL, " +
                "title TEXT NOT NULL, amountPaise INTEGER NOT NULL, cadence TEXT NOT NULL, " +
                "nextDueMs INTEGER NOT NULL, remindDaysBefore INTEGER NOT NULL, " +
                "enabled INTEGER NOT NULL, dismissed INTEGER NOT NULL, source TEXT NOT NULL, " +
                "category TEXT, lastNotifiedDueMs INTEGER NOT NULL)",
        )
        execSQL(
            "CREATE UNIQUE INDEX IF NOT EXISTS index_recurring_reminders_merchantKey " +
                "ON recurring_reminders (merchantKey)",
        )
    }

    private fun JdbcSupportDatabase.insertTransactionRow(
        fingerprint: String,
        patternUid: String = "rule-1",
        amountPaise: Long = 12_345L,
        dateMs: Long = 1_000L,
    ) {
        execSQL(
            bind(
                "INSERT INTO transactions (smsFingerprint, sender, body, amountPaise, dateMs, " +
                    "smsTimeMs, smsType, patternUid, entry, linkLockedByUser, isIncome, " +
                    "excludeFromExpense, categoryLockedByUser, donated) " +
                    "VALUES (:fingerprint, 'AD-HDFC', :body, :amount, :date, :date, 'transaction', " +
                    ":pattern, 'HDFC Bank', 0, 0, 0, 0, 0)",
                mapOf(
                    "fingerprint" to fingerprint,
                    "body" to "Synthetic body $fingerprint",
                    "amount" to amountPaise,
                    "date" to dateMs,
                    "pattern" to patternUid,
                ),
            ),
        )
    }

    private fun JdbcSupportDatabase.insertReviewRow(fingerprint: String) {
        execSQL(
            bind(
                "INSERT INTO needs_review (smsFingerprint, sender, body, reason, smsTimeMs, " +
                    "dismissed, donated) VALUES (:fingerprint, 'AD-HDFC', 'Synthetic', " +
                    "'no_sender_rule', 1, 0, 0)",
                mapOf("fingerprint" to fingerprint),
            ),
        )
    }

    private fun JdbcSupportDatabase.insertReminderRow(merchantKey: String) {
        execSQL(
            bind(
                "INSERT INTO recurring_reminders (merchantKey, title, amountPaise, cadence, " +
                    "nextDueMs, remindDaysBefore, enabled, dismissed, source, lastNotifiedDueMs) " +
                    "VALUES (:key, 'Netflix', 19900, 'monthly', 1000, 1, 1, 0, 'detected', 0)",
                mapOf("key" to merchantKey),
            ),
        )
    }

    private fun Map<String, Any?>.number(column: String): Long = (getValue(column) as Number).toLong()

    private companion object {
        val EXPECTED_V18_TRANSACTION_COLUMNS = setOf(
            "id", "smsFingerprint", "bodyHash", "sender", "body", "amountPaise", "dateMs", "smsTimeMs",
            "smsType", "pos", "pan", "accountBalancePaise", "networkReferenceId",
            "transactionType", "transactionCategory", "patternUid", "entry", "linkedTxnId",
            "linkKind", "linkLockedByUser", "isIncome", "excludeFromExpense", "category",
            "categoryLockedByUser", "donated", "note", "dateLockedByUser", "scope",
        )
    }
}

internal class JdbcSupportDatabase(
    url: String = "jdbc:sqlite::memory:",
) : SupportSQLiteDatabase {
    private val connection: Connection = run {
        Class.forName("org.sqlite.JDBC")
        DriverManager.getConnection(url)
    }

    class Column(
        val type: String,
        val notNull: Boolean,
        val defaultValue: String?,
    ) {
        val nullable: Boolean get() = !notNull
    }

    /** Replaces Room's `:name` parameters with JDBC `?` placeholders. */
    fun bind(sql: String, values: Map<String, Any?>): BoundSql {
        val args = ArrayList<Any?>()
        val positional = Regex(":([A-Za-z_][A-Za-z0-9_]*)").replace(sql) { match ->
            args += values.getValue(match.groupValues[1])
            "?"
        }
        return BoundSql(positional, args.toTypedArray())
    }

    class BoundSql(val sql: String, val args: Array<out Any?>)

    fun execSQL(bound: BoundSql) = execSQL(bound.sql, bound.args)

    fun rows(sql: String, vararg args: Any?): List<Map<String, Any?>> =
        connection.prepareStatement(sql).use { statement ->
            args.forEachIndexed { index, arg -> statement.setObject(index + 1, arg) }
            statement.executeQuery().use { result ->
                val meta = result.metaData
                buildList {
                    while (result.next()) {
                        add(
                            (1..meta.columnCount).associate { i ->
                                meta.getColumnName(i) to result.getObject(i)
                            },
                        )
                    }
                }
            }
        }

    fun tableColumns(table: String): Map<String, Column> =
        rows("PRAGMA table_info($table)").associate { row ->
            row.getValue("name") as String to Column(
                type = (row["type"] as String).uppercase(Locale.US),
                notNull = (row["notnull"] as Number).toInt() == 1,
                defaultValue = row["dflt_value"] as String?,
            )
        }

    fun indexes(table: String): Set<String> =
        rows("PRAGMA index_list($table)").mapNotNull { it["name"] as String? }.toSet()

    fun primaryKeyColumns(table: String): List<String> =
        rows("PRAGMA table_info($table)")
            .filter { (it["pk"] as Number).toInt() > 0 }
            .sortedBy { (it["pk"] as Number).toInt() }
            .map { it["name"] as String }

    fun indexColumns(index: String): List<String> =
        rows("PRAGMA index_info($index)")
            .sortedBy { (it["seqno"] as Number).toInt() }
            .map { it["name"] as String }

    fun tableNames(): Set<String> =
        rows("SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%'")
            .mapNotNull { it["name"] as String? }
            .toSet()

    override fun execSQL(sql: String) {
        connection.createStatement().use { it.execute(sql) }
    }

    override fun execSQL(sql: String, bindArgs: Array<out Any?>) {
        connection.prepareStatement(sql).use { statement ->
            bindArgs.forEachIndexed { index, arg -> statement.setObject(index + 1, arg) }
            statement.execute()
        }
    }

    override fun close() {
        connection.close()
    }

    override fun compileStatement(sql: String): SupportSQLiteStatement = unsupported()

    override fun beginTransaction(): Unit = unsupported()

    override fun beginTransactionNonExclusive(): Unit = unsupported()

    override fun beginTransactionWithListener(transactionListener: SQLiteTransactionListener): Unit =
        unsupported()

    override fun beginTransactionWithListenerNonExclusive(
        transactionListener: SQLiteTransactionListener,
    ): Unit = unsupported()

    override fun endTransaction(): Unit = unsupported()

    override fun setTransactionSuccessful(): Unit = unsupported()

    override fun inTransaction(): Boolean = unsupported()

    override val isDbLockedByCurrentThread: Boolean get() = unsupported()

    override fun yieldIfContendedSafely(): Boolean = unsupported()

    override fun yieldIfContendedSafely(sleepAfterYieldDelayMillis: Long): Boolean = unsupported()

    override var version: Int
        get() = unsupported()
        set(value) = unsupported()

    override val maximumSize: Long get() = unsupported()

    override fun setMaximumSize(numBytes: Long): Long = unsupported()

    override var pageSize: Long
        get() = unsupported()
        set(value) = unsupported()

    override fun query(query: String): Cursor = unsupported()

    override fun query(query: String, bindArgs: Array<out Any?>): Cursor = unsupported()

    override fun query(query: SupportSQLiteQuery): Cursor = unsupported()

    override fun query(query: SupportSQLiteQuery, cancellationSignal: CancellationSignal?): Cursor =
        unsupported()

    override fun insert(table: String, conflictAlgorithm: Int, values: ContentValues): Long =
        unsupported()

    override fun delete(table: String, whereClause: String?, whereArgs: Array<out Any?>?): Int =
        unsupported()

    override fun update(
        table: String,
        conflictAlgorithm: Int,
        values: ContentValues,
        whereClause: String?,
        whereArgs: Array<out Any?>?,
    ): Int = unsupported()

    override val isReadOnly: Boolean get() = unsupported()

    override val isOpen: Boolean get() = unsupported()

    override fun needUpgrade(newVersion: Int): Boolean = unsupported()

    override val path: String? get() = unsupported()

    override fun setLocale(locale: Locale): Unit = unsupported()

    override fun setMaxSqlCacheSize(cacheSize: Int): Unit = unsupported()

    override fun setForeignKeyConstraintsEnabled(enabled: Boolean): Unit = unsupported()

    override fun enableWriteAheadLogging(): Boolean = unsupported()

    override fun disableWriteAheadLogging(): Unit = unsupported()

    override val isWriteAheadLoggingEnabled: Boolean get() = unsupported()

    override val attachedDbs: List<Pair<String, String>>? get() = unsupported()

    override val isDatabaseIntegrityOk: Boolean get() = unsupported()

    private fun <T> unsupported(): T =
        throw UnsupportedOperationException("Only execSQL is used by the migration tests")
}
