package app.track.core.parser

import java.util.Locale

/**
 * Public bank sender display-name and domain cues mapped to rules entry names.
 * Used only to attribute mail-app notifications; message wording stays bank-agnostic.
 */
object MailSenderBanks {

    private data class Cue(
        val entry: String,
        val names: List<String>,
        val domains: List<String> = emptyList(),
    )

    private val cues: List<Cue> = listOf(
        Cue(
            "HDFC Bank",
            listOf("hdfc bank"),
            listOf("hdfcbank.com", "hdfcbank.net", "hdfc.bank.in", "hdfcbank.bank.in"),
        ),
        Cue(
            "Axis Bank",
            listOf("axis bank"),
            listOf("axisbank.com", "axisbank.co.in", "axis.bank.in", "axisbankmail.bank.in"),
        ),
        Cue("ICICI Bank", listOf("icici bank"), listOf("icicibank.com", "icicibank.co.in", "icici.bank.in")),
        Cue(
            "Kotak Bank",
            listOf("kotak mahindra bank", "kotak bank", "kotak mahindra"),
            listOf("kotak.com", "kotakbank.com", "kotak.bank.in"),
        ),
        Cue("Kotak811", listOf("kotak811", "kotak 811"), listOf("kotak811.bank.in")),
        Cue("SBI Card", listOf("sbi card", "sbi credit card", "sbicard"), listOf("sbicard.com")),
        Cue(
            "SBI",
            listOf("state bank of india", "sbi bank", "sbi"),
            listOf("sbi.co.in", "onlinesbi.sbi", "sbi.bank.in"),
        ),
        Cue(
            "IDFC FIRST Bank",
            listOf("idfc first bank", "idfc bank", "idfc first", "idfc"),
            listOf("idfcfirstbank.com", "idfcfirst.bank.in"),
        ),
        Cue(
            "Slice",
            listOf("slice bank", "slice small finance bank", "slice"),
            listOf("sliceit.com", "slice.bank", "slice.bank.in"),
        ),
        Cue("RBL Bank", listOf("rbl bank", "rbl"), listOf("rblbank.com", "rbl.bank.in")),
        Cue("IndusInd Bank", listOf("indusind bank", "indusind"), listOf("indusind.com", "indusind.bank.in")),
        Cue("YES Bank", listOf("yes bank"), listOf("yesbank.in", "yes.bank.in")),
        Cue("Punjab National Bank", listOf("punjab national bank", "pnb"), listOf("pnbindia.in", "pnb.bank.in")),
        Cue(
            "Union Bank of India",
            listOf("union bank of india", "union bank"),
            listOf("unionbankofindia.co.in", "unionbankofindia.bank.in"),
        ),
        Cue("UCO Bank", listOf("uco bank"), listOf("ucobank.com", "uco.bank.in")),
        Cue(
            "BOBCARD",
            listOf("bobcard", "bob card", "bank of baroda credit card"),
            listOf("bobcard.co.in"),
        ),
        Cue("LIC Credit Card", listOf("lic credit card"), listOf("liccards.in")),
        Cue("Scapia Federal", listOf("scapia federal", "scapia")),
        Cue("Roarbank by Unity SFB", listOf("roarbank")),
    )

    /** Rules entry names referenced by the directory. */
    val entries: List<String> = cues.map { it.entry }.distinct()

    /** Built-in Gmail sender directory, built from the same public domains as the display names. */
    val builtInSenders: List<MailSender> = cues.mapNotNull { cue ->
        if (cue.domains.isEmpty()) return@mapNotNull null
        MailSender(
            key = cue.entry.lowercase(Locale.ENGLISH).replace(Regex("[^a-z0-9]+"), "-").trim('-'),
            label = cue.entry,
            entry = cue.entry,
            domains = cue.domains,
            builtIn = true,
        )
    }

    private val emailAddress = Regex("""(?i)[a-z0-9._%+-]+@[a-z0-9.-]+\.[a-z]{2,}""")
    private val domainToken = Regex("""(?i)\b(?:[a-z0-9-]+\.)+[a-z]{2,}\b""")
    private val nonAlphanumeric = Regex("""[^a-z0-9]+""")

    fun entryForSender(senderDisplay: String?): String? {
        val raw = senderDisplay?.trim().orEmpty()
        if (raw.isEmpty()) return null
        val lower = raw.lowercase(Locale.ENGLISH)
        val display = phraseOf(emailAddress.replace(lower, " "))
        if (display.isNotEmpty()) {
            for (cue in cues) {
                if (cue.names.any { containsPhrase(display, phraseOf(it)) }) return cue.entry
            }
        }
        val domains = domainToken.findAll(lower).map { it.groupValues[0] }.toList()
        if (domains.isEmpty()) return null
        for (cue in cues) {
            for (domain in cue.domains) {
                if (domains.any { it == domain || it.endsWith(".$domain") }) return cue.entry
            }
        }
        return null
    }

    /** Recovers a leading sender title from an assembled notification body without explicit title. */
    fun entryForBodyStart(body: String?): String? {
        val prefix = phraseOf(body?.trimStart()?.take(80).orEmpty())
        if (prefix.isEmpty()) return null
        for (cue in cues) {
            for (name in cue.names) {
                val needle = phraseOf(name)
                if (prefix == needle || prefix.startsWith("$needle ")) return cue.entry
            }
        }
        return null
    }

    private fun phraseOf(raw: String): String =
        raw.lowercase(Locale.ENGLISH).replace(nonAlphanumeric, " ").trim()

    private fun containsPhrase(words: String, phrase: String): Boolean =
        phrase.isNotEmpty() && " $words ".contains(" $phrase ")
}
