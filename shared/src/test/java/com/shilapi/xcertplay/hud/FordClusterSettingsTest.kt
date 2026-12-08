package com.shilapi.xcertplay.hud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Ford cluster switch is on unless someone turned it off. */
class FordClusterSettingsTest {
    @Test fun defaultIsOn() {
        assertTrue(FordClusterSettings.DEFAULT_ENABLED)
        assertTrue(FordClusterSettings.resolve(null))
    }

    @Test fun aStoredChoiceWins() {
        assertTrue(FordClusterSettings.resolve(true))
        assertFalse(FordClusterSettings.resolve(false))
    }

    @Test fun extraPortsAreParsedLeniently() {
        assertEquals(emptyList<Int>(), FordClusterSettings.parsePorts(null))
        assertEquals(emptyList<Int>(), FordClusterSettings.parsePorts("   "))
        assertEquals(listOf(9294, 54330), FordClusterSettings.parsePorts("9294, 54330"))
        assertEquals(listOf(9294, 54330), FordClusterSettings.parsePorts("9294 54330"))
        // Garbage, out-of-range and duplicates are dropped instead of failing the bind.
        assertEquals(listOf(9294), FordClusterSettings.parsePorts("9294,9294,abc,0,70000"))
    }

    @Test fun theBuiltInListComesFirstAndExtrasFollow() {
        val merged = FordClusterSettings.mergePorts(BaiduHudWire.NAVIGATION_PORTS, listOf(9294, 9293))
        assertEquals(9293, merged.first())
        assertEquals(BaiduHudWire.NAVIGATION_PORTS.size + 1, merged.size)
        assertTrue(9294 in merged)
    }
}
