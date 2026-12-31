package app.track.app.ui

import app.track.app.Graph
import app.track.app.TransactionEntity

/**
 * Donation candidates: parsed wallet/transport/biller SMS (their templates are not
 * covered by bank rules). Bank/card SMS, not-transactions and manual entries never
 * qualify; already-shared rows stay offerable so the user can send them again.
 */
object DonationEligibility {

    private val NON_BANK_ACCOUNT_TYPES = setOf("wallet", "phone")

    fun transaction(tx: TransactionEntity): Boolean {
        if (tx.smsType != "transaction" || tx.patternUid == "manual") return false
        val accountType = Graph.engine.accountTypeFor(tx.patternUid)
        return accountType != null && accountType in NON_BANK_ACCOUNT_TYPES
    }
}
