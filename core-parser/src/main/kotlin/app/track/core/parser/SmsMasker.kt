package app.track.core.parser

/**
 * Deterministic, on-device SMS anonymizer for user-consented template donation.
 *
 * Masks values while keeping the original wording and punctuation shape: amounts
 * keep their currency token and decimal presence, dates/times keep separators and
 * field shape, account masks keep their prefix style, and rail envelopes keep
 * their structure. Replacements are private-use sentinels resolved once at the
 * end, so masked digits cannot be re-matched by later rules.
 */
object SmsMasker {

    data class MaskedSms(
        val sender: String,
        val originalBody: String,
        val maskedBody: String,
        val sharePayload: String,
    )

    private const val MASKED_EMAIL = "email@masked"
    private const val MASKED_UPI = "user@upi"
    private const val MASKED_URL = "https://masked.link"

    private class Sentinels {
        private val tokenByValue = LinkedHashMap<String, String>()
        private val valueByToken = LinkedHashMap<String, String>()
        private var nextCode = 0xE100

        fun tokenFor(value: String): String {
            tokenByValue[value]?.let { return it }
            val code = nextCode++
            val token = code.toChar().toString()
            tokenByValue[value] = token
            valueByToken[token] = value
            return token
        }

        fun resolve(text: String): String {
            var out = text
            for ((token, value) in valueByToken) out = out.replace(token, value)
            return out
        }
    }

    private val upiOrEmailRegex = Regex("""\b[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\b""")
    private val urlRegex = Regex("""(?:https?://|www\.)\S+""", RegexOption.IGNORE_CASE)

    private val accountRefRegex = Regex(
        """\b((?:a/c|ac|acct|account|card)\s*(?:no\.?|number|ending(?:\s+(?:in|with))?)?\s*[:#-]?\s*)((?:[xX*•]{1,20}\d{2,})|\d{4,})\b""",
        RegexOption.IGNORE_CASE,
    )
    private val accountPartsRegex = Regex("""([xX*•]+)(\d+)\b""")
    private val standaloneMaskedPanRegex = Regex("""(?<![A-Za-z0-9])((?:[xX*•]{2,20}))(\d{3,6})\b""")
    private val endingDigitsRegex = Regex("""\b(ending\s+(?:in|with)\s+)(\d{4})\b""", RegexOption.IGNORE_CASE)
    private val debitedFromAccountRegex = Regex(
        """\b((?:debited|credited)\s+(?:from|to)\s+)(\d{4})\b""",
        RegexOption.IGNORE_CASE,
    )

    private val envelopeSuffixLookahead =
        """(?=\s*(?:\(|\b(?:on|via|using|for|ref|avl|avbl|available|bal|balance|credited|debited|sent|paid|""" +
            """received|transferred|if\s+not|not\s+you|call|contact|sms|successful|failed|dated)\b|""" +
            """\brs\b|\binr\b|[.,;\n|]|[\uE000-\uF8FF]|$))"""
    private val envelopeNamePattern = """[A-Za-z][A-Za-z0-9 &.'/_-]{0,60}?"""
    private val upiHyphenEnvelope = Regex(
        """(?i)\b(UPI)-([A-Za-z0-9]{4,})-([^-.\n][^-]*?)-(UPI)\b""",
    )
    private val neftHyphenEnvelope = Regex(
        """(?i)\b(NEFT)-([A-Za-z0-9]{4,})-($envelopeNamePattern)$envelopeSuffixLookahead""",
    )
    private val starEnvelope = Regex(
        """(?i)\b((?:[A-Z]{2,6}\*)+)([A-Za-z0-9]{4,})\*($envelopeNamePattern)$envelopeSuffixLookahead""",
    )
    private val slashUpiEnvelope = Regex(
        """(?i)\b(UPI/(?:P2A|P2M|P2P))/([A-Za-z0-9]{4,})/($envelopeNamePattern)(?:/([A-Za-z][A-Za-z &.'-]{1,30}))?$envelopeSuffixLookahead""",
    )
    private val slashImpsEnvelope = Regex(
        """(?i)\b(IMPS)/([A-Za-z0-9]{4,})/($envelopeNamePattern)$envelopeSuffixLookahead""",
    )
    private val slashNeftNameRefEnvelope = Regex(
        """(?i)\b(NEFT)/([A-Za-z][A-Za-z .&'-]{1,50}?)/((?=[A-Za-z0-9]*\d)[A-Za-z0-9]{4,})(?:/([A-Za-z0-9]{3,}))?$envelopeSuffixLookahead""",
    )
    private val railEnvelopeGeneric = Regex(
        """(?i)\b((?:INFT|INF|NEFT|IMPS|UPI|ACH|NACH|RTGS|CMS)(?:[*/_-](?:INFT|INF|NEFT|IMPS|UPI|ACH|NACH|RTGS|CMS))?)""" +
            """\s*([*/_-])\s*((?=[A-Za-z0-9]*\d)[A-Za-z0-9]{3,})\s*([*/_-])\s*([A-Za-z][A-Za-z0-9 &.'/_-]{0,60}?)(?=\s*""" +
            """(?:[*/_-]\s*(?:INFT|INF|NEFT|IMPS|UPI|ACH|NACH|RTGS|CMS)\b|""" +
            """\b(?:available|avl|avbl|bal|balance|if\s+not|not\s+you|call|contact|sms|ref|rrn|txn|dated|on|via|""" +
            """using|for|credited|debited|sent|paid|received|successful|failed)\b|[,;|()\n]|\.(?:\s|$)|""" +
            """[\uE000-\uF8FF]|$))""",
    )

    private val upiRefRegex = Regex(
        """\b(UPI\s*Ref(?:erence)?(?:\s*(?:No\.?|Number))?)([ \t]*[:#-]?[ \t]*)((?=[A-Za-z0-9-]*\d)[A-Za-z0-9-]{2,})\b""",
        RegexOption.IGNORE_CASE,
    )
    private val genericRefRegex = Regex(
        """\b((?:Ref(?:erence)?(?:\s*(?:ID|No\.?|Number))?|UTR|RRN|Txn\s*(?:ID|No\.?|Ref(?:erence)?)|Transaction\s*(?:ID|Ref(?:erence)?)|IMPS\s*Ref|UMN|Mandate\s*ID)[ \t]*[:#-]?[ \t]*)((?=[A-Za-z0-9-]*\d)[A-Za-z0-9-]{2,})\b""",
        RegexOption.IGNORE_CASE,
    )
    private val serviceIdRegex = Regex(
        """\b((?:(?:consumer|service|svc|customer|cust|policy|ticket|booking|order|folio|application|""" +
            """trip|uan|invoice|receipt|reservation|pnr)\s*(?:no\.?|number|id)?\s*[:#-]\s*|""" +
            """(?:consumer|service|svc|customer|cust|policy|ticket|booking|order|folio|application|""" +
            """trip|uan|invoice|receipt|reservation|pnr)\s+(?:no\.?|number|id)\s*[:#-]?\s*|""" +
            """(?:consumer|service|svc|customer|cust|policy|ticket|booking|order|folio|application|""" +
            """trip|uan|invoice|receipt|reservation|pnr)\s+))""" +
            """(?=[A-Za-z0-9-]*\d)[A-Za-z0-9-]{4,}\b""",
        RegexOption.IGNORE_CASE,
    )

    private val monthToken =
        """(?:Jan(?:uary)?|Feb(?:ruary)?|Mar(?:ch)?|Apr(?:il)?|May|Jun(?:e)?|Jul(?:y)?|Aug(?:ust)?|Sep(?:tember)?|Oct(?:ober)?|Nov(?:ember)?|Dec(?:ember)?|XXX)"""
    private val isoDateRegex = Regex("""(?<!\d)\d{4}-\d{2}-\d{2}(?![0-9])""")
    private val dateDayMonthYear4Regex = Regex("""(?<!\d)\d{1,2}[-/]$monthToken[-/]'?\d{4}(?![0-9])""", RegexOption.IGNORE_CASE)
    private val dateDayMonthYear2Regex = Regex("""(?<!\d)\d{1,2}[-/]$monthToken[-/]'?\d{2}(?![0-9])""", RegexOption.IGNORE_CASE)
    private val dateSpaceYear4Regex = Regex("""(?<!\d)\d{1,2}\s+$monthToken,?\s+'?\d{4}(?![0-9])""", RegexOption.IGNORE_CASE)
    private val dateSpaceYear2Regex = Regex("""(?<!\d)\d{1,2}\s+$monthToken,?\s+'?\d{2}(?![0-9])""", RegexOption.IGNORE_CASE)
    private val monthFirstDateRegex = Regex(
        """(?:^|[^A-Za-z])$monthToken\s+\d{1,2},?\s+'?\d{4}(?![0-9])""",
        RegexOption.IGNORE_CASE,
    )
    private val dateNumericYear4Regex = Regex("""(?<!\d)\d{1,2}[-/.]\d{1,2}[-/.]\d{4}(?![0-9])""")
    private val dateNumericYear2Regex = Regex("""(?<!\d)\d{1,2}[-/.]\d{1,2}[-/.]\d{2}(?![0-9])""")
    private val shortNumericDateRegex = Regex("""(?<![\d/])\b\d{1,2}/\d{1,2}\b(?![/\d])""")
    private val compactDateRegex = Regex("""(?<!\d)\d{1,2}$monthToken\d{2,4}(?![0-9])""", RegexOption.IGNORE_CASE)
    private val timeRegex = Regex(
        """\b\d{1,2}:\d{2}(?::\d{2})?(?:\s*(?:am|pm))?\b|\b\d{1,2}\.\d{2}\s*(?:am|pm)\b""",
        RegexOption.IGNORE_CASE,
    )

