package com.jondude1.birdnetgo.data

import android.content.Context
import com.jondude1.birdnetgo.BuildConfig
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

/**
 * Species thumbnails from Wikipedia, fetched once when the phone is online and kept on disk.
 * A miss is remembered for a week so an offline phone doesn't retry on every screen.
 */
class SpeciesImages(context: Context) {
    private val dir = File(context.cacheDir, "species").apply { mkdirs() }
    private val locks = ConcurrentHashMap<String, Any>()

    fun cached(sci: String): File? = fileFor(sci).takeIf { it.isFile && it.length() > 0 }

    /** Blocking: call from a background thread. Returns null when there is no picture. */
    fun get(sci: String): File? {
        cached(sci)?.let { return it }
        val miss = missFor(sci)
        if (miss.isFile && System.currentTimeMillis() - miss.lastModified() < WEEK_MS) return null
        synchronized(locks.getOrPut(sci) { Any() }) {
            cached(sci)?.let { return it }
            return try {
                val url = thumbnailUrl(sci)
                if (url == null) {
                    miss.writeText("none")
                    null
                } else {
                    val target = fileFor(sci)
                    download(url, target)
                    miss.delete()
                    target.takeIf { it.length() > 0 }
                }
            } catch (_: Exception) {
                // Probably offline; don't poison the cache for long.
                null
            }
        }
    }

    private fun thumbnailUrl(sci: String): String? {
        val title = URLEncoder.encode(sci.replace(' ', '_'), "UTF-8")
        val body = open("https://en.wikipedia.org/api/rest_v1/page/summary/$title")?.use {
            it.readBytes().toString(Charsets.UTF_8)
        } ?: return null
        val json = JSONObject(body)
        return json.optJSONObject("thumbnail")?.optString("source")?.takeIf { it.startsWith("https://") }
    }

    private fun download(url: String, target: File) {
        val tmp = File(target.path + ".tmp")
        open(url)?.use { input -> tmp.outputStream().use { input.copyTo(it) } }
        if (tmp.length() > 0) tmp.renameTo(target) else tmp.delete()
    }

    /** Opens the stream, or null for 404. Wikipedia asks for an identifying User-Agent. */
    private fun open(url: String): java.io.InputStream? {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 8000
        c.readTimeout = 10000
        c.setRequestProperty(
            "User-Agent",
            "BirdNETGoAndroid/${BuildConfig.VERSION_NAME} (https://github.com/Jondude1/BirdNET-Go-Android)"
        )
        return when (c.responseCode) {
            200 -> c.inputStream
            404 -> null
            else -> throw java.io.IOException("HTTP ${c.responseCode}")
        }
    }

    private fun fileFor(sci: String) = File(dir, safe(sci) + ".jpg")
    private fun missFor(sci: String) = File(dir, safe(sci) + ".none")
    private fun safe(sci: String) = sci.replace(Regex("[^A-Za-z0-9]+"), "_")

    private companion object {
        const val WEEK_MS = 7L * 24 * 3600 * 1000
    }
}
