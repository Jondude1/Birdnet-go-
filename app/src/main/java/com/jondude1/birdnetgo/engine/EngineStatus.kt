package com.jondude1.birdnetgo.engine

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

data class Status(
    /** The foreground service is up (server + listening). */
    val running: Boolean = false,
    val listening: Boolean = false,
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
)

object EngineStatus {
    private val _flow = MutableStateFlow(Status())
    val flow: StateFlow<Status> = _flow
    val value: Status get() = _flow.value

    fun update(block: (Status) -> Status) = _flow.update(block)
}
