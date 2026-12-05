package com.jondude1.birdnetgo

import com.jondude1.birdnetgo.server.ByteRange
import com.jondude1.birdnetgo.update.Updater
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ServerAndUpdateTest {

    @Test
    fun rangeHeaderForms() {
        assertEquals(0L..99L, ByteRange.parse("bytes=0-99", 1000))
        assertEquals(500L..999L, ByteRange.parse("bytes=500-", 1000))
        assertEquals(900L..999L, ByteRange.parse("bytes=-100", 1000))
        assertEquals(0L..999L, ByteRange.parse("bytes=0-5000", 1000)) // clamped to the file
        assertNull(ByteRange.parse(null, 1000))
        assertNull(ByteRange.parse("bytes=2000-", 1000)) // outside the file: send everything
        assertNull(ByteRange.parse("bytes=0-1,5-9", 1000)) // multi-range is not supported
        assertNull(ByteRange.parse("items=0-1", 1000))
        assertNull(ByteRange.parse("bytes=abc-", 1000))
    }

    @Test
    fun releaseTagBecomesBuildNumber() {
        assertEquals(17, Updater.parseBuild("v1.0.17"))
        assertEquals(3, Updater.parseBuild("1.2.3"))
        assertEquals(42, Updater.parseBuild("build-42"))
        assertNull(Updater.parseBuild("latest"))
    }
}
