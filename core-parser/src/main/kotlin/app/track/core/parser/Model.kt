package app.track.core.parser

import com.google.gson.annotations.SerializedName

data class RulesConfig(
    @SerializedName("blacklist_regex") val blacklistRegex: String,
    @SerializedName("min_app_version") val minAppVersion: Long,
    @SerializedName("version") val version: String,
    @SerializedName("rules") val entries: List<SenderEntry>,
    @SerializedName("mail_senders") val mailSenders: List<MailSenderRule>? = null,
)

data class SenderEntry(
    @SerializedName("full_name") val fullName: String,
    @SerializedName("name") val name: String,
    @SerializedName("sender_UID") val senderUid: String,
    @SerializedName("senders") val senders: List<String>,
    @SerializedName("patterns") val patterns: List<RulePattern>,
)

data class RulePattern(
    @SerializedName("regex") val regex: String,
    @SerializedName("account_type") val accountType: String,
    @SerializedName("pattern_UID") val patternUid: String,
    @SerializedName("sort_UID") val sortUid: String,
    @SerializedName("sms_type") val smsType: String,
    @SerializedName("data_fields") val dataFields: DataFields,
)

data class DataFields(
    @SerializedName("transaction_type") val transactionType: String? = null,
    @SerializedName("transaction_category") val transactionCategory: String? = null,
    @SerializedName("statement_type") val statementType: String? = null,
    @SerializedName("amount") val amount: GroupRef? = null,
    @SerializedName("account_balance") val accountBalance: GroupRef? = null,
    @SerializedName("pos") val pos: PosField? = null,
    @SerializedName("pan") val pan: PanField? = null,
    @SerializedName("date") val date: DateField? = null,
    @SerializedName("note") val note: GroupRef? = null,
    @SerializedName("network_reference_id") val networkReferenceId: GroupRef? = null,
)

data class GroupRef(@SerializedName("group_id") val groupId: Int)

data class PosField(
    @SerializedName("value") val value: String? = null,
    @SerializedName("group_id") val groupId: Int? = null,
    @SerializedName("set_no_pos") val setNoPos: Boolean? = null,
)

data class PanField(
    @SerializedName("value") val value: String? = null,
    @SerializedName("group_id") val groupId: Int? = null,
)

data class DateField(
    @SerializedName("use_sms_time") val useSmsTime: Boolean? = null,
    @SerializedName("group_id") val groupId: Int = -1,
    @SerializedName("formats") val formats: List<GroupFormat>? = null,
)

data class GroupFormat(
    @SerializedName("use_sms_time") val useSmsTime: Boolean = false,
    @SerializedName("format") val format: String,
)

typealias Paise = Long

sealed interface Outcome {
    data class Parsed(
        val entry: String,
        val patternUid: String,
        val smsType: String,
        val transactionType: String?,
        val transactionCategory: String?,
        val amountPaise: Paise,
        val dateMs: Long?,
        val dateSource: String,
        val accountBalancePaise: Paise?,
        val pos: String?,
        val pan: String?,
        val networkReferenceId: String?,
    ) : Outcome

    data class Informational(val entry: String, val patternUid: String, val category: String?) : Outcome

    data object Blacklisted : Outcome
    data object PersonalSender : Outcome
    data object NoSenderRule : Outcome
    data class SenderNoPatternMatch(val entry: String) : Outcome
    data class MatchedNoAmount(val entry: String, val patternUid: String) : Outcome
}
