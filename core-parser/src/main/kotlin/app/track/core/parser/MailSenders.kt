package app.track.core.parser

import com.google.gson.annotations.SerializedName
import java.security.MessageDigest
import java.util.Locale

/** One bank/sender entry from the optional `mail_senders` section of the OTA rules file. */
data class MailSenderRule(
    @SerializedName("key") val key: String = "",
    @SerializedName("label") val label: String = "",
    @SerializedName("entry") val entry: String? = null,
    @SerializedName("domains") val domains: List<String> = emptyList(),
    @SerializedName("addresses") val addresses: List<String> = emptyList(),
)

/** A sender track may read Gmail from. Built-in, OTA or user-added. */
data class MailSender(
    val key: String,
    val label: String,
    val entry: String? = null,
    val domains: List<String> = emptyList(),
    val addresses: List<String> = emptyList(),
    val builtIn: Boolean = false,
) {
    val isUser: Boolean get() = key.startsWith(USER_KEY_PREFIX)

    private companion object {
        const val USER_KEY_PREFIX = "user:"
    }
}

data class MailFrom(
    val displayName: String,
    val address: String,
    val domain: String,
)

sealed interface AddSenderResult {
    data class Valid(val sender: MailSender) : AddSenderResult
    data class Invalid(val message: String) : AddSenderResult
}

/**
 * Sender directory and From-address matching for Gmail reading. Matching always uses
 * the address domain (never the display name), so a display-name spoof never passes.
 */
object MailSenders {
    private const val USER_PREFIX = "user:"

    val freeMailDomains: Set<String> = setOf(
        "gmail.com", "googlemail.com",
        "outlook.com", "hotmail.com", "live.com", "msn.com",
        "yahoo.com", "yahoo.co.in", "yahoo.in", "ymail.com", "rocketmail.com",
        "icloud.com", "me.com", "mac.com",
        "protonmail.com", "proton.me", "pm.me",
        "rediffmail.com", "zoho.com", "zoho.in",
        "aol.com", "gmx.com", "mail.com", "yandex.com", "yandex.ru",
        "fastmail.com", "tutanota.com", "inbox.com",
    )

    private val publicSuffixLike: Set<String> = setOf(
        "com", "net", "org", "in", "co.in", "ac.in", "gov.in", "org.in",
        "co.uk", "org.uk", "com.au", "co.jp", "edu", "gov", "info", "io",
    )

    private val emailRegex = Regex(
        """(?i)^[a-z0-9.!#$%&'*+/=?^_`{|}~-]+@([a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?(?:\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)+)$""",
    )
    private val domainRegex = Regex(
        """(?i)^([a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)(\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)+$""",
    )
    private val angleAddress = Regex("""<([^<>]+)>""")
    private val emailToken = Regex("""(?i)[a-z0-9.!#$%&'*+/=?^_`{|}~-]+@[a-z0-9.-]+\.[a-z]{2,}""")
    private val comment = Regex("""\([^()]*\)""")
    private val whitespace = Regex("\\s+")

    fun normalizeDomain(raw: String): String? {
        val domain = raw.trim().lowercase(Locale.ENGLISH).trimEnd('.')
        if (domain.isEmpty() || ".." in domain || domain.startsWith('.')) return null
        if (!domainRegex.matches(domain)) return null
        return domain
    }

    fun normalizeAddress(raw: String): String? {
        val address = raw.trim().lowercase(Locale.ENGLISH).trim('<', '>').trimEnd('.')
        if (!emailRegex.matches(address)) return null
        val local = address.substringBefore('@')
        if (local.startsWith(".") || local.endsWith(".") || ".." in local) return null
        return address
    }

    fun isFreeMailDomain(domain: String): Boolean {
        val clean = domain.trim().lowercase(Locale.ENGLISH).trimEnd('.')
        return freeMailDomains.any { clean == it || clean.endsWith(".$it") }
    }

    /** Parses a From header. Returns null when there is no single usable address. */
    fun parseFrom(header: String?): MailFrom? {
        val raw = header?.trim().orEmpty()
        if (raw.isEmpty()) return null
        val angles = angleAddress.findAll(raw).toList()
        if (angles.size > 1) return null
        val addressSource: String
        val display: String
        if (angles.size == 1) {
            val match = angles.single()
            addressSource = match.groupValues[1].trim()
            display = raw.substring(0, match.range.first)
        } else {
            val plain = comment.replace(raw, " ").trim()
            val tokens = emailToken.findAll(plain).toList()
            if (tokens.size != 1) return null
            val token = tokens.single()
            addressSource = token.value
            display = plain.substring(0, token.range.first)
        }
        val address = normalizeAddress(addressSource) ?: return null
        val cleanDisplay = display.trim().trim('"').replace(whitespace, " ").trim()
        return MailFrom(
            displayName = cleanDisplay,
            address = address,
            domain = address.substringAfter('@'),
        )
    }

