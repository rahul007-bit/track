package app.track.core.parser

/** Why a review row was auto-dismissed; stored in `needs_review.dismissedReason`. */
enum class TriageReason(val key: String) {
    AUTO("auto"),
    PROMO("promo"),
    ORDER("order"),
    SERVICE("service"),
    STATS("stats"),
    REMINDER("reminder"),
}

/**
 * High-precision "definitely not a money event" triage for unmatched SMS:
 * OTPs, marketing, utility notices, booking/PNR confirmations, policy and
 * passbook statements, SIM/port/UPI-registration and onboarding notices,
 * legal penalty clauses, partner/GST statistics, order and delivery updates,
 * bank service notices, non-ledger payment reminders and explicit offers.
 *
 * Anything matching here is auto-dismissed from the review queue (kept in the
 * database, never silently discarded) and shown in the Not-transactions log,
 * where it can be restored. Kept narrow deliberately — a completed money
 * movement with an amount and an account/UPI/reference context, and real due
 * reminders that feed Bills & alerts, are never dismissed by the new buckets.
 */
object SmsTriage {

    /**
     * Sender headers that only send service/advisory content here
     * (government advisories, operator marketing, IRCTC bookings). Header-level
     * dismissal is limited to these tokens; bank/utility/biller senders are
     * never dismissed by sender alone because they also carry money events.
     */
    private val nonTransactionSenders = setOf(
        "AIRDOT", "TRAIND", "REGINF", "ARWGOV", "ECISMS", "ISATHI",
        "AIRMCA", "AIRMNP", "AIRINF", "AIRWRK", "AIRSIM", "AIRVMS",
        "BITLAA", "YURBUS", "1900", "1901",
        "AXISMR", "ARWINF", "VPAYTM", "NJCART", "CHINGS", "IVIDYA",
        "VOLTAS", "HRBLFE", "KUTEGR", "CLCARE", "NUTRIC", "INURTR",
        "FITJEE", "BYJUSC", "ALLENN", "NEETMH", "388888", "611123",
        
    )

    /**
     * Unmistakably promotional copy that happens to use a money word
     * ("bonus credited", "free cash credited to your wallet"). Only phrases
     * that name a wallet bonus, coupon or a specific offer belong here.
     */
    private val clearPromoRegex = Regex(
        """\b(?:welcome\s+bonus\s+credited|free\s+wallet\s+cash|(?:free\s+)?cash\s+(?:is\s+)?credited\s+to\s+(?:your|the)\s+(?:zepto\s+)?wallet|free\s+cash\s+(?:expires?|credited|is\s+waiting)|free\s+money,?\s*fast\s+delivery|order\s+now\s*&\s*get\s+it\s+in|sign\s+up\s+for\s+airtel\s+wallet|join\s+airtel\s+wallet|airtel\s+wallet\s+now|credited\s+to\s+your\s+airtel\s+wallet|create\s+your\s+wallet|has\s+been\s+credited\s+to\s+your\s+wallet\s+of\s+your\s+airtel|your\s+free\s+\w+\s+awaits|free\s+hellotune|unclaimed\s+(?:airtel\s+)?rewards|claim\s+them\s+now\s+via\s+airtel|save\s+\w+\s+on\s+your\s+comeback\s+with\s+the\s+free\s+cash|pre-?approved\s+(?:personal|business|home|used\s+car|car)?\s*loan|personal\s+loan\s+offer|account\s+can\s+be\s+credited\s+upto|pre-?qualified\s+for\s+a\s+sample\s+bank\s+credit\s+card)\b""",
        RegexOption.IGNORE_CASE,
    )

    private val extraClearPromoRegexes = listOf(
        Regex("""\b(?:personal\s+loans?\b[\s\S]{0,80}\b(?:get\s+it\s+now|disbursed\s+(?:instantly|in\s+(?:less\s+than\s+)?\d+)|apply\s+now|t&c\s+apply|avail\s+now|click)|disbursed\s+(?:instantly|in\s+(?:just\s+)?\d+\s*(?:seconds?|mins?|minutes?))|showing\s+interest\s+in\s+online\s+personal\s+loan|received\s+your\s+request\s+for\s+an\s+amount|disbursed\s+in\s+less\s+than\s+\d+\s*min)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:free\s+(?:rs\.?\s*)?[\d,.]+\s+credited|free\s+[\w₹.]+\s+(?:diwali\s+)?welcome\s+bonus|credited\s+to\s+your\s+\w+\s+rummy\s+account|credited\s+to\s+your\s+rummy\s+account|welcome\s+bonus\s+(?:upto|up\s+to|can\s+be\s+credited)|play\s+free\s+games|credited\s+to\s+your\s+metro\s+wallet|credited\s+to\s+your\s+vi\s+no|recharged!\s+enjoy\s+extra|vi\s+special\s+gift|credited\s+free\s+[\d.]+\s*gb)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:moneytap\s+credit\s+line|get\s+extra\s+cash\s+of|approved\s+for\s+a\s+moneytap|open\s+a\s+moneytap|borrow\s+(?:any\s+amount|extra\s+cash|money)\b|credit\s+line\s+(?:of|with|ready|up\s+to|&))\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:journey\s+to\s+the\s+\w+\s+milestone|rewarding\s+moment\s+is\s+just|approaching\s+the\s+\w+\s+milestone|earn\s+(?:additional\s+)?[\d,]+\s+bonus\s+reward\s+points|you\s+have\s+spent\s+[\s\S]{0,50}?using\s+your\s+rbl\s+bank\s+icon)\b""", RegexOption.IGNORE_CASE),
    )

    /** EMI-conversion marketing is dismissed only for non-money-event SMS (a real spend stays in review). */
    private val emiOfferPromoRegexes = listOf(
        Regex("""\b(?:convert|turn|split)\b[\s\S]{0,90}?\b(?:into|to)\s+(?:easy\s+|flexi\s*|manageable\s+|structured\s+|simple\s+)?(?:flexi\s+)?emis?\b[\s\S]{0,90}?(?:apply\s+here|apply\s+now|click|proceed|confirm|login|view|check\s+tenure|visit|https?://|www\.|now\s*:?\s*(?:https?://|www\.))\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:plan\s+now,?\s*pay\s+later\s+with\s+emis|turn\s+your\s+credit\s+card\s+dues\s+of|convert\s+credit\s+card\s+outstanding\s+of|pay\s+later\s+with\s+emis|can\s+be\s+converted\s+to\s+emis|transform\s+your\s+dues|emi-?eligible|smart\s*emi|into\s+flexible\s+emis)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:convert\s+your\s+credit\s+card\s+bill\s+of\b[\s\S]{0,60}?\binto\s+(?:easy\s+)?emis?|convert\s+your\s+card\s+dues\s+of\b[\s\S]{0,60}?\binto\s+installments?|pay\s+your\s+credit\s+card\s+outstanding\s+via\s+emi)\b""", RegexOption.IGNORE_CASE),
    )

    private val maskedAccountRegex = Regex(
        """\b(?:a/c|acct|account|card)\s*(?:no\.?\s*)?(?:ending\s+(?:with\s+|in\s+)?)?[x*•]+\s*\d{3,6}\b|\b[x*]{2,}\d{3,6}\b""",
        RegexOption.IGNORE_CASE,
    )

    private val concreteDateRegex = Regex(
        """\b\d{1,2}[-/ .](?:\d{1,2}|[A-Za-z]{3,9})[-/ .,]\s*\d{2,4}\b""",
    )

    /** Failed/returned payment instruments that mention a money word but never moved money. */
    private val clearServiceRegex = Regex(
        """\b(?:returned\s+due\s+to\s+(?:funds|insufficient|drawer|other)|has\s+been\s+returned\s+due\s+to\b|chq\s+no\.?\s*\d+[\s\S]{0,100}\breturned\s+due\s+to|cheque\s+no\.?\s*\d+[\s\S]{0,100}\breturned\s+due\s+to)\b""",
        RegexOption.IGNORE_CASE,
    )

    /** COD order confirmations stay order notices even when they mention a conditional refund. */
    private val codOrderConfirmationRegex = Regex(
        """\border\b[\s\S]{0,80}?\bconfirmed\s+as\s+COD\b""",
        RegexOption.IGNORE_CASE,
    )

    /** Completed-payment failure notices are never a money movement. */
    private val failedPaymentRegex = Regex(
        """\b(?:payment\s+of\s+(?:INR|Rs[.:]?|₹)\s*[\d,]+(?:\.\d{1,2})?\s+to\s+payee\b[\s\S]{0,90}?\bhas\s+failed|payment\s+of\s+(?:INR|Rs[.:]?|₹)\s*[\d,]+(?:\.\d{1,2})?\s+for\s+.+?\([^)]+\)\s+via\s+\w+\s*\(Txn\s*Id:[^)]*\)\s+has\s+failed|transaction\s+(?:of|for)\s+(?:INR|Rs[.:]?|₹)\s*[\d,]+(?:\.\d{1,2})?[\s\S]{0,80}\bcould\s+not\s+be\s+processed\b|""" +
            """(?:payment|transaction|txn|transfer|purchase)\b[^.]{0,120}?\b(?:has\s+failed|was\s+declined|declined\s+due\s+to|could\s+not\s+be\s+processed|not\s+processed)\b|""" +
            """\bno\s+amount\s+(?:has\s+been|was|is)\s+debited\b)\b""",
        RegexOption.IGNORE_CASE,
    )

