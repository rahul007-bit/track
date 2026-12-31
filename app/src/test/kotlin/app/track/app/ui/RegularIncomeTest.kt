package app.track.app.ui

import app.track.app.AccountProfileEntity
import app.track.app.AccountRoles
import app.track.app.IncomeSourceEntity
import app.track.app.IncomeSourceLabels
import app.track.app.TransactionEntity
import app.track.app.currentRegularIncomeCandidate
import app.track.app.detectRegularIncomeCandidates
import app.track.app.incomeCreditIds
import app.track.app.incomeSourceDetailLine
import app.track.app.incomeSourcesSummary
import app.track.app.regularIncomeCreditIds
import app.track.core.parser.RegularIncomeCandidate
import app.track.core.parser.RegularIncomeCadence
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RegularIncomeTest {

    private val zone = ZoneId.of("Asia/Kolkata")
    private val nowMs = LocalDate.of(2026, 12, 21).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()

    private fun dateMs(year: Int, month: Int, day: Int): Long =
        LocalDate.of(year, month, day).atTime(11, 0).atZone(zone).toInstant().toEpochMilli()

    private fun candidate(
        payerKey: String,
        score: Int,
        cadence: RegularIncomeCadence = RegularIncomeCadence.MONTHLY,
        typicalPaise: Long = 5_000_000L,
        hitCount: Int = 3,
        firstSeenMs: Long = dateMs(2026, 10, 5),
        lastSeenMs: Long = dateMs(2026, 12, 5),
    ) = RegularIncomeCandidate(
        payerKey = payerKey,
        displayName = payerKey.uppercase(),
        cadence = cadence,
        typicalPaise = typicalPaise,
        hitCount = hitCount,
        txnIds = (1..hitCount).map { it.toLong() },
        firstSeenMs = firstSeenMs,
        lastSeenMs = lastSeenMs,
        score = score,
    )

    private fun tx(
        id: Long,
        dateMs: Long,
        entry: String,
        pan: String?,
        pos: String?,
        amountPaise: Long = 5_000_000L,
        transactionType: String? = "credit",
        transactionCategory: String? = null,
        category: String? = null,
        linkKind: String? = null,
    ) = TransactionEntity(
        id = id,
        smsFingerprint = "synthetic-income-$id",
        sender = "AD-SYNTH",
        body = "Synthetic regular income test $id",
        amountPaise = amountPaise,
        dateMs = dateMs,
        smsTimeMs = dateMs,
        smsType = "transaction",
        pos = pos,
        pan = pan,
        transactionType = transactionType,
        transactionCategory = transactionCategory,
        patternUid = "synthetic-income",
        entry = entry,
        linkKind = linkKind,
        category = category,
    )

    @Test
    fun `candidate selection picks the highest scoring unanswered and unsnoozed payer`() {
        val candidates = listOf(
            candidate("alpha", score = 90),
            candidate("beta", score = 80),
            candidate("gamma", score = 70),
        )
        val answeredAlpha = IncomeSourceEntity(
            payerKey = "alpha",
            label = IncomeSourceLabels.SALARY,
            displayName = "ALPHA",
            answeredMs = 1L,
        )
        val snoozedBeta = IncomeSourceEntity(
            payerKey = "beta",
            label = null,
            displayName = "BETA",
            answeredMs = 2L,
            snoozedUntilMs = nowMs + 1_000L,
        )

        assertEquals("alpha", currentRegularIncomeCandidate(candidates, emptyList(), nowMs)?.payerKey)
        assertEquals(
            "beta",
            currentRegularIncomeCandidate(candidates, listOf(answeredAlpha), nowMs)?.payerKey,
        )
        assertEquals(
            "gamma",
            currentRegularIncomeCandidate(candidates, listOf(answeredAlpha, snoozedBeta), nowMs)?.payerKey,
        )
        val expired = snoozedBeta.copy(snoozedUntilMs = nowMs - 1L)
        assertEquals(
            "beta",
            currentRegularIncomeCandidate(candidates.take(2), listOf(answeredAlpha, expired), nowMs)?.payerKey,
        )
        assertNull(
            currentRegularIncomeCandidate(candidates.take(2), listOf(answeredAlpha, snoozedBeta), nowMs),
        )
        assertEquals(
            "alpha",
            currentRegularIncomeCandidate(
                candidates,
                listOf(snoozedBeta.copy(payerKey = "gamma")),
                nowMs,
            )?.payerKey,
        )
    }

    @Test
    fun `detect candidates excludes business scope rows and non credits`() {
        val transactions = ArrayList<TransactionEntity>()
        transactions += tx(1, dateMs(2026, 10, 5), "Synthetic Bank", "5678", "ACME PAYROLL")
        transactions += tx(2, dateMs(2026, 11, 5), "Synthetic Bank", "5678", "ACME PAYROLL")
        transactions += tx(3, dateMs(2026, 12, 5), "Synthetic Bank", "5678", "ACME PAYROLL")
        transactions += tx(4, dateMs(2026, 10, 10), "Axis Bank", "1234", "SYNTHETIC SHOP")
        transactions += tx(5, dateMs(2026, 11, 10), "Axis Bank", "1234", "SYNTHETIC SHOP")
        transactions += tx(6, dateMs(2026, 12, 10), "Axis Bank", "1234", "SYNTHETIC SHOP")
        transactions += tx(
            7,
            dateMs(2026, 12, 11),
            "Synthetic Bank",
            "5678",
            "ACME PAYROLL",
            transactionType = "upi",
        )

        val profiles = listOf(
            AccountProfileEntity("Axis Bank", "1234", AccountRoles.BUSINESS, 1L),
        )
        val businessKeys = businessAccountKeys(profiles)
        val businessIds = businessAccountTxnIds(transactions, businessKeys)
        val candidates = detectRegularIncomeCandidates(transactions, businessIds, nowMs, zone)

        assertEquals(listOf("acme payroll"), candidates.map { it.payerKey })
        assertEquals(3, candidates.single().hitCount)
        assertEquals(businessIds, setOf(4L, 5L, 6L))

        val unfiltered = detectRegularIncomeCandidates(transactions, emptySet(), nowMs, zone)
        assertEquals(setOf("acme payroll", "synthetic shop"), unfiltered.map { it.payerKey }.toSet())
    }

    @Test
    fun `incomeCreditIds only returns eligible credits for that payer`() {
        val transactions = listOf(
            tx(1, dateMs(2026, 12, 1), "Synthetic Bank", "5678", "ACME PAYROLL"),
            tx(2, dateMs(2026, 12, 2), "Synthetic Bank", "5678", "ACME PAYROLL", transactionCategory = "refund"),
            tx(3, dateMs(2026, 12, 3), "Synthetic Bank", "5678", "ACME PAYROLL", transactionType = "upi"),
            tx(4, dateMs(2026, 12, 4), "Synthetic Bank", "5678", "SYNTHETIC OTHER"),
            tx(5, dateMs(2026, 12, 5), "Synthetic Bank", "5678", "ACME PAYROLL"),
            tx(6, dateMs(2026, 12, 6), "Synthetic Bank", "5678", "ACME PAYROLL", category = "Rewards"),
        )
        assertEquals(listOf(1L), incomeCreditIds(transactions, setOf(5L), "acme payroll"))
    }

    @Test
    fun `explanation line uses card copy and hides the amount`() {
        val monthly = candidate("acme payroll", score = 60)
        assertEquals(
            "About ₹50,000 every month · received 3 times since Oct 2026",
            regularIncomeCardLine(monthly, amountsHidden = false, zone = zone),
        )
        val hidden = regularIncomeCardLine(monthly, amountsHidden = true, zone = zone)
        assertEquals("About •••• every month · received 3 times since Oct 2026", hidden)
        assertFalse(hidden.contains("₹"))
        assertFalse(hidden.contains("50,000"))

        val weekly = candidate(
            "stripe payout",
            score = 60,
            cadence = RegularIncomeCadence.WEEKLY,
            typicalPaise = 450_000L,
            hitCount = 4,
            firstSeenMs = dateMs(2026, 12, 1),
            lastSeenMs = dateMs(2026, 12, 15),
        )
        assertEquals(
            "About ₹4,500 every week · received 4 times since Dec 2026",
            regularIncomeCardLine(weekly, amountsHidden = false, zone = zone),
        )
        assertEquals("ACME PAYROLL", regularIncomeDisplayName(monthly))
    }

    @Test
    fun `incomeCreditIds and eligible id set exclude mirrored and account-number credits`() {
        val dates = listOf(dateMs(2026, 10, 5), dateMs(2026, 11, 5), dateMs(2026, 12, 5))
        val transactions = ArrayList<TransactionEntity>()
        dates.forEachIndexed { index, ms ->
            transactions += tx(
                1 + index.toLong(),
                ms,
                "Synthetic Bank",
                "XX1234",
                "SYNTHETIC OWN TRANSFER",
                transactionType = "credit",
            )
            transactions += tx(
                4 + index.toLong(),
                ms + 120_000L,
                "Synthetic Bank",
                "XX1234",
                "SYNTHETIC OWN TRANSFER",
                transactionType = "internal_transfer",
            )
        }
        dates.forEachIndexed { index, ms ->
            transactions += tx(
                10 + index.toLong(),
                ms,
                "Synthetic Bank",
                "XX1234",
                "900000000001234 Transfer I.",
                transactionType = "credit",
            )
        }
        dates.forEachIndexed { index, ms ->
            transactions += tx(
                20 + index.toLong(),
                ms,
                "Synthetic Bank",
                "XX1234",
                "ACME PAYROLL",
                amountPaise = 8_000_000L,
                transactionType = "credit",
            )
        }

        assertEquals(setOf(20L, 21L, 22L), regularIncomeCreditIds(transactions))
        assertEquals(listOf(20L, 21L, 22L), incomeCreditIds(transactions, emptySet(), "acme payroll"))
        assertEquals(emptyList(), incomeCreditIds(transactions, emptySet(), "synthetic own transfer"))
        assertEquals(
            listOf("acme payroll"),
            detectRegularIncomeCandidates(transactions, emptySet(), nowMs, zone).map { it.payerKey },
        )
    }

    @Test
    fun `display name masks long account numbers and trims trailing punctuation`() {
        val raw = "900000000001234 Transfer I."
        val maskedCandidate = RegularIncomeCandidate(
            payerKey = "transfer i",
            displayName = raw,
            cadence = RegularIncomeCadence.MONTHLY,
            typicalPaise = 5_000_000L,
            hitCount = 3,
            txnIds = listOf(1L, 2L, 3L),
            firstSeenMs = dateMs(2026, 10, 5),
            lastSeenMs = dateMs(2026, 12, 5),
            score = 60,
        )
        assertEquals("••1234 Transfer I", regularIncomeDisplayName(maskedCandidate))
        assertEquals("••1234 Transfer I", regularIncomeDisplayName(raw))
        assertEquals("ACME PAYROLL", regularIncomeDisplayName("ACME PAYROLL"))
        assertEquals("UPI ••1234", regularIncomeDisplayName("UPI 900000000001234"))
        assertEquals("90001234 Transfer I", regularIncomeDisplayName("90001234 Transfer I"))
    }

    @Test
    fun `labels and summary copy stay plain`() {
        assertEquals(
            listOf("salary", "family", "rent", "payout", "not_income"),
            IncomeSourceLabels.answerable,
        )
        assertEquals("Salary", IncomeSourceLabels.display("salary"))
        assertEquals("Family", IncomeSourceLabels.display("family"))
        assertEquals("Rent", IncomeSourceLabels.display("rent"))
        assertEquals("Freelance/payout", IncomeSourceLabels.display("payout"))
        assertEquals("Not income", IncomeSourceLabels.display("not_income"))
        assertEquals("Regular income: Salary", incomeSourceDetailLine("salary"))
        assertEquals("Regular income: Not income", incomeSourceDetailLine("not_income"))

        assertEquals("None yet", incomeSourcesSummary(emptyList()))
        val salary = IncomeSourceEntity("acme payroll", "salary", "ACME PAYROLL", 1L)
        val family = IncomeSourceEntity("synthetic family", "family", "Synthetic Family", 2L)
        val rent = IncomeSourceEntity("synthetic landlord", "rent", "Synthetic Landlord", 3L)
        val snoozed = IncomeSourceEntity("synthetic snoozed", null, "Synthetic Snoozed", 4L, 9L)
        assertEquals("None yet", incomeSourcesSummary(listOf(snoozed)))
        assertEquals("1 payer", incomeSourcesSummary(listOf(salary, snoozed)))
        assertEquals("3 payers", incomeSourcesSummary(listOf(salary, family, rent, snoozed)))
        assertTrue(incomeSourcesSummary(listOf(salary, family)).endsWith("payers"))
    }
}
