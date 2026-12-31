package app.track.core.parser

import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BusinessAccountDetectorTest {

    private val zone = ZoneId.of("Asia/Kolkata")
    private val today = LocalDate.of(2026, 12, 17)
    private val nowMs = today.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()

    private fun dayMs(daysAgo: Long, hour: Int = 11): Long =
        today.minusDays(daysAgo).atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()

    private fun row(
        entry: String,
        pan: String?,
        daysAgo: Long,
        amountPaise: Long = 50_000L,
        type: String? = "credit",
        category: String? = null,
        pos: String? = null,
        hour: Int = 11,
    ) = BusinessAccountRow(
        entry = entry,
        pan = pan,
        dateMs = dayMs(daysAgo, hour),
        amountPaise = amountPaise,
        transactionType = type,
        transactionCategory = category,
        pos = pos,
    )

    private fun settlement(
        entry: String = "Synthetic Bank",
        pan: String? = "1234",
        daysAgo: Long,
        category: String = "phonepe_settlement",
    ) = row(
        entry = entry,
        pan = pan,
        daysAgo = daysAgo,
        amountPaise = 250_000L,
        type = "credit",
        category = category,
        pos = "Wallet Settlement",
    )

    private fun receipt(
        provider: String = "phonepe",
        daysAgo: Long,
        payer: String,
        entry: String = "PhonePe",
    ) = row(
        entry = entry,
        pan = null,
        daysAgo = daysAgo,
        amountPaise = 5_000L,
        type = "internal_transfer",
        category = "${provider}_receipt",
        pos = payer,
        hour = 18,
    )

    private fun detect(rows: List<BusinessAccountRow>) =
        BusinessAccountDetector.findCandidates(rows, nowMs = nowMs, zone = zone)

    @Test
    fun `shop with phonepe settlements on many days qualifies`() {
        val rows = (1L..12L).map { settlement(daysAgo = it) } + listOf(
            row("Synthetic Bank", "1234", daysAgo = 5, amountPaise = 300_000L, type = "credit", pos = "Synthetic Employer"),
            row("Synthetic Bank", "1234", daysAgo = 6, amountPaise = 20_000L, type = "upi", pos = "Synthetic Store"),
        )

        val candidates = detect(rows)

        assertEquals(1, candidates.size)
        val candidate = candidates.single()
        assertEquals("Synthetic Bank", candidate.entry)
        assertEquals("1234", candidate.pan)
        assertEquals(12, candidate.settlementDays)
        assertTrue(candidate.score >= 50)
        assertTrue(candidate.reasons.first().startsWith("Gets PhonePe settlements most days"))
    }

    @Test
    fun `settlement only paytm shop qualifies`() {
        val rows = (1L..10L).map {
            settlement(daysAgo = it * 2, category = "paytm_settlement")
        }

        val candidates = detect(rows)

        assertEquals(1, candidates.size)
        val candidate = candidates.single()
        assertEquals("Synthetic Bank", candidate.entry)
        assertEquals("1234", candidate.pan)
        assertTrue(candidate.reasons.first().contains("Paytm settlements"))
        assertTrue(candidate.score > 0)
    }

    @Test
    fun `salaried person with salary upi credits refunds family transfers and cheques never qualifies`() {
        val rows = buildList {
            repeat(3) { month ->
                add(
                    row(
                        "Synthetic Bank",
                        "1234",
                        daysAgo = 5L + month * 30L,
                        amountPaise = 5_000_000L,
                        type = "credit",
                        pos = "Synthetic Employer",
                    ),
                )
            }
            // A few UPI credits each month from different people.
            for (i in 0 until 12) {
                add(
                    row(
                        "Synthetic Bank",
                        "1234",
                        daysAgo = 3L + i * 7L,
                        amountPaise = 150_000L,
                        type = "upi_credit",
                        pos = "Synthetic Person $i",
                    ),
                )
            }
            // Refunds and family transfers.
            add(row("Synthetic Bank", "1234", 8, 40_000L, "credit", "refund", "Synthetic Merchant"))
            add(row("Synthetic Bank", "1234", 20, 25_000L, "upi_credit", null, "Synthetic Family"))
            // A couple of wallet settlements stay under the conservative threshold.
            add(settlement(daysAgo = 15))
            add(settlement(daysAgo = 45))
            add(settlement(daysAgo = 75))
            // Even frequent cheque payments must not qualify without a strong signal.
            for (i in 0 until 8) {
                add(
                    row(
                        "Synthetic Bank",
                        "1234",
                        daysAgo = 4L + i * 9L,
                        amountPaise = 500_000L,
                        type = "imps",
                        pos = "CLG/0000$i/Synthetic Trader",
                    ),
                )
            }
        }

        assertTrue(detect(rows).isEmpty())
    }

    @Test
    fun `seven settlement days is still below the threshold`() {
        val rows = (1L..7L).map { settlement(daysAgo = it * 3) }

        assertTrue(detect(rows).isEmpty())
    }

    @Test
    fun `small freelancer with few settlement days and few receipt days does not qualify`() {
        val rows = buildList {
            add(settlement(daysAgo = 10))
            add(settlement(daysAgo = 40))
            add(settlement(daysAgo = 70))
            add(settlement(daysAgo = 85))
            for (day in 1L..8L) {
                for (payer in 1..4) {
                    add(receipt(daysAgo = day * 4, payer = "Synthetic Payer $payer"))
                }
            }
        }

        assertTrue(detect(rows).isEmpty())
    }

    @Test
    fun `receipts on many days with many payers qualify the settlement account`() {
        val rows = buildList {
            // Below the settlement threshold, but enough to know where PhonePe settles.
            add(settlement(entry = "Synthetic Bank", pan = "5678", daysAgo = 2))
            add(settlement(entry = "Synthetic Bank", pan = "5678", daysAgo = 50))
            for (day in 1L..18L) {
                val payers = if (day % 2L == 0L) 4 else 3
                for (payer in 1..payers) {
                    add(receipt(daysAgo = day * 3, payer = "Synthetic Payer $day-$payer"))
                }
            }
        }

        val candidates = detect(rows)

        assertEquals(1, candidates.size)
        val candidate = candidates.single()
        assertEquals("Synthetic Bank", candidate.entry)
        assertEquals("5678", candidate.pan)
        assertEquals(18, candidate.receiptDays)
        assertEquals(3.5, candidate.medianPayersPerDay)
        assertTrue(candidate.reasons.first().contains("PhonePe payments from many people"))
        assertTrue(candidates.none { it.entry == "PhonePe" })
    }

    @Test
    fun `receipts without a known settlement account are never asked`() {
        val rows = (1L..20L).flatMap { day ->
            (1..4).map { payer ->
                receipt(daysAgo = day * 2, payer = "Synthetic Payer $day-$payer")
            }
        }

        assertTrue(detect(rows).isEmpty())
    }

    @Test
    fun `receipts on many days with too few payers do not qualify`() {
        val rows = buildList {
            add(settlement(daysAgo = 5))
            add(settlement(daysAgo = 40))
            for (day in 1L..20L) {
                add(receipt(daysAgo = day * 2, payer = "Synthetic Payer A"))
                add(receipt(daysAgo = day * 2, payer = "Synthetic Payer B"))
            }
        }

        assertTrue(detect(rows).isEmpty())
    }

    @Test
    fun `settlements outside the last 90 days do not count`() {
        val rows = (1L..12L).map { settlement(daysAgo = 95 + it * 3) }

        assertTrue(detect(rows).isEmpty())
    }

    @Test
    fun `multiple settlement accounts for one provider leave receipts unattributed`() {
        val rows = buildList {
            add(settlement(entry = "Synthetic Bank", pan = "1111", daysAgo = 2))
            add(settlement(entry = "Synthetic Bank", pan = "1111", daysAgo = 40))
            add(settlement(entry = "Other Bank", pan = "2222", daysAgo = 3))
            add(settlement(entry = "Other Bank", pan = "2222", daysAgo = 41))
            for (day in 1L..20L) {
                for (payer in 1..4) {
                    add(receipt(daysAgo = day * 2, payer = "Synthetic Payer $day-$payer"))
                }
            }
        }

        assertTrue(detect(rows).isEmpty())
    }

    @Test
    fun `frequent clearing payments add a supporting reason and score`() {
        val settlementOnly = (1L..8L).map { settlement(daysAgo = it * 2) }
        val withClearing = settlementOnly + (0L until 6L).map { i ->
            row(
                entry = "Synthetic Bank",
                pan = "1234",
                daysAgo = 3L + i * 7L,
                amountPaise = 450_000L,
                type = "imps",
                pos = "Cheque Number 00000$i",
            )
        }

        val plain = detect(settlementOnly).single()
        val supported = detect(withClearing).single()

        assertFalse(plain.reasons.any { it.contains("cheque") })
        assertTrue(supported.reasons.any { it.contains("cheque or clearing") })
        assertTrue(supported.score > plain.score)
    }

    @Test
    fun `clearing payments alone never qualify an account`() {
        val rows = (0L until 15L).map { i ->
            row(
                entry = "Synthetic Bank",
                pan = "1234",
                daysAgo = 2L + i * 5L,
                amountPaise = 400_000L,
                type = "imps",
                pos = "BY CLG INST 0000$i Synthetic Trader",
            )
        }

        assertTrue(detect(rows).isEmpty())
    }

    private fun directCredits(days: Int, payersPerDay: Int, pos: (Int, Int) -> String) =
        (1..days).flatMap { day ->
            (1..payersPerDay).map { payer ->
                row("Synthetic Bank", "1234", daysAgo = day * 3L, type = "upi_credit", pos = pos(day, payer))
            }
        }

    @Test
    fun `shop paid straight into the bank by many people qualifies`() {
        val candidate = detect(directCredits(days = 24, payersPerDay = 3) { day, n -> "Buyer ${'A' + day} ${'A' + n}" }).single()

        assertEquals("1234", candidate.pan)
        assertEquals("Gets payments from many different people", candidate.reasons.first())
    }

    @Test
    fun `the same few people paying often do not qualify`() {
        assertTrue(detect(directCredits(days = 28, payersPerDay = 4) { _, n -> "Flatmate ${'A' + n}" }).isEmpty())
    }

    @Test
    fun `one new person a day does not qualify without busy days`() {
        val rows = (1..45).map { day ->
            row("Synthetic Bank", "1234", daysAgo = day.toLong(), type = "upi_credit", pos = "Buyer ${'A' + day / 26} ${'A' + day % 26}")
        }

        assertTrue(detect(rows).isEmpty())
    }

    @Test
    fun `changing reference numbers do not make one payer look like many`() {
        val rows = directCredits(days = 28, payersPerDay = 4) { day, n -> "NEFT ${100_000 + day * 10 + n} Synthetic Employer" }

        assertTrue(detect(rows).isEmpty())
    }

    @Test
    fun `refunds and cashback from many shops do not qualify`() {
        val rows = directCredits(days = 24, payersPerDay = 3) { day, n -> "Shop ${'A' + day} ${'A' + n}" }
            .mapIndexed { i, row -> row.copy(transactionCategory = if (i % 2 == 0) "refund" else "cashback") }

        assertTrue(detect(rows).isEmpty())
    }

    @Test
    fun `regular payment gateway payouts qualify`() {
        val rows = (1L..8L).map { row("Synthetic Bank", "1234", daysAgo = it * 7, pos = "RAZORPAY PAYMENTS PVT LTD") }

        assertEquals("Gets regular payouts from Razorpay", detect(rows).single().reasons.first())
        assertTrue(detect(rows.drop(1)).isEmpty())
    }
}
