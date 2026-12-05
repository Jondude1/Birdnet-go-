package com.jondude1.birdnetgo.data

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/** Where audio comes from: a network camera's RTSP stream, or the phone's own microphone. */
data class SourceCfg(
    /** Stable key stored with every detection, so renaming a source keeps its history. */
    val id: String,
    val name: String,
    /** [TYPE_RTSP] or [TYPE_MIC]. */
    val type: String,
    val url: String = "",
    val username: String = "",
    val password: String = "",
    val enabled: Boolean = true,
    /** Software gain applied to this source before analysis (camera microphones are often quiet). */
    val gain: Float = 1f,
    /** Built-in sources can be switched off and edited, but not deleted. */
    val builtIn: Boolean = false,
) {
    val isMic: Boolean get() = type == TYPE_MIC

    /** True when there is something to open: the microphone always, a camera once it has a valid address. */
    val ready: Boolean get() = isMic || RtspUrl.isValid(url)

    /** The address to hand to the RTSP client, with the login folded in. */
    fun streamUrl(): String = RtspUrl.withCredentials(url, username, password)

    /** Changing any of these means the stream has to be reopened. */
    fun connectionKey(): String = "$type|$url|$username|$password"

    companion object {
        const val TYPE_RTSP = "rtsp"
        const val TYPE_MIC = "mic"

        const val ID_BACK_DECK = "back-deck"
        const val ID_FRONT_PORCH = "front-porch"
        const val ID_MIC = "phone-mic"
    }
}

object Sources {
    /** The two outdoor cameras and the phone microphone, always present. */
    fun defaults(micGain: Float = 1f): List<SourceCfg> = listOf(
        SourceCfg(SourceCfg.ID_BACK_DECK, "Back deck", SourceCfg.TYPE_RTSP, builtIn = true),
        SourceCfg(SourceCfg.ID_FRONT_PORCH, "Front porch", SourceCfg.TYPE_RTSP, builtIn = true),
        SourceCfg(SourceCfg.ID_MIC, "Phone microphone", SourceCfg.TYPE_MIC, enabled = false, gain = micGain, builtIn = true),
    )

    fun toJson(list: List<SourceCfg>): String = JSONArray().apply {
        for (s in list) {
            put(
                JSONObject()
                    .put("id", s.id).put("name", s.name).put("type", s.type)
                    .put("url", s.url).put("username", s.username).put("password", s.password)
                    .put("enabled", s.enabled).put("gain", s.gain.toDouble()).put("builtIn", s.builtIn)
            )
        }
    }.toString()

    /** Parses what [toJson] wrote and makes sure the built-in sources exist, in their usual order, first. */
    fun fromJson(text: String?, micGain: Float = 1f): List<SourceCfg> {
        val stored = ArrayList<SourceCfg>()
        if (!text.isNullOrBlank()) {
            try {
                val arr = JSONArray(text)
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val id = o.optString("id").ifBlank { continue }
                    stored.add(
                        SourceCfg(
                            id = id,
                            name = o.optString("name").ifBlank { id },
                            type = if (o.optString("type") == SourceCfg.TYPE_MIC) SourceCfg.TYPE_MIC else SourceCfg.TYPE_RTSP,
                            url = o.optString("url"),
                            username = o.optString("username"),
                            password = o.optString("password"),
                            enabled = o.optBoolean("enabled", true),
                            gain = o.optDouble("gain", 1.0).toFloat().coerceIn(0.5f, 20f),
                            builtIn = o.optBoolean("builtIn", false),
                        )
                    )
                }
            } catch (_: Exception) {
                stored.clear()
            }
        }
        val byId = stored.associateBy { it.id }
        val builtIns = defaults(micGain).map { d -> byId[d.id]?.copy(builtIn = true, type = d.type) ?: d }
        val builtInIds = builtIns.map { it.id }.toSet()
        return builtIns + stored.filter { it.id !in builtInIds }.map { it.copy(builtIn = false) }
    }

    /** An id for a user-added camera that no other source uses. */
    fun newId(existing: List<SourceCfg>): String {
        var n = existing.count { !it.builtIn } + 1
        while (existing.any { it.id == "cam-$n" }) n++
        return "cam-$n"
    }
}

object RtspUrl {
    private val shape = Regex("^(rtsps?://)([^/?#\\s]+)([^\\s]*)$", RegexOption.IGNORE_CASE)

    fun isValid(url: String): Boolean = shape.matches(url.trim())

    /**
     * Folds a login into the address (`rtsp://user:pass@host/path`), percent-encoding both parts so a
     * password with `@` or `/` in it still works. An address that already carries a login is left alone.
     */
    fun withCredentials(url: String, user: String, password: String): String {
        val trimmed = url.trim()
        val m = shape.matchEntire(trimmed) ?: return trimmed
        val (scheme, authority, rest) = m.destructured
        if (user.isBlank() || authority.contains('@')) return trimmed
        val login = enc(user.trim()) + if (password.isNotEmpty()) ":" + enc(password) else ""
        return "$scheme$login@$authority$rest"
    }

    /** The address as safe to show on screen: any login in it is replaced by stars. */
    fun masked(url: String): String {
        val m = shape.matchEntire(url.trim()) ?: return url.trim()
        val (scheme, authority, rest) = m.destructured
        return if (authority.contains('@')) "$scheme***@${authority.substringAfterLast('@')}$rest" else url.trim()
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
}
