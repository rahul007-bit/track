package app.track.app

import android.provider.Telephony

/** Resolved query bounds of one scan; pinned for the whole scan so a resume cannot drift. */
internal data class ScanBounds(
    val fromMs: Long?,
    val toMs: Long?,
    val label: String,
    val senders: Set<String>? = null,
)

/** Keyset position in the inbox: rows are ordered by (DATE, _ID). */
internal data class ScanPosition(val dateMs: Long, val rowId: Long)

/**
 * Progress of one unfinished scan. Ingest commits per chunk, so the stored
 * position is the last row whose chunk committed; rows read after it are
 * re-read on resume and the UNIQUE fingerprint index absorbs the overlap.
 * The watermark and rules revision still only move when the scan completes.
 */
internal data class ScanCheckpoint(
    val windowKey: String,
    val bounds: ScanBounds,
    val lastDateMs: Long? = null,
    val lastRowId: Long? = null,
    val processed: Int = 0,
    val total: Int = 0,
    val newTransactions: Int = 0,
    val newNeedsReview: Int = 0,
    val newBills: Int = 0,
    val scanStartedMs: Long,
    /** Rules the chunks were parsed with; written as applied only when the scan completes. */
    val rulesRevision: Int = 0,
    /** Highest SMS timestamp observed across slices (used when scanning newest-first). */
    val maxSeenMs: Long? = null,
    val descending: Boolean = true,
    /** Max needs_review id before the scan; null on legacy checkpoints until the next slice. */
    val reviewBaselineId: Long? = null,
) {
    val position: ScanPosition?
        get() {
            val dateMs = lastDateMs ?: return null
            val rowId = lastRowId ?: return null
            return ScanPosition(dateMs, rowId)
        }

    fun belongsTo(window: ScanWindow): Boolean =
        windowKey == windowKeyOf(window) &&
            (window !is ScanWindow.CustomRange ||
                (bounds.fromMs == window.startMs && bounds.toMs == window.endMs)) &&
            (window !is ScanWindow.Senders || bounds.senders == window.senders)

    /** The window to hand back to `startScan`; stored bounds are kept as they were. */
    fun toWindow(): ScanWindow = when (windowKey) {
        KEY_AUTO_CATCHUP -> ScanWindow.AutoCatchup
        KEY_LEGACY_BACKFILL -> ScanWindow.AutoLegacyBackfill
        KEY_RULES_UPGRADE -> ScanWindow.RulesUpgrade
        KEY_LAST_30_DAYS -> ScanWindow.Last30Days
        KEY_LAST_90_DAYS -> ScanWindow.Last90Days
        KEY_LAST_YEAR -> ScanWindow.LastYear
        KEY_SENDERS -> ScanWindow.Senders(bounds.senders.orEmpty())
        KEY_CUSTOM_RANGE -> {
            val fromMs = bounds.fromMs
            val toMs = bounds.toMs
            if (fromMs != null && toMs != null) {
                ScanWindow.CustomRange(fromMs, toMs)
            } else {
                ScanWindow.AllTime
            }
        }
        else -> ScanWindow.AllTime
    }

    fun encode(): String = listOf(
        FORMAT_VERSION,
        windowKey,
        bounds.fromMs?.toString().orEmpty(),
        bounds.toMs?.toString().orEmpty(),
        sanitize(bounds.label).ifEmpty { "Scan" },
        bounds.senders.orEmpty().joinToString(ITEM_SEP) { sanitize(it) },
        lastDateMs?.toString().orEmpty(),
        lastRowId?.toString().orEmpty(),
        processed.toString(),
        total.toString(),
        newTransactions.toString(),
        newNeedsReview.toString(),
        newBills.toString(),
        scanStartedMs.toString(),
        rulesRevision.toString(),
        maxSeenMs?.toString().orEmpty(),
        if (descending) "1" else "0",
        reviewBaselineId?.toString().orEmpty(),
    ).joinToString(FIELD_SEP)

    companion object {
        private const val FORMAT_VERSION = "3"
        private const val PREV_FORMAT_VERSION = "2"
        private const val LEGACY_FORMAT_VERSION = "1"
        private const val FIELD_SEP = "|"
        private const val ITEM_SEP = ";"
        private const val LEGACY_FIELD_COUNT = 15
        private const val PREV_FIELD_COUNT = 17
        private const val FIELD_COUNT = 18

        internal const val KEY_AUTO_CATCHUP = "auto_catchup"
        internal const val KEY_LEGACY_BACKFILL = "legacy_backfill"
        internal const val KEY_RULES_UPGRADE = "rules_upgrade"
        internal const val KEY_LAST_30_DAYS = "last_30_days"
        internal const val KEY_LAST_90_DAYS = "last_90_days"
        internal const val KEY_LAST_YEAR = "last_year"
        internal const val KEY_ALL_TIME = "all_time"
        internal const val KEY_CUSTOM_RANGE = "custom_range"
        internal const val KEY_SENDERS = "senders"

        private val knownWindowKeys = setOf(
            KEY_AUTO_CATCHUP,
            KEY_LEGACY_BACKFILL,
            KEY_RULES_UPGRADE,
            KEY_LAST_30_DAYS,
            KEY_LAST_90_DAYS,
            KEY_LAST_YEAR,
            KEY_ALL_TIME,
            KEY_CUSTOM_RANGE,
            KEY_SENDERS,
        )

        /** Labels and sender headers never contain the separators; keep the codec single-line. */
        private fun sanitize(value: String): String =
            value.replace(FIELD_SEP, " ").replace(ITEM_SEP, " ")

        fun decode(raw: String?): ScanCheckpoint? {
            if (raw.isNullOrBlank()) return null
            val parts = raw.split(FIELD_SEP)
            val isV3 = parts.size == FIELD_COUNT && parts[0] == FORMAT_VERSION
            val isV2 = parts.size == PREV_FIELD_COUNT && parts[0] == PREV_FORMAT_VERSION
            val isV1 = parts.size == LEGACY_FIELD_COUNT && parts[0] == LEGACY_FORMAT_VERSION
            if (!isV3 && !isV2 && !isV1) return null
            if (parts[1] !in knownWindowKeys) return null
            return runCatching {
                ScanCheckpoint(
                    windowKey = parts[1],
                    bounds = ScanBounds(
                        fromMs = parts[2].toLongOrNull(),
                        toMs = parts[3].toLongOrNull(),
                        label = parts[4].ifEmpty { "Scan" },
                        senders = parts[5].takeIf { it.isNotEmpty() }?.split(ITEM_SEP)?.toSet(),
                    ),
                    lastDateMs = parts[6].toLongOrNull(),
                    lastRowId = parts[7].toLongOrNull(),
                    processed = parts[8].toIntOrNull() ?: 0,
                    total = parts[9].toIntOrNull() ?: 0,
                    newTransactions = parts[10].toIntOrNull() ?: 0,
                    newNeedsReview = parts[11].toIntOrNull() ?: 0,
                    newBills = parts[12].toIntOrNull() ?: 0,
                    scanStartedMs = parts[13].toLongOrNull() ?: 0L,
                    rulesRevision = parts[14].toIntOrNull() ?: 0,
                    maxSeenMs = if (isV3 || isV2) parts[15].toLongOrNull() else null,
                    descending = if (isV3 || isV2) parts[16] != "0" else false,
                    reviewBaselineId = if (isV3) parts[17].toLongOrNull() else null,
                )
            }.getOrNull()
        }
    }
}

