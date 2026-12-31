package app.track.core.parser

import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RegularIncomeDetectorTest {

    private val zone = ZoneId.of("Asia/Kolkata")
    private val today = LocalDate.of(2026, 12, 21)
    private val nowMs = today.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()

    private fun dateMs(date: LocalDate): Long =
        date.atTime(11, 0).atZone(zone).toInstant().toEpochMilli()

    private fun row(
        id: Long,
        date: LocalDate,
        amountPaise: Long = 5_000_000L,
        pos: String? = "ACME PAYROLL",
        type: String? = "credit",
        transactionCategory: String? = null,
        category: String? = null,
        linkKind: String? = null,
        entry: String = "Synthetic Bank",
        pan: String? = "1234",
        minutesOffset: Int = 0,
    ) = RegularIncomeRow(
        id = id,
        amountPaise = amountPaise,
        dateMs = dateMs(date) + minutesOffset * 60_000L,
        transactionType = type,
        transactionCategory = transactionCategory,
        category = category,
        pos = pos,
        entry = entry,
        pan = pan,
        linkKind = linkKind,
    )

    private fun monthlyRows(
        pos: String = "ACME PAYROLL",
        startId: Long = 1,
        amountPaise: Long = 5_000_000L,
        type: String? = "credit",
        transactionCategory: String? = null,
        category: String? = null,
        linkKind: String? = null,
        dates: List<LocalDate> = listOf(
            LocalDate.of(2026, 10, 5),
            LocalDate.of(2026, 11, 5),
            LocalDate.of(2026, 12, 5),
        ),
    ): List<RegularIncomeRow> = dates.mapIndexed { index, date ->
        row(
            id = startId + index,
            date = date,
            amountPaise = amountPaise,
            pos = pos,
            type = type,
            transactionCategory = transactionCategory,
            category = category,
            linkKind = linkKind,
        )
    }

    private fun detect(rows: List<RegularIncomeRow>) =
        RegularIncomeDetector.detect(rows, nowMs = nowMs, zone = zone)

    @Test
    fun `salary credited monthly produces a monthly candidate`() {
        val rows = listOf(
            row(1, LocalDate.of(2026, 10, 5)),
            row(2, LocalDate.of(2026, 11, 5)),
            row(3, LocalDate.of(2026, 12, 3)),
        )

        val candidates = detect(rows)

        val candidate = candidates.single()
        assertEquals("acme payroll", candidate.payerKey)
        assertEquals("ACME PAYROLL", candidate.displayName)
        assertEquals(RegularIncomeCadence.MONTHLY, candidate.cadence)
        assertEquals(5_000_000L, candidate.typicalPaise)
        assertEquals(3, candidate.hitCount)
        assertEquals(listOf(1L, 2L, 3L), candidate.txnIds)
        assertEquals(dateMs(LocalDate.of(2026, 10, 5)), candidate.firstSeenMs)
        assertEquals(dateMs(LocalDate.of(2026, 12, 3)), candidate.lastSeenMs)
        assertTrue(candidate.score > 0)
    }

    @Test
    fun `weekly payout produces a weekly candidate`() {
        val rows = listOf(
            row(11, LocalDate.of(2026, 12, 1), amountPaise = 450_000L, pos = "STRIPE INDIA PAYOUT"),
            row(12, LocalDate.of(2026, 12, 8), amountPaise = 450_000L, pos = "STRIPE INDIA PAYOUT"),
            row(13, LocalDate.of(2026, 12, 15), amountPaise = 450_000L, pos = "STRIPE INDIA PAYOUT"),
        )

        val candidate = detect(rows).single()

        assertEquals("stripe india payout", candidate.payerKey)
        assertEquals(RegularIncomeCadence.WEEKLY, candidate.cadence)
        assertEquals(450_000L, candidate.typicalPaise)
        assertEquals(3, candidate.hitCount)
        assertEquals(listOf(11L, 12L, 13L), candidate.txnIds)
    }

    @Test
    fun `monthly drift within three days is accepted and four days breaks the chain`() {
        val accepted = listOf(
            row(1, LocalDate.of(2026, 10, 5)),
            row(2, LocalDate.of(2026, 11, 2)),
            row(3, LocalDate.of(2026, 12, 1)),
        )
        assertEquals(3, detect(accepted).single().hitCount)

        val rejected = listOf(
            row(4, LocalDate.of(2026, 10, 5)),
            row(5, LocalDate.of(2026, 11, 1)),
            row(6, LocalDate.of(2026, 12, 1)),
        )
        assertTrue(detect(rejected).isEmpty())
    }

    @Test
    fun `weekly gaps accept six to eight days`() {
        val drifted = listOf(
            row(1, LocalDate.of(2026, 12, 1), pos = "Synthetic Weekly Payer"),
            row(2, LocalDate.of(2026, 12, 9), pos = "Synthetic Weekly Payer"),
            row(3, LocalDate.of(2026, 12, 15), pos = "Synthetic Weekly Payer"),
        )
        val candidate = detect(drifted).single()
        assertEquals(RegularIncomeCadence.WEEKLY, candidate.cadence)
        assertEquals(3, candidate.hitCount)

        val tooFar = listOf(
            row(4, LocalDate.of(2026, 12, 1), pos = "Synthetic Five Day Payer"),
            row(5, LocalDate.of(2026, 12, 6), pos = "Synthetic Five Day Payer"),
            row(6, LocalDate.of(2026, 12, 11), pos = "Synthetic Five Day Payer"),
        )
        assertTrue(detect(tooFar).isEmpty())
    }

    @Test
    fun `an out of band amount breaks the monthly chain`() {
        val rows = listOf(
            row(1, LocalDate.of(2026, 9, 5), amountPaise = 5_000_000L),
            row(2, LocalDate.of(2026, 10, 5), amountPaise = 5_200_000L),
            row(3, LocalDate.of(2026, 11, 5), amountPaise = 9_000_000L),
            row(4, LocalDate.of(2026, 12, 5), amountPaise = 5_100_000L),
        )
        assertTrue(detect(rows).isEmpty())
    }

    @Test
    fun `typical amount under one thousand rupees is ignored`() {
        val under = monthlyRows(amountPaise = 99_900L)
        assertTrue(detect(under).isEmpty())

        val atLimit = monthlyRows(startId = 10, amountPaise = 100_000L)
        assertEquals(100_000L, detect(atLimit).single().typicalPaise)
    }

    @Test
    fun `refunds cashback transfers card repayments settlements interest and notices are excluded`() {
        val dates = listOf(
            LocalDate.of(2026, 10, 5),
            LocalDate.of(2026, 11, 5),
            LocalDate.of(2026, 12, 5),
        )
        var nextId = 100L
        fun add(rows: MutableList<RegularIncomeRow>, build: (Long, LocalDate) -> RegularIncomeRow) {
            for (date in dates) {
                rows += build(nextId++, date)
            }
        }
        val rows = ArrayList<RegularIncomeRow>()
        add(rows) { id, date -> row(id, date, pos = "Synthetic Refund Payer", transactionCategory = "refund") }
        add(rows) { id, date -> row(id, date, pos = "Synthetic Linked Refund", linkKind = LinkKinds.REFUND) }
        add(rows) { id, date -> row(id, date, pos = "Synthetic Return Payer", linkKind = LinkKinds.PEER_RETURN) }
        add(rows) { id, date -> row(id, date, pos = "Synthetic Reward Payer", category = Categories.REWARDS) }
        add(rows) { id, date -> row(id, date, pos = "Synthetic Cashback Ops") }
        add(rows) { id, date -> row(id, date, pos = "Synthetic Self Payee", category = Categories.SELF_TRANSFER) }
        add(rows) { id, date -> row(id, date, pos = "Synthetic Self Linked", linkKind = LinkKinds.SELF_TRANSFER) }
        add(rows) { id, date -> row(id, date, pos = "Synthetic Card Repay", linkKind = LinkKinds.CARD_REPAYMENT) }
        add(rows) { id, date -> row(id, date, pos = "Synthetic Wallet Payer", linkKind = LinkKinds.WALLET_TOPUP) }
        add(rows) { id, date -> row(id, date, pos = "PhonePe Settlement", transactionCategory = "phonepe_settlement") }
        add(rows) { id, date -> row(id, date, pos = "Synthetic Receipt Payer", transactionCategory = "googlepay_receipt") }
        add(rows) { id, date -> row(id, date, pos = "Synthetic Interest Payer", category = Categories.INTEREST) }
        add(rows) { id, date -> row(id, date, pos = "Synthetic Notice Payer", linkKind = LinkKinds.DUPLICATE_NOTICE) }
        add(rows) { id, date -> row(id, date, pos = null) }
        add(rows) { id, date -> row(id, date, pos = "Synthetic Debit Payer", type = "upi") }

        assertTrue(detect(rows).isEmpty())
    }

    @Test
    fun `only two hits produce no candidate`() {
        val rows = listOf(
            row(1, LocalDate.of(2026, 11, 5)),
            row(2, LocalDate.of(2026, 12, 5)),
        )
        assertTrue(detect(rows).isEmpty())
    }

    @Test
    fun `stale payers are not suggested`() {
        val monthlyStale = listOf(
            row(1, LocalDate.of(2026, 8, 10)),
            row(2, LocalDate.of(2026, 9, 10)),
            row(3, LocalDate.of(2026, 10, 10)),
        )
        assertTrue(detect(monthlyStale).isEmpty())

        val weeklyStale = listOf(
            row(4, LocalDate.of(2026, 11, 10), pos = "Synthetic Weekly Payer"),
            row(5, LocalDate.of(2026, 11, 17), pos = "Synthetic Weekly Payer"),
            row(6, LocalDate.of(2026, 11, 24), pos = "Synthetic Weekly Payer"),
        )
        assertTrue(detect(weeklyStale).isEmpty())
    }

    @Test
    fun `monthly activity boundary is sixty two days`() {
        val atBoundary = listOf(
            row(1, LocalDate.of(2026, 8, 20)),
            row(2, LocalDate.of(2026, 9, 20)),
            row(3, LocalDate.of(2026, 10, 20)),
        )
        assertEquals(3, detect(atBoundary).single().hitCount)

        val oneDayStale = listOf(
            row(4, LocalDate.of(2026, 8, 19)),
            row(5, LocalDate.of(2026, 9, 19)),
            row(6, LocalDate.of(2026, 10, 19)),
        )
        assertTrue(detect(oneDayStale).isEmpty())
    }

    @Test
    fun `payout senders allow thirty percent variation while others stay at ten`() {
        val payout = listOf(
            row(1, LocalDate.of(2026, 10, 5), amountPaise = 4_000_000L, pos = "STRIPE PAYOUT"),
            row(2, LocalDate.of(2026, 11, 5), amountPaise = 5_000_000L, pos = "STRIPE PAYOUT"),
            row(3, LocalDate.of(2026, 12, 5), amountPaise = 4_200_000L, pos = "STRIPE PAYOUT"),
        )
        val payoutCandidate = detect(payout).single()
        assertEquals(4_200_000L, payoutCandidate.typicalPaise)
        assertEquals(3, payoutCandidate.hitCount)

        val regular = listOf(
            row(4, LocalDate.of(2026, 10, 5), amountPaise = 4_000_000L, pos = "ACME PAYROLL"),
            row(5, LocalDate.of(2026, 11, 5), amountPaise = 5_000_000L, pos = "ACME PAYROLL"),
            row(6, LocalDate.of(2026, 12, 5), amountPaise = 4_200_000L, pos = "ACME PAYROLL"),
        )
        assertTrue(detect(regular).isEmpty())
    }

    @Test
    fun `more hits and more recent activity score higher and ordering is deterministic`() {
        val sixMonths = listOf(
            LocalDate.of(2026, 7, 10),
            LocalDate.of(2026, 8, 10),
            LocalDate.of(2026, 9, 10),
            LocalDate.of(2026, 10, 10),
            LocalDate.of(2026, 11, 10),
            LocalDate.of(2026, 12, 10),
        )
        val rows = sixMonths.mapIndexed { index, date ->
            row((index + 1).toLong(), date, pos = "SYNTHETIC EMPLOYER")
        } + listOf(
            row(20, LocalDate.of(2026, 10, 1)),
            row(21, LocalDate.of(2026, 11, 1)),
            row(22, LocalDate.of(2026, 12, 1)),
        )

        val candidates = detect(rows)

        assertEquals(listOf("synthetic employer", "acme payroll"), candidates.map { it.payerKey })
        assertTrue(candidates[0].score > candidates[1].score)
        assertEquals(candidates, detect(rows.reversed()))
    }

    @Test
    fun `extra credits between monthly salary hits are skipped`() {
        val rows = listOf(
            row(1, LocalDate.of(2026, 10, 5)),
            row(2, LocalDate.of(2026, 10, 20), amountPaise = 900_000L),
            row(3, LocalDate.of(2026, 11, 5)),
            row(4, LocalDate.of(2026, 11, 26), amountPaise = 5_000_000L),
            row(5, LocalDate.of(2026, 12, 5)),
        )

        val candidate = detect(rows).single()

        assertEquals(RegularIncomeCadence.MONTHLY, candidate.cadence)
        assertEquals(3, candidate.hitCount)
        assertEquals(listOf(1L, 3L, 5L), candidate.txnIds)
        assertEquals(5_000_000L, candidate.typicalPaise)
        assertEquals(dateMs(LocalDate.of(2026, 10, 5)), candidate.firstSeenMs)
        assertEquals(dateMs(LocalDate.of(2026, 12, 5)), candidate.lastSeenMs)
    }

    @Test
    fun `monthly family ten thousand still detected with irregular small transfers in between`() {
        val pos = "SYNTHETIC FAMILY"
        val rows = listOf(
            row(1, LocalDate.of(2026, 10, 10), amountPaise = 1_000_000L, pos = pos),
            row(2, LocalDate.of(2026, 10, 18), amountPaise = 50_000L, pos = pos),
            row(3, LocalDate.of(2026, 10, 25), amountPaise = 120_000L, pos = pos),
            row(4, LocalDate.of(2026, 11, 3), amountPaise = 20_000L, pos = pos),
            row(5, LocalDate.of(2026, 11, 10), amountPaise = 1_000_000L, pos = pos),
            row(6, LocalDate.of(2026, 11, 21), amountPaise = 200_000L, pos = pos),
            row(7, LocalDate.of(2026, 11, 28), amountPaise = 30_000L, pos = pos),
            row(8, LocalDate.of(2026, 12, 2), amountPaise = 150_000L, pos = pos),
            row(9, LocalDate.of(2026, 12, 8), amountPaise = 10_000L, pos = pos),
            row(10, LocalDate.of(2026, 12, 10), amountPaise = 1_000_000L, pos = pos),
        )

        val candidate = detect(rows).single()

        assertEquals("synthetic family", candidate.payerKey)
        assertEquals(RegularIncomeCadence.MONTHLY, candidate.cadence)
        assertEquals(1_000_000L, candidate.typicalPaise)
        assertEquals(3, candidate.hitCount)
        assertEquals(listOf(1L, 5L, 10L), candidate.txnIds)
    }

    @Test
    fun `payout sender tokens match whole words only`() {
        val dates = listOf(
            LocalDate.of(2026, 10, 5),
            LocalDate.of(2026, 11, 5),
            LocalDate.of(2026, 12, 5),
        )
        val amounts = listOf(4_000_000L, 5_000_000L, 4_200_000L)
        val wiseman = dates.zip(amounts).mapIndexed { index, (date, amount) ->
            row(100L + index, date, amountPaise = amount, pos = "WISEMAN TRADERS")
        }
        assertTrue(detect(wiseman).isEmpty())

        val wise = dates.zip(amounts).mapIndexed { index, (date, amount) ->
            row(200L + index, date, amountPaise = amount, pos = "WISE PAYOUTS")
        }
        val candidate = detect(wise).single()
        assertEquals("wise payouts", candidate.payerKey)
        assertEquals(3, candidate.hitCount)
        assertEquals(4_200_000L, candidate.typicalPaise)
    }

    @Test
    fun `credit mirrored by a same-account non-credit row within ten minutes is excluded`() {
        val dates = listOf(
            LocalDate.of(2026, 10, 5),
            LocalDate.of(2026, 11, 5),
            LocalDate.of(2026, 12, 5),
        )
        fun transferCredits(startId: Long) = dates.mapIndexed { index, date ->
            row(startId + index, date, pos = "SYNTHETIC OWN TRANSFER", pan = "XX1234")
        }
        fun mirrors(
            startId: Long,
            minutesOffset: Int = 2,
            pan: String? = "XX1234",
            entry: String = "Synthetic Bank",
        ) = dates.mapIndexed { index, date ->
            row(
                startId + index,
                date,
                pos = "SYNTHETIC OWN TRANSFER",
                type = "internal_transfer",
                pan = pan,
                entry = entry,
                minutesOffset = minutesOffset,
            )
        }

        assertTrue(detect(transferCredits(1) + mirrors(10)).isEmpty())

        val mirrorOtherPan = transferCredits(20) + mirrors(30, pan = "XX9999")
        assertEquals(3, detect(mirrorOtherPan).single().hitCount)

        val mirrorUnknownPan = transferCredits(40) + mirrors(50, pan = null)
        assertTrue(detect(mirrorUnknownPan).isEmpty())

        val mirrorOtherEntry = transferCredits(60) + mirrors(70, entry = "Another Bank")
        assertEquals(3, detect(mirrorOtherEntry).single().hitCount)

        val mirrorAtTenMinutes = transferCredits(80) + mirrors(90, minutesOffset = 10)
        assertTrue(detect(mirrorAtTenMinutes).isEmpty())

        val mirrorAfterWindow = transferCredits(100) + mirrors(110, minutesOffset = 11)
        assertEquals(3, detect(mirrorAfterWindow).single().hitCount)
    }

    @Test
    fun `credit whose pos carries an account number ending in its own pan last4 is excluded`() {
        val dates = listOf(
            LocalDate.of(2026, 10, 5),
            LocalDate.of(2026, 11, 5),
            LocalDate.of(2026, 12, 5),
        )
        val flagged = dates.mapIndexed { index, date ->
            row(index + 1L, date, pos = "900000000001234 Transfer I.", pan = "XX1234")
        }
        assertTrue(detect(flagged).isEmpty())

        val otherLast4 = dates.mapIndexed { index, date ->
            row(index + 10L, date, pos = "900000000001239 Transfer I.", pan = "XX1234")
        }
        assertEquals(3, detect(otherLast4).single().hitCount)

        val shortDigits = dates.mapIndexed { index, date ->
            row(index + 20L, date, pos = "90001234 Transfer I.", pan = "XX1234")
        }
        assertEquals(3, detect(shortDigits).single().hitCount)

        val noPan = dates.mapIndexed { index, date ->
            row(index + 30L, date, pos = "900000000001234 Transfer I.", pan = null)
        }
        assertEquals(3, detect(noPan).single().hitCount)
    }

    @Test
    fun `normal monthly salary on the same account still detects with mirrored transfers present`() {
        val dates = listOf(
            LocalDate.of(2026, 10, 5),
            LocalDate.of(2026, 11, 5),
            LocalDate.of(2026, 12, 5),
        )
        val transferPos = "900000000001234 Transfer I."
        val transferCredits = dates.mapIndexed { index, date ->
            row(index + 1L, date, pos = transferPos, pan = "XX1234")
        }
        val mirrors = dates.mapIndexed { index, date ->
            row(
                index + 4L,
                date,
                pos = transferPos,
                type = "internal_transfer",
                pan = "XX1234",
                minutesOffset = 2,
            )
        }
        val salary = dates.mapIndexed { index, date ->
            row(index + 10L, date, amountPaise = 8_000_000L, pos = "ACME PAYROLL", pan = "XX1234")
        }

        val candidate = detect(transferCredits + mirrors + salary).single()

        assertEquals("acme payroll", candidate.payerKey)
        assertEquals(3, candidate.hitCount)
        assertEquals(listOf(10L, 11L, 12L), candidate.txnIds)
    }

    @Test
    fun `three distinct payers all qualifying are returned highest score first`() {
        val rows = monthlyRows(pos = "ACME PAYROLL", startId = 1) +
            monthlyRows(pos = "SYNTHETIC LANDLORD", startId = 10, dates = listOf(
                LocalDate.of(2026, 9, 2),
                LocalDate.of(2026, 10, 2),
                LocalDate.of(2026, 11, 2),
                LocalDate.of(2026, 12, 2),
            )) +
            monthlyRows(pos = "SYNTHETIC FAMILY", startId = 20, dates = listOf(
                LocalDate.of(2026, 11, 25),
                LocalDate.of(2026, 12, 1),
            ))

        val candidates = detect(rows)
        assertEquals(listOf("synthetic landlord", "acme payroll"), candidates.map { it.payerKey })

        val extraWeekly = rows + listOf(
            row(30, LocalDate.of(2026, 12, 8), amountPaise = 400_000L, pos = "UPWORK PAYOUT"),
            row(31, LocalDate.of(2026, 12, 15), amountPaise = 400_000L, pos = "UPWORK PAYOUT"),
        )
        assertNull(detect(extraWeekly).firstOrNull { it.payerKey == "upwork payout" })
    }
}
