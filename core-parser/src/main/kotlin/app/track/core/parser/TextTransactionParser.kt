package app.track.core.parser

import java.time.LocalDate
import java.util.Locale

enum class TextTxDirection {
    SPEND,
    INCOME,
    TRANSFER,
}

data class TextTransactionCandidate(
    val amountPaise: Paise,
    val direction: TextTxDirection,
    val date: LocalDate,
    val payee: String?,
    val category: String,
    val isCard: Boolean = false,
    val cardLast4: String? = null,
    val source: String? = null,
    val accountLast4: String? = null,
    val reference: String? = null,
    val transactionType: String = when (direction) {
        TextTxDirection.SPEND -> "upi"
        TextTxDirection.INCOME -> "upi_credit"
        TextTxDirection.TRANSFER -> "internal_transfer"
    },
)

/**
 * Best-effort extraction from a pasted SMS, bank alert or email receipt.
 * The transaction clause is chosen first (balance/limit, due, statement, advice
 * and footer sentences are ignored), then fields are read from it before falling
 * back to labelled lines or other non-footer transaction text.
 */
object TextTransactionParser {

    private enum class AccountKind { BANK, DEBIT_CARD, CREDIT_CARD }

    private enum class UnitKind {
        TRANSACTION,
        TRANSACTION_CONTEXT,
        LABEL,
        CONTEXT,
        BALANCE,
        DUE,
        FOOTER,
        FAILED,
        FUTURE,
        STATEMENT,
    }

    private data class RawUnit(val text: String, val label: String?, val value: String?)
    private data class Unit(val text: String, val kind: UnitKind, val label: String?, val value: String?)
    private data class AmountHit(val amountPaise: Paise, val index: Int, val score: Int, val length: Int)

    private val zeroWidthChars = Regex("[\u200B\u200C\u200D\uFEFF]")
    private val htmlEntity = Regex("""&#\d+;|&#[xX][0-9a-fA-F]+;|&[a-zA-Z]+;""")
    private val greeting = Regex("""(?i)(?:dear|hi|hello)[ \t]+[a-z][a-z .'-]{0,40}?[ \t]*(?:,|\n)""")
    private val whitespace = Regex("""\s+""")

    private val labelLineRegex = Regex(
        """^\s*([A-Za-z][A-Za-z0-9 &/._-]{0,34}?)\s*(?::|\t+|\s+-\s+)\s*(.*)$""",
    )
    private val compositeLabelSplit = Regex(
        """\s+(?:/|\|)\s+(?=[A-Za-z][A-Za-z &/]{1,25}\s*(?:-|:|\t))""",
    )

    private val balanceLabels = setOf(
        "available balance", "avl bal", "avl. bal", "avbl bal", "updated balance", "current balance",
        "closing balance", "balance", "total outstanding", "outstanding", "outstanding amount",
        "credit limit", "available limit", "available credit limit", "avl lmt", "avail lmt",
        "unbilled", "statement balance",
    )
    private val dueLabels = setOf(
        "total amount due", "total due", "amount due", "minimum due", "min due", "min. due",
        "minimum amount due", "payment due", "payment due date", "due date",
    )
    private val amountLabels = setOf(
        "transaction amount", "txn amount", "amount", "debit amount", "credit amount",
        "purchase amount", "payment amount", "total amount", "order total", "grand total",
    )
    private val payeeLabels = setOf(
        "merchant name", "merchant", "payee name", "payee", "paid to", "to", "beneficiary name",
        "beneficiary", "sender name", "sender", "remitter name", "remitter", "received from", "from",
    )
    private val dateLabels = setOf(
        "transaction date", "txn date", "date", "date & time", "date and time",
        "transaction date & time", "txn date & time",
    )
    private val accountLabels = setOf(
        "account number", "account no", "account no.", "account", "a/c", "a/c no", "a/c no.",
        "card number", "card no", "card no.", "card", "paid from", "source account",
    )
    private val referenceLabels = setOf(
        "reference", "ref", "ref no", "ref no.", "reference no", "reference no.",
        "transaction id", "txn id", "transaction ref", "txn ref", "rrn", "utr", "upi ref",
        "imps ref", "rrn no", "upi ref no", "upi ref no.", "upi ref number", "upi ref no",
        "utr no", "utr no.", "rrn no.", "txn ref no", "transaction ref no",
    )
    private val statusLabels = setOf("status", "transaction status", "txn status", "payment status")
    private val negativeStatusValueRegex = Regex(
        """(?i)\b(?:pending|processing|failed|declined|rejected|cancell?ed|returned|scheduled|due|unpaid|""" +
            """requested|incomplete|initiated|awaiting|expired|not\s+paid|no\s+amount\s+debited)\b""",
    )
    private val transactionFieldLabels = amountLabels + payeeLabels + dateLabels + accountLabels + referenceLabels +
        statusLabels +
        setOf(
            "transaction info", "txn info", "description", "narration", "transaction type", "type",
            "category", "transaction category",
        )
    private val inlineLabelRegex = Regex(
        """(?i)\b(?:""" +
            (transactionFieldLabels + balanceLabels + dueLabels + statusLabels)
                .sortedByDescending { it.length }
                .joinToString("|") { Regex.escape(it) } +
            """)\s*:""",
    )
    private val allKnownLabels: Set<String> =
        transactionFieldLabels + balanceLabels + dueLabels + statusLabels
    private val compoundLabelModifiers = setOf(
        "maximum", "minimum", "max", "min", "total", "due", "available", "avl", "avail",
        "current", "closing", "opening", "billed", "unbilled", "bill", "credit", "debit",
        "outstanding", "cashback", "reward", "limit", "approx", "original",
    )
    private val bareFromAccountRegex = Regex(
        """(?i)^(from|to|paid\s+from|paid\s+to)\s+((?:a/c|acct|account|card)\b.*)$""",
    )

    private val recentTransactionRegex = Regex("""(?i)\brecent\s+transactions?\s*[:\-–]?\s*""")

    private val completedEventRegex = Regex(
        """(?i)(?:\b(?:debited|credited|spent|paid|purchased|withdrawn|withdrawal|sent|transferred|""" +
            """remitted|deposited|received|refund(?:ed)?|reversed|reversal|chargeback|disbursed|deducted|charged|""" +
            """cleared|executed|earned|invested|added\s+to\s+(?:your\s+)?wallet|debited\s+by|has\s+a\s+debit|debit\s+by\s+transfer|""" +
            """confirm(?:s|ed)?\s+receipt\s+of|used\s+for\s+(?:a\s+)?(?:transaction|rs|inr|₹)|""" +
            """(?:was|is|has\s+been|have\s+been)\s+successful(?:ly)?|successfully\s+processed|""" +
            """is\s+successful|was\s+successful|has\s+been\s+done|was\s+done|is\s+done|""" +
            """made\s+(?:a\s+|an\s+|online\s+)?purchase|purchase\s+of|used\s+(?:with|on|via|using|through)|""" +
            """recharge\s+of|auto\s+save\s+of|""" +
            """(?:debit|credit)\s+(?:ho\s+gaya|hua|hui)|""" +
            """(?:payment|transaction|transfer|bheja|bheji)[^.]{0,80}(?:kiya\s+gaya|kar\s+diya|ho\s+gaya))\b|""" +
            """जमा|प्राप्त|डेबिट|भुगतान\s+सफल|भुगतान\s+हुआ|सफल\s+हुआ)""",
    )
    private val strictMoneyEvidenceRegex = Regex(
        """(?i)(?:\b(?:debited|credited|spent|paid|purchased|withdrawn|withdrawal|sent|transferred|""" +
            """remitted|deposited|received|refunded|reversed|reversal|chargeback|disbursed|deducted|charged|cleared|executed)\b|""" +
            """\bsuccessfully\s+processed\b|""" +
            """\brefund\b[\s\S]{0,80}?\b(?:processed|credited|received|successful|successfully)\b|""" +
            """\bhas\s+a\s+debit\b|\bdebit\s+(?:by|of)\b|""" +
            """\bdebit\s+by\s+transfer\s+of\b|""" +
            """\b(?:has\s+been|was|is)\s+done\b|""" +
            """\b(?:debit|credit)\s+(?:ho\s+gaya|hua|hui)\b|""" +
            """\b(?:payment|transaction|transfer|bheja|bheji)\b[^.]{0,80}\b(?:kiya\s+gaya|kar\s+diya|ho\s+gaya)\b|""" +
            """जमा|प्राप्त|डेबिट|भुगतान\s+सफल|भुगतान\s+हुआ|सफल\s+हुआ|""" +
            """\b(?:payment|transaction|txn)\s+of\s+(?:rs\.?|inr(?![A-Za-z])|₹)?\s*[\d,]+(?:\.\d{1,2})?\b[\s\S]{0,100}?""" +
            """\b(?:received|credited|successful|successfully|processed|done|completed|paid|sent|made|refunded|reversed)\b|""" +
            """\b(?:received|credited|successful(?:ly)?|processed|completed)\b[\s\S]{0,60}?""" +
            """\b(?:payment|transaction|txn)\s+of\s+(?:rs\.?|inr(?![A-Za-z])|₹)?\s*[\d,]+(?:\.\d{1,2})?\b|""" +
            """\bused\s+for\s+(?:rs\.?|inr(?![A-Za-z])|₹)?\s*[\d,]+(?:\.\d{1,2})?\b|""" +
            """\bused\s+for\s+(?:a\s+)?transaction\s+of\s+(?:rs\.?|inr(?![A-Za-z])|₹)?\s*[\d,]+(?:\.\d{1,2})?\b|""" +
            """\b(?:made|make|makes)\s+(?:a\s+|an\s+|online\s+)?purchase\b|""" +
            """\bpurchase\s+of\s+(?:rs\.?|inr(?![A-Za-z])|₹)?\s*[\d,]+(?:\.\d{1,2})?\b[\s\S]{0,60}?\bmade\b|""" +
            """\b[\d,]+(?:\.\d{1,2})?\s+used\s+(?:with|on|via|using|through)\b|""" +
            """\brecharge\s+of\s+(?:rs\.?|inr(?![A-Za-z])|₹)?\s*[\d,]+(?:\.\d{1,2})?\b[\s\S]{0,70}?\b(?:successful(?:ly)?|completed|done|processed|debited|paid|received)\b|""" +
            """\bauto\s+save\s+of\s+(?:rs\.?|inr(?![A-Za-z])|₹)?\s*[\d,]+(?:\.\d{1,2})?\b[\s\S]{0,70}?\b(?:successful(?:ly)?|completed|done|processed|debited|paid|received)\b|""" +
            """\bconfirm(?:s|ed)?\s+receipt\s+of\s+(?:rs\.?|inr(?![A-Za-z])|₹)?\s*[\d,]+(?:\.\d{1,2})?\b|""" +
            """\badded\b[\s\S]{0,45}\b(?:to\s+(?:your\s+)?wallet|wallet)\b[\s\S]{0,20}?(?:rs\.?|inr(?![A-Za-z])|₹)?\s*[\d,]+|""" +
            """(?:rs\.?|inr(?![A-Za-z])|₹)\s*[\d,]+(?:\.\d{1,2})?[\s\S]{0,30}?\badded\s+to\s+(?:your\s+)?wallet\b)""",
    )
    private val lenientOrderEvidenceRegex = Regex(
        """(?i)\border\s+of\s+(?:rs\.?|inr|₹)?\s*[\d,]+(?:\.\d{1,2})?\b[\s\S]{0,80}?\bsuccessful(?:ly)?\b""",
    )
    private val lenientPurchaseEvidenceRegex = Regex(
        """(?i)\bpurchase\s+of\s+(?:rs\.?|inr|₹)\s*[\d,]+(?:\.\d{1,2})?\b""",
    )
    private val cashbackCreditedCueRegex = Regex(
        """(?i)\bcashback\b[^.]{0,80}\bcredited\b|\bcredited\b[^.]{0,80}\bcashback\b""",
    )
    private val moneyContextRegex = Regex(
        """(?i)\b(?:a/c|ac|acct|account|accounts|card|cards|wallet|upi|vpa|bank|banking|atm|imps|neft|rtgs|""" +
            """from|to|towards|at|by|for|on|in|with|of|payee|merchant|biller|beneficiary|sender|receiver|source|""" +
            """proposal|policy|ending|ref(?:erence)?|rrn|utr|txn|transaction|payment|khate|khata|khaate)\b|""" +
            """(?:xx+|[*•]+)\s*\d{2,}|खाते|खाता|भुगतान""",
    )
    private val spendEventRegex = Regex(
        """(?i)\b(?:debited|spent|paid|purchased|withdrawn|withdrawal|sent|transferred|remitted|deducted|""" +
            """charged|payment\s+made|made\s+(?:a\s+|an\s+|online\s+)?purchase|purchase\s+of|""" +
            """used\s+(?:with|on|via|using|through)|has\s+a\s+debit|debit\s+by\s+transfer|""" +
            """confirm(?:s|ed)?\s+receipt\s+of)\b""",
    )
    private val incomeEventRegex = Regex(
        """(?i)\b(?:credited|received|deposited|refund(?:ed)?|reversed|reversal|disbursed|credited\s+back)\b|""" +
            """\bcash\s?back\b""",
    )
    private val transferCueRegex = Regex(
        """(?i)\b(?:internal\s+transfer|self\s+transfer|own\s+account|moved\s+to\s+(?:savings|account)|""" +
            """fd\s+booking|fixed\s+deposit|term\s+deposit|recurring\s+deposit|rd\s+instal?ment|auto\s+save|""" +
            """towards\s+wallet\s+top[\s-]?up|wallet\s+top[\s-]?up\s+of\s+your)\b|""" +
            """\b(?:transfer|transferred)\b.{0,45}?\bfrom\s+.{0,25}?\b(?:saver|savings?|wallet)\b""" +
            """.{0,70}?\bto\b.{0,45}?\b(?:savings?|account|wallet)\b""",
    )
    private val negativeStatusRegex = Regex(
        """(?i)\b(?:returned|pending\s+clearance|pending\s+clearing|pending\s+realisation|pending\s+realization|""" +
            """collect\s+request|payment\s+request|no\s+amount\s+(?:has\s+been|was|is)\s+debited|no\s+amount\s+debited|""" +
            """declined|unsuccessful|not\s+successful|failed|has\s+failed|failure|rejected|cancell?ed|""" +
            """could\s+not\s+be\s+processed|couldn'?t\s+be\s+processed|not\s+processed|""" +
            """(?:opened|raised|registered|filed|initiated|created|lodged)\s+(?:a\s+)?dispute|""" +
            """dispute\s+(?:has\s+been\s+|is\s+)?(?:opened|raised|registered|filed|initiated|created|lodged)|""" +
            """mandate\s+(?:has\s+been\s+)?(?:created|registered|set\s*up|setup|successfully\s+created|generated)|""" +
            """emi\s+conversion|""" +
            """will\s+be\s+(?:debited|credited|deducted|charged|processed|refunded|reversed|deposited)|""" +
            """will\s+(?:debit|credit|deduct|charge)|scheduled\s+(?:for|on|to|payment)|upcoming\s+(?:debit|payment))\b""",
    )
    private val providentFundRegex = Regex(
        """(?i)\bpassbook\s+balance\b[\s\S]{0,160}\bcontribution\b|""" +
            """\bcontribution\b[\s\S]{0,160}\bpassbook\b|\b(?:epf|epfo|provident\s+fund|pf\s+balance|uan)\b[\s\S]{0,120}\bcontribution\b|""" +
            """\bcontribution\b[\s\S]{0,120}\b(?:epf|epfo|provident\s+fund|pf\s+balance|uan)\b""",
    )
    private val taxDeductionRegex = Regex(
        """(?i)\b(?:tds|tax\s+deducted\s+at\s+source|deducted\s+at\s+source)\b""",
    )
    private val firstPersonPaymentRegex = Regex(
        """(?i)\bI\s+(?:paid|spent|sent|transferred|bought|purchased|received|gave|owe|borrowed|lent)\b""",
    )
    private val accountPaymentContextRegex = Regex(
        """(?i)\b(?:a/c|ac|acct|account|card|upi|vpa|wallet|bank|imps|neft|rtgs|ref|txn|transaction|""" +
            """cheque|cheq|debit|credit)\b|\b(?:xx+|[*•]+)\s*\d{2,}""",
    )
    private val futureCreditNoticeRegex = Regex(
        """(?i)\b(?:will|shall|would)\s+(?:be\s+)?(?:credited|refunded|reversed|deposited)\b""",
    )
    private val reasonNegativePrefixRegex = Regex(
        """(?i)\b(?:for|of|due\s+to|because\s+of|from)\s+(?:[A-Za-z]+\s+){0,2}$""",
    )
    private val completedCreditNoticeRegex = Regex(
        """(?i)\b(?:credited|received|deposited|refunded|reversed)\b""",
    )
    private val promoFooterRegex = Regex(
        """(?i)\b(?:limited\s+period\s+offer|limited\s+time\s+offer|to\s+stop\s+receiving|stop\s+receiving|""" +
            """keep\s+shopping|earn\s+(?:more\s+)?(?:cashback|rewards?)|shop\s+now|buy\s+now|book\s+now|""" +
            """get\s+up\s+to|up\s+to\s+(?:rs\.?|inr|₹|[\d,])|off\s+on|off\s+your|flights?\s+booked|""" +
            """booked\s+this\s+week|to\s+book\s+a\s+new|new\s+fd|to\s+open\s+a|to\s+unsubscribe|unsubscribe|""" +
            """promotional\s+offers?|marketing\s+preferences|view\s+in\s+browser|this\s+email\s+was\s+sent|""" +
            """do\s+not\s+reply|all\s+rights\s+reserved|terms\s+and\s+conditions|t&c\s+apply|download\s+the\s+app|""" +
            """click\s+here|know\s+more|offer\s+valid|reward\s+points?|earned\s+[\d,]+\s+(?:reward\s+)?points?|""" +
            """cashback\s+up\s+to|maximum\s+(?:amount|cashback|limit)|minimum\s+(?:amount|due|payment)|""" +
            """worth\s+(?:rs\.?|inr|₹)|credit\s+limit|available\s+limit|total\s+amount\s+due|total\s+due|""" +
            """amount\s+due|minimum\s+due|payment\s+due|due\s+date|due\s+on|statement\s+period|billing\s+period|""" +
            """you\s+have\s+spent|total\s+spend|spending\s+this\s+month|spend\s+this\s+month)\b""",
    )
    private val creditedToAccountOfRegex = Regex(
        """(?i)\bcredited\s+to\s+(?:the\s+)?account\s+of\b""",
    )
    private val fromYourAccountRegex = Regex("""(?i)\bfrom\s+your\b[^.]{0,40}\b(?:account|a/c|acct)\b""")
    private val failedNoticeRegex = Regex(
        """(?i)\b(?:failed|failure|declined|unsuccessful|not\s+successful|not\s+processed|""" +
            """could\s+not\s+be\s+processed|couldn'?t\s+be\s+processed|cancell?ed|rejected|""" +
            """no\s+amount\s+(?:has\s+been|was|is)\s+(?:debited|credited|refunded)(?:\s+back)?|no\s+amount\s+debited|""" +
            """no\s+money\s+(?:was\s+)?debited|not\s+yet\s+(?:credited|refunded|debited)|""" +
            """chargeback\s+(?:case\s+)?(?:has\s+been\s+)?(?:opened|registered|initiated|raised|created)|""" +
            """(?:opened|raised|registered|filed|initiated|created|lodged)\s+(?:a\s+)?dispute|""" +
            """dispute\s+(?:has\s+been\s+|is\s+)?(?:opened|raised|registered|filed|initiated|created|lodged)|""" +
            """returned|pending\s+clearance|pending\s+clearing|pending\s+realisation|pending\s+realization|""" +
            """collect\s+request|payment\s+request|mandate\s+(?:created|registered|set\s*up|setup|generated))\b|""" +
            """\bif\b[^.]{0,50}\b(?:amount|money)\b[^.]{0,20}\b(?:debited|deducted|charged)\b|""" +
            """\bwill\s+be\s+refunded\b|\bamount\s+will\s+be\s+credited\s+back\b""",
    )
    private val futureNoticeRegex = Regex(
        """(?i)\b(?:will|shall|is\s+going\s+to|are\s+going\s+to)\s+be\s+""" +
            """(?:debited|credited|deducted|charged|processed|refunded|reversed|deposited)\b|""" +
            """\bwill\s+(?:debit|credit|deduct|charge|reflect)\b|\bscheduled\s+(?:for|on|to)\b|""" +
            """\bupcoming\s+(?:debit|payment)\b|\bwill\s+be\s+refunded\s+within\b""",
    )
    private val emiConversionRegex = Regex(
        """(?i)\b(?:convert(?:ing|ed|ible)?|conversion|split)\b[^.]{0,80}\b(?:emis?|install?ments?)\b|""" +
            """\b(?:convert(?:ed)?|split)\s+(?:your\s+)?(?:purchase|transaction|amount|bill|outstanding|balance|""" +
            """trxns?\.?|spend)[^.]{0,70}\b(?:into|to)\s+(?:easy\s+|flexi\s*|smart\s*)?emis?\b|""" +
            """\bemi\s+conversion\b|\bconvert\s+now\b""",
    )
    private val mandateSetupRegex = Regex(
        """(?i)\b(?:standing\s+instructions?|e[-\s]?mandate|upi\s+autopay\s+mandate|autopay\s+mandate|""" +
            """mandate\s+(?:registration|set\s*up|created|registered|approved|accepted|successfully)|""" +
            """si\s+(?:set\s*up|created|registered|mandate)|set\s*up\s+(?:an?\s+)?(?:standing\s+instruction|""" +
            """upi\s+autopay|autopay|mandate)|standing\s+instruction\s+(?:has\s+been\s+)?(?:set\s*up|created|registered)|""" +
            """autopay\s+(?:mandate\s+)?(?:set\s*up|created|registered|successfully\s+created))\b""",
    )
    private val statementSummaryRegex = Regex(
        """(?i)\b(?:statement\s+(?:is\s+)?(?:ready|generated|available|sent)|e[-\s]?statement|""" +
            """(?:credit\s+card\s+)?statement\s*[:\-–]|billing\s+(?:cycle|period|summary)|""" +
            """account\s+summary|transaction\s+summary|summary\s+of\s+your|you\s+have\s+spent|""" +
            """total\s+(?:amount\s+)?spent|total\s+spend\b|spent\s+(?:a\s+)?total|spent\s+this\s+(?:month|week)|""" +
            """spent\s+in\s+(?:the\s+)?(?:last|past)|total\s+spent\b|your\s+spending\s+this|""" +
            """statement\s+period|statement\s+for\s+(?:the\s+)?(?:period|month))""",
    )
    private val dueReminderRegex = Regex(
        """(?i)\b(?:payment\s+due|due\s+(?:date|on|by)|is\s+due\b|are\s+due\b|amount\s+due|total\s+due|""" +
            """minimum\s+due|min\.?\s+due|overdue|gentle\s+reminder|payment\s+reminder|reminder\b|""" +
            """upcoming\s+payment|will\s+be\s+deducted)\b""",
    )
    private val adviceOrFooterRegex = Regex(
        """(?i)\b(?:never\s+share|do\s+not\s+share|please\s+transact|transact\s+with\s+your\s+debit\s+card\s+safely|""" +
            """apply\s+(?:now|today|online|for)|get\s+(?:a\s+)?(?:lifetime\s+free\s+)?credit\s+card|explore\s+our|""" +
            """upgrade\s+to|you\s+can\s+also|to\s+talk\s+to\s+us|to\s+contact\s+us|drop\s+(?:us\s+)?an?\s+email|""" +
            """unsubscribe|all\s+rights\s+reserved|visit\s+our\s+website|download\s+our|make\s+now\s+epic|team\s+slice|""" +
            """cheers\b|thank\s+you\s+for\s+staying|never\s+miss\s+a\s+payment|set\s+up\s+autopay|please\s+wait|""" +
            """please\s+ignore|ignore\s+if|this\s+is\s+an\s+automated|do\s+not\s+reply|subject\s+to\s+realisation|""" +
            """terms\s+and\s+conditions|t&c\s+apply|view\s+your\s+statement|download\s+the\s+app|click\s+here|""" +
            """know\s+more|limited\s+time|offer\s+valid|bank\s+never\s+asks?|for\s+any\s+queries|for\s+queries|""" +
            """if\s+the\s+payment\s+is\s+pending|payment\s+is\s+pending|pending\s+in\s+your\s+bank|""" +
            """please\s+transact\s+safely|stay\s+safe|for\s+queries|to\s+unsubscribe)\b""",
    )
    private val balanceLineRegex = Regex(
        """(?i)\b(?:available\s+balance|avl\.?\s*bal(?:ance)?|avbl\.?\s*bal(?:ance)?|updated\s+balance|""" +
            """current\s+balance|closing\s+balance|total\s+outstanding|outstanding|available\s+limit|avl\.?\s*lmt|""" +
            """avail\.?\s*lmt|available\s+credit\s+limit|credit\s+limit|unbilled|statement\s+balance)\b""",
    )

