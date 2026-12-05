package com.jondude1.birdnetgo.engine

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

/** Short-time Fourier transform rendered as a "magma"-style image, 0..12 kHz, low frequencies at the bottom. */
object Spectrogram {
    const val FFT_SIZE = 1024
    const val HOP = 256
    const val MAX_HZ = 12_000
    private const val DYNAMIC_RANGE_DB = 75f

    class Image(val width: Int, val height: Int, val argb: IntArray)

    private val window = FloatArray(FFT_SIZE) { (0.5 - 0.5 * cos(2.0 * PI * it / (FFT_SIZE - 1))).toFloat() }
    private val cosT = FloatArray(FFT_SIZE / 2) { cos(-2.0 * PI * it / FFT_SIZE).toFloat() }
    private val sinT = FloatArray(FFT_SIZE / 2) { sin(-2.0 * PI * it / FFT_SIZE).toFloat() }
    private val palette: IntArray = buildPalette()

    fun render(pcm: ShortArray, sampleRate: Int = BirdMath.SAMPLE_RATE): Image {
        val bins = (MAX_HZ.toLong() * FFT_SIZE / sampleRate).toInt().coerceIn(8, FFT_SIZE / 2)
        val frames = if (pcm.size < FFT_SIZE) 1 else (pcm.size - FFT_SIZE) / HOP + 1
        val db = FloatArray(frames * bins)
        val re = FloatArray(FFT_SIZE)
        val im = FloatArray(FFT_SIZE)
        var maxDb = -200f
        for (f in 0 until frames) {
            val off = f * HOP
            for (i in 0 until FFT_SIZE) {
                val s = if (off + i < pcm.size) pcm[off + i] / 32768f else 0f
                re[i] = s * window[i]
                im[i] = 0f
            }
            fft(re, im)
            for (b in 0 until bins) {
                val p = re[b] * re[b] + im[b] * im[b]
                val v = 10f * log10(p + 1e-12f)
                db[f * bins + b] = v
                if (v > maxDb) maxDb = v
            }
        }
        val floor = maxDb - DYNAMIC_RANGE_DB
        val out = IntArray(frames * bins)
        for (f in 0 until frames) {
            for (b in 0 until bins) {
                val norm = ((db[f * bins + b] - floor) / DYNAMIC_RANGE_DB).coerceIn(0f, 1f)
                out[(bins - 1 - b) * frames + f] = palette[(norm * 255f).toInt()]
            }
        }
        return Image(frames, bins, out)
    }

    /** In-place iterative radix-2 FFT, size [FFT_SIZE]. */
    internal fun fft(re: FloatArray, im: FloatArray) {
        val n = FFT_SIZE
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }
        var len = 2
        while (len <= n) {
            val half = len shr 1
            val step = n / len
            var i = 0
            while (i < n) {
                var k = 0
                for (m in i until i + half) {
                    val wr = cosT[k]
                    val wi = sinT[k]
                    val xr = re[m + half] * wr - im[m + half] * wi
                    val xi = re[m + half] * wi + im[m + half] * wr
                    re[m + half] = re[m] - xr
                    im[m + half] = im[m] - xi
                    re[m] += xr
                    im[m] += xi
                    k += step
                }
                i += len
            }
            len = len shl 1
        }
    }

    /** Magnitude helper for tests. */
    internal fun magnitude(re: Float, im: Float): Float = sqrt(re * re + im * im)

    private fun buildPalette(): IntArray {
        val stops = arrayOf(
            intArrayOf(0, 0, 4),
            intArrayOf(40, 11, 84),
            intArrayOf(101, 21, 110),
            intArrayOf(159, 42, 99),
            intArrayOf(212, 72, 66),
            intArrayOf(245, 125, 21),
            intArrayOf(250, 193, 39),
            intArrayOf(252, 255, 164),
        )
        return IntArray(256) { i ->
            val pos = i / 255f * (stops.size - 1)
            val lo = pos.toInt().coerceAtMost(stops.size - 2)
            val t = pos - lo
            val r = (stops[lo][0] + (stops[lo + 1][0] - stops[lo][0]) * t).toInt()
            val g = (stops[lo][1] + (stops[lo + 1][1] - stops[lo][1]) * t).toInt()
            val b = (stops[lo][2] + (stops[lo + 1][2] - stops[lo][2]) * t).toInt()
            (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
    }
}
