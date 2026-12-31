package app.track.app.ui

import app.track.app.TransactionEntity
import app.track.app.notificationSummaryTxns
import app.track.core.parser.Categories
import app.track.core.parser.LinkKinds
import app.track.core.parser.NotificationSummaries
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.util.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Property-style consistency across every personal total the app shows:
 * Home, Transactions, Insights categories, month bars, notification daily sums
 * and day groups all have to agree for arbitrary synthetic ledgers.
 */
class TotalsConsistencyPropertyTest {

    private val zone = ZoneId.of("Asia/Kolkata")
    private val october = YearMonth.of(2026, 10)
    private val november = YearMonth.of(2026, 11)
    private val december = YearMonth.of(2026, 12)
    private val january = YearMonth.of(2027, 1)
    private val spendMonths = listOf(october, november, december)
    private val allMonths = spendMonths + january
    private val businessKey = AccountKey("Synthetic Biz Bank", "3333")

    private data class Account(val entry: String, val pan: String, val card: Boolean = false, val business: Boolean = false)

    private val accounts = listOf(
        Account("Synthetic Bank A", "1111"),
        Account("Synthetic Bank B", "2222"),
        Account("Synthetic Biz Bank", "3333", business = true),
        Account("Synthetic Card", "4444", card = true),
    )

    private fun ms(month: YearMonth, day: Int, hour: Int, minute: Int): Long =
        LocalDate.of(month.year, month.monthValue, day)
            .atTime(hour, minute)
            .atZone(zone)
            .toInstant()
            .toEpochMilli()

    private class LedgerBuilder(private val seed: Int, private val zone: ZoneId) {
        val rows = ArrayList<TransactionEntity>()
        private var nextId = 1L
        private val random = Random(seed.toLong())

        fun randomMs(month: YearMonth): Long = LocalDate.of(
            month.year,
            month.monthValue,
            random.nextInt(1, 29),
        ).atTime(random.nextInt(8, 21), random.nextInt(0, 60)).atZone(zone).toInstant().toEpochMilli()

        fun add(
            account: Account,
            month: YearMonth,
            amountPaise: Long,
            transactionType: String? = if (account.card) "credit_card" else "upi",
            transactionCategory: String? = null,
            category: String? = Categories.FOOD,
            linkKind: String? = null,
            linkedTxnId: Long? = null,
            isIncome: Boolean = false,
            excludeFromExpense: Boolean = false,
            smsType: String = "transaction",
            locked: Boolean = false,
            dateMs: Long = randomMs(month),
        ): TransactionEntity {
            val id = nextId++
            val tx = TransactionEntity(
                id = id,
                smsFingerprint = "synthetic-property-$seed-$id",
                sender = "AD-SYNTHETIC",
                body = "Synthetic property ledger SMS $id",
                amountPaise = amountPaise,
                dateMs = dateMs,
                smsTimeMs = dateMs,
                smsType = smsType,
                pos = "Synthetic Merchant $id",
                pan = account.pan,
                transactionType = transactionType,
                transactionCategory = transactionCategory,
                patternUid = "synthetic-property",
                entry = account.entry,
                linkKind = linkKind,
                linkedTxnId = linkedTxnId,
                linkLockedByUser = locked,
                isIncome = isIncome,
                excludeFromExpense = excludeFromExpense,
                category = category,
                dateLockedByUser = locked,
            )
            rows += tx
            return tx
        }
    }

