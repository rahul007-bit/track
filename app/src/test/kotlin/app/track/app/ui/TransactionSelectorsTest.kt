package app.track.app.ui

import app.track.app.TransactionEntity
import app.track.core.parser.Categories
import app.track.core.parser.LinkKinds
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TransactionSelectorsTest {

    private val zone = ZoneId.of("Asia/Kolkata")
    private val referenceDate = LocalDate.of(2026, 12, 6)

    private fun ms(year: Int, month: Int, day: Int, hour: Int = 12, minute: Int = 0): Long =
        LocalDate.of(year, month, day).atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()

    private fun startOfDayMs(date: LocalDate): Long =
        date.atStartOfDay(zone).toInstant().toEpochMilli()

    private fun tx(
        id: Long,
        dateMs: Long,
        entry: String = "Synthetic Bank",
        linkKind: String? = null,
        linkedTxnId: Long? = null,
        transactionType: String? = "upi",
        pan: String? = null,
        smsTimeMs: Long = 0L,
        sender: String = "AD-SYNTHETIC",
        body: String = "Synthetic selector test SMS $id",
        pos: String? = "Synthetic Merchant $id",
        category: String? = null,
        transactionCategory: String? = null,
        smsType: String = "transaction",
        isIncome: Boolean = false,
        excludeFromExpense: Boolean = false,
        amountPaise: Long = 10_000L + id,
    ) = TransactionEntity(
        id = id,
        smsFingerprint = "synthetic-selector-$id",
        sender = sender,
        body = body,
        amountPaise = amountPaise,
        dateMs = dateMs,
        smsTimeMs = smsTimeMs,
        pos = pos,
        pan = pan,
        transactionType = transactionType,
        transactionCategory = transactionCategory,
        patternUid = "synthetic-selector",
        entry = entry,
        linkedTxnId = linkedTxnId,
        linkKind = linkKind,
        isIncome = isIncome,
        excludeFromExpense = excludeFromExpense,
        category = category,
        smsType = smsType,
    )

    private fun childrenByParentId(items: List<TransactionEntity>): Map<Long, List<TransactionEntity>> =
        items.filter { it.linkedTxnId != null }.groupBy { it.linkedTxnId!! }

    private fun selectedIds(
        transactions: List<TransactionEntity>,
        typeFilter: TxFilter = TxFilter.ALL,
        category: String? = null,
        query: String = "",
        allTransactions: List<TransactionEntity> = transactions,
    ): List<Long> = categorySearchAndTypeFilteredTransactions(
        transactions = transactions,
        selectedTypeFilter = typeFilter,
        selectedCategory = category,
        query = query,
        linkedChildrenByParentId = childrenByParentId(allTransactions),
        zone = zone,
    ).map { it.id }

    @Test
    fun baseLedgerKeepsParentsAndVisibleLinksButExcludesFourHiddenKinds() {
        val parent = tx(1, ms(2026, 12, 5))
        val refundChild = tx(2, ms(2026, 12, 5), linkKind = LinkKinds.REFUND, linkedTxnId = parent.id)
        val hiddenKinds = listOf(
            LinkKinds.UNCONFIRMED_RESOLVED,
            LinkKinds.DUPLICATE_NOTICE,
            LinkKinds.BILL_SETTLED,
            LinkKinds.BILL_CONFIRMATION,
        )
        val hidden = hiddenKinds.mapIndexed { index, kind ->
            tx(10L + index, ms(2026, 12, 5), linkKind = kind, linkedTxnId = parent.id)
        }
        val visibleKinds = listOf(
            LinkKinds.PEER_RETURN,
            LinkKinds.CARD_REPAYMENT,
            LinkKinds.AUTOPAY_ALERT,
            LinkKinds.SELF_TRANSFER,
        )
        val visibleLinked = visibleKinds.mapIndexed { index, kind ->
            tx(20L + index, ms(2026, 12, 5), linkKind = kind, linkedTxnId = parent.id)
        }
        val transactions = listOf(parent, refundChild) + hidden + visibleLinked

        assertTrue(isBaseLedgerTransaction(parent))
        hidden.forEach { assertFalse(isBaseLedgerTransaction(it)) }
        visibleLinked.forEach { assertTrue(isBaseLedgerTransaction(it)) }

        assertEquals(
            listOf(1L, 2L, 20L, 21L, 22L, 23L),
            dateAndAccountFilteredTransactions(
                transactions = transactions,
                activeMonth = YearMonth.of(2026, 12),
                showAllMonths = true,
                zone = zone,
                today = referenceDate,
            ).map { it.id },
        )
    }

    @Test
    fun noneDateFilterUsesSelectedMonthInProvidedZoneOrAllMonths() {
        // 00:30 IST on 1 Dec is still 30 Nov in UTC; the selector must use the supplied zone.
        val december = tx(1, ms(2026, 12, 1, 0, 30))
        val november = tx(2, ms(2026, 11, 30, 23, 30))
        val january = tx(3, ms(2027, 1, 1, 0, 15))
        val transactions = listOf(december, november, january)

        assertEquals(
            listOf(1L),
            dateAndAccountFilteredTransactions(
                transactions = transactions,
                activeMonth = YearMonth.of(2026, 12),
                showAllMonths = false,
                zone = zone,
                today = referenceDate,
            ).map { it.id },
        )
        assertEquals(
            listOf(1L, 2L, 3L),
            dateAndAccountFilteredTransactions(
                transactions = transactions,
                activeMonth = YearMonth.of(2026, 12),
                showAllMonths = true,
                zone = zone,
                today = referenceDate,
            ).map { it.id },
        )
    }

    @Test
    fun customDateFilterIncludesBothEndpoints() {
        val start = ms(2026, 12, 1, 0, 0)
        val end = ms(2026, 12, 3, 23, 59)
        val transactions = listOf(
            tx(1, start),
            tx(2, end),
            tx(3, start - 1),
            tx(4, end + 1),
        )

        assertEquals(
            listOf(1L, 2L),
            dateAndAccountFilteredTransactions(
                transactions = transactions,
                activeMonth = YearMonth.of(2030, 1),
                dateFilter = DateFilter.Custom(start, end),
                zone = zone,
                today = referenceDate,
            ).map { it.id },
        )
    }

    @Test
    fun last7DaysStartsAtStartOfDaySevenDaysBeforeReferenceDate() {
        val start = startOfDayMs(referenceDate.minusDays(7))
        val transactions = listOf(
            tx(1, start),
            tx(2, start - 1),
            tx(3, ms(2026, 12, 6, 18, 0)),
        )

        assertEquals(
            listOf(1L, 3L),
            dateAndAccountFilteredTransactions(
                transactions = transactions,
                activeMonth = YearMonth.of(2026, 12),
                dateFilter = DateFilter.Last7Days,
                zone = zone,
                today = referenceDate,
            ).map { it.id },
        )
    }

    @Test
    fun last30DaysStartsAtStartOfDayThirtyDaysBeforeReferenceDate() {
        val start = startOfDayMs(referenceDate.minusDays(30))
        val transactions = listOf(
            tx(1, start),
            tx(2, start - 1),
            tx(3, ms(2026, 11, 6, 18, 0)),
            tx(4, ms(2026, 12, 5, 9, 0)),
        )

        assertEquals(
            listOf(1L, 3L, 4L),
            dateAndAccountFilteredTransactions(
                transactions = transactions,
                activeMonth = YearMonth.of(2026, 12),
                dateFilter = DateFilter.Last30Days,
                zone = zone,
                today = referenceDate,
            ).map { it.id },
        )
    }

    @Test
    fun emptyAccountSelectionKeepsEveryAccountAndSelectedCardMatchesOnlyItsTransactions() {
        val bank = tx(1, ms(2026, 12, 5), entry = "Synthetic Bank", transactionType = "upi")
        val card = tx(
            2,
            ms(2026, 12, 5),
            entry = "Synthetic Bank",
            transactionType = "credit_card",
            pan = "4111111111111234",
        )
        val other = tx(3, ms(2026, 12, 5), entry = "Other Synthetic Bank")
        val transactions = listOf(bank, card, other)

        fun filteredIds(accounts: Set<AccountFilterOption>): List<Long> =
            dateAndAccountFilteredTransactions(
                transactions = transactions,
                activeMonth = YearMonth.of(2026, 12),
                selectedAccounts = accounts,
                zone = zone,
                today = referenceDate,
            ).map { it.id }

        assertEquals(listOf(1L, 2L, 3L), filteredIds(emptySet()))
        assertEquals(
            listOf(2L),
            filteredIds(setOf(AccountFilterOption.CreditCard("Synthetic Bank", "4111111111111234"))),
        )
        assertEquals(
            listOf(1L),
            filteredIds(
                setOf(
                    AccountFilterOption.BankAccount(
                        entry = "Synthetic Bank",
                        pan = null,
                        singleBankForEntry = true,
                    ),
                ),
            ),
        )
        assertEquals(
            listOf(3L),
            filteredIds(setOf(AccountFilterOption.Source("Other Synthetic Bank"))),
        )
    }

    @Test
    fun recentTransactionsKeepsNewestFiveBaseLedgerRowsAcrossAccountsAndMonths() {
        val transactions = listOf(
            tx(1, ms(2026, 12, 5, 10, 0), entry = "Synthetic Bank A"),
            tx(2, ms(2026, 12, 6, 9, 0), entry = "Synthetic Bank B"),
            tx(3, ms(2026, 12, 6, 8, 0), entry = "Synthetic Bank A"),
            // Raw SMS date is 07:00 but the effective SMS time is 08:30, so it sorts ahead of id 3.
            tx(
                4,
                ms(2026, 12, 6, 7, 0),
                entry = "Synthetic Bank B",
                smsTimeMs = ms(2026, 12, 6, 8, 30),
            ),
            tx(5, ms(2026, 11, 30, 23, 0), entry = "Synthetic Bank A"),
            tx(6, ms(2026, 11, 20, 12, 0), entry = "Synthetic Bank B"),
            tx(7, ms(2026, 10, 1, 12, 0), entry = "Synthetic Bank A"),
            tx(8, ms(2026, 12, 7, 9, 0), linkKind = LinkKinds.UNCONFIRMED_RESOLVED),
            tx(9, ms(2026, 12, 7, 8, 0), linkKind = LinkKinds.DUPLICATE_NOTICE),
            tx(10, ms(2026, 12, 7, 7, 0), linkKind = LinkKinds.BILL_SETTLED),
            tx(11, ms(2026, 12, 7, 6, 0), linkKind = LinkKinds.BILL_CONFIRMATION),
        )

        assertEquals(
            listOf(2L, 4L, 3L, 1L, 5L),
            recentTransactions(transactions, zone = zone).map { it.id },
        )
        assertEquals(
            listOf(2L, 4L),
            recentTransactions(transactions, limit = 2, zone = zone).map { it.id },
        )
    }

    @Test
    fun recentTransactionsRejectsNonPositiveLimit() {
        assertFailsWith<IllegalArgumentException> {
            recentTransactions(emptyList(), limit = 0, zone = zone)
        }
    }

    @Test
    fun linkedTransactionChildrenGroupsByParentIdInInputOrderAndExcludesUnlinkedRows() {
        val parentA = tx(1, ms(2026, 12, 1))
        val parentB = tx(2, ms(2026, 12, 1))
        val firstChildOfA = tx(10, ms(2026, 12, 2), linkedTxnId = parentA.id, linkKind = LinkKinds.REFUND)
        val childOfB = tx(11, ms(2026, 12, 3), linkedTxnId = parentB.id, linkKind = LinkKinds.BILL_SETTLED)
        val secondChildOfA = tx(12, ms(2026, 12, 4), linkedTxnId = parentA.id, linkKind = LinkKinds.DUPLICATE_NOTICE)
        val unlinked = tx(13, ms(2026, 12, 5))

        val children = linkedTransactionChildren(
            listOf(firstChildOfA, parentA, childOfB, unlinked, secondChildOfA, parentB),
        )

        assertEquals(setOf(1L, 2L), children.keys)
        assertEquals(listOf(10L, 12L), children[1L]?.map { it.id })
        assertEquals(listOf(11L), children[2L]?.map { it.id })
        assertTrue(children.values.flatten().none { it.id == unlinked.id })
    }

    @Test
    fun monthSpendBarsSortChronologicallyAndNetLinkedRefundFromAllMonths() {
        val novemberSpend = tx(1, ms(2026, 11, 20), amountPaise = 20_000L)
        val decemberSpend = tx(2, ms(2026, 12, 15), amountPaise = 50_000L)
        val januarySpend = tx(3, ms(2027, 1, 10), amountPaise = 30_000L)
        val januaryRefundOfDecemberSpend = tx(
            4,
            ms(2027, 1, 3),
            amountPaise = 12_000L,
            transactionType = "credit",
            transactionCategory = "refund",
            linkKind = LinkKinds.REFUND,
            linkedTxnId = decemberSpend.id,
        )

        val bars = monthSpendBars(
            listOf(januaryRefundOfDecemberSpend, decemberSpend, novemberSpend, januarySpend),
            zone = zone,
            currentMonth = YearMonth.of(2030, 1),
        )

        assertEquals(
            listOf(
                MonthSpendBar(YearMonth.of(2026, 11), 20_000L),
                // Only the purchase is in December, so the January refund does not net it here.
                MonthSpendBar(YearMonth.of(2026, 12), 50_000L),
                // The refund is deducted once in its own month.
                MonthSpendBar(YearMonth.of(2027, 1), 18_000L),
            ),
            bars,
        )
    }

    @Test
    fun monthSpendBarsApplyExistingUnlinkedAndOffViewRefundSemantics() {
        val spend = tx(1, ms(2026, 12, 10), amountPaise = 40_000L)
        val unlinkedRefund = tx(
            2,
            ms(2026, 12, 11),
            amountPaise = 10_000L,
            transactionType = "credit",
            transactionCategory = "refund",
        )
        val offViewRefund = tx(
            3,
            ms(2026, 12, 12),
            amountPaise = 15_000L,
            transactionType = "credit",
            transactionCategory = "refund",
            linkKind = LinkKinds.REFUND,
            linkedTxnId = 99L,
        )

        assertEquals(
            listOf(MonthSpendBar(YearMonth.of(2026, 12), 15_000L)),
            monthSpendBars(
                listOf(spend, unlinkedRefund, offViewRefund),
                zone = zone,
                currentMonth = YearMonth.of(2030, 1),
            ),
        )
    }

    @Test
    fun monthSpendBarsReturnSingleZeroBarAtExplicitCurrentMonthWhenEmpty() {
        assertEquals(
            listOf(MonthSpendBar(YearMonth.of(2030, 7), 0L)),
            monthSpendBars(
                transactions = emptyList(),
                zone = zone,
                currentMonth = YearMonth.of(2030, 7),
            ),
        )
    }

    @Test
    fun categoryFilterCountsOnlySpendsAndTreatsBlankCategoryAsUncategorized() {
        val food = tx(1, ms(2026, 12, 1), category = Categories.FOOD)
        val nullCategory = tx(2, ms(2026, 12, 2), category = null)
        val blankCategory = tx(3, ms(2026, 12, 3), category = "   ")
        val unconfirmedFood = tx(
            4,
            ms(2026, 12, 4),
            category = Categories.FOOD,
            transactionCategory = "unconfirmed",
        )
        val excludedFood = tx(5, ms(2026, 12, 5), category = Categories.FOOD, excludeFromExpense = true)
        val refundFood = tx(
            6,
            ms(2026, 12, 6),
            transactionType = "credit",
            transactionCategory = "refund",
            category = Categories.FOOD,
        )
        val transactions = listOf(food, nullCategory, blankCategory, unconfirmedFood, excludedFood, refundFood)

        assertEquals(listOf(1L), selectedIds(transactions, category = Categories.FOOD))
        assertEquals(
            listOf(3L, 2L),
            selectedIds(transactions, category = Categories.UNCATEGORIZED),
        )
        assertEquals(
            listOf(6L, 5L, 4L, 3L, 2L, 1L),
            selectedIds(transactions, category = null),
        )
    }

    @Test
    fun searchChecksAllTextFieldsIncludingLinkedChildPayeeAndEntry() {
        val posMatch = tx(1, ms(2026, 12, 1), pos = "Alpha Store", category = Categories.TRANSPORT)
        val entryMatch = tx(
            2,
            ms(2026, 12, 2),
            entry = "Alpha Bank",
            pos = "Synthetic Merchant",
            category = Categories.TRANSPORT,
        )
        val bodyMatch = tx(
            3,
            ms(2026, 12, 3),
            body = "Synthetic message about Alpha payment",
            pos = "Synthetic Merchant",
            category = Categories.TRANSPORT,
        )
        val senderMatch = tx(
            4,
            ms(2026, 12, 4),
            sender = "AD-ALPHA",
            pos = "Synthetic Merchant",
            category = Categories.TRANSPORT,
        )
        val categoryMatch = tx(5, ms(2026, 12, 5), category = Categories.FOOD, pos = "Synthetic Merchant")
        val nullCategory = tx(6, ms(2026, 12, 6), category = null, pos = "Synthetic Merchant")
        val blankCategory = tx(7, ms(2026, 12, 7), category = "   ", pos = "Synthetic Merchant")
        val childPosParent = tx(
            8,
            ms(2026, 12, 8),
            pos = "Synthetic Merchant",
            category = Categories.TRANSPORT,
        )
        val childEntryParent = tx(
            9,
            ms(2026, 12, 9),
            pos = "Synthetic Merchant",
            category = Categories.TRANSPORT,
        )
        val unrelated = tx(10, ms(2026, 12, 10), pos = "Synthetic Merchant", category = Categories.TRANSPORT)
        val childPos = tx(
            80,
            ms(2026, 12, 8),
            pos = "Alpha Child Payee",
            linkedTxnId = childPosParent.id,
            linkKind = LinkKinds.BILL_CONFIRMATION,
        )
        val childEntry = tx(
            90,
            ms(2026, 12, 9),
            entry = "Alpha Child Bank",
            pos = "Synthetic Child Payee",
            linkedTxnId = childEntryParent.id,
            linkKind = LinkKinds.BILL_CONFIRMATION,
        )
        val visible = listOf(
            posMatch,
            entryMatch,
            bodyMatch,
            senderMatch,
            categoryMatch,
            nullCategory,
            blankCategory,
            childPosParent,
            childEntryParent,
            unrelated,
        )
        val allTransactions = visible + childPos + childEntry

        assertEquals(
            listOf(9L, 8L, 4L, 3L, 2L, 1L),
            selectedIds(visible, query = "alpha", allTransactions = allTransactions),
        )
        assertEquals(
            listOf(5L),
            selectedIds(visible, query = "dining", allTransactions = allTransactions),
        )
        assertEquals(
            listOf(7L, 6L),
            selectedIds(visible, query = "uncategorized", allTransactions = allTransactions),
        )
        assertEquals(
            listOf(10L, 9L, 8L, 7L, 6L, 5L, 4L, 3L, 2L, 1L),
            selectedIds(visible, query = "", allTransactions = allTransactions),
        )
    }

    @Test
    fun typeFiltersMatchClassificationAndBillChildren() {
        val spend = tx(1, ms(2026, 12, 1))
        val income = tx(
            2,
            ms(2026, 12, 2),
            transactionType = "credit",
            isIncome = true,
            category = Categories.INCOME,
        )
        val credit = tx(3, ms(2026, 12, 3), transactionType = "upi_credit", category = Categories.CREDITS)
        val billPay = tx(4, ms(2026, 12, 4), transactionType = "bill_pay")
        val statement = tx(5, ms(2026, 12, 5), smsType = "statement", category = Categories.UTILITIES)
        val p2pTransfer = tx(6, ms(2026, 12, 6), category = Categories.TRANSFERS)
        val selfTransfer = tx(7, ms(2026, 12, 7), category = Categories.SELF_TRANSFER)
        val cardRepayment = tx(8, ms(2026, 12, 8), transactionType = "card_bill_payment")
        val billConfirmationParent = tx(9, ms(2026, 12, 9))
        val billSettledParent = tx(10, ms(2026, 12, 10))
        val refundChildParent = tx(11, ms(2026, 12, 11))
        val billConfirmation = tx(
            90,
            ms(2026, 12, 9),
            linkedTxnId = billConfirmationParent.id,
            linkKind = LinkKinds.BILL_CONFIRMATION,
        )
        val billSettled = tx(
            100,
            ms(2026, 12, 10),
            linkedTxnId = billSettledParent.id,
            linkKind = LinkKinds.BILL_SETTLED,
        )
        val refundChild = tx(
            110,
            ms(2026, 12, 11),
            linkedTxnId = refundChildParent.id,
            linkKind = LinkKinds.REFUND,
        )
        val visible = listOf(
            spend,
            income,
            credit,
            billPay,
            statement,
            p2pTransfer,
            selfTransfer,
            cardRepayment,
            billConfirmationParent,
            billSettledParent,
            refundChildParent,
        )
        val allTransactions = visible + billConfirmation + billSettled + refundChild

        assertEquals(
            listOf(11L, 10L, 9L, 8L, 7L, 6L, 5L, 4L, 3L, 2L, 1L),
            selectedIds(visible, allTransactions = allTransactions),
        )
        assertEquals(
            listOf(11L, 10L, 9L, 6L, 1L),
            selectedIds(visible, typeFilter = TxFilter.SPENDS, allTransactions = allTransactions),
        )
        assertEquals(
            listOf(3L),
            selectedIds(visible, typeFilter = TxFilter.CREDITS, allTransactions = allTransactions),
        )
        assertEquals(
            listOf(2L),
            selectedIds(visible, typeFilter = TxFilter.INCOME, allTransactions = allTransactions),
        )
        assertEquals(
            listOf(8L, 7L, 6L),
            selectedIds(visible, typeFilter = TxFilter.TRANSFERS, allTransactions = allTransactions),
        )
        assertEquals(
            listOf(10L, 9L, 5L, 4L),
            selectedIds(visible, typeFilter = TxFilter.BILLS, allTransactions = allTransactions),
        )

        assertTrue(6L in selectedIds(visible, typeFilter = TxFilter.SPENDS, allTransactions = allTransactions))
        assertTrue(6L in selectedIds(visible, typeFilter = TxFilter.TRANSFERS, allTransactions = allTransactions))
        assertFalse(7L in selectedIds(visible, typeFilter = TxFilter.SPENDS, allTransactions = allTransactions))
        assertTrue(7L in selectedIds(visible, typeFilter = TxFilter.TRANSFERS, allTransactions = allTransactions))
    }

    @Test
    fun finalResultSortsNewestFirstByDateThenSmsTime() {
        val oldest = tx(10, ms(2026, 12, 1, 9, 0))
        val newest = tx(20, ms(2026, 12, 3, 9, 0))
        val sameDayLateSms = tx(30, ms(2026, 12, 2, 9, 0), smsTimeMs = ms(2026, 12, 2, 20, 0))
        val sameDayEarlySms = tx(40, ms(2026, 12, 2, 9, 0), smsTimeMs = ms(2026, 12, 2, 8, 0))

        assertEquals(
            listOf(20L, 30L, 40L, 10L),
            selectedIds(listOf(oldest, newest, sameDayEarlySms, sameDayLateSms)),
        )
    }

    @Test
    fun provenanceChildrenSortNewestFirstAndMapRelationCategories() {
        val parent = tx(1, ms(2026, 12, 1, 10, 0))
        val duplicate = tx(2, ms(2026, 12, 1, 11, 0), linkedTxnId = parent.id, linkKind = LinkKinds.DUPLICATE_NOTICE)
        val confirmation = tx(3, ms(2026, 12, 1, 12, 0), linkedTxnId = parent.id, linkKind = LinkKinds.BILL_CONFIRMATION)
        val refund = tx(4, ms(2026, 12, 3, 9, 0), linkedTxnId = parent.id, linkKind = LinkKinds.REFUND)
        val all = listOf(parent, duplicate, confirmation, refund)

        val children = provenanceChildrenFor(parent, childrenByParentId(all), zone)

        assertEquals(listOf(4L, 3L, 2L), children.map { it.id })
        assertEquals(ProvenanceRelation.REFUND, provenanceRelationOf(LinkKinds.REFUND))
        assertEquals(ProvenanceRelation.SETTLEMENT, provenanceRelationOf(LinkKinds.BILL_CONFIRMATION))
        assertEquals(ProvenanceRelation.SETTLEMENT, provenanceRelationOf(LinkKinds.SETTLEMENT))
        assertEquals(ProvenanceRelation.DUPLICATE, provenanceRelationOf(LinkKinds.DUPLICATE_NOTICE))
        assertEquals(ProvenanceRelation.TRANSFER, provenanceRelationOf(LinkKinds.SELF_TRANSFER))
    }

    @Test
    fun searchMatchesTransactionNote() {
        val withNote = tx(1, ms(2026, 12, 5)).copy(note = "office lunch reimbursement")
        val other = tx(2, ms(2026, 12, 5)).copy(note = "groceries")

        val matched = categorySearchAndTypeFilteredTransactions(
            transactions = listOf(withNote, other),
            query = "reimbursement",
            zone = zone,
        )

        assertEquals(listOf(1L), matched.map { it.id })
    }

    @Test
    fun recentTransactionsExcludesStatementBillsAndUpcomingAlerts() {
        val realSpend = tx(1, ms(2026, 12, 10, 12, 0), entry = "Sample Bank")
        val futureStatement = tx(2, ms(2026, 12, 23, 0, 0), smsType = "statement", transactionType = null)
        val upcoming = tx(3, ms(2026, 12, 20, 0, 0), transactionCategory = "upcoming")

        assertEquals(
            listOf(1L),
            recentTransactions(listOf(realSpend, futureStatement, upcoming), zone = zone).map { it.id },
        )
    }
}