    private val currencyAmount = Regex(
        """(?i)(?:\brs\.?|\binr(?![A-Za-z])|₹)\s*([0-9][0-9,]*(?:\.[0-9]{1,2})?)""",
    )
    private val suffixCurrencyAmount = Regex(
        """(?i)(?<![A-Za-z0-9])([0-9][0-9,]*(?:\.[0-9]{1,2})?)\s*(?:INR(?![A-Za-z])|Rs\.?|₹)\b""",
    )
    private val labelledAmount = Regex(
        """(?i)\b(?:transaction\s+amount|txn\s+amount|debit\s+amount|credit\s+amount|purchase\s+amount|""" +
            """payment\s+amount|amount|total|order\s+total|grand\s+total|paid)\s*(?:\([^)]{0,12}\))?\s*""" +
            """(?:of|is|:|=|-)?\s*(?:rs\.?|inr(?![A-Za-z])|₹)?\s*([0-9][0-9,]*(?:\.[0-9]{1,2})?)""",
    )

    private val referenceLabel = Regex(
        """(?i)\b(?:rrn|utr|upi\s+ref(?:erence)?|txn\s*ref(?:erence)?|transaction\s+ref(?:erence)?|""" +
            """txn\s*id|transaction\s+id|ref(?:erence)?|imps\s+ref)\b\s*(?:no\.?|number|id)?\s*[:#-]?\s*([A-Za-z0-9]{4,})\b""",
    )
    private val upiPayeeRegex = Regex(
        """(?i)\b(?:to|towards|at|for)\s+(?:a\s+)?(?:vpa\s*[:=]?\s*)?([a-z0-9][a-z0-9._-]*@[a-z0-9][a-z0-9.-]*)""",
    )
    private val vpaRegex = Regex("""(?i)\bvpa\s*[:=]?\s*([a-z0-9][a-z0-9._-]*@[a-z0-9][a-z0-9.-]*)""")

    private val payeeWord =
        """(?!(?:on|at|to|via|using|from|for|with|by|through|thru|and|is|was|has|have|will|thank|thanks|ending|of|your|my|our|account|card|credit|debit|upi|vpa|imps|neft|rtgs|payment|rs|inr|bill|bills|mandate|autopay|number|subscription|booking|fd|ko|se|ka|ki|ke|mein|hai|hua|hui|gaya|kiya|kar|diya)\b)""" +
            """[A-Za-z0-9][A-Za-z0-9&'._-]*"""
    private val payeeName = """($payeeWord(?:\s+$payeeWord){0,5})"""
    private val paidToPayee = Regex("""(?i)\b(?:paid\s+to|sent\s+to|transferred\s+to|transfer\s+to|trf\s+to|""" +
        """credited\s+to|deposited\s+to)\s+$payeeName""")
    private val spentAtPayee = Regex("""(?i)\b(?:spent\s+(?:on|at)|purchase\s+at|purchase\s+from|""" +
        """bought\s+(?:at|from)|ordered\s+(?:at|from))\s+$payeeName""")
    private val toPayee = Regex("""(?i)\bto\s+$payeeName""")
    private val atPayee = Regex("""(?i)\b(?:at|to|towards|on)\s+$payeeName""")
    private val forYourPayee = Regex("""(?i)\bfor\s+your\s+$payeeName""")
    private val forPayee = Regex("""(?i)\bfor\s+$payeeName""")
    private val hinglishPaymentPayee = Regex("""(?i)\b(?:payment|transfer|bheja|bheji)\s+$payeeName\s+ko\b""")
    private val hinglishKoPaymentPayee = Regex("""(?i)\b$payeeName\s+ko\s+(?:payment|transfer|bheja|bheji|diya)\b""")
    private val fromPayee = Regex("""(?i)\b(?:received\s+from|credited\s+by|received\s+by|from|by)\s+$payeeName""")
    private val accountOfPayee = Regex(
        """(?i)\baccount\s+of\s+(?:Mr\.?|Mrs\.?|Ms\.?|Dr\.?|Shri|Smt\.?|Sri)?\s*([A-Za-z][A-Za-z0-9&'._-]*(?:\s+[A-Za-z][A-Za-z0-9&'._-]*){0,4})""",
    )
    private val ofAccountHolderPayee = Regex(
        """(?i)\baccount\s+(?:no\.?\s*)?(?:[xX*•\s]*\d{3,}|XX?\d+|ending\s+\d+)\s+of\s+""" +
            """(?:(?:Mr\.?|Mrs\.?|Ms\.?|Dr\.?|Shri|Smt\.?|Sri)\s+)?""" +
            """([A-Za-z][A-Za-z0-9&'._-]*(?:\s+[A-Za-z][A-Za-z0-9&'._-]*){0,4})""",
    )
    private val creditedSubjectPayee = Regex(
        """(?i)\b([A-Z][A-Za-z0-9&'._-]*(?:\s+[A-Za-z0-9&'._-]+){0,4})\s+has\s+been\s+credited\b""",
    )

    private val payeeStopWords = setOf(
        "on", "at", "via", "using", "ref", "reference", "for", "dated", "date",
        "upi", "imps", "neft", "rtgs", "txn", "transaction", "balance", "bal",
        "available", "account", "accounts", "a/c", "ac", "acct", "acc", "and", "with",
        "towards", "from", "to", "by", "your", "my", "our", "was", "were", "is", "are",
        "be", "been", "has", "have", "had", "will", "would", "can", "may", "successful",
        "successfully", "processed", "order", "today", "yesterday", "rrn", "utr",
        "thank", "thanks", "please", "through", "thru", "the", "a", "an", "this", "that",
        "credit", "debit", "card", "cards", "bank", "vpa", "this", "these", "those",
        "amount", "amounts", "payment", "payments", "received", "sent", "spent", "paid",
        "debited", "credited", "limit", "due", "outstanding", "value", "info",
        "rs", "inr", "rupees", "bill", "bills", "billing", "mandate", "autopay",
        "proposal", "proposals", "number", "no", "service", "details",
        "subscription", "subscriptions", "booking", "bookings", "fd", "rd",
        "ko", "se", "ka", "ki", "ke", "mein", "hai", "hua", "hui", "gaya", "gayi",
        "kiya", "kar", "diya", "aapke", "khate", "khata", "khaate", "liye", "liya",
        "aur", "par", "bhi", "ne",
    )
    private val payeeLeadingStripWords = setOf("beneficiary", "merchant", "payee", "name")
    private val payeeHonorifics = setOf(
        "mr", "mrs", "ms", "miss", "dr", "shri", "shree", "smt", "sri", "master",
        "kumari", "m/s", "prof", "adv",
    )
    private val payeeTrailingBad = setOf(
        "the", "a", "an", "and", "or", "for", "to", "from", "at", "on", "in", "of", "by", "with",
    )

