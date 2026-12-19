package com.shilapi.xcertplay.media

import android.media.MediaCodec
import android.util.Log
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/**
 * Cross-session warm pool for the main-screen decoder.
 *
 * A decoder that actually rendered a frame is parked here for up to [TTL_NANOS] and adopted by the
 * next session with the same mime and size, instead of paying the ~4 s hardware create again.
 * Adoption is setOutputSurface + flush + re-submit CSD, never a full configure.
 *
 * The TTL is short and the pool is capped because a parked decoder keeps holding one of the few VPU
 * instances the SoC has: park too many for too long and the next create fails with nothing on screen
 * to explain it. Two entries cover "the same connection dropped and came back", which is the case
 * this exists for.
 */
object VideoDecoderWarmPool {
    private const val TAG = "xcertplay-usb"
    private const val TTL_NANOS = 120_000_000_000L
    private const val SWEEP_SECONDS = 60L

    private val pool = WarmCodecPool(TTL_NANOS)
    private val sweep: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "carplay-warm-pool").apply { isDaemon = true }
    }

    init {
        try {
            sweep.scheduleWithFixedDelay({ pool.discardExpired() }, SWEEP_SECONDS, SWEEP_SECONDS, TimeUnit.SECONDS)
        } catch (_: Throwable) {
            // Scheduling must never break the sink that parks into this pool.
        }
    }

    /** A parked codec handed to the sink, with how long it had been parked. */
    class Taken(val codec: MediaCodec, val mime: String, val width: Int, val height: Int, val ageMs: Long)

    fun take(mime: String, width: Int, height: Int): Taken? = pool.take(mime, width, height)

    /** Whether a parked decoder can serve this stream, so a prewarm would only add a second instance. */
    fun has(mime: String, width: Int, height: Int): Boolean = pool.has(mime, width, height)

    fun park(codec: MediaCodec, mime: String, width: Int, height: Int) = pool.park(codec, mime, width, height)

    fun summary(): String = pool.summary()

    private class WarmCodecPool(private val ttlNanos: Long) {
        private val maxEntries = 2

        private data class Entry(
            val codec: MediaCodec,
            val mime: String,
            val width: Int,
            val height: Int,
            val parkedAtNanos: Long,
        )

        private val entries = mutableListOf<Entry>()

        /**
         * Re-check the entry before handing it out: the sweeper runs once a minute, so an expired or
         * already-stopped codec can still be listed. Rebuilding once is cheaper than adopting a corpse.
         */
        @Synchronized fun take(mime: String, width: Int, height: Int): Taken? {
            val now = System.nanoTime()
            entries.removeAll { entry ->
                if (now - entry.parkedAtNanos < ttlNanos) return@removeAll false
                Log.i(TAG, "video decoder warm pool dropped an expired " + entry.width + "x" + entry.height + " codec at take")
                releaseQuietly(entry.codec)
                true
            }
            val index = entries.indexOfFirst { it.mime == mime && it.width == width && it.height == height }
            if (index < 0) return null
            val entry = entries.removeAt(index)
            if (runCatching { entry.codec.name }.getOrNull().isNullOrEmpty()) {
                Log.w(TAG, "video decoder warm pool dropped a dead codec at take")
                releaseQuietly(entry.codec)
                return null
            }
            return Taken(entry.codec, entry.mime, entry.width, entry.height, (now - entry.parkedAtNanos) / 1_000_000)
        }

        @Synchronized fun has(mime: String, width: Int, height: Int): Boolean {
            val now = System.nanoTime()
            return entries.any {
                it.mime == mime && it.width == width && it.height == height && now - it.parkedAtNanos < ttlNanos
            }
        }

        private fun releaseQuietly(codec: MediaCodec) {
            runCatching { codec.stop() }
            runCatching { codec.release() }
        }

        @Synchronized fun park(codec: MediaCodec, mime: String, width: Int, height: Int) {
            // One codec per mime/size is enough; a second would only take another VPU instance.
            if (entries.any { it.mime == mime && it.width == width && it.height == height }) {
                releaseQuietly(codec)
                return
            }
            while (entries.size >= maxEntries) {
                val oldest = entries.minByOrNull { it.parkedAtNanos } ?: break
                entries.remove(oldest)
                releaseQuietly(oldest.codec)
                Log.i(TAG, "video decoder warm pool evicted the oldest codec (" + oldest.mime + " parked)")
            }
            entries.add(Entry(codec, mime, width, height, System.nanoTime()))
        }

        @Synchronized fun discardExpired() {
            val now = System.nanoTime()
            entries.removeAll { entry ->
                if (now - entry.parkedAtNanos < ttlNanos) return@removeAll false
                val name = runCatching { entry.codec.name }.getOrNull() ?: "codec"
                Log.i(TAG, "video decoder warm pool releasing a codec (" + name + ")")
                releaseInPool(entry.codec)
                true
            }
        }

        private fun releaseInPool(codec: MediaCodec) {
            runCatching { codec.stop() }
            runCatching { codec.release() }
        }

        @Synchronized fun summary(): String {
            val names = entries.map { it.mime + " " + it.width + "x" + it.height }
            return if (names.isEmpty()) "pool empty" else names.joinToString()
        }
    }
}
