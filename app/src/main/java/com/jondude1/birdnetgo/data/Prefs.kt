package com.jondude1.birdnetgo.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Everything the user can tune. Defaults follow BirdNET-Go where it has an equivalent. */
data class Settings(
    /** Minimum confidence (0..1) for a detection to be recorded. */
    val threshold: Float = 0.7f,
    /** BirdNET sigmoid sensitivity, 0.5 .. 1.5 (1.0 = neutral). */
    val sensitivity: Float = 1.0f,
    /** Seconds of overlap between consecutive 3 s analysis windows. */
    val overlapSec: Float = 1.0f,
    /** Camera streams and the phone microphone; each has its own address, login and gain. */
    val sources: List<SourceCfg> = Sources.defaults(),
    /** Address of the Frigate server, remembered for the "Find cameras" button. */
    val frigateHost: String = "",
    /** Same species is not recorded again within this many seconds. */
    val mergeSec: Int = 15,
    val useRangeFilter: Boolean = true,
    val rangeThreshold: Float = 0.03f,
    val latitude: Double = Double.NaN,
    val longitude: Double = Double.NaN,
    val language: String = "en_us",
    val saveClips: Boolean = true,
    val maxClipMb: Int = 2048,
    /** 0 = keep forever. */
    val retentionDays: Int = 30,
    val port: Int = 8080,
    /** true = reachable from other devices on the network; false = this phone only. */
    val bindAll: Boolean = true,
    /** Empty = no password. */
    val password: String = "",
) {
    /** Sources that are switched on and have an address, i.e. the ones the engine should open. */
    val activeSources: List<SourceCfg> get() = sources.filter { it.enabled && it.ready }

    fun source(id: String): SourceCfg? = sources.firstOrNull { it.id == id }

    val hasLocation: Boolean get() = !latitude.isNaN() && !longitude.isNaN()
    val rangeFilterActive: Boolean get() = useRangeFilter && hasLocation
}

class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val _flow = MutableStateFlow(load())

    val flow: StateFlow<Settings> = _flow
    val value: Settings get() = _flow.value

    @Synchronized
    fun update(block: Settings.() -> Settings) {
        val next = _flow.value.block()
        _flow.value = next
        save(next)
    }

    private fun load(): Settings {
        val d = Settings()
        return Settings(
            threshold = sp.getFloat("threshold", d.threshold),
            sensitivity = sp.getFloat("sensitivity", d.sensitivity),
            overlapSec = sp.getFloat("overlapSec", d.overlapSec),
            frigateHost = sp.getString("frigateHost", d.frigateHost) ?: d.frigateHost,
            sources = Sources.fromJson(sp.getString("sources", null), sp.getFloat("gain", 1f)),
            mergeSec = sp.getInt("mergeSec", d.mergeSec),
            useRangeFilter = sp.getBoolean("useRangeFilter", d.useRangeFilter),
            rangeThreshold = sp.getFloat("rangeThreshold", d.rangeThreshold),
            latitude = sp.getString("latitude", null)?.toDoubleOrNull() ?: Double.NaN,
            longitude = sp.getString("longitude", null)?.toDoubleOrNull() ?: Double.NaN,
            language = sp.getString("language", d.language) ?: d.language,
            saveClips = sp.getBoolean("saveClips", d.saveClips),
            maxClipMb = sp.getInt("maxClipMb", d.maxClipMb),
            retentionDays = sp.getInt("retentionDays", d.retentionDays),
            port = sp.getInt("port", d.port),
            bindAll = sp.getBoolean("bindAll", d.bindAll),
            password = sp.getString("password", d.password) ?: d.password,
        )
    }

    private fun save(s: Settings) {
        sp.edit()
            .putFloat("threshold", s.threshold)
            .putFloat("sensitivity", s.sensitivity)
            .putFloat("overlapSec", s.overlapSec)
            .putString("frigateHost", s.frigateHost)
            .putString("sources", Sources.toJson(s.sources))
            .putInt("mergeSec", s.mergeSec)
            .putBoolean("useRangeFilter", s.useRangeFilter)
            .putFloat("rangeThreshold", s.rangeThreshold)
            .putString("latitude", if (s.latitude.isNaN()) null else s.latitude.toString())
            .putString("longitude", if (s.longitude.isNaN()) null else s.longitude.toString())
            .putString("language", s.language)
            .putBoolean("saveClips", s.saveClips)
            .putInt("maxClipMb", s.maxClipMb)
            .putInt("retentionDays", s.retentionDays)
            .putInt("port", s.port)
            .putBoolean("bindAll", s.bindAll)
            .putString("password", s.password)
            .apply()
    }
}
