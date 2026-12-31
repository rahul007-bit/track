package app.track.app.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue

/**
 * Transactions UI state that must survive the screen leaving composition and
 * process recreation. Owned by TrackRoot, above AnimatedContent, because
 * AnimatedContent does not retain removed content's local remembers.
 */
@Stable
class TransactionsScreenState internal constructor(
    internal val queryState: MutableState<String>,
    internal val typeFilterState: MutableState<TxFilter>,
    internal val categoryState: MutableState<String?>,
    internal val inspectedTxIdState: MutableState<Long?>,
    internal val expandedGroupIdsState: MutableState<Set<Long>>,
    val listState: LazyListState,
    val accountStripScroll: LazyListState,
    val typeChipScroll: ScrollState,
    internal val searchOpenState: MutableState<Boolean> = mutableStateOf(false),
    internal val focusSearchPendingState: MutableState<Boolean> = mutableStateOf(false),
    internal val sortState: MutableState<TransactionSort> = mutableStateOf(TransactionSort.NEWEST_FIRST),
) {
    var query: String by queryState
    var selectedTypeFilter: TxFilter by typeFilterState
    var selectedCategory: String? by categoryState
    var searchOpen: Boolean by searchOpenState
    var focusSearchPending: Boolean by focusSearchPendingState
    var sort: TransactionSort by sortState

    /** Transaction whose detail sheet is open, set by Home cards and bill notifications before navigating. */
    var inspectedTxId: Long? by inspectedTxIdState

    var expandedGroupIds: Set<Long> by expandedGroupIdsState
    var renderLimit: Int by mutableStateOf(DEFAULT_TX_RENDER_LIMIT)

    fun loadMore() {
        renderLimit += DEFAULT_TX_RENDER_LIMIT
    }

    fun resetRenderLimit() {
        renderLimit = DEFAULT_TX_RENDER_LIMIT
    }

    fun toggleExpandedGroup(parentId: Long) {
        expandedGroupIds = if (parentId in expandedGroupIds) {
            expandedGroupIds - parentId
        } else {
            expandedGroupIds + parentId
        }
    }

    companion object {
        const val DEFAULT_TX_RENDER_LIMIT = 1_000
    }
}

@Composable
fun rememberTransactionsScreenState(): TransactionsScreenState {
    val query = rememberSaveable { mutableStateOf("") }
    val typeFilter = rememberSaveable(stateSaver = txFilterSaver) {
        mutableStateOf(TxFilter.ALL)
    }
    val category = rememberSaveable { mutableStateOf<String?>(null) }
    val searchOpen = rememberSaveable { mutableStateOf(false) }
    val focusSearchPending = rememberSaveable { mutableStateOf(false) }
    val sort = rememberSaveable(stateSaver = transactionSortSaver) {
        mutableStateOf(TransactionSort.NEWEST_FIRST)
    }
    val inspectedTxId = rememberSaveable { mutableStateOf<Long?>(null) }
    val expandedGroupIds = rememberSaveable(stateSaver = longSetSaver) {
        mutableStateOf(emptySet())
    }
    val listState = rememberSaveable(saver = LazyListState.Saver) { LazyListState() }
    val accountStripScroll = rememberSaveable(saver = LazyListState.Saver) { LazyListState() }
    val typeChipScroll = rememberSaveable(saver = ScrollState.Saver) { ScrollState(0) }

    return remember {
        TransactionsScreenState(
            queryState = query,
            typeFilterState = typeFilter,
            categoryState = category,
            inspectedTxIdState = inspectedTxId,
            expandedGroupIdsState = expandedGroupIds,
            listState = listState,
            accountStripScroll = accountStripScroll,
            typeChipScroll = typeChipScroll,
            searchOpenState = searchOpen,
            focusSearchPendingState = focusSearchPending,
            sortState = sort,
        )
    }
}

private val txFilterSaver = Saver<TxFilter, String>(
    save = { it.name },
    restore = { name -> TxFilter.entries.firstOrNull { it.name == name } ?: TxFilter.ALL },
)

private val transactionSortSaver = Saver<TransactionSort, String>(
    save = { it.name },
    restore = { name -> transactionSortFromSavedName(name) },
)

private val longSetSaver = Saver<Set<Long>, ArrayList<Long>>(
    save = { ArrayList(it) },
    restore = { it.toSet() },
)
