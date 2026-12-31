package app.track.app.ui

import app.track.app.TransactionEntity
import app.track.core.parser.Categories
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TransactionLearningTest {

    private fun tx(
        id: Long,
        pos: String?,
        type: String = "upi",
        isIncome: Boolean = false,
        category: String? = null,
        exclude: Boolean = false,
    ) = TransactionEntity(
        id = id,
        smsFingerprint = "learn-$id",
        sender = "AD-SYNTH",
        body = "Synthetic learning row $id",
        amountPaise = 10_000L,
        dateMs = 1_790_000_000_000L + id,
        smsTimeMs = 1_790_000_000_000L + id,
        smsType = "transaction",
        pos = pos,
        transactionType = type,
        transactionCategory = null,
        patternUid = "synthetic",
        entry = "Synthetic Bank",
        isIncome = isIncome,
        category = category,
        excludeFromExpense = exclude,
    )

    @Test
    fun `category change is learned immediately even when similar rows exist`() {
        val target = tx(1, "Swiggy", category = Categories.FOOD)
        val similar = tx(2, "Swiggy", category = Categories.FOOD)
        val plan = planCategoryChange(target, listOf(target, similar), Categories.GROCERIES)
        assertEquals(MerchantLearning("swiggy", category = "Groceries", incomeDefault = null), plan.learning)
        assertEquals(listOf(2L), plan.similar.map { it.id })
        assertNotNull(plan.learning, "learning must not depend on the similar prompt")
    }

    @Test
    fun `category change guards no key and uncategorized`() {
        assertNull(categoryChangeLearning(tx(1, null), Categories.FOOD))
        assertNull(categoryChangeLearning(tx(1, "!!"), Categories.FOOD))
        assertNull(categoryChangeLearning(tx(1, "Swiggy"), Categories.UNCATEGORIZED))
        assertNull(learningForCategoryUncategorized(tx(1, "Swiggy")))
    }

    private fun learningForCategoryUncategorized(tx: TransactionEntity): MerchantLearning? =
        categoryChangeLearning(tx, Categories.UNCATEGORIZED)

    @Test
    fun `income and exclude choices are learned immediately and guarded`() {
        val target = tx(1, "ACME T", type = "credit", isIncome = true, category = Categories.INCOME)
        val similar = tx(2, "ACME T", type = "credit", isIncome = true, category = Categories.INCOME)
        val incomePlan = planIncomeChange(target, listOf(target, similar), false)
        assertEquals(MerchantLearning("acme t", incomeDefault = false), incomePlan.learning)
        assertEquals(listOf(2L), incomePlan.similar.map { it.id })

        val spend = tx(3, "Sample Store")
        val spendSimilar = tx(4, "Sample Store")
        val excludePlan = planExcludeChange(spend, listOf(spend, spendSimilar), true)
        assertEquals(MerchantLearning("sample store", excludeExpenseDefault = true), excludePlan.learning)
        assertEquals(listOf(4L), excludePlan.similar.map { it.id })

        assertNull(incomeChangeLearning(tx(5, null), true))
        assertNull(excludeChangeLearning(tx(6, null), true))
    }

    @Test
    fun `category change to income or credits learns the matching income default`() {
        val target = tx(1, "ACME T", type = "credit")
        assertEquals(
            MerchantLearning("acme t", category = Categories.INCOME, incomeDefault = true),
            categoryChangeLearning(target, Categories.INCOME),
        )
        assertEquals(false, categoryChangeLearning(target, Categories.CREDITS)?.incomeDefault)
        assertEquals(true, categoryChangeLearning(target, Categories.SALARY)?.incomeDefault)
        assertNull(categoryChangeLearning(target, Categories.FOOD)?.incomeDefault)
        assertTrue(categoryChangeLearning(target, Categories.FOOD)?.category == Categories.FOOD)
    }
}
