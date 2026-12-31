package app.track.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import java.time.YearMonth

/**
 * Period/account selection shared by Home, Transactions and Insights.
 *
 * Query, type/category filters and transient UI state stay screen-local; this
 * holder only owns the selections that must agree across screens.
 */
@Stable
class LedgerFilterState internal constructor(
    selectedMonth: YearMonth,
    showAllMonths: Boolean = false,
    dateFilter: DateFilter = DateFilter.None,
    selectedAccounts: Set<AccountFilterOption> = emptySet(),
    private var restoredFromSavedState: Boolean = false,
) {
    var selectedMonth: YearMonth by mutableStateOf(selectedMonth)
    var showAllMonths: Boolean by mutableStateOf(showAllMonths)
    var dateFilter: DateFilter by mutableStateOf(dateFilter)
    var selectedAccounts: Set<AccountFilterOption> by mutableStateOf(selectedAccounts)

    private var lastSyncedMonthBars: List<MonthSpendBar>? = null

    /**
     * The legacy ledger reset the selected month to the newest bar whenever the
     * bars changed. Live data keeps that behavior; a selection restored after
     * process death survives its first data load.
     */
    fun onMonthBarsChanged(monthBars: List<MonthSpendBar>, currentMonth: YearMonth = YearMonth.now()) {
        if (monthBars.isEmpty() || monthBars == lastSyncedMonthBars) return
        lastSyncedMonthBars = monthBars
        if (restoredFromSavedState) {
            restoredFromSavedState = false
            return
        }
        selectedMonth = defaultSelectedMonth(monthBars, currentMonth)
    }

    internal fun snapshot(): LedgerFilterSnapshot = LedgerFilterSnapshot(
        selectedMonth = selectedMonth,
        showAllMonths = showAllMonths,
        dateFilter = dateFilter,
        selectedAccounts = selectedAccounts.toSet(),
    )
}

@Composable
fun rememberLedgerFilterState(initialMonth: YearMonth): LedgerFilterState =
    rememberSaveable(saver = ledgerFilterStateSaver) {
        LedgerFilterState(selectedMonth = initialMonth)
    }

private val ledgerFilterStateSaver: Saver<LedgerFilterState, Any> = Saver(
    save = { state -> encodeLedgerFilterSnapshot(state.snapshot()) },
    restore = { saved ->
        decodeLedgerFilterSnapshot(saved)?.toState(restoredFromSavedState = true)
    },
)

internal data class LedgerFilterSnapshot(
    val selectedMonth: YearMonth,
    val showAllMonths: Boolean,
    val dateFilter: DateFilter,
    val selectedAccounts: Set<AccountFilterOption>,
)

internal fun LedgerFilterSnapshot.toState(restoredFromSavedState: Boolean = false): LedgerFilterState =
    LedgerFilterState(
        selectedMonth = selectedMonth,
        showAllMonths = showAllMonths,
        dateFilter = dateFilter,
        selectedAccounts = selectedAccounts,
        restoredFromSavedState = restoredFromSavedState,
    )

private const val SNAPSHOT_VERSION = 1
private const val DATE_FILTER_NONE = 0
private const val DATE_FILTER_LAST_7_DAYS = 1
private const val DATE_FILTER_LAST_30_DAYS = 2
private const val DATE_FILTER_CUSTOM = 3
private const val ACCOUNT_SOURCE = 0
private const val ACCOUNT_BANK = 1
private const val ACCOUNT_CARD = 2

internal fun encodeLedgerFilterSnapshot(snapshot: LedgerFilterSnapshot): ArrayList<Any> {
    val encoded = ArrayList<Any>()
    encoded.add(SNAPSHOT_VERSION)
    encoded.add(snapshot.selectedMonth.year)
    encoded.add(snapshot.selectedMonth.monthValue)
    encoded.add(snapshot.showAllMonths)
    when (val filter = snapshot.dateFilter) {
        DateFilter.None -> encoded.add(DATE_FILTER_NONE)
        DateFilter.Last7Days -> encoded.add(DATE_FILTER_LAST_7_DAYS)
        DateFilter.Last30Days -> encoded.add(DATE_FILTER_LAST_30_DAYS)
        is DateFilter.Custom -> {
            encoded.add(DATE_FILTER_CUSTOM)
            encoded.add(filter.startMs)
            encoded.add(filter.endMs)
        }
    }
    val accounts = snapshot.selectedAccounts.sortedWith(accountFilterOrder)
    encoded.add(accounts.size)
    for (account in accounts) {
        when (account) {
            is AccountFilterOption.Source -> {
                encoded.add(ACCOUNT_SOURCE)
                encoded.add(account.entry)
            }
            is AccountFilterOption.BankAccount -> {
                encoded.add(ACCOUNT_BANK)
                encoded.add(account.entry)
                encoded.add(account.pan != null)
                encoded.add(account.pan.orEmpty())
                encoded.add(account.singleBankForEntry)
                val aliases = account.panAliases.sorted()
                encoded.add(aliases.size)
                aliases.forEach { encoded.add(it) }
            }
            is AccountFilterOption.CreditCard -> {
                encoded.add(ACCOUNT_CARD)
                encoded.add(account.entry)
                encoded.add(account.pan != null)
                encoded.add(account.pan.orEmpty())
            }
        }
    }
    return encoded
}

