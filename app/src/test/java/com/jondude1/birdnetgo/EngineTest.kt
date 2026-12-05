package com.jondude1.birdnetgo

import com.jondude1.birdnetgo.data.LabelStore
import com.jondude1.birdnetgo.engine.BirdMath
import com.jondude1.birdnetgo.engine.PcmRing
import com.jondude1.birdnetgo.engine.Spectrogram
import com.jondude1.birdnetgo.engine.WavWriter
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.PI
import kotlin.math.sin

class EngineTest {

    @Test
    fun sigmoidMatchesBirdNetGo() {
        assertEquals(0.5f, BirdMath.sigmoid(0f, 1f), 1e-6f)
        assertEquals(0.7310586f, BirdMath.sigmoid(1f, 1f), 1e-6f)
        // Higher sensitivity pushes the same logit closer to 1.
        assertTrue(BirdMath.sigmoid(1f, 1.5f) > BirdMath.sigmoid(1f, 1f))
        assertTrue(BirdMath.sigmoid(-30f, 1f) < 1e-6f)
    }

    @Test
    fun birdnetWeekHasFourWeeksPerMonth() {
        assertEquals(1, BirdMath.week(1, 1))
        assertEquals(4, BirdMath.week(1, 28))
        assertEquals(4, BirdMath.week(1, 31)) // days 29-31 are clamped to week 4
        assertEquals(23, BirdMath.week(6, 15))
        assertEquals(45, BirdMath.week(12, 1))
        assertEquals(48, BirdMath.week(12, 31))
    }

    @Test
    fun stepNeverShorterThanHalfASecond() {
        assertEquals(144_000L, BirdMath.stepSamples(0f))
        assertEquals(96_000L, BirdMath.stepSamples(1f))
        assertEquals(24_000L, BirdMath.stepSamples(2.5f))
        assertEquals(24_000L, BirdMath.stepSamples(3f))
    }

    @Test
    fun ringReturnsExactWindowAcrossTheWrapPoint() {
        val ring = PcmRing(1000)
        val data = ShortArray(1500) { it.toShort() }
        ring.write(data, 700)
        ring.write(data.copyOfRange(700, 1500), 800) // total 1500, wrapped once
        assertEquals(1500L, ring.total)
        val window = ring.read(1200, 300)
        assertNotNull(window)
        assertArrayEquals(data.copyOfRange(1200, 1500), window)
        assertNull("overwritten samples must not be returned", ring.read(400, 100))
        assertNull("samples not written yet must not be returned", ring.read(1400, 200))
        assertNotNull(ring.read(500, 1000))
    }

    @Test
    fun spectrogramPutsAToneOnTheRightRow() {
        val sr = 48_000
        val tone = ShortArray(sr) { (sin(2 * PI * 4000 * it / sr) * 12_000).toInt().toShort() }
        val img = Spectrogram.render(tone, sr)
        assertEquals(256, img.height)
        assertEquals((sr - 1024) / 256 + 1, img.width)

        val col = img.width / 2
        var best = 0
        var bestLum = -1
        for (row in 0 until img.height) {
            val p = img.argb[row * img.width + col]
            val lum = ((p shr 16) and 0xFF) + ((p shr 8) and 0xFF) + (p and 0xFF)
            if (lum > bestLum) { bestLum = lum; best = row }
        }
        // 4 kHz / 46.875 Hz per bin = bin 85; row 0 is the top (12 kHz).
        val expected = 255 - 85
        assertTrue("tone row $best, expected about $expected", kotlin.math.abs(best - expected) <= 2)
    }

    @Test
    fun wavFileHasCorrectHeaderAndSize() {
        val f = File.createTempFile("clip", ".wav")
        try {
            WavWriter.write(ShortArray(480) { 1 }, 48_000, f)
            val bytes = f.readBytes()
            assertEquals(44 + 960, bytes.size)
            assertEquals("RIFF", String(bytes, 0, 4))
            assertEquals("WAVE", String(bytes, 8, 4))
            assertEquals("data", String(bytes, 36, 4))
        } finally {
            f.delete()
        }
    }

    @Test
    fun labelParsingAndBirdFilter() {
        val (sci, common) = LabelStore.parse("Abroscopus albogularis_Rufous-faced Warbler")
        assertEquals("Abroscopus albogularis", sci)
        assertEquals("Rufous-faced Warbler", common)
        assertTrue(LabelStore.isBirdLabel("Turdus migratorius"))
        assertFalse(LabelStore.isBirdLabel("Dog"))
        assertFalse(LabelStore.isBirdLabel("Engine"))
        assertFalse(LabelStore.isBirdLabel("Human vocal"))
    }
}
