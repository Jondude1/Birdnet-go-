package com.jondude1.birdnetgo.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Finds the cameras of a Frigate NVR on the local network, so their go2rtc restream addresses
 * (`rtsp://<frigate>:8554/<name>`) can be filled in without typing the names by hand.
 *
 * Frigate answers on port 5000 (`/api/config`), go2rtc on port 1984 (`/api/streams`). Only the camera and stream
 * *names* are used; any login that appears in the camera addresses is never read out or shown.
 */
object FrigateFinder {

    data class Found(
        /** Host name or address to build RTSP URLs with (no port, no scheme). */
        val host: String,
        /** go2rtc stream names: these can be opened at rtsp://host:8554/name. */
        val streams: List<String>,
        /** Camera names from Frigate's own config that have no go2rtc stream of the same name. */
        val camerasWithoutStream: List<String>,
        /** Where the answer came from, for the status line. */
        val via: String,
    )

    class NotFound(val tried: List<String>) : Exception()

    private const val API_PORT = 5000
    private const val GO2RTC_PORT = 1984
    const val RTSP_PORT = 8554

    /** "frigate.local", "http://192.168.1.50:5000/", "192.168.1.50:1984" -> host and an explicit port, if any. */
    fun parseAddress(input: String): Pair<String, Int?>? {
        var t = input.trim()
        if (t.isEmpty()) return null
        t = t.substringAfter("://", t).substringBefore('/').substringBefore('?').substringAfterLast('@')
        if (t.isEmpty() || t.any { it.isWhitespace() }) return null
        val host: String
        var port: Int? = null
        if (t.startsWith("[")) { // IPv6 literal
            host = t.substringBefore(']') + "]"
            t.substringAfter("]:", "").toIntOrNull()?.let { port = it }
        } else {
            host = t.substringBefore(':')
            if (t.contains(':')) {
                port = t.substringAfter(':').toIntOrNull() ?: return null
            }
        }
        if (host.isEmpty() || (port != null && port !in 1..65535)) return null
        return host to port
    }

    /** go2rtc `/api/streams`: a JSON object whose keys are the stream names. */
    fun parseStreamNames(json: String): List<String> = try {
        JSONObject(json).keys().asSequence().toList()
    } catch (_: Exception) {
        emptyList()
    }

    /** Frigate `/api/config`: camera names, and the names of the go2rtc streams. */
    fun parseConfig(json: String): Pair<List<String>, List<String>> = try {
        val root = JSONObject(json)
        val cameras = root.optJSONObject("cameras")?.keys()?.asSequence()?.toList() ?: emptyList()
        val streams = root.optJSONObject("go2rtc")?.optJSONObject("streams")?.keys()?.asSequence()?.toList() ?: emptyList()
        cameras to streams
    } catch (_: Exception) {
        emptyList<String>() to emptyList()
    }

    /** `rtsp://host:8554/name` with the name made safe for a path. */
    fun restreamUrl(host: String, name: String): String =
        "rtsp://$host:$RTSP_PORT/" + URLEncoder.encode(name, "UTF-8").replace("+", "%20")

    /** Which built-in source a camera name looks like: [SourceCfg.ID_BACK_DECK], [SourceCfg.ID_FRONT_PORCH] or null. */
    fun guessSource(name: String): String? {
        val n = name.lowercase().replace('-', '_').replace(' ', '_')
        return when {
            "porch" in n || n.startsWith("front") -> SourceCfg.ID_FRONT_PORCH
            "deck" in n || n.startsWith("back") || "backyard" in n || "patio" in n -> SourceCfg.ID_BACK_DECK
            else -> null
        }
    }

    /** Lists main streams before their `_sub` twins, otherwise alphabetically. */
    fun ordered(names: Collection<String>): List<String> =
        names.distinct().sortedWith(compareBy({ it.lowercase().endsWith("_sub") }, { it.lowercase() }))

    /** Asks Frigate and go2rtc (blocking network calls; runs on the IO dispatcher). */
    suspend fun find(input: String): Found = withContext(Dispatchers.IO) {
        val (host, explicitPort) = parseAddress(input) ?: throw NotFound(emptyList())
        val tried = ArrayList<String>()
        val streams = LinkedHashSet<String>()
        val cameras = LinkedHashSet<String>()
        var via = ""

        val frigatePorts = if (explicitPort != null && explicitPort != GO2RTC_PORT) listOf(explicitPort) else listOf(API_PORT)
        val go2rtcPorts = listOf(GO2RTC_PORT)

        for (p in frigatePorts) {
            tried += "$host:$p"
            httpGet("http://$host:$p/api/config")?.let { body ->
                val (cams, strs) = parseConfig(body)
                if (cams.isNotEmpty() || strs.isNotEmpty()) {
                    cameras += cams
                    streams += strs
                    via = "Frigate ($host:$p)"
                }
            }
        }
        for (p in go2rtcPorts) {
            tried += "$host:$p"
            httpGet("http://$host:$p/api/streams")?.let { body ->
                val names = parseStreamNames(body)
                if (names.isNotEmpty()) {
                    streams += names
                    if (via.isEmpty()) via = "go2rtc ($host:$p)"
                }
            }
        }
        if (streams.isEmpty() && cameras.isEmpty()) throw NotFound(tried)
        Found(
            host = host,
            streams = ordered(streams),
            camerasWithoutStream = ordered(cameras.filter { it !in streams }),
            via = via,
        )
    }

    private fun httpGet(url: String): String? = try {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 3500
        c.readTimeout = 5000
        c.requestMethod = "GET"
        try {
            if (c.responseCode == 200) c.inputStream.bufferedReader().use { it.readText() } else null
        } finally {
            c.disconnect()
        }
    } catch (_: Exception) {
        null
    }
}
