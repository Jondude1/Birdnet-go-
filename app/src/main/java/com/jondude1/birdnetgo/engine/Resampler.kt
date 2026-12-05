package com.jondude1.birdnetgo.engine

import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sin

/**
 * Streaming windowed-sinc resampler for mono audio.
 *
 * Cameras send 8 or 16 kHz audio; BirdNET wants 48 kHz. Plain linear interpolation would leave mirror
 * images of the sound above the camera's own band, so this uses a proper low-pass kernel instead
 * (24 taps, Hann window, 512 sub-sample phases). Input can arrive in chunks of any size.
 */
class Resampler(val inRate: Int, val outRate: Int) {

    private val step = inRate.toDouble() / outRate
    private val cutoff = min(1.0, outRate.toDouble() / inRate)
    private val half = ceil(HALF_ZERO_CROSSINGS / cutoff).toInt()
    private val taps = 2 * half
    private val table = FloatArray(PHASES * taps)

    // pend[0] is input sample number `base`; the first `half` entries start as silence before the stream.
    private var pend = FloatArray(8192)
    private var pendLen = half
    private var base = -half.toLong()
    private var t = 0.0

    init {
        for (phase in 0 until PHASES) {
            val frac = phase.toDouble() / PHASES
            var sum = 0.0
            for (j in 0 until taps) {
                val x = (j - half + 1) - frac
                val w = kernel(x, cutoff, half)
                table[phase * taps + j] = w.toFloat()
                sum += w
            }
            // Exactly unity gain at DC for every phase.
            if (sum != 0.0) for (j in 0 until taps) table[phase * taps + j] = (table[phase * taps + j] / sum).toFloat()
        }
    }

    /** Feeds [n] samples (full scale = ±1.0) and returns the 16-bit samples that became available. */
    fun process(src: FloatArray, n: Int): ShortArray {
        if (n <= 0) return EMPTY
        if (pendLen + n > pend.size) pend = pend.copyOf(maxOf(pend.size * 2, pendLen + n))
        System.arraycopy(src, 0, pend, pendLen, n)
        pendLen += n

        val out = ShortArray(((pendLen / step) + 2).toInt())
        var count = 0
        val end = base + pendLen // first index we do not have yet
        while (true) {
            var i0 = floor(t).toLong()
            var phase = ((t - i0) * PHASES + 0.5).toInt()
            if (phase >= PHASES) {
                phase = 0
                i0 += 1
            }
            if (i0 + half >= end) break // needs samples that have not arrived
            val from = (i0 - half + 1 - base).toInt()
            val row = phase * taps
            var acc = 0f
            for (j in 0 until taps) acc += pend[from + j] * table[row + j]
            val v = (acc * 32768f).toInt()
            if (count < out.size) out[count++] = (if (v > 32767) 32767 else if (v < -32768) -32768 else v).toShort()
            t += step
        }

        // Forget input that no later output can reach.
        val keepFrom = floor(t).toLong() - half + 1
        val drop = (keepFrom - base).toInt()
        if (drop > 0) {
            System.arraycopy(pend, drop, pend, 0, pendLen - drop)
            pendLen -= drop
            base += drop
        }
        return if (count == out.size) out else out.copyOf(count)
    }

    private companion object {
        const val HALF_ZERO_CROSSINGS = 12.0
        const val PHASES = 512
        val EMPTY = ShortArray(0)

        fun kernel(x: Double, cutoff: Double, half: Int): Double {
            if (kotlin.math.abs(x) >= half) return 0.0
            val a = PI * cutoff * x
            val sinc = if (kotlin.math.abs(a) < 1e-12) 1.0 else sin(a) / a
            val window = 0.5 * (1.0 + cos(PI * x / half))
            return cutoff * sinc * window
        }
    }
}