    private val nonTransactionRegex = Regex(
        """ओटीपी|पासवर्ड|^\s*port\s+\d{10}\s*$|\b(otp|one[\s-]?time\s+(password|pin)|verification\s+code|security\s+code|auto-verify\s+code|to\s+verify\s+your|promo\s*code|coupon\s*code|offer\s+code|flat\s+\d+%|%\s+off\b|unsubscribe|do\s+not\s+share|never\s+share|power\s+supply|meter\s+for\s+svc|estimated\s+restoration|service\s+camp|helpline\s+is\s+unavailable|water\s+logging|maintenance\s+work|requested\s+money\s+from\s+you|has\s+requested\s+(?:money|(?:INR|Rs\.?|₹)\s*[\d,]+(?:\.\d{1,2})?)\b[\s\S]{0,80}?\bon\s+(?:google\s+pay|gpay|phonepe|paytm|bhim|kotak|upi)|customer\s+care\s+cent(?:er|re)|abhay\s+yojana|policy\s+(?:details|documents)|renewal\s+due\s+date|passbook\s+balance|pf\s+interest\b[\s\S]{0,80}\bcredited\s+to\s+your\s+uan|nsdl\s+cas|cas\s+for\s+the\s+month|\bpnr\b|rate\s+your\s+(?:stay|experience)|(?:share|hear|value)\s+your\s+(?:feedback|experience)|your\s+feedback|tell\s+us\s+how\s+we\s+did|booking\b[\s\S]{0,160}?\bis\s+confirmed|trip\s+is\s+confirmed|tickets?\b[\s\S]{0,160}?\bconfirmed|is\s+booked|order\b[\s\S]{0,100}?\bhas\s+been\s+received|your\s+order\s+\S+\s+is\s+placed|we\s+have\s+shifted\s+your\s+order|order\s+\S+\s+of\s+value\b[\s\S]{0,60}?\bis\s+dispatched|despatch\s+goods\s+bill|sim\s+change|esim|port\s+request|upi\s+registration\s+initiated|initiated\s+the\s+process\s+of\s+adding\s+a\/c|successfully\s+added\s+your\s+a\/c\b[\s\S]{0,40}\bupi\s+app|login\s+pin\b[\s\S]{0,40}\breset\s+successfully|pin\s+for\s+your\s+credit\s+card\s+is\s+successfully\s+generated|successfully\s+set\s+your\b[\s\S]{0,20}\bupi\s+pin|registered\s+with\s+us\s+is\s+not\s+verified|please\s+sms\s+(?:yeseml|nsem|verifys)|do\s+not\s+click\s+links\s+or\s+attachments|acknowledge\s+your\s+interaction\s+through\s+reference|will\s+get\s+in\s+touch|loyalty\s+program|policy\b[\s\S]{0,120}?\bis\s+active|policy\s+kit|acknowledge\s+the\s+customer\s+information\s+sheet|relaxing\s+work|whatsapp\.com/send|atom\s+was\s+created|round\s+ups\s+atom|auto-save\s+is\s+set|transaction\s+limit\s+has\s+been\s+updated|revised\s+dynamic\s+currency|updated\s+on\s+our\s+website|registration\s+of\s+upi\s+payments|registration\s+for\s+icici\s+bank\s+imobile|imobile\s+app\s+has\s+been\s+activated|activating\s+icici\s+bank\s+imobile|enabled\s+biometric\s+authentication|starting\s+with\s+1600|official\s+and\s+legitimate|alarm\s+chain|data\s+is\s+consumed|services\s+have\s+been\s+(?:suspended|barred|stopped|deactivated)|(?:special|exclusive|best)\s+(?:value\s+)?(?:recharge\s+)?offers?|jiotunes|hellotunes|caller\s*tune|vi\s+tunes|recharge\s+(?:today|now|immediately)|will\s+miss\s+out|(?:subscription|policy|mobile)\b[^.]{0,60}\bis\s+now\s+active|app\s+has\s+been\s+reactivated|free\s+[^.]{0,80}\s+has\s+started|storage\s+activated|log-?in\s+alert|enumeration\s+form\s+submitted|electoral\s+roll|sancharsaathi|database\s+consolidation|autopay\s+mandate\b[^.]{0,80}\b(?:created|successfully)|mandate\b[^.]{0,80}\bsuccessfully\s+created|refund\s+of\s+(?:the\s+)?full\s+amount\s+has\s+been\s+sent|will\s+be\s+credited\s+within\s+\d+-\d+\s+working\s+days|rights\s+to\s+un-?board|on-board\s+food|live\s+(?:location|tracking)|timetable|incorrect\s+keyword|excited\s+to\s+have\s+you\s+on\s+board|customer\s+acquisition\s+form|connection\s+activation\s+request|request\s+to\s+port\s+.{0,80}?approved|services\s+will\s+be\s+activated|fine\s+up\s+to\s+(?:INR|Rs|₹)|imprisonment|punishable\s+offence|insurance\s+certificate|recover\s+your\s+account|account\s+recovery|sms\s+alerts?\b(?:[^.]|\.(?=\d)){0,100}\bdiscontinued|(?:complimentary|free)\b[^.]{0,80}\bsubscription|m-?ticket|thank\s+you\s+for\s+(?:your\s+)?booking\s+with\s+us|(?:trxn|transaction|txn|payment)\b[\s\S]{0,80}?\bwas\s+declined\s+due\s+to|(?:trxn|transaction|txn)\b[\s\S]{0,60}?\bhas\s+been\s+declined|has\s+failed\s+due\s+to\s+incorrect\s+upi\s+pin|payment\s+of\s+(?:INR|Rs\.?|₹)\s*[\d,]+(?:\.\d{1,2})?\s+against\s+\S+\s+has\s+failed|aadhaar\s+face\s+authentication|business\s+kyc\s+record|central\s+kyc\s+registry|transaction\s+alert\s+smses?\s+will\s+cost|one\s+time\s+authorisation\s+code|\botac\b|sr\s+no\.?\s+\w+\s+has\s+been\s+processed|login\s+attempt\s+to\s+your\b[\s\S]{0,60}?\bcould\s+not\s+be\s+processed|is\s+locked\s+for\s+\d+\s+hours\s+due\s+to\s+multiple\s+wrong|convert\s+(?:inr|rs\.?|₹)\s*[\d,]+(?:\.\d{1,2})?\s+credit\s+card\s+outstanding\s+into\s+easy\s+emis|e-waybill\s+statistics)\b""",
        RegexOption.IGNORE_CASE,
    )

    private val balanceEnquiryRegex = Regex(
        """^\s*(?:(?:hello!?\s*)?(?:the\s+)?balance\s+in\s+your\b[\s\S]{0,80}?\bis\s+(?:INR|Rs[.:]?|₹)|(?:avb?l|available)\s+bal\s+for\s+(?:a\/c|acct|account)\b|(?:avb?l|available)\.?\s*bal\s+in\s+your\b|present\s+balance\s+of\s+(?:your\s+)?(?:cd\s+|sb\s+)?a\/c\b|balance\s+enquiry\s+for\s+.*\s+has\s+failed\b)""",
        RegexOption.IGNORE_CASE,
    )

    /**
     * Marketing copy often carries an amount ("cashback up to Rs 500") without
     * moving money. It is dismissed only when no money-movement verb names a
     * concrete account/card/UPI/reference, so a real debit or credit in the
     * same message stays reviewable.
     */
    private val promoMarketingRegex = Regex(
        """\b(?:cashback|congratulations|valued\s+(?:airtel\s+)?cust(?:omer)?|shop\s+your\s+heart\s+out|spin\s+the\s+wheel|recharge\s+smart|credit\s+limit|unlock\b[^.]{0,60}\b(?:cashback|discount)|account\s+opening|open\s+(?:a|your)\s+bank\s+account|open\s+a\s+zero\s+balance|zero\s+balance\s+(?:savings\s+)?account|apply\s+now|limited\s+time|always\s+rewarding|brand\s+discount|emi\s+from|complete\s+your\s+[^.]{0,20}kyc|top-?up\s+of\s+up\s+to|did\s+you\s+know|(?:could'?ve|you\s+could\s+have)\s+(?:paid|saved)|card\s+upgrade\s+facility|upgrade\s+your\b[\s\S]{0,40}\bcredit\s+card|instant\s+cash\s+up\s+to|encash\s+(?:inline|offer)|eligible\s+for\s+a\b[\s\S]{0,50}?\bvoucher|transfer\s+(?:the\s+)?(?:o\/s\s+)?balance\s+(?:on\s+other\s+credit\s+cards|@)|convert\s+balance\s+of\b[\s\S]{0,60}?\bto\s+\d+m\s+emi|convert\s+(?:transaction\s+at|trxns?\.?\s+of)[\s\S]{0,90}?\binto\s+(?:easy|flexipay)\s+emis?|with\s+flexipay\s+emi|pay\s+emi\s+of\b[\s\S]{0,50}\bon\s+loan\s+of|roi\s+lowered|milestone\s+begins|excess\s+balance\s+of\b[\s\S]{0,80}?\b(?:discontinued|closed)\b[\s\S]{0,40}\bcredit\s+card|unsecured\s+(?:working\s+capital|business)\s+loan|working\s+capital\s+loan|wallet\s+protect\b[\s\S]{0,40}\b(?:incomplete|pending)|ready\s+for\s+disbursement|check\s+your\s+updated\s+personal\s+loan)""",
        RegexOption.IGNORE_CASE,
    )

    /** Bank wording that names a real account/card/UPI/reference. */
    private val transactionContextRegex = Regex(
        """(?:\b(?:a/c|acct|account|upi|card|wallet|ref(?:erence)?|txn|transaction)\b|x{2,4}\d{2,4}|\b\d{6,}\b)""",
        RegexOption.IGNORE_CASE,
    )

    private fun hasStrongTransactionCue(clean: String): Boolean =
        moneyMovementRegex.containsMatchIn(clean) && transactionContextRegex.containsMatchIn(clean)

