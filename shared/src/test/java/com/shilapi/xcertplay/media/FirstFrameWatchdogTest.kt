package com.shilapi.xcertplay.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The four ways the first-frame watchdog used to go silent; see docs/FIRST-FRAME-BASELINE.md. */
class FirstFrameWatchdogTest {
    private companion object {
        const val SEC = 1_000_000_000L
        const val TIMEOUT = 8 * SEC
        const val LIMIT = 3
    }

    private fun watchdog() = FirstFrameWatchdog(timeoutNanos = TIMEOUT, hardResetLimit = LIMIT)

    @Test fun aFreshDecoderIsArmedEvenWhenItsNanoTimeIsZero() {
        // nanoTime 0 is a legal timestamp: deriving "armed" from armedAtNanos > 0 used to disarm the
        // watchdog for the whole session on a device whose codec became ready near it.
        val dog = watchdog()
        dog.onDecoderReady(0L)
        assertTrue(dog.isArmed())
        assertTrue(dog.shouldHardReset(TIMEOUT, decoderReady = true, surfaceVisible = true, framesArriving = true))
    }

    @Test fun aStillPictureNeverRebuildsButKeepsGettingKeyFrames() {
        val dog = watchdog()
        dog.onDecoderReady(0L)
        // The iPhone stopped pushing video, so no frame arrives: a rebuild would blank the screen.
        assertFalse(dog.shouldHardReset(TIMEOUT * 4, decoderReady = true, surfaceVisible = true, framesArriving = false))
        assertTrue(dog.shouldRequestKeyFrame(SEC, hasConfig = true, surfaceVisible = true))
    }

    @Test fun aResentConfigRearmsTheDeadlineAndClearsTheSpentBudget() {
        val dog = watchdog()
        dog.onDecoderReady(0L)
        repeat(LIMIT) {
            assertTrue(dog.shouldHardReset(TIMEOUT * (it + 1), true, true, true))
            dog.onHardReset(TIMEOUT * (it + 1))
        }
        assertEquals(LIMIT, dog.hardResetCount())
        // Byte-identical SPS/PPS short-circuits configure(), so the session has to re-arm from here.
        dog.onSessionStart()
        assertFalse(dog.isArmed())
        assertTrue(dog.shouldRequestKeyFrame(TIMEOUT * 5, hasConfig = true, surfaceVisible = true))
        dog.onDecoderReady(TIMEOUT * 5)
        assertEquals(0, dog.hardResetCount())
        assertTrue(dog.shouldHardReset(TIMEOUT * 6, true, true, true))
    }

    @Test fun theRescueOutlivesTheBudgetAndTheDecoder() {
        val dog = watchdog()
        dog.onDecoderReady(0L)
        repeat(LIMIT) { dog.onHardReset(0L) }
        dog.onDecoderReleased()
        assertFalse(dog.isArmed())
        assertFalse(dog.shouldHardReset(TIMEOUT * 2, decoderReady = false, surfaceVisible = true, framesArriving = true))
        // Recovery here is lossless and repeatable: it needs a config and a surface, nothing else.
        assertTrue(dog.shouldRequestKeyFrame(TIMEOUT * 2, hasConfig = true, surfaceVisible = true))
        assertTrue(dog.shouldRequestKeyFrame(TIMEOUT * 3, hasConfig = true, surfaceVisible = true))
    }

    @Test fun rebuildsAreBounded() {
        val dog = watchdog()
        dog.onDecoderReady(0L)
        repeat(LIMIT) {
            assertTrue(dog.shouldHardReset(TIMEOUT * (it + 1), true, true, true))
            dog.onHardReset(TIMEOUT * (it + 1))
        }
        assertFalse(dog.shouldHardReset(TIMEOUT * 10, true, true, true))
    }

    @Test fun aFirstFrameStopsTheRescue() {
        val dog = watchdog()
        dog.onDecoderReady(0L)
        assertTrue(dog.shouldRequestKeyFrame(SEC, true, true))
        dog.onFirstFrameRendered()
        assertFalse(dog.shouldRequestKeyFrame(TIMEOUT * 5, true, true))
        assertFalse(dog.shouldHardReset(TIMEOUT * 5, true, true, true))
    }

    @Test fun aRequestNeedsAConfigAndAVisibleSurface() {
        val dog = watchdog()
        dog.onDecoderReady(0L)
        assertFalse(dog.shouldRequestKeyFrame(SEC, hasConfig = false, surfaceVisible = true))
        assertFalse(dog.shouldRequestKeyFrame(SEC, hasConfig = true, surfaceVisible = false))
    }

    @Test fun requestsBackOffFromOneToTwoSeconds() {
        val dog = watchdog()
        dog.onDecoderReady(0L)
        // Fast cadence while the codec is fresh: one request per second.
        assertFalse(dog.shouldRequestKeyFrame(SEC / 2, true, true))
        assertTrue(dog.shouldRequestKeyFrame(SEC, true, true))
        assertFalse(dog.shouldRequestKeyFrame(SEC + SEC / 2, true, true))
        assertTrue(dog.shouldRequestKeyFrame(2 * SEC, true, true))
        // Still black after the fast window: one per 1.5 s, so a struggling input queue is not flooded.
        assertTrue(dog.shouldRequestKeyFrame(10 * SEC, true, true))
        assertFalse(dog.shouldRequestKeyFrame(11 * SEC, true, true))
        assertTrue(dog.shouldRequestKeyFrame(11 * SEC + SEC / 2, true, true))
        // And one per 2 s once the stream has been stuck for a long time.
        assertTrue(dog.shouldRequestKeyFrame(21 * SEC, true, true))
        assertFalse(dog.shouldRequestKeyFrame(21 * SEC + SEC, true, true))
        assertTrue(dog.shouldRequestKeyFrame(23 * SEC, true, true))
    }
}
