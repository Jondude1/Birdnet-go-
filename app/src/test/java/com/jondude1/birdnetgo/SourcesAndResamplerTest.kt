package com.jondude1.birdnetgo

import com.jondude1.birdnetgo.data.RtspUrl
import com.jondude1.birdnetgo.data.SourceCfg
import com.jondude1.birdnetgo.data.Sources
import com.jondude1.birdnetgo.engine.Resampler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import org.junit.Test

class SourcesAndResamplerTest {

    // ------------------------------------------------------------------ resampler

    private fun sine(freq: Double, rate: Int, seconds: Double, amp: Double = 0.5): FloatArray =
        FloatArray((rate * seconds).toInt()) { (amp * sin(2 * PI * freq * it / rate)).toFloat() }

    /** Amplitude (in 16-bit units) of [freq] in x[from, to) at [rate], by single-bin DFT. */
    private fun amplitude(x: ShortArray, from: Int, to: Int, rate: Int, freq: Double): Double {
        var re = 0.0
        var im = 0.0
        for (n in from until to) {
            val w = 2 * PI * freq * n / rate
            re += x[n] * cos(w)
            im -= x[n] * sin(w)
        }
        return 2 * hypot(re, im) / (to - from)
    }

    private fun run(inRate: Int, tone: Double, chunk: Int = 4096): ShortArray {
        val src = sine(tone, inRate, 1.0)
        val r = Resampler(inRate, 48000)
        val out = ArrayList<Short>()
        var pos = 0
        while (pos < src.size) {
            val n = minOf(chunk, src.size - pos)
            r.process(src.copyOfRange(pos, pos + n), n).forEach { out.add(it) }
            pos += n
        }
        return out.toShortArray()
    }

    @Test
    fun eightKilohertzUpToFortyEightKeepsTheToneAndDropsTheMirrorImages() {
        val out = run(8000, 1000.0)
        assertTrue("got ${out.size} samples", out.size in 47_900..48_000)
        val from = 3000
        val to = out.size - 3000
        val wanted = amplitude(out, from, to, 48000, 1000.0)
        assertEquals(0.5 * 32768, wanted, 0.03 * 0.5 * 32768)
        // The sound of a 8 kHz stream mirrors around 8 kHz (7k, 9k) and 16 kHz (15k, 17k): all must be gone.
        for (image in listOf(7000.0, 9000.0, 15000.0, 17000.0)) {
            val a = amplitude(out, from, to, 48000, image)
            assertTrue("image at $image Hz is ${a / wanted} of the tone", a < wanted * 0.003) // -50 dB
        }
    }

    @Test
    fun sixteenAndFortyFourOneKilohertzAlsoKeepTheirLevel() {
        for ((rate, tone) in listOf(16000 to 3000.0, 44100 to 5000.0)) {
            val out = run(rate, tone)
            val a = amplitude(out, 3000, out.size - 3000, 48000, tone)
            assertEquals("rate $rate", 0.5 * 32768, a, 0.04 * 0.5 * 32768)
        }
    }

    @Test
    fun theSameRateComesThroughUnchanged() {
        val src = sine(2000.0, 48000, 0.2)
        val out = Resampler(48000, 48000).process(src, src.size)
        assertTrue(out.size >= src.size - 30)
        for (i in out.indices) assertEquals("sample $i", src[i] * 32768, out[i].toFloat(), 2f)
    }

    @Test
    fun chunkSizeDoesNotChangeTheResult() {
        val whole = run(8000, 1234.0, chunk = 100_000)
        val tiny = run(8000, 1234.0, chunk = 37)
        val n = minOf(whole.size, tiny.size)
        assertTrue(n > 47_000)
        for (i in 0 until n) assertTrue("sample $i", abs(whole[i] - tiny[i]) <= 1)
    }

    @Test
    fun silenceStaysSilent() {
        val r = Resampler(8000, 48000)
        val out = r.process(FloatArray(8000), 8000)
        assertTrue(out.all { it.toInt() == 0 })
    }

    // ------------------------------------------------------------------ RTSP addresses

    @Test
    fun rtspAddressesAreRecognised() {
        assertTrue(RtspUrl.isValid("rtsp://192.168.1.20:554/stream1"))
        assertTrue(RtspUrl.isValid("  RTSP://frigate:8554/back_deck "))
        assertTrue(RtspUrl.isValid("rtsps://cam.local/live"))
        assertFalse(RtspUrl.isValid(""))
        assertFalse(RtspUrl.isValid("http://192.168.1.20/stream"))
        assertFalse(RtspUrl.isValid("rtsp://"))
        assertFalse(RtspUrl.isValid("192.168.1.20/stream1"))
    }