internal fun windowKeyOf(window: ScanWindow): String = when (window) {
    ScanWindow.AutoCatchup -> ScanCheckpoint.KEY_AUTO_CATCHUP
    ScanWindow.AutoLegacyBackfill -> ScanCheckpoint.KEY_LEGACY_BACKFILL
    ScanWindow.RulesUpgrade -> ScanCheckpoint.KEY_RULES_UPGRADE
    ScanWindow.Last30Days -> ScanCheckpoint.KEY_LAST_30_DAYS
    ScanWindow.Last90Days -> ScanCheckpoint.KEY_LAST_90_DAYS
    ScanWindow.LastYear -> ScanCheckpoint.KEY_LAST_YEAR
    ScanWindow.AllTime -> ScanCheckpoint.KEY_ALL_TIME
    is ScanWindow.CustomRange -> ScanCheckpoint.KEY_CUSTOM_RANGE
    is ScanWindow.Senders -> ScanCheckpoint.KEY_SENDERS
}

/**
 * Inbox query for a scan window. [after] continues an interrupted scan without
 * re-reading committed rows; [Telephony.Sms.DATE] alone is not unique, so the
 * row id breaks ties and the caller orders by the same pair.
 */
internal fun scanSelection(
    fromMs: Long?,
    toMs: Long?,
    senders: Set<String>?,
    after: ScanPosition?,
    descending: Boolean = true,
): Pair<String?, Array<String>?> {
    val clauses = mutableListOf<String>()
    val args = mutableListOf<String>()
    fromMs?.let {
        clauses += "${Telephony.Sms.DATE} >= ?"
        args += it.toString()
    }
    toMs?.let {
        clauses += "${Telephony.Sms.DATE} <= ?"
        args += it.toString()
    }
    senders?.takeIf { it.isNotEmpty() }?.let {
        clauses += "${Telephony.Sms.ADDRESS} IN (${it.joinToString(",") { _ -> "?" }})"
        args += it
    }
    after?.let {
        val op = if (descending) "<" else ">"
        clauses += "(${Telephony.Sms.DATE} $op ? OR (${Telephony.Sms.DATE} = ? AND ${Telephony.Sms._ID} $op ?))"
        args += it.dateMs.toString()
        args += it.dateMs.toString()
        args += it.rowId.toString()
    }
    return if (clauses.isEmpty()) null to null else clauses.joinToString(" AND ") to args.toTypedArray()
}