    private val creditCardRegex = Regex(
        """(?i)\bcredit[\s-]?cards?\b|(?<!debit\s)\bcard\s+ending\s+(?:in\s+|with\s+)?\d{4}\b""",
    )
    private val creditCardAliasRegex = Regex(
        """(?i)\b(?:sbi\s+card|american\s+express|amex(?:\s+card)?|onecard)\b""",
    )
    private val debitCardRegex = Regex("""(?i)\b(?:debit|atm)[\s-]?cards?\b|\bdebit\s+card\b""")
    private val atmWithdrawalRegex = Regex(
        """(?i)\b(?:withdrawn|withdrawal|withdraw)\b[^.]{0,50}\bvia\s+atm\b|\bwithdrawn\b[^.]{0,30}\batm\b""",
    )
    private val upiMention = Regex("""(?i)\bUPI\b|\bVPA\b""")
    private val impsMention = Regex("""(?i)\b(?:IMPS|NEFT|RTGS)\b""")
    private val debitCardUsed = Regex(
        """(?i)\b(?:using|via|from|with|on)\s+(?:your\s+)?(?:[a-z][a-z0-9&.'-]*\s+){0,3}debit[\s-]?card\b|""" +
            """\bdebit[\s-]?card\b[^.\n]{0,30}\b(?:used|spent|debited|charged|txn|transaction)\b""",
    )
    private val bankAccountMoveRegex = Regex(
        """(?i)\b(?:debited|credited)\b[^.]{0,70}\b(?:from|to|in|into|of)\b[^.]{0,45}""" +
            """\b(?:account|a/c|acct)\b|\b(?:from|in|to|of)\s+your\s+(?:[a-z]+\s+){0,3}""" +
            """(?:account|a/c|acct)\b|\byour\s+[a-z]+\s+account\b""",
    )
    private val cardSpendCueRegex = Regex(
        """(?i)\b(?:spent|purchase[df]?|used|charged|txn|transaction)\b[^.]{0,60}""" +
            """\b(?:credit[\s-]?card|sbi\s+card|amex|onecard)\b|""" +
            """\b(?:credit[\s-]?card|sbi\s+card|amex|onecard)\b[^.]{0,70}""" +
            """\b(?:spent|purchase[df]?|used|charged|txn|transaction|has\s+been\s+credited)\b""",
    )

    private val maskedLast4 = Regex("""(?i)(?:[xX*•·]\s*){2,}(\d{4})\b""")
    private val endingLast4 = Regex("""(?i)\bending(?:\s+(?:in|with))?\s*[:#-]?\s*(\d{4})\b""")
    private val labelledLast4 = Regex(
        """(?i)\b(?:a/c|account|acct|card)\s*(?:no\.?|number|#)?\s*[:#-]?\s*(?:[xX*•·]+\s*)?(\d{3,})(?!\d)""",
    )

    private val cardSourcePattern = Regex(
        """(?i)\b([a-z][a-z0-9&.'-]*(?:\s+[a-z][a-z0-9&.'-]*){0,2}?)\s+credit[\s-]?card\b""",
    )
    private val cardAliasSourcePattern = Regex(
        """(?i)\b([a-z][a-z0-9&.'-]*(?:\s+[a-z][a-z0-9&.'-]*){0,2}?)\s+card\b""",
    )
    private val debitCardSourcePattern = Regex(
        """(?i)\b([a-z][a-z0-9&.'-]*(?:\s+[a-z][a-z0-9&.'-]*){0,2}?)\s+debit[\s-]?card\b""",
    )
    private val bankSourcePatterns = listOf(
        Regex(
            """(?i)\byour\s+([a-z][a-z0-9&.'-]*(?:\s+[a-z][a-z0-9&.'-]*){0,2}?)\s+""" +
                """(?:(?:savings|salary|current|checking)\s+)?(?:account|a/c|acct|card)\b""",
        ),
        Regex(
            """(?i)\b(?:from|to|in|into|via|on|at|using)\s+""" +
                """([a-z][a-z0-9&.'-]*(?:\s+[a-z][a-z0-9&.'-]*){0,2}?)\s+""" +
                """(?:(?:savings|salary|current|checking)\s+)?(?:account|a/c|acct|card)\b""",
        ),
        Regex(
            """(?i)\b([a-z][a-z0-9&.'-]*(?:\s+[a-z][a-z0-9&.'-]*){0,2}?)\s+""" +
                """(?:(?:savings|salary|current|checking)\s+)?(?:account|a/c|acct|ac)\s*""" +
                """(?:no\.?|number|#)?\s*[:#-]?\s*(?:x{2,}|\*+|•+)?\s*\d{4}\b""",
        ),
        Regex(
            """(?i)\b(?:account|a/c|acct|ac)\s*[:#-]?\s*(?:x{2,}|\*+|•+)\s*\d{4}\b""",
        ),
        Regex(
            """(?i)\b([a-z][a-z0-9&.'-]*(?:\s+[a-z][a-z0-9&.'-]*){0,2}?)\s+(?:x{2,}|\*+|•+)\s*\d{4}\b""",
        ),
        Regex(
            """(?i)(?:^|\s)-\s*([A-Z][A-Za-z0-9&.'-]{1,20})\s*\.?\s*$""",
        ),
    )
    private val cardSourceStopWords = setOf(
        "your", "the", "my", "a", "an", "on", "at", "using", "via", "from",
        "with", "spent", "paid", "for", "to", "of", "and", "charged", "debited",
        "towards", "against", "into", "in", "by", "payment",
        "dear", "customer", "cardmember", "member", "hi", "hello", "user", "info",
        "transaction", "alert", "please", "note", "details", "subject", "team",
        "on", "in", "by", "savings", "salary", "current", "checking",
        "credit", "debit",
    )
    private val bankSourceStopWords = setOf(
        "your", "the", "my", "a", "an", "this", "that", "from", "to", "in",
        "into", "on", "at", "via", "using", "of", "and", "for", "with", "by",
        "debited", "credited", "paid", "spent", "sent", "received", "transferred",
        "withdrawn", "deposited", "deducted", "charged", "made", "payment",
        "transaction", "amount", "refund", "refunded", "money", "cash", "upi",
        "imps", "neft", "rtgs", "savings", "salary", "current", "checking",
        "account", "a/c", "acct", "inr", "rs", "₹",
    )
    private val accountQualifiers = setOf("savings", "salary", "current", "checking")

    private val alphaDateWithYear = Regex(
        """\b(\d{1,2})(?:st|nd|rd|th)?[\s-]+([A-Za-z]{3,9})[\s,-]+(\d{2,4})\b""",
    )
    private val monthFirstDateWithYear = Regex(
        """\b([A-Za-z]{3,9})\s+(\d{1,2})(?:st|nd|rd|th)?,?\s+(\d{2,4})\b""",
    )
    private val numericDate = Regex("""\b(\d{1,2})[-/.](\d{1,2})[-/.](\d{2,4})\b""")
    private val isoDate = Regex("""\b(\d{4})-(\d{1,2})-(\d{1,2})\b""")
    private val compactDate = Regex("""\b(\d{1,2})([A-Za-z]{3,9})(\d{2,4})\b""")
    private val alphaDateNoYear = Regex("""\b(\d{1,2})(?:st|nd|rd|th)?[\s-]+([A-Za-z]{3,9})\b""")
    private val monthFirstDateNoYear = Regex("""\b([A-Za-z]{3,9})\s+(\d{1,2})(?:st|nd|rd|th)?\b""")
    private val dateRangeRegex = Regex(
        """(?i)\b(?:\d{1,2}[-/.]\d{1,2}[-/.]\d{2,4}|\d{1,2}\s+[A-Za-z]{3,9}\s+\d{2,4}|\d{4}-\d{2}-\d{2})\s*(?:to|until|–|-)\s*(?:\d{1,2}[-/.]\d{1,2}[-/.]\d{2,4}|\d{1,2}\s+[A-Za-z]{3,9}\s+\d{2,4}|\d{4}-\d{2}-\d{2})\b""",
    )
    private val dateExcludeBefore = Regex(
        """(?i)\b(?:due|valid|validity|valid\s+till|valid\s+until|expir(?:y|es|ing|ed)|last\s+date|""" +
            """statement\s+period|billing\s+(?:cycle|period)|original\s+(?:transaction\s+|txn\s+)?date|""" +
            """date\s+of\s+original\s+(?:transaction|txn))\b[^.\d]{0,25}$""",
    )
    private val dateExcludeAfter = Regex(
        """(?i)^[^.\d]{0,18}\b(?:due(?!\s+to\b)|expir(?:y|es|ing|ed)|validity)\b""",
    )
    private val monthNumbers = mapOf(
        "jan" to 1, "feb" to 2, "mar" to 3, "apr" to 4, "may" to 5, "jun" to 6,
        "jul" to 7, "aug" to 8, "sep" to 9, "oct" to 10, "nov" to 11, "dec" to 12,
    )

    private val explicitCategoryPattern = Regex(
        """(?i)\bcategory\s*[:\-]\s*([A-Za-z][A-Za-z &]{2,30})""",
    )
    private val footerContactPhrases = Regex(
        """(?i)\b(?:to\s+(?:talk|contact|unsubscribe|reach|write|email|mail|call|sms|chat|help|know|report|share|join|visit|learn)\b|""" +
            """drop\s+(?:us\s+)?an?\s+email\s+to\b|contact\s+us\b|talk\s+to\s+us\b|unsubscribe\b)""",
    )
    private val footerContactWords = setOf(
        "talk", "contact", "unsubscribe", "help", "email", "mail", "call", "sms",
        "chat", "write", "reach", "us", "feedback", "support", "care",
    )

    /** "Rs. 500" is not a sentence end; "ending 1234. Your" is. */
    private val sentenceBreak = Regex("""\n+|(?<=[A-Za-z0-9)])[.!?]\s+(?=[A-Z])""")
    private val cardRepaymentNegative = Regex(
        """(?i)\b(?:refund(?:ed)?|reversal|reversed|chargeback|cash\s?back|failed|unsuccessful|declined|""" +
            """cancell?ed|rejected|pending|unable|not|yet\s+to|if|once|when|statement|due|reminder|scheduled|will\s+be|""" +
            """spent|purchase(?:d)?|using)\b""",
    )
    private const val CARD_TARGET =
        """(?:towards|to|for|on|against|in|into)\s+(?:your\s+|the\s+)?(?:(?!our\b|a\b|an\b)[a-z0-9&.'-]+\s+){0,4}?""" +
            """(?:credit[\s-]?card|card\s+account|sbi\s+card|amex(?:\s+card)?|onecard|card\s+ending\s+\d{4})\b"""
    private val cardRepaymentPatterns = listOf(
        Regex("""(?i)\b(?:re)?payment\b.{0,100}?\b(?:received|credited)\b.{0,60}?\b$CARD_TARGET"""),
        Regex("""(?i)\b(?:received|credited)\b.{0,60}?\b(?:re)?payment\b.{0,80}?\b$CARD_TARGET"""),
        Regex("""(?i)\bcredited\s+$CARD_TARGET.{0,60}?\b(?:re)?payment\b"""),
        Regex("""(?i)\b(?:credit[\s-]?card|card\s+bill)\s+(?:bill\s+)?(?:re)?payment\b.{0,80}?\b(?:received|credited|successful(?:ly)?)\b"""),
        Regex("""(?i)\b(?:re)?payment\b.{0,80}?\b$CARD_TARGET.{0,60}?\b(?:received|credited|successful(?:ly)?)\b"""),
        Regex("""(?i)\bthank\s+you\s+for\s+(?:your\s+)?(?:card\s+payment\b|(?:re)?payment\b.{0,100}?\b$CARD_TARGET)"""),
        Regex("""(?i)\b(?:re)?payment\b.{0,60}?\breceived\b.{0,50}?\btowards\b.{0,70}?\b$CARD_TARGET"""),
    )

    private val sentenceAbbreviations = setOf(
        "rs", "inr", "no", "nos", "a/c", "ac", "mr", "mrs", "ms", "miss", "dr", "shri", "smt", "sri",
        "etc", "vs", "min", "max", "txn", "ref", "utr", "rrn", "upi", "imps", "neft", "rtgs",
        "approx", "ltd", "pvt", "co", "inc", "dept", "govt", "jan", "feb", "mar", "apr", "jun",
        "jul", "aug", "sep", "sept", "oct", "nov", "dec", "e.g", "i.e", "won", "rs.", "amount",
    )

    private data class Candidate(
        val text: String,
        val unit: Unit?,
        val amountPaise: Paise,
        val isLabel: Boolean,
        val score: Int,
    )

    private fun isNegativeScopedAway(text: String, start: Int, end: Int): Boolean {
        val matched = text.substring(start, end).lowercase(Locale.ENGLISH)
        if (matched.contains("will") || matched.contains("shall") ||
            matched.contains("scheduled") || matched.contains("upcoming")
        ) {
            return true
        }
        val before = text.substring(maxOf(0, start - 48), start)
        if (reasonNegativePrefixRegex.containsMatchIn(before)) return true
        if ((matched.contains("collect request") || matched.contains("payment request")) &&
            Regex("""(?i)\b(?:paid|debited|spent|transferred|sent|purchased|withdrawn|credited|refunded)\b""")
                .containsMatchIn(text)
        ) {
            return true
        }
        val after = text.substring(end, minOf(text.length, end + 45))
        if ((matched.contains("fail") || matched.contains("declin") ||
                matched.contains("cancell") || matched.contains("cancel") || matched.contains("return"))
            && Regex("""(?i)\b(?:was|has\s+been|been)\s+(?:reversed|refunded|credited)\b""").containsMatchIn(after)
        ) {
            return true
        }
        return false
    }

    private fun hasScopedHardNegative(text: String): Boolean {
        for (pattern in listOf(failedNoticeRegex, negativeStatusRegex)) {
            for (match in pattern.findAll(text)) {
                if (!isNegativeScopedAway(text, match.range.first, match.range.last + 1)) return true
            }
        }
        return false
    }

    private fun hasClauseEvidence(text: String, strict: Boolean, fullText: String = text): Boolean {
        if (hasScopedHardNegative(text)) return false
        if (promoFooterRegex.containsMatchIn(text) && !strictMoneyEvidenceRegex.containsMatchIn(text)) return false
        val evidenceText = stripNonEventPhrases(text)
        val strong = strictMoneyEvidenceRegex.containsMatchIn(evidenceText) ||
            (isCardBillRepayment(text) && findAmountHits(text).isNotEmpty())
        val lenientOrder = !strict && lenientOrderEvidenceRegex.containsMatchIn(text)
        val lenientPurchase = !strict && lenientPurchaseEvidenceRegex.containsMatchIn(text) &&
            cashbackCreditedCueRegex.containsMatchIn(fullText)
        if (!strong && !lenientOrder && !lenientPurchase) return false
        if (!moneyContextRegex.containsMatchIn(text)) return false
        return true
    }

    private fun labelBlockHasCompletedEvent(units: List<Unit>, strict: Boolean): Boolean {
        if (units.any { it.kind == UnitKind.FAILED || it.kind == UnitKind.FUTURE || it.kind == UnitKind.DUE }) return false
        val labels = units.filter { it.kind == UnitKind.LABEL }
        if (labels.any { it.label in statusLabels &&
                (negativeStatusRegex.containsMatchIn(it.value.orEmpty()) ||
                    negativeStatusValueRegex.containsMatchIn(it.value.orEmpty()))
        }
        ) {
            return false
        }
        val completedCue = Regex(
            """(?i)\b(?:successful|successfully|success|completed|complete|processed|""" +
                """approved|paid|credited|debited|spent|received|refunded|reversed|sent|transferred|""" +
                """done|used\s+for\s+(?:a\s+)?transaction)\b""",
        )
        val statusOk = labels.any { it.label in statusLabels && completedCue.containsMatchIn(it.value.orEmpty()) }
        if (statusOk) return true
        val labelEvent = labels.any { unit ->
            val label = unit.label.orEmpty()
            val value = unit.value.orEmpty()
            label !in statusLabels && (strictMoneyEvidenceRegex.containsMatchIn(value) || completedEventRegex.containsMatchIn(value)) &&
                !negativeStatusRegex.containsMatchIn(value)
        }
        if (labelEvent) return true
        val transactionAmountLabel = labels.any {
            it.label == "transaction amount" && extractFloatAmount(it.value.orEmpty()) != null
        }
        val anyAmountLabel = labels.any { it.label in amountLabels && extractFloatAmount(it.value.orEmpty()) != null }
        val descriptorCount = labels.count { unit ->
            val value = unit.value.orEmpty()
            value.isNotBlank() && (unit.label in payeeLabels || unit.label in dateLabels ||
                unit.label in accountLabels || unit.label in referenceLabels)
        }
        val alertSubject = units.any { unit ->
            unit.kind != UnitKind.LABEL && Regex(
                """(?i)\b(?:transaction|payment|debit|credit|bank)\s+alert\b|\balert\b[^.]{0,40}\b(?:transaction|payment|debit|credit)\b""",
            ).containsMatchIn(unit.text)
        }
        val transactionCue = units.any { unit ->
            Regex("""(?i)\b(?:transaction|txn|payment|debit|credit|refund|alert)\b""").containsMatchIn(unit.text)
        }
        if (descriptorCount >= 2 &&
            (transactionAmountLabel || (anyAmountLabel && (alertSubject || transactionCue)))
        ) {
            return true
        }
        if (descriptorCount >= 1 && transactionAmountLabel) return true
        val otherEvidence = units.any { unit ->
            unit.kind != UnitKind.LABEL && unit.kind != UnitKind.FOOTER &&
                unit.kind != UnitKind.BALANCE && unit.kind != UnitKind.DUE &&
                unit.kind != UnitKind.STATEMENT &&
                (strictMoneyEvidenceRegex.containsMatchIn(unit.text) ||
                    (!strict && lenientOrderEvidenceRegex.containsMatchIn(unit.text)) ||
                    (unit.kind == UnitKind.TRANSACTION_CONTEXT && completedEventRegex.containsMatchIn(unit.text)))
        }
        return otherEvidence
    }