    @Test
    fun theLoginIsFoldedIntoTheAddressAndEncoded() {
        assertEquals(
            "rtsp://admin:p%40ss%2Fword%20x@192.168.1.20:554/stream1",
            RtspUrl.withCredentials("rtsp://192.168.1.20:554/stream1", "admin", "p@ss/word x"),
        )
        assertEquals("rtsp://bob@host/p", RtspUrl.withCredentials("rtsp://host/p", "bob", ""))
        // Nothing to add, or the address already has a login: leave it alone.
        assertEquals("rtsp://host/p", RtspUrl.withCredentials("rtsp://host/p", "", "secret"))
        assertEquals("rtsp://a:b@host/p", RtspUrl.withCredentials("rtsp://a:b@host/p", "x", "y"))
        assertEquals("not a url", RtspUrl.withCredentials("not a url", "x", "y"))
    }

    @Test
    fun maskedHidesTheLogin() {
        assertEquals("rtsp://***@host:554/s", RtspUrl.masked("rtsp://admin:pw@host:554/s"))
        assertEquals("rtsp://host/s", RtspUrl.masked("rtsp://host/s"))
    }

    // ------------------------------------------------------------------ sources

    @Test
    fun theTwoCamerasAndTheMicrophoneAreAlwaysThere() {
        val d = Sources.fromJson(null)
        assertEquals(listOf("back-deck", "front-porch", "phone-mic"), d.map { it.id })
        assertEquals(listOf("Back deck", "Front porch", "Phone microphone"), d.map { it.name })
        assertTrue(d.all { it.builtIn })
        assertTrue(d[0].enabled && d[1].enabled)
        assertFalse("the microphone starts switched off", d[2].enabled)
        // Nothing to open until an address is entered.
        assertFalse(d[0].ready)
        assertTrue(d[2].ready)
    }

    @Test
    fun sourcesSurviveSavingAndLoading() {
        val list = Sources.fromJson(null).toMutableList()
        list[0] = list[0].copy(url = "rtsp://10.0.0.5:8554/back_deck", username = "u", password = "p w", gain = 4.5f)
        list[1] = list[1].copy(enabled = false)
        list += SourceCfg("cam-1", "Garage", SourceCfg.TYPE_RTSP, url = "rtsp://10.0.0.6/s")
        val back = Sources.fromJson(Sources.toJson(list))
        assertEquals(list.map { it.id }, back.map { it.id })
        assertEquals("rtsp://10.0.0.5:8554/back_deck", back[0].url)
        assertEquals("p w", back[0].password)
        assertEquals(4.5f, back[0].gain, 0.001f)
        assertFalse(back[1].enabled)
        assertEquals("Garage", back[3].name)
        assertFalse("user-added cameras can be removed", back[3].builtIn)
    }

    @Test
    fun aMissingBuiltInIsPutBackAndBrokenDataFallsBackToDefaults() {
        val onlyCustom = Sources.toJson(listOf(SourceCfg("cam-9", "Shed", SourceCfg.TYPE_RTSP)))
        assertEquals(listOf("back-deck", "front-porch", "phone-mic", "cam-9"), Sources.fromJson(onlyCustom).map { it.id })
        assertEquals(3, Sources.fromJson("{ not json").size)
        assertEquals(0.7f, Sources.fromJson(null, micGain = 0.7f)[2].gain, 0.001f)
    }

    @Test
    fun changingTheAddressOrLoginMeansReopeningTheStream() {
        val a = SourceCfg("x", "X", SourceCfg.TYPE_RTSP, url = "rtsp://h/p", username = "u", password = "p")
        assertEquals(a.connectionKey(), a.copy(gain = 9f, name = "Y").connectionKey())
        assertFalse(a.connectionKey() == a.copy(password = "q").connectionKey())
        assertFalse(a.connectionKey() == a.copy(url = "rtsp://h/q").connectionKey())
    }

    @Test
    fun newCameraIdsAreUnique() {
        val list = Sources.fromJson(null) + SourceCfg("cam-1", "A", SourceCfg.TYPE_RTSP) + SourceCfg("cam-2", "B", SourceCfg.TYPE_RTSP)
        assertEquals("cam-3", Sources.newId(list))
        val removed = list.filter { it.id != "cam-1" }
        assertTrue(Sources.newId(removed) !in removed.map { it.id })
    }
}