    private val telecomNoiseRegex = Regex(
        """1GB\s+(?:डेटा|डाटा)\s+का\s+लोन|\*567\*3#|dial\s+\*[\d*#]+#|enjoy\s+unlimited|enjoy\s+\d+(?:gb|mb)\s+data|data\s+valid\s+for\s+\d+\s+days|(?:exhausted|consumed|used)\s+\d+%\s+of\s+(?:your\s+)?(?:daily\s+)?(?:high[\s-]?speed\s+)?data|daily\s+(?:high[\s-]?speed\s+)?data\s+(?:quota|limit)|(?:plan|pack|validity)\b[\s\S]{0,45}?\b(?:is\s+expiring|expiring|about\s+to\s+expire|is\s+ending|ending\s+on|will\s+expire|has\s+expired|expired)|(?:plan|pack)\s+valid\s+(?:till|for)|emergency\s+data\s+loan|(?:unlimited\s+calls|gb/day|mb/day)\s+(?:for|valid\s+for)\s+\d+\s+days|activation|plan\s+expiring|pack\s+valid\s+till[\s\S]{0,60}?callcost|best\s+value\s+offers|\bis\s+now\s+active\b|रिचार्ज\s+प्लान[\s\S]{0,120}?समाप्त|प्लान\s+की\s+वैधता|hellotunes?|caller\s*tunes?|jiotunes?|vi\s+tunes?|your\s+free\s+\w+\s+awaits|airtel\s+thanks\s+app|thanks\s+app|myjio|my\s+jio|vi\s+app|recharge\s+to\s+continue|recharge\s+without\s+losing|without\s+losing\s+your\s+current\s+validity|pack\s+ends|pack\s+of\s+(?:INR|Rs[.:]?|₹)[\s\S]{0,30}?\bexpir|expires?\s+(?:today|tomorrow)|data\s+quota|missed\s+call\(s\)|while\s+your\s+number\s+was\s+unreachable|spam\s+calls?|fraud\s+links?|safe\s+network|internet\s+safety|call\s+divert|credit\s+score\s+for\s+free|check\s+your\s+credit\s+score|one\s+time\s+setup\s+fee|is\s+now\s+yours|your\s+pack\s+includes|your\s+airtel\s+pack|plan\s+includes\s+access|unlimited\s+calls|\binternational\s+(?:plans|roaming|pack)|\bdata\s+packs?\b|unlimited\s+data\s+at\s+just|talktime|welcome\s+bonus|free\s+movies?|free\s+entertainment|free\s+ott|watch\s+now|stream\s+content|xstream|airtel\s+digital\s+tv|airtel\s+wi-?fi|wi-?fi\s+plans|broadband|\bdth\b|ott\s+subscription|hotstar|sonyliv|prime\s+video|zee5|netflix|free\s+rewards?|unclaimed\s+rewards?|claim\s+them\s+now|missed\s+out\s+on|don'?t\s+miss|hurry|grab\s+it|limited\s+time|offer\s+valid|recharge\s+coupons?|refer\s*&\s*earn|refer\s+and\s+earn|astrolog|kundli|dial\s+\d+\s+at\s+rs|recharge\s+successful|data\s+balance|validity\s+and\s+tariff|check\s+your\s+balance|validity,\s*tariff|unlimited\s+5g|5g\s+plus|sim\s+is\s+5g|5g\s+ready|data\s+pack|pack\s+valid|plan\s+valid|recharge\s+plan|current\s+recharge\s+plan|आपका\s+प्लान|आपके\s+प्लान|प्लान\s+समाप्त|प्लान\s+खत्म|रिचार्ज\s+करें|रिचार्ज\s+करा|कैशबैक|ऑफर|डेटा\s+लोन|फ्री\s+(?:डेटा|रिचार्ज|OTT)|सब्सक्रिप्शन|मिस्ड\s+कॉल|डायल\s+करें|पाएं|पायें|जीतें|स्क्रैच|कूपन|वॉलेट|बोनस|ऑफर\s+का\s+लाभ|ऑफर\s+पाएं|रिचार्ज\s+ऑफर|प्लान\s+की\s+समाप्ति|समाप्त\s+हो\s+रहा|विशेष\s+ऑफर|फ्री\s+में|नि:शुल्क|बचत\s+करें|डिस्काउंट|छूट|रिचार्ज\s+की\s+समाप्ति|की\s+वैधता\s+समाप्त|थीम|रीचार्ज\s+करें""",
        RegexOption.IGNORE_CASE,
    )

    private val amountCueRegex = Regex(
        """(?:INR|Rs\.?|₹)\s*[\d,]+(?:\.\d{1,2})?""",
        RegexOption.IGNORE_CASE,
    )

    private val loanEmiCueRegex = Regex(
        """\b(?:loans?|emis?)\b""",
        RegexOption.IGNORE_CASE,
    )

    /**
     * Explicit solicitation language only. "convert" is imperative-only:
     * a bank's "converted to EMI" completion notice must not match.
     */
    private val loanSolicitationRegex = Regex(
        """\b(?:pre[\s-]?approved|eligib(?:le|ility)|apply\s+(?:now|online|today|here)|click\s+here\s+to\s+apply|convert\b[^.]{0,80}?\b(?:into|to)\s+(?:easy\s+)?emis?|(?:instant|special|exclusive)\s+(?:personal\s+)?loan|loan\s+offer)\b""",
        RegexOption.IGNORE_CASE,
    )

    private val moneyMovementRegex = Regex(
        """\b(?:debited|credited|disbursed|withdrawn|deposited|paid|received|refunded|reversed|transferred|sent|spent)\b""",
        RegexOption.IGNORE_CASE,
    )

    /** Stops a warning match before sentence stops, digits or money wording so it never swallows a payment. */
    private const val WARNING_GAP =
        """(?:(?![.!?]|\d|\b(?:rs|inr)\b|₹|रु|debited|credited|spent|paid|received|transferred|withdrawn|deposited|disbursed|refunded)[\s\S]){0,60}?"""

    /**
     * Security-warning sentences/clauses in mail-app notifications ("do not share
     * your OTP/PIN", "bank never asks for your OTP") removed before triage.
     */
    private val mailSecurityWarningRegex = Regex(
        """\b(?:(?:please\s+|kindly\s+)?(?:do\s+not|don['’]?t|never)\s+(?:share|disclose|reveal|provide|hand\s*over|forward|tell)|(?:bank|we)\b(?:\s+\w+)?\s*(?:will\s+)?never\s+(?:ask|asks|request|requests|call|contact))\b$WARNING_GAP\b(?:otp|pin|cvv|password|passcode|it|them|anyone|anybody|others|credentials?|details?)\b(?:\s*(?:/|,|or|and|&)\s*(?:your\s+)?(?:otp|pin|cvv|password|passcode)\b)*(?:\s+(?:with|to)\s+(?:anyone|anybody|others|any\s+third\s+party|any\s+other\s+person))?""",
        RegexOption.IGNORE_CASE,
    )

    private fun stripMailSecurityWarnings(text: String): String {
        var current = text
        while (true) {
            val next = mailSecurityWarningRegex.replace(current, " ")
            if (next == current) return current
            current = next
        }
    }

    /**
     * Triage for notification rows: mail-app security footers are stripped and
     * the rest goes through the same checks as SMS, so OTP, declined, failed and
     * promo mail still drops. Other senders take the unchanged SMS path.
     */
    fun classifyNotification(sender: String, body: String): TriageReason? {
        if (!PaymentNotifications.isMailSender(sender)) {
            val clean = RulesEngine.normalize(body)
            if (PaymentNotifications.isNotificationLikeSender(sender)) {
                if (TextTransactionParser.parse(clean, strict = true) != null) return null
                if (TextTransactionParser.isNonPaymentNotice(clean)) return TriageReason.AUTO
            }
            return classify(sender, clean)
        }
        val clean = stripMailSecurityWarnings(RulesEngine.normalize(body))
        if (TextTransactionParser.parse(clean, strict = true) != null) return null
        if (TextTransactionParser.isNonPaymentNotice(clean)) return TriageReason.AUTO
        return classify(sender, clean)
    }

    private val dueObligationRegex = Regex(
        """\b(?:due|overdue)\b""",
        RegexOption.IGNORE_CASE,
    )

    /** Penalty and criminal-liability clauses: their amounts are legal exposure, never a money event. */
    private val penaltyContextRegex = Regex(
        """\b(?:fine\s+up\s+to|penalt(?:y|ies)|imprisonment|punishable)\b""",
        RegexOption.IGNORE_CASE,
    )

    private val completionCueRegex = Regex(
        """\b(?:successful|successfully|completed|processed)\b""",
        RegexOption.IGNORE_CASE,
    )

    private fun hasMoneyOrDueCue(clean: String): Boolean {
        if (penaltyContextRegex.containsMatchIn(clean)) return false
        return amountCueRegex.containsMatchIn(clean) &&
            (moneyMovementRegex.containsMatchIn(clean) ||
                dueObligationRegex.containsMatchIn(clean) ||
                completionCueRegex.containsMatchIn(clean))
    }

    /**
     * Loan/EMI marketing reuses the amounts and EMI wording of real notices.
     * Dismiss only explicit solicitation that reports neither a money movement
     * nor a due obligation, so genuine debits, disbursals and bill reminders
     * keep their review suggestion.
     */
    private fun isUnsolicitedLoanOffer(clean: String): Boolean =
        loanEmiCueRegex.containsMatchIn(clean) &&
            loanSolicitationRegex.containsMatchIn(clean) &&
            !moneyMovementRegex.containsMatchIn(clean) &&
            !dueObligationRegex.containsMatchIn(clean)

    // ---- New triage buckets (never applied to completed money events or real due reminders) ----

    private val amountGuardRegex = Regex(
        """(?:INR|Rs\.?|₹|रु\.?)\s*[\d,]+(?:\.\d{1,2})?""",
        RegexOption.IGNORE_CASE,
    )

    private val completedMovementRegex = Regex(
        """\b(?:debited|credited|spent|received|withdrawn|deposited|disbursed|refunded|reversed|transferred|deducted|sent)\b|(?<!to be )(?<!to )(?<!be )(?<!being )(?<!already )\bpaid\b""",
        RegexOption.IGNORE_CASE,
    )

    private val eventContextRegex = Regex(
        """(?:\b(?:a/c|acct|account|upi|card|wallet|ref(?:erence)?|txn|transaction|bal|balance|payment|invoice|booking|cheque|chq|imps|neft)\b|x{2,4}\d{2,4}|\b\d{6,}\b)""",
        RegexOption.IGNORE_CASE,
    )

    private val extraMovementRegex = Regex(
        """\bspent\s+(?:on|at)\b|\b(?:INR|Rs\.?|₹)\s*[\d,.]+\s+(?:has been\s+|was\s+|is\s+)?(?:debited|credited|spent|received|paid|refunded|transferred|deducted)\b""",
        RegexOption.IGNORE_CASE,
    )

    private val rechargeWordRegex = Regex("""\brecharge\b""", RegexOption.IGNORE_CASE)

