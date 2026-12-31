package app.track.core.parser

/**
 * Local merchant-name → category mapping (offline replacement for server-assisted
 * categorization). Assigns a stable category label to every parsed transaction:
 * hard transaction semantics first (statements, refunds, transfers, bills, cash),
 * then a learned merchant preference for ordinary spends, then merchant-keyword
 * matching on the POS name. Unknown merchants stay Uncategorized — never guessed.
 */
object Categories {
    const val CASH = "Cash"
    const val FOOD = "Food & Dining"
    const val GROCERIES = "Groceries"
    const val SHOPPING = "Shopping"
    const val MEDICAL = "Medical & Health"
    const val TRANSPORT = "Transport"
    const val FUEL = "Fuel"
    const val UTILITIES = "Bills & Utilities"
    const val ENTERTAINMENT = "Entertainment"
    const val TRAVEL = "Travel & Hotels"
    const val EDUCATION = "Education"
    const val INSURANCE = "Insurance"
    const val EMI = "EMI"
    const val INVESTMENT = "Investment"
    const val TRANSFERS = "Transfers"
    const val SELF_TRANSFER = "Self Transfer"
    const val CREDITS = "Credits"
    const val SALARY = "Salary"
    const val INTEREST = "Interest"
    const val REIMBURSEMENT = "Reimbursement"
    const val REWARDS = "Rewards"
    const val LOAN = "Loan"
    const val INVESTMENT_RETURNS = "Investment Returns"
    const val REFUND = "Refund"
    const val INCOME = "Income"
    const val UNCATEGORIZED = "Uncategorized"

    private val spendCategories = listOf(
        CASH, FOOD, GROCERIES, SHOPPING, MEDICAL, TRANSPORT, FUEL, UTILITIES,
        ENTERTAINMENT, TRAVEL, EDUCATION, INSURANCE, EMI, INVESTMENT, TRANSFERS,
        SELF_TRANSFER,
    )
    private val creditCategories = listOf(
        CREDITS, SALARY, INTEREST, REIMBURSEMENT, REWARDS, LOAN,
        INVESTMENT_RETURNS, REFUND, INCOME, SELF_TRANSFER,
    )
    private val creditCategorySet = creditCategories.toSet()

    fun all(): List<String> = (spendCategories + creditCategories + UNCATEGORIZED).distinct()

    fun spend(): List<String> = spendCategories

    fun credit(): List<String> = creditCategories

    private enum class Mode { TOKEN, SUBSTRING }

    private data class Rule(
        val keyword: String,
        val category: String,
        val mode: Mode = Mode.SUBSTRING,
    )

    private fun sub(keyword: String, category: String) = Rule(keyword, category)

    private fun token(keyword: String, category: String) = Rule(keyword, category, Mode.TOKEN)

