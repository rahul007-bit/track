package app.track.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ScanCheckpointTest {

    private val allTime = ScanCheckpoint(
        windowKey = ScanCheckpoint.KEY_ALL_TIME,
        bounds = ScanBounds(fromMs = null, toMs = null, label = "All SMS"),
        lastDateMs = 5_000L,
        lastRowId = 42L,
        processed = 7,
        total = 9,
        newTransactions = 1,
        newNeedsReview = 2,
        newBills = 1,
        scanStartedMs = 100L,
        rulesRevision = 12,
        maxSeenMs = 9_000L,
        descending = true,
        reviewBaselineId = 123L,
    )

    @Test
    fun `a checkpoint round trips through its single-line format`() {
        assertEquals(allTime, ScanCheckpoint.decode(allTime.encode()))
    }

    @Test
    fun `senders and custom ranges survive the round trip`() {
        val senders = allTime.copy(
            windowKey = ScanCheckpoint.KEY_SENDERS,
            bounds = ScanBounds(
                fromMs = null,
                toMs = null,
                label = "Selected senders (2)",
                senders = setOf("AD-SLCBNK-S", "JD-KOTAKB-S"),
            ),
        )
        assertEquals(senders, ScanCheckpoint.decode(senders.encode()))

        val custom = allTime.copy(
            windowKey = ScanCheckpoint.KEY_CUSTOM_RANGE,
            bounds = ScanBounds(fromMs = 111L, toMs = 222L, label = "1 Dec 25 – 2 Dec 25"),
        )
        assertEquals(custom, ScanCheckpoint.decode(custom.encode()))
    }

    @Test
    fun `only well-formed checkpoints decode`() {
        assertNull(ScanCheckpoint.decode(null))
        assertNull(ScanCheckpoint.decode(""))
        assertNull(ScanCheckpoint.decode("garbage"))
        assertNull(ScanCheckpoint.decode(allTime.encode().replaceFirst("|all_time|", "|unknown|")))
    }

    @Test
    fun `a checkpoint only resumes the window it was made for`() {
        assertTrue(allTime.belongsTo(ScanWindow.AllTime))
        assertFalse(allTime.belongsTo(ScanWindow.Last30Days))
        assertFalse(allTime.belongsTo(ScanWindow.AutoCatchup))

        val custom = allTime.copy(
            windowKey = ScanCheckpoint.KEY_CUSTOM_RANGE,
            bounds = ScanBounds(fromMs = 10L, toMs = 20L, label = "range"),
        )
        assertTrue(custom.belongsTo(ScanWindow.CustomRange(10L, 20L)))
        assertFalse(custom.belongsTo(ScanWindow.CustomRange(10L, 21L)))

        val senders = allTime.copy(
            windowKey = ScanCheckpoint.KEY_SENDERS,
            bounds = ScanBounds(fromMs = null, toMs = null, label = "one", senders = setOf("A")),
        )
        assertTrue(senders.belongsTo(ScanWindow.Senders(setOf("A"))))
        assertFalse(senders.belongsTo(ScanWindow.Senders(setOf("A", "B"))))
    }

    @Test
    fun `the stored window is rebuilt for a resume`() {
        assertEquals(ScanWindow.AutoCatchup, allTime.copy(windowKey = ScanCheckpoint.KEY_AUTO_CATCHUP).toWindow())
        assertEquals(
            ScanWindow.RulesUpgrade,
            allTime.copy(windowKey = ScanCheckpoint.KEY_RULES_UPGRADE).toWindow(),
        )
        assertEquals(
            ScanWindow.CustomRange(10L, 20L),
            allTime.copy(
                windowKey = ScanCheckpoint.KEY_CUSTOM_RANGE,
                bounds = ScanBounds(fromMs = 10L, toMs = 20L, label = "range"),
            ).toWindow(),
        )
        assertEquals(
            ScanWindow.Senders(setOf("A")),
            allTime.copy(
                windowKey = ScanCheckpoint.KEY_SENDERS,
                bounds = ScanBounds(fromMs = null, toMs = null, label = "one", senders = setOf("A")),
            ).toWindow(),
        )
    }

    @Test
    fun `a position only exists once a chunk committed`() {
        assertNull(allTime.copy(lastDateMs = null, lastRowId = null).position)
        assertNull(allTime.copy(lastRowId = null).position)
        assertEquals(ScanPosition(dateMs = 5_000L, rowId = 42L), allTime.position)
    }

    @Test
    fun `the resume selection continues after the stored position`() {
        val (clause, args) = scanSelection(
            fromMs = 1_000L,
            toMs = 2_000L,
            senders = null,
            after = ScanPosition(dateMs = 5_000L, rowId = 42L),
            descending = true,
        )

        assertEquals(
            "date >= ? AND date <= ? AND (date < ? OR (date = ? AND _id < ?))",
            clause,
        )
        assertEquals(listOf("1000", "2000", "5000", "5000", "42"), args?.toList())

        val (ascClause, ascArgs) = scanSelection(
            fromMs = 1_000L,
            toMs = 2_000L,
            senders = null,
            after = ScanPosition(dateMs = 5_000L, rowId = 42L),
            descending = false,
        )
        assertEquals(
            "date >= ? AND date <= ? AND (date > ? OR (date = ? AND _id > ?))",
            ascClause,
        )
        assertEquals(listOf("1000", "2000", "5000", "5000", "42"), ascArgs?.toList())
    }

    @Test
    fun `sender scans keep the address filter before the resume position`() {
        val (clause, args) = scanSelection(
            fromMs = null,
            toMs = null,
            senders = setOf("AD-SLCBNK-S"),
            after = ScanPosition(dateMs = 7L, rowId = 3L),
            descending = true,
        )

        assertEquals("address IN (?) AND (date < ? OR (date = ? AND _id < ?))", clause)
        assertEquals(listOf("AD-SLCBNK-S", "7", "7", "3"), args?.toList())
    }

    @Test
    fun `legacy v1 checkpoint decodes as ascending with no maxSeenMs`() {
        val legacy = "1|all_time|||All SMS||5000|42|60000|112000|250|53000|15|1000|14"
        val decoded = ScanCheckpoint.decode(legacy)
        assertEquals(ScanWindow.AllTime, decoded?.toWindow())
        assertEquals(5000L, decoded?.lastDateMs)
        assertEquals(14, decoded?.rulesRevision)
        assertEquals(false, decoded?.descending)
        assertNull(decoded?.maxSeenMs)
        assertNull(decoded?.reviewBaselineId)
    }

    @Test
    fun `v2 checkpoint decodes with no review baseline`() {
        val v2 = "2|all_time|||All SMS||5000|42|7|9|1|2|1|100|12|9000|1"
        val decoded = ScanCheckpoint.decode(v2)
        assertEquals(ScanWindow.AllTime, decoded?.toWindow())
        assertEquals(9_000L, decoded?.maxSeenMs)
        assertEquals(true, decoded?.descending)
        assertNull(decoded?.reviewBaselineId)
    }

    @Test
    fun `an unbounded first run has no selection`() {
        val (clause, args) = scanSelection(fromMs = null, toMs = null, senders = null, after = null)

        assertNull(clause)
        assertNull(args)
    }
}