    private fun generateLedger(seed: Int): Triple<List<TransactionEntity>, Set<Long>, Set<Long>> {
        val builder = LedgerBuilder(seed, zone)
        val random = Random(seed.toLong() * 7919L + 17L)
        val personalA = accounts[0]
        val personalB = accounts[1]
        val business = accounts[2]
        val card = accounts[3]
        val spends = ArrayList<TransactionEntity>()

        // Spend months each have a personal spend; January is a refund-only month.
        val personalSpends = ArrayList<TransactionEntity>()
        for (month in spendMonths) {
            personalSpends += builder.add(
                account = personalA,
                month = month,
                amountPaise = 5_000L + random.nextInt(1, 40) * 1_000L,
                transactionType = "upi",
                category = Categories.FOOD,
            )
        }
        spends += personalSpends

        repeat(4 + random.nextInt(5)) {
            val account = accounts[random.nextInt(accounts.size)]
            val tx = builder.add(
                account = account,
                month = spendMonths[random.nextInt(spendMonths.size)],
                amountPaise = 1_000L + random.nextInt(1, 80) * 500L,
                transactionType = if (account.card) "credit_card" else listOf("upi", "debit_card", "imps")[random.nextInt(3)],
                category = listOf(Categories.FOOD, Categories.SHOPPING, Categories.TRANSPORT)[random.nextInt(3)],
                locked = random.nextInt(7) == 0,
            )
            spends += tx
        }

        // A guaranteed linked refund in January makes it a refund-only month.
        val januaryRefundParent = personalSpends[random.nextInt(personalSpends.size)]
        builder.add(
            account = personalA,
            month = january,
            amountPaise = 200L + random.nextInt(1, januaryRefundParent.amountPaise.toInt().coerceAtLeast(1_000)),
            transactionType = "credit",
            transactionCategory = "refund",
            category = Categories.REFUND,
            linkKind = LinkKinds.REFUND,
            linkedTxnId = januaryRefundParent.id,
            locked = random.nextInt(4) == 0,
        )

        // Person-to-person returns (linked peer_return + upi_credit) across days and months.
        repeat(2 + random.nextInt(2)) {
            val parent = spends[random.nextInt(spends.size)]
            val parentAccount = accounts.firstOrNull { it.entry == parent.entry } ?: personalA
            val returnMonth = allMonths[random.nextInt(allMonths.size)]
            val ceiling = (parent.amountPaise * 3 / 4).toInt().coerceAtLeast(100)
            builder.add(
                account = parentAccount,
                month = returnMonth,
                amountPaise = 100L + random.nextInt(ceiling),
                transactionType = "upi_credit",
                category = if (random.nextBoolean()) Categories.CREDITS else null,
                linkKind = LinkKinds.PEER_RETURN,
                linkedTxnId = parent.id,
                locked = random.nextInt(6) == 0,
            )
        }

        // Business purchases refunded/returned to personal accounts must not lower personal spends.
        repeat(1 + random.nextInt(2)) {
            val businessPurchase = builder.add(
                account = business,
                month = spendMonths[random.nextInt(spendMonths.size)],
                amountPaise = 10_000L + random.nextInt(90_000),
                transactionType = "upi",
                category = Categories.SHOPPING,
            )
            val returnViaPeer = random.nextBoolean()
            builder.add(
                account = if (random.nextBoolean()) personalA else personalB,
                month = allMonths[random.nextInt(allMonths.size)],
                amountPaise = 100L + random.nextInt(businessPurchase.amountPaise.toInt().coerceAtLeast(100)),
                transactionType = if (returnViaPeer) "upi_credit" else "credit",
                transactionCategory = if (returnViaPeer) null else "refund",
                category = if (returnViaPeer) null else Categories.REFUND,
                linkKind = if (returnViaPeer) LinkKinds.PEER_RETURN else LinkKinds.REFUND,
                linkedTxnId = businessPurchase.id,
            )
        }

        repeat(1 + random.nextInt(2)) {
            val excludedParent = builder.add(
                account = accounts[random.nextInt(3)],
                month = spendMonths[random.nextInt(spendMonths.size)],
                amountPaise = 2_000L + random.nextInt(5_000),
                excludeFromExpense = true,
                category = Categories.SHOPPING,
            )
            if (random.nextBoolean()) {
                builder.add(
                    account = personalA,
                    month = allMonths[random.nextInt(allMonths.size)],
                    amountPaise = 100L + random.nextInt(2_000),
                    transactionType = "credit",
                    transactionCategory = "refund",
                    category = Categories.REFUND,
                    linkKind = LinkKinds.REFUND,
                    linkedTxnId = excludedParent.id,
                )
            }
        }
        repeat(random.nextInt(2)) {
            builder.add(
                account = personalB,
                month = spendMonths[random.nextInt(spendMonths.size)],
                amountPaise = 1_500L,
                transactionCategory = "unconfirmed",
                category = Categories.SHOPPING,
            )
        }

        repeat(3 + random.nextInt(4)) {
            val parent = spends[random.nextInt(spends.size)]
            val parentAccount = accounts.firstOrNull { it.entry == parent.entry } ?: personalA
            val parentMonth = allMonths.firstOrNull { yearMonthOf(parent.dateMs, zone) == it } ?: december
            val linked = random.nextInt(10) < 8
            val refundMonth = if (linked && random.nextBoolean()) {
                allMonths.firstOrNull { it != parentMonth } ?: parentMonth
            } else {
                parentMonth
            }
            val amountCeiling = if (linked && random.nextInt(5) == 0) {
                (parent.amountPaise * 3 / 2).toInt().coerceAtLeast(100)
            } else {
                parent.amountPaise.toInt().coerceAtLeast(100)
            }
            val amount = 100L + random.nextInt(amountCeiling)
            if (linked) {
                builder.add(
                    account = parentAccount,
                    month = refundMonth,
                    amountPaise = amount,
                    transactionType = "credit",
                    transactionCategory = "refund",
                    category = Categories.REFUND,
                    linkKind = LinkKinds.REFUND,
                    linkedTxnId = parent.id,
                    locked = random.nextInt(4) == 0,
                )
            } else {
                builder.add(
                    account = listOf(personalA, personalB, business)[random.nextInt(3)],
                    month = spendMonths[random.nextInt(spendMonths.size)],
                    amountPaise = amount,
                    transactionType = "credit",
                    transactionCategory = "refund",
                    category = Categories.REFUND,
                )
            }
        }

        repeat(2 + random.nextInt(3)) {
            val account = accounts[random.nextInt(2)]
            builder.add(
                account = account,
                month = spendMonths[random.nextInt(spendMonths.size)],
                amountPaise = 1_000L + random.nextInt(90_000),
                transactionType = listOf("credit", "upi_credit")[random.nextInt(2)],
                category = if (random.nextBoolean()) Categories.INCOME else Categories.CREDITS,
                isIncome = random.nextBoolean(),
            )
        }

        repeat(1 + random.nextInt(2)) {
            builder.add(
                account = accounts[random.nextInt(2)],
                month = spendMonths[random.nextInt(spendMonths.size)],
                amountPaise = 500L + random.nextInt(20_000),
                transactionType = "internal_transfer",
                category = Categories.TRANSFERS,
            )
        }
        if (random.nextBoolean()) {
            val cardBill = builder.add(
                account = card,
                month = spendMonths[random.nextInt(spendMonths.size)],
                amountPaise = 20_000L + random.nextInt(50_000),
                transactionType = "card_bill_payment",
                category = Categories.TRANSFERS,
            )
            builder.add(
                account = personalA,
                month = spendMonths[random.nextInt(spendMonths.size)],
                amountPaise = cardBill.amountPaise,
                transactionType = "upi",
                category = Categories.SELF_TRANSFER,
                linkKind = LinkKinds.CARD_REPAYMENT,
                linkedTxnId = cardBill.id,
            )
        }

        repeat(1 + random.nextInt(2)) {
            builder.add(
                account = accounts[random.nextInt(2)],
                month = spendMonths[random.nextInt(spendMonths.size)],
                amountPaise = 3_000L + random.nextInt(70_000),
                transactionType = "upi",
                category = Categories.SHOPPING,
                linkKind = LinkKinds.WALLET_TOPUP,
            )
        }
        if (random.nextBoolean()) {
            val settlement = builder.add(
                account = business,
                month = spendMonths[random.nextInt(spendMonths.size)],
                amountPaise = 40_000L + random.nextInt(80_000),
                transactionType = "credit",
                transactionCategory = "phonepe_settlement",
                category = Categories.CREDITS,
            )
            builder.add(
                account = personalB,
                month = spendMonths[random.nextInt(spendMonths.size)],
                amountPaise = settlement.amountPaise,
                transactionType = "internal_transfer",
                transactionCategory = "phonepe_receipt",
                category = Categories.TRANSFERS,
                linkKind = LinkKinds.SETTLEMENT,
                linkedTxnId = settlement.id,
            )
        }

        if (random.nextBoolean()) {
            val outflow = builder.add(
                account = personalA,
                month = spendMonths[random.nextInt(spendMonths.size)],
                amountPaise = 20_000L + random.nextInt(30_000),
                transactionType = "upi",
                category = Categories.TRANSFERS,
            )
            val first = outflow.amountPaise / 2
            builder.add(
                account = personalA,
                month = spendMonths[random.nextInt(spendMonths.size)],
                amountPaise = first,
                transactionType = "upi_credit",
                category = Categories.CREDITS,
                linkKind = LinkKinds.PASS_THROUGH,
                linkedTxnId = outflow.id,
                locked = true,
            )
            builder.add(
                account = personalA,
                month = spendMonths[random.nextInt(spendMonths.size)],
                amountPaise = outflow.amountPaise - first,
                transactionType = "upi_credit",
                category = Categories.CREDITS,
                linkKind = LinkKinds.PASS_THROUGH,
                linkedTxnId = outflow.id,
                locked = true,
            )
            if (random.nextBoolean()) {
                builder.add(
                    account = personalA,
                    month = allMonths[random.nextInt(allMonths.size)],
                    amountPaise = 100L + random.nextInt(5_000),
                    transactionType = "credit",
                    transactionCategory = "refund",
                    category = Categories.REFUND,
                    linkKind = LinkKinds.REFUND,
                    linkedTxnId = outflow.id,
                )
            }
        }

        if (random.nextInt(3) == 0) {
            builder.add(
                account = personalB,
                month = spendMonths[random.nextInt(spendMonths.size)],
                amountPaise = 500L + random.nextInt(5_000),
                transactionType = null,
                smsType = "statement",
                category = Categories.UTILITIES,
            )
        }

        val all = builder.rows
        val splitExcluded = HashSet<Long>()
        val candidateIds = all.map { it.id }
        repeat(random.nextInt(4)) {
            splitExcluded += candidateIds[random.nextInt(candidateIds.size)]
        }
        // Make sure linked-refund/excluded-spend combinations appear regularly.
        val linkedParentId = all.firstOrNull {
            it.linkKind == LinkKinds.REFUND || it.linkKind == LinkKinds.PEER_RETURN
        }?.linkedTxnId
        if (linkedParentId != null && random.nextInt(3) == 0) splitExcluded += linkedParentId
        val businessTxnIds = businessAccountTxnIds(all, setOf(businessKey))
        return Triple(all, splitExcluded, businessTxnIds)
    }