    // Short or generic words are TOKEN-matched so "lic" cannot hit "Slice" and
    // "mall" cannot hit "small". Distinctive brand names stay SUBSTRING-matched.
    private val spendRules: List<Rule> = listOf(
        // Food & Dining
        sub("swiggy", FOOD), sub("zomato", FOOD), sub("dominos", FOOD),
        sub("domino", FOOD), sub("pizza", FOOD), sub("mcdonald", FOOD),
        token("mcd", FOOD), sub("kfc", FOOD), sub("burger", FOOD),
        sub("starbucks", FOOD), sub("cafe coffee day", FOOD), token("ccd", FOOD),
        token("restaurant", FOOD), token("bakery", FOOD), sub("lapinoz", FOOD),
        sub("faasos", FOOD), sub("behrouz", FOOD), sub("wow momo", FOOD),
        sub("hungerbox", FOOD), sub("jubilant", FOOD), token("chicken", FOOD),
        sub("biryani", FOOD), token("dhaba", FOOD), token("food", FOOD),
        token("cafe", FOOD), token("coffee", FOOD), sub("licious", FOOD),
        sub("freshmenu", FOOD), sub("box8", FOOD), sub("eatfit", FOOD),
        sub("third wave", FOOD), sub("blue tokai", FOOD), sub("chaayos", FOOD),
        sub("haldiram", FOOD), sub("bikanervala", FOOD), sub("uber eats", FOOD),
        sub("coca cola", FOOD), token("juice", FOOD), token("snacks", FOOD),
        token("idli", FOOD), sub("annapoorna", FOOD),

        // Groceries
        sub("blinkit", GROCERIES), sub("zepto", GROCERIES), sub("bigbasket", GROCERIES),
        sub("grofers", GROCERIES), sub("dmart", GROCERIES), sub("d mart", GROCERIES),
        sub("instamart", GROCERIES), token("supermarket", GROCERIES),
        sub("grocery", GROCERIES), token("vegetable", GROCERIES), sub("kirana", GROCERIES),
        sub("jiomart", GROCERIES), token("milk", GROCERIES), sub("reliance fresh", GROCERIES),
        sub("reliance smart", GROCERIES), sub("more supermarket", GROCERIES),
        sub("star bazaar", GROCERIES), sub("lulu hypermarket", GROCERIES),
        sub("natures basket", GROCERIES), sub("general store", GROCERIES),
        sub("metro cash and carry", GROCERIES), sub("spices", GROCERIES),

        // Shopping
        sub("amazon", SHOPPING), sub("flipkart", SHOPPING), sub("myntra", SHOPPING),
        sub("ajio", SHOPPING), sub("meesho", SHOPPING), sub("nykaa", SHOPPING),
        sub("shein", SHOPPING), sub("firstcry", SHOPPING), sub("pepperfry", SHOPPING),
        sub("urbanic", SHOPPING), sub("reliance digital", SHOPPING), sub("croma", SHOPPING),
        sub("vijay sales", SHOPPING), sub("snapdeal", SHOPPING), token("shopping", SHOPPING),
        token("bata", SHOPPING), token("nike", SHOPPING), sub("adidas", SHOPPING),
        token("puma", SHOPPING), token("mall", SHOPPING), sub("bookstore", SHOPPING),
        sub("apollo tyres", SHOPPING), sub("indigo paints", SHOPPING),
        sub("cycle", SHOPPING), sub("jewell", SHOPPING), sub("fashion", SHOPPING),
        token("shop", SHOPPING), token("stores", SHOPPING),
        token("furniture", SHOPPING), token("furnishers", SHOPPING),
        token("furnishing", SHOPPING), token("interiors", SHOPPING),
        token("hardware", SHOPPING), token("electricals", SHOPPING),
        token("garments", SHOPPING), token("textiles", SHOPPING),
        token("saree", SHOPPING), token("sarees", SHOPPING),
        token("electronics", SHOPPING), token("appliances", SHOPPING),
        sub("zudio", SHOPPING),

        // Medical & Health
        sub("pharmacy", MEDICAL), sub("medplus", MEDICAL), sub("1mg", MEDICAL),
        sub("netmeds", MEDICAL), sub("pharmeasy", MEDICAL), token("hospital", MEDICAL),
        token("clinic", MEDICAL), sub("diagnostic", MEDICAL), sub("lal path", MEDICAL),
        token("medical", MEDICAL), token("health", MEDICAL), sub("cult fit", MEDICAL),
        token("gym", MEDICAL), sub("apollo pharmacy", MEDICAL), sub("apollo hospital", MEDICAL),
        sub("drugstore", MEDICAL), sub("dentist", MEDICAL), sub("dental", MEDICAL),
        token("chemist", MEDICAL), sub("wellness forever", MEDICAL),

        // Transport
        sub("uber", TRANSPORT), token("ola", TRANSPORT), sub("rapido", TRANSPORT),
        sub("irctc", TRANSPORT), sub("indian railways", TRANSPORT), sub("redbus", TRANSPORT),
        sub("abhibus", TRANSPORT), sub("ksrtc", TRANSPORT), sub("bmtc", TRANSPORT),
        token("dtc", TRANSPORT), token("metro", TRANSPORT), sub("namma yatri", TRANSPORT),
        token("taxi", TRANSPORT), sub("auto fare", TRANSPORT), sub("mazi tmt", TRANSPORT),
        sub("fastag", TRANSPORT), token("toll", TRANSPORT), token("parking", TRANSPORT),
        token("railway", TRANSPORT), sub("municipal transport", TRANSPORT),
        sub("nmmt", TRANSPORT), token("depot", TRANSPORT), token("bus", TRANSPORT),
        sub("parkplus", TRANSPORT), token("chalo", TRANSPORT),

        // Fuel
        token("petrol", FUEL), token("diesel", FUEL), token("fuel", FUEL),
        sub("indian oil", FUEL), sub("bharat petroleum", FUEL),
        sub("hindustan petroleum", FUEL), sub("hp petrol", FUEL),
        sub("gas station", FUEL), token("cng", FUEL),

        // Bills & Utilities
        sub("torrent power", UTILITIES), token("electricity", UTILITIES),
        sub("msedcl", UTILITIES), sub("mseb", UTILITIES), sub("tata power", UTILITIES),
        sub("bescom", UTILITIES), sub("bsnl", UTILITIES), sub("airtel", UTILITIES),
        token("jio", UTILITIES), sub("vodafone idea", UTILITIES),
        token("broadband", UTILITIES), sub("act fibernet", UTILITIES),
        sub("hathway", UTILITIES), sub("excitel", UTILITIES), sub("tata play", UTILITIES),
        sub("dish tv", UTILITIES), token("d2h", UTILITIES), token("recharge", UTILITIES),
        sub("gas agency", UTILITIES), sub("lpg gas", UTILITIES), sub("bill pay", UTILITIES),
        sub("bill payment", UTILITIES), sub("bbps", UTILITIES), sub("bharat billpay", UTILITIES),
        sub("autopay bharat", UTILITIES), token("autopay", UTILITIES),
        token("municipal", UTILITIES),

        // Entertainment
        sub("netflix", ENTERTAINMENT), sub("prime video", ENTERTAINMENT),
        sub("amazon prime", ENTERTAINMENT), sub("hotstar", ENTERTAINMENT),
        sub("jiocinema", ENTERTAINMENT), sub("jio cinema", ENTERTAINMENT),
        sub("jiosaavn", ENTERTAINMENT), sub("sonyliv", ENTERTAINMENT),
        sub("zee5", ENTERTAINMENT), sub("spotify", ENTERTAINMENT),
        sub("youtube", ENTERTAINMENT), sub("gaana", ENTERTAINMENT),
        sub("wynk", ENTERTAINMENT), sub("bookmyshow", ENTERTAINMENT),
        token("pvr", ENTERTAINMENT), token("inox", ENTERTAINMENT),
        sub("dream11", ENTERTAINMENT), token("cinema", ENTERTAINMENT),
        token("game", ENTERTAINMENT), sub("playstation", ENTERTAINMENT),
        token("steam", ENTERTAINMENT), sub("google play", ENTERTAINMENT),
        token("movies", ENTERTAINMENT), token("theatre", ENTERTAINMENT),
        token("theater", ENTERTAINMENT), token("multiplex", ENTERTAINMENT),
        sub("insider", ENTERTAINMENT),

        // Travel & Hotels
        sub("oyo", TRAVEL), sub("makemytrip", TRAVEL), sub("goibibo", TRAVEL),
        sub("cleartrip", TRAVEL), sub("yatra", TRAVEL), sub("expedia", TRAVEL),
        sub("airbnb", TRAVEL), sub("indigo airlines", TRAVEL), sub("spicejet", TRAVEL),
        sub("vistara", TRAVEL), sub("air india", TRAVEL), sub("akasa", TRAVEL),
        token("hotel", TRAVEL), token("resort", TRAVEL), sub("treebo", TRAVEL),
        sub("fabhotels", TRAVEL), token("flight", TRAVEL), token("airline", TRAVEL),
        sub("easemytrip", TRAVEL), sub("easymytrip", TRAVEL), sub("ixigo", TRAVEL),
        token("hospitality", TRAVEL),
        sub("homestay", TRAVEL), token("tour", TRAVEL), token("tours", TRAVEL),
        sub("travels", TRAVEL),

        // Education
        sub("udemy", EDUCATION), sub("coursera", EDUCATION), sub("byju", EDUCATION),
        sub("unacademy", EDUCATION), sub("physics wallah", EDUCATION),
        sub("vedantu", EDUCATION), token("school", EDUCATION), token("college", EDUCATION),
        token("tuition", EDUCATION), sub("exam fee", EDUCATION),
        token("university", EDUCATION), sub("aakash institute", EDUCATION),
        sub("allen career", EDUCATION), sub("fiitjee", EDUCATION),

        // Insurance
        token("lic", INSURANCE), sub("hdfc life", INSURANCE),
        sub("icici prudential", INSURANCE), sub("policybazaar", INSURANCE),
        sub("star health", INSURANCE), sub("manipalcigna", INSURANCE),
        token("insurance", INSURANCE), sub("health insurance", INSURANCE),
        sub("tata aig", INSURANCE), sub("icici lombard", INSURANCE),
        sub("hdfc ergo", INSURANCE), sub("acko", INSURANCE), sub("go digit", INSURANCE),
        sub("new india assurance", INSURANCE), sub("sbi life", INSURANCE),
        sub("max life", INSURANCE), sub("bajaj allianz", INSURANCE),

        // EMI
        token("emi", EMI), sub("bajaj finance", EMI), sub("bajaj finserv", EMI),
        sub("hdb financial", EMI), sub("tata capital", EMI), sub("loan emi", EMI),

        // Investment
        sub("zerodha", INVESTMENT), sub("groww", INVESTMENT), sub("upstox", INVESTMENT),
        sub("indmoney", INVESTMENT), sub("smallcase", INVESTMENT),
        sub("mutual fund", INVESTMENT), token("ppf", INVESTMENT), token("nps", INVESTMENT),
        sub("sip payment", INVESTMENT), sub("systematic investment", INVESTMENT),
        token("investment", INVESTMENT),

        // Cloud / workspace bills (not entertainment)
        token("aws", UTILITIES), sub("amazon web services", UTILITIES),
        sub("google cloud", UTILITIES), sub("google workspace", UTILITIES),
    )