    private fun hardNegativeUnits(units: List<Unit>): List<Unit> =
        units.filter { unit ->
            unit.kind == UnitKind.FAILED ||
                (unit.kind != UnitKind.FOOTER && unit.kind != UnitKind.FUTURE &&
                    hasScopedHardNegative(unit.text))
        }

    fun parse(
        text: String,
        today: LocalDate = LocalDate.now(),
        strict: Boolean = false,
    ): TextTransactionCandidate? {
        val clean = normalizeText(text)
        if (providentFundRegex.containsMatchIn(clean)) return null
        if (taxDeductionRegex.containsMatchIn(clean)) return null
        if (strict && firstPersonPaymentRegex.containsMatchIn(clean) &&
            !accountPaymentContextRegex.containsMatchIn(clean)
        ) {
            return null
        }
        val stripped = stripGreeting(clean)
        val units = buildUnits(stripped)
        if (units.isEmpty()) return null

        val txUnits = units.filter { it.kind == UnitKind.TRANSACTION }
        val labelUnit = buildLabelClause(units)
        val labelBlockValid = labelUnit != null && labelBlockHasCompletedEvent(units, strict)
        val labels = buildLabelMap(units)

        fun makeCandidate(clauseText: String, unit: Unit?, isLabel: Boolean): Candidate? {
            val cardRep = isCardBillRepayment(clauseText) || isCardBillRepayment(clean)
            val amount = extractPrimaryAmount(clauseText, cardRep) ?: return null
            if (amount <= 0L) return null
            if (hasNegativeStatus(clauseText)) return null
            if (isLabel) {
                if (!labelBlockValid) return null
            } else if (!hasClauseEvidence(clauseText, strict, clean)) {
                return null
            }
            if (!moneyContextRegex.containsMatchIn(clauseText) && !isLabel) return null
            var score = 12
            if (hasCompletedEvent(clauseText)) score += 4
            if (recentTransactionRegex.containsMatchIn(clauseText)) score += 3
            if (isCardBillRepayment(clauseText)) score += 3
            if (isLabel) score += 1
            if (Regex("""(?i)(?:[x*•]{2,}\d{3,}|\bending\s+(?:in|with)?\s*\d{4}|\bcard\s+\d{4})""").containsMatchIn(clauseText)) score += 3
            if (extractDate(clauseText, today) != null) score += 2
            if (extractReference(clauseText) != null) score += 2
            if (extractLast4ForTransaction(clauseText, TextTxDirection.SPEND) != null) score += 1
            return Candidate(clauseText, unit, amount, isLabel, score)
        }

        val directCandidates = txUnits.mapNotNull { unit -> makeCandidate(unit.text, unit, false) }
        val labelCandidate = labelUnit?.takeIf { labelBlockValid }?.let { makeCandidate(it.text, it, true) }
        var candidates: List<Candidate> = if (directCandidates.isNotEmpty()) directCandidates else listOfNotNull(labelCandidate)
        if (candidates.isEmpty()) return null

        val hardNeg = hardNegativeUnits(units)
        if (hardNeg.isNotEmpty()) {
            val negAmounts = hardNeg.flatMap { unit ->
                findAmountHits(unit.text).filter { it.score > -40 }.map { it.amountPaise }
            }.toSet()
            val negText = hardNeg.joinToString(" ") { it.text }
            if (candidates.any { it.unit?.kind == UnitKind.FAILED || failedNoticeRegex.containsMatchIn(it.text) }) return null
            if (negAmounts.isNotEmpty()) {
                candidates = candidates.filter { it.amountPaise !in negAmounts }
            } else {
                val distinctPositiveAmounts = candidates.map { it.amountPaise }.distinct()
                if (distinctPositiveAmounts.size <= 1 && !benignFutureCredit(negText, candidates.first().text)) {
                    candidates = emptyList()
                }
            }
            if (candidates.isEmpty()) return null
        }

        val chosen = candidates.maxByOrNull { it.score } ?: return null
        val primaryText = chosen.text
        val amount = chosen.amountPaise
        val amountMatch = locateAmount(primaryText, amount)
        if (amountMatch == null) return null
        val refundPending = Regex("""(?i)\b(?:refund|refunded|reversal|reversed|cashback)\b""")
            .containsMatchIn(primaryText) &&
            resolveDirection(primaryText, amountMatch, primaryText, false) == TextTxDirection.INCOME &&
            futureCreditNoticeRegex.containsMatchIn(clean) &&
            !completedCreditNoticeRegex.containsMatchIn(primaryText)
        if (refundPending) return null

        val supportingUnits = units.filter {
            it.kind != UnitKind.FOOTER && it.kind != UnitKind.BALANCE && it.kind != UnitKind.DUE &&
                it.kind != UnitKind.FAILED && it.kind != UnitKind.FUTURE && it.kind != UnitKind.STATEMENT
        }
        val combinedTxText = supportingUnits
            .filter { it.kind == UnitKind.TRANSACTION || it.kind == UnitKind.TRANSACTION_CONTEXT || it.kind == UnitKind.LABEL }
            .joinToString(" ") { it.text }
            .ifBlank { primaryText }
        val supportingText = supportingUnits.joinToString(" ") { it.text }.ifBlank { primaryText }

        val cardRepayment = isCardBillRepayment(clean) || isCardRepaymentAcross(combinedTxText)
        val direction = resolveDirection(
            primaryText = primaryText,
            amountText = amountMatch,
            supportingText = combinedTxText,
            cardRepayment = cardRepayment,
        )
        var kind = detectAccountKind(primaryText, cardRepayment)
        if (kind == AccountKind.BANK && !bankAccountMoveRegex.containsMatchIn(primaryText)) {
            val contextKind = detectAccountKind(supportingText, cardRepayment)
            if (contextKind != AccountKind.BANK) kind = contextKind
        }
        if (cardRepayment && detectAccountKind(supportingText, true) == AccountKind.CREDIT_CARD) {
            kind = AccountKind.CREDIT_CARD
        }
        val transactionType = transactionType(direction, kind, combinedTxText, cardRepayment, primaryText)
        val last4 = extractLast4ForTransaction(primaryText, direction, kind)
            ?: extractLast4(labelsText(labels))
            ?: extractLast4ForTransaction(
                supportingUnits
                    .filter {
                        it.kind == UnitKind.TRANSACTION || it.kind == UnitKind.TRANSACTION_CONTEXT ||
                            it.kind == UnitKind.LABEL || it.kind == UnitKind.CONTEXT
                    }
                    .joinToString(" ") { it.text },
                direction,
                kind,
            )
        val preferIncomeDate = direction == TextTxDirection.INCOME
        val date = extractDate(primaryText, today, preferIncomeDate)
            ?: extractDateFromLabels(labels, today)
            ?: extractDate(
                supportingUnits
                    .filter { it.kind == UnitKind.TRANSACTION || it.kind == UnitKind.TRANSACTION_CONTEXT }
                    .joinToString(" ") { it.text },
                today,
                preferIncomeDate,
            )
            ?: relativeDate(clean, today)
            ?: today
        val reference = extractReference(primaryText)
            ?: extractReferenceFromLabels(labels)
            ?: extractReference(
                supportingUnits
                    .filter { it.kind == UnitKind.TRANSACTION || it.kind == UnitKind.TRANSACTION_CONTEXT }
                    .joinToString(" ") { it.text },
            )
        val source = extractSource(kind, primaryText) ?: supportingUnits
            .filter { it.kind == UnitKind.CONTEXT || it.kind == UnitKind.TRANSACTION || it.kind == UnitKind.TRANSACTION_CONTEXT || it.kind == UnitKind.LABEL }
            .firstNotNullOfOrNull { extractSource(kind, it.text) }
            ?: trailingSignatureSource(clean)
        val payee = if (cardRepayment) {
            source?.let(::cardBillPos)
        } else if (direction == TextTxDirection.TRANSFER) {
            null
        } else {
            extractPayee(primaryText, direction, kind, labels, source, cardRepayment)
                ?: extractContextPayee(supportingUnits, primaryText)
                ?: extractEnvelopePayee(clean)?.takeIf { isValidPayeeCandidate(it, it, "") }
        }
        val category = category(
            text = listOf(primaryText, labelsText(labels)).filter { it.isNotBlank() }.joinToString(" "),
            fullText = clean,
            direction = direction,
            payee = payee,
            transactionType = transactionType,
        )
        val isCard = kind == AccountKind.CREDIT_CARD
        return TextTransactionCandidate(
            amountPaise = amount,
            direction = direction,
            date = date,
            payee = payee,
            category = category,
            isCard = isCard,
            cardLast4 = if (isCard) last4 else null,
            source = source,
            accountLast4 = last4,
            reference = reference,
            transactionType = transactionType,
        )
    }

    private fun hasNegativeStatus(text: String): Boolean =
        hasScopedHardNegative(text) ||
            futureNoticeRegex.containsMatchIn(text) ||
            emiConversionRegex.containsMatchIn(text) ||
            mandateSetupRegex.containsMatchIn(text)

    private fun benignFutureCredit(negText: String, candidateText: String): Boolean =
        Regex("""(?i)\bbeneficiary\b[^.]{0,40}\b(?:account\s+)?will\s+be\s+credited\b""").containsMatchIn(negText) &&
            !Regex("""(?i)\b(?:debited|spent|paid|withdrawn)\b""").containsMatchIn(negText)

    private fun normalizeText(text: String): String =
        text.replace("\r\n", "\n")
            .replace('\r', '\n')
            .replace('\u00A0', ' ')
            .replace(zeroWidthChars, "")
            .replace(htmlEntity, " ")
            .replace('\u2019', '\'')
            .replace('\u2018', '\'')

    private fun stripGreeting(text: String): String =
        greeting.replace(text, "\n").trim()

    /**
     * Card bill repayment wording, judged one sentence at a time: a bank credit whose footer
     * advertises a credit card is not a repayment, and a repayment mail may mention dues elsewhere.
     */
    fun isCardBillRepayment(text: String): Boolean =
        normalizeText(text).split(sentenceBreak).any { sentence ->
            cardRepaymentPatterns.any { it.containsMatchIn(sentence) } &&
                !cardRepaymentNegative.containsMatchIn(sentence)
        }

    private fun isCardRepaymentAcross(text: String): Boolean {
        if (text.isBlank()) return false
        return cardRepaymentPatterns.any { it.containsMatchIn(text) } &&
            !cardRepaymentNegative.containsMatchIn(text)
    }

    /** True for notices that are not a completed payment: failed/declined, statement, due, EMI conversion, mandate, future debit. */
    fun isNonPaymentNotice(text: String): Boolean {
        val clean = normalizeText(text)
        val stripped = stripGreeting(clean)
        val units = buildUnits(stripped)
        if (units.isEmpty()) return false
        if (units.any { it.kind == UnitKind.TRANSACTION && recentTransactionRegex.containsMatchIn(it.text) }) {
            return false
        }
        if (units.any { it.kind == UnitKind.STATEMENT }) return true
        val tx = units.filter { it.kind == UnitKind.TRANSACTION }
        if (tx.isNotEmpty()) return false
        if (units.any {
                it.kind == UnitKind.FAILED || it.kind == UnitKind.FUTURE || it.kind == UnitKind.DUE ||
                    emiConversionRegex.containsMatchIn(it.text) || mandateSetupRegex.containsMatchIn(it.text)
            }
        ) {
            return true
        }
        return hasScopedHardNegative(clean) && units.none { it.kind == UnitKind.TRANSACTION }
    }

    fun cardBillPos(issuer: String): String {
        val clean = issuer.trim()
        if (clean.isEmpty()) return "Credit Card Bill"
        if (clean.endsWith("Card Bill", ignoreCase = true)) return clean
        return "$clean Card Bill"
    }

    fun isFooterContactWord(raw: String?): Boolean {
        val tokens = raw?.lowercase(Locale.ENGLISH)
            ?.split(Regex("[^a-z0-9]+"))
            ?.filter { it.isNotEmpty() }
            ?: return false
        return tokens.isNotEmpty() && tokens.all { it in footerContactWords }
    }

    private fun normalizeLabel(raw: String): String =
        raw.lowercase(Locale.ENGLISH).replace(whitespace, " ").trim().trimEnd(':').trim()

    private fun bareLabelOnLine(line: String): String? {
        if (!line.all { it.isLetterOrDigit() || it == ' ' || it == '&' || it == '/' || it == '.' }) return null
        val normalized = normalizeLabel(line)
        return normalized.takeIf { it in allKnownLabels }
    }

    private fun splitInlineLabels(text: String): List<String> {
        val allMatches = inlineLabelRegex.findAll(text).toList()
        val matches = allMatches.filterNot { match ->
            val before = text.substring(0, match.range.first).trimEnd()
            val lastWord = before.substringAfterLast(' ', "").lowercase(Locale.ENGLISH)
            lastWord in compoundLabelModifiers
        }
        if (matches.isEmpty()) return listOf(text)
        val out = ArrayList<String>()
        val firstStart = matches.first().range.first
        if (firstStart > 0) {
            val prefix = text.substring(0, firstStart).trim()
            if (prefix.isNotEmpty()) out += prefix
        }
        for ((index, match) in matches.withIndex()) {
            val start = match.range.first
            val end = matches.getOrNull(index + 1)?.range?.first ?: text.length
            val part = text.substring(start, end).trim()
            if (part.isNotEmpty()) out += part
        }
        return out
    }

    private val mailHeaderLineRegex = Regex("""(?i)^(?:from|to|subject|sent|date|cc|bcc)\s*:""")
    private val forwardedHeaderMarkerRegex = Regex("""(?i)^(?:subject|sent|cc|bcc)\s*:""")

    private fun buildUnits(text: String): List<Unit> {
        val rawUnits = ArrayList<RawUnit>()
        val lines = text.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
        val headerBlock = lines.take(12).any { forwardedHeaderMarkerRegex.containsMatchIn(it) } ||
            lines.take(12).count { Regex("""(?i)^(?:from|to|date)\s*:""").containsMatchIn(it) } >= 2
        var lineIndex = 0
        while (lineIndex < lines.size) {
            val trimmed = lines[lineIndex]
            if (headerBlock && mailHeaderLineRegex.containsMatchIn(trimmed)) {
                lineIndex++
                continue
            }
            val nextLine = lines.getOrNull(lineIndex + 1)?.takeIf {
                bareLabelOnLine(it) == null && labelLineRegex.matchEntire(it) == null
            }
            val bare = bareLabelOnLine(trimmed)
            if (bare != null && nextLine != null) {
                rawUnits += RawUnit("$trimmed: $nextLine", bare, nextLine)
                lineIndex += 2
                continue
            }
            val whole = labelLineRegex.matchEntire(trimmed)
            val wholeLabel = whole?.groupValues?.get(1)?.let(::normalizeLabel)
            if (whole != null && wholeLabel in allKnownLabels && whole.groupValues[2].isBlank() && nextLine != null) {
                rawUnits += RawUnit("$trimmed $nextLine", wholeLabel, nextLine)
                lineIndex += 2
                continue
            }
            val accountLine = bareFromAccountRegex.matchEntire(trimmed)
            if (accountLine != null) {
                val label = normalizeLabel(accountLine.groupValues[1])
                rawUnits += RawUnit(trimmed, label, accountLine.groupValues[2].trim())
                lineIndex++
                continue
            }
            for (subLine in splitCompositeLabels(trimmed)) {
                for (sentence in splitSentences(subLine)) {
                    addSentenceUnits(sentence, rawUnits, 0)
                }
            }
            lineIndex++
        }
        return rawUnits.map(::classifyUnit)
    }