    private val amountRegex = Regex(
        """(Rs[.:]?|INR[.:]?|₹|रु|रू)(\s*)([0-9][0-9,]*(?:\.[0-9]+)?)""",
        RegexOption.IGNORE_CASE,
    )
    private val bareAmountRegex = Regex(
        """\b((?:interest|amount|amt|balance|payment|recharge|paid|pay|received|credited|debited|deposited|withdrawn|transferred|due|bill|emi|installment|top-?up)\b[^0-9\n.;!?|\uE000-\uF8FF]{0,18}?)(\d{1,3}(?:,\d{2,3})+(?:\.\d{1,2})?|\d{2,7}(?:\.\d{1,2})?)\b""",
        RegexOption.IGNORE_CASE,
    )

    private val longAlphanumericIdRegex = Regex("""\b([A-Za-z]{2,})(\d{7,}[A-Za-z0-9]*)\b""")
    private val panRegex = Regex("""(?i)\b[A-Z]{5}\d{4}[A-Z]\b""")
    private val vehicleNumberRegex = Regex(
        """\b[A-Z]{2}[\s-]?\d{1,2}[A-Z]?[\s-]?[A-Z]{1,3}[\s-]?\d{4}\b""",
    )
    private val deliveredToRegex = Regex("""(?i)(\bdelivered\s+to\s+)([^\n;]{2,180})""")
    private val phoneRegex = Regex(
        """(?<!\d)(?:\+?91[-\s]?)?(?:1800[-\s]?\d{3,4}[-\s]?\d{3,4}|0?\d{10}|\d{3,5}[-\s]\d{6,8})(?!\d)""",
    )
    private val longDigitsRegex = Regex("""\b\d{6,}\b""")
    private val standaloneNumberRegex = Regex("""(?<![A-Za-z0-9])\d{3,7}(?![0-9A-Za-z])""")

    private val salutationRegex = Regex("""\b(Dear\s+)([A-Za-z][A-Za-z .]{1,30}?)(?=[,\n!])""")
    private val latinGreetingRegex = Regex(
        """(?i)(^|[\n|]|[.!?]\s+)([ \t]*(?:hey|hello|hi|dear|namaste|namaskar(?:am)?|greetings|respected|""" +
            """good\s+(?:morning|afternoon|evening))\b[ \t,:;\-]*)""",
    )
    private val devanagariGreetingRegex = Regex(
        """(^|[\n|।.!?]\s*)([ \t]*(?:प्रियं?|नमस्ते|नमस्कार|आदरणीय|स्नेही)[ \t,:;.\-]*)""",
    )
    private val creditedWordRegex = Regex("""(?i)\bcredited\b""")
    private val creditedRejectRegex = Regex(
        """(?i)\b(?:will|shall|would|can|could|may|might|been|being|has|have|had|is|are|was|were|""" +
            """not|never|amount|payment|money|funds?|value|rs|inr|rupees|account|card|wallet|total|balance)\b""",
    )
    private val devanagariRegex = Regex("""[\u0900-\u097F]""")
    private val payeeSpanAnchorRegex = Regex(
        """(?i)\b(?:at|to|from|towards|on|for|by)\b[ \t]+""",
    )
    private val payeeSpanTerminatorRegex = Regex(
        """(?i)\s+(?:(?:on|at)\s+(?=\d|(?:jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*\b|""" +
            """(?:mon|tue|wed|thu|fri|sat|sun)(?:day)?\b)|""" +
            """(?:via|using|through|thru)\b|""" +
            """(?:is|was|were|are|has\s+been|have\s+been|will\s+be|shall\s+be|would\s+be|can\s+be|may\s+be)\b|""" +
            """(?:for|towards|from|to|with|by)\b|""" +
            """(?:service\s+(?:number|no\.?)|account\s+(?:number|no\.?)|mobile\s+(?:number|no\.?)|""" +
            """linked\s+to(?:\s+mobile)?|number|linked)\b|""" +
            """(?:subscription|autopay|mandate)\b|""" +
            """(?:dated|dt\.?|ref(?:erence)?|rrn|utr|txn|transaction|upi\s+ref)\b|""" +
            """(?:credited|debited|refunded|reversed|failed|declined|successful|successfully|processed|""" +
            """received|paid|sent|deposited|withdrawn|charged)\b|""" +
            """(?:rs\.?|inr|₹|रु)\s*\d)""",
    )
    private val spanDotStopWords = setOf(
        "avbl", "avl", "avb", "bal", "balance", "available", "call", "if", "not", "upi", "ref",
        "txn", "your", "to", "for", "from", "on", "at", "is", "has", "will", "limited",
    )
    private val spanDateOrAmountRegex = Regex(
        """(?i)^(?:\d{1,4}[-/.]\d|\d{1,2}:\d{2}|\d{1,2}\s+(?:jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)|""" +
            """(?:rs\.?|inr|₹)\s*\d|\d+(?:\.\d+)?$)""",
    )
    private val planTokenRegex = Regex("""(?i)^\d+(?:gb|mb|kb|g|k|days?|hrs?|mins?)$""")
    private val spanTokenRegex = Regex("""[A-Za-z0-9\u0900-\u097F]+""")
    private val accountLikeSpanRegex = Regex(
        """(?i)\b(?:a/c|ac|acct|acc|account|card)\s*(?:no\.?|number|ending(?:\s+(?:in|with))?)?\s*[:#-]?\s*(?:[xX*•]+\d+|\d{2,})""",
    )
    private val spanAllowedCharsRegex = Regex("""^[A-Za-z0-9\u0900-\u097F\s&.,'*/+#-]+$""")
    private val leadingNameTitleRegex = Regex(
        """(?i)^(?:(?:mrs|mr|ms|miss|dr|shri|shree|smt|sri|kumari|prof|adv|m/s)(?:\s+|\.\s*))+""",
    )
    private val spanOrdinaryWords = setOf(
        "india", "indian", "charges", "charge", "levied", "levy", "delayed", "penalty", "fee", "fees",
        "tax", "taxes", "interest", "gst", "validity", "valid", "benefits", "benefit", "calls", "voice",
        "sms", "data", "internet", "broadband", "prepaid", "postpaid", "subscription", "autopay", "mandate",
        "statement", "summary", "notification", "notifications", "update", "updates", "reward", "rewards",
        "cashback", "points", "loan", "limit", "available", "minimum", "due", "overdue", "emi", "sip",
        "investment", "investments", "mutual", "insurance", "premium", "linked", "mobile", "number",
        "account", "accounts", "wallet", "upi", "vpa", "bank", "banking", "branch", "atm", "cheque",
        "cheques", "successfully", "success", "failed", "pending", "processing", "cash", "withdrawal",
        "wdl", "nfs", "imps", "neft", "rtgs", "txn", "transaction", "transactions", "info", "alert",
        "service", "services", "bill", "bills", "billpay", "quota", "speed", "mrp", "savings", "saving",
        "emergency", "annual", "maintenance", "deposit", "deposited", "withdrawn", "cleared", "realised",
        "realized", "realisation", "realization", "phone", "connected", "active", "activated", "activation",
        "expired", "expiry", "renewal", "renewed", "completed", "complete", "unlimited", "daily",
        "weekly", "monthly", "total", "bonus", "extra", "free", "offer", "offers", "plan", "plans",
        "pack", "packs", "tariff", "quota", "recharge", "recharged", "recharging", "used", "spent",
        "paid", "payment", "payments", "received", "sent", "transferred", "debited", "credited",
        "refund", "refunded", "reversed", "balance", "bank", "card", "cards", "credit", "debit", "rupay",
        "xxx", "insufficient", "quarterly", "outstanding", "applicable", "website", "regarding",
        "executed", "login", "anyone", "care", "repayment", "debiting", "crediting", "waiver",
        "surcharge", "statement", "notification", "summary", "benefits", "benefit",
        "queries", "query", "queries", "inquiry", "inquiries", "enquiry", "enquiries",
        "assistance", "clarification", "feedback", "guidance", "information",
    )
    private val footerContactPhrases = Regex(
        """(?i)\b(?:to\s+(?:talk|contact|unsubscribe|reach|write|email|mail|call|sms|chat|help|know|report|share|join|visit|learn)\b|""" +
            """drop\s+(?:us\s+)?an?\s+email\s+to\b|contact\s+us\b|talk\s+to\s+us\b|unsubscribe\b)""",
    )
    private val payeeSlotRegex = Regex(
        """\b((?:(?:paid\s+to|sent\s+to|transferred\s+to|transfer\s+to|trf\s+to|credited\s+by|received\s+from|from|to|towards|by|at)\s+|(?:merchant|payee|info|towards|to|from)\s*:\s*))([A-Za-z][A-Za-z0-9 &.'/-]{1,42}?)(?=\s*(?:\(|/|\b(?:on|via|using|for|ref|upi|avl|bal|to|from|by|at|in|of|and|or|with|will|as|through|thru|through)\b|\bnot\s+you\b|\bif\s+not\b|\brs\b|\binr\b|[.,;\n]|[\uE000-\uF8FF]|$))""",
        RegexOption.IGNORE_CASE,
    )

