package com.jondude1.birdnetgo

import com.jondude1.birdnetgo.data.FrigateFinder
import com.jondude1.birdnetgo.data.SourceCfg
import fi.iki.elonen.NanoHTTPD
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.ServerSocket

class FrigateFinderTest {

    private val config = """
        {
          "cameras": {
            "back_deck": {"ffmpeg": {"inputs": [{"path": "rtsp://*:*@192.168.1.31:554/stream1", "roles": ["detect"]}]}},
            "back_deck_sub": {"ffmpeg": {"inputs": [{"path": "rtsp://127.0.0.1:8554/back_deck_sub"}]}},
            "porch": {"ffmpeg": {"inputs": [{"path": "rtsp://127.0.0.1:8554/porch"}]}},
            "driveway": {"ffmpeg": {"inputs": [{"path": "rtsp://127.0.0.1:8554/driveway_x"}]}}
          },
          "go2rtc": {"streams": {"back_deck": ["rtsp://admin:secret@192.168.1.31:554/stream1"], "porch": "rtsp://192.168.1.32/stream1"}}
        }
    """.trimIndent()

    @Test
    fun addressesAreParsedFromWhatPeopleType() {
        assertEquals("192.168.1.50" to null, FrigateFinder.parseAddress("192.168.1.50"))
        assertEquals("frigate.local" to 5000, FrigateFinder.parseAddress("http://frigate.local:5000/"))
        assertEquals("100.64.1.2" to 1984, FrigateFinder.parseAddress("  100.64.1.2:1984  "))
        assertEquals("frigate" to null, FrigateFinder.parseAddress("https://admin:pw@frigate/ui?x=1"))
        assertEquals("[fd00::1]" to 5000, FrigateFinder.parseAddress("[fd00::1]:5000"))
        assertNull(FrigateFinder.parseAddress(""))
        assertNull(FrigateFinder.parseAddress("two words"))
        assertNull(FrigateFinder.parseAddress("host:notaport"))
        assertNull(FrigateFinder.parseAddress("host:99999"))
    }

    @Test
    fun cameraAndStreamNamesAreReadFromFrigateAndGo2rtc() {
        val (cams, streams) = FrigateFinder.parseConfig(config)
        assertEquals(setOf("back_deck", "back_deck_sub", "porch", "driveway"), cams.toSet())
        assertEquals(setOf("back_deck", "porch"), streams.toSet())
        assertEquals(setOf("a", "b_sub"), FrigateFinder.parseStreamNames("""{"a": {"producers": []}, "b_sub": {}}""").toSet())
        assertTrue(FrigateFinder.parseStreamNames("not json").isEmpty())
        assertTrue(FrigateFinder.parseConfig("[]").first.isEmpty())
    }

    @Test
    fun cameraNamesAreMatchedToTheTwoBuiltInSources() {
        for (n in listOf("back_deck", "back_deck_sub", "Back Deck", "backyard", "deck_cam", "patio")) {
            assertEquals(n, SourceCfg.ID_BACK_DECK, FrigateFinder.guessSource(n))
        }
        for (n in listOf("porch", "front_porch", "front_door", "porch-cam")) {
            assertEquals(n, SourceCfg.ID_FRONT_PORCH, FrigateFinder.guessSource(n))
        }
        for (n in listOf("driveway", "garage_cam", "office", "living_room")) assertNull(n, FrigateFinder.guessSource(n))
    }

    @Test
    fun restreamAddressesAndOrdering() {
        assertEquals("rtsp://192.168.1.50:8554/back_deck", FrigateFinder.restreamUrl("192.168.1.50", "back_deck"))
        assertEquals("rtsp://h:8554/front%20porch%2Fcam", FrigateFinder.restreamUrl("h", "front porch/cam"))
        assertEquals(listOf("a", "porch", "back_deck_sub", "porch_sub"), FrigateFinder.ordered(listOf("porch_sub", "porch", "back_deck_sub", "a", "a")))
    }

    @Test
    fun findAsksFrigateAndReportsTheStreamsAndTheCamerasWithoutOne() {
        val port = ServerSocket(0).use { it.localPort }
        val server = object : NanoHTTPD("127.0.0.1", port) {
            override fun serve(session: IHTTPSession): Response =
                if (session.uri == "/api/config") newFixedLengthResponse(Response.Status.OK, "application/json", config)
                else newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "no")
        }
        server.start(NanoHTTPD.SOCKET_READ_TIMEOUT, false)
        try {
            val found = runBlocking { FrigateFinder.find("127.0.0.1:$port") }
            assertEquals("127.0.0.1", found.host)
            assertEquals(listOf("back_deck", "porch"), found.streams)
            assertEquals(listOf("driveway", "back_deck_sub"), found.camerasWithoutStream)
            assertTrue(found.via.startsWith("Frigate"))
            // The login that is in the config must not show up anywhere in what we hand to the screen.
            assertTrue(!found.toString().contains("secret"))
        } finally {
            server.stop()
        }
    }

    @Test
    fun findSaysWhatItTriedWhenNothingAnswers() {
        val free = ServerSocket(0).use { it.localPort }
        try {
            runBlocking { FrigateFinder.find("127.0.0.1:$free") }
            fail("expected NotFound")
        } catch (e: FrigateFinder.NotFound) {
            assertTrue(e.tried.contains("127.0.0.1:$free"))
        }
    }
}
