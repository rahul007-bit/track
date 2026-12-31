package app.track.app

import app.track.core.parser.Categories
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class IngestLookupsTest {

    @Test
    fun `own transfer names come from learned self-transfer categories`() {
        val lookups = IngestLookups(
            behaviors = mapOf(
                "test payee" to MerchantBehaviorEntity("test payee", category = Categories.SELF_TRANSFER),
                "swiggy" to MerchantBehaviorEntity("swiggy", category = Categories.FOOD),
            ),
            learnedCategories = mapOf(
                "test payee" to Categories.SELF_TRANSFER,
                "swiggy" to Categories.FOOD,
            ),
            knownAccounts = emptyList(),
        )

        assertEquals(setOf("test payee"), lookups.ownTransferNames)
    }

    @Test
    fun `behavior lookup uses the same merchant keys as the per-row query`() {
        val lookups = IngestLookups(
            behaviors = mapOf("swiggy" to MerchantBehaviorEntity("swiggy", category = Categories.FOOD)),
            learnedCategories = mapOf("swiggy" to Categories.FOOD),
            knownAccounts = emptyList(),
        )

        assertEquals(Categories.FOOD, lookups.behaviorFor("SWIGGY ORDER")?.category)
        assertNull(lookups.behaviorFor("Some Local Shop"))
    }

    @Test
    fun `behavior lookup matches bank envelope aliases and ignores old generic keys`() {
        val lookups = IngestLookups(
            behaviors = mapOf(
                "sample paytm" to MerchantBehaviorEntity("sample paytm", category = Categories.FOOD),
                "sample hdfcbank" to MerchantBehaviorEntity("sample hdfcbank", category = Categories.SHOPPING),
                "pur sample mart city" to MerchantBehaviorEntity("pur sample mart city", category = Categories.SHOPPING),
                "hdfc0000001 ravi kumar" to MerchantBehaviorEntity("hdfc0000001 ravi kumar", category = Categories.FOOD),
                "transfer i" to MerchantBehaviorEntity("transfer i", category = Categories.GROCERIES),
            ),
            learnedCategories = mapOf(
                "sample paytm" to Categories.FOOD,
                "sample hdfcbank" to Categories.SHOPPING,
                "pur sample mart city" to Categories.SHOPPING,
                "hdfc0000001 ravi kumar" to Categories.FOOD,
                "transfer i" to Categories.GROCERIES,
            ),
            knownAccounts = emptyList(),
        )

        assertEquals(Categories.FOOD, lookups.behaviorFor("sample@paytm")?.category)
        assertEquals(Categories.SHOPPING, lookups.behaviorFor("sample@hdfcbank")?.category)
        assertEquals(Categories.SHOPPING, lookups.behaviorFor("PUR/SAMPLE MART/CITY")?.category)
        assertEquals(Categories.FOOD, lookups.behaviorFor("NEFT-HDFC0000001-Ravi Kumar")?.category)
        assertNull(lookups.behaviorFor("123456789012 Transfer I."))
        assertNull(lookups.behaviorFor("Transfer I"))
        val shared = IngestLookups(
            behaviors = mapOf("sample" to MerchantBehaviorEntity("sample", category = Categories.FOOD)),
            learnedCategories = mapOf("sample" to Categories.FOOD),
            knownAccounts = emptyList(),
        )
        assertEquals(Categories.FOOD, shared.behaviorFor("sample@paytm")?.category)
        assertEquals(Categories.FOOD, shared.behaviorFor("sample@hdfcbank")?.category)
        assertNull(shared.behaviorFor("other@paytm"))
    }

    @Test
    fun `only bank and card pans count as own accounts`() {
        assertTrue(IngestLookups.isOwnAccountPan("4417", "transaction", "upi"))
        assertTrue(IngestLookups.isOwnAccountPan("1234", "transaction", "credit_card"))

        assertFalse(IngestLookups.isOwnAccountPan(null, "transaction", "upi"))
        assertFalse(IngestLookups.isOwnAccountPan("", "transaction", "upi"))
        assertFalse(IngestLookups.isOwnAccountPan("4417", "statement", "bill_pay"))
        assertFalse(IngestLookups.isOwnAccountPan("9876543210", "transaction", "bill_pay"))
        assertFalse(IngestLookups.isOwnAccountPan("4417", "transaction", "internal_transfer"))
        assertFalse(IngestLookups.isOwnAccountPan("4417", "transaction", null))
    }

    @Test
    fun `accounts inserted earlier in the chunk are visible to later rows`() {
        val lookups = IngestLookups(
            behaviors = emptyMap(),
            learnedCategories = emptyMap(),
            knownAccounts = listOf(KnownAccountPan(entry = "Slice Bank", pan = "4417")),
        )

        lookups.rememberAccount("Kotak Bank", "1234", "transaction", "debit_card")
        lookups.rememberAccount("Kotak Bank", "1234", "transaction", "debit_card")
        lookups.rememberAccount("Airtel", "9876543210", "transaction", "bill_pay")

        val expected: List<Pair<String, String?>> = listOf(
            "Slice Bank" to "4417",
            "Kotak Bank" to "1234",
        )
        assertEquals(expected, lookups.ownAccounts)
    }
}