    private val creditRules: List<Rule> = listOf(
        sub("salary credit", SALARY), token("salary", SALARY), token("payroll", SALARY),
        token("stipend", SALARY),
        sub("interest paid", INTEREST), sub("int pd", INTEREST), token("interest", INTEREST),
        token("reimbursement", REIMBURSEMENT), token("reimb", REIMBURSEMENT),
        sub("expense claim", REIMBURSEMENT),
        token("rewards", REWARDS), token("reward", REWARDS), token("cashback", REWARDS),
        sub("cash back", REWARDS),
        token("loan", LOAN), token("disbursal", LOAN), token("disbursement", LOAN),
        sub("investment returns", INVESTMENT_RETURNS), token("dividend", INVESTMENT_RETURNS),
        token("maturity", INVESTMENT_RETURNS), token("redemption", INVESTMENT_RETURNS),
        token("refund", REFUND),
    )

    // Longest keyword wins so "amazon prime" beats "amazon", "gas station" beats
    // "gas", and "health insurance" beats "health".
    private val sortedSpendRules = spendRules.sortedByDescending { it.keyword.length }
    private val sortedCreditRules = creditRules.sortedByDescending { it.keyword.length }

    private fun normalizePos(pos: String?): String? {
        val clean = pos?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
        return clean.replace(Regex("""[^\p{L}\p{M}a-z0-9 ]+"""), " ").replace(Regex("\\s+"), " ").trim()
    }

