package com.shilapi.xcertplay.hud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Unknown maneuver types are counted, never acted on; the count is what fills the diagnostics gap. */
class ManeuverWatchTest {
    @Test fun unknownTypesAreCountedAndSortedByCount() {
        var raw: String? = ManeuverWatch.record(null, 99)
        assertEquals("99:1", raw)
        raw = ManeuverWatch.record(raw, 57)
        raw = ManeuverWatch.record(raw, 99)
        assertEquals("99:2,57:1", raw)
    }

    @Test fun knownTypesAreNotRecorded() {
        assertNull(ManeuverWatch.record(null, 7))
        assertEquals("57:1", ManeuverWatch.record("57:1", 7))
    }

    @Test fun malformedCountersReadAsEmpty() {
        assertEquals(emptyList<Pair<Int, Int>>(), ManeuverWatch.parse(null))
        assertEquals(emptyList<Pair<Int, Int>>(), ManeuverWatch.parse("garbage"))
        assertEquals(emptyList<Pair<Int, Int>>(), ManeuverWatch.parse(":2,5:"))
        assertEquals(emptyList<Pair<Int, Int>>(), ManeuverWatch.parse("5:0"))
        assertEquals("", ManeuverWatch.format(emptyList()))
    }

    @Test fun summaryIsOneDiagnosticsLine() {
        assertNull(ManeuverWatch.summary(null))
        assertEquals("type99×2 type57×1", ManeuverWatch.summary("99:2,57:1"))
    }

    @Test fun trackingIsCapped() {
        var raw: String? = null
        for (type in 200..230) raw = ManeuverWatch.record(raw, type)
        assertEquals(ManeuverWatch.MAX_TRACKED, ManeuverWatch.parse(raw).size)
    }
}
