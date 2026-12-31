package app.track.core.parser

import com.google.gson.Gson
import java.math.BigDecimal
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.MonthDay
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.time.temporal.ChronoUnit
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.regex.Pattern

private val notificationBrandStopWords = setOf(
    "bank", "banks", "card", "cards", "credit", "finance", "financial",
    "ltd", "limited", "the", "first", "of", "and",
)

class RulesEngine(private val config: RulesConfig) {

    private data class CompiledPattern(val rule: RulePattern, val pattern: Pattern)

    private data class CompiledEntry(
        val entry: SenderEntry,
        val patterns: List<CompiledPattern>,
        val brandMatcher: Pattern?,
    )

    private val blacklist = Pattern.compile(config.blacklistRegex.replace("(?i)", ""), Pattern.CASE_INSENSITIVE)

    private val compiledEntries: List<CompiledEntry> = config.entries.map { entry ->
        CompiledEntry(
            entry = entry,
            patterns = entry.patterns
                .sortedBy { it.sortUid.toLongOrNull() ?: Long.MAX_VALUE }
                .mapNotNull { candidate ->
                    val regex = runCatching {
                        Pattern.compile(candidate.regex.replace("(?i)", ""), Pattern.CASE_INSENSITIVE)
                    }.getOrNull() ?: return@mapNotNull null
                    CompiledPattern(candidate, regex)
                },
            brandMatcher = brandMatcherFor(entry.fullName),
        )
    }

    private val entriesByHeader: Map<String, CompiledEntry> = buildMap {
        for (compiled in compiledEntries) {
            for (sender in compiled.entry.senders) {
                put(headerOf(sender), compiled)
            }
        }
    }

    private val contentEntries: List<CompiledEntry> = compiledEntries.filter { it.brandMatcher != null }

    val mailSenderRules: List<MailSenderRule>? get() = config.mailSenders

    val smsRulesSignature: String get() = RulesLoader.smsRulesSignature(config)

    fun parse(sender: String, body: String, smsTimeMs: Long): Outcome {
        val normalizedSender = sender.trim()
        if (isPersonalSender(normalizedSender)) return Outcome.PersonalSender

        val normalizedBody = normalize(body)
        if (blacklist.matcher(normalizedBody).find()) return Outcome.Blacklisted

        val compiledEntry = entriesByHeader[headerOf(normalizedSender)] ?: return Outcome.NoSenderRule
        return parseEntry(compiledEntry, normalizedBody, smsTimeMs)
    }

    /**
     * Content-only parse for channels without a DLT sender header (notifications,
     * email alerts). Only entries whose brand word appears in the text are tried,
     * so a message is never attributed to a bank it does not name.
     */
    fun parseByContent(body: String, smsTimeMs: Long): Outcome {
        val normalizedBody = normalize(body)
        if (blacklist.matcher(normalizedBody).find()) return Outcome.Blacklisted
        val matchedEntries = contentEntries.filter { entry ->
            entry.brandMatcher!!.matcher(normalizedBody).find()
        }
        if (matchedEntries.isEmpty()) return Outcome.NoSenderRule
        val candidates = matchedEntries
            .flatMap { compiled -> compiled.patterns.map { compiled.entry to it } }
            .sortedBy { it.second.rule.sortUid.toLongOrNull() ?: Long.MAX_VALUE }
        for ((entry, compiledPattern) in candidates) {
            val result = parsePattern(entry, compiledPattern.rule, compiledPattern.pattern, normalizedBody, smsTimeMs)
            if (result != null) return result
        }
        return Outcome.SenderNoPatternMatch(matchedEntries.first().entry.fullName)
    }

    /** Parse against one known sender entry when the sender title names the bank explicitly. */
    fun parseByEntryName(body: String, entryName: String, smsTimeMs: Long): Outcome {
        val normalizedBody = normalize(body)
        if (blacklist.matcher(normalizedBody).find()) return Outcome.Blacklisted
        val compiledEntry = compiledEntries.firstOrNull {
            it.entry.fullName.equals(entryName.trim(), ignoreCase = true)
        } ?: return Outcome.NoSenderRule
        return parseEntry(compiledEntry, normalizedBody, smsTimeMs)
    }

    /** First entry whose brand appears in the text, for content-fallback rows. */
    fun contentBrandFor(body: String): String? {
        val normalizedBody = normalize(body)
        return contentEntries.firstOrNull { entry ->
            entry.brandMatcher!!.matcher(normalizedBody).find()
        }?.entry?.fullName
    }

    private fun parseEntry(compiledEntry: CompiledEntry, normalizedBody: String, smsTimeMs: Long): Outcome {
        for ((candidate, pattern) in compiledEntry.patterns) {
            val result = parsePattern(compiledEntry.entry, candidate, pattern, normalizedBody, smsTimeMs)
            if (result != null) return result
        }
        return Outcome.SenderNoPatternMatch(compiledEntry.entry.fullName)
    }

