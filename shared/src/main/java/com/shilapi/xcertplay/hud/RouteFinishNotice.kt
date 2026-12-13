package com.shilapi.xcertplay.hud

/**
 * When the instrument still owes a "no route" notice.
 *
 * The instrument keeps whatever it last drew until something replaces it. A phone that disconnects
 * mid-guidance therefore leaves the route card up - on SYNC+ that is the "calculating route" screen,
 * which then survives everything until the head unit is rebooted. 109 is the message that makes it
 * drop the card and go back to its own default screen (the compass).
 *
 * One notice per idle stretch: sending it every second would be noise, and forgetting to reset when
 * guidance comes back would swallow the notice for the next disconnect.
 */
internal object RouteFinishNotice {
    /** True when a client that has not been told yet must receive 109 right now. */
    fun shouldSend(hasGuidance: Boolean, alreadyAnnounced: Boolean): Boolean =
        !hasGuidance && !alreadyAnnounced

    /** True when guidance is back, so the next idle stretch owes a fresh notice. */
    fun shouldReset(hasGuidance: Boolean): Boolean = hasGuidance
}