    private val upiTransportNoise = setOf(
        "upi", "p2a", "p2m", "p2p", "imps", "neft", "rtgs",
    )

    private val keyNoise = setOf(
        "upi", "pos", "imps", "neft", "payment", "pymt", "order",
        "ltd", "limited", "pvt", "private", "online",
    )

    private val honorificWords = setOf("mr", "ms", "mrs", "miss", "dr", "shri", "smt", "so", "sri")

    private val genericKeyWords = upiTransportNoise + keyNoise + honorificWords + setOf(
        "transfer", "transfers", "received", "receive", "send", "sent", "pay", "paym",
        "payments", "pur", "purchase", "debit", "credit", "card", "bank", "ac", "acc",
        "acct", "account", "no", "ref", "txn", "transaction", "trxn", "id", "to", "from",
        "by", "via", "for", "at", "on", "in", "of", "the", "and", "money", "fund", "funds",
        "self", "a", "i", "ii", "iii", "iv", "v", "x",
    )

    private val slashEnvelopePrefixes = setOf(
        "upi", "p2a", "p2m", "p2p", "imps", "neft", "rtgs", "pos", "payment", "pymt", "paym", "transfer",
    )
    private val purEnvelopePrefixes = setOf("pur", "purchase")
    private val trailingEnvelopeNoise = setOf("paym", "payment", "payments", "pay", "online", "upi", "pos", "txn")
    private val envelopeBankTokens = setOf(
        "hdfc", "icici", "sbi", "axis", "kotak", "idfc", "pnb", "boi", "canara", "union",
        "indusind", "federal", "rbl", "bandhan", "baroda", "bob", "hsbc", "citi", "amex", "slice",
    )
    private val vpaRegex = Regex("""[a-z0-9][a-z0-9._-]*@[a-z0-9][a-z0-9.-]*""")
    private val neftIfscRegex = Regex("""^(?:neft|imps|rtgs)[-/ ]([a-z]{4}0[a-z0-9]{6})[-/ ](.+)$""")
    private val ifscTokenRegex = Regex("""^[a-z]{4}0[a-z0-9]{6}$""")
    private val gatewayQHandleRegex = Regex("""^q\d{4,}$""")

    private fun isLongRefToken(token: String): Boolean =
        token.length >= 9 && token.all(Char::isDigit)

    private fun isMeaningfulKeyToken(token: String): Boolean =
        token.length >= 2 && !token.all(Char::isDigit) && token !in genericKeyWords

    private fun isUsableMerchantKey(key: String): Boolean {
        if (key.length < 3) return false
        val tokens = key.split(' ').filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return false
        return tokens.any { token ->
            token !in genericKeyWords &&
                token.length > 1 &&
                !(token.all(Char::isDigit) && token.length < 4)
        }
    }

    private fun legacyMerchantKeys(rawClean: String): List<String> {
        val rawTokens = rawClean.split(' ')
        // Strip leading UPI rail/ref envelope ("UPI/P2A/123456789012/Name") when a payee remains.
        val strippedLeading = run {
            var idx = 0
            while (idx < rawTokens.size && (rawTokens[idx] in upiTransportNoise || isLongRefToken(rawTokens[idx]))) {
                idx++
            }
            val rem = rawTokens.drop(idx)
            if (rem.isNotEmpty() && rem.joinToString(" ").length >= 3) rem else rawTokens
        }
        val clean = strippedLeading.joinToString(" ")
        val tokens = strippedLeading.toMutableList()
        while (tokens.size > 1 && tokens.first() in keyNoise) {
            if (tokens.drop(1).joinToString(" ").length < 4) break
            tokens.removeAt(0)
        }
        while (tokens.size > 1 && tokens.last() in keyNoise) {
            if (tokens.dropLast(1).joinToString(" ").length < 4) break
            tokens.removeAt(tokens.lastIndex)
        }
        val canonical = tokens.joinToString(" ").takeIf { it.length >= 3 } ?: clean
        return listOf(rawClean, clean, canonical).distinct()
    }

    private fun stripHonorifics(tokens: List<String>): List<String> {
        var start = 0
        while (start < tokens.size - 1 && tokens[start] in honorificWords) {
            // Keep the honorific when stripping it would leave only one meaningful
            // token: "Mr Sharma" and "Mrs Sharma" are different payees, while
            // "Mr Ravi Kumar" still equals "Ravi Kumar".
            if (tokens.drop(start + 1).count { isMeaningfulKeyToken(it) } <= 1) break
            start++
        }
        return tokens.drop(start)
    }

    private fun normalizedPayeePhrase(raw: String): String? {
        val clean = normalizePos(raw) ?: return null
        val tokens = stripHonorifics(clean.split(' ').filter { it.isNotEmpty() }).toMutableList()
        while (tokens.size > 1 && tokens.last() in trailingEnvelopeNoise) {
            tokens.removeAt(tokens.lastIndex)
        }
        if (tokens.isEmpty() || tokens.none { isMeaningfulKeyToken(it) }) return null
        return tokens.joinToString(" ").takeIf { it.length >= 3 }
    }