    private fun addSentenceUnits(rawSentence: String, out: MutableList<RawUnit>, depth: Int) {
        val sentence = rawSentence.trim()
        if (sentence.isEmpty()) return
        val whole = labelLineRegex.matchEntire(sentence)
        val wholeLabel = whole?.groupValues?.get(1)?.let(::normalizeLabel)
        if (whole != null && whole.groupValues[1].isNotBlank() && wholeLabel !in allKnownLabels) {
            val prefix = whole.groupValues[1].trim()
            val value = whole.groupValues[2].trim()
            if (depth < 5 && value.isNotEmpty() && inlineLabelRegex.containsMatchIn(value)) {
                if (prefix.isNotEmpty()) out += RawUnit(prefix, null, null)
                for (part in splitInlineLabels(value)) {
                    val partTrim = part.trim()
                    if (partTrim.isEmpty()) continue
                    val lm = labelLineRegex.matchEntire(partTrim)
                    val ln = lm?.groupValues?.get(1)?.let(::normalizeLabel)
                    if (lm != null && lm.groupValues[1].isNotBlank() && ln in allKnownLabels) {
                        out += RawUnit(partTrim, ln, lm.groupValues[2].trim())
                    } else if (lm != null && lm.groupValues[1].isNotBlank()) {
                        addSentenceUnits(partTrim, out, depth + 1)
                    } else {
                        out += RawUnit(partTrim, null, null)
                    }
                }
            } else {
                out += RawUnit(sentence, null, null)
            }
            return
        }
        for (part in splitInlineLabels(sentence)) {
            val partTrim = part.trim()
            if (partTrim.isEmpty()) continue
            val lm = labelLineRegex.matchEntire(partTrim)
            val ln = lm?.groupValues?.get(1)?.let(::normalizeLabel)
            if (lm != null && lm.groupValues[1].isNotBlank() && ln in allKnownLabels) {
                out += RawUnit(partTrim, ln, lm.groupValues[2].trim())
            } else if (lm != null && lm.groupValues[1].isNotBlank() && depth < 5 &&
                inlineLabelRegex.containsMatchIn(lm.groupValues[2])
            ) {
                addSentenceUnits(partTrim, out, depth + 1)
            } else {
                out += RawUnit(partTrim, null, null)
            }
        }
    }

    private fun splitCompositeLabels(line: String): List<String> {
        if (!compositeLabelSplit.containsMatchIn(line)) return listOf(line)
        return line.split(compositeLabelSplit).map { it.trim() }.filter { it.isNotEmpty() }
    }

    private fun splitSentences(line: String): List<String> {
        val out = ArrayList<String>()
        var start = 0
        var index = 0
        while (index < line.length) {
            val ch = line[index]
            if (ch == '.' || ch == '!' || ch == '?') {
                if (ch == '.' && index + 1 < line.length && (line[index + 1].isDigit() || line[index + 1] == '.')) {
                    index++
                    continue
                }
                var next = index + 1
                if (next >= line.length) break
                if (!line[next].isWhitespace()) {
                    index++
                    continue
                }
                while (next < line.length && line[next].isWhitespace()) next++
                if (next >= line.length) break
                val nextChar = line[next]
                val canBreak = when (ch) {
                    '!', '?' -> true
                    else -> {
                        if (!(nextChar.isUpperCase() || nextChar == '(' || nextChar == '"' || nextChar == '\'')) false
                        else !isAbbreviationBefore(line, index)
                    }
                }
                if (!canBreak) {
                    index++
                    continue
                }
                out += line.substring(start, index + 1).trim()
                start = next
                index = next
                continue
            }
            index++
        }
        if (start < line.length) {
            val tail = line.substring(start).trim()
            if (tail.isNotEmpty()) out += tail
        }
        return out
    }

    private fun isAbbreviationBefore(line: String, periodIndex: Int): Boolean {
        var start = periodIndex - 1
        while (start >= 0 && !line[start].isWhitespace() && line[start] != '(' && line[start] != ',' && line[start] != ';') {
            start--
        }
        val token = line.substring(start + 1, periodIndex).trim().trim('(', '"', '\'').lowercase(Locale.ENGLISH)
        if (token.isEmpty()) return false
        if (token.length == 1 && token[0].isLetter()) return true
        if (Regex("""^[a-z](?:\.[a-z])+$""").matches(token)) return true
        if (token in sentenceAbbreviations) return true
        return token.endsWith(".") && token.dropLast(1) in sentenceAbbreviations
    }

    private fun classifyUnit(raw: RawUnit): Unit {
        val labelLower = raw.label?.lowercase(Locale.ENGLISH)?.replace(whitespace, " ")?.trim()
        val value = raw.value?.trim().orEmpty()
        if (labelLower != null) {
            if (labelLower in dueLabels) return Unit(raw.text, UnitKind.DUE, labelLower, value)
            if (labelLower in balanceLabels) return Unit(raw.text, UnitKind.BALANCE, labelLower, value)
            if (labelLower in statusLabels &&
                (negativeStatusRegex.containsMatchIn(value) || negativeStatusValueRegex.containsMatchIn(value))
            ) {
                return Unit(raw.text, UnitKind.FAILED, labelLower, value)
            }
            if (labelLower in transactionFieldLabels || labelLower in statusLabels) {
                return Unit(raw.text, UnitKind.LABEL, labelLower, value)
            }
        }
        val kind = classifyText(raw.text)
        return Unit(raw.text, kind, labelLower, value)
    }

    private fun classifyText(rawText: String): UnitKind {
        val text = rawText.trim()
        if (text.isEmpty()) return UnitKind.FOOTER
        if (hasScopedHardNegative(text)) return UnitKind.FAILED
        if (futureNoticeRegex.containsMatchIn(text)) return UnitKind.FUTURE
        if (emiConversionRegex.containsMatchIn(text) || mandateSetupRegex.containsMatchIn(text)) return UnitKind.FOOTER
        val recentMatch = recentTransactionRegex.find(text)
        if (recentMatch != null) {
            val rest = text.substring(recentMatch.range.last + 1)
            if (hasCompletedEvent(rest) || findAmountHits(rest).isNotEmpty()) return UnitKind.TRANSACTION
        }
        if (statementSummaryRegex.containsMatchIn(text)) return UnitKind.STATEMENT
        val hasEvent = hasCompletedEvent(text)
        if (dueReminderRegex.containsMatchIn(text) && !hasEvent) return UnitKind.DUE
        if (balanceLineRegex.containsMatchIn(text) && !hasEvent) return UnitKind.BALANCE
        if (promoFooterRegex.containsMatchIn(text) && !strictMoneyEvidenceRegex.containsMatchIn(text)) {
            return UnitKind.FOOTER
        }
        if (adviceOrFooterRegex.containsMatchIn(text) && !hasEvent) return UnitKind.FOOTER
        if (Regex("""(?i)\bpayments?\s+of\s+(?:rs\.?|inr|₹|[0-9])""").containsMatchIn(text) &&
            findAmountHits(text).isNotEmpty() && !statementSummaryRegex.containsMatchIn(text)
        ) {
            return UnitKind.TRANSACTION
        }
        if (hasEvent || (isCardBillRepayment(text) && findAmountHits(text).isNotEmpty())) {
            return if (findAmountHits(text).isNotEmpty() || isCardBillRepayment(text)) {
                UnitKind.TRANSACTION
            } else {
                UnitKind.TRANSACTION_CONTEXT
            }
        }
        if (balanceLineRegex.containsMatchIn(text)) return UnitKind.BALANCE
        if (dueReminderRegex.containsMatchIn(text)) return UnitKind.DUE
        if (adviceOrFooterRegex.containsMatchIn(text)) return UnitKind.FOOTER
        return UnitKind.CONTEXT
    }

    private fun buildLabelClause(units: List<Unit>): Unit? {
        val labels = units.filter { it.kind == UnitKind.LABEL }
        val hasAmountLabel = labels.any { it.label in amountLabels && extractFloatAmount(it.value.orEmpty()) != null }
        if (!hasAmountLabel) return null
        val joined = units
            .filter {
                it.kind == UnitKind.LABEL || it.kind == UnitKind.TRANSACTION_CONTEXT
            }
            .joinToString(" ") { it.text }
        if (joined.isBlank()) return null
        return Unit(joined, UnitKind.LABEL, null, null)
    }

    private fun buildLabelMap(units: List<Unit>): Map<String, List<String>> {
        val map = LinkedHashMap<String, MutableList<String>>()
        for (unit in units) {
            val label = unit.label ?: continue
            val value = unit.value?.trim().orEmpty()
            if (value.isEmpty()) continue
            if (unit.kind == UnitKind.BALANCE || unit.kind == UnitKind.DUE) continue
            map.getOrPut(label) { ArrayList() }.add(value)
        }
        return map
    }

    private fun labelsText(labels: Map<String, List<String>>): String =
        labels.entries.joinToString(" ") { (label, values) -> "$label: ${values.joinToString(" ")}" }

    private fun labelsAmountText(labels: Map<String, List<String>>): String? {
        for (label in amountLabels) {
            val values = labels[label] ?: continue
            for (value in values) {
                if (extractFloatAmount(value) != null) return "$label: $value"
            }
        }
        return null
    }

    private fun extractReferenceFromLabels(labels: Map<String, List<String>>): String? {
        for (label in referenceLabels) {
            val values = labels[label] ?: continue
            for (value in values) {
                val cleaned = value.trim().trim(',', ';', '.')
                if (cleaned.length >= 4 && cleaned.any(Char::isLetterOrDigit)) return cleaned
                extractReference(value)?.let { return it }
            }
        }
        return null
    }

    private fun extractDateFromLabels(labels: Map<String, List<String>>, today: LocalDate): LocalDate? {
        for (label in dateLabels) {
            val values = labels[label] ?: continue
            for (value in values) {
                extractDate(value, today)?.let { return it }
            }
        }
        return null
    }

    private fun stripNonEventPhrases(text: String): String =
        Regex("""(?i)\b(?:cash\s+)?withdrawal\s+limit\b|\bwithdrawal\s+amount\s+limit\b""").replace(text, " ")

    private fun hasCompletedEvent(text: String): Boolean =
        completedEventRegex.containsMatchIn(stripNonEventPhrases(text))

    private fun extractFloatAmount(text: String): Paise? {
        val match = currencyAmount.find(text)
            ?: suffixCurrencyAmount.find(text)
            ?: labelledAmount.find(text)
        return match?.let { RulesEngine.parsePaise(it.groupValues[1]) }
    }

    private fun findAmountHits(text: String): List<AmountHit> {
        val hits = ArrayList<AmountHit>()
        val seen = HashSet<Int>()
        fun add(match: MatchResult, labelled: Boolean, valueGroup: Int) {
            val amount = RulesEngine.parsePaise(match.groupValues[valueGroup]) ?: return
            if (amount <= 0L) return
            val start = match.range.first
            if (!seen.add(start)) return
            val before = text.substring(maxOf(0, start - 60), start).lowercase(Locale.ENGLISH)
            val after = text.substring(minOf(text.length, match.range.last + 1), minOf(text.length, match.range.last + 61))
                .lowercase(Locale.ENGLISH)
            val afterLong = text.substring(minOf(text.length, match.range.last + 1), minOf(text.length, match.range.last + 91))
                .lowercase(Locale.ENGLISH)
            var score = 0
            if (balanceLineRegex.containsMatchIn(before)) score -= 120
            if (dueReminderRegex.containsMatchIn(before) || dueReminderRegex.containsMatchIn(after)) score -= 60
            if (Regex("""\b(?:avl|avbl|available|closing|current|total\s+outstanding)\s+bal""").containsMatchIn(before)) {
                score -= 120
            }
            if (Regex("""\b(?:credit\s+limit|available\s+limit|avl\s*lmt)\b""").containsMatchIn(before)) score -= 120
            if (Regex("""\b(?:balance|outstanding|limit|due(?!\s+to\b))\b""").containsMatchIn(afterLong)) score -= 60
            val offerNear = Regex(
                """\b(?:up\s+to|maximum|minimum|worth|limit|offer|reward\s+points?|off\s+on|""" +
                    """cashback\s+up\s+to|save\s+up\s+to|get)\b""",
            )
            if (offerNear.containsMatchIn(before.takeLast(35))) score -= 100
            if (offerNear.containsMatchIn(after.take(30))) score -= 80
            if (Regex("""\b(?:debited|spent|paid|purchased|withdrawn|sent|transferred|remitted|credited|received|deposited|disbursed|refunded|reversed|deducted|charged|invested|recharge|used|auto\s+save|confirm\s+receipt|added)\b""")
                    .containsMatchIn(before.takeLast(45))
            ) {
                score += 6
            }
            if (Regex("""\b(?:debited|spent|paid|purchased|withdrawn|sent|transferred|remitted|credited|received|deposited|disbursed|refunded|reversed|deducted|charged|invested|recharge|used|successful|successfully|wallet)\b""")
                    .containsMatchIn(after.take(40))
            ) {
                score += 6
            }
            if (labelled) score += 5
            if (match.groupValues[valueGroup].contains('.')) score += 1
            hits += AmountHit(amount, start, score, match.value.length)
        }
        for (match in currencyAmount.findAll(text)) add(match, false, 1)
        for (match in suffixCurrencyAmount.findAll(text)) add(match, false, 1)
        for (match in labelledAmount.findAll(text)) add(match, true, 1)
        return hits
    }

    private fun extractPrimaryAmount(text: String, cardRepayment: Boolean): Paise? {
        // Refund / reversal / cashback phrases may sit beside a larger purchase amount.
        val refundMatch = Regex(
            """(?i)\brefund(?:ed)?\s+(?:of\s+)?(?:rs\.?|inr|₹)?\s*([0-9][0-9,]*(?:\.[0-9]{1,2})?)""",
        ).find(text)
        if (refundMatch != null) {
            RulesEngine.parsePaise(refundMatch.groupValues[1])?.let { return it }
        }
        Regex("""(?i)\b([0-9][0-9,]*(?:\.[0-9]{1,2})?)\s+(?:rs\.?|inr|₹)?\s*refunded\b""").find(text)?.let { match ->
            RulesEngine.parsePaise(match.groupValues[1])?.let { return it }
        }
        val reversedPurchase = Regex(
            """(?i)\b(?:purchase\s+of|transaction\s+of|order\s+of)\s+(?:rs\.?|inr|₹)?\s*([0-9][0-9,]*(?:\.[0-9]{1,2})?)""",
        ).find(text)
        if (reversedPurchase != null && Regex("""(?i)\brevers(?:ed|al)\b""").containsMatchIn(text)) {
            RulesEngine.parsePaise(reversedPurchase.groupValues[1])?.let { return it }
        }
        val reversalAmount = Regex(
            """(?i)\b(?:reversal\s+of\s+(?:payment\s+)?(?:of\s+)?|reversed\s+)(?:rs\.?|inr|₹)?\s*([0-9][0-9,]*(?:\.[0-9]{1,2})?)""",
        ).find(text)
        if (reversalAmount != null) RulesEngine.parsePaise(reversalAmount.groupValues[1])?.let { return it }

        val cashbackMatch = Regex(
            """(?i)\bcash\s?back\s+of\s+(?:rs\.?|inr|₹)?\s*([0-9][0-9,]*(?:\.[0-9]{1,2})?)""",
        ).find(text)
        val hasPrimarySpend = Regex(
            """(?i)\b(?:spent|debited|paid|withdrawn|transferred|sent)\b""",
        ).find(text)?.let { spendMatch ->
            cashbackMatch == null || spendMatch.range.first < cashbackMatch.range.first
        } ?: false
        if (cashbackMatch != null && !hasPrimarySpend) {
            RulesEngine.parsePaise(cashbackMatch.groupValues[1])?.let { return it }
        }

        val hits = findAmountHits(text)
        if (hits.isEmpty()) return null
        val filtered = hits.filter { it.score > -40 }
        if (filtered.isEmpty()) return null
        val pool = filtered
        val best = pool.sortedWith(
            compareByDescending<AmountHit> { it.score }.thenBy { it.index },
        ).firstOrNull() ?: return null
        if (cardRepayment) {
            val paymentHit = pool.firstOrNull { hit ->
                val before = text.substring(maxOf(0, hit.index - 45), hit.index).lowercase(Locale.ENGLISH)
                Regex("""\b(?:payment|repayment|paid|received|credited)\b""").containsMatchIn(before)
            }
            if (paymentHit != null && paymentHit.score >= best.score - 2) return paymentHit.amountPaise
        }
        return best.amountPaise
    }