    private fun isMoneyEvent(clean: String): Boolean {
        if (!amountGuardRegex.containsMatchIn(clean)) return false
        if (completedMovementRegex.containsMatchIn(clean)) return true
        if (extraMovementRegex.containsMatchIn(clean)) return true
        return rechargeWordRegex.containsMatchIn(clean) && completionCueRegex.containsMatchIn(clean)
    }

    private val statsNoiseRegexes = listOf(
        Regex("""GSTIN[^.]{0,90}E-?\s?way\s?bill statistics""", RegexOption.IGNORE_CASE),
        Regex("""E-?\s?way\s?bill statistics""", RegexOption.IGNORE_CASE),
        Regex("""\bProgram:\s*[\(\[]""", RegexOption.IGNORE_CASE),
        Regex("""\bTarget\b[^.]{0,100}\b(?:Achievement|Ach\s*%)""", RegexOption.IGNORE_CASE),
        Regex("""\bAchievement\b[^.]{0,60}\b(?:Target|Ach\s*%)""", RegexOption.IGNORE_CASE),
        Regex("""\bRishta\b[^.]{0,80}\b(?:program|Sales value)\b""", RegexOption.IGNORE_CASE),
        Regex("""\bSales value (?:Target|Achievement|balance)\b""", RegexOption.IGNORE_CASE),
        Regex("""\bBCRDA\b""", RegexOption.IGNORE_CASE),
        Regex("""\bmonthly Target is\b""", RegexOption.IGNORE_CASE),
        Regex("""\bKindly Achieve\b""", RegexOption.IGNORE_CASE),
        Regex("""\bDets Tgt\b|\bAchiev\w*\s+PLG\s+Level\b""", RegexOption.IGNORE_CASE),
        Regex("""\bSamruddhi\b[^.]{0,80}\bTarget\b""", RegexOption.IGNORE_CASE),
        Regex("""\bGSTR\s*[0-9]?[AB]?\b[^.]{0,120}\b(?:file|filing|filed|returns?)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:Target|Achievement)\s*(?:-|:)?\s*(?:Rs\.?|INR)?\s*[\d,.]+\s*(?:Sales value )?(?:Target|Achievement|Ach)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:filed\s+successfully|ARN\s+is\s+\w+|have\s+you\s+filed|voluntary\s+payment|application\s*&\s*GST|PAN,\s*Email\s+and\s+Mobile|order\s+of\s+acceptance\s+of\s+reply|intimation\s+of\s+voluntary\s+payment|transaction\s+ref\.?\s*\S+\s+of\s+[\s\S]{0,40}\bfailed)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:total\s+PV|total\s+BV|for\s+PV\b|Nutri(?:\.|\s)purchase|RCM\s+Business)\b""", RegexOption.IGNORE_CASE),

    )

