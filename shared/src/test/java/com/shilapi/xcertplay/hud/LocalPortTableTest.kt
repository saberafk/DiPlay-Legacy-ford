package com.shilapi.xcertplay.hud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The kernel table is the only place that says who owns a local port, so its parse must be exact. */
class LocalPortTableTest {
    private val header = "  sl  local_address rem_address   st tx_queue rx_queue tr tm->when retrnsmt   uid  timeout inode"

    @Test fun listeningRowsBecomeEntries() {
        val table = listOf(
            header,
            // 0100007F:244D = 127.0.0.1:9293, LISTEN, uid 10123
            "   0: 0100007F:244D 00000000:0000 0A 00000000:00000000 00:00000000 00000000 10123        0 1",
            // 54321 = 0xD431, LISTEN, uid 1000
            "   1: 0100007F:D431 00000000:0000 0A 00000000:00000000 00:00000000 00000000  1000        0 2",
        ).joinToString("\n")
        val entries = LocalPortTable.parse(table)
        assertEquals(2, entries.size)
        assertEquals(9293, entries[0].port)
        assertEquals(10123, entries[0].uid)
        assertEquals(54321, entries[1].port)
        assertEquals(1000, entries[1].uid)
    }

    @Test fun establishedAndNonTcpRowsAreIgnored() {
        val table = listOf(
            header,
            // ESTABLISHED (01) is somebody's connection, not a listener
            "   0: 0100007F:244D 0100007F:D431 01 00000000:00000000 00:00000000 00000000 10123 0 1",
            // A wildcard listener is a listener: 1F90 = 8080
            "   1: 00000000:1F90 00000000:0000 0A 00000000:00000000 00:00000000 00000000  1000 0 2",
        ).joinToString("\n")
        val entries = LocalPortTable.parse(table)
        assertEquals(listOf(8080), entries.map { it.port })
    }

    @Test fun malformedLinesAreSkippedInsteadOfThrowing() {
        val entries = LocalPortTable.parse(header + "\nnot-a-row\n  x: y: z\n")
        assertTrue(entries.isEmpty())
        assertTrue(LocalPortTable.parse("").isEmpty())
        assertTrue(LocalPortTable.parse("no header at all").isEmpty())
    }

    @Test fun ourOwnSocketsAreNotReportedAsHeld() {
        val entries = listOf(LocalPortTable.Entry(9293, 10123), LocalPortTable.Entry(54321, 1000))
        val held = LocalPortTable.heldByOthers(entries, ownUid = 10123)
        assertEquals(mapOf(54321 to 1000), held)
    }

    @Test fun describeFallsBackToTheUidWhenNoPackageOwnsIt() {
        assertEquals("none", LocalPortTable.describe(null, emptyMap()))
        assertEquals("9293=uid:1000", LocalPortTable.describe(null, mapOf(9293 to 1000)))
    }
}