    private fun locateAmount(text: String, amount: Paise): AmountHit? {
        val hits = findAmountHits(text)
        return hits.filter { it.amountPaise == amount }.minByOrNull { it.index } ?: hits.firstOrNull { it.amountPaise == amount }
    }

    private fun resolveDirection(
        primaryText: String,
        amountText: AmountHit,
        supportingText: String,
        cardRepayment: Boolean,
    ): TextTxDirection {
        if (cardRepayment) return TextTxDirection.TRANSFER
        val text = primaryText
        if (transferCueRegex.containsMatchIn(text)) return TextTxDirection.TRANSFER
        if (creditedToAccountOfRegex.containsMatchIn(text) && fromYourAccountRegex.containsMatchIn(text)) {
            return TextTxDirection.SPEND
        }
        val lower = text.lowercase(Locale.ENGLISH)
        val amountStart = amountText.index.coerceIn(0, text.length)
        val before = text.substring(maxOf(0, amountStart - 70), amountStart).lowercase(Locale.ENGLISH)
        val after = text.substring(minOf(text.length, amountStart + amountText.length), minOf(text.length, amountStart + amountText.length + 70))
            .lowercase(Locale.ENGLISH)
        val localBefore = before.takeLast(45)
        val localAfter = after.take(45)
        val strongIncomeCue = Regex(
            """\b(?:refund(?:ed)?|reversal|reversed|chargeback|cash\s?back|earned|credited\s+back)\b""",
        )
        val weakIncome = Regex(
            """\b(?:credited|received|deposited|disbursed|credit\s+ho\s+gaya|credit\s+hua|credit\s+hui)\b|जमा|प्राप्त""",
        )
        val spendCue = Regex(
            """\b(?:debited|debit|spent|paid|purchased|withdrawn|sent|transferred|remitted|deducted|charged|""" +
                """recharge|made\s+(?:a\s+|an\s+|online\s+)?purchase|purchase\s+of|""" +
                """used\s+(?:with|on|via|using|through)|confirm\s+receipt\s+of|auto\s+save|""" +
                """added\s+to\s+(?:your\s+)?wallet|debit\s+ho\s+gaya|debit\s+hua|debit\s+hui)\b|डेबिट|भुगतान""",
        )

        if (strongIncomeCue.containsMatchIn(localBefore) || strongIncomeCue.containsMatchIn(localAfter)) {
            // "spent ... and earned cashback of ..." is still the spend amount.
            if (!(cashbackInTail(text, amountStart) && spendCue.containsMatchIn(before))) {
                return TextTxDirection.INCOME
            }
        }
        if (weakIncome.containsMatchIn(localAfter) && !spendCue.containsMatchIn(localBefore)) {
            return TextTxDirection.INCOME
        }
        if (weakIncome.containsMatchIn(localBefore.takeLast(28)) && !spendCue.containsMatchIn(localBefore.takeLast(28))) {
            return TextTxDirection.INCOME
        }
        if (spendCue.containsMatchIn(localBefore) || spendCue.containsMatchIn(localAfter)) {
            return TextTxDirection.SPEND
        }
        if (incomeEventRegex.containsMatchIn(lower) && !spendEventRegex.containsMatchIn(lower)) {
            return TextTxDirection.INCOME
        }
        if (Regex("""\b(?:received|credited)\b""").containsMatchIn(lower) &&
            !Regex("""\b(?:debited|spent|paid|withdrawn|sent|transferred)\b""").containsMatchIn(lower)
        ) {
            return TextTxDirection.INCOME
        }
        return TextTxDirection.SPEND
    }

    private fun cashbackInTail(text: String, amountStart: Int): Boolean {
        val after = text.substring(amountStart).lowercase(Locale.ENGLISH)
        val cash = Regex("""\bcash\s?back\b""").find(after) ?: return false
        val spend = Regex("""\b(?:spent|purchase[df]?|debited|paid)\b""").find(after) ?: return false
        return spend.range.first < cash.range.first
    }

    private fun detectAccountKind(text: String, cardRepayment: Boolean): AccountKind {
        val lower = text.lowercase(Locale.ENGLISH)
        val debitMention = debitCardRegex.containsMatchIn(text) || atmWithdrawalRegex.containsMatchIn(text) ||
            Regex("""\b(?:via|using|with|from)\s+atm\b|\batm\s+withdrawal\b|\bwithdrawn\b[^.]{0,25}\batm\b""")
                .containsMatchIn(lower)
        val creditMention = creditCardRegex.containsMatchIn(text) || creditCardAliasRegex.containsMatchIn(text)
        if (cardRepayment && creditMention) return AccountKind.CREDIT_CARD
        if (debitMention && creditMention) {
            return if (debitCardUsed.containsMatchIn(text)) AccountKind.DEBIT_CARD else AccountKind.CREDIT_CARD
        }
        if (debitMention) return AccountKind.DEBIT_CARD
        if (creditMention) {
            val bankMove = bankAccountMoveRegex.containsMatchIn(text)
            val cardSpend = cardSpendCueRegex.containsMatchIn(text) || cardRepayment
            return if (bankMove && !cardSpend) AccountKind.BANK else AccountKind.CREDIT_CARD
        }
        return AccountKind.BANK
    }

    private fun transactionType(
        direction: TextTxDirection,
        kind: AccountKind,
        supportingText: String,
        cardRepayment: Boolean,
        primaryText: String,
    ): String {
        if (cardRepayment) return "card_bill_payment"
        if (direction == TextTxDirection.TRANSFER) return "internal_transfer"
        return when (direction) {
            TextTxDirection.TRANSFER -> "internal_transfer"
            TextTxDirection.SPEND -> when (kind) {
                AccountKind.CREDIT_CARD -> "credit_card"
                AccountKind.DEBIT_CARD -> "debit_card"
                AccountKind.BANK -> when {
                    upiMention.containsMatchIn(supportingText) || upiMention.containsMatchIn(primaryText) -> "upi"
                    impsMention.containsMatchIn(supportingText) || impsMention.containsMatchIn(primaryText) -> "imps"
                    else -> "upi"
                }
            }
            TextTxDirection.INCOME -> when {
                kind == AccountKind.CREDIT_CARD -> "credit"
                upiMention.containsMatchIn(supportingText) || upiMention.containsMatchIn(primaryText) -> "upi_credit"
                else -> "credit"
            }
        }
    }

    private fun extractSource(kind: AccountKind, text: String): String? = when (kind) {
        AccountKind.CREDIT_CARD -> cardSource(text)
        AccountKind.DEBIT_CARD -> debitCardSource(text) ?: bankSource(text)
        AccountKind.BANK -> bankSource(text)
    }

    private fun trailingSignatureSource(text: String): String? {
        val match = Regex("""(?m)(?:^|[\s.])-\s*([A-Z][A-Za-z0-9&.'-]{1,20})\s*\.?\s*$""").find(text.trim()) ?: return null
        val name = match.groupValues[1]
        return if (name.lowercase(Locale.ENGLISH) in setOf("card", "account", "upi", "imps", "neft", "bank")) null else name
    }

    private val cardSoftStopWords = setOf("your", "the", "my", "a", "an", "this", "that", "our")

    private fun cardSource(text: String): String? =
        sourceBeforeCard(cardSourcePattern, text) ?: sourceBeforeCard(cardAliasSourcePattern, text)

    private fun debitCardSource(text: String): String? =
        sourceBeforeCard(debitCardSourcePattern, text)

    private fun sourceBeforeCard(pattern: Regex, text: String): String? {
        for (match in pattern.findAll(text)) {
            val raw = match.groupValues[1].trim()
            val tokens = raw.split(whitespace)
                .map { it.trim(',', '.', ';', ':', '-', '(', ')') }
                .filter { it.isNotEmpty() }
            val keptReversed = ArrayList<String>()
            for (token in tokens.asReversed()) {
                val lower = token.lowercase(Locale.ENGLISH)
                if (token.any(Char::isDigit)) break
                if (lower in cardSoftStopWords) continue
                if (lower in cardSourceStopWords || lower in accountQualifiers) break
                keptReversed += token
                if (keptReversed.size == 3) break
            }
            formatSource(keptReversed.asReversed())?.let { return it }
        }
        return null
    }

    private fun bankSource(text: String): String? {
        val soft = cardSoftStopWords
        for (pattern in bankSourcePatterns) {
            val match = pattern.find(text) ?: continue
            val raw = if (match.groupValues.size > 1) match.groupValues[1] else {
                // Bare account-mask patterns have no name group.
                return null
            }
            val tokens = raw.split(whitespace)
                .map { it.trim(',', '.', ';', ':', '-', '(', ')') }
                .filter { it.isNotEmpty() }
            val keptReversed = ArrayList<String>()
            for (token in tokens.asReversed()) {
                val lower = token.lowercase(Locale.ENGLISH)
                if (token.any(Char::isDigit)) break
                if (lower in soft) continue
                if (lower in bankSourceStopWords || lower in accountQualifiers) break
                keptReversed += token
                if (keptReversed.size == 3) break
            }
            formatSource(keptReversed.asReversed())?.let { return it }
        }
        return null
    }

    private fun formatSource(words: List<String>): String? {
        val kept = words.take(3)
        if (kept.isEmpty()) return null
        if (kept.size == 1 && kept[0].equals("bank", ignoreCase = true)) return null
        return kept.joinToString(" ") { word ->
            if (word.length > 1 && word.all { it.isUpperCase() }) word
            else word.replaceFirstChar { it.uppercase(Locale.ENGLISH) }
        }.takeIf { it.isNotBlank() }
    }

    private fun extractLast4(text: String): String? =
        maskedLast4.find(text)?.groupValues?.get(1)
            ?: endingLast4.find(text)?.groupValues?.get(1)
            ?: labelledLast4.find(text)?.groupValues?.get(1)?.takeLast(4)

    private fun extractLast4ForTransaction(
        text: String,
        direction: TextTxDirection,
        kind: AccountKind = AccountKind.BANK,
    ): String? {
        data class Hit(val digits: String, val start: Int)
        val hits = ArrayList<Hit>()
        for (pattern in listOf(maskedLast4, endingLast4, labelledLast4)) {
            for (match in pattern.findAll(text)) {
                val digits = match.groupValues[1].takeLast(4)
                val digitStart = match.range.last - match.groupValues[1].length + 1
                hits += Hit(digits, digitStart)
            }
        }
        if (hits.isEmpty()) return null
        val scored = hits.map { hit ->
            val before = text.substring(maxOf(0, hit.start - 55), hit.start).lowercase(Locale.ENGLISH)
            val after = text.substring(minOf(text.length, hit.start + 4), minOf(text.length, hit.start + 40))
                .lowercase(Locale.ENGLISH)
            val isAccountLabel = Regex("""\b(?:a/c|acct|account)\b[^.]{0,28}$""").containsMatchIn(before)
            val isCardLabel = Regex("""\b(?:card|credit\s+card|debit\s+card|sbi\s+card|amex|onecard)\b[^.]{0,28}$""")
                .containsMatchIn(before)
            val isDebitSubject = Regex("""^\s*(?:has\s+been\s+debited|is\s+debited|was\s+debited|debited|has\s+a\s+debit|is\s+being\s+(?:debited|charged))""")
                .containsMatchIn(after)
            var score = 0
            if (isAccountLabel) score += 4
            if (isCardLabel) score += 3
            if (isDebitSubject) score += 5
            if (Regex("""\b(?:from|debited\s+from|sent\s+from|using|via)\b[^.]{0,35}$""").containsMatchIn(before)) score += 3
            if (Regex("""\b(?:to|into)\s+(?:account|a/c|acct)\b[^.]{0,20}$""").containsMatchIn(before)) score -= 4
            if (Regex("""\b(?:credited|received|deposited)\b[^.]{0,35}$""").containsMatchIn(before)) score += 2
            if (direction == TextTxDirection.INCOME && score > 0) score += 1
            if (direction == TextTxDirection.SPEND && Regex("""\bfrom\b[^.]{0,35}$""").containsMatchIn(before)) score += 1
            if (kind == AccountKind.CREDIT_CARD && isCardLabel) score += 8
            if (kind == AccountKind.DEBIT_CARD && isAccountLabel && isDebitSubject) score += 3
            hit to score
        }
        val bestScore = scored.maxOf { it.second }
        if (bestScore <= -2) {
            // Beneficiary account only; use the first available mask when nothing better exists.
            return hits.first().digits
        }
        return scored.firstOrNull { it.second == bestScore }?.first?.digits
    }

    private fun extractReference(text: String): String? =
        referenceLabel.find(text)?.groupValues?.get(1)

    private data class PayeeHit(val name: String, val score: Int, val index: Int)
    private data class ScannedPayee(val raw: String, val end: Int, val tokenCount: Int)