    private val merchantTokens = setOf(
        "TRADERS", "STORES", "STORE", "PVT", "LTD", "LLP", "MART", "PHARMA", "FOODS",
        "CAFE", "SHOP", "SERVICES", "ENTERPRISES", "SOLUTIONS", "MOTORS", "TRAVELS",
        "ELECTRONICS", "SUPERMARKET", "TECH", "DIGITAL", "SYSTEMS", "VENTURES",
        "HOSPITAL", "CLINIC", "BAKERY", "RESTAURANT", "HOTEL", "MALL", "AGENCIES",
        "SWIGGY", "ZOMATO", "AMAZON", "FLIPKART", "UBER", "OLA", "BLINKIT", "ZEPTO",
        "AIRTEL", "JIO", "NETFLIX", "SPOTIFY", "GOOGLE", "APPLE", "CLEARTRIP",
    )

    private val templateStopwords = setOf(
        "your", "my", "the", "this", "that", "you", "us", "we", "a/c", "ac", "acct",
        "account", "card", "wallet", "bank", "upi", "imps", "neft", "rtgs", "atm",
        "pos", "autopay", "daily saver", "merchant", "customer", "cardholder",
        "beneficiary", "user", "slice", "icici", "icici bank", "sbi", "hdfc",
        "hdfc bank", "axis", "axis bank", "kotak", "torrent", "torrent power",
        "mazi tmt", "sms", "alert", "info", "bill", "service", "app", "online",
        "branch", "debit", "credit", "payment", "transfer", "repayment", "refund",
        "linked", "registered", "available", "balance", "rs", "inr", "ending",
        "cash wdl", "cash wdl rv", "nfs", "emergency fund",
        "idfc", "idfc first", "idfc first bank", "indusind", "indusind bank", "rbl", "rbl bank",
        "uco", "uco bank", "union bank", "union bank of india", "pnb", "punjab national bank",
        "yes bank", "bobcard", "manipalcigna", "msedcl", "paytm", "phonepe", "google pay",
        "gpay", "bhim", "mobikwik", "freecharge", "amazon pay", "irctc", "rwallet", "cred",
        "lic", "lic of india", "vpa", "reversal", "cashback", "realisation", "realization",
        "mobile banking", "mob bk", "mobile", "number", "banking", "clearing", "branch",
        "through", "thru", "virtual address", "virtual", "address", "bank", "wallet",
        "company", "distributor", "retailer", "beneficiary", "beneficiary's",
        "savings", "rupay", "annual maintenance charges", "annual maintenance charge",
        "annual", "maintenance", "charges", "charge", "savings account",
    )

    private val protectedPhrases = setOf(
        "emergency fund", "daily saver", "savings", "rupay credit card", "mobile",
        "annual maintenance charges", "annual maintenance charge", "savings account",
    )
    private val relationWords = setOf("s/o", "d/o", "w/o", "c/o", "so", "do", "wo", "co")
    private val protectedProductRegex = Regex("""(?i)\b(?:credit\s+card|debit\s+card|rupay)\b""")

    private val prepositionNameAnchor = Regex(
        """(?i)\b(?:to|from|by|towards|at)\s+""" +
            """(?:(?:account|accounts|acct|a/c|beneficiary|merchant|payee)\s+)?""",
    )
    private val forNameAnchor = Regex(
        """(?i)\bfor\s+(?:(?:account|accounts|acct|a/c|beneficiary|merchant|payee)\s+)?""",
    )
    private val onNameAnchor = Regex("""(?i)\bon\s+""")
    private val forNameAfter = Regex(
        """(?i)^\s+(?:has\s+been|was\s+|is\s+(?:successful|completed|refunded|paid|debited|credited|reversed)|""" +
            """service\s+number|successful|refunded|failed|pending)\b""",
    )
    private val onNameAfter = Regex(
        """(?i)^\s+(?:is\s+successful|was\s+successful|successfully|credited|debited|failed|declined|refunded|reversed)\b""",
    )
    private val subjectNameAnchor = Regex("""(^|[;:\n]|\.\s+)[ \t]*""")
    private val settlementAfterName = Regex("""(?i)^[ \t]+(?:credited|debited)\b""")
    private val bearerTokenAnchor = Regex("""[\uE000-\uF8FF]\s+""")
    private val balanceAfterDateName = Regex(
        """(?i)^(?:[ \t]*\.\s*(?:avb|avl|available|bal|balance|updated|closing|current|total|outstanding)\b|""" +
            """[ \t]+(?:credited|debited)\b)""",
    )
    private val scannerExtraStopWords = setOf(
        "avl", "avb", "avbl", "bal", "successful", "successfully", "processed", "credited",
        "debited", "spent", "paid", "received", "sent", "transferred", "refund", "refunded",
        "failed", "declined", "pending", "returned", "dispute", "service", "number", "no",
        "proposal", "bill", "bills", "billing", "mandate", "autopay", "statement", "alert",
        "info", "upi", "vpa", "imps", "neft", "rtgs", "ref", "reference", "rrn", "utr", "txn",
        "trxn", "trxns", "account", "accounts", "a/c", "ac", "acct", "acc", "card", "cards",
        "credit", "debit", "bank", "banking", "wallet", "ending", "rs", "inr", "rupees",
        "mobile", "savings", "emergency", "fund", "daily", "saver", "rupay", "annual",
        "maintenance", "charges", "charge", "recharge", "recharged", "recharging", "transaction",
        "transactions", "payment", "payments", "transfer", "order", "stop", "reply", "click",
        "visit", "download", "app", "limited", "period", "offer", "offers", "get", "worth",
        "up", "booked", "week", "flights", "promotional", "promo", "call", "sms", "date",
        "dated", "mrp", "tax", "fee", "fees", "discount", "cashback", "rewards", "points",
        "due", "amount", "total", "net", "gross", "for", "from", "to", "at", "on", "of",
        "with", "by", "and", "or", "the", "a", "an", "is", "are", "was", "were", "be", "been",
        "has", "have", "had", "will", "would", "shall", "can", "may", "could", "should",
        "your", "our", "their", "its", "his", "her", "my", "you", "we", "they", "this", "that",
        "these", "those", "it", "as", "if", "not", "no", "yes", "please", "kindly", "thank",
        "thanks", "dear", "hi", "hello", "via", "using", "through", "thru", "towards", "about",
        "after", "before", "during", "while", "until", "into", "onto", "within", "without",
        "confirm", "check", "know", "update", "view", "pay", "avoid", "apply", "activate",
        "link", "message", "email", "report", "block", "wait", "receive", "make", "keep",
        "ensure", "enjoy", "share", "give", "use", "open", "set", "change", "reset", "track",
        "verify", "register", "login", "log", "start", "schedule", "request", "raise", "file",
        "submit", "complete", "continue", "proceed", "find", "see", "read", "learn", "save",
        "add", "remove", "delete", "edit", "close", "cancel", "retry", "try", "go", "back",
        "next", "done", "ok", "here", "now", "today", "immediately", "soon", "later",
        "inform", "notify", "remind", "advise", "acknowledge", "intimate", "help", "support",
        "contact", "talk", "feedback", "details", "cons", "fy", "loan", "limit", "policy",
        "premium", "insurance", "previous", "month", "months", "payout", "payouts", "settled",
        "settlement", "recovery", "recovered", "reversal", "reversed", "refilling", "processing",
        "jan", "january", "feb", "february", "mar", "march", "apr", "april", "may", "jun", "june",
        "jul", "july", "aug", "august", "sep", "sept", "september", "oct", "october", "nov",
        "november", "dec", "december",
        "airtel", "jio", "vi", "vodafone", "idea", "bsnl", "myjio", "phonepe", "paytm", "gpay",
        "googlepay", "amazon", "flipkart", "swiggy", "zomato", "uber", "ola", "irctc", "netflix",
        "spotify", "torrent", "power", "mahindra", "tata", "amc", "emi", "nach", "neft", "rtgs",
        "paying", "recharging", "charging", "shopping", "booking", "buying", "spending",
        "receiving", "sending", "transferring", "loading", "topping", "watching", "staying",
        "visiting", "calling", "clicking", "sharing", "earning", "saving", "applying", "using",
        "making", "giving", "taking", "getting", "opening", "closing", "adding", "updating",
        "downloading", "registering", "subscribing", "ordering", "delivering", "banking",
        "linking", "verifying", "completing", "processing", "refilling", "activating",
        "renewing", "travelling", "traveling", "success", "completed", "complete", "successfully",
    )
    private val monthYearTokenRegex = Regex(
        """(?i)^(?:jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|jun(?:e)?|jul(?:y)?|""" +
            """aug(?:ust)?|sep(?:t(?:ember)?)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?)[-_]?\d{2,4}$""",
    )
    private val softNameWords = setOf("other")
    private val nameTitles = setOf(
        "mr", "mrs", "ms", "miss", "dr", "shri", "shree", "smt", "sri", "kumari", "m/s", "prof", "adv",
    )
    private val companyAbbrevs = setOf("ltd", "pvt", "co", "inc", "corp", "llp", "llc", "plc")
    private val ordinaryVerbWords = setOf(
        "got", "gets", "getting", "became", "become", "becomes", "made", "makes", "stands", "standing",
        "remaining", "remains", "left", "receives", "receiving", "debits", "debiting", "credits",
        "crediting", "refunding", "reversing", "process", "processed", "approve", "approved",
        "approval", "failure", "fails", "decline", "declined", "blocked", "hold", "held", "release",
        "released", "clear", "cleared", "settle", "settled", "settlement", "post", "posted",
        "posting", "entry", "entries", "record", "recorded", "updated", "updating", "reflect",
        "reflected", "intimated", "intimation", "notified", "notification", "communicated", "advised",
        "advisory", "alerts", "messages",
    )
    private val planWords = setOf(
        "unlimited", "validity", "valid", "data", "days", "day", "gb", "mb", "kb", "g", "k",
        "5g", "4g", "3g", "2g", "plan", "plans", "pack", "packs", "tariff", "recharge", "speed",
        "quota", "calls", "call", "voice", "sms", "mins", "min", "hrs", "hr", "unlimited",
        "daily", "weekly", "monthly", "total", "bonus", "extra", "free", "offer", "offers",
    )
    private val scannerStopWords: Set<String> by lazy {
        buildSet {
            addAll(nonNameWords)
            for (entry in templateStopwords) addAll(entry.split(' ').filter { it.isNotEmpty() })
            addAll(scannerExtraStopWords)
            addAll(ordinaryVerbWords)
            addAll(planWords)
            addAll(spanOrdinaryWords)
            removeAll(setOf("bank", "card", "cards", "credit", "debit", "other") + nameTitles)
        }
    }