    private fun parsePattern(
        entry: SenderEntry,
        candidate: RulePattern,
        pattern: Pattern,
        normalizedBody: String,
        smsTimeMs: Long,
    ): Outcome? {
        val matcher = pattern.matcher(normalizedBody)
        if (!matcher.find()) return null

        val fields = candidate.dataFields
        val amount = fields.amount?.let { parsePaise(matcher.group(it.groupId)) }
            ?: return informationalOrNoAmount(entry, candidate)

        return Outcome.Parsed(
            entry = entry.fullName,
            patternUid = candidate.patternUid,
            smsType = candidate.smsType,
            transactionType = fields.transactionType,
            transactionCategory = fields.transactionCategory,
            amountPaise = amount,
            dateMs = parseDate(fields.date, matcher, smsTimeMs),
            dateSource = dateSource(fields.date),
            accountBalancePaise = fields.accountBalance?.let { parsePaise(matcher.group(it.groupId)) },
            pos = fields.pos?.resolve(matcher) ?: fields.note?.let { note ->
                matcher.group(note.groupId)?.let(CreditPayer::payerFromInfo)
            },
            pan = fields.pan?.resolve(matcher),
            networkReferenceId = fields.networkReferenceId?.let { matcher.group(it.groupId) },
        )
    }

    private fun informationalOrNoAmount(entry: SenderEntry, candidate: RulePattern): Outcome =
        if (candidate.dataFields.transactionCategory == "informational") {
            Outcome.Informational(entry.fullName, candidate.patternUid, candidate.dataFields.transactionCategory)
        } else {
            Outcome.MatchedNoAmount(entry.fullName, candidate.patternUid)
        }

    private fun brandMatcherFor(fullName: String): Pattern? {
        val tokens = fullName
            .lowercase(Locale.ENGLISH)
            .split(Regex("[^a-z0-9]+"))
            .filter { it.length >= 2 && it !in notificationBrandStopWords }
            .distinct()
        if (tokens.isEmpty()) return null
        val alternation = tokens.joinToString("|") { Pattern.quote(it) }
        return Pattern.compile("(?i)(?<![A-Za-z0-9])(?:$alternation)(?![A-Za-z0-9])")
    }

    /** Canonical account/biller name for a sender; manual rows use it instead of a raw header. */
    fun entryNameFor(sender: String): String? = entriesByHeader[headerOf(sender)]?.entry?.fullName

    /** Pattern account type ("bank", "credit_card", "wallet", "phone") for donation eligibility checks. */
    fun accountTypeFor(patternUid: String): String? =
        config.entries.asSequence()
            .flatMap { it.patterns.asSequence() }
            .firstOrNull { it.patternUid == patternUid }
            ?.accountType

    private fun dateSource(dateField: DateField?): String = when {
        dateField == null -> "none"
        dateField.useSmsTime == true -> "sms_time"
        dateField.formats.orEmpty().any { it.useSmsTime } -> "sms_time"
        else -> "body"
    }

    private fun parseDate(dateField: DateField?, matcher: java.util.regex.Matcher, smsTimeMs: Long): Long? {
        dateField ?: return null
        if (dateField.useSmsTime == true) return smsTimeMs
        if (dateField.formats.orEmpty().any { it.useSmsTime }) return smsTimeMs
        if (dateField.groupId < 0) return null
        val raw = matcher.group(dateField.groupId) ?: return null
        return raw.toDateMs(smsTimeMs, dateField.formats.orEmpty().map { it.format })
    }

    private fun PosField.resolve(matcher: java.util.regex.Matcher): String? =
        when {
            value != null -> value
            groupId != null && groupId >= 0 ->
                matcher.group(groupId)?.trim()?.trimEnd('*')?.trim()?.takeIf { it.isNotEmpty() }
            else -> null
        }

    private fun PanField.resolve(matcher: java.util.regex.Matcher): String? =
        when {
            value != null -> value
            groupId != null && groupId >= 0 -> matcher.group(groupId)
            else -> null
        }