    private fun domainMatches(domain: String, candidate: String): Boolean =
        domain == candidate || domain.endsWith(".$candidate")

    fun matches(sender: MailSender, from: MailFrom): Boolean {
        if (from.address in sender.addresses) return true
        return sender.domains.any { domainMatches(from.domain, it) }
    }

    fun matchingSender(from: MailFrom, senders: List<MailSender>): MailSender? =
        senders.firstOrNull { matches(it, from) }

    fun matchingSender(fromHeader: String?, senders: List<MailSender>): MailSender? {
        val from = parseFrom(fromHeader) ?: return null
        return matchingSender(from, senders)
    }

    private fun sanitizeRules(rules: List<MailSenderRule>?): List<MailSender>? {
        if (rules.isNullOrEmpty()) return null
        val result = ArrayList<MailSender>()
        val seen = HashSet<String>()
        for (rule in rules) {
            val key = rule.key.trim().lowercase(Locale.ENGLISH)
            if (key.isEmpty() || key.startsWith(USER_PREFIX) || !seen.add(key)) continue
            val domains = rule.domains.mapNotNull(::normalizeDomain)
                .filterNot(::isFreeMailDomain)
                .distinct()
            val addresses = rule.addresses.mapNotNull(::normalizeAddress).distinct()
            if (domains.isEmpty() && addresses.isEmpty()) continue
            val label = rule.label.trim().ifEmpty { rule.entry?.trim().orEmpty() }.ifEmpty { key }
            result += MailSender(
                key = key,
                label = label,
                entry = rule.entry?.trim()?.takeIf { it.isNotEmpty() },
                domains = domains,
                addresses = addresses,
                builtIn = false,
            )
        }
        return result.takeIf { it.isNotEmpty() }
    }

    /** OTA senders when present and valid, otherwise the built-in directory. User senders are appended. */
    fun resolve(
        rules: List<MailSenderRule>?,
        userSenders: List<MailSender>,
        disabledKeys: Set<String>,
    ): List<MailSender> {
        val base = sanitizeRules(rules) ?: MailSenderBanks.builtInSenders
        val combined = ArrayList<MailSender>(base.size + userSenders.size)
        val seen = HashSet<String>()
        for (sender in base) {
            if (seen.add(sender.key)) combined += sender
        }
        for (sender in userSenders) {
            if (sender.key.startsWith(USER_PREFIX) && seen.add(sender.key)) combined += sender
        }
        return combined
    }

    fun active(
        rules: List<MailSenderRule>?,
        userSenders: List<MailSender>,
        disabledKeys: Set<String>,
    ): List<MailSender> = resolve(rules, userSenders, disabledKeys).filter { it.key !in disabledKeys }

    fun validateUserInput(input: String, existing: List<MailSender> = emptyList()): AddSenderResult {
        val raw = input.trim().lowercase(Locale.ENGLISH)
        if (raw.isEmpty()) return AddSenderResult.Invalid("Enter an email address or a domain")
        val sender = if ('@' in raw) {
            val address = normalizeAddress(raw)
                ?: return AddSenderResult.Invalid("Enter a valid email address, like alerts@example.com")
            val domain = address.substringAfter('@')
            MailSender(
                key = USER_PREFIX + address,
                label = address,
                entry = null,
                domains = emptyList(),
                addresses = listOf(address),
            )
        } else {
            val domain = normalizeDomain(raw)
                ?: return AddSenderResult.Invalid("Enter an email address or a domain, like alerts@example.com or example.com")
            if (isFreeMailDomain(domain)) {
                return AddSenderResult.Invalid("Add a single address instead of a whole email service domain")
            }
            if (domain in publicSuffixLike || domain.substringAfterLast('.').length < 2) {
                return AddSenderResult.Invalid("Enter a bank's email domain, like alerts@example.com or example.com")
            }
            MailSender(
                key = USER_PREFIX + domain,
                label = domain,
                entry = null,
                domains = listOf(domain),
                addresses = emptyList(),
            )
        }
        val alreadyKnown = existing.any { known ->
            known.key == sender.key ||
                known.addresses.any { it in sender.addresses } ||
                known.domains.any { it in sender.domains }
        }
        if (alreadyKnown) return AddSenderResult.Invalid("That sender is already on the list")
        return AddSenderResult.Valid(sender.copy(builtIn = false))
    }

    /** Stable signature of the enabled sender set; changing it triggers a fresh 30-day search. */
    fun signature(senders: List<MailSender>): String {
        val text = senders
            .sortedBy { it.key }
            .joinToString(";") { sender ->
                val domains = sender.domains.sorted().joinToString(",")
                val addresses = sender.addresses.sorted().joinToString(",")
                "${sender.key}|${sender.entry.orEmpty()}|$domains|$addresses"
            }
        return MessageDigest.getInstance("SHA-256")
            .digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    fun labelSummary(senders: List<MailSender>): String {
        val enabled = senders.size
        return if (enabled == 1) "1 sender on" else "$enabled senders on"
    }
}