    private val nonNameWords = setOf(
        "confirm", "check", "know", "update", "view", "pay", "paid", "avoid", "download",
        "visit", "click", "apply", "activate", "link", "call", "sms", "message", "email",
        "report", "block", "dispute", "wait", "receive", "make", "keep", "ensure", "enjoy",
        "share", "give", "use", "open", "set", "change", "reset", "track", "verify",
        "register", "login", "log", "start", "stop", "schedule", "request", "raise", "file",
        "submit", "complete", "continue", "proceed", "find", "see", "read", "learn", "save",
        "add", "remove", "delete", "edit", "close", "cancel", "retry", "try", "go", "back",
        "next", "done", "ok", "yes", "no", "here", "now", "today", "immediately", "soon",
        "later", "be", "is", "are", "was", "were", "been", "being", "has", "have", "had",
        "do", "does", "did", "will", "would", "can", "could", "should", "may", "might",
        "must", "of", "and", "or", "but", "if", "then", "than", "with", "without", "within",
        "into", "onto", "about", "after", "before", "during", "while", "until", "need",
        "needs", "needed", "missed", "due", "dated", "via", "using", "towards", "from",
        "by", "at", "on", "in", "to", "the", "a", "an", "your", "our", "their", "its",
        "his", "her", "my", "me", "we", "they", "he", "she", "it", "this", "that", "these",
        "those", "any", "all", "some", "more", "most", "other", "such", "only", "also",
        "please", "kindly", "thank", "thanks", "dear", "hi", "hello", "note", "as", "so",
        "if", "not", "you", "us", "available", "charged", "deducted", "debited", "credited",
        "paying", "mob", "bk", "through", "thru", "mobile", "number", "banking", "clearing",
        "branch", "virtual", "address", "company", "distributor", "retailer", "vpa",
        "reversal", "cashback", "refund", "rewards", "reward", "neft", "imps", "rtgs",
        "sir", "madam", "mam", "ma'am", "valued", "member", "cardmember", "cardholder",
        "policyholder", "accountholder", "holder", "customer", "user", "client", "patron",
        "taxpayer", "investor", "subscriber", "consumer", "resident", "citizen", "friend",
        "guest", "candidate", "applicant", "student", "parent", "guardian", "patient",
        "shareholder", "recipient", "individual", "team", "welcome", "how", "there",
        "hope", "everyone", "greetings", "respected", "hey", "ji", "shri", "shree", "smt",
        "chq", "cheque", "realisation", "realization", "tkt",
        "sri", "prof", "mr", "mrs", "ms", "miss", "dr",
        "unblock", "unlock", "deactivate", "reactivate", "disable", "enable", "avail", "redeem",
        "claim", "book", "buy", "shop", "manage", "secure", "protect", "prevent", "complain",
        "escalate", "choose", "select", "enter", "fill", "locate", "win", "top", "upgrade", "renew",
        "refill", "show", "subscribe", "unsubscribe", "install", "dial", "reply", "opt", "send",
        "recharge", "recharged", "recharging", "plan", "offer", "details", "here", "click",
        "प्रिय", "प्रियं", "नमस्ते", "नमस्कार", "आदरणीय", "स्नेही", "ग्राहक", "ग्राहकों",
        "उपभोक्ता", "सदस्य", "महोदय", "महोदया", "क्लाइंट", "उपयोगकर्ता", "नागरिक",
    )

    private val alreadyAliasedRegex = Regex("""^(?:Person|Merchant)\s+[A-Z]\.?$""")
    private val aliasPrefixRegex = Regex("""^(?:Person|Merchant)\s+[A-Z]\b""")
    private val alreadyAliasPrefixRegex = aliasPrefixRegex

    fun mask(sender: String, body: String, knownPayee: String? = null): MaskedSms {
        val cleanSender = sender.trim()
        val tokens = Sentinels()
        val aliases = AliasRegistry()
        var text = RulesEngine.normalize(body)

        text = urlRegex.replace(text) { match ->
            if (match.value.equals(MASKED_URL, ignoreCase = true)) match.value else tokens.tokenFor(MASKED_URL)
        }
        text = upiOrEmailRegex.replace(text) { match ->
            when (match.value.lowercase()) {
                MASKED_EMAIL, MASKED_UPI -> match.value
                else -> {
                    val domain = match.value.substringAfter('@', "")
                    tokens.tokenFor(if ('.' in domain) MASKED_EMAIL else MASKED_UPI)
                }
            }
        }

        text = maskEnvelopes(text, tokens, aliases)
        text = maskPayeeSpans(text, tokens, aliases)

        text = accountRefRegex.replace(text) { match ->
            val masked = maskAccount(match.groupValues[2])
            tokens.tokenFor(match.groupValues[1] + masked)
        }
        text = accountPartsRegex.replace(text) { match ->
            tokens.tokenFor(maskAccount(match.value))
        }
        text = standaloneMaskedPanRegex.replace(text) { match ->
            tokens.tokenFor(maskAccount(match.value))
        }
        text = endingDigitsRegex.replace(text) { match ->
            tokens.tokenFor(match.groupValues[1] + "0".repeat(match.groupValues[2].length))
        }
        text = debitedFromAccountRegex.replace(text) { match ->
            tokens.tokenFor(match.groupValues[1] + "0".repeat(match.groupValues[2].length))
        }

        text = upiRefRegex.replace(text) { match ->
            tokens.tokenFor(match.groupValues[1] + match.groupValues[2] + maskRefValue(match.groupValues[3]))
        }
        text = genericRefRegex.replace(text) { match ->
            tokens.tokenFor(match.groupValues[1] + maskRefValue(match.groupValues[2]))
        }
        text = serviceIdRegex.replace(text) { match ->
            tokens.tokenFor(match.groupValues[1] + "000000")
        }
        text = longAlphanumericIdRegex.replace(text) { match ->
            tokens.tokenFor(match.groupValues[1] + "0".repeat(match.groupValues[2].length.coerceAtMost(18)))
        }
        text = panRegex.replace(text) { match ->
            tokens.tokenFor(maskLettersAndDigits(match.value))
        }
        text = vehicleNumberRegex.replace(text) { match ->
            tokens.tokenFor(maskLettersAndDigits(match.value))
        }

        text = maskDatesAndTimes(text, tokens)
        text = amountRegex.replace(text) { match ->
            val hasDecimals = match.groupValues[3].contains('.')
            val number = "1234" + if (hasDecimals) ".00" else ""
            tokens.tokenFor(match.groupValues[1] + match.groupValues[2] + number)
        }
        text = bareAmountRegex.replace(text) { match ->
            val hasDecimals = match.groupValues[2].contains('.')
            val number = "1234" + if (hasDecimals) ".00" else ""
            match.groupValues[1] + tokens.tokenFor(number)
        }

        text = phoneRegex.replace(text) { tokens.tokenFor("0000000000") }
        text = longDigitsRegex.replace(text) { match ->
            tokens.tokenFor("0".repeat(match.value.length.coerceAtMost(12)))
        }
        text = standaloneNumberRegex.replace(text) { match ->
            tokens.tokenFor("0".repeat(match.value.length))
        }
        text = maskDeliveredAddresses(text, tokens)

        val greetingNames = ArrayList<String>()
        text = maskGreetingNames(text, tokens, aliases, greetingNames)
        text = maskStructuralNames(text, tokens, aliases)
        knownPayee?.trim()?.takeIf { it.isNotEmpty() && !alreadyAliasedRegex.matches(it) }?.let { payee ->
            text = maskKnownPayee(text, payee, tokens, aliases)
        }
        text = propagateGreetingNames(text, greetingNames, tokens, aliases)

        text = salutationRegex.replace(text) { match ->
            val prefix = match.groupValues[1]
            val candidate = match.groupValues[2].trim()
            if (!isMaskableName(candidate)) {
                match.value
            } else {
                val canonical = canonicalName(candidate)
                prefix + tokens.tokenFor(aliases.aliasFor(canonical, isMerchant = false))
            }
        }

        text = payeeSlotRegex.replace(text) { match ->
            val prefix = match.groupValues[1]
            val candidate = match.groupValues[2].trim()
            if (!isMaskableName(candidate) || isFooterContactMatch(text, match.range.first)) {
                match.value
            } else {
                val canonical = canonicalName(candidate)
                val alias = aliases.aliasFor(canonical, isMerchant = looksLikeMerchant(canonical))
                prefix + tokens.tokenFor(alias)
            }
        }

        text = tokens.resolve(text)

        val sharePayload = if (cleanSender.isNotEmpty()) {
            "[$cleanSender] $text"
        } else {
            text
        }
        return MaskedSms(
            sender = cleanSender,
            originalBody = body,
            maskedBody = text,
            sharePayload = sharePayload,
        )
    }