    private fun isGatewayVpaLocal(local: String): Boolean =
        local.startsWith("paytmqr") ||
            local.startsWith("bharatpe") ||
            gatewayQHandleRegex.matches(local) ||
            local.all(Char::isDigit)

    private fun isNoiseSegment(segment: String): Boolean {
        val norm = normalizePos(segment).orEmpty()
        if (norm.isEmpty()) return true
        if (norm in genericKeyWords || norm in slashEnvelopePrefixes || norm in purEnvelopePrefixes) return true
        val compact = norm.replace(" ", "")
        if (compact.all(Char::isDigit)) return true
        return ifscTokenRegex.matches(compact)
    }

    private fun isTrailingNoiseSegment(segment: String): Boolean {
        val norm = normalizePos(segment).orEmpty()
        val tokens = norm.split(' ').filter { it.isNotEmpty() }
        return tokens.isNotEmpty() && tokens.all { it in trailingEnvelopeNoise || it in genericKeyWords }
    }

    private fun isBankSegment(segment: String): Boolean {
        val tokens = segment.split(' ').filter { it.isNotEmpty() }
        return tokens.isNotEmpty() && tokens.all { it in envelopeBankTokens || it in genericKeyWords }
    }

    private fun envelopePayeeKeys(rawInput: String): List<String> {
        val results = ArrayList<String>()
        val vpaMatch = vpaRegex.find(rawInput)
        if (vpaMatch != null) {
            val handle = vpaMatch.value
            val local = handle.substringBefore('@')
            val domain = handle.substringAfter('@')
            if (isGatewayVpaLocal(local)) {
                results += "vpa:$local@$domain"
                if (local.all(Char::isDigit)) {
                    // Phone-number VPA: the same number on another PSP domain is the
                    // same payee. The domain-full handle above stays as a lookup key
                    // so rows learned under the old key still resolve.
                    results += "vpa:$local"
                }
            } else {
                val localKey = normalizedPayeePhrase(local.replace('.', ' ').replace('_', ' ').replace('-', ' '))
                if (localKey != null) results += localKey
            }
        }
        val neftMatch = neftIfscRegex.find(rawInput)
        if (neftMatch != null) {
            normalizedPayeePhrase(neftMatch.groupValues[2])?.let { results += it }
        }
        if (rawInput.any { it == '/' || it == '\\' }) {
            val parts = rawInput.split('/', '\\').map { it.trim() }.filter { it.isNotEmpty() }
            if (parts.size >= 2) {
                val firstNorm = normalizePos(parts.first()).orEmpty()
                val purEnvelope = firstNorm in purEnvelopePrefixes
                var start = if (purEnvelope) 1 else 0
                while (start < parts.size && isNoiseSegment(parts[start])) start++
                val remaining = parts.drop(start)
                    .map { normalizePos(it).orEmpty() }
                    .filter { it.isNotEmpty() }
                if (remaining.isNotEmpty()) {
                    if (purEnvelope) {
                        normalizedPayeePhrase(remaining.first())?.let { results += it }
                    } else {
                        val filtered = remaining.toMutableList()
                        while (filtered.size > 1 && isTrailingNoiseSegment(filtered.last())) {
                            filtered.removeAt(filtered.lastIndex)
                        }
                        val kept = filtered.filterIndexed { index, segment ->
                            !(index > 0 && isBankSegment(segment))
                        }
                        if (kept.isNotEmpty()) {
                            val joinedKey = normalizedPayeePhrase(kept.joinToString(" "))
                            if (joinedKey != null) results += joinedKey
                            if (kept.size > 1) {
                                val firstKey = normalizedPayeePhrase(kept.first())
                                if (firstKey != null && firstKey != joinedKey) results += firstKey
                            }
                        }
                    }
                }
            }
        }
        return results.distinct()
    }

    private fun canonicalPayeeKey(legacyCanonical: String, rawTokens: List<String>, rawInput: String): String? {
        var tokens = stripHonorifics(legacyCanonical.split(' ').filter { it.isNotEmpty() })
        // A trailing web suffix that came from a dot ("amazon.in", "shop.co.in")
        // is not part of the payee name; a spaced "in"/"com" stays untouched.
        val trimmedRaw = rawInput.trimEnd { !it.isLetterOrDigit() }
        val webSuffix = when {
            trimmedRaw.endsWith(".co.in") -> listOf("co", "in")
            trimmedRaw.endsWith(".in") -> listOf("in")
            trimmedRaw.endsWith(".com") -> listOf("com")
            else -> emptyList()
        }
        if (webSuffix.isNotEmpty() && tokens.size > webSuffix.size &&
            tokens.takeLast(webSuffix.size) == webSuffix &&
            tokens.dropLast(webSuffix.size).any { isMeaningfulKeyToken(it) }
        ) {
            tokens = tokens.dropLast(webSuffix.size)
        }
        if (tokens.any { isMeaningfulKeyToken(it) }) {
            return tokens.joinToString(" ").takeIf { it.length >= 3 }
        }
        val digitToken = (rawTokens + tokens).firstOrNull { it.length >= 3 && it.all(Char::isDigit) }
            ?: return null
        val suffix = digitToken.takeLast(4)
        val stem = tokens.filter { !it.all(Char::isDigit) }
        if (stem.isEmpty()) return null
        return (stem + suffix).joinToString(" ").takeIf { it.length >= 3 }
    }