    private val serviceNoiseRegexes = listOf(
        Regex("""\blogin attempt\b|\battempt to log\b|\blog into\b[^.]{0,50}\bfailed\b|\bnew login\b|\blogin requested\b|\blogged into your account\b|\bWe have noticed a new login\b""", RegexOption.IGNORE_CASE),
        Regex("""\bmultiple wrong (?:attempts?|pin)\b|\bwrong (?:upi )?pin\b[^.]{0,50}\b(?:attempts?|locked|blocked)\b|\blocked for \d+ hours\b[^.]{0,90}\b(?:attempts?|wrong|pin)\b""", RegexOption.IGNORE_CASE),
        Regex("""\bnew device (?:alert|login)\b|\bdevice alert\b[^.]{0,30}\blogin\b""", RegexOption.IGNORE_CASE),
        Regex("""\bRM tried reaching you\b|\btried reaching you\b|\brelationship manager\b|\bcontact your RM\b|\bWe spoke over the phone\b|\bRM\b[^.]{0,60}\b(?:tried|call|contact|reach|available|assigned|help)\b""", RegexOption.IGNORE_CASE),
        Regex("""cheque\s*book|chequebook|check\s*book|chq\s*book""", RegexOption.IGNORE_CASE),
        Regex("""\be-?statement\b|\belectronic statement\b|\bstatement\b[^.]{0,60}\b(?:has been|is|was|will be)\s+(?:successfully\s+)?(?:sent|generated|delivered|emailed|dispatched|available)\b|\bstatement of account\b[^.]{0,50}\b(?:generated|sent|available)\b|\bstmt\b[^.]{0,50}\bgenerated\b""", RegexOption.IGNORE_CASE),
        Regex("""\bCKYC(?:R)?\b|\bCentral KYC\b|\bKYC record\b|\bKYC details\b[^.]{0,70}\b(?:updated|submitted|fetched|registered|received|verified)\b|\bRe-?KYC\b|\bKYC\b[^.]{0,40}\b(?:updated|submitted|fetched|registered)\b""", RegexOption.IGNORE_CASE),
        Regex("""Axis Bank Swipe Machine|\bswipe machine\b""", RegexOption.IGNORE_CASE),
        Regex("""\bupdated your (?:bank )?account details\b|\bbank account details for payment settlement\b|\b(?:registered\s+)?(?:email|e-mail)\s*(?:id|address)?\b[^.]{0,50}\b(?:updated|changed)\b|\b(?:mobile|contact)\s*(?:number|no\.?)?\b[^.]{0,50}\b(?:updated|changed|registered)\b|\b(?:address|contact details)\b[^.]{0,50}\b(?:updated|changed)\b""", RegexOption.IGNORE_CASE),
        Regex("""\binitiated the process of adding\b|\bsuccessfully added\b[^.]{0,80}\bUPI app\b|\bbeing linked to your UPI\b|\blinked to your UPI app\b""", RegexOption.IGNORE_CASE),
        Regex("""\blow credit activity\b""", RegexOption.IGNORE_CASE),
        Regex("""\bhas been deactivated\b|\bwill be deactivated\b|\bwill get blocked if not activated\b|\bhas been activated for\b|\bhas been successfully submitted\b[^.]{0,40}\bKYC\b""", RegexOption.IGNORE_CASE),
        Regex("""\bAccount is being linked\b|\bemail ID\b[^.]{0,40}\bdiscontinued\b|\bSR no\.?\s*\w+\s+has\s+been\s+processed\b|\brequest with SR no\b.*\bprocessed\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:scheduled\s+maintenance|maintenance\s+(?:downtime|activity|work|window)|under\s+maintenance|system\s+upgrade|system\s+upgradation|upgradation\s+of\s+(?:our\s+)?(?:it\s+)?systems|services?\s+(?:will\s+be\s+)?(?:unavailable|impacted|affected|paused)|will\s+be\s+(?:paused|unavailable|impacted)|unable\s+to\s+transact|will\s+not\s+be\s+able\s+to\s+transact|due\s+to\s+(?:a\s+)?(?:scheduled|technical\s+(?:issue|glitch)|system|maintenance)|technical\s+(?:issue|glitch)\s+(?:at\s+our\s+end|on)|brief\s+disruption|service\s+disruption|online\s+services?\s+(?:including|will)|may\s+face\s+disruption)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:reset\s+your\s+mpin|mpin\b|to\s+reset\s+your|pin\s+(?:for|of)\s+your\b[\s\S]{0,60}\b(?:sent|delivered|changed|generated|reset|set)|set\s+(?:a\s+)?pin|generate\s+(?:new\s+|your\s+|card\s+)?pin|card\s+(?:activation|activate|dispatched|delivered|blocked|reissued|renewal|application|upgrade|on\s+its\s+way)|activate\s+your|enable\s+(?:online|international|domestic|contactless|over\s*limit)|enabled\s+for|online/e-?commerce\s+txns?|international\s+(?:usage|transactions|trnx)|usage\s+(?:is\s+)?(?:inactive|active|enabled|disabled)|transaction\s+settings|spending\s+limit\s+for\s+your|card\s+control|usage\s+settings|tokeni[sz]ation|token\s+(?:registration|of\s+your)|login\s+(?:alert|detected|request)|logged\s+in|new\s+device\b|new\s+login\b|registered\s+for\s+mobile\s+banking|user\s+id\s+for|biometric\s+authentication|(?:e-?mail|email)\s*(?:id|address)\b|kyc\b|video\s+kyc|ckyc|re-?kyc|aadhaar\b|nominee\s+details|statement\b[\s\S]{0,60}\b(?:sent|dispatched|emailed|bounced)|email\s+has\s+bounced|cheque\s*book|chq\s*book|cheque\s+no\b[\s\S]{0,90}\b(?:issued|returned|dispatched|delivered|presented|processed|cleared|received\s+for\s+clearing|will\s+get\s+returned|could\s+not\s+be\s+processed)|chq\s+no\b[\s\S]{0,90}\b(?:issued|returned|dispatched|delivered|presented|received\s+for\s+clearing)|cheque\s+(?:status|request)|request\s+(?:no\.?|reference)|sr\s+no|feedback|survey|rate\s+us|how\s+was\s+your|tell\s+us\s+how|share\s+your\s+(?:banking\s+)?experience|happy\s+birthday|many\s+happy\s+returns|wishes\s+you|wish\s+you\s+a|thank\s+you\s+for\s+(?:contacting|choosing|your\s+interest|showing\s+interest)|we\s+will\s+get\s+back|under\s+process|being\s+processed|your\s+request\s+(?:no\.?|for|to)\b|as\s+per\s+your\s+request\b|request\s+has\s+been\s+(?:processed|received|registered)|will\s+be\s+processed\s+by|minimum\s+amount\s+due\s+calculation\b[\s\S]{0,40}\bupdated|fees?\s+(?:and\s+charges?)?\s*[\s\S]{0,30}\brevis|revised\s+(?:fees|charges|interest|late\s+payment)|w\.?e\.?f\.?\b|will\s+be\s+discontinued|discontinued\s+(?:wef|from))\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:converted\s+into\s+emi|request\s+for\s+conversion\s+of\s+transaction|emi\s+(?:transaction|conversion)\b[\s\S]{0,70}\b(?:converted|cancelled|successful|reversed)|your\s+request\s+for\s+conversion\s+of\s+transaction|emi\s+booking\s+amount|emi\s+transaction\s+of)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:no\s+credit\s+in\s+your|may\s+have\s+low\s+bal|maintain\s+(?:avg|average|minimum)|minimum\s+balance|avg\s+balance|average\s+monthly\s+balance|will\s+become\s+inactive|inactive\s+a/c|be\s+flagged\s+as\s+inactive|account\s+will\s+become\s+inactive|no\s+txn\.?\s+in\s+account|lien\s+of\b|limit\s+expired|stock\s+statement|stock\s+stmt|consolidated\s+charges|service\s+charges?\s+recovered|collection\s+agency|authori[sz]ed\s+collection|passed\s+due|credit\s+balance\s+of\b[\s\S]{0,80}\bavailable\s+on\s+your|excess\s+balance\s+of\b|account\s+can\s+be\s+credited\s+upto|balance\s+alerts?\s+(?:for|are)|low\s+balance|your\s+account\s+has\s+been\s+successfully\s+debited\s+with\b[\s\S]{0,80}\bUPI\s+AutoPay)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:declined\b[\s\S]{0,90}\b(?:due\s+to|as|because|since|by\s+your|PIN|CVV|limit|disabled|blocked|insufficient|exceeds?)|was\s+declined\b|has\s+been\s+declined\b|transaction\s+declined\b|payment\s+failed\b|transaction\s+failed\b|has\s+failed\b|failed\s+due\s+to\b|could\s+not\s+be\s+processed\b|not\s+completed\b[\s\S]{0,80}\brefunded|will\s+get\s+refunded)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:never\s+(?:download|share|install|use|click)|beware\b|fraudsters?|fraud\s+alert|cyber\s*crime|stay\s+vigilant|be\s+vigilant|public\s+interest|report\s+fraud|reports?\s+fraud|suspicious?\s+(?:activity|links?|calls?)|phishing|malware|remote\s+access\s+apps|unknown\s+(?:links?|apps?|persons?|sources?)|unverified\s+(?:links?|apps?|sources?)|do\s+not\s+click|do\s+not\s+share|never\s+share|do\s+not\s+disclose|keep\s+(?:your\s+)?(?:pin|otp|password|card\s+details)\s+(?:safe|secret|confidential)|bank\s+will\s+never|will\s+never\s+ask|will\s+never\s+call|official\s+websites?|fake\s+apps?|fake\s+websites?|fake\s+calls?|fake\s+messages?|safety\s+(?:tips|guidelines)|security\s+guidelines|secure\s+usage\s+guidelines|safe\s+banking|cyber\s*security|stay\s+safe|stay\s+home|we\s+care\s+about\s+your\s+safety|avoid\s+using\s+public|untrusted\s+links?|watching\s+out|stay\s+protected|safety\s+measure|safety\s+is\s+our\s+priority)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:app\s+version|new\s+version\s+of|update\s+(?:the\s+|your\s+)?(?:app|kotak\s+app|mobile\s+app)|download\s+(?:the\s+|our\s+)?(?:app|mobile\s+app|new\s+app)|manage\s+your\s+cards?\b|manage\s+your\s+card\s+usage|view\s+your\s+account\s+statements?|view\s+account\s+statements?|a/c\s+summary|credit/cash\s+limit|payment\s+history|give\s+a\s+missed\s+call|simply\s+sms|chat\s+with\s+(?:ila|ria|us)|sbi\s+card\s+app|sbi\s+card\s+chatbot|easy\s+bill\s+pay\s+facility|one-stop-solution|whatsapp\s+banking|register\s+on\s+mobile\s+banking|current\s+txn\s+limit|auto\s+upgraded\s+to|manage\s+your\s+cards\s+with\s+ease|track\s+your\s+(?:purchases|spends)|pay\s+your\s+bills\s+and\s+check|received\s+secure\s+usage\s+guidelines|accepted\s+secure\s+usage\s+guidelines)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:happy\s+(?:diwali|holi|new\s+year|rakhi|rakasha|mahashivratri|independence\s+day|republic\s+day|christmas|eid|ganesh|navratri|dussehra|pongal|onam)|best\s+wishes|greetings\s+from|festival\s+wishes|celebrates?\b[\s\S]{0,40}\b(?:diwali|holi|new\s+year))\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:your\s+(?:first|1st)\s+transaction\s+on|successfully\s+(?:linked|set\s+up|done)\s+your|successfully\s+set\s+up\s+mpin|mpin\s+on\s+your|account\s+has\s+been\s+successfully\s+debited|has\s+been\s+successfully\s+debited\s+with|successfully\s+debited\s+with\s+(?:INR|Rs|₹)[\s\S]{0,60}\btowards\s+UPI\s+AutoPay)\b""", RegexOption.IGNORE_CASE),

        Regex("""\b(?:cv\s+points?|reward\s+points?\s+(?:will\s+be\s+)?credited|credited\s+to\s+your\s+cv\s+id|help\s+us\s+improve|sharing\s+your\s+experience|share\s+your\s+experience|love\s+to\s+hear|hear\s+about\s+your\s+recent|rate\s+your\s+recent|rate\s+us|tell\s+us\s+how|spare\s+\d+\s+minutes)\b""", RegexOption.IGNORE_CASE),
        Regex("""(?:अपनी|आपकी)\s+(?:बहुमूल्य\s+)?प्रतिक्रिया[\s\S]{0,160}?(?:साझा|सुझाव|अनुभव)""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:helpdesk\s+numbers?|merchant\s+helpdesk|device\s+sms\s+count|sms\s+count\s+exceeded|has\s+not\s+been\s+used\s+for\s+more\s+than|will\s+be\s+closed\s+in\s+\d+\s+days|request\s+to\s+link\s+your\s+.*\s+to\s+upi|captured\s+for\s+upi\s+registration|statement\s+generated\b|bank\s+will\s+remain\s+closed|branch\s+timings|ifsc\s+code|upi\s+enabled\s+bank|digital\s+channels?|self[- ]service\s+options|whatsapp\s+to\s+receive|sms\s+waoptin|sms\s+intl|sms\s+ecom|sms\s+acte|manage\s+card\s+usage|card\s+is\s+currently\s+blocked|blocked\s+basis\s+your\s+request|reissue\s+the\s+card|to\s+reissue\s+your|card\s+is\s+not\s+closed|welcome\s+to\s+the\s+sbi\s+card\s+family|enquiry\s+was\s+made|vsc\s+to\s+check|successfully\s+validated|thank\s+you\s+for\s+setting\s+up\s+your\s+online\s+account|interest\s+calculation\s+sheet|check\s+.*\s+outstanding\s+through|welcome\s+to\s+the\s+\w+\s+family|create\s+your\s+online\s+account|online\s+account\s+for\s+your\s+sbi\s+card|upi\s+pin\s+is\s+always|upi\s+pin\s+page|successfully\s+added\s+your\s+.*\s+account\s+with|added\s+your\s+bhim\s+.*\s+account|keep\s+your\s+a/c\s+no\b[\s\S]{0,80}\bup\s+to\s+date|contact\s+your\s+branch\s+immediately|digital\s+banking\s+txn\s+is\s+temporarily\s+blocked|temporarily\s+blocked|request\s+to\s+update\s+settings|update\s+settings\s+on|successfully\s+done\s+the\s+(?:1st|first)\s+transaction|first\s+transaction\s+on|successfully\s+linked\b[\s\S]{0,40}\bupi|linked\s+for\s+upi\s+txn|added\s+as\s+a\s+team\s+member|multiple\s+active\s+logins|creditbuy\s+statement\s+is\s+updated|view\s+or\s+download\s+your\s+credit\s+statement|complaint\s+for\s+tel|dock\s+no|resolved\.\s*for\s+further|booked\s+and\s+the\s+dock\s+no|promotional\s+call|registered\s+for\s+dnd|dnd\s+with\s+trai|link\s+your\s+.*\s+account\s+to\s+upi|account\s+is\s+being\s+linked|your\s+mobile\s+number\s+and\s+device|card\s+is\s+switched\s+off|has\s+been\s+suspended|switched\s+off\s+for\s+certain\s+categories|deposits\s+are\s+now\s+insured|dicgc|public\s+holiday|branch\s+timings|bank\s+will\s+remain\s+closed|model\s+bank)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:emi\s+banking\s+for\s+loan\s+a/c|your\s+card\s+application|card\s+application\s+is\s+under\s+process|track\s+the\s+status\s+of\s+your\s+credit\s+card\s+application|track\s+your\s+credit\s+card\s+application|application\s+status|application\s+no\.?\s*\d+\s+is\s+under|request\s+no\.?\s*\d+\s+for\s+.*\s+has\s+been\s+successfully\s+processed|will\s+be\s+processed\s+by\s+\d|successfully\s+processed\s+on)\b""", RegexOption.IGNORE_CASE),

        Regex("""\b(?:reflects\s+a\s+credit\s+balance|credit\s+balance\s+of\b[\s\S]{0,80}\b(?:available|as\s+on)|requires\s+a\s+\d+\s*digit\s+pin|internatiaonl|usage\b[\s\S]{0,40}\b(?:inactive|active|activated|deactivated)|international\s+(?:online\s+)?trxn\.?\s+usage|paying\s+your\s+dues\s+on\s+time|pay\s+on\s+time\s+by\s+clicking|be\s+wise,?\s*pay\s+on\s+time|stay\s+at\s+home|pay\s+your\s+bill\s+instantly\s+and\s+avail\s+exciting\s+offers)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:your\s+request\s+no\s+for\s+.*\s+is\s+-\s*\d|reference\s+number\s+for\s+terminal\s+breakdown|terminal\s+breakdown|paper\s+rolls?|paper\s+roll|merchant\s+services|fiserv|first\s+data)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:your\s+account\s+is\s+currently\s+blocked|account\s+is\s+blocked|temporarily\s+blocked|contact\s+nearest\s+branch|updation\s+of\s+annual\s+income|resume\s+services|pmjjby|pmsby|policy\s+renewal\s+will\s+be\s+deducted|will\s+be\s+deducted\s+\d+\s*onwards|maintain\s+sufficient\s+balance\s*-\s*uco)\b""", RegexOption.IGNORE_CASE),

        Regex("""\b(?:meter\s+reading|meter\s+read\s+for\s+cons|mahavitaran\s+will\s+not\s+take\s+any\s+meter\s+reading|self\s+reading\s+facility|last-?call\s*:|main-?bal\s*:|ulpack-exp|og-validity|charge\s*:[\s\S]{0,40}main-bal)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:mandates?\s+reference\s+no|your\s+customer\s+id\b[\s\S]{0,40}\blinked\s+to\s+your\s+axis|please\s+cast\s+your\s+vote|domestic\s+&\s+international\s+online\s+&\s+contactless\s+txns\s+are\s+disabled|please\s+use\s+the\s+BQR|bqr\s+issued|incorrect\s+(?:cvv|pin|expiry|atm\s+pin)|wrong\s+(?:cvv|pin|expiry)|entered\s+an\s+incorrect|we\s+are\s+committed\s+to\s+make|for\s+any\s+assistance,\s+please\s+contact\s+our\s+team|information\s+technology\s+rules|annual\s+reminder|thank\s+you\s+for\s+speaking|reach\s+your\s+rm|save\s+contact|will\s+be\s+renewed\s+with\s+new\s+expiry|do\s+not\s+hand\s+over\s+your\s+credit\s+card|upi\s+payment\s+registration\s+on|delay\s+in\s+delivery\s+of\s+your\s+hdfc|aarogya\s+setu|statement:\s*total\s+due|card\s+has\s+been\s+renewed|new\s+debit\s+card|going\s+to\s+be\s+expired|foundation\s+day|integrity\s+pledge|positive\s+pay\s+system|nach\s+is\s+operational|cbs\s+platform\s+is\s+under\s+upgradation|while\s+issuing\s+cheques|check\s+your\s+eligibility\s*!|rblrewards|currently\s+working\s+on\s+your\s+request|thank\s+you\s+for\s+adding\s+your|will\s+keep\s+you\s+updated\s+on\s+the\s+progress)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:whatsapp\s+to\s+receive|sms\s+waoptin|save\s+it\s+for\s+future|for\s+any\s+queries|feel\s+free\s+to|contact\s+our\s+customer\s+care|reach\s+out\s+to\s+us|call\s+our\s+helpline|write\s+to\s+us\s+at|visit\s+our\s+website|contact\s+your\s+home\s+branch|contact\s+branch|nearest\s+branch|available\s+on\s+whatsapp|whatsapp\s+support)\b""", RegexOption.IGNORE_CASE),

    )