    private fun canonicalName(raw: String): String {
        val trimmed = raw.trim().trimEnd(',', ';', ':', '.').trim()
        val stripped = leadingNameTitleRegex.replace(trimmed, "").trim()
        return if (stripped.isEmpty()) trimmed else stripped
    }

    private fun findPayeeSpanEnd(text: String, start: Int): Int {
        var i = start
        while (i < text.length) {
            val ch = text[i]
            if (ch == '\n' || ch == ';' || ch == '|' || ch == '!' || ch == '?' ||
                ch == '(' || ch == ')' || ch == ':' || ch == ',' || ch in '\uE000'..'\uF8FF'
            ) {
                return i
            }
            if (ch == '.') {
                val next = text.getOrNull(i + 1)
                if (next != null && next.isLetter()) {
                    var j = i + 1
                    while (j < text.length && text[j].isLetter()) j++
                    val dotWord = text.substring(i + 1, j).lowercase()
                    if (dotWord in spanDotStopWords) return i
                    i++
                    continue
                }
                if (next != null && (next.isDigit() || next == '_')) {
                    i++
                    continue
                }
                val prev = precedingSpanWord(text, i).lowercase()
                if (prev.length == 1 && prev[0].isLetter()) {
                    i++
                    continue
                }
                if (prev in nameTitles || prev == "pvt") {
                    i++
                    continue
                }
                return i
            }
            if (ch.isWhitespace() && payeeSpanTerminatorRegex.matchAt(text, i) != null) {
                return i
            }
            i++
        }
        return text.length
    }

    private fun precedingSpanWord(text: String, endExclusive: Int): String {
        var i = endExclusive - 1
        while (i >= 0 && (text[i].isLetter() || text[i] == '/' || text[i] == '&')) i--
        return text.substring(i + 1, endExclusive)
    }

    private fun maskPayeeSpans(text: String, tokens: Sentinels, aliases: AliasRegistry): String {
        val matches = payeeSpanAnchorRegex.findAll(text).toList()
        if (matches.isEmpty()) return text
        val sb = StringBuilder()
        var cursor = 0
        var changed = false
        for (match in matches) {
            if (match.range.first < cursor) continue
            val phraseStart = match.range.last + 1
            if (phraseStart >= text.length) continue
            if (text[phraseStart] in '\uE000'..'\uF8FF') continue
            val spanEnd = findPayeeSpanEnd(text, phraseStart)
            if (spanEnd <= phraseStart) continue
            val rawCandidate = text.substring(phraseStart, spanEnd)
            var candidateEnd = rawCandidate.length
            while (candidateEnd > 0 && (rawCandidate[candidateEnd - 1].isWhitespace() ||
                    rawCandidate[candidateEnd - 1] in ",;:.")
            ) {
                candidateEnd--
            }
            if (candidateEnd <= 0) continue
            val candidate = rawCandidate.substring(0, candidateEnd)
            val existingAlias = aliasPrefixRegex.find(candidate.trim())?.value
            if (existingAlias != null) {
                if (existingAlias.length >= candidate.trim().length) continue
                if (!isAliasContinuationPayee(candidate.trim(), existingAlias)) continue
                if (!changed) {
                    sb.setLength(0)
                    changed = true
                }
                sb.append(text, cursor, phraseStart)
                sb.append(tokens.tokenFor(existingAlias))
                cursor = phraseStart + candidateEnd
                continue
            }
            if (!isPayeeSpanCandidate(candidate)) continue
            if (!changed) {
                sb.setLength(0)
                changed = true
            }
            sb.append(text, cursor, phraseStart)
            val canonical = canonicalName(candidate)
            val alias = aliases.aliasFor(canonical, isMerchant = looksLikeMerchant(canonical))
            sb.append(tokens.tokenFor(alias))
            cursor = phraseStart + candidateEnd
        }
        if (!changed) return text
        sb.append(text, cursor, text.length)
        return sb.toString()
    }

    private val accountWordSpanRegex = Regex(
        """(?i)(?:^|\s)(?:a/c|ac|acct|acc|account|accounts|card|cards|beneficiary)\b""",
    )
    private val accountTokenSpanRegex = Regex("""(?i)(?:^|\s)[x*•]{2,}\d+|\b[A-Za-z]\d{4,}\b""")

    private fun isAliasContinuationPayee(trimmed: String, alias: String): Boolean {
        if (!spanAllowedCharsRegex.matches(trimmed)) return false
        if (accountLikeSpanRegex.containsMatchIn(trimmed)) return false
        if (accountTokenSpanRegex.containsMatchIn(trimmed)) return false
        if (accountWordSpanRegex.containsMatchIn(trimmed)) return false
        val remainder = trimmed.substring(alias.length).trim()
        if (remainder.isEmpty()) return false
        val words = spanTokenRegex.findAll(remainder).map { it.value }.toList()
        for (word in words) {
            if (word.all(Char::isDigit)) continue
            val wl = word.lowercase()
            if (planTokenRegex.matches(word)) continue
            if (wl in spanCheckStopWords || wl in nonNameWords) continue
            return true
        }
        return false
    }

    private fun isPayeeSpanCandidate(raw: String): Boolean {
        val trimmed = raw.trim().trimEnd(',', ';', ':', '.').trim()
        if (trimmed.length < 2 || trimmed.length > 90) return false
        if (alreadyAliasPrefixRegex.containsMatchIn(trimmed)) return false
        if (!spanAllowedCharsRegex.matches(trimmed)) return false
        val lowerTrimmed = trimmed.lowercase()
        if (lowerTrimmed in protectedPhrases) return false
        val canonical = canonicalName(trimmed)
        val lower = canonical.lowercase()
        if (lower.isEmpty() || lower in protectedPhrases || lower in nameTitles) return false
        if (protectedProductRegex.containsMatchIn(lowerTrimmed)) return false
        if (accountLikeSpanRegex.containsMatchIn(trimmed)) return false
        if (accountTokenSpanRegex.containsMatchIn(trimmed)) return false
        if (accountWordSpanRegex.containsMatchIn(trimmed)) return false
        if (spanDateOrAmountRegex.containsMatchIn(trimmed)) return false
        val words = spanTokenRegex.findAll(canonical).map { it.value }.toList()
        if (words.isEmpty()) return false
        val lowerWords = words.map { it.lowercase() }
        if (words.first().first().isDigit()) return false
        val firstClean = lowerWords.first().trimEnd('.')
        if (firstClean in spanCheckStopWords || firstClean in nonNameWords) return false
        if (lowerWords.any { it == "bank" } &&
            (lowerWords.any { it == "branch" || it == "branches" || it == "atm" } || lowerWords.last() == "bank")
        ) {
            return false
        }
        var strong = false
        var singleLetters = 0
        for (word in words) {
            val wl = word.lowercase()
            if (planTokenRegex.matches(word) || word.first().isDigit() || word.any { it.isDigit() }) continue
            val letters = word.count { it.isLetter() }
            if (letters == 0) continue
            if (letters == 1) {
                if (word.length == 1) singleLetters++
                continue
            }
            if (wl in spanCheckStopWords || wl.trimEnd('.') in spanCheckStopWords) continue
            strong = true
        }
        if (!strong && singleLetters < 2) return false
        return true
    }

    private val nameTitleTokens: Set<String> by lazy {
        nameTitles.map { it.trimEnd('.').lowercase() }.toSet()
    }
    private val spanCheckStopWords: Set<String> by lazy {
        scannerStopWords + spanOrdinaryWords + nameTitleTokens +
            setOf("bank", "banks", "card", "cards", "credit", "debit", "rupay", "other")
    }