    /**
     * Lookup keys for learned merchant behavior, most specific first. The last
     * entry is the canonical key used when learning a new correction. Keys made
     * only of rail/payment words are never returned (and never learned); a
     * generic transfer keeps only a masked numeric suffix when one is present, so
     * one account's "Transfer" answer cannot apply to another account.
     */
    fun merchantKeys(pos: String?): List<String> {
        val rawInput = pos?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return emptyList()
        val rawClean = normalizePos(pos)?.takeIf { it.length >= 3 } ?: return emptyList()
        val rawTokens = rawClean.split(' ')
        val legacyKeys = legacyMerchantKeys(rawClean)
        val envelopeKeys = envelopePayeeKeys(rawInput)
        val canonical = if (envelopeKeys.isNotEmpty()) {
            envelopeKeys.last()
        } else {
            canonicalPayeeKey(legacyKeys.lastOrNull() ?: rawClean, rawTokens, rawInput)
        }
        if (canonical == null || !isUsableMerchantKey(canonical)) return emptyList()
        val keys = LinkedHashSet<String>()
        for (key in legacyKeys) if (isUsableMerchantKey(key)) keys += key
        for (key in envelopeKeys.dropLast(1)) if (isUsableMerchantKey(key)) keys += key
        keys += canonical
        if (canonical.startsWith("vpa:")) {
            // The bare PSP domain ("paytm") must never be a standalone key for a
            // gateway/numeric handle: every such handle on that PSP would match.
            vpaRegex.find(rawInput)?.value?.substringAfter('@')?.let { keys.remove(it) }
        }
        return keys.toList()
    }

    /** Stable canonical lookup key for learned merchant → category mappings. */
    fun merchantKey(pos: String?): String? = merchantKeys(pos).lastOrNull()

    private fun ruleMatches(clean: String, rule: Rule): Boolean = when (rule.mode) {
        Mode.SUBSTRING -> clean.contains(rule.keyword)
        Mode.TOKEN -> Regex("(^| )${Regex.escape(rule.keyword)}( |$)").containsMatchIn(clean)
    }

    private fun merchantCategory(clean: String): String? {
        for (rule in sortedSpendRules) {
            if (ruleMatches(clean, rule)) return rule.category
        }
        return null
    }

    private fun creditCategory(clean: String?): String {
        if (clean == null) return CREDITS
        for (rule in sortedCreditRules) {
            if (ruleMatches(clean, rule)) return rule.category
        }
        return CREDITS
    }

    private val sliceSuffixes = setOf(
        "small", "fin", "finance", "card", "credit", "payments", "payment", "india",
    )

    /**
     * True when the POS names a payment aggregator/card issuer rather than a
     * merchant. These must never be keyword-matched as Insurance/Shopping.
     */
    fun isAggregatorMerchant(pos: String?): Boolean {
        val clean = normalizePos(pos) ?: return false
        val tokens = clean.split(' ')
        if (tokens.isEmpty()) return false
        return when (tokens.first()) {
            "slice" -> tokens.size <= 4 && tokens.drop(1).all { it in sliceSuffixes }
            "cred", "paytm", "phonepe", "gpay", "bhim", "mobikwik", "freecharge" ->
                tokens.size <= 2
            "google", "amazon" -> tokens.size <= 3 && tokens.getOrNull(1) == "pay"
            else -> false
        }
    }

    private val ordinarySpendTypes = setOf(
        "upi", "credit_card", "debit_card", "imps", "wallet", "payment", "gift_card",
    )

    private fun isCash(clean: String?): Boolean {
        if (clean == null) return false
        val tokens = clean.split(' ')
        return tokens.any { it == "atm" } ||
            clean.contains("cash wdl") ||
            clean.contains("cash withdrawal") ||
            clean.contains("withdraw")
    }

    private fun hardCategory(
        transactionType: String?,
        transactionCategory: String?,
        smsType: String?,
    ): String? {
        if (smsType == "statement") return UTILITIES
        when (transactionCategory) {
            "refund" -> return REFUND
            "unconfirmed", "informational" -> return UNCATEGORIZED
            "salary" -> return SALARY
            "interest" -> return INTEREST
            "reimbursement" -> return REIMBURSEMENT
            "rewards" -> return REWARDS
            "loan", "loan_disbursal" -> return LOAN
            "investment" -> return INVESTMENT
            "investment_returns" -> return INVESTMENT_RETURNS
        }
        when (transactionType) {
            "card_bill_payment", "internal_transfer" -> return TRANSFERS
            "bill_pay" -> return UTILITIES
        }
        return null
    }

