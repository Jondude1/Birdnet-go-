package com.jondude1.birdnetgo.server

import com.jondude1.birdnetgo.BirdApp
import com.jondude1.birdnetgo.data.Detection
import com.jondude1.birdnetgo.data.SourceCfg
import org.json.JSONObject
import java.net.URLEncoder
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** JSON shapes follow BirdNET-Go's /api/v2 so existing dashboards and integrations can read them. */
object ApiJson {
    private val zone: ZoneId get() = ZoneId.systemDefault()
    private val isoFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX")
    private val dateFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd")
    private val timeFmt = DateTimeFormatter.ofPattern("HH:mm:ss")
    private val dateTimeFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

    fun iso(ms: Long): String = Instant.ofEpochMilli(ms).atZone(zone).format(isoFmt)
    fun date(ms: Long): String = Instant.ofEpochMilli(ms).atZone(zone).format(dateFmt)
    fun time(ms: Long): String = Instant.ofEpochMilli(ms).atZone(zone).format(timeFmt)
    fun dateTime(ms: Long): String = Instant.ofEpochMilli(ms).atZone(zone).format(dateTimeFmt)

    fun imageUrl(sci: String): String = "/api/v2/media/species-image?name=" + URLEncoder.encode(sci, "UTF-8")

    /** BirdNET-Go style source object: id, type (rtsp or mic) and a display name. */
    fun source(app: BirdApp, id: String): JSONObject {
        val key = id.ifEmpty { SourceCfg.ID_MIC } // rows from before sources existed came from the microphone
        val cfg = app.prefs.value.source(key)
        return JSONObject()
            .put("id", key)
            .put("type", cfg?.type ?: if (key == SourceCfg.ID_MIC) SourceCfg.TYPE_MIC else SourceCfg.TYPE_RTSP)
            .put("displayName", cfg?.name ?: if (key == SourceCfg.ID_MIC) "Phone microphone" else key)
    }

    fun detection(app: BirdApp, d: Detection): JSONObject = JSONObject().apply {
        put("id", d.id)
        put("date", date(d.tsMs))
        put("time", time(d.tsMs))
        put("timestamp", iso(d.tsMs))
        put("scientificName", d.sci)
        put("commonName", app.labels.commonFor(d.sci))
        put("confidence", d.conf.toDouble())
        d.lat?.let { put("latitude", it) }
        d.lon?.let { put("longitude", it) }
        d.clip?.let { put("clipName", it) }
        d.spec?.let { put("spectrogramName", it) }
        put("beginTime", iso(d.tsMs))
        put("endTime", iso(d.tsMs + 3000))
        put("verified", "")
        put("locked", false)
        put("thumbnailUrl", imageUrl(d.sci))
        put("source", source(app, d.source))
        put("model", JSONObject().put("name", "BirdNET").put("version", "2.4").put("custom", false))
    }
}
