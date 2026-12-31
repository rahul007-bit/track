package app.track.app.ui

import app.track.app.BillAlertPaidEntity
import app.track.app.TransactionEntity
import app.track.app.toLinkable
import app.track.core.parser.Categories
import app.track.core.parser.LinkEngine
import app.track.core.parser.LinkKinds
import app.track.core.parser.LinkProposal
import app.track.core.parser.PaymentNotifications
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FormattersTest {

    private val zone = ZoneId.of("Asia/Kolkata")

    private fun ms(year: Int, month: Int, day: Int, hour: Int = 12, minute: Int = 0): Long =
        LocalDate.of(year, month, day).atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()

    private fun tx(
        id: Long,
        amountPaise: Long,
        dateMs: Long = ms(2026, 12, 5),
        smsTimeMs: Long = 0L,
        pos: String = "Synthetic Merchant $id",
        entry: String = "Test Bank",
        pan: String? = null,
        networkReferenceId: String? = null,
        smsType: String = "transaction",
        transactionType: String? = "upi",
        transactionCategory: String? = null,
        category: String? = Categories.FOOD,
        linkedTxnId: Long? = null,
        linkKind: String? = null,
        isIncome: Boolean = false,
        excludeFromExpense: Boolean = false,
    ) = TransactionEntity(
        id = id,
        smsFingerprint = "synthetic-$id",
        sender = "AD-TEST",
        body = "Synthetic test SMS $id",
        amountPaise = amountPaise,
        dateMs = dateMs,
        smsTimeMs = smsTimeMs,
        smsType = smsType,
        pos = pos,
        pan = pan,
        networkReferenceId = networkReferenceId,
        transactionType = transactionType,
        transactionCategory = transactionCategory,
        patternUid = "synthetic-pattern",
        entry = entry,
        linkedTxnId = linkedTxnId,
        linkKind = linkKind,
        isIncome = isIncome,
        excludeFromExpense = excludeFromExpense,
        category = category,
    )

    private fun childrenByParentId(items: List<TransactionEntity>): Map<Long, List<TransactionEntity>> =
        items.filter { it.linkedTxnId != null }.groupBy { it.linkedTxnId!! }

    @Test
    fun p2pTransfersSpendStaysInSpendsButSelfTransferIsExcluded() {
        val p2p = tx(1, 100_000, category = Categories.TRANSFERS, pos = "Synthetic Person")
        val selfDebit = tx(2, 200_000, category = Categories.SELF_TRANSFER, pos = "Synthetic Own Account")
        val selfCredit = tx(
            3,
            200_000,
            transactionType = "credit",
            category = Categories.SELF_TRANSFER,
            pos = "Synthetic Own Account",
        )
        val items = listOf(p2p, selfDebit, selfCredit)
        val children = childrenByParentId(items)

        val summary = summarizeTransactions(items, children)

        assertEquals(100_000L, summary.spendsPaise)
        assertEquals(0L, summary.incomePaise)
        assertEquals(0L, summary.creditsPaise)
        assertEquals(400_000L, summary.transfersPaise)
        assertEquals(TxKind.SPEND, classifyTx(p2p))
        assertTrue(isCountedAsSpend(p2p))
        assertEquals(TxKind.TRANSFER, classifyTx(selfDebit))
        assertFalse(isCountedAsSpend(selfDebit))
        assertEquals(TxKind.TRANSFER, classifyTx(selfCredit))
        assertEquals(
            listOf(CategorySpendSummary(Categories.TRANSFERS, 100_000L, 1, 100)),
            computeCategoryBreakdown(items, children),
        )
    }

    @Test
    fun sharedRefSelfTransferPairStaysOutOfSpendsAndCredits() {
        val t0 = ms(2026, 12, 5, 10, 0)
        val debit = tx(
            1,
            100_000,
            dateMs = t0,
            pos = "Sample Person",
            entry = "Synthetic Bank A",
            pan = "1111",
            networkReferenceId = "900000000001",
            transactionType = "upi",
            category = null,
        )
        val credit = tx(
            2,
            100_000,
            dateMs = t0 + 20_000,
            pos = "Synthetic Credit",
            entry = "Synthetic Bank B",
            pan = "2222",
            networkReferenceId = "900000000001",
            transactionType = "credit",
            category = Categories.CREDITS,
        )

        assertEquals(
            listOf(LinkProposal(sourceId = 1, targetId = 2, kind = LinkKinds.SELF_TRANSFER)),
            LinkEngine.findLinks(listOf(debit.toLinkable(), credit.toLinkable())),
        )

        val linked = listOf(
            debit.copy(
                category = Categories.SELF_TRANSFER,
                linkedTxnId = credit.id,
                linkKind = LinkKinds.SELF_TRANSFER,
            ),
            credit.copy(
                category = Categories.SELF_TRANSFER,
                linkedTxnId = debit.id,
                linkKind = LinkKinds.SELF_TRANSFER,
            ),
        )
        val summary = summarizeTransactions(linked, childrenByParentId(linked))
        assertEquals(0L, summary.spendsPaise)
        assertEquals(0L, summary.creditsPaise)
        assertEquals(0L, summary.incomePaise)
        // Both sides of a SELF_TRANSFER pair are transfer rows; the pair counts once.
        assertEquals(100_000L, summary.transfersPaise)
        assertEquals(TxKind.TRANSFER, classifyTx(linked[0]))
        assertEquals(TxKind.TRANSFER, classifyTx(linked[1]))
    }

    @Test
    fun linkedSelfTransferPairCountsOnceInTotalAndBreakdownItems() {
        val debit = tx(
            1,
            150_000,
            entry = "Synthetic Bank A",
            pan = "1111",
            category = Categories.SELF_TRANSFER,
            linkKind = LinkKinds.SELF_TRANSFER,
            linkedTxnId = 2L,
        )
        val credit = tx(
            2,
            150_000,
            entry = "Synthetic Bank B",
            pan = "2222",
            transactionType = "credit",
            category = Categories.SELF_TRANSFER,
            linkKind = LinkKinds.SELF_TRANSFER,
            linkedTxnId = 1L,
        )
        val spend = tx(3, 40_000, pos = "Synthetic Grocer")
        val income = tx(4, 100_000, transactionType = "credit", isIncome = true, category = Categories.INCOME)
        val items = listOf(debit, credit, spend, income)
        val children = childrenByParentId(items)

        val breakdown = summarizeTransactionsBreakdown(items, children)

        assertEquals(150_000L, breakdown.summary.transfersPaise)
        assertEquals(listOf(1L), breakdown.transferItems.map { it.id })
        assertEquals(breakdown.summary.transfersPaise, breakdown.transferItems.sumOf { it.amountPaise })
        assertEquals(1, breakdown.transferItems.size)
        assertEquals(40_000L, breakdown.summary.spendsPaise)
        assertEquals(100_000L, breakdown.summary.incomePaise)
        assertEquals(0L, breakdown.summary.creditsPaise)
    }

    @Test
    fun oneDirectionalSelfTransferLinkCountsParentAndChildOnce() {
        val parent = tx(1, 90_000, entry = "Synthetic Bank A", category = Categories.SELF_TRANSFER)
        val child = tx(
            2,
            90_000,
            entry = "Synthetic Bank B",
            transactionType = "credit",
            category = Categories.SELF_TRANSFER,
            linkedTxnId = parent.id,
            linkKind = LinkKinds.SELF_TRANSFER,
        )
        val items = listOf(parent, child)
        val children = childrenByParentId(items)

        val breakdown = summarizeTransactionsBreakdown(items, children)

        assertEquals(90_000L, breakdown.summary.transfersPaise)
        assertEquals(listOf(1L), breakdown.transferItems.map { it.id })
        assertEquals(breakdown.summary.transfersPaise, breakdown.transferItems.sumOf { it.amountPaise })
        assertEquals(0L, breakdown.summary.spendsPaise)
    }

    @Test
    fun oneSidedSelfTransferStillCountsOnceWhenOtherSideIsFilteredOut() {
        val debit = tx(
            1,
            150_000,
            entry = "Synthetic Bank A",
            pan = "1111",
            category = Categories.SELF_TRANSFER,
            linkKind = LinkKinds.SELF_TRANSFER,
            linkedTxnId = 2L,
        )
        val credit = tx(
            2,
            150_000,
            entry = "Synthetic Bank B",
            pan = "2222",
            transactionType = "credit",
            category = Categories.SELF_TRANSFER,
            linkKind = LinkKinds.SELF_TRANSFER,
            linkedTxnId = 1L,
        )
        val items = listOf(debit, credit)

        val debitOnly = deriveLedger(
            transactions = items,
            activeMonth = YearMonth.of(2026, 12),
            showAllMonths = false,
            dateFilter = DateFilter.None,
            selectedAccounts = setOf(AccountFilterOption.Source("Synthetic Bank A")),
            cardBillingConfigs = emptyMap(),
            markers = emptyList(),
            currentMonth = YearMonth.of(2026, 12),
        )
        val creditOnly = deriveLedger(
            transactions = items,
            activeMonth = YearMonth.of(2026, 12),
            showAllMonths = false,
            dateFilter = DateFilter.None,
            selectedAccounts = setOf(AccountFilterOption.Source("Synthetic Bank B")),
            cardBillingConfigs = emptyMap(),
            markers = emptyList(),
            currentMonth = YearMonth.of(2026, 12),
        )

        assertEquals(listOf(1L), debitOnly.dateAndAccountFiltered.map { it.id })
        assertEquals(150_000L, debitOnly.summary.transfersPaise)
        assertEquals(listOf(1L), debitOnly.summaryBreakdown.transferItems.map { it.id })
        assertEquals(listOf(2L), creditOnly.dateAndAccountFiltered.map { it.id })
        assertEquals(150_000L, creditOnly.summary.transfersPaise)
        assertEquals(listOf(2L), creditOnly.summaryBreakdown.transferItems.map { it.id })
    }

    @Test
    fun selfTransferPairAcrossMonthsCountsEachSideOnce() {
        val decemberDebit = tx(
            1,
            150_000,
            dateMs = ms(2026, 12, 31, 23, 30),
            entry = "Synthetic Bank A",
            pan = "1111",
            category = Categories.SELF_TRANSFER,
            linkKind = LinkKinds.SELF_TRANSFER,
            linkedTxnId = 2L,
        )
        val januaryCredit = tx(
            2,
            150_000,
            dateMs = ms(2027, 1, 1, 0, 10),
            entry = "Synthetic Bank B",
            pan = "2222",
            transactionType = "credit",
            category = Categories.SELF_TRANSFER,
            linkKind = LinkKinds.SELF_TRANSFER,
            linkedTxnId = 1L,
        )
        val items = listOf(decemberDebit, januaryCredit)

        fun deriveMonth(month: YearMonth, showAll: Boolean = false): LedgerDerived = deriveLedger(
            transactions = items,
            activeMonth = month,
            showAllMonths = showAll,
            dateFilter = DateFilter.None,
            selectedAccounts = emptySet(),
            cardBillingConfigs = emptyMap(),
            markers = emptyList(),
            currentMonth = YearMonth.of(2026, 12),
        )

        val december = deriveMonth(YearMonth.of(2026, 12))
        val january = deriveMonth(YearMonth.of(2027, 1))
        val allMonths = deriveMonth(YearMonth.of(2026, 12), showAll = true)

        assertEquals(listOf(1L), december.dateAndAccountFiltered.map { it.id })
        assertEquals(150_000L, december.summary.transfersPaise)
        assertEquals(listOf(1L), december.summaryBreakdown.transferItems.map { it.id })
        assertEquals(listOf(2L), january.dateAndAccountFiltered.map { it.id })
        assertEquals(150_000L, january.summary.transfersPaise)
        assertEquals(listOf(2L), january.summaryBreakdown.transferItems.map { it.id })
        assertEquals(setOf(1L, 2L), allMonths.dateAndAccountFiltered.map { it.id }.toSet())
        assertEquals(150_000L, allMonths.summary.transfersPaise)
        assertEquals(listOf(1L), allMonths.summaryBreakdown.transferItems.map { it.id })
    }

    @Test
    fun unlinkedTransfersKeepCountingPerRow() {
        val selfDebit = tx(1, 50_000, category = Categories.SELF_TRANSFER, entry = "Synthetic Bank A")
        val selfCredit = tx(
            2,
            50_000,
            transactionType = "credit",
            category = Categories.SELF_TRANSFER,
            entry = "Synthetic Bank B",
        )
        val internalTransfer = tx(3, 30_000, transactionType = "internal_transfer", category = Categories.TRANSFERS)
        val p2p = tx(4, 10_000, category = Categories.TRANSFERS, pos = "Synthetic Person")
        val items = listOf(selfDebit, selfCredit, internalTransfer, p2p)
        val children = childrenByParentId(items)

        val breakdown = summarizeTransactionsBreakdown(items, children)

        assertEquals(130_000L, breakdown.summary.transfersPaise)
        assertEquals(setOf(1L, 2L, 3L), breakdown.transferItems.map { it.id }.toSet())
        assertEquals(breakdown.summary.transfersPaise, breakdown.transferItems.sumOf { it.amountPaise })
        assertEquals(10_000L, breakdown.summary.spendsPaise)
    }

    @Test
    fun addingLinkedSelfTransferPairLeavesSpendsAndIncomeUnchanged() {
        val spend = tx(1, 25_000, pos = "Synthetic Cafe")
        val income = tx(2, 60_000, transactionType = "credit", isIncome = true, category = Categories.INCOME)
        val p2p = tx(3, 10_000, category = Categories.TRANSFERS, pos = "Synthetic Person")
        val baseItems = listOf(spend, income, p2p)
        val debit = tx(
            4,
            80_000,
            entry = "Synthetic Bank A",
            category = Categories.SELF_TRANSFER,
            linkKind = LinkKinds.SELF_TRANSFER,
            linkedTxnId = 5L,
        )
        val credit = tx(
            5,
            80_000,
            entry = "Synthetic Bank B",
            transactionType = "credit",
            category = Categories.SELF_TRANSFER,
            linkKind = LinkKinds.SELF_TRANSFER,
            linkedTxnId = 4L,
        )
        val withPair = baseItems + listOf(debit, credit)

        val base = summarizeTransactions(baseItems, childrenByParentId(baseItems))
        val paired = summarizeTransactions(withPair, childrenByParentId(withPair))

        assertEquals(base.spendsPaise, paired.spendsPaise)
        assertEquals(base.incomePaise, paired.incomePaise)
        assertEquals(base.creditsPaise, paired.creditsPaise)
        assertEquals(base.billCount, paired.billCount)
        assertEquals(base.transfersPaise + 80_000L, paired.transfersPaise)
    }

    @Test
    fun linkedRefundNetsVisibleParentOnceInSummaryAndCategories() {
        val parent = tx(1, 500_000, pos = "Synthetic Store")
        val refund = tx(
            2,
            125_000,
            transactionType = "credit",
            transactionCategory = "refund",
            category = Categories.REFUND,
            linkedTxnId = parent.id,
            linkKind = LinkKinds.REFUND,
            pos = "Synthetic Store",
        )
        val items = listOf(parent, refund)
        val children = childrenByParentId(items)

        val summary = summarizeTransactions(items, children)

        assertEquals(375_000L, summary.spendsPaise)
        assertEquals(125_000L, summary.savedByLinksPaise)
        assertEquals(0L, summary.incomePaise)
        assertEquals(0L, summary.creditsPaise)
        assertEquals(375_000L, netSpendPaise(parent, children))
        assertEquals(0L, netSpendPaise(refund, children))
        assertEquals(
            listOf(CategorySpendSummary(Categories.FOOD, 375_000L, 1, 100)),
            computeCategoryBreakdown(items, children),
        )
    }

    @Test
    fun railwayWalletRefundNetsSpendAndStaysOutOfTransfers() {
        val spend = tx(
            1,
            123_450,
            pos = "IRCTC RWallet",
            entry = "Indian Railways",
            transactionType = "wallet",
            category = Categories.TRANSPORT,
        )
        val refund = tx(
            2,
            123_450,
            pos = "IRCTC RWallet",
            entry = "Indian Railways",
            transactionType = "internal_transfer",
            category = Categories.REFUND,
            linkedTxnId = spend.id,
            linkKind = LinkKinds.REFUND,
        )
        val items = listOf(spend, refund)
        val children = childrenByParentId(items)

        assertEquals(0L, netSpendPaise(spend, children))
        assertEquals(TxKind.CREDIT, classifyTx(refund))
        assertEquals("Refund", friendlyTypeLabel(refund))

        val summary = summarizeTransactions(items, children)
        assertEquals(0L, summary.spendsPaise)
        assertEquals(0L, summary.transfersPaise)
        assertEquals(0L, summary.incomePaise)
        assertEquals(0L, summary.creditsPaise)
        assertEquals(123_450L, summary.savedByLinksPaise)
    }

    @Test
    fun refundWithParentOutsideViewReducesSpendsAndShowsNegativeRefundRow() {
        val food = tx(1, 60_000, pos = "Synthetic Grocer")
        val transport = tx(2, 40_000, category = Categories.TRANSPORT, pos = "Synthetic Cabs")
        val refund = tx(
            3,
            12_000,
            transactionType = "credit",
            transactionCategory = "refund",
            category = Categories.REFUND,
            linkedTxnId = 99,
            pos = "Synthetic Grocer",
        )
        val items = listOf(food, transport, refund)
        val children = childrenByParentId(items)

        val summary = summarizeTransactions(items, children)

        assertEquals(88_000L, summary.spendsPaise)
        assertEquals(12_000L, summary.savedByLinksPaise)
        assertEquals(0L, summary.incomePaise)
        assertEquals(0L, summary.creditsPaise)
        assertEquals(0L, summary.transfersPaise)

        val breakdown = computeCategoryBreakdown(items, children)
        assertEquals(
            listOf(Categories.FOOD, Categories.TRANSPORT, Categories.REFUND),
            breakdown.map { it.category },
        )
        assertEquals(88_000L, breakdown.sumOf { it.amountPaise })
        val rows = breakdown.associateBy { it.category }
        assertEquals(CategorySpendSummary(Categories.FOOD, 60_000L, 1, 68), rows[Categories.FOOD])
        assertEquals(CategorySpendSummary(Categories.TRANSPORT, 40_000L, 1, 45), rows[Categories.TRANSPORT])
        assertEquals(CategorySpendSummary(Categories.REFUND, -12_000L, 1, 0), rows[Categories.REFUND])
    }

    @Test
    fun unlinkedRefundReducesSpendsExactlyOnce() {
        val spend = tx(1, 50_000, pos = "Synthetic Cafe")
        val refund = tx(
            2,
            12_500,
            transactionType = "credit",
            transactionCategory = "refund",
            category = Categories.REFUND,
            linkedTxnId = null,
            pos = "Synthetic Cafe",
        )
        val items = listOf(spend, refund)
        val children = childrenByParentId(items)

        val summary = summarizeTransactions(items, children)

        assertEquals(37_500L, summary.spendsPaise)
        assertEquals(12_500L, summary.savedByLinksPaise)
        assertEquals(0L, summary.incomePaise)
        assertEquals(0L, summary.creditsPaise)

        val rows = computeCategoryBreakdown(items, children).associateBy { it.category }
        assertEquals(CategorySpendSummary(Categories.FOOD, 50_000L, 1, 133), rows[Categories.FOOD])
        assertEquals(CategorySpendSummary(Categories.REFUND, -12_500L, 1, 0), rows[Categories.REFUND])
        assertEquals(37_500L, rows.values.sumOf { it.amountPaise })
    }

    @Test
    fun duplicateNoticeNeverContributesToTotalsOrCategories() {
        val parent = tx(1, 80_000, pos = "Synthetic Merchant")
        val notice = tx(
            2,
            80_000,
            transactionType = "upi",
            category = Categories.SHOPPING,
            linkedTxnId = parent.id,
            linkKind = LinkKinds.DUPLICATE_NOTICE,
            pos = "Synthetic Merchant",
        )
        val items = listOf(parent, notice)
        val children = childrenByParentId(items)

        assertEquals(0L, netSpendPaise(notice, children))

        val summary = summarizeTransactions(items, children)
        assertEquals(80_000L, summary.spendsPaise)
        assertEquals(0L, summary.incomePaise)
        assertEquals(0L, summary.creditsPaise)
        assertEquals(0L, summary.savedByLinksPaise)
        assertEquals(0L, summary.transfersPaise)
        assertEquals(0, summary.billCount)
        assertEquals(
            listOf(CategorySpendSummary(Categories.FOOD, 80_000L, 1, 100)),
            computeCategoryBreakdown(items, children),
        )
    }

    @Test
    fun sortsByCalendarDateThenSmsTimeThenId() {
        val nextDay = tx(1, 1_000, dateMs = ms(2026, 12, 6, 0, 10), pos = "Synthetic Next Day")
        val sameDayLaterSms = tx(
            2,
            1_000,
            dateMs = ms(2026, 12, 5, 9, 30),
            smsTimeMs = ms(2026, 12, 5, 18, 0),
            pos = "Synthetic Sms Time",
        )
        val sameDayEarlier = tx(4, 1_000, dateMs = ms(2026, 12, 5, 10, 5), pos = "Synthetic Earlier")
        val sameDayEarlierHigherId = tx(5, 1_000, dateMs = ms(2026, 12, 5, 10, 5), pos = "Synthetic Same Time")
        val previousDay = tx(
            3,
            1_000,
            dateMs = ms(2026, 12, 4, 23, 50),
            smsTimeMs = ms(2026, 12, 4, 23, 55),
            pos = "Synthetic Previous Day",
        )
        val items = listOf(sameDayEarlier, previousDay, sameDayLaterSms, nextDay, sameDayEarlierHigherId)

        assertEquals(
            listOf(1L, 2L, 5L, 4L, 3L),
            sortTransactionsNewestFirst(items, zone).map { it.id },
        )
    }

    @Test
    fun classifyAndSpendCountingEdgeCases() {
        val unconfirmed = tx(1, 10_000, transactionCategory = "unconfirmed")
        val excluded = tx(2, 10_000, excludeFromExpense = true)
        val statement = tx(3, 10_000, smsType = "statement", category = Categories.UTILITIES)
        val upcoming = tx(4, 10_000, transactionCategory = "upcoming")
        val billPay = tx(5, 10_000, transactionType = "bill_pay")
        val cardRepayment = tx(6, 10_000, transactionType = "card_bill_payment")
        val selfLink = tx(7, 10_000, linkKind = LinkKinds.SELF_TRANSFER)
        val upiCredit = tx(8, 10_000, transactionType = "upi_credit", category = Categories.CREDITS)
        val incomeCredit = tx(9, 10_000, transactionType = "credit", isIncome = true, category = Categories.INCOME)
        val refund = tx(
            10,
            10_000,
            transactionType = "credit",
            transactionCategory = "refund",
            category = Categories.REFUND,
        )

        assertEquals(TxKind.SPEND, classifyTx(unconfirmed))
        assertFalse(isCountedAsSpend(unconfirmed))
        assertFalse(isSpendCandidateForExclude(unconfirmed))

        assertEquals(TxKind.SPEND, classifyTx(excluded))
        assertFalse(isCountedAsSpend(excluded))
        assertTrue(isSpendCandidateForExclude(excluded))

        assertEquals(TxKind.BILL, classifyTx(statement))
        assertEquals(TxKind.BILL, classifyTx(upcoming))
        assertEquals(TxKind.BILL, classifyTx(billPay))
        assertEquals(TxKind.TRANSFER, classifyTx(cardRepayment))
        assertEquals(TxKind.TRANSFER, classifyTx(selfLink))
        assertEquals(TxKind.CREDIT, classifyTx(upiCredit))
        assertEquals(TxKind.INCOME, classifyTx(incomeCredit))
        assertEquals(TxKind.CREDIT, classifyTx(refund))
        assertFalse(isCountedAsSpend(refund))

        assertTrue(isCreditCandidateForIncome(upiCredit))
        assertTrue(isCreditCandidateForIncome(refund))
        assertFalse(isCreditCandidateForIncome(excluded))
    }

    @Test
    fun summaryIgnoresUnconfirmedAndExcludedSpends() {
        val counted = tx(1, 30_000, pos = "Synthetic Counted")
        val unconfirmed = tx(2, 10_000, transactionCategory = "unconfirmed", pos = "Synthetic Unconfirmed")
        val excluded = tx(3, 5_000, excludeFromExpense = true, pos = "Synthetic Excluded")
        val items = listOf(counted, unconfirmed, excluded)
        val children = childrenByParentId(items)

        val summary = summarizeTransactions(items, children)

        assertEquals(30_000L, summary.spendsPaise)
        assertEquals(0L, summary.incomePaise)
        assertEquals(0L, summary.creditsPaise)
        assertEquals(
            listOf(CategorySpendSummary(Categories.FOOD, 30_000L, 1, 100)),
            computeCategoryBreakdown(items, children),
        )
    }

    @Test
    fun summaryExcludesPaidAndAutopayResolvedBillsFromBillCount() {
        val unpaidStatement = tx(1, 10_000, smsType = "statement")
        val openUpcoming = tx(2, 5_000, transactionCategory = "upcoming")
        val paidAutopayAlert = tx(3, 5_000, transactionCategory = "upcoming", linkKind = LinkKinds.AUTOPAY_ALERT)
        val settledStatement = tx(4, 10_000, smsType = "statement", linkKind = LinkKinds.BILL_SETTLED)
        val items = listOf(unpaidStatement, openUpcoming, paidAutopayAlert, settledStatement)

        val summary = summarizeTransactions(items, childrenByParentId(items))

        assertEquals(2, summary.billCount)
    }

    @Test
    fun manualPaidMarkersExcludeStatementsAndUpcomingBillsFromBillCount() {
        val paidStatement = tx(1, 250_000, smsType = "statement", pos = "Synthetic Card Bill")
        val paidUpcoming = tx(2, 79_900, transactionCategory = "upcoming", pos = "Synthetic Broadband")
        val openStatement = tx(3, 120_000, smsType = "statement", pos = "Synthetic Electricity")
        val ordinarySpend = tx(4, 30_000, pos = "Synthetic Grocer")
        val items = listOf(paidStatement, paidUpcoming, openStatement, ordinarySpend)
        val children = childrenByParentId(items)

        val withoutMarkers = summarizeTransactions(items, children)
        assertEquals(3, withoutMarkers.billCount)
        assertEquals(30_000L, withoutMarkers.spendsPaise)

        val withMarkers = summarizeTransactions(items, children, paidTransactionIds = setOf(1L, 2L))
        assertEquals(1, withMarkers.billCount)
        assertEquals(withoutMarkers.copy(billCount = 1), withMarkers)

        val markerOnSpend = summarizeTransactions(items, children, paidTransactionIds = setOf(4L))
        assertEquals(3, markerOnSpend.billCount)
        assertEquals(withoutMarkers, markerOnSpend)
    }

    @Test
    fun summaryBreakdownTracksGrossRefundsExcludedAndSources() {
        val spend = tx(1, 50_000, pos = "Synthetic Store")
        val linkedRefund = tx(
            2,
            12_000,
            transactionType = "credit",
            transactionCategory = "refund",
            linkKind = LinkKinds.REFUND,
            linkedTxnId = 1L,
            pos = "Synthetic Store",
        )
        val unlinkedRefund = tx(
            3,
            5_000,
            transactionType = "credit",
            transactionCategory = "refund",
            pos = "Synthetic Airline",
        )
        val excluded = tx(4, 9_000, excludeFromExpense = true, pos = "Synthetic Excluded")
        val credit = tx(5, 25_000, transactionType = "upi_credit", pos = "Synthetic Friend")
        val income = tx(6, 100_000, transactionType = "credit", isIncome = true, pos = "Synthetic Payroll")
        val transfer = tx(7, 40_000, transactionType = "internal_transfer", pos = "Synthetic Vault")
        val bill = tx(8, 30_000, smsType = "statement", pos = "Synthetic Utility")
        val items = listOf(spend, linkedRefund, unlinkedRefund, excluded, credit, income, transfer, bill)
        val children = childrenByParentId(items)

        val breakdown = summarizeTransactionsBreakdown(items, children)

        assertEquals(50_000L, breakdown.grossSpendsPaise)
        assertEquals(12_000L, breakdown.linkedRefundOffsetsPaise)
        assertEquals(5_000L, breakdown.unlinkedRefundOffsetsPaise)
        assertEquals(9_000L, breakdown.excludedSpendsPaise)
        assertEquals(33_000L, breakdown.summary.spendsPaise)
        assertEquals(100_000L, breakdown.summary.incomePaise)
        assertEquals(25_000L, breakdown.summary.creditsPaise)
        assertEquals(17_000L, breakdown.summary.savedByLinksPaise)
        assertEquals(40_000L, breakdown.summary.transfersPaise)
        assertEquals(1, breakdown.summary.billCount)
        assertEquals(listOf(1L), breakdown.spendItems.map { it.id })
        assertEquals(setOf(2L, 3L), breakdown.refundItems.map { it.id }.toSet())
        assertEquals(listOf(5L), breakdown.creditItems.map { it.id })
        assertEquals(listOf(6L), breakdown.incomeItems.map { it.id })
        assertEquals(listOf(7L), breakdown.transferItems.map { it.id })
        assertEquals(listOf(8L), breakdown.billItems.map { it.id })
        assertEquals(listOf(4L), breakdown.excludedSpendItems.map { it.id })
    }

    @Test
    fun settlementReceiptsAreExcludedFromTransfersAndSettlementStaysCredit() {
        val receiptA = tx(
            1,
            60_000,
            transactionType = "internal_transfer",
            transactionCategory = "phonepe_receipt",
            category = Categories.TRANSFERS,
            entry = "PhonePe",
            pos = "Synthetic Payer A",
            linkedTxnId = 3L,
            linkKind = LinkKinds.SETTLEMENT,
        )
        val receiptB = tx(
            2,
            40_000,
            transactionType = "internal_transfer",
            transactionCategory = "phonepe_receipt",
            category = Categories.TRANSFERS,
            entry = "PhonePe",
            pos = "Synthetic Payer B",
            linkedTxnId = 3L,
            linkKind = LinkKinds.SETTLEMENT,
        )
        val settlement = tx(
            3,
            100_000,
            transactionType = "credit",
            transactionCategory = "phonepe_settlement",
            category = Categories.CREDITS,
            entry = "Test Bank",
            pos = "PhonePe Settlement",
        )
        val items = listOf(receiptA, receiptB, settlement)
        val children = childrenByParentId(items)

        val breakdown = summarizeTransactionsBreakdown(items, children)
        assertEquals(0L, breakdown.summary.transfersPaise)
        assertTrue(breakdown.transferItems.isEmpty())
        assertEquals(100_000L, breakdown.summary.creditsPaise)
        assertEquals(listOf(3L), breakdown.creditItems.map { it.id })
        assertEquals(0L, breakdown.summary.incomePaise)

        val markedIncome = items.map { if (it.id == 3L) it.copy(isIncome = true) else it }
        val incomeBreakdown = summarizeTransactionsBreakdown(markedIncome, childrenByParentId(markedIncome))
        assertEquals(100_000L, incomeBreakdown.summary.incomePaise)
        assertEquals(0L, incomeBreakdown.summary.creditsPaise)
        assertEquals(0L, incomeBreakdown.summary.transfersPaise)
    }

    @Test
    fun settlementGroupShowsReceiptCountAndLinkedLabels() {
        val receiptA = tx(
            1,
            60_000,
            transactionType = "internal_transfer",
            transactionCategory = "phonepe_receipt",
            category = Categories.TRANSFERS,
            entry = "PhonePe",
            pos = "Synthetic Payer A",
            linkedTxnId = 3L,
            linkKind = LinkKinds.SETTLEMENT,
        )
        val receiptB = tx(
            2,
            40_000,
            transactionType = "internal_transfer",
            transactionCategory = "phonepe_receipt",
            category = Categories.TRANSFERS,
            entry = "PhonePe",
            pos = "Synthetic Payer B",
            linkedTxnId = 3L,
            linkKind = LinkKinds.SETTLEMENT,
        )
        val settlement = tx(
            3,
            100_000,
            transactionType = "credit",
            transactionCategory = "phonepe_settlement",
            category = Categories.CREDITS,
            entry = "Test Bank",
            pos = "PhonePe Settlement",
        )
        val children = listOf(receiptA, receiptB)

        assertEquals("Settlement", friendlyLinkStatus(settlement, children))
        assertEquals("Settlement receipt", friendlyLinkStatus(receiptA, emptyList()))
        assertEquals("2 receipts • Test Bank", friendlySubtitle(settlement, children))
        assertEquals("1 receipt • Test Bank", friendlySubtitle(settlement, listOf(receiptA)))
        assertEquals("2 receipts • Test Bank", recentActivityMeta(settlement, children))
        assertEquals("1 receipt • Test Bank", recentCardMeta(settlement, listOf(receiptA)))
        val masked = settlement.copy(pan = "XX4321")
        assertEquals("2 receipts • Test Bank ••4321", friendlySubtitle(masked, children))
        assertEquals("2 receipts • Test Bank ••4321", recentActivityMeta(masked, children))
        assertEquals("2 receipts • Test Bank ••4321", recentCardMeta(masked, children))
        assertNull(friendlyLinkStatus(settlement, emptyList()))
        assertEquals("Test Bank • Credits • Credit", friendlySubtitle(settlement, emptyList()))
        assertEquals("Credits • Test Bank", recentActivityMeta(settlement, emptyList()))
        assertEquals("Credits • Test Bank", recentCardMeta(settlement, emptyList()))
    }

    @Test
    fun linkedCardRepaymentTransfersAreNotDoubleCounted() {
        val bankDebit = tx(
            1,
            30_000,
            transactionType = "upi",
            pos = "Sample Card Bill",
            category = "Self Transfer",
            linkedTxnId = 2L,
            linkKind = LinkKinds.CARD_REPAYMENT,
        )
        val cardCredit = tx(
            2,
            30_000,
            transactionType = "card_bill_payment",
            pos = "Sample Card Payment",
            category = "Self Transfer",
        )
        val items = listOf(bankDebit, cardCredit)
        val children = childrenByParentId(items)

        val breakdown = summarizeTransactionsBreakdown(items, children)

        assertEquals(30_000L, breakdown.summary.transfersPaise)
        assertEquals(listOf(1L), breakdown.transferItems.map { it.id })
    }

    @Test
    fun buildCanonicalPanMapMergesUniqueTwoDigitSuffix() {
        val map = buildCanonicalPanMap(listOf("6706", "06", "4417", "17", "1234", "34", "5634"))
        assertEquals("6706", map["06"])
        assertEquals("4417", map["17"])
        // Ambiguous "34" matches both 1234 and 5634, so it stays untouched.
        assertEquals("34", map["34"])
    }

    @Test
    fun computeAccountBalancesDoesNotExtrapolateAcrossStaleMultiMonthGap() {
        val anchorTime = 1_700_000_000_000L
        val muchLaterTime = anchorTime + 100L * 24L * 60L * 60L * 1000L
        val anchorTx = tx(1, 5_000, dateMs = anchorTime, entry = "Sample Bank", transactionType = "credit")
            .copy(pan = "1111", accountBalancePaise = 250_000L, smsTimeMs = anchorTime)
        val laterDebit = tx(2, 100_000, dateMs = muchLaterTime, entry = "Sample Bank", transactionType = "upi")
            .copy(pan = "1111", smsTimeMs = muchLaterTime)

        val balances = computeAccountBalances(listOf(anchorTx, laterDebit))

        assertEquals(1, balances.size)
        assertEquals(250_000L, balances.single().amountPaise)
        assertEquals(anchorTime, balances.single().updatedAtMs)
    }

    @Test
    fun computeAccountBalancesSeparatesMultipleCardsByPanAndIncludesStatementCards() {
        val nowMs = System.currentTimeMillis()
        val card1Spend = tx(1, 50_000, dateMs = nowMs, entry = "Sample Card", transactionType = "credit_card")
            .copy(pan = "1111", smsTimeMs = nowMs)
        val card2Stmt = tx(
            2,
            120_000,
            dateMs = nowMs,
            entry = "Sample Card",
            smsType = "statement",
            pos = "Sample Card Bill",
        ).copy(pan = "2222", smsTimeMs = nowMs, transactionType = null)
        val stmtOnlyIssuer = tx(
            3,
            300_000,
            dateMs = nowMs,
            entry = "Other Bank",
            smsType = "statement",
            pos = "Other Bank Credit Card Bill",
        ).copy(pan = "3333", smsTimeMs = nowMs, transactionType = null)

        val balances = computeAccountBalances(listOf(card1Spend, card2Stmt, stmtOnlyIssuer))
        val keys = balances.map { it.entry to it.pan }.toSet()

        assertEquals(
            setOf("Sample Card" to "1111", "Sample Card" to "2222", "Other Bank" to "3333"),
            keys,
        )
    }

    @Test
    fun buildAccountFilterOptionsSeparatesMultiPanCardsAndFindCardFilterOptionMatchesStatementCard() {
        val card1Spend = tx(1, 50_000, entry = "Sample Card", transactionType = "credit_card").copy(pan = "1111")
        val card2Spend = tx(2, 80_000, entry = "Sample Card", transactionType = "credit_card").copy(pan = "2222")
        val stmtOnly = tx(3, 300_000, entry = "Other Bank", smsType = "statement", pos = "Other Bank Card Bill")
            .copy(pan = "3333", transactionType = null)

        val options = buildAccountFilterOptions(listOf(card1Spend, card2Spend, stmtOnly))
        val cardOptions = options.filterIsInstance<AccountFilterOption.CreditCard>()

        assertEquals(
            setOf("Sample Card" to "1111", "Sample Card" to "2222", "Other Bank" to "3333"),
            cardOptions.map { it.entry to it.pan }.toSet(),
        )
        val matched = findCardFilterOption(
            options,
            AccountBalanceSummary(
                entry = "Sample Card",
                pan = "2222",
                isCard = true,
                amountPaise = 80_000,
                subtitle = "",
                updatedAtMs = 0L,
            ),
        )
        assertEquals("Sample Card", matched.entry)
        assertEquals("2222", matched.pan)
        assertTrue(matched.matches(card2Spend))
        assertFalse(matched.matches(card1Spend))
    }

    @Test
    fun computeAccountBalancesClearsPreviousBillWhenManuallyMarkedPaid() {
        val prevSpend = tx(1, 500_000, dateMs = ms(2026, 11, 10), entry = "Sample Card", transactionType = "credit_card")
            .copy(pan = "4444", smsTimeMs = ms(2026, 11, 10))
        val curSpend = tx(2, 120_000, dateMs = ms(2026, 12, 3), entry = "Sample Card", transactionType = "credit_card")
            .copy(pan = "4444", smsTimeMs = ms(2026, 12, 3))
        val dueDate = LocalDate.of(2026, 12, 5)
        val markers = listOf(
            BillAlertPaidEntity(
                sourceType = cardBillPaidSourceType("Sample Card", "4444"),
                sourceId = dueDate.toEpochDay(),
                paidAtMs = ms(2026, 12, 6),
            ),
        )

        val balances = computeAccountBalances(
            transactions = listOf(prevSpend, curSpend),
            today = LocalDate.of(2026, 12, 10),
            manuallySettledCardDueDates = settledCardDueDatesByKey(markers),
        )
        val card = balances.single()
        assertEquals(0L, card.cycleSummary?.previousBillRemainingPaise)
        assertEquals(true, card.cycleSummary?.previousBillMarkedPaid)
        assertEquals(120_000L, card.amountPaise)
    }

    @Test
    fun isCardTransactionRequiresCreditCardIssuerSignal() {
        val utilityStatement = tx(
            1,
            178_000,
            smsType = "statement",
            transactionType = null,
            pos = "Torrent Power",
            entry = "Torrent Power",
        ).copy(body = "Bill for Torrent Power is due on 27/05")
        val cardStatementByPos = tx(
            2,
            120_000,
            smsType = "statement",
            transactionType = null,
            pos = "Sample Card Bill",
            entry = "Sample Card",
        ).copy(body = "Rs. 1,200 is due by 5th")
        val cardStatementByBody = tx(
            3,
            150_000,
            smsType = "statement",
            transactionType = null,
            pos = "Other Bank",
            entry = "Other Bank",
        ).copy(body = "Your credit card bill is due on 5th")

        assertFalse(isCardTransaction(utilityStatement))
        assertTrue(isCardTransaction(cardStatementByPos))
        assertTrue(isCardTransaction(cardStatementByBody))
        assertTrue(isCardTransaction(tx(4, 50_000, transactionType = "credit_card")))
        assertTrue(isCardTransaction(tx(5, 100_000, transactionType = "card_bill_payment")))
    }

    @Test
    fun computeAccountBalancesExcludesUtilityStatementsAndWalletRows() {
        val today = LocalDate.of(2026, 12, 17)
        val utilityStatement = tx(
            1,
            178_000,
            dateMs = ms(2026, 12, 2),
            smsTimeMs = ms(2026, 12, 2),
            smsType = "statement",
            transactionType = null,
            pos = "Torrent Power",
            entry = "Torrent Power",
        ).copy(body = "Bill for Torrent Power is due on 23/12")
        val utilityPayment = tx(
            2,
            166_000,
            dateMs = ms(2026, 12, 3),
            smsTimeMs = ms(2026, 12, 3),
            transactionType = "bill_pay",
            pos = "Torrent Power",
            entry = "Torrent Power",
        )
        val walletSpend = tx(
            3,
            122_085,
            dateMs = ms(2026, 12, 13),
            smsTimeMs = ms(2026, 12, 13),
            transactionType = "wallet",
            pos = "Synthetic RWallet",
            entry = "Synthetic Railway Wallet",
        ).copy(accountBalancePaise = 877_915L)
        val walletTopUp = tx(
            4,
            50_000,
            dateMs = ms(2026, 12, 16),
            smsTimeMs = ms(2026, 12, 16),
            transactionType = "internal_transfer",
            pos = "Synthetic RWallet",
            entry = "Synthetic Railway Wallet",
        ).copy(accountBalancePaise = 230_425L)
        val transactions = listOf(utilityStatement, utilityPayment, walletSpend, walletTopUp)

        val balances = computeAccountBalances(transactions, today = today)
        val options = buildAccountFilterOptions(transactions, today = today)

        assertTrue(balances.isEmpty())
        assertTrue(options.isEmpty())
    }

    @Test
    fun staleAccountsWithoutBalanceAreHiddenFromTilesAndFilters() {
        val today = LocalDate.of(2026, 12, 17)
        val stale = ms(2026, 3, 10)
        val recent = ms(2026, 12, 10)
        val staleZeroBank = tx(
            1,
            100_000,
            dateMs = stale,
            smsTimeMs = stale,
            entry = "Old Bank",
        ).copy(pan = "1111", accountBalancePaise = 0L)
        val staleFundedBank = tx(
            2,
            100_000,
            dateMs = stale,
            smsTimeMs = stale,
            entry = "Dormant Bank",
        ).copy(pan = "2222", accountBalancePaise = 250_000L)
        val recentBank = tx(
            3,
            100_000,
            dateMs = recent,
            smsTimeMs = recent,
            entry = "Active Bank",
        ).copy(pan = "3333", accountBalancePaise = 0L)
        val staleCardSpend = tx(
            4,
            100_000,
            dateMs = stale,
            smsTimeMs = stale,
            entry = "Old Card",
            transactionType = "credit_card",
        ).copy(pan = "4444")
        val transactions = listOf(staleZeroBank, staleFundedBank, recentBank, staleCardSpend)

        val balances = computeAccountBalances(transactions, today = today)
        val options = buildAccountFilterOptions(transactions, today = today)
        val cutoff = accountActivityCutoffMs(today)

        assertEquals(setOf("Dormant Bank", "Active Bank"), balances.map { it.entry }.toSet())
        assertEquals(setOf("Dormant Bank", "Active Bank"), options.map { option ->
            when (option) {
                is AccountFilterOption.BankAccount -> option.entry
                is AccountFilterOption.CreditCard -> option.entry
                is AccountFilterOption.Source -> option.entry
            }
        }.toSet())
        assertFalse(isAccountVisible(stale, hasOutstandingOrBalance = false, cutoffMs = cutoff))
        assertTrue(isAccountVisible(stale, hasOutstandingOrBalance = true, cutoffMs = cutoff))
        assertTrue(isAccountVisible(recent, hasOutstandingOrBalance = false, cutoffMs = cutoff))
    }

    @Test
    fun cardGroupingAttachesPanlessStatementAndRepaymentToSingleActiveCard() {
        val recent = ms(2026, 12, 10)
        val old = ms(2026, 3, 10)
        val activeCard = tx(
            1,
            50_000,
            dateMs = recent,
            smsTimeMs = recent,
            entry = "Sample Card",
            transactionType = "credit_card",
        ).copy(pan = "1111")
        val oldCard = tx(
            2,
            80_000,
            dateMs = old,
            smsTimeMs = old,
            entry = "Sample Card",
            transactionType = "credit_card",
        ).copy(pan = "2222")
        val statement = tx(
            3,
            130_000,
            dateMs = recent,
            smsTimeMs = recent,
            entry = "Sample Card",
            smsType = "statement",
            transactionType = null,
            pos = "Sample Card Bill",
        ).copy(pan = null, body = "Credit card bill due")
        val payment = tx(
            4,
            130_000,
            dateMs = recent,
            smsTimeMs = recent,
            entry = "Sample Card",
            transactionType = "card_bill_payment",
            pos = "Sample Card Bill",
        ).copy(pan = null)
        val panMap = mapOf("Sample Card" to buildCanonicalPanMap(listOf("1111", "2222")))

        val groups = groupCardTransactionsByPan(
            entryTxns = listOf(activeCard, oldCard, statement, payment),
            panMapByEntry = panMap,
            linkedChildrenByParentId = emptyMap(),
        )

        assertEquals(listOf("1111", "2222"), groups.map { it.first })
        assertEquals(listOf(1L, 3L, 4L), groups.first { it.first == "1111" }.second.map { it.id })
        assertEquals(listOf(2L), groups.first { it.first == "2222" }.second.map { it.id })
    }

    @Test
    fun ambiguousTwoDigitSuffixDoesNotCreatePhantomCardGroup() {
        val recent = ms(2026, 12, 10)
        val cardA = tx(
            1,
            50_000,
            dateMs = recent,
            smsTimeMs = recent,
            entry = "Sample Card",
            transactionType = "credit_card",
        ).copy(pan = "1234")
        val cardB = tx(
            2,
            60_000,
            dateMs = recent,
            smsTimeMs = recent,
            entry = "Sample Card",
            transactionType = "credit_card",
        ).copy(pan = "5634")
        val ambiguous = tx(
            3,
            70_000,
            dateMs = recent,
            smsTimeMs = recent,
            entry = "Sample Card",
            transactionType = "credit_card",
        ).copy(pan = "34")
        val panMap = mapOf("Sample Card" to buildCanonicalPanMap(listOf("1234", "5634", "34")))

        val groups = groupCardTransactionsByPan(
            entryTxns = listOf(cardA, cardB, ambiguous),
            panMapByEntry = panMap,
            linkedChildrenByParentId = emptyMap(),
        )

        assertEquals(setOf("1234", "5634"), groups.mapNotNull { it.first }.toSet())
        assertEquals(listOf(1L), groups.first { it.first == "1234" }.second.map { it.id })
        assertEquals(listOf(2L), groups.first { it.first == "5634" }.second.map { it.id })

        val uniqueSuffix = tx(
            4,
            80_000,
            dateMs = recent,
            smsTimeMs = recent,
            entry = "Unique Card",
            transactionType = "credit_card",
        ).copy(pan = "46")
        val uniqueLong = tx(
            5,
            90_000,
            dateMs = recent,
            smsTimeMs = recent,
            entry = "Unique Card",
            transactionType = "credit_card",
        ).copy(pan = "7346")
        val otherLong = tx(
            6,
            95_000,
            dateMs = recent,
            smsTimeMs = recent,
            entry = "Unique Card",
            transactionType = "credit_card",
        ).copy(pan = "1234")
        val uniqueGroups = groupCardTransactionsByPan(
            entryTxns = listOf(uniqueSuffix, uniqueLong, otherLong),
            panMapByEntry = mapOf("Unique Card" to buildCanonicalPanMap(listOf("46", "7346", "1234"))),
            linkedChildrenByParentId = emptyMap(),
        )

        assertEquals(listOf(4L, 5L), uniqueGroups.first { it.first == "7346" }.second.map { it.id })
        assertEquals(listOf(6L), uniqueGroups.first { it.first == "1234" }.second.map { it.id })
    }

    @Test
    fun overpaidNoteOnlyShowsMeaningfulExcess() {
        val amountText: (Long) -> String = { formatInrPaise(it) }

        assertNull(formatCycleOverpaidNote(787_900L, 813_400L, amountText))
        assertNull(formatCycleOverpaidNote(2_537_026L, 2_537_026L, amountText))
        assertNull(formatCycleOverpaidNote(2_537_050L, 2_537_026L, amountText))
        assertEquals(
            "Paid ₹1,966 more than your messages show",
            formatCycleOverpaidNote(2_733_626L, 2_537_026L, amountText),
        )
    }

    @Test
    fun `source label names sms gmail gmail notifications hand entries and shared text`() {
        val sms = tx(1, 100L)
        assertEquals("SMS", transactionSourceLabel(sms))
        assertEquals("Gmail", transactionSourceLabel(sms.copy(sender = PaymentNotifications.GMAIL_EMAIL_SENDER)))
        assertEquals("Gmail notification", transactionSourceLabel(sms.copy(sender = "NOTIF-com.google.android.gm")))
        assertEquals("Added by hand", transactionSourceLabel(sms.copy(patternUid = "manual", sender = "Manual")))
        assertEquals("Shared text", transactionSourceLabel(sms.copy(patternUid = "manual", sender = "Pasted")))
    }

    @Test
    fun `gmail email copy reads as Gmail and hidden email says also came as Gmail`() {
        val sms = tx(1, 100L)
        val emailCopy = tx(2, 100L, linkedTxnId = 1L, linkKind = LinkKinds.DUPLICATE_NOTICE)
            .copy(sender = PaymentNotifications.GMAIL_EMAIL_SENDER)
        assertEquals(
            "Also came as Gmail",
            friendlyLinkStatus(sms, listOf(emailCopy), showNotificationCopy = true),
        )
        assertNull(friendlyLinkStatus(sms, listOf(emailCopy)))
        assertEquals("Also came as Gmail", friendlyLinkStatus(emailCopy, emptyList()))
        val notificationCopy = emailCopy.copy(sender = "NOTIF-com.google.android.gm")
        assertEquals(
            "Also came as Gmail notification",
            friendlyLinkStatus(sms, listOf(notificationCopy), showNotificationCopy = true),
        )
    }

    @Test
    fun `sms row with a merged notification says where else it came from`() {
        val sms = tx(1, 100L)
        val notice = tx(2, 100L, linkedTxnId = 1L, linkKind = LinkKinds.DUPLICATE_NOTICE)
            .copy(sender = "NOTIF-com.google.android.gm")
        assertEquals(
            "Also came as Gmail notification",
            friendlyLinkStatus(sms, listOf(notice), showNotificationCopy = true),
        )
        assertNull(friendlyLinkStatus(sms, listOf(notice)))
        assertEquals("Also came as Gmail notification", friendlyLinkStatus(notice, emptyList()))
    }

    @Test
    fun `similar transactions match exact merchant keys only`() {
        val target = tx(1, 50_000, pos = "RAM")
        val ramesh = tx(2, 50_000, pos = "RAMESH")
        val ramya = tx(3, 50_000, pos = "RAMYA")
        val ram = tx(4, 50_000, pos = "RAM")
        val results = findSimilarTransactions(target, listOf(target, ramesh, ramya, ram)) { true }
        assertEquals(listOf(4L), results.map { it.id })
        val mart = tx(5, 50_000, pos = "Sample Mart")
        val pur = tx(7, 50_000, pos = "PUR/SAMPLE MART/CITY")
        val similar = findSimilarTransactions(pur, listOf(pur, mart)) { true }
        assertEquals(listOf(5L), similar.map { it.id })
    }
}
