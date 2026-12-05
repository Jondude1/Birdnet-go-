package com.jondude1.birdnetgo.engine

import kotlin.math.exp
import kotlin.math.min

object BirdMath {
    const val SAMPLE_RATE = 48_000
    const val WINDOW_SECONDS = 3
    const val WINDOW_SAMPLES = SAMPLE_RATE * WINDOW_SECONDS
    const val NUM_CLASSES = 6522

    /** BirdNET-Go: confidence = 1 / (1 + e^(-sensitivity * logit)). */
    fun sigmoid(logit: Float, sensitivity: Float): Float =
        (1.0 / (1.0 + exp(-sensitivity.toDouble() * logit))).toFloat()

    /** BirdNET assumes 4 weeks per month, so days 29-31 fall into week 4 (result 1..48). */
    fun week(month: Int, day: Int): Int = (month - 1) * 4 + min((day - 1) / 7 + 1, 4)

    /** Window length of a step between analyses, never shorter than half a second. */
    fun stepSamples(overlapSec: Float): Long {
        val step = (WINDOW_SECONDS - overlapSec).coerceAtLeast(0.5f)
        return (step * SAMPLE_RATE).toLong()
    }
}
