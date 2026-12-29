package com.ghunja.app

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/**
 * A film's sound on its way to the other phone.
 *
 * The player hands sound over up to a second before it is heard. Sent at once, it would reach the other phone
 * ahead of the picture. So every piece waits here with its film time, and leaves when this phone's speaker plays it.
 * Whatever the film has (mono, 5.1, 44.1 kHz) goes in; 48 kHz stereo comes out, 10 ms at a time.
 *
 * Plain Kotlin with no Android in it, so it runs in ordinary unit tests.
 */
class SoundLine {
    private val ring = ShortArray(KEEP * 2)
    private var first = 0L        // oldest frame still here
    private var end = 0L          // one past the newest
    private var endUs = 0L        // film time at [end]
    private var next = -1L        // the frame to send next, -1 = find it again
    private var playing = false
    private var clockUs = NONE    // film time heard at [clockAt]
    private var clockAt = 0L

    private var rate = RATE
    private var channels = 2
    private var float = false
    private var known = false
    private var between = 0.0     // where the next output frame falls between the last two input frames
    private var lastL = 0f
    private var lastR = 0f

    @Synchronized fun format(rate: Int, channels: Int, float: Boolean, pcm: Boolean) {
        this.rate = rate; this.channels = channels; this.float = float
        known = pcm && rate > 0 && channels > 0
        drop()
    }

    @Synchronized fun run(on: Boolean) { playing = on; if (!on) next = -1 }

    /** The film was moved to another minute: everything waiting is from the old one. */
    @Synchronized fun drop() { first = end; next = -1; clockUs = NONE; between = 0.0; lastL = 0f; lastR = 0f }

    @Synchronized fun clock(filmUs: Long, nanos: Long) { clockUs = filmUs; clockAt = nanos }

    /** Takes a copy of the sound in [b] without moving it. [timeUs] is the film time of its first frame. */
    @Synchronized fun put(b: ByteBuffer, timeUs: Long) {
        if (!known) return
        val bytes = if (float) 4 else 2
        val frames = b.remaining() / (bytes * channels)
        if (frames == 0) return
        if (end == first || abs(timeUs - endUs) > 40_000) { first = end; between = 0.0 }
        val d = b.duplicate().order(ByteOrder.nativeOrder())
        val step = rate.toDouble() / RATE
        var at = d.position()
        val c = FloatArray(channels)
        for (i in 0 until frames) {
            for (k in 0 until channels) {
                c[k] = if (float) d.getFloat(at) else d.getShort(at) / 32768f
                at += bytes
            }
            val l: Float
            val r: Float
            when (channels) {
                1 -> { l = c[0]; r = c[0] }
                2 -> { l = c[0]; r = c[1] }
                3 -> { l = .7f * c[0] + .5f * c[2]; r = .7f * c[1] + .5f * c[2] }
                4 -> { l = .7f * c[0] + .5f * c[2]; r = .7f * c[1] + .5f * c[3] }
                // 5.1 and up: left, right, centre, bass, back left, back right. Speech lives in the centre.
                else -> {
                    val bl = c[if (channels > 5) 4 else 3]
                    val br = c[if (channels > 5) 5 else 4]
                    l = .6f * c[0] + .6f * c[2] + .35f * bl; r = .6f * c[1] + .6f * c[2] + .35f * br
                }
            }
            while (between < 1.0) {
                val k = between.toFloat()
                add(lastL + (l - lastL) * k, lastR + (r - lastR) * k)
                between += step
            }
            between -= 1.0
            lastL = l; lastR = r
        }
        endUs = timeUs + frames * 1_000_000L / rate
    }

    private fun add(l: Float, r: Float) {
        val i = (end % KEEP).toInt() * 2
        ring[i] = (l * 32767f).toInt().coerceIn(-32768, 32767).toShort()
        ring[i + 1] = (r * 32767f).toInt().coerceIn(-32768, 32767).toShort()
        end++
        if (end - first > KEEP) first = end - KEEP
    }

    /** Writes the 10 ms being heard right now into [out]. False when there is nothing to hear. */
    @Synchronized fun take(out: ByteBuffer, nanos: Long): Boolean {
        if (!playing || clockUs == NONE || end == first) { next = -1; return false }
        val heard = clockUs + (nanos - clockAt) / 1000
        val want = end - (endUs - heard) * RATE / 1_000_000
        // Follow our own count, and only correct it when it has truly slipped: small corrections would crackle.
        if (next < 0 || abs(want - next) > RATE / 20) next = want
        if (next < first || next + FRAMES > end) { next = -1; return false }
        val s = out.order(ByteOrder.nativeOrder()).asShortBuffer()
        for (f in 0 until FRAMES) {
            val i = ((next + f) % KEEP).toInt() * 2
            s.put(ring[i]); s.put(ring[i + 1])
        }
        next += FRAMES
        return true
    }

    companion object {
        const val RATE = 48_000
        const val FRAMES = RATE / 100
        private const val KEEP = RATE * 3
        private const val NONE = Long.MIN_VALUE
    }
}
