package app.track.app.ui

import app.track.app.TransactionEntity
import app.track.core.parser.Categories

data class MerchantLearning(
    val merchantKey: String,
    val category: String? = null,
    val incomeDefault: Boolean? = null,
    val excludeExpenseDefault: Boolean? = null,
)

internal data class BehaviorUpdatePlan(
    val learning: MerchantLearning?,
    val similar: List<TransactionEntity>,
)

internal fun categoryChangeLearning(tx: TransactionEntity, category: String): MerchantLearning? {
    if (category == Categories.UNCATEGORIZED) return null
    val key = Categories.merchantKey(tx.pos) ?: return null
    val incomeDefault = when (category) {
        Categories.INCOME, Categories.SALARY -> true
        Categories.CREDITS -> false
        else -> null
    }
    return MerchantLearning(key, category = category, incomeDefault = incomeDefault)
}

internal fun incomeChangeLearning(tx: TransactionEntity, isIncome: Boolean): MerchantLearning? {
    val key = Categories.merchantKey(tx.pos) ?: return null
    return MerchantLearning(key, incomeDefault = isIncome)
}

internal fun excludeChangeLearning(tx: TransactionEntity, excluded: Boolean): MerchantLearning? {
    val key = Categories.merchantKey(tx.pos) ?: return null
    return MerchantLearning(key, excludeExpenseDefault = excluded)
}

internal fun planCategoryChange(
    tx: TransactionEntity,
    allTransactions: List<TransactionEntity>,
    category: String,
): BehaviorUpdatePlan = BehaviorUpdatePlan(
    learning = categoryChangeLearning(tx, category),
    similar = findSimilarTransactions(tx, allTransactions) {
        (it.category ?: Categories.UNCATEGORIZED) != category
    },
)

internal fun planIncomeChange(
    tx: TransactionEntity,
    allTransactions: List<TransactionEntity>,
    isIncome: Boolean,
): BehaviorUpdatePlan = BehaviorUpdatePlan(
    learning = incomeChangeLearning(tx, isIncome),
    similar = findSimilarTransactions(tx, allTransactions) {
        isCreditCandidateForIncome(it) && it.isIncome != isIncome
    },
)

internal fun planExcludeChange(
    tx: TransactionEntity,
    allTransactions: List<TransactionEntity>,
    excluded: Boolean,
): BehaviorUpdatePlan = BehaviorUpdatePlan(
    learning = excludeChangeLearning(tx, excluded),
    similar = findSimilarTransactions(tx, allTransactions) {
        isSpendCandidateForExclude(it) && it.excludeFromExpense != excluded
    },
)