    companion object {
        private val numericSender = Regex("^\\+?[\\d\\s]{7,}$")
        private val zeroWidthRegex = Regex("[\\u200b\\u200c\\u200d\\ufeff]")
        private val dltTypeSuffixes = setOf("S", "T", "G", "P")

        /** Phone-number senders are personal traffic, never a bank event. */
        fun isPersonalSender(sender: String): Boolean = numericSender.matches(sender.trim())

        /** DLT header = middle segment of `VA-SLCBNK-S`; 2-part `Airtel-S` uses prefix before DLT suffix. */
        fun headerOf(sender: String): String {
            val s = sender.trim().uppercase()
            val parts = s.split("-")
            return when {
                parts.size == 2 && parts[1] in dltTypeSuffixes -> parts[0]
                parts.size >= 2 -> parts[1]
                else -> parts[0]
            }
        }

        /** Bank SMS bodies hide zero-width characters inside amounts; they break regexes. */
        fun normalize(body: String): String {
            val hasCr = body.indexOf('\r') >= 0
            val hasZeroWidth = body.indexOf('\u200b') >= 0 ||
                body.indexOf('\u200c') >= 0 ||
                body.indexOf('\u200d') >= 0 ||
                body.indexOf('\ufeff') >= 0
            if (!hasCr && !hasZeroWidth) return body
            val crCleaned = if (hasCr) body.replace('\r', ' ') else body
            return if (hasZeroWidth) crCleaned.replace(zeroWidthRegex, "") else crCleaned
        }

        fun parsePaise(text: String?): Paise? {
            text ?: return null
            val cleaned = text.replace(",", "")
            if (cleaned.isBlank()) return null
            return runCatching { BigDecimal(cleaned).movePointRight(2).toLong() }.getOrNull()
        }
    }
}

private val cachedDateFormatters = ConcurrentHashMap<String, DateTimeFormatter>()
private val whitespaceRegex = Regex("\\s+")
private val ordinalSuffixRegex = Regex("(\\d)(st|nd|rd|th)\\b", RegexOption.IGNORE_CASE)
private val apostropheYearRegex = Regex("'(\\d{2})\\b")
private val quotedOrdinalRegex = Regex("'[a-z]{2}'", RegexOption.IGNORE_CASE)

private fun dateFormatterFor(pattern: String): DateTimeFormatter =
    cachedDateFormatters.computeIfAbsent(pattern) { p ->
        DateTimeFormatterBuilder()
            .parseCaseInsensitive()
            .appendPattern(plainFormat(p))
            .toFormatter(Locale.ENGLISH)
    }

private fun String.toDateMs(smsTimeMs: Long, formats: List<String>): Long? {
    val cleaned = trim()
        .replace(whitespaceRegex, " ")
        .replace(ordinalSuffixRegex, "$1")
        .replace(apostropheYearRegex, "$1")
    val zone = ZoneId.systemDefault()
    val smsDate = runCatching { Instant.ofEpochMilli(smsTimeMs).atZone(zone).toLocalDate() }.getOrNull()
    for (format in formats) {
        val parsed = runCatching {
            val formatter = dateFormatterFor(format)
            if (format == "dd/MM") {
                inferYearFromMonthDay(
                    monthDay = MonthDay.parse(cleaned, formatter),
                    referenceDate = smsDate ?: LocalDate.now(zone),
                )
            } else {
                LocalDate.parse(cleaned, formatter)
            }.atStartOfDay(zone).toInstant().toEpochMilli()
        }.getOrNull()
        if (parsed != null) return parsed
    }
    return smsDate?.atStartOfDay(zone)?.toInstant()?.toEpochMilli()
}

private fun inferYearFromMonthDay(monthDay: MonthDay, referenceDate: LocalDate): LocalDate {
    val sameYear = monthDay.atYear(referenceDate.year)
    val daysDiff = ChronoUnit.DAYS.between(referenceDate, sameYear)
    return when {
        daysDiff < -180L -> monthDay.atYear(referenceDate.year + 1)
        daysDiff > 180L -> monthDay.atYear(referenceDate.year - 1)
        else -> sameYear
    }
}

/** Rules quote ordinals like `d'th' MMM yyyy`; java.time needs them stripped for lenient fallbacks. */
private fun plainFormat(format: String): String =
    quotedOrdinalRegex.replace(format, "")

object RulesLoader {
    fun load(json: String): RulesConfig = Gson().fromJson(json, RulesConfig::class.java)

    /**
     * Fingerprint of SMS parsing rules only. The optional mail sender list and the file
     * version string are excluded so a sender-list-only OTA update never rescans SMS.
     */
    fun smsRulesSignature(config: RulesConfig): String {
        val smsOnly = config.copy(version = "", minAppVersion = 0, mailSenders = null)
        val text = Gson().toJson(smsOnly)
        return java.security.MessageDigest.getInstance("SHA-256")
            .digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }
}

object SmsFingerprint {

    /**
     * Dedup identity for one SMS: same message re-delivered (broadcast retry, OEM
     * re-delivery, catch-up scan overlap) must always hash to the same row.
     * Normalization is deliberately forgiving: case, zero-width chars, whitespace.
     */
    fun compute(sender: String, body: String, smsTimeMs: Long): String {
        val minute = smsTimeMs / 60_000
        val normalized = RulesEngine.headerOf(sender) + "|" +
            RulesEngine.normalize(body).lowercase().replace(Regex("\\s+"), " ").trim() + "|" + minute
        val digest = MessageDigest.getInstance("SHA-256").digest(normalized.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}
