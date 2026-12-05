package com.jondude1.birdnetgo.server

import android.util.Base64
import com.jondude1.birdnetgo.BirdApp
import com.jondude1.birdnetgo.BuildConfig
import com.jondude1.birdnetgo.engine.EngineStatus
import fi.iki.elonen.NanoHTTPD
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.ceil

/**
 * The phone's built-in web server: a dashboard at "/" plus a read-only subset of BirdNET-Go's /api/v2.
 */
class BirdServer(
    private val app: BirdApp,
    hostname: String?,
    port: Int,
    private val password: String,
) : NanoHTTPD(hostname, port) {

    private val indexHtml: ByteArray by lazy { app.assets.open("web/index.html").use { it.readBytes() } }

    override fun serve(session: IHTTPSession): Response {
        return try {
            if (session.method != Method.GET && session.method != Method.HEAD) {
                return error(Response.Status.METHOD_NOT_ALLOWED, "Read-only server")
            }
            if (password.isNotEmpty() && !authorized(session)) {
                return newFixedLengthResponse(Response.Status.UNAUTHORIZED, "text/plain", "Login required").apply {
                    addHeader("WWW-Authenticate", "Basic realm=\"BirdNET-Go\", charset=\"UTF-8\"")
                }
            }
            route(session)
        } catch (t: Throwable) {
            error(Response.Status.INTERNAL_ERROR, t.message ?: t.javaClass.simpleName)
        }
    }

    private fun route(session: IHTTPSession): Response {
        val uri = session.uri.let { if (it.length > 1) it.trimEnd('/') else it }
        val p = session.parameters
        return when {
            uri == "/" || uri == "/index.html" ->
                newFixedLengthResponse(Response.Status.OK, "text/html; charset=utf-8", indexHtml.inputStream(), indexHtml.size.toLong())
                    .apply { addHeader("Cache-Control", "no-cache") }

            uri == "/api/v2/ping" -> json(JSONObject().put("message", "pong"))
            uri == "/api/v2/health" -> json(
                JSONObject().put("status", "healthy").put("version", BuildConfig.VERSION_NAME)
                    .put("listening", EngineStatus.value.listening)
            )
            uri == "/api/app/status" -> json(status())

            uri == "/api/v2/detections" -> json(detections(p))
            uri == "/api/v2/detections/recent" -> json(recent(p))
            uri.startsWith("/api/v2/detections/") -> {
                val id = uri.substringAfterLast('/').toLongOrNull()
                val d = id?.let { app.db.get(it) } ?: return error(Response.Status.NOT_FOUND, "Detection not found")
                json(ApiJson.detection(app, d))
            }

            uri == "/api/v2/analytics/species/daily" -> json(speciesDaily(p))
            uri == "/api/v2/analytics/species/summary" -> json(speciesSummary(p))
            uri == "/api/v2/analytics/time/hourly" -> json(hourly(p))
            uri == "/api/v2/analytics/time/daily" -> json(daily(p))

            uri.startsWith("/api/v2/media/audio/") -> media(session, uri.removePrefix("/api/v2/media/audio/"), spectrogram = false)
            uri.startsWith("/api/v2/media/spectrogram/") -> media(session, uri.removePrefix("/api/v2/media/spectrogram/"), spectrogram = true)
            uri.startsWith("/api/v2/audio/") -> byId(session, uri.substringAfterLast('/'), spectrogram = false)
            uri.startsWith("/api/v2/spectrogram/") -> byId(session, uri.substringAfterLast('/'), spectrogram = true)
            uri == "/api/v2/media/species-image" -> speciesImage(p)

            else -> error(Response.Status.NOT_FOUND, "Not found")
        }
    }

    // ---------------------------------------------------------------- detections

    private fun detections(p: Map<String, List<String>>): JSONObject {
        val limit = (p.int("numResults") ?: p.int("limit") ?: 20).coerceIn(1, 500)
        val offset = (p.int("offset") ?: 0).coerceAtLeast(0)
        var (start, end) = timeRange(p, defaultToToday = false)
        if (p.str("queryType") == "hourly") {
            val hour = (p.int("hour") ?: 0).coerceIn(0, 23)
            val duration = (p.int("duration") ?: 1).coerceIn(1, 24)
            val (dayStart, _) = dayRange(p.str("date"))
            start = dayStart + hour * HOUR_MS
            end = start + duration * HOUR_MS
        }
        val sciIn = speciesFilter(p.str("species"), p.str("search"))
        val source = p.str("source")
        val total = app.db.count(start, end, sciIn, null, source)
        val rows = app.db.list(start, end, sciIn, null, limit, offset, source)
        return JSONObject()
            .put("data", JSONArray().apply { rows.forEach { put(ApiJson.detection(app, it)) } })
            .put("total", total)
            .put("limit", limit)
            .put("offset", offset)
            .put("current_page", offset / limit + 1)
            .put("total_pages", ceil(total / limit.toDouble()).toInt())
    }

    private fun recent(p: Map<String, List<String>>): JSONArray {
        val limit = (p.int("limit") ?: 10).coerceIn(1, 200)
        return JSONArray().apply { app.db.recent(limit).forEach { put(ApiJson.detection(app, it)) } }
    }

    // ---------------------------------------------------------------- analytics

    private fun speciesDaily(p: Map<String, List<String>>): JSONArray {
        val (start, end) = dayRange(p.str("date"))
        val bySpecies = app.db.hits(start, end).groupBy { it.sci }
        val sorted = bySpecies.entries.sortedByDescending { it.value.size }
        return JSONArray().apply {
            for ((sci, hits) in sorted) {
                val hourly = IntArray(24)
                var max = 0f
                for (h in hits) {
                    val hour = java.time.Instant.ofEpochMilli(h.tsMs).atZone(ZoneId.systemDefault()).hour
                    hourly[hour]++
                    if (h.conf > max) max = h.conf
                }
                put(
                    JSONObject()
                        .put("scientific_name", sci)
                        .put("common_name", app.labels.commonFor(sci))
                        .put("count", hits.size)
                        .put("hourly_counts", JSONArray(hourly.toList()))
                        .put("high_confidence", max >= 0.8f)
                        .put("max_confidence", max.toDouble())
                        .put("first_heard", ApiJson.time(hits.first().tsMs))
                        .put("latest_heard", ApiJson.time(hits.last().tsMs))
                        .put("thumbnail_url", ApiJson.imageUrl(sci))
                )
            }
        }
    }

    private fun speciesSummary(p: Map<String, List<String>>): JSONArray {
        val (start, end) = timeRange(p, defaultToToday = false)
        return JSONArray().apply {
            for (a in app.db.speciesAgg(start, end)) {
                put(
                    JSONObject()
                        .put("scientific_name", a.sci)
                        .put("common_name", app.labels.commonFor(a.sci))
                        .put("count", a.count)
                        .put("first_heard", ApiJson.dateTime(a.firstMs))
                        .put("last_heard", ApiJson.dateTime(a.lastMs))
                        .put("avg_confidence", a.avgConf.toDouble())
                        .put("max_confidence", a.maxConf.toDouble())
                        .put("thumbnail_url", ApiJson.imageUrl(a.sci))
                )
            }
        }
    }

    private fun hourly(p: Map<String, List<String>>): JSONObject {
        val (start, end) = dayRange(p.str("date"))
        val counts = app.db.hourly(start, end)
        return JSONObject()
            .put("date", ApiJson.date(start))
            .put("data", JSONArray().apply { counts.forEachIndexed { h, c -> put(JSONObject().put("hour", h).put("count", c)) } })
            .put("total", counts.sum())
    }

    private fun daily(p: Map<String, List<String>>): JSONObject {
        val zone = ZoneId.systemDefault()
        val endDate = p.str("end_date")?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: LocalDate.now()
        val startDate = p.str("start_date")?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: endDate.minusDays(29)
        val rows = app.db.daily(
            startDate.atStartOfDay(zone).toInstant().toEpochMilli(),
            endDate.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli(),
        )
        return JSONObject()
            .put("start_date", startDate.toString())
            .put("end_date", endDate.toString())
            .put("data", JSONArray().apply { rows.forEach { put(JSONObject().put("date", it.first).put("count", it.second)) } })
            .put("total", rows.sumOf { it.second })
    }

    private fun status(): JSONObject {
        val s = EngineStatus.value
        val (start, end) = dayRange(null)
        val today = app.db.speciesAgg(start, end)
        return JSONObject()
            .put("version", BuildConfig.VERSION_NAME)
            .put("running", s.running)
            .put("listening", s.listening)
            .put("levelDb", s.levelDb.toDouble())
            .put(
                "sources",
                JSONArray().apply {
                    for (src in s.sources) {
                        put(
                            ApiJson.source(app, src.id)
                                .put("state", src.state.name.lowercase())
                                .put("levelDb", src.levelDb.toDouble())
                                .put("message", src.message ?: JSONObject.NULL)
                                .put("detail", src.detail ?: JSONObject.NULL)
                        )
                    }
                },
            )
            .put("analyzedWindows", s.analyzed)
            .put("skippedWindows", s.skipped)
            .put("lastInferenceMs", s.lastInferenceMs)
            .put("rangeFilterSpecies", s.rangeSpecies)
            .put("startedAt", if (s.startedAtMs > 0) ApiJson.iso(s.startedAtMs) else JSONObject.NULL)
            .put("lastDetectionAt", if (s.lastDetectionMs > 0) ApiJson.iso(s.lastDetectionMs) else JSONObject.NULL)
            .put("todayDetections", today.sumOf { it.count })
            .put("todaySpecies", today.size)
            .put("totalDetections", app.db.total())
            .put("message", s.message ?: JSONObject.NULL)
    }

    // ---------------------------------------------------------------- media

    private fun byId(session: IHTTPSession, idText: String, spectrogram: Boolean): Response {
        val d = idText.toLongOrNull()?.let { app.db.get(it) } ?: return error(Response.Status.NOT_FOUND, "Detection not found")
        val rel = (if (spectrogram) d.spec else d.clip) ?: return error(Response.Status.NOT_FOUND, "No media for this detection")
        return media(session, rel, spectrogram = spectrogram)
    }

    private fun media(session: IHTTPSession, relative: String, spectrogram: Boolean): Response {
        var rel = relative
        if (spectrogram && !rel.endsWith(".png")) rel = rel.substringBeforeLast('.') + ".png"
        val file = app.clips.resolve(rel) ?: return error(Response.Status.NOT_FOUND, "File not found")
        val mime = when (file.extension.lowercase()) {
            "m4a" -> "audio/mp4"
            "wav" -> "audio/wav"
            "png" -> "image/png"
            else -> "application/octet-stream"
        }
        return file(session, file, mime)
    }

    private fun speciesImage(p: Map<String, List<String>>): Response {
        val name = p.str("name") ?: return error(Response.Status.BAD_REQUEST, "name is required")
        val f = app.images.get(name) ?: return error(Response.Status.NOT_FOUND, "No picture")
        return newFixedLengthResponse(Response.Status.OK, "image/jpeg", FileInputStream(f), f.length())
            .apply { addHeader("Cache-Control", "public, max-age=86400") }
    }

    private fun file(session: IHTTPSession, f: File, mime: String): Response {
        val len = f.length()
        val range = ByteRange.parse(session.headers["range"], len)
        val stream = FileInputStream(f)
        val resp = if (range != null) {
            var left = range.first
            while (left > 0) {
                val skipped = stream.skip(left)
                if (skipped <= 0) break
                left -= skipped
            }
            val n = range.last - range.first + 1
            newFixedLengthResponse(Response.Status.PARTIAL_CONTENT, mime, stream, n).apply {
                addHeader("Content-Range", "bytes ${range.first}-${range.last}/$len")
            }
        } else {
            newFixedLengthResponse(Response.Status.OK, mime, stream, len)
        }
        resp.addHeader("Accept-Ranges", "bytes")
        resp.addHeader("Cache-Control", "private, max-age=86400")
        return resp
    }

    // ---------------------------------------------------------------- helpers

    private fun json(body: Any): Response =
        newFixedLengthResponse(Response.Status.OK, "application/json; charset=utf-8", body.toString()).apply {
            addHeader("Cache-Control", "no-store")
        }

    private fun error(status: Response.Status, message: String): Response =
        newFixedLengthResponse(status, "application/json; charset=utf-8", JSONObject().put("error", message).toString())

    private fun authorized(session: IHTTPSession): Boolean {
        val header = session.headers["authorization"] ?: return false
        if (!header.startsWith("Basic ", ignoreCase = true)) return false
        val decoded = try {
            String(Base64.decode(header.substring(6).trim(), Base64.DEFAULT), Charsets.UTF_8)
        } catch (_: IllegalArgumentException) {
            return false
        }
        val given = decoded.substringAfter(':', "")
        return MessageDigest.isEqual(given.toByteArray(), password.toByteArray())
    }

    private fun Map<String, List<String>>.str(key: String): String? = this[key]?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }
    private fun Map<String, List<String>>.int(key: String): Int? = str(key)?.toIntOrNull()

    private fun dayRange(date: String?): Pair<Long, Long> {
        val d = date?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: LocalDate.now()
        val z = ZoneId.systemDefault()
        return d.atStartOfDay(z).toInstant().toEpochMilli() to d.plusDays(1).atStartOfDay(z).toInstant().toEpochMilli()
    }

    /** date=... or start_date/end_date (inclusive); otherwise all time (or today when [defaultToToday]). */
    private fun timeRange(p: Map<String, List<String>>, defaultToToday: Boolean): Pair<Long, Long> {
        val z = ZoneId.systemDefault()
        p.str("date")?.let { return dayRange(it) }
        val s = p.str("start_date")?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        val e = p.str("end_date")?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        if (s != null || e != null) {
            val start = (s ?: LocalDate.of(2000, 1, 1)).atStartOfDay(z).toInstant().toEpochMilli()
            val end = (e ?: LocalDate.now()).plusDays(1).atStartOfDay(z).toInstant().toEpochMilli()
            return start to end
        }
        return if (defaultToToday) dayRange(null) else 0L to Long.MAX_VALUE / 2
    }

    /** Scientific names whose common or scientific name contains the text; null when no filter was asked for. */
    private fun speciesFilter(species: String?, search: String?): Set<String>? {
        var result: Set<String>? = null
        for (q in listOfNotNull(species, search)) {
            val needle = q.lowercase()
            val matches = HashSet<String>()
            for (i in 0 until app.labels.size) {
                if (!app.labels.isBird[i]) continue
                val sci = app.labels.sci[i]
                if (sci.lowercase().contains(needle) || app.labels.commonName(i).lowercase().contains(needle)) {
                    matches.add(sci)
                    if (matches.size >= 200) break
                }
            }
            result = result?.intersect(matches) ?: matches
        }
        return result
    }

    private companion object {
        const val HOUR_MS = 3_600_000L
    }
}
