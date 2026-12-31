package app.track.app.ui.split

import app.track.app.SplitExpenseEntity
import app.track.app.SplitExpensePartEntity
import app.track.app.SplitExpensePayerEntity
import app.track.app.SplitExpenseRecord
import app.track.app.SplitMemberEntity
import app.track.core.split.SplitMethod
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class AddExpenseModelTest {
    private fun member(id: String, name: String, isMe: Boolean = false) = SplitMemberEntity(
        id = id,
        groupId = "g",
        name = name,
        isMe = isMe,
        removed = false,
        updatedAtMs = 0L,
        deleted = false,
    )

    private val people = listOf(member("a", "You", isMe = true), member("b", "Amit"), member("c", "Priya"))
    private val dinner = AddExpenseDraft(dateMs = 0L, groupId = "g", title = "Dinner", amountText = "1200")

    private fun line(draft: AddExpenseDraft) = addExpenseResultLine(draft, people)

    @Test
    fun rupeeInputKeepsOneDecimalPointAndTwoPlaces() {
        assertEquals("1200.50", cleanRupeeInput("₹1,200.505"))
        assertEquals("0.5", cleanRupeeInput(".5"))
        assertEquals("12.", cleanRupeeInput("12."))
        assertEquals("", cleanRupeeInput("abc"))
        assertEquals(120_050L, parseRupeeInput("1200.5"))
        assertEquals(1_200L, parseRupeeInput("12."))
        assertEquals(0L, parseRupeeInput(""))
    }

    @Test
    fun equalSplitIsReadyWithTitleAndAmount() {
        assertTrue(dinner.canSave(people))
        assertEquals(AddExpenseLine("₹400 each"), line(dinner))
        assertFalse(dinner.copy(title = " ").canSave(people))
        assertFalse(dinner.copy(amountText = "").canSave(people))
        assertNull(line(dinner.copy(amountText = "")))
    }

    @Test
    fun unevenPaiseSaysAbout() {
        assertEquals("About ₹33.33 each", line(dinner.copy(amountText = "100"))?.text)
    }

    @Test
    fun leavingSomeoneOutSplitsBetweenTheRest() {
        val draft = dinner.copy(leftOut = setOf("c"))
        assertEquals("₹600 each, 2 of 3 people", line(draft)?.text)
        assertEquals(setOf("a", "b"), draft.parts(people).keys)
    }

    @Test
    fun nobodyPickedCannotBeSaved() {
        val draft = dinner.copy(leftOut = setOf("a", "b", "c"))
        assertEquals(AddExpenseLine("Pick at least one person", needsFixing = true), line(draft))
        assertFalse(draft.canSave(people))
    }

    @Test
    fun exactAmountsMustAddUp() {
        val short = dinner.copy(method = SplitMethod.EXACT, exactTexts = mapOf("a" to "500", "b" to "300"))
        assertEquals(AddExpenseLine("₹400 left", needsFixing = true), line(short))
        assertFalse(short.canSave(people))
        val over = short.copy(exactTexts = short.exactTexts + ("c" to "500"))
        assertEquals("₹100 too much", line(over)?.text)
        val right = short.copy(exactTexts = short.exactTexts + ("c" to "400"))
        assertEquals(AddExpenseLine("Your share is ₹500"), line(right))
        assertTrue(right.canSave(people))
    }

    @Test
    fun sharesDefaultToOneEach() {
        val draft = dinner.copy(method = SplitMethod.SHARES, weights = mapOf("a" to 2))
        assertEquals("Your share is ₹600", line(draft)?.text)
        assertEquals(mapOf("a" to 60_000L, "b" to 30_000L, "c" to 30_000L), draft.shares(people))
        assertEquals("You're not in this one", line(draft.copy(weights = mapOf("a" to 0)))?.text)
    }

    @Test
    fun severalPayersMustAddUp() {
        val short = dinner.copy(payerAmounts = mapOf("a" to "1000", "b" to ""))
        assertEquals(AddExpenseLine("Who paid: ₹200 left", needsFixing = true), line(short))
        assertFalse(short.canSave(people))
        val right = short.copy(payerAmounts = mapOf("a" to "1000", "b" to "200"))
        assertTrue(right.canSave(people))
        assertEquals("2 people", addExpensePayerWord(right, people))
    }

    @Test
    fun payerWordNamesOnePerson() {
        assertEquals("you", addExpensePayerWord(dinner, people))
        assertEquals("Amit", addExpensePayerWord(dinner.copy(payerId = "b"), people))
    }

    @Test
    fun changingGroupClearsChoicesAboutPeople() {
        val changed = dinner.copy(payerId = "b", leftOut = setOf("c")).withGroup("other")
        assertEquals(dinner.copy(groupId = "other"), changed)
        val same = dinner.copy(payerId = "b")
        assertEquals(same, same.withGroup("g"))
    }

    @Test
    fun dateLabelUsesPlainWordsForRecentDays() {
        val today = LocalDate.of(2026, 12, 25)
        fun word(date: LocalDate) =
            addExpenseDateLabel(date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(), today, ZoneOffset.UTC)
        assertEquals("Today", word(today))
        assertEquals("Yesterday", word(today.minusDays(1)))
        assertTrue(word(today.minusDays(6)).startsWith("19 Dec"))
    }

    @Test
    fun editingKeepsWhatWasSaved() {
        for (original in listOf(
            dinner.copy(leftOut = setOf("c")),
            dinner.copy(payerId = "b", method = SplitMethod.EXACT, exactTexts = mapOf("a" to "700", "b" to "500")),
            dinner.copy(method = SplitMethod.SHARES, weights = mapOf("a" to 2, "c" to 0)),
            dinner.copy(payerAmounts = mapOf("a" to "1000", "b" to "200")),
        )) {
            val stored = requireNotNull(original.toStoreDraft(people))
            val record = SplitExpenseRecord(
                expense = SplitExpenseEntity(
                    id = "e",
                    groupId = "g",
                    title = stored.title,
                    amountPaise = stored.amountPaise,
                    dateMs = stored.dateMs,
                    method = stored.method.name,
                    transactionId = null,
                    updatedAtMs = 0L,
                    deleted = false,
                ),
                parts = stored.parts.map { SplitExpensePartEntity("e", it.key, it.value, 0L, false) },
                payers = stored.payers.map { SplitExpensePayerEntity("e", it.key, it.value, 0L, false) },
            )
            assertEquals(stored.copy(id = "e"), addExpenseDraftOf(record, people).toStoreDraft(people))
        }
    }
}