    private val orderUpdateRegexes = listOf(
        Regex("""\b(?:your\s+)?orders?\b[\s\S]{0,130}?\b(?:confirmed|placed|dispatched|shipped|delivered|cancelled|out for delivery|arriving|processing|packed|ready for dispatch|has been billed|is billed)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:orders?|packages?|shipments?|parcels?|consignments?)\b[\s\S]{0,130}?\b(?:dispatched|shipped|delivered|out for delivery|will reach you|will be delivered|is confirmed|was confirmed|cancelled|arriving)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:dispatched|shipped|out for delivery)\b[\s\S]{0,90}\b(?:orders?|packages?|shipments?|parcels?|consignments?|delivery|track|app|order id)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:orders?|packages?|shipments?|parcels?|consignments?)\b[\s\S]{0,90}\b(?:dispatched|shipped|out for delivery)\b""", RegexOption.IGNORE_CASE),
        Regex("""\bdelivery (?:confirmation )?code\b|\bDelivery Code\b""", RegexOption.IGNORE_CASE),
        Regex("""\bdocument (?:has been )?ready\b|\bshipment ready\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:packages?|parcels?|shipments?|consignments?|cylinder|items?|products?|groceries|food)\b[\s\S]{0,90}\bdeliver(?:ed|y)?\b""", RegexOption.IGNORE_CASE),
        Regex("""\bdeliver(?:ed|y)?\b[\s\S]{0,90}\b(?:packages?|parcels?|shipments?|orders?|consignments?|address|executive|associate|driver|delivery code|confirmation code)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:track|tracking)\b[\s\S]{0,70}\b(?:orders?|packages?|shipments?|parcels?|consignments?|awb|delivery)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:orders?|packages?|shipments?|parcels?|consignments?|awb)\b[\s\S]{0,90}\btrack(?:ing)?\b""", RegexOption.IGNORE_CASE),
        Regex("""download the factsheet for order|placing the order, download""", RegexOption.IGNORE_CASE),
        Regex("""\bnew order\b[\s\S]{0,90}Pincode|\border \(ID \d+\)[\s\S]{0,60}Pincode\b""", RegexOption.IGNORE_CASE),
        Regex("""\bshipment was sent\b|\bvide Blue Dart AWB\b""", RegexOption.IGNORE_CASE),
        Regex("""\bARRIVING\b[\s\S]{0,60}\b(?:shipment|package|delivery|deliver)\b|\barriving today\b[\s\S]{0,90}\b(?:order|package|delivery|deliver)\b""", RegexOption.IGNORE_CASE),
        Regex("""\borders? with\b[\s\S]{0,50}\bout for delivery\b|\bout for delivery\b[\s\S]{0,80}\b(?:delivery code|orders?|udaan|package|shipment)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:aapka|aap\s+ka)\s+order\b[\s\S]{0,80}\b(?:deliver ho chuka|deliver ho gaya|deliver ho)\b""", RegexOption.IGNORE_CASE),
        Regex("""\border\b[\s\S]{0,60}\bdeliver(?:ed|y)?\b[\s\S]{0,40}\bho\s+(?:chuka|gaya)\b""", RegexOption.IGNORE_CASE),
        Regex("""\baccepted (?:the )?order\b|\bnew order alert\b|\breceived a new order\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:orders?|parcel|package|shipment)\b[\s\S]{0,80}\bdelivered on time\b""", RegexOption.IGNORE_CASE),
        Regex("""\bmissed you while delivering\b|\bwhile delivering the\b[\s\S]{0,40}\bshipment\b""", RegexOption.IGNORE_CASE),
        Regex("""\bpayment for\b[\s\S]{0,60}\border\b[\s\S]{0,40}\bfailed\b""", RegexOption.IGNORE_CASE),
        Regex("""\bdeliver(?:ed|y|ing)?\b[\s\S]{0,90}\b(?:shipment|package|parcel|consignment|order)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:shipment|package|parcel|consignment|order)\b[\s\S]{0,90}\bdeliver(?:ed|y|ing)?\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:order\s+delivered!|you\s+received\s+an\s+order\s+\S+\s+worth|order\s+from\s+.+?\s+for\s+\d+\s+item\(s\)\s+of\s+value|payment\s+status\s*-\s*paid)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:short\s+supplies?|item\s+shortage|quantity\s+of\s+your\s+edited\s+items|will\s+not\s+be\s+supplied|delivery\s+completed|delivery\s+didn'?t\s+happen|being\s+returned\s+to)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:new\s+message\s+from\s+jiomart|membership\s+update\s+from\s+jiomart|delay\s+with\s+.+?shipment|delivery\s+didn'?t\s+happen)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:your\s+payment\s+for\s+\w+\s+order\s+\S+\s+was\s+not\s+completed|payment\s+for\s+.+?\s+order\b[\s\S]{0,60}\bfailed|order\s+was\s+not\s+completed)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:your\s+order\s+(?:id\s+)?\S+\s+of\s+value|order\s+order\s+id\s+\S+\s+of|has\s+been\s+successfully\s+delivered\s+by\s+our|order\s+id\s+\S+\s+of\s+value|payment\s+for\s+order\s+#?\S+\s+(?:failed|is\s+successful)|your\s+payment\s+of\b[\s\S]{0,60}\border\b[\s\S]{0,40}\bis\s+successful)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:order\s+(?:id|no\.?|#)?\s*\S+\s+is\s+(?:confirmed|placed|dispatched|delivered|cancelled|processed|getting\s+ready)|your\s+order\s+is\s+(?:confirmed|placed|dispatched|delivered|cancelled))\b""", RegexOption.IGNORE_CASE),

    )

    private val reminderNoiseRegexes = listOf(
        Regex("""\bwould be pulled from your account\b""", RegexOption.IGNORE_CASE),
        Regex("""\bwould be pulled\b[^.]{0,60}\b(?:account|a/c|bank)\b""", RegexOption.IGNORE_CASE),
        Regex("""ePayLater[^.]{0,120}\b(?:due hai|kaati jaegi|kat jaegi)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:amount|inr|rs\.?)\b[^.]{0,60}\bwill be pulled\b""", RegexOption.IGNORE_CASE),
        Regex("""\bbilled using ePayLater credit facility\b""", RegexOption.IGNORE_CASE),
    )