    private val payeeAnchorRegex = Regex(
        """(?i)\b(paid\s+to|sent\s+to|transferred\s+to|transfer\s+to|trf\s+to|credited\s+to|deposited\s+to|""" +
            """received\s+from|credited\s+from|credit\s+from|received\s+by|credited\s+by|deposited\s+by|""" +
            """spent\s+on|spent\s+at|purchase\s+at|purchase\s+from|bought\s+at|bought\s+from|ordered\s+at|ordered\s+from|""" +
            """payable\s+to|towards|from|by|at|to|for|in|on)\b[ \t]*""",
    )
    private val semicolonCreditedPayeeRegex = Regex(
        """(?i);\s*((?:(?:Mr|Mrs|Ms|Miss|Dr|Shri|Shree|Smt|Sri|Kumari|M/s|Prof|Adv)\.?\s+)?""" +
            """[A-Za-z\u0900-\u097F][A-Za-z0-9\u0900-\u097F&.'/-]*(?:\s+[A-Za-z0-9\u0900-\u097F&.'/-]+){0,4})\s+credited\b""",
    )
    private val railEnvelopePayeeRegex = Regex(
        """(?i)\b(?:inf\*inft|inf\*neft|inf|neft|imps|rtgs|upi|cms)(?:[*/ -][a-z0-9]+){1,3}[*/-]\s*""" +
            """([A-Za-z][A-Za-z0-9 &.'/-]{1,60}?)(?=\s*(?:-[A-Za-z]{2,}\b|""" +
            """\b(?:available|avl|avbl|balance|bal|if|not|call|on|dated|ref|upi|rrn|txn|info)\b|[.,;\n|]|$))""",
    )
    private val payeeDotContinueTokens = setOf(
        "pvt", "m/s", "mr", "mrs", "ms", "miss", "dr", "shri", "shree", "smt", "sri", "kumari", "prof", "adv",
    )
    private val monthNameWords = setOf(
        "jan", "january", "feb", "february", "mar", "march", "apr", "april", "may", "jun", "june",
        "jul", "july", "aug", "august", "sep", "sept", "september", "oct", "october", "nov", "november",
        "dec", "december",
    )
    private val dateLikePayeeTokenRegex = Regex(
        """(?i)^(?:\d{1,4}[-/.]\d{1,2}(?:[-/.]\d{2,4})?|\d{1,2}[-/.](?:[a-z]{3,9}|\d{1,2})|""" +
            """\d{1,2}(?:st|nd|rd|th)?(?:jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*\d{0,4}|""" +
            """(?:jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*\d{1,2})$""",
    )
    private val payeeHardStopWords = setOf(
        "on", "at", "via", "using", "ref", "reference", "for", "dated", "date", "upi", "imps", "neft", "rtgs",
        "txn", "transaction", "transactions", "balance", "bal", "avl", "avbl", "available", "account", "accounts",
        "a/c", "ac", "acct", "acc", "with", "towards", "from", "to", "by", "was", "were", "is", "are", "be",
        "been", "being", "has", "have", "had", "will", "would", "can", "could", "may", "might", "should",
        "do", "does", "did", "done", "successful", "successfully", "processed", "order", "orders",
        "today", "yesterday", "tomorrow", "rrn", "utr", "thank", "thanks", "please", "kindly", "through",
        "thru", "a", "an", "this", "that", "these", "those", "credit", "debit", "card", "cards", "vpa",
        "amount", "amounts", "payment", "payments", "received", "receives", "receiving", "sent", "send",
        "sending", "spent", "spend", "spending", "paid", "debited", "debits",
        "credited", "credits", "crediting", "limit", "due", "outstanding", "value", "info", "rs", "inr",
        "rupees", "bill", "bills", "billing", "mandate", "autopay", "proposal", "proposals", "number",
        "no", "service", "details", "subscription", "subscriptions", "booking", "bookings", "fd", "rd",
        "ko", "se", "ka", "ki", "ke", "mein", "hai", "hua", "hui", "gaya", "gayi", "kiya", "kar", "diya",
        "aapke", "khate", "khata", "khaate", "liye", "liya", "aur", "par", "bhi", "ne", "made", "make",
        "makes", "making", "purchase", "purchases", "purchased", "bought", "buy", "buys", "buying",
        "ordered", "ordering", "withdrawn", "withdrawal", "withdraw", "deposit", "deposits", "deposited",
        "depositing", "charged", "charge", "charges", "charging", "levied", "levy", "delayed", "delay",
        "failed", "fail", "fails", "declined", "pending", "completed", "complete", "completing",
        "initiated", "executed", "cleared", "settled", "posted", "updated", "applicable", "applied",
        "inform", "informs", "informed", "notify", "notifies", "notified", "advise", "advised",
        "intimate", "intimated", "regarding", "about", "approx", "minimum", "maximum", "total", "overdue",
        "valid", "validity", "expiry", "expiring", "time", "ending", "you", "we", "us", "they", "them",
        "he", "she", "it", "its", "his", "her", "their", "our", "my", "me", "your", "who", "whom",
        "whose", "what", "which", "when", "where", "why", "how", "if", "then", "than", "as", "so", "but",
        "or", "not", "no", "yes", "also", "only", "just", "now", "soon", "later", "already", "still",
        "yet", "again", "immediately", "success", "failure", "chargeback", "refund", "refunded",
        "reversal", "reversed", "cashback", "reward", "rewards", "points", "atm", "branch", "branches",
        "nfs", "wdl", "cash", "cheque", "chq", "statement", "summary", "notification", "alert",
        "message", "email", "call", "sms", "click", "visit", "reply", "block", "dispute", "stop",
        "help", "support", "contact", "subscription", "reason", "unable", "banking",
    )
    private val payeeBadWords = setOf(
        "charge", "charges", "charged", "levied", "levy", "delayed", "delay", "penalty", "penalties",
        "fee", "fees", "tax", "taxes", "tds", "gst", "maintenance", "quarterly", "annual", "sip",
        "investment", "investments", "payment", "payments", "purchase", "purchases", "order", "orders",
        "subscription", "subscriptions", "autopay", "mandate", "bill", "bills", "billing", "inform",
        "informs", "informed", "notify", "notifies", "notified", "advise", "advised", "intimate",
        "intimated", "you", "your", "we", "us", "our", "they", "them", "it", "this", "that", "these",
        "those", "there", "here", "please", "kindly", "cheque", "chq", "dd", "cash", "withdrawal",
        "withdrawn", "atm", "branch", "branches", "available", "balance", "statement", "details",
        "account", "accounts", "acc", "acct", "a/c", "ac", "card", "cards", "credit", "debit", "ending",
        "number", "upi", "vpa", "imps", "neft", "rtgs", "refund", "refunded", "reversal", "reversed",
        "cashback", "reward", "rewards", "points", "successful", "successfully", "processed", "failed",
        "declined", "pending", "completed", "initiated", "executed", "cleared", "settled", "posted",
        "deposit", "deposited", "transfer", "transferred", "withdraw", "nfs", "wdl", "savings",
        "saving", "saver", "wallet", "success", "failure", "chargeback", "proposal", "proposals",
        "service", "services", "groceries", "grocery", "fuel", "shopping", "dining",
    )
    private val payeeGenericSingleWords = setOf(
        "mobile", "bank", "payment", "account", "card", "credit", "debit", "pay", "pays", "paying",
    )
    private val bankNameWords = setOf(
        "hdfc", "icici", "sbi", "axis", "kotak", "idfc", "indusind", "rbl", "uco", "pnb", "bob", "bobcard",
        "union", "bank", "banks", "state", "national", "reserve", "hsbc", "citi", "citibank", "standard",
        "chartered", "dbs", "federal", "au", "yes", "canara", "central", "dena", "allahabad", "andhra",
        "corporation", "syndicate", "vijaya", "punjab", "maharashtra", "baroda", "of", "india", "first",
        "small", "finance", "payments", "slice",
    )
    private val payeeSourceWordRegex = Regex(
        """(?i)\b(?:a/c|acct|account|accounts|card|cards|credit\s+card|debit\s+card|ending|xx+\d|\*+\d|""" +
            """wallet|savings?|saver|balance|statement|limit|branch|branches|atm|nfs|cash\s+wdl)\b""",
    )
    private val payeeSourceAfterRegex = Regex(
        """(?i)^(?:credit\s+card|debit\s+card|card|cards|account|accounts|a/c|acct|ending)\b""",
    )

    private fun looksLikePayeeDateToken(token: String): Boolean {
        val lower = token.lowercase(Locale.ENGLISH)
        if (lower in monthNameWords) return true
        return dateLikePayeeTokenRegex.matches(token)
    }

    private fun scanPayeePhrase(text: String, startIndex: Int): ScannedPayee? {
        var i = startIndex
        while (i < text.length && (text[i] == ' ' || text[i] == '\t')) i++
        val possessive = Regex("""(?i)^(?:your|my|our)[ \t]+""").find(text.substring(i))
        if (possessive != null) i += possessive.value.length
        val phraseStart = i
        val tokens = ArrayList<String>()
        var lastEnd = i
        var hardStopAfterToken = false
        while (i < text.length && tokens.size < 7 && !hardStopAfterToken) {
            val ch = text[i]
            if (ch == '\n' || ch == ',' || ch == ';' || ch == ':' || ch == '|' || ch == '(' || ch == ')' ||
                ch == '!' || ch == '?' || ch == '"' || ch == '[' || ch == ']' || ch == '{' || ch == '}' ||
                ch == '@' || ch == '.'
            ) {
                break
            }
            val sb = StringBuilder()
            var tokenHardStop = false
            while (i < text.length) {
                val c = text[i]
                if (c.isWhitespace() || c == ',' || c == ';' || c == ':' || c == '|' || c == '(' || c == ')' ||
                    c == '!' || c == '?' || c == '"' || c == '[' || c == ']' || c == '{' || c == '}' ||
                    c == '@' || c == '.'
                ) {
                    if (c != '.') break
                    val next = text.getOrNull(i + 1)
                    if (next != null && (next.isLetterOrDigit() || next == '_')) {
                        sb.append(c)
                        i++
                        continue
                    }
                    val soFar = sb.toString().lowercase(Locale.ENGLISH).trimEnd('.')
                    val continueAfterDot = (soFar.length == 1 && soFar[0].isLetter()) ||
                        soFar in payeeDotContinueTokens ||
                        Regex("""^[a-z](?:\.[a-z])*$""").matches(soFar)
                    if (continueAfterDot) {
                        i++
                    } else {
                        tokenHardStop = true
                    }
                    break
                }
                sb.append(c)
                i++
            }
            val tokenEnd = i
            val tokenRaw = sb.toString().trim(',', ';', ':', '.', '(', ')', '"', '\'')
            val lower = tokenRaw.lowercase(Locale.ENGLISH)
            val afterDotTokenEnd = tokenEnd
            if (tokenRaw.isEmpty()) {
                if (tokenHardStop) break
                if (i < text.length && !text[i].isWhitespace()) i++
                continue
            }
            if (tokenHardStop && lower.isEmpty()) break
            if (looksLikePayeeDateToken(tokenRaw)) {
                if (tokenHardStop || true) break
            }
            val isConnector = lower == "of" || lower == "and" || lower == "&"
            if (isConnector) {
                if (tokens.isEmpty()) break
                tokens += tokenRaw
                lastEnd = tokenEnd
                if (tokenHardStop) break
            } else {
                val singleUpperInitial = tokenRaw.length == 1 && tokenRaw[0].isUpperCase() && tokenRaw[0].isLetter()
                if (lower in payeeHardStopWords && !singleUpperInitial) break
                if (lower == "the" && tokens.isNotEmpty()) break
                tokens += tokenRaw
                lastEnd = tokenEnd
                if (tokenHardStop) break
            }
            while (i < text.length && (text[i] == ' ' || text[i] == '\t')) i++
            if (i < text.length) {
                val nc = text[i]
                if (nc == '\n' || nc == ',' || nc == ';' || nc == ':' || nc == '|' || nc == '(' || nc == ')' ||
                    nc == '!' || nc == '?' || nc == '"' || nc == '.' || nc == '@'
                ) {
                    break
                }
            }
        }
        if (tokens.isEmpty()) return null
        val raw = text.substring(phraseStart, lastEnd).trim().trimEnd('.', ',', ';', ':')
        if (raw.isEmpty()) return null
        return ScannedPayee(raw, lastEnd, tokens.size)
    }

    private val infoFieldLineRegex = Regex("""(?i)\bInfo\s*:?\s*([^\n]+)""")
    private val infoTrailingStatusRegex = Regex(
        """(?i)\s+\b(?:available|avl|avbl|bal|balance|if\s+not|not\s+you)\b.*$""",
    )

    private fun cleanEnvelopePayee(raw: String): String? {
        val cleaned = cleanPayee(raw) ?: return null
        val words = cleaned.split(whitespace)
        if (words.size >= 2 && words.last().length == 1 && words.last()[0].isLetter()) {
            val trimmed = words.dropLast(1).joinToString(" ")
            if (trimmed.length >= 2) return trimmed
        }
        return cleaned
    }

    private fun extractEnvelopePayee(text: String): String? {
        val info = infoFieldLineRegex.find(text)?.groupValues?.get(1)?.trim()
        if (info != null) {
            if (Regex("""(?i)\b(?:cash\s*wdl|nfs)\b""").containsMatchIn(info)) return null
            val field = infoTrailingStatusRegex.replace(info.substringBefore('.'), "").trim()
            val raw = CreditPayer.payerFromInfo(field) ?: return null
            return cleanEnvelopePayee(raw)
        }
        if (Regex("""(?i)\b(?:cash\s*wdl|nfs)\b""").containsMatchIn(text)) return null
        val match = railEnvelopePayeeRegex.find(text) ?: return null
        return cleanEnvelopePayee(match.groupValues[1])
    }

    private fun anchorPayeeScore(anchor: String, direction: TextTxDirection): Int {
        val a = anchor.lowercase(Locale.ENGLISH).replace(Regex("\\s+"), " ")
        val income = direction == TextTxDirection.INCOME
        return when {
            a == "paid to" || a == "sent to" || a == "transferred to" || a == "transfer to" ||
                a == "trf to" || a == "payable to" -> 100
            a == "received from" || a == "credited from" || a == "credit from" ||
                a == "received by" || a == "credited by" -> 100
            a == "spent at" || a == "purchase at" || a == "purchase from" ||
                a == "bought at" || a == "bought from" || a == "ordered at" || a == "ordered from" -> 98
            a == "deposited by" -> 96
            a == "spent on" -> 90
            a == "at" -> 92
            a == "to" -> if (income) 55 else 90
            a == "from" -> if (income) 100 else 55
            a == "by" -> if (income) 95 else 65
            a == "towards" -> if (income) 60 else 86
            a == "for" -> 68
            a == "in" -> 64
            a == "on" -> 55
            a == "credited to" -> if (income) 50 else 84
            a == "deposited to" -> 40
            else -> 55
        }
    }

    private fun isValidPayeeCandidate(name: String, raw: String, after: String): Boolean {
        val lowerName = name.lowercase(Locale.ENGLISH)
        if (lowerName.length < 2) return false
        if (name.contains("@") || lowerName.contains("http") || lowerName.contains("www.")) return false
        val amountLikePayee = Regex(
            """(?i)^\s*(?:(?:rs\.?|inr|₹|rupees)\.?\s*)?\d[\d,]*(?:\.\d{1,2})?\s*(?:/-|only)?\s*$""",
        )
        if (amountLikePayee.matches(name.trim()) || amountLikePayee.matches(raw.trim())) return false
        if (Regex("""(?i)^(?:rs\.?|inr|₹|rupees)\.?\s*\d""").containsMatchIn(name.trim())) return false
        val tokens = lowerName.split(whitespace).map { it.trim('.', ',', ';', ':', '-', '(', ')', '&') }
            .filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return false
        if (tokens.first() in monthNameWords || tokens.any { it in monthNameWords }) return false
        if (tokens.any { it in payeeBadWords }) return false
        if (tokens.size == 1 && tokens[0] in payeeGenericSingleWords) return false
        if (tokens.all { it in bankNameWords }) return false
        if (name.none(Char::isLetter) && name.none { it in '\u0900'..'\u097F' }) return false
        if (dateLikePayeeTokenRegex.matches(name.trim())) return false
        val lowerRaw = raw.trim().lowercase(Locale.ENGLISH)
        if (payeeSourceWordRegex.containsMatchIn(lowerRaw)) return false
        val rawTokens = spaceSplit(lowerRaw).map { it.trim('.', ',', ';', ':', '-', '(', ')') }.filter { it.isNotEmpty() }
        if (rawTokens.isNotEmpty() && rawTokens.all { it in bankNameWords }) return false
        val afterClean = after.trimStart().trimStart('.', ',', '-', ':', ' ').lowercase(Locale.ENGLISH)
        if (payeeSourceAfterRegex.containsMatchIn(afterClean)) return false
        return true
    }

    private fun spaceSplit(text: String): List<String> = text.split(whitespace)

    private fun extractPayee(
        primaryText: String,
        direction: TextTxDirection,
        kind: AccountKind,
        labels: Map<String, List<String>>,
        source: String?,
        cardRepayment: Boolean,
    ): String? {
        if (cardRepayment) return source?.let(::cardBillPos)

        // Label lines carry the explicit payee/merchant in structured mails.
        val labelOrder = if (direction == TextTxDirection.INCOME) {
            listOf("sender name", "sender", "remitter name", "remitter", "received from", "from",
                "merchant name", "merchant", "payee name", "payee", "paid to", "to", "beneficiary name", "beneficiary")
        } else {
            listOf("merchant name", "merchant", "payee name", "payee", "paid to", "to", "beneficiary name",
                "beneficiary", "sender name", "sender", "received from", "from")
        }
        for (label in labelOrder) {
            val values = labels[label] ?: continue
            for (value in values) {
                cleanPayee(value)?.let { return it }
                vpaFromText(value)?.let { return it }
            }
        }

        // Explicit VPA target ("to VPA ...", including "VPA:" without space).
        extractVpaPayee(primaryText)?.let { return it }

        // Beneficiary "of Mr X" / "account of X" before generic prepositions.
        if (direction == TextTxDirection.SPEND) {
            accountOfPayee.find(primaryText)?.groupValues?.get(1)?.let { candidate ->
                cleanPayee(candidate)?.let { return it }
            }
            ofAccountHolderPayee.find(primaryText)?.groupValues?.get(1)?.let { candidate ->
                val cleaned = cleanPayee(candidate)
                if (cleaned != null && !cleaned.equals("account", ignoreCase = true)) return cleaned
            }
        }

        val hits = ArrayList<PayeeHit>()

        extractEnvelopePayee(primaryText)?.let { name ->
            if (isValidPayeeCandidate(name, name, "")) hits += PayeeHit(name, 97, 0)
        }
        for (match in semicolonCreditedPayeeRegex.findAll(primaryText)) {
            val raw = match.groupValues[1].trim()
            val name = cleanPayee(raw) ?: continue
            if (isValidPayeeCandidate(name, raw, primaryText.substring(minOf(primaryText.length, match.range.last + 1)))) {
                hits += PayeeHit(name, 94, match.range.first)
            }
        }
        creditedSubjectPayee.find(primaryText)?.groupValues?.get(1)?.let { raw ->
            val name = cleanPayee(raw)
            if (name != null && isValidPayeeCandidate(name, raw, "")) {
                hits += PayeeHit(name, 72, 0)
            }
        }
        for (pattern in listOf(hinglishPaymentPayee, hinglishKoPaymentPayee)) {
            for (match in pattern.findAll(primaryText)) {
                val raw = match.groupValues[1].trim()
                val name = cleanPayee(raw) ?: continue
                if (isValidPayeeCandidate(name, raw, "")) hits += PayeeHit(name, 95, match.range.first)
            }
        }
        for (match in payeeAnchorRegex.findAll(primaryText)) {
            if (isFooterContactMatch(primaryText, match.range.first)) continue
            val anchor = match.groupValues[1]
            val scanned = scanPayeePhrase(primaryText, match.range.last + 1) ?: continue
            if (anchor.equals("in", ignoreCase = true) && scanned.tokenCount < 2) continue
            val raw = scanned.raw
            val name = cleanPayee(raw) ?: continue
            val after = primaryText.substring(minOf(primaryText.length, scanned.end), minOf(primaryText.length, scanned.end + 28))
            if (!isValidPayeeCandidate(name, raw, after)) continue
            hits += PayeeHit(name, anchorPayeeScore(anchor, direction), match.range.first)
        }
        val best = hits.sortedWith(compareByDescending<PayeeHit> { it.score }.thenBy { it.index }).firstOrNull()
        return best?.name
    }