    private fun maskEnvelopes(text: String, tokens: Sentinels, aliases: AliasRegistry): String {
        var out = text
        out = upiHyphenEnvelope.replace(out) { match ->
            val name = maskName(match.groupValues[3].trim(), aliases)
            tokens.tokenFor(
                match.groupValues[1] + "-" + maskRefValue(match.groupValues[2]) + "-" + name + "-" + match.groupValues[4],
            )
        }
        out = neftHyphenEnvelope.replace(out) { match ->
            val name = maskName(match.groupValues[3].trim(), aliases)
            tokens.tokenFor(match.groupValues[1] + "-" + maskRefValue(match.groupValues[2]) + "-" + name)
        }
        out = starEnvelope.replace(out) { match ->
            val name = maskName(match.groupValues[3].trim(), aliases)
            tokens.tokenFor(match.groupValues[1] + maskRefValue(match.groupValues[2]) + "*" + name)
        }
        out = slashUpiEnvelope.replace(out) { match ->
            val name = maskName(match.groupValues[3].trim(), aliases)
            val bank = match.groupValues[4]
            val suffix = if (bank.isNotEmpty()) "/$bank" else ""
            tokens.tokenFor(match.groupValues[1] + "/" + maskRefValue(match.groupValues[2]) + "/" + name + suffix)
        }
        out = slashImpsEnvelope.replace(out) { match ->
            val name = maskName(match.groupValues[3].trim(), aliases)
            tokens.tokenFor(match.groupValues[1] + "/" + maskRefValue(match.groupValues[2]) + "/" + name)
        }
        out = slashNeftNameRefEnvelope.replace(out) { match ->
            val name = maskName(match.groupValues[2].trim(), aliases)
            val ref = maskRailRef(match.groupValues[3])
            val suffix = match.groupValues[4].let { if (it.isEmpty()) "" else "/$it" }
            tokens.tokenFor(match.groupValues[1] + "/" + name + "/" + ref + suffix)
        }
        out = railEnvelopeGeneric.replace(out) { match ->
            val base = match.range.first
            val built = StringBuilder(match.value)
            val ref = match.groups[3]!!
            val name = match.groups[5]!!
            built.replace(name.range.first - base, name.range.last + 1 - base, maskName(name.value.trim(), aliases))
            built.replace(ref.range.first - base, ref.range.last + 1 - base, maskRailRef(ref.value))
            tokens.tokenFor(built.toString())
        }
        return out
    }

    private fun maskRailRef(value: String): String {
        val letters = value.takeWhile { it.isLetter() }
        if (letters.length >= 2 && value.any { it.isDigit() }) {
            return letters + value.drop(letters.length).map { if (it.isLetterOrDigit()) '0' else it }.joinToString("")
        }
        return maskRefValue(value)
    }

    private fun maskName(raw: String, aliases: AliasRegistry): String {
        val clean = raw.trim()
        if (clean.isEmpty() || clean.none { it.isLetter() || it.isDigit() }) return raw
        if (alreadyAliasPrefixRegex.containsMatchIn(clean)) return raw
        return aliases.aliasFor(clean, isMerchant = looksLikeMerchant(clean))
    }

    private data class ScannedName(val text: String, val end: Int)

    private fun isCombiningMark(ch: Char): Boolean {
        val type = Character.getType(ch)
        return type == Character.NON_SPACING_MARK.toInt() ||
            type == Character.COMBINING_SPACING_MARK.toInt() ||
            type == Character.ENCLOSING_MARK.toInt()
    }

    private fun isNameLetterChar(ch: Char): Boolean = ch.isLetter() || isCombiningMark(ch)

    private fun isLatinLetterChar(ch: Char): Boolean = ch in 'A'..'Z' || ch in 'a'..'z'

    private fun maskLettersAndDigits(value: String): String {
        val out = StringBuilder(value.length)
        for (ch in value) {
            when {
                isNameLetterChar(ch) -> out.append('X')
                ch.isDigit() -> out.append('0')
                else -> out.append(ch)
            }
        }
        return out.toString()
    }

    private fun maskDeliveredAddresses(text: String, tokens: Sentinels): String =
        deliveredToRegex.replace(text) { match ->
            val prefix = match.groupValues[1]
            val address = match.groupValues[2]
            val trimmed = address.trim()
            if (trimmed.isEmpty() ||
                Regex("""(?i)^(?:your|you|the\s+(?:address|door|home|location)|home|doorstep|nearby)\b""")
                    .containsMatchIn(trimmed)
            ) {
                match.value
            } else {
                val leading = address.takeWhile { it.isWhitespace() }
                val trailing = address.takeLastWhile { it.isWhitespace() }
                val core = address.trim()
                prefix + leading + maskLettersAndDigits(core) + trailing
            }
        }

    private fun maskGreetingNames(
        text: String,
        tokens: Sentinels,
        aliases: AliasRegistry,
        names: MutableList<String>,
    ): String {
        var out = maskGreetingPattern(text, latinGreetingRegex, tokens, aliases, names)
        out = maskGreetingPattern(out, devanagariGreetingRegex, tokens, aliases, names)
        if (devanagariRegex.containsMatchIn(out)) {
            out = maskLatinRunsInDevanagari(out, tokens, aliases)
        }
        return out
    }

    private fun maskGreetingPattern(
        text: String,
        pattern: Regex,
        tokens: Sentinels,
        aliases: AliasRegistry,
        names: MutableList<String>,
    ): String {
        val matches = pattern.findAll(text).toList()
        if (matches.isEmpty()) return text
        val sb = StringBuilder()
        var cursor = 0
        var changed = false
        for (match in matches) {
            if (match.range.first < cursor) continue
            val phraseStart = match.range.last + 1
            if (phraseStart >= text.length) continue
            if (alreadyAliasPrefixRegex.containsMatchIn(
                    text.substring(phraseStart, minOf(text.length, phraseStart + 50)),
                )
            ) {
                continue
            }
            val scanned = scanNamePhrase(text, phraseStart) ?: continue
            if (!isMaskableName(scanned.text)) continue
            val greetingPart = match.groupValues[2]
            if (',' in greetingPart) {
                val suffix = text.substring(scanned.end).trimStart()
                if (suffix.isNotEmpty() && suffix.first() !in charArrayOf(',', '!', '.', ';', '\n')) continue
            }
            if (!changed) {
                sb.setLength(0)
                changed = true
            }
            sb.append(text, cursor, phraseStart)
            val rawName = canonicalName(scanned.text)
            sb.append(tokens.tokenFor(aliases.aliasFor(rawName, isMerchant = false)))
            if (rawName !in names) names += rawName
            cursor = scanned.end
        }
        if (!changed) return text
        sb.append(text, cursor, text.length)
        return sb.toString()
    }

