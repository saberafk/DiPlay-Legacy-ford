package com.shilapi.xcertplay.hud

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The idle notice exists so a disconnected phone cannot leave the route card stuck on screen. */
class RouteFinishNoticeTest {
    @Test fun idleAndNeverAnnouncedSends() {
        assertTrue(RouteFinishNotice.shouldSend(hasGuidance = false, alreadyAnnounced = false))
    }

    @Test fun idleAndAlreadyAnnouncedStaysQuiet() {
        assertFalse(RouteFinishNotice.shouldSend(hasGuidance = false, alreadyAnnounced = true))
    }

    @Test fun guidanceRunningNeverSends() {
        assertFalse(RouteFinishNotice.shouldSend(hasGuidance = true, alreadyAnnounced = false))
        assertFalse(RouteFinishNotice.shouldSend(hasGuidance = true, alreadyAnnounced = true))
    }

    @Test fun guidanceComingBackResetsTheNotice() {
        assertTrue(RouteFinishNotice.shouldReset(hasGuidance = true))
        assertFalse(RouteFinishNotice.shouldReset(hasGuidance = false))
    }
}
