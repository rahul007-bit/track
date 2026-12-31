package app.track.app

import app.track.core.parser.Categories
import app.track.core.parser.DataFields
import app.track.core.parser.GroupRef
import app.track.core.parser.LinkKinds
import app.track.core.parser.PosField
import app.track.core.parser.RulePattern
import app.track.core.parser.RulesConfig
import app.track.core.parser.RulesEngine
import app.track.core.parser.SenderEntry
import java.lang.reflect.Proxy
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class IncomeSourceAnswerTest {

    private val nowMs = 1_800_000_000_000L

    private class FakeState {
        val transactions = ArrayList<TransactionEntity>()
        val incomeSources = LinkedHashMap<String, IncomeSourceEntity>()
        val behaviors = LinkedHashMap<String, MerchantBehaviorEntity>()
        val accountProfiles = ArrayList<AccountProfileEntity>()
        var nextTxId = 1L
    }

    private fun fakeDao(state: FakeState): TrackDao {
        val handler = java.lang.reflect.InvocationHandler { _, method, args ->
            val a = args ?: emptyArray()
            when (method.name) {
                "allTransactionsOnce" -> state.transactions.sortedWith(compareBy({ it.dateMs }, { it.id }))
                "accountProfilesOnce" -> state.accountProfiles.toList()
                "incomeSourcesOnce" -> state.incomeSources.values.toList()
                "upsertIncomeSource" -> {
                    val row = a[0] as IncomeSourceEntity
                    state.incomeSources[row.payerKey] = row
                    Unit
                }
                "deleteIncomeSource" -> {
                    state.incomeSources.remove(a[0] as String)
                    Unit
                }
                "clearIncomeLearning" -> {
                    val key = a[0] as String
                    state.behaviors[key]?.let { existing ->
                        state.behaviors[key] = existing.copy(
                            category = if (existing.category == Categories.INCOME ||
                                existing.category == Categories.SALARY
                            ) {
                                null
                            } else {
                                existing.category
                            },
                            incomeDefault = null,
                        )
                    }
                    Unit
                }
                "setSalaryIncomeCredits" -> {
                    val ids = (a[0] as List<*>).filterIsInstance<Long>().toSet()
                    for (i in state.transactions.indices) {
                        val tx = state.transactions[i]
                        if (tx.id in ids) {
                            state.transactions[i] = tx.copy(
                                isIncome = true,
                                category = if (tx.categoryLockedByUser) tx.category else Categories.SALARY,
                            )
                        }
                    }
                    Unit
                }
                "setRegularIncomeCredits" -> {
                    val ids = (a[0] as List<*>).filterIsInstance<Long>().toSet()
                    for (i in state.transactions.indices) {
                        val tx = state.transactions[i]
                        if (tx.id !in ids) continue
                        val loose = tx.category.isNullOrBlank() ||
                            tx.category == Categories.CREDITS ||
                            tx.category == Categories.UNCATEGORIZED ||
                            tx.category == Categories.SALARY
                        state.transactions[i] = tx.copy(
                            isIncome = true,
                            category = if (!tx.categoryLockedByUser && loose) {
                                Categories.INCOME
                            } else {
                                tx.category
                            },
                        )
                    }
                    Unit
                }
                "clearRegularIncomeCredits" -> {
                    val ids = (a[0] as List<*>).filterIsInstance<Long>().toSet()
                    for (i in state.transactions.indices) {
                        val tx = state.transactions[i]
                        if (tx.id !in ids) continue
                        val managed = tx.category.isNullOrBlank() ||
                            tx.category == Categories.INCOME ||
                            tx.category == Categories.SALARY
                        state.transactions[i] = tx.copy(
                            isIncome = false,
                            category = if (!tx.categoryLockedByUser && managed) {
                                Categories.CREDITS
                            } else {
                                tx.category
                            },
                        )
                    }
                    Unit
                }
                "learnMerchantBehavior" -> {
                    val key = a[0] as String
                    val category = a[1] as String?
                    val incomeDefault = a[2] as Boolean?
                    val excludeExpense = a[3] as Boolean?
                    val clearCategory = a.getOrNull(4) as Boolean? ?: false
                    val existing = state.behaviors[key]
                    state.behaviors[key] = MerchantBehaviorEntity(
                        merchantKey = key,
                        category = if (clearCategory) null else category ?: existing?.category,
                        incomeDefault = incomeDefault ?: existing?.incomeDefault,
                        excludeExpenseDefault = excludeExpense ?: existing?.excludeExpenseDefault,
                    )
                    Unit
                }
                "backfillV2Metadata" -> {
                    val fingerprint = a[0] as String
                    val category = a[7] as String?
                    for (i in state.transactions.indices) {
                        val tx = state.transactions[i]
                        if (tx.smsFingerprint == fingerprint && !tx.categoryLockedByUser) {
                            state.transactions[i] = tx.copy(category = category)
                        }
                    }
                    Unit
                }
                "merchantBehavior" -> state.behaviors[a[0] as String]
                "allMerchantBehaviors" -> state.behaviors.values.toList()
                "knownAccountPans" -> emptyList<KnownAccountPan>()
                "transactionByFingerprint" -> state.transactions.firstOrNull { it.smsFingerprint == a[0] }
                "insertTransaction" -> {
                    val item = a[0] as TransactionEntity
                    if (state.transactions.any { it.smsFingerprint == item.smsFingerprint }) {
                        -1L
                    } else {
                        val id = if (item.id != 0L) item.id else state.nextTxId++
                        state.transactions += item.copy(id = id)
                        id
                    }
                }
                "transactionsByBodyHash" -> state.transactions.filter { it.bodyHash == a[0] }
                "reviewByBodyHash" -> emptyList<NeedsReviewEntity>()
                "transactionsByAmountAndTime" -> emptyList<TransactionEntity>()
                "markReviewParsed" -> Unit
                else -> throw UnsupportedOperationException("Unexpected DAO call: ${method.name}")
            }
        }
        return Proxy.newProxyInstance(
            TrackDao::class.java.classLoader,
            arrayOf(TrackDao::class.java),
            handler,
        ) as TrackDao
    }

    private fun seedTx(
        state: FakeState,
        id: Long,
        pos: String? = "ACME PAYROLL",
        amountPaise: Long = 5_000_000L,
        type: String? = "credit",
        transactionCategory: String? = null,
        category: String? = Categories.CREDITS,
        isIncome: Boolean = false,
        categoryLocked: Boolean = false,
        linkKind: String? = null,
        entry: String = "Synthetic Bank",
        pan: String? = "1234",
        scope: String? = null,
    ): TransactionEntity {
        if (id >= state.nextTxId) state.nextTxId = id + 1
        val row = TransactionEntity(
            id = id,
            smsFingerprint = "synthetic-fp-$id",
            sender = "AD-SYNTH",
            body = "Synthetic body $id",
            amountPaise = amountPaise,
            dateMs = nowMs - 86_400_000L * (30 - id),
            smsTimeMs = nowMs - 86_400_000L * (30 - id),
            smsType = "transaction",
            pos = pos,
            pan = pan,
            transactionType = type,
            transactionCategory = transactionCategory,
            patternUid = "rule-synthetic",
            entry = entry,
            linkedTxnId = null,
            linkKind = linkKind,
            isIncome = isIncome,
            category = category,
            categoryLockedByUser = categoryLocked,
            scope = scope,
        )
        state.transactions += row
        return row
    }

    private fun txById(state: FakeState, id: Long): TransactionEntity =
        state.transactions.first { it.id == id }

    @Test
    fun salaryAnswerFlagsEligibleCreditsAndLearnsSalaryDefault() = runBlocking {
        val state = FakeState()
        seedTx(state, id = 1)
        seedTx(state, id = 2, category = "Other")
        seedTx(state, id = 3, category = "Custom", categoryLocked = true)
        seedTx(state, id = 4, type = "upi", category = "Shopping")
        seedTx(state, id = 5, pos = "SYNTHETIC OTHER")
        seedTx(state, id = 6, transactionCategory = "refund", category = Categories.REFUND)
        seedTx(state, id = 7, category = Categories.REWARDS)
        seedTx(state, id = 8, linkKind = LinkKinds.REFUND)
        seedTx(state, id = 9, entry = "Synthetic Business Bank", pan = "9999")
        seedTx(state, id = 10, type = "upi_credit", category = null)
        state.accountProfiles += AccountProfileEntity(
            entry = "Synthetic Business Bank",
            pan = "9999",
            role = AccountRoles.BUSINESS,
            answeredMs = 1L,
        )

        val ingestor = SmsIngestor(emptyEngine(), fakeDao(state))
        ingestor.applyIncomeSourceAnswer(
            payerKey = "acme payroll",
            displayName = "ACME PAYROLL",
            label = IncomeSourceLabels.SALARY,
            nowMs = nowMs,
        )

        for (id in listOf(1L, 2L, 3L, 10L)) {
            assertTrue(txById(state, id).isIncome, "credit $id should count as income")
        }
        assertEquals(Categories.SALARY, txById(state, 1).category)
        assertEquals(Categories.SALARY, txById(state, 2).category)
        assertEquals("Custom", txById(state, 3).category)
        assertEquals(Categories.SALARY, txById(state, 10).category)

        assertEquals(Categories.SHOPPING, txById(state, 4).category)
        assertFalse(txById(state, 4).isIncome)
        assertFalse(txById(state, 5).isIncome)
        assertFalse(txById(state, 6).isIncome)
        assertEquals(Categories.REFUND, txById(state, 6).category)
        assertFalse(txById(state, 7).isIncome)
        assertEquals(Categories.REWARDS, txById(state, 7).category)
        assertFalse(txById(state, 8).isIncome)
        assertFalse(txById(state, 9).isIncome)
        assertEquals(Categories.CREDITS, txById(state, 9).category)

        val behavior = state.behaviors.getValue("acme payroll")
        assertEquals(Categories.SALARY, behavior.category)
        assertEquals(true, behavior.incomeDefault)
        val answer = state.incomeSources.getValue("acme payroll")
        assertEquals(IncomeSourceLabels.SALARY, answer.label)
        assertEquals("ACME PAYROLL", answer.displayName)
        assertEquals(nowMs, answer.answeredMs)
        assertNull(answer.snoozedUntilMs)
    }

    @Test
    fun familyRentAndPayoutSetIncomeOnlyOnLooseUnlockedCategories() = runBlocking {
        for (label in listOf(IncomeSourceLabels.FAMILY, IncomeSourceLabels.RENT, IncomeSourceLabels.PAYOUT)) {
            val state = FakeState()
            seedTx(state, id = 1, category = Categories.CREDITS)
            seedTx(state, id = 2, category = null)
            seedTx(state, id = 3, category = Categories.UNCATEGORIZED)
            seedTx(state, id = 4, category = Categories.SALARY)
            seedTx(state, id = 5, category = Categories.CREDITS, categoryLocked = true)
            seedTx(state, id = 6, category = "Custom")
            seedTx(state, id = 7, category = Categories.SALARY, categoryLocked = true)
            val ingestor = SmsIngestor(emptyEngine(), fakeDao(state))

            ingestor.applyIncomeSourceAnswer("acme payroll", "ACME PAYROLL", label, nowMs)

            for (id in 1L..7L) assertTrue(txById(state, id).isIncome, "$label credit $id")
            assertEquals(Categories.INCOME, txById(state, 1).category)
            assertEquals(Categories.INCOME, txById(state, 2).category)
            assertEquals(Categories.INCOME, txById(state, 3).category)
            assertEquals(Categories.INCOME, txById(state, 4).category)
            assertEquals(Categories.CREDITS, txById(state, 5).category)
            assertEquals("Custom", txById(state, 6).category)
            assertEquals(Categories.SALARY, txById(state, 7).category)
            val behavior = state.behaviors.getValue("acme payroll")
            assertEquals(Categories.INCOME, behavior.category)
            assertEquals(true, behavior.incomeDefault)
            assertEquals(label, state.incomeSources.getValue("acme payroll").label)
        }
    }

    @Test
    fun relabellingSalaryToFamilyReplacesUnlockedSalaryWithIncome() = runBlocking {
        val state = FakeState()
        seedTx(state, id = 1, category = Categories.CREDITS)
        seedTx(state, id = 2, category = Categories.SALARY)
        seedTx(state, id = 3, category = Categories.SALARY, categoryLocked = true)
        val ingestor = SmsIngestor(emptyEngine(), fakeDao(state))

        ingestor.applyIncomeSourceAnswer("acme payroll", "ACME PAYROLL", IncomeSourceLabels.SALARY, nowMs)
        assertEquals(Categories.SALARY, txById(state, 1).category)
        assertEquals(Categories.SALARY, txById(state, 2).category)
        assertTrue(txById(state, 3).isIncome)

        ingestor.applyIncomeSourceAnswer("acme payroll", "ACME PAYROLL", IncomeSourceLabels.FAMILY, nowMs + 1)

        assertTrue(txById(state, 1).isIncome)
        assertEquals(Categories.INCOME, txById(state, 1).category)
        assertTrue(txById(state, 2).isIncome)
        assertEquals(Categories.INCOME, txById(state, 2).category)
        assertTrue(txById(state, 3).isIncome)
        assertEquals(Categories.SALARY, txById(state, 3).category)
        val behavior = state.behaviors.getValue("acme payroll")
        assertEquals(true, behavior.incomeDefault)
        assertEquals(Categories.INCOME, behavior.category)
        assertEquals(IncomeSourceLabels.FAMILY, state.incomeSources.getValue("acme payroll").label)
    }

    @Test
    fun notIncomeClearsIncomeFlagsAndKeepsLockedCategories() = runBlocking {
        val state = FakeState()
        seedTx(state, id = 1, category = Categories.INCOME, isIncome = true)
        seedTx(state, id = 2, category = Categories.SALARY, isIncome = true)
        seedTx(state, id = 3, category = Categories.SALARY, isIncome = true, categoryLocked = true)
        seedTx(state, id = 4, category = "Custom", isIncome = true)
        seedTx(state, id = 5, category = Categories.CREDITS, isIncome = false)
        val ingestor = SmsIngestor(emptyEngine(), fakeDao(state))

        ingestor.applyIncomeSourceAnswer("acme payroll", "ACME PAYROLL", IncomeSourceLabels.NOT_INCOME, nowMs)

        for (id in 1L..5L) assertFalse(txById(state, id).isIncome, "credit $id")
        assertEquals(Categories.CREDITS, txById(state, 1).category)
        assertEquals(Categories.CREDITS, txById(state, 2).category)
        assertEquals(Categories.SALARY, txById(state, 3).category)
        assertEquals("Custom", txById(state, 4).category)
        assertEquals(Categories.CREDITS, txById(state, 5).category)
        val behavior = state.behaviors.getValue("acme payroll")
        assertEquals(false, behavior.incomeDefault)
        assertNull(behavior.category)
        val answer = state.incomeSources.getValue("acme payroll")
        assertEquals(IncomeSourceLabels.NOT_INCOME, answer.label)
        assertNull(answer.snoozedUntilMs)
    }

    @Test
    fun askLaterSnoozesForFourteenDaysWithoutTouchingTransactionsOrBehavior() = runBlocking {
        val state = FakeState()
        seedTx(state, id = 1)
        val ingestor = SmsIngestor(emptyEngine(), fakeDao(state))

        ingestor.applyIncomeSourceAnswer("acme payroll", "ACME PAYROLL", null, nowMs)

        val first = state.incomeSources.getValue("acme payroll")
        assertNull(first.label)
        assertEquals(nowMs, first.answeredMs)
        assertEquals(nowMs + 14L * 24 * 60 * 60 * 1000, first.snoozedUntilMs)
        assertFalse(txById(state, 1).isIncome)
        assertEquals(Categories.CREDITS, txById(state, 1).category)
        assertTrue(state.behaviors.isEmpty())

        val later = nowMs + 1_000L
        ingestor.applyIncomeSourceAnswer("acme payroll", "ACME PAYROLL", null, later)
        val second = state.incomeSources.getValue("acme payroll")
        assertEquals(later, second.answeredMs)
        assertEquals(later + 14L * 24 * 60 * 60 * 1000, second.snoozedUntilMs)
        assertTrue(state.behaviors.isEmpty())
    }

    @Test
    fun askLaterStoresMaskedDisplayName() = runBlocking {
        val state = FakeState()
        val ingestor = SmsIngestor(emptyEngine(), fakeDao(state))

        ingestor.applyIncomeSourceAnswer("transfer i", "900000000001234 Transfer I.", null, nowMs)

        val row = state.incomeSources.getValue("transfer i")
        assertEquals("••1234 Transfer I", row.displayName)
        assertNull(row.label)
        assertEquals(nowMs + 14L * 24 * 60 * 60 * 1000, row.snoozedUntilMs)
    }

    @Test
    fun changingLabelReappliesAndRemoveClearsIncomeLearning() = runBlocking {
        val state = FakeState()
        seedTx(state, id = 1, category = Categories.CREDITS)
        seedTx(state, id = 2, category = Categories.CREDITS, categoryLocked = true)
        val ingestor = SmsIngestor(emptyEngine(), fakeDao(state))

        ingestor.applyIncomeSourceAnswer("acme payroll", "ACME PAYROLL", IncomeSourceLabels.FAMILY, nowMs)
        assertTrue(txById(state, 1).isIncome)
        assertEquals(Categories.INCOME, txById(state, 1).category)
        assertEquals(true, state.behaviors.getValue("acme payroll").incomeDefault)

        ingestor.applyIncomeSourceAnswer("acme payroll", "ACME PAYROLL", IncomeSourceLabels.SALARY, nowMs + 1)
        assertTrue(txById(state, 1).isIncome)
        assertEquals(Categories.SALARY, txById(state, 1).category)
        assertEquals(Categories.CREDITS, txById(state, 2).category)
        assertEquals(Categories.SALARY, state.behaviors.getValue("acme payroll").category)
        assertEquals(IncomeSourceLabels.SALARY, state.incomeSources.getValue("acme payroll").label)

        ingestor.applyIncomeSourceAnswer("acme payroll", "ACME PAYROLL", IncomeSourceLabels.RENT, nowMs + 2)
        assertTrue(txById(state, 1).isIncome)
        assertEquals(Categories.INCOME, txById(state, 1).category)
        assertEquals(true, state.behaviors.getValue("acme payroll").incomeDefault)
        assertEquals(Categories.INCOME, state.behaviors.getValue("acme payroll").category)
        assertEquals(IncomeSourceLabels.RENT, state.incomeSources.getValue("acme payroll").label)

        ingestor.applyIncomeSourceAnswer("acme payroll", "ACME PAYROLL", IncomeSourceLabels.NOT_INCOME, nowMs + 3)
        assertFalse(txById(state, 1).isIncome)
        assertEquals(Categories.CREDITS, txById(state, 1).category)
        assertFalse(txById(state, 2).isIncome)
        assertEquals(false, state.behaviors.getValue("acme payroll").incomeDefault)
        assertNull(state.behaviors.getValue("acme payroll").category)
        assertEquals(IncomeSourceLabels.NOT_INCOME, state.incomeSources.getValue("acme payroll").label)

        val before = txById(state, 1)
        ingestor.removeIncomeSource("acme payroll")
        assertTrue(state.incomeSources.isEmpty())
        assertEquals(before, txById(state, 1))
        assertNull(state.behaviors.getValue("acme payroll").incomeDefault)
        assertNull(state.behaviors.getValue("acme payroll").category)
    }

    @Test
    fun removingIncomeSourceClearsLearningSoFutureCreditsAreNormalButPastRowsStay() = runBlocking {
        val state = FakeState()
        seedTx(state, id = 1, category = Categories.CREDITS)
        val ingestor = SmsIngestor(emptyEngine(), fakeDao(state))

        ingestor.applyIncomeSourceAnswer("acme payroll", "ACME PAYROLL", IncomeSourceLabels.FAMILY, nowMs)
        assertTrue(txById(state, 1).isIncome)
        assertEquals(Categories.INCOME, txById(state, 1).category)

        ingestor.removeIncomeSource("acme payroll")

        assertTrue(state.incomeSources.isEmpty())
        val behavior = state.behaviors.getValue("acme payroll")
        assertNull(behavior.incomeDefault)
        assertNull(behavior.category)
        // Past rows keep the flags the answer set.
        assertTrue(txById(state, 1).isIncome)
        assertEquals(Categories.INCOME, txById(state, 1).category)
    }

    @Test
    fun removingIncomeSourceKeepsSeparatelyTaughtCategoryAndOtherDefaults() = runBlocking {
        val state = FakeState()
        state.behaviors["acme payroll"] = MerchantBehaviorEntity(
            merchantKey = "acme payroll",
            category = Categories.INTEREST,
            incomeDefault = true,
            excludeExpenseDefault = true,
        )
        state.incomeSources["acme payroll"] = IncomeSourceEntity(
            payerKey = "acme payroll",
            label = IncomeSourceLabels.SALARY,
            displayName = "ACME PAYROLL",
            answeredMs = nowMs,
        )
        val ingestor = SmsIngestor(emptyEngine(), fakeDao(state))

        ingestor.removeIncomeSource("acme payroll")

        assertTrue(state.incomeSources.isEmpty())
        val behavior = state.behaviors.getValue("acme payroll")
        assertEquals(Categories.INTEREST, behavior.category)
        assertNull(behavior.incomeDefault)
        assertEquals(true, behavior.excludeExpenseDefault)
    }

    @Test
    fun futureCreditsFromALabelledPayerFollowTheLearnedBehavior() = runBlocking {
        val state = FakeState()
        val ingestor = SmsIngestor(syntheticCreditEngine(), fakeDao(state))

        ingestor.applyIncomeSourceAnswer("synthetic payer", "Synthetic Payer", IncomeSourceLabels.SALARY, nowMs)
        val salary = ingestor.ingest(
            sender = "AD-SYNTH",
            rawBody = "Rs 5000 received from Synthetic Payer",
            smsTimeMs = nowMs,
        )
        assertEquals(IngestResult.TRANSACTION_NEW, salary.result)
        val salaryTx = state.transactions.single()
        assertTrue(salaryTx.isIncome)
        assertEquals(Categories.SALARY, salaryTx.category)

        ingestor.applyIncomeSourceAnswer("synthetic payer", "Synthetic Payer", IncomeSourceLabels.NOT_INCOME, nowMs + 1)
        val other = ingestor.ingest(
            sender = "AD-SYNTH",
            rawBody = "Rs 7000 received from Synthetic Payer",
            smsTimeMs = nowMs + 120_000L,
        )
        assertEquals(IngestResult.TRANSACTION_NEW, other.result)
        val otherTx = state.transactions.first { it.id != salaryTx.id }
        assertFalse(otherTx.isIncome)
        assertEquals(Categories.CREDITS, otherTx.category)
    }

    @Test
    fun futureFamilyCreditStaysIncomeThroughARescan() = runBlocking {
        val state = FakeState()
        val ingestor = SmsIngestor(syntheticCreditEngine(), fakeDao(state))

        ingestor.applyIncomeSourceAnswer("synthetic payer", "Synthetic Payer", IncomeSourceLabels.FAMILY, nowMs)
        val body = "Rs 6000 received from Synthetic Payer"
        val first = ingestor.ingest(sender = "AD-SYNTH", rawBody = body, smsTimeMs = nowMs)
        assertEquals(IngestResult.TRANSACTION_NEW, first.result)
        val tx = state.transactions.single()
        assertTrue(tx.isIncome)
        assertEquals(Categories.INCOME, tx.category)
        assertFalse(tx.categoryLockedByUser)

        // A rescan re-ingests the same SMS and backfills metadata on the existing row.
        val rescan = ingestor.ingest(sender = "AD-SYNTH", rawBody = body, smsTimeMs = nowMs)
        assertEquals(IngestResult.TRANSACTION_DUPLICATE, rescan.result)
        val after = state.transactions.single()
        assertTrue(after.isIncome)
        assertEquals(Categories.INCOME, after.category)
        assertFalse(after.categoryLockedByUser)
    }

    private fun emptyEngine() = RulesEngine(RulesConfig("zzz_never_match", 0, "0", emptyList()))

    private fun syntheticCreditEngine(): RulesEngine {
        val pattern = RulePattern(
            regex = """Rs\.?\s*([\d,]+)\s+received from Synthetic Payer""",
            accountType = "bank",
            patternUid = "990301",
            sortUid = "1",
            smsType = "transaction",
            dataFields = DataFields(
                transactionType = "upi_credit",
                amount = GroupRef(1),
                pos = PosField(value = "Synthetic Payer"),
            ),
        )
        val entry = SenderEntry(
            fullName = "Synthetic Bank",
            name = "Synthetic",
            senderUid = "synthetic-income",
            senders = listOf("AD-SYNTH"),
            patterns = listOf(pattern),
        )
        return RulesEngine(RulesConfig("zzz_never_match", 0, "1", listOf(entry)))
    }
}