    private fun maskLatinRunsInDevanagari(text: String, tokens: Sentinels, aliases: AliasRegistry): String {
        data class Repl(val start: Int, val end: Int, val name: String)
        val replacements = ArrayList<Repl>()
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            val prev = if (i > 0) text[i - 1] else null
            if (isLatinLetterChar(ch) && (prev == null || !isLatinLetterChar(prev))) {
                if (!alreadyAliasPrefixRegex.containsMatchIn(text.substring(i, minOf(text.length, i + 40)))) {
                    val scanned = scanNamePhrase(text, i)
                    if (scanned != null && isMaskableName(scanned.text)) {
                        val wordCount = scanned.text.trim().split(Regex("\\s+")).count { it.isNotEmpty() }
                        val before = text.substring(0, i).trimEnd()
                        val afterBoundary = (i == 0 || before.isEmpty() ||
                            before.last() in charArrayOf('।', '|', '.', '!', '?', '\n', ':')) &&
                            scanned.text.firstOrNull()?.isUpperCase() == true
                        if (wordCount >= 2 || afterBoundary) {
                            replacements += Repl(i, scanned.end, canonicalName(scanned.text))
                            i = scanned.end
                            continue
                        }
                    }
                }
            }
            i++
        }
        if (replacements.isEmpty()) return text
        val sb = StringBuilder()
        var cursor = 0
        for (r in replacements) {
            if (r.start < cursor) continue
            sb.append(text, cursor, r.start)
            sb.append(tokens.tokenFor(aliases.aliasFor(r.name, isMerchant = false)))
            cursor = r.end
        }
        sb.append(text, cursor, text.length)
        return sb.toString()
    }

    private fun replaceUnicodePhrase(text: String, phrase: String, replacement: String): String {
        val words = phrase.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return text
        val pattern = Regex(
            """(?i)(?<![\p{L}\p{M}\p{N}])""" + words.joinToString("\\s+") { Regex.escape(it) } +
                """(?![\p{L}\p{M}\p{N}])""",
        )
        return pattern.replace(text) { replacement }
    }

    private fun replaceUnicodeWord(text: String, word: String, replacement: String): String {
        val pattern = Regex("""(?i)(?<![\p{L}\p{M}\p{N}])${Regex.escape(word)}(?![\p{L}\p{M}\p{N}])""")
        return pattern.replace(text) { replacement }
    }

    private fun propagateGreetingNames(
        text: String,
        names: List<String>,
        tokens: Sentinels,
        aliases: AliasRegistry,
    ): String {
        if (names.isEmpty()) return text
        var out = text
        for (raw in names) {
            val alias = aliases.aliasFor(raw, isMerchant = false)
            val token = tokens.tokenFor(alias)
            out = replaceUnicodePhrase(out, raw, token)
            val words = raw.trim().split(Regex("\\s+"))
                .map { it.trim('.', ',', ';', ':') }
                .filter { word -> word.count { isNameLetterChar(it) } >= 2 }
            for (word in words) {
                out = replaceUnicodeWord(out, word, token)
            }
        }
        return out
    }

    private fun maskCreditedSubjects(text: String, tokens: Sentinels, aliases: AliasRegistry): String {
        val matches = creditedWordRegex.findAll(text).toList()
        if (matches.isEmpty()) return text
        val sb = StringBuilder()
        var cursor = 0
        var changed = false
        for (match in matches) {
            val creditedStart = match.range.first
            var boundary = -1
            var probe = creditedStart - 1
            val minProbe = maxOf(0, creditedStart - 90)
            while (probe >= minProbe) {
                val ch = text[probe]
                if (ch == ';' || ch == '\n' || ch == '|' || ch in '\uE000'..'\uF8FF') {
                    boundary = probe
                    break
                }
                probe--
            }
            if (boundary < 0 && minProbe > 0) continue
            var start = boundary + 1
            while (start < creditedStart && (text[start].isWhitespace() || text[start] in ",:")) start++
            var end = creditedStart
            while (end > start && (text[end - 1].isWhitespace() || text[end - 1] in ",:")) end--
            if (start >= end || start < cursor) continue
            val candidate = trimCandidatePunctuation(text.substring(start, end))
            if (candidate.length > 60 || candidate.length < 2) continue
            if (candidate.any { ch ->
                    !(isNameLetterChar(ch) || ch.isDigit() || ch.isWhitespace() ||
                        ch in charArrayOf('.', ',', '\'', '*', '/', '&', '-'))
                }
            ) {
                continue
            }
            if (candidate.lowercase() in setOf(
                    "amount", "payment", "the amount", "your payment", "your amount", "it", "this",
                    "balance", "total", "money", "funds", "sum", "value", "account", "card", "wallet",
                )
            ) {
                continue
            }
            if (!isCreditedSubjectCandidate(candidate)) continue
            val canonical = canonicalName(candidate)
            if (!changed) {
                sb.setLength(0)
                changed = true
            }
            sb.append(text, cursor, start)
            sb.append(tokens.tokenFor(aliases.aliasFor(canonical, isMerchant = looksLikeMerchant(canonical))))
            cursor = end
        }
        if (!changed) return text
        sb.append(text, cursor, text.length)
        return sb.toString()
    }

    private fun isCreditedSubjectCandidate(raw: String): Boolean {
        val trimmed = raw.trim().trimEnd(',', ';', ':', '.').trim()
        if (trimmed.length < 2 || trimmed.length > 70) return false
        if (alreadyAliasPrefixRegex.containsMatchIn(trimmed)) return false
        if (!spanAllowedCharsRegex.matches(trimmed)) return false
        if (creditedRejectRegex.containsMatchIn(trimmed)) return false
        val canonical = canonicalName(trimmed)
        val lower = canonical.lowercase()
        if (lower.isEmpty() || lower in protectedPhrases || lower in creditedOrdinaryPhrases) return false
        if (lower in nameTitleTokens) return false
        if (protectedProductRegex.containsMatchIn(lower)) return false
        val words = spanTokenRegex.findAll(canonical).map { it.value }.toList()
        if (words.isEmpty()) return false
        if (words.first().first().isDigit()) return false
        val first = words.first().lowercase().trimEnd('.')
        if (first in spanCheckStopWords || first in nonNameWords) return false
        var strong = false
        var singleLetters = 0
        for (word in words) {
            if (word.all(Char::isDigit)) continue
            if (word.any { it.isDigit() }) {
                strong = true
                continue
            }
            val letters = word.count { it.isLetter() }
            if (letters == 1) {
                if (word.length == 1) singleLetters++
                continue
            }
            strong = true
        }
        return strong || singleLetters >= 2
    }

    private val creditedOrdinaryPhrases = setOf(
        "amount", "payment", "the amount", "your payment", "your amount", "it", "this", "balance",
        "total", "money", "funds", "sum", "value", "account", "card", "wallet", "interest", "reward",
        "rewards", "cashback", "bonus", "limit", "refund", "reversal", "salary", "income", "credit",
        "debit", "deposit", "cheque", "dividend", "settlement", "payout", "reimbursement", "subsidy",
        "benefit", "benefits", "profit", "maturity", "premium", "loan", "emi",
    )

    private fun scanNamePhrase(text: String, start: Int): ScannedName? {
        var i = start
        while (i < text.length && text[i].isWhitespace()) i++
        if (i >= text.length) return null
        val phraseStart = i
        val tokens = ArrayList<String>()
        val tokenEnds = ArrayList<Int>()
        while (i < text.length && tokens.size < 10) {
            if (!isNameLetterChar(text[i])) break
            val sb = StringBuilder()
            while (i < text.length) {
                val ch = text[i]
                when {
                    isNameLetterChar(ch) || ch.isDigit() || ch == '&' || ch == '\'' || ch == '*' || ch == '-' -> {
                        sb.append(ch)
                        i++
                    }
                    ch == '.' -> {
                        val next = text.getOrNull(i + 1)
                        if (next != null && (isNameLetterChar(next) || next.isDigit() || next == '.')) {
                            if (isNameLetterChar(next)) {
                                var j = i + 1
                                while (j < text.length && (isNameLetterChar(text[j]) || text[j].isDigit() || text[j] == '-')) j++
                                val nextWord = text.substring(i + 1, j).lowercase()
                                if (nextWord in scannerStopWords) break
                            }
                            sb.append(ch)
                            i++
                        } else if ((sb.length <= 3 || sb.toString().lowercase() in nameTitles) &&
                            next != null && next.isWhitespace()
                        ) {
                            var j = i + 1
                            while (j < text.length && text[j].isWhitespace()) j++
                            if (j < text.length && isNameLetterChar(text[j])) {
                                var k = j
                                while (k < text.length && (isNameLetterChar(text[k]) || text[k].isDigit() || text[k] == '-')) k++
                                val nextWord = text.substring(j, k).lowercase()
                                if (nextWord in scannerStopWords || monthYearTokenRegex.matches(nextWord)) {
                                    break
                                }
                                sb.append(ch)
                                i++
                            } else {
                                break
                            }
                        } else {
                            break
                        }
                    }
                    ch == '/' -> {
                        val current = sb.toString().lowercase()
                        val next = text.getOrNull(i + 1)
                        if (current == "m" && (next == 's' || next == 'S')) {
                            sb.append('/').append(next)
                            i += 2
                        } else if (current in setOf("s", "d", "w", "c") && next != null && (next == 'o' || next == 'O')) {
                            sb.append('/').append(next)
                            i += 2
                        } else {
                            break
                        }
                    }
                    else -> break
                }
            }
            if (sb.isEmpty()) break
            val token = sb.toString()
            val lower = token.lowercase().trimEnd('.')
            val isRelation = lower in relationWords
            val isMonthYear = monthYearTokenRegex.matches(lower)
            if (isRelation && tokens.isNotEmpty()) {
                tokens += token
                tokenEnds += i
            } else if (isRelation || lower in scannerStopWords || isMonthYear) {
                break
            } else {
                tokens += token
                tokenEnds += i
            }
            val wsStart = i
            while (i < text.length && text[i].isWhitespace()) i++
            if (i >= text.length) break
            if (!isNameLetterChar(text[i])) {
                i = wsStart
                break
            }
        }
        if (tokens.isEmpty()) return null
        val end = tokenEnds.last()
        return ScannedName(text.substring(phraseStart, end), end)
    }

    private fun maskAnchoredNames(
        text: String,
        anchor: Regex,
        tokens: Sentinels,
        aliases: AliasRegistry,
        accept: (ScannedName, String) -> Boolean = { _, _ -> true },
    ): String {
        val matches = anchor.findAll(text).toList()
        if (matches.isEmpty()) return text
        val sb = StringBuilder()
        var cursor = 0
        var changed = false
        for (match in matches) {
            if (match.range.first < cursor) continue
            val phraseStart = match.range.last + 1
            if (phraseStart >= text.length) continue
            if (alreadyAliasPrefixRegex.containsMatchIn(text.substring(phraseStart, minOf(text.length, phraseStart + 40)))) {
                continue
            }
            val scanned = scanNamePhrase(text, phraseStart) ?: continue
            if (!isMaskableName(scanned.text)) continue
            val suffix = text.substring(scanned.end)
            if (!accept(scanned, suffix)) continue
            if (!changed) {
                sb.setLength(0)
                changed = true
            }
            sb.append(text, cursor, phraseStart)
            val rawName = canonicalName(scanned.text)
            sb.append(tokens.tokenFor(aliases.aliasFor(rawName, isMerchant = looksLikeMerchant(rawName))))
            cursor = scanned.end
        }
        if (!changed) return text
        sb.append(text, cursor, text.length)
        return sb.toString()
    }

    private fun maskStructuralNames(text: String, tokens: Sentinels, aliases: AliasRegistry): String {
        var out = maskCreditedSubjects(text, tokens, aliases)
        out = maskAnchoredNames(out, prepositionNameAnchor, tokens, aliases)
        out = maskAnchoredNames(out, forNameAnchor, tokens, aliases) { _, suffix ->
            forNameAfter.containsMatchIn(suffix)
        }
        out = maskAnchoredNames(out, onNameAnchor, tokens, aliases) { _, suffix ->
            onNameAfter.containsMatchIn(suffix)
        }
        out = maskAnchoredNames(out, subjectNameAnchor, tokens, aliases) { _, suffix ->
            settlementAfterName.containsMatchIn(suffix)
        }
        out = maskAnchoredNames(out, bearerTokenAnchor, tokens, aliases) { _, suffix ->
            balanceAfterDateName.containsMatchIn(suffix)
        }
        return out
    }

    private fun maskKnownPayee(
        text: String,
        payee: String,
        tokens: Sentinels,
        aliases: AliasRegistry,
    ): String {
        val tokensInPayee = payee.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (tokensInPayee.isEmpty()) return text
        val escaped = tokensInPayee.joinToString("\\s+") { Regex.escape(it) }
        val literal = Regex("""(?i)\b$escaped\b""")
        val matches = literal.findAll(text).toList()
        if (matches.isEmpty()) return text
        val sb = StringBuilder()
        var cursor = 0
        var changed = false
        for (match in matches) {
            if (match.range.first < cursor) continue
            if (alreadyAliasPrefixRegex.containsMatchIn(text.substring(match.range.first, minOf(text.length, match.range.first + 40)))) {
                continue
            }
            val scanned = scanNamePhrase(text, match.range.first) ?: continue
            if (!isMaskableName(scanned.text)) continue
            if (!changed) {
                sb.setLength(0)
                changed = true
            }
            sb.append(text, cursor, match.range.first)
            val rawName = canonicalName(scanned.text)
            sb.append(tokens.tokenFor(aliases.aliasFor(rawName, isMerchant = looksLikeMerchant(rawName))))
            cursor = scanned.end
        }
        if (!changed) return text
        sb.append(text, cursor, text.length)
        return sb.toString()
    }

    private fun maskDatesAndTimes(text: String, tokens: Sentinels): String {
        var out = text
        out = isoDateRegex.replace(out) { tokens.tokenFor(maskDateShape(it.value)) }
        out = dateDayMonthYear4Regex.replace(out) { tokens.tokenFor(maskDateShape(it.value)) }
        out = dateDayMonthYear2Regex.replace(out) { tokens.tokenFor(maskDateShape(it.value)) }
        out = dateSpaceYear4Regex.replace(out) { tokens.tokenFor(maskDateShape(it.value)) }
        out = dateSpaceYear2Regex.replace(out) { tokens.tokenFor(maskDateShape(it.value)) }
        out = monthFirstDateRegex.replace(out) { match ->
            val value = match.value
            val prefix = if (value.isNotEmpty() && !value[0].isLetterOrDigit()) value.substring(0, 1) else ""
            val datePart = if (prefix.isEmpty()) value else value.substring(1)
            prefix + tokens.tokenFor(maskDateShape(datePart))
        }
        out = compactDateRegex.replace(out) { tokens.tokenFor(maskDateShape(it.value)) }
        out = dateNumericYear4Regex.replace(out) { tokens.tokenFor(maskDateShape(it.value)) }
        out = dateNumericYear2Regex.replace(out) { tokens.tokenFor(maskDateShape(it.value)) }
        out = shortNumericDateRegex.replace(out) { tokens.tokenFor(maskDateShape(it.value)) }
        out = timeRegex.replace(out) { tokens.tokenFor(maskTimeShape(it.value)) }
        return out
    }

    private fun maskDateShape(value: String): String {
        val out = StringBuilder()
        var index = 0
        while (index < value.length) {
            val ch = value[index]
            when {
                ch.isDigit() -> {
                    var end = index
                    while (end < value.length && value[end].isDigit()) end++
                    out.append("0".repeat(end - index))
                    index = end
                }
                ch.isLetter() -> {
                    var end = index
                    while (end < value.length && value[end].isLetter()) end++
                    out.append("X".repeat(end - index))
                    index = end
                }
                else -> {
                    out.append(ch)
                    index++
                }
            }
        }
        return out.toString()
    }

    private fun maskTimeShape(value: String): String =
        value.map { if (it.isDigit()) '0' else it }.joinToString("")

    private fun maskAccount(value: String): String {
        val match = accountPartsRegex.matchEntire(value)
        if (match != null) {
            val prefix = match.groupValues[1]
            val digits = match.groupValues[2]
            return prefix + "0".repeat(digits.length.coerceAtMost(4))
        }
        if (value.all(Char::isDigit)) {
            return "0".repeat(value.length.coerceAtMost(4))
        }
        return value
    }

    private fun maskRefValue(value: String): String =
        value.map { if (it.isLetterOrDigit()) '0' else it }.joinToString("")

    private fun trimCandidatePunctuation(raw: String): String {
        var start = 0
        var end = raw.length
        while (start < end && (raw[start].isWhitespace() || raw[start] in ",:;.")) start++
        while (end > start && (raw[end - 1].isWhitespace() || raw[end - 1] in ",:;.")) end--
        return raw.substring(start, end)
    }

    private fun isFooterContactMatch(text: String, matchStart: Int): Boolean =
        footerContactPhrases.findAll(text).any { matchStart in it.range }

    private fun isMaskableName(candidate: String): Boolean {
        val original = candidate.trim()
        if (original.length < 2) return false
        if (alreadyAliasedRegex.matches(original)) return false
        val stripped = leadingNameTitleRegex.replace(original, "").trim()
        if (stripped.isEmpty()) return false
        val trimmed = if (stripped != original) stripped else original
        if (trimmed.lowercase().trimEnd('.', ' ') in nameTitleTokens) return false
        val lower = trimmed.lowercase()
        if (lower in templateStopwords) return false
        if (lower in protectedPhrases) return false
        if (protectedProductRegex.containsMatchIn(lower)) return false
        if (lower.startsWith("your ") || lower.startsWith("my ") || lower.startsWith("a/c ") ||
            lower.startsWith("account ") || lower.startsWith("card ") || lower.startsWith("beneficiary") ||
            lower.endsWith(" bank")
        ) {
            return false
        }
        val rawWords = lower.split(Regex("\\s+")).filter { it.isNotEmpty() }
        val isRelationAt: (Int) -> Boolean = { index ->
            index > 0 && index < rawWords.lastIndex && rawWords[index].trimEnd('.') in relationWords
        }
        val words = rawWords.filterIndexed { index, _ -> !isRelationAt(index) }
        if (words.isEmpty()) return false
        val hardNonNameWords = (nonNameWords + ordinaryVerbWords) - softNameWords - nameTitleTokens
        val letterCounts = words.map { word -> word.count { isNameLetterChar(it) } }
        val hasLongWord = letterCounts.any { it >= 2 }
        if (!hasLongWord) {
            val originalWords = trimmed.split(Regex("\\s+")).filter { it.isNotEmpty() }
            return originalWords.size >= 2 && originalWords.all { word ->
                val letters = word.filter { it.isLetter() }
                letters.length == 1 && letters[0].isUpperCase()
            }
        }
        val checkWords = if (hasLongWord) {
            words.filter { word -> word.count { isNameLetterChar(it) } >= 2 }
        } else {
            words
        }
        if (checkWords.all { it in templateStopwords || it in hardNonNameWords || it.all(Char::isDigit) }) return false
        val parts = checkWords.joinToString(" ").lowercase()
            .split(Regex("[^a-z0-9\\u0900-\\u097F]+")).filter { it.isNotEmpty() }
        if (parts.isNotEmpty() && parts.all { it in templateStopwords || it in hardNonNameWords || it.all(Char::isDigit) }) {
            return false
        }
        if (parts.any { it.length > 1 && it in scannerStopWords && it !in softNameWords }) return false
        if (checkWords.first() in templateStopwords || checkWords.first() in hardNonNameWords) return false
        if (checkWords.any { it in hardNonNameWords }) return false
        return trimmed.any { isNameLetterChar(it) }
    }

    private fun looksLikeMerchant(name: String): Boolean {
        val tokens = name.uppercase().split(Regex("""[\s&.,/-]+""")).filter { it.isNotEmpty() }
        if (tokens.any { it in merchantTokens }) return true
        return tokens.size >= 2 && name == name.uppercase() && tokens.any { it.endsWith("S") && it.length >= 5 }
    }

    private class AliasRegistry {
        private val assigned = linkedMapOf<String, String>()
        private var personIndex = 0
        private var merchantIndex = 0

        fun aliasFor(rawName: String, isMerchant: Boolean): String {
            val key = rawName.trim().lowercase().replace(Regex("\\s+"), " ")
            assigned[key]?.let { return it }
            val label = if (isMerchant) {
                val letter = ('A' + (merchantIndex % 26))
                merchantIndex++
                "Merchant $letter"
            } else {
                val letter = ('A' + (personIndex % 26))
                personIndex++
                "Person $letter"
            }
            assigned[key] = label
            return label
        }
    }
}
