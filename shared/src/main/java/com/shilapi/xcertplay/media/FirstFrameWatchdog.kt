package com.shilapi.xcertplay.media

/**
 * First-frame watchdog for the video path.
 *
 * It keeps two rescues apart, because only one of them is safe to repeat:
 *
 *  - **Lossless rescue** ([shouldRequestKeyFrame]): keep asking the iPhone for a fresh IDR on an
 *    adaptive cadence ([FAST_INTERVAL_NANOS] -> [SLOW_INTERVAL_NANOS] -> [SLOWEST_INTERVAL_NANOS])
 *    until the first frame renders. It ignores whether frames arrive, the hard-reset budget and the
 *    decoder's presence, so a still picture (the iPhone stops pushing video) and a decoder that
 *    could not be configured are rescued too.
 *
 *  - **Risky rebuild** ([shouldHardReset]): tearing the codec down happens only when the stream is
 *    genuinely alive (frames arriving) yet no first frame has shown within [timeoutNanos], and at
 *    most [hardResetLimit] times, so a dead stream cannot oscillate.
 *
 * A fresh codec ([onDecoderReady]) or a re-sent config ([onSessionStart]) re-arms it and clears the
 * budget; [onFirstFrameRendered] stops the rescue; [onDecoderReleased] leaves the codec case to the
 * next [onDecoderReady].
 */
internal class FirstFrameWatchdog(
    private val timeoutNanos: Long,
    private val hardResetLimit: Int,
) {
    private companion object {
        /**
         * A fresh codec retries fast: the first IDR is what unblocks the decoder. A stream that stays
         * stuck backs off, because every answer is a full frame 5-10x a P-frame and flooding those
         * into an input queue that is already struggling ends in a full discard.
         */
        const val FAST_INTERVAL_NANOS = 1_000_000_000L
        const val SLOW_INTERVAL_NANOS = 1_500_000_000L
        const val SLOWEST_INTERVAL_NANOS = 2_000_000_000L
        /** A freshly armed codec keeps the fast cadence for this long after it became ready… */
        const val FAST_WINDOW_NANOS = 8_000_000_000L
        /** …then the slow one, until this long after it became ready. */
        const val SLOW_WINDOW_NANOS = 20_000_000_000L
    }

    // Armed is an explicit flag, never derived from armedAtNanos: nanoTime has an arbitrary epoch, so
    // 0 is a legal timestamp, and `armedAtNanos > 0` would silently disarm the watchdog on a codec
    // that became ready near it.
    private var armed = false
    private var armedAtNanos = 0L
    private var renderedFrame = false
    private var hardResets = 0
    private var lastKeyFrameRequestedNanos = 0L

    /** A codec became ready; expect a fresh first frame and start the deadline. */
    fun onDecoderReady(nowNanos: Long) {
        // A fresh codec means a fresh first frame is expected again, or an earlier one would silence
        // every later deadline.
        renderedFrame = false
        armed = true
        armedAtNanos = nowNanos
    }

    fun onDecoderReleased() {
        armed = false
    }

    /**
     * A new session, possibly with byte-identical SPS/PPS, so configure() short-circuits instead of
     * rebuilding. It still resets the budget and disarms until the decoder is confirmed ready, and it
     * drops the request clock so the new session does not inherit the old one's timestamp.
     */
    fun onSessionStart() {
        lastKeyFrameRequestedNanos = 0L
        armed = false
        hardResets = 0
    }

    /** The first frame rendered; the rescue stops and any spent budget is cleared. */
    fun onFirstFrameRendered() {
        renderedFrame = true
        armed = false
        hardResets = 0
    }

    /** Records a hard reset and re-arms the deadline, so the next one is judged in a fresh window. */
    fun onHardReset(nowNanos: Long): Int {
        if (hardResets < hardResetLimit) hardResets++
        armedAtNanos = nowNanos
        return hardResets
    }

    /**
     * Whether a rebuild is warranted. It blanks the screen, so it is allowed only when the stream is
     * genuinely alive: codec ready, surface visible and frames actually arriving.
     */
    fun shouldHardReset(
        nowNanos: Long,
        decoderReady: Boolean,
        surfaceVisible: Boolean,
        framesArriving: Boolean,
    ): Boolean {
        if (!armed || !decoderReady || !surfaceVisible || !framesArriving) return false
        if (hardResets >= hardResetLimit) return false
        if (nowNanos - armedAtNanos < timeoutNanos) return false
        return true
    }

    /**
     * Whether a fresh IDR should be requested. This is the cheap, lossless rescue: it ignores
     * whether frames arrive, the hard-reset budget and the decoder's presence, and it never
     * expires - a spent budget does not stop it asking.
     */
    fun shouldRequestKeyFrame(nowNanos: Long, hasConfig: Boolean, surfaceVisible: Boolean): Boolean {
        if (renderedFrame) return false
        if (!hasConfig || !surfaceVisible) return false
        if (nowNanos - lastKeyFrameRequestedNanos < keyFrameIntervalNanos(nowNanos)) return false
        lastKeyFrameRequestedNanos = nowNanos
        return true
    }

    /**
     * How long to wait between requests: measured from the last arm, so a rebuild restarts with the
     * fast cadence while a stream that has been black for a long time stops flooding IDRs.
     */
    private fun keyFrameIntervalNanos(nowNanos: Long): Long {
        if (!armed) return FAST_INTERVAL_NANOS
        val sinceArmed = nowNanos - armedAtNanos
        return when {
            sinceArmed < FAST_WINDOW_NANOS -> FAST_INTERVAL_NANOS
            sinceArmed < SLOW_WINDOW_NANOS -> SLOW_INTERVAL_NANOS
            else -> SLOWEST_INTERVAL_NANOS
        }
    }

    fun isArmed(): Boolean = armed

    fun hardResetCount(): Int = hardResets
}
