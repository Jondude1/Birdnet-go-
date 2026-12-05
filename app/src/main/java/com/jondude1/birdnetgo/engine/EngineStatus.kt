package com.jondude1.birdnetgo.engine

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

enum class SourceState { OFF, CONNECTING, LIVE, NO_AUDIO, ERROR }

/** What one audio source (a camera stream or the phone microphone) is doing right now. */
data class SourceStatus(
    val id: String,
    val name: String,
    val state: SourceState = SourceState.CONNECTING,
    val levelDb: Float = -90f,
    /** Why it is not live (or a hint), shown under the source. */
    val message: String? = null,
    /** Codec and sample rate of a live stream, for example "AAC · 16 kHz". */
    val detail: String? = null,
)

data class Status(
    /** The foreground service is up (server + listening). */
    val running: Boolean = false,
    val listening: Boolean = false,
    /** Loudest live source, for the level meter. */
    val levelDb: Float = -90f,
    val analyzed: Long = 0,
    val skipped: Long = 0,
    val lastInferenceMs: Long = 0,
    /** Number of species the location filter lets through, or -1 when the filter is off. */
    val rangeSpecies: Int = -1,
    val serverUrls: List<String> = emptyList(),
    val message: String? = null,
    val startedAtMs: Long = 0,
    val lastDetectionMs: Long = 0,
    val sources: List<SourceStatus> = emptyList(),
)

object EngineStatus {
    private val _flow = MutableStateFlow(Status())
    val flow: StateFlow<Status> = _flow
    val value: Status get() = _flow.value

    fun update(block: (Status) -> Status) = _flow.update(block)

    /** Changes one source's status, adding it when it is not listed yet; keeps the overall level meter in step. */
    fun updateSource(id: String, name: String, block: (SourceStatus) -> SourceStatus) = _flow.update { st ->
        val current = st.sources.firstOrNull { it.id == id } ?: SourceStatus(id, name)
        val next = block(current).copy(name = name)
        val list = if (st.sources.any { it.id == id }) st.sources.map { if (it.id == id) next else it } else st.sources + next
        st.copy(sources = list, levelDb = list.filter { it.state == SourceState.LIVE }.maxOfOrNull { it.levelDb } ?: -90f)
    }

    fun removeSource(id: String) = _flow.update { st ->
        val list = st.sources.filter { it.id != id }
        st.copy(sources = list, levelDb = list.filter { it.state == SourceState.LIVE }.maxOfOrNull { it.levelDb } ?: -90f)
    }

    fun clearSources() = _flow.update { it.copy(sources = emptyList(), levelDb = -90f) }
}