    /**
     * [learnedCategory] is a user's merchant preference. It applies only to
     * ordinary merchant spends and never overrides refund/credit/transfer/bill/
     * statement/cash semantics.
     */
    fun assign(
        pos: String?,
        transactionType: String?,
        transactionCategory: String?,
        smsType: String?,
        learnedCategory: String? = null,
        body: String? = null,
    ): String {
        hardCategory(transactionType, transactionCategory, smsType)?.let { return it }

        val clean = normalizePos(pos)
        if (transactionType == "upi_credit" || transactionType == "credit") {
            if (hasSelfFundTransferCue(pos, body)) return SELF_TRANSFER
            if (learnedCategory != null && learnedCategory in creditCategorySet) return learnedCategory
            return creditCategory(clean)
        }
        if (isCash(clean)) return CASH
        if (clean != null) {
            if (transactionType in personTransferTypes &&
                transactionCategory !in setOf("autopay", "upcoming") &&
                isCardRepaymentOrOwnAccountFunding(clean)
            ) {
                return SELF_TRANSFER
            }
            if (isAggregatorMerchant(clean)) return TRANSFERS
            if (learnedCategory != null &&
                learnedCategory != UNCATEGORIZED &&
                transactionType in ordinarySpendTypes
            ) {
                return learnedCategory
            }
            merchantCategory(clean)?.let { return it }
            if (clean.contains("withdraw")) return CASH
        }
        if (body != null &&
            transactionType in personTransferTypes &&
            transactionCategory !in setOf("autopay", "upcoming")
        ) {
            if (clean == null && hasTransferCue(body)) return TRANSFERS
            if (clean != null && isPersonLikePayee(clean)) return TRANSFERS
        }
        return UNCATEGORIZED
    }

    /** True when the POS names a known merchant/biller or an aggregator/card issuer. */
    fun isKnownMerchant(pos: String?): Boolean {
        val clean = normalizePos(pos) ?: return false
        return isAggregatorMerchant(clean) || merchantCategory(clean) != null
    }

    private fun hasSelfFundTransferCue(pos: String?, body: String?): Boolean =
        pos?.contains("selfft", ignoreCase = true) == true ||
            body?.contains("selfft", ignoreCase = true) == true

    private val personTransferTypes = setOf("upi", "imps", "payment")

    private val transferCues = Regex(
        """\b(sent|transfer|transferred|remitted|imps|neft|rtgs)\b""",
        RegexOption.IGNORE_CASE,
    )

    private fun hasTransferCue(body: String?): Boolean =
        body != null && transferCues.containsMatchIn(body)

    private val cardRepaymentRegex = Regex(
        """(?:\bcredit\s+card\b|\bcredit\s+car$|\bcredit\s+ca$|\bcard\s+bill\b|\bcard\s+bil$|\bcard\s+payment\b|\bscapia\b|\bfund\s+[a-z0-9 ]{2,24}\s+acco(?:unt)?\b)""",
    )

    private fun isCardRepaymentOrOwnAccountFunding(clean: String): Boolean {
        val stripped = clean
            .replace(Regex("""^(?:upi\s+|p2[amp]\s+|\d{9,}\s+)+"""), "")
            .trim()
        return cardRepaymentRegex.containsMatchIn(stripped)
    }

    // A shop can still be named like a person; these words are the first defence.
    // Known merchant keywords are matched before this list, so specific brands win.
    private val businessWords = setOf(
        "traders", "trader", "agency", "agencies", "enterprises", "enterprise",
        "services", "service", "store", "stores", "shop", "shoppe", "mart", "market",
        "medical", "hospital", "pharmacy", "clinic", "cafe", "restaurant", "hotel",
        "travels", "travel", "tour", "tours", "transport", "municipal", "department",
        "bank", "ltd", "limited", "pvt", "private", "india", "pay", "payments",
        "payment", "upi", "autopay", "bharat", "solutions", "technologies", "systems",
        "industries", "company", "co", "corp", "corporation", "foundation", "trust",
        "society", "school", "college", "institute", "academy", "studio", "salon",
        "gym", "fitness", "kirana", "general", "super", "bazaar", "complex", "mall",
        "plaza", "center", "centre", "group", "jewell", "jeweller", "jewellers",
        "jewelry", "cycle", "telecom", "power", "gas", "water", "insurance",
        "finance", "capital", "loans", "chit", "fund", "foods", "food", "beverages",
        "dairy", "bakery", "sweets", "snacks", "chicken", "fish", "meat",
        "vegetables", "fruits", "provisions", "fashion", "spices", "trading",
        "furniture", "furnishers", "furnishing", "interiors", "hardware",
        "electricals", "electric", "automobiles", "motors", "chemist", "juice",
        "corner", "hub", "movies", "theatre", "theater", "multiplex", "saree",
        "sarees", "garments", "textiles", "electronics", "appliances", "opticals",
        "opticians", "courier", "bhavan", "residency", "google",
        "atm", "nfs", "hdfc", "icici", "sbi", "axis", "kotak", "idfc", "pnb",
        "boi", "canara", "union", "indusind", "federal", "rbl", "bandhan",
    )

    fun isPersonLikePayee(pos: String?): Boolean {
        val clean = normalizePos(pos) ?: return false
        val tokens = clean.split(' ')
        if (tokens.isEmpty() || tokens.size > 4) return false
        if (tokens.any { token -> token.any(Char::isDigit) }) return false
        if (tokens.any { it in businessWords }) return false
        return true
    }

