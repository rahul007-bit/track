package app.track.app.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.mutableStateOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TransactionsScreenStateTest {

    private fun state(
        inspectedTxId: Long? = null,
        query: String = "",
        typeFilter: TxFilter = TxFilter.ALL,
        category: String? = null,
        searchOpen: Boolean = false,
        expandedGroupIds: Set<Long> = emptySet(),
    ): TransactionsScreenState = TransactionsScreenState(
        queryState = mutableStateOf(query),
        typeFilterState = mutableStateOf(typeFilter),
        categoryState = mutableStateOf(category),
        inspectedTxIdState = mutableStateOf(inspectedTxId),
        expandedGroupIdsState = mutableStateOf(expandedGroupIds),
        listState = LazyListState(),
        accountStripScroll = LazyListState(),
        typeChipScroll = ScrollState(0),
        searchOpenState = mutableStateOf(searchOpen),
    )

    @Test
    fun `inspected transaction defaults to null`() {
        assertNull(state().inspectedTxId)
    }

    @Test
    fun `an inspected id supplied by the caller is exposed unchanged`() {
        assertEquals(42L, state(inspectedTxId = 42L).inspectedTxId)
    }

    @Test
    fun `setting and dismissing the inspected id preserves ledger filters`() {
        val screenState = state(
            query = "synthetic query",
            typeFilter = TxFilter.SPENDS,
            category = "Synthetic Category",
            searchOpen = true,
        )

        screenState.inspectedTxId = 7L
        assertEquals(7L, screenState.inspectedTxId)
        assertLedgerFiltersUnchanged(screenState)

        screenState.inspectedTxId = null
        assertNull(screenState.inspectedTxId)
        assertLedgerFiltersUnchanged(screenState)
    }

    @Test
    fun `separate holders do not share inspected id mutation`() {
        val first = state()
        val second = state()

        first.inspectedTxId = 11L
        second.inspectedTxId = 22L

        assertEquals(11L, first.inspectedTxId)
        assertEquals(22L, second.inspectedTxId)

        first.inspectedTxId = null
        assertNull(first.inspectedTxId)
        assertEquals(22L, second.inspectedTxId)
    }

    @Test
    fun `sort defaults to newest first and survives inspecting a transaction`() {
        val screenState = state(
            query = "synthetic query",
            typeFilter = TxFilter.SPENDS,
            category = "Synthetic Category",
            searchOpen = true,
        )

        assertEquals(TransactionSort.NEWEST_FIRST, screenState.sort)
        screenState.sort = TransactionSort.HIGHEST_SPEND
        screenState.inspectedTxId = 7L
        assertEquals(TransactionSort.HIGHEST_SPEND, screenState.sort)
        assertLedgerFiltersUnchanged(screenState)

        screenState.inspectedTxId = null
        assertEquals(TransactionSort.HIGHEST_SPEND, screenState.sort)
    }

    @Test
    fun `toggleExpandedGroup toggles individual parent ids without affecting filters`() {
        val screenState = state(
            query = "synthetic query",
            typeFilter = TxFilter.SPENDS,
            category = "Synthetic Category",
            searchOpen = true,
        )

        screenState.toggleExpandedGroup(101L)
        screenState.toggleExpandedGroup(202L)
        assertEquals(setOf(101L, 202L), screenState.expandedGroupIds)

        screenState.toggleExpandedGroup(101L)
        assertEquals(setOf(202L), screenState.expandedGroupIds)
        assertLedgerFiltersUnchanged(screenState)
    }

    private fun assertLedgerFiltersUnchanged(state: TransactionsScreenState) {
        assertEquals("synthetic query", state.query)
        assertEquals(TxFilter.SPENDS, state.selectedTypeFilter)
        assertEquals("Synthetic Category", state.selectedCategory)
        assertTrue(state.searchOpen)
    }
}