    private fun extractContextPayee(units: List<Unit>, primaryText: String): String? {
        val hits = ArrayList<PayeeHit>()
        for (unit in units) {
            if (unit.kind == UnitKind.LABEL || unit.kind == UnitKind.FOOTER) continue
            val text = unit.text.trim()
            if (text == primaryText.trim() || mailHeaderLineRegex.containsMatchIn(text)) continue
            extractEnvelopePayee(text)?.let { name ->
                if (isValidPayeeCandidate(name, name, "")) hits += PayeeHit(name, 97, 0)
            }
            for (match in payeeAnchorRegex.findAll(text)) {
                val anchor = match.groupValues[1].lowercase(Locale.ENGLISH).replace(Regex("\\s+"), " ")
                if (anchor != "from" && anchor != "received from" && anchor != "credited from" &&
                    anchor != "credit from" && anchor != "received by" && anchor != "credited by" &&
                    anchor != "deposited by" && anchor != "by" && anchor != "payable to" &&
                    anchor != "paid to" && anchor != "sent to" && anchor != "transferred to"
                ) {
                    continue
                }
                if (isFooterContactMatch(text, match.range.first)) continue
                val scanned = scanPayeePhrase(text, match.range.last + 1) ?: continue
                val raw = scanned.raw
                val name = cleanPayee(raw) ?: continue
                val after = text.substring(minOf(text.length, scanned.end), minOf(text.length, scanned.end + 28))
                if (!isValidPayeeCandidate(name, raw, after)) continue
                val score = if (anchor == "payable to" || anchor == "paid to" || anchor == "sent to" ||
                    anchor == "transferred to" || anchor.contains("from") || anchor.contains("by")
                ) 96 else 80
                hits += PayeeHit(name, score, match.range.first)
            }
        }
        return hits.sortedWith(compareByDescending<PayeeHit> { it.score }.thenBy { it.index }).firstOrNull()?.name
    }

    private fun extractVpaPayee(text: String): String? {
        for (match in upiPayeeRegex.findAll(text)) {
            if (isFooterContactMatch(text, match.range.first)) continue
            val prefix = text.substring(maxOf(0, match.range.first - 12), match.range.first).lowercase(Locale.ENGLISH)
            if (prefix.trimEnd().endsWith("linked")) continue
            formatHandle(match.groupValues[1])?.let { return it }
        }
        return null
    }

    private fun vpaFromText(text: String): String? {
        val match = vpaRegex.find(text) ?: return null
        return formatHandle(match.groupValues[1])
    }

    private fun formatHandle(raw: String): String? {
        val handle = raw.substringBefore('@')
            .replace(Regex("[._-]+"), " ")
            .trim()
        return cleanPayee(handle)?.replaceFirstChar { it.uppercase(Locale.ENGLISH) }
    }

    private fun cleanPayee(raw: String): String? {
        val kept = mutableListOf<String>()
        val words = raw.trim().split(whitespace).filter { it.isNotEmpty() }
        for ((index, word) in words.withIndex()) {
            val trimmed = word.trim(',', '.', ';', ':', '-', '(', ')', '!', '?', '"')
            if (trimmed.isEmpty()) continue
            val clean = trimmed.lowercase(Locale.ENGLISH)
            val isConnector = clean == "of" || clean == "and" || clean == "&"
            val singleUpperInitial = trimmed.length == 1 && trimmed[0].isUpperCase() && trimmed[0].isLetter()
            if (kept.isEmpty()) {
                if (Regex("""(?i)^(?:rs\.?|inr|₹|rupees)\.?\d[\d,]*(?:\.\d{1,2})?$""").matches(trimmed)) break
                if (clean in payeeHonorifics) continue
                if (clean in payeeLeadingStripWords) continue
                if (clean == "the") {
                    kept += trimmed
                    continue
                }
                if (isConnector) break
                if (clean == "bank") {
                    val next = words.drop(index + 1)
                        .map { it.trim(',', '.', ';', ':', '-', '(', ')', '!', '?', '"').lowercase(Locale.ENGLISH) }
                        .firstOrNull { it.isNotEmpty() }
                    if (next == null || next in payeeStopWords || next in payeeTrailingBad ||
                        next in setOf("account", "accounts", "a/c", "acct", "card", "cards", "branch", "atm", "statement")
                    ) {
                        break
                    }
                } else if ((clean in payeeStopWords || clean in payeeTrailingBad) && !singleUpperInitial) {
                    break
                }
                if (trimmed.none(Char::isLetter) && trimmed.none(Char::isDigit)) break
                if (trimmed[0].isDigit()) {
                    val hasLaterLetters = words.drop(index + 1).any { later -> later.any(Char::isLetter) }
                    if (!hasLaterLetters) break
                }
            } else {
                if (isConnector) {
                    val next = words.drop(index + 1)
                        .map { it.trim(',', '.', ';', ':', '-', '(', ')', '!', '?', '"').lowercase(Locale.ENGLISH) }
                        .firstOrNull { it.isNotEmpty() }
                    if (next == null || next in payeeStopWords || next in payeeTrailingBad ||
                        next == "of" || next == "and" || next == "&"
                    ) {
                        break
                    }
                    kept += trimmed
                    continue
                }
                if (clean == "bank" && kept.size == 1) break
                if ((clean in payeeStopWords || clean in payeeTrailingBad) && !singleUpperInitial) break
                if (trimmed.none(Char::isLetter) && trimmed.none(Char::isDigit)) break
            }
            kept += trimmed
            if (kept.size == 6) break
        }
        while (kept.isNotEmpty()) {
            val last = kept.last().lowercase(Locale.ENGLISH)
            if (last in payeeTrailingBad || last == "of" || last == "and" || last == "&" || last == "the") {
                kept.removeAt(kept.lastIndex)
            } else {
                break
            }
        }
        if (kept.size == 1 && kept[0].equals("the", ignoreCase = true)) return null
        val joined = kept.joinToString(" ")
        if (joined.length < 2) return null
        return normalizePayeeDomain(joined)
    }

    private fun normalizePayeeDomain(name: String): String {
        if (name.contains('.') && name == name.uppercase(Locale.ENGLISH) &&
            Regex("""^[A-Z0-9][A-Z0-9-]*(?:\.[A-Z0-9-]+)*\.[A-Z]{2,}$""").matches(name)
        ) {
            return name.lowercase(Locale.ENGLISH).split('.').mapIndexed { index, part ->
                if (index == 0) part.replaceFirstChar { it.uppercase(Locale.ENGLISH) } else part
            }.joinToString(".")
        }
        return name
    }

    private fun isFooterContactMatch(text: String, matchStart: Int): Boolean =
        footerContactPhrases.findAll(text).any { matchStart in it.range }

    private data class DateHit(val start: Int, val end: Int, val date: LocalDate)

    private val dateIncomeVerbRegex = Regex(
        """(?i)\b(?:credited|received|deposited|refunded|reversed|disbursed|credited\s+back|refund|reversal)\b""",
    )
    private val dateSpendVerbRegex = Regex(
        """(?i)\b(?:debited|spent|paid|purchased|withdrawn|withdrawal|sent|transferred|remitted|""" +
            """deducted|charged|recharge|used|purchase)\b""",
    )
    private val dateAnyVerbRegex = Regex(
        """(?i)\b(?:debited|spent|paid|purchased|withdrawn|sent|transferred|credited|received|""" +
            """deposited|refunded|reversed|charged|cleared|executed|deducted|disbursed|used)\b""",
    )

    private fun scoreDateHit(hit: DateHit, text: String, preferIncome: Boolean?): Int {
        val preferred = when (preferIncome) {
            true -> dateIncomeVerbRegex
            false -> dateSpendVerbRegex
            null -> dateAnyVerbRegex
        }
        val before = text.substring(maxOf(0, hit.start - 60), hit.start).lowercase(Locale.ENGLISH)
        val after = text.substring(hit.end, minOf(text.length, hit.end + 45)).lowercase(Locale.ENGLISH)
        var score = 0
        if (preferred.containsMatchIn(before.takeLast(55))) score += 5
        else if (preferred.containsMatchIn(after.take(40))) score += 3
        if (dateAnyVerbRegex.containsMatchIn(before.takeLast(55))) score += 1
        return score
    }

    private fun pickDateHit(hits: List<DateHit>, text: String, preferIncome: Boolean?): LocalDate? {
        if (hits.isEmpty()) return null
        return hits.sortedWith(
            compareByDescending<DateHit> { scoreDateHit(it, text, preferIncome) }.thenBy { it.start },
        ).first().date
    }

    private fun extractDate(text: String, today: LocalDate, preferIncome: Boolean? = null): LocalDate? {
        val withoutRanges = dateRangeRegex.replace(text, " ")
        val candidates = ArrayList<DateHit>()
        for (match in isoDate.findAll(withoutRanges)) {
            val year = match.groupValues[1].toIntOrNull() ?: continue
            val month = match.groupValues[2].toIntOrNull() ?: continue
            val day = match.groupValues[3].toIntOrNull() ?: continue
            if (isExcludedDateContext(withoutRanges, match.range.first, match.range.last)) continue
            validDate(year, month, day)?.let {
                candidates += DateHit(match.range.first, match.range.last + 1, it)
            }
        }
        for (match in monthFirstDateWithYear.findAll(withoutRanges)) {
            val month = monthNumber(match.groupValues[1]) ?: continue
            val day = match.groupValues[2].toIntOrNull() ?: continue
            val year = normalizeYear(match.groupValues[3].toIntOrNull() ?: continue) ?: continue
            if (isExcludedDateContext(withoutRanges, match.range.first, match.range.last)) continue
            validDate(year, month, day)?.let {
                candidates += DateHit(match.range.first, match.range.last + 1, it)
            }
        }
        for (match in alphaDateWithYear.findAll(withoutRanges)) {
            val day = match.groupValues[1].toIntOrNull() ?: continue
            val month = monthNumber(match.groupValues[2]) ?: continue
            val year = normalizeYear(match.groupValues[3].toIntOrNull() ?: continue) ?: continue
            if (isExcludedDateContext(withoutRanges, match.range.first, match.range.last)) continue
            validDate(year, month, day)?.let {
                candidates += DateHit(match.range.first, match.range.last + 1, it)
            }
        }
        for (match in numericDate.findAll(withoutRanges)) {
            var day = match.groupValues[1].toIntOrNull() ?: continue
            var month = match.groupValues[2].toIntOrNull() ?: continue
            val year = normalizeYear(match.groupValues[3].toIntOrNull() ?: continue) ?: continue
            if (month > 12 && day <= 12) {
                val swap = day
                day = month
                month = swap
            }
            if (isExcludedDateContext(withoutRanges, match.range.first, match.range.last)) continue
            validDate(year, month, day)?.let {
                candidates += DateHit(match.range.first, match.range.last + 1, it)
            }
        }
        if (candidates.isEmpty()) {
            for (match in compactDate.findAll(withoutRanges)) {
                val day = match.groupValues[1].toIntOrNull() ?: continue
                val month = monthNumber(match.groupValues[2]) ?: continue
                val year = normalizeYear(match.groupValues[3].toIntOrNull() ?: continue) ?: continue
                if (isExcludedDateContext(withoutRanges, match.range.first, match.range.last)) continue
                validDate(year, month, day)?.let {
                    candidates += DateHit(match.range.first, match.range.last + 1, it)
                }
            }
        }
        if (candidates.isNotEmpty()) return pickDateHit(candidates, withoutRanges, preferIncome)

        for (match in alphaDateNoYear.findAll(withoutRanges)) {
            val day = match.groupValues[1].toIntOrNull() ?: continue
            val month = monthNumber(match.groupValues[2]) ?: continue
            if (isExcludedDateContext(withoutRanges, match.range.first, match.range.last)) continue
            nearestYearDate(month, day, today)?.let {
                candidates += DateHit(match.range.first, match.range.last + 1, it)
            }
        }
        for (match in monthFirstDateNoYear.findAll(withoutRanges)) {
            val month = monthNumber(match.groupValues[1]) ?: continue
            val day = match.groupValues[2].toIntOrNull() ?: continue
            if (isExcludedDateContext(withoutRanges, match.range.first, match.range.last)) continue
            nearestYearDate(month, day, today)?.let {
                candidates += DateHit(match.range.first, match.range.last + 1, it)
            }
        }
        return pickDateHit(candidates, withoutRanges, preferIncome)
    }

    private fun isExcludedDateContext(text: String, start: Int, end: Int): Boolean {
        val before = text.substring(maxOf(0, start - 32), start)
        val after = text.substring(minOf(text.length, end + 1), minOf(text.length, end + 24))
        if (dateExcludeBefore.containsMatchIn(before)) return true
        if (dateExcludeAfter.containsMatchIn(after)) return true
        return false
    }

    private fun relativeDate(text: String, today: LocalDate): LocalDate? {
        val lower = text.lowercase(Locale.ENGLISH)
        return when {
            Regex("""\byesterday\b""").containsMatchIn(lower) -> today.minusDays(1)
            Regex("""\btomorrow\b""").containsMatchIn(lower) -> today.plusDays(1)
            else -> null
        }
    }

    private fun nearestYearDate(month: Int, day: Int, today: LocalDate): LocalDate? {
        var candidate = validDate(today.year, month, day) ?: return null
        val diff = java.time.temporal.ChronoUnit.DAYS.between(today, candidate)
        if (diff > 180L) {
            candidate = validDate(today.year - 1, month, day) ?: return null
        } else if (diff < -180L) {
            candidate = validDate(today.year + 1, month, day) ?: return null
        }
        return candidate
    }

    private fun normalizeYear(year: Int): Int? = when {
        year in 1000..9999 -> year
        year in 0..99 -> 2000 + year
        else -> null
    }

    private fun monthNumber(raw: String): Int? =
        monthNumbers[raw.lowercase(Locale.ENGLISH).take(3)]

    private fun validDate(year: Int, month: Int, day: Int): LocalDate? =
        runCatching { LocalDate.of(year, month, day) }.getOrNull()

    private fun category(
        text: String,
        fullText: String,
        direction: TextTxDirection,
        payee: String?,
        transactionType: String,
    ): String {
        categoryFromText(fullText)?.let { return it }
        val lower = text.lowercase(Locale.ENGLISH)
        if (direction == TextTxDirection.INCOME) {
            if (Regex("""\b(?:refund(?:ed)?|reversal|reversed|chargeback|credited\s+back)\b""").containsMatchIn(lower)) {
                return Categories.REFUND
            }
            if (Regex("""\bcash\s?back\b|\bearned\s+rewards?\b""").containsMatchIn(lower)) {
                return Categories.REWARDS
            }
        }
        if (direction == TextTxDirection.SPEND && Regex("""\bemi\b""").containsMatchIn(lower)) {
            return Categories.EMI
        }
        val assigned = Categories.assign(payee, transactionType, null, "transaction", body = text)
        if (direction == TextTxDirection.INCOME && assigned == Categories.CREDITS) {
            val fromText = Categories.assign(text.take(260), transactionType, null, "transaction", body = text)
            if (fromText != Categories.CREDITS) return fromText
        }
        if (direction == TextTxDirection.SPEND && assigned == Categories.UNCATEGORIZED &&
            Regex("""\b(?:withdrawn|withdrawal|atm)\b""").containsMatchIn(lower)
        ) {
            return Categories.CASH
        }
        return assigned
    }

    private fun categoryFromText(text: String): String? {
        val raw = explicitCategoryPattern.find(text)?.groupValues?.get(1)?.trim() ?: return null
        val normalized = raw.lowercase(Locale.ENGLISH)
        return Categories.all().firstOrNull { it.equals(normalized, ignoreCase = true) }
            ?: Categories.all().firstOrNull { it.startsWith(normalized, ignoreCase = true) }
            ?: Categories.all().firstOrNull { normalized.startsWith(it, ignoreCase = true) }
    }
}
