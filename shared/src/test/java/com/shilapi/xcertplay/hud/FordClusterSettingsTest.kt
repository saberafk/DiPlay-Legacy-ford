package com.shilapi.xcertplay.hud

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
}