    private val promoNoiseRegexes = listOf(
        Regex("""\bcashback\b|\bcoupon\b|\bpromo\s*code\b|\bvoucher\b|\bgift\s*card\b|\bwelcome\s*gift\b|\bjoining\s*fees?\b|\bannual\s*fee\b|\breward\s*points?\b|\bloyalty\s*points?\b""", RegexOption.IGNORE_CASE),
        Regex("""\bpre[-\s]?approved\b|\bpre[-\s]?qualified\b|\beligib(?:le|ility)\b""", RegexOption.IGNORE_CASE),
        Regex("""\bapply\s+(?:now|today|before|online|here|for|and|at)\b|\bapply\s*:|\bto apply\b""", RegexOption.IGNORE_CASE),
        Regex("""\bavail\s+(?:now|this|the|offer|benefits?|up\s+to|an?\s+)|\bavail\s+your\b|\bavail\s+(?:a\s+)?loan\b|\bavail\s+offer\b""", RegexOption.IGNORE_CASE),
        Regex("""\blimited\s+(?:period|time|offer|quantities)\b|\bexclusive\s+(?:offer|wednesday|wednesday\s+offer)\b|\bspecial\s+offer\b|\bexclusive\s+offer\b|\bbest\s+value\s+offers?\b|\bspecial\s+recharge\s+offer\b""", RegexOption.IGNORE_CASE),
        Regex("""\bemi\s*(?:option|conversion|facility|feature|alert)\b""", RegexOption.IGNORE_CASE),
        Regex("""\bconvert\b[\s\S]{0,100}?\b(?:into|to)\s+(?:easy\s+|flexi\s*|manageable\s+|low[-\s]interest\s+(?:single\s+)?)?emis?\b""", RegexOption.IGNORE_CASE),
        Regex("""\bsplit\b[\s\S]{0,100}?\b(?:into|to)\s+(?:easy\s+|flexi\s*|manageable\s+)?emis?\b""", RegexOption.IGNORE_CASE),
        Regex("""\boutstanding\b[\s\S]{0,80}?\b(?:into|to|via|in)\s+(?:easy\s+|flexi\s*|manageable\s+|low[-\s]interest\s+)?emis?\b""", RegexOption.IGNORE_CASE),
        Regex("""\bpay\s+your\s+credit\s+card\s+outstanding\s+via\s+emi\b|\boutstanding\s+conversion\s+to\s+emi\b|\bconverting\s+outstanding\s+dues?\s+to\s+emi\b|\bconvert\s+your\s+(?:trxn|transaction)\b[\s\S]{0,70}\bto\s+flexipay\b""", RegexOption.IGNORE_CASE),
        Regex("""\bflexi\s*pay\b|\bflexipay\b|\bbalance\s+transfer\b|\bmanageable\s+emis?\b|\beasy\s+emis?\b""", RegexOption.IGNORE_CASE),
        Regex("""\bpersonal\s+loan\b|\bbusiness\s+loan\b|\bhome\s+loans?\s+now\b|\bloan\s+offer\b|\bloan\s+(?:upto|up\s+to)\b|\baccess\s+loan\b|\bavail\s+(?:a\s+)?loan\b|\bget\s+(?:a\s+)?(?:business\s+|personal\s+|home\s+)?loan\b|\bloan\s+of\s+rs\b|\binstant\s+(?:cash\s+)?loan\b|\bpersonal\s+loan\s+of\b|\bhome\s+loan\b""", RegexOption.IGNORE_CASE),
        Regex("""\bcredit\s+limit\b|\binstant\s+cash\b|\bcash\s+up\s+to\b""", RegexOption.IGNORE_CASE),
        Regex("""\brecharge\s+(?:now|with|smart|today)\b|\bplan\s+(?:is\s+)?expir|\bplan\s+valid\s+till\b|\bvalidity\s+is\s+till\b|\bunlimited\s+(?:calls|5g|local)\b|\bdata\s+loan\b""", RegexOption.IGNORE_CASE),
        Regex("""\bdownload\s+(?:the\s+)?(?:app|myjio|my\s+jio|vi\s+app)\b|\bvisit\s+myjio\b|\bdial\s+\*[\d*#]+#""", RegexOption.IGNORE_CASE),
        Regex("""\bT&C\b|\bterms\s+(?:&|and)\s+conditions?\b|\bto\s+unsubscribe\b|\breply\s+stop\b|\bwin\s+(?:up\s+to|gold|rs)\b|\bchance\s+to\s+win\b|\bscratch\s+card\b""", RegexOption.IGNORE_CASE),
        Regex("""\bdiscount\b|%\s*off\b|\boffer\b|\boffers\b|\bdeal\b|\bdeals\b|\bmega\s+deal\b|\bsale\b|\bbonus\b|\bfree\s+(?:gift|data|subscription|membership|trial)\b|\binstant\s+discount\b|\bextra\s+off\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:convert|turn|split)\b[\s\S]{0,100}?\b(?:into|to)\s+(?:easy\s+|flexi\s*|manageable\s+|structured\s+|simple\s+|low[-\s]interest\s+(?:single\s+)?)?emis?\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:outstanding|dues?|bill|spends?|purchase|transaction|trxn)\b[\s\S]{0,90}?\b(?:into|to|via|in)\s+(?:easy\s+|flexi\s*|manageable\s+|structured\s+|simple\s+)?emis?\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:pay|paid)\s+(?:via|in|through|using)\s+emis?\b|\bemi-?eligible\b|\bflexipay\b|\bsplitnpay\b|easy\s+monthly\s+installments?|\bmanage\s+your\b[\s\S]{0,50}\boutstanding\b|\bpay\s+via\s+emi\b|\bconvert\s+now\b|\bconvert\s+in\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:personal|business|home|used\s+car|car|gold|instant)\s+loans?\b|\bpre-?approved\b|\bpre-?qualified\b|\beligib(?:le|ility)\b|\bloan\s+offers?\b|\bapply\s+(?:now|online|today|here|for|and|at)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:add-?on\s+credit\s+card|credit\s+card\s+loan|loan\s+on\s+credit\s+card|loan\s+against\s+credit\s+card|loan\s+request|loan\s+application)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:access\s+(?:to\s+)?funds|collect\s+your\s+funds|get\s+funds|funds?\s+(?:of\s+|up\s+to\s+|upto\s+)|quick\s+access\s+to\s+funds|zero\s+documentation|no\s+paperwork|fully\s+digital|disburs(?:ed|al)\b)""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:processing\s+fee|processing\s+fees|interest\s+rate\b[\s\S]{0,40}\b(?:reduced|dropped|lowered|revised|waived)|fees?\s+(?:and\s+charges?|on\s+your\s+\w+\s+card)\s+[\s\S]{0,30}\brevis|revised\s+(?:fees|charges|interest|late\s+payment|minimum\s+amount)|fixed\s+deposit|fd\s+rates?|term\s+deposit|invest\s+in\s+fd|open\s+fd|fd\s+@|ppf\s+account|save\s+tax|corporate\s+fds?)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:apply\s+now|apply\s+online|apply\s+today|apply\s+here|click\s+here\s+to\s+apply|to\s+apply|start\s+now|get\s+it\s+now|join\s+today|sign\s+up|order\s+now|shop\s+now|claim\s+now|redeem\s+now|download\s+(?:now|the|free|our|and\s+install)|try\s+now|upgrade\s+now|login\s+now|register\s+now|know\s+more|to\s+know\s+more|explore\s+(?:now|the)|view\s+details|check\s+now|tap\s+here|click\s+(?:here|to)\b|enquire\s+now|enroll\s+now|buy\s+now|save\s+now|avail\s+now|grab\s+now|watch\s+now|play\s+now|listen\s+now|subscribe\s+now|discover\s+now|get\s+started|hurry|don'?t\s+miss|missed\s+out\s+on|avail\s+(?:this|the|offer|benefits?|up\s+to|an?\s+)|open\s+(?:a|your)\s+(?:ppf|digital|current|savings)\s+account|book\s+now|invest\s+now|recharge\s+now|join\s+now|register\s+at|book\s+your)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:reward\s*points?|bonus\s+reward|cashback|vouchers?|gift\s*cards?|joining\s+fee|annual\s+fee|milestone\s+spends?|welcome\s+gift|exclusive\s+benefits?|privileges|unlock\s+benefits?|loyalty|e-?vouchers?|brand\s+discount|exclusive\s+offer|limited\s+period|limited\s+time|special\s+offer|best\s+value\s+offers?|shop\s+your\s+heart\s+out|spin\s+the\s+wheel)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:jiomart\s+partner|jiomart\s+kirana|jiomart\s+partnership|rishta\s+payout|jiopos|pos\s+chalao|new\s+message\s+from\s+jiomart|membership\s+update\s+from\s+jiomart|alphonso\s+mangoes|devgad|kirana\s+partner|margin\s+on|available\s+on\s+(?:udaan|jiomart)|products?\s+(?:are\s+)?now\s+available|super\s+store\s+program|udaan\s+coins?\s+worth|place\s+order\s+before|special\s+.*\s+insurance\s+policy|protect\s+yourself\s+with)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:new\s+kotak|kotak\s+mobile\s+banking\s+app|kotak\s+app|upgrade\s+to\s+the\s+new|manage\s+your\s+(?:cards?|credit\s+card|accounts?)|track\s+(?:spends?|transactions)|set\s+limits?|instant\s+support|try\s+now|discover\s+now|experience\s+the|explore\s+the|download\s+rbl|mycard\s+app|rbl\s+mycard\s+app|manage\s+your\s+credit\s+card|pay\s+bills?\s*&?\s*more|axis\s+mobile|open\s+an\s+axis\s+bank|digital\s+current\s+account|pay\s+utility|bills\s+waiting|secure\s+competitive\s+returns|online\s+fds?|fd\s+(?:@|is\s+due|rates?)|save\s+tax|priority\s+sector|udyam\s+registration|mydesign|myimage|moments\s+on\s+your\s+card|whatsapp\s+banking|one\s+app|all\s+banking\s+needs|banking\s+made|access\s+your\s+.*account\s+from\s+home|chat\s+with\s+(?:rbl|us)|customers\s+can\s+opt\s+in\s+for\s+payment\s+deferral|deferral|moratorium|restructure|switch\s+on\s+card|switch\s+off|stay\s+home|stay\s+safe|we\s+miss\s+you|miss\s+you|digital\s+kyc|check\s+your\s+credit\s+score|credit\s+score\s+for\s+free|check\s+your\s+credit\s+limit)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:whatsapp\s+banking|send\s+['"]?hi['"]?\s+to|give\s+a\s+missed\s+call|download\s+(?:the\s+)?(?:new\s+)?(?:kotak|axis|rbl|sbi|hdfc|icici|indusind|yes|paytm|phonepe|scapia|mycard|myjio|airtel)\w*\s*(?:app)?|one-?stop(?:-solution)?|new\s+kotak\s+app|new\s+kotak\s+bank\s+app|talk\s+to\s+our\s+experts?|get\s+a\s+callback|card\s+experts|know\s+more\s+about\s+emi|invest\s+and\s+save|fixed\s+deposit\s+interest\s+rates?|fd\s+or\s+rd|recharge\s+smart|unlock\s+unlimited)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:health\s+insurance\s+plan|personal\s+accident|term\s+life|insurance\s+cover|premium\s+starting|cover\s+your\s+family|protect\s+your\s+family|buy\s+health|buy\s+insurance|open\s+(?:a|your)\s+(?:bank|savings|zero\s+balance)\s+account|open\s+a\s+zero\s+balance|digital\s+savings|apply\s+for\s+a|credit\s+card\s+application|add-?on|upgrade\s+your\s+card|card\s+protection|insurance\s+policy\s+brought\s+to\s+you|insurance\s+policy\s+at\s+a\s+very\s+affordable)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:checkup|check-?up|full-?body|consultation|admission|admissions|webinar|scholarship|crash\s+course|coaching|entrance|olympiad|workshop|certificate\s+course|degree\s+(?:in|program)|placement\s+assist|online\s+course|live\s+classes)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:click\s+here|click\s+to|tap\s+here|tap\s+to|your\s+(?:free|exclusive|special)\b|upgrade\s+to|apply\s+online|register\s+now)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:recharge\s+now|recharge\s+to\s+continue|recharge\s+without\s+losing|pack\s+ends|plan\s+expir|data\s+quota|enjoy\s+unlimited|unlimited\s+calls|free\s+data|free\s+rewards?|unclaimed\s+rewards?|welcome\s+bonus|hellotunes?|caller\s*tunes?|myjio|my\s+jio|vi\s+app|airtel\s+thanks\s+app|xstream|hotstar|sonyliv|prime\s+video|free\s+movies?|free\s+entertainment|watch\s+now|stream\s+content|silver\s+star|internet\s+security|credit\s+score\s+for\s+free)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:download\s+(?:the\s+|our\s+)?(?:app|mobile\s+app|new\s+app)|install\s+(?:the\s+|our\s+)?app|rate\s+us|share\s+your\s+(?:feedback|experience)|send\s+your\s+feedback|feedback\s+at|feedback\s+of)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:paid\s+using\s+paytm|paytm\s+first\s+games|bonus\s+account|sign\s+up\s+for|join\s+today|register\s+free|enroll\s+now|enrol\s+now|claim\s+your|claim\s+now|redeem\s+your|redeem\s+now|download\s+now|subscribe\s+to|avail\s+the\s+benefits?|book\s+your\s+slot|schedule\s+a\s+visit)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:gold\s+rate|win\s+(?:gold|prize|cash)|scratch\s+card|cash\s+prize|lucky\s+draw|contest|quiz|astro|kundli|pandit|horoscope|astrology|recharge\s+coupon|refer\s*&\s*earn|refer\s+and\s+earn|invite\s+friends|earn\s+extra)\b""", RegexOption.IGNORE_CASE),

        Regex("""\b(?:milestone|bonus\s+reward\s+points?|earn\s+additional|spends?\s+of\b[\s\S]{0,40}?\bor\s+more\s+till)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:check\s+your\s+summary|chat\s+with\s+rbl\s*cares|chat\s+with\s+rbl|download\s+statements?|make\s+.*\s+bill\s+payment\s+via|pay\s+using\s+debit\s+card/ui|view\s+your\s+monthly\s+statement)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:moneytap|financial\s+back-?up|extra\s+cash\s+of|borrow\s+(?:any\s+amount|extra\s+cash|money)|get\s+approved\s+for\s+a\s+credit\s+line|credit\s+line)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:junglee\s+rummy|prize\s+pool|entry\s+fees|win\s+now|knockout\s+loot)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:check\s+your\s+emi\s+card\s+status|emi\s+card\s+status|bajaj\s+finserv\s+health|aarogya\s+care|medical\s+insurance|health\s+insurance\s+of|protect\s+your\s+credit/debit\s+card|unauthori[sz]ed\s+transactions\s+upto|annual\s+fee\s+alert|available\s+emi\s+network\s+card\s+limit|no\s+time\s+to\s+visit)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:own\s+a\s+home|cidco\s+homes|home\s+loan\s+t&cs|rupay\s+card\s+summer\s+offer|refer\s*&?\s*earn|refer\s+and\s+earn|recharge\s+coupons?|airtel\s+auto-?pay|put\s+your\s+recharges\s+on\s+automatic)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:tata\s+neu|neu\s+coins|milestone\s+benefits|extra\s+days\s+validity|enjoy\s+extra\s+days|total\s+validity|available\s+loan\s+limit|loan\s+limit\s+is|enhanced\s+limit|get\s+waiver|use\s+card\s+and\s+get\s+waiver)\b""", RegexOption.IGNORE_CASE),

        Regex("""\b(?:investing\s+just|will\s+earn\s+you|to\s+invest,?\s*click|donate\s+securely|pm\s+cares|fight\s+covid|spending\s+gets\s+rewarding|india\s?lends|confirm\s+your\s+eligibility|apply\s+now\s*!|check\s+your\s+eligibility)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:complete\s+kyc\s+now|complete\s+the\s+kyc|complete\s+kyc|can\s+be\s+credited\s+with|credited\s+in\s+(?:your\s+)?(?:loan|bonus)\s+a/c|ready\s+to\s+credited|submit\s+details\s+for\s+disbursal|activate\s+now|your\s+loan\s+up\s+to|top-?up\s+loan|tax\s+benefit\s+by\s+investing|guaranteed\s+return|double\s+your\s+money)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:congratulations!?\s+your\s+mobikwik\s+zip\s+account|mobikwik\s+zip\s+account\s+can\s+be\s+credited|can\s+be\s+credited\s+in\s+your\s+account|availability\s+of\s+funds|credit\s+line\s+offer|personal\s+loan\s+on\s+your\s+kotak|entitled\s+to\s+a\s+pre-?approved)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:airtel\s+wi-?fi\s+plans?\s+starting|starting\s+at\s+just|available\s+at\s+a\s+very\s+affordable|book\s+now|plan\s+starting\s+at|subscribe\s+now|get\s+free\s+router|free\s+installation|hd\s+box\s+at)\b""", RegexOption.IGNORE_CASE),

        Regex("""\b(?:rewards?\s+on\s+every|earn\s+\d+\s+points|apply\s+now\s*!|india\s?lends|confirm\s+your\s+eligibility|check\s+your\s+eligibility|explore\s+our|know\s+your\s+eligibility|get\s+approved|approved\s+for\s+a\s+credit\s+line|receive\s+unlimited|international\s+roaming\s+packs?|stay\s+connected\s+on\s+your\s+existing\s+airtel)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:airtel\s+wi-?fi\s+plans?\s+starting|starting\s+at\s+just|available\s+at\s+a\s+very\s+affordable|plan\s+starting\s+at|subscribe\s+now|get\s+free\s+router|free\s+installation|hd\s+box\s+at|book\s+now)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:top\s+spender|get\s+a\s+chance\s+to\s+meet|rewards\s+and\s+benefits|exclusive\s+benefits|apply\s+now|act\s+now|avail\s+the\s+offer|grab\s+the\s+offer|limited\s+period\s+offer|win\s+a\s+chance|sweepstakes?)\b""", RegexOption.IGNORE_CASE),

    )

