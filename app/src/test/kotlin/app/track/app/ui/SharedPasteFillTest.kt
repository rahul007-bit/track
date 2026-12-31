package app.track.app.ui

import app.track.app.ManualTxKind
import app.track.app.analyzeSharedText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SharedPasteFillTest {

    @Test
    fun `shared income text fills income direction and amount`() {
        val analysis = analyzeSharedText(
            "Rs 500 credited to your account from SYNTHETIC STUDIO on 12-12-2026.",
        )
        val fill = assertNotNull(sharedPasteFill(analysis, accountOptions = emptyList()))

        assertEquals(ManualTxKind.INCOME, fill.kind)
        assertEquals("500", fill.amountText)
        assertEquals("Cash", fill.sourceEntry)
    }

    @Test
    fun `shared card text selects the known card when the last four match`() {
        val analysis = analyzeSharedText(
            "Rs 1,249 spent on SYNTHETIC BANK credit card XX4321 at SYNTHETIC MART.",
        )
        val fill = assertNotNull(
            sharedPasteFill(
                analysis = analysis,
                accountOptions = listOf(
                    AccountFilterOption.CreditCard(entry = "SYNTHETIC BANK", pan = "4321"),
                ),
            ),
        )

        assertEquals(ManualTxKind.SPEND, fill.kind)
        assertEquals("SYNTHETIC BANK", fill.sourceEntry)
        assertEquals("4321", fill.sourcePan)
        assertTrue(fill.sourceIsCard)
        assertEquals("1249", fill.amountText)
    }

    @Test
    fun `shared bank email selects the matching account by mask and keeps the reference`() {
        val email = "Hi TEST USER,\n" +
            "₹340 debited from your slice account xx4321 via UPI.\n" +
            "Transaction date\t16-Dec-26\nTo\tMr SYNTHETIC PAYEE\nRRN\t100000000001"
        val analysis = analyzeSharedText(email)
        val fill = assertNotNull(
            sharedPasteFill(
                analysis = analysis,
                accountOptions = listOf(
                    AccountFilterOption.CreditCard(entry = "Slice", pan = "9999"),
                    AccountFilterOption.BankAccount(entry = "Slice", pan = "4321", singleBankForEntry = true),
                ),
            ),
        )

        assertEquals(ManualTxKind.SPEND, fill.kind)
        assertEquals("Slice", fill.sourceEntry)
        assertEquals("4321", fill.sourcePan)
        assertEquals(false, fill.sourceIsCard)
        assertEquals("340", fill.amountText)
        assertEquals("SYNTHETIC PAYEE", fill.note)
        assertEquals("100000000001", fill.reference)
        assertTrue(fill.message.contains("Slice ••4321"))
    }

    @Test
    fun `bank mask never falls back to cash when no account matches`() {
        val withBankName = assertNotNull(
            sharedPasteFill(
                analyzeSharedText("₹340 debited from your slice account xx4321 via UPI."),
                accountOptions = emptyList(),
            ),
        )
        assertEquals("Slice", withBankName.sourceEntry)
        assertEquals("4321", withBankName.sourcePan)
        assertEquals(false, withBankName.sourceIsCard)

        val maskOnly = assertNotNull(
            sharedPasteFill(
                analyzeSharedText("Rs 250 debited from A/c XX1234 to SYNTHETIC SHOP on 04-12-26."),
                accountOptions = emptyList(),
            ),
        )
        assertEquals("Bank", maskOnly.sourceEntry)
        assertEquals("1234", maskOnly.sourcePan)
        assertEquals(false, maskOnly.sourceIsCard)
    }

    @Test
    fun `credited email fills income into the matched bank account`() {
        val fill = assertNotNull(
            sharedPasteFill(
                analyzeSharedText(
                    "Hi TEST USER,\n₹2,500 credited to your slice account xx4321 via UPI.\n" +
                        "Transaction date\t15-Dec-26\nFrom\tMr SYNTHETIC SENDER\nRRN\t100000000002",
                ),
                accountOptions = listOf(
                    AccountFilterOption.BankAccount(entry = "Slice", pan = "4321", singleBankForEntry = true),
                ),
            ),
        )

        assertEquals(ManualTxKind.INCOME, fill.kind)
        assertEquals("Slice", fill.sourceEntry)
        assertEquals("4321", fill.sourcePan)
        assertEquals(false, fill.sourceIsCard)
        assertEquals("2500", fill.amountText)
        assertEquals("SYNTHETIC SENDER", fill.note)
        assertEquals("100000000002", fill.reference)
    }

    @Test
    fun `email wording fills credit card and debit card into the right source`() {
        val cardFill = assertNotNull(
            sharedPasteFill(
                analyzeSharedText(
                    "Transaction alert for your credit card\n" +
                        "Dear Customer, Transaction Amount: INR 1,234.00 Merchant Name: Sample Merchant " +
                        "Date & Time: 05-01-2027 10:15 Credit card ending 1234 has been used for a transaction.",
                ),
                accountOptions = listOf(
                    AccountFilterOption.CreditCard(entry = "SYNTHETIC BANK", pan = "1234"),
                    AccountFilterOption.BankAccount(entry = "SYNTHETIC BANK", pan = "4321", singleBankForEntry = true),
                ),
            ),
        )
        assertEquals(ManualTxKind.SPEND, cardFill.kind)
        assertEquals("SYNTHETIC BANK", cardFill.sourceEntry)
        assertEquals("1234", cardFill.sourcePan)
        assertEquals(true, cardFill.sourceIsCard)
        assertEquals("Sample Merchant", cardFill.note)

        val debitFill = assertNotNull(
            sharedPasteFill(
                analyzeSharedText(
                    "Dear Customer, Amount: Rs. 500 spent using your SYNTHETIC BANK Debit Card XX4321 " +
                        "at Sample Merchant on 05-01-2027.",
                ),
                accountOptions = listOf(
                    AccountFilterOption.CreditCard(entry = "SYNTHETIC BANK", pan = "4321"),
                    AccountFilterOption.BankAccount(entry = "SYNTHETIC BANK", pan = "4321", singleBankForEntry = true),
                ),
            ),
        )
        assertEquals(ManualTxKind.SPEND, debitFill.kind)
        assertEquals("SYNTHETIC BANK", debitFill.sourceEntry)
        assertEquals("4321", debitFill.sourcePan)
        assertEquals(false, debitFill.sourceIsCard)
        assertEquals("500", debitFill.amountText)
    }
}