    private val honorifics = setOf("mr", "ms", "mrs", "miss", "dr", "shri", "smt", "so")

    /**
     * Fuzzy match against names already proven to be the user's own (learned
     * from a linked self transfer). "Test Payee Kum" matches a learned
     * "Test Payee Kumar Example" by token prefix, so truncated bank payee
     * names still count as the same person.
     */
    fun isOwnTransferName(pos: String?, ownNames: Set<String>): Boolean {
        val tokens = nameTokens(pos) ?: return false
        if (tokens.size < 2) return false
        return ownNames.any { name ->
            val learned = nameTokens(name) ?: return@any false
            if (learned.size < 2) return@any false
            val (short, long) = if (tokens.size <= learned.size) {
                tokens to learned
            } else {
                learned to tokens
            }
            short.indices.all { long[it].startsWith(short[it]) }
        }
    }

    private fun nameTokens(raw: String?): List<String>? {
        val clean = normalizePos(raw) ?: return null
        return clean.split(' ').filter { it.length >= 2 && it !in honorifics }
    }

    private val amountToken = Regex("""(?:₹|rs\.?|inr|rupees)\s*\d[\d,]*(?:\.\d{1,2})?""")
    private val longDigitRun = Regex("""\d{8,}""")
    private val maskedAccountToken = Regex(
        """(?<![\da-z])(?:(?:a/c|a\.c\.?|acct\.?|account|ac|no\.?)\s*[:.#/\-]?\s*(?:no\.?\s*)?[x*•●·∗]*\s*|[x*•●·∗]+\s*)(\d+)(?!\d)""",
    )

    private fun maskedAccountTokens(bodyLower: String): Set<String> {
        val stripped = longDigitRun.replace(amountToken.replace(bodyLower, " "), " ")
        val tokens = HashSet<String>()
        for (match in maskedAccountToken.findAll(stripped)) {
            val digits = match.groupValues[1]
            if (digits.length >= 3) tokens += digits.takeLast(4)
        }
        return tokens
    }

    private fun sameDigits(a: String, b: String): Boolean {
        if (a == b) return true
        val trimmedA = a.trimStart('0')
        val trimmedB = b.trimStart('0')
        return trimmedA.isNotEmpty() && trimmedA == trimmedB
    }

    /**
     * True when an SMS body names another of the user's accounts (bank name or
     * masked PAN). The row's own bank is ignored; a PAN is trusted only when the
     * row's own PAN is known, because bank SMS often repeats the source account
     * number and treating it as "another account" would mark every transfer as
     * a self transfer. A PAN must appear as a masked account token so digits in
     * amounts and reference numbers cannot match it.
     */
    fun mentionsOtherAccount(
        body: String,
        entry: String,
        pan: String?,
        knownAccounts: List<Pair<String, String?>>,
    ): Boolean {
        val bodyLower = body.lowercase()
        val ownEntry = entry.lowercase()
        val ownRoot = issuerRoot(ownEntry)
        val ownPan = pan?.filter(Char::isDigit)?.takeLast(4)
        var maskedTokens: Set<String>? = null
        for ((knownEntry, knownPan) in knownAccounts) {
            val accountEntry = knownEntry.lowercase()
            val sameEntry = accountEntry == ownEntry
            if (!sameEntry) {
                val sameIssuer = ownRoot.isNotEmpty() && ownRoot == issuerRoot(accountEntry)
                if (!sameIssuer && accountEntry.length >= 3 && containsWordPhrase(bodyLower, accountEntry)) {
                    return true
                }
            }
            if (ownPan == null) continue
            val accountPan = knownPan?.filter(Char::isDigit)?.takeLast(4) ?: continue
            if (accountPan.length < 3) continue
            val own = accountPan == ownPan ||
                accountPan.endsWith(ownPan) ||
                ownPan.endsWith(accountPan)
            if (own) continue
            val tokens = maskedTokens ?: maskedAccountTokens(bodyLower).also { maskedTokens = it }
            if (tokens.any { sameDigits(it, accountPan) }) return true
        }
        return false
    }

    private val issuerNoise = Regex("""\b(credit card|debit card|bank|card|credit|of india|mahindra|limited|ltd)\b""")
    private val whitespaceRun = Regex("\\s+")
    private val issuerRootCache = java.util.concurrent.ConcurrentHashMap<String, String>()

    private fun issuerRoot(entryLower: String): String = issuerRootCache.getOrPut(entryLower) {
        entryLower.replace(issuerNoise, " ").replace(whitespaceRun, " ").trim()
    }

    private fun containsWordPhrase(haystack: String, needle: String): Boolean {
        var from = 0
        while (true) {
            val at = haystack.indexOf(needle, from)
            if (at < 0) return false
            val end = at + needle.length
            val leftOk = at == 0 || !haystack[at - 1].isAsciiWordChar()
            val rightOk = end == haystack.length || !haystack[end].isAsciiWordChar()
            if (leftOk && rightOk) return true
            from = at + 1
        }
    }

    private fun Char.isAsciiWordChar(): Boolean = this in 'a'..'z' || this in '0'..'9'
}