    fun isNonTransaction(body: String): Boolean = classify(sender = null, body = body) != null

    /**
     * DLT promotional headers end in `-P`. Only that suffix is ignored outright;
     * numeric short codes still go through the normal content checks so an
     * unknown sender with transaction-looking wording reaches review.
     */
    fun isPromotionalSender(sender: String): Boolean =
        sender.trim().endsWith("-P", ignoreCase = true)

    fun isNonTransaction(sender: String?, body: String): Boolean = classify(sender, body) != null

    /** Public money-event check used by the notification privacy gate. */
    fun looksLikeMoneyEvent(body: String): Boolean = isMoneyEvent(RulesEngine.normalize(body))

    /**
     * Returns why an SMS is definitely not a reviewable transaction, or null
     * when it should stay in the queue. Legacy checks keep reason [TriageReason.AUTO].
     */
    fun classify(sender: String?, body: String): TriageReason? {
        val header = sender?.takeIf { it.isNotBlank() }?.let { RulesEngine.headerOf(it) }
        if (header != null && header in nonTransactionSenders) return TriageReason.AUTO
        val clean = RulesEngine.normalize(body)
        val telecomNoise = telecomNoiseRegex.containsMatchIn(clean) && !hasMoneyOrDueCue(clean)
        val promoNoise = promoMarketingRegex.containsMatchIn(clean) &&
            !hasStrongTransactionCue(clean) &&
            !dueObligationRegex.containsMatchIn(clean)
        val balanceNoise = balanceEnquiryRegex.containsMatchIn(clean) &&
            !moneyMovementRegex.containsMatchIn(clean) &&
            !dueObligationRegex.containsMatchIn(clean)
        if (nonTransactionRegex.containsMatchIn(clean) ||
            balanceNoise ||
            telecomNoise ||
            promoNoise ||
            isUnsolicitedLoanOffer(clean) ||
            failedPaymentRegex.containsMatchIn(clean)
        ) {
            return TriageReason.AUTO
        }
        // Bank alerts often carry a loan/offer cross-sell; a masked account means a real alert.
        if (!maskedAccountRegex.containsMatchIn(clean) &&
            (clearPromoRegex.containsMatchIn(clean) || extraClearPromoRegexes.any { it.containsMatchIn(clean) })
        ) {
            return TriageReason.PROMO
        }
        if (clearServiceRegex.containsMatchIn(clean)) return TriageReason.SERVICE
        if (codOrderConfirmationRegex.containsMatchIn(clean)) return TriageReason.ORDER
        if (isMoneyEvent(clean)) return null
        // An EMI pitch is only a promo when it names no concrete due date; real card bills do.
        if (emiOfferPromoRegexes.any { it.containsMatchIn(clean) } && !concreteDateRegex.containsMatchIn(clean)) {
            return TriageReason.PROMO
        }
        if (ReviewSuggester.isProtectedDueReminder(clean)) return null
        if (statsNoiseRegexes.any { it.containsMatchIn(clean) }) return TriageReason.STATS
        if (serviceNoiseRegexes.any { it.containsMatchIn(clean) }) return TriageReason.SERVICE
        if (orderUpdateRegexes.any { it.containsMatchIn(clean) }) return TriageReason.ORDER
        if (reminderNoiseRegexes.any { it.containsMatchIn(clean) }) return TriageReason.REMINDER
        if (promoNoiseRegexes.any { it.containsMatchIn(clean) }) return TriageReason.PROMO
        return null
    }
}