    @Test
    fun `random ledgers agree across home transactions insights chart bars notifications and day groups`() {
        repeat(100) { case ->
            val seed = 20261230 + case
            val (all, splitExcluded, businessTxnIds) = generateLedger(seed)
            val base = buildLedgerBaseIndex(all, emptyMap(), emptyList(), zone)
            val summaryTxns = notificationSummaryTxns(
                transactions = all,
                excludedTransactionIds = splitExcluded,
                businessTxnIds = businessTxnIds,
            )

            var sumMonths = 0L
            for (month in allMonths) {
                val ledger = deriveFromBase(
                    base = base,
                    activeMonth = month,
                    showAllMonths = false,
                    dateFilter = DateFilter.None,
                    selectedAccounts = emptySet(),
                    cardBillingConfigs = emptyMap(),
                    businessAccountKeys = setOf(businessKey),
                    currentMonth = december,
                    zone = zone,
                    excludedTransactionIds = splitExcluded,
                )
                val home = ledger.summary.spendsPaise
                sumMonths += home

                val transactionsLedger = deriveFromBase(
                    base = base,
                    activeMonth = month,
                    showAllMonths = false,
                    dateFilter = DateFilter.None,
                    selectedAccounts = emptySet(),
                    cardBillingConfigs = emptyMap(),
                    businessAccountKeys = setOf(businessKey),
                    currentMonth = december,
                    zone = zone,
                    excludedTransactionIds = splitExcluded,
                )
                assertEquals(home, transactionsLedger.summary.spendsPaise, "transactions total seed=$seed month=$month")
                val monthBusinessIds = all.asSequence()
                    .filter {
                        it.id in businessTxnIds &&
                            isBaseLedgerTransaction(it) &&
                            yearMonthOf(it.dateMs, zone) == month
                    }
                    .map { it.id }
                    .toSet()
                assertTrue(
                    transactionsLedger.allDateAndAccountFiltered.map { it.id }.containsAll(monthBusinessIds),
                    "business rows stay listed in transactions seed=$seed month=$month",
                )
                assertTrue(
                    transactionsLedger.dateAndAccountFiltered.none { it.id in monthBusinessIds },
                    "business rows stay out of personal totals seed=$seed month=$month",
                )

                val insightsCategories = computeCategoryBreakdown(
                    items = transactionsLedger.dateAndAccountFiltered,
                    linkedChildrenByParentId = transactionsLedger.linkedChildrenByParentId,
                    excludedTransactionIds = splitExcluded,
                    excludedRefundParentIds = transactionsLedger.refundExcludedParentIds,
                )
                assertEquals(
                    home,
                    insightsCategories.sumOf { it.amountPaise },
                    "insights categories seed=$seed month=$month",
                )

                val bars = monthSpendBars(
                    transactions = all,
                    zone = zone,
                    currentMonth = december,
                    excludedTxnIds = splitExcluded,
                    businessTxnIds = businessTxnIds,
                )
                val bar = bars.firstOrNull { it.month == month }
                assertEquals(home, bar?.spendsPaise, "chart bar seed=$seed month=$month")

                val dayGroups = groupTransactionsByDay(
                    transactions = transactionsLedger.allDateAndAccountFiltered,
                    linkedChildrenByParentId = transactionsLedger.linkedChildrenByParentId,
                    zone = zone,
                    excludedTransactionIds = splitExcluded,
                    businessTransactionIds = transactionsLedger.excludedBusinessTxnIds,
                    excludedRefundParentIds = transactionsLedger.refundExcludedParentIds,
                    paidTransactionIds = emptySet(),
                )
                assertEquals(
                    home,
                    dayGroups.sumOf { it.spendsPaise },
                    "day group sum seed=$seed month=$month",
                )
                assertEquals(
                    transactionsLedger.allDateAndAccountFiltered.size,
                    dayGroups.sumOf { it.transactions.size },
                    "day groups keep every visible personal and business row seed=$seed month=$month",
                )

                var notificationMonth = 0L
                var day = month.atDay(1)
                while (YearMonth.from(day) == month) {
                    notificationMonth += NotificationSummaries.dailySummary(summaryTxns, day, zone).spentPaise
                    day = day.plusDays(1)
                }
                assertEquals(home, notificationMonth, "notification total seed=$seed month=$month")

                val weekEnd = month.atEndOfMonth()
                val weekStart = weekEnd.minusDays(6)
                val weekStartMs = weekStart.atStartOfDay(zone).toInstant().toEpochMilli()
                val weekEndMs = weekEnd.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1L
                val homeWeek = deriveFromBase(
                    base = base,
                    activeMonth = month,
                    showAllMonths = false,
                    dateFilter = DateFilter.Custom(weekStartMs, weekEndMs),
                    selectedAccounts = emptySet(),
                    cardBillingConfigs = emptyMap(),
                    businessAccountKeys = setOf(businessKey),
                    currentMonth = december,
                    zone = zone,
                    excludedTransactionIds = splitExcluded,
                ).summary.spendsPaise
                assertEquals(
                    homeWeek,
                    NotificationSummaries.weekComparison(summaryTxns, weekEnd, zone).thisWeekSpentPaise,
                    "notification week total seed=$seed weekEnd=$weekEnd",
                )
            }

            val rangeLedger = deriveFromBase(
                base = base,
                activeMonth = december,
                showAllMonths = true,
                dateFilter = DateFilter.None,
                selectedAccounts = emptySet(),
                cardBillingConfigs = emptyMap(),
                businessAccountKeys = setOf(businessKey),
                currentMonth = december,
                zone = zone,
                excludedTransactionIds = splitExcluded,
            )
            assertEquals(rangeLedger.summary.spendsPaise, sumMonths, "months sum to range seed=$seed")
            val bars = monthSpendBars(
                transactions = all,
                zone = zone,
                currentMonth = december,
                excludedTxnIds = splitExcluded,
                businessTxnIds = businessTxnIds,
            )
            assertEquals(rangeLedger.summary.spendsPaise, bars.sumOf { it.spendsPaise }, "bars sum to range seed=$seed")
        }
    }

}