internal fun decodeLedgerFilterSnapshot(saved: Any?): LedgerFilterSnapshot? {
    val values = SnapshotValues(saved as? List<*> ?: return null)
    if (values.int() != SNAPSHOT_VERSION) return null
    val year = values.int() ?: return null
    val month = values.int() ?: return null
    val selectedMonth = runCatching { YearMonth.of(year, month) }.getOrNull() ?: return null
    val showAllMonths = values.boolean() ?: return null
    val dateFilter = when (values.int() ?: return null) {
        DATE_FILTER_NONE -> DateFilter.None
        DATE_FILTER_LAST_7_DAYS -> DateFilter.Last7Days
        DATE_FILTER_LAST_30_DAYS -> DateFilter.Last30Days
        DATE_FILTER_CUSTOM -> {
            val startMs = values.long() ?: return null
            val endMs = values.long() ?: return null
            DateFilter.Custom(startMs, endMs)
        }
        else -> return null
    }
    val accountCount = values.int() ?: return null
    if (accountCount < 0) return null
    val accounts = LinkedHashSet<AccountFilterOption>(accountCount)
    repeat(accountCount) {
        val account = when (values.int() ?: return null) {
            ACCOUNT_SOURCE -> {
                val entry = values.string() ?: return null
                AccountFilterOption.Source(entry)
            }
            ACCOUNT_BANK -> {
                val entry = values.string() ?: return null
                val hasPan = values.boolean() ?: return null
                val panValue = values.string() ?: return null
                val pan = panValue.takeIf { hasPan }
                val singleBankForEntry = values.boolean() ?: return null
                val aliasCount = values.int() ?: return null
                if (aliasCount < 0) return null
                val aliases = LinkedHashSet<String>(aliasCount)
                repeat(aliasCount) {
                    aliases += values.string() ?: return null
                }
                AccountFilterOption.BankAccount(entry, pan, singleBankForEntry, aliases)
            }
            ACCOUNT_CARD -> {
                val entry = values.string() ?: return null
                val hasPan = values.boolean() ?: return null
                val panValue = values.string() ?: return null
                val pan = panValue.takeIf { hasPan }
                AccountFilterOption.CreditCard(entry, pan)
            }
            else -> return null
        }
        accounts += account
    }
    return LedgerFilterSnapshot(
        selectedMonth = selectedMonth,
        showAllMonths = showAllMonths,
        dateFilter = dateFilter,
        selectedAccounts = accounts,
    )
}

private class SnapshotValues(private val values: List<*>) {
    private var index = 0

    fun next(): Any? = values.getOrNull(index++)

    fun int(): Int? = next() as? Int

    fun long(): Long? = next() as? Long

    fun boolean(): Boolean? = next() as? Boolean

    fun string(): String? = next() as? String
}

private val accountFilterOrder = Comparator<AccountFilterOption> { first, second ->
    compareValuesBy(
        first,
        second,
        { accountTypeOrder(it) },
        { accountEntry(it) },
        { accountPan(it).orEmpty() },
        { if (it is AccountFilterOption.BankAccount && it.singleBankForEntry) 1 else 0 },
        {
            if (it is AccountFilterOption.BankAccount) {
                it.panAliases.sorted().joinToString("\u0000")
            } else {
                ""
            }
        },
    )
}

private fun accountTypeOrder(option: AccountFilterOption): Int = when (option) {
    is AccountFilterOption.Source -> 0
    is AccountFilterOption.BankAccount -> 1
    is AccountFilterOption.CreditCard -> 2
}

private fun accountEntry(option: AccountFilterOption): String = when (option) {
    is AccountFilterOption.Source -> option.entry
    is AccountFilterOption.BankAccount -> option.entry
    is AccountFilterOption.CreditCard -> option.entry
}

private fun accountPan(option: AccountFilterOption): String? = when (option) {
    is AccountFilterOption.Source -> null
    is AccountFilterOption.BankAccount -> option.pan
    is AccountFilterOption.CreditCard -> option.pan
}
