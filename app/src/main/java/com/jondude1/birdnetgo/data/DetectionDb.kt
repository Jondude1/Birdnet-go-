package com.jondude1.birdnetgo.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

data class Detection(
    val id: Long,
    /** Start of the 3 s analysis window, epoch milliseconds. */
    val tsMs: Long,
    val sci: String,
    val conf: Float,
    /** Clip path relative to the clip folder, or null when no clip was saved (or it was pruned). */
    val clip: String?,
    val spec: String?,
    val lat: Double?,
    val lon: Double?,
    /** Id of the audio source that heard it (see [SourceCfg.id]); empty for rows from before sources existed. */
    val source: String = "",
)

data class SpeciesAgg(
    val sci: String,
    val count: Int,
    val avgConf: Float,
    val maxConf: Float,
    val firstMs: Long,
    val lastMs: Long,
)

data class Hit(val sci: String, val tsMs: Long, val conf: Float)

class DetectionDb(context: Context) : SQLiteOpenHelper(context, "detections.db", null, 2) {

    /** Bumped on every change so screens can re-query. */
    val version = MutableStateFlow(0L)

    init {
        setWriteAheadLoggingEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE detections (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                ts INTEGER NOT NULL,
                sci TEXT NOT NULL,
                conf REAL NOT NULL,
                clip TEXT,
                spec TEXT,
                lat REAL,
                lon REAL,
                source TEXT NOT NULL DEFAULT ''
            )"""
        )
        db.execSQL("CREATE INDEX idx_det_ts ON detections(ts)")
        db.execSQL("CREATE INDEX idx_det_sci_ts ON detections(sci, ts)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) db.execSQL("ALTER TABLE detections ADD COLUMN source TEXT NOT NULL DEFAULT ''")
    }

    private fun bump() = version.update { it + 1 }

    fun insert(tsMs: Long, sci: String, conf: Float, lat: Double?, lon: Double?, source: String): Long {
        val v = ContentValues().apply {
            put("ts", tsMs)
            put("sci", sci)
            put("conf", conf)
            put("source", source)
            if (lat != null) put("lat", lat)
            if (lon != null) put("lon", lon)
        }
        val id = writableDatabase.insert("detections", null, v)
        bump()
        return id
    }

    fun updateConf(id: Long, conf: Float) {
        val v = ContentValues().apply { put("conf", conf) }
        writableDatabase.update("detections", v, "id=?", arrayOf(id.toString()))
        bump()
    }

    fun setMedia(id: Long, clip: String?, spec: String?) {
        val v = ContentValues().apply {
            put("clip", clip)
            put("spec", spec)
        }
        writableDatabase.update("detections", v, "id=?", arrayOf(id.toString()))
        bump()
    }

    fun clearMedia(id: Long) = setMedia(id, null, null)

    fun get(id: Long): Detection? =
        readableDatabase.query("detections", ALL, "id=?", arrayOf(id.toString()), null, null, null).use {
            if (it.moveToFirst()) it.toDetection() else null
        }

    fun delete(id: Long): Detection? {
        val d = get(id) ?: return null
        writableDatabase.delete("detections", "id=?", arrayOf(id.toString()))
        bump()
        return d
    }

    fun list(
        startMs: Long,
        endMs: Long,
        sciIn: Collection<String>? = null,
        minConf: Float? = null,
        limit: Int = 50,
        offset: Int = 0,
        source: String? = null,
    ): List<Detection> {
        val (where, args) = filter(startMs, endMs, sciIn, minConf, source)
        return readableDatabase.query(
            "detections", ALL, where, args, null, null, "ts DESC, id DESC", "$offset,$limit"
        ).use { c -> buildList { while (c.moveToNext()) add(c.toDetection()) } }
    }

    fun count(
        startMs: Long,
        endMs: Long,
        sciIn: Collection<String>? = null,
        minConf: Float? = null,
        source: String? = null,
    ): Int {
        val (where, args) = filter(startMs, endMs, sciIn, minConf, source)
        return readableDatabase.rawQuery("SELECT COUNT(*) FROM detections WHERE $where", args).use {
            if (it.moveToFirst()) it.getInt(0) else 0
        }
    }

    fun recent(limit: Int): List<Detection> =
        readableDatabase.query("detections", ALL, null, null, null, null, "ts DESC, id DESC", limit.toString())
            .use { c -> buildList { while (c.moveToNext()) add(c.toDetection()) } }

    fun total(): Int = readableDatabase.rawQuery("SELECT COUNT(*) FROM detections", null).use {
        if (it.moveToFirst()) it.getInt(0) else 0
    }

    /** One row per species, most detections first. */
    fun speciesAgg(startMs: Long, endMs: Long): List<SpeciesAgg> =
        readableDatabase.rawQuery(
            """SELECT sci, COUNT(*), AVG(conf), MAX(conf), MIN(ts), MAX(ts)
               FROM detections WHERE ts>=? AND ts<? GROUP BY sci ORDER BY COUNT(*) DESC, MAX(ts) DESC""",
            arrayOf(startMs.toString(), endMs.toString())
        ).use { c ->
            buildList {
                while (c.moveToNext()) add(
                    SpeciesAgg(c.getString(0), c.getInt(1), c.getFloat(2), c.getFloat(3), c.getLong(4), c.getLong(5))
                )
            }
        }

    /** Minimal columns for aggregation in code (one day = at most a few thousand rows). */
    fun hits(startMs: Long, endMs: Long): List<Hit> =
        readableDatabase.rawQuery(
            "SELECT sci, ts, conf FROM detections WHERE ts>=? AND ts<? ORDER BY ts",
            arrayOf(startMs.toString(), endMs.toString())
        ).use { c -> buildList { while (c.moveToNext()) add(Hit(c.getString(0), c.getLong(1), c.getFloat(2))) } }

    /** Detections per local hour of day. */
    fun hourly(startMs: Long, endMs: Long): IntArray {
        val out = IntArray(24)
        readableDatabase.rawQuery(
            """SELECT CAST(strftime('%H', ts/1000, 'unixepoch', 'localtime') AS INTEGER), COUNT(*)
               FROM detections WHERE ts>=? AND ts<? GROUP BY 1""",
            arrayOf(startMs.toString(), endMs.toString())
        ).use { c -> while (c.moveToNext()) c.getInt(0).takeIf { it in 0..23 }?.let { out[it] = c.getInt(1) } }
        return out
    }

    /** Detections per local calendar day: (yyyy-MM-dd, count). */
    fun daily(startMs: Long, endMs: Long): List<Pair<String, Int>> =
        readableDatabase.rawQuery(
            """SELECT strftime('%Y-%m-%d', ts/1000, 'unixepoch', 'localtime') d, COUNT(*)
               FROM detections WHERE ts>=? AND ts<? GROUP BY d ORDER BY d""",
            arrayOf(startMs.toString(), endMs.toString())
        ).use { c -> buildList { while (c.moveToNext()) add(c.getString(0) to c.getInt(1)) } }

    fun withClipsOldestFirst(limit: Int): List<Detection> =
        readableDatabase.query("detections", ALL, "clip IS NOT NULL", null, null, null, "ts ASC", limit.toString())
            .use { c -> buildList { while (c.moveToNext()) add(c.toDetection()) } }

    fun withClipsOlderThan(cutoffMs: Long): List<Detection> =
        readableDatabase.query("detections", ALL, "clip IS NOT NULL AND ts<?", arrayOf(cutoffMs.toString()), null, null, "ts ASC")
            .use { c -> buildList { while (c.moveToNext()) add(c.toDetection()) } }

    fun findByClip(clip: String): Detection? =
        readableDatabase.query("detections", ALL, "clip=? OR spec=?", arrayOf(clip, clip), null, null, null, "1")
            .use { if (it.moveToFirst()) it.toDetection() else null }

    private fun filter(
        startMs: Long,
        endMs: Long,
        sciIn: Collection<String>?,
        minConf: Float?,
        source: String? = null,
    ): Pair<String, Array<String>> {
        val where = StringBuilder("ts>=? AND ts<?")
        val args = arrayListOf(startMs.toString(), endMs.toString())
        if (sciIn != null) {
            if (sciIn.isEmpty()) {
                where.append(" AND 0")
            } else {
                where.append(" AND sci IN (").append(sciIn.joinToString(",") { "?" }).append(")")
                args.addAll(sciIn)
            }
        }
        if (minConf != null) {
            where.append(" AND conf>=?")
            args.add(minConf.toString())
        }
        if (source != null) {
            // Rows from before sources existed were all heard by the phone microphone.
            if (source == SourceCfg.ID_MIC) {
                where.append(" AND (source=? OR source='')")
            } else {
                where.append(" AND source=?")
            }
            args.add(source)
        }
        return where.toString() to args.toTypedArray()
    }

    private fun Cursor.toDetection() = Detection(
        id = getLong(0),
        tsMs = getLong(1),
        sci = getString(2),
        conf = getFloat(3),
        clip = if (isNull(4)) null else getString(4),
        spec = if (isNull(5)) null else getString(5),
        lat = if (isNull(6)) null else getDouble(6),
        lon = if (isNull(7)) null else getDouble(7),
        source = if (isNull(8)) "" else getString(8),
    )

    private companion object {
        val ALL = arrayOf("id", "ts", "sci", "conf", "clip", "spec", "lat", "lon", "source")
    }
}
